package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Smooth arc-interpolated circular battery gauge with charging pulse.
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
        if (legacy && pct >= 0) displayPct = pct;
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
        } else {
            displayPct = target;
        }
        if (!legacy && charging) {
            pulse = (pulse + dt * 3f) % (float) (2.0 * Math.PI);
            keep = true;
        }

        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - dp(4);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(2.6f));
        paint.setColor(ThemePalette.withAlpha(theme.fg, 0x22));
        c.drawCircle(cx, cy, r, paint);

        if (pct >= 0) {
            float frac = Math.max(0f, Math.min(1f, displayPct / 100f));
            float a = charging ? (0.72f + 0.28f * (float) Math.sin(pulse)) : 1f;
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(a * 255)));
            rect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(rect, -90f, 360f * frac, false, paint);
        }

        String txt = pct >= 0 ? (charging ? "⚡" + pct : pct + "%") : "--";
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        paint.setTextSize(dp(11f));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(ThemePalette.withAlpha(theme.fg, pct >= 0 ? 245 : 110));
        Paint.FontMetrics fm = paint.getFontMetrics();
        c.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, paint);

        if (keep && getWindowVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
