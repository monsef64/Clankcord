/**
 * Clay UI screens: main menu, channel list, chat, settings and profile.
 *
 * Modern dark design in the style of current Discord clients (dark gray
 * surfaces, blurple accent, rounded corners, circular avatars, unread dots
 * and mention badges). All interaction is reported to Java through
 * CC_EmitEvent; Java owns the data and pushes snapshots back.
 */
#include "common.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// ---------- design tokens (Discord-style dark palette) ----------
static const Clay_Color C_CHAT_BG = {49, 51, 56, 255};        // #313338
static const Clay_Color C_SIDEBAR_BG = {43, 45, 49, 255};     // #2b2d31
static const Clay_Color C_DARKEST_BG = {30, 31, 34, 255};     // #1e1f22
static const Clay_Color C_ROW_BG = {58, 60, 66, 255};         // #3a3c42
static const Clay_Color C_ACCENT = {88, 101, 242, 255};       // blurple
static const Clay_Color C_TEXT = {219, 222, 225, 255};        // #dbdee1
static const Clay_Color C_MUTED = {148, 155, 164, 255};       // #949ba4
static const Clay_Color C_GREEN = {35, 165, 90, 255};
static const Clay_Color C_RED = {218, 55, 60, 255};
static const Clay_Color C_WHITE = {255, 255, 255, 255};
static const Clay_Color C_MENTION_BG = {88, 101, 242, 50};    // translucent blurple
static const Clay_Color C_ONLINE = {35, 165, 90, 255};

// Avatar fallback palette (picked by hashing the name)
static const Clay_Color AVATAR_COLORS[5] = {
    {88, 101, 242, 255},   // blurple
    {35, 165, 90, 255},    // green
    {240, 178, 50, 255},   // yellow
    {235, 69, 74, 255},    // red
    {0, 148, 143, 255},    // teal
};

static Clay_String S(const char *literal) {
    // Static string literals: Clay keeps the pointer for the frame only
    Clay_String s;
    s.isStaticallyAllocated = true;
    s.length = (int32_t) strlen(literal);
    s.chars = literal;
    return s;
}

static Clay_TextElementConfig ccText(int size, Clay_Color color, int bold) {
    Clay_TextElementConfig config;
    memset(&config, 0, sizeof(config));
    config.textColor = color;
    config.fontSize = (uint16_t) (size * cc_density + 0.5f);
    config.fontId = bold ? CC_FONT_BOLD : CC_FONT_REGULAR;
    return config;
}

static Clay_TextElementConfig ccTextWrapNone(int size, Clay_Color color, int bold) {
    Clay_TextElementConfig config = ccText(size, color, bold);
    config.wrapMode = CLAY_TEXT_WRAP_NONE;
    return config;
}

static int tapDetector(Clay_PointerData pointerData) {
    if (pointerData.state != CLAY_POINTER_DATA_RELEASED_THIS_FRAME) return 0;

    float dx = cc_state.pendingX - cc_state.pressX;
    float dy = cc_state.pendingY - cc_state.pressY;
    float max = 12.0f * cc_density;
    return dx * dx + dy * dy < max * max;
}

Clay_Color avatarColorFor(const char *chars, int32_t length) {
    unsigned int hash = 5381;
    for (int i = 0; i < length; i++) {
        hash = ((hash << 5) + hash) + (unsigned char) chars[i];
    }
    return AVATAR_COLORS[hash % 5];
}

// ---------- generic building blocks ----------

static Clay_Color badgeColor(int mentions) {
    return mentions > 0 ? C_RED : C_TEXT;
}

/**
 * Unread indicator / mention count badge shown at the right of list rows.
 */
static void rowBadges(int unread, int mentions) {
    if (mentions > 0) {
        char countText[12];
        snprintf(countText, sizeof(countText), "%d", mentions);

        CLAY((CLAY_ID("RowMentionBadge")),
            {
                .layout = {
                    .sizing = {.width = CLAY_SIZING_FIT(),
                        .height = CLAY_SIZING_FIT()},
                    .padding = {7 * (int) cc_density, 7 * (int) cc_density,
                        2 * (int) cc_density, 2 * (int) cc_density},
                },
                .backgroundColor = C_RED,
                .cornerRadius = {9 * cc_density, 9 * cc_density,
                    9 * cc_density, 9 * cc_density},
            }) {
            CLAY_TEXT(S(countText), ccTextWrapNone(11, C_WHITE, 1));
        }
    }
    else if (unread) {
        CLAY((CLAY_ID("RowUnreadDot")),
            {
                .layout = {
                    .sizing = {.width = CLAY_SIZING_FIXED((int) (9 * cc_density)),
                        .height = CLAY_SIZING_FIXED((int) (9 * cc_density))},
                },
                .backgroundColor = C_TEXT,
                .cornerRadius = {5 * cc_density, 5 * cc_density,
                    5 * cc_density, 5 * cc_density},
            }) {
        }
    }
}

