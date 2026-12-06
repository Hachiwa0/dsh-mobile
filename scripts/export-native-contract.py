#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B1：导出原生契约快照 scripts/native-contract.json（供 CI 上的 coverage.py 使用）。

背景（指导书 B1「覆盖门禁进 CI」）：CI 环境没有 ~/.local/dsh-global 原生源码，
coverage.py 之前只能 SKIP 放行，门禁形同虚设。本脚本在**有 DSH 安装的开发机**上
运行一次，把 @Remote 端点与事件全集固化成 JSON 快照并提交进仓库；
CI 上的 coverage.py 无源码时读该快照继续出矩阵（硬门禁）。

实现方式：**直接复用 scripts/coverage.py 已有的解析逻辑**（import，不复制），
保证快照与本地现扫口径一致。升级 DSH 后必须重跑本脚本并随升级提交（见 docs/ENV.md）。

用法：python3 scripts/export-native-contract.py [native_base]   （仓库根目录执行）
"""
import datetime
import json
import os
import sys

# 让 import coverage 能找到同目录模块
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import coverage  # noqa: E402  复用其 parse_native_endpoints / parse_native_events / DEFAULT_NATIVE_BASE

REPO = coverage.REPO
OUT = coverage.CONTRACT_JSON


def dsh_package_version(base):
    """取 dsh 主包 package.json 的 version；读不到则返回 "?"。

    base 形如 …/@deepseek-ai/dsh/node_modules/@deepseek-ai，主包在其上三级。
    """
    # base=@deepseek-ai 包目录时：../.. → dsh 主包根；../../.. → node_modules 上级兜底
    for cand in (os.path.normpath(os.path.join(base, "..", "..", "package.json")),
                 os.path.normpath(os.path.join(base, "..", "..", "..", "..", "package.json")),
                 os.path.normpath(os.path.join(base, "..", "dsh", "package.json"))):
        try:
            with open(cand, encoding="utf-8") as fh:
                ver = json.load(fh).get("version")
            if ver:
                return ver
        except (OSError, ValueError):
            continue
    return "?"


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else os.environ.get(
        "DSH_NATIVE_SRC", coverage.DEFAULT_NATIVE_BASE)
    if not os.path.isdir(base):
        print("FAIL: 原生基路径不存在（%s）——导出必须在有 DSH 安装的开发机执行。" % base)
        return 1
    endpoints, failures = coverage.parse_native_endpoints(base)
    events = coverage.parse_native_events(base)
    if failures:
        print("WARN: 以下包含 @Remote 但未能解析出端点（请人工核对）：%s" % ", ".join(failures))
    version = dsh_package_version(base)
    data = {
        "version": version,
        "generatedAt": datetime.datetime.now(datetime.timezone.utc)
                           .replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "endpoints": sorted(endpoints),
        "events": sorted(events),
    }
    with open(OUT, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2, sort_keys=True)
        fh.write("\n")
    print("OK: 已写出 %s（DSH %s）" % (os.path.relpath(OUT, REPO), version))
    print("端点 %d / 事件 %d" % (len(data["endpoints"]), len(data["events"])))
    print("请将 native-contract.json 随本次 DSH 升级一起提交。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
