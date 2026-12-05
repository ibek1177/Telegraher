package com.ibek.ghost;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import org.json.JSONArray;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;

/**
 * Перевод выделенного текста в поле ввода через Google Translate (без Premium).
 * Выделил текст → «Перевести» → выбрал язык → текст заменился переводом.
 */
public class GoogleTranslate {

    /** код → название (на своём языке) */
    private static final String[][] LANGS = {
            {"ru", "Русский"}, {"en", "English"}, {"uz", "Oʻzbekcha"}, {"tr", "Türkçe"},
            {"kk", "Қазақша"}, {"ky", "Кыргызча"}, {"tg", "Тоҷикӣ"}, {"az", "Azərbaycanca"},
            {"uk", "Українська"}, {"de", "Deutsch"}, {"fr", "Français"}, {"es", "Español"},
            {"it", "Italiano"}, {"pt", "Português"}, {"pl", "Polski"}, {"ar", "العربية"},
            {"fa", "فارسی"}, {"hi", "हिन्दी"}, {"zh-CN", "中文"}, {"ja", "日本語"},
            {"ko", "한국어"}, {"ka", "ქართული"}, {"hy", "Հայերեն"}, {"tk", "Türkmençe"},
    };

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_mode", android.content.Context.MODE_PRIVATE);
    }

    private static String nameOf(String code) {
        for (String[] l : LANGS) {
            if (l[0].equals(code)) {
                return l[1];
            }
        }
        return code;
    }

    /** Недавние языки сверху, потом остальные */
    private static ArrayList<String> orderedCodes() {
        ArrayList<String> out = new ArrayList<>();
        String recent = prefs().getString("tr_recent", "");
        for (String c : recent.split(",")) {
            if (!c.isEmpty() && !out.contains(c)) {
                out.add(c);
            }
        }
        for (String[] l : LANGS) {
            if (!out.contains(l[0])) {
                out.add(l[0]);
            }
        }
        return out;
    }

    private static void remember(String code) {
        ArrayList<String> list = new ArrayList<>();
        list.add(code);
        for (String c : prefs().getString("tr_recent", "").split(",")) {
            if (!c.isEmpty() && !list.contains(c) && list.size() < 3) {
                list.add(c);
            }
        }
        prefs().edit().putString("tr_recent", android.text.TextUtils.join(",", list)).apply();
    }

    public interface Callback {
        void onResult(String translated);
    }

    /** Показать выбор языка, перевести и отдать результат */
    public static void pickAndTranslate(Context context, CharSequence text, Callback callback) {
        if (context == null || text == null || text.toString().trim().isEmpty()) {
            return;
        }
        ArrayList<String> codes = orderedCodes();
        CharSequence[] titles = new CharSequence[codes.size()];
        for (int i = 0; i < codes.size(); i++) {
            titles[i] = nameOf(codes.get(i));
        }
        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(R.string.GhostTranslateTo));
        b.setItems(titles, (d, which) -> {
            String code = codes.get(which);
            remember(code);
            translate(context, text.toString(), code, callback);
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        b.show();
    }

    private static void translate(Context context, String text, String target, Callback callback) {
        AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
        progress.show();
        Utilities.globalQueue.postRunnable(() -> {
            String result = null;
            try {
                result = request(text, target);
            } catch (Throwable t) {
                FileLog.e(t);
            }
            final String r = result;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (r == null || r.isEmpty()) {
                    Toast.makeText(context, LocaleController.getString(R.string.GhostTranslateFailed), Toast.LENGTH_SHORT).show();
                } else {
                    callback.onResult(r);
                }
            });
        });
    }

    /** Перевод входящего сообщения: окно с переводом, «Копировать», «Другой язык» */
    public static void showForMessage(org.telegram.ui.ActionBar.BaseFragment fragment, CharSequence text) {
        Context context = fragment.getParentActivity();
        if (context == null || text == null || text.toString().trim().isEmpty()) {
            return;
        }
        String target = prefs().getString("tr_incoming", defaultTarget());
        translateMessage(fragment, text.toString(), target);
    }

    private static String defaultTarget() {
        try {
            String lang = LocaleController.getInstance().getCurrentLocale().getLanguage();
            if (lang != null && !lang.isEmpty()) {
                return lang;
            }
        } catch (Throwable ignore) {
        }
        return "ru";
    }

    private static void translateMessage(org.telegram.ui.ActionBar.BaseFragment fragment, String text, String target) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER);
        progress.setCanCancel(false);
        progress.show();
        Utilities.globalQueue.postRunnable(() -> {
            String[] result = null;
            try {
                result = requestFull(text, target);
            } catch (Throwable t) {
                FileLog.e(t);
            }
            final String[] r = result;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (r == null || r[0].isEmpty()) {
                    Toast.makeText(context, LocaleController.getString(R.string.GhostTranslateFailed), Toast.LENGTH_SHORT).show();
                    return;
                }
                AlertDialog.Builder b = new AlertDialog.Builder(context);
                b.setTitle(nameOf(r[1]) + " → " + nameOf(target));
                b.setMessage(r[0]);
                b.setPositiveButton(LocaleController.getString(R.string.Copy), (d, w) -> {
                    AndroidUtilities.addToClipboard(r[0]);
                    Toast.makeText(context, LocaleController.getString(R.string.TextCopied), Toast.LENGTH_SHORT).show();
                });
                b.setNeutralButton(LocaleController.getString(R.string.GhostTranslateOther), (d, w) -> {
                    ArrayList<String> codes = orderedCodes();
                    CharSequence[] titles = new CharSequence[codes.size()];
                    for (int i = 0; i < codes.size(); i++) {
                        titles[i] = nameOf(codes.get(i));
                    }
                    AlertDialog.Builder lb = new AlertDialog.Builder(context);
                    lb.setTitle(LocaleController.getString(R.string.GhostTranslateTo));
                    lb.setItems(titles, (d2, which) -> {
                        String code = codes.get(which);
                        remember(code);
                        prefs().edit().putString("tr_incoming", code).apply();
                        translateMessage(fragment, text, code);
                    });
                    fragment.showDialog(lb.create());
                });
                b.setNegativeButton(LocaleController.getString(R.string.Close), null);
                fragment.showDialog(b.create());
            });
        });
    }

    private static String request(String text, String target) throws Exception {
        return requestFull(text, target)[0];
    }

    /** [перевод, код исходного языка] */
    private static String[] requestFull(String text, String target) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl="
                + URLEncoder.encode(target, "UTF-8") + "&q=" + URLEncoder.encode(text, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
        if (c.getResponseCode() != 200) {
            throw new Exception("HTTP " + c.getResponseCode());
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        }
        c.disconnect();
        JSONArray root = new JSONArray(bos.toString("UTF-8"));
        JSONArray parts = root.getJSONArray(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONArray p = parts.optJSONArray(i);
            if (p != null && !p.isNull(0)) {
                sb.append(p.getString(0));
            }
        }
        String detected = root.length() > 2 && !root.isNull(2) ? root.optString(2, "auto") : "auto";
        return new String[]{sb.toString(), detected};
    }
}
