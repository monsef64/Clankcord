/**
 * GLES 1.0 fixed-function renderer for Clay. Draws rectangles, borders and
 * baked stb_truetype text with scissored clipping, matching Clay's
 * top-down coordinate system.
 */
// Must be defined before the first include of stb_truetype.h (which happens
// inside common.h)
#define STB_TRUETYPE_IMPLEMENTATION
#include "common.h"

#include <GLES/gl.h>
#include <android/log.h>
#include <malloc.h>
#include <stdio.h>
#include <string.h>

#define ATLAS_WIDTH 1024
#define ATLAS_HEIGHT 1024
#define FIRST_GLYPH 32
#define NUM_GLYPHS 96

#define LOG_TAG "ClankcordNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef struct {
    stbtt_bakedchar chars[NUM_GLYPHS];
    unsigned int texture;
    int bakedSize;
} CC_Font;

static int screenW = 0;
static int screenH = 0;
static CC_Font font;
static int fontLoaded = 0;
static float density = 1.0f;
float cc_density = 1.0f;
static void *arenaMemory = NULL;
static int clayInitialized = 0;

static void ClayErrorHandler(Clay_ErrorData errorData) {
    LOGE("Clay error %d: %.*s", errorData.errorType,
        errorData.errorText.length, errorData.errorText.chars);
}

/**
 * Decode one UTF-8 codepoint, returning the byte length (always >= 1).
 */
static int utf8Decode(const char *s, int remaining, int *outCodepoint) {
    unsigned char c = (unsigned char) s[0];

    if (c < 0x80) {
        *outCodepoint = c;
        return 1;
    }
    if ((c & 0xE0) == 0xC0 && remaining >= 2) {
        *outCodepoint = ((c & 0x1F) << 6) | (s[1] & 0x3F);
        return 2;
    }
    if ((c & 0xF0) == 0xE0 && remaining >= 3) {
        *outCodepoint = ((c & 0x0F) << 12) | ((s[1] & 0x3F) << 6) | (s[2] & 0x3F);
        return 3;
    }
    if ((c & 0xF8) == 0xF0 && remaining >= 4) {
        *outCodepoint = ((c & 0x07) << 18) | ((s[1] & 0x3F) << 12) |
            ((s[2] & 0x3F) << 6) | (s[3] & 0x3F);
        return 4;
    }

    *outCodepoint = '?';
    return 1;
}

static stbtt_fontinfo loadedFontInfo;

static GLuint bakeFont(const unsigned char *ttfData, int ttfSize, int pixelSize) {
    if (!stbtt_InitFont(&loadedFontInfo, ttfData, 0)) {
        return 0;
    }
    cc_fontInfo = &loadedFontInfo;
    cc_fontScale = stbtt_ScaleForPixelHeight(&loadedFontInfo, (float) pixelSize);

    unsigned char *bitmap = (unsigned char *) malloc(ATLAS_WIDTH * ATLAS_HEIGHT);
    if (bitmap == NULL) return 0;

    stbtt_bakedchar *chars = font.chars;
    stbtt_BakeFontBitmap(ttfData, 0, (float) pixelSize, bitmap,
        ATLAS_WIDTH, ATLAS_HEIGHT, FIRST_GLYPH, NUM_GLYPHS, chars);
    font.bakedSize = pixelSize;

    // Convert the 8-bit alpha bitmap to RGBA so that blending gives
    // colored text (GL_ALPHA would force black text in fixed function)
    unsigned char *rgba = (unsigned char *) malloc(ATLAS_WIDTH * ATLAS_HEIGHT * 4);
    if (rgba == NULL) {
        free(bitmap);
        return 0;
    }

    for (int i = 0; i < ATLAS_WIDTH * ATLAS_HEIGHT; i++) {
        rgba[i * 4] = 255;
        rgba[i * 4 + 1] = 255;
        rgba[i * 4 + 2] = 255;
        rgba[i * 4 + 3] = bitmap[i];
    }
    free(bitmap);

    GLuint texture = 0;
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, ATLAS_WIDTH, ATLAS_HEIGHT, 0,
        GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    free(rgba);

    return texture;
}

