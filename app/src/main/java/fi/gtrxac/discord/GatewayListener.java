package fi.gtrxac.discord;

import cc.nnproject.json.JSONObject;

/**
 * Receives real-time events from {@link GatewayThread}.
 * Callbacks are invoked on the gateway thread, so UI code must switch to the
 * main thread before touching views.
 */
public interface GatewayListener {
    void onGatewayConnected();

    void onGatewayDisconnected(String reason);

    void onGatewayReady(JSONObject data);

    void onMessageCreate(JSONObject message);

    void onMessageUpdate(JSONObject message);

    void onMessageDelete(JSONObject message);

    void onMessageAck(JSONObject data);

    void onTypingStart(JSONObject data);

    void onGuildMembersChunk(JSONObject data);

    void onPresenceUpdate(JSONObject data);

    void onChannelUnread(JSONObject data);

    void onPassiveUpdateV1(JSONObject data);

    void onPassiveUpdateV2(JSONObject data);

    void onReactionAdd(JSONObject data);

    void onReactionRemove(JSONObject data);

    void onReactionRemoveAll(JSONObject data);
}
