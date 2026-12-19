package com.ibek.ghost;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Настройки автоответчика */
public class AutoReplyActivity extends BaseFragment {

    private LinearLayout list;
    private Context ctx;

    @Override
    public View createView(Context context) {
        ctx = context;
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostAutoReply));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });
        ScrollView scroll = new ScrollView(context);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        rebuild();
        fragmentView = scroll;
        fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        return fragmentView;
    }

    private static String hm(int minutes) {
        return String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private String daysText() {
        String[] names = LocaleController.getString(R.string.GhostAutoReplyDayNames).split(",");
        int mask = AutoReply.days();
        if (mask == 0x7F) {
            return LocaleController.getString(R.string.GhostAutoReplyEveryDay);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((mask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(names[i].trim());
            }
        }
        return sb.length() == 0 ? "—" : sb.toString();
    }

    private String modeText() {
        switch (AutoReply.mode()) {
            case AutoReply.MODE_SCHEDULE:
                return LocaleController.getString(R.string.GhostAutoReplyModeSchedule);
            case AutoReply.MODE_TIMER: {
                long until = AutoReply.timerUntil();
                if (until > System.currentTimeMillis()) {
                    return LocaleController.formatString(R.string.GhostAutoReplyModeTimerUntil, new SimpleDateFormat("dd.MM HH:mm", Locale.US).format(new Date(until)));
                }
                return LocaleController.getString(R.string.GhostAutoReplyModeTimerOver);
            }
            default:
                return LocaleController.getString(R.string.GhostAutoReplyModeAlways);
        }
    }

    private String audienceText() {
        int[] ids = {R.string.GhostAutoReplyAudAll, R.string.GhostAutoReplyAudContacts, R.string.GhostAutoReplyAudExcept, R.string.GhostAutoReplyAudOnly};
        return LocaleController.getString(ids[AutoReply.audience()]);
    }

    private String cooldownText() {
        int h = AutoReply.cooldownHours();
        return h == 0 ? LocaleController.getString(R.string.GhostAutoReplyEveryMessage) : LocaleController.formatPluralString("Hours", h);
    }

    private HeaderCell header(int text) {
        HeaderCell h = new HeaderCell(ctx);
        h.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        h.setText(LocaleController.getString(text));
        list.addView(h);
        return h;
    }

    private TextCell value(int title, String value, boolean divider, View.OnClickListener click) {
        TextCell c = new TextCell(ctx);
        c.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        c.setTextAndValue(LocaleController.getString(title), value, divider);
        c.setOnClickListener(click);
        list.addView(c);
        return c;
    }

    private void info(int text) {
        TextInfoPrivacyCell i = new TextInfoPrivacyCell(ctx);
        i.setText(LocaleController.getString(text));
        list.addView(i);
    }

    private void rebuild() {
        list.removeAllViews();

        TextCheckCell master = new TextCheckCell(ctx);
        master.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        master.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostAutoReplyEnable),
                LocaleController.getString(AutoReply.activeNow() ? R.string.GhostAutoReplyActiveNow : R.string.GhostAutoReplyInactiveNow),
                AutoReply.enabled(), true, false);
        master.setOnClickListener(v -> {
            AutoReply.setEnabled(!AutoReply.enabled());
            rebuild();
        });
        list.addView(master);
        info(R.string.GhostAutoReplyInfo);

        // Когда
        header(R.string.GhostAutoReplyWhen);
        value(R.string.GhostAutoReplyMode, modeText(), AutoReply.mode() == AutoReply.MODE_SCHEDULE, v -> {
            AlertDialog.Builder b = new AlertDialog.Builder(ctx);
            b.setTitle(LocaleController.getString(R.string.GhostAutoReplyMode));
            b.setItems(new CharSequence[]{
                    LocaleController.getString(R.string.GhostAutoReplyModeAlways),
                    LocaleController.getString(R.string.GhostAutoReplyModeSchedule),
                    LocaleController.getString(R.string.GhostAutoReplyModeTimer)
            }, (d, which) -> {
                if (which == 2) {
                    askTimer();
                } else {
                    AutoReply.setMode(which);
                    rebuild();
                }
            });
            showDialog(b.create());
        });
        if (AutoReply.mode() == AutoReply.MODE_SCHEDULE) {
            value(R.string.GhostAutoReplyDays, daysText(), true, v -> askDays());
            value(R.string.GhostAutoReplyHours, hm(AutoReply.fromMinute()) + " – " + hm(AutoReply.toMinute()), false, v -> askHours());
        }
        info(R.string.GhostAutoReplyWhenInfo);

        // Кому
        header(R.string.GhostAutoReplyWho);
        value(R.string.GhostAutoReplyAudience, audienceText(), true, v -> {
            AlertDialog.Builder b = new AlertDialog.Builder(ctx);
            b.setTitle(LocaleController.getString(R.string.GhostAutoReplyAudience));
            b.setItems(new CharSequence[]{
                    LocaleController.getString(R.string.GhostAutoReplyAudAll),
                    LocaleController.getString(R.string.GhostAutoReplyAudContacts),
                    LocaleController.getString(R.string.GhostAutoReplyAudExcept),
                    LocaleController.getString(R.string.GhostAutoReplyAudOnly)
            }, (d, which) -> {
                AutoReply.setAudience(which);
                rebuild();
            });
            showDialog(b.create());
        });
        value(R.string.GhostAutoReplyList, String.valueOf(AutoReply.listSize()), true, v -> showListDialog());
        value(R.string.GhostAutoReplyNever, String.valueOf(AutoReply.neverSize() + AutoReply.neverRules().size()), true, v -> showNeverDialog());
        TextCheckCell skipNew = new TextCheckCell(ctx);
        skipNew.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        skipNew.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostAutoReplySkipNew), LocaleController.getString(R.string.GhostAutoReplySkipNewInfo),
                AutoReply.skipNew(), true, true);
        skipNew.setOnClickListener(v -> {
            AutoReply.setSkipNew(!AutoReply.skipNew());
            skipNew.setChecked(AutoReply.skipNew());
        });
        list.addView(skipNew);
        value(R.string.GhostAutoReplyCooldown, cooldownText(), true, v -> {
            final int[] hours = {0, 1, 3, 6, 12, 24, 48};
            CharSequence[] names = new CharSequence[hours.length];
            for (int i = 0; i < hours.length; i++) {
                names[i] = hours[i] == 0 ? LocaleController.getString(R.string.GhostAutoReplyEveryMessage) : LocaleController.formatPluralString("Hours", hours[i]);
            }
            AlertDialog.Builder b = new AlertDialog.Builder(ctx);
            b.setTitle(LocaleController.getString(R.string.GhostAutoReplyCooldown));
            b.setItems(names, (d, which) -> {
                AutoReply.setCooldownHours(hours[which]);
                rebuild();
            });
            showDialog(b.create());
        });
        TextCheckCell offline = new TextCheckCell(ctx);
        offline.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        offline.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostAutoReplyOffline),
                LocaleController.getString(R.string.GhostAutoReplyOfflineInfo), AutoReply.onlyOffline(), true, false);
        offline.setOnClickListener(v -> {
            AutoReply.setOnlyOffline(!AutoReply.onlyOffline());
            offline.setChecked(AutoReply.onlyOffline());
        });
        list.addView(offline);
        info(R.string.GhostAutoReplyWhoInfo);

        // Ответы
        header(R.string.GhostAutoReplyRules);
        ArrayList<AutoReply.Rule> rules = AutoReply.rules();
        for (int i = 0; i < rules.size(); i++) {
            final int idx = i;
            AutoReply.Rule r = rules.get(i);
            String title = TextUtils.isEmpty(r.keyword) ? LocaleController.getString(R.string.GhostAutoReplyDefault) : "🔑 " + r.keyword;
            TextCell c = new TextCell(ctx);
            c.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            String preview = r.text.replace('\n', ' ');
            if (preview.length() > 40) preview = preview.substring(0, 40) + "…";
            c.setTextAndValue(title, preview, true);
            c.setOnClickListener(v -> editRule(idx));
            list.addView(c);
        }
        TextCell add = new TextCell(ctx);
        add.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        add.setTextAndIcon(LocaleController.getString(R.string.GhostAutoReplyAddRule), R.drawable.msg_add, false);
        add.setColors(Theme.key_windowBackgroundWhiteBlueIcon, Theme.key_windowBackgroundWhiteBlueButton);
        add.setOnClickListener(v -> editRule(-1));
        list.addView(add);
        info(R.string.GhostAutoReplyRulesInfo);

        // Журнал
        TextCell logCell = new TextCell(ctx);
        logCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        logCell.setTextAndIcon(LocaleController.getString(R.string.GhostAutoReplyLog), R.drawable.msg_log, false);
        logCell.setOnClickListener(v -> showLog());
        list.addView(logCell);
        info(R.string.GhostAutoReplyBackgroundInfo);
    }

    private void askTimer() {
        final int[] hours = {1, 2, 3, 4, 6, 8, 12, 24};
        CharSequence[] names = new CharSequence[hours.length];
        for (int i = 0; i < hours.length; i++) {
            names[i] = LocaleController.formatPluralString("Hours", hours[i]);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyModeTimer));
        b.setItems(names, (d, which) -> {
            AutoReply.setMode(AutoReply.MODE_TIMER);
            AutoReply.setTimerHours(hours[which]);
            if (!AutoReply.enabled()) {
                AutoReply.setEnabled(true);
            }
            rebuild();
        });
        showDialog(b.create());
    }

    private void askDays() {
        String[] names = LocaleController.getString(R.string.GhostAutoReplyDayNames).split(",");
        CharSequence[] items = new CharSequence[7];
        final boolean[] checked = new boolean[7];
        int mask = AutoReply.days();
        for (int i = 0; i < 7; i++) {
            items[i] = names[i].trim();
            checked[i] = (mask & (1 << i)) != 0;
        }
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 7; i++) {
            final int idx = i;
            TextCheckCell c = new TextCheckCell(ctx);
            c.setTextAndCheck(items[i].toString(), checked[i], false);
            c.setOnClickListener(v -> {
                checked[idx] = !checked[idx];
                c.setChecked(checked[idx]);
            });
            box.addView(c);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyDays));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> {
            int m = 0;
            for (int i = 0; i < 7; i++) {
                if (checked[i]) m |= 1 << i;
            }
            AutoReply.setDays(m);
            rebuild();
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
    }

    private void askHours() {
        CharSequence[] times = new CharSequence[48];
        for (int i = 0; i < 48; i++) {
            times[i] = hm(i * 30);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyFrom));
        b.setItems(times, (d, from) -> {
            AlertDialog.Builder b2 = new AlertDialog.Builder(ctx);
            b2.setTitle(LocaleController.getString(R.string.GhostAutoReplyTo));
            b2.setItems(times, (d2, to) -> {
                AutoReply.setHours(from * 30, to * 30);
                rebuild();
            });
            showDialog(b2.create());
        });
        showDialog(b.create());
    }

    private EditTextBoldCursor field(String text, String hint, boolean multi) {
        EditTextBoldCursor et = new EditTextBoldCursor(ctx);
        et.setText(text);
        et.setHint(hint);
        et.setSingleLine(!multi);
        if (multi) {
            et.setMaxLines(8);
        }
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setCursorSize(AndroidUtilities.dp(20));
        et.setCursorWidth(1.5f);
        et.setLineColors(Theme.getColor(Theme.key_windowBackgroundWhiteInputField), Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated), Theme.getColor(Theme.key_text_RedRegular));
        return et;
    }

    private void editRule(int idx) {
        ArrayList<AutoReply.Rule> rules = AutoReply.rules();
        AutoReply.Rule r = idx >= 0 && idx < rules.size() ? rules.get(idx) : new AutoReply.Rule();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(4), AndroidUtilities.dp(24), 0);
        EditTextBoldCursor kw = field(r.keyword, LocaleController.getString(R.string.GhostAutoReplyKeywordHint), false);
        EditTextBoldCursor tx = field(r.text, LocaleController.getString(R.string.GhostAutoReplyTextHint), true);
        box.addView(kw, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40));
        box.addView(tx, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 0));

        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(idx < 0 ? R.string.GhostAutoReplyAddRule : R.string.GhostAutoReplyEditRule));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
            String text = tx.getText() == null ? "" : tx.getText().toString().trim();
            if (text.isEmpty()) {
                return;
            }
            r.keyword = kw.getText() == null ? "" : kw.getText().toString().trim();
            r.text = text;
            if (idx < 0) {
                rules.add(r);
            }
            AutoReply.saveRules(rules);
            rebuild();
        });
        if (idx >= 0) {
            b.setNeutralButton(LocaleController.getString(R.string.Delete), (d, w) -> {
                rules.remove(idx);
                AutoReply.saveRules(rules);
                rebuild();
            });
        }
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
    }

    private void showListDialog() {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyList));
        StringBuilder sb = new StringBuilder();
        MessagesController mc = getMessagesController();
        for (long did : AutoReply.list(currentAccount)) {
            TLRPC.User u = mc.getUser(did);
            sb.append("• ").append(u != null ? UserObject.getUserName(u) : String.valueOf(did)).append('\n');
        }
        sb.append('\n').append(LocaleController.getString(R.string.GhostAutoReplyListInfo));
        b.setMessage(sb.toString());
        b.setPositiveButton(LocaleController.getString(R.string.OK), null);
        if (AutoReply.listSize() > 0) {
            b.setNeutralButton(LocaleController.getString(R.string.GhostAutoReplyListClear), (d, w) -> {
                AutoReply.clearList();
                rebuild();
            });
        }
        showDialog(b.create());
    }

    private void showNeverDialog() {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyNever));
        StringBuilder sb = new StringBuilder();
        for (int a = 0; a < org.telegram.messenger.UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!org.telegram.messenger.UserConfig.getInstance(a).isClientActivated()) continue;
            for (long did : AutoReply.never(a)) {
                TLRPC.User u = MessagesController.getInstance(a).getUser(did);
                sb.append("• ").append(u != null ? UserObject.getUserName(u) : String.valueOf(did)).append('\n');
            }
        }
        for (String r : AutoReply.neverRules()) {
            sb.append("• ").append(r).append('\n');
        }
        sb.append('\n').append(LocaleController.getString(R.string.GhostAutoReplyNeverInfo));
        b.setMessage(sb.toString());
        b.setPositiveButton(LocaleController.getString(R.string.GhostAutoReplyNeverAdd), (d, w) -> askNeverRule());
        if (AutoReply.neverSize() > 0 || !AutoReply.neverRules().isEmpty()) {
            b.setNeutralButton(LocaleController.getString(R.string.GhostAutoReplyListClear), (d, w) -> {
                AutoReply.clearNever();
                AutoReply.setNeverRules(new ArrayList<>());
                rebuild();
            });
        }
        showDialog(b.create());
    }

    private void askNeverRule() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(4), AndroidUtilities.dp(24), 0);
        EditTextBoldCursor et = field("", LocaleController.getString(R.string.GhostAutoReplyNeverHint), true);
        box.addView(et, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyNeverAdd));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
            ArrayList<String> rules = AutoReply.neverRules();
            String text = et.getText() == null ? "" : et.getText().toString();
            for (String line : text.split("[\\n,;]")) {
                line = line.trim();
                if (!line.isEmpty() && !rules.contains(line)) rules.add(line);
            }
            AutoReply.setNeverRules(rules);
            rebuild();
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
    }

    private void showLog() {
        ArrayList<AutoReply.LogItem> items = AutoReply.log();
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("dd.MM HH:mm", Locale.US);
        for (AutoReply.LogItem l : items) {
            TLRPC.User u = MessagesController.getInstance(l.account).getUser(l.dialogId);
            sb.append(f.format(new Date(l.date * 1000L))).append(" · ")
                    .append(u != null ? UserObject.getUserName(u) : String.valueOf(l.dialogId)).append('\n')
                    .append("   ").append(l.text.length() > 60 ? l.text.substring(0, 60) + "…" : l.text).append("\n\n");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(R.string.GhostAutoReplyLog));
        b.setMessage(sb.length() == 0 ? LocaleController.getString(R.string.GhostAutoReplyLogEmpty) : sb.toString().trim());
        b.setPositiveButton(LocaleController.getString(R.string.OK), null);
        if (!items.isEmpty()) {
            b.setNeutralButton(LocaleController.getString(R.string.GhostAutoReplyLogClear), (d, w) -> AutoReply.clearLog());
        }
        showDialog(b.create());
    }

    @Override
    public void onResume() {
        super.onResume();
        if (list != null) {
            rebuild();
        }
    }
}
