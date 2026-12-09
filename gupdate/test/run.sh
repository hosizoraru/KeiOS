#!/usr/bin/env bash
# 纯逻辑测试：不需要 Android SDK，只要有 JDK。
# 编译 VersionCompare / StarClassifier / StarCandidate / RepoLink / Merge / ReleaseText /
# DiscoverRank + Tests，然后跑 main。
set -euo pipefail

# 本机用固定的 JDK；CI 上没这个目录，就退回到 runner 自带的 javac。
if [ -z "${JAVA_HOME:-}" ] && [ -d /home/user/build/jdk21 ]; then
    JAVA_HOME=/home/user/build/jdk21
fi
if [ -n "${JAVA_HOME:-}" ]; then
    export JAVA_HOME
    export PATH="$JAVA_HOME/bin:$PATH"
fi

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -d "$OUT" \
    "$PROJ/src/com/gupdate/app/VersionCompare.java" \
    "$PROJ/src/com/gupdate/app/StarCandidate.java" \
    "$PROJ/src/com/gupdate/app/StarClassifier.java" \
    "$PROJ/src/com/gupdate/app/RepoLink.java" \
    "$PROJ/src/com/gupdate/app/Merge.java" \
    "$PROJ/src/com/gupdate/app/ReleaseText.java" \
    "$PROJ/src/com/gupdate/app/DiscoverRank.java" \
    "$PROJ/test/com/gupdate/app/Tests.java"

java -cp "$OUT" com.gupdate.app.Tests