package com.ibek.ghost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

/** Фоновая выгрузка чата с уведомлением о прогрессе и кнопкой «Отмена» */
public class ChatExportService extends Service {

    private static final String CHANNEL = "ghost_export";
    private static final int NOTIFY_ID = 77410;
    private static final String ACTION_CANCEL = "com.ibek.ghost.EXPORT_CANCEL";

    private static volatile boolean cancelled;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private NotificationManager nm() {
        return (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26 && nm().getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, LocaleController.getString(R.string.GhostExportTitle), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm().createNotificationChannel(ch);
        }
    }

    private Notification build(String title, String text, int percent, boolean ongoing) {
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(ongoing ? android.R.drawable.stat_sys_download : android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing);
        if (ongoing) {
            b.setProgress(100, Math.max(0, percent), percent < 0);
            Intent cancel = new Intent(this, ChatExportService.class).setAction(ACTION_CANCEL);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            b.addAction(0, LocaleController.getString(R.string.Cancel), PendingIntent.getService(this, 1, cancel, flags));
        }
        return b.build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            cancelled = true;
            return START_NOT_STICKY;
        }
        ensureChannel();
        ChatExport.Params p = ChatExport.pending;
        ChatExport.pending = null;
        Notification first = build(LocaleController.getString(R.string.GhostExportTitle), p != null ? p.title : "", -1, true);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFY_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFY_ID, first);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        if (p == null || ChatExport.running) {
            if (!ChatExport.running) {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        ChatExport.running = true;
        cancelled = false;
        final String title = LocaleController.formatString(R.string.GhostExportNotifTitle, p.title);
        new Thread(() -> {
            String resultText;
            boolean success = false;
            try {
                final long[] lastUpdate = {0};
                String file = ChatExport.run(p, new ChatExport.Progress() {
                    @Override
                    public void update(String text, int percent) {
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastUpdate[0] < 700) {
                            return;
                        }
                        lastUpdate[0] = now;
                        try {
                            nm().notify(NOTIFY_ID, build(title, text, percent, true));
                        } catch (Throwable ignore) {
                        }
                    }

                    @Override
                    public boolean cancelled() {
                        return cancelled;
                    }
                });
                resultText = LocaleController.formatString(R.string.GhostExportDone, Ghost.appTitle(), file);
                success = true;
            } catch (InterruptedException e) {
                resultText = LocaleController.getString(R.string.GhostExportCancelled);
            } catch (Throwable t) {
                FileLog.e(t);
                resultText = LocaleController.getString(R.string.GhostExportFailed) + (t.getMessage() != null ? " (" + t.getMessage() + ")" : "");
            }
            ChatExport.running = false;
            try {
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(STOP_FOREGROUND_DETACH);
                } else {
                    stopForeground(false);
                }
                nm().notify(NOTIFY_ID + 1, build(success ? LocaleController.getString(R.string.GhostExportDoneTitle) : title, resultText, 100, false));
                nm().cancel(NOTIFY_ID);
            } catch (Throwable ignore) {
            }
            stopSelf();
        }, "ghost-export").start();
        return START_NOT_STICKY;
    }
}
