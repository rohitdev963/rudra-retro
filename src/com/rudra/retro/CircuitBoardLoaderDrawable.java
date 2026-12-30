/*
 * From Uiverse.io by Vosoone - https://uiverse.io/Vosoone/smooth-penguin-53
 * MIT License, Copyright (c) Vosoone (Vosoone)
 *
 * Adapted to a native Android Canvas Drawable (zero WebView overhead).
 */
package com.rudra.retro;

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
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Animated PCB CPU chip loader with 8 color-coded flowing traces.
 * Uses pre-allocated PathMeasure segments (zero allocations per frame) and honors
 * reduced-motion / low-RAM settings cleanly.
 */
final class CircuitBoardLoaderDrawable extends Drawable {
    private static final float VB_W = 800f;
    private static final float VB_H = 500f;
    private static final float DASH_LEN = 40f;
    private static final float DASH_GAP = 400f;
    private static final float DASH_PERIOD = DASH_LEN + DASH_GAP;
    private static final float DASH_START_OFFSET = 438f;
    private static final long FLOW_DURATION_MS = 3000L;
    private static final PathInterpolator FLOW_EASE = new PathInterpolator(0.5f, 0f, 0.9f, 1f);

    private static final int TRACE_BG_COLOR = 0xFF333333;
    private static final int PURPLE = 0xFF9900FF;
    private static final int BLUE = 0xFF00CCFF;
    private static final int YELLOW = 0xFFFFEA00;
    private static final int GREEN = 0xFF00FF15;
    private static final int RED = 0xFFFF3300;

    private static final float[][] TRACE_POINTS = {
            {100, 100, 200, 100, 200, 210, 326, 210},
            {80, 180, 180, 180, 180, 230, 326, 230},
            {60, 260, 150, 260, 150, 250, 326, 250},
            {100, 350, 200, 350, 200, 270, 326, 270},
            {700, 90, 560, 90, 560, 210, 474, 210},
            {740, 160, 580, 160, 580, 230, 474, 230},
            {720, 250, 590, 250, 474, 250},
            {680, 340, 570, 340, 570, 270, 474, 270}
    };
    private static final int[] TRACE_COLORS = {
            PURPLE, BLUE, YELLOW, GREEN, BLUE, GREEN, RED, YELLOW
    };
    private static final float[] TERMINAL_XY = {
            100, 100, 80, 180, 60, 260, 100, 350,
            700, 90, 740, 160, 720, 250, 680, 340
    };
    private static final float[] PIN_YS = {205f, 225f, 245f, 265f};

    private final Path[] traces = new Path[TRACE_POINTS.length];
    private final PathMeasure[] measures = new PathMeasure[TRACE_POINTS.length];
    private final float[] traceLengths = new float[TRACE_POINTS.length];
    private final Path pulsePath = new Path();
    private final RectF chipRect = new RectF(330f, 190f, 470f, 290f);
    private final RectF chipShadowRect = new RectF(326f, 186f, 474f, 294f);
    private final RectF pinRect = new RectF();

    private final Paint traceBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint traceGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint traceCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final String chipLabel;
    private float progress = 0.42f;
    private boolean motionAllowed = true;
    private boolean running;
    private int alpha = 255;
    private ValueAnimator animator;

    CircuitBoardLoaderDrawable() {
        this("Loading");
    }

