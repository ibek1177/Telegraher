package com.ibek.ghost;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;

import java.util.ArrayList;

/** Экран «Режим призрака»: главный выключатель и отдельные пункты */
public class GhostSettingsActivity extends BaseFragment {

    private final ArrayList<TextCheckCell> optionCells = new ArrayList<>();

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostMode));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scroll = new ScrollView(context);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);

        // Главный выключатель
        TextCheckCell master = new TextCheckCell(context);
        master.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        master.setTextAndValueAndCheck(
                LocaleController.getString(R.string.GhostModeEnable),
                LocaleController.getString(R.string.GhostModeEnableInfo),
                Ghost.enabled, true, false);
        master.setOnClickListener(v -> {
            boolean value = !Ghost.enabled;
            Ghost.set(Ghost.KEY_ENABLED, value);
            master.setChecked(value);
            updateEnabled();
        });
        list.addView(master);

        TextInfoPrivacyCell masterInfo = new TextInfoPrivacyCell(context);
        masterInfo.setText(LocaleController.getString(R.string.GhostModeWarning));
        list.addView(masterInfo);

        HeaderCell header = new HeaderCell(context);
        header.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        header.setText(LocaleController.getString(R.string.GhostModeWhat));
        list.addView(header);

        addOption(context, list, Ghost.KEY_READ, R.string.GhostHideRead, R.string.GhostHideReadInfo, true);
        addOption(context, list, Ghost.KEY_READ_ON_REPLY, R.string.GhostReadOnReply, R.string.GhostReadOnReplyInfo, true);
        addOption(context, list, Ghost.KEY_ONLINE, R.string.GhostHideOnline, R.string.GhostHideOnlineInfo, true);
        addOption(context, list, Ghost.KEY_TYPING, R.string.GhostHideTyping, R.string.GhostHideTypingInfo, true);
        addOption(context, list, Ghost.KEY_CONTENTS, R.string.GhostHideContents, R.string.GhostHideContentsInfo, true);
        addOption(context, list, Ghost.KEY_STORIES, R.string.GhostHideStories, R.string.GhostHideStoriesInfo, false);

        TextInfoPrivacyCell bottomInfo = new TextInfoPrivacyCell(context);
        bottomInfo.setText(LocaleController.getString(R.string.GhostModeManualRead));
        list.addView(bottomInfo);

        // Другие фишки — работают независимо от режима призрака
        HeaderCell extraHeader = new HeaderCell(context);
        extraHeader.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        extraHeader.setText(LocaleController.getString(R.string.GhostExtras));
        list.addView(extraHeader);
        addExtra(context, list, Ghost.KEY_EDIT_HISTORY, R.string.GhostEditHistory, R.string.GhostEditHistoryInfo, true);
        addExtra(context, list, Ghost.KEY_HIDE_ALL_TAB, R.string.GhostHideAllTab, R.string.GhostHideAllTabInfo, true);
        addExtra(context, list, Ghost.KEY_HIDE_ARCHIVED, R.string.GhostHideArchived, R.string.GhostHideArchivedInfo, false);

        TextInfoPrivacyCell extraInfo = new TextInfoPrivacyCell(context);
        extraInfo.setText(LocaleController.getString(R.string.GhostExtrasInfo));
        list.addView(extraInfo);

        // Большое обновление: новые инструменты
        HeaderCell toolsHeader = new HeaderCell(context);
        toolsHeader.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        toolsHeader.setText(LocaleController.getString(R.string.GhostTools));
        list.addView(toolsHeader);

        // стиль iOS · стекло
        TextCheckCell glassCell = new TextCheckCell(context);
        glassCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        glassCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostGlass), LocaleController.getString(R.string.GhostGlassInfo),
                Glass.active, true, true);
        glassCell.setOnClickListener(v -> {
            Glass.setOn(!Glass.active);
            glassCell.setChecked(Glass.active);
            askRestart();
        });
        list.addView(glassCell);
        addTool(context, list, R.string.GhostGlassBg, R.drawable.msg_background, true, this::chooseGlassBackground);

        TextCheckCell hdCell = new TextCheckCell(context);
        hdCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        hdCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostMaxPhoto), LocaleController.getString(R.string.GhostMaxPhotoInfo),
                Extras.maxPhotoQuality(), true, true);
        hdCell.setOnClickListener(v -> {
            boolean val = !Extras.maxPhotoQuality();
            Extras.set(Extras.MAX_PHOTO, val);
            hdCell.setChecked(val);
        });
        list.addView(hdCell);

        TextCheckCell secretCell = new TextCheckCell(context);
        secretCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        secretCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostSaveSecret), LocaleController.getString(R.string.GhostSaveSecretInfo),
                Extras.get(Extras.SAVE_SECRET_MEDIA, true), true, true);
        secretCell.setOnClickListener(v -> {
            boolean val = !Extras.get(Extras.SAVE_SECRET_MEDIA, true);
            Extras.set(Extras.SAVE_SECRET_MEDIA, val);
            secretCell.setChecked(val);
        });
        list.addView(secretCell);

        TextCheckCell weatherCell = new TextCheckCell(context);
        weatherCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        weatherCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostWeatherShow), LocaleController.getString(R.string.GhostWeatherShowInfo),
                Weather.on(), true, true);
        weatherCell.setOnClickListener(v -> {
            boolean val = !Weather.on();
            Extras.set(Weather.KEY_ON, val);
            weatherCell.setChecked(val);
            if (val) Weather.refresh(true, null);
        });
        list.addView(weatherCell);
        addTool(context, list, R.string.GhostWeatherPlace, R.drawable.msg_location, true, () -> Weather.choosePlace(this, null));

        TextCheckCell fxCell = new TextCheckCell(context);
        fxCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        fxCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostWeatherFx), LocaleController.getString(R.string.GhostWeatherFxInfo),
                NewYear.on(), true, true);
        fxCell.setOnClickListener(v -> {
            boolean val = !NewYear.on();
            NewYear.setOn(val);
            fxCell.setChecked(val);
            if (val) Weather.refresh(false, null);
        });
        list.addView(fxCell);

        TextCheckCell decorCell = new TextCheckCell(context);
        decorCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        decorCell.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostNyCaps), LocaleController.getString(R.string.GhostWeatherDecorInfo),
                NewYear.opt(NewYear.KEY_CAPS), true, true);
        decorCell.setOnClickListener(v -> {
            boolean val = !NewYear.opt(NewYear.KEY_CAPS);
            Extras.set(NewYear.KEY_CAPS, val);
            decorCell.setChecked(val);
            NewYear.refreshAll();
        });
        list.addView(decorCell);

        addTool(context, list, R.string.GhostAi, R.drawable.ghost_ai_sparkle, true, () -> presentFragment(new AiSettingsActivity()));
        addTool(context, list, R.string.GhostAutoReply, R.drawable.msg_bot, true, () -> presentFragment(new AutoReplyActivity()));
        addTool(context, list, R.string.GhostProfileHistory, R.drawable.msg_contacts_time, true, () -> presentFragment(new ProfileHistoryActivity()));
        addTool(context, list, R.string.GhostInbox, R.drawable.msg_list, true, () -> presentFragment(new UnifiedInboxActivity()));
        addTool(context, list, R.string.GhostHideButtons, R.drawable.msg_stories_stealth, false, () -> presentFragment(new HideButtonsActivity()));

        TextInfoPrivacyCell toolsInfo = new TextInfoPrivacyCell(context);
        toolsInfo.setText(LocaleController.getString(R.string.GhostToolsInfo));
        list.addView(toolsInfo);

        // Название приложения — любой может вписать своё
        HeaderCell titleHeader = new HeaderCell(context);
        titleHeader.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        titleHeader.setText(LocaleController.getString(R.string.GhostAppearance));
        list.addView(titleHeader);

        final org.telegram.ui.Cells.TextCell titleCell = new org.telegram.ui.Cells.TextCell(context);
        titleCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        titleCell.setTextAndValueAndIcon(LocaleController.getString(R.string.GhostAppTitle), Ghost.appTitle(), R.drawable.msg_edit, false);
        titleCell.setOnClickListener(v -> showAppTitleDialog(context, titleCell));
        list.addView(titleCell);

        TextInfoPrivacyCell titleInfo = new TextInfoPrivacyCell(context);
        titleInfo.setText(LocaleController.getString(R.string.GhostAppTitleInfo));
        list.addView(titleInfo);

        // Карты (реквизиты)
        HeaderCell cardsHeader = new HeaderCell(context);
        cardsHeader.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cardsHeader.setText(LocaleController.getString(R.string.GhostCardsTitle));
        list.addView(cardsHeader);

        final org.telegram.ui.Cells.TextCell[] cardCells = new org.telegram.ui.Cells.TextCell[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            org.telegram.ui.Cells.TextCell c = new org.telegram.ui.Cells.TextCell(context);
            c.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            cardCells[idx] = c;
            refreshCardCell(c, idx);
            c.setOnClickListener(v -> showCardEditDialog(context, cardCells[idx], idx));
            list.addView(c);
        }

        TextInfoPrivacyCell cardsInfo = new TextInfoPrivacyCell(context);
        cardsInfo.setText(LocaleController.getString(R.string.GhostCardsInfo));
        list.addView(cardsInfo);

        // Шаблоны ответов
        HeaderCell tplHeader = new HeaderCell(context);
        tplHeader.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        tplHeader.setText(LocaleController.getString(R.string.GhostTemplates));
        list.addView(tplHeader);

        templatesBox = new LinearLayout(context);
        templatesBox.setOrientation(LinearLayout.VERTICAL);
        list.addView(templatesBox);
        refreshTemplates(context);

        TextInfoPrivacyCell tplInfo = new TextInfoPrivacyCell(context);
        tplInfo.setText(LocaleController.getString(R.string.GhostTemplatesInfo));
        list.addView(tplInfo);

        // Скачать «Сохранялку»
        org.telegram.ui.Cells.TextCell saverCell = new org.telegram.ui.Cells.TextCell(context);
        saverCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        saverCell.setTextAndIcon(LocaleController.getString(R.string.GhostSaverDownload), R.drawable.msg_download, true);
        saverCell.setOnClickListener(v -> {
            if (getParentActivity() != null) {
                org.telegram.messenger.browser.Browser.openUrlInSystemBrowser(getParentActivity(), "https://github.com/ibek1177/Saver/releases");
            }
        });
        list.addView(saverCell);

        TextInfoPrivacyCell saverInfo = new TextInfoPrivacyCell(context);
        saverInfo.setText(LocaleController.getString(R.string.GhostSaverDownloadInfo));
        list.addView(saverInfo);

        // О программе
        org.telegram.ui.Cells.TextCell aboutCell = new org.telegram.ui.Cells.TextCell(context);
        aboutCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        aboutCell.setTextAndIcon(LocaleController.getString(R.string.GhostAboutTitle), R.drawable.msg_info, false);
        aboutCell.setOnClickListener(v -> com.ibek.ghost.About.show(this));
        list.addView(aboutCell);

        updateEnabled();

        fragmentView = scroll;
        fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        return fragmentView;
    }

    private void addOption(Context context, LinearLayout list, String key, int title, int info, boolean divider) {
        TextCheckCell cell = new TextCheckCell(context);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValueAndCheck(
                LocaleController.getString(title),
                LocaleController.getString(info),
                Ghost.get(key), true, divider);
        cell.setOnClickListener(v -> {
            if (!Ghost.enabled) {
                return;
            }
            boolean value = !Ghost.get(key);
            Ghost.set(key, value);
            cell.setChecked(value);
        });
        optionCells.add(cell);
        list.addView(cell);
    }

    private static final int PICK_GLASS_BG = 7701;

    private void chooseGlassBackground() {
        if (getParentActivity() == null) return;
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity());
        b.setTitle(LocaleController.getString(R.string.GhostGlassBg));
        b.setItems(new CharSequence[]{
                LocaleController.getString(R.string.GhostGlassBgBlobs),
                LocaleController.getString(R.string.GhostGlassBgPick)
        }, (d, which) -> {
            if (which == 0) {
                Glass.setBgMode(0);
                askRestart();
            } else {
                try {
                    android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_GET_CONTENT);
                    i.setType("image/*");
                    startActivityForResult(i, PICK_GLASS_BG);
                } catch (Throwable t) {
                    org.telegram.messenger.FileLog.e(t);
                }
            }
        });
        showDialog(b.create());
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode != PICK_GLASS_BG || resultCode != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            boolean ok = false;
            try (java.io.InputStream in = org.telegram.messenger.ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri);
                 java.io.OutputStream out = new java.io.FileOutputStream(Glass.wallpaperFile())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
                ok = true;
            } catch (Throwable t) {
                org.telegram.messenger.FileLog.e(t);
            }
            final boolean fok = ok;
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                if (fok) {
                    Glass.setBgMode(1);
                    if (!Glass.active) Glass.setOn(true);
                    askRestart();
                }
            });
        });
    }

    /** тема и обои кэшируются при запуске — для полного применения перезапускаем приложение */
    private void askRestart() {
        if (getParentActivity() == null) return;
        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity());
        b.setTitle(LocaleController.getString(R.string.GhostGlass));
        b.setMessage(LocaleController.getString(R.string.GhostGlassRestart));
        b.setPositiveButton(LocaleController.getString(R.string.GhostGlassRestartNow), (d, w) -> restartApp());
        b.setNegativeButton(LocaleController.getString(R.string.GhostGlassLater), null);
        showDialog(b.create());
    }

    private void restartApp() {
        android.app.Activity a = getParentActivity();
        if (a == null) return;
        try {
            android.content.Intent launch = a.getPackageManager().getLaunchIntentForPackage(a.getPackageName());
            if (launch != null) {
                launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                android.app.PendingIntent pi = android.app.PendingIntent.getActivity(a, 7702, launch,
                        android.app.PendingIntent.FLAG_CANCEL_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
                android.app.AlarmManager am = (android.app.AlarmManager) a.getSystemService(Context.ALARM_SERVICE);
                am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 300, pi);
            }
        } catch (Throwable t) {
            org.telegram.messenger.FileLog.e(t);
        }
        a.finishAffinity();
        Runtime.getRuntime().exit(0);
    }

    private void addTool(Context context, LinearLayout list, int title, int icon, boolean divider, Runnable action) {
        org.telegram.ui.Cells.TextCell c = new org.telegram.ui.Cells.TextCell(context);
        c.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        c.setTextAndIcon(LocaleController.getString(title), icon, divider);
        c.setOnClickListener(v -> action.run());
        list.addView(c);
    }

    private void addExtra(Context context, LinearLayout list, String key, int title, int info, boolean divider) {
        TextCheckCell cell = new TextCheckCell(context);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValueAndCheck(
                LocaleController.getString(title),
                LocaleController.getString(info),
                Ghost.get(key), true, divider);
        cell.setOnClickListener(v -> {
            boolean value = !Ghost.get(key);
            Ghost.set(key, value);
            cell.setChecked(value);
        });
        list.addView(cell);
    }

    /** Диалог ввода своего названия приложения */
    private void showAppTitleDialog(Context context, org.telegram.ui.Cells.TextCell cell) {
        final org.telegram.ui.Components.EditTextBoldCursor et = new org.telegram.ui.Components.EditTextBoldCursor(context);
        et.setText(Ghost.appTitle());
        try {
            et.setSelection(et.getText().length());
        } catch (Throwable ignore) {
        }
        et.setHint(Ghost.DEFAULT_APP_TITLE);
        et.setSingleLine(true);
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setCursorSize(org.telegram.messenger.AndroidUtilities.dp(20));
        et.setCursorWidth(1.5f);
        et.setPadding(org.telegram.messenger.AndroidUtilities.dp(24), org.telegram.messenger.AndroidUtilities.dp(10), org.telegram.messenger.AndroidUtilities.dp(24), org.telegram.messenger.AndroidUtilities.dp(10));

        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(R.string.GhostAppTitle));
        b.setView(et);
        b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> {
            String v = et.getText() == null ? "" : et.getText().toString();
            Ghost.setAppTitle(v);
            cell.setTextAndValueAndIcon(LocaleController.getString(R.string.GhostAppTitle), Ghost.appTitle(), R.drawable.msg_edit, false);
        });
        b.setNeutralButton(LocaleController.getString(R.string.GhostAppTitleReset), (d, w) -> {
            Ghost.setAppTitle("");
            cell.setTextAndValueAndIcon(LocaleController.getString(R.string.GhostAppTitle), Ghost.appTitle(), R.drawable.msg_edit, false);
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
        try {
            et.requestFocus();
            org.telegram.messenger.AndroidUtilities.showKeyboard(et);
        } catch (Throwable ignore) {
        }
    }

    private void refreshCardCell(org.telegram.ui.Cells.TextCell cell, int i) {
        String label = Ghost.cardLabel(i);
        String number = Ghost.cardNumber(i);
        String title = (label == null || label.isEmpty()) ? ("Карта " + (i + 1)) : label;
        String value = (number == null || number.isEmpty()) ? LocaleController.getString(R.string.GhostCardEmpty) : number;
        cell.setTextAndValueAndIcon(title, value, R.drawable.msg_copy, i < 2);
    }

    private org.telegram.ui.Components.EditTextBoldCursor makeCardField(Context context, String value, int hintRes, boolean numberMono) {
        org.telegram.ui.Components.EditTextBoldCursor et = new org.telegram.ui.Components.EditTextBoldCursor(context);
        et.setText(value == null ? "" : value);
        et.setHint(LocaleController.getString(hintRes));
        et.setSingleLine(true);
        et.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        et.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        et.setCursorSize(org.telegram.messenger.AndroidUtilities.dp(20));
        et.setCursorWidth(1.5f);
        if (numberMono) {
            et.setTypeface(android.graphics.Typeface.MONOSPACE);
            et.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        }
        try {
            et.setSelection(et.getText().length());
        } catch (Throwable ignore) {
        }
        return et;
    }

    private static String fieldText(org.telegram.ui.Components.EditTextBoldCursor et) {
        return et == null || et.getText() == null ? "" : et.getText().toString();
    }

    private void showCardEditDialog(Context context, org.telegram.ui.Cells.TextCell cell, int i) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = org.telegram.messenger.AndroidUtilities.dp(22);
        box.setPadding(pad, org.telegram.messenger.AndroidUtilities.dp(6), pad, 0);

        final org.telegram.ui.Components.EditTextBoldCursor labelEt = makeCardField(context, Ghost.cardLabel(i), R.string.GhostCardLabelHint, false);
        final org.telegram.ui.Components.EditTextBoldCursor numberEt = makeCardField(context, Ghost.cardNumber(i), R.string.GhostCardNumberHint, true);
        final org.telegram.ui.Components.EditTextBoldCursor holderEt = makeCardField(context, Ghost.cardHolder(i), R.string.GhostCardHolderHint, false);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = org.telegram.messenger.AndroidUtilities.dp(8);
        box.addView(labelEt, lp);
        box.addView(numberEt, lp);
        box.addView(holderEt, lp);

        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(context);
        b.setTitle("Карта " + (i + 1));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
            Ghost.setCard(i, fieldText(labelEt), fieldText(numberEt), fieldText(holderEt));
            refreshCardCell(cell, i);
        });
        b.setNeutralButton(LocaleController.getString(R.string.Clear), (d, w) -> {
            Ghost.setCard(i, "", "", "");
            refreshCardCell(cell, i);
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
        try {
            numberEt.requestFocus();
            org.telegram.messenger.AndroidUtilities.showKeyboard(numberEt);
        } catch (Throwable ignore) {
        }
    }

    private LinearLayout templatesBox;

    private void refreshTemplates(Context context) {
        if (templatesBox == null) {
            return;
        }
        templatesBox.removeAllViews();
        java.util.ArrayList<Templates.Item> items = Templates.list();
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            Templates.Item it = items.get(i);
            org.telegram.ui.Cells.TextCell c = new org.telegram.ui.Cells.TextCell(context);
            c.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            String preview = it.preview().replace('\n', ' ');
            if (preview.length() > 40) {
                preview = preview.substring(0, 40) + "…";
            }
            c.setTextAndValueAndIcon("/" + it.name, preview, R.drawable.msg_edit, true);
            c.setOnClickListener(v -> showTemplateDialog(context, idx));
            templatesBox.addView(c);
        }
        org.telegram.ui.Cells.TextCell add = new org.telegram.ui.Cells.TextCell(context);
        add.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        add.setTextAndIcon(LocaleController.getString(R.string.GhostTemplateAdd), R.drawable.msg_add, false);
        add.setColors(Theme.key_windowBackgroundWhiteBlueIcon, Theme.key_windowBackgroundWhiteBlueButton);
        add.setOnClickListener(v -> showTemplateDialog(context, -1));
        templatesBox.addView(add);
    }

    private void showTemplateDialog(Context context, int index) {
        Templates.Item existing = null;
        java.util.ArrayList<Templates.Item> items = Templates.list();
        if (index >= 0 && index < items.size()) {
            existing = items.get(index);
        }
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = org.telegram.messenger.AndroidUtilities.dp(22);
        box.setPadding(pad, org.telegram.messenger.AndroidUtilities.dp(6), pad, 0);

        final org.telegram.ui.Components.EditTextBoldCursor nameEt = makeCardField(context, existing != null ? existing.name : "", R.string.GhostTemplateNameHint, false);
        final boolean isGeo = existing != null && existing.geo;
        final org.telegram.ui.Components.EditTextBoldCursor textEt = makeCardField(context, existing != null ? existing.text : "", R.string.GhostTemplateTextHint, false);
        textEt.setSingleLine(false);
        textEt.setMaxLines(8);
        textEt.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = org.telegram.messenger.AndroidUtilities.dp(8);
        box.addView(nameEt, lp);
        if (!isGeo) {
            box.addView(textEt, lp);
        }

        org.telegram.ui.ActionBar.AlertDialog.Builder b = new org.telegram.ui.ActionBar.AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(existing == null ? R.string.GhostTemplateAdd : R.string.GhostTemplateEdit));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
            String name = Templates.normalizeName(fieldText(nameEt));
            if (isGeo) {
                if (!name.isEmpty()) {
                    Templates.rename(index, name);
                    refreshTemplates(context);
                }
                return;
            }
            String text = fieldText(textEt);
            if (name.isEmpty() || text.trim().isEmpty()) {
                return;
            }
            Templates.put(index, name, text);
            refreshTemplates(context);
        });
        if (existing != null) {
            b.setNeutralButton(LocaleController.getString(R.string.Delete), (d, w) -> {
                Templates.remove(index);
                refreshTemplates(context);
            });
        }
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        showDialog(b.create());
        try {
            nameEt.requestFocus();
            org.telegram.messenger.AndroidUtilities.showKeyboard(nameEt);
        } catch (Throwable ignore) {
        }
    }

    /** Пока главный выключатель выключен, пункты бледные и не нажимаются */
    private void updateEnabled() {
        for (TextCheckCell cell : optionCells) {
            cell.setAlpha(Ghost.enabled ? 1f : 0.5f);
        }
    }
}
