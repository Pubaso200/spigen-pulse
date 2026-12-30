package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * GPU-accelerated VSync-driven SA-HP P10 hero stage with reactive ANC halo rings,
 * connection handshake bursts, radar search sweep, orbital motes and ambient arcs.
 * Developed by Asmit Upadhyay.
 */
public final class HeroStageView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF imgRect = new RectF();
    private Bitmap hero;

    private ThemePalette theme;
    private boolean connected = false;
    private boolean wasConnected = false;
    private String ancKey = "off";
    private boolean legacy = false;
    private boolean heroFloat = true;
    private boolean showParticles = true;

    private float phase = 0f;
    private float ancBlend = 0f;
    private float transBlend = 0f;
    private float connBlend = 0f;
    private float ripple = 1f;
    private float connBurst = 1f;
    private long lastNanos = 0L;

    public HeroStageView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.theme = theme;
        try {
            hero = BitmapFactory.decodeResource(ctx.getResources(), R.drawable.hero);
        } catch (Throwable ignored) {
            hero = null;
        }
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        invalidate();
    }

    public void setOptions(boolean legacy, boolean heroFloat, boolean showParticles) {
        this.legacy = legacy;
        this.heroFloat = heroFloat;
        this.showParticles = showParticles;
        if (legacy) {
            ripple = 1f;
            connBurst = 1f;
            ancBlend = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
            transBlend = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
            connBlend = connected ? 1f : 0f;
        }
        lastNanos = 0L;
        invalidate();
    }

    public void setState(boolean connected, String ancKey) {
        boolean changed = !ancKey.equals(this.ancKey);
        boolean justConnected = connected && !this.wasConnected;
        this.connected = connected;
        this.wasConnected = connected;
        this.ancKey = ancKey;
        if (changed && !legacy) ripple = 0f;
        if (justConnected && !legacy) connBurst = 0f;
        if (legacy) {
            ancBlend = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
            transBlend = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
            connBlend = connected ? 1f : 0f;
            ripple = 1f;
            connBurst = 1f;
        }
        lastNanos = 0L;
        invalidate();
    }

    private static float lerp(float cur, float tgt, float dt, float rate) {
        return cur + (tgt - cur) * (1f - (float) Math.exp(-rate * dt));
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

        float tAnc = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
        float tTr = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
        float tConn = connected ? 1f : 0f;
        boolean keepAnimating = false;

        if (!legacy) {
            float prevA = ancBlend, prevT = transBlend, prevC = connBlend;
            ancBlend = Math.abs(tAnc - ancBlend) < 0.003f ? tAnc : lerp(ancBlend, tAnc, dt, 6.5f);
            transBlend = Math.abs(tTr - transBlend) < 0.003f ? tTr : lerp(transBlend, tTr, dt, 6.5f);
            connBlend = Math.abs(tConn - connBlend) < 0.003f ? tConn : lerp(connBlend, tConn, dt, 5.5f);
            if (ripple < 1f) ripple = Math.min(1f, ripple + dt * 1.45f);
            if (connBurst < 1f) connBurst = Math.min(1f, connBurst + dt * 1.15f);
            boolean blendMoving = prevA != ancBlend || prevT != transBlend || prevC != connBlend;
            boolean active = ancBlend > 0.01f || transBlend > 0.01f
                    || (heroFloat && connected)
                    || ripple < 1f || connBurst < 1f
                    || !connected
                    || (connected && showParticles)
                    || blendMoving;
            if (active) {
                float speed = 0.95f + 0.85f * ancBlend + 0.45f * transBlend;
                phase = (phase + dt * speed) % (float) (200.0 * Math.PI);
                keepAnimating = true;
            }
        }

        float cx = w / 2f;
        float cy = h / 2f;
        float maxR = Math.min(w, h) / 2f - dp(4);
        int ar = Color.red(theme.accent);
        int ag = Color.green(theme.accent);
        int ab = Color.blue(theme.accent);

        // Ambient radial glow (flares briefly on fresh connection)
        float baseGlow = (theme.isLight ? 0.09f : 0.16f) * (0.45f + 0.55f * connBlend);
        float burstFlare = (!legacy && connBurst < 1f) ? 0.12f * (1f - connBurst) : 0f;
        float glowA = Math.min(0.55f, baseGlow + 0.14f * ancBlend + 0.09f * transBlend + burstFlare);
        paint.setStyle(Paint.Style.FILL);
        paint.setPathEffect(null);
        paint.setShader(new RadialGradient(
                cx, cy, maxR,
                new int[]{
                        Color.argb(Math.round(glowA * 255), ar, ag, ab),
                        Color.argb(Math.round(glowA * 80), ar, ag, ab),
                        Color.argb(0, ar, ag, ab)
                },
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        ));
        c.drawCircle(cx, cy, maxR, paint);
        paint.setShader(null);

        // Resting hairline ring
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(ThemePalette.withAlpha(theme.fg, Math.round((0.10f + 0.06f * connBlend) * 255)));
        c.drawCircle(cx, cy, maxR - dp(6), paint);

        // Disconnected radar search sweep
        if (!legacy && connBlend < 0.85f) {
            float scanA = (1f - connBlend) * 0.30f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float start = (float) Math.toDegrees(phase * 1.15f) - 90f;
            paint.setStrokeWidth(dp(2.0f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(scanA * 255)));
            arcRect.set(cx - maxR + dp(8), cy - maxR + dp(8), cx + maxR - dp(8), cy + maxR - dp(8));
            c.drawArc(arcRect, start, 76f, false, paint);
            paint.setStrokeWidth(dp(1.1f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(scanA * 0.55f * 255)));
            c.drawArc(arcRect, start - 110f, 42f, false, paint);
            double head = Math.toRadians(start + 76f);
            float hx = cx + (float) Math.cos(head) * (maxR - dp(8));
            float hy = cy + (float) Math.sin(head) * (maxR - dp(8));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(scanA * 2.1f * 255)));
            c.drawCircle(hx, hy, dp(3f), paint);
        }

        // Slow counter-rotating ambient highlight arc when connected
        if (!legacy && connBlend > 0.05f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float start = (float) Math.toDegrees(-phase * 0.55f);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(0.34f * connBlend * 255)));
            arcRect.set(cx - maxR + dp(6), cy - maxR + dp(6), cx + maxR - dp(6), cy + maxR - dp(6));
            c.drawArc(arcRect, start, 96f, false, paint);
        }

        // Mode-switch double-wave ripple burst
        if (!legacy && ripple < 1f) {
            float e = 1f - (float) Math.pow(1f - ripple, 3);
            float rr = maxR * (0.42f + 0.58f * e);
            float ra = (float) Math.pow(1f - ripple, 1.6) * 0.65f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(dp(2.2f * (1f - 0.6f * ripple)));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(ra * 255)));
            c.drawCircle(cx, cy, rr, paint);
            if (ripple > 0.14f) {
                float r2 = Math.min(1f, (ripple - 0.14f) / 0.86f);
                float e2 = 1f - (float) Math.pow(1f - r2, 3);
                float rr2 = maxR * (0.36f + 0.54f * e2);
                float ra2 = (float) Math.pow(1f - r2, 1.8f) * 0.42f;
                paint.setStrokeWidth(dp(1.4f * (1f - 0.5f * r2)));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(ra2 * 255)));
                c.drawCircle(cx, cy, rr2, paint);
            }
        }

        // Connection handshake burst (double expanding echo)
        if (!legacy && connBurst < 1f) {
            paint.setStyle(Paint.Style.STROKE);
            float t = connBurst;
            float e = 1f - (float) Math.pow(1f - t, 3);
            paint.setStrokeWidth(dp(2.8f * (1f - 0.55f * t)));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round((float) Math.pow(1f - t, 1.7) * 0.78f * 255)));
            c.drawCircle(cx, cy, maxR * (0.52f + 0.48f * e), paint);
            if (t > 0.16f) {
                float t2 = (t - 0.16f) / 0.84f;
                float e2 = 1f - (float) Math.pow(1f - t2, 3);
                paint.setStrokeWidth(dp(1.6f * (1f - 0.5f * t2)));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round((float) Math.pow(1f - t2, 1.8) * 0.48f * 255)));
                c.drawCircle(cx, cy, maxR * (0.46f + 0.48f * e2), paint);
            }
        }

        // Subtle breathing aura when connected with ANC Off
        if (!legacy && connBlend > 0.05f && ancBlend < 0.2f && transBlend < 0.2f) {
            float breath = ((float) Math.sin(phase * 0.9f) + 1f) * 0.5f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * (0.06f + 0.12f * breath) * 255)));
            c.drawCircle(cx, cy, maxR - dp(3f) + breath * dp(2.4f), paint);
        }

        // Orbital motes circling the stage while connected
        if (!legacy && connected && showParticles && connBlend > 0.1f) {
            paint.setStyle(Paint.Style.FILL);
            for (int p = 0; p < 5; p++) {
                float dir = (p % 2 == 0) ? 1f : -1f;
                double ang = phase * (0.34f + 0.10f * p) * dir + p * 1.2566f;
                float pr = maxR - dp(5f + (p % 3) * 6.5f);
                float ping = (float) (0.5f + 0.5f * Math.sin(phase * 0.9f + p * 1.7f));
                float mx = cx + (float) Math.cos(ang) * pr;
                float my = cy + (float) Math.sin(ang) * pr;
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * (0.18f + 0.30f * ping) * 255)));
                c.drawCircle(mx, my, dp(1.1f + 0.7f * ping), paint);
            }
        }

        // ANC harmonic shield rings
        if (ancBlend > 0.01f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            for (int i = 0; i < 3; i++) {
                float wave = (float) Math.sin(phase * 1.35f - i * 1.15f);
                float r = maxR - dp(2 + i * 9f) + (legacy ? 0f : wave * dp(2.4f));
                float a = ancBlend * (0.34f - i * 0.08f) * (0.80f + 0.20f * wave);
                paint.setStrokeWidth(dp(i == 0 ? 1.4f : 0.9f));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(Math.max(0f, a) * 255)));
                c.drawCircle(cx, cy, Math.max(dp(4), r), paint);
            }

            paint.setStrokeCap(Paint.Cap.ROUND);
            float deg1 = (float) Math.toDegrees(phase * 0.95f);
            paint.setStrokeWidth(dp(2.3f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(0.86f * ancBlend * 255)));
            arcRect.set(cx - maxR, cy - maxR, cx + maxR, cy + maxR);
            c.drawArc(arcRect, deg1, 105f, false, paint);

            float r2 = maxR - dp(5f);
            float deg2 = (float) Math.toDegrees(-phase * 0.62f) + 180f;
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(0.50f * ancBlend * 255)));
            arcRect.set(cx - r2, cy - r2, cx + r2, cy + r2);
            c.drawArc(arcRect, deg2, 62f, false, paint);

            if (!legacy && showParticles) {
                paint.setStyle(Paint.Style.FILL);
                double headRad = Math.toRadians(deg1 + 105f);
                float hx = cx + (float) Math.cos(headRad) * maxR;
                float hy = cy + (float) Math.sin(headRad) * maxR;
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(0.95f * ancBlend * 255)));
                c.drawCircle(hx, hy, dp(3f), paint);
                for (int p = 0; p < 4; p++) {
                    double pa = phase * (0.45f + 0.14f * p) + p * Math.PI * 0.5;
                    float pr = maxR - dp(12 + (p % 2) * 8);
                    paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(0.32f * ancBlend * 255)));
                    c.drawCircle(cx + (float) Math.cos(pa) * pr, cy + (float) Math.sin(pa) * pr, dp(1.7f), paint);
                }
            }
        }

        // Transparency ambient pass-through waves
        if (transBlend > 0.01f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(7.5f)}, legacy ? 0f : -phase * dp(12)));
            for (int i = 0; i < 3; i++) {
                float r = maxR - dp(18 - i * 8.5f);
                paint.setStrokeWidth(dp(1.25f));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(transBlend * (0.42f - i * 0.11f) * 255)));
                c.drawCircle(cx, cy, r, paint);
            }
            paint.setPathEffect(null);
        }

        // Real SA-HP P10 product photo
        if (hero != null) {
            float sz = Math.min(w, h) * 0.80f;
            float bob = (!legacy && heroFloat && connected) ? (float) Math.sin(phase * 0.72f) * dp(2.4f) : 0f;
            imgRect.set(cx - sz / 2f, cy - sz / 2f + bob, cx + sz / 2f, cy + sz / 2f + bob);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round((0.46f + 0.52f * connBlend) * 255));
            c.drawBitmap(hero, null, imgRect, paint);
            paint.setAlpha(255);
        }

        if (keepAnimating && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
