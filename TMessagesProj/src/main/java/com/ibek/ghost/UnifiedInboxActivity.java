package com.ibek.ghost;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.DialogCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.EmptyTextProgressView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.Collections;

/**
 * «Все аккаунты»: чаты всех вошедших аккаунтов в одной ленте, по времени.
 * Слева у каждого чата цветная полоска аккаунта. Нажатие — переключение на нужный аккаунт и открытие чата.
 */
public class UnifiedInboxActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    public static final int[] DEFAULT_COLORS = {0xFF34C759, 0xFF2F80ED, 0xFFFF9500, 0xFFAF52DE, 0xFFFF3B30, 0xFF5AC8FA, 0xFFFFCC00, 0xFF8E8E93};

    private static class Item {
        int account;
        TLRPC.Dialog dialog;
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private final ArrayList<Integer> accounts = new ArrayList<>();
    private RecyclerListView listView;
    private Adapter adapter;
    private EmptyTextProgressView emptyView;
    private Runnable reloadRunnable;

    public static boolean included(int account) {
        return Extras.get("inbox_acc_" + account, true);
    }

    public static int color(int account) {
        int idx = 0;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (a == account) break;
            if (UserConfig.getInstance(a).isClientActivated()) idx++;
        }
        return Extras.getInt("inbox_color_" + account, DEFAULT_COLORS[idx % DEFAULT_COLORS.length]);
    }

    private static ArrayList<Integer> activeAccounts() {
        ArrayList<Integer> out = new ArrayList<>();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) out.add(a);
        }
        return out;
    }

    @Override
    public boolean onFragmentCreate() {
        accounts.addAll(activeAccounts());
        for (int a : accounts) {
            NotificationCenter.getInstance(a).addObserver(this, NotificationCenter.dialogsNeedReload);
            NotificationCenter.getInstance(a).addObserver(this, NotificationCenter.updateInterfaces);
            MessagesController mc = MessagesController.getInstance(a);
            if (mc.getDialogs(0).isEmpty()) {
                mc.loadDialogs(0, 0, 100, true);
            }
        }
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        for (int a : accounts) {
            NotificationCenter.getInstance(a).removeObserver(this, NotificationCenter.dialogsNeedReload);
            NotificationCenter.getInstance(a).removeObserver(this, NotificationCenter.updateInterfaces);
        }
        if (reloadRunnable != null) {
            AndroidUtilities.cancelRunOnUIThread(reloadRunnable);
        }
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (reloadRunnable != null) {
            return;
        }
        reloadRunnable = () -> {
            reloadRunnable = null;
            reload();
        };
        AndroidUtilities.runOnUIThread(reloadRunnable, 250);
    }

    private void reload() {
        items.clear();
        int unread = 0;
        for (int a : accounts) {
            if (!included(a)) continue;
            MessagesController mc = MessagesController.getInstance(a);
            ArrayList<TLRPC.Dialog> dialogs = new ArrayList<>(mc.getDialogs(0));
            for (TLRPC.Dialog d : dialogs) {
                if (d == null || d instanceof TLRPC.TL_dialogFolder || DialogObject.isFolderDialogId(d.id)) continue;
                if (HiddenChats.isHidden(a, d.id)) continue;
                if (d.id == UserConfig.getInstance(a).getClientUserId()) continue;
                Item it = new Item();
                it.account = a;
                it.dialog = d;
                items.add(it);
                if (d.unread_count > 0 && !mc.isDialogMuted(d.id, 0)) unread++;
            }
        }
        Collections.sort(items, (x, y) -> {
            int dx = x.dialog.last_message_date, dy = y.dialog.last_message_date;
            return Integer.compare(dy, dx);
        });
        if (items.size() > 400) {
            items.subList(400, items.size()).clear();
        }
        if (actionBar != null) {
            actionBar.setSubtitle(unread > 0 ? LocaleController.formatString(R.string.GhostInboxUnread, unread) : null);
        }
        if (emptyView != null) {
            emptyView.setText(LocaleController.getString(R.string.GhostInboxEmpty));
            emptyView.showTextView();
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostInbox));
        ActionBarMenu menu = actionBar.createMenu();
        menu.addItem(1, R.drawable.msg_settings);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == 1) {
                    showSettings();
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
        listView.setAdapter(adapter = new Adapter(context));
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= items.size()) return;
            openChat(items.get(position));
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        fragmentView = frame;
        reload();
        return fragmentView;
    }

    private void openChat(Item it) {
        Bundle args = new Bundle();
        long did = it.dialog.id;
        if (DialogObject.isEncryptedDialog(did)) {
            args.putInt("enc_id", DialogObject.getEncryptedChatId(did));
        } else if (DialogObject.isUserDialog(did)) {
            args.putLong("user_id", did);
        } else {
            args.putLong("chat_id", -did);
        }
        if (it.account == currentAccount) {
            presentFragment(new ChatActivity(args));
            return;
        }
        LaunchActivity launch = getParentActivity() instanceof LaunchActivity ? (LaunchActivity) getParentActivity() : LaunchActivity.instance;
        if (launch == null) return;
        launch.switchToAccount(it.account, true);
        AndroidUtilities.runOnUIThread(() -> {
            INavigationLayout layout = launch.getActionBarLayout();
            if (layout != null) {
                layout.presentFragment(new ChatActivity(args));
            }
        }, 150);
    }

    private void showSettings() {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int a : accounts) {
            final int acc = a;
            TLRPC.User u = UserConfig.getInstance(a).getCurrentUser();
            String name = u != null ? UserObject.getUserName(u) : ("#" + (a + 1));
            TextCheckCell c = new TextCheckCell(ctx);
            c.setTextAndValueAndCheck(name, LocaleController.getString(R.string.GhostInboxColorTap), included(a), true, true);
            c.setOnClickListener(v -> {
                boolean val = !included(acc);
                Extras.set("inbox_acc_" + acc, val);
                c.setChecked(val);
            });
            c.setOnLongClickListener(v -> {
                pickColor(acc);
                return true;
            });
            View dot = new View(ctx);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(color(a));
            dot.setBackground(g);
            c.addView(dot, LayoutHelper.createFrame(10, 10, android.view.Gravity.LEFT | android.view.Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
            box.addView(c);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostInboxAccounts));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> reload());
        showDialog(b.create());
    }

    private void pickColor(int account) {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        String[] names = LocaleController.getString(R.string.GhostInboxColorNames).split(",");
        CharSequence[] items = new CharSequence[DEFAULT_COLORS.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = "● " + (i < names.length ? names[i].trim() : "#" + i);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostInboxColor));
        b.setItems(items, (d, which) -> {
            Extras.setInt("inbox_color_" + account, DEFAULT_COLORS[which]);
            if (adapter != null) adapter.notifyDataSetChanged();
        });
        showDialog(b.create());
    }

    /** DialogCell + цветная полоска аккаунта слева */
    private static class AccountDialogCell extends FrameLayout {
        final DialogCell cell;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int color;

        AccountDialogCell(Context context, int account) {
            super(context);
            setWillNotDraw(false);
            cell = new DialogCell(null, context, false, false, account, null);
            addView(cell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            paint.setColor(color);
            float w = AndroidUtilities.dp(4);
            canvas.drawRoundRect(0, AndroidUtilities.dp(8), w, getHeight() - AndroidUtilities.dp(8), w / 2, w / 2, paint);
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
            return items.size();
        }

        @Override
        public int getItemViewType(int position) {
            return items.get(position).account; // свой тип ячейки на каждый аккаунт
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            AccountDialogCell v = new AccountDialogCell(context, viewType);
            v.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(v);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            Item it = items.get(position);
            AccountDialogCell v = (AccountDialogCell) holder.itemView;
            v.color = color(it.account);
            v.cell.useSeparator = position != items.size() - 1;
            v.cell.setDialog(it.dialog, 0, 0);
            v.invalidate();
        }
    }
}
