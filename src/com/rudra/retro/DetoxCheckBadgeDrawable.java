package com.rudra.retro;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Circular neon cyan-mint (#48F0C8) checkmark badge for 10-ft TV readability on active theme cards
 * and saved-clock indicators. Supports a one-shot scale/ring pop when motionAllowed is true;
 * settles cleanly to 0% idle CPU/GPU. Zero clipPath, zero blur, zero allocations in draw().
 */
final class DetoxCheckBadgeDrawable extends Drawable {
    private static final long POP_DURATION_MS = 220L;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final int DEFAULT_ACCENT = 0xFF48F0C8;
    private static final int WELL_BG = 0xEB070B12;

    private final int sidePx;
    private final float density;
    private final int accentColor;
    private final int wellTint;
    private final int haloTint;

    private final Paint wellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path checkPath = new Path();
    private float cachedCx = Float.NaN;
    private float cachedCy = Float.NaN;
    private float cachedR = -1f;

    private boolean motionAllowed;
    private float popProgress = 1f; // 1f = settled/resting
    private ValueAnimator animator;
    private int alpha = 255;

    DetoxCheckBadgeDrawable(int accentColor, float density) {
        this.density = Math.max(1f, density);
        this.accentColor = accentColor != 0 ? accentColor : DEFAULT_ACCENT;
        this.wellTint = (this.accentColor & 0x00FFFFFF) | 0x26000000;
        this.haloTint = (this.accentColor & 0x00FFFFFF) | 0x2E000000;
        this.sidePx = Math.round(22f * this.density);
        setBounds(0, 0, sidePx, sidePx);

        wellPaint.setStyle(Paint.Style.FILL);
        tintPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(1.5f, 1.7f * this.density));
        innerRimPaint.setStyle(Paint.Style.STROKE);
        innerRimPaint.setStrokeWidth(Math.max(0.65f, 0.75f * this.density));
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(Math.max(1.2f, 1.4f * this.density));
        pulsePaint.setStyle(Paint.Style.STROKE);
        pulsePaint.setStrokeWidth(Math.max(1.2f, 1.4f * this.density));
        checkPaint.setStyle(Paint.Style.STROKE);
        checkPaint.setStrokeWidth(Math.max(1.85f, 2.05f * this.density));
        checkPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setMotionAllowed(boolean allowed) {
        if (motionAllowed == allowed) return;
        motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            if (popProgress != 1f) {
                popProgress = 1f;
                invalidateSelf();
            }
        }
    }

    void playPop() {
        if (!motionAllowed || Looper.myLooper() != Looper.getMainLooper()) return;
        cancelAnimator();
        popProgress = 0f;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        next.setDuration(POP_DURATION_MS);
        next.setInterpolator(EASE_OUT);
        next.addUpdateListener(anim -> {
            popProgress = (Float) anim.getAnimatedValue();
            invalidateSelf();
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == animation) {
                    animator = null;
                    popProgress = 1f;
                    invalidateSelf();
                }
            }

            @Override public void onAnimationCancel(Animator animation) {
                if (animator == animation) {
                    animator = null;
                    popProgress = 1f;
                }
            }
        });
        animator = next;
        next.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator running = animator;
            animator = null;
            running.cancel();
        }
    }

    private void ensureCheckPath(float cx, float cy, float r) {
        if (cx == cachedCx && cy == cachedCy && r == cachedR) return;
        cachedCx = cx;
        cachedCy = cy;
        cachedR = r;
        checkPath.reset();
        checkPath.moveTo(cx - r * 0.44f, cy + r * 0.04f);
        checkPath.lineTo(cx - r * 0.12f, cy + r * 0.36f);
        checkPath.lineTo(cx + r * 0.46f, cy - r * 0.30f);
    }

    @Override public int getIntrinsicWidth() {
        return sidePx;
    }

    @Override public int getIntrinsicHeight() {
        return sidePx;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        float cx = b.exactCenterX();
        float cy = b.exactCenterY();
        float baseR = Math.min(b.width(), b.height()) * 0.36f;
        float alphaScale = alpha / 255f;
        float p = Math.max(0f, Math.min(1f, popProgress));

        // Subtle overshoot pop (0.86 -> 1.07 -> 1.00) while animating; exact 1.0f at rest
        float scale = 1f;
        if (p < 1f) {
            scale = p < 0.55f
                    ? 0.86f + (0.21f * (p / 0.55f))
                    : 1.07f - (0.07f * ((p - 0.55f) / 0.45f));
            float pulseR = baseR * (1.06f + p * 0.34f);
            pulsePaint.setColor(withScaledAlpha(accentColor, alphaScale * (1f - p) * 0.55f));
            canvas.drawCircle(cx, cy, pulseR, pulsePaint);
        }

        float r = baseR * scale;
        ensureCheckPath(cx, cy, r);

        // Resting low-alpha outer neon halo ring
        haloPaint.setColor(withScaledAlpha(haloTint, alphaScale));
        canvas.drawCircle(cx, cy, r + Math.max(1.0f, 1.3f * density), haloPaint);

        // Deep obsidian circular well + soft neon wash
        wellPaint.setColor(withScaledAlpha(WELL_BG, alphaScale));
        canvas.drawCircle(cx, cy, r, wellPaint);
        tintPaint.setColor(withScaledAlpha(wellTint, alphaScale));
        canvas.drawCircle(cx, cy, r, tintPaint);

        // Crisp neon outer ring + delicate inner specular rim
        ringPaint.setColor(withScaledAlpha(accentColor, alphaScale));
        canvas.drawCircle(cx, cy, r, ringPaint);
        innerRimPaint.setColor(withScaledAlpha(0x4DFFFFFF, alphaScale));
        canvas.drawCircle(cx, cy, Math.max(0f, r - ringPaint.getStrokeWidth() * 0.65f), innerRimPaint);

        // High-contrast checkmark glyph
        checkPaint.setColor(withScaledAlpha(accentColor, alphaScale));
        canvas.drawPath(checkPath, checkPaint);
    }

    private static int withScaledAlpha(int color, float scale) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * scale)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        wellPaint.setColorFilter(colorFilter);
        tintPaint.setColorFilter(colorFilter);
        ringPaint.setColorFilter(colorFilter);
        innerRimPaint.setColorFilter(colorFilter);
        haloPaint.setColorFilter(colorFilter);
        pulsePaint.setColorFilter(colorFilter);
        checkPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
