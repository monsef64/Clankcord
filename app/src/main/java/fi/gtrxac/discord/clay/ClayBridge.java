package fi.gtrxac.discord.clay;

import android.os.Handler;
import android.os.Looper;

/**
 * Java-side bridge to the native Clay UI.
 *
 * The native renderer (C, via JNI) draws whole screens on a GLSurfaceView
 * and pushes UI events back here. Screen data is handed over as plain
 * string arrays: no JSON parsing happens in native code.
 *
 * Threading: native methods may be called from any thread, but the render
 * thread applies them on its next frame. uiEvent is called on the GL render
 * thread and is always dispatched to the UI thread before reaching the
 * listener, so listeners may touch views directly.
 */
public class ClayBridge {
    /** Receives UI events from native code. Called on the UI thread. */
    public interface UiEventListener {
        void onUiEvent(int type, int a, int b, String value);
    }

    // Must match the CC_EVENT_* values in jni/common.h
    public static final int EVENT_BACK = 1;
    public static final int EVENT_OPEN_PROFILE = 2;
    public static final int EVENT_TOGGLE_REACTION = 3;
    public static final int EVENT_LOAD_OLDER = 4;
    public static final int EVENT_OPEN_GUILD = 5;
    public static final int EVENT_OPEN_DM = 6;
    public static final int EVENT_OPEN_INBOX_ITEM = 7;
    public static final int EVENT_OPEN_CHANNEL = 8;
    public static final int EVENT_TOGGLE_SETTING = 9;
    public static final int EVENT_OPEN_CLASSIC_SETTINGS = 10;
    public static final int EVENT_OPEN_CUSTOM_STATUS = 11;
    public static final int EVENT_LOGOUT = 12;

    // Must match CC_Screen in jni/common.h
    public static final int SCREEN_NONE = 0;
    public static final int SCREEN_MAIN = 1;
    public static final int SCREEN_CHANNELS = 2;
    public static final int SCREEN_CHAT = 3;
    public static final int SCREEN_SETTINGS = 4;
    public static final int SCREEN_PROFILE = 5;

    /** Maximum number of messages the native UI keeps per snapshot. */
    public static final int MAX_MESSAGES = 200;

    /** Image registry slot for the profile avatar (see jni/common.h). */
    public static final int IMAGE_PROFILE_AVATAR = 100;

    private static volatile UiEventListener listener;
    private static final Handler uiHandler = new Handler(Looper.getMainLooper());

    public static void setEventListener(UiEventListener l) {
        listener = l;
    }

    /** Whether the given listener is currently registered for events. */
    public static boolean isEventListener(UiEventListener l) {
        return listener == l;
    }

    /** Called by native code on the GL render thread. */
    @SuppressWarnings("unused")
    public static void uiEvent(final int type, final int a, final int b,
        final String value) {
        final UiEventListener l = listener;
        if (l == null) return;

        uiHandler.post(new Runnable() {
            public void run() {
                UiEventListener active = listener;
                if (active != null) active.onUiEvent(type, a, b, value);
            }
        });
    }

    static {
        System.loadLibrary("clankcord");
    }

    public static native void nativeInit(int width, int height, float density,
        String[] regularFontPaths, String[] boldFontPaths);

    public static native void nativeSetActiveScreen(int screen);

    public static native void nativeResize(int width, int height);

    public static native void nativePointer(float x, float y, boolean down);

    public static native void nativeRenderFrame();

    /**
     * Replace the chat snapshot. Reactions are passed as pre-formatted chip
     * strings "emoji:count:mine" separated by '|' (the native side parses
     * them without touching JSON). authorIndexes map messages into the
     * author registry set by nativeSetAuthors.
     */
    public static native void nativeSetMessages(int count, String[] authors,
        String[] times, String[] contents, String[] reactions, int[] mentions,
        int[] firstInCluster, int[] authorIndexes);

    /** Replace the chat author registry (names for avatar fallbacks). */
    public static native void nativeSetAuthors(int count, String[] names);

    public static native void nativeSetChannelName(String name);

    /**
     * Push the main menu data: account name plus DMs, servers and inbox.
     */
    public static native void nativeSetMainData(String accountName,
        int dmCount, String[] dmTitles, int[] dmUnread, int[] dmMentions,
        int guildCount, String[] guildTitles, int[] guildUnread,
        int[] guildMentions, int inboxCount, String[] inboxTitles,
        String[] inboxSubtitles, int[] inboxMentions);

    /**
     * Push the channel list. categories[i] != 0 marks a category header row.
     */
    public static native void nativeSetChannelData(String guildName,
        int count, String[] titles, int[] categories, int[] unread,
        int[] mentions);

    /**
     * Push the settings screen rows. states[i]: 0/1 = toggle off/on,
     * -1 = navigation row (opens the classic settings screen).
     */
    public static native void nativeSetSettingsData(int count, String[] titles,
        int[] states);

    /** Push profile screen data. */
    public static native void nativeSetProfileData(String name, String username,
        String pronouns, String bio, String joined, String roles,
        int accentColor);

    /**
     * Push encoded image bytes (PNG/JPEG) for an avatar slot; decoding and
     * texture upload happen on the GL render thread.
     */
    public static native void nativeSetImageBytes(int id, byte[] bytes);
}
