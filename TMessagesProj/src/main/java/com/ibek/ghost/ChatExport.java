package com.ibek.ghost;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Cells.TextSettingsCell;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Скачивание чата/канала в ZIP: chat.html (открывается в браузере) + папка media.
 * Работает в фоне через {@link ChatExportService}, прогресс — в уведомлении.
 */
public class ChatExport {

    public static class Params {
        public int account;
        public long dialogId;
        public String title;
        public int sinceDate; // 0 — вся история
        public boolean photos = true;
        public boolean videos = true;
        public boolean voices = true;
        public boolean files = true;
        public long maxFileSize = 50L * 1024 * 1024; // 0 — без ограничения
    }

    public interface Progress {
        void update(String text, int percent);

        boolean cancelled();
    }

    static volatile Params pending;
    static volatile boolean running;

    private static final int[] PERIOD_DAYS = {0, 7, 30, 365};
    private static final long[] SIZE_LIMITS = {10L << 20, 50L << 20, 200L << 20, 0};

    // ---------------- Окно настроек ----------------

    public static void showOptions(BaseFragment fragment, long dialogId) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        if (DialogObject.isEncryptedDialog(dialogId)) {
            Toast.makeText(context, LocaleController.getString(R.string.GhostExportSecret), Toast.LENGTH_LONG).show();
            return;
        }
        if (running) {
            Toast.makeText(context, LocaleController.getString(R.string.GhostExportBusy), Toast.LENGTH_LONG).show();
            return;
        }
        final Params p = new Params();
        p.account = fragment.getCurrentAccount();
        p.dialogId = dialogId;
        p.title = dialogTitle(p.account, dialogId);
        final int[] periodIdx = {0};
        final int[] sizeIdx = {1};

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);

        TextSettingsCell periodCell = new TextSettingsCell(context);
        periodCell.setTextAndValue(LocaleController.getString(R.string.GhostExportPeriod), periodTitle(0), true);
        periodCell.setOnClickListener(v -> {
            periodIdx[0] = (periodIdx[0] + 1) % PERIOD_DAYS.length;
            periodCell.setTextAndValue(LocaleController.getString(R.string.GhostExportPeriod), periodTitle(periodIdx[0]), true);
        });
        periodCell.setBackground(Theme.getSelectorDrawable(false));
        box.addView(periodCell);

        TextSettingsCell sizeCell = new TextSettingsCell(context);
        sizeCell.setTextAndValue(LocaleController.getString(R.string.GhostExportMaxSize), sizeTitle(sizeIdx[0]), true);
        sizeCell.setOnClickListener(v -> {
            sizeIdx[0] = (sizeIdx[0] + 1) % SIZE_LIMITS.length;
            sizeCell.setTextAndValue(LocaleController.getString(R.string.GhostExportMaxSize), sizeTitle(sizeIdx[0]), true);
        });
        sizeCell.setBackground(Theme.getSelectorDrawable(false));
        box.addView(sizeCell);

        box.addView(check(context, R.string.GhostExportPhotos, true, v -> p.photos = !p.photos));
        box.addView(check(context, R.string.GhostExportVideos, true, v -> p.videos = !p.videos));
        box.addView(check(context, R.string.GhostExportVoices, true, v -> p.voices = !p.voices));
        box.addView(check(context, R.string.GhostExportFiles, true, v -> p.files = !p.files));

        AlertDialog.Builder b = new AlertDialog.Builder(context);
        b.setTitle(LocaleController.getString(R.string.GhostExportTitle));
        b.setView(box);
        b.setPositiveButton(LocaleController.getString(R.string.GhostExportStart), (d, w) -> {
            int days = PERIOD_DAYS[periodIdx[0]];
            p.sinceDate = days == 0 ? 0 : (int) (System.currentTimeMillis() / 1000L) - days * 86400;
            p.maxFileSize = SIZE_LIMITS[sizeIdx[0]];
            start(context, p);
        });
        b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        fragment.showDialog(b.create());
    }

    private static CheckBoxCell check(Context context, int title, boolean checked, View.OnClickListener toggle) {
        CheckBoxCell cell = new CheckBoxCell(context, 1);
        cell.setBackground(Theme.getSelectorDrawable(false));
        cell.setText(LocaleController.getString(title), "", checked, false);
        cell.setOnClickListener(v -> {
            toggle.onClick(v);
            cell.setChecked(!cell.isChecked(), true);
        });
        return cell;
    }

    private static String periodTitle(int idx) {
        switch (idx) {
            case 1:
                return LocaleController.getString(R.string.GhostExportPeriodWeek);
            case 2:
                return LocaleController.getString(R.string.GhostExportPeriodMonth);
            case 3:
                return LocaleController.getString(R.string.GhostExportPeriodYear);
            default:
                return LocaleController.getString(R.string.GhostExportPeriodAll);
        }
    }

    private static String sizeTitle(int idx) {
        long v = SIZE_LIMITS[idx];
        return v == 0 ? LocaleController.getString(R.string.GhostExportNoLimit) : (v >> 20) + " МБ";
    }

    private static void start(Context context, Params p) {
        pending = p;
        Intent intent = new Intent(context, ChatExportService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
            Toast.makeText(context, LocaleController.getString(R.string.GhostExportStarted), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            FileLog.e(t);
            pending = null;
            Toast.makeText(context, LocaleController.getString(R.string.GhostExportFailed), Toast.LENGTH_LONG).show();
        }
    }

    static String dialogTitle(int account, long dialogId) {
        MessagesController mc = MessagesController.getInstance(account);
        if (dialogId > 0) {
            TLRPC.User u = mc.getUser(dialogId);
            return u != null ? UserObject.getUserName(u) : String.valueOf(dialogId);
        }
        TLRPC.Chat c = mc.getChat(-dialogId);
        return c != null ? c.title : String.valueOf(dialogId);
    }

    // ---------------- Сама выгрузка (поток сервиса) ----------------

    private static class Row {
        int date;
        int id;
        String html;
    }

    /** @return имя сохранённого файла или null */
    static String run(Params p, Progress progress) throws Exception {
        Context ctx = ApplicationLoader.applicationContext;
        MessagesController mc = MessagesController.getInstance(p.account);
        ConnectionsManager cm = ConnectionsManager.getInstance(p.account);
        FileLoader fl = FileLoader.getInstance(p.account);

        String safeTitle = p.title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (safeTitle.isEmpty()) {
            safeTitle = "chat";
        }
        if (safeTitle.length() > 60) {
            safeTitle = safeTitle.substring(0, 60);
        }
        String fileName = safeTitle + " " + new SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(new Date()) + ".zip";

        Uri uri = null;
        File outFile = null;
        OutputStream os;
        ContentResolver resolver = ctx.getContentResolver();
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + Ghost.appTitle());
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) {
                throw new Exception("MediaStore insert failed");
            }
            os = resolver.openOutputStream(uri);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), Ghost.appTitle());
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            outFile = new File(dir, fileName);
            os = new FileOutputStream(outFile);
        }

        boolean ok = false;
        ArrayList<Row> rows = new ArrayList<>();
        HashSet<String> usedNames = new HashSet<>();
        int mediaSaved = 0, mediaSkipped = 0;
        try (ZipOutputStream zip = new ZipOutputStream(os)) {
            zip.setLevel(1);

            // 1) История с сервера, от новых к старым
            int offsetId = 0;
            int fetched = 0;
            int totalCount = 0;
            boolean done = false;
            HashSet<Integer> seenIds = new HashSet<>();
            while (!done) {
                if (progress.cancelled()) {
                    throw new InterruptedException();
                }
                TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
                req.peer = mc.getInputPeer(p.dialogId);
                req.offset_id = offsetId;
                req.limit = 100;
                TLRPC.messages_Messages res = request(cm, req, progress);
                if (res == null || res.messages == null || res.messages.isEmpty()) {
                    break;
                }
                if (res.count > 0) {
                    totalCount = res.count;
                } else if (totalCount == 0) {
                    totalCount = res.messages.size();
                }
                mc.putUsers(res.users, false);
                mc.putChats(res.chats, false);
                for (TLRPC.Message m : res.messages) {
                    if (progress.cancelled()) {
                        throw new InterruptedException();
                    }
                    offsetId = m.id;
                    if (p.sinceDate != 0 && m.date < p.sinceDate) {
                        done = true;
                        break;
                    }
                    if (!seenIds.add(m.id)) {
                        continue;
                    }
                    fetched++;
                    Row row = new Row();
                    row.date = m.date;
                    row.id = m.id;
                    String mediaHtml = "";
                    if (m.media != null && !(m.media instanceof TLRPC.TL_messageMediaEmpty) && !(m.media instanceof TLRPC.TL_messageMediaWebPage)) {
                        int[] counters = new int[2];
                        mediaHtml = saveMedia(p, fl, zip, usedNames, m, false, counters, progress);
                        mediaSaved += counters[0];
                        mediaSkipped += counters[1];
                    }
                    row.html = renderMessage(p, mc, m, mediaHtml, false);
                    rows.add(row);
                    int percent = totalCount > 0 ? Math.min(95, fetched * 95 / totalCount) : 0;
                    progress.update(LocaleController.formatString(R.string.GhostExportProgress, fetched, Math.max(totalCount, fetched)), percent);
                }
                if (res.messages.size() < 100 && !(res instanceof TLRPC.TL_messages_channelMessages) && !(res instanceof TLRPC.TL_messages_messagesSlice)) {
                    break;
                }
            }

            // 2) Удалённые сообщения, сохранённые у нас локально
            ArrayList<TLRPC.Message> deleted = loadDeletedLocal(p.account, p.dialogId);
            for (TLRPC.Message m : deleted) {
                if (seenIds.contains(m.id) || p.sinceDate != 0 && m.date < p.sinceDate) {
                    continue;
                }
                Row row = new Row();
                row.date = m.date;
                row.id = m.id;
                String mediaHtml = "";
                if (m.media != null && !(m.media instanceof TLRPC.TL_messageMediaEmpty) && !(m.media instanceof TLRPC.TL_messageMediaWebPage)) {
                    int[] counters = new int[2];
                    mediaHtml = saveMedia(p, fl, zip, usedNames, m, true, counters, progress);
                    mediaSaved += counters[0];
                    mediaSkipped += counters[1];
                }
                row.html = renderMessage(p, mc, m, mediaHtml, true);
                rows.add(row);
            }

            // 3) HTML по времени
            progress.update(LocaleController.getString(R.string.GhostExportWriting), 97);
            Collections.sort(rows, (a, b) -> a.date != b.date ? Integer.compare(a.date, b.date) : Integer.compare(a.id, b.id));
            StringBuilder html = new StringBuilder();
            html.append("<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>")
                    .append(esc(p.title)).append("</title><style>")
                    .append("body{margin:0;background:#0e1621;color:#e9edef;font:15px/1.4 -apple-system,Roboto,Segoe UI,sans-serif}")
                    .append("header{position:sticky;top:0;background:#17212b;padding:12px 16px;font-weight:600;font-size:17px;border-bottom:1px solid #0b1118}")
                    .append("header small{display:block;font-weight:400;font-size:12px;color:#7f91a4}")
                    .append(".wrap{max-width:760px;margin:0 auto;padding:12px}")
                    .append(".day{text-align:center;margin:14px 0 8px;color:#7f91a4;font-size:13px}")
                    .append(".m{background:#182533;border-radius:12px;padding:8px 12px;margin:6px 0;max-width:85%;word-wrap:break-word}")
                    .append(".m.out{background:#2b5278;margin-left:auto}")
                    .append(".m.del{border:1px dashed #e0565b}")
                    .append(".n{color:#6ab3f3;font-weight:600;font-size:13px;margin-bottom:2px}")
                    .append(".t{white-space:pre-wrap}")
                    .append(".meta{color:#7f91a4;font-size:11px;text-align:right;margin-top:4px}")
                    .append(".fw,.rp{color:#7f91a4;font-size:12px;border-left:2px solid #6ab3f3;padding-left:6px;margin-bottom:4px}")
                    .append(".dl{color:#e0565b;font-size:11px}")
                    .append("img,video{max-width:100%;border-radius:8px;margin:4px 0;display:block}")
                    .append("audio{width:100%;margin:4px 0}")
                    .append("a{color:#6ab3f3}.sk{color:#7f91a4;font-style:italic;font-size:13px}")
                    .append("</style></head><body><header>").append(esc(p.title))
                    .append("<small>").append(esc(LocaleController.formatString(R.string.GhostExportHtmlInfo, rows.size(), new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(new Date()))))
                    .append("</small></header><div class=\"wrap\">\n");
            SimpleDateFormat dayFmt = new SimpleDateFormat("d MMMM yyyy", new Locale("ru"));
            String lastDay = null;
            for (Row r : rows) {
                String day = dayFmt.format(new Date(r.date * 1000L));
                if (!day.equals(lastDay)) {
                    html.append("<div class=\"day\">").append(esc(day)).append("</div>\n");
                    lastDay = day;
                }
                html.append(r.html).append('\n');
            }
            html.append("</div></body></html>");
            zip.putNextEntry(new ZipEntry("chat.html"));
            zip.write(html.toString().getBytes("UTF-8"));
            zip.closeEntry();
            ok = true;
        } finally {
            if (uri != null) {
                if (ok) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    resolver.update(uri, cv, null, null);
                } else {
                    try {
                        resolver.delete(uri, null, null);
                    } catch (Throwable ignore) {
                    }
                }
            } else if (!ok && outFile != null) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
        }
        FileLog.d("ghost export done: " + rows.size() + " messages, media " + mediaSaved + ", skipped " + mediaSkipped);
        return fileName;
    }

    /** Синхронный запрос с ожиданием FLOOD_WAIT */
    private static TLRPC.messages_Messages request(ConnectionsManager cm, TLRPC.TL_messages_getHistory req, Progress progress) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Object> result = new AtomicReference<>();
            AtomicReference<TLRPC.TL_error> error = new AtomicReference<>();
            cm.sendRequest(req, (response, err) -> {
                result.set(response);
                error.set(err);
                latch.countDown();
            });
            latch.await();
            TLRPC.TL_error e = error.get();
            if (e == null) {
                return (TLRPC.messages_Messages) result.get();
            }
            if (e.text != null && e.text.startsWith("FLOOD_WAIT_")) {
                int sec = 5;
                try {
                    sec = Integer.parseInt(e.text.substring("FLOOD_WAIT_".length()));
                } catch (Exception ignore) {
                }
                progress.update(LocaleController.formatString(R.string.GhostExportFloodWait, sec), -1);
                for (int i = 0; i < sec + 1; i++) {
                    if (progress.cancelled()) {
                        throw new InterruptedException();
                    }
                    Thread.sleep(1000);
                }
                continue;
            }
            throw new Exception(e.text);
        }
        throw new Exception("too many retries");
    }

    private static ArrayList<TLRPC.Message> loadDeletedLocal(int account, long dialogId) {
        ArrayList<TLRPC.Message> out = new ArrayList<>();
        MessagesStorage storage = MessagesStorage.getInstance(account);
        CountDownLatch latch = new CountDownLatch(1);
        storage.getStorageQueue().postRunnable(() -> {
            SQLiteCursor cursor = null;
            try {
                cursor = storage.getDatabase().queryFinalized(String.format(Locale.US,
                        "SELECT m.data FROM messages_v2 m INNER JOIN telegraher_message_deletions d ON d.mid = m.mid AND d.uid = m.uid WHERE m.uid = %d", dialogId));
                long selfId = UserConfig.getInstance(account).clientUserId;
                while (cursor.next()) {
                    NativeByteBuffer data = cursor.byteBufferValue(0);
                    if (data != null) {
                        TLRPC.Message m = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                        if (m != null) {
                            m.readAttachPath(data, selfId);
                            m.isDeleted = true;
                            out.add(m);
                        }
                        data.reuse();
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                if (cursor != null) {
                    cursor.dispose();
                }
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException ignore) {
        }
        return out;
    }

    // ---------------- Медиа ----------------

    private static String saveMedia(Params p, FileLoader fl, ZipOutputStream zip, HashSet<String> used, TLRPC.Message m, boolean deleted, int[] counters, Progress progress) {
        try {
            MessageObject mo = new MessageObject(p.account, m, false, false);
            TLRPC.Document doc = m.media.document;
            TLRPC.Photo photo = m.media.photo;
            String kind;
            long size;
            if (photo != null && doc == null) {
                if (!p.photos) {
                    return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportPhoto)) + "]</div>";
                }
                kind = "photo";
                TLRPC.PhotoSize ps = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize());
                size = ps != null ? ps.size : 0;
            } else if (doc != null) {
                if (mo.isSticker() || mo.isAnimatedSticker() || mo.isAnimatedEmoji()) {
                    String emoji = MessageObject.findAnimatedEmojiEmoticon(doc);
                    return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportSticker)) + (TextUtils.isEmpty(emoji) ? "" : " " + esc(emoji)) + "]</div>";
                }
                if (mo.isVoice() || mo.isRoundVideo()) {
                    kind = mo.isVoice() ? "voice" : "round";
                    if (!p.voices) {
                        return "<div class=\"sk\">[" + esc(LocaleController.getString(mo.isVoice() ? R.string.GhostExportVoice : R.string.GhostExportRound)) + "]</div>";
                    }
                } else if (mo.isVideo() || mo.isGif()) {
                    kind = "video";
                    if (!p.videos) {
                        return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportVideo)) + "]</div>";
                    }
                } else {
                    kind = "file";
                    if (!p.files) {
                        return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportFile)) + ": " + esc(FileLoader.getDocumentFileName(doc)) + "]</div>";
                    }
                }
                size = doc.size;
            } else {
                return "<div class=\"sk\">[" + esc(mo.messageText != null ? mo.messageText.toString() : "media") + "]</div>";
            }

            File local = fl.getPathToMessage(m);
            if ((local == null || !local.exists()) && m.attachPath != null && m.attachPath.length() > 0) {
                File a = new File(m.attachPath);
                if (a.exists()) {
                    local = a;
                }
            }
            if (local == null || !local.exists() || local.length() == 0) {
                if (p.maxFileSize > 0 && size > p.maxFileSize) {
                    counters[1]++;
                    return "<div class=\"sk\">[" + esc(LocaleController.formatString(R.string.GhostExportTooBig, AndroidUtilities.formatFileSize(size))) + "]</div>";
                }
                if (deleted) {
                    counters[1]++;
                    return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportNotCached)) + "]</div>";
                }
                local = download(fl, mo, m, photo, doc, size, progress);
            }
            if (local == null || !local.exists()) {
                counters[1]++;
                return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportMediaFailed)) + "]</div>";
            }

            String ext = "";
            String n = local.getName();
            int dot = n.lastIndexOf('.');
            if (dot >= 0) {
                ext = n.substring(dot);
            } else if ("photo".equals(kind)) {
                ext = ".jpg";
            } else if ("voice".equals(kind)) {
                ext = ".ogg";
            } else if ("video".equals(kind) || "round".equals(kind)) {
                ext = ".mp4";
            }
            String base = "file".equals(kind) && doc != null && !TextUtils.isEmpty(FileLoader.getDocumentFileName(doc))
                    ? m.id + "_" + FileLoader.getDocumentFileName(doc).replaceAll("[\\\\/:*?\"<>|]", "_")
                    : kind + "_" + m.id + ext;
            String entry = "media/" + base;
            int k = 1;
            while (!used.add(entry)) {
                entry = "media/" + (k++) + "_" + base;
            }
            zip.putNextEntry(new ZipEntry(entry));
            try (InputStream in = new FileInputStream(local)) {
                byte[] buf = new byte[64 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) {
                    zip.write(buf, 0, r);
                }
            }
            zip.closeEntry();
            counters[0]++;

            String src = escAttr(entry);
            switch (kind) {
                case "photo":
                    return "<a href=\"" + src + "\"><img loading=\"lazy\" src=\"" + src + "\"></a>";
                case "video":
                case "round":
                    return "<video controls preload=\"none\" src=\"" + src + "\"></video>";
                case "voice":
                    return "<audio controls preload=\"none\" src=\"" + src + "\"></audio>";
                default:
                    return "<a href=\"" + src + "\">📎 " + esc(base) + "</a> <span class=\"sk\">" + esc(AndroidUtilities.formatFileSize(local.length())) + "</span>";
            }
        } catch (Throwable t) {
            FileLog.e(t);
            counters[1]++;
            return "<div class=\"sk\">[" + esc(LocaleController.getString(R.string.GhostExportMediaFailed)) + "]</div>";
        }
    }

    /** Скачать через обычный загрузчик Telegram и дождаться файла */
    private static File download(FileLoader fl, MessageObject mo, TLRPC.Message m, TLRPC.Photo photo, TLRPC.Document doc, long size, Progress progress) throws InterruptedException {
        final String attachName;
        if (doc != null) {
            attachName = FileLoader.getAttachFileName(doc);
            AndroidUtilities.runOnUIThread(() -> fl.loadFile(doc, mo, FileLoader.PRIORITY_HIGH, 0));
        } else {
            TLRPC.PhotoSize ps = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize());
            if (ps == null) {
                return null;
            }
            attachName = FileLoader.getAttachFileName(ps);
            AndroidUtilities.runOnUIThread(() -> fl.loadFile(ImageLocation.getForObject(ps, photo), mo, "jpg", FileLoader.PRIORITY_HIGH, 0));
        }
        long timeoutMs = Math.max(60_000L, size / (30 * 1024) * 1000L); // не медленнее ~30 КБ/с
        long start = System.currentTimeMillis();
        long lastLoadingSeen = start;
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (progress.cancelled()) {
                throw new InterruptedException();
            }
            File f = fl.getPathToMessage(m);
            if (f != null && f.exists() && f.length() > 0 && !fl.isLoadingFile(attachName)) {
                return f;
            }
            if (fl.isLoadingFile(attachName)) {
                lastLoadingSeen = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - lastLoadingSeen > 8000) {
                break; // загрузка не идёт и файла нет — ошибка
            }
            Thread.sleep(400);
        }
        return null;
    }

    // ---------------- HTML ----------------

    private static String renderMessage(Params p, MessagesController mc, TLRPC.Message m, String mediaHtml, boolean deleted) {
        StringBuilder sb = new StringBuilder();
        boolean out = m.out;
        sb.append("<div class=\"m").append(out ? " out" : "").append(deleted ? " del" : "").append("\">");
        if (!out || p.dialogId < 0) {
            sb.append("<div class=\"n\">").append(esc(senderName(p.account, mc, m))).append("</div>");
        }
        if (m.fwd_from != null) {
            String from = m.fwd_from.from_name;
            if (from == null && m.fwd_from.from_id != null) {
                from = peerName(mc, MessageObject.getPeerId(m.fwd_from.from_id));
            }
            sb.append("<div class=\"fw\">").append(esc(LocaleController.getString(R.string.GhostExportForwarded))).append(from != null ? " " + esc(from) : "").append("</div>");
        }
        if (m.reply_to != null && m.reply_to.reply_to_msg_id != 0) {
            sb.append("<div class=\"rp\">↩ ").append(esc(LocaleController.getString(R.string.GhostExportReply))).append(" #").append(m.reply_to.reply_to_msg_id).append("</div>");
        }
        if (m.action != null && !(m.action instanceof TLRPC.TL_messageActionEmpty)) {
            try {
                MessageObject mo = new MessageObject(p.account, m, false, false);
                if (mo.messageText != null) {
                    sb.append("<div class=\"sk\">").append(esc(mo.messageText.toString())).append("</div>");
                }
            } catch (Throwable ignore) {
            }
        }
        sb.append(mediaHtml);
        if (!TextUtils.isEmpty(m.message)) {
            sb.append("<div class=\"t\">").append(linkify(esc(m.message))).append("</div>");
        }
        sb.append("<div class=\"meta\">");
        if (deleted) {
            sb.append("<span class=\"dl\">").append(esc(LocaleController.getString(R.string.GhostExportDeleted))).append("</span> · ");
        }
        if (m.edit_date != 0) {
            sb.append(esc(LocaleController.getString(R.string.GhostExportEdited))).append(" · ");
        }
        sb.append(new SimpleDateFormat("HH:mm", Locale.US).format(new Date(m.date * 1000L))).append("</div></div>");
        return sb.toString();
    }

    private static String senderName(int account, MessagesController mc, TLRPC.Message m) {
        long id = m.from_id != null ? MessageObject.getPeerId(m.from_id) : 0;
        if (id == 0 && m.peer_id != null) {
            id = MessageObject.getPeerId(m.peer_id);
        }
        if (m.out && id == 0) {
            id = UserConfig.getInstance(account).clientUserId;
        }
        if (m.post_author != null && !m.post_author.isEmpty()) {
            String n = peerName(mc, id);
            return (n != null ? n + " · " : "") + m.post_author;
        }
        String n = peerName(mc, id);
        return n != null ? n : "?";
    }

    private static String peerName(MessagesController mc, long id) {
        if (id > 0) {
            TLRPC.User u = mc.getUser(id);
            return u != null ? UserObject.getUserName(u) : null;
        } else if (id < 0) {
            TLRPC.Chat c = mc.getChat(-id);
            return c != null ? c.title : null;
        }
        return null;
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<':
                    b.append("&lt;");
                    break;
                case '>':
                    b.append("&gt;");
                    break;
                case '&':
                    b.append("&amp;");
                    break;
                case '"':
                    b.append("&quot;");
                    break;
                default:
                    b.append(c);
            }
        }
        return b.toString();
    }

    private static String escAttr(String path) {
        // пробелы и спецсимволы в ссылке на файл внутри архива
        return esc(path.replace("%", "%25").replace(" ", "%20").replace("#", "%23").replace("?", "%3F"));
    }

    private static String linkify(String escaped) {
        return escaped.replaceAll("(https?://[^\\s<]+)", "<a href=\"$1\">$1</a>");
    }
}