static void handleRowClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    if (tapDetector(pointerData)) {
        CC_EmitEvent((int) (intptr_t) userData >> 16,
            (int) (intptr_t) userData & 0xFFFF, 0, NULL);
    }
}

/**
 * A clickable list row: icon character, title, optional subtitle and
 * badges. The userData packs (event << 16) | index.
 */
static void listRow(int index, CC_Row *row, const char *icon, int event,
    Clay_Color backgroundColor, int iconIsAvatarImage, int avatarImageId,
    Clay_Color avatarFallback) {
    (void) iconIsAvatarImage;
    (void) avatarFallback;

    CLAY((CLAY_IDI("ListRow", event * 1000 + index)),
        {
            .layout = {
                .layoutDirection = CLAY_LEFT_TO_RIGHT,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_FIT()},
                .padding = {10 * (int) cc_density, 10 * (int) cc_density,
                    8 * (int) cc_density, 8 * (int) cc_density},
                .childGap = 10 * (int) cc_density,
                .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
            },
            .backgroundColor = backgroundColor,
            .cornerRadius = {8 * cc_density, 8 * cc_density,
                8 * cc_density, 8 * cc_density},
        }) {
        // Icon: text character (DM "@", channel "#", ...) sized as a square
        CLAY((CLAY_IDI("RowIcon", index)),
            {
                .layout = {
                    .sizing = {.width = CLAY_SIZING_FIXED((int) (30 * cc_density)),
                        .height = CLAY_SIZING_FIT()},
                    .childAlignment = {.x = CLAY_ALIGN_X_CENTER,
                        .y = CLAY_ALIGN_Y_CENTER},
                },
            }) {
            CLAY_TEXT(S(icon), ccTextWrapNone(16, C_MUTED, 0));
        }

        // Title (+ optional subtitle) fills the remaining width
        CLAY((CLAY_IDI("RowText", index)),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_FIT()},
                    .childGap = 2 * (int) cc_density,
                },
            }) {
            CLAY_TEXT(row->title, ccTextWrapNone(15, row->unread ? C_TEXT : C_MUTED, 0));
            if (row->subtitle.length > 0) {
                CLAY_TEXT(row->subtitle, ccText(13, C_MUTED, 0));
            }
        }

        rowBadges(row->unread, row->mentions);

        Clay_OnHover(handleRowClick, (void *) (intptr_t) ((event << 16) | index));
    }
}

static void sectionHeader(const char *title) {
    CLAY((CLAY_IDI("SectionHeader", (int) title[0])),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_FIT()},
                .padding = {12 * (int) cc_density, 12 * (int) cc_density,
                    10 * (int) cc_density, 4 * (int) cc_density},
            },
        }) {
        CLAY_TEXT(S(title), ccTextWrapNone(12, C_MUTED, 1));
    }
}

static void sectionHeaderLocal(Clay_String title, int index);

static void handleBackClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    (void) userData;
    if (tapDetector(pointerData)) {
        CC_EmitEvent(CC_EVENT_BACK, 0, 0, NULL);
    }
}

/**
 * Top bar with an optional back button and a bold title.
 */
static void headerBar(Clay_String title, int showBack) {
    CLAY((CLAY_ID("HeaderBar")),
        {
            .layout = {
                .layoutDirection = CLAY_LEFT_TO_RIGHT,
                .sizing = {.width = CLAY_SIZING_GROW(),
                    .height = CLAY_SIZING_FIXED((int) (48 * cc_density))},
                .padding = {10 * (int) cc_density, 12 * (int) cc_density, 0, 0},
                .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                .childGap = 8 * (int) cc_density,
            },
            .backgroundColor = C_DARKEST_BG,
        }) {
        if (showBack) {
            CLAY((CLAY_ID("BackButton")),
                {
                    .layout = {
                        .sizing = {.width = CLAY_SIZING_FIT(),
                            .height = CLAY_SIZING_FIT()},
                        .padding = {8 * (int) cc_density, 8 * (int) cc_density,
                            8 * (int) cc_density, 8 * (int) cc_density},
                    },
                }) {
                CLAY_TEXT(S("<"), ccTextWrapNone(16, C_TEXT, 1));
                Clay_OnHover(handleBackClick, NULL);
            }
        }

        CLAY_TEXT(title, ccTextWrapNone(17, C_TEXT, 1));
    }
}

