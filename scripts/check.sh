#!/usr/bin/env bash
# T3.3：本地质量门检查（无需构建，秒级）。
#  a) data/domain 层空 catch 应为空（允许带 "intentional" 标记注释的）；
#  b) app/src 下禁止 Channel.UNLIMITED；
#  c) git 追踪文件里不得出现敏感文件（keystore|jks|token|secret|apk）；
#  d) app/src/main/java 下 .kt 单文件 ≤600 行（docs/COVERAGE.md 白名单豁免，5.3），
#     并校验豁免到期条件（日期/批次 批1-批3）与登记表「排期」上限（B2）；
#  e) 环境自检：java 主版本 ∈[17,24]、Android SDK 存在（B3）；
#  f) 提交信息纪律（B5）：最近一次提交信息不得手写行数增减（如 "-199 行"），
#     量化声明只引用 check.sh 实测值；可用 CHECK_COMMIT_MSG=<文本> 环境变量
#     模拟测试（不真提交），缺省扫 `git log -1 --format=%B`。
# 用法：scripts/check.sh   （在仓库根目录执行；退出码 0 = 通过）
set -u
cd "$(dirname "$0")/.."

fail=0

echo "== [a] data/domain 层空 catch 检查 =="
# 空 catch：catch 块体内只有注释/空行（异常被吞掉）。允许例外：块内或 catch 行含 "intentional"。
awk_scan() {
  git grep -nE 'catch \((_|e)[^)]*\)' -- "$@" 2>/dev/null | while IFS=: read -r f ln _; do
    body=$(sed -n "$((ln+1)),\$p" "$f" | awk -v ln="$ln" '
      { if ($0 ~ /^[[:space:]]*\}/) exit; print }')
    if [ -z "$(echo "$body" | grep -vE '^[[:space:]]*(//|/\*|\*)' | grep -vE '^[[:space:]]*$')" ]; then
      tag=$(sed -n "$((ln)),\$p" "$f" | head -6 | grep -i "intentional" || true)
      if [ -z "$tag" ]; then echo "$f:$ln: 空 catch"; fi
    fi
  done
}
empty=$(awk_scan 'app/src/main/java/*/data/*.kt' 'app/src/main/java/*/domain/*.kt')
if [ -n "$empty" ]; then
  echo "FAIL: 发现空 catch（如确属故意忽略，请加 'intentional' 注释）："
  echo "$empty"
  fail=1
else
  echo "OK: 无空 catch"
fi

echo "== [b] Channel.UNLIMITED 检查 =="
unlimited=$(git grep -n "Channel.UNLIMITED" -- app/src 2>/dev/null || true)
if [ -n "$unlimited" ]; then
  echo "FAIL: 发现 Channel.UNLIMITED（T3.4 背压要求有界）："
  echo "$unlimited"
  fail=1
else
  echo "OK: 无 Channel.UNLIMITED"
fi

echo "== [c] 敏感文件检查 =="
sensitive=$(git ls-files 2>/dev/null | grep -iE '(keystore|\.jks|\.apk$|token|secret)' | grep -viE 'SecretMask|keystore.properties.example' || true)
if [ -n "$sensitive" ]; then
  echo "FAIL: git 追踪了疑似敏感文件："
  echo "$sensitive"
  fail=1
else
  echo "OK: 无敏感文件被追踪"
fi

