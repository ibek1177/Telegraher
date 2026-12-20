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
import org.telegram.messenger.ChatObject;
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

    public static final String T_PRIVATE = "private", T_BOTS = "bots", T_GROUPS = "groups", T_CHANNELS = "channels",
            T_MUTED = "muted", T_READ = "read", T_ARCHIVED = "archived";

    /** Что показывать из этого аккаунта. По умолчанию всё, кроме архива */
    public static boolean shows(int account, String type) {
        return Extras.get("inbox_t_" + account + "_" + type, !T_ARCHIVED.equals(type));
    }

    private static boolean passes(int account, MessagesController mc, TLRPC.Dialog d) {
        long did = d.id;
        if (DialogObject.isUserDialog(did) || DialogObject.isEncryptedDialog(did)) {
            TLRPC.User u = DialogObject.isUserDialog(did) ? mc.getUser(did) : null;
            if (u != null && u.bot) {
                if (!shows(account, T_BOTS)) return false;
            } else if (!shows(account, T_PRIVATE)) {
                return false;
            }
        } else {
            TLRPC.Chat chat = mc.getChat(-did);
            boolean channel = ChatObject.isChannel(chat) && !chat.megagroup;
            if (!shows(account, channel ? T_CHANNELS : T_GROUPS)) return false;
        }
        if (!shows(account, T_MUTED) && mc.isDialogMuted(did, 0)) return false;
        if (!shows(account, T_READ) && d.unread_count <= 0 && !d.unread_mark) return false;
        return true;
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
            if (shows(a, T_ARCHIVED)) {
                dialogs.addAll(mc.getDialogs(1));
            }
            for (TLRPC.Dialog d : dialogs) {
                if (d == null || d instanceof TLRPC.TL_dialogFolder || DialogObject.isFolderDialogId(d.id)) continue;
                if (HiddenChats.isHidden(a, d.id)) continue;
                if (d.id == UserConfig.getInstance(a).getClientUserId()) continue;
                if (!passes(a, mc, d)) continue;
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

    private String accountName(int a) {
        TLRPC.User u = UserConfig.getInstance(a).getCurrentUser();
        return u != null ? UserObject.getUserName(u) : ("#" + (a + 1));
    }

    private String accountSummary(int a) {
        if (!included(a)) {
            return LocaleController.getString(R.string.GhostInboxOff);
        }
        String[] keys = {T_PRIVATE, T_BOTS, T_GROUPS, T_CHANNELS};
        int[] names = {R.string.GhostInboxPrivate, R.string.GhostInboxBots, R.string.GhostInboxGroups, R.string.GhostInboxChannels};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.length; i++) {
            if (shows(a, keys[i])) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(LocaleController.getString(names[i]));
            }
        }
        if (!shows(a, T_READ)) sb.append(" · ").append(LocaleController.getString(R.string.GhostInboxOnlyUnreadShort));
        return sb.length() == 0 ? "—" : sb.toString();
    }

    /** Список аккаунтов: нажатие — что показывать из этого аккаунта */
    private void showSettings() {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final AlertDialog[] dlg = new AlertDialog[1];
        for (int a : accounts) {
            final int acc = a;
            org.telegram.ui.Cells.TextDetailCell c = new org.telegram.ui.Cells.TextDetailCell(ctx);
            c.setTextAndValue(accountName(a), accountSummary(a), true);
            c.setBackground(Theme.getSelectorDrawable(false));
            c.setOnClickListener(v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                showAccountSettings(acc);
            });
            View dot = new View(ctx);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(color(a));
            dot.setBackground(g);
            c.addView(dot, LayoutHelper.createFrame(10, 10, android.view.Gravity.LEFT | android.view.Gravity.TOP, 7, 20, 0, 0));
            box.addView(c);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostInboxAccounts));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> reload());
        dlg[0] = b.create();
        showDialog(dlg[0]);
    }

    private void showAccountSettings(int acc) {
        Context ctx = getParentActivity();
        if (ctx == null) return;
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final ArrayList<TextCheckCell> typeCells = new ArrayList<>();

        TextCheckCell master = new TextCheckCell(ctx);
        master.setTextAndCheck(LocaleController.getString(R.string.GhostInboxShowAccount), included(acc), true);
        master.setOnClickListener(v -> {
            boolean val = !included(acc);
            Extras.set("inbox_acc_" + acc, val);
            master.setChecked(val);
            for (TextCheckCell t : typeCells) t.setEnabled(val, null);
        });
        box.addView(master);

        String[] keys = {T_PRIVATE, T_BOTS, T_GROUPS, T_CHANNELS, T_MUTED, T_READ, T_ARCHIVED};
        int[] names = {R.string.GhostInboxPrivate, R.string.GhostInboxBots, R.string.GhostInboxGroups, R.string.GhostInboxChannels,
                R.string.GhostInboxMuted, R.string.GhostInboxRead, R.string.GhostInboxArchived};
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            TextCheckCell t = new TextCheckCell(ctx);
            t.setTextAndCheck(LocaleController.getString(names[i]), shows(acc, key), i == 3 || i == keys.length - 1);
            t.setOnClickListener(v -> {
                if (!included(acc)) return;
                boolean val = !shows(acc, key);
                Extras.set("inbox_t_" + acc + "_" + key, val);
                t.setChecked(val);
            });
            t.setEnabled(included(acc), null);
            typeCells.add(t);
            box.addView(t);
        }

        org.telegram.ui.Cells.TextCell colorCell = new org.telegram.ui.Cells.TextCell(ctx);
        colorCell.setTextAndIcon(LocaleController.getString(R.string.GhostInboxColor), R.drawable.msg_colors, false);
        colorCell.setBackground(Theme.getSelectorDrawable(false));
        box.addView(colorCell);

        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(accountName(acc));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> {
            reload();
            showSettings();
        });
        AlertDialog dialog = b.create();
        colorCell.setOnClickListener(v -> {
            dialog.dismiss();
            pickColor(acc);
        });
        showDialog(dialog);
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
            showAccountSettings(account);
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
            cell.ghostGlassCard = true;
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
