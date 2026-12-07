package com.ibek.ghost;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;

/** «Скрыть лишнее»: убрать из интерфейса то, чем не пользуешься */
public class HideButtonsActivity extends BaseFragment {

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.GhostHideButtons));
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

        TextCheckCell ads = new TextCheckCell(context);
        ads.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        ads.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostHideAds), LocaleController.getString(R.string.GhostHideAdsInfo),
                Extras.get(Extras.HIDE_ADS, true), true, true);
        ads.setOnClickListener(v -> {
            boolean val = !Extras.get(Extras.HIDE_ADS, true);
            Extras.set(Extras.HIDE_ADS, val);
            ads.setChecked(val);
        });
        list.addView(ads);
        add(context, list, Extras.HIDE_STORIES, R.string.GhostHideStoriesBar, R.string.GhostHideStoriesBarInfo, true);
        add(context, list, Extras.HIDE_PREMIUM, R.string.GhostHidePremium, R.string.GhostHidePremiumInfo, true);
        add(context, list, Extras.HIDE_GIFTS, R.string.GhostHideGifts, R.string.GhostHideGiftsInfo, true);
        add(context, list, Extras.HIDE_STAR_BALANCE, R.string.GhostHideStars, R.string.GhostHideStarsInfo, true);

        // Вкладка «Звонки» — встроенная настройка Telegram, дублируем сюда для удобства (для всех аккаунтов)
        TextCheckCell calls = new TextCheckCell(context);
        calls.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        calls.setTextAndValueAndCheck(LocaleController.getString(R.string.GhostHideCalls), LocaleController.getString(R.string.GhostHideCallsInfo),
                !getUserConfig().showCallsTab, true, false);
        calls.setOnClickListener(v -> {
            boolean hide = getUserConfig().showCallsTab;
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    UserConfig.getInstance(a).setShowCallsTab(!hide);
                }
            }
            calls.setChecked(hide);
        });
        list.addView(calls);

        TextInfoPrivacyCell info = new TextInfoPrivacyCell(context);
        info.setText(LocaleController.getString(R.string.GhostHideButtonsInfo));
        list.addView(info);

        fragmentView = scroll;
        fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        return fragmentView;
    }

    private void add(Context context, LinearLayout list, String key, int title, int info, boolean divider) {
        TextCheckCell cell = new TextCheckCell(context);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValueAndCheck(LocaleController.getString(title), LocaleController.getString(info), Extras.get(key), true, divider);
        cell.setOnClickListener(v -> {
            boolean value = !Extras.get(key);
            Extras.set(key, value);
            cell.setChecked(value);
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.storiesUpdated);
        });
        list.addView(cell);
    }
}