// ---------- chat screen ----------

static void handleReactionClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    if (tapDetector(pointerData)) {
        int packed = (int) (intptr_t) userData;
        CC_EmitEvent(CC_EVENT_TOGGLE_REACTION, packed / 1000, packed % 1000, NULL);
    }
}

static void reactionChip(Clay_String *segment, int msgIndex, int chipIndex) {
    char emoji[64];
    int count = 0;
    int mine = 0;

    char buffer[160];
    int len = segment->length < 159 ? segment->length : 159;
    memcpy(buffer, segment->chars, (size_t) len);
    buffer[len] = '\0';

    char *colon1 = strchr(buffer, ':');
    if (colon1 == NULL) return;
    *colon1 = '\0';

    int emojiLen = (int) (colon1 - buffer);
    if (emojiLen > 63) emojiLen = 63;
    memcpy(emoji, buffer, (size_t) emojiLen);
    emoji[emojiLen] = '\0';

    count = (int) strtol(colon1 + 1, NULL, 10);
    char *colon2 = strchr(colon1 + 1, ':');
    if (colon2 != NULL) mine = (int) strtol(colon2 + 1, NULL, 10);

    char chipText[80];
    snprintf(chipText, sizeof(chipText), "%s %d", emoji, count);

    CLAY((CLAY_IDI("Reaction", msgIndex * 1000 + chipIndex)),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_FIT(), .height = CLAY_SIZING_FIT()},
                .padding = {8 * (int) cc_density, 8 * (int) cc_density,
                    3 * (int) cc_density, 3 * (int) cc_density},
            },
            .backgroundColor = mine ? C_ACCENT : C_ROW_BG,
            .cornerRadius = {8 * cc_density, 8 * cc_density,
                8 * cc_density, 8 * cc_density},
        }) {
        CLAY_TEXT(S(chipText), ccTextWrapNone(13, C_TEXT, 0));

        Clay_OnHover(handleReactionClick,
            (void *) (intptr_t) (msgIndex * 1000 + chipIndex));
    }
}

static void handleMessageClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    if (!tapDetector(pointerData)) return;

    // Clay hover events propagate to ancestors: if the press landed on one
    // of this message's reaction chips, let the chip handle it exclusively.
    int index = (int) (intptr_t) userData;
    CC_Message *message = &cc_state.messages[index];
    for (int chip = 0; chip < message->reactionCount; chip++) {
        if (Clay_PointerOver(CLAY_IDI("Reaction", index * 1000 + chip))) return;
    }

    CC_EmitEvent(CC_EVENT_OPEN_PROFILE, index, 0, NULL);
}

/**
 * Circular avatar for a message author: photo when loaded, otherwise a
 * colored circle with the author's first character.
 */
static void authorAvatar(int authorIndex, float sizeDp) {
    int size = (int) (sizeDp * cc_density);

    Clay_Color fallback = {99, 102, 110, 255};
    char initial[4] = "?";
    int hasInitial = 0;

    if (authorIndex >= 0 && authorIndex < cc_state.authorCount) {
        CC_Author *author = &cc_state.authors[authorIndex];
        fallback = author->color;
        if (author->name.length > 0) {
            // First UTF-8 codepoint (up to 3 bytes for BMP characters)
            int len = author->name.length < 3 ? author->name.length : 3;
            for (int i = 0; i < len; i++) {
                initial[i] = author->name.chars[i];
            }
            initial[len] = '\0';
            hasInitial = 1;
        }
    }

    int imageId = (authorIndex >= 0) ? authorIndex : -1;
    int imageReady = imageId >= 0 && CC_ImageReady(imageId);

    CLAY((CLAY_IDI("Avatar", authorIndex)),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_FIXED(size),
                    .height = CLAY_SIZING_FIXED(size)},
                .childAlignment = {.x = CLAY_ALIGN_X_CENTER,
                    .y = CLAY_ALIGN_Y_CENTER},
            },
            .image = {.imageData = (void *) (intptr_t) imageId},
            .backgroundColor = fallback,
            .cornerRadius = {size / 2.0f, size / 2.0f, size / 2.0f, size / 2.0f},
        }) {
        if (!imageReady && hasInitial) {
            CLAY_TEXT(S(initial), ccTextWrapNone((int) (sizeDp * 0.45f), C_WHITE, 1));
        }
    }
}

