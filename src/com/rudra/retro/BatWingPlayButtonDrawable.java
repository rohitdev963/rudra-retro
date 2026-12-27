/*
 * From Uiverse.io by barisdogansutcu - https://uiverse.io/barisdogansutcu/average-chipmunk-44
 * MIT License, Copyright (c) barisdogansutcu (Barış Doğan Sütçü)
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.animation.DecelerateInterpolator;

/**
 * Rudra-adapted TV Canvas bat-wing CTA drawable for Retro Station's primary Play button.
 * Uses a smooth center-out fill transition on D-pad focus (220ms ease-out, gated by motionAllowed).
 * Zero clipPath(), zero blur/shadowLayer, zero allocations in draw(), 0% idle CPU.
 */
final class BatWingPlayButtonDrawable extends Drawable {
    private static final float VB_W = 726f;
    private static final float VB_H = 252.17f;
    private static final long ANIM_MS = 220L;

    private final float density;
    private final int accentColor;
    private final int secondaryColor;
    private final boolean highContrast;
    private boolean motionAllowed;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wingPath = new Path();
    private final RectF wingBounds = new RectF();

    private boolean focused;
    private float focusProgress;
    private ValueAnimator animator;
    private long lastFrameMs;
    private int cachedW = -1;
    private int cachedH = -1;
    private int cachedLeft = Integer.MIN_VALUE;
    private int cachedTop = Integer.MIN_VALUE;
    private int alpha = 255;

    BatWingPlayButtonDrawable(float density, int accentColor, int secondaryColor, boolean highContrast, boolean motionAllowed) {
        this.density = Math.max(0.5f, density);
        this.accentColor = accentColor;
        this.secondaryColor = secondaryColor;
        this.highContrast = highContrast;
        this.motionAllowed = motionAllowed;
        bgPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeJoin(Paint.Join.ROUND);
        sheenPaint.setStyle(Paint.Style.FILL);
    }