    CircuitBoardLoaderDrawable(String label) {
        this.chipLabel = (label == null || label.trim().isEmpty()) ? "Loading" : label.trim();

        for (int i = 0; i < TRACE_POINTS.length; i++) {
            Path p = new Path();
            float[] pts = TRACE_POINTS[i];
            p.moveTo(pts[0], pts[1]);
            for (int k = 2; k < pts.length; k += 2) {
                p.lineTo(pts[k], pts[k + 1]);
            }
            traces[i] = p;
            PathMeasure pm = new PathMeasure(p, false);
            measures[i] = pm;
            traceLengths[i] = pm.getLength();
        }

        traceBgPaint.setStyle(Paint.Style.STROKE);
        traceBgPaint.setStrokeWidth(1.8f);
        traceBgPaint.setStrokeCap(Paint.Cap.ROUND);
        traceBgPaint.setStrokeJoin(Paint.Join.ROUND);
        traceBgPaint.setColor(TRACE_BG_COLOR);

        traceGlowPaint.setStyle(Paint.Style.STROKE);
        traceGlowPaint.setStrokeWidth(8.5f);
        traceGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        traceGlowPaint.setStrokeJoin(Paint.Join.ROUND);

        traceCorePaint.setStyle(Paint.Style.STROKE);
        traceCorePaint.setStrokeWidth(2.4f);
        traceCorePaint.setStrokeCap(Paint.Cap.ROUND);
        traceCorePaint.setStrokeJoin(Paint.Join.ROUND);

        chipShadowPaint.setStyle(Paint.Style.FILL);
        chipShadowPaint.setColor(0x88000000);

        chipFillPaint.setStyle(Paint.Style.FILL);
        chipFillPaint.setShader(new LinearGradient(
                0f, 190f, 0f, 290f,
                0xFF2D2D2D, 0xFF0F0F0F, Shader.TileMode.CLAMP));

        chipStrokePaint.setStyle(Paint.Style.STROKE);
        chipStrokePaint.setStrokeWidth(3f);
        chipStrokePaint.setColor(0xFF222222);

        pinFillPaint.setStyle(Paint.Style.FILL);
        pinFillPaint.setShader(new LinearGradient(
                8f, 0f, 0f, 0f,
                new int[]{0xFFBBBBBB, 0xFF888888, 0xFF555555},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));

        pinStrokePaint.setStyle(Paint.Style.STROKE);
        pinStrokePaint.setStrokeWidth(0.6f);
        pinStrokePaint.setColor(0xFF444444);

        textPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        textPaint.setTextSize(22f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setLetterSpacing(0.045f);
        textPaint.setShader(new LinearGradient(
                0f, 224f, 0f, 256f,
                0xFFEEEEEE, 0xFF888888, Shader.TileMode.CLAMP));

        dotFillPaint.setStyle(Paint.Style.FILL);
        dotFillPaint.setColor(Color.BLACK);

        dotRingPaint.setStyle(Paint.Style.STROKE);
        dotRingPaint.setStrokeWidth(1.4f);
        dotRingPaint.setColor(0xFF333333);
    }

    void setMotionAllowed(boolean allowed) {
        if (this.motionAllowed == allowed) return;
        this.motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            progress = 0.42f;
            invalidateSelf();
        } else if (running) {
            ensureAnimator();
        }
    }

    void start() {
        running = true;
        if (!motionAllowed) {
            progress = 0.42f;
            invalidateSelf();
            return;
        }
        ensureAnimator();
    }

    void stop() {
        running = false;
        cancelAnimator();
    }

