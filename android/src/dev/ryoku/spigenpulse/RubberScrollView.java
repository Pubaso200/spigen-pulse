package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

/**
 * ScrollView with iOS-style rubber-band overscroll: dragging past the top or
 * bottom stretches the content with resistance and a soft accent edge glow,
 * then springs back with the release velocity.
 * Developed by Asmit Upadhyay.
 */
public final class RubberScrollView extends ScrollView {
    private final float density;
    private final float limitPx;
    private final float glowPx;
    private final Springs.Spring pullSpring;
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private LinearGradient topGrad;
    private LinearGradient botGrad;
    private int accent = 0xFF9AC5FF;
    private int gradW = -1;
    private int gradH = -1;

    private float pullRaw = 0f;
    private float downX = 0f;
    private float downY = 0f;
    private float lastY = 0f;
    private long lastEventTime = -1L;
    private final float slop;
    private boolean dragging = false;
    private boolean pullStarted = false;
    private VelocityTracker tracker;

    public RubberScrollView(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        limitPx = 74f * density;
        glowPx = 34f * density;
        slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        setVerticalScrollBarEnabled(false);
        setFillViewport(true);
        setOverScrollMode(OVER_SCROLL_NEVER);
        pullSpring = new Springs.Spring(Springs.get());
        pullSpring.configure(360f, 0.48f);
        pullSpring.minValue = -limitPx * 1.7f;
        pullSpring.maxValue = limitPx * 1.7f;
        pullSpring.onUpdate(new Springs.OnUpdate() {
            @Override
            public void onUpdate(Springs.Spring s) {
                applyPull();
            }
        });
        pullSpring.set(0f);
    }

    public void setAccent(int color) {
        accent = color;
        gradW = -1;
        gradH = -1;
        invalidate();
    }

    private void rebuildGlow() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (w == gradW && h == gradH && topGrad != null) return;
        gradW = w;
        gradH = h;
        int gh = Math.max(1, Math.round(glowPx));
        topGrad = new LinearGradient(0, 0, 0, gh,
                new int[]{
                        ThemePalette.withAlpha(accent, 150),
                        ThemePalette.withAlpha(accent, 52),
                        ThemePalette.withAlpha(accent, 0)
                }, new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP);
        botGrad = new LinearGradient(0, h - gh, 0, h,
                new int[]{
                        ThemePalette.withAlpha(accent, 0),
                        ThemePalette.withAlpha(accent, 52),
                        ThemePalette.withAlpha(accent, 150)
                }, new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        gradW = -1;
        gradH = -1;
    }

    public void snapToRest() {
        pullRaw = 0f;
        dragging = false;
        pullStarted = false;
        lastEventTime = -1L;
        if (tracker != null) {
            tracker.recycle();
            tracker = null;
        }
        pullSpring.snap(0f);
        applyPull();
        invalidate();
    }

    private void applyPull() {
        View child = getChildCount() > 0 ? getChildAt(0) : null;
        float p = pullSpring.value;
        if (child == null) return;
        if (Math.abs(p) < 0.05f) {
            child.setTranslationY(0f);
            child.setScaleX(1f);
            child.setScaleY(1f);
            if (Math.abs(p) > 0.001f) invalidate();
            return;
        }
        float stretch = Math.min(1.15f, Math.abs(p) / limitPx);
        int cw = child.getWidth();
        int ch = child.getHeight();
        if (cw <= 0 || ch <= 0) return;
        child.setPivotX(cw / 2f);
        child.setPivotY(p > 0f ? 0f : ch);
        child.setTranslationY(p);
        child.setScaleY(1f + 0.040f * stretch);
        child.setScaleX(1f - 0.020f * stretch);
        invalidate();
    }

    private void beginDrag(MotionEvent ev) {
        dragging = true;
        pullStarted = false;
        lastEventTime = ev.getEventTime();
        downX = ev.getX();
        downY = ev.getY();
        lastY = downY;
        if (tracker == null) tracker = VelocityTracker.obtain();
        else tracker.clear();
        tracker.addMovement(ev);
        pullSpring.stop();
        pullRaw = pullSpring.value;
    }