void CC_InitRenderer(int width, int height, float densityValue,
    const char *const *fontPaths, int fontPathCount) {
    screenW = width;
    screenH = height;
    density = densityValue;
    cc_density = densityValue;

    int bodySize = (int) (16 * density + 0.5f);
    if (bodySize < 12) bodySize = 12;

    memset(&font, 0, sizeof(font));

    for (int i = 0; i < fontPathCount; i++) {
        FILE *f = fopen(fontPaths[i], "rb");
        if (f == NULL) continue;

        fseek(f, 0, SEEK_END);
        long size = ftell(f);
        fseek(f, 0, SEEK_SET);

        if (size > 0 && size < 64 * 1024 * 1024) {
            unsigned char *data = (unsigned char *) malloc((size_t) size);
            if (data != NULL) {
                size_t read = fread(data, 1, (size_t) size, f);
                fclose(f);

                if (read == (size_t) size) {
                    font.texture = bakeFont(data, (int) size, bodySize);
                    free(data);

                    if (font.texture != 0) {
                        fontLoaded = 1;
                        LOGI("Font loaded from %s at %d px", fontPaths[i], bodySize);
                        break;
                    }
                }
                else {
                    free(data);
                }
            }
        }
        else {
            fclose(f);
        }
    }

    if (!fontLoaded) {
        LOGE("No usable font found; text will not render");
    }

    // Initialize Clay with a generously sized arena
    size_t arenaSize = Clay_MinMemorySize();
    arenaMemory = malloc(arenaSize);
    if (arenaMemory == NULL) {
        LOGE("Failed to allocate Clay arena of %lu bytes", (unsigned long) arenaSize);
        return;
    }

    Clay_Arena arena = Clay_CreateArenaWithCapacityAndMemory(arenaSize, arenaMemory);
    Clay_Initialize(arena, (Clay_Dimensions) {(float) width, (float) height},
        (Clay_ErrorHandler) {ClayErrorHandler, 0});
    Clay_SetMeasureTextFunction(CC_MeasureText, NULL);
    clayInitialized = 1;

    glDisable(GL_DEPTH_TEST);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glClearColor(0.066f, 0.066f, 0.066f, 1.0f);

    // Integer-only formatting: bionic's printf on very old Android versions
    // lacks float and %z support (this only affects log text)
    LOGI("Renderer initialized (%dx%d, density %d.%02d)", width, height,
        (int) density, (int) (density * 100) % 100);
}

void CC_ResizeRenderer(int width, int height) {
    screenW = width;
    screenH = height;

    if (clayInitialized) {
        Clay_SetLayoutDimensions((Clay_Dimensions) {(float) width, (float) height});
    }
}

static void setColor(Clay_Color color) {
    glColor4f(color.r / 255.0f, color.g / 255.0f, color.b / 255.0f,
        color.a / 255.0f);
}

static void drawRect(float x, float y, float w, float h, Clay_Color color) {
    if (w <= 0 || h <= 0) return;

    setColor(color);
    glEnableClientState(GL_VERTEX_ARRAY);

    GLfloat vertices[8];
    vertices[0] = x;
    vertices[1] = y;
    vertices[2] = x + w;
    vertices[3] = y;
    vertices[4] = x + w;
    vertices[5] = y + h;
    vertices[6] = x;
    vertices[7] = y + h;

    glVertexPointer(2, GL_FLOAT, 0, vertices);
    glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
    glDisableClientState(GL_VERTEX_ARRAY);
}

static void drawText(Clay_BoundingBox box, Clay_String text, Clay_Color color,
    float fontSize) {
    if (!fontLoaded || text.length <= 0) return;

    glBindTexture(GL_TEXTURE_2D, font.texture);
    glEnable(GL_TEXTURE_2D);
    glEnableClientState(GL_VERTEX_ARRAY);
    glEnableClientState(GL_TEXTURE_COORD_ARRAY);
    glTexEnvi(GL_TEXTURE_ENV, GL_TEXTURE_ENV_MODE, GL_MODULATE);

    float scale = (float) fontSize / (float) font.bakedSize;
    // The pen advances in baked-atlas pixels; glyphs are drawn scaled around
    // the current pen position so advances shrink with the font size too.
    float ux = 0;
    float uy = 0;

    int i = 0;
    while (i < text.length) {
        int codepoint;
        i += utf8Decode(text.chars + i, text.length - i, &codepoint);

        if (codepoint < FIRST_GLYPH || codepoint >= FIRST_GLYPH + NUM_GLYPHS) {
            // Glyph not baked (emoji, CJK, etc.): advance a rough space width
            ux += (fontSize * 0.3f) / scale;
            continue;
        }

        float prevUx = ux;
        stbtt_aligned_quad q;
        stbtt_GetBakedQuad(font.chars, ATLAS_WIDTH, ATLAS_HEIGHT,
            codepoint - FIRST_GLYPH, &ux, &uy, &q, 1);

        if (q.x1 <= q.x0) continue;

        // Position the scaled quad relative to the pen position from before
        // the quad was created (stbtt advances the pen inside the call)
        float x0 = box.x + (q.x0 - prevUx) * scale;
        float x1 = box.x + (q.x1 - prevUx) * scale;
        float y0 = box.y + (q.y0 - uy) * scale;
        float y1 = box.y + (q.y1 - uy) * scale;

        setColor(color);

        GLfloat vertices[8] = {
            x0, y0,
            x1, y0,
            x1, y1,
            x0, y1,
        };
        GLfloat texCoords[8] = {
            q.s0, q.t0,
            q.s1, q.t0,
            q.s1, q.t1,
            q.s0, q.t1,
        };

        glVertexPointer(2, GL_FLOAT, 0, vertices);
        glTexCoordPointer(2, GL_FLOAT, 0, texCoords);
        glDrawArrays(GL_TRIANGLE_FAN, 0, 4);
    }

    glDisableClientState(GL_TEXTURE_COORD_ARRAY);
    glDisableClientState(GL_VERTEX_ARRAY);
    glDisable(GL_TEXTURE_2D);
}

