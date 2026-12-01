#!/usr/bin/env bash
set -euo pipefail

MODULE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
if [ ! -d "$ANDROID_HOME" ]; then
    echo "ANDROID_HOME not found: $ANDROID_HOME" >&2
    exit 1
fi

BT_DIR=""
for d in $(ls -1d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V -r); do
    if [ -x "$d/aapt2" ] && [ -f "$d/lib/d8.jar" ] && [ -f "$d/lib/apksigner.jar" ] && [ -x "$d/zipalign" ]; then
        BT_DIR="$d"
        break
    fi
done
if [ -z "$BT_DIR" ]; then
    echo "No usable Android build-tools found under $ANDROID_HOME/build-tools" >&2
    exit 1
fi

PLATFORM_JAR=""
for p in $(ls -1d "$ANDROID_HOME"/platforms/android-* 2>/dev/null | sort -V -r); do
    if [ -f "$p/android.jar" ]; then
        PLATFORM_JAR="$p/android.jar"
        break
    fi
done
if [ -z "$PLATFORM_JAR" ]; then
    echo "No android.jar found under $ANDROID_HOME/platforms" >&2
    exit 1
fi

API_JAR="$MODULE_DIR/libs/api-82.jar"
if [ ! -f "$API_JAR" ]; then
    echo "Missing Xposed API stub: $API_JAR" >&2
    exit 1
fi

VERSION_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MODULE_DIR/AndroidManifest.xml" | head -n 1)"
VERSION_NAME="${VERSION_NAME:-1.0.0}"

BUILD_DIR="$MODULE_DIR/build"
DIST_DIR="$MODULE_DIR/dist"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$BUILD_DIR/stage" "$DIST_DIR"

echo "Using build-tools: $BT_DIR"
echo "Using platform:    $PLATFORM_JAR"

echo "=== aapt2 compile ==="
"$BT_DIR/aapt2" compile --dir "$MODULE_DIR/res" -o "$BUILD_DIR/res.zip"

echo "=== aapt2 link ==="
"$BT_DIR/aapt2" link \
    -o "$BUILD_DIR/base.apk" \
    -I "$PLATFORM_JAR" \
    --manifest "$MODULE_DIR/AndroidManifest.xml" \
    --java "$BUILD_DIR/gen" \
    -A "$MODULE_DIR/assets" \
    --min-sdk-version 32 \
    --target-sdk-version 36 \
    "$BUILD_DIR/res.zip"

echo "=== javac ==="
find "$MODULE_DIR/java" "$BUILD_DIR/gen" -type f -name '*.java' | sort > "$BUILD_DIR/sources.txt"
javac \
    -source 8 -target 8 -Xlint:-options -nowarn \
    -encoding UTF-8 \
    -cp "$PLATFORM_JAR:$API_JAR" \
    -d "$BUILD_DIR/classes" \
    "@$BUILD_DIR/sources.txt"

echo "=== d8 ==="
jar --create --file "$BUILD_DIR/classes.jar" -C "$BUILD_DIR/classes" .
java -cp "$BT_DIR/lib/d8.jar" com.android.tools.r8.D8 \
    --release --min-api 32 --lib "$PLATFORM_JAR" \
    --output "$BUILD_DIR/dex" \
    "$BUILD_DIR/classes.jar"

echo "=== merge classes.dex ==="
cp "$BUILD_DIR/dex/classes.dex" "$BUILD_DIR/stage/classes.dex"
python3 "$MODULE_DIR/tools/merge.py" \
    "$BUILD_DIR/base.apk" \
    "$BUILD_DIR/unsigned.apk" \
    "$BUILD_DIR/stage/classes.dex"

echo "=== zipalign ==="
"$BT_DIR/zipalign" -p -f 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "=== apksigner ==="
KS_PATH="${KEYSTORE_PATH:-}"
KS_PASS="${KEYSTORE_PASS:-xlikes123}"
KS_ALIAS="${KEY_ALIAS:-xlikes}"
KS_KEY_PASS="${KEY_PASS:-$KS_PASS}"

if [ -z "$KS_PATH" ] || [ ! -f "$KS_PATH" ]; then
    KS_PATH="$BUILD_DIR/ci.jks"
    keytool -genkeypair -keystore "$KS_PATH" -alias "$KS_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KS_PASS" -keypass "$KS_KEY_PASS" \
        -dname "CN=XLikesSync, O=CI, C=CN"
fi

OUT_APK="$DIST_DIR/xlikessync-$VERSION_NAME.apk"
java -jar "$BT_DIR/lib/apksigner.jar" sign \
    --ks "$KS_PATH" --ks-key-alias "$KS_ALIAS" \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_KEY_PASS" \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT_APK" \
    "$BUILD_DIR/aligned.apk"

java -jar "$BT_DIR/lib/apksigner.jar" verify --print-certs "$OUT_APK" | head -n 4
echo "BUILD OK -> $OUT_APK"
