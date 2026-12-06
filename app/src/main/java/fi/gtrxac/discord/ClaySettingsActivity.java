package fi.gtrxac.discord;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;

import fi.gtrxac.discord.clay.ClayBridge;
import fi.gtrxac.discord.clay.ClayRootView;

/**
 * Settings screen rendered by the native Clay UI. Shows the most used
 * toggles; the full preference list stays in the classic SettingsActivity.
 */
public class ClaySettingsActivity extends Activity
    implements ClayBridge.UiEventListener {
    private static final String TAG = "ClaySettings";

    private static final int ROW_CLASSIC_UI = 0;
    private static final int ROW_MARKDOWN = 1;
    private static final int ROW_SHOW_IMAGES = 2;
    private static final int ROW_COMPACT = 3;
    private static final int ROW_12H = 4;
    private static final int ROW_TYPING = 5;
    private static final int ROW_NOTIFICATIONS = 6;
    private static final int ROW_SOUND = 7;
    private static final int ROW_ADVANCED = 8;

    private ClayRootView clayView;

    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF1E1F22);
        }

        clayView = new ClayRootView(this);
        setContentView(clayView);
        ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_SETTINGS);
        pushData();
    }

    private void pushData() {
        String[] titles = {
            "Native (Clay) UI",
            "Text formatting",
            "Show images",
            "Compact mode",
            "12-hour time",
            "Send typing indicator",
            "Notifications",
            "Notification sound",
            "Advanced settings"
        };
        int[] states = {
            Settings.clayUi ? 1 : 0,
            Settings.useMarkdown ? 1 : 0,
            Settings.showImages ? 1 : 0,
            Settings.compactMode ? 1 : 0,
            Settings.use12hTime ? 1 : 0,
            Settings.sendTyping ? 1 : 0,
            Settings.notifications ? 1 : 0,
            Settings.notificationSound ? 1 : 0,
            -1  // navigation row -> classic settings
        };

        ClayBridge.nativeSetSettingsData(titles.length, titles, states);
    }

    private void toggleRow(int index) {
        switch (index) {
            case ROW_CLASSIC_UI:
                Settings.clayUi = !Settings.clayUi;
                break;
            case ROW_MARKDOWN:
                Settings.useMarkdown = !Settings.useMarkdown;
                break;
            case ROW_SHOW_IMAGES:
                Settings.showImages = !Settings.showImages;
                break;
            case ROW_COMPACT:
                Settings.compactMode = !Settings.compactMode;
                break;
            case ROW_12H:
                Settings.use12hTime = !Settings.use12hTime;
                break;
            case ROW_TYPING:
                Settings.sendTyping = !Settings.sendTyping;
                break;
            case ROW_NOTIFICATIONS:
                Settings.notifications = !Settings.notifications;
                break;
            case ROW_SOUND:
                Settings.notificationSound = !Settings.notificationSound;
                break;
            case ROW_ADVANCED:
                startActivity(new Intent(this, SettingsActivity.class));
                return;
            default:
                return;
        }

        Settings.save(this);
        pushData();
    }

    public void onUiEvent(int type, int a, int b, String value) {
        switch (type) {
            case ClayBridge.EVENT_BACK:
                finish();
                break;
            case ClayBridge.EVENT_TOGGLE_SETTING:
                toggleRow(a);
                break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClayBridge.setEventListener(this);
        ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_SETTINGS);
        pushData();
        if (clayView != null) clayView.onResume();
    }

    @Override
    protected void onPause() {
        if (ClayBridge.isEventListener(this)) {
            ClayBridge.setEventListener(null);
        }
        if (clayView != null) clayView.onPause();
        super.onPause();
    }
}