    private void dragMove(MotionEvent ev) {
        if (!dragging) return;
        if (ev.getEventTime() == lastEventTime) return;
        lastEventTime = ev.getEventTime();
        float x = ev.getX();
        float y = ev.getY();
        if (tracker != null) tracker.addMovement(ev);
        if (!pullStarted) {
            float totalDy = y - downY;
            float totalDx = x - downX;
            if (Math.abs(totalDy) < slop || Math.abs(totalDy) <= Math.abs(totalDx)) {
                lastY = y;
                return;
            }
            pullStarted = true;
        }
        float dy = y - lastY;
        lastY = y;
        if (dy == 0f) return;
        boolean atTop = getScrollY() <= 0;
        boolean atBottom = !canScrollVertically(1);
        if (dy > 0f) {
            if (pullRaw < 0f && atBottom) {
                pullRaw = Math.min(0f, pullRaw + dy);
                updatePull();
            } else if (atTop && pullRaw >= 0f) {
                pullRaw += dy;
                updatePull();
            }
        } else {
            if (pullRaw > 0f && atTop) {
                pullRaw = Math.max(0f, pullRaw + dy);
                updatePull();
            } else if (atBottom && pullRaw <= 0f) {
                pullRaw += dy;
                updatePull();
            }
        }
    }

    private void endDrag(MotionEvent ev) {
        if (!dragging) return;
        dragging = false;
        pullStarted = false;
        float vy = 0f;
        if (tracker != null) {
            tracker.addMovement(ev);
            tracker.computeCurrentVelocity(1000);
            vy = tracker.getYVelocity();
            tracker.recycle();
            tracker = null;
        }
        if (Math.abs(pullSpring.value) > 0.5f) {
            float v = Math.max(-2600f * density, Math.min(2600f * density, vy * 0.72f));
            pullSpring.velocity = v;
            pullSpring.configure(360f, 0.46f).to(0f);
        } else {
            pullSpring.snap(0f);
            pullRaw = 0f;
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (MotionHub.isLegacy()) {
            if (dragging) snapToRest();
            return super.onInterceptTouchEvent(ev);
        }
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                beginDrag(ev);
                break;
            case MotionEvent.ACTION_MOVE:
                dragMove(ev);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                endDrag(ev);
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (MotionHub.isLegacy()) {
            if (dragging) snapToRest();
            return super.onTouchEvent(ev);
        }
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (!dragging) beginDrag(ev);
                break;
            case MotionEvent.ACTION_MOVE:
                dragMove(ev);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                endDrag(ev);
                break;
            default:
                break;
        }
        return super.onTouchEvent(ev);
    }

    private void updatePull() {
        float p = Springs.rubber(pullRaw, limitPx);
        pullSpring.configure(360f, 0.46f);
        pullSpring.snap(p);
    }

    @Override
    public void draw(Canvas canvas) {
        super.draw(canvas);
        if (MotionHub.isLegacy()) return;
        float p = pullSpring.value;
        if (Math.abs(p) < 0.5f) return;
        rebuildGlow();
        float stretch = Math.min(1f, Math.abs(p) / limitPx);
        glowPaint.setAlpha(Math.max(0, Math.min(255, Math.round(255f * stretch))));
        int gh = Math.max(1, Math.round(glowPx));
        // The ScrollView's draw canvas carries its scroll offset; undo it so the
        // edge glow stays pinned to the visible viewport instead of scrolling
        // into the content.
        int save = canvas.save();
        canvas.translate(0f, getScrollY());
        if (p > 0f && topGrad != null) {
            glowPaint.setShader(topGrad);
            canvas.drawRect(0, 0, getWidth(), gh, glowPaint);
        } else if (p < 0f && botGrad != null) {
            glowPaint.setShader(botGrad);
            canvas.drawRect(0, getHeight() - gh, getWidth(), getHeight(), glowPaint);
        }
        canvas.restoreToCount(save);
        glowPaint.setShader(null);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (tracker != null) {
            tracker.recycle();
            tracker = null;
        }
        pullSpring.stop();
    }
}
