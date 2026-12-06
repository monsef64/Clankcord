/**
 * GLES 1.0 fixed-function renderer for Clay. Draws rectangles (with rounded
 * corners), borders, baked stb_truetype text (regular and bold fonts) and
 * stb_image-decoded avatar textures with scissored clipping, matching Clay's
 * top-down coordinate system.
 */
// Must be defined before the first include of stb_truetype.h (which happens
// inside common.h)
#define STB_TRUETYPE_IMPLEMENTATION
// stb_image is compiled in this translation unit only
#define STB_IMAGE_IMPLEMENTATION
#define STB_IMAGE_STATIC
#include "common.h"

#include <GLES/gl.h>
#include <android/log.h>
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <string.h>

#include "stb/stb_image.h"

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

typedef struct {
    int used;
    int ready;             // decoded and uploaded as a GL texture
    unsigned int texture;
    int pending;           // encoded bytes waiting for the GL thread
    unsigned char *bytes;  // encoded PNG/JPEG data (owned)
    int size;
    unsigned int oldTexture;  // texture to delete on the GL thread
} CC_Image;

static int screenW = 0;
static int screenH = 0;
// font 0 = regular, font 1 = bold
static CC_Font fonts[2];
static int fontLoaded[2];
static float density = 1.0f;
float cc_density = 1.0f;
static void *arenaMemory = NULL;
static int clayInitialized = 0;

const stbtt_fontinfo *cc_fontInfo[2] = {NULL, NULL};
float cc_fontScale[2] = {1.0f, 1.0f};

static CC_Image images[CC_MAX_IMAGES];
static pthread_mutex_t imageLock = PTHREAD_MUTEX_INITIALIZER;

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

static stbtt_fontinfo loadedFontInfo[2];

static GLuint bakeFont(int fontIndex, const unsigned char *ttfData, int ttfSize,
    int pixelSize) {
    if (!stbtt_InitFont(&loadedFontInfo[fontIndex], ttfData, 0)) {
        return 0;
    }

    unsigned char *bitmap = (unsigned char *) malloc(ATLAS_WIDTH * ATLAS_HEIGHT);
    if (bitmap == NULL) return 0;

    stbtt_bakedchar *chars = fonts[fontIndex].chars;
    stbtt_BakeFontBitmap(ttfData, 0, (float) pixelSize, bitmap,
        ATLAS_WIDTH, ATLAS_HEIGHT, FIRST_GLYPH, NUM_GLYPHS, chars);
    fonts[fontIndex].bakedSize = pixelSize;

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

    cc_fontInfo[fontIndex] = &loadedFontInfo[fontIndex];
    cc_fontScale[fontIndex] =
        stbtt_ScaleForPixelHeight(&loadedFontInfo[fontIndex], (float) pixelSize);

    return texture;
}

void CC_SetImageBytes(int id, const unsigned char *bytes, int size) {
    if (id < 0 || id >= CC_MAX_IMAGES || bytes == NULL || size <= 0) return;

    pthread_mutex_lock(&imageLock);

    CC_Image *image = &images[id];

    // GL calls (texture deletion) must happen on the GL thread, so an old
    // texture is queued and deleted during the next upload pass
    if (image->ready) {
        image->oldTexture = image->texture;
        image->ready = 0;
        image->texture = 0;
    }

    unsigned char *copy = (unsigned char *) malloc((size_t) size);
    if (copy == NULL) {
        pthread_mutex_unlock(&imageLock);
        return;
    }
    memcpy(copy, bytes, (size_t) size);

    free(image->bytes);
    image->bytes = copy;
    image->size = size;
    image->pending = 1;
    image->used = 1;

    pthread_mutex_unlock(&imageLock);
}

int CC_ImageReady(int id) {
    if (id < 0 || id >= CC_MAX_IMAGES) return 0;
    return images[id].ready;
}

/**
 * Decode and upload images whose bytes were pushed from other threads.
 * Must run on the GL thread.
 */
static void uploadPendingImages(void) {
    pthread_mutex_lock(&imageLock);

    for (int i = 0; i < CC_MAX_IMAGES; i++) {
        CC_Image *image = &images[i];

        // Delete superseded textures (queued by CC_SetImageBytes)
        if (image->oldTexture != 0) {
            glDeleteTextures(1, &image->oldTexture);
            image->oldTexture = 0;
        }

        if (!image->pending || image->bytes == NULL) continue;

        int w = 0, h = 0, channels = 0;
        unsigned char *pixels = stbi_load_from_memory(image->bytes, image->size,
            &w, &h, &channels, 4);
        free(image->bytes);
        image->bytes = NULL;
        image->pending = 0;

        if (pixels == NULL || w <= 0 || h <= 0) {
            LOGE("Failed to decode image %d", i);
            continue;
        }

        GLuint texture = 0;
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA,
            GL_UNSIGNED_BYTE, pixels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        free(pixels);

        image->texture = texture;
        image->ready = 1;
    }

    pthread_mutex_unlock(&imageLock);
}

