package fi.gtrxac.discord;

/**
 * Emoji-related utilities: converting emoji characters to Twemoji asset
 * names, URL encoding for API routes, and a curated set of emoji that can be
 * picked from the reaction picker.
 */
public class EmojiUtil {
    /**
     * Get the file name (without extension) of a unicode emoji's Twemoji
     * asset, which consists of hyphen-separated lowercase hex code points.
     * Twemoji file names leave out the emoji variation selector (U+FE0F).
     */
    public static String getCodepoints(String emoji) {
        StringBuffer out = new StringBuffer();
        int i = 0;

        while (i < emoji.length()) {
            int cp = emoji.codePointAt(i);
            i += Character.charCount(cp);

            if (cp == 0xFE0F) continue;

            if (out.length() > 0) out.append('-');
            out.append(Integer.toHexString(cp));
        }

        return out.toString();
    }

    /**
     * Percent-encode a path segment so that it can be safely included in an
     * API route. Standard URLEncoder is not suitable because it encodes
     * spaces as plus signs and is meant for query parameters.
     */
    public static String percentEncode(String value) {
        StringBuffer out = new StringBuffer();
        byte[] bytes;

        try {
            bytes = value.getBytes("UTF-8");
        }
        catch (Exception e) {
            return value;
        }

        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xff;

            if ((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') ||
                b == '-' || b == '_' || b == '.' || b == '~') {
                out.append((char) b);
            }
            else {
                out.append('%');

                if (b < 0x10) out.append('0');
                out.append(Integer.toHexString(b).toUpperCase());
            }
        }

        return out.toString();
    }

    /**
     * Unicode codepoints representation of an emoji, as passed to
     * MarkdownRenderer's unicode emoji span factory.
     */
    public static String getCodepointsWithFe0f(String emoji) {
        StringBuffer out = new StringBuffer();
        int i = 0;

        while (i < emoji.length()) {
            int cp = emoji.codePointAt(i);
            i += Character.charCount(cp);

            if (out.length() > 0) out.append('-');
            out.append(Integer.toHexString(cp));
        }

        return out.toString();
    }

    /**
     * Curated emoji set for the reaction picker, roughly following the
     * categories that the full Discord client puts in its picker.
     */
    public static final String[] PICKER_EMOJI = {
        // Smileys and people
        "\uD83D\uDE00", "\uD83D\uDE01", "\uD83D\uDE02", "\uD83E\uDD23", "\uD83D\uDE03",
        "\uD83D\uDE04", "\uD83D\uDE05", "\uD83D\uDE06", "\uD83D\uDE07", "\uD83D\uDE09",
        "\uD83D\uDE0A", "\uD83D\uDE0D", "\uD83E\uDD70", "\uD83D\uDE18", "\uD83D\uDE17",
        "\uD83E\uDD14", "\uD83D\uDE10", "\uD83D\uDE11", "\uD83D\uDE12", "\uD83D\uDE44",
        "\uD83D\uDE0F", "\uD83D\uDE28", "\uD83D\uDE30", "\uD83D\uDE25", "\uD83D\uDE2D",
        "\uD83D\uDE24", "\uD83D\uDE21", "\uD83E\uDD2F", "\uD83D\uDE35", "\uD83E\uDD75",
        "\uD83E\uDD71", "\uD83E\uDD73", "\uD83D\uDE0E", "\uD83E\uDD13", "\uD83E\uDDD0",
        "\uD83D\uDE36", "\uD83D\uDE0B", "\uD83D\uDE33", "\uD83E\uDD29", "\uD83D\uDE2E",
        // Gestures
        "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83D\uDC4C", "\uD83D\uDC4F", "\uD83D\uDE4C",
        "\uD83D\uDE4F", "\uD83D\uDC46", "\uD83D\uDC47", "\uD83D\uDC48", "\uD83D\uDC49",
        "\uD83D\uDC4B", "\uD83E\uDD1B", "\uD83E\uDD1C", "\uD83E\uDD1A", "\uD83D\uDC5C",
        "\uD83D\uDC86", "\uD83D\uDCAA", "\uD83E\uDDBE", "\uD83E\uDDBF",
        // Hearts and symbols
        "\u2764", "\uD83E\uDDE1", "\uD83D\uDC9B", "\uD83D\uDC9A", "\uD83D\uDC99",
        "\uD83D\uDC9C", "\uD83D\uDC94", "\u2728", "\uD83D\uDD25", "\u2B50",
        "\u274C", "\u2705", "\u2757", "\u2049", "\u2753",
        "\uD83C\uDF88", "\uD83C\uDF89", "\uD83C\uDF81", "\uD83C\uDFBF", "\uD83C\uDFB5",
        // Objects
        "\uD83D\uDC40", "\uD83D\uDD0E", "\uD83D\uDCE7", "\uD83D\uDCDD",
        "\uD83D\uDCBC", "\uD83D\uDCF1", "\uD83D\uDCBB", "\u231A", "\uD83D\uDD52",
        "\uD83C\uDFB6", "\uD83C\uDFC6", "\uD83C\uDFC5", "\uD83D\uDC8E", "\uD83D\uDD11",
        // Nature and food
        "\uD83C\uDF4E", "\uD83C\uDF4C", "\uD83C\uDF52", "\uD83C\uDF53", "\uD83C\uDF55",
        "\uD83C\uDF5F", "\uD83C\uDF71", "\uD83C\uDF7F", "\u2615", "\uD83C\uDF7A",
        "\uD83C\uDF77", "\uD83C\uDF6A", "\uD83C\uDF6D", "\uD83C\uDF5C", "\uD83C\uDF2D",
        "\uD83C\uDF4F", "\uD83C\uDF35", "\uD83C\uDF38", "\uD83C\uDF3F", "\uD83C\uDF44",
        "\uD83C\uDF33", "\uD83C\uDF8D", "\uD83C\uDF0D", "\uD83C\uDF1E", "\uD83C\uDF19",
        "\uD83D\uDC36", "\uD83D\uDC31", "\uD83D\uDC2D", "\uD83E\uDD81", "\uD83D\uDC37",
        "\uD83D\uDC7B", "\uD83D\uDC7F", "\uD83C\uDF83", "\u2744", "\uD83D\uDD25"
    };
}
