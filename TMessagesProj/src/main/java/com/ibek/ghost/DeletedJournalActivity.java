package com.ibek.ghost;

import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.EmptyTextProgressView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.DialogsActivity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/** Журнал удалённых сообщений одного чата: поиск, переход к сообщению, копирование, пересылка */
public class DeletedJournalActivity extends BaseFragment {

    private final long dialogId;
    private final ArrayList<MessageObject> all = new ArrayList<>();
    private final ArrayList<MessageObject> shown = new ArrayList<>();
    private String query = "";
    private RecyclerListView listView;
    private Adapter adapter;
    private EmptyTextProgressView emptyView;

    public DeletedJournalActivity(long dialogId) {
        this.dialogId = dialogId;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostDeletedJournal));
        actionBar.setSubtitle(ChatExport.dialogTitle(currentAccount, dialogId));
        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem search = menu.addItem(1, R.drawable.outline_header_search).setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            @Override
            public void onTextChanged(android.widget.EditText editText) {
                query = editText.getText() == null ? "" : editText.getText().toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }

            @Override
            public void onSearchCollapse() {
                query = "";
                applyFilter();
            }
        });
        search.setSearchFieldHint(LocaleController.getString(R.string.Search));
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
        listView.setAdapter(adapter = new Adapter(context));
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < shown.size()) {
                showActions(context, shown.get(position));
            }
        });
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        load();
        fragmentView = frame;
        return fragmentView;
    }

    private void load() {
        final int account = currentAccount;
        new Thread(() -> {
            ArrayList<TLRPC.Message> raw = ChatExport.loadDeletedLocal(account, dialogId);
            Collections.sort(raw, (a, b) -> Integer.compare(b.date, a.date));
            ArrayList<MessageObject> objs = new ArrayList<>();
            for (TLRPC.Message m : raw) {
                try {
                    objs.add(new MessageObject(account, m, false, true));
                } catch (Throwable ignore) {
                }
            }
            AndroidUtilities.runOnUIThread(() -> {
                all.clear();
                all.addAll(objs);
                if (emptyView != null) {
                    emptyView.setText(LocaleController.getString(R.string.GhostDeletedJournalEmpty));
                    emptyView.showTextView();
                }
                applyFilter();
            });
        }, "ghost-deleted-journal").start();
    }

    private void applyFilter() {
        shown.clear();
        for (MessageObject mo : all) {
            if (query.isEmpty() || textOf(mo).toLowerCase(Locale.ROOT).contains(query) || senderOf(mo).toLowerCase(Locale.ROOT).contains(query)) {
                shown.add(mo);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private String textOf(MessageObject mo) {
        if (!TextUtils.isEmpty(mo.messageOwner.message)) {
            return mo.messageOwner.message;
        }
        return mo.messageText != null ? mo.messageText.toString() : "";
    }

    private String senderOf(MessageObject mo) {
        long id = mo.getFromChatId();
        MessagesController mc = getMessagesController();
        if (id > 0) {
            TLRPC.User u = mc.getUser(id);
            return u != null ? UserObject.getUserName(u) : "";
        } else if (id < 0) {
            TLRPC.Chat c = mc.getChat(-id);
            return c != null ? c.title : "";
        }
        return "";
    }

    private void showActions(Context context, MessageObject mo) {
        ArrayList<CharSequence> items = new ArrayList<>();
        ArrayList<Integer> actions = new ArrayList<>();
        items.add(LocaleController.getString(R.string.GhostDeletedGoTo));
        actions.add(0);
        if (!TextUtils.isEmpty(textOf(mo))) {
            items.add(LocaleController.getString(R.string.Copy));
            actions.add(1);
        }
        items.add(LocaleController.getString(R.string.Forward));
        actions.add(2);
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setItems(items.toArray(new CharSequence[0]), (d, which) -> {
            int action = actions.get(which);
            if (action == 0) {
                Bundle args = new Bundle();
                if (dialogId > 0) {
                    args.putLong("user_id", dialogId);
                } else {
                    args.putLong("chat_id", -dialogId);
                }
                args.putInt("message_id", mo.getId());
                presentFragment(new ChatActivity(args));
            } else if (action == 1) {
                AndroidUtilities.addToClipboard(textOf(mo));
                Toast.makeText(context, LocaleController.getString(R.string.TextCopied), Toast.LENGTH_SHORT).show();
            } else {
                forward(mo);
            }
        });
        showDialog(b.create());
    }

    private void forward(MessageObject mo) {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
        args.putInt("messagesCount", 1);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((fragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            ArrayList<MessageObject> list = new ArrayList<>();
            list.add(mo);
            for (int i = 0; i < dids.size(); i++) {
                // удалённые уходят копией (см. SendMessagesHelper.graherResendDeletedAsCopy)
                getSendMessagesHelper().sendMessage(list, dids.get(i).dialogId, false, false, true, 0, 0);
            }
            fragment.finishFragment();
            Toast.makeText(getParentActivity() != null ? getParentActivity() : fragment.getParentActivity(), LocaleController.getString(R.string.GhostDeletedForwarded), Toast.LENGTH_SHORT).show();
            return true;
        });
        presentFragment(picker);
    }

    private class Cell extends LinearLayout {
        final TextView head;
        final TextView body;

        Cell(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(10), AndroidUtilities.dp(18), AndroidUtilities.dp(10));
            head = new TextView(context);
            head.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            head.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
            head.setTypeface(AndroidUtilities.bold());
            addView(head, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            body = new TextView(context);
            body.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            body.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            body.setMaxLines(6);
            body.setEllipsize(TextUtils.TruncateAt.END);
            addView(body, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 0));
            setBackground(Theme.getSelectorDrawable(false));
        }

        void bind(MessageObject mo) {
            String date = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(new Date(mo.messageOwner.date * 1000L));
            String who = senderOf(mo);
            head.setText((TextUtils.isEmpty(who) ? "" : who + " · ") + date);
            String text = textOf(mo);
            boolean hasMedia = mo.messageOwner.media != null && !(mo.messageOwner.media instanceof TLRPC.TL_messageMediaEmpty);
            body.setText(TextUtils.isEmpty(text) ? "—" : (hasMedia ? "📎 " : "") + text);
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
            return shown.size();
        }

        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            Cell cell = new Cell(context);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            ((Cell) holder.itemView).bind(shown.get(position));
        }
    }
}
