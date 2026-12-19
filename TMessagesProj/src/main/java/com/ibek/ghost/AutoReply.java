package com.ibek.ghost;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;

/**
 * Автоответчик. Работает на телефоне: отвечает, когда приложение получает новое сообщение
 * (для этого Telegraher должен иметь разрешение работать в фоне / автозапуск).
 */
public class AutoReply {

    public static final int MODE_ALWAYS = 0;
    public static final int MODE_SCHEDULE = 1;
    public static final int MODE_TIMER = 2;

    public static final int AUD_ALL = 0;
    public static final int AUD_CONTACTS = 1;
    public static final int AUD_EXCEPT = 2;
    public static final int AUD_ONLY = 3;

    public static class Rule {
        public String keyword = ""; // пусто — ответ по умолчанию
        public String text = "";
    }

    public static class LogItem {
        public int account;
        public long dialogId;
        public int date;
        public String text;
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_autoreply", Context.MODE_PRIVATE);
    }

    // ---------- настройки ----------

    public static boolean enabled() {
        return prefs().getBoolean("enabled", false);
    }

    public static void setEnabled(boolean v) {
        prefs().edit().putBoolean("enabled", v).putInt("enabled_at", (int) (System.currentTimeMillis() / 1000)).apply();
    }

    public static int mode() {
        return prefs().getInt("mode", MODE_ALWAYS);
    }

    public static void setMode(int m) {
        prefs().edit().putInt("mode", m).apply();
    }

    /** битовая маска дней: бит 0 — понедельник … бит 6 — воскресенье */
    public static int days() {
        return prefs().getInt("days", 0x7F);
    }

    public static void setDays(int mask) {
        prefs().edit().putInt("days", mask).apply();
    }

    public static int fromMinute() {
        return prefs().getInt("from", 22 * 60);
    }

    public static int toMinute() {
        return prefs().getInt("to", 8 * 60);
    }

    public static void setHours(int from, int to) {
        prefs().edit().putInt("from", from).putInt("to", to).apply();
    }

    public static long timerUntil() {
        return prefs().getLong("until", 0);
    }

    public static void setTimerHours(int hours) {
        prefs().edit().putLong("until", System.currentTimeMillis() + hours * 3600_000L).apply();
    }

    public static int audience() {
        return prefs().getInt("audience", AUD_ALL);
    }

    public static void setAudience(int a) {
        prefs().edit().putInt("audience", a).apply();
    }

    public static int cooldownHours() {
        return prefs().getInt("cooldown", 6);
    }

    public static void setCooldownHours(int h) {
        prefs().edit().putInt("cooldown", h).apply();
    }

    public static boolean onlyOffline() {
        return prefs().getBoolean("only_offline", true);
    }

    public static void setOnlyOffline(boolean v) {
        prefs().edit().putBoolean("only_offline", v).apply();
    }

