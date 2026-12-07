package com.ibek.ghost;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Cells.DialogCell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;

/**
 * Новогодний режим: снег, метель, гирлянда под шапкой и снежные шапки на аватарках,
 * которые осыпаются при прокрутке и медленно нарастают от падающего снега.
 * Слой рисуется поверх экрана и не перехватывает нажатия.
 */
public class NewYear {

    public static final String KEY_ON = "ny_on";
    public static final String KEY_SNOW = "ny_snow";
    public static final String KEY_STORM = "ny_storm";
    public static final String KEY_GARLAND = "ny_garland";
    public static final String KEY_CAPS = "ny_caps";

    public static boolean on() {
        return Extras.get(KEY_ON, false);
    }

    public static boolean opt(String key) {
        return Extras.get(key, !KEY_STORM.equals(key));
    }

    private static final ArrayList<Overlay> overlays = new ArrayList<>();

    public static void setOn(boolean v) {
        Extras.set(KEY_ON, v);
        refreshAll();
    }

    public static void refreshAll() {
        for (Overlay o : new ArrayList<>(overlays)) {
            o.invalidate();
        }
    }

    /** общие шапки для всех экранов — чтобы снег не появлялся заново при каждом открытии */
    private static final HashMap<Long, float[]> caps = new HashMap<>();

