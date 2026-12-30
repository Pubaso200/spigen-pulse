package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * Hand-drawn spring slider: glowing fill, rubber-band stretch when pushed past
 * either end, velocity squash-and-stretch thumb and a bouncy snap to steps.
 * Fully functional (with zero motion) under Legacy Mode.
 * Developed by Asmit Upadhyay.
 */
public final class ElasticSliderView extends View {
    public interface OnChange {
        void onProgressChanged(ElasticSliderView slider, int progress, boolean fromUser);
        void onStartTrackingTouch(ElasticSliderView slider);
        void onStopTrackingTouch(ElasticSliderView slider);
    }

    private final ThemePalette theme;
    private final int max;
    private final float density;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Springs.Spring display;
    private final Springs.Spring pull;
    private final Springs.Spring stretch;

    private int value = 0;
    private boolean enabled = true;
    private boolean centerMark = false;
    private OnChange onChange;

    private boolean down = false;
    private boolean tracking = false;
    private float downX, downY;
    private float lastX, lastMoveNs;
    private float grabOffset = 0f;
    private float slop;

    private LinearGradient fillGrad;
    private RadialGradient glowGrad;
    private int gradW = -1;
    private int gradH = -1;
    private int gradAccent = -1;

    public ElasticSliderView(Context ctx, ThemePalette theme, int max) {
        super(ctx);
        this.theme = theme;
        this.max = Math.max(1, max);
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.slop = 5f * density;
        setFocusable(true);
        setClickable(false);
        Springs.OnUpdate inv = new Springs.OnUpdate() {
            @Override
            public void onUpdate(Springs.Spring s) {
                invalidate();
            }
        };
        display = new Springs.Spring(Springs.get()).configure(520f, 0.72f).onUpdate(inv);
        display.set(0f);
        pull = new Springs.Spring(Springs.get()).configure(330f, 0.34f).onUpdate(inv);
        pull.set(0f);
        stretch = new Springs.Spring(Springs.get()).configure(260f, 0.50f).onUpdate(inv);
        stretch.set(0f);
    }

    public void setOnChangeListener(OnChange l) {
        onChange = l;
    }

    public void setCenterMark(boolean on) {
        centerMark = on;
        invalidate();
    }

    public int getProgress() {
        return value;
    }

    public int getMax() {
        return max;
    }

    public void setProgress(int p, boolean animate) {
        int clamped = Math.max(0, Math.min(max, p));
        boolean changed = clamped != value;
        value = clamped;
        if (MotionHub.isLegacy() || !animate || dragging()) {
            display.snap(clamped);
            pull.snap(0f);
            stretch.snap(0f);
        } else if (changed || Math.abs(display.target - clamped) > 0.01f) {
            display.configure(520f, 0.70f).to(clamped);
        }
        invalidate();
    }

