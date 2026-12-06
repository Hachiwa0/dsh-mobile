#!/usr/bin/env bash
# T3.3：本地质量门检查（无需构建，秒级）。
#  a) data/domain 层空 catch 应为空（允许带 "intentional" 标记注释的）；
#  b) app/src 下禁止 Channel.UNLIMITED；
#  c) git 追踪文件里不得出现敏感文件（keystore|jks|token|secret|apk）；
#  d) app/src/main/java 下 .kt 单文件 ≤600 行（docs/COVERAGE.md 白名单豁免，5.3）。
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
sensitive=$(git ls-files 2>/dev/null | grep -iE '(keystore|\.jks|\.apk$|token|secret)' | grep -v 'keystore.properties.example' || true)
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

if [ "$fail" -ne 0 ]; then
  echo "== check.sh: FAIL =="
  exit 1
fi
echo "== check.sh: ALL PASS =="
