package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * Springy circular battery gauge: bouncing fill, highlighted tick ring that
 * rotates while charging, glow head, charging comet and a soft pop on update.
 * Developed by Asmit Upadhyay.
 */
public final class BatteryRingView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final Typeface monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private String cachedTxt = "--";
    private int cachedShown = -999;
    private boolean cachedCharging = false;
    private ThemePalette theme;
    private int pct = -1;
    private boolean charging = false;
    private boolean legacy = false;

    private float displayPct = 0f;
    private float pctVel = 0f;
    private float bump = 0f;
    private float bumpVel = 0f;
    private float phase = 0f;
    private long lastNanos = 0L;

    private RadialGradient glowShader;
    private int glowColor = 0;
    private float glowRadius = -1f;

    public BatteryRingView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.theme = theme;
        this.density = ctx.getResources().getDisplayMetrics().density;
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        invalidate();
    }

    public void setBattery(int pct, boolean charging, boolean legacy) {
        int prev = this.pct;
        this.pct = pct;
        this.charging = charging;
        this.legacy = legacy;
        if (legacy) {
            displayPct = pct >= 0 ? pct : 0f;
            pctVel = 0f;
            bump = 0f;
            bumpVel = 0f;
            phase = 0f;
        } else if (pct >= 0 && pct != prev) {
            bumpVel += (prev < 0 ? 4.2f : 2.4f);
        }
        lastNanos = 0L;
        invalidate();
    }

    /** Extra pop used when the headphones finish connecting. */
    public void pop() {
        if (legacy || MotionHub.isLegacy()) return;
        bumpVel += 5.0f;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float dt = 1f / 60f;
        long now = System.nanoTime();
        if (lastNanos != 0L) {
            dt = Math.max(0.001f, Math.min(0.05f, (now - lastNanos) / 1_000_000_000f));
        }
        lastNanos = now;

        boolean keep = false;
        float target = pct >= 0 ? pct : 0f;
        if (!legacy) {
            // Bouncy battery fill spring
            float k = 145f;
            float cd = 2f * 0.56f * (float) Math.sqrt(k);
            float acc = -k * (displayPct - target) - cd * pctVel;
            pctVel += acc * dt;
            displayPct += pctVel * dt;
            if (Math.abs(displayPct - target) > 0.12f || Math.abs(pctVel) > 1.0f) {
                keep = true;
            } else {
                displayPct = target;
                pctVel = 0f;
            }
            // Update pop spring
            float kb = 310f;
            float cb = 2f * 0.27f * (float) Math.sqrt(kb);
            float ba = -kb * bump - cb * bumpVel;
            bumpVel += ba * dt;
            bump += bumpVel * dt;
            if (Math.abs(bump) > 0.0015f || Math.abs(bumpVel) > 0.015f) {
                keep = true;
            } else {
                bump = 0f;
                bumpVel = 0f;
            }
            if (charging) {
                phase = (phase + dt * 2.1f) % (float) (Math.PI * 2.0);
                keep = true;
            }
        } else {
            displayPct = target;
            pctVel = 0f;
            bump = 0f;
            bumpVel = 0f;
        }

        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - 4f * density;

        int accent = theme.accent;
        int ar = Color.red(accent);
        int ag = Color.green(accent);
        int ab = Color.blue(accent);
        if (pct >= 0 && pct <= 15 && !charging) accent = 0xFFFF5A5F;
        else if (pct >= 0 && pct <= 30 && !charging) accent = 0xFFFFB020;
        int ar2 = Color.red(accent), ag2 = Color.green(accent), ab2 = Color.blue(accent);

        float frac = Math.max(0f, Math.min(1f, displayPct / 100f));

        c.save();
        if (!legacy && Math.abs(bump) > 0.0005f) {
            float sc = 1f + bump * 0.085f;
            c.scale(sc, sc, cx, cy);
        }

        // 24-tick outer ring; ticks inside the filled arc light up with accent
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        if (!legacy && charging) {
            c.save();
            c.rotate((float) Math.toDegrees(phase) * 0.55f, cx, cy);
        }
        float fillDeg = frac * 360f;
        for (int i = 0; i < 24; i++) {
            double a = Math.toRadians(i * 15.0 - 90.0);
            float len = (i % 6 == 0) ? 3.1f * density : 1.6f * density;
            float r1 = r + 1.8f * density;
            float r0 = r1 - len;
            paint.setStrokeWidth(0.95f * density);
            boolean lit = pct >= 0 && (i * 15f) <= fillDeg + 0.5f && (i * 15f) > 0f;
            if (lit) {
                paint.setColor(ThemePalette.withAlpha(accent, i % 6 == 0 ? 170 : 105));
            } else {
                paint.setColor(ThemePalette.withAlpha(theme.fg, i % 6 == 0 ? 44 : 24));
            }
            c.drawLine(
                    cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0,
                    cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    paint
            );
        }
        if (!legacy && charging) c.restore();

        // Track ring
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2.6f * density);
        paint.setColor(ThemePalette.withAlpha(theme.fg, 0x22));
        c.drawCircle(cx, cy, r, paint);

        if (pct >= 0) {
            float a = (!legacy && charging) ? (0.70f + 0.30f * (float) Math.sin(phase * 1.4f)) : 1f;
            paint.setColor(ThemePalette.withAlpha(accent, Math.round(a * 255)));
            rect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rect, -90f, 360f * frac, false, paint);

            if (frac > 0.01f) {
                double end = Math.toRadians(-90f + 360f * frac);
                float hx = cx + (float) Math.cos(end) * r;
                float hy = cy + (float) Math.sin(end) * r;
                float gr = 5.8f * density;
                if (glowShader == null || glowColor != accent || Math.abs(glowRadius - gr) > 0.01f) {
                    glowColor = accent;
                    glowRadius = gr;
                    glowShader = new RadialGradient(0f, 0f, gr,
                            new int[]{Color.argb(175, ar2, ag2, ab2), Color.argb(58, ar2, ag2, ab2), Color.argb(0, ar2, ag2, ab2)},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
                }
                c.save();
                c.translate(hx, hy);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(glowShader);
                int ga = legacy ? 150 : Math.round(150 + 80 * a);
                paint.setAlpha(Math.min(255, ga));
                c.drawCircle(0f, 0f, gr, paint);
                paint.setShader(null);
                paint.setAlpha(255);
                if (!legacy && bump != 0f) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.2f * density);
                    paint.setColor(ThemePalette.withAlpha(accent, Math.round(Math.min(120f, Math.abs(bump) * 90f))));
                    c.drawCircle(0f, 0f, gr * (1.0f + Math.abs(bump) * 1.6f), paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                paint.setColor(accent);
                c.drawCircle(0f, 0f, 1.9f * density, paint);
                c.restore();
            }

            if (!legacy && charging) {
                // Rotating luminous comet while charging
                float deg = (float) Math.toDegrees(phase);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(2.6f * density);
                paint.setColor(ThemePalette.withAlpha(theme.fg, 155));
                rect.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(rect, deg, 46f, false, paint);
                paint.setStrokeWidth(1.6f * density);
                paint.setColor(ThemePalette.withAlpha(accent, 215));
                c.drawArc(rect, deg + 22f, 26f, false, paint);
                // Bright comet head
                double ha = Math.toRadians(deg + 48f);
                float chx = cx + (float) Math.cos(ha) * r;
                float chy = cy + (float) Math.sin(ha) * r;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accent);
                c.drawCircle(chx, chy, 2.1f * density, paint);
            }
        }

        String txt;
        if (pct < 0) {
            txt = "--";
        } else {
            int shown = (int) Math.round(Math.max(0f, Math.min(100f, displayPct)));
            if (shown != cachedShown || charging != cachedCharging) {
                cachedShown = shown;
                cachedCharging = charging;
                cachedTxt = charging ? ("⚡" + shown) : (shown + "%");
            }
            txt = cachedTxt;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setTypeface(monoBold);
        paint.setTextSize(11f * density);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(ThemePalette.withAlpha(theme.fg, pct >= 0 ? 245 : 110));
        paint.getFontMetrics(fm);
        c.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, paint);

        c.restore();

        if (keep && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * density;
    }
}
