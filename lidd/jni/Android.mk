LOCAL_PATH := $(call my-dir)
include $(CLEAR_VARS)
LOCAL_MODULE    := crossbar-lidd
LOCAL_SRC_FILES := lidd.c
LOCAL_CFLAGS    := -O2 -Wall
LOCAL_LDLIBS    := -llog
include $(BUILD_EXECUTABLE)