static void messageRow(int index, CC_Message *message) {
    Clay_Color rowBackground = message->isMention ? C_MENTION_BG : C_CHAT_BG;

    CLAY((CLAY_IDI("Message", index)),
        {
            .layout = {
                .layoutDirection = CLAY_LEFT_TO_RIGHT,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_FIT()},
                .padding = {10 * (int) cc_density, 12 * (int) cc_density,
                    5 * (int) cc_density, 5 * (int) cc_density},
                .childGap = 10 * (int) cc_density,
            },
            .backgroundColor = rowBackground,
        }) {
        // Avatar column: real avatar on cluster starts, empty spacer after
        if (message->isFirstInCluster && message->authorIndex >= 0) {
            authorAvatar(message->authorIndex, 40);
        }
        else {
            CLAY((CLAY_IDI("AvatarSpacer", index)),
                {
                    .layout = {
                        .sizing = {
                            .width = CLAY_SIZING_FIXED((int) (40 * cc_density)),
                            .height = CLAY_SIZING_FIXED(1)},
                    },
                }) {
            }
        }

        CLAY((CLAY_IDI("MessageContent", index)),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_FIT()},
                    .childGap = 2 * (int) cc_density,
                },
            }) {
            if (message->isFirstInCluster) {
                CLAY((CLAY_IDI("AuthorRow", index)),
                    {
                        .layout = {
                            .layoutDirection = CLAY_LEFT_TO_RIGHT,
                            .sizing = {.width = CLAY_SIZING_GROW(),
                                .height = CLAY_SIZING_FIT()},
                            .childGap = 8 * (int) cc_density,
                        },
                    }) {
                    Clay_Color nameColor = C_TEXT;
                    if (message->authorIndex >= 0 &&
                        message->authorIndex < cc_state.authorCount) {
                        nameColor = cc_state.authors[message->authorIndex].color;
                    }

                    CLAY_TEXT(message->author, ccTextWrapNone(15, nameColor, 1));
                    CLAY_TEXT(message->time, ccTextWrapNone(11, C_MUTED, 0));
                }
            }

            if (message->content.length > 0) {
                CLAY_TEXT(message->content, ccText(15, C_TEXT, 0));
            }

            if (message->reactionCount > 0) {
                CLAY((CLAY_IDI("Reactions", index)),
                    {
                        .layout = {
                            .layoutDirection = CLAY_LEFT_TO_RIGHT,
                            .sizing = {.width = CLAY_SIZING_FIT(),
                                .height = CLAY_SIZING_FIT()},
                            .childGap = 4 * (int) cc_density,
                        },
                    }) {
                    Clay_String remaining = message->reactions;
                    for (int chip = 0; chip < message->reactionCount; chip++) {
                        Clay_String segment;
                        segment.chars = remaining.chars;
                        segment.length = remaining.length;

                        const char *pipe = memchr(remaining.chars, '|',
                            (size_t) remaining.length);
                        if (pipe != NULL) {
                            segment.length = (int32_t) (pipe - remaining.chars);
                            remaining.chars = pipe + 1;
                            remaining.length -= segment.length + 1;
                        }

                        reactionChip(&segment, index, chip);
                    }
                }
            }
        }

        // Tap anywhere on a message opens the author's profile
        Clay_OnHover(handleMessageClick, (void *) (intptr_t) index);
    }
}

static void chatScreen(void) {
    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = C_CHAT_BG,
        }) {
        headerBar(cc_state.channelName, 1);

        CLAY((CLAY_ID("MessageList")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            for (int i = 0; i < cc_state.messageCount; i++) {
                messageRow(i, &cc_state.messages[i]);
            }
        }
    }
}

// ---------- main menu screen ----------

