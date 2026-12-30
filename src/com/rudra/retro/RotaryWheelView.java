/*
 * From Uiverse.io by byllzz - https://uiverse.io/byllzz/little-wombat-0
 * MIT License, Copyright (c) byllzz (Bilal Malik)
 *
 * Adapted to a native Android Canvas View (tap-to-spin mechanical dial with haptic tick).
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.Locale;

/**
 * Matte obsidian (#111) mechanical rotary wheel radio selector with a ribbed knurl dial,
 * glowing red (#FF3E3E) index pip, glass sheen overlay, and exponential ease-out arc spin.
 * Tap anywhere on the dial to advance to the next option.
 */
final class RotaryWheelView extends View {
    interface Listener {
        void onSelected(int index);
    }

    private static final int CHASSIS_BG = 0xFF111111;
    private static final int CHASSIS_BORDER = 0xFF333333;
    private static final int ACCENT_RED = 0xFFFF3E3E;
    private static final float STEP_DEG = 29f;
    private static final long SPIN_MS = 620L;
    private static final PathInterpolator SPIN_EASE = new PathInterpolator(0.19f, 1f, 0.22f, 1f);

    private final float d;
    private final String[] labels;
    private final String[] subtitles;
    private final boolean motionAllowed;
    private final Listener listener;

    private int selectedIndex;
    private float animatedPos;
    private ValueAnimator animator;
    private boolean notifyOnTap = true;

    private int cachedW = -1, cachedH = -1;
    private Shader glassShader;
    private Shader pipHaloShader;
    private Shader knurlShader;
    private float knurlCx, knurlCy, knurlR;

    private final RectF cardRect = new RectF();
    private final android.graphics.Path clipPath = new android.graphics.Path();
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knurlPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pipHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final int[] knurlColors;
    private final float[] knurlStops;

