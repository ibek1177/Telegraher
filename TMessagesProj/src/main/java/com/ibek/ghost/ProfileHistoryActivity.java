package com.ibek.ghost;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.Components.EmptyTextProgressView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.ProfileActivity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * Журнал смен профилей. Без userId — список людей, у которых что-то менялось;
 * с userId — все смены одного человека (имя, юзернейм, старые аватарки).
 */
public class ProfileHistoryActivity extends BaseFragment {

    private final long userId;
    private final ArrayList<ProfileHistory.Person> people = new ArrayList<>();
    private final ArrayList<ProfileHistory.Entry> entries = new ArrayList<>();
    private RecyclerListView listView;
    private RecyclerView.Adapter<RecyclerView.ViewHolder> adapter;
    private EmptyTextProgressView emptyView;

    public ProfileHistoryActivity() {
        this(0);
    }

    public ProfileHistoryActivity(long userId) {
        this.userId = userId;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        if (userId == 0) {
            actionBar.setTitle(LocaleController.getString(R.string.GhostProfileHistory));
        } else {
            TLRPC.User u = getMessagesController().getUser(userId);
            actionBar.setTitle(u != null ? UserObject.getUserName(u) : LocaleController.getString(R.string.GhostProfileHistory));
            actionBar.setSubtitle(LocaleController.getString(R.string.GhostProfileHistory));
        }
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        emptyView = new EmptyTextProgressView(context);
        emptyView.showProgress();
        frame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setEmptyView(emptyView);
        adapter = userId == 0 ? new PeopleAdapter(context) : new EntriesAdapter(context);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (userId == 0) {
                if (position >= 0 && position < people.size()) {
                    presentFragment(new ProfileHistoryActivity(people.get(position).userId));
                }
            } else {
                Bundle args = new Bundle();
                args.putLong("user_id", userId);
                presentFragment(new ProfileActivity(args));
            }
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        final int account = currentAccount;
        new Thread(() -> {
            ArrayList<ProfileHistory.Person> p = userId == 0 ? ProfileHistory.people(account) : null;
            ArrayList<ProfileHistory.Entry> e = userId != 0 ? ProfileHistory.entries(account, userId) : null;
            AndroidUtilities.runOnUIThread(() -> {
                if (p != null) {
                    people.clear();
                    people.addAll(p);
                }
                if (e != null) {
                    entries.clear();
                    entries.addAll(e);
                }
                if (emptyView != null) {
                    emptyView.setText(LocaleController.getString(R.string.GhostProfileHistoryEmpty));
                    emptyView.showTextView();
                }
                adapter.notifyDataSetChanged();
            });
        }, "ghost-profile-history").start();

        fragmentView = frame;
        return fragmentView;
    }

    private static String fmt(int date) {
        return new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(new Date(date * 1000L));
    }

    private class PeopleAdapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        PeopleAdapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return people.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            UserCell cell = new UserCell(context, 16, 0, false);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            ProfileHistory.Person p = people.get(position);
            TLRPC.User u = getMessagesController().getUser(p.userId);
            String status = LocaleController.formatString(R.string.GhostProfileHistoryCount, p.count, fmt(p.lastDate));
            ((UserCell) holder.itemView).setData(u, null, status, 0, position != people.size() - 1);
        }
    }

    private class EntryCell extends LinearLayout {
        final TextView title;
        final TextView value;
        final ImageView image;

        EntryCell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(10), AndroidUtilities.dp(18), AndroidUtilities.dp(10));
            title = new TextView(context);
            title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
            title.setTypeface(AndroidUtilities.bold());
            addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            value = new TextView(context);
            value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            value.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            addView(value, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(image, LayoutHelper.createLinear(96, 96, 0, 6, 0, 0));
        }

        void bind(ProfileHistory.Entry e) {
            String date = fmt(e.date);
            image.setVisibility(GONE);
            switch (e.type) {
                case ProfileHistory.TYPE_NAME:
                    title.setText(LocaleController.getString(R.string.GhostProfileHistoryName) + " · " + date);
                    value.setText(e.oldValue + "  →  " + e.newValue);
                    break;
                case ProfileHistory.TYPE_USERNAME:
                    title.setText(LocaleController.getString(R.string.GhostProfileHistoryUsername) + " · " + date);
                    value.setText((TextUtils.isEmpty(e.oldValue) ? "—" : "@" + e.oldValue) + "  →  " + (TextUtils.isEmpty(e.newValue) ? "—" : "@" + e.newValue));
                    break;
                default:
                    title.setText(LocaleController.getString(R.string.GhostProfileHistoryPhoto) + " · " + date);
                    boolean removed = "0".equals(e.newValue);
                    if (e.photoPath != null) {
                        Bitmap bmp = BitmapFactory.decodeFile(e.photoPath);
                        if (bmp != null) {
                            image.setImageBitmap(bmp);
                            image.setVisibility(VISIBLE);
                        }
                    }
                    value.setText(LocaleController.getString(removed ? R.string.GhostProfileHistoryPhotoRemoved
                            : image.getVisibility() == VISIBLE ? R.string.GhostProfileHistoryPhotoOld : R.string.GhostProfileHistoryPhotoNoCache));
                    break;
            }
        }
    }

    private class EntriesAdapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        EntriesAdapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            EntryCell cell = new EntryCell(context);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            ((EntryCell) holder.itemView).bind(entries.get(position));
        }
    }
}
