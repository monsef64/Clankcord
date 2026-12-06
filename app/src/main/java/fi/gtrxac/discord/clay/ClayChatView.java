package fi.gtrxac.discord.clay;

import android.content.Context;
import android.opengl.GLSurfaceView;
import android.view.MotionEvent;

import java.io.File;
import java.util.Vector;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Surface that hosts the Clay UI render loop and forwards touch input to
 * native code. Uses the default OpenGL ES 1.x context (fixed function), so
 * it works on GPUs from the earliest Android releases.
 *
 * This view is only created when the Clay UI setting is enabled on Android
 * 2.3 or newer; the library is loaded lazily along with this class.
 */
public class ClayChatView extends GLSurfaceView implements GLSurfaceView.Renderer {
    /** Re-initialize native state whenever a new GL surface is created. */
    private boolean needInit = true;

    public ClayChatView(Context context) {
        super(context);
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
    }

    /**
     * Fonts to try, in order of preference. The first loadable one wins.
     */
    private static String[] probeFontPaths() {
        String[] candidates = {
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/DroidSans.ttf",
            "/system/fonts/DroidSansFallback.ttf",
            "/system/fonts/NotoSans-Regular.ttf"
        };

        Vector found = new Vector();
        for (int i = 0; i < candidates.length; i++) {
            if (new File(candidates[i]).exists()) {
                found.addElement(candidates[i]);
            }
        }

        String[] result = new String[found.size()];
        found.copyInto(result);
        return result;
    }

    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        needInit = true;
    }

    public void onSurfaceChanged(GL10 gl, int width, int height) {
        if (needInit) {
            needInit = false;
            float density = getResources().getDisplayMetrics().density;
            ClayBridge.nativeInit(width, height, density, probeFontPaths());
        }
        else {
            ClayBridge.nativeResize(width, height);
        }
    }

    public void onDrawFrame(GL10 gl) {
        ClayBridge.nativeRenderFrame();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int action = event.getAction();
        boolean down = action != MotionEvent.ACTION_UP &&
            action != MotionEvent.ACTION_CANCEL;

        // Single touch only: coordinates of the first pointer
        ClayBridge.nativePointer(event.getX(), event.getY(), down);
        return true;
    }
}
