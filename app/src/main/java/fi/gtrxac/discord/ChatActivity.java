package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.text.ClipboardManager;
import android.text.Editable;
import android.text.Html;
import android.text.TextWatcher;
import android.view.ContextMenu;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ToggleButton;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Vector;

import cc.nnproject.json.JSONArray;
import cc.nnproject.json.JSONObject;
import fi.gtrxac.discord.core.model.Attachment;
import fi.gtrxac.discord.core.model.Channel;
import fi.gtrxac.discord.core.model.Guild;
import fi.gtrxac.discord.core.model.GuildMember;
import fi.gtrxac.discord.core.model.Message;
import fi.gtrxac.discord.core.model.Permissions;
import fi.gtrxac.discord.core.model.Reaction;
import fi.gtrxac.discord.core.model.User;
import fi.gtrxac.discord.clay.ClayBridge;
import fi.gtrxac.discord.clay.ClayRootView;

import java.util.Hashtable;

/**
 * Message view for a channel or DM: reading (with pagination), clustering,
 * and sending.
 */
public class ChatActivity extends Activity
    implements GatewayListener, ClayBridge.UiEventListener {
    private static final String TAG = "Chat";

    private static final int REQUEST_PICK_FILE = 1;

    /** Discord's maximum upload size (25 MiB). */
    private static final int MAX_UPLOAD_SIZE = 25 * 1024 * 1024;

    private final Vector typingUsers = new Vector();
    private final Handler typingHandler = new Handler();
    private Account account;
    private long guildId;
    private long channelId;
    private String channelName;
    private Vector messages;
    private Vector guildRoles;
    private MessageListAdapter adapter;
    private ListView messageList;
    private View replyPanel;
    private TextView replyTo;
    private ToggleButton pingToggle;
    private ImageButton cancelReply;
    private EditText composer;
    private Button sendButton;
    private TextView typingIndicator;
    private boolean initialLoadDone;
    private boolean loadingOlder;
    private boolean loadingNewer;
    private boolean noMoreOlder;
    private boolean haveNewest = true;
    private boolean sending;
    private boolean atBottom = true;
    private boolean clayUi;
    private ClayRootView clayView;
    private final Hashtable clayAuthorIds = new Hashtable();
    private final Vector clayAuthorNames = new Vector();
    private final Vector clayAuthorUrls = new Vector();
    private final Vector clayAvatarDone = new Vector();
    private long lastTypingSent;
    private long myPermissions = -1;

    private Message activeReply;
    private Message activeEdit;

    public void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        clayUi = Settings.clayUi && Build.VERSION.SDK_INT >= 9;
        super.onCreate(savedInstanceState);
        this.requestWindowFeature(clayUi ? Window.FEATURE_NO_TITLE
            : Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_chat);

        if (clayUi && Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF1E1F22);
        }

        account = Accounts.getActive();

        if (account == null) {
            Log.w(TAG, "No active account, finishing");
            finish();
            return;
        }

        account.guildMemberCache.activeRequest = false;

        messages = new Vector();
        messageList = (ListView) findViewById(R.id.messageList);

        replyPanel = (View) findViewById(R.id.replyPanel);
        replyTo = (TextView) findViewById(R.id.replyTo);
        pingToggle = (ToggleButton) findViewById(R.id.pingToggle);
        cancelReply = (ImageButton) findViewById(R.id.cancelReply);

        composer = (EditText) findViewById(R.id.messageComposer);
        sendButton = (Button) findViewById(R.id.sendButton);
        typingIndicator = (TextView) findViewById(R.id.typingIndicator);

        // The native Clay UI replaces the ListView on supported devices when
        // enabled in settings; everything else (composer, sending, replies)
        // keeps working as regular Android views.
        if (clayUi) {
            setupClayUi();
            restyleComposer();
        }
        else {
            registerForContextMenu(messageList);
        }

        guildId = getIntent().getLongExtra("guildId", 0);
        channelId = getIntent().getLongExtra("channelId", 0);
        channelName = getIntent().getStringExtra("channelName");
        Log.d(TAG, "Opening channel " + channelId + " in guild " + guildId +
            (channelName != null ? " (" + channelName + ")" : ""));
        if (channelName != null) {
            setTitle(channelName);
            composer.setHint(getResources().getString(R.string.msg_composer_hint, channelName));
        }

        sendButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (activeEdit != null) {
                    editMessage();
                }
                else {
                    sendMessage();
                }
            }
        });

        composer.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            public void afterTextChanged(Editable s) {
                if (!canSend()) return;
                if (!Settings.sendTyping || s.length() == 0) return;

                long now = System.currentTimeMillis();
                if (now - lastTypingSent < 10000) return;

                lastTypingSent = now;
                new Thread() {
                    @Override
                    public void run() {
                        account.sendTyping(channelId);
                    }
                }.start();
            }
        });

        /*composer.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                sendMessage();
                return true;
            }
        });*/

        ImageButton attachButton = (ImageButton) findViewById(R.id.attachButton);
        attachButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!canSend() && activeEdit == null) {
                    Toast.makeText(ChatActivity.this, R.string.no_send_permission,
                        Toast.LENGTH_SHORT).show();
                    return;
                }
                if (guildId != 0 && myPermissions != -1 &&
                    !Permissions.has(myPermissions, Permissions.ATTACH_FILES)) {
                    Toast.makeText(ChatActivity.this, R.string.no_attach_permission,
                        Toast.LENGTH_SHORT).show();
                    return;
                }

                Intent intent = new Intent(ChatActivity.this, FilePickerActivity.class);
                startActivityForResult(intent, REQUEST_PICK_FILE);
            }
        });

        cancelReply.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (activeEdit != null) {
                    composer.setText("");
                }
                activeReply = null;
                activeEdit = null;
                replyPanel.setVisibility(View.GONE);
                updateComposerState();
            }
        });

        messageList.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int scrollState) {
            }

            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount,
                int totalItemCount) {
                atBottom =
                    totalItemCount == 0 || firstVisibleItem + visibleItemCount >= totalItemCount;

                if (!initialLoadDone || loadingOlder || loadingNewer || sending) return;

                // At the top -> fetch the previous page of history.
                if (firstVisibleItem == 0 && !noMoreOlder && messages.size() > 0) {
                    loadOlderMessages();
                }
                // At the bottom, but the newest messages are not loaded -> fetch the next page
                else if (atBottom && !haveNewest) {
                    loadNewerMessages();
                }
            }
        });

        long messageId = getIntent().getLongExtra("messageId", 0);
        if (messageId != 0) {
            loadAroundMessage(messageId, true);
        }
        else {
            loadInitialMessages();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (Theme.checkAppearanceChanged(this)) return;
        if (messages == null) return;

        GatewayThread.addListener(this);
        Notifications.setOpenChannel(channelId);
        Notifications.clear(channelId);
        account.unreadManager.clearMentions(channelId);

        // Settings may have changed while this activity was in the background.
        refreshMessages();
        if (clayUi) pushClaySnapshot();
        if (clayView != null) clayView.onResume();
    }

    @Override
    protected void onPause() {
        GatewayThread.removeListener(this);
        Notifications.clearOpenChannel(channelId);

        if (account != null) {
            account.unreadManager.save();
            Settings.save(this);
        }

        if (clayUi && ClayBridge.isEventListener(this)) {
            ClayBridge.setEventListener(null);
        }
        if (clayView != null) clayView.onPause();

        super.onPause();
    }

    @Override
    protected void onDestroy() {
        GatewayThread.removeListener(this);
        typingHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    public void onGatewayConnected() {
    }

    public void onGatewayDisconnected(final String reason) {
    }

    public void onGatewayReady(JSONObject data) {
        account.guildMemberCache.activeRequest = false;
    }

    public void onMessageCreate(JSONObject data) {
        Log.d(TAG, "Gateway MESSAGE_CREATE in channel " + data.getString("channel_id", "?") +
            " (message " + data.getString("id", "?") + ")");

        final Message message = new Message(data);
        GuildMember author = account.guildMemberCache.get(guildId, message.author, messages);
        final String name = author.nickname != null ? author.nickname : author.name;
        if (message.channelId != channelId) return;

        account.unreadManager.markRead(channelId, message.id);

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                // The REST response may already have added our own message.
                for (int i = 0; i < messages.size(); i++) {
                    if (((Message) messages.elementAt(i)).id == message.id) return;
                }

                boolean scrollToBottom = atBottom || messages.size() == 0;
                messages.addElement(message);
                refreshMessages();

                if (scrollToBottom) {
                    messageList.setSelection(messages.size() - 1);
                }

                removeTypingUser(name);
            }
        });
    }

    public void onMessageUpdate(JSONObject data) {
        if (Long.parseLong(data.getString("channel_id", null)) != channelId) return;
        final long messageId = Long.parseLong(data.getString("id"));
        Log.d(TAG, "Gateway MESSAGE_UPDATE for message " + messageId);

        final String newContent = data.getString("content", null);

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                for (int i = 0; i < messages.size(); i++) {
                    Message message = (Message) messages.elementAt(i);
                    if (message.id != messageId) continue;

                    message.isEdited = true;

                    if (newContent != null) {
                        message.content = newContent;
                    }

                    refreshMessages();
                    return;
                }
            }
        });
    }

    public void onMessageDelete(JSONObject data) {
        if (Long.parseLong(data.getString("channel_id", null)) != channelId) return;
        final long messageId = Long.parseLong(data.getString("id"));
        Log.d(TAG, "Gateway MESSAGE_DELETE for message " + messageId);

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                for (int i = 0; i < messages.size(); i++) {
                    if (((Message) messages.elementAt(i)).id != messageId) continue;

                    messages.removeElementAt(i);
                    refreshMessages();
                    return;
                }
            }
        });
    }

    public void onReactionAdd(final JSONObject data) {
        final Message message = findGatewayMessage(data);
        if (message == null) return;

        final Reaction reaction = new Reaction(data.getObject("emoji"));
        final long userId = Long.parseLong(data.getString("user_id", "0"));

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                applyReactionChange(message, reaction, true, userId);
            }
        });
    }

    public void onReactionRemove(final JSONObject data) {
        final Message message = findGatewayMessage(data);
        if (message == null) return;

        final Reaction reaction = new Reaction(data.getObject("emoji"));
        final long userId = Long.parseLong(data.getString("user_id", "0"));

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                applyReactionChange(message, reaction, false, userId);
            }
        });
    }

    public void onReactionRemoveAll(final JSONObject data) {
        final Message message = findGatewayMessage(data);
        if (message == null) return;

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                if (data.has("emoji")) {
                    // All reactions with one emoji were removed
                    if (message.reactions == null) return;

                    Reaction removed = new Reaction(data.getObject("emoji"));
                    for (int i = message.reactions.size() - 1; i >= 0; i--) {
                        if (sameEmoji((Reaction) message.reactions.elementAt(i), removed)) {
                            message.reactions.removeElementAt(i);
                        }
                    }
                    if (message.reactions.size() == 0) message.reactions = null;
                }
                else {
                    // All reactions of the message were removed
                    message.reactions = null;
                }

                refreshMessages();
            }
        });
    }

    /**
     * Find the message that a gateway event refers to, or null if the event is
     * for another channel or a message that is not loaded.
     */
    private Message findGatewayMessage(JSONObject data) {
        try {
            if (Long.parseLong(data.getString("channel_id", null)) != channelId) return null;
            long messageId = Long.parseLong(data.getString("message_id"));

            for (int i = 0; i < messages.size(); i++) {
                Message message = (Message) messages.elementAt(i);
                if (message.id == messageId) return message;
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to resolve message for gateway reaction event", e);
        }

        return null;
    }

    public void onMessageAck(JSONObject data) {
    }

    public void onTypingStart(JSONObject data) {
        if (Long.parseLong(data.getString("channel_id", null)) != channelId) return;

        String name = null;

        try {
            GuildMember member = new GuildMember(data.getObject("member"), guildRoles);
            if (member.id == account.getUserID()) return;
            name = member.nickname != null ? member.nickname : member.name;
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to read member data, ignoring", e);
        }

        if (name == null) name = channelName;
        if (name == null || name.length() == 0) return;

        final String typingName = name;
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                addTypingUser(typingName);
            }
        });
    }

    public void onGuildMembersChunk(JSONObject data) {
        account.guildMemberCache.activeRequest = false;

        if (guildId == 0 || guildRoles == null) return;

        final JSONArray members = data.getArray("members");

        final long gatewayGuildId = Long.parseLong(data.getString("guild_id"));
        if (gatewayGuildId != guildId) return;

        final JSONArray notFound = data.getArray("not_found", new JSONArray());
        Log.d(TAG, "Gateway GUILD_MEMBERS_CHUNK for guild " + gatewayGuildId + ": " +
            members.size() + " members, " + notFound.size() + " not found");

        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;

                for (int i = 0; i < notFound.size(); i++) {
                    long id = Long.parseLong(notFound.getString(i));
                    account.guildMemberCache.set(id + gatewayGuildId, null);
                }

                for (int i = 0; i < members.size(); i++) {
                    JSONObject member = members.getObject(i);
                    long id = Long.parseLong(member.getObject("user").getString("id"));
                    account.guildMemberCache.set(id + gatewayGuildId,
                        new GuildMember(member, guildRoles));
                }

                refreshMessages();
            }
        });
    }

    public void onPresenceUpdate(JSONObject data) {
    }

    public void onChannelUnread(JSONObject data) {
    }

    public void onPassiveUpdateV1(JSONObject data) {
    }

    public void onPassiveUpdateV2(JSONObject data) {
    }

    private void addTypingUser(final String name) {
        if (name == null || name.length() == 0) return;

        if (!typingUsers.contains(name)) {
            typingUsers.addElement(name);
        }
        updateTypingIndicator();

        typingHandler.postDelayed(new Runnable() {
            public void run() {
                typingUsers.removeElement(name);
                updateTypingIndicator();
            }
        }, 10000);
    }

    private void removeTypingUser(String name) {
        if (typingUsers.removeElement(name)) {
            updateTypingIndicator();
        }
    }

    private void updateTypingIndicator() {
        if (typingIndicator == null) return;

        if (typingUsers.size() == 0) {
            typingIndicator.setVisibility(View.GONE);
            return;
        }

        String text;
        if (typingUsers.size() == 1) {
            text = getString(R.string.typing_single, typingUsers.elementAt(0));
        }
        else if (typingUsers.size() == 2) {
            text =
                getString(R.string.typing_two, typingUsers.elementAt(0), typingUsers.elementAt(1));
        }
        else {
            text = getString(R.string.typing_multiple);
        }

        typingIndicator.setText(text);
        typingIndicator.setVisibility(View.VISIBLE);
    }

    public void onCreateContextMenu(ContextMenu menu, View v,
        ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.message, menu);

        AdapterView.AdapterContextMenuInfo info = (AdapterView.AdapterContextMenuInfo) menuInfo;
        Message message = (Message) messageList.getItemAtPosition(info.position);
        if (message.isForwarded) menu.findItem(R.id.messageEdit).setVisible(false);
        if (message.isStatus) {
            menu.findItem(R.id.messageAddReaction).setVisible(false);
        }
        else if (myPermissions != -1) {
            // Hide the reaction option when the user cannot add reactions here
            menu.findItem(R.id.messageAddReaction).setVisible(
                Permissions.has(myPermissions, Permissions.ADD_REACTIONS));
        }

        MenuItem pinItem = menu.findItem(R.id.messagePin);
        pinItem.setTitle(message.pinned ? R.string.action_unpin : R.string.action_pin);
        if (guildId != 0 && myPermissions != -1) {
            // In servers, only users with the manage messages permission can pin
            pinItem.setVisible(Permissions.has(myPermissions, Permissions.MANAGE_MESSAGES));
        }

        try {
            if (message.author.id != account.getUserID()) {
                menu.findItem(R.id.messageEdit).setVisible(false);
                menu.findItem(R.id.messageDelete).setVisible(myPermissions != -1 &&
                    Permissions.has(myPermissions, Permissions.MANAGE_MESSAGES));
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to adjust message context menu, ignoring", e);
        }
    }

    public boolean onContextItemSelected(MenuItem item) {
        AdapterView.AdapterContextMenuInfo info =
            (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        final Message message = (Message) messageList.getItemAtPosition(info.position);
        GuildMember author = account.guildMemberCache.get(guildId, message.author, messages);
        final String name = author.nickname != null ? author.nickname : author.name;

        switch (item.getItemId()) {
            case R.id.messageAddReaction:
                if (!Permissions.has(myPermissions, Permissions.ADD_REACTIONS)) {
                    Toast.makeText(ChatActivity.this, R.string.no_react_permission,
                        Toast.LENGTH_SHORT).show();
                    return true;
                }
                showReactionPicker(message);
                return true;
            case R.id.messagePin:
                togglePin(message);
                return true;
            case R.id.messageProfile:
                ProfileDialog.show(ChatActivity.this, account, guildId, guildRoles,
                    message.author);
                return true;
            case R.id.messageReply:
                if (!canSend()) {
                    Toast.makeText(ChatActivity.this, R.string.no_send_permission,
                        Toast.LENGTH_SHORT).show();
                    return true;
                }
                activeReply = message;
                activeEdit = null;
                replyPanel.setVisibility(View.VISIBLE);
                pingToggle.setVisibility(View.VISIBLE);
                replyTo.setText(Html.fromHtml(getResources().getString(R.string.reply_to, name)));
                return true;
            case R.id.messageEdit:
                activeReply = null;
                activeEdit = message;
                replyPanel.setVisibility(View.VISIBLE);
                pingToggle.setVisibility(View.GONE);
                replyTo.setText(R.string.editing_message);
                composer.setText(message.content);
                updateComposerState();
                return true;
            case R.id.messageCopy:
                ClipboardManager clipboard = (ClipboardManager) ChatActivity.this.getSystemService(
                    Context.CLIPBOARD_SERVICE);
                clipboard.setText(message.content);
                Toast.makeText(ChatActivity.this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
                return true;
            case R.id.messageDelete:
                new AlertDialog.Builder(this).setTitle(R.string.delete_message)
                    .setMessage(R.string.message_delete_warning)
                    .setPositiveButton(android.R.string.yes, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dialog, int which) {
                            showProgress(true);
                            new Thread() {
                                @Override
                                public void run() {
                                    try {
                                        account.deleteMessage(message);
                                        runOnUiThread(new Runnable() {
                                            public void run() {
                                                if (isFinishing()) return;
                                                showProgress(false);

                                                if (messages.contains(message)) {
                                                    messages.removeElement(message);
                                                    refreshMessages();
                                                }
                                            }
                                        });
                                    }
                                    catch (final DiscordException e) {
                                        Log.e(TAG, "Failed to delete message " + message.id, e);
                                        runOnUiThread(new Runnable() {
                                            public void run() {
                                                if (isFinishing()) return;
                                                showProgress(false);
                                                Toast.makeText(ChatActivity.this,
                                                    "Failed to delete message: " + e.message,
                                                    Toast.LENGTH_LONG).show();
                                            }
                                        });
                                    }
                                }
                            }.start();
                        }
                    }).setNegativeButton(android.R.string.no, null).show();
                return true;
            default:
                Toast.makeText(ChatActivity.this, "Unimplemented: " + item.getTitle(),
                    Toast.LENGTH_LONG).show();
                return false;
        }
    }

    private void loadInitialMessages() {
        Log.d(TAG, "Loading initial messages for channel " + channelId);
        composer.setEnabled(false);
        sendButton.setEnabled(false);
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector result =
                        account.getMessages(channelId, 0, 0, 0, Settings.messageLoadCount);

                    if (guildId != 0) {
                        guildRoles = account.getGuildRoles(guildId);
                        myPermissions = fetchMyPermissions();
                    }

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            messages.clear();
                            messages.addAll(result);
                            cluster();

                            createMessageAdapter();

                            if (messages.size() > 0) {
                                messageList.setSelection(messages.size() - 1);
                            }
                            initialLoadDone = true;
                            if (clayUi) pushClaySnapshot();

                            updateComposerState();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load initial messages for channel " + channelId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            showInitialLoadError(e);
                        }
                    });
                }
            }
        }.start();
    }

    private void showInitialLoadError(final DiscordException e) {
        new AlertDialog.Builder(this).setTitle(e.getTitle()).setMessage(e.getDisplayMessage())
            .setPositiveButton(R.string.action_retry, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    loadInitialMessages();
                }
            }).setNegativeButton(R.string.action_close, new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface dialog, int which) {
                    finish();
                }
            }).show();
    }

    private void loadOlderMessages() {
        Log.d(TAG, "Loading older messages before " + ((Message) messages.firstElement()).id);
        loadingOlder = true;
        showProgress(true);

        final Message first = (Message) messages.firstElement();
        final int firstVisible = messageList.getFirstVisiblePosition();
        final View firstChild = messageList.getChildAt(0);
        final int topOffset = firstChild != null ? firstChild.getTop() : 0;

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector older =
                        account.getMessages(channelId, first.id, 0, 0, Settings.messageLoadCount);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            loadingOlder = false;
                            if (isFinishing()) return;
                            showProgress(false);

                            if (older.size() > 0) {
                                // A response shorter than the limit means that
                                // the start of the channel history was reached
                                if (older.size() < Settings.messageLoadCount) noMoreOlder = true;

                                for (int i = older.size() - 1; i >= 0; i--) {
                                    messages.insertElementAt(older.elementAt(i), 0);
                                }
                                refreshMessages();

                                // Keep the previously visible rows in place
                                messageList.setSelectionFromTop(firstVisible + older.size() - 1,
                                    topOffset);
                            }
                            else {
                                // Start of channel history reached
                                noMoreOlder = true;
                            }
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load older messages for channel " + channelId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            loadingOlder = false;
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                    "Failed to load older messages: " + e.message,
                                    Toast.LENGTH_LONG)
                                .show();
                        }
                    });
                }
            }
        }.start();
    }

    public void jumpToMessage(long messageId) {
        if (messageId == 0) return;

        for (int i = 0; i < messages.size(); i++) {
            if (((Message) messages.elementAt(i)).id == messageId) {
                messageList.setSelection(i);
                return;
            }
        }

        loadAroundMessage(messageId, false);
    }

    private void loadAroundMessage(final long messageId, final boolean initial) {
        Log.d(TAG, "Loading messages around " + messageId + " (initial=" + initial + ")");
        if (initial) {
            composer.setEnabled(false);
            sendButton.setEnabled(false);
        }
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector result =
                        account.getMessages(channelId, 0, 0, messageId, Settings.messageLoadCount);

                    if (initial && guildId != 0 && guildRoles == null) {
                        try {
                            guildRoles = account.getGuildRoles(guildId);
                        }
                        catch (Exception e) {
                            // Role colors fall back to defaults if roles
                            // can't be fetched
                            Log.w(TAG, "Failed to get guild roles for guild " + guildId, e);
                        }

                        myPermissions = fetchMyPermissions();
                    }

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (initial) updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            messages.clear();
                            messages.addAll(result);
                            cluster();

                            createMessageAdapter();

                            int olderCount = 0;
                            int newerCount = 0;
                            for (int i = 0; i < result.size(); i++) {
                                long id = ((Message) result.elementAt(i)).id;
                                if (id < messageId) olderCount++;
                                if (id > messageId) newerCount++;
                            }
                            noMoreOlder = olderCount < Settings.messageLoadCount / 2;
                            haveNewest = newerCount < Settings.messageLoadCount / 2;

                            for (int i = 0; i < messages.size(); i++) {
                                if (((Message) messages.elementAt(i)).id == messageId) {
                                    messageList.setSelection(i);
                                    initialLoadDone = true;
                                    return;
                                }
                            }

                            // Anchor message was deleted (or can't be viewed):
                            // show the middle of the fetched page instead
                            messageList.setSelection(messages.size() / 2);
                            initialLoadDone = true;
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load messages around " + messageId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            if (initial) {
                                showInitialLoadError(e);
                            }
                            else {
                                Toast.makeText(ChatActivity.this,
                                        "Failed to load message: " + e.message, Toast.LENGTH_LONG)
                                    .show();
                            }
                        }
                    });
                }
            }
        }.start();
    }

    private void loadNewerMessages() {
        Log.d(TAG, "Loading newer messages after " + ((Message) messages.lastElement()).id);
        loadingNewer = true;
        showProgress(true);

        final Message last = (Message) messages.lastElement();

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector newer =
                        account.getMessages(channelId, 0, last.id, 0, Settings.messageLoadCount);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            loadingNewer = false;
                            if (isFinishing()) return;
                            showProgress(false);

                            if (newer.size() == 0) {
                                haveNewest = true;
                                return;
                            }
                            if (newer.size() < Settings.messageLoadCount) haveNewest = true;

                            // The gateway may already have added some of these
                            for (int i = 0; i < newer.size(); i++) {
                                Message message = (Message) newer.elementAt(i);
                                boolean exists = false;
                                for (int j = 0; j < messages.size(); j++) {
                                    if (((Message) messages.elementAt(j)).id == message.id) {
                                        exists = true;
                                        break;
                                    }
                                }
                                if (!exists) messages.addElement(message);
                            }
                            refreshMessages();
                            // The previously visible rows stay in place
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load newer messages for channel " + channelId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            loadingNewer = false;
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                    "Failed to load newer messages: " + e.message,
                                    Toast.LENGTH_LONG)
                                .show();
                        }
                    });
                }
            }
        }.start();
    }

    /**
     * Whether the current user can send messages in this channel.
     */
    private boolean canSend() {
        return myPermissions == -1 || Permissions.has(myPermissions, Permissions.SEND_MESSAGES);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_PICK_FILE || resultCode != RESULT_OK || data == null) return;

        Uri uri = data.getData();
        if (uri == null || !"file".equals(uri.getScheme())) return;

        final File file = new File(uri.getPath());
        if (!file.isFile()) return;

        if (file.length() > MAX_UPLOAD_SIZE) {
            Toast.makeText(this, R.string.attachment_too_large, Toast.LENGTH_LONG).show();
            return;
        }

        new AlertDialog.Builder(this)
            .setTitle(R.string.title_send_attachment)
            .setMessage(getString(R.string.attachment_confirm,
                file.getName(), Attachment.formatSize((int) file.length())))
            .setPositiveButton(R.string.action_send,
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        uploadAttachment(file);
                    }
                })
            .setNegativeButton(R.string.action_close, null)
            .show();
    }

    /**
     * Send the currently typed message with the given file attached to it.
     */
    private void uploadAttachment(final File file) {
        if (sending) return;

        final String text = composer.getText().toString().trim();

        sending = true;
        updateComposerState();
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                InputStream in = null;

                try {
                    // Read the file into memory (its size was checked before)
                    ByteArrayOutputStream fileData = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    in = new FileInputStream(file);

                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        fileData.write(buffer, 0, read);
                    }

                    final Message created = account.sendAttachment(channelId, text,
                        file.getName(), Attachment.guessContentType(file.getName()),
                        fileData.toByteArray());

                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            boolean exists = false;
                            for (int i = 0; i < messages.size(); i++) {
                                if (((Message) messages.elementAt(i)).id == created.id) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                messages.add(created);
                            }
                            refreshMessages();
                            messageList.setSelection(messages.size() - 1);
                            composer.setText("");
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to send attachment '" + file.getName() + "'", e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                getString(R.string.attachment_send_failed) + ": " + e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
                catch (Exception e) {
                    Log.e(TAG, "Failed to read file '" + file.getName() + "'", e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                getString(R.string.attachment_send_failed),
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
                finally {
                    if (in != null) {
                        try {
                            in.close();
                        }
                        catch (Exception ignored) {}
                    }
                }
            }
        }.start();
    }

    /**
     * Calculate the current user's permissions in this channel. Returns -1 if
     * permissions could not be determined.
     */
    private long fetchMyPermissions() {
        Channel channel = account.channelCache.getChannelByIDInGuild(guildId, channelId);
        if (channel.myPermissions != -1) return channel.myPermissions;

        try {
            Guild guild = account.getGuild(guildId);
            if (guild != null) {
                GuildMember member = account.getMyGuildMember(guild);
                channel.myPermissions = channel.computePermissions(guildId, member);
                return channel.myPermissions;
            }
        }
        catch (Exception e) {
            Log.w(TAG, "Failed to calculate permissions for channel " + channelId +
                " in guild " + guildId, e);
        }

        return -1;
    }

    /**
     * Enable or disable the message composer based on the user's permissions
     * and whether a message is currently being sent or edited.
     */
    private void updateComposerState() {
        boolean usable = (canSend() || activeEdit != null) && !sending;

        composer.setEnabled(usable);
        sendButton.setEnabled(usable);

        if (!canSend() && activeEdit == null) {
            composer.setHint(R.string.no_send_permission);
        }
    }

    private void sendMessage() {
        if (sending) return;
        if (!canSend()) return;

        final Context c = this;
        final String text = composer.getText().toString().trim();
        if (text.length() == 0) return;

        Log.d(TAG, "Sending message to channel " + channelId + " (" + text.length() +
            " chars, reply=" + (activeReply != null) + ")");

        sending = true;
        updateComposerState();
        replyPanel.setVisibility(View.GONE);
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Message created =
                        account.sendMessage(channelId, text, activeReply, pingToggle.isChecked());
                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            activeReply = null;
                            activeEdit = null;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            boolean exists = false;
                            for (int i = 0; i < messages.size(); i++) {
                                if (((Message) messages.elementAt(i)).id == created.id) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                messages.add(created);
                            }
                            refreshMessages();
                            messageList.setSelection(messages.size() - 1);
                            composer.setText("");
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to send message to channel " + channelId, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            e.show(c);
                        }
                    });
                }
            }
        }.start();
    }

    private void editMessage() {
        if (sending) return;

        final Context c = this;
        final String text = composer.getText().toString().trim();
        if (text.length() == 0) return;

        Log.d(TAG, "Editing message " + activeEdit.id + " (" + text.length() + " chars)");

        sending = true;
        updateComposerState();
        replyPanel.setVisibility(View.GONE);
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Message edited = account.editMessage(activeEdit, text);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            activeReply = null;
                            activeEdit = null;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            for (int i = 0; i < messages.size(); i++) {
                                Message message = (Message) messages.elementAt(i);
                                if (message.id == edited.id) {
                                    messages.setElementAt(edited, i);
                                    break;
                                }
                            }
                            refreshMessages();
                            messageList.setSelection(messages.size() - 1);
                            composer.setText("");
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to edit message " + activeEdit.id, e);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            sending = false;
                            updateComposerState();
                            if (isFinishing()) return;
                            showProgress(false);

                            e.show(c);
                        }
                    });
                }
            }
        }.start();
    }

    /**
     * Group consecutive messages from the same author into clusters, so that
     * the author row and avatar are only shown for the first message.
     */
    private void cluster() {
        long clusterStart = 0;
        Message above = null;

        for (int i = 0; i < messages.size(); i++) {
            Message m = (Message) messages.elementAt(i);

            if (above == null || m.shouldShowAuthor(above, clusterStart)) {
                m.showAuthor = true;
                clusterStart = m.id;
            }
            else {
                m.showAuthor = false;
            }
            above = m;
        }
    }

    /**
     * Create the message list adapter and attach its event listeners.
     */
    private void createMessageAdapter() {
        adapter = new MessageListAdapter(ChatActivity.this, messages, account,
            guildId, guildRoles, new MessageListAdapter.OnReplyClickListener() {
            public void onReplyClick(Message reply) {
                jumpToMessage(reply.id);
            }
        });
        adapter.setOnReactionClickListener(new MessageListAdapter.OnReactionClickListener() {
            public void onReactionClick(Message message, Reaction reaction) {
                if (reaction.me) {
                    removeReaction(message, reaction);
                }
                else {
                    addReaction(message, reaction);
                }
            }

            public void onReactionLongClick(Message message, Reaction reaction) {
                showReactionUsers(message, reaction);
            }
        });
        messageList.setAdapter(adapter);
    }

    /**
     * Replace the ListView with the native Clay-rendered message list. The
     * composer, reply panel and typing indicator remain regular views.
     */
    private void setupClayUi() {
        messageList.setVisibility(View.GONE);

        clayView = new ClayRootView(this);
        ViewGroup listParent = (ViewGroup) messageList.getParent();
        listParent.addView(clayView, listParent.indexOfChild(messageList),
            new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        ClayBridge.setEventListener(this);
        ClayBridge.nativeSetChannelName(channelName != null ? channelName : "");
    }

    /**
     * Restyle the composer area to match the dark Clay theme: rounded dark
     * input field, blurple send button. Purely cosmetic; done in code so the
     * classic theme stays untouched for the Java UI.
     */
    private void restyleComposer() {
        int dp = (int) (getResources().getDisplayMetrics().density + 0.5f);

        android.graphics.drawable.GradientDrawable inputBg =
            new android.graphics.drawable.GradientDrawable();
        inputBg.setColor(0xFF3A3C42);
        inputBg.setCornerRadius(18 * dp);
        composer.setBackgroundDrawable(inputBg);
        composer.setTextColor(0xFFDBDEE1);
        composer.setHintTextColor(0xFF949BA4);
        composer.setPadding(12 * dp, 8 * dp, 12 * dp, 8 * dp);

        replyPanel.setBackgroundColor(0xFF1E1F22);
        typingIndicator.setTextColor(0xFF949BA4);
        sendButton.setTextColor(0xFF5865F2);
        sendButton.setBackgroundColor(0x00000000);
        pingToggle.setTextColor(0xFF949BA4);
        cancelReply.setColorFilter(0xFF949BA4);
    }

    /**
     * Send the current message list to the native Clay UI. If the list is
     * longer than the native snapshot capacity, only the newest messages are
     * sent; the Clay event indices are translated back with getClayMessage().
     */
    private void pushClaySnapshot() {
        if (!clayUi || messages == null) return;

        int count = Math.min(messages.size(), ClayBridge.MAX_MESSAGES);
        int first = messages.size() - count;

        String[] authorNames = new String[count];
        String[] times = new String[count];
        String[] contents = new String[count];
        String[] reactions = new String[count];
        int[] mentions = new int[count];
        int[] firstInCluster = new int[count];
        int[] authorIndexes = new int[count];

        long myUserId = getMyUserId();

        for (int i = 0; i < count; i++) {
            Message message = (Message) messages.elementAt(first + i);
            times[i] = message.getTimestamp(Settings.use12hTime);
            contents[i] = message.content != null ? message.content : "";
            firstInCluster[i] = message.showAuthor ? 1 : 0;
            authorIndexes[i] = registerClayAuthor(message.author);

            if ((message.mentions != null &&
                    message.mentions.containsKey(Long.toString(myUserId))) ||
                message.mentionEveryone) {
                mentions[i] = 1;
            }

            if (message.reactions != null) {
                StringBuilder chips = new StringBuilder();
                for (int r = 0; r < message.reactions.size(); r++) {
                    Reaction reaction = (Reaction) message.reactions.elementAt(r);
                    if (r > 0) chips.append('|');
                    chips.append(reaction.getFallbackName());
                    chips.append(':');
                    chips.append(reaction.count);
                    chips.append(':');
                    chips.append(reaction.me ? 1 : 0);
                }
                reactions[i] = chips.toString();
            }
            else {
                reactions[i] = "";
            }
        }

        String[] registryNames = new String[clayAuthorNames.size()];
        clayAuthorNames.copyInto(registryNames);

        ClayBridge.nativeSetAuthors(registryNames.length, registryNames);
        ClayBridge.nativeSetMessages(count, registryNames, times, contents,
            reactions, mentions, firstInCluster, authorIndexes);
    }

    /**
     * Map a message author to a stable author registry index for the Clay
     * UI, and start an avatar download for a newly seen author.
     */
    private int registerClayAuthor(User author) {
        String name = author != null && author.name != null ? author.name : "?";

        Integer existing = (Integer) clayAuthorIds.get(name);
        if (existing != null) return existing.intValue();

        int id = clayAuthorNames.size();
        if (id >= 64) {
            // Registry full: reuse the last slot
            return 63;
        }

        clayAuthorIds.put(name, new Integer(id));
        clayAuthorNames.addElement(name);
        clayAuthorUrls.addElement(author != null
            ? author.getAvatarUrl(account.getCdnUrl(), 128) : null);

        String[] names = new String[clayAuthorNames.size()];
        clayAuthorNames.copyInto(names);
        ClayBridge.nativeSetAuthors(names.length, names);

        downloadClayAvatar(id);
        return id;
    }

    /**
     * Download an author's avatar and hand the encoded bytes to the native
     * image registry. Runs on a worker thread; failures are silently
     * ignored (the UI falls back to a colored initial).
     */
    private void downloadClayAvatar(final int id) {
        final String url = (String) clayAuthorUrls.elementAt(id);
        if (url == null || clayAvatarDone.contains(new Integer(id))) return;
        clayAvatarDone.addElement(new Integer(id));

        new Thread() {
            @Override
            public void run() {
                try {
                    fi.gtrxac.bluewap.http.HTTP request =
                        fi.gtrxac.bluewap.http.HTTP.createRequest(url);
                    final byte[] bytes = request.getResponseBytes();

                    if (bytes != null && bytes.length > 0) {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                ClayBridge.nativeSetImageBytes(id, bytes);
                            }
                        });
                    }
                }
                catch (Exception e) {
                    Log.w(TAG, "Avatar download failed for author slot " + id, e);
                }
            }
        }.start();
    }

    /**
     * Translate a Clay UI message index back into the full message list.
     */
    private Message getClayMessage(int index) {
        int count = Math.min(messages.size(), ClayBridge.MAX_MESSAGES);
        int realIndex = messages.size() - count + index;
        if (index < 0 || realIndex < 0 || realIndex >= messages.size()) return null;
        return (Message) messages.elementAt(realIndex);
    }

    /**
     * Recompute message clusters, refresh the list UI, and push a snapshot
     * to the native Clay UI when it is in use.
     */
    private void refreshMessages() {
        cluster();
        if (adapter != null) adapter.notifyDataSetChanged();
        if (clayUi) pushClaySnapshot();
    }

    /**
     * Handle an interaction from the native Clay UI.
     */
    public void onUiEvent(final int type, final int a, final int b, final String value) {
        // ClayBridge always dispatches events on the UI thread
        switch (type) {
            case ClayBridge.EVENT_BACK:
                finish();
                break;
            case ClayBridge.EVENT_OPEN_PROFILE: {
                Message message = getClayMessage(a);
                if (message != null && message.author != null) {
                    ProfileDialog.show(this, account, guildId, guildRoles, message.author);
                }
                break;
            }
            case ClayBridge.EVENT_TOGGLE_REACTION: {
                Message message = getClayMessage(a);
                if (message != null && message.reactions != null &&
                    b >= 0 && b < message.reactions.size()) {
                    Reaction reaction = (Reaction) message.reactions.elementAt(b);
                    if (reaction.me) {
                        removeReaction(message, reaction);
                    }
                    else {
                        addReaction(message, reaction);
                    }
                }
                break;
            }
            case ClayBridge.EVENT_LOAD_OLDER:
                if (initialLoadDone && !loadingOlder && !noMoreOlder &&
                    messages.size() > 0) {
                    loadOlderMessages();
                }
                break;
        }
    }

    /**
     * Whether two reactions refer to the same emoji. For standard emoji, the
     * emoji character is the name; custom emoji also have an ID.
     */
    private static boolean sameEmoji(Reaction a, Reaction b) {
        if (a.id == null || b.id == null) {
            return a.id == b.id && a.name.equals(b.name);
        }
        return a.id.equals(b.id);
    }

    private long getMyUserId() {
        try {
            return account.getUserID();
        }
        catch (Exception e) {
            return 0;
        }
    }

    private void addReaction(final Message message, final Reaction reaction) {
        new Thread() {
            @Override
            public void run() {
                try {
                    account.addReaction(message, reaction);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            applyReactionChange(message, reaction, true, getMyUserId());
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to add reaction", e);
                    showReactionError(e);
                }
            }
        }.start();
    }

    private void removeReaction(final Message message, final Reaction reaction) {
        new Thread() {
            @Override
            public void run() {
                try {
                    account.removeReaction(message, reaction);
                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            applyReactionChange(message, reaction, false, getMyUserId());
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to remove reaction", e);
                    showReactionError(e);
                }
            }
        }.start();
    }

    private void showReactionError(final DiscordException e) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                Toast.makeText(ChatActivity.this,
                    "Failed to update reaction: " + e.message, Toast.LENGTH_LONG).show();
            }
        });
    }

    /**
     * Update a message's reactions after a reaction was added or removed.
     */
    private void applyReactionChange(Message message, Reaction reaction, boolean added,
        long userId) {
        if (message.reactions == null) {
            message.reactions = new Vector();
        }

        int index = -1;
        for (int i = 0; i < message.reactions.size(); i++) {
            if (sameEmoji((Reaction) message.reactions.elementAt(i), reaction)) {
                index = i;
                break;
            }
        }

        if (added) {
            if (index == -1) {
                Reaction newReaction = new Reaction(reaction.name);
                newReaction.id = reaction.id;
                newReaction.animated = reaction.animated;
                newReaction.count = 1;
                newReaction.me = (userId == getMyUserId());
                message.reactions.addElement(newReaction);
            }
            else {
                Reaction existing = (Reaction) message.reactions.elementAt(index);
                existing.count++;
                if (userId == getMyUserId()) existing.me = true;
            }
        }
        else {
            if (index == -1) return;

            Reaction existing = (Reaction) message.reactions.elementAt(index);
            if (userId == getMyUserId()) existing.me = false;
            existing.count--;

            if (existing.count <= 0) {
                message.reactions.removeElementAt(index);
                if (message.reactions.size() == 0) message.reactions = null;
            }
        }

        refreshMessages();
    }

    /**
     * Show a dialog listing the users who reacted with a specific emoji.
     */
    private void showReactionUsers(final Message message, final Reaction reaction) {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector users = account.getReactionUsers(message, reaction);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            StringBuffer names = new StringBuffer();
                            for (int i = 0; i < users.size(); i++) {
                                if (i > 0) names.append(", ");
                                names.append(((User) users.elementAt(i)).name);
                            }

                            new AlertDialog.Builder(ChatActivity.this)
                                .setTitle(reaction.getFallbackName() + " (" + users.size() + ")")
                                .setMessage(names.length() > 0
                                    ? names.toString()
                                    : getString(R.string.no_reactions))
                                .setPositiveButton(R.string.action_close, null)
                                .show();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load reaction users", e);
                    showReactionError(e);
                }
            }
        }.start();
    }

    /**
     * Show a dialog for picking an emoji to react with.
     */
    private void showReactionPicker(final Message message) {
        GridView grid = new GridView(this);
        grid.setNumColumns(8);
        grid.setAdapter(new BaseAdapter() {
            public int getCount() {
                return EmojiUtil.PICKER_EMOJI.length;
            }

            public Object getItem(int position) {
                return EmojiUtil.PICKER_EMOJI[position];
            }

            public long getItemId(int position) {
                return position;
            }

            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) convertView;

                if (view == null) {
                    view = new TextView(ChatActivity.this);
                    view.setLayoutParams(new ViewGroup.LayoutParams(dp(44), dp(44)));
                    view.setGravity(Gravity.CENTER);
                }

                String emoji = EmojiUtil.PICKER_EMOJI[position];
                android.text.SpannableStringBuilder sb =
                    new android.text.SpannableStringBuilder(emoji);
                Object span = MarkdownRenderer.createUnicodeEmojiSpan(
                    ChatActivity.this, view, emoji);
                if (span != null) {
                    sb.setSpan(span, 0, emoji.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                view.setText(sb);

                return view;
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.title_add_reaction)
            .setView(grid)
            .setNegativeButton(R.string.action_close, null)
            .show();

        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                dialog.dismiss();
                addReaction(message, new Reaction(EmojiUtil.PICKER_EMOJI[position]));
            }
        });
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    /**
     * Pin or unpin a message, depending on whether it is already pinned.
     */
    private void togglePin(final Message message) {
        final boolean pinning = !message.pinned;

        new Thread() {
            @Override
            public void run() {
                try {
                    if (pinning) {
                        account.pinMessage(message);
                    }
                    else {
                        account.unpinMessage(message);
                    }

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            refreshMessages();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to " + (pinning ? "pin" : "unpin") +
                        " message " + message.id, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            Toast.makeText(ChatActivity.this,
                                getString(pinning ? R.string.pin_failed_pin
                                    : R.string.pin_failed_unpin) + ": " + e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.chat, menu);

        // Guild channel members are shown from the channel list instead
        menu.findItem(R.id.chatMembers).setVisible(guildId == 0);

        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case R.id.chatPinned:
                showPinnedMessages();
                return true;
            case R.id.chatMembers:
                showChannelMembers();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    /**
     * Show the members of a DM (the recipient's profile) or a group DM
     * (a list of recipients).
     */
    private void showChannelMembers() {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector users = account.getChannelRecipients(channelId);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            if (users.size() == 0) {
                                Toast.makeText(ChatActivity.this, R.string.no_members,
                                    Toast.LENGTH_SHORT).show();
                                return;
                            }

                            if (users.size() == 1) {
                                // Regular DM: show the recipient's profile
                                ProfileDialog.show(ChatActivity.this, account, 0, null,
                                    (User) users.elementAt(0));
                                return;
                            }

                            final String[] names = new String[users.size()];
                            for (int i = 0; i < users.size(); i++) {
                                names[i] = ((User) users.elementAt(i)).name;
                            }

                            new AlertDialog.Builder(ChatActivity.this)
                                .setTitle(R.string.members)
                                .setItems(names, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dialog, int which) {
                                        ProfileDialog.show(ChatActivity.this, account, 0,
                                            null, (User) users.elementAt(which));
                                    }
                                })
                                .setNegativeButton(R.string.action_close, null)
                                .show();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load channel recipients for channel " + channelId, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                "Failed to load members: " + e.message, Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    /**
     * Show a dialog listing the channel's pinned messages. Selecting a
     * message jumps to it in the chat.
     */
    private void showPinnedMessages() {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Vector pins = account.getPinnedMessages(channelId);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            if (pins.size() == 0) {
                                Toast.makeText(ChatActivity.this, R.string.no_pinned,
                                    Toast.LENGTH_SHORT).show();
                                return;
                            }

                            final String[] previews = new String[pins.size()];
                            for (int i = 0; i < pins.size(); i++) {
                                Message message = (Message) pins.elementAt(i);

                                String author = message.author.name;
                                String content = message.content;
                                if (content.length() == 0 &&
                                    (message.attachments != null || message.embeds != null)) {
                                    content = getString(R.string.no_content);
                                }

                                previews[i] = author + ": " + content;
                            }

                            new AlertDialog.Builder(ChatActivity.this)
                                .setTitle(R.string.title_pinned)
                                .setItems(previews, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dialog, int which) {
                                        Message message = (Message) pins.elementAt(which);

                                        // Open the pinned message in its own
                                        // chat window, centered on that message
                                        Intent intent =
                                            new Intent(ChatActivity.this, ChatActivity.class);
                                        intent.putExtra("guildId", guildId);
                                        intent.putExtra("channelId", channelId);
                                        intent.putExtra("channelName", channelName);
                                        intent.putExtra("messageId", message.id);
                                        startActivity(intent);
                                    }
                                })
                                .setNegativeButton(R.string.action_close, null)
                                .show();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load pinned messages for channel " + channelId, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ChatActivity.this,
                                "Failed to load pinned messages: " + e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    private void showProgress(final boolean show) {
        this.setProgressBarVisibility(show);
        this.setProgressBarIndeterminate(show);
    }
}
