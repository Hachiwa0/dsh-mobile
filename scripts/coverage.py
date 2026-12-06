#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""5.2 覆盖矩阵门禁：原生 @Remote 端点 / 会话事件全集 vs 安卓已接入集合。

设计要点（审计方案 §5 阶段 5 / 任务 5.2）：
  * 原生端点全集：解析 ~/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/
    node_modules/@deepseek-ai/ 下 dsh-api-*、dsh-commands、dsh-jobs、dsh-schedule、
    dsh-message-feedback、dsh-goal、dsh-permission-presets、dsh-api-workspace-files
    等 core 包 src 内的 @Remote 装饰器。
      - namespace 取类构造 `super(ctx, 'x', { namespace: 'y' })` 的显式 namespace，
        无显式 namespace 时取 `super(ctx, 'x')` 的第二参（如 dsh-commands → `commands`）。
      - 端点名 = namespace + '/' + (装饰器显式字符串名 或 被装饰方法名)；
        `@Remote({ mode: 'stream' })` / 裸 `@Remote` 均取方法名。
      - `$events`、`$events/result` 两个网关流端点从 dsh-api-gateway/src/stream-protocol.ts
        的常量里解析（解析失败则跳过并计为解析失败登记，不静默）。
  * 安卓侧端点：app/src/main/java/**/data/RemoteSpec.kt 里 `RemoteSpec("x/y")` 声明表。
  * 事件全集：dsh-session/src/known-event-types.ts 的 KNOWN_SESSION_EVENT_TYPES
    （生成文件，仓库事件词汇全量）+ 各包 src/remote-events.ts 的 Remote 事件白名单。
  * 安卓侧事件：domain/ 下 reducer 的 when 分支字面量 + GoldenReplayTest 白名单
    （两处都是 `"{prefix}/{suffix}"` 形态的字面量，直接按字面量抓取）。
  * 差集（原生有、安卓无）必须在 docs/COVERAGE.md「登记表」里有条目
    （状态 = 不做 / 排期），否则本脚本退出非 0（CI 红）。
  * 数据来源两级（B1）：
      1. 本机有原生源码（~/.local/dsh-global 安装）→ 现扫源码，语义不变；
      2. 无原生源码（CI）→ 读 scripts/native-contract.json 契约快照；
      3. 两者皆无 → exit 1（硬失败，不再 SKIP 0）。
    基路径可用环境变量 DSH_NATIVE_SRC 或命令行第 1 参覆盖。

