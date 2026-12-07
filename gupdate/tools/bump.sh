#!/usr/bin/env bash
# 升版本：只改 AndroidManifest.xml 里的 versionName 和 versionCode（后者自增 1）。
# 用法（在 gupdate/ 下）：bash tools/bump.sh 1.13.20
set -euo pipefail

cd "$(dirname "$0")/.."
VERSION="${1:-}"

if [ -z "$VERSION" ]; then
    echo "用法: bash tools/bump.sh <versionName>，例如 1.13.20" >&2
    exit 2
fi
if ! echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "版本号要写成 x.y.z：$VERSION" >&2
    exit 2
fi

MANIFEST=AndroidManifest.xml
CURRENT_CODE="$(grep -oE 'android:versionCode="[0-9]+"' "$MANIFEST" | grep -oE '[0-9]+' | head -1)"
if [ -z "$CURRENT_CODE" ]; then
    echo "AndroidManifest.xml 里找不到 versionCode" >&2
    exit 1
fi
NEXT_CODE=$((CURRENT_CODE + 1))

sed -i -E "s/android:versionName=\"[^\"]*\"/android:versionName=\"$VERSION\"/" "$MANIFEST"
sed -i -E "s/android:versionCode=\"[0-9]+\"/android:versionCode=\"$NEXT_CODE\"/" "$MANIFEST"

echo "版本 $VERSION / vc$NEXT_CODE"
grep -nE 'android:version(Name|Code)' "$MANIFEST"