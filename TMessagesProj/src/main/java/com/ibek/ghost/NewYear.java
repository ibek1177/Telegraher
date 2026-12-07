package com.ibek.ghost;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.Cells.DialogCell;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Random;

/**
 * «Времена года»: поверх экрана рисуется сезон.
 * Зима — снег/метель и снежные шапки на аватарках; весна — лепестки и цветочки на аватарках;
 * лето — солнце, блики и бабочки; осень — кружащиеся листья, листик на аватарке.
 * При прокрутке украшения осыпаются и потом медленно нарастают от падающих частиц.
 * Слой не перехватывает нажатия. Сезон выбирается сам по месяцу или вручную.
 */
public class NewYear {

    public static final int WINTER = 0, SPRING = 1, SUMMER = 2, AUTUMN = 3;
    // эффекты по погоде
    public static final int RAIN = 4, STORM = 5, FOG = 6, CLEAR = 7;

    public static final String KEY_ON = "ny_on";
    public static final String KEY_SEASON = "season_mode"; // -1 авто, 0..3 вручную
    public static final String KEY_SNOW = "ny_snow";       // падающие частицы
    public static final String KEY_STORM = "ny_storm";     // метель зимой
    public static final String KEY_CAPS = "ny_caps";       // украшения на аватарках

    public static boolean on() {
        return Extras.get(KEY_ON, false);
    }

    public static boolean opt(String key) {
        return Extras.get(key, !KEY_STORM.equals(key));
    }

    public static int seasonMode() {
        return Extras.getInt(KEY_SEASON, -1);
    }

    public static void setSeasonMode(int m) {
        Extras.setInt(KEY_SEASON, m);
        decor.clear();
        refreshAll();
    }

    public static int season() {
        int m = seasonMode();
        if (m >= 0 && m <= 3) return m;
        int month = Calendar.getInstance().get(Calendar.MONTH);
        if (month == Calendar.DECEMBER || month <= Calendar.FEBRUARY) return WINTER;
        if (month <= Calendar.MAY) return SPRING;
        if (month <= Calendar.AUGUST) return SUMMER;
        return AUTUMN;
    }

    /**
     * Какой эффект показывать: как за окном. Снег — снег, дождь — капли, гроза — ливень с молниями,
     * туман — туман. Без осадков — по сезону: весной лепестки, летом солнце и бабочки, осенью листья,
     * зимой ясное небо (солнце днём, звёзды ночью).
     */
    public static int effect() {
        Weather.Data w = Weather.cached();
        if (w == null) return season();
        int c = w.code;
        if (c >= 71 && c <= 77 || c == 85 || c == 86) return WINTER;
        if (c >= 95) return STORM;
        if (c >= 51 && c <= 67 || c >= 80 && c <= 82) return RAIN;
        if (c == 45 || c == 48) return FOG;
        int s = season();
        if (s == WINTER) return CLEAR;
        if (s == SUMMER && !w.day) return CLEAR;
        return s;
    }

    static boolean night() {
        Weather.Data w = Weather.cached();
        return w != null && !w.day;
    }

    static boolean cloudy() {
        Weather.Data w = Weather.cached();
        return w != null && w.code >= 2;
    }

    public static int icon(int season) {
        switch (season) {
            case SPRING: return R.drawable.ghost_season_spring;
            case SUMMER: return R.drawable.ghost_season_summer;
            case AUTUMN: return R.drawable.ghost_season_autumn;
            default: return R.drawable.ghost_tree;
        }
    }

    public static int buttonColor(int season) {
        switch (season) {
            case SPRING: return 0xFF3FAE6A;
            case SUMMER: return 0xFFE0A526;
            case AUTUMN: return 0xFFD2691E;
            default: return 0xFF4A90C8;
        }
    }

    private static final int[] WASH = {0x4A90C8, 0x46BE6E, 0xF0B43C, 0xDC6E28, 0x5A7EA0, 0x3C4A66, 0xA0A8B0, 0xF0B43C};
    private static final int[] PETAL = {0xFFF8C8DC, 0xFFF4A6C4, 0xFFFBE3EC, 0xFFF7B6D0};
    private static final int[] LEAF = {0xFFE67E22, 0xFFD35400, 0xFFF1C40F, 0xFFC0392B, 0xFFE5A03A};
    private static final int[] WINGS = {0xFFFF9F43, 0xFFFECA57, 0xFF54A0FF, 0xFFFF6B6B};

