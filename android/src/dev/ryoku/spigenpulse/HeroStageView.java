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
import android.view.MotionEvent;
import android.view.View;

/**
 * GPU-accelerated hero stage: spring-loaded headphone photo that pops on
 * connect, squash-and-stretches on state changes, tilts under your finger,
 * plus radar search sweep, handshake echoes, orbiting comet, motes and halo.
 * Developed by Asmit Upadhyay.
 */
public final class HeroStageView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF imgRect = new RectF();
    private final float density;
    private final Springs.Spring connScale;
    private final Springs.Spring tiltX;
    private final Springs.Spring tiltY;
    private final Springs.Spring squash;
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

    private RadialGradient bgGlowShader;
    private int glowAccent = -1;
    private float glowRadius = -1f;

    private int activePointer = -1;
    private String heroKey = "spigen_p10";
    private float popScale = 1f;
    private final android.content.Context appCtx;

    public void setHeroKey(String key) {
        if (key == null || key.isEmpty()) key = "spigen_p10";
        String imgKey = "wh_1000xm3".equals(key) ? "wh_1000xm4" : key;
        if (imgKey.equals(heroKey) && hero != null) return;
        heroKey = imgKey;
        try {
            int resId = appCtx.getResources().getIdentifier("hero_" + imgKey, "drawable", appCtx.getPackageName());
            if (resId == 0) resId = R.drawable.hero;
            hero = BitmapFactory.decodeResource(appCtx.getResources(), resId);
        } catch (Throwable ignored) {
            try { hero = BitmapFactory.decodeResource(appCtx.getResources(), R.drawable.hero); } catch (Throwable ignored2) {}
        }
        if (!legacy && !MotionHub.isLegacy()) popScale = 0.88f;
        invalidate();
    }

    public HeroStageView(Context ctx, ThemePalette theme) {
        super(ctx);
        this.appCtx = ctx.getApplicationContext();
        this.theme = theme;
        this.density = ctx.getResources().getDisplayMetrics().density;
        try {
            hero = BitmapFactory.decodeResource(ctx.getResources(), R.drawable.hero);
        } catch (Throwable ignored) {
            hero = null;
        }
        Springs.OnUpdate inv = new Springs.OnUpdate() {
            @Override
            public void onUpdate(Springs.Spring s) {
                invalidate();
            }
        };
        connScale = new Springs.Spring(Springs.get()).configure(230f, 0.36f).onUpdate(inv);
        tiltX = new Springs.Spring(Springs.get()).configure(250f, 0.48f).onUpdate(inv);
        tiltY = new Springs.Spring(Springs.get()).configure(250f, 0.48f).onUpdate(inv);
        squash = new Springs.Spring(Springs.get()).configure(245f, 0.30f).onUpdate(inv);
        connScale.set(0.94f);
        tiltX.set(0f);
        tiltY.set(0f);
        squash.set(0f);
    }

    public void setTheme(ThemePalette theme) {
        this.theme = theme;
        glowAccent = -1;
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
            connScale.snap(connected ? 1f : 0.94f);
            tiltX.snap(0f);
            tiltY.snap(0f);
            squash.snap(0f);
        }
        lastNanos = 0L;
        invalidate();
    }

    /** Extra squash-and-stretch pulse when something changes elsewhere. */
    public void nudge() {
        if (legacy || MotionHub.isLegacy()) return;
        squash.configure(245f, 0.30f);
        squash.velocity += 9.5f;
        squash.to(0f);
    }

    public void setState(boolean connected, String ancKey) {
        boolean changed = !ancKey.equals(this.ancKey);
        boolean justConnected = connected && !this.wasConnected;
        boolean justDisconnected = !connected && this.wasConnected;
        this.connected = connected;
        this.wasConnected = connected;
        this.ancKey = ancKey;
        if (!legacy) {
            if (changed) {
                ripple = 0f;
                squash.configure(245f, 0.30f);
                squash.velocity += 7.5f;
                squash.to(0f);
            }
            if (justConnected) {
                connBurst = 0f;
                connScale.snap(0.80f);
                connScale.configure(230f, 0.36f).to(1f);
                squash.configure(245f, 0.28f);
                squash.velocity += 6.5f;
                squash.to(0f);
            } else if (justDisconnected) {
                connScale.configure(280f, 0.62f).to(0.92f);
            }
        }
        if (legacy) {
            ancBlend = (connected && !"off".equals(ancKey) && !"transparency".equals(ancKey)) ? 1f : 0f;
            transBlend = (connected && "transparency".equals(ancKey)) ? 1f : 0f;
            connBlend = connected ? 1f : 0f;
            ripple = 1f;
            connBurst = 1f;
            connScale.snap(connected ? 1f : 0.94f);
            tiltX.snap(0f);
            tiltY.snap(0f);
            squash.snap(0f);
        }
        lastNanos = 0L;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (legacy || MotionHub.isLegacy()) return false;
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                activePointer = ev.getPointerId(0);
                if (SparkOverlay.active != null) {
                    SparkOverlay.rippleFrom(this, ev.getX(), ev.getY());
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (activePointer < 0) break;
                int idx = ev.findPointerIndex(activePointer);
                if (idx < 0) break;
                int w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) break;
                float rawX = (ev.getX(idx) - w / 2f) / (w * 0.34f);
                float rawY = (ev.getY(idx) - h / 2f) / (h * 0.34f);
                tiltX.configure(260f, 0.52f).to(Springs.rubber(rawX, 1.25f));
                tiltY.configure(260f, 0.52f).to(Springs.rubber(rawY, 1.25f));
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activePointer = -1;
                tiltX.configure(230f, 0.30f).to(0f);
                tiltY.configure(230f, 0.30f).to(0f);
                break;
            default:
                break;
        }
        return true;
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

        // Ambient radial glow (flares briefly on fresh connection) — cached shader
        float baseGlow = (theme.isLight ? 0.09f : 0.16f) * (0.45f + 0.55f * connBlend);
        float burstFlare = (!legacy && connBurst < 1f) ? 0.14f * (1f - connBurst) : 0f;
        float glowA = Math.min(0.60f, baseGlow + 0.14f * ancBlend + 0.09f * transBlend + burstFlare);
        if (bgGlowShader == null || glowAccent != theme.accent || Math.abs(glowRadius - maxR) > 0.01f) {
            glowAccent = theme.accent;
            glowRadius = maxR;
            bgGlowShader = new RadialGradient(0f, 0f, Math.max(1f, maxR),
                    new int[]{Color.argb(255, ar, ag, ab), Color.argb(78, ar, ag, ab), Color.argb(0, ar, ag, ab)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        c.save();
        c.translate(cx, cy);
        paint.setStyle(Paint.Style.FILL);
        paint.setPathEffect(null);
        paint.setShader(bgGlowShader);
        paint.setAlpha(Math.round(glowA * 255f));
        c.drawCircle(0f, 0f, maxR, paint);
        paint.setShader(null);
        paint.setAlpha(255);
        c.restore();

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
            // Three waiting dots drifting opposite the sweep
            for (int i = 0; i < 3; i++) {
                double da = Math.toRadians(start - 50f - i * 14f - (phase * 14f));
                float dx = cx + (float) Math.cos(da) * (maxR - dp(9));
                float dy = cy + (float) Math.sin(da) * (maxR - dp(9));
                float pulse = 0.5f + 0.5f * (float) Math.sin(phase * 1.6f - i * 1.1f);
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round((0.10f + 0.22f * pulse) * scanA * 3.2f * 255)));
                c.drawCircle(dx, dy, dp(1.3f + 0.7f * pulse), paint);
            }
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
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round((float) Math.pow(1f - t2, 1.8f) * 0.48f * 255)));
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

        // Orbiting comet + motes while connected
        if (!legacy && connected && showParticles && connBlend > 0.1f) {
            // Comet streak on outer ring
            float cometDeg = (float) Math.toDegrees(phase * 0.42f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int t = 0; t < 4; t++) {
                float tail = dp(26f - t * 5.2f);
                paint.setStrokeWidth(dp(2.1f - t * 0.35f));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * (0.30f - t * 0.06f) * 255)));
                arcRect.set(cx - maxR + dp(5), cy - maxR + dp(5), cx + maxR - dp(5), cy + maxR - dp(5));
                c.drawArc(arcRect, cometDeg - 16f - t * 4.5f, 12f, false, paint);
            }
            double ca = Math.toRadians(cometDeg);
            float cr = maxR - dp(5);
            float comX = cx + (float) Math.cos(ca) * cr;
            float comY = cy + (float) Math.sin(ca) * cr;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * 0.18f * 255)));
            c.drawCircle(comX, comY, dp(6.5f), paint);
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * 0.55f * 255)));
            c.drawCircle(comX, comY, dp(3.2f), paint);
            paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(connBlend * 0.95f * 255)));
            c.drawCircle(comX, comY, dp(1.7f), paint);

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

        // Transparency ambient pass-through waves (manual grab-dashes, no allocation)
        if (transBlend > 0.01f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setPathEffect(null);
            float rotDeg = legacy ? 0f : (float) Math.toDegrees(phase * 0.35f);
            for (int i = 0; i < 3; i++) {
                float r = maxR - dp(18 - i * 8.5f);
                arcRect.set(cx - r, cy - r, cx + r, cy + r);
                paint.setStrokeWidth(dp(1.35f));
                paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(transBlend * (0.46f - i * 0.12f) * 255)));
                int dashes = 18;
                for (int d = 0; d < dashes; d++) {
                    float a0 = rotDeg + (d * 360f / dashes) + i * 7f;
                    c.drawArc(arcRect, a0, 6.5f, false, paint);
                }
            }
        }

        // Crisp 2D studio product photo matched to the connected headphone model
        if (hero != null) {
            if (!legacy && Math.abs(1f - popScale) > 0.002f) {
                popScale = lerp(popScale, 1f, 0.016f, 10f);
            } else if (legacy) {
                popScale = 1f;
            }
            float maxSz = Math.min(w, h) * 0.80f;
            float iw = hero.getWidth(), ih = hero.getHeight();
            float ratio = ih > 0 ? iw / ih : 1f;
            float dw = ratio >= 1f ? maxSz : maxSz * ratio;
            float dh = ratio >= 1f ? maxSz / ratio : maxSz;
            float bob = (!legacy && heroFloat) ? (float) Math.sin(phase * 0.72f) * dp(2.4f) : 0f;
            float cs = legacy ? 1f : (connScale.value * popScale);
            float sq = legacy ? 0f : squash.value;
            float tx = legacy ? 0f : tiltX.value;
            float ty = legacy ? 0f : tiltY.value;

            c.save();
            c.translate(cx + tx * dp(4f), cy + ty * dp(4f) + bob);
            c.scale(cs * (1f + 0.05f * sq), cs * (1f - 0.05f * sq));
            imgRect.set(-dw / 2f, -dh / 2f, dw / 2f, dh / 2f);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round((0.52f + 0.48f * connBlend) * 255));
            c.drawBitmap(hero, null, imgRect, paint);
            paint.setAlpha(255);
            c.restore();
        }

        if (keepAnimating && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    private float dp(float v) {
        return v * density;
    }
}
