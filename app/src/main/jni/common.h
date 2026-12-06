/**
 * Shared state between the Clay UI screens, the renderer and the JNI
 * bridge. Java pushes snapshots of the active screen (plain pre-formatted
 * strings, no JSON parsing in C) and receives UI events back.
 *
 * Only one screen is alive at a time (one GLSurfaceView per activity),
 * so a single shared state struct is safe.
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
// Maximum rows per list screen
#define CC_MAX_MAIN_ROWS 64
#define CC_MAX_CHANNEL_ROWS 160
#define CC_MAX_SETTINGS 16
// Maximum chat authors (avatars) per chat
#define CC_MAX_AUTHORS 64
// Image registry slots: chat authors use 0..CC_MAX_AUTHORS-1,
// the profile avatar uses CC_PROFILE_AVATAR_ID
#define CC_PROFILE_AVATAR_ID 100
#define CC_MAX_IMAGES 128

// Screens (must match the Java side ClayBridge.SCREEN_*)
typedef enum {
    CC_SCREEN_NONE = 0,
    CC_SCREEN_MAIN = 1,
    CC_SCREEN_CHANNELS = 2,
    CC_SCREEN_CHAT = 3,
    CC_SCREEN_SETTINGS = 4,
    CC_SCREEN_PROFILE = 5
} CC_Screen;

// Event types sent to Java via ClayBridge.uiEvent
#define CC_EVENT_BACK 1
#define CC_EVENT_OPEN_PROFILE 2
#define CC_EVENT_TOGGLE_REACTION 3
#define CC_EVENT_LOAD_OLDER 4
#define CC_EVENT_OPEN_GUILD 5
#define CC_EVENT_OPEN_DM 6
#define CC_EVENT_OPEN_INBOX_ITEM 7
#define CC_EVENT_OPEN_CHANNEL 8
#define CC_EVENT_TOGGLE_SETTING 9
#define CC_EVENT_OPEN_CLASSIC_SETTINGS 10
#define CC_EVENT_OPEN_CUSTOM_STATUS 11
#define CC_EVENT_LOGOUT 12

typedef struct {
    Clay_String title;     // row title (channel name, author, setting...)
    Clay_String subtitle;  // optional second line (inbox previews)
    int unread;
    int mentions;
} CC_Row;

typedef struct {
    Clay_String name;
    Clay_Color color;      // fallback avatar color (hashed from the name)
} CC_Author;

typedef struct {
    Clay_String author;    // author display name
    Clay_String time;      // formatted timestamp
    Clay_String content;   // message content
    Clay_String reactions; // "emoji:count:mine|emoji:count:mine" or empty
    int32_t reactionCount; // number of chips parsed out of .reactions
    int authorIndex;       // index into CC_State.authors, or -1
    int isMention;         // message mentions the current user
    int isFirstInCluster;  // show the author row
} CC_Message;

typedef struct {
    CC_Message messages[CC_MAX_MESSAGES];
    int32_t messageCount;

    CC_Author authors[CC_MAX_AUTHORS];
    int authorCount;

    Clay_String channelName;

    // Main menu (MainActivity): DMs, servers, inbox
    Clay_String accountName;
    CC_Row dmRows[CC_MAX_MAIN_ROWS];
    int dmRowCount;
    CC_Row guildRows[CC_MAX_MAIN_ROWS];
    int guildRowCount;
    CC_Row inboxRows[CC_MAX_MAIN_ROWS];
    int inboxRowCount;

    // Channel list (ChannelListActivity)
    CC_Row channelRows[CC_MAX_CHANNEL_ROWS];
    int channelRowCount;
    Clay_String guildName;

    // Settings (ClaySettingsActivity)
    CC_Row settingRows[CC_MAX_SETTINGS];
    int settingRowCount;

    // Profile (ClayProfileActivity)
    Clay_String profileName;
    Clay_String profileUsername;
    Clay_String profilePronouns;
    Clay_String profileBio;
    Clay_String profileJoined;
    Clay_String profileRoles;
    int profileAccent;     // 0xRRGGBB banner color, or 0 for default

    // Which screen the active surface should render
    int activeScreen;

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

// Text measurement (clay_impl.c); per-font state set by the renderer.
// fontId 0 = regular, 1 = bold. A missing bold font falls back to regular.
#define CC_FONT_REGULAR 0
#define CC_FONT_BOLD 1
Clay_Dimensions CC_MeasureText(Clay_StringSlice text, Clay_TextElementConfig *config,
    void *userData);
extern const stbtt_fontinfo *cc_fontInfo[2];
extern float cc_fontScale[2];

// renderer.c
extern float cc_density;

void CC_InitRenderer(int width, int height, float densityValue,
    const char *const *regularPaths, int regularPathCount,
    const char *const *boldPaths, int boldPathCount);
void CC_ResizeRenderer(int width, int height);
// Render the current UI frame with GLES 1.0. Called on the GL thread.
void CC_RenderFrame(void);

// Image registry (renderer.c). Java pushes encoded PNG/JPEG bytes for
// avatars; they are decoded and uploaded as GL textures on the render
// thread. Returns 1 if an image with this id is ready to draw.
void CC_SetImageBytes(int id, const unsigned char *bytes, int size);
int CC_ImageReady(int id);

// ui.c
void CC_BuildChatUI(void);
Clay_Color avatarColorFor(const char *chars, int32_t length);

// bridge.c (JNI upcall helpers)
void CC_EmitEvent(int type, int a, int b, const char *value);

#endif