static void mainScreen(void) {
    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = C_DARKEST_BG,
        }) {
        CLAY((CLAY_ID("MainHeader")),
            {
                .layout = {
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_FIXED((int) (52 * cc_density))},
                    .padding = {14 * (int) cc_density, 14 * (int) cc_density, 0, 0},
                    .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                },
                .backgroundColor = C_DARKEST_BG,
            }) {
            CLAY_TEXT(cc_state.accountName, ccTextWrapNone(19, C_ACCENT, 1));
        }

        CLAY((CLAY_ID("MainScroll")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                    .childGap = 2 * (int) cc_density,
                    .padding = {4 * (int) cc_density, 4 * (int) cc_density, 0, 0},
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            if (cc_state.dmRowCount > 0) {
                sectionHeader("DIRECT MESSAGES");
                for (int i = 0; i < cc_state.dmRowCount; i++) {
                    listRow(i, &cc_state.dmRows[i], "@", CC_EVENT_OPEN_DM,
                        C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);
                }
            }

            if (cc_state.guildRowCount > 0) {
                sectionHeader("SERVERS");
                for (int i = 0; i < cc_state.guildRowCount; i++) {
                    listRow(i, &cc_state.guildRows[i], "#", CC_EVENT_OPEN_GUILD,
                        C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);
                }
            }

            if (cc_state.inboxRowCount > 0) {
                sectionHeader("INBOX");
                for (int i = 0; i < cc_state.inboxRowCount; i++) {
                    listRow(i, &cc_state.inboxRows[i], "!", CC_EVENT_OPEN_INBOX_ITEM,
                        C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);
                }
            }

            sectionHeader("ACCOUNT");
            static CC_Row settingsRow;
            settingsRow.title = S("Settings");
            settingsRow.subtitle.length = 0;
            settingsRow.unread = 0;
            settingsRow.mentions = 0;
            listRow(0, &settingsRow, "+", CC_EVENT_OPEN_CLASSIC_SETTINGS,
                C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);

            static CC_Row statusRow;
            statusRow.title = S("Custom status");
            statusRow.subtitle.length = 0;
            statusRow.unread = 0;
            statusRow.mentions = 0;
            listRow(1, &statusRow, "S", CC_EVENT_OPEN_CUSTOM_STATUS,
                C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);

            static CC_Row logoutRow;
            logoutRow.title = S("Log out");
            logoutRow.subtitle.length = 0;
            logoutRow.unread = 0;
            logoutRow.mentions = 0;
            listRow(2, &logoutRow, "x", CC_EVENT_LOGOUT,
                C_SIDEBAR_BG, 0, -1, C_SIDEBAR_BG);
        }
    }
}

// ---------- channel list screen ----------

static void channelScreen(void) {
    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = C_SIDEBAR_BG,
        }) {
        headerBar(cc_state.guildName, 1);

        CLAY((CLAY_ID("ChannelScroll")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                    .childGap = 2 * (int) cc_density,
                    .padding = {4 * (int) cc_density, 4 * (int) cc_density, 0, 0},
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            for (int i = 0; i < cc_state.channelRowCount; i++) {
                CC_Row *row = &cc_state.channelRows[i];

                if (row->unread < 0) {
                    // Java marks category rows with unread = -1
                    sectionHeaderLocal(row->title, i);
                }
                else {
                    listRow(i, row, "#", CC_EVENT_OPEN_CHANNEL, C_SIDEBAR_BG,
                        0, -1, C_SIDEBAR_BG);
                }
            }
        }
    }
}

static void sectionHeaderLocal(Clay_String title, int index) {
    CLAY((CLAY_IDI("CategoryHeader", index)),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_FIT()},
                .padding = {12 * (int) cc_density, 12 * (int) cc_density,
                    10 * (int) cc_density, 4 * (int) cc_density},
            },
        }) {
        CLAY_TEXT(title, ccTextWrapNone(12, C_MUTED, 1));
    }
}

// ---------- settings screen ----------

