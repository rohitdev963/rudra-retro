/*
 * From Uiverse.io by ElSombrero2 - https://uiverse.io/ElSombrero2/tricky-robin-67
 * MIT License, Copyright (c) ElSombrero2 (Rakotondrasoa Nirilala)
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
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
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.animation.LinearInterpolator;

/** Rotating warm border beam + floating bokeh glow adapted from Uiverse tricky-robin-67. */
final class DetoxFlipBeamDrawable extends Drawable {
    private final float cornerRadius;
    private final float density;
    private final boolean glassMode;
    private final boolean animated;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bokehPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipPath = new Path();
    private final Matrix beamMatrix = new Matrix();

    private LinearGradient beamShader;
    private RadialGradient bokeh1, bokeh2, bokeh3;
    private int cachedW = -1, cachedH = -1;
    private int accentColor = 0xFFFF9966;
    private int drawableAlpha = 255;
    private boolean shaderDirty = true;
    private boolean animationAllowed = true;
    private ValueAnimator animator;
    private long startMs, lastInvalidateMs;
    private float elapsedSec;

    DetoxFlipBeamDrawable(float cornerRadius, float density, boolean glassMode, boolean animated) {
        this.cornerRadius = (!Float.isNaN(cornerRadius) && !Float.isInfinite(cornerRadius) && cornerRadius > 0f)
                ? cornerRadius : 0f;
        this.density = (!Float.isNaN(density) && !Float.isInfinite(density) && density > 1f)
                ? density : 1f;
        this.glassMode = glassMode;
        this.animated = animated;

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(glassMode ? 0x3012141A : 0xEB151515);

        beamPaint.setStyle(Paint.Style.STROKE);
        beamPaint.setStrokeWidth(Math.max(2f, 2.2f * this.density));
    }

    void setAccent(int color) {
        int opaque = (color & 0x00FFFFFF) | 0xFF000000;
        if (this.accentColor == opaque) return;
        this.accentColor = opaque;
        this.shaderDirty = true;
        invalidateSelf();
    }

    void start() {
        animationAllowed = true;
        if (animated && isVisible()) ensureAnimator();
    }

    void stop() {
        animationAllowed = false;
        stopAnimator();
    }

    private void ensureAnimator() {
        if (!animated || !animationAllowed || animator != null || getCallback() == null || Looper.myLooper() != Looper.getMainLooper()) return;
        startMs = SystemClock.uptimeMillis();
        lastInvalidateMs = 0L;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(5000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (!isVisible() || getCallback() == null) {
                stopAnimator();
                return;
            }
            long now = SystemClock.uptimeMillis();
            // 29ms gate hits every 2nd vsync cleanly on 60Hz (30fps) and 50Hz (25fps) without 33ms jitter skips.
            if (lastInvalidateMs != 0L && now - lastInvalidateMs < 29L) return;
            lastInvalidateMs = now;
            elapsedSec = (now - startMs) / 1000f;
            invalidateSelf();
        });
        animator.start();
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        if (animated && animator == null && isVisible()) ensureAnimator();

        int w = b.width(), h = b.height();
        if (w <= beamPaint.getStrokeWidth() || h <= beamPaint.getStrokeWidth()) return;
        if (w != cachedW || h != cachedH || shaderDirty) {
            cachedW = w;
            cachedH = h;
            shaderDirty = false;
            float halfStroke = beamPaint.getStrokeWidth() * 0.5f;
            rect.set(b.left + halfStroke, b.top + halfStroke, b.right - halfStroke, b.bottom - halfStroke);
            clipPath.reset();
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW);
            float[] hsv = new float[3];
            android.graphics.Color.colorToHSV(accentColor, hsv);
            int primary = accentColor;
            int highlight = android.graphics.Color.HSVToColor(new float[]{
                    (hsv[0] + 18f) % 360f, Math.max(0.28f, hsv[1] * 0.65f), Math.min(1f, Math.max(0.92f, hsv[2] + 0.14f))});
            int secondary = android.graphics.Color.HSVToColor(new float[]{
                    (hsv[0] + 44f) % 360f, Math.max(0.55f, hsv[1]), Math.max(0.75f, hsv[2])});
            int edgeLow = (primary & 0x00FFFFFF) | 0x1A000000;
            beamShader = new LinearGradient(
                    b.left, b.centerY(), b.right, b.centerY(),
                    new int[]{edgeLow, primary, highlight, primary, edgeLow},
                    new float[]{0f, 0.34f, 0.5f, 0.66f, 1f},
                    Shader.TileMode.CLAMP);
            beamPaint.setShader(beamShader);