用法：python3 scripts/coverage.py [native_base]   （仓库根目录执行）
无第三方依赖；python3 >= 3.8。
"""
import os
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
COVERAGE_MD = os.path.join(REPO, "docs", "COVERAGE.md")
# 原生契约快照（B1）：无原生源码时（CI）的二级数据来源，由 export-native-contract.py 生成并随仓库提交。
CONTRACT_JSON = os.path.join(REPO, "scripts", "native-contract.json")
ANDROID_MAIN = os.path.join(REPO, "app", "src", "main", "java")
# 默认原生基路径：本机 DSH 安装内的 @deepseek-ai 包目录；不存在时脚本 SKIP。
DEFAULT_NATIVE_BASE = os.path.expanduser(
    "~/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai")

# 参与矩阵扫描的 core 包前缀（不含 client/experimental/插件包——手机端不承接）。
SCAN_PREFIXES = (
    "dsh-api-", "dsh-commands", "dsh-jobs", "dsh-schedule",
    "dsh-message-feedback", "dsh-goal", "dsh-permission-presets",
)

EVENT_RE = re.compile(r"^[a-z][a-z0-9-]*(/[a-z0-9-]+)+$")


def read(path):
    with open(path, encoding="utf-8") as fh:
        return fh.read()


def parse_native_endpoints(base):
    """返回 ({端点名: 源位置}, [解析失败的包名])。"""
    endpoints, failures = {}, []
    pkgs = sorted(d for d in os.listdir(base)
                  if d.startswith(SCAN_PREFIXES) and os.path.isdir(os.path.join(base, d)))
    for pkg in pkgs:
        src = os.path.join(base, pkg, "src")
        if not os.path.isdir(src):
            continue
        found = {}
        for root, _dirs, files in os.walk(src):
            for fn in sorted(files):
                if not fn.endswith(".ts") or fn.endswith(".d.ts") or "test" in fn:
                    continue
                found.update(parse_file_endpoints(os.path.join(root, fn)))
        if not found and package_has_remote(src):
            # 包里有 @Remote 但一个端点都没解析出来 → 登记解析失败，不静默
            failures.append(pkg)
        endpoints.update(found)
    # 网关流端点（$events / $events/result）
    gw = os.path.join(base, "dsh-api-gateway", "src", "stream-protocol.ts")
    if os.path.isfile(gw):
        text = read(gw)
        for name in re.findall(r"REMOTE_(?:EVENT(?:_RESULT)?_STREAM_)?ENDPOINT\s*=\s*'([^']+)'", text):
            endpoints[name] = "dsh-api-gateway/src/stream-protocol.ts"
    return endpoints, failures


def package_has_remote(src):
    for root, _dirs, files in os.walk(src):
        for fn in files:
            if fn.endswith(".ts") and not fn.endswith(".d.ts"):
                if "@Remote" in read(os.path.join(root, fn)):
                    return True
    return False


def parse_file_endpoints(path):
    """解析单文件的 (端点 → 源位置)。namespace 跟随最近一次 super/namespace 声明。"""
    out = {}
    try:
        lines = read(path).splitlines()
    except OSError:
        return out
    namespace = None
    pending = None  # (显式名 or None) —— @Remote 与方法声明之间可能有注解行
    for i, line in enumerate(lines):
        stripped = line.strip()
        # namespace 声明：显式 { namespace: 'x' } 优先；否则 super(ctx, 'x')
        m = re.search(r"namespace:\s*'([A-Za-z0-9_$]+)'", line)
        if m:
            namespace = m.group(1)
        else:
            m = re.search(r"super\(ctx,\s*'([A-Za-z0-9_$]+)'", line)
            if m:
                namespace = m.group(1)
        # @Remote 装饰器
        m = re.match(r"@Remote(?:\(\s*('([^']+)'|\{[^}]*\})?\s*\))?\s*$", stripped)
        if m:
            # 裸 @Remote / @Remote({...}) 无显式名：用空串哨兵（None 表示"无待处理装饰器"）
            pending = m.group(2) or ""
            continue
        if pending is not None:
            # 找装饰器下方最近的方法声明名（含 async / async * / 非 async 形态）
            m = re.match(r"(?:public |private |protected |override |static )*(?:async\s+)?\*?\s*([A-Za-z0-9_$]+)\s*\(", stripped)
            if m:
                name = pending or m.group(1)
                if namespace:
                    endpoint = "%s/%s" % (namespace, name)
                else:
                    endpoint = name  # 无 namespace：裸名（稳妥起见仍登记）
                out[endpoint] = "%s:%d" % (os.path.relpath(path, os.path.dirname(path)), i + 1)
                pending = None
    return out


def parse_android_endpoints():
    """RemoteSpec.kt 声明表里的端点名。"""
    out = {}
    for root, _dirs, files in os.walk(ANDROID_MAIN):
        for fn in files:
            if fn != "RemoteSpec.kt":
                continue
            path = os.path.join(root, fn)
            for i, line in enumerate(read(path).splitlines(), 1):
                m = re.search(r'RemoteSpec\(\s*"((?:[^"\\]|\\.)*)"', line)
                if m:
                    name = m.group(1).replace("\\$", "$")  # Kotlin 转义 \$
                    out[name] = "data/RemoteSpec.kt:%d" % i
    return out


def parse_native_events(base):
    """KNOWN_SESSION_EVENT_TYPES + 各包 src/remote-events.ts 白名单。"""
    events = {}
    known = os.path.join(base, "dsh-session", "src", "known-event-types.ts")
    if os.path.isfile(known):
        text = read(known)
        m = re.search(r"KNOWN_SESSION_EVENT_TYPES[^[]*Set\(\[(.*?)\]\)", text, re.S)
        if m:
            for name in re.findall(r"'([^']+)'", m.group(1)):
                events[name] = "dsh-session/src/known-event-types.ts"
        else:
            events["<解析失败: known-event-types>"] = "dsh-session/src/known-event-types.ts"
    for root, _dirs, files in os.walk(base):
        for fn in files:
            if fn != "remote-events.ts" or os.path.join("lib", "") in root:
                continue
            path = os.path.join(root, fn)
            for name in re.findall(r"^\s*\|\s*'([^']+)'", read(path), re.M):
                events[name] = os.path.relpath(path, base)
    return events


def parse_android_events():
    """domain/ 分支字面量 + GoldenReplayTest 白名单字面量。"""
    out = {}
    targets = []
    for root, _dirs, files in os.walk(os.path.join(ANDROID_MAIN, "cloud", "chii", "dshmobile", "domain")):
        targets += [os.path.join(root, f) for f in files if f.endswith(".kt")]
    golden = os.path.join(REPO, "app", "src", "test", "java", "cloud", "chii", "dshmobile",
                          "GoldenReplayTest.kt")
    if os.path.isfile(golden):
        targets.append(golden)
    for path in targets:
        for i, line in enumerate(read(path).splitlines(), 1):
            for name in re.findall(r'"([^"]+)"', line):
                if EVENT_RE.match(name):
                    out.setdefault(name, "%s:%d" % (os.path.relpath(path, REPO), i))
    return out


def parse_registry():
    """读 docs/COVERAGE.md 登记表：id → (状态, 依据)。"""
    registry = {}
    if not os.path.isfile(COVERAGE_MD):
        return registry
    in_section = False
    for line in read(COVERAGE_MD).splitlines():
        if line.startswith("## "):
            in_section = "登记表" in line
            continue
        if not in_section or not line.startswith("|"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) < 3 or set(cells[0]) <= set("-: "):
            continue
        ident = cells[0].strip("`")
        if ident in ("条目", "id"):
            continue
        registry[ident] = (cells[2], cells[3] if len(cells) > 3 else "")
    return registry


def write_matrix_section(endpoint_rows, event_rows, stats, failures):
    """把生成矩阵写回 docs/COVERAGE.md 的标记区间（不动其它章节）。"""
    if not os.path.isfile(COVERAGE_MD):
        return
    text = read(COVERAGE_MD)
    lines = ["<!-- coverage-matrix:start（本区间由 scripts/coverage.py 生成，勿手改） -->",
             "", "## 覆盖矩阵", "",
             "原生基路径：`%s`  " % stats["base"],
             "端点：原生 %d / 安卓已覆盖 %d / 登记「不做」%d / 排期 %d / 解析失败包 %s  "
             % (stats["ep_total"], stats["ep_covered"], stats["ep_wont"],
                stats["ep_scheduled"], stats["ep_fail"] or "无"),
             "事件：原生 %d / 安卓已覆盖 %d / 登记「不做」%d / 排期 %d  "
             % (stats["ev_total"], stats["ev_covered"], stats["ev_wont"], stats["ev_scheduled"]),
             "", "### 端点矩阵", "",
             "| 端点 | 状态 | 依据 |", "| --- | --- | --- |"]
    lines += endpoint_rows
    lines += ["", "### 事件矩阵", "", "| 事件 | 状态 | 依据 |", "| --- | --- | --- |"]
    lines += event_rows
    lines += ["", "<!-- coverage-matrix:end -->"]
    section = "\n".join(lines) + "\n"
    start = text.find("<!-- coverage-matrix:start")
    end = text.find("<!-- coverage-matrix:end -->")
    if start != -1 and end != -1:
        text = text[:start] + section + text[end + len("<!-- coverage-matrix:end -->") + 1:]
    else:
        text = text.rstrip("\n") + "\n\n" + section
    with open(COVERAGE_MD, "w", encoding="utf-8") as fh:
        fh.write(text)
    if failures:
        print("WARN: 以下包含 @Remote 但未能解析出端点（请人工核对）：%s" % ", ".join(failures))


def load_contract_snapshot():
    """读契约快照 native-contract.json（B1 二级来源）。

    返回 ({端点名: 依据}, {事件名: 依据}, 版本号)；文件缺失或结构不对时返回 (None, None, None)。
    """
    if not os.path.isfile(CONTRACT_JSON):
        return None, None, None
    try:
        import json
        with open(CONTRACT_JSON, encoding="utf-8") as fh:
            data = json.load(fh)
    except (OSError, ValueError) as exc:
        print("FAIL: 契约快照 %s 无法解析：%s" % (CONTRACT_JSON, exc))
        return None, None, None
    ref = "native-contract.json (%s)" % data.get("version", "?")
    endpoints = dict.fromkeys(data.get("endpoints", []), ref)
    events = dict.fromkeys(data.get("events", []), ref)
    return endpoints, events, data.get("version", "?")


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else os.environ.get("DSH_NATIVE_SRC", DEFAULT_NATIVE_BASE)
    # 两级来源（B1）：有原生源码 → 现扫（语义不变）；无 → 读契约快照；皆无 → 硬失败 exit 1。
    if not os.path.isdir(base):
        native_ep, native_ev, ver = load_contract_snapshot()
        if native_ep is None:
            print("FAIL: 原生源码基路径不存在（%s），且契约快照 %s 缺失或不可读。" % (base, CONTRACT_JSON))
            print("处理方式：在有 DSH 安装的开发机上运行 python3 scripts/export-native-contract.py，"
                  "生成 scripts/native-contract.json 并提交进仓库。")
            return 1
        ep_failures = []
        base_desc = "契约快照 scripts/native-contract.json（DSH 版本 %s，非现扫）" % ver
    else:
        native_ep, ep_failures = parse_native_endpoints(base)
        native_ev = parse_native_events(base)
        base_desc = base
    android_ep = parse_android_endpoints()
    android_ev = parse_android_events()
    registry = parse_registry()

    missing, ep_rows, ev_rows = [], [], []
    stats = dict(base=base_desc, ep_total=len(native_ep), ep_covered=0, ep_wont=0,
                 ep_scheduled=0, ep_fail=ep_failures,
                 ev_total=len(native_ev), ev_covered=0, ev_wont=0, ev_scheduled=0)

    def status_for(ident, covered_ref):
        """状态判定：安卓已覆盖 → 已覆盖；否则看登记表；未登记 → None（CI 红）。"""
        if ident in covered_ref:
            return "已覆盖", covered_ref[ident]
        if ident in registry:
            st, why = registry[ident]
            return (st if st in ("不做", "排期") else st), why
        return None, None

    for ident in sorted(native_ep):
        st, why = status_for(ident, android_ep)
        if st is None:
            missing.append("端点 %s（%s）" % (ident, native_ep[ident]))
            ep_rows.append("| `%s` | **未登记** | %s |" % (ident, native_ep[ident]))
        else:
            ep_rows.append("| `%s` | %s | %s |" % (ident, st, why or native_ep[ident]))
            if st == "已覆盖":
                stats["ep_covered"] += 1
            elif st == "不做":
                stats["ep_wont"] += 1
            elif st == "排期":
                stats["ep_scheduled"] += 1
    for ident in sorted(native_ev):
        st, why = status_for(ident, android_ev)
        if st is None:
            missing.append("事件 %s（%s）" % (ident, native_ev[ident]))
            ev_rows.append("| `%s` | **未登记** | %s |" % (ident, native_ev[ident]))
        else:
            ev_rows.append("| `%s` | %s | %s |" % (ident, st, why or android_ev[ident]))
            if st == "已覆盖":
                stats["ev_covered"] += 1
            elif st == "不做":
                stats["ev_wont"] += 1
            elif st == "排期":
                stats["ev_scheduled"] += 1

    write_matrix_section(ep_rows, ev_rows, stats, ep_failures)

    print("端点：原生 %d，安卓覆盖 %d，不做 %d，排期 %d，解析失败包 %d"
          % (stats["ep_total"], stats["ep_covered"], stats["ep_wont"],
             stats["ep_scheduled"], len(ep_failures)))
    print("事件：原生 %d，安卓覆盖 %d，不做 %d，排期 %d"
          % (stats["ev_total"], stats["ev_covered"], stats["ev_wont"], stats["ev_scheduled"]))
    if missing:
        print("\nFAIL: 以下原生条目安卓未覆盖且未在 docs/COVERAGE.md 登记表登记：")
        for m in missing:
            print("  - " + m)
        print("请登记「不做 + 理由」或「排期」后重跑。")
        return 1
    print("OK: 覆盖矩阵无未登记缺口（docs/COVERAGE.md 已刷新）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
