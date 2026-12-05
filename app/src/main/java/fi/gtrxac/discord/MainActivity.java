package fi.gtrxac.discord;

import android.app.AlertDialog;
import android.app.TabActivity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TabHost;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Vector;

import cc.nnproject.json.JSONObject;
import fi.gtrxac.discord.core.model.Channel;
import fi.gtrxac.discord.core.model.DMChannel;
import fi.gtrxac.discord.core.model.Guild;
import fi.gtrxac.discord.core.model.Message;

public class MainActivity extends TabActivity implements GatewayListener {
    private static final String TAG = "MainActivity";
    private static final int TAB_GUILDS = 0;
    private static final int TAB_DMS = 1;
    private static final int TAB_INBOX = 2;

    private ListView guildList;
    private ListView dmChannelList;
    private ListView inboxList;
    private boolean dmChannelsLoaded = false;
    private boolean inboxLoaded = false;

    private Vector<Guild> guilds = new Vector<>();
    private Vector<DMChannel> dmChannels = new Vector<>();
    private Vector<Message> inbox = new Vector<>();
    private final ArrayList<Boolean> guildUnread = new ArrayList<>();
    private final ArrayList<Boolean> dmChannelUnread = new ArrayList<>();
    private final ArrayList<Integer> guildMentions = new ArrayList<>();
    private final ArrayList<Integer> dmChannelMentions = new ArrayList<>();

