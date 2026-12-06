package fi.gtrxac.discord.clay;

import android.os.Handler;
import android.os.Looper;

/**
 * Java-side bridge to the native Clay UI.
 *
 * The native renderer (C, via JNI) draws the message list on a GLSurfaceView
 * and pushes UI events back here. Chat data is handed over as plain string
 * arrays: no JSON parsing happens in native code.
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

    /** Maximum number of messages the native UI keeps per snapshot. */
    public static final int MAX_MESSAGES = 200;

    private static volatile UiEventListener listener;
    private static final Handler uiHandler = new Handler(Looper.getMainLooper());

    public static void setEventListener(UiEventListener l) {
        listener = l;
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
        String[] fontPaths);

    public static native void nativeResize(int width, int height);

    public static native void nativePointer(float x, float y, boolean down);

    public static native void nativeRenderFrame();

    /**
     * Replace the chat snapshot. Reactions are passed as pre-formatted chip
     * strings "emoji:count:mine" separated by '|' (the native side parses
     * them without touching JSON).
     */
    public static native void nativeSetMessages(int count, String[] authors,
        String[] times, String[] contents, String[] reactions, int[] mentions,
        int[] firstInCluster);

    public static native void nativeSetChannelName(String name);
}
