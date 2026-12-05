#!/usr/bin/env bash
# 不依赖 Gradle 的最小构建：aapt2 -> javac -> d8 -> zipalign -> apksigner
set -euo pipefail

export JAVA_HOME=/home/user/build/jdk21
export PATH="$JAVA_HOME/bin:$PATH"

SDK=/home/user/build/sdk
BT="$SDK/android-15"
ANDROID_JAR="$SDK/android-35/android.jar"
PROJ="$(cd "$(dirname "$0")" && pwd)"
cd "$PROJ"

rm -rf build
mkdir -p build/classes build/gen build/dex

echo "[1/6] aapt2 compile"
"$BT/aapt2" compile --dir res -o build/res.zip

echo "[2/6] aapt2 link"
"$BT/aapt2" link \
    -o build/unsigned.apk \
    -I "$ANDROID_JAR" \
    --manifest AndroidManifest.xml \
    --java build/gen \
    --min-sdk-version 26 \
    --target-sdk-version 35 \
    build/res.zip

echo "[3/6] javac"
find src build/gen -name '*.java' > build/sources.txt
javac --release 11 -Xlint:-options -cp "$ANDROID_JAR" -encoding UTF-8 \
    -d build/classes @"build/sources.txt"

echo "[4/6] d8"
find build/classes -name '*.class' > build/classes.txt
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output build/dex $(cat build/classes.txt)

echo "[5/6] package"
cp build/unsigned.apk build/unaligned.apk
( cd build/dex && zip -q ../unaligned.apk classes.dex )
"$BT/zipalign" -f -p 4 build/unaligned.apk build/aligned.apk

echo "[6/6] sign"
if [ ! -f gupdate-release.jks ]; then
    keytool -genkeypair -keystore gupdate-release.jks -alias gupdate -keyalg RSA -keysize 3072 \
        -validity 10000 -storepass gupdate2026 -keypass gupdate2026 \
        -dname "CN=G-Update, OU=Release, O=G-Update, C=CN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks gupdate-release.jks --ks-pass pass:gupdate2026 --key-pass pass:gupdate2026 \
    --min-sdk-version 26 --out G-Update-1.12.4.apk build/aligned.apk
"$BT/apksigner" verify --min-sdk-version 26 G-Update-1.12.4.apk

ls -lh G-Update-1.12.4.apk
echo "OK"