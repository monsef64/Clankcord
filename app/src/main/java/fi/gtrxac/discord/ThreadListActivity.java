package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Vector;

import fi.gtrxac.discord.core.model.Channel;

/**
 * Shows the threads of a channel (or the active posts of a forum/media
 * channel) and lets the user open, create, and archive-browse them.
 */
public class ThreadListActivity extends Activity {
    private static final String TAG = "ThreadList";

    private Account account;
    private long guildId;
    private long channelId;
    private boolean isForum;
    private String channelName;

    private Vector<Channel> threads;
    private boolean hasMore;
    private String lastArchiveTimestamp;
    private boolean loadingMore;

    private ListView threadList;
    private ThreadListAdapter adapter;

    public void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        super.onCreate(savedInstanceState);
        this.requestWindowFeature(Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_thread_list);

        account = Accounts.getActive();

        if (account == null) {
            Log.w(TAG, "No active account, finishing");
            finish();
            return;
        }

        guildId = getIntent().getLongExtra("guildId", 0);
        channelId = getIntent().getLongExtra("channelId", 0);
        isForum = getIntent().getBooleanExtra("channelIsForum", false);
        channelName = getIntent().getStringExtra("channelName");

        setTitle(channelName != null ? channelName : getString(R.string.threads));

        threadList = (ListView) findViewById(R.id.threadList);
        threadList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Object item = adapter.getItem(position);

