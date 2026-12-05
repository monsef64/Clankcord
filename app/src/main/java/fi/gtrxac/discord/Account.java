package fi.gtrxac.discord;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.Hashtable;
import java.util.Vector;

import cc.nnproject.json.AbstractJSON;
import cc.nnproject.json.JSON;
import cc.nnproject.json.JSONArray;
import cc.nnproject.json.JSONException;
import cc.nnproject.json.JSONObject;
import fi.gtrxac.bluewap.http.HTTP;
import fi.gtrxac.bluewap.http.StandardHTTP;
import fi.gtrxac.discord.core.model.Channel;
import fi.gtrxac.discord.core.model.DMChannel;
import fi.gtrxac.discord.core.model.Guild;
import fi.gtrxac.discord.core.model.GuildMember;
import fi.gtrxac.discord.core.model.Message;
import fi.gtrxac.discord.core.model.Reaction;
import fi.gtrxac.discord.core.model.Role;
import fi.gtrxac.discord.core.model.User;
import fi.gtrxac.discord.core.model.UserProfile;
import util.Base64;

/**
 * Created by gtrx on 29.8.2026.
 */

public class Account {
    private static final String TAG = "Account";
    public static final String DEFAULT_CDN_PROXY_URL = "http://cdn.gtrxac.fi";
    public final ChannelCache channelCache = new ChannelCache();
    public final GuildMemberCache guildMemberCache = new GuildMemberCache(this);
    public final UnreadManager unreadManager = new UnreadManager(this);
    private final Vector<Guild> guildsUnsorted = new Vector();
    private final Vector<Guild> guilds = new Vector();
    private final Vector<DMChannel> dmChannels = new Vector();
    private final Vector<Message> inbox = new Vector();
    public String token;
    public String username;
    public long userId;
    public boolean useProxy;
    public boolean useGateway = true;
    public String apiUrl;
    public String gatewayUrl;
    public String cdnUrl;
    public String email;
    public String password;
    public GatewayThread gateway;
    public Vector<Long> subscribedGuilds;

    public Account() {
        cdnUrl = DEFAULT_CDN_PROXY_URL;
    }

    public Account(JSONArray data) {
        this();
        token = data.getString(0);
        username = data.getString(1, "");
        useProxy = data.getBoolean(2);
        useGateway = data.getBoolean(3);
        apiUrl = data.getString(4, "");
        gatewayUrl = data.getString(5, "");
        cdnUrl = data.getString(6, "");
        email = data.getString(9, "");
        password = data.getString(10, "");

        if (cdnUrl == null || cdnUrl.trim().length() == 0) {
            cdnUrl = DEFAULT_CDN_PROXY_URL;
        }

        JSONArray guildsJson = data.getArray(7, new JSONArray());

        for (int i = 0; i < guildsJson.size(); i++) {
            JSONArray guildData = guildsJson.getArray(i);
            guilds.add(new Guild(guildData));
        }

        JSONArray dmChannelsJson = data.getArray(8, new JSONArray());

        for (int i = 0; i < dmChannelsJson.size(); i++) {
            JSONArray dmChannelData = dmChannelsJson.getArray(i);
            dmChannels.add(new DMChannel(dmChannelData));
        }

        channelCache.fromJSON(data.getArray(11, new JSONArray()));
        unreadManager.fromJSON(data.getArray(12, new JSONArray()));

        Log.d(TAG, "Loaded saved account with " + guilds.size() + " guilds and " +
            dmChannels.size() + " DM channels");
    }

    public JSONArray toJSON() {
        JSONArray result = new JSONArray();
        result.add(token);
        result.add(username);
        result.add(useProxy);
        result.add(useGateway);
        result.add(apiUrl);
        result.add(gatewayUrl);
        result.add(cdnUrl);

        JSONArray guildsJson = new JSONArray();

        for (int i = 0; i < guilds.size(); i++) {
            Guild g = guilds.elementAt(i);
            guildsJson.add(g.toJSON());
        }

        result.add(guildsJson);

        JSONArray dmChannelsJson = new JSONArray();

        for (int i = 0; i < dmChannels.size(); i++) {
            DMChannel d = dmChannels.elementAt(i);
            dmChannelsJson.add(d.toJSON());
        }

        result.add(dmChannelsJson);

        result.add(email);
        result.add(password);

        result.add(channelCache.toJSON());
        result.add(unreadManager.toJSON());

        return result;
    }

    public String getDisplayTitle() throws DiscordException {
        if (username != null) return username;
        return Long.toString(getUserID());
    }

