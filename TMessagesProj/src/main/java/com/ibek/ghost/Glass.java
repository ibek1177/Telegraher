package com.ibek.ghost;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.SparseIntArray;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;

/**
 * «Стиль iOS · стекло»: цветные пятна или свои обои на фоне, полупрозрачные стеклянные карточки чатов,
 * стеклянные пузырьки сообщений (входящие и исходящие — прозрачные, исходящие чуть светлее).
 */
public class Glass {

    public static final String KEY_ON = "glass_on";
    public static final String KEY_BG = "glass_bg";   // 0 — цветные пятна, 1 — свои обои
    public static final int NONE = 0x00000001;

    public static volatile boolean active = readActive();

    /** читается при первом обращении к теме; ошибка здесь не должна ронять приложение */
    private static boolean readActive() {
        try {
            return ApplicationLoader.applicationContext != null && Extras.get(KEY_ON, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setOn(boolean v) {
        Extras.set(KEY_ON, v);
        active = v;
        reset();
    }

    public static int bgMode() {
        return Extras.getInt(KEY_BG, 0);
    }

    public static void setBgMode(int m) {
        Extras.setInt(KEY_BG, m);
        reset();
    }

    public static File wallpaperFile() {
        return new File(ApplicationLoader.applicationContext.getFilesDir(), "ghost_glass_bg.jpg");
    }

    public static boolean hasOwnWallpaper() {
        File f = wallpaperFile();
        return f.exists() && f.length() > 0;
    }

    // ---------- цвета ----------

    private static SparseIntArray colors;

    private static SparseIntArray colors() {
        if (colors == null) {
            SparseIntArray c = new SparseIntArray();
            // пузырьки: оба прозрачные, исходящие чуть светлее
            c.put(Theme.key_chat_inBubble, 0x6B141A2A); // тёмное стекло — белый текст читается и на светлых обоях
            c.put(Theme.key_chat_inBubbleSelected, 0x8C141A2A);
            c.put(Theme.key_chat_inBubbleShadow, 0x00000000);
            c.put(Theme.key_chat_outBubble, 0x80223D6B); // исходящие — чуть светлее и голубее
            c.put(Theme.key_chat_outBubbleSelected, 0x9E223D6B);
            c.put(Theme.key_chat_outBubbleShadow, 0x00000000);
            c.put(Theme.key_chat_outBubbleGradient1, 0x00000000);
            c.put(Theme.key_chat_outBubbleGradient2, 0x00000000);
            c.put(Theme.key_chat_outBubbleGradient3, 0x00000000);
            // текст в пузырьках — светлый, чтобы читался на стекле
            c.put(Theme.key_chat_messageTextIn, 0xFFFFFFFF);
            c.put(Theme.key_chat_messageTextOut, 0xFFFFFFFF);
            c.put(Theme.key_chat_inTimeText, 0xB3FFFFFF);
            c.put(Theme.key_chat_outTimeText, 0xB3FFFFFF);
            c.put(Theme.key_chat_inTimeSelectedText, 0xCCFFFFFF);
            c.put(Theme.key_chat_outTimeSelectedText, 0xCCFFFFFF);
            c.put(Theme.key_chat_outSentCheck, 0xCCFFFFFF);
            c.put(Theme.key_chat_outSentCheckSelected, 0xCCFFFFFF);
            c.put(Theme.key_chat_outSentCheckRead, 0xFF9EE6FF);
            c.put(Theme.key_chat_outSentCheckReadSelected, 0xFF9EE6FF);
            c.put(Theme.key_chat_messageLinkIn, 0xFF9EC8FF);
            c.put(Theme.key_chat_messageLinkOut, 0xFFCFE6FF);
            c.put(Theme.key_chat_inForwardedNameText, 0xE6FFFFFF);
            c.put(Theme.key_chat_outForwardedNameText, 0xE6FFFFFF);
            c.put(Theme.key_chat_inReplyMessageText, 0xCCFFFFFF);
            c.put(Theme.key_chat_outReplyMessageText, 0xCCFFFFFF);
            c.put(Theme.key_chat_outReplyNameText, 0xFFCFE6FF);
            c.put(Theme.key_chat_outReplyLine, 0xFFCFE6FF);
            // список чатов — светлый текст на стеклянных карточках
            c.put(Theme.key_chats_name, 0xFFFFFFFF);
            c.put(Theme.key_chats_secretName, 0xFF9EE6B0);
            c.put(Theme.key_chats_message, 0xB3FFFFFF);
            c.put(Theme.key_chats_message_threeLines, 0xB3FFFFFF);
            c.put(Theme.key_chats_draft, 0xFFFF8A80);
            c.put(Theme.key_chats_nameMessage, 0xFFCFE6FF);
            c.put(Theme.key_chats_nameMessage_threeLines, 0xFFCFE6FF);
            c.put(Theme.key_chats_date, 0x99FFFFFF);
            c.put(Theme.key_chats_pinnedOverlay, 0x0FFFFFFF);
            c.put(Theme.key_chats_tabletSelectedOverlay, 0x1AFFFFFF);
            // везде: страницы прозрачные (под ними фон стекла), блоки и шапки — тёмное полупрозрачное стекло.
            // цвета тёмные, чтобы проверки «светлая/тёмная подложка» не переключали иконки на тёмные
            c.put(Theme.key_windowBackgroundGray, 0x00101420);
            c.put(Theme.key_windowBackgroundWhite, 0x40182030);
            c.put(Theme.key_actionBarDefault, 0x4D101420);
            c.put(Theme.key_chat_messagePanelBackground, 0x59101420);
            c.put(Theme.key_chat_topPanelBackground, 0x59101420);
            c.put(Theme.key_actionBarDefaultSubmenuBackground, 0xCC182030);
            c.put(Theme.key_windowBackgroundGrayShadow, 0x00000000);
            colors = c;
        }
        return colors;
    }

    /** Подмена цвета темы, NONE — не трогаем */
    public static int override(int key) {
        try {
            return colors().get(key, NONE);
        } catch (Throwable t) {
            return NONE;
        }
    }

    // ---------- фон ----------

    private static Bitmap bg;
    private static int bgW, bgH, bgFor = -1;
    private static BitmapDrawable wallpaper;

    public static void reset() {
        bg = null;
        wallpaper = null;
        bgFor = -1;
    }

    private static Bitmap blobs(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF141A2E);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float[][] spots = {
                {-0.10f, 0.12f, 0.80f, 0xFF5B5BF7},
                {1.08f, 0.48f, 0.75f, 0xFFE0569A},
                {0.20f, 1.02f, 0.85f, 0xFF1FB5A8},
                {0.85f, -0.05f, 0.55f, 0xFF2F80ED},
        };
        for (float[] s : spots) {
            int color = (int) s[3];
            float r = s[2] * Math.max(w, h * 0.6f);
            p.setShader(new RadialGradient(s[0] * w, s[1] * h, r,
                    new int[]{(color & 0x00FFFFFF) | 0xB4000000, (color & 0x00FFFFFF) | 0x40000000, color & 0x00FFFFFF},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
        }
        return b;
    }

    private static Bitmap own(int w, int h) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(wallpaperFile().getAbsolutePath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap src = BitmapFactory.decodeFile(wallpaperFile().getAbsolutePath(), o);
            if (src == null) return null;
            // обрезаем по экрану, уменьшаем и чуть размываем — чтобы стекло смотрелось
            int sw = Math.max(1, w / 3), sh = Math.max(1, h / 3);
            Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(small);
            float scale = Math.max(sw / (float) src.getWidth(), sh / (float) src.getHeight());
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            m.postTranslate((sw - src.getWidth() * scale) / 2f, (sh - src.getHeight() * scale) / 2f);
            c.drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
            src.recycle();
            Utilities.stackBlurBitmap(small, 6);
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas oc = new Canvas(out);
            oc.drawBitmap(small, null, new RectF(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
            oc.drawColor(0x40000000); // чуть темнее, чтобы светлый текст читался
            small.recycle();
            return out;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static Bitmap background(int w, int h) {
        int mode = bgMode() == 1 && hasOwnWallpaper() ? 1 : 0;
        if (bg != null && bgW == w && bgH == h && bgFor == mode) return bg;
        Bitmap b = null;
        if (mode == 1) b = own(w, h);
        if (b == null) b = blobs(w, h);
        bg = b;
        bgW = w;
        bgH = h;
        bgFor = mode;
        return bg;
    }

    /** фон экрана целиком (по размеру экрана, чтобы в списке и в чате выглядел одинаково) */
    public static void drawBackground(Canvas canvas, View view) {
        int w = AndroidUtilities.displaySize.x, h = AndroidUtilities.displaySize.y + AndroidUtilities.statusBarHeight;
        if (w <= 0 || h <= 0) {
            w = view.getWidth();
            h = view.getHeight();
        }
        if (w <= 0 || h <= 0) return;
        Bitmap b = background(Math.max(1, w / 2), Math.max(1, h / 2));
        canvas.drawBitmap(b, null, new RectF(0, 0, view.getWidth(), view.getHeight()), bgPaint);
    }

    private static final Paint bgPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    /** обои чата */
    public static Drawable wallpaper() {
        if (wallpaper == null) {
            if (ApplicationLoader.applicationContext == null) return null;
            int w = AndroidUtilities.displaySize.x, h = AndroidUtilities.displaySize.y + AndroidUtilities.statusBarHeight;
            if (w <= 0 || h <= 0) return null;
            wallpaper = new BitmapDrawable(ApplicationLoader.applicationContext.getResources(), background(Math.max(1, w / 2), Math.max(1, h / 2)));
        }
        return wallpaper;
    }

    // ---------- стеклянная карточка чата ----------

    private static final Paint cardFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint cardStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF cardRect = new RectF();

    static {
        cardFill.setColor(0x1CFFFFFF);
        cardStroke.setStyle(Paint.Style.STROKE);
        cardStroke.setStrokeWidth(Math.max(1, AndroidUtilities.dp(0.6f)));
        cardStroke.setColor(0x33FFFFFF);
    }

    public static void drawCard(Canvas canvas, View cell) {
        float r = AndroidUtilities.dp(18);
        // зазор между карточками ~3dp, как в iOS
        cardRect.set(AndroidUtilities.dp(8), AndroidUtilities.dp(1.5f), cell.getWidth() - AndroidUtilities.dp(8), cell.getHeight() - AndroidUtilities.dp(1.5f));
        canvas.drawRoundRect(cardRect, r, r, cardFill);
        canvas.drawRoundRect(cardRect, r, r, cardStroke);
    }
}