            float r1 = Math.max(14f, Math.min(w, h) * 0.36f);
            float r2 = Math.max(18f, Math.min(w, h) * 0.48f);
            float r3 = Math.max(10f, Math.min(w, h) * 0.22f);
            bokeh1 = new RadialGradient(0f, 0f, r1, (highlight & 0x00FFFFFF) | 0x5E000000, highlight & 0x00FFFFFF, Shader.TileMode.CLAMP);
            bokeh2 = new RadialGradient(0f, 0f, r2, (primary & 0x00FFFFFF) | 0x4E000000, primary & 0x00FFFFFF, Shader.TileMode.CLAMP);
            bokeh3 = new RadialGradient(0f, 0f, r3, (secondary & 0x00FFFFFF) | 0x4A000000, secondary & 0x00FFFFFF, Shader.TileMode.CLAMP);
        }

        int save = canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint);

        // 3 floating bokeh orbs bobbing with staggered 2600ms phases
        float dy1 = (float) Math.sin((elapsedSec / 2.6f) * Math.PI * 2.0) * 6f * density;
        float dy2 = (float) Math.sin(((elapsedSec + 0.8f) / 2.6f) * Math.PI * 2.0) * 6f * density;
        float dy3 = (float) Math.sin(((elapsedSec + 1.8f) / 2.6f) * Math.PI * 2.0) * 5f * density;
        drawBokeh(canvas, bokeh1, b.left + w * 0.28f, b.top + h * 0.32f + dy1, Math.max(14f, Math.min(w, h) * 0.36f));
        drawBokeh(canvas, bokeh2, b.left + w * 0.62f, b.top + h * 0.68f + dy2, Math.max(18f, Math.min(w, h) * 0.48f));
        drawBokeh(canvas, bokeh3, b.left + w * 0.80f, b.top + h * 0.24f + dy3, Math.max(10f, Math.min(w, h) * 0.22f));
        canvas.restoreToCount(save);

        // Rotating 5000ms border beam matching tricky-robin-67 warm gradient
        float deg = animated ? ((elapsedSec / 5.0f) * 360f) % 360f : 35f;
        beamMatrix.setRotate(deg, b.centerX(), b.centerY());
        beamShader.setLocalMatrix(beamMatrix);
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, beamPaint);
    }

    private void drawBokeh(Canvas canvas, RadialGradient shader, float cx, float cy, float radius) {
        if (shader == null) return;
        int s = canvas.save();
        canvas.translate(cx, cy);
        bokehPaint.setShader(shader);
        canvas.drawCircle(0f, 0f, radius, bokehPaint);
        canvas.restoreToCount(s);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        shaderDirty = true;
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible && animated) ensureAnimator();
        else stopAnimator();
        return changed;
    }

    @Override public void setAlpha(int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        if (drawableAlpha == clamped) return;
        drawableAlpha = clamped;
        int baseBgAlpha = glassMode ? 0x30 : 0xEB;
        bgPaint.setAlpha((baseBgAlpha * clamped + 127) / 255);
        beamPaint.setAlpha(clamped);
        bokehPaint.setAlpha(clamped);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        bgPaint.setColorFilter(colorFilter);
        beamPaint.setColorFilter(colorFilter);
        bokehPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