    public long getUserID() throws DiscordException {
        return DiscordUtil.getUserIDFromToken(token);
    }

    public String getApiUrl() {
        return useProxy ? apiUrl : "https://discord.com";
    }

    public String getCdnUrl() {
        return Settings.useDirectCdn ? "https://cdn.discordapp.com" : cdnUrl;
    }

    public String getCdnDownloadUrl(String url) {
        return rewriteCdnUrl(url, getCdnUrl());
    }

    public String getCdnAssetUrl(String url) {
        // TODO: configurable media proxy in addition to CDN proxy, like in Discofi J2ME
        return rewriteCdnUrl(url, "http://media.discordapp.net");
    }

    private String rewriteCdnUrl(String url, String newBase) {
        if (url == null) return null;

        String[] hosts = {"https://media.discordapp.net", "http://media.discordapp.net",
            "https://cdn.discordapp.com", "http://cdn.discordapp.com",};

        for (int i = 0; i < hosts.length; i++) {
            if (url.startsWith(hosts[i])) {
                return newBase + url.substring(hosts[i].length());
            }
        }
        return url;
    }

    public HTTP createApiRequest(String method, String route) throws Exception {
        HTTP result = HTTP.createRequest(method, getApiUrl() + "/api/v9" + route);
        if (token != null && token.length() > 0) {
            result.setHeader("Authorization", token);
        }
        byte[] propsBytes = SuperProperties.get().build().getBytes();
        result.setHeader("X-Super-Properties", Base64.encodeToString(propsBytes, false));
        result.setHeader("X-Discord-Locale", "en-US");
        return result;
    }

    public String getApiErrorMessage(int responseCode, String responseText) {
        try {
            JSONObject json = JSON.getObject(responseText);
            return json.getString("message");
        }
        catch (JSONException e) {
            Log.w(TAG, "Could not parse API error response for HTTP " + responseCode, e);
        }

        return "HTTP error " + responseCode;
    }

    public boolean guildsAvailable() {
        return guilds.size() != 0;
    }

    public boolean dmChannelsAvailable() {
        return dmChannels.size() != 0;
    }

    public boolean inboxAvailable() {
        return inbox.size() != 0;
    }

    /**
     * Perform an authenticated GET request and parse the response as JSON.
     */
    public AbstractJSON fetchJSON(String route, Hashtable<String, String> headers)
        throws DiscordException {
        int responseCode;
        String responseText;

        Log.d(TAG, "GET " + route);

        try {
            HTTP h = createApiRequest("GET", route);
            if (headers != null) h.setHeader(headers);
            responseCode = h.getResponseCode();
            responseText = h.getResponseString();
        }
        catch (Exception e) {
            Log.e(TAG, "GET " + route + " failed", e);
            throw new DiscordException(e);
        }

        Log.d(TAG, "GET " + route + " -> HTTP " + responseCode);
        return handleJSONResponse(responseCode, responseText);
    }

    public AbstractJSON fetchJSON(String route) throws DiscordException {
        return fetchJSON(route, null);
    }

    /**
     * Perform an authenticated POST request with a JSON body and parse the response as JSON.
     */
    public AbstractJSON postJSON(String route, JSONObject body, Hashtable<String, String> headers)
        throws DiscordException {
        int responseCode;
        String responseText;

        Log.d(TAG, "POST " + route);

        try {
            HTTP h = createApiRequest("POST", route);
            if (headers != null) h.setHeader(headers);
            h.setData(body.build());
            responseCode = h.getResponseCode();
            responseText = h.getResponseString();
        }
        catch (Exception e) {
            Log.e(TAG, "POST " + route + " failed", e);
            throw new DiscordException(e);
        }

        Log.d(TAG, "POST " + route + " -> HTTP " + responseCode);
        return handleJSONResponse(responseCode, responseText);
    }

    public AbstractJSON postJSON(String route, JSONObject body) throws DiscordException {
        return postJSON(route, body, null);
    }

    /**
     * Perform an authenticated PATCH request with a JSON body and parse the response as JSON.
     */
    public AbstractJSON patchJSON(String route, JSONObject body) throws DiscordException {
        int responseCode;
        String responseText;

        Log.d(TAG, "PATCH " + route);

        try {
            HTTP h = createApiRequest("PATCH", route);
            h.setData(body.build());
            responseCode = h.getResponseCode();
            responseText = h.getResponseString();
        }
        catch (Exception e) {
            if (e == StandardHTTP.requestMethodException) {
                throw new DiscordException("Operation is not supported",
                    "Your device does not support the HTTP PATCH method", null);
            }

            Log.e(TAG, "PATCH " + route + " failed", e);
            throw new DiscordException(e);
        }

        Log.d(TAG, "PATCH " + route + " -> HTTP " + responseCode);
        return handleJSONResponse(responseCode, responseText);
    }

