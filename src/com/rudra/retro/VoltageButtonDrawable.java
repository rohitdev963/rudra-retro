/*
 * From Uiverse.io by Pradeepsaranbishnoi - https://uiverse.io/Pradeepsaranbishnoi/dull-mole-49
 * MIT License, Copyright (c) Pradeepsaranbishnoi (Pradeep Saran)
 *
 * Adapted to a native Android Canvas Drawable with subtle idle electric arc flow
 * and press/focus surge for touch phones (zero WebView or blur-filter stutter).
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.LinearInterpolator;

/**
 * Midnight navy (#0D1127) electric voltage pill drawable with bold blue ring (#5978F3),
 * dual crackling gold (#F6DE8D) & cyan (#6BFEFF) perimeter arcs, and flying sparks.
 * Set clipChildren(false) on parent containers so outer arcs & sparks never clip.
 */
final class VoltageButtonDrawable extends Drawable {
    private static final int FILL_IDLE = 0xFF0D1127;
    private static final int FILL_ACTIVE = 0xFF0F1C53;
    private static final int RING_BLUE = 0xFF5978F3;
    private static final int ARC_GOLD = 0xFFF6DE8D;
    private static final int ARC_CYAN = 0xFF6BFEFF;
    private static final long LOOP_MS = 3000L;

    private static final float[] DOT_X_FRAC = {0.20f, 0.55f, 0.80f, 0.30f, 0.65f};
    private static final float[] DOT_DELAY = {0.0f, 0.5f / 3f, 1.0f / 3f, 2.5f / 3f, 1.5f / 3f};
    private static final boolean[] DOT_UP = {true, true, true, false, false};

    private final float d;
    private boolean motionAllowed = true;
    private boolean running;
    private boolean active;
    private float phase = 0.22f;
    private int alpha = 255;
    private ValueAnimator animator;

    private int cachedW = -1, cachedH = -1;
    private final RectF pillRect = new RectF();
    private final Path arcPath1 = new Path();
    private final Path arcPath2 = new Path();
    private final Path segPath = new Path();
    private final PathMeasure pm1 = new PathMeasure();
    private final PathMeasure pm2 = new PathMeasure();
    private float len1, len2;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    VoltageButtonDrawable(float density) {
        this.d = Math.max(0.5f, density);

        fillPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(2f, 2.6f * d));

        arcGlowPaint.setStyle(Paint.Style.STROKE);
        arcGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        arcGlowPaint.setStrokeJoin(Paint.Join.ROUND);

