#!/bin/bash
# Rebuild libretro cores for Android 2.3 / armeabi-v7a. Sources: github.com/libretro/{libretro-fceumm,snes9x2005,gpsp}
# Local patches:
#  - gpsp/jni/Android.mk drops -nostdlib++ (unsupported by NDK r15c clang).
#  - snes9x2005/jni/Android.mk: LOCAL_ARM_MODE arm + -O3 (NDK default is Thumb -Os; ~3% faster fast-forward).
#    Tried the same for fceumm: no gain on the Scorpion (Thumb -Os was as fast), so fceumm stays default.
#  - libretro-fceumm/src/drivers/libretro/libretro.c retro_run(): skip the palette blit (video_cb(NULL))
#    when the frontend reports video disabled via GET_AUDIO_VIDEO_ENABLE (fast-forward hidden frames).
set -e
cd "$(dirname "$0")"
source ../toolchain/env.sh
ARGS="APP_ABI=armeabi-v7a APP_PLATFORM=android-9"
"$NDK/ndk-build" -j8 -C libretro-fceumm/jni $ARGS
"$NDK/ndk-build" -j8 -C snes9x2005/jni $ARGS
"$NDK/ndk-build" -j8 -C gpsp/jni $ARGS NDK_TOOLCHAIN_VERSION=clang APP_CPPFLAGS=-std=gnu++11
