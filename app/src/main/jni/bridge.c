/**
 * JNI bridge between the Java UI host and the Clay UI.
 *
 * Java pushes a chat snapshot (plain strings, no JSON parsing in C) and C
 * emits UI events back through ClayBridge.uiEvent. All entry points that
 * touch shared state lock the state mutex.
 */
#include "common.h"

#include <android/log.h>
#include <jni.h>
#include <malloc.h>
#include <string.h>

#define LOG_TAG "ClankcordNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static JavaVM *g_vm = NULL;
static jclass g_bridgeClass = NULL;
static jmethodID g_uiEventMethod = NULL;

CC_State cc_state;

static char *copyJString(JNIEnv *env, jstring str, Clay_String *out) {
    const char *utf = NULL;
    char *owned = NULL;

    if (str != NULL) {
        utf = (*env)->GetStringUTFChars(env, str, NULL);
    }

    if (utf != NULL) {
        size_t len = strlen(utf);
        owned = (char *) malloc(len + 1);
        if (owned != NULL) {
            memcpy(owned, utf, len + 1);
            out->isStaticallyAllocated = false;
            out->length = (int32_t) len;
            out->chars = owned;
        }
        (*env)->ReleaseStringUTFChars(env, str, utf);
    }

    if (owned == NULL) {
        out->isStaticallyAllocated = false;
        out->length = 0;
        out->chars = "";
    }

    return owned;
}

static void freeMessageStrings(CC_Message *message) {
    free((void *) message->author.chars);
    free((void *) message->time.chars);
    free((void *) message->content.chars);
    free((void *) message->reactions.chars);
    message->author.chars = "";
    message->time.chars = "";
    message->content.chars = "";
    message->reactions.chars = "";
    message->author.length = 0;
    message->time.length = 0;
    message->content.length = 0;
    message->reactions.length = 0;
    message->reactionCount = 0;
}

