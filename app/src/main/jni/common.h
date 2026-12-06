/**
 * Shared state between the Clay UI renderer, the UI screens and the JNI
 * bridge. The Java side pushes a snapshot of the chat (a plain array of
 * messages with pre-formatted text) and receives UI events back.
 */
#ifndef CLANKCORD_COMMON_H
#define CLANKCORD_COMMON_H

#include <stdint.h>
#include <pthread.h>

#include "clay/clay.h"
#include "stb/stb_truetype.h"

// Maximum messages in one snapshot. Legacy devices: keep memory bounded.
#define CC_MAX_MESSAGES 200
// Maximum reaction chips per message
#define CC_MAX_REACTIONS 8

typedef struct {
    Clay_String author;    // author display name
    Clay_String time;      // formatted timestamp
    Clay_String content;   // message content
    Clay_String reactions; // "emoji:count:mine|emoji:count:mine" or empty
    int32_t reactionCount; // number of chips parsed out of .reactions
    int isMention;         // message mentions the current user
    int isFirstInCluster;  // show the author row
} CC_Message;

typedef struct {
    CC_Message messages[CC_MAX_MESSAGES];
    int32_t messageCount;

    Clay_String channelName;

    // UI state
    int pointerDown;           // whether a touch is currently down
    float pressX, pressY;      // where the current touch started (tap detection)
    // Pointer updates are deferred to the render thread to avoid races on
    // Clay's internal state
    float pendingX, pendingY;
    int pendingDown;
    int hasPendingPointer;
    // Stick the message list to the bottom on the next frame (set when a
    // snapshot is pushed)
    int forceScrollBottom;
    int wasAtBottom;           // user was at the bottom on the previous frame
    int wasAtTop;              // edge detection for LOAD_OLDER events

    pthread_mutex_t lock;
} CC_State;

extern CC_State cc_state;

// Text measurement (clay_impl.c); state set by the renderer
Clay_Dimensions CC_MeasureText(Clay_StringSlice text, Clay_TextElementConfig *config,
    void *userData);
extern const stbtt_fontinfo *cc_fontInfo;
extern float cc_fontScale;

// renderer.c
extern float cc_density;

void CC_InitRenderer(int width, int height, float density, const char *const *fontPaths,
    int fontPathCount);
void CC_ResizeRenderer(int width, int height);
// Render the current UI frame with GLES 1.0. Called on the GL thread.
void CC_RenderFrame(void);

// ui.c
void CC_BuildChatUI(void);

// bridge.c (JNI upcall helpers)
void CC_EmitEvent(int type, int a, int b, const char *value);

// Event types sent to Java via ClayBridge.uiEvent
#define CC_EVENT_BACK 1
#define CC_EVENT_OPEN_PROFILE 2
#define CC_EVENT_TOGGLE_REACTION 3
#define CC_EVENT_LOAD_OLDER 4

#endif