    RotaryWheelView(Context context, String[] labels, String[] subtitles, int initialIndex, boolean motionAllowed, Listener listener) {
        super(context);
        this.d = context.getResources().getDisplayMetrics().density;
        this.labels = labels == null ? new String[]{"OPT"} : labels;
        this.subtitles = subtitles;
        this.selectedIndex = clampIndex(initialIndex);
        this.animatedPos = this.selectedIndex;
        this.motionAllowed = motionAllowed;
        this.listener = listener;

        // Precompute alternating dark knurl segments (18 ribs around the wheel)
        int ribs = 18;
        knurlColors = new int[ribs * 2 + 1];
        knurlStops = new float[ribs * 2 + 1];
        for (int i = 0; i < ribs * 2; i++) {
            knurlColors[i] = (i % 2 == 0) ? 0xFF1F1F22 : 0xFF28282D;
            knurlStops[i] = i / (float) (ribs * 2);
        }
        knurlColors[ribs * 2] = knurlColors[0];
        knurlStops[ribs * 2] = 1f;

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(CHASSIS_BG);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.5f, 1.8f * d));
        borderPaint.setColor(CHASSIS_BORDER);

        knurlPaint.setStyle(Paint.Style.FILL);
        knurlPaint.setAlpha(155);

        pipHaloPaint.setStyle(Paint.Style.FILL);
        pipPaint.setStyle(Paint.Style.FILL);
        pipPaint.setColor(ACCENT_RED);

        numPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        numPaint.setTextSize(10.5f * d);
        numPaint.setColor(ACCENT_RED);
        numPaint.setTextAlign(Paint.Align.LEFT);
        numPaint.setFontFeatureSettings("tnum");

        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        labelPaint.setTextSize(28f * d);
        labelPaint.setColor(Color.WHITE);
        labelPaint.setLetterSpacing(-0.035f);
        labelPaint.setTextAlign(Paint.Align.LEFT);

        subPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        subPaint.setTextSize(11.5f * d);
        subPaint.setColor(0xB8C7D4E4);
        subPaint.setTextAlign(Paint.Align.LEFT);

        hintPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        hintPaint.setTextSize(9.5f * d);
        hintPaint.setColor(0x999EA5B5);
        hintPaint.setLetterSpacing(0.14f);
        hintPaint.setTextAlign(Paint.Align.RIGHT);

        setClickable(true);
        setFocusable(true);
        updateContentDesc();
        setOnClickListener(v -> spinNext());
    }

    int getSelectedIndex() {
        return selectedIndex;
    }

    void setSelectedIndex(int idx, boolean animate) {
        int next = clampIndex(idx);
        if (next == selectedIndex && !animate) return;
        selectedIndex = next;
        updateContentDesc();
        if (animate && motionAllowed) {
            animateTo(next);
        } else {
            cancelAnimator();
            animatedPos = next;
            invalidate();
        }
    }

    void setNotifyOnTap(boolean notify) {
        this.notifyOnTap = notify;
    }

    void spinNext() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        int next = (selectedIndex + 1) % Math.max(1, labels.length);
        float start = animatedPos;
        float target = (next == 0 && selectedIndex == labels.length - 1) ? labels.length : next;
        selectedIndex = next;
        updateContentDesc();
        if (motionAllowed) {
            animateRange(start, target, next);
        } else {
            cancelAnimator();
            animatedPos = next;
            invalidate();
        }
        if (notifyOnTap && listener != null) listener.onSelected(next);
    }

    private void animateTo(int next) {
        animateRange(animatedPos, next, next);
    }

    private void animateRange(float from, float to, int settleIndex) {
        cancelAnimator();
        ValueAnimator next = ValueAnimator.ofFloat(from, to);
        next.setDuration(SPIN_MS);
        next.setInterpolator(SPIN_EASE);
        next.addUpdateListener(a -> {
            animatedPos = (Float) a.getAnimatedValue();
            invalidate();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (animator == animation) {
                    animator = null;
                    animatedPos = settleIndex;
                    invalidate();
                }
            }
        });
        animator = next;
        next.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.cancel();
        }
    }

    private int clampIndex(int idx) {
        if (labels.length == 0) return 0;
        return Math.max(0, Math.min(labels.length - 1, idx));
    }

    private void updateContentDesc() {
        String cur = labels[clampIndex(selectedIndex)];
        String sub = (subtitles != null && selectedIndex < subtitles.length && subtitles[selectedIndex] != null)
                ? ", " + subtitles[selectedIndex] : "";
        setContentDescription(cur + sub + ". Tap to spin to next option.");
    }

    @Override protected void onDetachedFromWindow() {
        cancelAnimator();
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int desiredH = Math.round(156f * d);
        int h = resolveSize(desiredH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    private void ensureShaders(int w, int h) {
        if (w == cachedW && h == cachedH && glassShader != null) return;
        cachedW = w;
        cachedH = h;
        float r = 20f * d;
        float halfStroke = borderPaint.getStrokeWidth() * 0.5f;
        cardRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);
        clipPath.rewind();
        clipPath.addRoundRect(cardRect, r, r, android.graphics.Path.Direction.CW);
        glassShader = new LinearGradient(0f, 0f, w, h,
                new int[]{0x18FFFFFF, 0x00FFFFFF, 0x38000000},
                new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP);
        glassPaint.setShader(glassShader);

        knurlR = Math.max(w * 0.56f, h * 1.15f);
        knurlCx = w + knurlR * 0.50f;
        knurlCy = h * 0.50f;
        knurlShader = new SweepGradient(knurlCx, knurlCy, knurlColors, knurlStops);
        knurlPaint.setShader(knurlShader);

        float pipX = 20f * d;
        float pipY = h * 0.50f;
        pipHaloShader = new RadialGradient(pipX, pipY, 18f * d,
                new int[]{0x99FF3E3E, 0x30FF3E3E, 0x00FF3E3E},
                new float[]{0.12f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        pipHaloPaint.setShader(pipHaloShader);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureShaders(w, h);

        float r = 20f * d;
        float halfStroke = borderPaint.getStrokeWidth() * 0.5f;
        cardRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);

        // Clip rounded obsidian chassis
        canvas.save();
        canvas.drawRoundRect(cardRect, r, r, bgPaint);
        canvas.clipPath(clipPath);

        // 1. Right-side rotating ribbed knurl wheel
        float dialRot = -animatedPos * STEP_DEG * 0.85f;
        canvas.save();
        canvas.rotate(dialRot, knurlCx, knurlCy);
        canvas.drawCircle(knurlCx, knurlCy, knurlR, knurlPaint);
        canvas.restore();

        // 2. Arc-arranged dial labels swinging smoothly around pivot to the right
        float pivotX = w + 115f * d;
        float pivotY = h * 0.50f;
        float baseLeft = 40f * d;
        int count = labels.length;
        float wrappedPos = ((animatedPos % count) + count) % count;

        for (int i = 0; i < count; i++) {
            float delta = i - wrappedPos;
            // Shortest circular arc so wrap-around (last -> first) stays seamless
            if (delta > count * 0.5f) delta -= count;
            if (delta < -count * 0.5f) delta += count;
            if (Math.abs(delta) > 1.8f) continue;

            float deg = delta * STEP_DEG;
            float dist = Math.min(1f, Math.abs(delta));
            float activeBlend = 1f - dist;
            float alphaFrac = 0.14f + 0.86f * (activeBlend * activeBlend);
            float nudgeX = 8f * d * activeBlend;

            canvas.save();
            canvas.rotate(deg, pivotX, pivotY);

            String numText = String.format(Locale.ROOT, "%02d", i + 1);
            numPaint.setAlpha(Math.round(255f * (0.30f + 0.70f * activeBlend)));
            canvas.drawText(numText, baseLeft + nudgeX, pivotY - 19f * d, numPaint);

            labelPaint.setAlpha(Math.round(255f * alphaFrac));
            labelPaint.setTextSize((25f + 5f * activeBlend) * d);
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float baseLine = pivotY + 2f * d - (fm.ascent + fm.descent) * 0.35f;
            canvas.drawText(labels[i].toUpperCase(Locale.ROOT), baseLeft + nudgeX, baseLine, labelPaint);

            if (subtitles != null && i < subtitles.length && subtitles[i] != null && activeBlend > 0.35f) {
                float subAlpha = (activeBlend - 0.35f) / 0.65f;
                subPaint.setAlpha(Math.round(205f * subAlpha));
                canvas.drawText(subtitles[i], baseLeft + nudgeX, pivotY + 28f * d, subPaint);
            }

            canvas.restore();
        }

        // 3. Diagonal subtle glass sheen overlay
        canvas.drawRect(cardRect, glassPaint);

        // 4. Top-right "TAP TO SPIN" micro cue
        canvas.drawText("TAP TO SPIN", w - 18f * d, 22f * d, hintPaint);

        // 5. Glowing red index pip on left edge
        float pipX = 20f * d;
        float pipY = h * 0.50f;
        canvas.drawCircle(pipX, pipY, 18f * d, pipHaloPaint);
        canvas.drawCircle(pipX, pipY, 3.6f * d, pipPaint);

        canvas.restore();

        // Outer crisp chassis border
        canvas.drawRoundRect(cardRect, r, r, borderPaint);
    }
}
