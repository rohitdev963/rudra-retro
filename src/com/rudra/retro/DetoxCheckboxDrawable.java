package com.rudra.retro;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Rounded-square dark obsidian glass checkbox (#070B12) with Rudra cyan-mint (#48F0C8/#00B7FF)
 * checked fill and PathMeasure stroke-draw checkmark.
 * One-shot 180ms ease-out animation only when animate && motionAllowed; zero clipPath, zero blur,
 * zero allocations in draw(), 0% idle CPU/GPU.
 */
final class DetoxCheckboxDrawable extends Drawable {
    private static final long CHECK_DURATION_MS = 180L;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final int BOX_BG = 0xE6070B12;
    private static final int DEFAULT_ACCENT = 0xFF48F0C8;
    private static final int SECONDARY_ACCENT = 0xFF00B7FF;
    private static final int UNCHECKED_BORDER = 0x70C2D6E6;
    private static final int SPECULAR_UNCHECKED = 0x26FFFFFF;
    private static final int SPECULAR_CHECKED = 0x55FFFFFF;
    private static final int CHECK_INK = 0xFF070B12;

    private final int sidePx;
    private final float density;
    private final int accentColor;
    private final int haloColor;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF boxRect = new RectF();
    private final RectF haloRect = new RectF();
    private final Path checkPath = new Path();
    private final Path drawnCheckPath = new Path();
    private final PathMeasure checkMeasure = new PathMeasure();
    private float checkPathLen;

    private LinearGradient fillShader;
    private int cachedLeft = Integer.MIN_VALUE;
    private int cachedTop = Integer.MIN_VALUE;
    private int cachedRight = Integer.MIN_VALUE;
    private int cachedBottom = Integer.MIN_VALUE;

    private boolean checked;
    private boolean motionAllowed;
    private float progress;
    private ValueAnimator animator;
    private int alpha = 255;

    DetoxCheckboxDrawable(int accentColor, float density) {
        this.density = Math.max(1f, density);
        this.accentColor = accentColor != 0 ? accentColor : DEFAULT_ACCENT;
        this.haloColor = (this.accentColor & 0x00FFFFFF) | 0x2B000000;
        this.sidePx = Math.round(20f * this.density);
        setBounds(0, 0, sidePx, sidePx);

        boxPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.3f, 1.45f * this.density));
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(Math.max(1.2f, 1.4f * this.density));
        specularPaint.setStyle(Paint.Style.STROKE);
        specularPaint.setStrokeWidth(Math.max(0.75f, 0.8f * this.density));
        specularPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStyle(Paint.Style.STROKE);
        checkPaint.setStrokeWidth(Math.max(1.9f, 2.15f * this.density));
        checkPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStrokeJoin(Paint.Join.ROUND);
        checkPaint.setColor(CHECK_INK);
    }

    void setMotionAllowed(boolean allowed) {
        if (motionAllowed == allowed) return;
        motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            float target = checked ? 1f : 0f;
            if (progress != target) {
                progress = target;
                invalidateSelf();
            }
        }
    }

    void setChecked(boolean checked) {
        setChecked(checked, motionAllowed);
    }

    void setChecked(boolean checked, boolean animate) {
        if (this.checked == checked) return;
        this.checked = checked;
        float target = checked ? 1f : 0f;
        cancelAnimator();
        if (animate && motionAllowed && Looper.myLooper() == Looper.getMainLooper()) {
            final float start = progress;
            ValueAnimator next = ValueAnimator.ofFloat(start, target);
            next.setDuration(CHECK_DURATION_MS);
            next.setInterpolator(EASE_OUT);
            next.addUpdateListener(anim -> {
                progress = (Float) anim.getAnimatedValue();
                invalidateSelf();
            });
            next.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                        progress = target;
                        invalidateSelf();
                    }
                }

                @Override public void onAnimationCancel(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                    }
                }
            });
            animator = next;
            next.start();
        } else {
            progress = target;
            invalidateSelf();
        }
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator running = animator;
            animator = null;
            running.cancel();
        }
    }

    private void ensureGeometry(Rect b) {
        if (fillShader != null
                && cachedLeft == b.left && cachedTop == b.top
                && cachedRight == b.right && cachedBottom == b.bottom) {
            return;
        }
        cachedLeft = b.left;
        cachedTop = b.top;
        cachedRight = b.right;
        cachedBottom = b.bottom;

        float inset = Math.max(1.5f, 2f * density);
        boxRect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);

        int startColor = accentColor == DEFAULT_ACCENT ? SECONDARY_ACCENT : lerpColor(accentColor, SECONDARY_ACCENT, 0.3f);
        fillShader = new LinearGradient(
                boxRect.left, boxRect.top, boxRect.right, boxRect.bottom,
                startColor, accentColor, Shader.TileMode.CLAMP);
        fillPaint.setShader(fillShader);

        float w = boxRect.width();
        float h = boxRect.height();
        checkPath.reset();
        checkPath.moveTo(boxRect.left + w * 0.24f, boxRect.top + h * 0.53f);
        checkPath.lineTo(boxRect.left + w * 0.43f, boxRect.top + h * 0.72f);
        checkPath.lineTo(boxRect.left + w * 0.77f, boxRect.top + h * 0.30f);
        checkMeasure.setPath(checkPath, false);
        checkPathLen = checkMeasure.getLength();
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
        ensureGeometry(b);

        float radius = Math.max(3f, boxRect.width() * 0.26f);
        float alphaScale = alpha / 255f;
        float p = Math.max(0f, Math.min(1f, progress));

        if (p > 0.01f) {
            float haloPad = Math.max(0.8f, 1.0f * density);
            haloRect.set(boxRect.left - haloPad, boxRect.top - haloPad,
                    boxRect.right + haloPad, boxRect.bottom + haloPad);
            haloPaint.setColor(withScaledAlpha(haloColor, alphaScale * p));
            canvas.drawRoundRect(haloRect, radius + haloPad, radius + haloPad, haloPaint);
        }

        // Dark obsidian glass base
        boxPaint.setColor(withScaledAlpha(BOX_BG, alphaScale));
        canvas.drawRoundRect(boxRect, radius, radius, boxPaint);

        // Cyan-mint gradient fill fades in as checked
        if (p > 0.01f) {
            fillPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * p))));
            canvas.drawRoundRect(boxRect, radius, radius, fillPaint);
        }

        // Hairline border rim
        borderPaint.setColor(withScaledAlpha(lerpColor(UNCHECKED_BORDER, accentColor, p), alphaScale));
        canvas.drawRoundRect(boxRect, radius, radius, borderPaint);

        // Top specular glint line
        float specY = boxRect.top + borderPaint.getStrokeWidth() * 0.85f;
        float specPad = radius * 0.7f;
        if (boxRect.right - specPad > boxRect.left + specPad) {
            specularPaint.setColor(withScaledAlpha(lerpColor(SPECULAR_UNCHECKED, SPECULAR_CHECKED, p), alphaScale));
            canvas.drawLine(boxRect.left + specPad, specY, boxRect.right - specPad, specY, specularPaint);
        }

        // Stroke-drawn checkmark via PathMeasure.getSegment (zero clipPath!)
        if (p > 0.04f && checkPathLen > 0f) {
            float drawT = Math.max(0f, Math.min(1f, (p - 0.08f) / 0.92f));
            drawnCheckPath.reset();
            checkMeasure.getSegment(0f, checkPathLen * drawT, drawnCheckPath, true);
            checkPaint.setColor(withScaledAlpha(CHECK_INK, alphaScale * Math.min(1f, p * 1.4f)));
            canvas.drawPath(drawnCheckPath, checkPaint);
        }
    }

    private static int lerpColor(int a, int b, float t) {
        float inv = 1f - t;
        return Color.argb(
                Math.round(Color.alpha(a) * inv + Color.alpha(b) * t),
                Math.round(Color.red(a) * inv + Color.red(b) * t),
                Math.round(Color.green(a) * inv + Color.green(b) * t),
                Math.round(Color.blue(a) * inv + Color.blue(b) * t));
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
        boxPaint.setColorFilter(colorFilter);
        fillPaint.setColorFilter(colorFilter);
        borderPaint.setColorFilter(colorFilter);
        haloPaint.setColorFilter(colorFilter);
        specularPaint.setColorFilter(colorFilter);
        checkPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
