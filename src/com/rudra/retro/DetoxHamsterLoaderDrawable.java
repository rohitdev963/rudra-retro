/*
 * From Uiverse.io by Nawsome - https://uiverse.io/Nawsome/wet-mayfly-23
 * MIT License, Copyright (c) Nawsome
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.animation.LinearInterpolator;

/**
 * Playful running-hamster-in-wheel vector loader adapted from Nawsome/wet-mayfly-23.
 * Supports self-animated ValueAnimator mode (dialogs/spinners) and externally driven phase mode.
 */
final class DetoxHamsterLoaderDrawable extends Drawable {
    private static final float DESIGN = 120f;
    private static final long CYCLE_MS = 1000L;
    private static final long FRAME_GATE_MS = 29L;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private boolean selfAnimate = true;
    private boolean animationAllowed = true;
    private boolean userStopped;
    private ValueAnimator animator;
    private long startMs;
    private long lastInvalidateMs;
    private float phase;
    private int alpha = 255;

    DetoxHamsterLoaderDrawable() {
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    void setSelfAnimate(boolean enabled) {
        this.selfAnimate = enabled;
        if (!enabled) cancelAnimator();
    }

    void setAnimationAllowed(boolean allowed) {
        if (this.animationAllowed == allowed) return;
        this.animationAllowed = allowed;
        if (!allowed) cancelAnimator();
        else if (selfAnimate && !userStopped && isVisible() && getCallback() != null) ensureAnimator();
        invalidateSelf();
    }

    void setPhase(float value) {
        float wrapped = value % 1f;
        if (wrapped < 0f) wrapped += 1f;
        this.phase = wrapped;
    }

    void start() {
        userStopped = false;
        if (selfAnimate && animationAllowed && isVisible() && getCallback() != null) {
            ensureAnimator();
        }
    }

    void stop() {
        userStopped = true;
        cancelAnimator();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void ensureAnimator() {
        if (!selfAnimate || !animationAllowed || userStopped || animator != null || getCallback() == null
                || Looper.myLooper() != Looper.getMainLooper()) {
            return;
        }
        startMs = SystemClock.uptimeMillis();
        lastInvalidateMs = 0L;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(CYCLE_MS);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (!selfAnimate || !animationAllowed || userStopped || !isVisible() || getCallback() == null) {
                cancelAnimator();
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (lastInvalidateMs != 0L && now - lastInvalidateMs < FRAME_GATE_MS) return;
            lastInvalidateMs = now;
            phase = ((now - startMs) % CYCLE_MS) / (float) CYCLE_MS;
            invalidateSelf();
        });
        animator.start();
    }

    private int modulate(int argb) {
        if (alpha >= 255) return argb;
        int a = ((argb >>> 24) * alpha + 127) / 255;
        return (argb & 0x00FFFFFF) | (a << 24);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        if (selfAnimate && animationAllowed && !userStopped && animator == null && isVisible() && getCallback() != null) {
            ensureAnimator();
        }

        float size = Math.min(b.width(), b.height());
        float scale = size / DESIGN;
        int outer = canvas.save();
        canvas.translate(b.exactCenterX() - size * 0.5f, b.exactCenterY() - size * 0.5f);
        canvas.scale(scale, scale);

        final float p = phase;
        // 4 rapid limb strides per wheel rotation matching CSS keyframes (12.5%, 37.5%, 62.5%, 87.5%)
        final float stride = (float) Math.sin(p * Math.PI * 8.0);
        final float bob = (float) (0.5 - 0.5 * Math.cos(p * Math.PI * 2.0));
        final float bodyBob = (float) (0.5 - 0.5 * Math.cos(p * Math.PI * 8.0));

        // Rotating wheel spoke (behind hamster)
        int spokeSave = canvas.save();
        canvas.rotate(-360f * p, 60f, 60f);
        strokePaint.setColor(modulate(0xFF9E9E9E));
        strokePaint.setStrokeWidth(5.4f);
        canvas.drawLine(60f, 6f, 60f, 114f, strokePaint);
        canvas.drawLine(6f, 60f, 114f, 60f, strokePaint);
        fillPaint.setColor(modulate(0xFFB5B5B5));
        canvas.drawCircle(60f, 60f, 5.5f, fillPaint);
        canvas.restoreToCount(spokeSave);

        // Hamster assembly running near bottom-left of wheel
        int hamsterSave = canvas.save();
        canvas.translate(52f, 77f);
        canvas.rotate(4f * (1f - bob));

        // Back-right (far) & Front-right (far) limbs
        drawLimb(canvas, 14f, 3f, -20f + 40f * stride, 12f, 20f, 0xFFF3C696, 0xFFF4B1B1);
        drawLimb(canvas, -11f, 6f, 10f - 40f * stride, 9f, 15f, 0xFFF3C696, 0xFFF4B1B1);

        // Body with gentle pitch bounce
        int bodySave = canvas.save();
        canvas.rotate(-2f * bodyBob, -12f, 2f);

        // Tail
        int tailSave = canvas.save();
        canvas.translate(22f, -1f);
        canvas.rotate(10f + 20f * bodyBob);
        fillPaint.setColor(modulate(0xFFF6C2C2));
        oval.set(-2f, -3f, 9f, 3f);
        canvas.drawRoundRect(oval, 3f, 3f, fillPaint);
        canvas.restoreToCount(tailSave);

        // Torso (cream base + warm orange back highlight)
        fillPaint.setColor(modulate(0xFFFCE6CF));
        oval.set(-20f, -14f, 25f, 15f);
        canvas.drawOval(oval, fillPaint);
        fillPaint.setColor(modulate(0xFFF38B24));
        oval.set(-18f, -14f, 22f, 4f);
        canvas.drawOval(oval, fillPaint);
        fillPaint.setColor(modulate(0xFFF7BC7E));
        oval.set(-16f, -10f, 20f, 6f);
        canvas.drawOval(oval, fillPaint);

        // Head
        int headSave = canvas.save();
        canvas.translate(-17f, -4f);
        canvas.rotate(8f * bodyBob);
        fillPaint.setColor(modulate(0xFFF38B24));
        oval.set(-21f, -12f, 6f, 13f);
        canvas.drawOval(oval, fillPaint);
        // Cheek highlight
        fillPaint.setColor(modulate(0xFFFCE6CF));
        oval.set(-19f, -1f, 4f, 12f);
        canvas.drawOval(oval, fillPaint);
        // Ear
        int earSave = canvas.save();
        canvas.translate(-1f, -11f);
        canvas.rotate(12f * bodyBob);
        fillPaint.setColor(modulate(0xFFF6C2C2));
        canvas.drawCircle(0f, 0f, 4.0f, fillPaint);
        fillPaint.setColor(modulate(0xFFF38B24));
        canvas.drawCircle(1.3f, 0.3f, 2.2f, fillPaint);
        canvas.restoreToCount(earSave);
        // Nose
        fillPaint.setColor(modulate(0xFFF09696));
        canvas.drawCircle(-19.5f, 2.5f, 2.1f, fillPaint);
        // Eye with brief blink at 90%-100% of cycle
        float eyeScaleY = p > 0.90f ? Math.abs((p - 0.95f) / 0.05f) : 1f;
        fillPaint.setColor(modulate(0xFF141414));
        oval.set(-12.5f, -5.0f - 2.6f * eyeScaleY, -7.3f, -5.0f + 2.6f * eyeScaleY);
        canvas.drawOval(oval, fillPaint);
        canvas.restoreToCount(headSave);

        canvas.restoreToCount(bodySave);

        // Back-left (near) & Front-left (near) limbs
        drawLimb(canvas, 13f, 4f, -20f - 40f * stride, 13f, 21f, 0xFFFCE6CF, 0xFFF6C2C2);
        drawLimb(canvas, -11f, 7f, 10f + 40f * stride, 10f, 16f, 0xFFFCE6CF, 0xFFF6C2C2);

        canvas.restoreToCount(hamsterSave);

        // Outer metal wheel rim (in front)
        strokePaint.setColor(modulate(0xFF9E9E9E));
        strokePaint.setStrokeWidth(4.8f);
        canvas.drawCircle(60f, 60f, 55f, strokePaint);
        strokePaint.setColor(modulate(0x66FFFFFF));
        strokePaint.setStrokeWidth(1.2f);
        canvas.drawCircle(60f, 60f, 53.2f, strokePaint);

        canvas.restoreToCount(outer);
    }

    private void drawLimb(Canvas canvas, float pivotX, float pivotY, float angleDeg,
                          float width, float height, int furColor, int pawColor) {
        int s = canvas.save();
        canvas.translate(pivotX, pivotY);
        canvas.rotate(angleDeg);
        fillPaint.setColor(modulate(furColor));
        oval.set(-width * 0.5f, -2f, width * 0.5f, height - 3f);
        canvas.drawRoundRect(oval, width * 0.45f, width * 0.45f, fillPaint);
        fillPaint.setColor(modulate(pawColor));
        oval.set(-width * 0.46f, height - 6f, width * 0.46f, height);
        canvas.drawRoundRect(oval, 3f, 3f, fillPaint);
        canvas.restoreToCount(s);
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible && selfAnimate) {
            if (restart) userStopped = false;
            if (animationAllowed && !userStopped) ensureAnimator();
        } else {
            cancelAnimator();
        }
        return changed;
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        strokePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