        arcCorePaint.setStyle(Paint.Style.STROKE);
        arcCorePaint.setStrokeCap(Paint.Cap.ROUND);
        arcCorePaint.setStrokeJoin(Paint.Join.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);
    }

    void setMotionAllowed(boolean allowed) {
        if (this.motionAllowed == allowed) return;
        this.motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            phase = 0.22f;
            invalidateSelf();
        } else if (running && isVisible()) {
            ensureAnimator();
        }
    }

    void start() {
        running = true;
        if (!motionAllowed) {
            phase = 0.22f;
            invalidateSelf();
            return;
        }
        if (isVisible()) ensureAnimator();
    }

    void stop() {
        running = false;
        cancelAnimator();
    }

    private void ensureAnimator() {
        if (animator != null || Looper.myLooper() != Looper.getMainLooper()) return;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        next.setDuration(LOOP_MS);
        next.setRepeatCount(ValueAnimator.INFINITE);
        next.setRepeatMode(ValueAnimator.RESTART);
        next.setInterpolator(new LinearInterpolator());
        next.addUpdateListener(a -> {
            phase = (Float) a.getAnimatedValue();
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

    @Override public boolean isStateful() {
        return true;
    }

    @Override protected boolean onStateChange(int[] state) {
        boolean nextActive = false;
        if (state != null) {
            for (int s : state) {
                if (s == android.R.attr.state_pressed || s == android.R.attr.state_focused) {
                    nextActive = true;
                    break;
                }
            }
        }
        if (nextActive != active) {
            active = nextActive;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible && running && motionAllowed) ensureAnimator();
        else if (!visible) cancelAnimator();
        return changed;
    }

    private void ensureArcPaths(Rect b) {
        int w = b.width(), h = b.height();
        if (w == cachedW && h == cachedH && len1 > 0f) return;
        cachedW = w;
        cachedH = h;
        pillRect.set(b.left + 1.3f * d, b.top + 1.3f * d, b.right - 1.3f * d, b.bottom - 1.3f * d);
        buildJitteredLoop(arcPath1, b, 3.2f * d, 2.8f * d, 0.0f, 52);
        buildJitteredLoop(arcPath2, b, 1.8f * d, 2.1f * d, 1.7f, 48);
        pm1.setPath(arcPath1, false);
        pm2.setPath(arcPath2, false);
        len1 = pm1.getLength();
        len2 = pm2.getLength();
    }

    private static void buildJitteredLoop(Path out, Rect b, float padOut, float amp, float seed, int steps) {
        out.reset();
        float l = b.left - padOut;
        float t = b.top - padOut;
        float r = b.right + padOut;
        float bot = b.bottom + padOut;
        float w = Math.max(1f, r - l);
        float h = Math.max(1f, bot - t);
        float rad = h * 0.5f;
        float straight = Math.max(0f, w - h);
        float perim = 2f * straight + (float) (2.0 * Math.PI * rad);
        float cxL = l + rad, cxR = r - rad, cy = t + rad;

        for (int i = 0; i <= steps; i++) {
            float u = (i / (float) steps) * perim;
            float px, py, nx, ny;
            if (u < straight) {
                px = cxL + u; py = t; nx = 0f; ny = -1f;
            } else if (u < straight + Math.PI * rad) {
                float a = -((float) Math.PI * 0.5f) + (u - straight) / rad;
                nx = (float) Math.cos(a); ny = (float) Math.sin(a);
                px = cxR + nx * rad; py = cy + ny * rad;
            } else if (u < 2f * straight + Math.PI * rad) {
                px = cxR - (u - straight - (float) Math.PI * rad); py = bot; nx = 0f; ny = 1f;
            } else {
                float a = ((float) Math.PI * 0.5f) + (u - 2f * straight - (float) Math.PI * rad) / rad;
                nx = (float) Math.cos(a); ny = (float) Math.sin(a);
                px = cxL + nx * rad; py = cy + ny * rad;
            }
            float jitter = (float) (Math.sin(i * 1.9 + seed) * 0.62 + Math.cos(i * 3.7 + seed * 1.4) * 0.38) * amp;
            px += nx * jitter;
            py += ny * jitter;
            if (i == 0) out.moveTo(px, py);
            else out.lineTo(px, py);
        }
        out.close();
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        ensureArcPaths(b);

        float aScale = alpha / 255f;
        float r = pillRect.height() * 0.5f;

        // 1. Midnight pill fill + bold blue voltage ring
        fillPaint.setColor(withAlpha(active ? FILL_ACTIVE : FILL_IDLE, aScale));
        canvas.drawRoundRect(pillRect, r, r, fillPaint);

        ringPaint.setColor(withAlpha(active ? 0xFF7B95FF : RING_BLUE, aScale));
        canvas.drawRoundRect(pillRect, r, r, ringPaint);

        // 2. Dual crackling electric arcs (subtle at rest so mobile feels alive; bright surge on press!)
        float intensity = active ? 1.0f : 0.72f;
        float glowW = (active ? 6.5f : 4.2f) * d;
        float coreW = (active ? 2.1f : 1.55f) * d;
        arcGlowPaint.setStrokeWidth(glowW);
        arcCorePaint.setStrokeWidth(coreW);

        drawArcPulses(canvas, pm1, len1, ARC_GOLD, phase, 0.24f, intensity * aScale);
        drawArcPulses(canvas, pm2, len2, ARC_CYAN, (phase + 0.5f) % 1f, 0.22f, intensity * aScale);

        // 3. Tiny rising/falling voltage sparks along top & bottom edges
        float maxRise = (active ? 18f : 11f) * d;
        float dotMaxAlpha = active ? 0.95f : 0.55f;
        for (int i = 0; i < DOT_X_FRAC.length; i++) {
            float local = (phase + DOT_DELAY[i]) % 1f;
            if (local > 0.14f) continue;
            float t = local / 0.14f;
            float dotAlpha = t < 0.35f ? (t / 0.35f) : (1f - (t - 0.35f) / 0.65f);
            float dy = (DOT_UP[i] ? -1f : 1f) * (maxRise * t);
            float cx = b.left + b.width() * DOT_X_FRAC[i];
            float cy = (DOT_UP[i] ? b.top : b.bottom) + dy;
            float rad = (1.6f + 1.2f * (float) Math.sin(t * Math.PI)) * d;
            dotPaint.setColor(withAlpha(Color.WHITE, dotAlpha * dotMaxAlpha * aScale));
            canvas.drawCircle(cx, cy, rad, dotPaint);
        }
    }

    private void drawArcPulses(Canvas canvas, PathMeasure pm, float len, int color, float p, float frac, float intensity) {
        if (len <= 0f) return;
        float segLen = len * frac;
        int glowColor = ((Math.round(76 * intensity)) << 24) | (color & 0x00FFFFFF);
        int coreColor = ((Math.round(255 * intensity)) << 24) | (color & 0x00FFFFFF);
        arcGlowPaint.setColor(glowColor);
        arcCorePaint.setColor(coreColor);

        // Two evenly spaced crackling arcs around the pill loop for balanced energy
        for (int k = 0; k < 2; k++) {
            float start = ((p + k * 0.5f) % 1f) * len;
            float end = start + segLen;
            if (end <= len) {
                segPath.rewind();
                if (pm.getSegment(start, end, segPath, true)) {
                    canvas.drawPath(segPath, arcGlowPaint);
                    canvas.drawPath(segPath, arcCorePaint);
                }
            } else {
                segPath.rewind();
                if (pm.getSegment(start, len, segPath, true)) {
                    canvas.drawPath(segPath, arcGlowPaint);
                    canvas.drawPath(segPath, arcCorePaint);
                }
                segPath.rewind();
                if (pm.getSegment(0f, end - len, segPath, true)) {
                    canvas.drawPath(segPath, arcGlowPaint);
                    canvas.drawPath(segPath, arcCorePaint);
                }
            }
        }
    }

    private static int withAlpha(int color, float scale) {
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
        fillPaint.setColorFilter(colorFilter);
        ringPaint.setColorFilter(colorFilter);
        arcGlowPaint.setColorFilter(colorFilter);
        arcCorePaint.setColorFilter(colorFilter);
        dotPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
