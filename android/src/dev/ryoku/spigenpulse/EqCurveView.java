package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/**
 * Smooth cubic Bezier 10-band DSP EQ curve with optional Harman target overlay.
 * Developed by Asmit Upadhyay.
 */
public final class EqCurveView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] target = new float[10];
    private final float[] display = new float[10];
    private ThemePalette theme;
    private boolean harmanOverlay = true;
    private boolean legacy = false;
    private long lastNanos = 0L;

    public EqCurveView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.theme = theme;
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        invalidate();
    }

    public void setHarman(boolean on) {
        this.harmanOverlay = on;
        invalidate();
    }

    public void setGains(float[] gains, boolean instant) {
        this.legacy = instant;
        for (int i = 0; i < 10; i++) {
            float g = Math.max(-8f, Math.min(8f, gains[i]));
            target[i] = g;
            if (instant) display[i] = g;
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

        boolean moved = false;
        if (!legacy) {
            for (int i = 0; i < 10; i++) {
                float d = target[i] - display[i];
                if (Math.abs(d) > 0.015f) {
                    display[i] += d * (1f - (float) Math.exp(-13f * dt));
                    moved = true;
                } else {
                    display[i] = target[i];
                }
            }
        }

        float px = dp(12);
        float py = dp(10);
        float gw = Math.max(10f, w - 2 * px);
        float gh = Math.max(10f, h - 2 * py);
        float midY = py + gh / 2f;

        // Gridlines
        paint.setStyle(Paint.Style.STROKE);
        paint.setPathEffect(null);
        paint.setStrokeWidth(dp(1f));
        float[] gridDb = {8f, 0f, -8f};
        int[] gridAlpha = {18, 42, 18};
        for (int i = 0; i < 3; i++) {
            float y = midY - (gridDb[i] / 8f) * (gh / 2f);
            paint.setColor(ThemePalette.withAlpha(theme.fg, gridAlpha[i]));
            c.drawLine(px, y, w - px, y, paint);
        }

        // Harman overlay
        if (harmanOverlay) {
            float[] harman = RcspCodec.PRESET_GAINS[1];
            buildCurve(path, harman, px, gw, midY, gh, false);
            paint.setPathEffect(new DashPathEffect(new float[]{dp(3), dp(5)}, 0f));
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(ThemePalette.withAlpha(theme.fg, 68));
            c.drawPath(path, paint);
            paint.setPathEffect(null);
        }

        // Gradient fill
        buildCurve(path, display, px, gw, midY, gh, true);
        int ar = Color.red(theme.accent);
        int ag = Color.green(theme.accent);
        int ab = Color.blue(theme.accent);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(
                0, py, 0, h - py,
                new int[]{Color.argb(56, ar, ag, ab), Color.argb(6, ar, ag, ab), Color.argb(38, ar, ag, ab)},
                new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP
        ));
        c.drawPath(path, paint);
        paint.setShader(null);

        // Soft glowing halo under live EQ curve
        buildCurve(path, display, px, gw, midY, gh, false);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(6f));
        paint.setColor(ThemePalette.withAlpha(theme.accent, 42));
        c.drawPath(path, paint);

        // Stroke
        paint.setStrokeWidth(dp(2.2f));
        paint.setColor(ThemePalette.withAlpha(theme.accent, 245));
        c.drawPath(path, paint);

        // Nodes
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 10; i++) {
            float x = px + (i / 9f) * gw;
            float y = midY - (display[i] / 8f) * (gh / 2f);
            paint.setColor(theme.bg);
            c.drawCircle(x, y, dp(4f), paint);
            paint.setColor(theme.accent);
            c.drawCircle(x, y, dp(2.5f), paint);
        }

        if (moved && getWindowVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private static void buildCurve(Path out, float[] vals, float px, float gw, float midY, float gh, boolean closeToMid) {
        out.reset();
        float x0 = px;
        float y0 = midY - (vals[0] / 8f) * (gh / 2f);
        if (closeToMid) {
            out.moveTo(x0, midY);
            out.lineTo(x0, y0);
        } else {
            out.moveTo(x0, y0);
        }
        float prevX = x0, prevY = y0;
        for (int i = 1; i < 10; i++) {
            float x = px + (i / 9f) * gw;
            float y = midY - (vals[i] / 8f) * (gh / 2f);
            float mx = (prevX + x) / 2f;
            out.cubicTo(mx, prevY, mx, y, x, y);
            prevX = x;
            prevY = y;
        }
        if (closeToMid) {
            out.lineTo(prevX, midY);
            out.close();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