static void probeFont(int fontIndex, const char *const *paths, int pathCount,
    int pixelSize) {
    for (int i = 0; i < pathCount; i++) {
        FILE *f = fopen(paths[i], "rb");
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
                    fonts[fontIndex].texture =
                        bakeFont(fontIndex, data, (int) size, pixelSize);
                    free(data);

                    if (fonts[fontIndex].texture != 0) {
                        fontLoaded[fontIndex] = 1;
                        LOGI("Font %d loaded from %s at %d px", fontIndex,
                            paths[i], pixelSize);
                        return;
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
}

void CC_InitRenderer(int width, int height, float densityValue,
    const char *const *regularPaths, int regularPathCount,
    const char *const *boldPaths, int boldPathCount) {
    screenW = width;
    screenH = height;
    density = densityValue;
    cc_density = densityValue;

    int bodySize = (int) (15 * density + 0.5f);
    if (bodySize < 12) bodySize = 12;

    memset(&fonts, 0, sizeof(fonts));
    fontLoaded[0] = 0;
    fontLoaded[1] = 0;

    probeFont(CC_FONT_REGULAR, regularPaths, regularPathCount, bodySize);
    probeFont(CC_FONT_BOLD, boldPaths, boldPathCount, bodySize);

    // A missing bold font falls back to regular metrics and rendering
    if (!fontLoaded[CC_FONT_BOLD] && fontLoaded[CC_FONT_REGULAR]) {
        fonts[CC_FONT_BOLD] = fonts[CC_FONT_REGULAR];
        loadedFontInfo[CC_FONT_BOLD] = loadedFontInfo[CC_FONT_REGULAR];
        cc_fontInfo[CC_FONT_BOLD] = &loadedFontInfo[CC_FONT_BOLD];
        cc_fontScale[CC_FONT_BOLD] = cc_fontScale[CC_FONT_REGULAR];
        fontLoaded[CC_FONT_BOLD] = 1;
    }

    if (!fontLoaded[CC_FONT_REGULAR]) {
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
    glClearColor(0.118f, 0.122f, 0.133f, 1.0f);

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

#define CIRCLE_SEGMENTS 12

/**
 * Draw a solid-color circular arc (quarter circles make rounded corners,
 * full circles make avatars and knobs).
 */
static void drawFan(float cx, float cy, float radius, float a0, float a1,
    Clay_Color color) {
    if (radius <= 0) return;

    setColor(color);
    glEnableClientState(GL_VERTEX_ARRAY);

    GLfloat vertices[(CIRCLE_SEGMENTS + 2) * 2];
    vertices[0] = cx;
    vertices[1] = cy;

    for (int i = 0; i <= CIRCLE_SEGMENTS; i++) {
        float angle = a0 + (a1 - a0) * ((float) i / (float) CIRCLE_SEGMENTS);
        vertices[(i + 1) * 2] = cx + radius * cosf(angle);
        vertices[(i + 1) * 2 + 1] = cy + radius * sinf(angle);
    }

    glVertexPointer(2, GL_FLOAT, 0, vertices);
    glDrawArrays(GL_TRIANGLE_FAN, 0, CIRCLE_SEGMENTS + 2);
    glDisableClientState(GL_VERTEX_ARRAY);
}

/**
 * Draw a rectangle with uniformly rounded corners.
 */
static void drawRoundedRect(float x, float y, float w, float h, float radius,
    Clay_Color color) {
    if (w <= 0 || h <= 0) return;

    float r = radius;
    if (r > w / 2) r = w / 2;
    if (r > h / 2) r = h / 2;
    if (r < 1) {
        drawRect(x, y, w, h, color);
        return;
    }

    // Body and edge strips
    drawRect(x + r, y, w - 2 * r, h, color);
    drawRect(x, y + r, r, h - 2 * r, color);
    drawRect(x + w - r, y + r, r, h - 2 * r, color);

    // Corner arcs (y axis points down)
    drawFan(x + r, y + r, r, 3.14159265f, 4.71238898f, color);       // top left
    drawFan(x + w - r, y + r, r, 4.71238898f, 6.28318530f, color);   // top right
    drawFan(x + w - r, y + h - r, r, 0.0f, 1.57079632f, color);      // bottom right
    drawFan(x + r, y + h - r, r, 1.57079632f, 3.14159265f, color);   // bottom left
}

/**
 * Draw a circular avatar: a textured fan when the image is loaded, or a
 * solid circle in the fallback color otherwise.
 */
static void drawAvatar(float x, float y, float size, int imageId,
    Clay_Color fallback) {
    float cx = x + size / 2;
    float cy = y + size / 2;
    float radius = size / 2;

    CC_Image *image = NULL;
    if (imageId >= 0 && imageId < CC_MAX_IMAGES && images[imageId].ready) {
        image = &images[imageId];
    }

    if (image == NULL) {
        drawFan(cx, cy, radius, 0.0f, 6.28318530f, fallback);
        return;
    }

    glBindTexture(GL_TEXTURE_2D, image->texture);
    glEnable(GL_TEXTURE_2D);
    glEnableClientState(GL_VERTEX_ARRAY);
    glEnableClientState(GL_TEXTURE_COORD_ARRAY);

    GLfloat vertices[(CIRCLE_SEGMENTS + 2) * 2];
    GLfloat texCoords[(CIRCLE_SEGMENTS + 2) * 2];
    vertices[0] = cx;
    vertices[1] = cy;
    texCoords[0] = 0.5f;
    texCoords[1] = 0.5f;

    for (int i = 0; i <= CIRCLE_SEGMENTS; i++) {
        float angle = 6.28318530f * ((float) i / (float) CIRCLE_SEGMENTS);
        float dx = cosf(angle);
        float dy = sinf(angle);
        vertices[(i + 1) * 2] = cx + radius * dx;
        vertices[(i + 1) * 2 + 1] = cy + radius * dy;
        texCoords[(i + 1) * 2] = 0.5f + dx * 0.5f;
        texCoords[(i + 1) * 2 + 1] = 0.5f + dy * 0.5f;
    }

    glVertexPointer(2, GL_FLOAT, 0, vertices);
    glTexCoordPointer(2, GL_FLOAT, 0, texCoords);
    glDrawArrays(GL_TRIANGLE_FAN, 0, CIRCLE_SEGMENTS + 2);

    glDisableClientState(GL_TEXTURE_COORD_ARRAY);
    glDisableClientState(GL_VERTEX_ARRAY);
    glDisable(GL_TEXTURE_2D);
}

static void drawText(Clay_BoundingBox box, Clay_String text, Clay_Color color,
    float fontSize, int fontId) {
    int font = (fontId == CC_FONT_BOLD && fontLoaded[CC_FONT_BOLD])
        ? CC_FONT_BOLD : CC_FONT_REGULAR;
    if (!fontLoaded[font] || text.length <= 0) return;

    glBindTexture(GL_TEXTURE_2D, fonts[font].texture);
    glEnable(GL_TEXTURE_2D);
    glEnableClientState(GL_VERTEX_ARRAY);
    glEnableClientState(GL_TEXTURE_COORD_ARRAY);
    glTexEnvi(GL_TEXTURE_ENV, GL_TEXTURE_ENV_MODE, GL_MODULATE);

    float scale = (float) fontSize / (float) fonts[font].bakedSize;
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
        stbtt_GetBakedQuad(fonts[font].chars, ATLAS_WIDTH, ATLAS_HEIGHT,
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

    uploadPendingImages();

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
    glClearColor(0.118f, 0.122f, 0.133f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    // Clay uses a top-down coordinate system: flip y with the projection
    glMatrixMode(GL_PROJECTION);
    glLoadIdentity();
    glOrthof(0, (float) screenW, (float) screenH, 0, -1, 1);
    glMatrixMode(GL_MODELVIEW);
    glLoadIdentity();

    // Chat list behavior: stick to the bottom on new messages, and request
    // older history when the user scrolls all the way up.
    if (cc_state.activeScreen == CC_SCREEN_CHAT) {
        Clay_ScrollContainerData scroll =
            Clay_GetScrollContainerData(CLAY_ID("MessageList"));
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
    }

    for (int i = 0; i < commands.length; i++) {
        Clay_RenderCommand *command = Clay_RenderCommandArray_Get(&commands, i);
        Clay_BoundingBox box = command->boundingBox;
        Clay_RenderData data = command->renderData;

        switch (command->commandType) {
            case CLAY_RENDER_COMMAND_TYPE_RECTANGLE: {
                drawRoundedRect(box.x, box.y, box.width, box.height,
                    data.rectangle.cornerRadius.topLeft,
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
                    (float) data.text.fontSize, data.text.fontId);
                break;
            }
            case CLAY_RENDER_COMMAND_TYPE_IMAGE: {
                int imageId = (int) (intptr_t) data.image.imageData;
                drawAvatar(box.x, box.y, box.width, imageId,
                    data.image.backgroundColor);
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
