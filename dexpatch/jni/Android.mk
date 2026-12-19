LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE    := crossbar-dexpatch
LOCAL_SRC_FILES := dexpatch.c
LOCAL_CFLAGS    := -O2 -Wall
LOCAL_LDLIBS    := -lz
include $(BUILD_EXECUTABLE)
