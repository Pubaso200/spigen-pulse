package dev.ryoku.spigenpulse;

import android.view.Choreographer;

import java.util.ArrayList;

/**
 * Tiny damped-spring physics engine driven by one Choreographer callback.
 * Every elastic / rubber-band animation in the app rides on this single loop,
 * so 120 Hz displays get frame-perfect motion and idle frames cost nothing.
 * Developed by Asmit Upadhyay.
 */
public final class Springs {
    public interface OnUpdate {
        void onUpdate(Spring s);
    }

    public static final class Spring {
        public float value;
        public float velocity;
        public float target;
        public float stiffness = 420f;
        public float damping = 0.7f;
        public float minValue = -Float.MAX_VALUE;
        public float maxValue = Float.MAX_VALUE;
        private OnUpdate update;
        private final Springs engine;
        boolean active = false;

        Spring(Springs engine) {
            this.engine = engine;
        }

        public Spring configure(float stiffness, float damping) {
            this.stiffness = stiffness;
            this.damping = damping;
            return this;
        }

        public Spring onUpdate(OnUpdate u) {
            this.update = u;
            return this;
        }

        public Spring set(float v) {
            value = v;
            target = v;
            velocity = 0f;
            active = false;
            engine.release(this);
            if (update != null) update.onUpdate(this);
            return this;
        }

        /** Jumps to a value with no motion (used for legacy mode and layout snaps). */
        public Spring snap(float v) {
            value = v;
            target = v;
            velocity = 0f;
            active = false;
            engine.release(this);
            if (update != null) update.onUpdate(this);
            return this;
        }

        /** Starts (or retargets) the spring toward t. */
        public Spring to(float t) {
            target = t;
            engine.start(this);
            return this;
        }

        public Spring impulse(float v) {
            velocity += v;
            engine.start(this);
            return this;
        }

        public void stop() {
            active = false;
            engine.release(this);
        }

        void notifyUpdate() {
            if (update != null) update.onUpdate(this);
        }
    }

    private static final Springs INSTANCE = new Springs();

    public static Springs get() {
        return INSTANCE;
    }

    /** Rubber-band resistance: 0 -> 0, grows fast then asymptotes to limit. */
    public static float rubber(float distance, float limit) {
        if (limit <= 0f) return 0f;
        float sign = distance < 0f ? -1f : 1f;
        float d = Math.abs(distance);
        return sign * limit * (1f - 1f / (d / limit + 1f));
    }

    private final ArrayList<Spring> active = new ArrayList<Spring>();
    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            scheduled = false;
            step(frameTimeNanos);
        }
    };
    private boolean scheduled = false;
    private long lastNanos = 0L;
    private final ArrayList<Spring> scratch = new ArrayList<Spring>();

    private Springs() {
    }

    void start(Spring s) {
        if (s.active && active.contains(s)) {
            return;
        }
        s.active = true;
        active.add(s);
        if (!scheduled) {
            scheduled = true;
            lastNanos = 0L;
            Choreographer.getInstance().postFrameCallback(frameCb);
        }
    }

    void release(Spring s) {
        if (active.isEmpty()) return;
        active.remove(s);
    }

    /** Snaps every running spring to its target and stops the loop (Legacy Mode). */
    public void finishAll() {
        if (active.isEmpty()) return;
        scratch.clear();
        scratch.addAll(active);
        active.clear();
        for (int i = 0; i < scratch.size(); i++) {
            Spring s = scratch.get(i);
            if (!s.active) continue;
            s.value = s.target;
            s.velocity = 0f;
            s.active = false;
            s.notifyUpdate();
        }
        scratch.clear();
        scheduled = false;
        lastNanos = 0L;
    }

    private void step(long frameTimeNanos) {
        if (active.isEmpty()) {
            lastNanos = 0L;
            return;
        }
        float dt;
        if (lastNanos == 0L) dt = 1f / 60f;
        else dt = (frameTimeNanos - lastNanos) / 1_000_000_000f;
        lastNanos = frameTimeNanos;
        if (dt < 0.0005f) dt = 0.0005f;
        if (dt > 0.032f) dt = 0.032f;

        int steps = Math.max(1, Math.min(12, (int) Math.ceil(dt * 360f)));
        float h = dt / steps;

        // Iterate backwards so callbacks may safely stop/retarget springs.
        for (int i = active.size() - 1; i >= 0; i--) {
            if (i >= active.size()) continue;
            Spring s = active.get(i);
            if (!s.active) continue;
            float k = s.stiffness;
            float c = 2f * s.damping * (float) Math.sqrt(k);
            float v = s.velocity;
            float x = s.value;
            float t = s.target;
            for (int n = 0; n < steps; n++) {
                float acc = -k * (x - t) - c * v;
                v += acc * h;
                x += v * h;
                if (x < s.minValue) {
                    x = s.minValue;
                    if (v < 0f) v = -v * 0.25f;
                } else if (x > s.maxValue) {
                    x = s.maxValue;
                    if (v > 0f) v = -v * 0.25f;
                }
            }
            s.value = x;
            s.velocity = v;

            boolean settled = Math.abs(x - t) < 0.0016f && Math.abs(v) < 0.012f;
            if (settled) {
                s.value = t;
                s.velocity = 0f;
                s.active = false;
                active.remove(i);
                s.notifyUpdate();
            } else {
                s.notifyUpdate();
            }
        }
        if (!active.isEmpty() && !scheduled) {
            scheduled = true;
            Choreographer.getInstance().postFrameCallback(frameCb);
        } else if (active.isEmpty()) {
            lastNanos = 0L;
        }
    }
}

/** Global motion switch: Legacy Mode freezes the entire spring engine. */
final class MotionHub {
    private static boolean legacy = false;

    private MotionHub() {
    }

    static void setLegacy(boolean on) {
        legacy = on;
        if (on) Springs.get().finishAll();
    }

    static boolean isLegacy() {
        return legacy;
    }
}
