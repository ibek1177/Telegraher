package com.ibek.ghost;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Шаблоны ответов: пишешь в поле ввода «/» + название — появляется подсказка,
 * нажимаешь — в поле подставляется текст шаблона.
 */
public class Templates {

    public static class Item {
        public String name;
        public String text;

        public Item(String name, String text) {
            this.name = name;
            this.text = text;
        }
    }

    private static final String KEY = "templates_json";
    private static ArrayList<Item> cache;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_mode", Context.MODE_PRIVATE);
    }

    public static synchronized ArrayList<Item> list() {
        if (cache == null) {
            cache = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(prefs().getString(KEY, "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    cache.add(new Item(o.optString("n"), o.optString("t")));
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        return new ArrayList<>(cache);
    }

    public static boolean hasAny() {
        return !list().isEmpty();
    }

    private static synchronized void save(ArrayList<Item> items) {
        cache = new ArrayList<>(items);
        try {
            JSONArray arr = new JSONArray();
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("n", it.name);
                o.put("t", it.text);
                arr.put(o);
            }
            prefs().edit().putString(KEY, arr.toString()).apply();
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** Название без «/», пробелов по краям; пробелы внутри заменяются на «_» */
    public static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        name = name.trim();
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        return name.replaceAll("\\s+", "_");
    }

    /** Добавить или заменить. index = -1 — новый. */
    public static void put(int index, String name, String text) {
        ArrayList<Item> items = list();
        Item item = new Item(normalizeName(name), text == null ? "" : text);
        if (index >= 0 && index < items.size()) {
            items.set(index, item);
        } else {
            items.add(item);
        }
        save(items);
    }

    public static void remove(int index) {
        ArrayList<Item> items = list();
        if (index >= 0 && index < items.size()) {
            items.remove(index);
            save(items);
        }
    }

    /** Шаблоны, чьё название начинается с query (query без «/») */
    public static ArrayList<Item> search(String query) {
        String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
        ArrayList<Item> out = new ArrayList<>();
        for (Item it : list()) {
            if (it.name.toLowerCase(Locale.ROOT).startsWith(q)) {
                out.add(it);
            }
        }
        return out;
    }

    /** По строке вида «/название» найти шаблон, иначе null */
    public static Item findByCommand(String command) {
        if (command == null || !command.startsWith("/")) {
            return null;
        }
        String n = command.substring(1);
        for (Item it : list()) {
            if (it.name.equalsIgnoreCase(n)) {
                return it;
            }
        }
        return null;
    }
}