    /**
     * Perform an authenticated PUT request with no request body.
     */
    public void putEmpty(String route) throws DiscordException {
        int responseCode;
        String responseText;

        Log.d(TAG, "PUT " + route);

        try {
            HTTP h = createApiRequest("PUT", route);
            h.setData("");
            responseCode = h.getResponseCode();
            responseText = h.getResponseString();
        }
        catch (Exception e) {
            if (e == StandardHTTP.requestMethodException) {
                throw new DiscordException("Operation is not supported",
                    "Your device does not support the HTTP PUT method", null);
            }

            Log.e(TAG, "PUT " + route + " failed", e);
            throw new DiscordException(e);
        }

        Log.d(TAG, "PUT " + route + " -> HTTP " + responseCode);
        checkApiResponse(responseCode, responseText);
    }

    /**
     * Perform an authenticated DELETE request with no request body.
     */
    public void deleteEmpty(String route) throws DiscordException {
        int responseCode;
        String responseText;

        Log.d(TAG, "DELETE " + route);

        try {
            HTTP h = createApiRequest("DELETE", route);
            responseCode = h.getResponseCode();
            responseText = h.getResponseString();
        }
        catch (Exception e) {
            if (e == StandardHTTP.requestMethodException) {
                throw new DiscordException("Operation is not supported",
                    "Your device does not support the HTTP DELETE method", null);
            }

            Log.e(TAG, "DELETE " + route + " failed", e);
            throw new DiscordException(e);
        }

        Log.d(TAG, "DELETE " + route + " -> HTTP " + responseCode);
        checkApiResponse(responseCode, responseText);
    }

    /**
     * Throw exception if API response is an error, otherwise do nothing
     */
    public void checkApiResponse(int responseCode, String responseText) throws DiscordException {
        if (responseText == null) responseText = "";

        if (responseCode == 400 && responseText.indexOf("captcha") != -1) {
            throw captchaException();
        }
        if (responseCode < 200 || responseCode >= 300) {
            throw new DiscordException(getApiErrorMessage(responseCode, responseText));
        }
    }

    /**
     * Create an exception with tips for getting past Discord's CAPTCHA
     * requirement, like in Discord J2ME. Discord requires a CAPTCHA when it
     * cannot verify that a login attempt comes from a normal client; there
     * is no way to solve it in this app, but these tips usually help.
     */
    private DiscordException captchaException() {
        Vector tips = new Vector();

        tips.addElement("enable multi-factor authentication (authenticator app) on your account and try logging in again");
        tips.addElement("try logging in while connected to a Wi-Fi network that you have previously used Discord on");

        if (useProxy) {
            tips.addElement("try logging in with the official Discord app or website once, then log in here again");
            tips.addElement("use a different proxy server");
        }
        else {
            tips.addElement("try logging in with a proxy connection instead of a direct connection");
        }

        tips.addElement("try again with a different account");

        return new DiscordException("A CAPTCHA is required",
            "Discord is requiring a CAPTCHA verification for this login, which this app cannot show. The tips below usually resolve this.",
            tips);
    }

    private AbstractJSON handleJSONResponse(int responseCode, String responseText)
        throws DiscordException {
        checkApiResponse(responseCode, responseText);

        try {
            return JSON.get(responseText);
        }
        catch (JSONException e) {
            Log.e(TAG, "Failed to parse API response (HTTP " + responseCode + ")", e);
            throw e;
        }
    }

