package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.ContextMenu;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Vector;

import cc.nnproject.json.JSONObject;
import fi.gtrxac.discord.core.model.Channel;
import fi.gtrxac.discord.core.model.ChannelCategory;
import fi.gtrxac.discord.core.model.Guild;
import fi.gtrxac.discord.core.model.GuildMember;
import fi.gtrxac.discord.clay.ClayBridge;
import fi.gtrxac.discord.clay.ClayRootView;

/**
 * Shows a guild's channels grouped by category.
 */
public class ChannelListActivity extends Activity
    implements GatewayListener, ClayBridge.UiEventListener {
    private static final String TAG = "ChannelList";

    private Account account;
    private long guildId;
    private Vector categories;
    private Vector rows;
    private ListView channelList;
    private boolean clayUi;
    private ClayRootView clayView;

    public void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        clayUi = Settings.clayUi && Build.VERSION.SDK_INT >= 9;
        super.onCreate(savedInstanceState);
        this.requestWindowFeature(clayUi ? Window.FEATURE_NO_TITLE
            : Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_channel_list);

        if (clayUi && Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF2B2D31);
        }

        account = Accounts.getActive();

        if (account == null) {
            Log.w(TAG, "No active account, finishing");
            finish();
            return;
        }

        guildId = getIntent().getLongExtra("guildId", 0);
        Log.d(TAG, "Showing guild " + guildId);
        String guildName = getIntent().getStringExtra("guildName");
        if (guildName != null) setTitle(guildName);

        channelList = (ListView) findViewById(R.id.channelList);
        rows = new Vector();

        if (clayUi) {
            setupClayUi();
            loadChannels(guildId, false);
            return;
        }

        channelList.setAdapter(new ChannelListAdapter(this));
        registerForContextMenu(channelList);
        channelList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Row row = (Row) rows.elementAt(position);
                if (row.category) return;

                Channel channel = row.channel;

                // Forum and media channels contain posts (threads) instead of messages
                if (channel.isForum()) {
                    openThreadList(channel);
                    return;
                }

                if (!channel.isMessageable()) {
                    Toast.makeText(ChannelListActivity.this,
                        "This channel type is not supported yet", Toast.LENGTH_SHORT).show();
                    return;
                }

                account.unreadManager.markRead(channel);
                Settings.save(ChannelListActivity.this);
                row.unread = false;
                row.mentions = 0;
                ((ChannelListAdapter) channelList.getAdapter()).notifyDataSetChanged();

                Log.d(TAG, "Opening channel " + channel.id + " (" + channel.getRawName() + ")");

                Intent intent = new Intent(ChannelListActivity.this, ChatActivity.class);
                intent.putExtra("guildId", guildId);
                intent.putExtra("channelId", channel.id);
                intent.putExtra("channelName", channel.getNameForTitle());
                startActivity(intent);
            }
        });

        loadChannels(guildId, false);
    }

    /**
     * Open the thread list of a channel.
     */
    private void openThreadList(Channel channel) {
        Intent intent = new Intent(this, ThreadListActivity.class);
        intent.putExtra("guildId", guildId);
        intent.putExtra("channelId", channel.id);
        intent.putExtra("channelName", channel.getNameForTitle());
        intent.putExtra("channelIsForum", channel.isForum());
        startActivity(intent);
    }

    public void onCreateContextMenu(ContextMenu menu, View v,
        ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);

        AdapterView.AdapterContextMenuInfo info =
            (AdapterView.AdapterContextMenuInfo) menuInfo;
        Row row = (Row) rows.elementAt(info.position);

        if (row.category || row.channel == null) return;

        Channel channel = row.channel;

        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.channel, menu);

        // Threads can be browsed in text, news, forum, and media channels
        menu.findItem(R.id.channelThreads).setVisible(
            channel.isForum() || channel.type == Channel.TYPE_GUILD_TEXT ||
                channel.type == Channel.TYPE_GUILD_NEWS);
    }

    public boolean onContextItemSelected(MenuItem item) {
        AdapterView.AdapterContextMenuInfo info =
            (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        Row row = (Row) rows.elementAt(info.position);

        switch (item.getItemId()) {
            case R.id.channelThreads:
                if (row.channel != null) openThreadList(row.channel);
                return true;
            default:
                return super.onContextItemSelected(item);
        }
    }

    /**
     * Replace the ListView with the native Clay channel list.
     */
    private void setupClayUi() {
        clayView = new ClayRootView(this);
        setContentView(clayView);
        ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_CHANNELS);
        pushClaySnapshot();
    }

    /**
     * Send the channel rows to the native UI.
     */
    private void pushClaySnapshot() {
        if (!clayUi || rows == null) return;

        String guildName = getTitle() != null ? getTitle().toString() : "";

        int count = Math.min(rows.size(), 160);
        String[] titles = new String[count];
        int[] categories = new int[count];
        int[] unread = new int[count];
        int[] mentions = new int[count];

        for (int i = 0; i < count; i++) {
            Row row = (Row) rows.elementAt(i);
            titles[i] = row.name != null ? row.name : "";
            if (row.category) {
                categories[i] = 1;
            }
            else {
                categories[i] = 0;
                unread[i] = row.unread ? 1 : 0;
                mentions[i] = row.mentions;
            }
        }

        ClayBridge.nativeSetChannelData(guildName, count, titles, categories,
            unread, mentions);
    }

    /**
     * Handle an interaction from the native Clay channel list.
     */
    public void onUiEvent(final int type, final int a, final int b, final String value) {
        switch (type) {
            case ClayBridge.EVENT_BACK:
                finish();
                break;
            case ClayBridge.EVENT_OPEN_CHANNEL: {
                if (a < 0 || a >= rows.size()) return;
                Row row = (Row) rows.elementAt(a);
                if (row.category || row.channel == null) return;

                Channel channel = row.channel;

                // Forum and media channels contain posts (threads) instead
                // of messages
                if (channel.isForum()) {
                    openThreadList(channel);
                    return;
                }

                if (!channel.isMessageable()) {
                    Toast.makeText(ChannelListActivity.this,
                        "This channel type is not supported yet",
                        Toast.LENGTH_SHORT).show();
                    return;
                }

                account.unreadManager.markRead(channel);
                Settings.save(ChannelListActivity.this);
                row.unread = false;
                row.mentions = 0;
                pushClaySnapshot();

                Intent intent = new Intent(ChannelListActivity.this,
                    ChatActivity.class);
                intent.putExtra("guildId", guildId);
                intent.putExtra("channelId", channel.id);
                intent.putExtra("channelName", channel.getNameForTitle());
                startActivity(intent);
                break;
            }
        }
    }

    private void loadChannels(final long guildId, final boolean refresh) {
        Log.d(TAG, "Loading channels for guild " + guildId + " (refresh=" + refresh + ")");
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    // If gateway is active, subscribe to typing events for this server, if not
                    // already subscribed
                    if (account.gatewayActive() &&
                        account.subscribedGuilds.indexOf(guildId) == -1) {
                        JSONObject subGuild = new JSONObject();
                        subGuild.put("typing", true);

                        JSONObject subList = new JSONObject();
                        subList.put(Long.toString(guildId), subGuild);

                        JSONObject subData = new JSONObject();
                        subData.put("subscriptions", subList);

                        JSONObject subMsg = new JSONObject();
                        subMsg.put("op", 37);
                        subMsg.put("d", subData);

                        account.gateway.send(subMsg);
                        account.subscribedGuilds.addElement(guildId);
                        Log.d(TAG, "Subscribed to typing events for guild " + guildId);
                    }

                    Vector cachedCategories = account.channelCache.get(guildId);
                    final Vector categories;

                    if (cachedCategories != null && !refresh) {
                        categories = cachedCategories;
                    }
                    else {
                        categories = account.getGuildChannels(guildId);
                        account.channelCache.set(guildId, categories);
                        Settings.save(ChannelListActivity.this);
                    }

                    try {
                        Guild guild = account.getGuild(guildId);

                        if (guild != null) {
                            boolean needMember = false;
                            for (int i = 0; i < categories.size() && !needMember; i++) {
                                ChannelCategory category =
                                    (ChannelCategory) categories.elementAt(i);
                                for (int j = 0; j < category.children.size(); j++) {
                                    if (((Channel) category.children.elementAt(j))
                                        .myPermissions == -1) {
                                        needMember = true;
                                        break;
                                    }
                                }
                            }

                            if (needMember) {
                                GuildMember member = account.getMyGuildMember(guild);

                                for (int i = 0; i < categories.size(); i++) {
                                    ChannelCategory category =
                                        (ChannelCategory) categories.elementAt(i);

                                    for (int j = 0; j < category.children.size(); j++) {
                                        Channel channel =
                                            (Channel) category.children.elementAt(j);
                                        if (channel.myPermissions != -1) continue;
                                        channel.myPermissions =
                                            channel.computePermissions(guildId, member);
                                    }
                                }
                            }
                        }
                    }
                    catch (Exception e) {
                        Log.w(TAG, "Failed to compute channel permissions for guild " + guildId, e);
                    }

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            populate(categories);
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load channels for guild " + guildId, e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            showError(e);
                        }
                    });
                }
            }
        }.start();
    }

    private void populate(Vector categories) {
        showProgress(false);
        Log.d(TAG, "Populated " + categories.size() + " channel categories");

        this.categories = categories;
        rows.clear();

        for (int i = 0; i < categories.size(); i++) {
            ChannelCategory category = (ChannelCategory) categories.elementAt(i);

            // The category header is only shown if the category has any
            // channels which the user can view
            boolean headerAdded = false;

            for (int j = 0; j < category.children.size(); j++) {
                Channel channel = (Channel) category.children.elementAt(j);
                if (!channel.canView()) continue;

                if (!headerAdded && category.name != null) {
                    Row header = new Row();
                    header.category = true;
                    header.name = category.name;
                    rows.add(header);
                    headerAdded = true;
                }

                Row row = new Row();
                row.channel = channel;
                row.name = channel.getNameForList();
                row.unread = account.unreadManager.hasUnreads(channel);
                row.mentions = account.unreadManager.getMentionCount(channel.id);
                rows.add(row);
            }
        }

        if (clayUi) pushClaySnapshot();
        else ((ChannelListAdapter) channelList.getAdapter()).notifyDataSetChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        GatewayThread.addListener(this);

        if (clayUi) {
            ClayBridge.setEventListener(this);
            ClayBridge.nativeSetActiveScreen(ClayBridge.SCREEN_CHANNELS);
            pushClaySnapshot();
            if (clayView != null) clayView.onResume();
            return;
        }

        refreshUnreadIndicators();
    }

    @Override
    protected void onPause() {
        GatewayThread.removeListener(this);
        if (clayUi && ClayBridge.isEventListener(this)) {
            ClayBridge.setEventListener(null);
        }
        if (clayView != null) clayView.onPause();
        super.onPause();
    }

    private void refreshUnreadIndicators() {
        if (rows == null || account == null) return;

        for (int i = 0; i < rows.size(); i++) {
            Row row = (Row) rows.elementAt(i);
            if (row.category) continue;

            row.unread = account.unreadManager.hasUnreads(row.channel);
            row.mentions = account.unreadManager.getMentionCount(row.channel.id);
        }

        if (clayUi) {
            pushClaySnapshot();
            return;
        }

        if (channelList != null && channelList.getAdapter() != null) {
            ((ChannelListAdapter) channelList.getAdapter()).notifyDataSetChanged();
        }
    }

    private void showError(final DiscordException e) {
        new AlertDialog.Builder(this).setTitle(e.getTitle()).setMessage(e.getDisplayMessage())
            .setPositiveButton(R.string.action_continue, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    loadChannels(guildId, true);
                }
            }).setNegativeButton(R.string.action_close, null).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.channel_list, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case R.id.channelRefresh:
                loadChannels(guildId, true);
                return true;
            case R.id.channelMembers: {
                Intent intent = new Intent(this, MemberListActivity.class);
                intent.putExtra("guildId", guildId);
                startActivity(intent);
                return true;
            }
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    private void showProgress(final boolean show) {
        this.setProgressBarVisibility(show);
        this.setProgressBarIndeterminate(show);
    }

    public void onGatewayConnected() {
    }

    public void onGatewayDisconnected(String reason) {
    }

    public void onGatewayReady(JSONObject data) {
    }

    public void onMessageCreate(JSONObject message) {
        Log.d(TAG, "Gateway MESSAGE_CREATE, refreshing unread indicators");
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onMessageUpdate(JSONObject message) {
    }

    public void onMessageDelete(JSONObject message) {
    }

    public void onReactionAdd(JSONObject data) {
    }

    public void onReactionRemove(JSONObject data) {
    }

    public void onReactionRemoveAll(JSONObject data) {
    }

    public void onMessageAck(JSONObject message) {
        Log.d(TAG, "Gateway MESSAGE_ACK, refreshing unread indicators");
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onTypingStart(JSONObject data) {
    }

    public void onGuildMembersChunk(JSONObject data) {
    }

    public void onPresenceUpdate(JSONObject data) {
    }

    public void onChannelUnread(JSONObject message) {
        Log.d(TAG, "Gateway CHANNEL_UNREAD_UPDATE, refreshing unread indicators");
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onPassiveUpdateV1(JSONObject data) {
        Log.d(TAG, "Gateway PASSIVE_UPDATE_V1, refreshing unread indicators");
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onPassiveUpdateV2(JSONObject data) {
        Log.d(TAG, "Gateway PASSIVE_UPDATE_V2, refreshing unread indicators");
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    private static class Row {
        boolean category;
        boolean unread;
        int mentions;
        String name;
        Channel channel;
    }

    private class ChannelListAdapter extends BaseAdapter {
        private static final int TYPE_CATEGORY = 0;
        private static final int TYPE_CHANNEL = 1;

        private final LayoutInflater inflater;

        public ChannelListAdapter(Context context) {
            inflater = LayoutInflater.from(context);
        }

        public int getCount() {
            return rows.size();
        }

        public Object getItem(int position) {
            return rows.elementAt(position);
        }

        public long getItemId(int position) {
            return position;
        }

        public int getViewTypeCount() {
            return 2;
        }

        public int getItemViewType(int position) {
            return ((Row) rows.elementAt(position)).category ? TYPE_CATEGORY : TYPE_CHANNEL;
        }

        public boolean isEnabled(int position) {
            Row row = (Row) rows.elementAt(position);
            return !row.category;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = (Row) rows.elementAt(position);

            if (convertView == null) {
                convertView =
                    inflater.inflate(row.category ? R.layout.category_header : R.layout.channel_row,
                        parent, false);
            }

            if (row.category) {
                TextView text = (TextView) convertView;
                text.setText(row.name);
            }
            else {
                TextView text = (TextView) convertView.findViewById(R.id.channelName);
                ImageView unreadIndicator =
                    (ImageView) convertView.findViewById(R.id.channelUnread);
                TextView mentionIndicator =
                    (TextView) convertView.findViewById(R.id.channelMentions);

                text.setText(row.name);
                unreadIndicator.setVisibility(row.unread ? View.VISIBLE : View.INVISIBLE);

                if (row.mentions > 0) {
                    mentionIndicator.setText(Integer.toString(row.mentions));
                    mentionIndicator.setVisibility(View.VISIBLE);
                }
                else {
                    mentionIndicator.setVisibility(View.GONE);
                }

                if (Settings.lightTheme) {
                    unreadIndicator.setImageResource(R.drawable.unread_indicator_light);
                }
                else {
                    unreadIndicator.setImageResource(R.drawable.unread_indicator);
                }
            }

            return convertView;
        }
    }
}
