package dev.ryoku.spigenpulse;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * Rubber-band touch feedback for any view: springy press squash, drag-and-pull
 * stretch with resistance, and a bouncy release. All motion runs through the
 * shared {@link Springs} engine and is a no-op under Legacy Mode.
 * Developed by Asmit Upadhyay.
 */
public final class RubberTouch {
    private static final int TAG_STATE = 0x7f0e0001;

    static final class State {
        final View view;
        final Springs.Spring press;
        final Springs.Spring sx;
        final Springs.Spring sy;
        final Springs.Spring tx;
        final Springs.Spring ty;
        boolean touching;
        float downX, downY;
        float lastX, lastY;
        float slop;
        float limit;
        float stretchLimit;
        float softness = 1f;
        boolean ripple = true;
        boolean interact = true;
        float lastEventNanos;

        State(View v) {
            view = v;
            float d = v.getResources().getDisplayMetrics().density;
            slop = 6f * d;
            limit = 22f * d;
            stretchLimit = 110f * d;
            Springs.OnUpdate apply = new Springs.OnUpdate() {
                @Override
                public void onUpdate(Springs.Spring s) {
                    applyState(State.this);
                }
            };
            Springs eng = Springs.get();
            press = new Springs.Spring(eng).configure(900f, 0.74f).onUpdate(apply);
            sx = new Springs.Spring(eng).configure(650f, 0.34f).onUpdate(apply);
            sy = new Springs.Spring(eng).configure(650f, 0.34f).onUpdate(apply);
            tx = new Springs.Spring(eng).configure(520f, 0.42f).onUpdate(apply);
            ty = new Springs.Spring(eng).configure(520f, 0.42f).onUpdate(apply);
            press.set(0f);
            sx.set(1f);
            sy.set(1f);
            tx.set(0f);
            ty.set(0f);
        }
    }

    private RubberTouch() {
    }

    private static State ensure(final View v, boolean attachTouch, boolean ripple) {
        Object tag = v.getTag(TAG_STATE);
        State st;
        if (tag instanceof State) {
            st = (State) tag;
            if (ripple) st.ripple = true;
        } else {
            st = new State(v);
            st.ripple = ripple;
            v.setTag(TAG_STATE, st);
        }
        if (attachTouch && st.interact) {
            v.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View view, MotionEvent ev) {
                    State s = (State) view.getTag(TAG_STATE);
                    if (s == null) return false;
                    return handleTouch(s, ev);
                }
            });
        }
        return st;
    }

    /** Standard elastic button behaviour: press squish, drag rubber, bouncy release. */
    public static void install(View v) {
        install(v, 1f, true);
    }

    /** Softer behaviour for cards and surfaces. */
    public static void installSoft(View v) {
        install(v, 0.5f, true);
    }

    public static void install(View v, float softness, boolean ripple) {
        if (v == null) return;
        State st = ensure(v, true, ripple);
        st.softness = softness;
    }

    /** Springy jelly wobble for switches / toggles. */
    public static void stretch(View v, float sx, float sy) {
        if (v == null || MotionHub.isLegacy()) return;
        State st = ensure(v, false, false);
        st.sx.configure(560f, 0.30f);
        st.sy.configure(560f, 0.30f);
        st.sx.value = sx;
        st.sy.value = sy;
        st.sx.to(1f);
        st.sy.to(1f);
        applyState(st);
    }

    /** Programmatic bounce (used when a selection lands or a button is tapped). */
    public static void bounce(View v) {
        if (v == null || MotionHub.isLegacy()) return;
        State st = ensure(v, false, false);
        st.press.configure(430f, 0.32f);
        st.press.value = 0.92f;
        st.press.velocity = 0f;
        st.press.to(0f);
        applyState(st);
    }

    /** Quick elastic pop that scales bigger than a tap bounce. */
    public static void pop(View v) {
        if (v == null || MotionHub.isLegacy()) return;
        State st = ensure(v, false, false);
        st.sx.configure(520f, 0.28f);
        st.sy.configure(520f, 0.28f);
        st.sx.value = 1.16f;
        st.sy.value = 1.16f;
        st.sx.to(1f);
        st.sy.to(1f);
        applyState(st);
    }

    /** Side-to-side rubber shake (error / reset feedback). */
    public static void shake(View v) {
        if (v == null || MotionHub.isLegacy()) return;
        State st = ensure(v, false, false);
        st.tx.configure(380f, 0.20f);
        st.tx.value = 0f;
        st.tx.velocity = 620f;
        st.tx.to(0f);
        applyState(st);
    }

    public static void cancel(View v) {
        if (v == null) return;
        Object tag = v.getTag(TAG_STATE);
        if (!(tag instanceof State)) return;
        State st = (State) tag;
        st.touching = false;
        st.press.snap(0f);
        st.sx.snap(1f);
        st.sy.snap(1f);
        st.tx.snap(0f);
        st.ty.snap(0f);
    }

    private static boolean handleTouch(State st, MotionEvent ev) {
        if (MotionHub.isLegacy()) {
            if (st.touching) {
                st.touching = false;
                st.press.snap(0f);
                st.sx.snap(1f);
                st.sy.snap(1f);
                st.tx.snap(0f);
                st.ty.snap(0f);
            }
            return false;
        }
        int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                st.touching = true;
                st.downX = ev.getRawX();
                st.downY = ev.getRawY();
                st.lastX = st.downX;
                st.lastY = st.downY;
                st.lastEventNanos = System.nanoTime();
                st.press.configure(980f, 0.72f);
                st.press.to(1f);
                st.sx.configure(650f, 0.80f).to(1f);
                st.sy.configure(650f, 0.80f).to(1f);
                st.tx.configure(760f, 0.88f).to(0f);
                st.ty.configure(760f, 0.88f).to(0f);
                if (st.ripple && SparkOverlay.active != null) {
                    SparkOverlay.rippleFrom(st.view, ev.getX(), ev.getY());
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!st.touching) break;
                float dx = ev.getRawX() - st.downX;
                float dy = ev.getRawY() - st.downY;
                float adx = Math.abs(dx);
                float ady = Math.abs(dy);
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist < st.slop) break;
                float rtx = Springs.rubber(dx, st.limit);
                float rty = Springs.rubber(dy, st.limit);
                st.tx.configure(820f, 0.92f).to(rtx);
                st.ty.configure(820f, 0.92f).to(rty);
                float s = 0.13f * (dist / (dist + st.stretchLimit));
                if (adx >= ady) {
                    st.sx.configure(620f, 0.86f).to(1f + s);
                    st.sy.configure(620f, 0.86f).to(1f - s * 0.55f);
                } else {
                    st.sy.configure(620f, 0.86f).to(1f + s);
                    st.sx.configure(620f, 0.86f).to(1f - s * 0.55f);
                }
                st.lastX = ev.getRawX();
                st.lastY = ev.getRawY();
                st.lastEventNanos = System.nanoTime();
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!st.touching) break;
                st.touching = false;
                st.press.configure(430f, 0.34f).to(0f);
                st.sx.configure(480f, 0.32f).to(1f);
                st.sy.configure(480f, 0.32f).to(1f);
                st.tx.configure(400f, 0.40f).to(0f);
                st.ty.configure(400f, 0.40f).to(0f);
                break;
            }
            default:
                break;
        }
        return false;
    }

    static void applyState(State st) {
        float p = st.press.value * st.softness;
        float base = 1f - 0.058f * p;
        st.view.setScaleX(base * st.sx.value);
        st.view.setScaleY(base * st.sy.value);
        st.view.setTranslationX(st.tx.value);
        st.view.setTranslationY(st.ty.value);
    }
}
