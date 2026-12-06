package fi.gtrxac.discord;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Window;

import java.util.Vector;

import fi.gtrxac.discord.clay.ClayBridge;
import fi.gtrxac.discord.clay.ClayRootView;
import fi.gtrxac.discord.core.model.Role;
import fi.gtrxac.discord.core.model.UserProfile;

/**
 * User profile screen rendered by the native Clay UI. Fetches the profile
 * on a worker thread (like the classic ProfileDialog) and pushes it to the
 * native side together with the avatar image.
 */
public class ClayProfileActivity extends Activity
    implements ClayBridge.UiEventListener {
    private static final String TAG = "ClayProfile";

    private ClayRootView clayView;
    private Account account;
    private long userId;
    private long guildId;

    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF1E1F22);
        }

        account = Accounts.getActive();
        if (account == null) {
            finish();
            return;
        }

        userId = getIntent().getLongExtra("userId", 0);
        guildId = getIntent().getLongExtra("guildId", 0);
        String previewName = getIntent().getStringExtra("name");

        clayView = new ClayRootView(this);
        setContentView(clayView);
        ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_PROFILE);

        // Instant placeholder until the profile is loaded
        ClayBridge.nativeSetProfileData(
            previewName != null ? previewName : "...", "", "", "", "", "", 0);

        fetchProfile();
    }

    private void fetchProfile() {
        final Vector guildRoles =
            (Vector) getIntent().getSerializableExtra("guildRoles");

        new Thread() {
            @Override
            public void run() {
                try {
                    final UserProfile profile =
                        account.getUserProfile(userId, guildId, guildRoles);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProfile(profile);
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load profile of user " + userId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            ClayBridge.nativeSetProfileData("Failed to load profile",
                                e.message, "", "", "", "", 0);
                        }
                    });
                }
            }
        }.start();
    }

    private void showProfile(UserProfile profile) {
        String name = profile.nickname != null ? profile.nickname
            : (profile.user != null && profile.user.name != null
                ? profile.user.name : "?");
        String username = profile.username != null
            && !profile.username.equals(name)
            ? "@" + profile.username : "";
        String pronouns = profile.pronouns != null ? profile.pronouns : "";
        String bio = profile.bio != null ? profile.bio : "";
        String joined = profile.getJoinedDate() != null
            ? profile.getJoinedDate() : "";

        String roles = "";
        if (profile.roles != null && profile.roles.size() > 0) {
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < profile.roles.size(); i++) {
                Role role = (Role) profile.roles.elementAt(i);
                if (i > 0) builder.append("  \u00B7  ");
                builder.append(role.name);
            }
            roles = builder.toString();
        }

        ClayBridge.nativeSetProfileData(name, username, pronouns, bio, joined,
            roles, profile.accentColor);

        downloadAvatar(profile);
    }

    /**
     * Download the profile avatar and push the encoded bytes to the native
     * image registry.
     */
    private void downloadAvatar(final UserProfile profile) {
        if (profile.user == null) return;
        final String avatarUrl = profile.user.getAvatarUrl(account.getCdnUrl(), 128);
        if (avatarUrl == null) return;

        new Thread() {
            @Override
            public void run() {
                try {
                    fi.gtrxac.bluewap.http.HTTP request =
                        fi.gtrxac.bluewap.http.HTTP.createRequest(avatarUrl);
                    final byte[] bytes = request.getResponseBytes();

                    if (bytes != null && bytes.length > 0) {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                if (isFinishing()) return;
                                ClayBridge.nativeSetImageBytes(
                                    ClayBridge.IMAGE_PROFILE_AVATAR, bytes);
                            }
                        });
                    }
                }
                catch (Exception e) {
                    Log.w(TAG, "Profile avatar download failed", e);
                }
            }
        }.start();
    }

    public void onUiEvent(int type, int a, int b, String value) {
        if (type == ClayBridge.EVENT_BACK) finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClayBridge.setEventListener(this);
        ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_PROFILE);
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
