package com.ibek.ghost;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.widget.Toast;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.TranscribeButton;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Расшифровка голосовых и кружков прямо на телефоне (Vosk), без Premium и без интернета.
 * Модель языка (~45–50 МБ) скачивается один раз.
 * Текст встаёт под голосовым так же, как у Premium-расшифровки.
 */
public class VoiceToText {

    public static final String LANG_RU = "ru";
    public static final String LANG_UZ = "uz";

    private static final String KEY_LANG = "stt_lang";
    private static final int SAMPLE_RATE = 16000;

    private static volatile boolean busy;
    private static Model loadedModel;
    private static String loadedLang;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("ghost_mode", Context.MODE_PRIVATE);
    }

    public static String lang() {
        String l = prefs().getString(KEY_LANG, LANG_RU);
        return LANG_UZ.equals(l) ? LANG_UZ : LANG_RU;
    }

    public static void setLang(String lang) {
        prefs().edit().putString(KEY_LANG, LANG_UZ.equals(lang) ? LANG_UZ : LANG_RU).apply();
    }

    public static String langTitle(String lang) {
        return LocaleController.getString(LANG_UZ.equals(lang) ? R.string.GhostSttLangUz : R.string.GhostSttLangRu);
    }

    private static String modelName(String lang) {
        return LANG_UZ.equals(lang) ? "vosk-model-small-uz-0.22" : "vosk-model-small-ru-0.22";
    }

    private static File modelsRoot() {
        return new File(ApplicationLoader.applicationContext.getFilesDir(), "vosk");
    }

    private static File modelDir(String lang) {
        return new File(modelsRoot(), modelName(lang));
    }

    public static boolean modelReady(String lang) {
        return new File(modelDir(lang), ".ready").exists();
    }

    public static void deleteModel(String lang) {
        synchronized (VoiceToText.class) {
            if (loadedModel != null && lang.equals(loadedLang)) {
                try {
                    loadedModel.close();
                } catch (Throwable ignore) {
                }
                loadedModel = null;
                loadedLang = null;
            }
        }
        deleteRecursive(modelDir(lang));
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteRecursive(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    public static boolean canTranscribe(MessageObject mo) {
        return mo != null && mo.messageOwner != null && (mo.isVoice() || mo.isRoundVideo()) && !mo.isVoiceOnce() && !mo.isRoundOnce();
    }

    // ---------------- Точка входа из меню сообщения ----------------

    public static void transcribe(BaseFragment fragment, MessageObject mo) {
        Context context = fragment.getParentActivity();
        if (context == null || !canTranscribe(mo)) {
            return;
        }
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(context, LocaleController.getString(R.string.GhostSttOldAndroid), Toast.LENGTH_LONG).show();
            return;
        }
        if (busy) {
            Toast.makeText(context, LocaleController.getString(R.string.GhostSttBusy), Toast.LENGTH_SHORT).show();
            return;
        }
        File audio = findLocalFile(mo);
        if (audio == null) {
            // докачать и попросить нажать ещё раз
            if (mo.getDocument() != null) {
                FileLoader.getInstance(mo.currentAccount).loadFile(mo.getDocument(), mo, FileLoader.PRIORITY_HIGH, 0);
            }
            Toast.makeText(context, LocaleController.getString(R.string.GhostSttDownloadingAudio), Toast.LENGTH_LONG).show();
            return;
        }
        if (useGoogle() && googleAvailable(context)) {
            runGoogle(fragment, mo, audio, () -> runVosk(fragment, mo, audio));
            return;
        }
        runVosk(fragment, mo, audio);
    }

    private static void runVosk(BaseFragment fragment, MessageObject mo, File audio) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            busy = false;
            return;
        }
        String lang = lang();
        if (!modelReady(lang)) {
            busy = false;
            AlertDialog.Builder b = new AlertDialog.Builder(context);
            b.setTitle(LocaleController.getString(R.string.GhostSttTitle));
            b.setMessage(LocaleController.formatString(R.string.GhostSttModelAsk, langTitle(lang)));
            b.setPositiveButton(LocaleController.getString(R.string.GhostSttModelDownload), (d, w) -> downloadModel(fragment, lang, () -> run(fragment, mo, audio, lang)));
            b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
            fragment.showDialog(b.create());
            return;
        }
        run(fragment, mo, audio, lang);
    }

    // ---------------- Google (через системное распознавание Android 13+) ----------------

    private static final String KEY_ENGINE = "stt_engine_google";

    public static boolean useGoogle() {
        return prefs().getBoolean(KEY_ENGINE, true);
    }

    public static void setUseGoogle(boolean v) {
        prefs().edit().putBoolean(KEY_ENGINE, v).apply();
    }

    private static android.content.ComponentName googleComponent(Context context) {
        android.content.ComponentName cn = new android.content.ComponentName("com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService");
        try {
            context.getPackageManager().getServiceInfo(cn, 0);
            return cn;
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean googleAvailable(Context context) {
        if (Build.VERSION.SDK_INT < 33) {
            return false;
        }
        try {
            return googleComponent(context) != null || android.speech.SpeechRecognizer.isRecognitionAvailable(context);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Распознать файл через сервис Google; при любой ошибке вызвать fallback (Vosk) */
    private static void runGoogle(BaseFragment fragment, MessageObject mo, File audio, Runnable fallback) {
        Context context = fragment.getParentActivity();
        busy = true;
        try {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.voice_to_text, LocaleController.getString(R.string.GhostSttWorking)).show();
        } catch (Throwable ignore) {
        }
        new Thread(() -> {
            byte[] pcm = null;
            try {
                pcm = decodeToPcm16kMono(audio);
            } catch (Throwable t) {
                FileLog.e(t);
            }
            final byte[] data = pcm;
            AndroidUtilities.runOnUIThread(() -> {
                if (data == null || data.length == 0) {
                    busy = false;
                    Toast.makeText(context, LocaleController.getString(R.string.GhostSttFailed), Toast.LENGTH_LONG).show();
                    return;
                }
                startGoogleRecognizer(context, mo, data, fallback);
            });
        }, "ghost-stt-decode").start();
    }

    private static void startGoogleRecognizer(Context context, MessageObject mo, byte[] pcm, Runnable fallback) {
        if (Build.VERSION.SDK_INT < 33) {
            busy = false;
            fallback.run();
            return;
        }
        final android.speech.SpeechRecognizer recognizer;
        android.os.ParcelFileDescriptor[] pipe;
        try {
            android.content.ComponentName cn = googleComponent(context);
            recognizer = cn != null ? android.speech.SpeechRecognizer.createSpeechRecognizer(context, cn) : android.speech.SpeechRecognizer.createSpeechRecognizer(context);
            pipe = android.os.ParcelFileDescriptor.createPipe();
        } catch (Throwable t) {
            FileLog.e(t);
            busy = false;
            fallback.run();
            return;
        }
        final StringBuilder sb = new StringBuilder();
        final boolean[] finished = {false};
        final android.os.ParcelFileDescriptor[] pipeRef = pipe;
        Runnable closePipe = () -> {
            for (android.os.ParcelFileDescriptor fd : pipeRef) {
                try {
                    fd.close();
                } catch (Throwable ignore) {
                }
            }
        };
        Runnable finish = () -> {
            if (finished[0]) {
                return;
            }
            finished[0] = true;
            busy = false;
            try {
                recognizer.destroy();
            } catch (Throwable ignore) {
            }
            closePipe.run();
            String text = sb.toString().trim();
            applyResult(mo, text.isEmpty() ? LocaleController.getString(R.string.GhostSttEmpty) : capitalize(text));
        };
        recognizer.setRecognitionListener(new android.speech.RecognitionListener() {
            private void collect(android.os.Bundle results) {
                if (results == null) {
                    return;
                }
                java.util.ArrayList<String> list = results.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty() && list.get(0) != null && !list.get(0).trim().isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    sb.append(list.get(0).trim());
                }
            }

            @Override
            public void onSegmentResults(android.os.Bundle segmentResults) {
                collect(segmentResults);
            }

            @Override
            public void onEndOfSegmentedSession() {
                finish.run();
            }

            @Override
            public void onResults(android.os.Bundle results) {
                collect(results);
                finish.run();
            }

            @Override
            public void onError(int error) {
                if (finished[0]) {
                    return;
                }
                if (sb.length() > 0 || error == android.speech.SpeechRecognizer.ERROR_NO_MATCH || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    finish.run(); // что успели — показываем
                    return;
                }
                finished[0] = true;
                busy = false;
                try {
                    recognizer.destroy();
                } catch (Throwable ignore) {
                }
                closePipe.run();
                FileLog.d("ghost stt google error " + error + ", fallback to vosk");
                Toast.makeText(context, LocaleController.getString(R.string.GhostSttGoogleFailed), Toast.LENGTH_SHORT).show();
                fallback.run();
            }

            @Override public void onReadyForSpeech(android.os.Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(android.os.Bundle partialResults) { }
            @Override public void onEvent(int eventType, android.os.Bundle params) { }
        });

        String primary = LANG_UZ.equals(lang()) ? "uz-UZ" : "ru-RU";
        Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, primary);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, false);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0]);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT);
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE);
        // длинное голосовое — не останавливаться на первой паузе
        intent.putExtra(android.speech.RecognizerIntent.EXTRA_SEGMENTED_SESSION, android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE);
        if (Build.VERSION.SDK_INT >= 34) {
            // речь вперемешку: разрешаем русский и узбекский, переключение внутри записи
            java.util.ArrayList<String> allowed = new java.util.ArrayList<>();
            allowed.add("ru-RU");
            allowed.add("uz-UZ");
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, allowed);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, android.speech.RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, allowed);
        }

        try {
            recognizer.startListening(intent);
        } catch (Throwable t) {
            FileLog.e(t);
            busy = false;
            try {
                recognizer.destroy();
            } catch (Throwable ignore) {
            }
            closePipe.run();
            fallback.run();
            return;
        }

        // пишем звук в трубу в фоне
        final android.os.ParcelFileDescriptor writeSide = pipe[1];
        new Thread(() -> {
            try (java.io.OutputStream os = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(writeSide)) {
                int chunk = 3200; // 100 мс
                for (int off = 0; off < pcm.length; off += chunk) {
                    os.write(pcm, off, Math.min(chunk, pcm.length - off));
                }
                // немного тишины в конце, чтобы распознавание закрыло последний кусок
                os.write(new byte[SAMPLE_RATE * 2]);
            } catch (Throwable t) {
                FileLog.d("ghost stt pipe closed: " + t);
            }
        }, "ghost-stt-pipe").start();

        // страховка: если сервис так и не ответил
        long timeoutMs = 30_000L + (long) pcm.length / (SAMPLE_RATE * 2) * 1000L * 2;
        AndroidUtilities.runOnUIThread(() -> {
            if (!finished[0]) {
                if (sb.length() > 0) {
                    finish.run();
                } else {
                    finished[0] = true;
                    busy = false;
                    try {
                        recognizer.destroy();
                    } catch (Throwable ignore) {
                    }
                    closePipe.run();
                    fallback.run();
                }
            }
        }, timeoutMs);
    }

    private static File findLocalFile(MessageObject mo) {
        try {
            if (mo.messageOwner.attachPath != null && mo.messageOwner.attachPath.length() > 0) {
                File f = new File(mo.messageOwner.attachPath);
                if (f.exists() && f.length() > 0) {
                    return f;
                }
            }
            File f = FileLoader.getInstance(mo.currentAccount).getPathToMessage(mo.messageOwner);
            if (f != null && f.exists() && f.length() > 0) {
                return f;
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return null;
    }

    // ---------------- Модель ----------------

    public static void downloadModel(BaseFragment fragment, String lang, Runnable onReady) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        final AlertDialog progress = new AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING);
        progress.setTitle(LocaleController.getString(R.string.GhostSttModelDownloading));
        progress.setMessage(langTitle(lang));
        progress.setCanCancel(false);
        progress.show();

        final boolean[] cancelled = {false};
        new Thread(() -> {
            String error = null;
            File root = modelsRoot();
            File tmpZip = new File(root, modelName(lang) + ".zip.part");
            try {
                //noinspection ResultOfMethodCallIgnored
                root.mkdirs();
                URL url = new URL("https://alphacephei.com/vosk/models/" + modelName(lang) + ".zip");
                HttpURLConnection c = (HttpURLConnection) url.openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                if (code != 200) {
                    throw new Exception("HTTP " + code);
                }
                long total = c.getContentLengthLong();
                try (InputStream in = new BufferedInputStream(c.getInputStream()); OutputStream out = new FileOutputStream(tmpZip)) {
                    byte[] buf = new byte[64 * 1024];
                    long done = 0;
                    int lastPercent = -1;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int p = (int) (done * 90 / total);
                            if (p != lastPercent) {
                                lastPercent = p;
                                AndroidUtilities.runOnUIThread(() -> progress.setProgress(p));
                            }
                        }
                    }
                }
                c.disconnect();

                // распаковка: в архиве одна папка с именем модели
                deleteRecursive(modelDir(lang));
                String rootPath = root.getCanonicalPath() + File.separator;
                try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(tmpZip)))) {
                    ZipEntry e;
                    byte[] buf = new byte[64 * 1024];
                    while ((e = zin.getNextEntry()) != null) {
                        File outFile = new File(root, e.getName());
                        // защита от «../» в архиве
                        if (!outFile.getCanonicalPath().startsWith(rootPath)) {
                            continue;
                        }
                        if (e.isDirectory()) {
                            //noinspection ResultOfMethodCallIgnored
                            outFile.mkdirs();
                            continue;
                        }
                        //noinspection ResultOfMethodCallIgnored
                        outFile.getParentFile().mkdirs();
                        try (OutputStream out = new FileOutputStream(outFile)) {
                            int n;
                            while ((n = zin.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                        }
                    }
                }
                if (!modelDir(lang).isDirectory()) {
                    throw new Exception("bad archive");
                }
                //noinspection ResultOfMethodCallIgnored
                new File(modelDir(lang), ".ready").createNewFile();
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpZip.delete();
            }
            final String err = error;
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (err != null || !modelReady(lang)) {
                    Toast.makeText(context, LocaleController.getString(R.string.GhostSttModelFailed), Toast.LENGTH_LONG).show();
                } else if (onReady != null && !cancelled[0]) {
                    onReady.run();
                }
            });
        }, "ghost-vosk-download").start();
    }

    private static synchronized Model model(String lang) throws Exception {
        if (loadedModel != null && lang.equals(loadedLang)) {
            return loadedModel;
        }
        if (loadedModel != null) {
            try {
                loadedModel.close();
            } catch (Throwable ignore) {
            }
            loadedModel = null;
        }
        loadedModel = new Model(modelDir(lang).getAbsolutePath());
        loadedLang = lang;
        return loadedModel;
    }

    // ---------------- Распознавание ----------------

    private static void run(BaseFragment fragment, MessageObject mo, File audio, String lang) {
        busy = true;
        try {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.voice_to_text, LocaleController.getString(R.string.GhostSttWorking)).show();
        } catch (Throwable ignore) {
        }
        new Thread(() -> {
            String text = null;
            try {
                byte[] pcm = decodeToPcm16kMono(audio);
                Recognizer rec = new Recognizer(model(lang), SAMPLE_RATE);
                StringBuilder sb = new StringBuilder();
                int chunk = 8192;
                for (int off = 0; off < pcm.length; off += chunk) {
                    int len = Math.min(chunk, pcm.length - off);
                    byte[] part = new byte[len];
                    System.arraycopy(pcm, off, part, 0, len);
                    if (rec.acceptWaveForm(part, len)) {
                        append(sb, rec.getResult());
                    }
                }
                append(sb, rec.getFinalResult());
                rec.close();
                text = sb.toString().trim();
            } catch (Throwable t) {
                FileLog.e(t);
            }
            final String result = text;
            AndroidUtilities.runOnUIThread(() -> {
                busy = false;
                Context ctx = fragment.getParentActivity() != null ? fragment.getParentActivity() : ApplicationLoader.applicationContext;
                if (result == null) {
                    Toast.makeText(ctx, LocaleController.getString(R.string.GhostSttFailed), Toast.LENGTH_LONG).show();
                    return;
                }
                applyResult(mo, result.isEmpty() ? LocaleController.getString(R.string.GhostSttEmpty) : capitalize(result));
            });
        }, "ghost-vosk-stt").start();
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) {
            return s;
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static void append(StringBuilder sb, String json) {
        try {
            String t = new JSONObject(json).optString("text", "").trim();
            if (!t.isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(t);
            }
        } catch (Exception ignore) {
        }
    }

    /** Показать текст под голосовым — тем же механизмом, что и Premium-расшифровка */
    private static void applyResult(MessageObject mo, String text) {
        if (mo.messageOwner.voiceTranscriptionId == 0) {
            mo.messageOwner.voiceTranscriptionId = -Math.abs(Utilities_random());
        }
        long tid = mo.messageOwner.voiceTranscriptionId;
        mo.messageOwner.voiceTranscription = text;
        mo.messageOwner.voiceTranscriptionOpen = true;
        mo.messageOwner.voiceTranscriptionFinal = true;
        if (mo.isRoundVideo()) {
            TranscribeButton.openVideoTranscription(mo);
        }
        // пересобрать подпись и заставить ячейку перерисоваться сразу
        try {
            mo.caption = null;
            mo.generateCaption();
        } catch (Throwable ignore) {
        }
        mo.forceUpdate = true;
        MessagesStorage.getInstance(mo.currentAccount).updateMessageVoiceTranscription(mo.getDialogId(), mo.getId(), text, mo.messageOwner);
        NotificationCenter.getInstance(mo.currentAccount).postNotificationName(NotificationCenter.voiceTranscriptionUpdate, mo, (Long) tid, text, (Boolean) true, (Boolean) true);
    }

    private static long Utilities_random() {
        long v = org.telegram.messenger.Utilities.random.nextLong();
        return v == Long.MIN_VALUE || v == 0 ? 1 : v;
    }

    /** Ogg/Opus (голосовые) или mp4 (кружки) → PCM 16 бит, моно, 16 кГц */
    private static byte[] decodeToPcm16kMono(File file) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getAbsolutePath());
        int track = -1;
        MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                track = i;
                fmt = f;
                break;
            }
        }
        if (track < 0) {
            ex.release();
            throw new Exception("no audio track");
        }
        ex.selectTrack(track);
        MediaCodec codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0);
        codec.start();

        int srcRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 48000;
        int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

        ByteArrayOutputStream mono = new ByteArrayOutputStream();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false, outputDone = false;
        long guard = 0;
        while (!outputDone && guard++ < 2_000_000) {
            if (!inputDone) {
                int in = codec.dequeueInputBuffer(10000);
                if (in >= 0) {
                    ByteBuffer buf = codec.getInputBuffer(in);
                    int size = ex.readSampleData(buf, 0);
                    if (size < 0) {
                        codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        codec.queueInputBuffer(in, 0, size, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int out = codec.dequeueOutputBuffer(info, 10000);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat of = codec.getOutputFormat();
                if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                }
                if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                }
            } else if (out >= 0) {
                ByteBuffer ob = codec.getOutputBuffer(out);
                if (ob != null && info.size > 0) {
                    ob.position(info.offset);
                    ob.limit(info.offset + info.size);
                    ByteBuffer le = ob.slice().order(ByteOrder.LITTLE_ENDIAN);
                    int frames = info.size / 2 / Math.max(1, channels);
                    for (int i = 0; i < frames; i++) {
                        int sum = 0;
                        for (int ch = 0; ch < channels; ch++) {
                            sum += le.getShort((i * channels + ch) * 2);
                        }
                        short s = (short) (sum / Math.max(1, channels));
                        mono.write(s & 0xff);
                        mono.write((s >> 8) & 0xff);
                    }
                }
                codec.releaseOutputBuffer(out, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                }
            }
        }
        codec.stop();
        codec.release();
        ex.release();
        return resample(mono.toByteArray(), srcRate, SAMPLE_RATE);
    }

    /** Линейная передискретизация PCM16 моно */
    private static byte[] resample(byte[] src, int srcRate, int dstRate) {
        if (srcRate == dstRate || srcRate <= 0) {
            return src;
        }
        int srcSamples = src.length / 2;
        int dstSamples = (int) ((long) srcSamples * dstRate / srcRate);
        byte[] dst = new byte[dstSamples * 2];
        double ratio = (double) srcRate / dstRate;
        for (int i = 0; i < dstSamples; i++) {
            double pos = i * ratio;
            int i0 = (int) pos;
            int i1 = Math.min(i0 + 1, srcSamples - 1);
            double frac = pos - i0;
            // небольшое усреднение вокруг точки, чтобы не было «звона» при понижении частоты
            int s0 = sampleAt(src, i0);
            int s1 = sampleAt(src, i1);
            int v = (int) Math.round(s0 + (s1 - s0) * frac);
            if (ratio >= 2 && i0 > 0 && i1 < srcSamples - 1) {
                v = (sampleAt(src, i0 - 1) + 2 * v + sampleAt(src, i1 + 1)) / 4;
            }
            if (v > Short.MAX_VALUE) v = Short.MAX_VALUE;
            if (v < Short.MIN_VALUE) v = Short.MIN_VALUE;
            dst[i * 2] = (byte) (v & 0xff);
            dst[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
        }
        return dst;
    }

    private static int sampleAt(byte[] b, int i) {
        return (short) ((b[i * 2] & 0xff) | (b[i * 2 + 1] << 8));
    }
}
