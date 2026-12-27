/*
 * From Uiverse.io by bhaveshxrawat - https://uiverse.io/bhaveshxrawat/dangerous-quail-58
 * MIT License, Copyright (c) bhaveshxrawat (Bhavesh Rawat)
 * Upgraded to one-shot diagonal glossy sheen sweep inspired by andrewhawkes
 * https://codepen.io/andrewhawkes/pen/RwwOJrO
 */
package com.rudra.retro;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Dual-accent neon card border on deep #07182E surface with a one-shot
 * 220ms diagonal glossy sheen sweep when enabled/visible/focused, then rests
 * cleanly on a crisp static dual-accent border rim (0% idle CPU/GPU).
 */
final class NeonBeamCardDrawable extends Drawable {
    private static final long SWEEP_DURATION_MS = 220L;
    private static final int OUTER_BG = 0xFF07182E;
    private static final int DEFAULT_BEAM_START = 0xFF00B7FF;
    private static final int DEFAULT_BEAM_END = 0xFFFF30FF;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private final float outerRadiusPx;
    private final float borderInsetPx;
    private final Paint outerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF outerRect = new RectF();
    private final RectF strokeRect = new RectF();
    private final Matrix sheenMatrix = new Matrix();
    private LinearGradient cachedRimShader;
    private LinearGradient cachedSheenShader;

    private boolean animationAllowed;
    private boolean playing = true;
    private boolean focused;
    private boolean sweepDone;
    private boolean sweeping;
    private ValueAnimator animator;
    private float sweepProgress = 1f;
    private float sheenSpanPx = 120f;

    private int cachedW = -1;
    private int cachedH = -1;
    private int cachedLeft = Integer.MIN_VALUE;
    private int cachedTop = Integer.MIN_VALUE;
    private float clampedInset;
    private int beamColorStart = DEFAULT_BEAM_START;
    private int beamColorEnd = DEFAULT_BEAM_END;
    private boolean beamColorsDirty = true;
    private int alpha = 255;

    NeonBeamCardDrawable(float outerRadiusPx, float borderInsetPx, boolean animationAllowed) {
        this.outerRadiusPx = Math.max(0f, outerRadiusPx);
        this.borderInsetPx = Math.max(1.5f, borderInsetPx);
        this.animationAllowed = animationAllowed;
        this.sweepDone = !animationAllowed;
        outerPaint.setStyle(Paint.Style.FILL);
        outerPaint.setColor(OUTER_BG);
        rimPaint.setStyle(Paint.Style.STROKE);
        sheenPaint.setStyle(Paint.Style.STROKE);
    }

    void setBeamColors(int startColor, int endColor) {
        if (beamColorStart == startColor && beamColorEnd == endColor) return;
        beamColorStart = startColor;
        beamColorEnd = endColor;
        beamColorsDirty = true;
        invalidateSelf();
    }

    void setAnimationEnabled(boolean allowMotion, boolean active) {
        boolean wasActive = animationAllowed && playing;
        boolean nowActive = allowMotion && active;
        if (animationAllowed == allowMotion && playing == active) return;
        animationAllowed = allowMotion;
        playing = active;
        if (!nowActive) {
            cancelSweep(true);
            invalidateSelf();
        } else if (!wasActive) {
            sweepDone = false;
            triggerSweepIfReady();
        }
    }

    void stop() {
        playing = false;
        cancelSweep(true);
        invalidateSelf();
    }

    private void cancelSweep(boolean markDone) {
        if (animator != null) {
            ValueAnimator running = animator;
            animator = null;
            running.cancel();
        }
        sweeping = false;
        if (markDone) {
            sweepDone = true;
            sweepProgress = 1f;
        }
    }

