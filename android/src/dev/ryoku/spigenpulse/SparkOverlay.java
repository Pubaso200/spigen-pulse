package dev.ryoku.spigenpulse;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

import java.util.Random;

/**
 * Full-screen, touch-transparent effects layer: elastic touch ripples,
 * connection confetti and switch sparkles. Hidden (GONE) and completely idle
 * whenever nothing is animating, and never runs under Legacy Mode.
 * Developed by Asmit Upadhyay.
 */
public final class SparkOverlay extends View {
    public static SparkOverlay active;

    private static final int MAX_RINGS = 28;
    private static final int MAX_SPARKS = 180;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rng = new Random();
    private final int[] locA = new int[2];
    private final int[] locB = new int[2];
    private final float density;

    private int accent = 0xFF9AC5FF;
    private int accentLight = 0xFFD6E7FF;
    private int fg = 0xFFFFFFFF;

    // Rings
    private final boolean[] ringOn = new boolean[MAX_RINGS];
    private final float[] ringX = new float[MAX_RINGS];
    private final float[] ringY = new float[MAX_RINGS];
    private final float[] ringStartR = new float[MAX_RINGS];
    private final float[] ringMaxR = new float[MAX_RINGS];
    private final float[] ringT = new float[MAX_RINGS];
    private final float[] ringDelay = new float[MAX_RINGS];
    private final float[] ringDur = new float[MAX_RINGS];
    private final float[] ringW = new float[MAX_RINGS];
    private final int[] ringColor = new int[MAX_RINGS];
    private final float[] ringAlpha = new float[MAX_RINGS];
    private final boolean[] ringFill = new boolean[MAX_RINGS];

    // Sparks
    private final boolean[] spkOn = new boolean[MAX_SPARKS];
    private final float[] spkX = new float[MAX_SPARKS];
    private final float[] spkY = new float[MAX_SPARKS];
    private final float[] spkVx = new float[MAX_SPARKS];
    private final float[] spkVy = new float[MAX_SPARKS];
    private final float[] spkLife = new float[MAX_SPARKS];
    private final float[] spkMaxLife = new float[MAX_SPARKS];
    private final float[] spkSize = new float[MAX_SPARKS];
    private final float[] spkRot = new float[MAX_SPARKS];
    private final float[] spkVr = new float[MAX_SPARKS];
    private final int[] spkColor = new int[MAX_SPARKS];
    private final int[] spkShape = new int[MAX_SPARKS]; // 0 dot, 1 confetti, 2 streak

    private Choreographer.FrameCallback frameCb;
    private boolean scheduled = false;
    private long lastNanos = 0L;

