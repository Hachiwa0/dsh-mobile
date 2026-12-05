#!/usr/bin/env bash
# 本地等价命令：与 CI 相同的检查（构建 + 测试 + 未签名 release 包）
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon testDebugUnitTest assembleDebug lintDebug
./gradlew --no-daemon assembleRelease -PallowUnsignedRelease=true