    @Override
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        super.setEnabled(enabled);
        invalidate();
    }

    /** Used when Legacy Mode turns on: kill every spring and settle instantly. */
    public void snapToRest() {
        down = false;
        tracking = false;
        grabOffset = 0f;
        display.snap(value);
        pull.snap(0f);
        stretch.snap(0f);
        invalidate();
    }

    public void cancelInteraction() {
        down = false;
        tracking = false;
        grabOffset = 0f;
        pull.snap(0f);
        stretch.snap(0f);
        invalidate();
    }

    private boolean dragging() {
        return down || tracking;
    }

    private float thumbR() {
        return Math.min(10f * density, getHeight() * 0.30f);
    }

    private float trackH() {
        return Math.min(6f * density, Math.max(3f * density, getHeight() * 0.17f));
    }

    private float padX() {
        return thumbR() + 2f * density;
    }

    private float xForValue(float v) {
        float x0 = padX();
        float x1 = getWidth() - padX();
        if (x1 <= x0) return getWidth() / 2f;
        return x0 + (x1 - x0) * (v / max);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredH = Math.round(42f * density);
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int hSpec = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED ? desiredH : heightMeasureSpec;
        int h = Math.max(Math.round(28f * density), resolveSize(desiredH, hSpec));
        setMeasuredDimension(resolveSize(Math.round(200f * density), widthMeasureSpec), h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        gradW = -1;
        gradH = -1;
    }

    private void ensureGradients(int w, int h) {
        if (gradW == w && gradH == h && gradAccent == theme.accent && fillGrad != null) return;
        gradW = w;
        gradH = h;
        gradAccent = theme.accent;
        float x0 = padX();
        float x1 = Math.max(x0 + 1f, w - padX());
        float cy = h / 2f;
        fillGrad = new LinearGradient(x0, cy, x1, cy,
                new int[]{
                        ThemePalette.withAlpha(theme.accent, 140),
                        ThemePalette.withAlpha(theme.accent, 235),
                        theme.accent
                }, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        float gr = Math.max(1f, thumbR() * 2.9f);
        glowGrad = new RadialGradient(0f, 0f, gr,
                new int[]{
                        ThemePalette.withAlpha(theme.accent, 165),
                        ThemePalette.withAlpha(theme.accent, 52),
                        ThemePalette.withAlpha(theme.accent, 0)
                }, new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float tr = thumbR();
        float th = trackH();
        float x0 = padX();
        float x1 = w - padX();
        if (x1 - x0 < 2f) return;
        float cy = h / 2f;
        boolean legacy = MotionHub.isLegacy();
        float dim = enabled ? 1f : 0.40f;
        float disp = legacy ? value : display.value;
        float frac = Math.max(0f, Math.min(1f, disp / max));
        float thumbX = x0 + (x1 - x0) * frac;
        float pullPx = legacy ? 0f : pull.value;
        float st = legacy ? 0f : Math.max(0f, Math.min(0.34f, stretch.value));
        float pn = Math.min(1.2f, Math.abs(pullPx) / (14f * density));
        ensureGradients(w, h);

        canvas.save();
        if (pn > 0.001f || Math.abs(pullPx) > 0.01f) {
            canvas.translate(pullPx * 0.55f, 0f);
            canvas.scale(1f + 0.055f * pn, 1f - 0.036f * pn, w / 2f, cy);
        }

        // Track background
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(ThemePalette.withAlpha(theme.track, Math.round(255 * dim)));
        rect.set(x0, cy - th / 2f, x1, cy + th / 2f);
        canvas.drawRoundRect(rect, th / 2f, th / 2f, paint);

        // Center zero mark (EQ)
        if (centerMark) {
            paint.setColor(ThemePalette.withAlpha(theme.fg, Math.round(68 * dim)));
            float mw = Math.max(1f, 1.3f * density);
            canvas.drawRect(w / 2f - mw / 2f, cy - th * 1.05f, w / 2f + mw / 2f, cy + th * 1.05f, paint);
        }

        // Active fill
        if (frac > 0.001f) {
            float fx1 = x0 + (x1 - x0) * frac;
            paint.setShader(fillGrad);
            paint.setAlpha(Math.round(255 * dim));
            rect.set(x0, cy - th / 2f, Math.max(x0 + th, fx1), cy + th / 2f);
            canvas.drawRoundRect(rect, th / 2f, th / 2f, paint);
            paint.setShader(null);
            paint.setAlpha(255);
        }

        // Soft glow halo around thumb (still drawn static in legacy, no motion)
        if (glowGrad != null) {
            float glowA = dim * (legacy ? 0.34f : (enabled ? (0.60f + 0.55f * st + 0.25f * (tracking ? 1f : 0f)) : 0.22f));
            glowA = Math.min(1f, glowA);
            canvas.save();
            canvas.translate(thumbX, cy);
            paint.setShader(glowGrad);
            paint.setAlpha(Math.round(255 * glowA));
            canvas.drawCircle(0f, 0f, tr * 2.9f, paint);
            paint.setShader(null);
            paint.setAlpha(255);
            canvas.restore();
        }

        // Thumb with squash-and-stretch
        canvas.save();
        canvas.translate(thumbX, cy);
        if (st > 0.001f) {
            canvas.scale(1f + st, 1f - st * 0.42f);
        } else if (!legacy && tracking) {
            canvas.scale(1.10f, 0.92f);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(255 * dim)));
        canvas.drawCircle(0f, 0f, tr, paint);
        paint.setColor(ThemePalette.withAlpha(theme.fg, Math.round(40 * dim)));
        canvas.drawCircle(0f, 0f, tr, paint);
        paint.setColor(ThemePalette.withAlpha(theme.accent, Math.round(255 * dim)));
        canvas.drawCircle(0f, 0f, tr * 0.96f, paint);
        paint.setColor(ThemePalette.withAlpha(theme.accentFg, Math.round(235 * dim)));
        canvas.drawCircle(0f, 0f, Math.max(1.5f * density, tr * 0.30f), paint);
        canvas.restore();

        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!enabled) return false;
        int action = ev.getActionMasked();
        int w = getWidth();
        if (w <= 0) return false;
        float x = ev.getX();
        float y = ev.getY();
        boolean legacy = MotionHub.isLegacy();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                down = true;
                tracking = false;
                downX = x;
                downY = y;
                lastX = x;
                lastMoveNs = System.nanoTime();
                float thumbX = xForValue(legacy ? value : display.value);
                float tr = thumbR();
                grabOffset = Math.abs(x - thumbX) <= tr * 1.7f ? (x - thumbX) : 0f;
                pull.stop();
                stretch.stop();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!down) return true;
                float dx = x - downX;
                float dy = y - downY;
                if (!tracking) {
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.05f) {
                        tracking = true;
                        ViewParent p = getParent();
                        if (p != null) p.requestDisallowInterceptTouchEvent(true);
                        if (onChange != null) onChange.onStartTrackingTouch(this);
                        lastX = x;
                        lastMoveNs = System.nanoTime();
                        updateFromTouch(x - grabOffset, w, legacy);
                    } else if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                        down = false;
                    }
                    return true;
                }
                long now = System.nanoTime();
                float dt = Math.max(0.006f, (now - lastMoveNs) / 1_000_000_000f);
                float vpx = (x - lastX) / dt;
                lastX = x;
                lastMoveNs = now;
                if (!legacy) {
                    float vf = Math.min(0.34f, Math.abs(vpx) / (2600f * density));
                    stretch.configure(260f, 0.50f);
                    if (vf > stretch.value) stretch.value = vf;
                    stretch.to(0f);
                }
                updateFromTouch(x - grabOffset, w, legacy);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!down) return true;
                boolean wasTracking = tracking;
                down = false;
                tracking = false;
                ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(false);
                if (wasTracking) {
                    finishDrag(legacy);
                } else {
                    tapAt(x, w, legacy);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                if (down || tracking) {
                    down = false;
                    tracking = false;
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(false);
                    if (legacy) {
                        display.snap(value);
                        pull.snap(0f);
                        stretch.snap(0f);
                    } else {
                        display.configure(390f, 0.42f).to(value);
                        pull.configure(330f, 0.32f).to(0f);
                        stretch.configure(260f, 0.5f).to(0f);
                    }
                    if (onChange != null) onChange.onStopTrackingTouch(this);
                }
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void finishDrag(boolean legacy) {
        if (onChange != null) onChange.onStopTrackingTouch(this);
        if (legacy) {
            display.snap(value);
            pull.snap(0f);
            stretch.snap(0f);
        } else {
            display.configure(390f, 0.42f).to(value);
            pull.configure(330f, 0.32f).to(0f);
            stretch.configure(260f, 0.5f).to(0f);
        }
        invalidate();
    }

    private void tapAt(float x, int w, boolean legacy) {
        float x0 = padX();
        float x1 = w - padX();
        if (x1 <= x0) return;
        float u = Math.max(0f, Math.min(1f, (x - x0) / (x1 - x0)));
        int nv = Math.round(u * max);
        if (onChange != null) onChange.onStartTrackingTouch(this);
        boolean changed = nv != value;
        value = nv;
        if (changed && onChange != null) onChange.onProgressChanged(this, value, true);
        if (onChange != null) onChange.onStopTrackingTouch(this);
        if (legacy) {
            display.snap(value);
            pull.snap(0f);
        } else {
            display.configure(520f, 0.62f).to(value);
            pull.snap(0f);
            SparkOverlay.rippleFrom(this, x, getHeight() / 2f);
        }
        invalidate();
    }

    private void updateFromTouch(float tx, int w, boolean legacy) {
        float x0 = padX();
        float x1 = w - padX();
        if (x1 <= x0) return;
        float rawU = (tx - x0) / (x1 - x0);
        float clamped = Math.max(0f, Math.min(1f, rawU));
        float overPx = (rawU - clamped) * (x1 - x0);
        int nv = Math.round(clamped * max);
        boolean changed = nv != value;
        value = nv;
        if (legacy) {
            display.snap(nv);
            pull.snap(0f);
        } else {
            display.snap(clamped * max);
            pull.snap(Springs.rubber(overPx, 16f * density));
        }
        if (changed && onChange != null) onChange.onProgressChanged(this, value, true);
        invalidate();
    }
}
