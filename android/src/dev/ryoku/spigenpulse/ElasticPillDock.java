package dev.ryoku.spigenpulse;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Reusable rubber-band sliding pill selector for Bottom Nav & ANC Mode Dock.
 * Pure Android ValueAnimator + OvershootInterpolator (API 24 -> API 37).
 * Developed by Asmit Upadhyay.
 */
public final class ElasticPillDock extends FrameLayout {
    public interface OnSelect {
        void onSelected(String key, Button button);
    }

    private final View thumb;
    private final LinearLayout row;
    private final List<String> keys = new ArrayList<>();
    private final List<Button> buttons = new ArrayList<>();
    private final int activeFg;
    private final int inactiveFg;
    private final float tension;

    private String selectedKey = "";
    private boolean legacy = false;
    private boolean thumbPlaced = false;
    private ValueAnimator slideAnim;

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
        this.tension = tension;

        int pad = dp(5);
        setPadding(pad, pad, pad, pad);
        setClipChildren(false);
        setClipToPadding(false);

        GradientDrawable track = new GradientDrawable();
        track.setColor(trackBg);
        track.setCornerRadius(dp(999));
        if (trackBorder != Color.TRANSPARENT) {
            track.setStroke(Math.max(1, dp(1)), trackBorder);
        }
        setBackground(track);

        thumb = new View(ctx);
        GradientDrawable td = new GradientDrawable();
        td.setColor(thumbColor);
        td.setCornerRadius(dp(999));
        thumb.setBackground(td);
        thumb.setVisibility(INVISIBLE);
        addView(thumb, new LayoutParams(0, LayoutParams.MATCH_PARENT));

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
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setSingleLine(true);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(4), dp(vPadDp), dp(4), dp(vPadDp));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(inactiveFg);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!legacy) {
                    b.animate().cancel();
                    b.setScaleX(0.93f);
                    b.setScaleY(0.93f);
                    b.animate().scaleX(1f).scaleY(1f).setDuration(230)
                            .setInterpolator(new OvershootInterpolator(2.6f)).start();
                }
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
            if (slideAnim != null) {
                slideAnim.cancel();
                slideAnim = null;
            }
            for (Button b : buttons) {
                b.animate().cancel();
                b.setScaleX(1f);
                b.setScaleY(1f);
            }
            if (!selectedKey.isEmpty() && thumbPlaced) {
                Button b = getButton(selectedKey);
                if (b != null && b.getWidth() > 0 && row.getHeight() > 0) placeThumb(b, false);
            }
        }
    }

    public void setItemsEnabled(boolean enabled) {
        for (Button b : buttons) b.setEnabled(enabled);
        float target = enabled ? 1f : 0.62f;
        if (Math.abs(getAlpha() - target) > 0.01f) {
            if (legacy) setAlpha(target);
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
                    placeThumb(targetBtn, false);
                }
            });
            return;
        }
        placeThumb(targetBtn, animate && changed && thumbPlaced && !legacy);
    }

    private void placeThumb(Button target, boolean animate) {
        if (target.getWidth() <= 0 || row.getHeight() <= 0) return;
        if (legacy) animate = false;
        final float targetX = target.getLeft();
        final float targetW = target.getWidth();
        final int targetH = row.getHeight();

        LayoutParams lp = (LayoutParams) thumb.getLayoutParams();
        if (!animate || !thumbPlaced) {
            if (slideAnim != null) {
                slideAnim.cancel();
                slideAnim = null;
            }
            lp.width = Math.round(targetW);
            lp.height = targetH;
            thumb.setLayoutParams(lp);
            thumb.setTranslationX(targetX);
            thumb.setScaleY(1f);
            thumb.setVisibility(VISIBLE);
            thumbPlaced = true;
            return;
        }

        if (slideAnim != null) slideAnim.cancel();

        final float startX = thumb.getTranslationX();
        final float startW = thumb.getWidth() > 0 ? thumb.getWidth() : targetW;
        lp.height = targetH;
        thumb.setLayoutParams(lp);
        thumb.setVisibility(VISIBLE);

        // Elastic overshoot slide + subtle rubber-band vertical squash mid-flight
        slideAnim = ValueAnimator.ofFloat(0f, 1f);
        slideAnim.setDuration(420);
        slideAnim.setInterpolator(new OvershootInterpolator(tension));
        slideAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator anim) {
                float t = (Float) anim.getAnimatedValue();
                float curX = startX + (targetX - startX) * t;
                float curW = startW + (targetW - startW) * t;
                // Mid-flight stretch/squash effect (peaks around raw fraction 0.5)
                float raw = anim.getAnimatedFraction();
                float stretch = (float) Math.sin(raw * Math.PI);
                float extraW = stretch * dp(8);
                LayoutParams p = (LayoutParams) thumb.getLayoutParams();
                p.width = Math.max(dp(24), Math.round(curW + extraW));
                thumb.setLayoutParams(p);
                thumb.setTranslationX(curX - extraW * 0.5f);
                thumb.setScaleY(1f - 0.08f * stretch);
            }
        });
        slideAnim.start();

        // Subtle tactile pop on the destination label
        target.animate().cancel();
        target.setScaleX(0.92f);
        target.setScaleY(0.92f);
        target.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(new OvershootInterpolator(2.0f)).start();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed && !selectedKey.isEmpty()) {
            Button b = getButton(selectedKey);
            if (b != null && b.getWidth() > 0 && row.getHeight() > 0) {
                if (slideAnim == null || !slideAnim.isRunning()) {
                    placeThumb(b, false);
                }
            }
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
