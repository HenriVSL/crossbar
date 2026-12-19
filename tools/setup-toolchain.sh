#!/bin/bash
# Download the legacy toolchain needed for Android 2.3 (API 10): NDK r15c + the API 10 android.jar.
# Also needs a current Android SDK build-tools (aapt, d8, zipalign, apksigner) in $BT (default below)
# and a JDK. Result: toolchain/ with env.sh (sourced by build.sh).
set -e
cd "$(dirname "$0")/.."
TC=$PWD/toolchain
mkdir -p "$TC/dl-ndk" "$TC/dl-platform" "$TC/compat-libs"
if [ ! -d "$TC/dl-ndk/android-ndk-r15c" ]; then
    curl -L -o "$TC/dl-ndk/ndk.zip" https://dl.google.com/android/repository/android-ndk-r15c-linux-x86_64.zip
    (cd "$TC/dl-ndk" && unzip -q ndk.zip && rm ndk.zip)
fi
if [ ! -f "$TC/dl-platform/android-2.3.3_r02-linux/android.jar" ]; then
    curl -L -o "$TC/dl-platform/p.zip" https://dl.google.com/android/repository/android-2.3.3_r02.zip
    (cd "$TC/dl-platform" && unzip -q p.zip && rm p.zip)
fi
# NDK r15c's clang links against libncurses.so.5, which current distros no longer ship.
for l in libncurses.so.5 libtinfo.so.5; do
    [ -e "$TC/compat-libs/$l" ] || ln -s /usr/lib/libncursesw.so.6 "$TC/compat-libs/$l"
done
cat > "$TC/env.sh" <<ENV
# Source this before building: legacy toolchain for Android 2.3 (API 10, armeabi-v7a)
TC=$TC
export NDK=\$TC/dl-ndk/android-ndk-r15c
export LD_LIBRARY_PATH=\$TC/compat-libs\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}
export ANDROID_JAR=\$TC/dl-platform/android-2.3.3_r02-linux/android.jar
export BT=\${BT:-\$HOME/Android/Sdk/build-tools/37.0.0}
ENV
echo "toolchain ready: $TC"
