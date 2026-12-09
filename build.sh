#!/usr/bin/env bash
# Yuanjia command-line build (Linux/bash port of build.ps1).
# No Gradle and no third-party libraries. Requires ANDROID_HOME, a JDK, and SDK build-tools.
# Usage: ./build.sh
#        ./build.sh --install
#        ./build.sh --release
#        ./build.sh --release --install

set -euo pipefail

INSTALL=0
RELEASE=0
for arg in "$@"; do
    case "$arg" in
        --install|-Install) INSTALL=1 ;;
        --release|-Release) RELEASE=1 ;;
        *) echo "Unknown argument: $arg" >&2; exit 1 ;;
    esac
done

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
    echo "ANDROID_HOME is not set." >&2
    exit 1
fi

BUILD_TOOLS_ROOT="$SDK/build-tools"
# Same as: Get-ChildItem $BuildToolsRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
BUILD_TOOLS="$(find "$BUILD_TOOLS_ROOT" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | LC_ALL=C sort -r | awk 'NR==1')"
if [ -z "$BUILD_TOOLS" ]; then
    echo "No build-tools under $BUILD_TOOLS_ROOT" >&2
    exit 1
fi

PLATFORM_ROOT="$SDK/platforms"
# Same as: sort by the numeric part of the name, descending
PLATFORM="$(find "$PLATFORM_ROOT" -mindepth 1 -maxdepth 1 -type d -name 'android-*' 2>/dev/null |
    awk -F/ '{ n=$NF; gsub(/[^0-9]/, "", n); print n "\t" $0 }' | sort -k1,1nr | awk -F'\t' 'NR==1 {print $2}')"
if [ -z "$PLATFORM" ]; then
    echo "No platforms under $PLATFORM_ROOT" >&2
    exit 1
fi
ANDROID_JAR="$PLATFORM/android.jar"
API="$(basename "$PLATFORM" | tr -cd '0-9')"

resolve_tool() {
    local name="$1"
    if [ -e "$BUILD_TOOLS/$name" ]; then
        echo "$BUILD_TOOLS/$name"
    else
        echo "Missing $name in $BUILD_TOOLS" >&2
        exit 1
    fi
}

AAPT2="$(resolve_tool aapt2)"
D8="$(resolve_tool d8)"
ZIPALIGN="$(resolve_tool zipalign)"
APKSIGNER="$(resolve_tool apksigner)"

BUILD="$ROOT/build"
rm -rf "$BUILD"
mkdir -p "$BUILD"

echo "sdk        $SDK"
echo "build-tools $BUILD_TOOLS"
echo "platform   $(basename "$PLATFORM")"

"$AAPT2" compile --dir "$ROOT/app/res" -o "$BUILD/res.zip"

"$AAPT2" link \
    -o "$BUILD/unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$ROOT/app/AndroidManifest.xml" \
    --java "$BUILD/gen" \
    --min-sdk-version 26 \
    --target-sdk-version 35 \
    --compile-sdk-version-code "$API" \
    --compile-sdk-version-name "$API" \
    -A "$ROOT/app/assets" \
    "$BUILD/res.zip"

CLASSES="$BUILD/classes"
mkdir -p "$CLASSES"
mapfile -t SOURCES < <(find "$ROOT/app/src" "$BUILD/gen" -type f -name '*.java' | LC_ALL=C sort)
javac --release 17 -encoding UTF-8 -classpath "$ANDROID_JAR" -d "$CLASSES" "${SOURCES[@]}"

mapfile -t CLASS_FILES < <(find "$CLASSES" -type f -name '*.class' | LC_ALL=C sort)
DEX="$BUILD/dex"
mkdir -p "$DEX"
if [ "$RELEASE" -eq 1 ]; then D8_MODE="--release"; else D8_MODE="--debug"; fi
echo "dex        $D8_MODE"
"$D8" "$D8_MODE" --min-api 26 --lib "$ANDROID_JAR" --output "$DEX" "${CLASS_FILES[@]}"

( cd "$DEX" && jar uf "$BUILD/unsigned.apk" classes.dex )

"$ZIPALIGN" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

if [ "$RELEASE" -eq 1 ]; then
    KEYSTORE="$ROOT/release.keystore"
    KEY_ALIAS="release"
    KEY_DNAME="CN=Yuanjia,O=Yuanjia,C=US"
else
    KEYSTORE="$ROOT/debug.keystore"
    KEY_ALIAS="androiddebugkey"
    KEY_DNAME="CN=Android Debug,O=Android,C=US"
fi
if [ "$RELEASE" -eq 1 ]; then
    # Release signing password comes from the environment, never from the repo.
    KEY_PASS="${RELEASE_KEYSTORE_PASSWORD:-}"
    if [ -z "$KEY_PASS" ]; then
        echo "RELEASE_KEYSTORE_PASSWORD is not set." >&2
        exit 1
    fi
else
    KEY_PASS="android"
fi
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KEY_PASS" -keypass "$KEY_PASS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname "$KEY_DNAME"
fi
echo "sign       $KEY_ALIAS  $(basename "$KEYSTORE")"

if [ "$RELEASE" -eq 1 ]; then APK_NAME="yuanjia-release.apk"; else APK_NAME="yuanjia-debug.apk"; fi
APK="$BUILD/$APK_NAME"
"$APKSIGNER" sign --ks "$KEYSTORE" --ks-pass "pass:$KEY_PASS" --key-pass "pass:$KEY_PASS" --ks-key-alias "$KEY_ALIAS" --out "$APK" "$BUILD/aligned.apk"

SIZE="$(stat -c %s "$APK")"
echo "apk        $APK  ($SIZE bytes)"

if [ "$INSTALL" -eq 1 ]; then
    "$SDK/platform-tools/adb" install -r "$APK"
fi