    /**
     * Get user's guild (server) list. Returns vector of Guilds.
     * As the list is sorted by user-defined order, this makes up to two HTTP requests; the
     * second one is for the user's settings.
     */
    public Vector getGuilds(boolean refresh) throws DiscordException {
        if (!refresh && guildsAvailable()) {
            Log.d(TAG, "Using cached guild list (" + guilds.size() + " guilds)");
            return guilds;
        }

        if (refresh || guildsUnsorted.size() == 0) {
            JSONArray guildsJson = (JSONArray) fetchJSON("/users/@me/guilds");
            guildsUnsorted.setSize(0);

            for (int i = 0; i < guildsJson.size(); i++) {
                JSONObject guildJson = guildsJson.getObject(i);
                guildsUnsorted.addElement(new Guild(guildJson));
            }
            Log.d(TAG, "Fetched " + guildsUnsorted.size() + " guilds");
        }

        // fetch user's guild folders which we can use to sort guilds by
        // user-defined order like in official clients
        JSONObject userSettings = (JSONObject) fetchJSON("/users/@me/settings");
        JSONArray guildFolders = userSettings.getArray("guild_folders");

        guilds.setSize(0);

        for (int i = 0; i < guildFolders.size(); i++) {
            JSONArray guildIds = guildFolders.getObject(i).getArray("guild_ids");

            for (int j = 0; j < guildIds.size(); j++) {
                long guildId = Long.parseLong(guildIds.getString(j));

                for (int k = 0; k < guildsUnsorted.size(); k++) {
                    Guild guild = (Guild) guildsUnsorted.elementAt(k);

                    if (guild.id == guildId) {
                        guilds.addElement(guild);
                        guildsUnsorted.removeElementAt(k);
                        break;
                    }
                }
            }
        }

        // If the user doesn't have guild folders, some or all of the guilds may have been
        // missed by the above sort, so add them at the end of the list
        for (int i = 0; i < guildsUnsorted.size(); i++) {
            guilds.addElement(guildsUnsorted.elementAt(i));
        }
        guildsUnsorted.setSize(0);

        Log.d(TAG, "Sorted guild list contains " + guilds.size() + " guilds");
        return guilds;
    }

    public Vector getDmChannels(boolean refresh) throws DiscordException {
        if (!refresh && dmChannelsAvailable()) {
            Log.d(TAG, "Using cached DM list (" + dmChannels.size() + " channels)");
            return dmChannels;
        }

        JSONArray dmChannelsJson = (JSONArray) fetchJSON("/users/@me/channels");
        Vector dmChannelsUnsorted = new Vector();

        for (int i = 0; i < dmChannelsJson.size(); i++) {
            JSONObject dmChannelJson = dmChannelsJson.getObject(i);
            dmChannelsUnsorted.addElement(new DMChannel(dmChannelJson));
        }

        dmChannels.setSize(0);
        sortDMChannels(dmChannelsUnsorted);

        Log.d(TAG, "Fetched " + dmChannels.size() + " DM channels");
        return dmChannels;
    }

    private void sortDMChannels(Vector dmChannelsUnsorted) {
        while (dmChannelsUnsorted.size() > 0) {
            int highestIndex = 0;
            DMChannel highest = (DMChannel) dmChannelsUnsorted.elementAt(0);

            for (int i = 1; i < dmChannelsUnsorted.size(); i++) {
                DMChannel ch = (DMChannel) dmChannelsUnsorted.elementAt(i);

                if (ch.lastMessageID > highest.lastMessageID) {
                    highest = ch;
                    highestIndex = i;
                }
            }

            dmChannels.addElement(highest);
            dmChannelsUnsorted.removeElementAt(highestIndex);
        }
    }

    public Vector getInbox(boolean refresh) throws DiscordException {
        if (!refresh && inboxAvailable()) {
            Log.d(TAG, "Using cached inbox (" + inbox.size() + " messages)");
            return inbox;
        }

        JSONArray inboxJson =
            (JSONArray) fetchJSON("/users/@me/mentions?limit=25&roles=true&everyone=true");

        inbox.setSize(0);

        for (int i = 0; i < inboxJson.size(); i++) {
            JSONObject mentionJson = inboxJson.getObject(i);
            inbox.addElement(new Message(mentionJson));
        }

        Log.d(TAG, "Fetched " + inbox.size() + " inbox messages");
        return inbox;
    }

    public Guild getGuild(long guildId) throws DiscordException {
        if (guildsAvailable()) {
            for (int i = 0; i < guilds.size(); i++) {
                Guild guild = guilds.elementAt(i);
                if (guild.id == guildId) return guild;
            }
        }
        return null;
    }

    /**
     * Get a guild's channels grouped into sorted categories.
     * Returns a Vector of ChannelCategory.
     */
    public Vector getGuildChannels(long guildId) throws DiscordException {
        JSONArray channelsJson = (JSONArray) fetchJSON("/guilds/" + guildId + "/channels");
        Vector categories = Channel.parseChannels(channelsJson);
        Log.d(TAG, "Parsed " + channelsJson.size() + " channels into " + categories.size() +
            " categories for guild " + guildId);
        return categories;
    }

    /**
     * Get a guild's roles. Returns a Vector of Role.
     */
    public Vector getGuildRoles(long guildId) throws DiscordException {
        JSONArray rolesJson = (JSONArray) fetchJSON("/guilds/" + guildId + "/roles");
        return Role.parseRoles(rolesJson);
    }

