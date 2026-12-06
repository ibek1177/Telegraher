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
        // локация (если geo = true): координаты + название места/адрес
        public boolean geo;
        public double lat, lon;
        public String title, address;

        public Item(String name, String text) {
            this.name = name;
            this.text = text;
        }

        /** Короткое описание для подсказки и настроек */
        public String preview() {
            if (geo) {
                String place = title != null && !title.isEmpty() ? title : address != null && !address.isEmpty() ? address
                        : String.format(Locale.US, "%.5f, %.5f", lat, lon);
                return "📍 " + place;
            }
            return text;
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
                    Item it = new Item(o.optString("n"), o.optString("t"));
                    if (o.optBoolean("g", false)) {
                        it.geo = true;
                        it.lat = o.optDouble("la", 0);
                        it.lon = o.optDouble("lo", 0);
                        it.title = o.optString("ti", "");
                        it.address = o.optString("ad", "");
                    }
                    cache.add(it);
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
                if (it.geo) {
                    o.put("g", true);
                    o.put("la", it.lat);
                    o.put("lo", it.lon);
                    o.put("ti", it.title == null ? "" : it.title);
                    o.put("ad", it.address == null ? "" : it.address);
                }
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

    /** Сохранить локацию как шаблон */
    public static void putGeo(String name, double lat, double lon, String title, String address) {
        ArrayList<Item> items = list();
        Item item = new Item(normalizeName(name), "");
        item.geo = true;
        item.lat = lat;
        item.lon = lon;
        item.title = title;
        item.address = address;
        items.add(item);
        save(items);
    }

    /** Переименовать (содержимое не трогаем) */
    public static void rename(int index, String name) {
        ArrayList<Item> items = list();
        if (index >= 0 && index < items.size()) {
            items.get(index).name = normalizeName(name);
            save(items);
        }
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