    private static final ArrayList<Overlay> overlays = new ArrayList<>();
    /** украшения аватарки: снег (amt), семя формы, наклон, блик и прилипшие цветочки/листики */
    static class Decor {
        float amt, seed, tilt, glint;
        int season = -1;
        // прилипшие: угол на верхней дуге, индекс цвета, поворот, размер (доля радиуса)
        final ArrayList<float[]> items = new ArrayList<>();
    }

    /** общие для всех экранов, чтобы украшения не появлялись заново при каждом открытии */
    private static final HashMap<Long, Decor> decor = new HashMap<>();

    public static void setOn(boolean v) {
        Extras.set(KEY_ON, v);
        refreshAll();
    }

    public static void refreshAll() {
        for (Overlay o : new ArrayList<>(overlays)) {
            o.reset();
            o.invalidate();
        }
    }

    public static Overlay attach(ViewGroup parent, RecyclerView list, View actionBar) {
        Overlay o = new Overlay(parent.getContext(), list);
        parent.addView(o, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return o;
    }

    @SuppressLint("ViewConstructor")
    public static class Overlay extends View {

        private final RecyclerView list;
        private final Random rnd = new Random();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private LinearGradient capShader;
        private final android.graphics.Matrix capMatrix = new android.graphics.Matrix();

        // фоновые частицы: x, y, r, v, phase, rot, vrot, color
        private float[][] amb;
        private int ambSeason = -1;
        // осыпающиеся: kind(0 снег,1 лепесток,3 лист), x, y, vx, vy, r, life, rot, vrot, color, phase, clump
        private final ArrayList<float[]> parts = new ArrayList<>();
        private float[] butterfly; // x, y, vx, size, phase, color
        private int lastOffset = Integer.MIN_VALUE;
        private float time;
        private float nextFlash, flashStart = -10;
        private final int[] tmp = new int[2];
        private final int[] tmp2 = new int[2];
        private LinearGradient washTop, washBottom;
        private int washFor = -1, washH;

        Overlay(Context context, RecyclerView list) {
            super(context);
            this.list = list;
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            stroke.setStyle(Paint.Style.STROKE);
        }

        void reset() {
            amb = null;
            ambSeason = -1;
            parts.clear();
            butterfly = null;
            washFor = -1;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            overlays.add(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            overlays.remove(this);
            super.onDetachedFromWindow();
        }

        private float dp(float v) {
            return AndroidUtilities.dp(v);
        }

        private float r01() {
            return rnd.nextFloat();
        }

        private void spawnAmb(float[] o, int s, int w, int h, boolean edge) {
            o[0] = r01() * w;
            o[1] = edge ? -dp(10) : r01() * h;
            o[4] = r01() * 6.28f;
            o[5] = r01() * 6.28f;
            o[6] = (r01() - 0.5f) * 0.05f;
            switch (s) {
                case WINTER:
                    o[2] = dp(0.6f + r01() * 1.8f);
                    o[3] = dp(0.25f + r01() * 0.7f);
                    break;
                case SPRING:
                    o[2] = dp(3 + r01() * 3);
                    o[3] = dp(0.5f + r01() * 0.6f);
                    o[7] = rnd.nextInt(PETAL.length);
                    break;
                case SUMMER:
                    o[2] = dp(0.8f + r01() * 1.6f);
                    o[3] = -dp(0.1f + r01() * 0.25f);
                    if (edge) o[1] = h + dp(10);
                    break;
                case RAIN:
                case STORM:
                    o[2] = dp(10 + r01() * 9);                 // длина капли
                    o[3] = dp((s == STORM ? 13 : 10) + r01() * 5); // скорость
                    o[1] = edge ? -o[2] - r01() * dp(60) : o[1];
                    break;
                case FOG:
                    o[0] = edge ? -dp(260) : r01() * w;
                    o[1] = dp(60) + r01() * Math.max(1, h - dp(120));
                    o[2] = dp(140 + r01() * 140);              // ширина полосы тумана
                    o[3] = dp(0.15f + r01() * 0.25f);          // дрейф вправо
                    o[7] = 0.05f + r01() * 0.07f;              // прозрачность
                    break;
                case CLEAR:
                    o[0] = r01() * w;
                    o[1] = r01() * dp(260);                    // звёзды наверху
                    o[2] = dp(0.6f + r01() * 1.2f);
                    o[3] = 0;
                    break;
                default:
                    o[2] = dp(6 + r01() * 5);
                    o[3] = dp(0.7f + r01() * 0.7f);
                    o[6] = (r01() - 0.5f) * 0.06f;
                    o[7] = rnd.nextInt(LEAF.length);
                    break;
            }
        }

        private void ensureAmb(int s, int w, int h) {
            if (amb != null && ambSeason == s) return;
            float area = w * h / (AndroidUtilities.density * AndroidUtilities.density) / (320f * 540f);
            int base = s == WINTER ? 70 : s == SPRING ? 26 : s == SUMMER ? 34 : s == RAIN ? 80 : s == STORM ? 130 : s == FOG ? 6 : s == CLEAR ? 30 : 16;
            int n = Math.max(8, Math.min(base * 2, Math.round(base * area)));
            amb = new float[n][8];
            for (float[] o : amb) spawnAmb(o, s, w, h, false);
            ambSeason = s;
            parts.clear();
            butterfly = null;
        }

        private float randomTopAngle() {
            return (float) Math.toRadians(-155 + r01() * 130); // верхняя дуга аватарки
        }

        private void addItem(Decor d, int season, float angle) {
            if (season == RAIN || season == STORM) {
                d.items.add(new float[]{angle, 0, 0, 0.06f + r01() * 0.05f});
            } else if (season == SPRING) {
                d.items.add(new float[]{angle, rnd.nextInt(PETAL.length), r01() * 6.28f, 0.15f + r01() * 0.06f});
            } else {
                d.items.add(new float[]{angle, rnd.nextInt(LEAF.length), angle + 1.57f + (r01() - 0.5f) * 1.2f, 0.36f + r01() * 0.1f});
            }
        }

        private Decor decorFor(long did, int season) {
            Decor d = decor.get(did);
            if (d == null) {
                d = new Decor();
                d.seed = r01() * 100f;
                d.tilt = (r01() - 0.5f) * 0.25f;
                d.glint = r01() * 8f;
                decor.put(did, d);
            }
            if (d.season != season) {
                d.season = season;
                d.amt = 0.85f + r01() * 0.15f;
                d.items.clear();
                int n = season == SPRING ? 2 + rnd.nextInt(3) : season == AUTUMN ? 1 + rnd.nextInt(3) : season == RAIN || season == STORM ? 2 + rnd.nextInt(3) : 0;
                for (int i = 0; i < n; i++) addItem(d, season, randomTopAngle());
            }
            return d;
        }

        private static float bump(float seed, int i) {
            return (float) (Math.sin(seed + i * 1.7) * 0.5 + Math.sin(seed * 2.3 + i * 3.1) * 0.5);
        }

        private void drawPetal(Canvas c, float x, float y, float r, float rot, int color, float flip, int alpha) {
            c.save();
            c.translate(x, y);
            c.rotate((float) Math.toDegrees(rot));
            c.scale(Math.abs(flip) < 0.05f ? 0.05f : flip, 1);
            path.reset();
            path.moveTo(0, -r);
            path.cubicTo(r * 0.9f, -r * 0.6f, r * 0.7f, r * 0.6f, 0, r);
            path.cubicTo(-r * 0.7f, r * 0.6f, -r * 0.9f, -r * 0.6f, 0, -r);
            paint.setColor(color);
            paint.setAlpha(alpha);
            c.drawPath(path, paint);
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha(alpha * 90 / 255);
            rect.set(-r * 0.3f, -r * 0.7f, 0, r * 0.1f);
            c.drawOval(rect, paint);
            c.restore();
        }

        private void drawLeaf(Canvas c, float x, float y, float r, float rot, int color, float flip, int alpha) {
            c.save();
            c.translate(x, y);
            c.rotate((float) Math.toDegrees(rot));
            c.scale(Math.abs(flip) < 0.05f ? 0.05f : flip, 1);
            path.reset();
            path.moveTo(0, -r);
            path.quadTo(r * 0.25f, -r * 0.55f, r * 0.7f, -r * 0.6f);
            path.quadTo(r * 0.5f, -r * 0.2f, r * 0.8f, r * 0.05f);
            path.quadTo(r * 0.4f, r * 0.15f, r * 0.45f, r * 0.55f);
            path.quadTo(r * 0.1f, r * 0.35f, 0, r * 0.7f);
            path.quadTo(-r * 0.1f, r * 0.35f, -r * 0.45f, r * 0.55f);
            path.quadTo(-r * 0.4f, r * 0.15f, -r * 0.8f, r * 0.05f);
            path.quadTo(-r * 0.5f, -r * 0.2f, -r * 0.7f, -r * 0.6f);
            path.quadTo(-r * 0.25f, -r * 0.55f, 0, -r);
            paint.setColor(color);
            paint.setAlpha(alpha);
            c.drawPath(path, paint);
            stroke.setColor(0xFF5A280A);
            stroke.setAlpha(alpha * 140 / 255);
            stroke.setStrokeWidth(dp(0.8f));
            c.drawLine(0, -r * 0.8f, 0, r * 1.05f, stroke);
            c.restore();
        }

        private void drawDrop(Canvas c, float x, float y, float r, int alpha) {
            paint.setColor(0xFFCFE6FF);
            paint.setAlpha(alpha * 170 / 255);
            path.reset();
            path.moveTo(x, y - r * 1.5f);
            path.quadTo(x + r * 1.05f, y - r * 0.1f, x, y + r);
            path.quadTo(x - r * 1.05f, y - r * 0.1f, x, y - r * 1.5f);
            c.drawPath(path, paint);
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha(alpha * 200 / 255);
            c.drawCircle(x - r * 0.3f, y - r * 0.2f, r * 0.28f, paint);
        }

        private void drawFlower(Canvas c, float x, float y, float r, int color) {
            paint.setColor(color);
            for (int k = 0; k < 5; k++) {
                double a = k * 1.2566;
                c.drawCircle(x + (float) Math.cos(a) * r * 0.62f, y + (float) Math.sin(a) * r * 0.62f, r * 0.55f, paint);
            }
            paint.setColor(0xFFFFD84A);
            c.drawCircle(x, y, r * 0.42f, paint);
        }

        private void drawSnowCap(Canvas canvas, float x, float y, float r, float a, float seed, float tilt) {
            if (a < 0.04f) return;
            float h = r * (0.28f + 0.42f * a), w = r * (0.78f + 0.32f * a);
            int n = 9;
            canvas.save();
            canvas.translate(x, y - r * 0.55f);
            canvas.rotate((float) Math.toDegrees(tilt));
            path.reset();
            float px0 = 0, py0 = 0;
            for (int i = 0; i <= n; i++) {
                float t = i / (float) n, px = -w + 2 * w * t;
                float arc = (float) Math.sqrt(Math.max(0, 1 - Math.pow(2 * t - 1, 2)));
                float py = -h * arc * (0.85f + 0.25f * bump(seed, i)) - r * 0.08f;
                if (i == 0) path.moveTo(px, py);
                else path.quadTo(px0, py0, (px0 + px) / 2, (py0 + py) / 2);
                px0 = px;
                py0 = py;
            }
            path.lineTo(px0, py0);
            for (int i = n; i >= 0; i--) {
                float t = i / (float) n, px = -w + 2 * w * t;
                float base = (float) Math.sqrt(Math.max(0, 1 - Math.pow(px / (r * 1.02f), 2)));
                path.lineTo(px, r * 0.55f - base * r * 0.55f + r * 0.22f * a + (i % 3 == 0 ? r * 0.05f * a : 0));
            }
            path.close();
            if (capShader == null) {
                capShader = new LinearGradient(0, 0, 0, 1, new int[]{0xFFFFFFFF, 0xFFF1F6FB, 0xFFBFD3E6}, new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP);
            }
            capMatrix.reset();
            capMatrix.setScale(1, h + r * 0.7f);
            capMatrix.postTranslate(0, -h - r * 0.1f);
            capShader.setLocalMatrix(capMatrix);
            capPaint.setShader(capShader);
            canvas.drawPath(path, capPaint);
            capPaint.setShader(null);
            if (a > 0.35f) {
                paint.setColor(0xFFEEF4FA);
                for (int k = 0; k < 2; k++) {
                    float dx = (-0.45f + k * 0.7f + 0.1f * bump(seed, k + 5)) * w;
                    float dl = r * (0.18f + 0.22f * a) * (0.6f + 0.4f * Math.abs(bump(seed, k + 9)));
                    float yb = r * 0.55f - (float) Math.sqrt(Math.max(0, 1 - Math.pow(dx / (r * 1.02f), 2))) * r * 0.55f + r * 0.2f * a;
                    path.reset();
                    path.moveTo(dx - r * 0.07f, yb - 2);
                    path.quadTo(dx - r * 0.08f, yb + dl, dx, yb + dl + r * 0.04f);
                    path.quadTo(dx + r * 0.08f, yb + dl, dx + r * 0.07f, yb - 2);
                    canvas.drawPath(path, paint);
                }
            }
            canvas.restore();
        }

        private void drawWash(Canvas c, int s, int w, int h) {
            int key = s * 2 + (night() ? 1 : 0);
            if (washFor != key || washH != h) {
                int rgb = s == CLEAR && night() ? 0x3A4A8A : WASH[s];
                washTop = new LinearGradient(0, 0, 0, dp(230), 0x38000000 | rgb, rgb, Shader.TileMode.CLAMP);
                washBottom = new LinearGradient(0, h - dp(120), 0, h, rgb, 0x1F000000 | rgb, Shader.TileMode.CLAMP);
                washFor = key;
                washH = h;
            }
            capPaint.setShader(washTop);
            c.drawRect(0, 0, w, dp(230), capPaint);
            capPaint.setShader(washBottom);
            c.drawRect(0, h - dp(120), w, h, capPaint);
            capPaint.setShader(null);
        }

        private void drawSun(Canvas c, int w) {
            float cx = w - dp(30), cy = dp(40), pul = 1 + 0.06f * (float) Math.sin(time * 1.5f);
            paint.setColor(0xFFFFD678);
            for (int i = 4; i > 0; i--) {
                paint.setAlpha((int) (255 * 0.05f * i));
                c.drawCircle(cx, cy, dp(18 + i * 16) * pul, paint);
            }
            c.save();
            c.translate(cx, cy);
            c.rotate((float) Math.toDegrees(time * 0.15f));
            stroke.setColor(0xFFFFDC8C);
            stroke.setAlpha(46);
            stroke.setStrokeWidth(dp(6));
            for (int i = 0; i < 8; i++) {
                c.rotate(45);
                c.drawLine(dp(40), 0, dp(140), 0, stroke);
            }
            c.restore();
        }

        private void drawButterfly(Canvas c, int w) {
            float[] b = butterfly;
            b[0] += b[2];
            b[1] += (float) Math.sin(time * 2 + b[4]) * dp(1.1f) - dp(0.1f);
            float f = Math.abs((float) Math.sin(time * 14)), s = b[3];
            c.save();
            c.translate(b[0], b[1]);
            c.rotate((float) Math.toDegrees(0.25f * Math.sin(time * 2)));
            paint.setColor(WINGS[(int) b[5]]);
            for (int d = -1; d <= 1; d += 2) {
                c.save();
                c.scale(d * (0.25f + 0.75f * f), 1);
                c.save();
                c.rotate(-29, s * 0.55f, -s * 0.35f);
                rect.set(0, -s * 0.77f, s * 1.1f, s * 0.07f);
                c.drawOval(rect, paint);
                c.restore();
                c.save();
                c.rotate(23, s * 0.4f, s * 0.3f);
                rect.set(s * 0.04f, 0, s * 0.76f, s * 0.6f);
                c.drawOval(rect, paint);
                c.restore();
                c.restore();
            }
            paint.setColor(0xFF2B1D12);
            c.drawRect(-dp(1), -s * 0.6f, dp(1), s * 0.6f, paint);
            c.restore();
            if (b[0] < -dp(40) || b[0] > w + dp(40)) butterfly = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!on()) {
                parts.clear();
                return;
            }
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            int s = effect();
            ensureAmb(s, w, h);
            time += 0.016f;
            getLocationInWindow(tmp);

            drawWash(canvas, s, w, h);
            boolean sunny = (s == SUMMER || s == CLEAR) && !night() && !cloudy();
            if (sunny) drawSun(canvas, w);

            // украшения на аватарках
            ArrayList<float[]> vis = null;      // x, y, r
            ArrayList<Decor> visDecor = null;
            if (list != null && opt(KEY_CAPS) && list.isShown()) {
                int off = list.computeVerticalScrollOffset();
                float v = lastOffset == Integer.MIN_VALUE ? 0 : off - lastOffset;
                lastOffset = off;
                list.getLocationInWindow(tmp2);
                float lx = tmp2[0] - tmp[0], ly = tmp2[1] - tmp[1];
                vis = new ArrayList<>();
                visDecor = new ArrayList<>();
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    if (!(child instanceof DialogCell)) continue;
                    DialogCell cell = (DialogCell) child;
                    long did = cell.getDialogId();
                    if (did == 0) continue;
                    float r = cell.avatarImage.getImageWidth() / 2f;
                    if (r <= 0) continue;
                    float x = lx + child.getX() + cell.avatarImage.getCenterX();
                    float y = ly + child.getY() + cell.avatarImage.getCenterY();
                    if (y < ly - r || y > ly + list.getHeight() + r) continue;
                    Decor d = decorFor(did, s);
                    float sc = r / dp(23);
                    float speed = Math.abs(v) / AndroidUtilities.density;

                    if (s == WINTER) {
                        if (speed > 1.5f && d.amt > 0.05f) {
                            float loss = Math.min(d.amt, speed * 0.004f);
                            d.amt -= loss;
                            int cnt = Math.min(14, Math.round(loss * 160));
                            for (int k = 0; k < cnt && parts.size() < 400; k++) {
                                double ang = r01() * Math.PI;
                                parts.add(new float[]{0, x + (float) Math.cos(ang) * r * 0.75f, y - r * 0.6f - r01() * r * 0.3f,
                                        dp((r01() - 0.5f) * 1.6f), -v * 0.12f * r01() - dp(r01() * 0.6f), dp(0.8f + r01() * 2.2f), 1, 0, 0, 0, 0, r01() < 0.18f ? 1 : 0});
                            }
                        }
                        drawSnowCap(canvas, x, y, r, d.amt, d.seed, d.tilt);
                    } else if (s == RAIN || s == STORM) {
                        // капли на аватарке: при прокрутке стряхиваются
                        for (int k = d.items.size() - 1; k >= 0; k--) {
                            float[] it = d.items.get(k);
                            float ix = x + (float) Math.cos(it[0]) * r * 0.92f, iy = y + (float) Math.sin(it[0]) * r * 0.92f;
                            if (speed > 2.5f && r01() < Math.min(0.6f, speed * 0.02f)) {
                                d.items.remove(k);
                                parts.add(new float[]{4, ix, iy, dp((r01() - 0.5f) * 2), v * 0.2f, r * it[3], 1, 0, 0, 0, 0, 0});
                                continue;
                            }
                            drawDrop(canvas, ix, iy, r * it[3], 255);
                        }
                    } else if (s == SPRING || s == AUTUMN) {
                        // ветер от прокрутки срывает прилипшие цветочки/листики
                        for (int k = d.items.size() - 1; k >= 0; k--) {
                            float[] it = d.items.get(k);
                            float ix = x + (float) Math.cos(it[0]) * r * 0.9f, iy = y + (float) Math.sin(it[0]) * r * 0.9f;
                            if (speed > 3f && r01() < Math.min(0.5f, speed * 0.012f)) {
                                d.items.remove(k);
                                float side = (float) Math.cos(it[0]) >= 0 ? 1 : -1;
                                float gust = dp(1.5f + r01() * 2.5f) * side;
                                if (s == SPRING) {
                                    for (int q = 0; q < 5 && parts.size() < 400; q++) {
                                        parts.add(new float[]{1, ix, iy, gust + dp((r01() - 0.5f) * 1.5f), v * 0.25f * r01() - dp(r01()),
                                                r * it[3] * (0.8f + r01() * 0.4f), 1, r01() * 6, (r01() - 0.5f) * 0.25f, (int) it[1], r01() * 6, 0});
                                    }
                                } else {
                                    parts.add(new float[]{3, ix, iy, gust, v * 0.25f - dp(r01()), r * it[3], 1, it[2], (r01() - 0.5f) * 0.2f, (int) it[1], r01() * 6, 0});
                                }
                                continue;
                            }
                            if (s == SPRING) {
                                drawFlower(canvas, ix, iy, r * it[3], PETAL[(int) it[1]]);
                            } else {
                                drawLeaf(canvas, ix, iy, r * it[3], it[2], LEAF[(int) it[1]], 1, 255);
                            }
                        }
                    } else if (sunny) {
                        float g = (time + d.glint) % 6f;
                        if (g < 0.6f) {
                            float gx = x - r + (g / 0.6f) * 2 * r;
                            canvas.save();
                            path.reset();
                            path.addCircle(x, y, r, Path.Direction.CW);
                            canvas.clipPath(path);
                            path.reset();
                            path.moveTo(gx - dp(6) * sc, y - r);
                            path.lineTo(gx + dp(4) * sc, y - r);
                            path.lineTo(gx - dp(4) * sc, y + r);
                            path.lineTo(gx - dp(14) * sc, y + r);
                            path.close();
                            paint.setColor(0x59FFF0C8);
                            canvas.drawPath(path, paint);
                            canvas.restore();
                        }
                    }
                    vis.add(new float[]{x, y, r});
                    visDecor.add(d);
                }
            }

            // осыпающиеся частицы
            for (int i = parts.size() - 1; i >= 0; i--) {
                float[] p = parts.get(i);
                if (p[0] == 0 || p[0] == 4) {
                    p[4] += dp(p[0] == 4 ? 0.3f : 0.12f);
                    p[3] *= 0.985f;
                    p[1] += p[3];
                    p[2] += p[4];
                    if (p[4] > 0) p[6] -= 0.006f;
                } else {
                    p[4] = Math.min(p[4] + dp(0.05f), dp(p[0] == 3 ? 1.3f : 0.9f));
                    p[3] *= 0.98f;
                    p[1] += p[3] + (float) Math.sin(time * 2 + p[10]) * dp(p[0] == 3 ? 1.2f : 0.7f);
                    p[2] += p[4];
                    p[7] += p[8];
                    if (p[4] > 0) p[6] -= 0.003f;
                }
                if (p[6] <= 0 || p[2] > h + dp(20)) {
                    parts.remove(i);
                    continue;
                }
                int alpha = (int) (255 * Math.max(0, Math.min(1, p[0] == 0 || p[0] == 4 ? p[6] : p[6] * 1.5f)));
                if (p[0] == 4) {
                    drawDrop(canvas, p[1], p[2], p[5], alpha);
                } else if (p[0] == 0) {
                    paint.setColor(0xFFFFFFFF);
                    paint.setAlpha(alpha);
                    canvas.drawCircle(p[1], p[2], p[11] > 0 ? p[5] * 1.6f : p[5], paint);
                    if (p[11] > 0) canvas.drawCircle(p[1] + p[5], p[2] + p[5] * 0.5f, p[5] * 1.1f, paint);
                } else if (p[0] == 1) {
                    drawPetal(canvas, p[1], p[2], p[5], p[7], PETAL[(int) p[9]], (float) Math.cos(time * 3 + p[10]), alpha);
                } else {
                    drawLeaf(canvas, p[1], p[2], p[5], p[7], LEAF[(int) p[9]], (float) Math.cos(time * 3 + p[10]), alpha);
                }
            }

            // фоновые частицы
            if (opt(KEY_SNOW)) {
                Weather.Data wd = Weather.cached();
                boolean storm = s == WINTER && wd != null && (wd.code == 75 || wd.code == 86); // сильный снег — метель
                float cx = w / 2f, cy = h * 0.45f;
                for (float[] o : amb) {
                    switch (s) {
                        case WINTER:
                            if (storm) {
                                float dx = o[0] - cx, dy = o[1] - cy;
                                float dd = Math.max(dp(30), (float) Math.hypot(dx, dy));
                                o[0] += -dy / dd * dp(2.2f) + dp(1.2f) + (float) Math.sin(time + o[4]) * dp(0.5f);
                                o[1] += dx / dd * dp(1.3f) + o[3] * 1.6f;
                            } else {
                                o[1] += o[3];
                                o[0] += (float) Math.sin(o[1] * 0.02f / AndroidUtilities.density + o[4]) * dp(0.35f);
                            }
                            paint.setColor(0xFFFFFFFF);
                            paint.setAlpha(215);
                            canvas.drawCircle(o[0], o[1], o[2], paint);
                            break;
                        case SPRING:
                            o[1] += o[3];
                            o[0] += (float) Math.sin(time * 1.6f + o[4]) * dp(0.8f) + dp(0.25f);
                            o[5] += o[6];
                            drawPetal(canvas, o[0], o[1], o[2], o[5], PETAL[(int) o[7]], (float) Math.cos(time * 2.5f + o[4]), 255);
                            break;
                        case SUMMER:
                            o[1] += o[3];
                            o[0] += (float) Math.sin(time + o[4]) * dp(0.3f);
                            paint.setColor(0xFFFFECAA);
                            paint.setAlpha((int) (255 * (0.35f + 0.35f * Math.sin(time * 3 + o[4]))));
                            canvas.drawCircle(o[0], o[1], o[2], paint);
                            break;
                        case RAIN:
                        case STORM: {
                            float slant = dp(s == STORM ? 2.2f : 1.1f);
                            o[1] += o[3];
                            o[0] += slant;
                            stroke.setColor(0xFFB8D8F0);
                            stroke.setAlpha(s == STORM ? 150 : 120);
                            stroke.setStrokeWidth(dp(1.2f));
                            canvas.drawLine(o[0], o[1], o[0] - slant * o[2] / o[3], o[1] - o[2], stroke);
                            if (o[1] > h) {
                                // брызги внизу
                                if (parts.size() < 300 && r01() < 0.35f) {
                                    for (int q = 0; q < 2; q++) {
                                        parts.add(new float[]{4, o[0], h - dp(2), dp((r01() - 0.5f) * 2.4f), -dp(1.5f + r01() * 1.5f), dp(0.9f), 0.7f, 0, 0, 0, 0, 0});
                                    }
                                }
                                spawnAmb(o, s, w, h, true);
                                continue;
                            }
                            break;
                        }
                        case FOG:
                            o[0] += o[3];
                            paint.setColor(0xFFDDE3EA);
                            for (int q = 0; q < 3; q++) {
                                paint.setAlpha((int) (255 * o[7] * (1 - q * 0.25f)));
                                float hw = o[2] * (1 - q * 0.22f), hh = dp(26) * (1 - q * 0.2f);
                                rect.set(o[0] - hw / 2, o[1] - hh / 2 + (float) Math.sin(time * 0.4f + o[4] + q) * dp(4), o[0] + hw / 2, o[1] + hh / 2);
                                canvas.drawOval(rect, paint);
                            }
                            if (o[0] - o[2] / 2 > w) spawnAmb(o, s, w, h, true);
                            continue;
                        case CLEAR:
                            if (night()) {
                                float tw = 0.45f + 0.45f * (float) Math.sin(time * 2.2f + o[4] * 3);
                                paint.setColor(0xFFFFFFFF);
                                paint.setAlpha((int) (255 * tw));
                                canvas.drawCircle(o[0], o[1], o[2], paint);
                            }
                            continue;
                        default:
                            o[1] += o[3];
                            o[0] += (float) Math.sin(time * 1.3f + o[4]) * dp(1.3f) + dp(0.3f);
                            o[5] += o[6] + (float) Math.sin(time + o[4]) * 0.02f;
                            drawLeaf(canvas, o[0], o[1], o[2], o[5], LEAF[(int) o[7]], (float) Math.cos(time * 2 + o[4]), 255);
                            break;
                    }
                    // частица упала на аватарку: снег медленно нарастает, лепесток/листик прилипает там, где упал
                    if (vis != null && s != SUMMER && s != CLEAR && s != FOG) {
                        for (int k = 0; k < vis.size(); k++) {
                            float[] a = vis.get(k);
                            float dx = o[0] - a[0], dy = o[1] - a[1];
                            if (dy > -a[2] * 0.2f) continue;
                            float dist = (float) Math.hypot(dx, dy);
                            if (s == WINTER) {
                                if (Math.abs(dx) < a[2] * 0.7f && Math.abs(o[1] - (a[1] - a[2] * 0.78f)) < dp(4)) {
                                    Decor d = visDecor.get(k);
                                    d.amt = Math.min(1f, d.amt + 0.0045f);
                                    spawnAmb(o, s, w, h, true);
                                    break;
                                }
                            } else if (dist > a[2] * 0.75f && dist < a[2] * 1.05f) {
                                Decor d = visDecor.get(k);
                                boolean wet = s == RAIN || s == STORM;
                                int max = s == SPRING ? 5 : wet ? 6 : 4;
                                if (d.items.size() < max && r01() < (s == SPRING ? 0.35f : wet ? 0.08f : 0.55f)) {
                                    addItem(d, s, (float) Math.atan2(dy, dx));
                                    spawnAmb(o, s, w, h, true);
                                }
                                break;
                            }
                        }
                    }
                    if (o[1] > h + dp(15) || o[1] < -dp(20) || o[0] > w + dp(20) || o[0] < -dp(20)) {
                        spawnAmb(o, s, w, h, true);
                    }
                }
            }
            if (s == STORM) {
                // молния: двойная вспышка раз в 6–15 секунд
                if (nextFlash <= 0) nextFlash = time + 6 + r01() * 9;
                if (time >= nextFlash) {
                    flashStart = time;
                    nextFlash = time + 6 + r01() * 9;
                }
                float ft = time - flashStart;
                float fa = ft < 0.12f ? 0.30f * (1 - ft / 0.12f) : ft > 0.2f && ft < 0.36f ? 0.22f * (1 - (ft - 0.2f) / 0.16f) : 0;
                if (fa > 0) {
                    paint.setColor(0xFFFFFFFF);
                    paint.setAlpha((int) (255 * fa));
                    canvas.drawRect(0, 0, w, h, paint);
                }
            }
            Weather.Data wd2 = Weather.cached();
            if (s == SUMMER && !night() && (wd2 == null || wd2.temp >= 12)) {
                if (butterfly == null && r01() < 0.004f) {
                    boolean left = r01() < 0.5f;
                    butterfly = new float[]{left ? -dp(20) : w + dp(20), dp(120) + r01() * Math.max(1, h - dp(240)), dp(left ? 1.2f : -1.2f), dp(9), r01() * 6, rnd.nextInt(WINGS.length)};
                }
                if (butterfly != null) drawButterfly(canvas, w);
            }
            paint.setAlpha(255);
            if (isShown()) {
                postInvalidateOnAnimation();
            }
        }
    }
}