static void toggleSwitch(int on) {
    Clay_Color trackColor = on ? C_GREEN : C_ROW_BG;
    int trackW = (int) (42 * cc_density);
    int trackH = (int) (22 * cc_density);
    int knob = trackH - 2 * (int) (3 * cc_density);

    CLAY((CLAY_ID("ToggleTrack")),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_FIXED(trackW),
                    .height = CLAY_SIZING_FIXED(trackH)},
                .padding = {3 * (int) cc_density, 3 * (int) cc_density,
                    3 * (int) cc_density, 3 * (int) cc_density},
                .childAlignment = {.x = on ? CLAY_ALIGN_X_RIGHT : CLAY_ALIGN_X_LEFT,
                    .y = CLAY_ALIGN_Y_CENTER},
            },
            .backgroundColor = trackColor,
            .cornerRadius = {trackH / 2.0f, trackH / 2.0f,
                trackH / 2.0f, trackH / 2.0f},
        }) {
        CLAY((CLAY_ID("ToggleKnob")),
            {
                .layout = {
                    .sizing = {.width = CLAY_SIZING_FIXED(knob),
                        .height = CLAY_SIZING_FIXED(knob)},
                },
                .backgroundColor = C_WHITE,
                .cornerRadius = {knob / 2.0f, knob / 2.0f, knob / 2.0f, knob / 2.0f},
            }) {
        }
    }
}

static void settingsScreen(void) {
    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = C_DARKEST_BG,
        }) {
        headerBar(S("Settings"), 1);

        CLAY((CLAY_ID("SettingsScroll")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                    .childGap = 2 * (int) cc_density,
                    .padding = {4 * (int) cc_density, 4 * (int) cc_density, 0, 0},
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            for (int i = 0; i < cc_state.settingRowCount; i++) {
                CC_Row *row = &cc_state.settingRows[i];

                CLAY((CLAY_IDI("SettingRow", i)),
                    {
                        .layout = {
                            .layoutDirection = CLAY_LEFT_TO_RIGHT,
                            .sizing = {.width = CLAY_SIZING_GROW(),
                                .height = CLAY_SIZING_FIT()},
                            .padding = {12 * (int) cc_density,
                                12 * (int) cc_density, 10 * (int) cc_density,
                                10 * (int) cc_density},
                            .childGap = 10 * (int) cc_density,
                            .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                        },
                        .backgroundColor = C_SIDEBAR_BG,
                        .cornerRadius = {8 * cc_density, 8 * cc_density,
                            8 * cc_density, 8 * cc_density},
                    }) {
                    CLAY_TEXT(row->title, ccTextWrapNone(15, C_TEXT, 0));

                    CLAY((CLAY_IDI("SettingSpacer", i)),
                        {
                            .layout = {
                                .sizing = {.width = CLAY_SIZING_GROW(),
                                    .height = CLAY_SIZING_FIXED(1)},
                            },
                        }) {
                    }

                    if (row->unread >= 0) {
                        // Boolean toggle row (unread stores on/off)
                        toggleSwitch(row->unread);
                    }
                    else {
                        // Navigation row (unread = -1): chevron
                        CLAY_TEXT(S(">"), ccTextWrapNone(15, C_MUTED, 0));
                    }

                    Clay_OnHover(handleRowClick,
                        (void *) (intptr_t) ((CC_EVENT_TOGGLE_SETTING << 16) | i));
                }
            }
        }
    }
}

// ---------- profile screen ----------

/**
 * Circular profile avatar (image slot CC_PROFILE_AVATAR_ID), with a colored
 * initial as the fallback while no image has been loaded.
 */
static void profileAvatar(float sizeDp) {
    int size = (int) (sizeDp * cc_density);

    Clay_Color fallback = avatarColorFor(cc_state.profileName.chars,
        cc_state.profileName.length);
    char initial[4] = "?";
    int hasInitial = cc_state.profileName.length > 0;
    if (hasInitial) {
        int len = cc_state.profileName.length < 3 ? cc_state.profileName.length : 3;
        for (int i = 0; i < len; i++) {
            initial[i] = cc_state.profileName.chars[i];
        }
        initial[len] = '\0';
    }

    int imageReady = CC_ImageReady(CC_PROFILE_AVATAR_ID);

    CLAY((CLAY_ID("ProfileAvatar")),
        {
            .layout = {
                .sizing = {.width = CLAY_SIZING_FIXED(size),
                    .height = CLAY_SIZING_FIXED(size)},
                .childAlignment = {.x = CLAY_ALIGN_X_CENTER,
                    .y = CLAY_ALIGN_Y_CENTER},
            },
            .image = {.imageData = (void *) (intptr_t) CC_PROFILE_AVATAR_ID},
            .backgroundColor = fallback,
            .cornerRadius = {size / 2.0f, size / 2.0f, size / 2.0f, size / 2.0f},
        }) {
        if (!imageReady && hasInitial) {
            CLAY_TEXT(S(initial), ccTextWrapNone((int) (sizeDp * 0.45f), C_WHITE, 1));
        }
    }
}