    private void triggerSweepIfReady() {
        if (!animationAllowed || !playing || !isVisible() || getCallback() == null) return;
        if (sweeping || sweepDone) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            sweepDone = true;
            sweepProgress = 1f;
            return;
        }
        sweeping = true;
        sweepProgress = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(SWEEP_DURATION_MS);
        animator.setInterpolator(EASE_OUT);
        animator.addUpdateListener(anim -> {
            if (!animationAllowed || !playing || !isVisible() || getCallback() == null) {
                cancelSweep(true);
                return;
            }
            sweepProgress = (float) anim.getAnimatedValue();
            invalidateSelf();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == animation) animator = null;
                sweeping = false;
                sweepDone = true;
                sweepProgress = 1f;
                if (!cancelled) invalidateSelf();
            }
        });
        animator.start();
    }

    @Override public boolean isStateful() {
        return true;
    }

    @Override protected boolean onStateChange(int[] state) {
        boolean nextFocused = false;
        if (state != null) {
            for (int s : state) {
                if (s == android.R.attr.state_focused || s == android.R.attr.state_selected) {
                    nextFocused = true;
                    break;
                }
            }
        }
        if (nextFocused == focused) return false;
        focused = nextFocused;
        if (nextFocused && animationAllowed && playing) {
            cancelSweep(false);
            sweepDone = false;
            triggerSweepIfReady();
            return true;
        }
        return false;
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible) {
            if (restart || changed) sweepDone = !animationAllowed || !playing;
            triggerSweepIfReady();
        } else {
            cancelSweep(false);
        }
        return changed;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        int w = b.width(), h = b.height();
        if (w != cachedW || h != cachedH || b.left != cachedLeft || b.top != cachedTop
                || cachedRimShader == null || cachedSheenShader == null || beamColorsDirty) {
            cachedW = w;
            cachedH = h;
            cachedLeft = b.left;
            cachedTop = b.top;
            beamColorsDirty = false;
            outerRect.set(b.left, b.top, b.right, b.bottom);
            clampedInset = Math.min(borderInsetPx, Math.min(w, h) * 0.18f);
            float half = clampedInset * 0.5f;
            strokeRect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            rimPaint.setStrokeWidth(clampedInset);
            sheenPaint.setStrokeWidth(clampedInset);

            int startMid = (beamColorStart & 0x00FFFFFF) | 0xCC000000;
            int endMid = (beamColorEnd & 0x00FFFFFF) | 0xCC000000;
            cachedRimShader = new LinearGradient(
                    strokeRect.left, strokeRect.top, strokeRect.right, strokeRect.bottom,
                    new int[]{beamColorStart, startMid, endMid, beamColorEnd},
                    new float[]{0f, 0.36f, 0.64f, 1f},
                    Shader.TileMode.CLAMP);
            rimPaint.setShader(cachedRimShader);

            sheenSpanPx = Math.max(48f, w * 0.58f);
            int startSoft = (beamColorStart & 0x00FFFFFF) | 0x55000000;
            int endSoft = (beamColorEnd & 0x00FFFFFF) | 0x55000000;
            // Diagonal glossy sheen band translated across the border during the 220ms sweep
            cachedSheenShader = new LinearGradient(
                    strokeRect.left, strokeRect.top,
                    strokeRect.left + sheenSpanPx, strokeRect.top + sheenSpanPx * 0.42f,
                    new int[]{0x00FFFFFF, startSoft, 0xF5FFFFFF, endSoft, 0x00FFFFFF},
                    new float[]{0f, 0.28f, 0.5f, 0.72f, 1f},
                    Shader.TileMode.CLAMP);
            sheenPaint.setShader(cachedSheenShader);
        }

        if (animationAllowed && playing && !sweeping && !sweepDone && isVisible() && getCallback() != null) {
            triggerSweepIfReady();
        }

        float strokeRadius = Math.max(0f, outerRadiusPx - clampedInset * 0.5f);

        // Card #07182E base
        outerPaint.setAlpha(alpha);
        canvas.drawRoundRect(outerRect, outerRadiusPx, outerRadiusPx, outerPaint);

        // Static crisp dual-accent border rim (0% idle CPU/GPU)
        rimPaint.setAlpha(alpha);
        canvas.drawRoundRect(strokeRect, strokeRadius, strokeRadius, rimPaint);

        // One-shot diagonal glossy sheen sweep
        if (sweeping && sweepProgress > 0f && sweepProgress < 1f) {
            float tx = -sheenSpanPx + (w + sheenSpanPx * 1.45f) * sweepProgress;
            sheenMatrix.setTranslate(tx, 0f);
            cachedSheenShader.setLocalMatrix(sheenMatrix);
            float fade = (float) Math.sin(sweepProgress * Math.PI);
            sheenPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * fade))));
            canvas.drawRoundRect(strokeRect, strokeRadius, strokeRadius, sheenPaint);
        }
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        outerPaint.setColorFilter(colorFilter);
        rimPaint.setColorFilter(colorFilter);
        sheenPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