    /**
     * Fetch guild-specific information of a user. Returns a GuildMember.
     */
    public GuildMember getGuildMember(long userId, long guildId, Vector guildRoles)
        throws DiscordException {
        JSONObject guildMemberJson =
            (JSONObject) fetchJSON("/guilds/" + guildId + "/members/" + userId);
        return new GuildMember(guildMemberJson, guildRoles);
    }

    public GuildMember getGuildMember(long userId, Guild guild) throws DiscordException {
        Vector roles = guild.roles;
        if (roles == null) {
            roles = getGuildRoles(guild.id);
        }
        return getGuildMember(userId, guild.id, roles);
    }

    public GuildMember getMyGuildMember(long guildId, Vector guildRoles) throws DiscordException {
        JSONObject guildMemberJson =
            (JSONObject) fetchJSON("/users/@me/guilds/" + guildId + "/member");
        return new GuildMember(guildMemberJson, guildRoles);
    }

    public GuildMember getMyGuildMember(Guild guild) throws DiscordException {
        Vector roles = guild.roles;
        if (roles == null) {
            roles = getGuildRoles(guild.id);
        }
        return getMyGuildMember(guild.id, roles);
    }

    /**
     * Fetch messages from a channel. The returned Vector is ordered oldest
     * first, regardless of the order the API returned them in.
     */
    public Vector getMessages(long channelId, long before, long after, long around, int limit)
        throws DiscordException {
        StringBuffer url =
            new StringBuffer("/channels/").append(channelId).append("/messages?limit=")
                .append(limit);

        if (useProxy) url.append("&droidcord=1");
        if (before != 0) {
            url.append("&before=").append(before);
        }
        else if (after != 0) {
            url.append("&after=").append(after);
        }
        else if (around != 0) {
            url.append("&around=").append(around);
        }

        JSONArray messagesJson = (JSONArray) fetchJSON(url.toString());
        Vector result = new Vector();

        // The API returns messages newest first; insert at the front to get
        // oldest-first order (works for both initial load and prepending).
        for (int i = 0; i < messagesJson.size(); i++) {
            result.insertElementAt(new Message(messagesJson.getObject(i)), 0);
        }

        Log.d(TAG, "Loaded " + result.size() + " messages from channel " + channelId +
            " (before=" + before + ", after=" + after + ", around=" + around + ")");
        return result;
    }

    /**
     * Send a message to a channel. Returns the created message.
     */
    public Message sendMessage(long channelId, String content, Message recipientMessage,
        boolean mention) throws DiscordException {
        JSONObject body = new JSONObject();
        body.put("content", content);
        body.put("flags", 0);
        body.put("mobile_network_type", "unknown");
        body.put("tts", false);

        // Reply
        if (recipientMessage != null) {
            JSONObject ref = new JSONObject();

            ref.put("message_id", Long.toString(recipientMessage.id));
            body.put("message_reference", ref);

            if (!mention) {
                JSONObject ping = new JSONObject();
                ping.put("replied_user", false);
                body.put("allowed_mentions", ping);
            }
        }

        Log.d(TAG, "Sending message to channel " + channelId + " (" + content.length() +
            " chars, reply=" + (recipientMessage != null) + ", mention=" + mention + ")");

        JSONObject created = (JSONObject) postJSON("/channels/" + channelId + "/messages", body);
        Log.d(TAG, "Message sent, ID " + created.getString("id", "?"));
        return new Message(created);
    }

    public void deleteMessage(Message message) throws DiscordException {
        Log.d(TAG, "Deleting message " + message.id + " in channel " + message.channelId);

        try {
            HTTP h = createApiRequest("DELETE",
                "/channels/" + message.channelId + "/messages/" + message.id);

            int responseCode = h.getResponseCode();
            String responseText = h.getResponseString();
            checkApiResponse(responseCode, responseText);
            Log.d(TAG, "Deleted message " + message.id + " (HTTP " + responseCode + ")");
        }
        catch (Exception e) {
            if (e == StandardHTTP.requestMethodException) {
                Vector tips = new Vector();
                tips.addElement("use a different connection mode");

                throw new DiscordException("Deleting messages is not supported",
                    "Your device does not support the HTTP DELETE method", tips);
            }
            throw new DiscordException(e);
        }
    }

