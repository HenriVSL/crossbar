LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE    := crossbar
LOCAL_SRC_FILES := frontend.c
LOCAL_CFLAGS    := -O2 -Wall -std=gnu99
LOCAL_LDLIBS    := -llog -ldl -lGLESv2 -lOpenSLES -lm
LOCAL_ARM_MODE  := arm
include $(BUILD_SHARED_LIBRARY)
