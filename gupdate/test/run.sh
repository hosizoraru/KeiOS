#!/usr/bin/env bash
# 纯逻辑测试：不需要 Android SDK，只要有 JDK。
# 编译 VersionCompare / StarClassifier / StarCandidate / RepoLink / Merge + Tests，然后跑 main。
set -euo pipefail

JAVA_HOME="${JAVA_HOME:-/home/user/build/jdk21}"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"

PROJ="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -d "$OUT" \
    "$PROJ/src/com/gupdate/app/VersionCompare.java" \
    "$PROJ/src/com/gupdate/app/StarCandidate.java" \
    "$PROJ/src/com/gupdate/app/StarClassifier.java" \
    "$PROJ/src/com/gupdate/app/RepoLink.java" \
    "$PROJ/src/com/gupdate/app/Merge.java" \
    "$PROJ/test/com/gupdate/app/Tests.java"

java -cp "$OUT" com.gupdate.app.Tests