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
 * Smooth arc-interpolated circular battery gauge with tick ring, arc head glow,
 * charging comet sweep and low-battery tint.
 * Developed by Asmit Upadhyay.
 */
public final class BatteryRingView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private ThemePalette theme;
    private int pct = -1;
    private boolean charging = false;
    private boolean legacy = false;
    private float displayPct = 0f;
    private float pulse = 0f;
    private float comet = 0f;
    private long lastNanos = 0L;

    public BatteryRingView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.theme = theme;
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        invalidate();
    }

    public void setBattery(int pct, boolean charging, boolean legacy) {
        this.pct = pct;
        this.charging = charging;
        this.legacy = legacy;
        if (legacy && pct >= 0) {
            displayPct = pct;
            pulse = 0f;
            comet = 0f;
        }
        lastNanos = 0L;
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
        if (!legacy && Math.abs(displayPct - target) > 0.1f) {
            displayPct += (target - displayPct) * (1f - (float) Math.exp(-7f * dt));
            keep = true;
        } else if (legacy) {
            displayPct = target;
        }
        if (!legacy && charging) {
            pulse = (pulse + dt * 3f) % (float) (2.0 * Math.PI);
            comet = (comet + dt * 1.55f) % (float) (2.0 * Math.PI);
            keep = true;
        }

        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - dp(4);

        // Faint tick ring (24 ticks, every 6th slightly longer)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        for (int i = 0; i < 24; i++) {
            double a = Math.toRadians(i * 15.0 - 90.0);
            float len = (i % 6 == 0) ? dp(3.0f) : dp(1.5f);
            float r1 = r + dp(1.6f);
            float r0 = r1 - len;
            paint.setStrokeWidth(dp(0.9f));
            paint.setColor(ThemePalette.withAlpha(theme.fg, i % 6 == 0 ? 42 : 22));
            c.drawLine(
                    cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0,
                    cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    paint
            );
        }

        // Track ring
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(2.6f));
        paint.setColor(ThemePalette.withAlpha(theme.fg, 0x22));
        c.drawCircle(cx, cy, r, paint);

        int accent = theme.accent;
        if (pct >= 0) {
            if (pct <= 15 && !charging) accent = 0xFFFF5A5F;
            else if (pct <= 30 && !charging) accent = 0xFFFFB020;
        }
        int ar = Color.red(accent);
        int ag = Color.green(accent);
        int ab = Color.blue(accent);

        if (pct >= 0) {
            float frac = Math.max(0f, Math.min(1f, displayPct / 100f));
            float a = (charging && !legacy) ? (0.72f + 0.28f * (float) Math.sin(pulse)) : 1f;
            paint.setColor(ThemePalette.withAlpha(accent, Math.round(a * 255)));
            rect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rect, -90f, 360f * frac, false, paint);

            if (!legacy && frac > 0.01f) {
                // Glowing head dot at end of charge arc
                double end = Math.toRadians(-90f + 360f * frac);
                float hx = cx + (float) Math.cos(end) * r;
                float hy = cy + (float) Math.sin(end) * r;
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new RadialGradient(hx, hy, dp(5.5f),
                        new int[]{Color.argb(170, ar, ag, ab), Color.argb(60, ar, ag, ab), Color.argb(0, ar, ag, ab)},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(hx, hy, dp(5.5f), paint);
                paint.setShader(null);
                paint.setColor(accent);
                c.drawCircle(hx, hy, dp(1.9f), paint);
            }

            if (!legacy && charging) {
                // Rotating luminous comet arc while charging
                float deg = (float) Math.toDegrees(comet);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(dp(2.6f));
                paint.setColor(ThemePalette.withAlpha(theme.fg, 150));
                rect.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(rect, deg, 46f, false, paint);
                paint.setStrokeWidth(dp(1.6f));
                paint.setColor(ThemePalette.withAlpha(accent, 210));
                c.drawArc(rect, deg + 22f, 26f, false, paint);
            }
        }

        String txt = pct >= 0 ? (charging ? "⚡" + pct : pct + "%") : "--";
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        paint.setTextSize(dp(11f));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(ThemePalette.withAlpha(theme.fg, pct >= 0 ? 245 : 110));
        Paint.FontMetrics fm = paint.getFontMetrics();
        c.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, paint);

        if (keep && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
