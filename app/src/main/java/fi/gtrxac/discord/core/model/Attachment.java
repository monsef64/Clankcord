package fi.gtrxac.discord.core.model;

import cc.nnproject.json.JSONObject;

/**
 * Created by Leap on 4.10.2026.
 */

public class Attachment {
    private static final String[] VIDEO_EXTENSIONS =
        {".mp4", ".3gp", ".webm", ".mov", ".m4v", ".mkv", ".avi", ".gifv"};

    // requesting a proxy-scaled preview wider than this is a waste of data
    private static final int MAX_PREVIEW_WIDTH = 512;

    public String id;
    public String filename;
    public String contentType;
    public int size;

    public int width;
    public int height;

    public String url;
    public String proxyUrl;

    // images and videos can be previewed (videos as their first frame)
    public boolean previewable;
    public boolean isVideo;
    // previewable gifs that can be played back as an animation
    public boolean animated;

    public Attachment(JSONObject data) {
        this(data, false);
    }

    public Attachment(JSONObject data, boolean isEmbed) {
        width = data.getInt("width", 0);
        height = data.getInt("height", 0);
        contentType = data.getString("content_type", null);

        url = data.getString("url", null);
        proxyUrl = data.getString("proxy_url", null);

        if (!isEmbed) {
            id = data.getString("id", null);
            filename = data.getString("filename", "attachment");
            size = data.getInt("size", 0);
        }

        isVideo = (isContentType("video/")) ||
            (filename != null && endsWithAny(filename.toLowerCase(), VIDEO_EXTENSIONS));

        // Anything with dimensions can be rendered by the media proxy
        previewable = (proxyUrl != null && width > 0);

        animated = (isContentType("image/gif")) ||
            (filename != null && filename.toLowerCase().endsWith(".gif"));
    }

    /**
     * Guess the MIME type of a file from its extension. Used when uploading
     * attachments.
     */
    public static String guessContentType(String filename) {
        if (filename == null) return "application/octet-stream";

        String name = filename.toLowerCase();
        int dot = name.lastIndexOf('.');
        if (dot == -1) return "application/octet-stream";

        String ext = name.substring(dot + 1);

        if (ext.equals("jpg") || ext.equals("jpeg")) return "image/jpeg";
        if (ext.equals("png")) return "image/png";
        if (ext.equals("gif")) return "image/gif";
        if (ext.equals("webp")) return "image/webp";
        if (ext.equals("bmp")) return "image/bmp";
        if (ext.equals("heic")) return "image/heic";
        if (ext.equals("mp4")) return "video/mp4";
        if (ext.equals("webm")) return "video/webm";
        if (ext.equals("mov")) return "video/quicktime";
        if (ext.equals("3gp")) return "video/3gpp";
        if (ext.equals("mkv")) return "video/x-matroska";
        if (ext.equals("avi")) return "video/x-msvideo";
        if (ext.equals("mp3")) return "audio/mpeg";
        if (ext.equals("ogg") || ext.equals("oga") || ext.equals("opus")) return "audio/ogg";
        if (ext.equals("wav")) return "audio/x-wav";
        if (ext.equals("m4a")) return "audio/mp4";
        if (ext.equals("flac")) return "audio/flac";
        if (ext.equals("txt")) return "text/plain";
        if (ext.equals("pdf")) return "application/pdf";
        if (ext.equals("zip")) return "application/zip";
        if (ext.equals("apk")) return "application/vnd.android.package-archive";
        if (ext.equals("doc")) return "application/msword";
        if (ext.equals("docx")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (ext.equals("xls")) return "application/vnd.ms-excel";
        if (ext.equals("xlsx")) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }

        return "application/octet-stream";
    }

    private static int getPreviewWidth(int maxWidth) {
        int width = maxWidth > 0 ? maxWidth : 512;
        if (width > MAX_PREVIEW_WIDTH) width = MAX_PREVIEW_WIDTH;
        return width;
    }

    private static String appendQuery(String url, String query) {
        if (url == null) return null;

        if (url.endsWith("?") || url.endsWith("&")) {
            return url + query;
        }

        return url + (url.indexOf('?') == -1 ? "?" : "&") + query;
    }

    private String getSizeParameters(int maxWidth) {
        int previewWidth = getPreviewWidth(maxWidth);
        float ratio = (float) height/width;
        int previewHeight = (int) (ratio*previewWidth);

        return "&width=" + previewWidth + "&height=" + previewHeight;
    }

    private static boolean endsWithAny(String name, String[] extensions) {
        for (int i = 0; i < extensions.length; i++) {
            if (name.endsWith(extensions[i])) return true;
        }
        return false;
    }

    public static String formatSize(int size) {
        if (size >= 1000000) return (size / 1000000) + " MB";
        if (size >= 1000) return (size / 1000) + " kB";
        return size + " bytes";
    }

    private boolean isContentType(String check) {
        return contentType != null && contentType.startsWith(check);
    }

    public String getPreviewUrl(int maxWidth) {
        if (!previewable) return null;
        if (animated) return appendQuery(proxyUrl, "format=gif" + getSizeParameters(maxWidth));
        return getStillPreviewUrl(maxWidth);
    }

    /**
     * Still-frame preview URL. Also used as a fallback when an animated
     * preview cannot be played back.
     */
    public String getStillPreviewUrl(int maxWidth) {
        if (!previewable) return null;
        return appendQuery(proxyUrl, "format=jpeg" + getSizeParameters(maxWidth));
    }
}