static void profileScreen(void) {
    int accent = cc_state.profileAccent;

    Clay_Color bannerColor = C_ACCENT;
    if (accent != 0) {
        bannerColor.r = (float) ((accent >> 16) & 0xFF);
        bannerColor.g = (float) ((accent >> 8) & 0xFF);
        bannerColor.b = (float) (accent & 0xFF);
        bannerColor.a = 255;
    }

    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = C_CHAT_BG,
        }) {
        headerBar(S("Profile"), 1);

        CLAY((CLAY_ID("ProfileScroll")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            // Banner
            CLAY((CLAY_ID("ProfileBanner")),
                {
                    .layout = {
                        .sizing = {.width = CLAY_SIZING_GROW(),
                            .height = CLAY_SIZING_FIXED((int) (90 * cc_density))},
                    },
                    .backgroundColor = bannerColor,
                }) {
            }

            // Avatar overlapping the banner + identity block
            CLAY((CLAY_ID("ProfileIdentity")),
                {
                    .layout = {
                        .layoutDirection = CLAY_LEFT_TO_RIGHT,
                        .sizing = {.width = CLAY_SIZING_GROW(),
                            .height = CLAY_SIZING_FIT()},
                        .padding = {12 * (int) cc_density, 12 * (int) cc_density,
                            8 * (int) cc_density, 0},
                        .childGap = 12 * (int) cc_density,
                        .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                    },
                }) {
                profileAvatar(56);

                CLAY((CLAY_ID("ProfileNames")),
                    {
                        .layout = {
                            .layoutDirection = CLAY_TOP_TO_BOTTOM,
                            .sizing = {.width = CLAY_SIZING_GROW(),
                                .height = CLAY_SIZING_FIT()},
                            .childGap = 2 * (int) cc_density,
                        },
                    }) {
                    CLAY_TEXT(cc_state.profileName, ccTextWrapNone(18, C_TEXT, 1));
                    if (cc_state.profileUsername.length > 0) {
                        CLAY_TEXT(cc_state.profileUsername,
                            ccTextWrapNone(13, C_MUTED, 0));
                    }
                }
            }

            CLAY((CLAY_ID("ProfileDetails")),
                {
                    .layout = {
                        .layoutDirection = CLAY_TOP_TO_BOTTOM,
                        .sizing = {.width = CLAY_SIZING_GROW(),
                            .height = CLAY_SIZING_FIT()},
                        .padding = {12 * (int) cc_density, 12 * (int) cc_density,
                            8 * (int) cc_density, 8 * (int) cc_density},
                        .childGap = 8 * (int) cc_density,
                    },
                }) {
                if (cc_state.profilePronouns.length > 0) {
                    CLAY_TEXT(cc_state.profilePronouns, ccText(13, C_MUTED, 0));
                }

                if (cc_state.profileBio.length > 0) {
                    sectionHeaderLocal(S("ABOUT ME"), 1);
                    CLAY_TEXT(cc_state.profileBio, ccText(14, C_TEXT, 0));
                }

                if (cc_state.profileJoined.length > 0) {
                    sectionHeaderLocal(S("MEMBER SINCE"), 2);
                    CLAY_TEXT(cc_state.profileJoined, ccText(14, C_TEXT, 0));
                }

                if (cc_state.profileRoles.length > 0) {
                    sectionHeaderLocal(S("ROLES"), 3);
                    CLAY_TEXT(cc_state.profileRoles, ccText(14, C_TEXT, 0));
                }
            }
        }
    }
}

// ---------- dispatcher ----------

void CC_BuildChatUI(void) {
    switch (cc_state.activeScreen) {
        case CC_SCREEN_CHAT:
            chatScreen();
            break;
        case CC_SCREEN_MAIN:
            mainScreen();
            break;
        case CC_SCREEN_CHANNELS:
            channelScreen();
            break;
        case CC_SCREEN_SETTINGS:
            settingsScreen();
            break;
        case CC_SCREEN_PROFILE:
            profileScreen();
            break;
        default:
            break;
    }
}