    private SparkOverlay(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
        frameCb = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                scheduled = false;
                if (MotionHub.isLegacy()) {
                    clearAll();
                    return;
                }
                float dt;
                if (lastNanos == 0L) dt = 1f / 60f;
                else dt = (frameTimeNanos - lastNanos) / 1_000_000_000f;
                lastNanos = frameTimeNanos;
                if (dt < 0.0005f) dt = 0.0005f;
                if (dt > 0.032f) dt = 0.032f;
                advance(dt);
                invalidate();
                if (anythingActive()) {
                    scheduled = true;
                    Choreographer.getInstance().postFrameCallback(this);
                } else {
                    lastNanos = 0L;
                    if (getVisibility() != GONE) setVisibility(GONE);
                }
            }
        };
    }

    public static SparkOverlay attach(Activity activity, ThemePalette theme) {
        if (active != null) active.detach();
        SparkOverlay overlay = new SparkOverlay(activity);
        overlay.setTheme(theme);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        activity.addContentView(overlay, lp);
        active = overlay;
        return overlay;
    }

    public void detach() {
        clearAll();
        ViewParent p = getParent();
        if (p instanceof ViewGroup) ((ViewGroup) p).removeView(this);
        if (active == this) active = null;
    }

    public void setTheme(ThemePalette theme) {
        if (theme == null) return;
        accent = theme.accent;
        accentLight = mix(theme.accent, 0xFFFFFFFF, 0.55f);
        fg = theme.fg;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        return false;
    }

    /** Expands soft rubber rings from a touch point inside view v. */
    public static void rippleFrom(View v, float localX, float localY) {
        SparkOverlay o = active;
        if (o == null || v == null || MotionHub.isLegacy()) return;
        int[] a = o.locA;
        int[] b = o.locB;
        v.getLocationOnScreen(a);
        o.getLocationOnScreen(b);
        float cx = a[0] - b[0] + localX;
        float cy = a[1] - b[1] + localY;
        float span = Math.max(v.getWidth(), v.getHeight());
        float maxR = Math.max(44f * o.density, span * 0.72f);
        float startR = 6f * o.density;
        int col = o.accent;
        o.spawnRing(cx, cy, startR, maxR, 0.46f, 2.2f * o.density, col, 0f, 0.55f, false);
        o.spawnRing(cx, cy, startR, maxR * 0.82f, 0.40f, 1.4f * o.density, col, 0.06f, 0.35f, false);
        o.spawnRing(cx, cy, 0f, startR * 1.7f, 0.22f, 0f, col, 0f, 0.30f, true);
        o.ensureRunning();
    }

    /** Small burst from the centre of a view. */
    public void burstFromView(View v, int count, float power) {
        if (v == null || MotionHub.isLegacy()) return;
        int[] a = locA;
        int[] b = locB;
        v.getLocationOnScreen(a);
        getLocationOnScreen(b);
        burst(a[0] - b[0] + v.getWidth() / 2f, a[1] - b[1] + v.getHeight() / 2f, count, power, true);
    }

    /** Larger celebration burst with rings + confetti. */
    public void celebrateFromView(View v, int count) {
        if (v == null || MotionHub.isLegacy()) return;
        int[] a = locA;
        int[] b = locB;
        v.getLocationOnScreen(a);
        getLocationOnScreen(b);
        float cx = a[0] - b[0] + v.getWidth() / 2f;
        float cy = a[1] - b[1] + v.getHeight() / 2f;
        spawnRing(cx, cy, 12f * density, Math.max(v.getWidth(), v.getHeight()) * 0.85f, 0.66f, 2.6f * density, accent, 0f, 0.65f, false);
        spawnRing(cx, cy, 8f * density, Math.max(v.getWidth(), v.getHeight()) * 0.65f, 0.56f, 1.6f * density, accentLight, 0.08f, 0.45f, false);
        burst(cx, cy, count, 1.25f, true);
        ensureRunning();
    }

    public void burst(float cx, float cy, int count, float power, boolean confetti) {
        if (MotionHub.isLegacy()) return;
        int made = 0;
        for (int i = 0; i < MAX_SPARKS && made < count; i++) {
            if (spkOn[i]) continue;
            spkOn[i] = true;
            spkX[i] = cx + (rng.nextFloat() - 0.5f) * 14f * density;
            spkY[i] = cy + (rng.nextFloat() - 0.5f) * 14f * density;
            double ang = rng.nextDouble() * Math.PI * 2.0;
            boolean big = confetti && (i % 3 != 0);
            float spd = (110f + rng.nextFloat() * 230f) * density * power;
            spkVx[i] = (float) Math.cos(ang) * spd;
            spkVy[i] = (float) Math.sin(ang) * spd - 70f * density * power;
            boolean useConfetti = big && rng.nextFloat() < 0.62f;
            spkShape[i] = useConfetti ? 1 : 0;
            spkMaxLife[i] = useConfetti ? (0.62f + rng.nextFloat() * 0.55f) : (0.30f + rng.nextFloat() * 0.35f);
            spkLife[i] = spkMaxLife[i];
            spkSize[i] = (useConfetti ? (2.4f + rng.nextFloat() * 2.4f) : (1.2f + rng.nextFloat() * 1.9f)) * density;
            spkRot[i] = rng.nextFloat() * 360f;
            spkVr[i] = (rng.nextFloat() - 0.5f) * 900f;
            float pick = rng.nextFloat();
            spkColor[i] = pick < 0.45f ? accent : (pick < 0.80f ? accentLight : (pick < 0.92f ? fg : accent));
            made++;
        }
        ensureRunning();
    }

    private void spawnRing(float cx, float cy, float startR, float maxR, float dur, float width,
                           int color, float delay, float alpha, boolean fill) {
        for (int i = 0; i < MAX_RINGS; i++) {
            if (ringOn[i]) continue;
            ringOn[i] = true;
            ringX[i] = cx;
            ringY[i] = cy;
            ringStartR[i] = startR;
            ringMaxR[i] = maxR;
            ringDur[i] = dur;
            ringDelay[i] = delay;
            ringT[i] = 0f;
            ringW[i] = width;
            ringColor[i] = color;
            ringAlpha[i] = alpha;
            ringFill[i] = fill;
            return;
        }
    }

    private void ensureRunning() {
        if (MotionHub.isLegacy()) return;
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        if (!scheduled) {
            scheduled = true;
            lastNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCb);
        }
    }

    public void clearAll() {
        for (int i = 0; i < MAX_RINGS; i++) ringOn[i] = false;
        for (int i = 0; i < MAX_SPARKS; i++) spkOn[i] = false;
        scheduled = false;
        lastNanos = 0L;
        if (getVisibility() != GONE) setVisibility(GONE);
    }

    private boolean anythingActive() {
        for (int i = 0; i < MAX_RINGS; i++) if (ringOn[i]) return true;
        for (int i = 0; i < MAX_SPARKS; i++) if (spkOn[i]) return true;
        return false;
    }

    private void advance(float dt) {
        for (int i = 0; i < MAX_RINGS; i++) {
            if (!ringOn[i]) continue;
            if (ringDelay[i] > 0f) {
                ringDelay[i] -= dt;
                continue;
            }
            ringT[i] += dt / ringDur[i];
            if (ringT[i] >= 1f) ringOn[i] = false;
        }
        float gravC = 720f * density;
        float gravD = 130f * density;
        float dragC = (float) Math.exp(-1.5f * dt);
        float dragD = (float) Math.exp(-3.0f * dt);
        for (int i = 0; i < MAX_SPARKS; i++) {
            if (!spkOn[i]) continue;
            spkLife[i] -= dt;
            if (spkLife[i] <= 0f) {
                spkOn[i] = false;
                continue;
            }
            if (spkShape[i] == 1) {
                spkVx[i] *= dragC;
                spkVy[i] = spkVy[i] * dragC + gravC * dt;
            } else {
                spkVx[i] *= dragD;
                spkVy[i] = spkVy[i] * dragD + gravD * dt;
            }
            spkX[i] += spkVx[i] * dt;
            spkY[i] += spkVy[i] * dt;
            spkRot[i] += spkVr[i] * dt;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        // rings
        for (int i = 0; i < MAX_RINGS; i++) {
            if (!ringOn[i] || ringDelay[i] > 0f) continue;
            float t = ringT[i];
            float e = 1f - (float) Math.pow(1f - t, 3);
            float r = ringStartR[i] + (ringMaxR[i] - ringStartR[i]) * e;
            float a = ringAlpha[i] * (float) Math.pow(1f - t, 1.35f);
            paint.setColor(ringColor[i]);
            paint.setAlpha(Math.max(0, Math.min(255, Math.round(a * 255f))));
            if (ringFill[i]) {
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(ringX[i], ringY[i], r, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(ringW[i] * (1f - 0.55f * t));
                c.drawCircle(ringX[i], ringY[i], r, paint);
            }
        }
        // sparks
        for (int i = 0; i < MAX_SPARKS; i++) {
            if (!spkOn[i]) continue;
            float lifeFrac = spkLife[i] / spkMaxLife[i];
            float a = Math.min(1f, lifeFrac * 2.4f);
            paint.setColor(spkColor[i]);
            paint.setAlpha(Math.max(0, Math.min(255, Math.round(a * 255f))));
            paint.setStyle(Paint.Style.FILL);
            if (spkShape[i] == 1) {
                float w = spkSize[i];
                float h = w * 1.9f;
                c.save();
                c.translate(spkX[i], spkY[i]);
                c.rotate(spkRot[i]);
                c.scale(1f, 0.45f + 0.55f * Math.abs((float) Math.cos(Math.toRadians(spkRot[i] * 1.7f))));
                c.drawRoundRect(-w / 2f, -h / 2f, w / 2f, h / 2f, w * 0.35f, w * 0.35f, paint);
                c.restore();
            } else {
                float r = spkSize[i] * (0.55f + 0.45f * lifeFrac);
                c.drawCircle(spkX[i], spkY[i], r, paint);
                paint.setAlpha(Math.max(0, Math.min(255, Math.round(a * 0.35f * 255f))));
                c.drawCircle(spkX[i], spkY[i], r * 2.1f, paint);
            }
        }
        paint.setAlpha(255);
    }

    private static int mix(int a, int b, float t) {
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.rgb(
                Math.round(ar + (br - ar) * t),
                Math.round(ag + (bg - ag) * t),
                Math.round(ab + (bb - ab) * t));
    }
}