    public void onCreate(Bundle savedInstanceState) {
        final Context context = this;

        Settings.load(this);
        Theme.load(this);

        super.onCreate(savedInstanceState);
        this.requestWindowFeature(Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_main);

        final Account acc = Accounts.getActive();

        if (acc == null) {
            Log.i(TAG, "No active account, going to account list");
            goToLoginScreen();
            return;
        }

        Log.d(TAG, "Active account: user " + acc.userId + ", gateway active=" +
            acc.gatewayActive());

        if (!acc.gatewayActive()) {
            acc.startGateway();
        }

        try {
            setTitle(acc.getDisplayTitle());
        }
        catch (DiscordException e) {
            Log.e(TAG, "Failed to get account display title", e);
        }

        TabHost tabHost = getTabHost();
        tabHost.setup();

        TabHost.TabSpec guildsTab = tabHost.newTabSpec("guildsTab");
        guildsTab.setIndicator(getResources().getString(R.string.guilds));
        guildsTab.setContent(R.id.guildsTab);
        tabHost.addTab(guildsTab);

        TabHost.TabSpec dmsTab = tabHost.newTabSpec("dmsTab");
        dmsTab.setIndicator(getResources().getString(R.string.dms));
        dmsTab.setContent(R.id.dmsTab);
        tabHost.addTab(dmsTab);

        TabHost.TabSpec inboxTab = tabHost.newTabSpec("inboxTab");
        inboxTab.setIndicator(getResources().getString(R.string.inbox));
        inboxTab.setContent(R.id.inboxTab);
        tabHost.addTab(inboxTab);

        tabHost.setOnTabChangedListener(new TabHost.OnTabChangeListener() {
            @Override
            public void onTabChanged(String tabId) {
                if ("dmsTab".equals(tabId) && !dmChannelsLoaded) {
                    loadDmChannels(context, acc);
                }
                else if ("inboxTab".equals(tabId) && !inboxLoaded) {
                    loadInbox(context, acc);
                }
            }
        });

        guildList = (ListView) findViewById(R.id.guildList);
        dmChannelList = (ListView) findViewById(R.id.dmList);
        inboxList = (ListView) findViewById(R.id.inboxList);

        guildList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Guild guild = guilds.elementAt(position);

                Intent intent = new Intent(context, ChannelListActivity.class);
                intent.putExtra("guildId", guild.id);
                intent.putExtra("guildName", guild.name);
                startActivity(intent);
            }
        });

        dmChannelList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                DMChannel dm = dmChannels.elementAt(position);

                Account acc = Accounts.getActive();
                if (acc != null) {
                    acc.unreadManager.markRead(dm);
                    Settings.save(context);
                }

                if (position < dmChannelUnread.size()) {
                    dmChannelUnread.set(position, false);
                }
                if (position < dmChannelMentions.size()) {
                    dmChannelMentions.set(position, 0);
                }
                ((IconArrayAdapter) dmChannelList.getAdapter()).notifyDataSetChanged();

                Intent intent = new Intent(context, ChatActivity.class);
                intent.putExtra("channelId", dm.id);
                intent.putExtra("channelName", dm.getNameForTitle());
                startActivity(intent);
            }
        });

        inboxList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Message message = inbox.elementAt(position);
                Channel channel = acc.channelCache.getChannelByID(0, message.channelId);

                // Channel cannot be found if its server is not cached.
                // The gateway ready event would populate the cache with all servers,
                // but the servers would have to be manually loaded if gateway is disabled.
                if (channel == null) {
                    Toast.makeText(MainActivity.this,
                        "This server is not cached", Toast.LENGTH_SHORT).show();

                    return;
                }

                Account acc = Accounts.getActive();
                if (acc != null) {
                    acc.unreadManager.markRead(channel.id, message.id);
                    Settings.save(context);
                }

                Intent intent = new Intent(context, ChatActivity.class);
                intent.putExtra("guildId", acc.channelCache.getGuildIDByChannel(channel));
                intent.putExtra("channelId", channel.id);
                intent.putExtra("channelName", channel.getNameForTitle());
                intent.putExtra("messageId", message.id);
                startActivity(intent);
            }
        });

        loadGuilds(context, acc);
        openNotificationChannel(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openNotificationChannel(intent);
    }

    private void openNotificationChannel(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("fromNotification", false)) {
            return;
        }

        Log.d(TAG, "Opening channel from notification");

        // Avoid opening the channel again if this activity is recreated
        intent.removeExtra("fromNotification");

        long channelId = intent.getLongExtra("channelId", 0);
        if (channelId == 0) return;

        Account acc = Accounts.getActive();
        if (acc == null) return;

        long guildId = intent.getLongExtra("guildId", 0);
        long messageId = intent.getLongExtra("messageId", 0);
        String channelName = intent.getStringExtra("channelName");

        if (messageId != 0) {
            acc.unreadManager.markRead(channelId, messageId);
        }
        Notifications.clear(channelId);

        Intent chatIntent = new Intent(this, ChatActivity.class);
        chatIntent.putExtra("guildId", guildId);
        chatIntent.putExtra("channelId", channelId);
        chatIntent.putExtra("channelName", channelName);
        if (messageId != 0) chatIntent.putExtra("messageId", messageId);
        startActivity(chatIntent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        GatewayThread.addListener(this);

        if (Theme.checkAppearanceChanged(this)) return;

        // Settings may have changed while the settings screen was open.
        refreshUnreadIndicators();
        if (guildList != null) guildList.invalidateViews();
        if (dmChannelList != null) dmChannelList.invalidateViews();
        if (inboxList != null) inboxList.invalidateViews();
    }

    @Override
    protected void onPause() {
        GatewayThread.removeListener(this);
        super.onPause();
    }

    private void refreshUnreadIndicators() {
        Account acc = Accounts.getActive();
        if (acc == null) return;

        if (guildList != null && guildList.getAdapter() != null &&
            guildUnread.size() == guilds.size() && guildMentions.size() == guilds.size()) {
            for (int i = 0; i < guilds.size(); i++) {
                Guild guild = guilds.elementAt(i);
                guildUnread.set(i, acc.unreadManager.hasUnreads(guild));
                guildMentions.set(i, acc.unreadManager.getMentionCount(guild));
            }
            ((IconArrayAdapter) guildList.getAdapter()).notifyDataSetChanged();
        }

        if (dmChannelList != null && dmChannelList.getAdapter() != null &&
            dmChannelUnread.size() == dmChannels.size() &&
            dmChannelMentions.size() == dmChannels.size()) {
            for (int i = 0; i < dmChannels.size(); i++) {
                DMChannel dm = dmChannels.elementAt(i);
                dmChannelUnread.set(i, acc.unreadManager.hasUnreads(dm));
                dmChannelMentions.set(i, acc.unreadManager.getMentionCount(dm.id));
            }
            ((IconArrayAdapter) dmChannelList.getAdapter()).notifyDataSetChanged();
        }
    }

    private void loadGuilds(final Context context, final Account acc) {
        Log.d(TAG, "Loading guilds (cached=" + acc.guildsAvailable() + ")");

        if (acc.guildsAvailable()) {
            try {
                guildsCallback(context, acc.getGuilds(false));
            }
            catch (DiscordException e) {
                Log.e(TAG, "Failed to load cached guilds", e);
                e.show(context);
            }
        }
        else {
            showProgress(true);

            new Thread() {
                @Override
                public void run() {
                    fetchGuilds(context, acc, false);
                }
            }.start();
        }
    }

    private void loadDmChannels(final Context context, final Account acc) {
        Log.d(TAG, "Loading DM channels (cached=" + acc.dmChannelsAvailable() + ")");

        if (acc.dmChannelsAvailable()) {
            try {
                dmChannelsCallback(context, acc.getDmChannels(false));
            }
            catch (DiscordException e) {
                Log.e(TAG, "Failed to load cached DM channels", e);
                e.show(context);
            }
        }
        else {
            showProgress(true);

            new Thread() {
                @Override
                public void run() {
                    fetchDmChannels(context, acc, false);
                }
            }.start();
        }
    }

    private void loadInbox(final Context context, final Account acc) {
        Log.d(TAG, "Loading inbox (cached=" + acc.inboxAvailable() + ")");

        if (acc.inboxAvailable()) {
            try {
                inboxCallback(context, acc.getInbox(false));
            }
            catch (DiscordException e) {
                Log.e(TAG, "Failed to load cached inbox", e);
                e.show(context);
            }
        }
        else {
            showProgress(true);

            new Thread() {
                @Override
                public void run() {
                    fetchInbox(context, acc, false);
                }
            }.start();
        }
    }

    private void fetchGuilds(final Context context, final Account acc, final boolean refresh) {
        Log.d(TAG, "Fetching guilds (refresh=" + refresh + ")");
        try {
            final Vector<Guild> guilds = acc.getGuilds(refresh);

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    guildsCallback(context, guilds);
                }
            });
        }
        catch (final DiscordException e) {
            Log.e(TAG, "Failed to fetch guilds", e);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showProgress(false);
                    e.show(context);
                }
            });
        }
    }

    private void fetchDmChannels(final Context context, final Account acc, final boolean refresh) {
        Log.d(TAG, "Fetching DM channels (refresh=" + refresh + ")");
        try {
            final Vector<DMChannel> dmChannels = acc.getDmChannels(refresh);

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    dmChannelsCallback(context, dmChannels);
                }
            });
        }
        catch (final DiscordException e) {
            Log.e(TAG, "Failed to fetch DM channels", e);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showProgress(false);
                    e.show(context);
                }
            });
        }
    }

    private void fetchInbox(final Context context, final Account acc, final boolean refresh) {
        Log.d(TAG, "Fetching inbox (refresh=" + refresh + ")");
        try {
            final Vector<Message> inbox = acc.getInbox(refresh);

            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    inboxCallback(context, inbox);
                }
            });
        }
        catch (final DiscordException e) {
            Log.e(TAG, "Failed to fetch inbox", e);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showProgress(false);
                    e.show(context);
                }
            });
        }
    }

    public void guildsCallback(Context c, Vector<Guild> guilds) {
        Log.d(TAG, "Guild list callback: " + guilds.size() + " guilds");
        this.guilds = guilds;
        Account acc = Accounts.getActive();

        ArrayList<String> guildItems = new ArrayList<>();
        ArrayList<String> guildIcons = new ArrayList<>();
        guildUnread.clear();
        guildMentions.clear();

        int guildIconSize = Settings.clientConfig.getGuildIconDownloadSize();

        for (int i = 0; i < guilds.size(); i++) {
            Guild g = guilds.elementAt(i);
            guildItems.add(g.name);
            guildIcons.add(g.getIconUrl(acc.getCdnUrl(), guildIconSize));
            guildUnread.add(acc.unreadManager.hasUnreads(g));
            guildMentions.add(acc.unreadManager.getMentionCount(g));
        }

        ArrayAdapter<String> adapter =
            new IconArrayAdapter(c, guildItems, guildIcons, guildUnread, guildMentions);

        guildList.setAdapter(adapter);

        showProgress(false);
        Settings.save(c);
    }

    public void dmChannelsCallback(Context c, Vector<DMChannel> dmChannels) {
        Log.d(TAG, "DM channel list callback: " + dmChannels.size() + " channels");
        this.dmChannels = dmChannels;
        Account acc = Accounts.getActive();

        ArrayList<String> dmChannelItems = new ArrayList<>();
        ArrayList<String> dmChannelIcons = new ArrayList<>();
        dmChannelUnread.clear();
        dmChannelMentions.clear();

        int dmIconSize = Settings.clientConfig.getDmIconDownloadSize();

        for (int i = 0; i < dmChannels.size(); i++) {
            DMChannel dm = dmChannels.elementAt(i);
            dmChannelItems.add(dm.getNameForList());
            dmChannelIcons.add(dm.getIconUrl(acc.getCdnUrl(), dmIconSize));
            dmChannelUnread.add(acc.unreadManager.hasUnreads(dm));
            dmChannelMentions.add(acc.unreadManager.getMentionCount(dm.id));
        }

        ArrayAdapter<String> adapter =
            new IconArrayAdapter(c, dmChannelItems, dmChannelIcons, dmChannelUnread,
                dmChannelMentions);

        dmChannelList.setAdapter(adapter);

        showProgress(false);
        Settings.save(c);
        dmChannelsLoaded = true;
    }

    public void inboxCallback(Context c, Vector<Message> inbox) {
        Log.d(TAG, "Inbox callback: " + inbox.size() + " messages");
        this.inbox = inbox;

        if (inbox.size() == 0) {
            TextView inboxEmptyText = (TextView) findViewById(R.id.inboxEmptyText);
            inboxEmptyText.setVisibility(View.VISIBLE);
        }
        else {
            for (int i = 0; i < inbox.size(); i++) {
                Message m = inbox.elementAt(i);
                m.showAuthor = true;
            }
            // i ain't gonna fetch the channel to know what guild its from brocacho 💔
            // (also i only coded messagelistadapter to work with a single guild so its basically
            // useless anyway)
            inboxList.setAdapter(
                new MessageListAdapter(c, inbox, Accounts.getActive(), 0, null, false));
        }

        showProgress(false);
        inboxLoaded = true;
    }

    private void goToLoginScreen() {
        Log.i(TAG, "Logging out / returning to account list");
        final Account acc = Accounts.getActive();
        if (acc != null) acc.gateway.stop = true;
        Notifications.clearAll();
        Intent intent = new Intent(this, AccountListActivity.class);
        startActivity(intent);
        finish();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.main, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case R.id.mainRefresh:
                refreshCurrentTab();
                return true;
            case R.id.mainCustomStatus:
                showCustomStatusDialog();
                return true;
            case R.id.mainSettings:
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            case R.id.mainLogout:
                goToLoginScreen();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    /**
     * Show a dialog for setting the current account's custom status.
     */
    private void showCustomStatusDialog() {
        final Account acc = Accounts.getActive();
        if (acc == null) {
            goToLoginScreen();
            return;
        }

        final Context context = this;

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(R.string.action_custom_status);

        final EditText input = new EditText(this);
        input.setHint(R.string.custom_status_hint);
        input.setMaxLines(1);
        builder.setView(input);

        builder.setPositiveButton(R.string.custom_status_set,
            new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    setCustomStatus(context, acc, input.getText().toString().trim());
                }
            });

        builder.setNeutralButton(R.string.custom_status_clear,
            new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    setCustomStatus(context, acc, null);
                }
            });

        builder.setNegativeButton(R.string.action_close, null);

        builder.show();
    }

    /**
     * Set or clear the current account's custom status.
     */
    private void setCustomStatus(final Context context, final Account acc,
        final String text) {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    acc.setCustomStatus(text);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(context, R.string.custom_status_set_ok,
                                Toast.LENGTH_SHORT).show();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to set custom status", e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(context,
                                getString(R.string.custom_status_set_failed) + ": " + e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    private void refreshCurrentTab() {
        final Account acc = Accounts.getActive();
        if (acc == null) {
            goToLoginScreen();
            return;
        }
        final Context context = this;
        Log.d(TAG, "Refreshing tab " + getTabHost().getCurrentTab());
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                switch (getTabHost().getCurrentTab()) {
                    case TAB_GUILDS:
                        fetchGuilds(context, acc, true);
                        break;
                    case TAB_DMS:
                        fetchDmChannels(context, acc, true);
                        break;
                    case TAB_INBOX:
                        fetchInbox(context, acc, true);
                        break;
                }
            }
        }.start();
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

    public void onMessageAck(JSONObject data) {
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

    public void onChannelUnread(JSONObject data) {
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onPassiveUpdateV1(JSONObject data) {
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onPassiveUpdateV2(JSONObject data) {
        runOnUiThread(new Runnable() {
            public void run() {
                refreshUnreadIndicators();
            }
        });
    }

    public void onReactionAdd(JSONObject data) {
    }

    public void onReactionRemove(JSONObject data) {
    }

    public void onReactionRemoveAll(JSONObject data) {
    }
}
