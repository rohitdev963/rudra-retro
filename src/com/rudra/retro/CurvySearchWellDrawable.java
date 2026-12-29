/*
 * From Uiverse.io by Lakshay-art - https://uiverse.io/Lakshay-art/curvy-earwig-22
 * MIT License, Copyright (c) Lakshay-art (Lakshay Gupta)
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/**
 * Native hardware-accelerated Canvas adaptation of Uiverse curvy-earwig-22:
 * deep #010201 search field framed by layered indigo-violet / magenta / lavender
 * conic-gradient rings, ambient outer glow, fading pink edge blush, feather
 * gradient search icon, and a continuously rotating filter-chip border.
 */
final class CurvySearchWellDrawable extends Drawable {
    private static final int BODY_COLOR = 0xFF14151A;
    private static final int[] DARK_RING_COLORS = {
            0x00000000, 0xFF282A32, 0x00000000, 0x00000000, 0xFF22242B, 0x00000000
    };
    private static final float[] DARK_RING_POS = {0f, 0.08f, 0.16f, 0.50f, 0.60f, 0.68f};

    private static final int[] BORDER_COLORS = {
            0xFF222328, 0xFF565A66, 0xFF222328, 0xFF222328, 0xFF474A54, 0xFF222328, 0xFF222328
    };
    private static final float[] BORDER_POS = {0f, 0.06f, 0.15f, 0.50f, 0.60f, 0.66f, 1f};

    private static final int[] WHITE_COLORS = {
            0x00000000, 0xFFE8EAF0, 0x00000000, 0x00000000, 0xFFB8BDC8, 0x00000000
    };
    private static final float[] WHITE_POS = {0f, 0.05f, 0.11f, 0.50f, 0.57f, 0.63f};

    private static final int[] GLOW_COLORS = {
            0x00000000, 0x22FFFFFF, 0x00000000, 0x00000000, 0x18FFFFFF, 0x00000000
    };
    private static final float[] GLOW_POS = {0f, 0.09f, 0.36f, 0.50f, 0.60f, 0.87f};

    private final float density;
    private final float cornerPx;
    private final boolean motionAllowed;

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint whitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Matrix matrix = new Matrix();
    private final RectF rect = new RectF();
    private final RectF tmpRect = new RectF();

    private SweepGradient glowShader;
    private SweepGradient darkShader;
    private SweepGradient borderShader;
    private SweepGradient whiteShader;

    private float angleOffset = 0f;
    private float focusMix = 0f;
    private int masterAlpha = 255;
    private boolean focused = false;
    private boolean attached = false;
    private boolean active = false;

    private ValueAnimator sweepAnimator;
    private ValueAnimator focusAnimator;

    CurvySearchWellDrawable(float density, float cornerDp, boolean motionAllowed) {
        this.density = Math.max(0.5f, density);
        this.cornerPx = cornerDp * this.density;
        this.motionAllowed = motionAllowed;

        glowPaint.setStyle(Paint.Style.STROKE);
        darkRingPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStyle(Paint.Style.STROKE);
        whitePaint.setStyle(Paint.Style.STROKE);
        bodyPaint.setStyle(Paint.Style.FILL);
        bodyPaint.setColor(BODY_COLOR);
        pinkPaint.setStyle(Paint.Style.FILL);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rect.set(bounds);
        float cx = rect.centerX();
        float cy = rect.centerY();
        if (rect.width() <= 0f || rect.height() <= 0f) return;

        glowShader = new SweepGradient(cx, cy, GLOW_COLORS, GLOW_POS);
        darkShader = new SweepGradient(cx, cy, DARK_RING_COLORS, DARK_RING_POS);
        borderShader = new SweepGradient(cx, cy, BORDER_COLORS, BORDER_POS);
        whiteShader = new SweepGradient(cx, cy, WHITE_COLORS, WHITE_POS);
        glowPaint.setShader(glowShader);
        darkRingPaint.setShader(darkShader);
        borderPaint.setShader(borderShader);
        whitePaint.setShader(whiteShader);

        float pinkX = rect.left + 18f * density;
        float pinkY = rect.top + 12f * density;
        float pinkR = Math.max(24f * density, rect.height() * 0.85f);
        pinkPaint.setShader(new RadialGradient(
                pinkX, pinkY, pinkR,
                new int[]{0x00000000, 0x00000000, 0x00000000},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));
    }

