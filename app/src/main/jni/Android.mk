LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE := clankcord

LOCAL_C_INCLUDES := $(LOCAL_PATH)/clay $(LOCAL_PATH)/stb

LOCAL_SRC_FILES := clay_impl.c renderer.c ui.c bridge.c

LOCAL_CFLAGS := -O2 -std=gnu99

LOCAL_LDLIBS := -lGLESv1_CM -llog -ljnigraphics

include $(BUILD_SHARED_LIBRARY)
