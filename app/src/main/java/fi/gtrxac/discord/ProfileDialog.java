package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;

import java.util.Vector;

import fi.gtrxac.discord.core.model.Role;
import fi.gtrxac.discord.core.model.User;
import fi.gtrxac.discord.core.model.UserProfile;

/**
 * Shows a user's profile in a dialog: avatar, banner, bio, roles, and the
 * date the user joined the current server (when available).
 */
public class ProfileDialog {
    private static final String TAG = "ProfileDialog";

    /**
     * Fetch a user's profile and show it in a dialog. Must be called on the
     * main thread; the profile is fetched on a worker thread.
     *
     * @param context context of the screen that shows the dialog; should be
     *        an Activity whenever one is available
     * @param guildId current guild, or 0 to not request guild-specific info
     * @param guildRoles the guild's roles, used for role names and colors
     */
    public static void show(final Context context, final Account account, final long guildId,
        final Vector guildRoles, final User user) {

        // The Clay UI shows profiles as a native screen instead of a dialog
        if (Settings.clayUi && Build.VERSION.SDK_INT >= 9 &&
            context instanceof Activity) {
            Intent intent = new Intent(context, ClayProfileActivity.class);
            intent.putExtra("userId", user.id);
            intent.putExtra("guildId", guildId);
            intent.putExtra("name", user.name);
            context.startActivity(intent);
            return;
        }

        final Activity activity = (context instanceof Activity) ? (Activity) context : null;

        new Thread() {
            @Override
            public void run() {
                try {
                    final UserProfile profile = account.getUserProfile(user.id, guildId,
                        guildRoles);

                    runOnUi(context, new Runnable() {
                        public void run() {
                            if (activity != null && activity.isFinishing()) return;
                            showLoaded(context, account, profile, guildRoles);
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load profile of user " + user.id, e);

                    runOnUi(context, new Runnable() {
                        public void run() {
                            if (activity != null && activity.isFinishing()) return;
                            Toast.makeText(context,
                                context.getString(R.string.profile_load_failed) + ": " +
                                    e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    /**
     * Run a runnable on the main thread: with the Activity's runOnUiThread
     * when available, or via a main handler otherwise.
     */
    private static void runOnUi(Context context, Runnable r) {
        if (context instanceof Activity) {
            ((Activity) context).runOnUiThread(r);
        }
        else {
            new Handler(Looper.getMainLooper()).post(r);
        }
    }

    private static void showLoaded(Context context, Account account, UserProfile profile,
        Vector guildRoles) {
        View view = LayoutInflater.from(context).inflate(R.layout.profile, null);

        ImageView avatar = (ImageView) view.findViewById(R.id.profileAvatar);
        ImageView banner = (ImageView) view.findViewById(R.id.profileBanner);
        TextView name = (TextView) view.findViewById(R.id.profileName);
        TextView username = (TextView) view.findViewById(R.id.profileUsername);
        TextView pronouns = (TextView) view.findViewById(R.id.profilePronouns);
        TextView bio = (TextView) view.findViewById(R.id.profileBio);
        TextView joined = (TextView) view.findViewById(R.id.profileJoined);
        FlowLayout roles = (FlowLayout) view.findViewById(R.id.profileRoles);

        // Avatar (56 pixels is a good middle ground for a profile view)
        // 128 is the closest allowed CDN size (56*2 would not be accepted)
        String avatarUrl = profile.user.getAvatarUrl(account.getCdnUrl(), 128);
        if (avatarUrl != null && !Settings.squareAvatars) {
            Glide.with(context)
                .load(avatarUrl)
                .thumbnail(0.5f)
                .transform(new CircleTransform(context))
                .into(avatar);
        }
        else if (avatarUrl != null) {
            Glide.with(context).load(avatarUrl).thumbnail(0.5f).into(avatar);
        }

        // Banner: image if the user has one, otherwise the accent color
        if (profile.bannerHash != null) {
            banner.setVisibility(View.VISIBLE);
            banner.setBackgroundColor(Theme.embedBackground);
            Glide.with(context)
                .load(account.getCdnUrl() + "/banners/" + profile.user.id + "/" +
                    profile.bannerHash + ".png?size=256")
                .into(banner);
        }
        else if (profile.accentColor != -1 && profile.accentColor != 0) {
            banner.setVisibility(View.VISIBLE);
            banner.setBackgroundColor(profile.accentColor | 0xFF000000);
        }
        else {
            banner.setVisibility(View.GONE);
        }

        name.setText(profile.nickname != null ? profile.nickname : profile.user.name);

        if (profile.user.bot) {
            view.findViewById(R.id.profileBadge).setVisibility(View.VISIBLE);
        }

        if (profile.username != null && !profile.username.equals(name.getText().toString())) {
            username.setVisibility(View.VISIBLE);
            username.setText("@" + profile.username);
        }
        else {
            username.setVisibility(View.GONE);
        }

        if (profile.pronouns != null && profile.pronouns.trim().length() > 0) {
            pronouns.setVisibility(View.VISIBLE);
            pronouns.setText(profile.pronouns);
        }

        if (profile.bio != null && profile.bio.trim().length() > 0) {
            bio.setVisibility(View.VISIBLE);
            bio.setText(profile.bio);
        }

        String joinedDate = profile.getJoinedDate();
        if (joinedDate != null) {
            joined.setVisibility(View.VISIBLE);
            joined.setText(context.getString(R.string.profile_member_since, joinedDate));
        }

        if (profile.roles != null && profile.roles.size() > 0) {
            roles.setVisibility(View.VISIBLE);
            roles.removeAllViews();

            for (int i = 0; i < profile.roles.size(); i++) {
                Role role = (Role) profile.roles.elementAt(i);
                roles.addView(createRoleChip(context, role));
            }
        }

        new AlertDialog.Builder(context)
            .setTitle(R.string.action_view_profile)
            .setView(view)
            .setPositiveButton(R.string.action_close, null)
            .show();
    }

    /**
     * Create a chip showing a role's name, with its color used for the text
     * and the chip's border.
     */
    private static View createRoleChip(Context context, Role role) {
        TextView chip = new TextView(context);
        chip.setText(role.name);
        chip.setTextAppearance(android.R.style.TextAppearance_Small);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4));

        int color = (role.color != 0) ? role.color : 0xFF808080;

        GradientDrawable background = new GradientDrawable();
        background.setColor(Theme.reactionBackground);
        background.setCornerRadius(dp(context, 12));
        background.setStroke(dp(context, 1), color);
        chip.setBackgroundDrawable(background);

        if (role.color != 0) {
            chip.setTextColor(color);
        }

        return chip;
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