    void setMotionAllowed(boolean allowed) {
        this.motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            focusProgress = focused ? 1f : 0f;
            invalidateSelf();
        }
    }

    void stop() {
        cancelAnimator();
    }

    @Override public boolean isStateful() {
        return true;
    }

    @Override protected boolean onStateChange(int[] state) {
        boolean next = false;
        if (state != null) {
            for (int s : state) {
                if (s == android.R.attr.state_focused || s == android.R.attr.state_pressed) {
                    next = true;
                    break;
                }
            }
        }
        if (next == focused) return false;
        focused = next;
        animateTo(next ? 1f : 0f);
        return true;
    }

    private void animateTo(float target) {
        cancelAnimator();
        if (!motionAllowed || Looper.myLooper() != Looper.getMainLooper() || getCallback() == null) {
            focusProgress = target;
            invalidateSelf();
            return;
        }
        final float start = focusProgress;
        if (Math.abs(target - start) < 0.005f) {
            focusProgress = target;
            invalidateSelf();
            return;
        }
        animator = ValueAnimator.ofFloat(start, target);
        animator.setDuration(ANIM_MS);
        animator.setInterpolator(new DecelerateInterpolator(1.6f));
        animator.addUpdateListener(anim -> {
            long now = SystemClock.uptimeMillis();
            float v = (float) anim.getAnimatedValue();
            if (Math.abs(v - target) > 0.005f && now - lastFrameMs < 16L) return;
            lastFrameMs = now;
            focusProgress = v;
            invalidateSelf();
        });
        animator.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (!visible) {
            cancelAnimator();
            focusProgress = focused ? 1f : 0f;
        }
        return changed;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int w = b.width(), h = b.height();
        if (w != cachedW || h != cachedH || b.left != cachedLeft || b.top != cachedTop) {
            rebuild(b.left, b.top, w, h);
        }

        // Resting obsidian bat-wing body
        bgPaint.setAlpha(alpha);
        canvas.drawPath(wingPath, bgPaint);

        // Center-out bright accent fill curtain on focus (pure shader fade + slight horizontal scale, zero clipPath!)
        if (focusProgress > 0.005f) {
            int save = canvas.save();
            float sx = 0.25f + 0.75f * focusProgress;
            canvas.scale(sx, 1f, wingBounds.centerX(), wingBounds.centerY());
            fillPaint.setAlpha(Math.round(alpha * focusProgress));
            canvas.drawPath(wingPath, fillPaint);
            canvas.restoreToCount(save);

            sheenPaint.setAlpha(Math.round(alpha * focusProgress * 0.42f));
            canvas.drawPath(wingPath, sheenPaint);
        }

        // Crisp hairline outer rim (white in high contrast, accent glow otherwise)
        rimPaint.setAlpha(Math.round(alpha * (0.58f + 0.42f * focusProgress)));
        canvas.drawPath(wingPath, rimPaint);
    }

    private void rebuild(int left, int top, int w, int h) {
        cachedLeft = left;
        cachedTop = top;
        cachedW = w;
        cachedH = h;

        float pad = Math.max(1f, 1.5f * density);
        float availW = Math.max(4f, w - pad * 2f);
        float availH = Math.max(4f, h - pad * 2f);
        float scaleX = availW / VB_W;
        float scaleY = availH / VB_H;
        float ox = left + pad;
        float oy = top + pad;

        // Exact silhouette adapted from barisdogansutcu/average-chipmunk-44 (726 x 252.17)
        wingPath.reset();
        wingPath.moveTo(ox + 483.92f * scaleX, oy);
        wingPath.cubicTo(ox + 483.92f * scaleX, oy, ox + 481.38f * scaleX, oy + 24.71f * scaleY, ox + 466f * scaleX, oy + 40.11f * scaleY);
        wingPath.cubicTo(ox + 454.26f * scaleX, oy + 51.85f * scaleY, ox + 441.91f * scaleX, oy + 52.77f * scaleY, ox + 425.74f * scaleX, oy + 55.18f * scaleY);
        wingPath.cubicTo(ox + 416.32f * scaleX, oy + 56.59f * scaleY, ox + 396.04f * scaleX, oy + 58.95f * scaleY, ox + 390.93f * scaleX, oy + 54.39f * scaleY);
        wingPath.cubicTo(ox + 388.56f * scaleX, oy + 52.28f * scaleY, ox + 387.93f * scaleX, oy + 33.39f * scaleY, ox + 387.71f * scaleX, oy + 26.77f * scaleY);
        wingPath.cubicTo(ox + 387.50f * scaleX, oy + 19.85f * scaleY, ox + 386.35f * scaleX, oy + 10.25f * scaleY, ox + 384.89f * scaleX, oy + 8.77f * scaleY);
        wingPath.cubicTo(ox + 384.14f * scaleX, oy + 11.83f * scaleY, ox + 382.40f * scaleX, oy + 20.30f * scaleY, ox + 381.80f * scaleX, oy + 22.38f * scaleY);
        wingPath.cubicTo(ox + 381.20f * scaleX, oy + 24.46f * scaleY, ox + 378.49f * scaleX, oy + 34.30f * scaleY, ox + 378f * scaleX, oy + 36f * scaleY);
        wingPath.cubicTo(ox + 368.1f * scaleX, oy + 34.2f * scaleY, ox + 357.8f * scaleX, oy + 34.2f * scaleY, ox + 347.91f * scaleX, oy + 36f * scaleY);
        wingPath.cubicTo(ox + 347.45f * scaleX, oy + 34.33f * scaleY, ox + 344.74f * scaleX, oy + 24.52f * scaleY, ox + 344.14f * scaleX, oy + 22.44f * scaleY);
        wingPath.cubicTo(ox + 343.54f * scaleX, oy + 20.36f * scaleY, ox + 341.80f * scaleX, oy + 11.89f * scaleY, ox + 341.05f * scaleX, oy + 8.83f * scaleY);
        wingPath.cubicTo(ox + 339.60f * scaleX, oy + 10.28f * scaleY, ox + 338.44f * scaleX, oy + 19.88f * scaleY, ox + 338.23f * scaleX, oy + 26.83f * scaleY);
        wingPath.cubicTo(ox + 338.02f * scaleX, oy + 33.50f * scaleY, ox + 337.39f * scaleX, oy + 52.34f * scaleY, ox + 335.01f * scaleX, oy + 54.45f * scaleY);
        wingPath.cubicTo(ox + 329.90f * scaleX, oy + 59.01f * scaleY, ox + 309.63f * scaleX, oy + 56.65f * scaleY, ox + 300.21f * scaleX, oy + 55.24f * scaleY);
        wingPath.cubicTo(ox + 284.05f * scaleX, oy + 52.77f * scaleY, ox + 271.70f * scaleX, oy + 51.85f * scaleY, ox + 260f * scaleX, oy + 40.11f * scaleY);
        wingPath.cubicTo(ox + 244.57f * scaleX, oy + 24.71f * scaleY, ox + 242f * scaleX, oy, ox + 242f * scaleX, oy);
        wingPath.lineTo(ox, oy);
        wingPath.cubicTo(ox, oy, ox + 69.52f * scaleX, oy + 22.74f * scaleY, ox + 97.52f * scaleX, oy + 68.59f * scaleY);
        wingPath.cubicTo(ox + 114.08f * scaleX, oy + 95.70f * scaleY, ox + 111.66f * scaleX, oy + 127.08f * scaleY, ox + 107.44f * scaleX, oy + 143.32f * scaleY);
        wingPath.cubicTo(ox + 170f * scaleX, oy + 140f * scaleY, ox + 221.46f * scaleX, oy + 140f * scaleY, ox + 273f * scaleX, oy + 158.57f * scaleY);
        wingPath.cubicTo(ox + 342.23f * scaleX, oy + 183.50f * scaleY, ox + 356.20f * scaleX, oy + 234.76f * scaleY, ox + 363f * scaleX, oy + 252.17f * scaleY);
        wingPath.cubicTo(ox + 369.77f * scaleX, oy + 234.76f * scaleY, ox + 383.75f * scaleX, oy + 183.50f * scaleY, ox + 453f * scaleX, oy + 158.57f * scaleY);
        wingPath.cubicTo(ox + 504.54f * scaleX, oy + 140.01f * scaleY, ox + 556f * scaleX, oy + 139.98f * scaleY, ox + 618.56f * scaleX, oy + 143.32f * scaleY);
        wingPath.cubicTo(ox + 614.35f * scaleX, oy + 127.08f * scaleY, ox + 611.93f * scaleX, oy + 95.70f * scaleY, ox + 628.49f * scaleX, oy + 68.59f * scaleY);
        wingPath.cubicTo(ox + 656.43f * scaleX, oy + 22.74f * scaleY, ox + 726f * scaleX, oy, ox + 726f * scaleX, oy);
        wingPath.close();
        wingPath.computeBounds(wingBounds, true);

        bgPaint.setShader(new LinearGradient(
                left, top, left, top + h,
                new int[]{0xE8162336, 0xEE0B121D},
                null,
                Shader.TileMode.CLAMP));

        fillPaint.setShader(new LinearGradient(
                left, top, left + w, top + h,
                highContrast
                        ? new int[]{0xFFFFFFFF, 0xFFE6F9FF}
                        : new int[]{accentColor, secondaryColor},
                null,
                Shader.TileMode.CLAMP));

        sheenPaint.setShader(new LinearGradient(
                left, top, left, top + h * 0.55f,
                new int[]{0x99FFFFFF, 0x00FFFFFF},
                null,
                Shader.TileMode.CLAMP));

        rimPaint.setStrokeWidth(Math.max(1f, (highContrast ? 1.6f : 1.15f) * density));
        rimPaint.setColor(highContrast ? 0xFFFFFFFF : accentColor);
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        bgPaint.setColorFilter(colorFilter);
        fillPaint.setColorFilter(colorFilter);
        rimPaint.setColorFilter(colorFilter);
        sheenPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
