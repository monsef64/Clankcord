/**
 * JNI bridge between the Java UI host and the Clay UI.
 *
 * Java pushes a snapshot of the active screen (plain strings, no JSON
 * parsing in C) and C emits UI events back through ClayBridge.uiEvent.
 * Only one screen is alive at a time, so all screens share one state.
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

static jint *getIntArray(JNIEnv *env, jintArray array) {
    return (array != NULL) ? (*env)->GetIntArrayElements(env, array, NULL) : NULL;
}

static void releaseIntArray(JNIEnv *env, jintArray array, jint *elements) {
    if (array != NULL && elements != NULL) {
        (*env)->ReleaseIntArrayElements(env, array, elements, JNI_ABORT);
    }
}

/**
 * Copy a Java string array into an array of Clay_Strings, returning the
 * element count (capped at max). Strings are malloc'd copies owned by C.
 */
static int copyStringArray(JNIEnv *env, jobjectArray array, Clay_String *out,
    int max) {
    int count = 0;

    if (array != NULL) {
        count = (*env)->GetArrayLength(env, array);
        if (count > max) count = max;

        for (int i = 0; i < count; i++) {
            jstring str = (jstring) (*env)->GetObjectArrayElement(env, array, i);
            copyJString(env, str, &out[i]);
            if (str != NULL) (*env)->DeleteLocalRef(env, str);
        }
    }

    return count;
}

static void freeString(Clay_String *string) {
    if (string->isStaticallyAllocated) {
        string->length = 0;
        return;
    }
    free((void *) string->chars);
    string->chars = "";
    string->length = 0;
    string->isStaticallyAllocated = false;
}

static void freeRowStrings(CC_Row *rows, int count) {
    for (int i = 0; i < count; i++) {
        freeString(&rows[i].title);
        freeString(&rows[i].subtitle);
    }
}

