package com.ibek.ghost;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;

import java.io.OutputStream;
import java.util.ArrayList;

/**
 * Распознавание PCM (16 кГц, моно, 16 бит) системным сервисом распознавания (Android 13+).
 * Перебирает варианты, пока какой-то не сработает:
 * 1) сервис Google, длинная сессия, русский+узбекский вперемешку;
 * 2) сервис Google, простой режим (запись режется на куски ~12 с);
 * 3) распознавание по умолчанию (что выбрано в системе), простой режим;
 * 4) распознавание на устройстве, простой режим.
 */
class GoogleStt {

    interface Callback {
        void onDone(String text);

        /** все варианты не сработали; errors — коды ошибок для показа */
        void onFail(String errors);
    }

    private static final int SAMPLE_RATE = 16000;
    private static final int MODE_GOOGLE_ADVANCED = 0;
    private static final int MODE_GOOGLE_BASIC = 1;
    private static final int MODE_DEFAULT_BASIC = 2;
    private static final int MODE_ON_DEVICE_BASIC = 3;

    private final Context context;
    private final byte[] pcm;
    private final String primaryLang;
    private final Callback callback;
    private final StringBuilder errors = new StringBuilder();
    private final ArrayList<Integer> modes = new ArrayList<>();
    /** для каждого режима — сервис (null = системный по умолчанию / на устройстве) и метка для кода ошибки */
    private final ArrayList<ComponentName> modeServices = new ArrayList<>();
    private final ArrayList<String> modeLabels = new ArrayList<>();
    private int modeIndex = -1;
    private int currentIndex = -1;

