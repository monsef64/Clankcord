/**
 * Chat screen layout built with Clay: title bar, scrollable message list
 * with reaction chips, and interaction callbacks that emit events to Java.
 */
#include "common.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static float uiDensity = 1.0f;
static Clay_Color colorBackground = {17, 17, 17, 255};
static Clay_Color colorTitleBar = {24, 24, 24, 255};
static Clay_Color colorRowMention = {26, 80, 110, 90};
static Clay_Color colorChip = {51, 51, 51, 255};
static Clay_Color colorChipMine = {88, 101, 242, 255};
static Clay_Color colorAccent = {51, 181, 229, 255};
static Clay_Color colorText = {235, 235, 235, 255};
static Clay_Color colorTextDim = {150, 150, 150, 255};

static Clay_String makeString(const char *chars, int32_t length) {
    Clay_String s;
    s.isStaticallyAllocated = false;
    s.length = length;
    s.chars = chars;
    return s;
}

/**
 * Whether the pointer that was just released moved little enough since the
 * press started to count as a tap (as opposed to a scroll drag).
 */
static int isTap(Clay_PointerData pointerData) {
    if (pointerData.state != CLAY_POINTER_DATA_RELEASED_THIS_FRAME) return 0;

    float dx = cc_state.pendingX - cc_state.pressX;
    float dy = cc_state.pendingY - cc_state.pressY;
    float max = 12.0f * cc_density;
    return dx * dx + dy * dy < max * max;
}

static void handleBackClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    (void) userData;
    if (isTap(pointerData)) {
        CC_EmitEvent(CC_EVENT_BACK, 0, 0, NULL);
    }
}

static void handleMessageClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    if (!isTap(pointerData)) return;

    // Clay hover events propagate to ancestors: if the press landed on one
    // of this message's reaction chips, let the chip handle it exclusively.
    int index = (int) (intptr_t) userData;
    CC_Message *message = &cc_state.messages[index];
    for (int chip = 0; chip < message->reactionCount; chip++) {
        if (Clay_PointerOver(CLAY_IDI("Reaction", index * 1000 + chip))) return;
    }

    CC_EmitEvent(CC_EVENT_OPEN_PROFILE, index, 0, NULL);
}

static void handleReactionClick(Clay_ElementId elementId, Clay_PointerData pointerData,
    void *userData) {
    (void) elementId;
    if (isTap(pointerData)) {
        int packed = (int) (intptr_t) userData;
        CC_EmitEvent(CC_EVENT_TOGGLE_REACTION, packed / 1000, packed % 1000, NULL);
    }
}

/**
 * Parse a reaction chip's "emoji:count:mine" segment.
 */
static void reactionChip(Clay_String *segment, int msgIndex, int chipIndex) {
    char emoji[32];
    int count = 0;
    int mine = 0;

    // Copy the segment into a mutable buffer for splitting
    char buffer[128];
    int len = segment->length < 127 ? segment->length : 127;
    memcpy(buffer, segment->chars, (size_t) len);
    buffer[len] = '\0';

    char *colon1 = strchr(buffer, ':');
    if (colon1 == NULL) return;
    *colon1 = '\0';

    int emojiLen = (int) (colon1 - buffer);
    if (emojiLen > 31) emojiLen = 31;
    memcpy(emoji, buffer, (size_t) emojiLen);
    emoji[emojiLen] = '\0';

    count = (int) strtol(colon1 + 1, NULL, 10);
    char *colon2 = strchr(colon1 + 1, ':');
    if (colon2 != NULL) mine = (int) strtol(colon2 + 1, NULL, 10);

    char chipText[40];
    snprintf(chipText, sizeof(chipText), "%s %d", emoji, count);

    CLAY((CLAY_IDI("Reaction", msgIndex * 1000 + chipIndex)),
        {
            .layout = {
                .padding = {8 * (int) uiDensity, 8 * (int) uiDensity,
                    4 * (int) uiDensity, 4 * (int) uiDensity},
                .childGap = 0,
            },
            .backgroundColor = mine ? colorChipMine : colorChip,
        }) {
        CLAY_TEXT(makeString(chipText, (int32_t) strlen(chipText)),
            CLAY_TEXT_CONFIG({
                .textColor = colorText,
                .fontSize = (uint16_t) (12 * uiDensity),
            }));

        Clay_OnHover(handleReactionClick,
            (void *) (intptr_t) (msgIndex * 1000 + chipIndex));
    }
}