static void freeMessageStrings(CC_Message *message) {
    freeString(&message->author);
    freeString(&message->time);
    freeString(&message->content);
    freeString(&message->reactions);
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
    jint width, jint height, jfloat density, jobjectArray regularFonts,
    jobjectArray boldFonts) {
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

    const char *regularPaths[16];
    int regularCount = 0;
    const char *boldPaths[16];
    int boldCount = 0;

    if (regularFonts != NULL) {
        jsize count = (*env)->GetArrayLength(env, regularFonts);
        if (count > 16) count = 16;

        for (jsize i = 0; i < count; i++) {
            jstring path = (jstring) (*env)->GetObjectArrayElement(env,
                regularFonts, i);
            const char *utf = (*env)->GetStringUTFChars(env, path, NULL);
            if (utf != NULL) {
                regularPaths[regularCount++] = utf;
            }
            (*env)->DeleteLocalRef(env, path);
        }
    }

    if (boldFonts != NULL) {
        jsize count = (*env)->GetArrayLength(env, boldFonts);
        if (count > 16) count = 16;

        for (jsize i = 0; i < count; i++) {
            jstring path = (jstring) (*env)->GetObjectArrayElement(env,
                boldFonts, i);
            const char *utf = (*env)->GetStringUTFChars(env, path, NULL);
            if (utf != NULL) {
                boldPaths[boldCount++] = utf;
            }
            (*env)->DeleteLocalRef(env, path);
        }
    }

    CC_InitRenderer(width, height, density, regularPaths, regularCount,
        boldPaths, boldCount);

    // The renderer bakes the fonts during init, so paths can be freed now
    for (int i = 0; i < regularCount; i++) {
        free((void *) regularPaths[i]);
    }
    for (int i = 0; i < boldCount; i++) {
        free((void *) boldPaths[i]);
    }
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetActiveScreen(JNIEnv *env,
    jclass clazz, jint screen) {
    (void) env;
    (void) clazz;
    pthread_mutex_lock(&cc_state.lock);
    cc_state.activeScreen = screen;
    pthread_mutex_unlock(&cc_state.lock);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeResize(JNIEnv *env, jclass clazz,
    jint width, jint height) {
    (void) env;
    (void) clazz;
    CC_ResizeRenderer(width, height);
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
Java_fi_gtrxac_discord_clay_ClayBridge_nativeRenderFrame(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    CC_RenderFrame();
}

/**
 * Replace the chat snapshot. Reactions are passed as pre-formatted chip
 * strings "emoji:count:mine" separated by '|'. authorIndexes map each
 * message to the author registry pushed by nativeSetAuthors.
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetMessages(JNIEnv *env, jclass clazz,
    jint count, jobjectArray authors, jobjectArray times, jobjectArray contents,
    jobjectArray reactions, jintArray mentions, jintArray firstInCluster,
    jintArray authorIndexes) {
    (void) clazz;

    if (count > CC_MAX_MESSAGES) count = CC_MAX_MESSAGES;

    pthread_mutex_lock(&cc_state.lock);

    // Free the previous snapshot's strings
    for (int i = 0; i < cc_state.messageCount; i++) {
        freeMessageStrings(&cc_state.messages[i]);
    }
    cc_state.messageCount = 0;

    jint *mentionArr = getIntArray(env, mentions);
    jint *firstArr = getIntArray(env, firstInCluster);
    jint *authorArr = getIntArray(env, authorIndexes);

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
        message->authorIndex = (authorArr != NULL) ? authorArr[i] : -1;
        if (message->authorIndex >= CC_MAX_AUTHORS) message->authorIndex = -1;

        // Count reaction chips (separated by '|')
        message->reactionCount = 0;
        if (message->reactions.length > 0) {
            for (int c = 0; c < message->reactions.length; c++) {
                if (message->reactions.chars[c] == '|') message->reactionCount++;
            }
            message->reactionCount++;
        }
        if (message->reactionCount > CC_MAX_REACTIONS) {
            message->reactionCount = CC_MAX_REACTIONS;
        }

        cc_state.messageCount++;
    }

    releaseIntArray(env, mentions, mentionArr);
    releaseIntArray(env, firstInCluster, firstArr);
    releaseIntArray(env, authorIndexes, authorArr);

    cc_state.forceScrollBottom = 1;

    pthread_mutex_unlock(&cc_state.lock);

    LOGI("Pushed %d messages to Clay UI", count);
}

/**
 * Replace the chat author registry (names + fallback avatar colors).
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetAuthors(JNIEnv *env, jclass clazz,
    jint count, jobjectArray names) {
    (void) clazz;

    if (count > CC_MAX_AUTHORS) count = CC_MAX_AUTHORS;

    pthread_mutex_lock(&cc_state.lock);

    for (int i = 0; i < cc_state.authorCount; i++) {
        freeString(&cc_state.authors[i].name);
    }
    cc_state.authorCount = 0;

    Clay_String *strings = (Clay_String *) malloc(sizeof(Clay_String) * count);
    if (strings == NULL) {
        pthread_mutex_unlock(&cc_state.lock);
        return;
    }

    int pushed = copyStringArray(env, names, strings, count);

    for (int i = 0; i < pushed; i++) {
        CC_Author *author = &cc_state.authors[i];
        author->name = strings[i];
        author->color = (author->name.length > 0)
            ? avatarColorFor(author->name.chars, author->name.length)
            : (Clay_Color) {99, 102, 110, 255};
    }
    cc_state.authorCount = pushed;

    free(strings);

    pthread_mutex_unlock(&cc_state.lock);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetChannelName(JNIEnv *env, jclass clazz,
    jstring name) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);
    freeString(&cc_state.channelName);
    copyJString(env, name, &cc_state.channelName);
    pthread_mutex_unlock(&cc_state.lock);
}

/**
 * Push the main menu data: account name plus DMs, servers and inbox rows.
 * Rows are passed as parallel arrays (titles, subtitles, unread, mentions).
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetMainData(JNIEnv *env, jclass clazz,
    jstring accountName, jint dmCount, jobjectArray dmTitles,
    jintArray dmUnread, jintArray dmMentions, jint guildCount,
    jobjectArray guildTitles, jintArray guildUnread, jintArray guildMentions,
    jint inboxCount, jobjectArray inboxTitles, jobjectArray inboxSubtitles,
    jintArray inboxMentions) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);

    freeString(&cc_state.accountName);
    copyJString(env, accountName, &cc_state.accountName);

    // DMs
    freeRowStrings(cc_state.dmRows, cc_state.dmRowCount);
    {
        Clay_String *titles =
            (Clay_String *) malloc(sizeof(Clay_String) * (dmCount > 0 ? dmCount : 1));
        int pushed = (titles != NULL)
            ? copyStringArray(env, dmTitles, titles, CC_MAX_MAIN_ROWS) : 0;
        jint *unreadArr = getIntArray(env, dmUnread);
        jint *mentionArr = getIntArray(env, dmMentions);

        for (int i = 0; i < pushed; i++) {
            cc_state.dmRows[i].title = titles[i];
            cc_state.dmRows[i].subtitle.length = 0;
            cc_state.dmRows[i].subtitle.chars = "";
            cc_state.dmRows[i].unread = (unreadArr != NULL) ? unreadArr[i] : 0;
            cc_state.dmRows[i].mentions = (mentionArr != NULL) ? mentionArr[i] : 0;
        }
        cc_state.dmRowCount = pushed;

        free(titles);
        releaseIntArray(env, dmUnread, unreadArr);
        releaseIntArray(env, dmMentions, mentionArr);
    }

    // Servers
    freeRowStrings(cc_state.guildRows, cc_state.guildRowCount);
    {
        Clay_String *titles =
            (Clay_String *) malloc(sizeof(Clay_String) * (guildCount > 0 ? guildCount : 1));
        int pushed = (titles != NULL)
            ? copyStringArray(env, guildTitles, titles, CC_MAX_MAIN_ROWS) : 0;
        jint *unreadArr = getIntArray(env, guildUnread);
        jint *mentionArr = getIntArray(env, guildMentions);

        for (int i = 0; i < pushed; i++) {
            cc_state.guildRows[i].title = titles[i];
            cc_state.guildRows[i].subtitle.length = 0;
            cc_state.guildRows[i].subtitle.chars = "";
            cc_state.guildRows[i].unread = (unreadArr != NULL) ? unreadArr[i] : 0;
            cc_state.guildRows[i].mentions = (mentionArr != NULL) ? mentionArr[i] : 0;
        }
        cc_state.guildRowCount = pushed;

        free(titles);
        releaseIntArray(env, guildUnread, unreadArr);
        releaseIntArray(env, guildMentions, mentionArr);
    }

    // Inbox (rows have a preview line as subtitle)
    freeRowStrings(cc_state.inboxRows, cc_state.inboxRowCount);
    {
        Clay_String *titles =
            (Clay_String *) malloc(sizeof(Clay_String) * (inboxCount > 0 ? inboxCount : 1));
        Clay_String *subtitles =
            (Clay_String *) malloc(sizeof(Clay_String) * (inboxCount > 0 ? inboxCount : 1));
        int pushed = 0;

        if (titles != NULL && subtitles != NULL) {
            copyStringArray(env, inboxTitles, titles, CC_MAX_MAIN_ROWS);
            pushed = copyStringArray(env, inboxSubtitles, subtitles, CC_MAX_MAIN_ROWS);
        }
        jint *mentionArr = getIntArray(env, inboxMentions);

        for (int i = 0; i < pushed; i++) {
            cc_state.inboxRows[i].title = titles[i];
            cc_state.inboxRows[i].subtitle = subtitles[i];
            cc_state.inboxRows[i].unread = 1;
            cc_state.inboxRows[i].mentions = (mentionArr != NULL) ? mentionArr[i] : 0;
        }
        cc_state.inboxRowCount = pushed;

        free(titles);
        free(subtitles);
        releaseIntArray(env, inboxMentions, mentionArr);
    }

    pthread_mutex_unlock(&cc_state.lock);

    LOGI("Pushed main data: %d dms, %d guilds, %d inbox", cc_state.dmRowCount,
        cc_state.guildRowCount, cc_state.inboxRowCount);
}

/**
 * Push the channel list. categories[i] != 0 marks a header row; such rows
 * carry unread = -1 in C so the UI renders them as category headers.
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetChannelData(JNIEnv *env,
    jclass clazz, jstring guildName, jint count, jobjectArray titles,
    jintArray categories, jintArray unread, jintArray mentions) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);

    freeString(&cc_state.guildName);
    copyJString(env, guildName, &cc_state.guildName);

    freeRowStrings(cc_state.channelRows, cc_state.channelRowCount);

    Clay_String *titleArr =
        (Clay_String *) malloc(sizeof(Clay_String) * (count > 0 ? count : 1));
    int pushed = (titleArr != NULL) ? copyStringArray(env, titles, titleArr,
        CC_MAX_CHANNEL_ROWS) : 0;
    jint *catArr = getIntArray(env, categories);
    jint *unreadArr = getIntArray(env, unread);
    jint *mentionArr = getIntArray(env, mentions);

    for (int i = 0; i < pushed; i++) {
        cc_state.channelRows[i].title = titleArr[i];
        cc_state.channelRows[i].subtitle.length = 0;
        cc_state.channelRows[i].subtitle.chars = "";
        if (catArr != NULL && catArr[i] != 0) {
            cc_state.channelRows[i].unread = -1;  // category header marker
            cc_state.channelRows[i].mentions = 0;
        }
        else {
            cc_state.channelRows[i].unread = (unreadArr != NULL) ? unreadArr[i] : 0;
            cc_state.channelRows[i].mentions = (mentionArr != NULL) ? mentionArr[i] : 0;
        }
    }
    cc_state.channelRowCount = pushed;

    free(titleArr);
    releaseIntArray(env, categories, catArr);
    releaseIntArray(env, unread, unreadArr);
    releaseIntArray(env, mentions, mentionArr);

    pthread_mutex_unlock(&cc_state.lock);

    LOGI("Pushed %d channel rows", cc_state.channelRowCount);
}

/**
 * Push the settings screen rows. states[i]: 0/1 = boolean toggle off/on,
 * -1 = navigation row (opens the classic settings screen).
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetSettingsData(JNIEnv *env,
    jclass clazz, jint count, jobjectArray titles, jintArray states) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);

    freeRowStrings(cc_state.settingRows, cc_state.settingRowCount);

    Clay_String *titleArr =
        (Clay_String *) malloc(sizeof(Clay_String) * (count > 0 ? count : 1));
    int pushed = (titleArr != NULL)
        ? copyStringArray(env, titles, titleArr, CC_MAX_SETTINGS) : 0;
    jint *stateArr = getIntArray(env, states);

    for (int i = 0; i < pushed; i++) {
        cc_state.settingRows[i].title = titleArr[i];
        cc_state.settingRows[i].subtitle.length = 0;
        cc_state.settingRows[i].subtitle.chars = "";
        cc_state.settingRows[i].unread = (stateArr != NULL) ? stateArr[i] : 0;
        cc_state.settingRows[i].mentions = 0;
    }
    cc_state.settingRowCount = pushed;

    free(titleArr);
    releaseIntArray(env, states, stateArr);

    pthread_mutex_unlock(&cc_state.lock);
}

JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetProfileData(JNIEnv *env,
    jclass clazz, jstring name, jstring username, jstring pronouns, jstring bio,
    jstring joined, jstring roles, jint accentColor) {
    (void) clazz;

    pthread_mutex_lock(&cc_state.lock);

    freeString(&cc_state.profileName);
    freeString(&cc_state.profileUsername);
    freeString(&cc_state.profilePronouns);
    freeString(&cc_state.profileBio);
    freeString(&cc_state.profileJoined);
    freeString(&cc_state.profileRoles);

    copyJString(env, name, &cc_state.profileName);
    copyJString(env, username, &cc_state.profileUsername);
    copyJString(env, pronouns, &cc_state.profilePronouns);
    copyJString(env, bio, &cc_state.profileBio);
    copyJString(env, joined, &cc_state.profileJoined);
    copyJString(env, roles, &cc_state.profileRoles);
    cc_state.profileAccent = accentColor;

    pthread_mutex_unlock(&cc_state.lock);
}

/**
 * Push encoded image bytes (PNG/JPEG) for an avatar slot. Decoding and
 * texture upload happen on the GL render thread.
 */
JNIEXPORT void JNICALL
Java_fi_gtrxac_discord_clay_ClayBridge_nativeSetImageBytes(JNIEnv *env,
    jclass clazz, jint id, jbyteArray bytes) {
    (void) clazz;

    if (bytes == NULL) return;

    jsize size = (*env)->GetArrayLength(env, bytes);
    if (size <= 0 || size > 8 * 1024 * 1024) return;

    jbyte *elements = (*env)->GetByteArrayElements(env, bytes, NULL);
    if (elements == NULL) return;

    CC_SetImageBytes(id, (const unsigned char *) elements, size);

    (*env)->ReleaseByteArrayElements(env, bytes, elements, JNI_ABORT);
}