    private void ensureAnimator() {
        if (animator != null || Looper.myLooper() != Looper.getMainLooper()) return;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        next.setDuration(FLOW_DURATION_MS);
        next.setRepeatCount(ValueAnimator.INFINITE);
        next.setRepeatMode(ValueAnimator.RESTART);
        next.setInterpolator(FLOW_EASE);
        next.addUpdateListener(a -> {
            progress = (Float) a.getAnimatedValue();
            invalidateSelf();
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

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible && running && motionAllowed) ensureAnimator();
        else if (!visible) cancelAnimator();
        return changed;
    }

    @Override public int getIntrinsicWidth() {
        return 320;
    }

    @Override public int getIntrinsicHeight() {
        return 200;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        float scale = Math.min(b.width() / VB_W, b.height() / VB_H);
        float tx = b.exactCenterX() - (VB_W * scale) * 0.5f;
        float ty = b.exactCenterY() - (VB_H * scale) * 0.5f;
        float aScale = alpha / 255f;

        canvas.save();
        canvas.translate(tx, ty);
        canvas.scale(scale, scale);

        // 1. Background PCB traces
        traceBgPaint.setAlpha(Math.round(255 * aScale));
        for (int i = 0; i < traces.length; i++) {
            canvas.drawPath(traces[i], traceBgPaint);
        }

        // 2. Animated glowing pulses flowing inward along each trace toward the chip
        float offset = DASH_START_OFFSET * (1f - progress);
        float segStart = DASH_PERIOD - offset;
        for (int i = 0; i < traces.length; i++) {
            float len = traceLengths[i];
            if (len <= 0f) continue;
            int rgb = TRACE_COLORS[i] & 0x00FFFFFF;
            traceGlowPaint.setColor((Math.round(82 * aScale) << 24) | rgb);
            traceCorePaint.setColor((Math.round(255 * aScale) << 24) | rgb);
            drawWrappedSegment(canvas, measures[i], len, segStart);
            drawWrappedSegment(canvas, measures[i], len, segStart - DASH_PERIOD);
        }

        // 3. Subtle dark drop halo under chip package
        chipShadowPaint.setAlpha(Math.round(140 * aScale));
        canvas.drawRoundRect(chipShadowRect, 23f, 23f, chipShadowPaint);

        // 4. Metallic left & right IC pins
        pinFillPaint.setAlpha(alpha);
        pinStrokePaint.setAlpha(alpha);
        for (float py : PIN_YS) {
            drawPin(canvas, 322f, py);
            drawPin(canvas, 470f, py);
        }

        // 5. IC package body
        chipFillPaint.setAlpha(alpha);
        chipStrokePaint.setAlpha(alpha);
        canvas.drawRoundRect(chipRect, 20f, 20f, chipFillPaint);
        canvas.drawRoundRect(chipRect, 20f, 20f, chipStrokePaint);

        // 6. Metallic gradient "Loading" label centered inside chip
        textPaint.setAlpha(alpha);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = 240f - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(chipLabel, 400f, baseline, textPaint);

        // 7. Terminal solder pads / dots
        dotFillPaint.setAlpha(alpha);
        dotRingPaint.setAlpha(alpha);
        for (int i = 0; i < TERMINAL_XY.length; i += 2) {
            float cx = TERMINAL_XY[i], cy = TERMINAL_XY[i + 1];
            canvas.drawCircle(cx, cy, 5f, dotFillPaint);
            canvas.drawCircle(cx, cy, 5f, dotRingPaint);
        }

        canvas.restore();
    }

    private void drawPin(Canvas canvas, float x, float y) {
        canvas.save();
        canvas.translate(x, y);
        pinRect.set(0f, 0f, 8f, 10f);
        canvas.drawRoundRect(pinRect, 2f, 2f, pinFillPaint);
        canvas.drawRoundRect(pinRect, 2f, 2f, pinStrokePaint);
        canvas.restore();
    }

    private void drawWrappedSegment(Canvas canvas, PathMeasure pm, float len, float rawStart) {
        float a = Math.max(0f, rawStart);
        float z = Math.min(len, rawStart + DASH_LEN);
        if (z <= a) return;
        pulsePath.rewind();
        if (pm.getSegment(a, z, pulsePath, true)) {
            // Soft dual-pass glow (matches CSS drop-shadow smoothly on hardware Canvas)
            canvas.drawPath(pulsePath, traceGlowPaint);
            canvas.drawPath(pulsePath, traceCorePaint);
        }
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        traceBgPaint.setColorFilter(colorFilter);
        traceGlowPaint.setColorFilter(colorFilter);
        traceCorePaint.setColorFilter(colorFilter);
        chipFillPaint.setColorFilter(colorFilter);
        chipStrokePaint.setColorFilter(colorFilter);
        pinFillPaint.setColorFilter(colorFilter);
        pinStrokePaint.setColorFilter(colorFilter);
        textPaint.setColorFilter(colorFilter);
        dotFillPaint.setColorFilter(colorFilter);
        dotRingPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
