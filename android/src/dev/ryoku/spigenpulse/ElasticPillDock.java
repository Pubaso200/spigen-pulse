package dev.ryoku.spigenpulse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Rubber-band pill dock (bottom nav, ANC switcher, codec picker).
 * The selection thumb is drawn directly on the canvas as a spring-driven blob
 * that stretches with its own velocity like jelly, with zero layout churn.
 * Developed by Asmit Upadhyay.
 */
public final class ElasticPillDock extends FrameLayout {
    public interface OnSelect {
        void onSelected(String key, Button button);
    }

    private final LinearLayout row;
    private final List<String> keys = new ArrayList<String>();
    private final List<Button> buttons = new ArrayList<Button>();
    private final int activeFg;
    private final int inactiveFg;
    private final int thumbColor;
    private final float density;
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF thumbRect = new RectF();
    private final Springs.Spring cxSpring;
    private final Springs.Spring wSpring;

    private String selectedKey = "";
    private boolean legacy = false;
    private boolean thumbReady = false;
    private LinearGradient thumbGrad;
    private RadialGradient glowGrad;
    private int gradH = -1;

    public ElasticPillDock(
            Context ctx,
            int trackBg,
            int trackBorder,
            int thumbColor,
            int activeFg,
            int inactiveFg,
            float tension,
            float textSp,
            int vPadDp
    ) {
        super(ctx);
        this.activeFg = activeFg;
        this.inactiveFg = inactiveFg;
        this.thumbColor = thumbColor;
        this.density = ctx.getResources().getDisplayMetrics().density;

        int pad = dp(5);
        setPadding(pad, pad, pad, pad);
        setClipChildren(false);
        setClipToPadding(false);
        setWillNotDraw(false);

        GradientDrawable track = new GradientDrawable();
        track.setColor(trackBg);
        track.setCornerRadius(dp(999));
        if (trackBorder != Color.TRANSPARENT) {
            track.setStroke(Math.max(1, dp(1)), trackBorder);
        }
        setBackground(track);

        Springs.OnUpdate inv = new Springs.OnUpdate() {
            @Override
            public void onUpdate(Springs.Spring s) {
                invalidate();
            }
        };
        float stiff = 420f + Math.max(0.5f, Math.min(2.2f, tension)) * 70f;
        cxSpring = new Springs.Spring(Springs.get()).configure(stiff, 0.60f).onUpdate(inv);
        wSpring = new Springs.Spring(Springs.get()).configure(stiff * 0.88f, 0.52f).onUpdate(inv);
        cxSpring.set(0f);
        wSpring.set(0f);

        row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    public Button addItem(final String key, String label, float weight, float textSp, int vPadDp, final OnSelect listener) {
        Button b = new Button(getContext());
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(textSp);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setSingleLine(true);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(4), dp(vPadDp), dp(4), dp(vPadDp));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(inactiveFg);
        RubberTouch.install(b);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onSelected(key, b);
            }
        });
        keys.add(key);
        buttons.add(b);
        row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return b;
    }

    public void setLegacy(boolean legacy) {
        this.legacy = legacy;
        if (legacy) {
            Button b = selectedKey.isEmpty() ? null : getButton(selectedKey);
            if (b != null && b.getWidth() > 0 && row.getHeight() > 0) snapTo(b);
        } else if (selectedKey.isEmpty()) {
            invalidate();
        }
    }

    public void setItemsEnabled(boolean enabled) {
        for (Button b : buttons) b.setEnabled(enabled);
        float target = enabled ? 1f : 0.62f;
        if (Math.abs(getAlpha() - target) > 0.01f) {
            if (legacy || MotionHub.isLegacy()) setAlpha(target);
            else {
                animate().cancel();
                animate().alpha(target).setDuration(190).start();
            }
        }
    }

    public Button getButton(String key) {
        int i = keys.indexOf(key);
        return i >= 0 ? buttons.get(i) : null;
    }

    public void select(final String key, final boolean animate) {
        final int idx = keys.indexOf(key);
        if (idx < 0) return;
        final boolean changed = !key.equals(selectedKey);
        selectedKey = key;

        for (int i = 0; i < buttons.size(); i++) {
            buttons.get(i).setTextColor(i == idx ? activeFg : inactiveFg);
        }

        final Button targetBtn = buttons.get(idx);
        if (row.getWidth() == 0 || targetBtn.getWidth() == 0) {
            post(new Runnable() {
                @Override
                public void run() {
                    if (key.equals(selectedKey)) {
                        Button b = getButton(key);
                        if (b != null && b.getWidth() > 0 && row.getHeight() > 0) snapTo(b);
                    }
                }
            });
            return;
        }
        boolean smooth = animate && changed && thumbReady && !legacy && !MotionHub.isLegacy();
        moveTo(targetBtn, smooth);
        if (smooth) {
            RubberTouch.pop(targetBtn);
        }
    }

    private void moveTo(Button target, boolean smooth) {
        float left = row.getLeft() + target.getLeft();
        float targetW = target.getWidth();
        float targetCx = left + targetW / 2f;
        if (!smooth) {
            snapTo(target);
            return;
        }
        cxSpring.to(targetCx);
        wSpring.to(targetW);
    }

    private void snapTo(Button target) {
        float left = row.getLeft() + target.getLeft();
        float targetW = target.getWidth();
        cxSpring.snap(left + targetW / 2f);
        wSpring.snap(targetW);
        thumbReady = true;
        invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed && !selectedKey.isEmpty()) {
            Button b = getButton(selectedKey);
            if (b != null && b.getWidth() > 0 && row.getHeight() > 0) {
                if (!cxSpring.active && !wSpring.active) snapTo(b);
            }
        }
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private void ensureGradients(int h) {
        if (gradH == h && thumbGrad != null) return;
        gradH = h;
        int light = mix(thumbColor, Color.WHITE, 0.20f);
        int dark = mix(thumbColor, Color.BLACK, 0.14f);
        thumbGrad = new LinearGradient(0, 0, 0, Math.max(1, h),
                new int[]{light, thumbColor, dark},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        float gr = Math.max(1f, h * 1.15f);
        glowGrad = new RadialGradient(0, 0, gr,
                new int[]{
                        ThemePalette.withAlpha(thumbColor, 120),
                        ThemePalette.withAlpha(thumbColor, 34),
                        ThemePalette.withAlpha(thumbColor, 0)
                }, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (thumbReady && row.getHeight() > 0 && wSpring.value > 0.5f) {
            float h = row.getHeight();
            float cx = cxSpring.value;
            float cy = row.getTop() + h / 2f;
            float w = Math.max(4f, wSpring.value);
            boolean legacyNow = legacy || MotionHub.isLegacy();
            float stretch = 0f;
            if (!legacyNow) {
                float vNorm = (Math.abs(cxSpring.velocity) + Math.abs(wSpring.velocity) * 0.6f) / density;
                stretch = Math.min(0.20f, vNorm * 0.00016f);
            }
            float drawW = w * (1f + stretch);
            float drawH = h * (1f - 0.14f * stretch);
            ensureGradients(Math.max(1, Math.round(h)));

            // Soft halo while the blob is in motion
            if (!legacyNow && stretch > 0.005f && glowGrad != null) {
                canvas.save();
                canvas.translate(cx, cy);
                glowPaint.setShader(glowGrad);
                glowPaint.setAlpha(Math.min(255, Math.round(stretch * 4.4f * 255f)));
                canvas.drawCircle(0f, 0f, Math.max(1f, h * 1.15f), glowPaint);
                glowPaint.setShader(null);
                glowPaint.setAlpha(255);
                canvas.restore();
            }

            float r = drawH / 2f;
            thumbRect.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f);
            thumbPaint.setShader(thumbGrad);
            canvas.drawRoundRect(thumbRect, r, r, thumbPaint);
            thumbPaint.setShader(null);
        }
        super.dispatchDraw(canvas);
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