    void attachTo(View view) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                attached = true;
                syncAnimators();
            }

            @Override public void onViewDetachedFromWindow(View v) {
                attached = false;
                stopAnimators();
            }
        });
        if (view.isAttachedToWindow()) {
            attached = true;
            syncAnimators();
        }
    }

    void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        syncAnimators();
    }

    void setFocused(boolean focused) {
        if (this.focused == focused) return;
        this.focused = focused;
        if (!motionAllowed) {
            focusMix = focused ? 1f : 0f;
            angleOffset = focused ? 140f : 0f;
            invalidateSelf();
            return;
        }
        if (focusAnimator != null) focusAnimator.cancel();
        float start = focusMix;
        float end = focused ? 1f : 0f;
        focusAnimator = ValueAnimator.ofFloat(start, end);
        focusAnimator.setDuration(focused ? 420L : 520L);
        focusAnimator.setInterpolator(new DecelerateInterpolator(1.8f));
        focusAnimator.addUpdateListener(a -> {
            focusMix = (Float) a.getAnimatedValue();
            invalidateSelf();
        });
        focusAnimator.start();
        syncAnimators();
    }

    private void syncAnimators() {
        if (!attached || !active || !motionAllowed) {
            stopAnimators();
            return;
        }
        if (sweepAnimator == null) {
            sweepAnimator = ValueAnimator.ofFloat(0f, 360f);
            sweepAnimator.setDuration(focused ? 3600L : 6200L);
            sweepAnimator.setRepeatCount(ValueAnimator.INFINITE);
            sweepAnimator.setInterpolator(new LinearInterpolator());
            sweepAnimator.addUpdateListener(a -> {
                angleOffset = (Float) a.getAnimatedValue();
                invalidateSelf();
            });
            sweepAnimator.start();
        } else {
            long targetDur = focused ? 3600L : 6200L;
            if (sweepAnimator.getDuration() != targetDur) {
                float frac = sweepAnimator.getAnimatedFraction();
                sweepAnimator.setDuration(targetDur);
                sweepAnimator.setCurrentPlayTime(Math.round(frac * targetDur));
            }
            if (!sweepAnimator.isRunning()) sweepAnimator.start();
        }
    }

    void stopAnimators() {
        if (sweepAnimator != null) {
            sweepAnimator.cancel();
            sweepAnimator = null;
        }
        if (focusAnimator != null) {
            focusAnimator.cancel();
            focusAnimator = null;
        }
    }

    @Override public void draw(Canvas canvas) {
        if (rect.width() <= 0f || rect.height() <= 0f || borderShader == null) return;
        float cx = rect.centerX();
        float cy = rect.centerY();
        float baseAlphaScale = masterAlpha / 255f;

        // Soft multi-pass outer glow (avoids expensive software-layer BlurMaskFilter).
        float glowBoost = 0.42f + 0.36f * focusMix;
        matrix.setRotate(60f + angleOffset, cx, cy);
        glowShader.setLocalMatrix(matrix);
        for (int i = 0; i < 3; i++) {
            float spread = (2f + i * 2.4f) * density;
            float stroke = (2.6f + i * 2.6f) * density;
            glowPaint.setStrokeWidth(stroke);
            glowPaint.setAlpha(Math.round((i == 0 ? 110 : i == 1 ? 65 : 32) * glowBoost * baseAlphaScale));
            tmpRect.set(rect);
            tmpRect.inset(-spread * 0.45f, -spread * 0.45f);
            canvas.drawRoundRect(tmpRect, cornerPx + spread * 0.45f, cornerPx + spread * 0.45f, glowPaint);
        }

        // Deep #010201 core body.
        float insetBody = 1.6f * density;
        bodyPaint.setAlpha(masterAlpha);
        tmpRect.set(rect);
        tmpRect.inset(insetBody, insetBody);
        float innerRadius = Math.max(0f, cornerPx - insetBody);
        canvas.drawRoundRect(tmpRect, innerRadius, innerRadius, bodyPaint);

        // Left magenta blush (#pink-mask) that fades out on focus.
        float pinkStrength = (1f - focusMix) * 0.72f * baseAlphaScale;
        if (pinkStrength > 0.01f) {
            canvas.save();
            canvas.clipRect(tmpRect);
            pinkPaint.setAlpha(Math.round(255f * pinkStrength));
            canvas.drawRoundRect(tmpRect, innerRadius, innerRadius, pinkPaint);
            canvas.restore();
        }

        // Dark outer conic ring (.darkBorderBg).
        matrix.setRotate(82f + angleOffset * 0.92f, cx, cy);
        darkShader.setLocalMatrix(matrix);
        darkRingPaint.setStrokeWidth(2.6f * density);
        darkRingPaint.setAlpha(Math.round(210 * baseAlphaScale));
        tmpRect.set(rect);
        tmpRect.inset(0.8f * density, 0.8f * density);
        canvas.drawRoundRect(tmpRect, cornerPx, cornerPx, darkRingPaint);

        // Main violet/magenta border (.border).
        matrix.setRotate(70f + angleOffset, cx, cy);
        borderShader.setLocalMatrix(matrix);
        borderPaint.setStrokeWidth((1.55f + 0.35f * focusMix) * density);
        borderPaint.setAlpha(Math.round((225 + 30 * focusMix) * baseAlphaScale));
        tmpRect.set(rect);
        tmpRect.inset(1.2f * density, 1.2f * density);
        canvas.drawRoundRect(tmpRect, Math.max(0f, cornerPx - 0.5f * density), Math.max(0f, cornerPx - 0.5f * density), borderPaint);

        // Crisp lavender/rose specular beam (.white).
        matrix.setRotate(83f + angleOffset * 1.06f, cx, cy);
        whiteShader.setLocalMatrix(matrix);
        whitePaint.setStrokeWidth((1.05f + 0.35f * focusMix) * density);
        whitePaint.setAlpha(Math.round((155 + 95 * focusMix) * baseAlphaScale));
        tmpRect.set(rect);
        tmpRect.inset(1.5f * density, 1.5f * density);
        canvas.drawRoundRect(tmpRect, Math.max(0f, cornerPx - 0.8f * density), Math.max(0f, cornerPx - 0.8f * density), whitePaint);
    }

    @Override public void setAlpha(int alpha) {
        masterAlpha = alpha;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        glowPaint.setColorFilter(colorFilter);
        darkRingPaint.setColorFilter(colorFilter);
        borderPaint.setColorFilter(colorFilter);
        whitePaint.setColorFilter(colorFilter);
        bodyPaint.setColorFilter(colorFilter);
        pinkPaint.setColorFilter(colorFilter);
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    /** Feather-style search magnifier matching the #f8e7f8 -> #b6a9b7 -> #837484 CSS SVG gradients. */
    static Drawable searchIconDrawable(float density) {
        final float d = Math.max(0.5f, density);
        return new Drawable() {
            private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private float w;
            private float h;

            {
                circlePaint.setStyle(Paint.Style.STROKE);
                circlePaint.setStrokeCap(Paint.Cap.ROUND);
                circlePaint.setStrokeJoin(Paint.Join.ROUND);
                linePaint.setStyle(Paint.Style.STROKE);
                linePaint.setStrokeCap(Paint.Cap.ROUND);
                linePaint.setStrokeJoin(Paint.Join.ROUND);
            }

            @Override protected void onBoundsChange(Rect b) {
                w = b.width();
                h = b.height();
                float sw = Math.max(1.4f * d, Math.min(w, h) * (2f / 24f));
                circlePaint.setStrokeWidth(sw);
                linePaint.setStrokeWidth(sw);
                circlePaint.setShader(new LinearGradient(
                        b.left, b.top, b.right, b.bottom,
                        new int[]{0xFFF2F3F7, 0xFFA2A7B2},
                        new float[]{0f, 0.7f},
                        Shader.TileMode.CLAMP));
                linePaint.setShader(new LinearGradient(
                        b.left + w * 0.65f, b.top + h * 0.65f, b.right, b.bottom,
                        new int[]{0xFFA2A7B2, 0xFF7B808C},
                        new float[]{0f, 0.7f},
                        Shader.TileMode.CLAMP));
            }

            @Override public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (w <= 0f || h <= 0f) return;
                float sx = w / 24f;
                float sy = h / 24f;
                canvas.drawCircle(b.left + 11f * sx, b.top + 11f * sy, 8f * Math.min(sx, sy), circlePaint);
                canvas.drawLine(b.left + 16.65f * sx, b.top + 16.65f * sy, b.left + 21.6f * sx, b.top + 21.6f * sy, linePaint);
            }

            @Override public void setAlpha(int alpha) {
                circlePaint.setAlpha(alpha);
                linePaint.setAlpha(alpha);
            }

            @Override public void setColorFilter(ColorFilter colorFilter) {
                circlePaint.setColorFilter(colorFilter);
                linePaint.setColorFilter(colorFilter);
            }

            @Override public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** Right-side #filter-icon chip with continuous rotating .filterBorder sheen and exact funnel path. */
    static final class FilterChipDrawable extends Drawable {
        private static final int[] RING_COLORS = {
                0x00000000, 0xFF7B808E, 0x00000000, 0x00000000, 0xFF7B808E, 0x00000000
        };
        private static final float[] RING_POS = {0f, 0.14f, 0.30f, 0.50f, 0.64f, 0.80f};

        private final float density;
        private final float cornerPx;
        private final boolean motionAllowed;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private final RectF rect = new RectF();
        private final Path funnelPath = new Path();
        private SweepGradient ringShader;
        private float angle = 90f;
        private boolean attached = false;
        private boolean active = false;
        private boolean highlighted = false;
        private ValueAnimator animator;

        FilterChipDrawable(float density, float cornerDp, boolean motionAllowed) {
            this.density = Math.max(0.5f, density);
            this.cornerPx = cornerDp * this.density;
            this.motionAllowed = motionAllowed;

            fillPaint.setStyle(Paint.Style.FILL);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(1.25f * this.density);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setColor(0xFFD6D6E6);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            iconPaint.setStrokeWidth(Math.max(1.1f * this.density, 1.15f * this.density));
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rect.set(bounds);
            if (rect.width() <= 0f || rect.height() <= 0f) return;
            fillPaint.setShader(new LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    new int[]{0xFF1D1F26, 0xFF131419, 0xFF1A1B21},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
            ringShader = new SweepGradient(rect.centerX(), rect.centerY(), RING_COLORS, RING_POS);
            ringPaint.setShader(ringShader);
            buildFunnelPath();
        }

        private void buildFunnelPath() {
            // Mapped from viewBox="4.8 4.56 14.832 15.408" with clean inner margin.
            float pad = Math.min(rect.width(), rect.height()) * 0.24f;
            float availW = Math.max(1f, rect.width() - pad * 2f);
            float availH = Math.max(1f, rect.height() - pad * 2f);
            float sx = availW / 14.832f;
            float sy = availH / 15.408f;
            float scale = Math.min(sx, sy);
            float ox = rect.centerX() - (14.832f * scale) * 0.5f;
            float oy = rect.centerY() - (15.408f * scale) * 0.5f;
            funnelPath.rewind();
            funnelPath.moveTo(fx(8.16f, ox, scale), fy(6.65f, oy, scale));
            funnelPath.lineTo(fx(15.83f, ox, scale), fy(6.65f, oy, scale));
            funnelPath.quadTo(fx(16.99f, ox, scale), fy(6.65f, oy, scale), fx(16.99f, ox, scale), fy(7.81f, oy, scale));
            funnelPath.lineTo(fx(16.99f, ox, scale), fy(9.09f, oy, scale));
            funnelPath.quadTo(fx(16.99f, ox, scale), fy(9.82f, oy, scale), fx(16.41f, ox, scale), fy(10.43f, oy, scale));
            funnelPath.lineTo(fx(13.91f, ox, scale), fy(12.64f, oy, scale));
            funnelPath.quadTo(fx(13.33f, ox, scale), fy(13.20f, oy, scale), fx(13.33f, ox, scale), fy(13.98f, oy, scale));
            funnelPath.lineTo(fx(13.33f, ox, scale), fy(16.48f, oy, scale));
            funnelPath.quadTo(fx(13.33f, ox, scale), fy(17.10f, oy, scale), fx(12.81f, ox, scale), fy(17.47f, oy, scale));
            funnelPath.lineTo(fx(12.00f, ox, scale), fy(17.98f, oy, scale));
            funnelPath.quadTo(fx(10.20f, ox, scale), fy(18.45f, oy, scale), fx(10.20f, ox, scale), fy(16.99f, oy, scale));
            funnelPath.lineTo(fx(10.20f, ox, scale), fy(13.91f, oy, scale));
            funnelPath.quadTo(fx(10.20f, ox, scale), fy(13.24f, oy, scale), fx(9.73f, ox, scale), fy(12.69f, oy, scale));
            funnelPath.lineTo(fx(7.52f, ox, scale), fy(10.36f, oy, scale));
            funnelPath.quadTo(fx(7.00f, ox, scale), fy(9.80f, oy, scale), fx(7.00f, ox, scale), fy(9.20f, oy, scale));
            funnelPath.lineTo(fx(7.00f, ox, scale), fy(7.87f, oy, scale));
            funnelPath.quadTo(fx(7.00f, ox, scale), fy(6.65f, oy, scale), fx(8.16f, ox, scale), fy(6.65f, oy, scale));
            funnelPath.close();
        }

        private static float fx(float x, float ox, float s) {
            return ox + (x - 4.8f) * s;
        }

        private static float fy(float y, float oy, float s) {
            return oy + (y - 4.56f) * s;
        }

        void attachTo(View view) {
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    attached = true;
                    syncAnimator();
                }

                @Override public void onViewDetachedFromWindow(View v) {
                    attached = false;
                    stopAnimator();
                }
            });
            if (view.isAttachedToWindow()) {
                attached = true;
                syncAnimator();
            }
        }

        void setActive(boolean active) {
            if (this.active == active) return;
            this.active = active;
            syncAnimator();
        }

        @Override public boolean isStateful() {
            return true;
        }

        @Override protected boolean onStateChange(int[] state) {
            boolean next = false;
            for (int s : state) {
                if (s == android.R.attr.state_pressed || s == android.R.attr.state_focused) {
                    next = true;
                    break;
                }
            }
            if (next != highlighted) {
                highlighted = next;
                invalidateSelf();
                return true;
            }
            return false;
        }

        private void syncAnimator() {
            if (!attached || !active || !motionAllowed) {
                stopAnimator();
                return;
            }
            if (animator == null) {
                animator = ValueAnimator.ofFloat(90f, 450f);
                animator.setDuration(4000L);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(a -> {
                    angle = (Float) a.getAnimatedValue();
                    invalidateSelf();
                });
                animator.start();
            }
        }

        void stopAnimator() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
        }

        @Override public void draw(Canvas canvas) {
            if (rect.width() <= 0f || rect.height() <= 0f) return;
            RectF inner = new RectF(rect);
            inner.inset(0.9f * density, 0.9f * density);
            float r = Math.max(0f, cornerPx - 0.8f * density);
            canvas.drawRoundRect(inner, r, r, fillPaint);
            if (ringShader != null) {
                matrix.setRotate(angle, rect.centerX(), rect.centerY());
                ringShader.setLocalMatrix(matrix);
                ringPaint.setAlpha(highlighted ? 255 : 210);
                canvas.drawRoundRect(inner, r, r, ringPaint);
            }
            iconPaint.setColor(highlighted ? 0xFFFFFFFF : 0xFFD6D6E6);
            canvas.drawPath(funnelPath, iconPaint);
        }

        @Override public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            ringPaint.setAlpha(alpha);
            iconPaint.setAlpha(alpha);
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            ringPaint.setColorFilter(colorFilter);
            iconPaint.setColorFilter(colorFilter);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
