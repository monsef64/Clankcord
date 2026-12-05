package fi.gtrxac.discord.core.model;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Vector;

import cc.nnproject.json.JSONArray;
import cc.nnproject.json.JSONObject;

/**
 * Data from the user profile endpoint (/users/{id}/profile).
 */
public class UserProfile {
    public User user;
    public String username;
    public String bio;
    public String pronouns;
    public String bannerHash;
    public int accentColor = -1;
    public String nickname;
    public String joinedAt;  // ISO 8601 timestamp of joining the current guild, if available
    public Vector<Role> roles;

    public UserProfile(JSONObject data, Vector guildRoles) {
        JSONObject userData = data.getObject("user");
        user = new User(userData);
        username = userData.getString("username", null);
        bannerHash = userData.getString("banner", null);

        accentColor = userData.getInt("accent_color", -1);

        JSONObject profileData = data.getObject("user_profile", null);
        if (profileData != null) {
            bio = profileData.getString("bio", null);
            pronouns = profileData.getString("pronouns", null);
        }

        JSONObject memberData = data.getObject("guild_member", null);
        if (memberData != null) {
            nickname = memberData.getString("nick", null);
            joinedAt = memberData.getString("joined_at", null);

            if (memberData.has("roles")) {
                JSONArray roleArray = memberData.getArray("roles");
                roles = Role.parseGuildMemberRoles(guildRoles, roleArray);
            }
        }
    }

    /**
     * The date when the user joined the current guild, formatted as day/month/year,
     * or null if not available.
     */
    public String getJoinedDate() {
        if (joinedAt == null) return null;

        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd");
            Date date = parser.parse(joinedAt, new ParsePosition(0));
            if (date == null) return null;

            SimpleDateFormat out = new SimpleDateFormat("d/M/yyyy");
            return out.format(date);
        }
        catch (Exception e) {
            return null;
        }
    }
}
