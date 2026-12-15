#!/usr/bin/env bash
# Builds and signs the OpenGDroid APK.
#
# Requires: cargo, NDK r27c, JDK 21, build-tools (aapt2/d8/apksigner/zipalign)
# and an android.jar. Paths are read from the environment so the script works
# on any machine; see android/README.md.
set -euo pipefail

cd "$(dirname "$0")"

: "${JAVA_HOME:?set JAVA_HOME to a JDK 21 install}"
: "${ANDROID_JAR:?set ANDROID_JAR to a platform android.jar}"
: "${BUILD_TOOLS:?set BUILD_TOOLS to a build-tools directory}"

AAPT2="$BUILD_TOOLS/aapt2.exe"
ZIPALIGN="$BUILD_TOOLS/zipalign.exe"
D8_JAR="$BUILD_TOOLS/lib/d8.jar"
APKSIGNER_JAR="$BUILD_TOOLS/lib/apksigner.jar"
NDK_BIN="${NDK_BIN:?set NDK_BIN to the NDK toolchain bin directory}"

MIN_SDK=26
TARGET_SDK=32

# ABI to build for. One per APK: the Rust core is linked per target and the
# engine modules are borrowed or downloaded per ABI, so a fat APK would only
# document the mismatch. Default keeps the arm64 build the same as before.
ABI="${ABI:-arm64-v8a}"
case "$ABI" in
    arm64-v8a) RUST_TARGET=aarch64-linux-android ;;
    armeabi-v7a) RUST_TARGET=armv7-linux-androideabi ;;
    x86_64) RUST_TARGET=x86_64-linux-android ;;
    *) echo "unsupported ABI: $ABI (arm64-v8a, armeabi-v7a, x86_64)" >&2; exit 2 ;;
esac

LIBS_DIR="../target/$RUST_TARGET/release"
SO="$LIBS_DIR/libopengdroid.so"

echo "==> building native library ($ABI -> $RUST_TARGET)"
( cd .. && cargo build --release --target "$RUST_TARGET" )
test -f "$SO"

echo "==> compiling java"
rm -rf build
mkdir -p "build/classes" "build/sdlclasses" "build/dex" "build/lib/$ABI"
# --release 8: d8 3.3.20 in build-tools android-13 rejects the NestHost attribute
# that newer javac emits for nested classes.
AJ_WIN="$(cygpath -w "$ANDROID_JAR" 2>/dev/null || echo "$ANDROID_JAR")"
# The SDL layer is compiled only to resolve our subclasses' supertypes; its
# bytecode ships from sdl-smali, so these classes are never dexed.
"$JAVA_HOME/bin/javac" --release 8 -encoding UTF-8 -cp "$AJ_WIN" \
    -d build/sdlclasses sdl/org/libsdl/app/*.java
"$JAVA_HOME/bin/javac" --release 8 -encoding UTF-8 -cp "$AJ_WIN;build/sdlclasses" \
    -d build/classes app/MainActivity.java app/GameActivity.java app/SettingsActivity.java app/LocalizationActivity.java app/AddonsActivity.java app/EngineLibraries.java app/Skin.java Core.java

echo "==> dexing app classes"
# Only our own classes go through d8: the same build-tools release crashes with
# an internal NPE on any anonymous class compiled by a modern javac.
"$JAVA_HOME/bin/java" -cp "$(cygpath -w "$D8_JAR" 2>/dev/null || echo "$D8_JAR")" com.android.tools.r8.D8 \
    --min-api "$MIN_SDK" --lib "$(cygpath -w "$ANDROID_JAR" 2>/dev/null || echo "$ANDROID_JAR")" \
    --output build/dex \
    $(find build/classes -name '*.class')

echo "==> assembling SDL layer from smali"
# The SDL Java layer is taken verbatim from the original APK's bytecode rather
# than recompiled: it is the exact code the engine was built against, and it
# dodges the d8 crash above. Sources in sdl/ document the same classes.
: "${SMALI_JAR:?set SMALI_JAR to a smali jar}"
"$JAVA_HOME/bin/java" -jar "$(cygpath -w "$SMALI_JAR" 2>/dev/null || echo "$SMALI_JAR")" \
    a sdl-smali -o build/dex/classes2.dex
test -f build/dex/classes2.dex

echo "==> linking resources"
# -A assets: the engine's runtime package (lua/, materials/, shaders/) ships as
# assets/runtime.zip and is unpacked into filesDir on first launch. Without it the
# menu Lua realm loads with 3 roots instead of 4 and the menu renders black.
"$AAPT2" link -o build/base.apk --manifest app/AndroidManifest.xml \
    -I "$(cygpath -w "$ANDROID_JAR" 2>/dev/null || echo "$ANDROID_JAR")" \
    -A assets \
    --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
    --version-code 1 --version-name 0.1.0

echo "==> packaging"
cp "$SO" "build/lib/$ABI/"
python - "$(cygpath -w "$(pwd)/build")" "$ABI" <<'PY'
import shutil, sys, zipfile, pathlib
build = pathlib.Path(sys.argv[1])
abi = sys.argv[2]
shutil.copyfile(build / "base.apk", build / "app-unsigned.apk")
with zipfile.ZipFile(build / "app-unsigned.apk", "a", zipfile.ZIP_DEFLATED) as z:
    z.write(build / "dex/classes.dex", "classes.dex")
    z.write(build / "dex/classes2.dex", "classes2.dex")
    z.write(build / f"lib/{abi}/libopengdroid.so", f"lib/{abi}/libopengdroid.so")
PY

echo "==> aligning"
"$ZIPALIGN" -p -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "==> signing"
"$JAVA_HOME/bin/java" -jar "$(cygpath -w "$APKSIGNER_JAR" 2>/dev/null || echo "$APKSIGNER_JAR")" sign \
    --ks opengdroid.jks --ks-pass pass:opengdroid --key-pass pass:opengdroid \
    --ks-key-alias opengdroid --min-sdk-version "$MIN_SDK" \
    --out build/app-signed.apk build/app-aligned.apk

echo "==> done: $(pwd)/build/app-signed.apk"
