#!/usr/bin/env bash
# 日常构建：只封装 gradle，不含任何个人环境参数（本机网络问题见 docs/ENV.md）
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug "$@"
