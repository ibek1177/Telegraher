package com.ibek.ghost;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

/** Настройки ИИ-помощника: ключ, о себе, метка, стоп-слова, автоответ через ИИ */
public class AiSettingsActivity extends BaseFragment {

    private LinearLayout list;
    private Context ctx;

    @Override
    public View createView(Context context) {
        ctx = context;
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostAi));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) finishFragment();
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

    private TextSettingsCell row(int title, String value, boolean divider, View.OnClickListener click) {
        TextSettingsCell c = new TextSettingsCell(ctx);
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

    private static String shortText(String s) {
        if (TextUtils.isEmpty(s)) return "—";
        s = s.replace('\n', ' ');
        return s.length() > 24 ? s.substring(0, 24) + "…" : s;
    }

    private void rebuild() {
        list.removeAllViews();

        HeaderCell h = new HeaderCell(ctx);
        h.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        h.setText(LocaleController.getString(R.string.GhostAiKeyHeader));
        list.addView(h);
        String k = AiAssistant.key();
        String keyLabel = AiAssistant.hasOwnKey() ? "•••• " + k.substring(Math.max(0, k.length() - 4))
                : AiAssistant.hasKey() ? LocaleController.getString(R.string.GhostAiKeyBuiltIn) : LocaleController.getString(R.string.GhostAiKeyNone);
        row(R.string.GhostAiKey, keyLabel, true,
                v -> editText(R.string.GhostAiKey, R.string.GhostAiKeyHint, "", false, true, t -> {
                    AiAssistant.setKey(t);
                    rebuild();
                }));
        row(R.string.GhostAiTest, "", false, v -> test());
        info(R.string.GhostAiKeyInfo);

        HeaderCell h2 = new HeaderCell(ctx);
        h2.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        h2.setText(LocaleController.getString(R.string.GhostAiStyle));
        list.addView(h2);
        row(R.string.GhostAiAbout, shortText(AiAssistant.about()), true,
                v -> editText(R.string.GhostAiAbout, R.string.GhostAiAboutHint, AiAssistant.about(), true, false, t -> {
                    AiAssistant.setAbout(t);
                    rebuild();
                }));
        row(R.string.GhostAiStop, shortText(AiAssistant.stopWords()), true,
                v -> editText(R.string.GhostAiStop, R.string.GhostAiStopHint, AiAssistant.stopWords(), true, false, t -> {
                    AiAssistant.setStopWords(t);
                    rebuild();
                }));
        TextCheckCell marker = new TextCheckCell(ctx);
        marker.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        marker.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostAiMarker), LocaleController.getString(R.string.GhostAiMarkerInfo),
                AiAssistant.marker(), true, true);
        marker.setOnClickListener(v -> {
            AiAssistant.setMarker(!AiAssistant.marker());
            marker.setChecked(AiAssistant.marker());
        });
        list.addView(marker);
        TextCheckCell auto = new TextCheckCell(ctx);
        auto.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        auto.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostAiAuto), LocaleController.getString(R.string.GhostAiAutoInfo),
                AiAssistant.autoReplyAi(), true, true);
        auto.setOnClickListener(v -> {
            AiAssistant.setAutoReplyAi(!AiAssistant.autoReplyAi());
            auto.setChecked(AiAssistant.autoReplyAi());
        });
        list.addView(auto);
        row(R.string.GhostAiOpenAutoReply, "", false, v -> presentFragment(new AutoReplyActivity()));
        info(R.string.GhostAiStyleInfo);
    }

    private void editText(int title, int hint, String value, boolean multi, boolean password, Utilities1 done) {
        EditTextBoldCursor et = new EditTextBoldCursor(ctx);
        et.setText(value);
        et.setHint(LocaleController.getString(hint));
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            et.setSingleLine(true);
        } else if (multi) {
            et.setMaxLines(8);
        } else {
            et.setSingleLine(true);
        }
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setCursorSize(AndroidUtilities.dp(20));
        et.setCursorWidth(1.5f);
        LinearLayout box = new LinearLayout(ctx);
        box.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(6), AndroidUtilities.dp(24), 0);
        box.addView(et, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setTitle(LocaleController.getString(title));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> done.run(et.getText() == null ? "" : et.getText().toString()));
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
    }

    interface Utilities1 {
        void run(String s);
    }

    private void test() {
        if (!AiAssistant.hasKey()) {
            AlertDialog.Builder b = new AlertDialog.Builder(ctx);
            b.setTitle(LocaleController.getString(R.string.GhostAi));
            b.setMessage(LocaleController.getString(R.string.GhostAiNoKey));
            b.setPositiveButton(LocaleController.getString(R.string.OK), null);
            showDialog(b.create());
            return;
        }
        AlertDialog progress = new AlertDialog(ctx, AlertDialog.ALERT_TYPE_SPINNER);
        showDialog(progress);
        long self = getUserConfig().getClientUserId();
        AiAssistant.generate(currentAccount, self, (text, error) -> {
            progress.dismiss();
            AlertDialog.Builder b = new AlertDialog.Builder(ctx);
            b.setTitle(LocaleController.getString(error == null ? R.string.GhostAiTestOk : R.string.GhostAiError));
            b.setMessage(error == null ? text : error);
            b.setPositiveButton(LocaleController.getString(R.string.OK), null);
            showDialog(b.create());
        });
    }
}
