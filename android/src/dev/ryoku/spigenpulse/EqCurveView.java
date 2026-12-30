package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * Spring-damped 10-band DSP EQ curve. Bands overshoot elastically toward new
 * gains, pulses of light flow along the curve, and the graph itself can be
 * dragged vertically to sculpt bands with overshoot.
 * Developed by Asmit Upadhyay.
 */
public final class EqCurveView extends View {
    public interface OnBandEdit {
        void onBandEdit(int band, float gainDb, boolean done);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] target = new float[10];
    private final float[] display = new float[10];
    private final float[] vel = new float[10];
    private final float density;
    private ThemePalette theme;
    private boolean harmanOverlay = true;
    private boolean legacy = false;
    private boolean editable = false;
    private OnBandEdit bandEdit;

    private float phase = 0f;
    private long lastNanos = 0L;

    private int editBand = -1;
    private float editGain = 0f;

    private LinearGradient fillShader;
    private RadialGradient pulseShader;
    private RadialGradient nodeShader;
    private int shaderH = -1;
    private int shaderAccent = -1;

    public EqCurveView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.theme = theme;
        this.density = ctx.getResources().getDisplayMetrics().density;
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        shaderAccent = -1;
        invalidate();
    }

    public void setHarman(boolean on) {
        this.harmanOverlay = on;
        invalidate();
    }

    public void setEditable(boolean e) {
        this.editable = e;
        if (!e) editBand = -1;
    }

    public void setOnBandEditListener(OnBandEdit l) {
        this.bandEdit = l;
    }

    public void setGains(float[] gains, boolean instant) {
        if (instant) {
            this.legacy = true;
            for (int i = 0; i < 10; i++) {
                float g = Math.max(-8f, Math.min(8f, gains[i]));
                target[i] = g;
                display[i] = g;
                vel[i] = 0f;
            }
        } else {
            if (this.legacy) {
                this.legacy = false;
                for (int i = 0; i < 10; i++) {
                    float g = Math.max(-8f, Math.min(8f, gains[i]));
                    target[i] = g;
                    display[i] = g;
                    vel[i] = 0f;
                }
            } else {
                for (int i = 0; i < 10; i++) {
                    target[i] = Math.max(-8f, Math.min(8f, gains[i]));
                }
            }
        }
        lastNanos = 0L;
        invalidate();
    }

    public void cancelInteraction() {
        editBand = -1;
        if (legacy) {
            for (int i = 0; i < 10; i++) {
                display[i] = target[i];
                vel[i] = 0f;
            }
        }
        invalidate();
    }

    private float dp(float v) {
        return v * density;
    }

    private void ensureShaders(int h) {
        if (shaderH == h && shaderAccent == theme.accent && fillShader != null) return;
        shaderH = h;
        shaderAccent = theme.accent;
        int ar = Color.red(theme.accent), ag = Color.green(theme.accent), ab = Color.blue(theme.accent);
        float py = dp(10f);
        fillShader = new LinearGradient(0, py, 0, h - py,
                new int[]{Color.argb(62, ar, ag, ab), Color.argb(8, ar, ag, ab), Color.argb(42, ar, ag, ab)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        float pr = dp(12f);
        pulseShader = new RadialGradient(0f, 0f, pr,
                new int[]{Color.argb(185, ar, ag, ab), Color.argb(50, ar, ag, ab), Color.argb(0, ar, ag, ab)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        float nr = dp(7.5f);
        nodeShader = new RadialGradient(0f, 0f, nr,
                new int[]{Color.argb(130, ar, ag, ab), Color.argb(40, ar, ag, ab), Color.argb(0, ar, ag, ab)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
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
            phase = (phase + dt * 0.62f) % (float) (Math.PI * 2.0);
            float k = 235f;
            float cd = 2f * 0.52f * (float) Math.sqrt(k);
            int steps = 2;
            float hstep = dt / steps;
            for (int i = 0; i < 10; i++) {
                float x = display[i];
                float v = vel[i];
                float tg = target[i];
                for (int n = 0; n < steps; n++) {
                    float acc = -k * (x - tg) - cd * v;
                    v += acc * hstep;
                    x += v * hstep;
                }
                display[i] = x;
                vel[i] = v;
                if (Math.abs(x - tg) < 0.008f && Math.abs(v) < 0.03f) {
                    display[i] = tg;
                    vel[i] = 0f;
                } else {
                    moved = true;
                }
            }
        } else {
            for (int i = 0; i < 10; i++) {
                display[i] = target[i];
                vel[i] = 0f;
            }
        }

        float px = dp(12f);
        float py = dp(10f);
        float gw = Math.max(10f, w - 2 * px);
        float gh = Math.max(10f, h - 2 * py);
        float midY = py + gh / 2f;
        ensureShaders(h);

        // Vertical band guides
        paint.setStyle(Paint.Style.STROKE);
        paint.setPathEffect(null);
        paint.setShader(null);
        paint.setStrokeWidth(dp(0.8f));
        for (int i = 0; i < 10; i++) {
            float x = px + (i / 9f) * gw;
            paint.setColor(ThemePalette.withAlpha(theme.fg, i == 0 || i == 9 ? 16 : 9));
            c.drawLine(x, py, x, h - py, paint);
        }
        // Editing guide highlight
        if (!legacy && editBand >= 0) {
            float ex = px + (editBand / 9f) * gw;
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, 110));
            c.drawLine(ex, py, ex, h - py, paint);
        }

        // Horizontal dB gridlines
        paint.setStrokeWidth(dp(1f));
        float[] gridDb = {8f, 0f, -8f};
        int[] gridAlpha = {18, 42, 18};
        for (int i = 0; i < 3; i++) {
            float y = midY - (gridDb[i] / 8f) * (gh / 2f);
            paint.setColor(ThemePalette.withAlpha(theme.fg, gridAlpha[i]));
            c.drawLine(px, y, w - px, y, paint);
        }

        // Harman target curve as a marching dotted line (no per-frame allocations)
        if (harmanOverlay) {
            float[] harman = RcspCodec.PRESET_GAINS[1];
            int dots = Math.max(16, Math.round(gw / dp(5.2f)));
            float march = legacy ? 0f : (phase / (float) (Math.PI * 2.0));
            paint.setStyle(Paint.Style.FILL);
            for (int d = 0; d <= dots; d++) {
                float u = d / (float) dots;
                float uu = (u + march * 0.02f) % 1f;
                float x = px + u * gw;
                float y = curveYAt(harman, u, px, gw, midY, gh);
                float tw = 0.55f + 0.45f * (float) Math.sin(d * 0.9f + (legacy ? 0f : phase * 2.0f));
                paint.setColor(ThemePalette.withAlpha(theme.fg, Math.round(58f + 44f * tw)));
                c.drawCircle(x, y, dp(0.95f), paint);
            }
        }

        // Gradient fill under live curve
        buildCurve(path, display, px, gw, midY, gh, true);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(fillShader);
        c.drawPath(path, paint);
        paint.setShader(null);

        // Soft glow halo under live curve (breathes)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        buildCurve(path, display, px, gw, midY, gh, false);
        float glowAlpha = legacy ? 0.17f : (0.145f + 0.045f * (float) Math.sin(phase * 2.4f));
        paint.setStrokeWidth(dp(6.5f));
        paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(glowAlpha * 255)));
        c.drawPath(path, paint);

        // Primary stroke
        paint.setStrokeWidth(dp(2.2f));
        paint.setColor(ThemePalette.withAlpha(theme.accent, 246));
        c.drawPath(path, paint);

        // Flowing light pulses travelling along the curve
        if (!legacy) {
            float u1 = (phase / (float) (Math.PI * 2.0)) % 1f;
            float u2 = (u1 + 0.5f) % 1f;
            drawPulse(c, display, u1, px, gw, midY, gh, 1f);
            drawPulse(c, display, u2, px, gw, midY, gh, 0.62f);
        }

        // Band nodes with breathing halos, motion rings and edit pop
        for (int i = 0; i < 10; i++) {
            float x = px + (i / 9f) * gw;
            float y = midY - (display[i] / 8f) * (gh / 2f);
            float d = Math.abs(target[i] - display[i]);
            float speed = Math.abs(vel[i]);
            if (!legacy) {
                float breath = 0.5f + 0.5f * (float) Math.sin(phase * 1.8f + i * 0.58f);
                float boost = (i == editBand) ? 0.55f : 0f;
                c.save();
                c.translate(x, y);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(nodeShader);
                paint.setAlpha(Math.round(Math.min(1f, 0.34f + 0.38f * breath + boost) * 255));
                float nr = dp(7.5f) * (1f + 0.18f * breath + boost * 0.6f);
                c.drawCircle(0f, 0f, nr, paint);
                paint.setShader(null);
                paint.setAlpha(255);
                c.restore();
            }
            if (!legacy && (d > 0.04f || speed > 0.12f || i == editBand)) {
                float stress = Math.min(1f, Math.max(Math.min(1f, d / 2f), Math.min(0.8f, speed / 5f)));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.25f));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round((i == editBand ? 190 : 150) * stress)));
                float ringR = dp(6.5f + 6.5f * stress) + (i == editBand ? dp(2.2f) : 0f);
                c.drawCircle(x, y, ringR, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(theme.bg);
            c.drawCircle(x, y, dp(4.1f), paint);
            paint.setColor(theme.accent);
            c.drawCircle(x, y, dp(2.55f), paint);
        }

        if ((moved || !legacy) && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    private void drawPulse(Canvas c, float[] vals, float u, float px, float gw, float midY, float gh, float strength) {
        float x = px + u * gw;
        float y = curveYAt(vals, u, px, gw, midY, gh);
        c.save();
        c.translate(x, y);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(pulseShader);
        paint.setAlpha(Math.round(255 * strength));
        float pr = dp(12f) * (0.82f + 0.18f * strength);
        c.drawCircle(0f, 0f, pr, paint);
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setColor(ThemePalette.withAlpha(theme.accent, 255));
        c.drawCircle(0f, 0f, dp(2.5f), paint);
        paint.setColor(ThemePalette.withAlpha(theme.fg, 238));
        c.drawCircle(0f, 0f, dp(1.15f), paint);
        c.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!editable) return false;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return false;
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                float x = ev.getX();
                float y = ev.getY();
                float px = dp(12f);
                float gw = Math.max(10f, w - 2 * px);
                float u = Math.max(0f, Math.min(1f, (x - px) / gw));
                int band = Math.max(0, Math.min(9, Math.round(u * 9f)));
                editBand = band;
                editGain = quantizeGain(y, h);
                applyEdit(band, editGain, false);
                ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
                if (!legacy && SparkOverlay.active != null) {
                    SparkOverlay.rippleFrom(this, x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (editBand < 0) return true;
                float g = quantizeGain(ev.getY(), h);
                if (Math.abs(g - editGain) > 0.01f) {
                    editGain = g;
                    applyEdit(editBand, editGain, false);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (editBand >= 0) {
                    int b = editBand;
                    editBand = -1;
                    if (bandEdit != null) bandEdit.onBandEdit(b, editGain, true);
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(false);
                    invalidate();
                }
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void applyEdit(int band, float gain, boolean done) {
        target[band] = gain;
        if (legacy) {
            display[band] = gain;
            vel[band] = 0f;
        } else {
            // gentle elastic kick when the band changes direction
            vel[band] += (gain - display[band]) * 4.0f;
        }
        if (bandEdit != null) bandEdit.onBandEdit(band, gain, done);
        invalidate();
    }

    private float quantizeGain(float y, int h) {
        float py = dp(10f);
        float gh = Math.max(10f, h - 2 * py);
        float midY = py + gh / 2f;
        float g = -((y - midY) / (gh / 2f)) * 8f;
        g = Math.max(-8f, Math.min(8f, g));
        return Math.round(g * 2f) / 2f;
    }

    /** Exact y of the cubic Bezier curve at normalized x position u in [0,1]. */
    private static float curveYAt(float[] vals, float u, float px, float gw, float midY, float gh) {
        float seg = Math.max(0f, Math.min(1f, u)) * 9f;
        int i = Math.min(8, (int) seg);
        float t = seg - i;
        float y0 = midY - (vals[i] / 8f) * (gh / 2f);
        float y1 = midY - (vals[i + 1] / 8f) * (gh / 2f);
        float mt = 1f - t;
        // cubic: P0=y0, P1=y0, P2=y1, P3=y1 => y = y0*mt^3 + 3y0*mt^2*t + 3y1*mt*t^2 + y1*t^3
        return y0 * (mt * mt * mt + 3f * mt * mt * t) + y1 * (3f * mt * t * t + t * t * t);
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
}
