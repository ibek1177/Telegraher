package com.ibek.ghost;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * ИИ-помощник: пишет ответ в стиле пользователя.
 * Стиль берётся из его собственных сообщений в локальной базе, контекст — из последних сообщений чата.
 * Модель — Groq (OpenAI-совместимый API), ключ вводит сам пользователь, хранится только на телефоне.
 */
public class AiAssistant {

    public static final String DEFAULT_MODEL = "openai/gpt-oss-120b";
    /** у бесплатного Groq лимит считается на каждую модель отдельно — при лимите/недоступности идём по списку */
    private static final String[] MODELS = {"openai/gpt-oss-120b", "qwen/qwen3.8-27b", "openai/gpt-oss-20b", "llama-3.3-70b-versatile", "llama-3.1-8b-instant"};
    public static final String MARKER = " 🤖";
    public static final String DEFAULT_STOP = "срочно, позвони, перезвони, деньги, займи, переведи, карта, пароль, код";

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_ai", Context.MODE_PRIVATE);
    }

    private static String builtInKey;

    /** ключ из настроек; если не задан — встроенный при сборке (секрет GHOST_GROQ_KEY в GitHub) */
    public static String key() {
        String k = prefs().getString("key", "");
        if (!TextUtils.isEmpty(k)) return k;
        if (builtInKey == null) {
            builtInKey = "";
            try (java.io.InputStream in = ApplicationLoader.applicationContext.getAssets().open("ghost_ai.bin")) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[512];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                byte[] x = android.util.Base64.decode(bo.toByteArray(), android.util.Base64.DEFAULT);
                for (int i = 0; i < x.length; i++) x[i] ^= 0x5A;
                builtInKey = new String(x, "UTF-8").trim();
            } catch (Throwable ignore) {
            }
        }
        return builtInKey;
    }

    public static boolean hasOwnKey() {
        return !TextUtils.isEmpty(prefs().getString("key", ""));
    }

    public static void setKey(String k) {
        prefs().edit().putString("key", k == null ? "" : k.trim()).apply();
    }

    public static boolean hasKey() {
        return !TextUtils.isEmpty(key());
    }

    public static String model() {
        return prefs().getString("model", DEFAULT_MODEL);
    }

    public static void setModel(String m) {
        prefs().edit().putString("model", m).apply();
    }

    public static String about() {
        return prefs().getString("about", "");
    }

    public static void setAbout(String s) {
        prefs().edit().putString("about", s == null ? "" : s.trim()).apply();
    }

    public static boolean marker() {
        return prefs().getBoolean("marker", true);
    }

    public static void setMarker(boolean v) {
        prefs().edit().putBoolean("marker", v).apply();
    }

    public static String stopWords() {
        return prefs().getString("stop", DEFAULT_STOP);
    }

    public static void setStopWords(String s) {
        prefs().edit().putString("stop", s == null ? "" : s).apply();
    }

    /** автоответчик пишет через ИИ вместо готовых ответов */
    public static boolean autoReplyAi() {
        return prefs().getBoolean("autoreply_ai", false);
    }

    public static void setAutoReplyAi(boolean v) {
        prefs().edit().putBoolean("autoreply_ai", v).apply();
    }

    /** есть ли в сообщении стоп-слово — тогда ИИ не отвечает сам */
    public static boolean hasStopWord(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String lower = text.toLowerCase();
        for (String w : stopWords().toLowerCase().split(",")) {
            w = w.trim();
            if (!w.isEmpty() && lower.contains(w)) return true;
        }
        return false;
    }

    // ---------- локальная база ----------

    private static ArrayList<TLRPC.Message> query(int account, String sql) {
        ArrayList<TLRPC.Message> out = new ArrayList<>();
        MessagesStorage storage = MessagesStorage.getInstance(account);
        CountDownLatch latch = new CountDownLatch(1);
        storage.getStorageQueue().postRunnable(() -> {
            SQLiteCursor cursor = null;
            try {
                cursor = storage.getDatabase().queryFinalized(sql);
                long selfId = UserConfig.getInstance(account).clientUserId;
                while (cursor.next()) {
                    NativeByteBuffer data = cursor.byteBufferValue(0);
                    if (data != null) {
                        TLRPC.Message m = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                        if (m != null) {
                            m.readAttachPath(data, selfId);
                            out.add(m);
                        }
                        data.reuse();
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                if (cursor != null) cursor.dispose();
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException ignore) {
        }
        return out;
    }

    private static String textOf(TLRPC.Message m) {
        if (m == null) return "";
        String t = m.message == null ? "" : m.message.trim();
        if (t.isEmpty() && m.media != null && !(m.media instanceof TLRPC.TL_messageMediaEmpty)) {
            if (m.media instanceof TLRPC.TL_messageMediaPhoto) return "[фото]";
            if (m.media.document != null) {
                for (TLRPC.DocumentAttribute a : m.media.document.attributes) {
                    if (a instanceof TLRPC.TL_documentAttributeAudio && a.voice) return "[голосовое]";
                    if (a instanceof TLRPC.TL_documentAttributeSticker) return "[стикер]";
                    if (a instanceof TLRPC.TL_documentAttributeVideo) return a.round_message ? "[кружок]" : "[видео]";
                }
                return "[файл]";
            }
            return "[вложение]";
        }
        return t;
    }

    /** твои сообщения: сначала из этого чата, потом из остальных личных */
    private static ArrayList<String> styleSamples(int account, long dialogId) {
        ArrayList<String> out = new ArrayList<>();
        ArrayList<TLRPC.Message> here = query(account, String.format(Locale.US,
                "SELECT data FROM messages_v2 WHERE uid = %d AND out = 1 ORDER BY date DESC LIMIT 60", dialogId));
        ArrayList<TLRPC.Message> other = query(account, String.format(Locale.US,
                "SELECT data FROM messages_v2 WHERE out = 1 AND uid > 0 AND uid != %d ORDER BY date DESC LIMIT 200", dialogId));
        int chars = 0;
        for (ArrayList<TLRPC.Message> list : new ArrayList[]{here, other}) {
            for (TLRPC.Message m : list) {
                String t = m.message == null ? "" : m.message.trim();
                if (t.isEmpty() || t.length() > 300 || t.endsWith(MARKER.trim())) continue;
                out.add(t);
                chars += t.length();
                if (out.size() >= 120 || chars > 6000) return out;
            }
        }
        return out;
    }

    private static String transcript(int account, long dialogId, String partnerName) {
        ArrayList<TLRPC.Message> last = query(account, String.format(Locale.US,
                "SELECT data FROM messages_v2 WHERE uid = %d ORDER BY date DESC LIMIT 30", dialogId));
        Collections.reverse(last);
        StringBuilder sb = new StringBuilder();
        for (TLRPC.Message m : last) {
            String t = textOf(m);
            if (t.isEmpty()) continue;
            if (t.length() > 500) t = t.substring(0, 500) + "…";
            sb.append(m.out ? "Я" : partnerName).append(": ").append(t).append('\n');
        }
        return sb.toString();
    }

    private static final String MAT_RE = "(?iu)(\\bх[уy][йияеёю]|п[иi][з3]д|\\b[её]б[аaиуеёл]|(за|вы|по|у|на|отъ|подъ|долбо|раз)[её]б|бл[яa]д|\\bбля|\\bсук[аиу]\\b|мудак|мудил|пид[оа]р|г[ао]ндон|залуп|шлюх|\\bхер[ня]|fuck|shit|bitch)";
    private static java.util.regex.Pattern MAT;

    /** шаблон мата; если движок регулярок телефона что-то не понял — фильтр просто выключается, без вылета */
    private static java.util.regex.Pattern mat() {
        if (MAT == null) {
            try {
                MAT = java.util.regex.Pattern.compile(MAT_RE);
            } catch (Throwable t) {
                FileLog.e(t);
                MAT = java.util.regex.Pattern.compile("(?iu)(п[иi][з3]д|бл[яa]д|мудак|пид[оа]р|fuck)");
            }
        }
        return MAT;
    }

    /** есть ли мат или грубость в тексте */
    public static boolean hasMat(String text) {
        return !TextUtils.isEmpty(text) && mat().matcher(text).find();
    }

    private static String maskMat(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?iu)\\S*(" + mat().pattern().substring(5) + ")\\S*").matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String w = m.group();
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(w.charAt(0) + "***"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** как ты обращаешься к этому человеку: true — на «вы» */
    private static boolean formalHere(int account, long dialogId) {
        ArrayList<TLRPC.Message> mine = query(account, String.format(Locale.US,
                "SELECT data FROM messages_v2 WHERE uid = %d AND out = 1 ORDER BY date DESC LIMIT 80", dialogId));
        java.util.regex.Pattern vy = java.util.regex.Pattern.compile("(?iu)\\b(вы|вас|вам|вами|ваш\\w*)\\b|(?iu)\\b(siz|sizga|sizni|sizning)\\b");
        java.util.regex.Pattern ty = java.util.regex.Pattern.compile("(?iu)\\b(ты|тебя|тебе|тобой|твой|твоя|твоё|твои)\\b|(?iu)\\b(sen|senga|seni|sening)\\b");
        int f = 0, t = 0;
        for (TLRPC.Message m : mine) {
            if (m.message == null) continue;
            if (vy.matcher(m.message).find()) f++;
            if (ty.matcher(m.message).find()) t++;
        }
        return f > t;
    }

    private static String buildSystem(String myName, String partnerName, ArrayList<String> samples, boolean formal, boolean group) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ты отвечаешь в Telegram вместо человека по имени ").append(myName)
                .append(" в переписке с ").append(partnerName).append(". Пиши так, будто ответ пишет он сам.\n")
                .append("Точно копируй его манеру: длину сообщений, язык и смешение языков, сленг, сокращения, ")
                .append("заглавные буквы или их отсутствие, знаки препинания, смайлики, обращение на «ты» или «вы».\n")
                .append("Правила:\n")
                .append("- Ответь одним сообщением, обычно коротким, как он.\n")
                .append("- Отвечай на последнее сообщение собеседника по смыслу разговора.\n")
                .append("- Не выдумывай факты о его жизни. Если не знаешь ответа — уклончиво: «позже отвечу», «гляну и напишу».\n")
                .append("- Не обещай встреч, денег, переводов, сроков и не соглашайся на договорённости от его имени.\n")
                .append("- Не пиши, что ты ИИ или бот, и не объясняй ничего — выведи только текст сообщения, без кавычек.\n")
                .append("Культура общения (обязательно, важнее копирования стиля):\n")
                .append("- Никакого мата, оскорблений, грубости и пошлости — даже если они есть в его примерах или собеседник грубит. Мат из стиля не копируй.\n")
                .append("- Соблюдай субординацию: со старшими, начальством, клиентами и малознакомыми — вежливо и уважительно, на «вы», без панибратства и фамильярного сленга.\n")
                .append("- Если собеседник грубит или провоцирует — спокойно и вежливо, без ответной грубости.\n")
                .append("- Не шути на острые темы (политика, религия, национальности), не обсуждай третьих лиц.\n")
                .append(formal
                        ? "- К этому собеседнику он обращается на «вы» — сохраняй «вы» и уважительный тон.\n"
                        : "- С этим собеседником можно на «ты», как он обычно пишет, но всё равно без грубостей.\n")
                .append(group ? "- Это групповой чат: пиши аккуратно, ведь сообщение видят все участники.\n" : "");
        String about = about();
        if (!TextUtils.isEmpty(about)) {
            sb.append("\nЧто он сам рассказал о себе:\n").append(about).append('\n');
        }
        if (!samples.isEmpty()) {
            sb.append("\nПримеры его настоящих сообщений (по ним понимай стиль):\n");
            for (String s : samples) sb.append("• ").append(s.replace('\n', ' ')).append('\n');
        }
        return sb.toString();
    }

    private static String post(String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/chat/completions").openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(40000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Authorization", "Bearer " + key());
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes("UTF-8"));
        }
        int code = c.getResponseCode();
        java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
        }
        c.disconnect();
        if (code >= 400) {
            String msg = sb.toString();
            try {
                msg = new JSONObject(msg).getJSONObject("error").optString("message", msg);
            } catch (Throwable ignore) {
            }
            throw new Exception("HTTP " + code + ": " + msg);
        }
        return sb.toString();
    }

    /** убираем «размышления» моделей (<think>…</think>) */
    private static String cleanAnswer(String t) {
        if (t == null) return "";
        t = t.replaceAll("(?s)<think>.*?</think>", "");
        int open = t.indexOf("<think>");
        if (open >= 0) t = t.substring(0, open);
        return t.trim();
    }

    private static volatile int modelIndex;
    private static volatile long modelIndexDay;

    /** запрос к Groq; если модель упёрлась в лимит или её нет — пробуем следующую (до конца суток помним) */
    private static JSONObject postWithFallback(JSONObject req) throws Exception {
        long day = System.currentTimeMillis() / 86_400_000L;
        if (day != modelIndexDay) {
            modelIndexDay = day;
            modelIndex = 0;
        }
        Exception last = null;
        String own = prefs().getString("model", "");
        for (int attempt = 0; attempt < MODELS.length; attempt++) {
            int idx = (modelIndex + attempt) % MODELS.length;
            String m = !TextUtils.isEmpty(own) && attempt == 0 ? own : MODELS[idx];
            req.put("model", m);
            req.remove("reasoning_effort");
            if (m.startsWith("openai/gpt-oss")) {
                req.put("reasoning_effort", "low");
            }
            try {
                JSONObject resp = new JSONObject(post(req.toString()));
                if (attempt > 0 && TextUtils.isEmpty(own)) modelIndex = idx;
                String c = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
                if (!cleanAnswer(c).isEmpty()) return resp;
                last = new Exception("empty answer from " + m);
            } catch (Exception e) {
                last = e;
                String msg = e.getMessage() == null ? "" : e.getMessage();
                boolean tryNext = msg.contains("HTTP 429") || msg.contains("HTTP 404") || msg.contains("HTTP 400")
                        || msg.contains("HTTP 503") || msg.contains("HTTP 500") || msg.contains("model");
                if (!tryNext) throw e;
            }
        }
        throw last != null ? last : new Exception("no models");
    }

    public interface Result {
        void done(String text, String error);
    }

    /** Сочинить ответ для чата. Результат — в UI-потоке. */
    public static void generate(int account, long dialogId, Result result) {
        if (!hasKey()) {
            AndroidUtilities.runOnUIThread(() -> result.done(null, "no_key"));
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            String text = null, error = null;
            boolean censored = false;
            try {
                MessagesController mc = MessagesController.getInstance(account);
                TLRPC.User me = UserConfig.getInstance(account).getCurrentUser();
                String myName = me != null ? UserObject.getFirstName(me) : "я";
                String partner;
                if (dialogId > 0) {
                    TLRPC.User u = mc.getUser(dialogId);
                    partner = u != null ? UserObject.getFirstName(u) : "Собеседник";
                } else {
                    TLRPC.Chat ch = mc.getChat(-dialogId);
                    partner = ch != null ? "участники чата «" + ch.title + "»" : "Собеседник";
                }
                String chat = transcript(account, dialogId, dialogId > 0 ? partner : "Собеседник");
                ArrayList<String> samples = styleSamples(account, dialogId);
                // примеры с матом в обучение стиля не берём
                for (int i = samples.size() - 1; i >= 0; i--) {
                    if (hasMat(samples.get(i))) samples.remove(i);
                }
                boolean formal = formalHere(account, dialogId);
                JSONObject req = new JSONObject();
                req.put("model", MODELS[0]);
                req.put("temperature", 0.8);
                req.put("max_tokens", 1200);
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "system").put("content", buildSystem(myName, partner, samples, formal, dialogId < 0)));
                msgs.put(new JSONObject().put("role", "user").put("content",
                        "Переписка (последние сообщения):\n" + chat + "\nНапиши следующее сообщение от «Я»."));
                req.put("messages", msgs);
                JSONObject resp = postWithFallback(req);
                text = cleanAnswer(resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", ""));
                if (hasMat(text)) {
                    // вторая попытка с жёстким требованием, если модель всё-таки выругалась
                    msgs.put(new JSONObject().put("role", "assistant").put("content", text));
                    msgs.put(new JSONObject().put("role", "user").put("content",
                            "В ответе есть грубые или нецензурные слова. Перепиши вежливо и культурно, без мата, сохранив смысл. Выведи только текст."));
                    req.put("temperature", 0.4);
                    resp = postWithFallback(req);
                    text = cleanAnswer(resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", ""));
                    if (hasMat(text)) text = maskMat(text);
                    censored = true;
                }
                if (text.startsWith("Я:")) text = text.substring(2).trim();
                if (text.length() > 1 && (text.startsWith("\"") && text.endsWith("\"") || text.startsWith("«") && text.endsWith("»"))) {
                    text = text.substring(1, text.length() - 1).trim();
                }
                if (text.isEmpty()) error = "empty";
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String ft = text, fe = error;
            AndroidUtilities.runOnUIThread(() -> result.done(fe == null ? ft : null, fe));
        });
    }
}
