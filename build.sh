#!/bin/bash
# CrossBar build: no Gradle. Targets Android 2.3 (API 10), armeabi-v7a.
#
#   ./build.sh                 build out/crossbar.apk  (package org.crossbar.launcher)
#   ./build.sh install         build + adb install -r
#   PKG_SUFFIX=dev ./build.sh  build as org.crossbar.launcher.dev (side-by-side test install)
#   SKIP_NDK=1 ./build.sh      skip ndk-build (Java-only change)
#   OUT=out-foo ./build.sh     use a different output dir (parallel builds)
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$PWD
source "$ROOT/toolchain/env.sh"

OUT=${OUT:-out}
OUT=$ROOT/$OUT
PKG=org.crossbar.launcher
APKNAME=crossbar
RENAME=()
if [ -n "${PKG_SUFFIX:-}" ]; then
    RENAME=(--rename-manifest-package "$PKG.$PKG_SUFFIX")
    APKNAME=crossbar-$PKG_SUFFIX
fi

rm -rf "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/stage"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/stage/lib/armeabi-v7a"

# 1. native frontend
if [ -z "${SKIP_NDK:-}" ]; then
    "$NDK/ndk-build" -j8 -C "$ROOT/jni" \
        NDK_PROJECT_PATH="$ROOT" APP_BUILD_SCRIPT="$ROOT/jni/Android.mk" \
        NDK_APPLICATION_MK="$ROOT/jni/Application.mk" \
        NDK_OUT="$OUT/ndk-obj" NDK_LIBS_OUT="$OUT/ndk-libs" >"$OUT/ndk.log" 2>&1 \
        || { cat "$OUT/ndk.log"; echo "ndk-build FAILED"; exit 1; }
fi
cp "$OUT"/ndk-libs/armeabi-v7a/*.so "$OUT/stage/lib/armeabi-v7a/"

# root helpers for the device (not in the APK): slide sleep/wake daemon + framework patcher
if [ -z "${SKIP_NDK:-}" ]; then
    for t in lidd dexpatch; do
        "$NDK/ndk-build" -C "$ROOT/$t/jni" NDK_PROJECT_PATH="$ROOT/$t" NDK_OUT="$OUT/$t-obj" \
            NDK_LIBS_OUT="$OUT/$t-bin" >"$OUT/$t.log" 2>&1 || { cat "$OUT/$t.log"; echo "$t FAILED"; exit 1; }
        mkdir -p "$OUT/bin" && cp "$OUT/$t-bin/armeabi-v7a/crossbar-$t" "$OUT/bin/"
    done
fi

# 2. libretro cores (built separately: cores/fetch-cores.sh, then cores/build-cores.sh)
cp cores/libretro-fceumm/libs/armeabi-v7a/libretro.so "$OUT/stage/lib/armeabi-v7a/libcore_fceumm.so"
cp cores/snes9x2005/libs/armeabi-v7a/libretro.so      "$OUT/stage/lib/armeabi-v7a/libcore_snes9x2005.so"
cp cores/gpsp/libs/armeabi-v7a/libretro.so            "$OUT/stage/lib/armeabi-v7a/libcore_gpsp.so"

# 3. resources -> R.java
"$BT/aapt" package -f -m -J "$OUT/gen" -M app/AndroidManifest.xml -S app/res -I "$ANDROID_JAR" "${RENAME[@]}"

# 4. java -> class (Java 8 language level, API-10 bootclasspath)
find app/src "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 \
    -bootclasspath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt"

# 5. class -> dex
"$BT/d8" --release --min-api 10 --lib "$ANDROID_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
cp "$OUT/dex/classes.dex" "$OUT/stage/"

# 6. package (signing key is created on first build; keep it to be able to update installs)
if [ ! -f "$ROOT/crossbar.keystore" ]; then
    keytool -genkeypair -keystore "$ROOT/crossbar.keystore" -storepass crossbar -keypass crossbar \
        -alias crossbar -keyalg RSA -keysize 2048 -validity 20000 -dname "CN=CrossBar" >/dev/null
fi
"$BT/aapt" package -f -M app/AndroidManifest.xml -S app/res -I "$ANDROID_JAR" "${RENAME[@]}" \
    -F "$OUT/unsigned.apk"
( cd "$OUT/stage" && "$BT/aapt" add -0 so "$OUT/unsigned.apk" classes.dex lib/armeabi-v7a/*.so >/dev/null )
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$ROOT/crossbar.keystore" --ks-pass pass:crossbar --key-pass pass:crossbar \
    --min-sdk-version 10 --v2-signing-enabled false --v3-signing-enabled false \
    --out "$OUT/$APKNAME.apk" "$OUT/aligned.apk"
rm -f "$OUT/unsigned.apk" "$OUT/aligned.apk"
echo "BUILT $OUT/$APKNAME.apk ($(du -h "$OUT/$APKNAME.apk" | cut -f1))"

if [ "${1:-}" = "install" ]; then
    adb install -r "$OUT/$APKNAME.apk"
fi