echo "== [d] 单文件 600 行红线检查 =="
# 超标文件必须精确登记在 docs/COVERAGE.md「行数门禁白名单」表里（路径逐字匹配）才豁免。
whitelist=$(awk '
  /^## 行数门禁白名单/ {in_sec=1; next}
  /^## / {in_sec=0}
  in_sec && /^\|/ {
    # 表行形如：| `path` | N | 排期 | ——取第一个反引号包裹的路径
    if (match($0, /`[^`]+`/)) {
      p = substr($0, RSTART+1, RLENGTH-2)
      if (p ~ /^app\/src\/main\/java\/.+\.kt$/) print p
    }
  }
' docs/COVERAGE.md)
over=""
while IFS= read -r f; do
  [ -z "$f" ] && continue
  lines=$(wc -l < "$f")
  if [ "$lines" -gt 600 ]; then over="$over $f:$lines"; fi
done < <(find app/src/main/java -name '*.kt')
violation=""
for entry in $over; do
  f=${entry%:*}
  if ! printf '%s\n' "$whitelist" | grep -Fxq "$f"; then
    violation="$violation $entry"
  fi
done
if [ -n "$violation" ]; then
  echo "FAIL: 以下 .kt 文件超过 600 行且未在 docs/COVERAGE.md 白名单登记："
  for entry in $violation; do echo "  $entry"; done
  fail=1
else
  echo "OK: 无白名单外超标文件（白名单豁免 $(printf '%s\n' "$whitelist" | grep -c .) 个）"
fi

echo "== [d2] 豁免到期条件检查（B2：消灭永久豁免） =="
# 白名单「到期条件」列只接受：日期 YYYY-MM-DD（已过即失效）或批次名 批1/批2/批3；
# 登记表中「排期」条目的依据必须携带日期或批次，且端点/事件各自「排期」总数 ≤6。
# 契约批次集合：对应指导书（深度对齐指导书-20261207.md）的 批1/批2/批3。
today=$(date +%Y-%m-%d)
awk -v today="$today" '
  /^## 行数门禁白名单/ {sec="wl"; next}
  /^## 登记表/ {sec="reg"; next}
  /^## / {sec=""; next}
  /^\|/ && sec != "" {
    n = split($0, c, "|")
    for (i in c) gsub(/^[ \t]+|[ \t]+$/, "", c[i])
    if (c[2] ~ /^-+$/ || c[2] == "文件" || c[2] == "条目") next
  }
  /^\|/ && sec == "wl" {
    # c[2]=文件 c[3]=行数 c[4]=拆分排期 c[5]=到期条件
    path = c[2]; gsub(/`/, "", path)
    expiry = c[5]
    if (expiry == "") { printf "WL-EXPIRY-MISSING %s（白名单缺「到期条件」列）\n", path; next }
    if (expiry ~ /^[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]$/) {
      if (expiry <= today) printf "WL-EXPIRED %s（豁免已于 %s 到期，请拆分或重新登记并给理由）\n", path, expiry
    } else if (expiry !~ /^批[123]$/) {
      printf "WL-BAD-EXPIRY %s（到期条件「%s」非法：只接受 YYYY-MM-DD 或 批1/批2/批3，不接受已完成阶段名）\n", path, expiry
    }
    next
  }
  /^\|/ && sec == "reg" {
    # c[2]=`id` c[3]=类型 c[4]=状态 c[5]=依据
    st = c[4]; why = c[5]
    if (st != "排期") next
    if (why ~ /到期/) {
      match(why, /[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]|批[0-9]+/)
      tok = substr(why, RSTART, RLENGTH)
      if (tok ~ /^[0-9]/ && tok <= today)
        printf "REG-EXPIRED %s（排期已于 %s 到期，请实现或重新排期）\n", c[2], tok
      else if (tok ~ /^批[0-9]+$/ && tok !~ /^批[123]$/)
        printf "REG-BAD-EXPIRY %s（批次「%s」不在批次集合 {批1,批2,批3}）\n", c[2], tok
    } else {
      printf "REG-NO-EXPIRY %s（排期依据未携带到期日期 YYYY-MM-DD 或批次 批1/批2/批3）\n", c[2]
    }
    if (c[3] == "endpoint") ep_sched++
    else if (c[3] == "event") ev_sched++
    next
  }
  END {
    if (ep_sched > 6) printf "REG-TOO-MANY endpoint 排期 %d 条（>6：排期不得成为第二类「不做」，请实现或改判）\n", ep_sched
    if (ev_sched > 6) printf "REG-TOO-MANY event 排期 %d 条（>6）\n", ev_sched
  }
' docs/COVERAGE.md > /tmp/check_d2.txt
d2_problems=$(grep -v '^$' /tmp/check_d2.txt || true)
rm -f /tmp/check_d2.txt
if [ -n "$d2_problems" ]; then
  echo "FAIL: 豁免到期条件检查未通过："
  echo "$d2_problems" | sed 's/^/  /'
  fail=1
else
  echo "OK: 白名单到期条件与登记表排期均合规（带日期或批次 批1/批2/批3，且未到期）"
fi

echo "== [e] 环境自检（B3：构建可复现） =="
# 1) java 主版本 ∈ [17,24]（Gradle 8.14 支持范围；25+ 会报 daemon 连接失败这种难懂错误）
java_ok=1
if command -v java >/dev/null 2>&1; then
  # B3：优先读 JAVA_HOME（与 Gradle daemon 实际使用的 JVM 一致），其次 PATH
  JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
  JAVA_BIN="${JAVA_BIN:-java}"
  jv=$("$JAVA_BIN" -version 2>&1 | head -1 | sed -n 's/.*version "\([0-9]*\).*/\1/p')
  if [ -z "$jv" ]; then
    echo "FAIL: 无法解析 java 版本（java -version 输出异常），请检查 JAVA_HOME。"
    java_ok=0
  elif [ "$jv" -lt 17 ] || [ "$jv" -gt 22 ]; then
    echo "FAIL: 默认 java 主版本为 $jv，超出 Gradle 8.14 支持范围 [17,24]（常见报错是 \"Could not connect to the Gradle daemon\"）。"
    echo "  处理：export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64（见 docs/ENV.md）；"
    echo "  工程已配置 jvmToolchain(21)，Gradle 会在 run 时自动定位 JDK 21，但守护进程仍按 JAVA_HOME 启动。"
    java_ok=0
  else
    echo "OK: java 主版本 $jv ∈ [17,24]"
  fi
else
  echo "FAIL: 未找到 java 命令，请安装 JDK 21 并设置 JAVA_HOME（见 docs/ENV.md）。"
  java_ok=0
fi
# 2) Android SDK：ANDROID_HOME 或 local.properties 的 sdk.dir 必须存在
sdk_dir=""
if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then
  sdk_dir="$ANDROID_HOME"
elif [ -f local.properties ]; then
  p=$(sed -n 's/^sdk\.dir=//p' local.properties | head -1)
  [ -n "$p" ] && [ -d "$p" ] && sdk_dir="$p"
fi
if [ -n "$sdk_dir" ]; then
  echo "OK: Android SDK 存在（$sdk_dir）"
else
  echo "FAIL: 未找到 Android SDK：请设置 ANDROID_HOME，或在 local.properties 写 sdk.dir=<SDK 路径>。"
  java_ok=0
fi
[ "$java_ok" -ne 1 ] && fail=1

echo "== [f] 提交信息纪律检查（B5：量化声明只由工具产出） =="
# 只扫最近一次提交信息本体（git log -1 --format=%B），不扫 WORKLOG/docs 里的历史行数描述。
# CHECK_COMMIT_MSG 环境变量可注入模拟提交信息自测（不真提交）。
commit_msg="${CHECK_COMMIT_MSG:-$(git log -1 --format=%B 2>/dev/null || true)}"
if [ -z "$commit_msg" ]; then
  echo "OK: 无提交信息可扫（空仓库/环境变量未设）"
else
  # 手写行数模式：`-199 行` / `+50 行` / `199 行` / `-199行`（数字紧跟可选正负号 + 可选空格 + 行）
  handwritten=$(printf '%s\n' "$commit_msg" | grep -nE -- '[-+]?[0-9]+ ?行' || true)
  if [ -n "$handwritten" ]; then
    echo "FAIL: 提交信息含手写行数声明（文档替代验证的微型复发）："
    printf '%s\n' "$handwritten" | sed 's/^/  /'
    echo "  处理：删掉手写数字，如需量化请引用 scripts/check.sh / wc -l 的实测值。"
    fail=1
  else
    echo "OK: 提交信息无手写行数声明"
  fi
fi

echo "== [g] 图标原生度门禁（U2：禁止 Material icons 回流） =="
# 图标唯一来源是 res/drawable/ic_dsh_*.xml（原生 dist Vw 注册表转制）+ ui/icons/IconMap.kt。
# 注释里出现该字符串不算引用（如 IconMap.kt 头注释），只拦 import 与代码引用。
mat_refs=$(grep -rn "androidx.compose.material.icons" app/src/main/java --include='*.kt' \
  | grep -vE '^\S+:[0-9]+:\s*(//|\*|/\*)' || true)
if [ -n "$mat_refs" ]; then
  echo "FAIL: app/src/main/java 出现 androidx.compose.material.icons 引用（U2 门禁）："
  printf '%s\n' "$mat_refs" | sed 's/^/  /'
  echo "  处理：改走 ui/icons/IconMap.kt 的 ic_dsh_* 原生图标；确需例外先登记 docs/COVERAGE.md。"
  fail=1
else
  echo "OK: 无 Material icons 引用"
fi

if [ "$fail" -ne 0 ]; then
  echo "== check.sh: FAIL =="
  exit 1
fi
echo "== check.sh: ALL PASS =="