static void messageRow(int index, CC_Message *message) {
    // Mentioned messages get a highlighted background, like in the Java UI
    Clay_Color rowBackground = message->isMention ? colorRowMention : colorBackground;

    CLAY((CLAY_IDI("Message", index)),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_FIT()},
                .padding = {10 * (int) uiDensity, 10 * (int) uiDensity,
                    6 * (int) uiDensity, 6 * (int) uiDensity},
                .childGap = 2 * (int) uiDensity,
            },
            .backgroundColor = rowBackground,
        }) {
        if (message->isFirstInCluster) {
            // Author row: name, timestamp
            CLAY((CLAY_IDI("AuthorRow", index)),
                {
                    .layout = {
                        .layoutDirection = CLAY_LEFT_TO_RIGHT,
                        .sizing = {.width = CLAY_SIZING_GROW(),
                            .height = CLAY_SIZING_FIT()},
                        .childGap = 8 * (int) uiDensity,
                        .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                    },
                }) {
                CLAY_TEXT(message->author,
                    CLAY_TEXT_CONFIG({
                        .textColor = colorAccent,
                        .fontSize = (uint16_t) (16 * uiDensity),
                    }));
                CLAY_TEXT(message->time,
                    CLAY_TEXT_CONFIG({
                        .textColor = colorTextDim,
                        .fontSize = (uint16_t) (12 * uiDensity),
                    }));
            }
        }

        if (message->content.length > 0) {
            CLAY_TEXT(message->content,
                CLAY_TEXT_CONFIG({
                    .textColor = colorText,
                    .fontSize = (uint16_t) (16 * uiDensity),
                }));
        }

        if (message->reactionCount > 0) {
            CLAY((CLAY_IDI("Reactions", index)),
                {
                    .layout = {
                        .layoutDirection = CLAY_LEFT_TO_RIGHT,
                        .sizing = {.width = CLAY_SIZING_GROW(),
                            .height = CLAY_SIZING_FIT()},
                        .childGap = 4 * (int) uiDensity,
                    },
                }) {
                // Walk through the "|" separated chip segments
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

        // Tap anywhere on a message opens the author's profile
        Clay_OnHover(handleMessageClick, (void *) (intptr_t) index);
    }
}

// Called from CC_RenderFrame with the state lock already held.
void CC_BuildChatUI(void) {
    uiDensity = cc_density;

    CLAY((CLAY_ID("Root")),
        {
            .layout = {
                .layoutDirection = CLAY_TOP_TO_BOTTOM,
                .sizing = {.width = CLAY_SIZING_GROW(), .height = CLAY_SIZING_GROW()},
            },
            .backgroundColor = colorBackground,
        }) {
        // Title bar
        CLAY((CLAY_ID("TitleBar")),
            {
                .layout = {
                    .layoutDirection = CLAY_LEFT_TO_RIGHT,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_FIXED((int) (44 * uiDensity))},
                    .padding = {12 * (int) uiDensity, 12 * (int) uiDensity,
                        0, 0},
                    .childAlignment = {.y = CLAY_ALIGN_Y_CENTER},
                    .childGap = 10 * (int) uiDensity,
                },
                .backgroundColor = colorTitleBar,
            }) {
            CLAY((CLAY_ID("BackButton")),
                {
                    .layout = {
                        .sizing = {.width = CLAY_SIZING_FIT(),
                            .height = CLAY_SIZING_FIT()},
                        .padding = {6 * (int) uiDensity, 6 * (int) uiDensity,
                            6 * (int) uiDensity, 6 * (int) uiDensity},
                    },
                }) {
                CLAY_TEXT(CLAY_STRING("< Back"),
                    CLAY_TEXT_CONFIG({
                        .textColor = colorAccent,
                        .fontSize = (uint16_t) (14 * uiDensity),
                    }));
                Clay_OnHover(handleBackClick, NULL);
            }

            CLAY_TEXT(cc_state.channelName,
                CLAY_TEXT_CONFIG({
                    .textColor = colorText,
                    .fontSize = (uint16_t) (16 * uiDensity),
                }));
        }

        // Message list: a scroll container
        CLAY((CLAY_ID("MessageList")),
            {
                .layout = {
                    .layoutDirection = CLAY_TOP_TO_BOTTOM,
                    .sizing = {.width = CLAY_SIZING_GROW(),
                        .height = CLAY_SIZING_GROW()},
                    .childGap = 2 * (int) uiDensity,
                },
                .clip = {.vertical = true, .childOffset = Clay_GetScrollOffset()},
            }) {
            for (int i = 0; i < cc_state.messageCount; i++) {
                messageRow(i, &cc_state.messages[i]);
            }
        }
    }
}