void CC_EmitEvent(int type, int a, int b, const char *value) {
    if (g_vm == NULL || g_bridgeClass == NULL || g_uiEventMethod == NULL) return;

    JNIEnv *env = NULL;
    int attached = 0;

    if ((*g_vm)->GetEnv(g_vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) {
            return;
        }
        attached = 1;
    }

    jstring str = (value != NULL) ? (*env)->NewStringUTF(env, value) : NULL;
    (*env)->CallStaticVoidMethod(env, g_bridgeClass, g_uiEventMethod,
        (jint) type, (jint) a, (jint) b, str);

    if (str != NULL) {
        (*env)->DeleteLocalRef(env, str);
    }

    if (attached) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_vm = vm;

    memset(&cc_state, 0, sizeof(cc_state));
    // An empty chat starts out "at the bottom" so the first snapshot scrolls
    cc_state.wasAtBottom = 1;
    pthread_mutex_init(&cc_state.lock, NULL);

    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeInit(JNIEnv *env, jclass clazz,
    jint width, jint height, jfloat density, jobjectArray fontPaths) {
    LOGI("nativeInit %dx%d density %d.%02d", width, height,
        (int) density, (int) (density * 100) % 100);

    // Cache the bridge class and the uiEvent upcall method
    jclass bridgeClass = (*env)->FindClass(env, "fi/gtrxac/discord/clay/ClayBridge");
    if (bridgeClass != NULL) {
        g_bridgeClass = (jclass) (*env)->NewGlobalRef(env, bridgeClass);
        g_uiEventMethod = (*env)->GetStaticMethodID(env, bridgeClass, "uiEvent",
            "(IIILjava/lang/String;)V");
        (*env)->DeleteLocalRef(env, bridgeClass);
    }

    if (g_uiEventMethod == NULL) {
        LOGE("Could not find ClayBridge.uiEvent; UI events will be lost");
    }

    // Collect the font paths into a C string array
    const char *paths[16];
    int pathCount = 0;

    if (fontPaths != NULL) {
        jsize count = (*env)->GetArrayLength(env, fontPaths);
        if (count > 16) count = 16;

        for (jsize i = 0; i < count; i++) {
            jstring path = (jstring) (*env)->GetObjectArrayElement(env, fontPaths,
                (jsize) i);
            const char *utf = (*env)->GetStringUTFChars(env, path, NULL);
            if (utf != NULL) {
                paths[pathCount++] = utf;  // freed after init below
            }
            (*env)->DeleteLocalRef(env, path);
        }
    }

    CC_InitRenderer(width, height, density, paths, pathCount);

    // The renderer bakes the fonts during init, so paths can be freed now
    for (int i = 0; i < pathCount; i++) {
        free((void *) paths[i]);
    }
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeResize(JNIEnv *env, jclass clazz,
    jint width, jint height) {
    (void) env;
    (void) clazz;
    CC_ResizeRenderer(width, height);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeRenderFrame(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    CC_RenderFrame();
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativePointer(JNIEnv *env, jclass clazz,
    jfloat x, jfloat y, jboolean down) {
    (void) env;
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);

    // Record where a touch started so release handlers can reject drags
    int nowDown = down ? 1 : 0;
    if (nowDown && !cc_state.pointerDown) {
        cc_state.pressX = x;
        cc_state.pressY = y;
    }
    cc_state.pointerDown = nowDown;

    cc_state.pendingX = x;
    cc_state.pendingY = y;
    cc_state.pendingDown = nowDown;
    cc_state.hasPendingPointer = 1;

    pthread_mutex_unlock(&cc_state.lock);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetMessages(JNIEnv *env, jclass clazz,
    jint count, jobjectArray authors, jobjectArray times, jobjectArray contents,
    jobjectArray reactions, jintArray mentions, jintArray firstInCluster) {
    (void) clazz;

    if (count > CC_MAX_MESSAGES) count = CC_MAX_MESSAGES;

    pthread_mutex_lock(&cc_state.lock);

    // Free the previous snapshot's strings
    for (int i = 0; i < cc_state.messageCount; i++) {
        freeMessageStrings(&cc_state.messages[i]);
    }
    cc_state.messageCount = 0;

    jint *mentionArr = (*env)->GetIntArrayElements(env, mentions, NULL);
    jint *firstArr = (*env)->GetIntArrayElements(env, firstInCluster, NULL);

    for (int i = 0; i < count; i++) {
        CC_Message *message = &cc_state.messages[i];

        jstring author = (jstring) (*env)->GetObjectArrayElement(env, authors, i);
        jstring time = (jstring) (*env)->GetObjectArrayElement(env, times, i);
        jstring content = (jstring) (*env)->GetObjectArrayElement(env, contents, i);
        jstring reaction = (jstring) (*env)->GetObjectArrayElement(env, reactions, i);

        copyJString(env, author, &message->author);
        copyJString(env, time, &message->time);
        copyJString(env, content, &message->content);
        copyJString(env, reaction, &message->reactions);

        (*env)->DeleteLocalRef(env, author);
        (*env)->DeleteLocalRef(env, time);
        (*env)->DeleteLocalRef(env, content);
        (*env)->DeleteLocalRef(env, reaction);

        message->isMention = (mentionArr != NULL) ? mentionArr[i] : 0;
        message->isFirstInCluster = (firstArr != NULL) ? firstArr[i] : 1;

        // Count reaction chips (separated by '|')
        message->reactionCount = 0;
        if (message->reactions.length > 0) {
            for (int c = 0; c < message->reactions.length; c++) {
                if (message->reactions.chars[c] == '|') message->reactionCount++;
            }
            message->reactionCount++;
        }

        cc_state.messageCount++;
    }

    if (mentionArr != NULL) (*env)->ReleaseIntArrayElements(env, mentions, mentionArr, JNI_ABORT);
    if (firstArr != NULL) (*env)->ReleaseIntArrayElements(env, firstArr, firstArr, JNI_ABORT);

    cc_state.forceScrollBottom = 1;

    pthread_mutex_unlock(&cc_state.lock);

    LOGI("Pushed %d messages to Clay UI", count);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetChannelName(JNIEnv *env, jclass clazz,
    jstring name) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);
    free((void *) cc_state.channelName.chars);
    copyJString(env, name, &cc_state.channelName);
    pthread_mutex_unlock(&cc_state.lock);
}
