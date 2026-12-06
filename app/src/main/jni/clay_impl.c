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

// Glyph metrics scale of the loaded font
float cc_fontScale = 1.0f;
const stbtt_fontinfo *cc_fontInfo = NULL;

/**
 * Measure a text slice with the loaded font. Clay calls this with word
 * slices when wrapping, so it must handle any slice of text.
 */
Clay_Dimensions CC_MeasureText(Clay_StringSlice text, Clay_TextElementConfig *config,
    void *userData) {
    (void) config;
    (void) userData;

    if (cc_fontInfo == NULL) {
        Clay_Dimensions dim = {0, 0};
        return dim;
    }

    float width = 0;
    float lineHeight = 0;
    float fontSizeHeight = (config != NULL && config->fontSize > 0) ? config->fontSize : 32.0f;
    float scale = stbtt_ScaleForPixelHeight(cc_fontInfo, fontSizeHeight);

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
        int glyph = stbtt_FindGlyphIndex(cc_fontInfo, codepoint);
        stbtt_GetCodepointHMetrics(cc_fontInfo, glyph, &advance, &lsb);
        width += advance * scale;
    }

    Clay_Dimensions result;
    result.width = width;
    result.height = (lineHeight > 0) ? lineHeight : fontSizeHeight * 1.25f;
    return result;
}