    public static Overlay attach(ViewGroup parent, RecyclerView list, View actionBar) {
        Overlay o = new Overlay(parent.getContext(), list, actionBar);
        parent.addView(o, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return o;
    }

    @SuppressLint("ViewConstructor")
    public static class Overlay extends View {

        private final RecyclerView list;
        private final View actionBar;
        private final Random rnd = new Random();
        private final Paint snowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bulbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wirePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        // снежинки: x, y, r, speed, phase
        private float[][] flakes;
        // осыпающийся снег: x, y, vx, vy, r, life, clump
        private final ArrayList<float[]> parts = new ArrayList<>();
        private int lastOffset = Integer.MIN_VALUE;
        private float time;
        private final int[] tmp = new int[2];
        private final int[] tmp2 = new int[2];

        Overlay(Context context, RecyclerView list, View actionBar) {
            super(context);
            this.list = list;
            this.actionBar = actionBar;
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            snowPaint.setColor(0xFFFFFFFF);
            dripPaint.setColor(0xFFEEF4FA);
            wirePaint.setColor(0xFF2E4A2E);
            wirePaint.setStyle(Paint.Style.STROKE);
            wirePaint.setStrokeWidth(AndroidUtilities.dp(1.2f));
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

        private void ensureFlakes(int w, int h) {
            int count = Math.max(40, Math.min(110, w * h / AndroidUtilities.dp(1) / AndroidUtilities.dp(1) / 2600));
            if (flakes != null && flakes.length == count) return;
            flakes = new float[count][5];
            for (float[] f : flakes) {
                f[0] = rnd.nextFloat() * w;
                f[1] = rnd.nextFloat() * h;
                f[2] = AndroidUtilities.dp(0.6f + rnd.nextFloat() * 1.8f);
                f[3] = AndroidUtilities.dp(0.25f + rnd.nextFloat() * 0.7f);
                f[4] = rnd.nextFloat() * 6.28f;
            }
        }

        private static float bump(float seed, int i) {
            return (float) (Math.sin(seed + i * 1.7) * 0.5 + Math.sin(seed * 2.3 + i * 3.1) * 0.5);
        }

        private float[] capFor(long did) {
            float[] c = caps.get(did);
            if (c == null) {
                c = new float[]{0.75f + rnd.nextFloat() * 0.25f, rnd.nextFloat() * 100f, (rnd.nextFloat() - 0.5f) * 0.25f};
                caps.put(did, c);
            }
            return c;
        }

        private void drawCap(Canvas canvas, float x, float y, float r, float a, float seed, float tilt) {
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
                if (i == 0) {
                    path.moveTo(px, py);
                } else {
                    path.quadTo(px0, py0, (px0 + px) / 2, (py0 + py) / 2);
                }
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
            capPaint.setShader(new LinearGradient(0, -h - r * 0.1f, 0, r * 0.6f,
                    new int[]{0xFFFFFFFF, 0xFFF1F6FB, 0xFFBFD3E6}, new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
            canvas.drawPath(path, capPaint);
            if (a > 0.35f) {
                for (int k = 0; k < 2; k++) {
                    float dx = (-0.45f + k * 0.7f + 0.1f * bump(seed, k + 5)) * w;
                    float dl = r * (0.18f + 0.22f * a) * (0.6f + 0.4f * Math.abs(bump(seed, k + 9)));
                    float yb = r * 0.55f - (float) Math.sqrt(Math.max(0, 1 - Math.pow(dx / (r * 1.02f), 2))) * r * 0.55f + r * 0.2f * a;
                    path.reset();
                    path.moveTo(dx - r * 0.07f, yb - 2);
                    path.quadTo(dx - r * 0.08f, yb + dl, dx, yb + dl + r * 0.04f);
                    path.quadTo(dx + r * 0.08f, yb + dl, dx + r * 0.07f, yb - 2);
                    canvas.drawPath(path, dripPaint);
                }
            }
            canvas.restore();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!on()) {
                parts.clear();
                return;
            }
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            ensureFlakes(w, h);
            time += 0.016f;
            getLocationInWindow(tmp);

            // гирлянда под шапкой
            if (actionBar != null && opt(KEY_GARLAND)) {
                actionBar.getLocationInWindow(tmp2);
                float gy = tmp2[1] - tmp[1] + actionBar.getHeight();
                int bulbs = Math.max(8, w / AndroidUtilities.dp(26));
                float step = w / (float) bulbs;
                path.reset();
                path.moveTo(0, gy);
                for (int i = 0; i < bulbs; i++) {
                    path.quadTo(step * i + step / 2, gy + AndroidUtilities.dp(7), step * (i + 1), gy);
                }
                canvas.drawPath(path, wirePaint);
                int[] colors = {0xFFFF5B5B, 0xFFFFD54A, 0xFF4ADE80, 0xFF60A5FA};
                for (int i = 0; i < bulbs; i++) {
                    float blink = (float) (0.55 + 0.45 * Math.sin(time * 3.2 + (i % 4) * 1.6));
                    bulbPaint.setColor(colors[i % 4]);
                    bulbPaint.setAlpha((int) (255 * blink));
                    float bx = step * i + step / 2, by = gy + AndroidUtilities.dp(6);
                    canvas.drawOval(bx - AndroidUtilities.dp(3), by, bx + AndroidUtilities.dp(3), by + AndroidUtilities.dp(8), bulbPaint);
                }
            }

            // шапки на аватарках + осыпание при прокрутке
            ArrayList<float[]> visibleCaps = null;
            ArrayList<float[]> capRefs = null;
            if (list != null && opt(KEY_CAPS) && list.isShown()) {
                int off = list.computeVerticalScrollOffset();
                float v = lastOffset == Integer.MIN_VALUE ? 0 : off - lastOffset;
                lastOffset = off;
                list.getLocationInWindow(tmp2);
                float lx = tmp2[0] - tmp[0], ly = tmp2[1] - tmp[1];
                visibleCaps = new ArrayList<>();
                capRefs = new ArrayList<>();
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
                    float[] c = capFor(did);
                    if (Math.abs(v) > AndroidUtilities.dp(1.5f) && c[0] > 0.05f) {
                        float loss = Math.min(c[0], Math.abs(v) / AndroidUtilities.density * 0.004f);
                        c[0] -= loss;
                        int cnt = Math.min(14, Math.round(loss * 160));
                        for (int k = 0; k < cnt && parts.size() < 400; k++) {
                            double ang = rnd.nextFloat() * Math.PI;
                            parts.add(new float[]{
                                    x + (float) Math.cos(ang) * r * 0.75f,
                                    y - r * 0.6f - rnd.nextFloat() * r * 0.3f,
                                    AndroidUtilities.dp((rnd.nextFloat() - 0.5f) * 1.6f),
                                    -v * 0.12f * rnd.nextFloat() - AndroidUtilities.dp(rnd.nextFloat() * 0.6f),
                                    AndroidUtilities.dp(0.8f + rnd.nextFloat() * 2.2f),
                                    1f,
                                    rnd.nextFloat() < 0.18f ? 1 : 0});
                        }
                    }
                    drawCap(canvas, x, y, r, c[0], c[1], c[2]);
                    visibleCaps.add(new float[]{x, y, r});
                    capRefs.add(c);
                }
            }

            // осыпающийся снег
            float g = AndroidUtilities.dp(0.12f);
            for (int i = parts.size() - 1; i >= 0; i--) {
                float[] p = parts.get(i);
                p[3] += g;
                p[2] *= 0.985f;
                p[0] += p[2] + (float) Math.sin(p[1] * 0.05f / AndroidUtilities.density) * AndroidUtilities.dp(0.3f);
                p[1] += p[3];
                if (p[3] > 0) p[5] -= 0.006f;
                if (p[5] <= 0 || p[1] > h + 10) {
                    parts.remove(i);
                    continue;
                }
                snowPaint.setAlpha((int) (255 * Math.max(0, p[5])));
                canvas.drawCircle(p[0], p[1], p[6] > 0 ? p[4] * 1.6f : p[4], snowPaint);
                if (p[6] > 0) canvas.drawCircle(p[0] + p[4], p[1] + p[4] * 0.5f, p[4] * 1.1f, snowPaint);
            }

            // падающий снег / метель; снежинки, попавшие на аватарку, медленно наращивают шапку
            if (opt(KEY_SNOW) || opt(KEY_STORM)) {
                boolean storm = opt(KEY_STORM);
                float cx = w / 2f, cy = h * 0.45f;
                snowPaint.setAlpha(215);
                for (float[] f : flakes) {
                    if (storm) {
                        float dx = f[0] - cx, dy = f[1] - cy;
                        float d = Math.max(AndroidUtilities.dp(30), (float) Math.hypot(dx, dy));
                        f[0] += -dy / d * AndroidUtilities.dp(2.2f) + AndroidUtilities.dp(1.2f) + (float) Math.sin(time + f[4]) * AndroidUtilities.dp(0.5f);
                        f[1] += dx / d * AndroidUtilities.dp(1.3f) + f[3] * 1.6f;
                    } else {
                        f[0] += (float) Math.sin(f[1] * 0.02f / AndroidUtilities.density + f[4]) * AndroidUtilities.dp(0.35f);
                        f[1] += f[3];
                    }
                    if (visibleCaps != null) {
                        for (int ci = 0; ci < visibleCaps.size(); ci++) {
                            float[] c = visibleCaps.get(ci);
                            if (Math.abs(f[0] - c[0]) < c[2] * 0.8f && Math.abs(f[1] - (c[1] - c[2] * 0.75f)) < AndroidUtilities.dp(3)) {
                                float[] cap = capRefs.get(ci);
                                cap[0] = Math.min(1f, cap[0] + 0.0045f); // нарастает медленно
                                f[1] = -5;
                                f[0] = rnd.nextFloat() * w;
                                break;
                            }
                        }
                    }
                    if (f[1] > h || f[0] > w + 20 || f[0] < -20) {
                        f[1] = -5;
                        f[0] = rnd.nextFloat() * w;
                    }
                    canvas.drawCircle(f[0], f[1], f[2], snowPaint);
                }
            }
            snowPaint.setAlpha(255);
            if (isShown()) {
                postInvalidateOnAnimation();
            }
        }
    }
}
