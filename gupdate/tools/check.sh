#!/usr/bin/env bash
# 一次跑完本地能跑的所有守门：结构规则 → 单文件行数 → 纯逻辑测试 → 构建。
set -euo pipefail
PROJ="$(cd "$(dirname "$0")/.." && pwd)"
cd "$PROJ"
python3 tools/rules.py
python3 tools/size-check.py
bash test/run.sh
JAVA_HOME="${JAVA_HOME:-/home/user/build/jdk21}" \
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-/home/user/build/sdk}" ./build.sh