    public Message editMessage(Message message, String content) throws DiscordException {
        Log.d(TAG, "Editing message " + message.id + " in channel " + message.channelId +
            " (" + content.length() + " chars)");

        try {
            HTTP h = createApiRequest("PATCH",
                "/channels/" + message.channelId + "/messages/" + message.id);

            JSONObject editData = new JSONObject();
            editData.put("content", content);

            h.setData(editData.build());

            int responseCode = h.getResponseCode();
            String responseText = h.getResponseString();
            return new Message((JSONObject) handleJSONResponse(responseCode, responseText));
        }
        catch (Exception e) {
            if (e == StandardHTTP.requestMethodException) {
                Vector tips = new Vector();
                tips.addElement("use a different connection mode");

                throw new DiscordException("Editing messages is not supported",
                    "Your device does not support the HTTP PATCH method", tips);
            }
            throw new DiscordException(e);
        }
    }

    public void startGateway() {
        Log.i(TAG, "Starting gateway");
        gateway = new GatewayThread(this);
        gateway.start();
    }

    public boolean gatewayActive() {
        return gateway != null && gateway.isAlive();
    }

    /**
     * Tell the API that the user is typing in a channel. Discord clears the
     * indicator automatically after about ten seconds.
     */
    public void sendTyping(long channelId) {
        try {
            Log.d(TAG, "Sending typing indicator for channel " + channelId);
            HTTP h = createApiRequest("POST", "/channels/" + channelId + "/typing");
            h.setData("");
            int responseCode = h.getResponseCode();
            Log.d(TAG, "Typing indicator response: HTTP " + responseCode);
            h.close();
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to send typing indicator for channel " + channelId, e);
        }
    }