    public static ArrayList<Rule> rules() {
        ArrayList<Rule> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs().getString("rules", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Rule r = new Rule();
                r.keyword = o.optString("k", "");
                r.text = o.optString("t", "");
                out.add(r);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return out;
    }

    public static void saveRules(ArrayList<Rule> rules) {
        JSONArray arr = new JSONArray();
        try {
            for (Rule r : rules) {
                JSONObject o = new JSONObject();
                o.put("k", r.keyword == null ? "" : r.keyword);
                o.put("t", r.text == null ? "" : r.text);
                arr.put(o);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        prefs().edit().putString("rules", arr.toString()).apply();
    }

    private static String listKey(int account) {
        return "list_" + account;
    }

    public static HashSet<Long> list(int account) {
        HashSet<Long> out = new HashSet<>();
        for (String s : prefs().getString(listKey(account), "").split(",")) {
            try {
                if (!s.isEmpty()) {
                    out.add(Long.parseLong(s));
                }
            } catch (Throwable ignore) {
            }
        }
        return out;
    }

    public static boolean inList(int account, long did) {
        return list(account).contains(did);
    }

    public static void toggleList(int account, long did) {
        HashSet<Long> set = list(account);
        if (!set.remove(did)) {
            set.add(did);
        }
        prefs().edit().putString(listKey(account), TextUtils.join(",", set)).apply();
    }

    public static void clearList() {
        SharedPreferences.Editor e = prefs().edit();
        for (int a = 0; a < 32; a++) {
            e.remove(listKey(a));
        }
        e.apply();
    }

    // ---------- «никогда не отвечать» — отдельно от списка режима «кому» ----------

    private static String neverKey(int account) {
        return "never_" + account;
    }

    public static HashSet<Long> never(int account) {
        HashSet<Long> out = new HashSet<>();
        for (String s : prefs().getString(neverKey(account), "").split(",")) {
            try {
                if (!s.isEmpty()) out.add(Long.parseLong(s));
            } catch (Throwable ignore) {
            }
        }
        return out;
    }

    public static boolean isNever(int account, long did) {
        return never(account).contains(did);
    }

    public static void toggleNever(int account, long did) {
        HashSet<Long> set = never(account);
        if (!set.remove(did)) set.add(did);
        prefs().edit().putString(neverKey(account), TextUtils.join(",", set)).apply();
    }

    public static void clearNever() {
        SharedPreferences.Editor e = prefs().edit();
        for (int a = 0; a < 32; a++) e.remove(neverKey(a));
        e.apply();
    }

    public static int neverSize() {
        int n = 0;
        for (int a = 0; a < 32; a++) n += never(a).size();
        return n;
    }

    /** ручной список «никогда не отвечать»: номера телефонов и @юзернеймы */
    public static ArrayList<String> neverRules() {
        ArrayList<String> out = new ArrayList<>();
        for (String s : prefs().getString("never_rules", "").split("\n")) {
            s = s.trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public static void setNeverRules(ArrayList<String> rules) {
        prefs().edit().putString("never_rules", TextUtils.join("\n", rules)).apply();
    }

    private static String digits(String s) {
        return s == null ? "" : s.replaceAll("[^0-9]", "");
    }

    /** подходит ли человек под номер или юзернейм из ручного списка */
    public static boolean matchesNeverRule(TLRPC.User u) {
        if (u == null) return false;
        String phone = digits(u.phone);
        for (String r : neverRules()) {
            if (r.startsWith("@") || !r.matches(".*[0-9].*")) {
                String name = r.startsWith("@") ? r.substring(1) : r;
                if (name.isEmpty()) continue;
                if (name.equalsIgnoreCase(u.username)) return true;
                if (u.usernames != null) {
                    for (TLRPC.TL_username un : u.usernames) {
                        if (un != null && name.equalsIgnoreCase(un.username)) return true;
                    }
                }
            } else {
                String d = digits(r);
                if (d.length() >= 7 && phone.length() >= 7) {
                    // сравниваем последние 9 цифр, чтобы +998 / 998 / 8 не мешали
                    String a = d.length() > 9 ? d.substring(d.length() - 9) : d;
                    String b = phone.length() > 9 ? phone.substring(phone.length() - 9) : phone;
                    if (a.equals(b)) return true;
                }
            }
        }
        return false;
    }

    public static boolean skipNew() {
        return prefs().getBoolean("skip_new", false);
    }

    public static void setSkipNew(boolean v) {
        prefs().edit().putBoolean("skip_new", v).apply();
    }

    /** писал ли я когда-нибудь этому человеку (по локальной базе) */
    private static boolean iWroteBefore(int account, long did) {
        final boolean[] res = {true}; // если база не ответила — не считаем человека новым
        org.telegram.messenger.MessagesStorage st = org.telegram.messenger.MessagesStorage.getInstance(account);
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        st.getStorageQueue().postRunnable(() -> {
            org.telegram.SQLite.SQLiteCursor c = null;
            try {
                c = st.getDatabase().queryFinalized("SELECT 1 FROM messages_v2 WHERE uid = " + did + " AND out = 1 LIMIT 1");
                res[0] = c.next();
            } catch (Throwable t) {
                FileLog.e(t);
                res[0] = true; // при ошибке не блокируем
            } finally {
                if (c != null) c.dispose();
                latch.countDown();
            }
        });
        try {
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignore) {
        }
        return res[0];
    }

    public static int listSize() {
        int n = 0;
        for (int a = 0; a < 32; a++) {
            n += list(a).size();
        }
        return n;
    }

    public static ArrayList<LogItem> log() {
        ArrayList<LogItem> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs().getString("log", "[]"));
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject o = arr.getJSONObject(i);
                LogItem l = new LogItem();
                l.account = o.optInt("a");
                l.dialogId = o.optLong("d");
                l.date = o.optInt("t");
                l.text = o.optString("x");
                out.add(l);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return out;
    }

    public static void clearLog() {
        prefs().edit().remove("log").apply();
    }

    private static void addLog(int account, long did, String text) {
        try {
            JSONArray arr = new JSONArray(prefs().getString("log", "[]"));
            JSONObject o = new JSONObject();
            o.put("a", account);
            o.put("d", did);
            o.put("t", (int) (System.currentTimeMillis() / 1000));
            o.put("x", text);
            arr.put(o);
            JSONArray trimmed = new JSONArray();
            for (int i = Math.max(0, arr.length() - 200); i < arr.length(); i++) {
                trimmed.put(arr.get(i));
            }
            prefs().edit().putString("log", trimmed.toString()).apply();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    // ---------- логика ----------

    /** Сейчас автоответчик действует? (с учётом режима) */
    public static boolean activeNow() {
        if (!enabled()) {
            return false;
        }
        switch (mode()) {
            case MODE_TIMER:
                return System.currentTimeMillis() < timerUntil();
            case MODE_SCHEDULE: {
                Calendar c = Calendar.getInstance();
                int dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7; // пн=0 … вс=6
                int now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
                int from = fromMinute(), to = toMinute();
                if (from == to) {
                    return (days() & (1 << dow)) != 0;
                }
                if (from < to) {
                    return (days() & (1 << dow)) != 0 && now >= from && now < to;
                }
                // через полночь: вечерняя часть относится к сегодняшнему дню, утренняя — к вчерашнему
                if (now >= from) {
                    return (days() & (1 << dow)) != 0;
                }
                if (now < to) {
                    int prev = (dow + 6) % 7;
                    return (days() & (1 << prev)) != 0;
                }
                return false;
            }
            default:
                return true;
        }
    }

    private static String pickText(String incoming) {
        ArrayList<Rule> rules = rules();
        String lower = incoming == null ? "" : incoming.toLowerCase();
        String def = null;
        for (Rule r : rules) {
            if (TextUtils.isEmpty(r.text)) {
                continue;
            }
            if (TextUtils.isEmpty(r.keyword)) {
                if (def == null) {
                    def = r.text;
                }
                continue;
            }
            for (String k : r.keyword.toLowerCase().split(",")) {
                k = k.trim();
                if (!k.isEmpty() && lower.contains(k)) {
                    return r.text;
                }
            }
        }
        return def;
    }

    /** Вызывается для каждой пачки новых входящих сообщений */
    public static void onNewMessages(int account, ArrayList<MessageObject> messages) {
        if (messages == null || messages.isEmpty() || !activeNow()) {
            return;
        }
        // не держим главный поток: проверки базы и отправка — в фоне
        final ArrayList<MessageObject> copy = new ArrayList<>(messages);
        final boolean appOnScreen = !ApplicationLoader.mainInterfacePaused;
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> handle(account, copy, appOnScreen));
    }

    private static void log(String s) {
        if (org.telegram.messenger.BuildVars.LOGS_ENABLED) FileLog.d("ghost autoreply: " + s);
    }

    private static synchronized void handle(int account, ArrayList<MessageObject> messages, boolean appOnScreen) {
        log("acc=" + account + " msgs=" + messages.size() + " onScreen=" + appOnScreen + " mode=" + mode() + " ai=" + AiAssistant.autoReplyAi());
        try {
            if (onlyOffline() && appOnScreen) {
                return; // ты сейчас в приложении
            }
            int now = ConnectionsManager.getInstance(account).getCurrentTime();
            int enabledAt = prefs().getInt("enabled_at", 0);
            HashSet<Long> done = new HashSet<>();
            for (MessageObject m : messages) {
                if (m == null || m.messageOwner == null || m.isOutOwner()) {
                    continue;
                }
                long did = m.getDialogId();
                if (!DialogObject.isUserDialog(did) || done.contains(did)) {
                    continue;
                }
                // одно и то же сообщение приходит и пушем, и по сети — отвечаем один раз
                String seenKey = "seen_" + account + "_" + did;
                if (m.getId() > 0 && m.getId() <= prefs().getInt(seenKey, 0)) {
                    continue;
                }
                if (m.getId() > 0) {
                    prefs().edit().putInt(seenKey, m.getId()).apply();
                }
                int date = m.messageOwner.date;
                if (date < enabledAt || now - date > 12 * 3600) {
                    continue; // старьё, пришедшее после долгого офлайна
                }
                MessagesController mc = MessagesController.getInstance(account);
                TLRPC.User u = mc.getUser(did);
                if (u == null) {
                    // приложение разбудил пуш — пользователи ещё не загружены в память, берём из базы
                    try {
                        u = org.telegram.messenger.MessagesStorage.getInstance(account).getUserSync(did);
                        if (u != null) {
                            final TLRPC.User fu = u;
                            AndroidUtilities.runOnUIThread(() -> MessagesController.getInstance(account).putUser(fu, true));
                        }
                    } catch (Throwable ignore) {
                    }
                }
                if (u == null || u.bot || u.self || UserObject.isReplyUser(u) || u.id == 777000 || UserObject.isDeleted(u)) {
                    continue;
                }
                if (isNever(account, did) || matchesNeverRule(u)) {
                    continue; // этому человеку не отвечаем никогда — ни шаблонами, ни ИИ
                }
                if (skipNew() && !iWroteBefore(account, did)) {
                    continue; // новый человек, с которым ещё не переписывался
                }
                int aud = audience();
                boolean listed = inList(account, did);
                if (aud == AUD_CONTACTS && !UserObject.isContact(u)
                        || aud == AUD_EXCEPT && listed
                        || aud == AUD_ONLY && !listed) {
                    continue;
                }
                String key = "last_" + account + "_" + did;
                long last = prefs().getLong(key, 0);
                long cd = cooldownHours() * 3600_000L;
                if (System.currentTimeMillis() - last < Math.max(cd, 60_000L)) {
                    continue;
                }
                if (AiAssistant.autoReplyAi() && AiAssistant.hasKey()) {
                    // ИИ отвечает в твоём стиле; на стоп-слова молчит — придёт обычное уведомление
                    if (AiAssistant.hasStopWord(m.messageOwner.message)) {
                        continue;
                    }
                    done.add(did);
                    prefs().edit().putLong(key, System.currentTimeMillis()).apply();
                    final long fdid = did;
                    log("ask ai for " + did);
                    AiAssistant.generate(account, did, (aiText, error) -> {
                        log("ai result for " + fdid + ": " + (error != null ? "error " + error : "ok"));
                        if (TextUtils.isEmpty(aiText)) {
                            return;
                        }
                        String out = AiAssistant.marker() ? aiText + AiAssistant.MARKER : aiText;
                        AccountInstance.getInstance(account).getSendMessagesHelper().sendMessage(SendMessagesHelper.SendMessageParams.of(out, fdid));
                        addLog(account, fdid, "🤖 " + aiText);
                    });
                    continue;
                }
                String text = pickText(m.messageOwner.message);
                if (TextUtils.isEmpty(text)) {
                    continue;
                }
                done.add(did);
                prefs().edit().putLong(key, System.currentTimeMillis()).apply();
                log("send template to " + did);
                final String ftext = text;
                final long fdid2 = did;
                AndroidUtilities.runOnUIThread(() -> AccountInstance.getInstance(account).getSendMessagesHelper()
                        .sendMessage(SendMessagesHelper.SendMessageParams.of(ftext, fdid2)));
                addLog(account, did, text);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