                if (item instanceof Channel) {
                    Channel thread = (Channel) item;
                    openThread(thread);
                }
                else {
                    // Footer row: load more archived threads
                    loadMoreThreads();
                }
            }
        });

        loadThreads(true);
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.thread_list, menu);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case R.id.threadRefresh:
                loadThreads(true);
                return true;
            case R.id.threadCreate:
                showCreateThreadDialog();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    private void openThread(Channel thread) {
        Intent intent = new Intent(this, ChatActivity.class);
        intent.putExtra("guildId", guildId);
        intent.putExtra("channelId", thread.id);
        intent.putExtra("channelName", thread.getNameForTitle());
        startActivity(intent);
    }

    private void loadThreads(final boolean reset) {
        Log.d(TAG, "Loading threads of channel " + channelId + " (reset=" + reset + ")");
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    // Active threads are fetched from the guild; filter them
                    // down to this channel's threads
                    Vector<Channel> active = account.getActiveThreads(guildId);
                    final Vector<Channel> activeInChannel = new Vector<Channel>();

                    for (int i = 0; i < active.size(); i++) {
                        Channel thread = active.elementAt(i);
                        if (channelId == 0 || Long.toString(channelId).equals(thread.parentId)) {
                            activeInChannel.addElement(thread);
                        }
                    }

                    // Archived threads come in pages
                    final Account.ArchivedThreadList archived =
                        account.getArchivedThreads(channelId, null);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            threads = new Vector<Channel>();
                            threads.addAll(activeInChannel);
                            threads.addAll(archived.threads);

                            hasMore = archived.hasMore;
                            lastArchiveTimestamp = findLastArchiveTimestamp(archived.threads);

                            adapter = new ThreadListAdapter();
                            threadList.setAdapter(adapter);
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load threads of channel " + channelId, e);
                    showLoadError(e);
                }
            }
        }.start();
    }

    private void loadMoreThreads() {
        if (loadingMore || !hasMore || lastArchiveTimestamp == null) return;

        loadingMore = true;
        showProgress(true);

        final String before = lastArchiveTimestamp;

        new Thread() {
            @Override
            public void run() {
                try {
                    final Account.ArchivedThreadList archived =
                        account.getArchivedThreads(channelId, before);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            loadingMore = false;

                            threads.addAll(archived.threads);
                            hasMore = archived.hasMore;
                            lastArchiveTimestamp = findLastArchiveTimestamp(archived.threads);

                            adapter.notifyDataSetChanged();
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load archived threads of channel " + channelId, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            loadingMore = false;
                            Toast.makeText(ThreadListActivity.this,
                                "Failed to load threads: " + e.message,
                                Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }.start();
    }

    private String findLastArchiveTimestamp(Vector<Channel> archived) {
        String oldest = null;

        for (int i = 0; i < archived.size(); i++) {
            Channel thread = archived.elementAt(i);
            if (thread.threadArchiveTimestamp == null) continue;
            if (oldest == null) oldest = thread.threadArchiveTimestamp;
        }

        return oldest;
    }

    private void showLoadError(final DiscordException e) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                showProgress(false);

                new AlertDialog.Builder(ThreadListActivity.this)
                    .setTitle(e.getTitle())
                    .setMessage(e.getDisplayMessage())
                    .setPositiveButton(R.string.action_retry,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                loadThreads(true);
                            }
                        })
                    .setNegativeButton(R.string.action_close,
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                finish();
                            }
                        })
                    .show();
            }
        });
    }

    /**
     * Show a dialog for creating a new thread (or, in forum/media channels, a
     * new post with a starting message).
     */
    private void showCreateThreadDialog() {
        View dialogView =
            LayoutInflater.from(this).inflate(R.layout.dialog_create_thread, null);

        final EditText nameInput = (EditText) dialogView.findViewById(R.id.threadNameInput);
        final EditText contentInput = (EditText) dialogView.findViewById(R.id.threadContentInput);

        if (isForum) {
            // Forum posts are created with a starting message
            contentInput.setVisibility(View.VISIBLE);
        }

        new AlertDialog.Builder(this)
            .setTitle(isForum ? R.string.action_create_post : R.string.action_create_thread)
            .setView(dialogView)
            .setPositiveButton(R.string.action_continue,
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        String name = nameInput.getText().toString().trim();
                        if (name.length() == 0) {
                            Toast.makeText(ThreadListActivity.this, R.string.error_field_required,
                                Toast.LENGTH_SHORT).show();
                            return;
                        }

                        String content = isForum
                            ? contentInput.getText().toString().trim()
                            : null;

                        createThread(name, content);
                    }
                })
            .setNegativeButton(R.string.action_close, null)
            .show();
    }

    private void createThread(final String name, final String content) {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    final Channel created = account.createThread(channelId, name, content);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            if (threads != null && adapter != null) {
                                threads.insertElementAt(created, 0);
                                adapter.notifyDataSetChanged();
                            }

                            openThread(created);
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to create thread in channel " + channelId, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);
                            Toast.makeText(ThreadListActivity.this,
                                getString(R.string.thread_create_failed) + ": " + e.message,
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

    private class ThreadListAdapter extends BaseAdapter {
        private static final int TYPE_THREAD = 0;
        private static final int TYPE_FOOTER = 1;

        private final LayoutInflater inflater;

        ThreadListAdapter() {
            inflater = LayoutInflater.from(ThreadListActivity.this);
        }

        public int getCount() {
            int count = threads.size();
            if (hasMore) count++;
            return count;
        }

        public Object getItem(int position) {
            if (position >= threads.size()) {
                // Footer row
                return Boolean.TRUE;
            }
            return threads.elementAt(position);
        }

        public long getItemId(int position) {
            if (position >= threads.size()) return 0;
            return threads.elementAt(position).id;
        }

        public int getViewTypeCount() {
            return 2;
        }

        public int getItemViewType(int position) {
            return position >= threads.size() ? TYPE_FOOTER : TYPE_THREAD;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            if (getItemViewType(position) == TYPE_FOOTER) {
                View footer = convertView;
                if (footer == null) {
                    footer = inflater.inflate(android.R.layout.simple_list_item_1, parent, false);
                }

                TextView footerText = (TextView) footer.findViewById(android.R.id.text1);
                footerText.setText(R.string.action_load_more);

                return footer;
            }

            View view = convertView;
            if (view == null) {
                view = inflater.inflate(R.layout.thread_row, parent, false);
            }

            Channel thread = threads.elementAt(position);

            TextView name = (TextView) view.findViewById(R.id.threadName);
            TextView info = (TextView) view.findViewById(R.id.threadInfo);

            name.setText(thread.getNameForTitle());

            if (thread.threadArchived) {
                info.setVisibility(View.VISIBLE);
                info.setText(getString(R.string.thread_message_count, thread.threadMessageCount) +
                    " \u00B7 " + getString(R.string.archived));
            }
            else if (thread.threadMessageCount > 0) {
                info.setVisibility(View.VISIBLE);
                info.setText(getString(R.string.thread_message_count, thread.threadMessageCount));
            }
            else {
                info.setVisibility(View.GONE);
            }

            return view;
        }
    }
}
