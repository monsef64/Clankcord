package fi.gtrxac.discord;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.bumptech.glide.Glide;

import java.util.Collections;
import java.util.Comparator;
import java.util.Vector;

import fi.gtrxac.discord.core.model.GuildMember;

/**
 * Shows a guild's members, sorted by name, with their role colors.
 */
public class MemberListActivity extends Activity {
    private static final String TAG = "MemberList";

    private static final int MAX_MEMBERS = 1000;

    private Account account;
    private long guildId;
    private Vector<GuildMember> members;
    private Vector guildRoles;
    private ListView memberList;

    public void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        super.onCreate(savedInstanceState);
        this.requestWindowFeature(Window.FEATURE_PROGRESS);
        setContentView(R.layout.activity_member_list);

        account = Accounts.getActive();

        if (account == null) {
            Log.w(TAG, "No active account, finishing");
            finish();
            return;
        }

        guildId = getIntent().getLongExtra("guildId", 0);
        setTitle(getResources().getString(R.string.members));

        memberList = (ListView) findViewById(R.id.memberList);
        memberList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                GuildMember member = members.elementAt(position);
                ProfileDialog.show(MemberListActivity.this, account, guildId, guildRoles,
                    member);
            }
        });

        loadMembers();
    }

    private void loadMembers() {
        showProgress(true);

        new Thread() {
            @Override
            public void run() {
                try {
                    // Roles are fetched first so that member name colors can
                    // be resolved when the member objects are created
                    Vector roles = null;

                    try {
                        roles = account.getGuildRoles(guildId);
                    }
                    catch (Exception e) {
                        Log.w(TAG, "Failed to get roles for guild " + guildId, e);
                    }

                    final Vector<GuildMember> result = account.getGuildMembers(guildId,
                        MAX_MEMBERS, roles);
                    guildRoles = roles;

                    Collections.sort(result, new Comparator<GuildMember>() {
                        public int compare(GuildMember a, GuildMember b) {
                            String nameA = a.nickname != null ? a.nickname : a.name;
                            String nameB = b.nickname != null ? b.nickname : b.name;
                            return nameA.compareToIgnoreCase(nameB);
                        }
                    });

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            members = result;
                            setTitle(getString(R.string.members) + " (" + members.size() + ")");

                            memberList.setAdapter(new MemberListAdapter());
                        }
                    });
                }
                catch (final DiscordException e) {
                    Log.e(TAG, "Failed to load members for guild " + guildId, e);

                    runOnUiThread(new Runnable() {
                        public void run() {
                            if (isFinishing()) return;
                            showProgress(false);

                            new AlertDialog.Builder(MemberListActivity.this)
                                .setTitle(e.getTitle())
                                .setMessage(e.getDisplayMessage())
                                .setPositiveButton(R.string.action_retry,
                                    new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface dialog, int which) {
                                            loadMembers();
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
            }
        }.start();
    }

    private void showProgress(final boolean show) {
        this.setProgressBarVisibility(show);
        this.setProgressBarIndeterminate(show);
    }

    private class MemberListAdapter extends BaseAdapter {
        private final LayoutInflater inflater;

        MemberListAdapter() {
            inflater = LayoutInflater.from(MemberListActivity.this);
        }

        public int getCount() {
            return members != null ? members.size() : 0;
        }

        public Object getItem(int position) {
            return members.elementAt(position);
        }

        public long getItemId(int position) {
            return members.elementAt(position).id;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = inflater.inflate(R.layout.member_row, parent, false);
            }

            GuildMember member = members.elementAt(position);

            ImageView avatar = (ImageView) view.findViewById(R.id.memberAvatar);
            TextView name = (TextView) view.findViewById(R.id.memberName);

            name.setText(member.nickname != null ? member.nickname : member.name);

            if (Settings.useNameColors && member.color != 0) {
                name.setTextColor(member.color);
            }

            int size = Settings.clientConfig.getAvatarDownloadSize();
            String url = member.getAvatarUrl(account.getCdnUrl(), guildId, size);

            if (url != null) {
                Glide.with(MemberListActivity.this)
                    .load(url)
                    .thumbnail(0.5f)
                    .centerCrop()
                    .into(avatar);
            }
            else {
                Glide.clear(avatar);
                avatar.setImageResource(R.mipmap.ic_launcher);
            }

            return view;
        }
    }
}
