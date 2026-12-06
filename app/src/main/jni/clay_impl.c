/**
 * Clay implementation translation unit plus the text measurement function
 * shared by the renderer and the UI.
 *
 * The implementation macro must be defined before the first include of
 * clay.h, which happens through common.h.
 */
#define CLAY_IMPLEMENTATION
#include "common.h"

#include <string.h>

// Per-font metrics, set by the renderer while baking fonts.
// Index 0 = regular, 1 = bold (a missing bold font falls back to regular).
float cc_fontScale[2] = {1.0f, 1.0f};
const stbtt_fontinfo *cc_fontInfo[2] = {NULL, NULL};

/**
 * Measure a text slice with the font selected by config->fontId. Clay calls
 * this with word slices when wrapping, so it must handle any slice of text.
 */
Clay_Dimensions CC_MeasureText(Clay_StringSlice text, Clay_TextElementConfig *config,
    void *userData) {
    (void) userData;

    int fontId = (config != NULL && config->fontId == CC_FONT_BOLD &&
        cc_fontInfo[CC_FONT_BOLD] != NULL)
        ? CC_FONT_BOLD : CC_FONT_REGULAR;

    if (cc_fontInfo[fontId] == NULL) {
        Clay_Dimensions dim = {0, 0};
        return dim;
    }

    const stbtt_fontinfo *font = cc_fontInfo[fontId];

    float width = 0;
    float lineHeight = 0;
    float fontSizeHeight =
        (config != NULL && config->fontSize > 0) ? (float) config->fontSize : 32.0f;
    float scale = stbtt_ScaleForPixelHeight(font, fontSizeHeight);


    int i = 0;
    while (i < text.length) {
        int codepoint = 0;
        // Decode UTF-8
        unsigned char c = (unsigned char) text.chars[i];
        if (c < 0x80) {
            codepoint = c;
            i += 1;
        }
        else if ((c & 0xE0) == 0xC0 && i + 1 < text.length) {
            codepoint = ((c & 0x1F) << 6) | (text.chars[i + 1] & 0x3F);
            i += 2;
        }
        else if ((c & 0xF0) == 0xE0 && i + 2 < text.length) {
            codepoint = ((c & 0x0F) << 12) | ((text.chars[i + 1] & 0x3F) << 6) |
                (text.chars[i + 2] & 0x3F);
            i += 3;
        }
        else if ((c & 0xF8) == 0xF0 && i + 3 < text.length) {
            codepoint = ((c & 0x07) << 18) | ((text.chars[i + 1] & 0x3F) << 12) |
                ((text.chars[i + 2] & 0x3F) << 6) | (text.chars[i + 3] & 0x3F);
            i += 4;
        }
        else {
            i += 1;
            continue;
        }

        if (codepoint == '\n') {
            // Newline handling: only matters if line height was tracked
            lineHeight = fontSizeHeight;
            continue;
        }

        int advance = 0, lsb = 0;
        int glyph = stbtt_FindGlyphIndex(font, codepoint);
        stbtt_GetCodepointHMetrics(font, glyph, &advance, &lsb);
        width += advance * scale;
    }

    Clay_Dimensions result;
    result.width = width;
    result.height = (lineHeight > 0) ? lineHeight : fontSizeHeight * 1.25f;
    return result;
}
