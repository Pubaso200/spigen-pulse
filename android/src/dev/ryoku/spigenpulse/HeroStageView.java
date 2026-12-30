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
 * GPU-accelerated VSync-driven SA-HP P10 hero stage with reactive ANC halo rings.
 * Developed by Asmit Upadhyay.
 */
public final class HeroStageView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF imgRect = new RectF();
    private Bitmap hero;

    private ThemePalette theme;
    private boolean connected = false;
    private String ancKey = "off";
    private boolean legacy = false;
    private boolean heroFloat = true;
    private boolean showParticles = true;

    private float phase = 0f;
    private float ancBlend = 0f;
    private float transBlend = 0f;
    private float connBlend = 0f;
    private float ripple = 1f;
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
            ancBlend = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
            transBlend = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
            connBlend = connected ? 1f : 0f;
        }
        invalidate();
    }

    public void setState(boolean connected, String ancKey) {
        boolean changed = !ancKey.equals(this.ancKey);
        this.connected = connected;
        this.ancKey = ancKey;
        if (changed && !legacy) ripple = 0f;
        if (legacy) {
            ancBlend = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
            transBlend = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
            connBlend = connected ? 1f : 0f;
            ripple = 1f;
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
            boolean active = ancBlend > 0.01f || transBlend > 0.01f || (heroFloat && connected) || ripple < 1f
                    || prevA != ancBlend || prevT != transBlend || prevC != connBlend;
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

        // Ambient radial glow
        float baseGlow = (theme.isLight ? 0.09f : 0.16f) * (0.45f + 0.55f * connBlend);
        float glowA = Math.min(0.45f, baseGlow + 0.14f * ancBlend + 0.09f * transBlend);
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

        // Mode-switch double-wave ripple burst
        if (!legacy && ripple < 1f) {
            float e = 1f - (float) Math.pow(1f - ripple, 3);
            float rr = maxR * (0.42f + 0.58f * e);
            float ra = (float) Math.pow(1f - ripple, 1.6) * 0.65f;
            paint.setStrokeWidth(dp(2.2f * (1f - 0.6f * ripple)));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(ra * 255)));
            c.drawCircle(cx, cy, rr, paint);
            if (ripple > 0.14f) {
                float r2 = Math.min(1f, (ripple - 0.14f) / 0.86f);
                float e2 = 1f - (float) Math.pow(1f - r2, 3);
                float rr2 = maxR * (0.36f + 0.54f * e2);
                float ra2 = (float) Math.pow(1f - r2, 1.8) * 0.42f;
                paint.setStrokeWidth(dp(1.4f * (1f - 0.5f * r2)));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(ra2 * 255)));
                c.drawCircle(cx, cy, rr2, paint);
            }
        }

        // Subtle breathing aura when connected with ANC Off
        if (!legacy && connBlend > 0.05f && ancBlend < 0.2f && transBlend < 0.2f) {
            float breath = ((float) Math.sin(phase * 0.9f) + 1f) * 0.5f;
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * (0.06f + 0.12f * breath) * 255)));
            c.drawCircle(cx, cy, maxR - dp(3f) + breath * dp(2.4f), paint);
        }

        // ANC harmonic shield rings
        if (ancBlend > 0.01f) {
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

        if (keepAnimating && getWindowVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
