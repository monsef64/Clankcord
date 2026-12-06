package fi.gtrxac.discord;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

import java.util.Vector;

import cc.nnproject.json.JSON;
import cc.nnproject.json.JSONArray;

import fi.gtrxac.discord.core.ClientConfig;

/**
 * Created by gtrx on 29.8.2026.
 */

public class Settings {
    private static final String TAG = "Settings";

    public static final int MESSAGE_LOAD_COUNT_MIN = 1;
    public static final int MESSAGE_LOAD_COUNT_MAX = 100;
    public static final int MESSAGE_LOAD_COUNT_DEFAULT = 25;

    public static final AndroidClientConfig clientConfig = new AndroidClientConfig();

    public static boolean lightTheme = false;
    public static Theme.FontSize fontSize = Theme.FontSize.MEDIUM;
    public static boolean squareAvatars = false;
    public static boolean use12hTime = false;
    public static int messageLoadCount = MESSAGE_LOAD_COUNT_DEFAULT;
    public static boolean sendTyping = true;
    public static boolean autoReconnect = true;
    public static boolean showReplies = true;
    public static boolean useMarkdown = true;
    public static boolean showImages = true;
    public static boolean compactMode = false;
    public static boolean useNameColors = true;
    public static boolean useDirectCdn = false;
    public static boolean dataSaverMode = false;
    public static boolean notifications = true;
    public static boolean notifyAllMessages = false;
    public static boolean notifyMentions = true;
    public static boolean notifyDirectMessages = true;
    public static boolean notificationSound = true;
    public static boolean notificationVibrate = false;
    public static boolean clayUi = false;

    /**
     * Device vendor ID used in Discord X-Super-Properties header (persistent random UUID for each
     * device)
     */
    public static String deviceVendorID = DiscordUtil.generateRandomUUID();

    public static void load(Context c) {
        Notifications.context = c.getApplicationContext();

        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(c);

        int numAccounts = settings.getInt("numAccounts", 0);

        if (numAccounts > 0) {
            Accounts.list = new Vector<>();

            for (int i = 0; i < numAccounts; i++) {
                String accountStr = settings.getString("account" + i, null);
                if (accountStr == null) continue;

                JSONArray accountJson = JSON.getArray(accountStr);
                Account account = new Account(accountJson);
                Accounts.list.add(account);
            }

            int activeAccount = settings.getInt("activeAccount", -1);
            Accounts.setActive(activeAccount);
        }

        deviceVendorID = settings.getString("deviceVendorID", DiscordUtil.generateRandomUUID());

        lightTheme = settings.getString("theme", "dark").equals("light");
        fontSize = Theme.FontSize.valueOf(settings.getString("fontSize", "MEDIUM").toUpperCase());
        squareAvatars = settings.getString("avatarShape", "circle").equals("square");
        use12hTime = settings.getString("timeFormat", "24").equals("12");
        messageLoadCount = Integer.valueOf(
            settings.getString("messageLoadCount", Integer.toString(MESSAGE_LOAD_COUNT_DEFAULT)));
        sendTyping = settings.getBoolean("sendTyping", true);
        autoReconnect = settings.getBoolean("autoReconnect", true);
        showReplies = settings.getBoolean("showReplies", true);
        useMarkdown = settings.getBoolean("textFormatting", true);
        showImages = settings.getBoolean("showImages", true);
        compactMode = settings.getBoolean("compactMode", false);
        useNameColors = settings.getBoolean("useNameColors", true);
        useDirectCdn = settings.getBoolean("useDirectCdn", false);
        dataSaverMode = settings.getBoolean("dataSaverMode", false);
        notifications = settings.getBoolean("notifications", true);
        notifyAllMessages = settings.getBoolean("notifyAllMessages", false);
        notifyMentions = settings.getBoolean("notifyMentions", true);
        notifyDirectMessages = settings.getBoolean("notifyDirectMessages", true);
        notificationSound = settings.getBoolean("notificationSound", true);
        notificationVibrate = settings.getBoolean("notificationVibrate", false);
        clayUi = settings.getBoolean("clayUi", false);

        Log.d(TAG, "Settings loaded (" + Accounts.list.size() + " accounts, active " +
            Accounts.getActiveIndex() + ")");
    }

    public static void save(Context c) {
        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(c);
        SharedPreferences.Editor editor = settings.edit();

        int numAccounts = Accounts.list.size();
        editor.putInt("numAccounts", numAccounts);

        for (int i = 0; i < numAccounts; i++) {
            Account acc = Accounts.list.elementAt(i);
            editor.putString("account" + i, acc.toJSON().build());
        }

        editor.putInt("activeAccount", Accounts.getActiveIndex());
        editor.putString("deviceVendorID", deviceVendorID);

        editor.putString("theme", lightTheme ? "light" : "dark");
        editor.putString("fontSize", fontSize.toString().toUpperCase());
        editor.putString("avatarShape", squareAvatars ? "square" : "circle");
        editor.putString("timeFormat", use12hTime ? "12" : "24");
        editor.putString("messageLoadCount", Integer.toString(messageLoadCount));
        editor.putBoolean("sendTyping", sendTyping);
        editor.putBoolean("autoReconnect", autoReconnect);
        editor.putBoolean("showReplies", showReplies);
        editor.putBoolean("textFormatting", useMarkdown);
        editor.putBoolean("showImages", showImages);
        editor.putBoolean("compactMode", compactMode);
        editor.putBoolean("useNameColors", useNameColors);
        editor.putBoolean("useDirectCdn", useDirectCdn);
        editor.putBoolean("dataSaverMode", dataSaverMode);
        editor.putBoolean("notifications", notifications);
        editor.putBoolean("notifyAllMessages", notifyAllMessages);
        editor.putBoolean("notifyMentions", notifyMentions);
        editor.putBoolean("notifyDirectMessages", notifyDirectMessages);
        editor.putBoolean("notificationSound", notificationSound);
        editor.putBoolean("notificationVibrate", notificationVibrate);
        editor.putBoolean("clayUi", clayUi);

        boolean saved = editor.commit();
        Log.d(TAG, "Settings saved (" + numAccounts + " accounts, active " +
            Accounts.getActiveIndex() + ", success=" + saved + ")");
    }
}