    /**
     * Tell Discord that a channel has been read up to the given message.
     */
    public void ackMessage(long channelId, long messageId) {
        try {
            Log.d(TAG, "Acknowledging message " + messageId + " in channel " + channelId);
            HTTP h = createApiRequest("POST",
                "/channels/" + channelId + "/messages/" + messageId + "/ack");

            JSONObject body = new JSONObject();
            body.put("manual", false);
            h.setData(body.build());

            int responseCode = h.getResponseCode();
            Log.d(TAG, "Ack response: HTTP " + responseCode);
            h.close();
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to acknowledge message " + messageId + " in channel " + channelId,
                e);
        }
    }

    /**
     * Fetch the logged in user's profile and cache the username on this account.
     */
    public void fetchUserProfile() throws DiscordException {
        Log.d(TAG, "Fetching logged in user profile");
        JSONObject me = (JSONObject) fetchJSON("/users/@me");

        userId = Long.parseLong(me.getString("id", null));
        String globalName = me.getString("global_name", null);
        username = globalName != null ? globalName : me.getString("username", null);

        Log.d(TAG, "Logged in as user " + userId);
    }

    /**
     * Fetch reactions added to a message with a specific emoji.
     * Returns a Vector of Users who reacted.
     */
    public Vector getReactionUsers(Message message, Reaction reaction) throws DiscordException {
        String route = "/channels/" + message.channelId + "/messages/" + message.id +
            "/reactions/" + EmojiUtil.percentEncode(reaction.getApiName()) + "?limit=25";
        JSONArray usersJson = (JSONArray) fetchJSON(route);

        Vector users = new Vector();
        for (int i = 0; i < usersJson.size(); i++) {
            users.addElement(new User(usersJson.getObject(i)));
        }
        return users;
    }

    /**
     * Add the current user's reaction with a specific emoji to a message.
     */
    public void addReaction(Message message, Reaction reaction) throws DiscordException {
        String route = "/channels/" + message.channelId + "/messages/" + message.id +
            "/reactions/" + EmojiUtil.percentEncode(reaction.getApiName()) + "/@me";
        putEmpty(route);
    }

    /**
     * Remove the current user's reaction with a specific emoji from a message.
     */
    public void removeReaction(Message message, Reaction reaction) throws DiscordException {
        String route = "/channels/" + message.channelId + "/messages/" + message.id +
            "/reactions/" + EmojiUtil.percentEncode(reaction.getApiName()) + "/@me";
        deleteEmpty(route);
    }

    /**
     * Fetch a channel's pinned messages, oldest first.
     * Handles both the old (array of messages) and new (object with an items
     * array) response formats, since the format depends on the API proxy.
     */
    public Vector getPinnedMessages(long channelId) throws DiscordException {
        JSONArray pinsJson = null;

        AbstractJSON response = fetchJSON("/channels/" + channelId + "/pins");
        if (response instanceof JSONArray) {
            pinsJson = (JSONArray) response;
        }
        else if (response instanceof JSONObject) {
            pinsJson = ((JSONObject) response).getArray("items", null);
        }

        Vector result = new Vector();

        if (pinsJson != null) {
            for (int i = 0; i < pinsJson.size(); i++) {
                try {
                    // Old format: array items are messages themselves.
                    // New format: items are objects with a "message" field.
                    JSONObject itemData = pinsJson.getObject(i);
                    JSONObject messageData = itemData.has("message")
                        ? itemData.getObject("message")
                        : itemData;

                    result.addElement(new Message(messageData));
                }
                catch (Exception e) {
                    Log.w(TAG, "Failed to parse pinned message", e);
                }
            }
        }

        Log.d(TAG, "Loaded " + result.size() + " pinned messages from channel " + channelId);
        return result;
    }

    /**
     * Pin a message in a channel.
     */
    public void pinMessage(Message message) throws DiscordException {
        Log.d(TAG, "Pinning message " + message.id + " in channel " + message.channelId);
        putEmpty("/channels/" + message.channelId + "/pins/" + message.id);
        message.pinned = true;
    }

    /**
     * Unpin a message from a channel.
     */
    public void unpinMessage(Message message) throws DiscordException {
        Log.d(TAG, "Unpinning message " + message.id + " in channel " + message.channelId);
        deleteEmpty("/channels/" + message.channelId + "/pins/" + message.id);
        message.pinned = false;
    }

    /**
     * Fetch a user's profile, including guild-specific info when a guild ID is given.
     */
    public UserProfile getUserProfile(long userId, long guildId, Vector guildRoles)
        throws DiscordException {
        String route = "/users/" + userId + "/profile";
        if (guildId != 0) route += "?guild_id=" + guildId;

        Log.d(TAG, "Fetching profile of user " + userId);
        JSONObject profileJson = (JSONObject) fetchJSON(route);
        return new UserProfile(profileJson, guildRoles);
    }

    /**
     * Fetch a guild's members, newest members first (they are sorted by name
     * in the member list view). Requests pages of up to 1000 members until
     * either all members have been fetched or the given maximum is reached.
     *
     * @param guildRoles the guild's roles, used for resolving member name
     *        colors; may be null to parse roles as IDs only
     */
    public Vector getGuildMembers(long guildId, int maxCount, Vector guildRoles)
        throws DiscordException {
        Vector members = new Vector();
        long after = 0;

        while (members.size() < maxCount) {
            int limit = Math.min(1000, maxCount - members.size());

            JSONArray page = (JSONArray) fetchJSON("/guilds/" + guildId + "/members?limit=" +
                limit + (after == 0 ? "" : "&after=" + after));

            for (int i = 0; i < page.size(); i++) {
                try {
                    members.addElement(new GuildMember(page.getObject(i), guildRoles));
                }
                catch (Exception e) {
                    Log.w(TAG, "Failed to parse guild member", e);
                }
            }

            // A full page means there may be more members
            if (page.size() < limit) break;
            after = ((GuildMember) members.lastElement()).id;
        }

        Log.d(TAG, "Loaded " + members.size() + " members for guild " + guildId);
        return members;
    }

    public Vector getGuildMembers(long guildId, int maxCount) throws DiscordException {
        return getGuildMembers(guildId, maxCount, null);
    }

    /**
     * Fetch the recipients of a DM or group DM channel.
     */
    public Vector getChannelRecipients(long channelId) throws DiscordException {
        JSONObject channelJson = (JSONObject) fetchJSON("/channels/" + channelId);
        JSONArray recipientsJson = channelJson.getArray("recipients", null);

        Vector users = new Vector();
        if (recipientsJson == null) return users;

        for (int i = 0; i < recipientsJson.size(); i++) {
            try {
                users.addElement(new User(recipientsJson.getObject(i)));
            }
            catch (Exception e) {
                Log.w(TAG, "Failed to parse DM recipient", e);
            }
        }

        return users;
    }

    /**
     * Set (or, with a null argument, clear) the current user's custom status.
     */
    public void setCustomStatus(String text) throws DiscordException {
        Log.d(TAG, "Setting custom status to " + (text != null ? "'" + text + "'" : "nothing"));

        JSONObject status = new JSONObject();
        status.put("text", text);
        // Casts are needed, because otherwise the null arguments are
        // ambiguous between the put() overloads of the JSON library
        status.put("expires_at", (String) null);
        status.put("emoji_id", (String) null);
        status.put("emoji_name", (String) null);

        JSONObject body = new JSONObject();
        body.put("custom_status", status);

        patchJSON("/users/@me", body);
    }

    /**
     * Send a message with one attached file to a channel, using a
     * multipart/form-data request. The file data must fit in memory, so the
     * caller should limit file sizes to a reasonable value.
     *
     * @param content message text, may be empty
     * @param filename name of the attached file
     * @param contentType MIME type of the attached file
     * @param data contents of the attached file
     */
    public Message sendAttachment(long channelId, String content, String filename,
        String contentType, byte[] data) throws DiscordException {
        Log.d(TAG, "Sending attachment '" + filename + "' (" + data.length +
            " bytes) to channel " + channelId);

        JSONObject payload = new JSONObject();
        payload.put("content", content);
        payload.put("flags", 0);
        payload.put("tts", false);

        String boundary = "DiscofiBoundary" + Long.toHexString(
            Double.doubleToLongBits(Math.random()));

        ByteArrayOutputStream out = new ByteArrayOutputStream();

        try {
            // Part: payload_json (message data)
            out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
            out.write(("Content-Disposition: form-data; name=\"payload_json\"\r\n" +
                "Content-Type: application/json\r\n\r\n").getBytes("UTF-8"));
            out.write(payload.build().getBytes("UTF-8"));
            out.write("\r\n".getBytes("UTF-8"));

            // Part: files[0] (the attachment)
            out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
            out.write(("Content-Disposition: form-data; name=\"files[0]\"; filename=\"" +
                filename.replaceAll("[\"\\r\\n]", "_") + "\"\r\n").getBytes("UTF-8"));
            out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes("UTF-8"));
            out.write(data);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes("UTF-8"));
        }
        catch (Exception e) {
            throw new DiscordException(e);
        }

        byte[] body = out.toByteArray();

        try {
            HTTP h = createApiRequest("POST", "/channels/" + channelId + "/messages");
            h.setHeader("Content-Type", "multipart/form-data; boundary=" + boundary);
            h.setData(body);

            int responseCode = h.getResponseCode();
            String responseText = h.getResponseString();
            JSONObject created = (JSONObject) handleJSONResponse(responseCode, responseText);
            Log.d(TAG, "Attachment message sent, ID " + created.getString("id", "?"));
            return new Message(created);
        }
        catch (DiscordException e) {
            throw e;
        }
        catch (Exception e) {
            Log.e(TAG, "Sending attachment to channel " + channelId + " failed", e);
            throw new DiscordException(e);
        }
    }

    /**
     * Create a thread. If content is not null, a forum/media channel post is
     * created with the given message as its first message; otherwise, a
     * thread is created in a text channel.
     *
     * @param channelId channel to create the thread in (text or forum channel)
     * @param name name of the thread
     * @param content first message of a forum post, or null for a plain thread
     */
    public Channel createThread(long channelId, String name, String content)
        throws DiscordException {
        Log.d(TAG, "Creating thread '" + name + "' in channel " + channelId);

        JSONObject body = new JSONObject();
        body.put("name", name);
        body.put("auto_archive_duration", 1440);
        body.put("type", Channel.TYPE_PUBLIC_THREAD);

        if (content != null) {
            JSONObject message = new JSONObject();
            message.put("content", content);
            body.put("message", message);
        }

        JSONObject created = (JSONObject) postJSON("/channels/" + channelId + "/threads", body);
        return new Channel(created);
    }

    /**
     * Fetch a guild's active (unarchived) threads.
     */
    public Vector getActiveThreads(long guildId) throws DiscordException {
        JSONObject response = (JSONObject) fetchJSON("/guilds/" + guildId + "/threads/active");
        return parseThreadList(response);
    }

    /**
     * Fetch a channel's archived public threads (first page, or pages after
     * the given archive timestamp).
     */
    public ArchivedThreadList getArchivedThreads(long channelId, String before)
        throws DiscordException {
        String route = "/channels/" + channelId + "/threads/archived/public?limit=25";
        if (before != null) {
            route += "&before=" + EmojiUtil.percentEncode(before);
        }

        JSONObject response = (JSONObject) fetchJSON(route);

        ArchivedThreadList result = new ArchivedThreadList();
        result.threads = parseThreadList(response);
        result.hasMore = response.getBoolean("has_more", false);
        return result;
    }

    private Vector parseThreadList(JSONObject response) {
        Vector result = new Vector();
        JSONArray threadsJson = response.getArray("threads", null);

        if (threadsJson != null) {
            for (int i = 0; i < threadsJson.size(); i++) {
                try {
                    result.addElement(new Channel(threadsJson.getObject(i)));
                }
                catch (Exception e) {
                    Log.w(TAG, "Failed to parse thread channel", e);
                }
            }
        }

        return result;
    }

    /**
     * A page of archived threads, with an indication of whether more pages
     * can be fetched after this one.
     */
    public static class ArchivedThreadList {
        public Vector threads;
        public boolean hasMore;
    }
}