void CC_RenderFrame(void) {
    if (!clayInitialized) return;

    pthread_mutex_lock(&cc_state.lock);

    // Apply pointer updates that arrived on other threads
    if (cc_state.hasPendingPointer) {
        Clay_SetPointerState((Clay_Vector2) {cc_state.pendingX, cc_state.pendingY},
            cc_state.pendingDown != 0);
        cc_state.hasPendingPointer = 0;
    }

    // Drag scrolling is derived from the pointer position by Clay itself;
    // the delta parameter is only used for mouse wheel input (not present).
    Clay_UpdateScrollContainers(true, (Clay_Vector2) {0, 0}, 0.016f);

    Clay_SetLayoutDimensions((Clay_Dimensions) {(float) screenW, (float) screenH});
    Clay_BeginLayout();
    CC_BuildChatUI();

    Clay_RenderCommandArray commands = Clay_EndLayout(0.016f);

    glViewport(0, 0, screenW, screenH);
    glClearColor(0.066f, 0.066f, 0.066f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    // Clay uses a top-down coordinate system: flip y with the projection
    glMatrixMode(GL_PROJECTION);
    glLoadIdentity();
    glOrthof(0, (float) screenW, (float) screenH, 0, -1, 1);
    glMatrixMode(GL_MODELVIEW);
    glLoadIdentity();

    // Chat list behavior: stick to the bottom on new messages, and request
    // older history when the user scrolls all the way up.
    Clay_ScrollContainerData scroll = Clay_GetScrollContainerData(CLAY_ID("MessageList"));
    if (scroll.found &&
        scroll.contentDimensions.height > scroll.scrollContainerDimensions.height) {
        float maxScroll =
            scroll.contentDimensions.height - scroll.scrollContainerDimensions.height;
        // Clay scroll positions are negative when scrolled down
        float *pos = &scroll.scrollPosition->y;

        // Stick to the bottom on new content, but only if the user was
        // already there (never yank them down while reading history)
        if (cc_state.forceScrollBottom && cc_state.wasAtBottom) {
            *pos = -maxScroll;
        }

        int atBottom = *pos <= -maxScroll + 8.0f * cc_density;
        cc_state.wasAtBottom = atBottom;

        int atTop = *pos >= -0.5f;
        if (atTop && !cc_state.wasAtTop && cc_state.messageCount > 0) {
            CC_EmitEvent(CC_EVENT_LOAD_OLDER, 0, 0, NULL);
        }
        cc_state.wasAtTop = atTop;
    }
    cc_state.forceScrollBottom = 0;

    for (int i = 0; i < commands.length; i++) {
        Clay_RenderCommand *command = Clay_RenderCommandArray_Get(&commands, i);
        Clay_BoundingBox box = command->boundingBox;
        Clay_RenderData data = command->renderData;

        switch (command->commandType) {
            case CLAY_RENDER_COMMAND_TYPE_RECTANGLE: {
                drawRect(box.x, box.y, box.width, box.height,
                    data.rectangle.backgroundColor);
                break;
            }
            case CLAY_RENDER_COMMAND_TYPE_BORDER: {
                Clay_BorderRenderData border = data.border;
                if (border.width.top > 0) {
                    drawRect(box.x, box.y, box.width, (float) border.width.top,
                        border.color);
                }
                if (border.width.bottom > 0) {
                    drawRect(box.x, box.y + box.height - border.width.bottom,
                        box.width, (float) border.width.bottom, border.color);
                }
                if (border.width.left > 0) {
                    drawRect(box.x, box.y, (float) border.width.left, box.height,
                        border.color);
                }
                if (border.width.right > 0) {
                    drawRect(box.x + box.width - border.width.right, box.y,
                        (float) border.width.right, box.height, border.color);
                }
                break;
            }
            case CLAY_RENDER_COMMAND_TYPE_TEXT: {
                Clay_StringSlice slice = data.text.stringContents;
                Clay_String textString;
                textString.isStaticallyAllocated = false;
                textString.length = slice.length;
                textString.chars = slice.chars;

                drawText(box, textString, data.text.textColor,
                    (float) data.text.fontSize);
                break;
            }
            case CLAY_RENDER_COMMAND_TYPE_SCISSOR_START: {
                glScissor((int) box.x, screenH - (int) (box.y + box.height),
                    (int) box.width, (int) box.height);
                glEnable(GL_SCISSOR_TEST);
                break;
            }
            case CLAY_RENDER_COMMAND_TYPE_SCISSOR_END: {
                glDisable(GL_SCISSOR_TEST);
                break;
            }
            default: {
                break;
            }
        }
    }

    pthread_mutex_unlock(&cc_state.lock);
}