    GoogleStt(Context context, byte[] pcm, String primaryLang, Callback callback) {
        this.context = context;
        this.pcm = pcm;
        this.primaryLang = primaryLang;
        this.callback = callback;
        // все сервисы распознавания на телефоне; сервисы Google — первыми
        ArrayList<ComponentName> services = new ArrayList<>();
        try {
            java.util.List<android.content.pm.ResolveInfo> list = context.getPackageManager()
                    .queryIntentServices(new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0);
            for (android.content.pm.ResolveInfo ri : list) {
                if (ri.serviceInfo != null) {
                    services.add(new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name));
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        ComponentName google = googleComponent(context);
        if (google != null && !services.contains(google)) {
            services.add(0, google);
        }
        java.util.Collections.sort(services, (a, b) -> Integer.compare(rank(a), rank(b)));
        for (ComponentName cn : services) {
            String label = label(cn);
            if (cn.getPackageName().startsWith("com.google.")) {
                add(MODE_GOOGLE_ADVANCED, cn, label + "+");
            }
            add(MODE_GOOGLE_BASIC, cn, label);
        }
        add(MODE_DEFAULT_BASIC, null, "S");
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                    add(MODE_ON_DEVICE_BASIC, null, "D");
                }
            } catch (Throwable ignore) {
            }
        }
        FileLog.d("ghost stt services: " + services);
    }

    private void add(int mode, ComponentName cn, String label) {
        modes.add(mode);
        modeServices.add(cn);
        modeLabels.add(label);
    }

    private static int rank(ComponentName cn) {
        String p = cn.getPackageName();
        if (p.equals("com.google.android.googlequicksearchbox")) return 0;
        if (p.equals("com.google.android.tts")) return 1;
        if (p.startsWith("com.google.")) return 2;
        return 3;
    }

    /** Короткая метка для кода ошибки: G — приложение Google, T — «Распознавание речи Google», X — другие */
    private static String label(ComponentName cn) {
        String p = cn.getPackageName();
        if (p.equals("com.google.android.googlequicksearchbox")) return "G";
        if (p.equals("com.google.android.tts")) return "T";
        if (p.startsWith("com.google.")) return "g";
        String[] parts = p.split("\\.");
        return "X(" + parts[parts.length - 1] + ")";
    }

    static ComponentName googleComponent(Context context) {
        ComponentName cn = new ComponentName("com.google.android.googlequicksearchbox",
                "com.google.android.voicesearch.serviceapi.GoogleRecognitionService");
        try {
            context.getPackageManager().getServiceInfo(cn, 0);
            return cn;
        } catch (Throwable e) {
            return null;
        }
    }

    void start() {
        nextMode();
    }

    private boolean anyEmpty;

    private void nextMode() {
        modeIndex++;
        if (modeIndex >= modes.size()) {
            if (errors.length() == 0 && anyEmpty) {
                callback.onDone(""); // все сервисы честно ничего не расслышали
            } else {
                callback.onFail(errors.length() > 0 ? errors.toString() : "empty");
            }
            return;
        }
        currentIndex = modeIndex;
        int mode = modes.get(modeIndex);
        if (mode == MODE_GOOGLE_ADVANCED) {
            ArrayList<byte[]> one = new ArrayList<>();
            one.add(pcm);
            runChunks(mode, one, 0, new StringBuilder(), true);
        } else {
            runChunks(mode, splitChunks(pcm), 0, new StringBuilder(), false);
        }
    }

    private void addError(int mode, int code) {
        if (errors.length() > 0) {
            errors.append(", ");
        }
        errors.append(currentIndex >= 0 && currentIndex < modeLabels.size() ? modeLabels.get(currentIndex) : modeName(mode)).append(':').append(code);
    }

    private static String modeName(int mode) {
        switch (mode) {
            case MODE_GOOGLE_ADVANCED:
                return "G+";
            case MODE_GOOGLE_BASIC:
                return "G";
            case MODE_DEFAULT_BASIC:
                return "S";
            default:
                return "D";
        }
    }

    private SpeechRecognizer create(int mode) {
        if (mode == MODE_GOOGLE_ADVANCED || mode == MODE_GOOGLE_BASIC) {
            ComponentName cn = currentIndex >= 0 && currentIndex < modeServices.size() ? modeServices.get(currentIndex) : null;
            return cn != null ? SpeechRecognizer.createSpeechRecognizer(context, cn) : null;
        }
        if (mode == MODE_ON_DEVICE_BASIC && Build.VERSION.SDK_INT >= 31) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
        }
        return SpeechRecognizer.createSpeechRecognizer(context);
    }

    /** Распознать куски по очереди; первый кусок упал с «настоящей» ошибкой — пробуем следующий режим */
    private void runChunks(int mode, ArrayList<byte[]> chunks, int index, StringBuilder text, boolean advanced) {
        if (index >= chunks.size()) {
            String result = text.toString().trim();
            if (result.isEmpty()) {
                // сервис ничего не вернул (часто — слушал микрофон вместо файла) — пробуем следующий
                anyEmpty = true;
                if (errors.length() > 0) {
                    errors.append(", ");
                }
                errors.append(currentIndex >= 0 && currentIndex < modeLabels.size() ? modeLabels.get(currentIndex) : modeName(mode)).append(":0");
                nextMode();
            } else {
                callback.onDone(result);
            }
            return;
        }
        recognizeOne(mode, chunks.get(index), advanced, new OneCallback() {
            @Override
            public void onText(String t) {
                if (t != null && !t.trim().isEmpty()) {
                    if (text.length() > 0) {
                        text.append(' ');
                    }
                    text.append(t.trim());
                }
                runChunks(mode, chunks, index + 1, text, advanced);
            }

            @Override
            public void onError(int code) {
                // тишина/непонятно в куске — просто пропускаем его
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    runChunks(mode, chunks, index + 1, text, advanced);
                    return;
                }
                addError(mode, code);
                if (text.length() > 0) {
                    callback.onDone(text.toString().trim()); // что успели — отдаём
                } else {
                    nextMode();
                }
            }
        });
    }

    private interface OneCallback {
        void onText(String text);

        void onError(int code);
    }

    private void recognizeOne(int mode, byte[] audio, boolean advanced, OneCallback cb) {
        final SpeechRecognizer recognizer;
        final ParcelFileDescriptor[] pipe;
        try {
            recognizer = create(mode);
            if (recognizer == null) {
                cb.onError(-1);
                return;
            }
            pipe = ParcelFileDescriptor.createPipe();
        } catch (Throwable t) {
            FileLog.e(t);
            cb.onError(-2);
            return;
        }
        final StringBuilder sb = new StringBuilder();
        final boolean[] finished = {false};
        final Runnable cleanup = () -> {
            try {
                recognizer.destroy();
            } catch (Throwable ignore) {
            }
            for (ParcelFileDescriptor fd : pipe) {
                try {
                    fd.close();
                } catch (Throwable ignore) {
                }
            }
        };
        final Runnable done = () -> {
            if (finished[0]) {
                return;
            }
            finished[0] = true;
            cleanup.run();
            cb.onText(sb.toString());
        };
        recognizer.setRecognitionListener(new RecognitionListener() {
            private void collect(Bundle results) {
                if (results == null) {
                    return;
                }
                ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty() && list.get(0) != null && !list.get(0).trim().isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    sb.append(list.get(0).trim());
                }
            }

            @Override
            public void onSegmentResults(Bundle segmentResults) {
                collect(segmentResults);
            }

            @Override
            public void onEndOfSegmentedSession() {
                done.run();
            }

            @Override
            public void onResults(Bundle results) {
                collect(results);
                done.run();
            }

            @Override
            public void onError(int error) {
                if (finished[0]) {
                    return;
                }
                if (sb.length() > 0) {
                    done.run();
                    return;
                }
                finished[0] = true;
                cleanup.run();
                FileLog.d("ghost stt mode " + (currentIndex >= 0 && currentIndex < modeLabels.size() ? modeLabels.get(currentIndex) : modeName(mode)) + " error " + error);
                cb.onError(error);
            }

            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle partialResults) { }
            @Override public void onEvent(int eventType, Bundle params) { }
        });

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, primaryLang);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0]);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE);
        if (advanced) {
            intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
            if (Build.VERSION.SDK_INT >= 34) {
                ArrayList<String> allowed = new ArrayList<>();
                allowed.add("ru-RU");
                allowed.add("uz-UZ");
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, allowed);
                intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, allowed);
            }
        } else {
            // не обрывать на коротких паузах внутри куска
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L);
        }

        try {
            recognizer.startListening(intent);
        } catch (Throwable t) {
            FileLog.e(t);
            finished[0] = true;
            cleanup.run();
            cb.onError(-3);
            return;
        }

        final ParcelFileDescriptor writeSide = pipe[1];
        new Thread(() -> {
            try (OutputStream os = new ParcelFileDescriptor.AutoCloseOutputStream(writeSide)) {
                int chunk = 3200; // 100 мс
                for (int off = 0; off < audio.length; off += chunk) {
                    os.write(audio, off, Math.min(chunk, audio.length - off));
                }
                os.write(new byte[SAMPLE_RATE * 2]); // секунда тишины в конце
            } catch (Throwable t) {
                FileLog.d("ghost stt pipe: " + t);
            }
        }, "ghost-stt-pipe").start();

        long timeoutMs = 20_000L + (long) audio.length / (SAMPLE_RATE * 2) * 1000L * 2;
        AndroidUtilities.runOnUIThread(() -> {
            if (!finished[0]) {
                if (sb.length() > 0) {
                    done.run();
                } else {
                    finished[0] = true;
                    cleanup.run();
                    cb.onError(-4);
                }
            }
        }, timeoutMs);
    }

    /** Нарезать на куски до ~12 с, резать в самом тихом месте последних 3 с куска */
    private static ArrayList<byte[]> splitChunks(byte[] pcm) {
        ArrayList<byte[]> out = new ArrayList<>();
        int bytesPerSec = SAMPLE_RATE * 2;
        int maxLen = bytesPerSec * 12;
        int searchLen = bytesPerSec * 3;
        int window = bytesPerSec / 10; // 100 мс
        int pos = 0;
        while (pos < pcm.length) {
            int remaining = pcm.length - pos;
            if (remaining <= maxLen) {
                out.add(java.util.Arrays.copyOfRange(pcm, pos, pcm.length));
                break;
            }
            int bestCut = pos + maxLen;
            long bestEnergy = Long.MAX_VALUE;
            for (int w = pos + maxLen - searchLen; w + window <= pos + maxLen; w += window) {
                long e = 0;
                for (int i = w; i + 1 < w + window; i += 2) {
                    int s = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
                    e += (long) s * s;
                }
                if (e < bestEnergy) {
                    bestEnergy = e;
                    bestCut = w + window / 2;
                }
            }
            bestCut &= ~1;
            out.add(java.util.Arrays.copyOfRange(pcm, pos, bestCut));
            pos = bestCut;
        }
        return out;
    }
}
