package com.ibek.ghost;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

/** Мелкие переключатели большого обновления (качество фото, скрытие кнопок и т.п.) */
public class Extras {

    public static final String MAX_PHOTO = "max_photo_quality";

    // скрытие лишнего интерфейса
    public static final String HIDE_STORIES = "hide_stories_bar";
    public static final String HIDE_PREMIUM = "hide_premium";
    public static final String HIDE_GIFTS = "hide_gifts";
    public static final String HIDE_CONTACTS_TAB = "hide_contacts_tab";
    public static final String HIDE_CALLS_TAB = "hide_calls_tab";
    public static final String HIDE_STAR_BALANCE = "hide_star_balance";
    public static final String HIDE_ADS = "hide_sponsored";
    public static final String SAVE_SECRET_MEDIA = "save_view_once";

    // общая лента аккаунтов
    public static final String UNIFIED_INBOX = "unified_inbox";

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_extras", Context.MODE_PRIVATE);
    }

    public static boolean get(String key) {
        return prefs().getBoolean(key, false);
    }

    public static boolean get(String key, boolean def) {
        return prefs().getBoolean(key, def);
    }

    public static void set(String key, boolean value) {
        prefs().edit().putBoolean(key, value).apply();
    }

    public static int getInt(String key, int def) {
        return prefs().getInt(key, def);
    }

    public static void setInt(String key, int value) {
        prefs().edit().putInt(key, value).apply();
    }

    public static boolean maxPhotoQuality() {
        return get(MAX_PHOTO);
    }
}
