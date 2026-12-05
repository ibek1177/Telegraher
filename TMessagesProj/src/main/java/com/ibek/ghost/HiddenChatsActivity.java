package com.ibek.ghost;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.EmptyTextProgressView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;

/** Папка скрытых чатов (открывается только после PIN/отпечатка) */
public class HiddenChatsActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int MENU_CHANGE_PIN = 1;
    private static final int MENU_FINGERPRINT = 2;

    private RecyclerListView listView;
    private Adapter adapter;
    private final ArrayList<TLRPC.Dialog> dialogs = new ArrayList<>();
    private ActionBarMenuItem fingerprintItemHolder;

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.dialogsNeedReload);
        getNotificationCenter().addObserver(this, NotificationCenter.updateInterfaces);
        getNotificationCenter().addObserver(this, NotificationCenter.messagesDidLoad);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.dialogsNeedReload);
        getNotificationCenter().removeObserver(this, NotificationCenter.updateInterfaces);
        getNotificationCenter().removeObserver(this, NotificationCenter.messagesDidLoad);
        super.onFragmentDestroy();
    }

    private String fingerprintTitle() {
        return LocaleController.getString(HiddenChats.fingerprintEnabled() ? R.string.GhostHiddenFingerprintOff : R.string.GhostHiddenFingerprintOn);
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostHiddenTitle));
        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem other = menu.addItem(0, R.drawable.ic_ab_other);
        other.addSubItem(MENU_CHANGE_PIN, R.drawable.msg_permissions, LocaleController.getString(R.string.GhostHiddenChangePin));
        if (HiddenChats.fingerprintAvailable(context)) {
            other.addSubItem(MENU_FINGERPRINT, R.drawable.fingerprint, fingerprintTitle());
        }
        fingerprintItemHolder = other;
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_CHANGE_PIN) {
                    HiddenChats.askNewPin(HiddenChatsActivity.this, null);
                } else if (id == MENU_FINGERPRINT) {
                    HiddenChats.setFingerprintEnabled(!HiddenChats.fingerprintEnabled());
                    try {
                        ((org.telegram.ui.ActionBar.ActionBarMenuSubItem) fingerprintItemHolder.getPopupLayout().findViewWithTag(MENU_FINGERPRINT)).setText(fingerprintTitle());
                    } catch (Throwable ignore) {
                    }
                    android.widget.Toast.makeText(context, LocaleController.getString(HiddenChats.fingerprintEnabled() ? R.string.GhostHiddenFingerprintEnabled : R.string.GhostHiddenFingerprintDisabled), android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        });

        FrameLayout frame = new FrameLayout(context);
        frame.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        EmptyTextProgressView empty = new EmptyTextProgressView(context);
        empty.setText(LocaleController.getString(R.string.GhostHiddenEmpty));
        empty.showTextView();
        frame.addView(empty, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setEmptyView(empty);
        listView.setAdapter(adapter = new Adapter(context));
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= dialogs.size()) {
                return;
            }
            presentFragment(ChatActivity.of(dialogs.get(position).id));
        });
        listView.setOnItemLongClickListener((view, position) -> {
            if (position < 0 || position >= dialogs.size()) {
                return false;
            }
            long did = dialogs.get(position).id;
            AlertDialog.Builder b = new AlertDialog.Builder(context);
            b.setTitle(LocaleController.getString(R.string.GhostHiddenTitle));
            b.setItems(new CharSequence[]{LocaleController.getString(R.string.GhostHiddenUnhide)}, (d, which) -> {
                HiddenChats.unhide(currentAccount, did);
                reload();
            });
            showDialog(b.create());
            return true;
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        reload();
        fragmentView = frame;
        return fragmentView;
    }

    private void reload() {
        dialogs.clear();
        for (Long id : HiddenChats.list(currentAccount)) {
            TLRPC.Dialog d = getMessagesController().dialogs_dict.get(id);
            if (d == null) {
                d = new TLRPC.TL_dialog();
                d.id = id;
            }
            dialogs.add(d);
        }
        java.util.Collections.sort(dialogs, (a, b) -> Integer.compare(b.last_message_date, a.last_message_date));
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView == null) {
            return;
        }
        if (id == NotificationCenter.dialogsNeedReload || id == NotificationCenter.messagesDidLoad) {
            reload();
        } else if (id == NotificationCenter.updateInterfaces) {
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof DialogCell) {
                    ((DialogCell) child).update((Integer) args[0]);
                }
            }
        }
    }

    private class Adapter extends RecyclerListView.SelectionAdapter {
        private final Context context;

        Adapter(Context context) {
            this.context = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return dialogs.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            DialogCell cell = new DialogCell(null, context, false, true, currentAccount, null);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            DialogCell cell = (DialogCell) holder.itemView;
            TLRPC.Dialog d = dialogs.get(position);
            cell.useSeparator = position != getItemCount() - 1;
            cell.setDialog(d, 0, 0);
        }
    }
}
