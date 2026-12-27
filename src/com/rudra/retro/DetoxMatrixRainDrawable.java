/*
 * From Uiverse.io by bianca-git - https://uiverse.io/bianca-git/smart-lionfish-44
 * MIT License, Copyright (c) whoisyourdeadie (daria), bianca-git (Bianca Wilkinson)
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.animation.LinearInterpolator;

/** Subtle Rainbow Matrix digital rain backdrop for the Phone Companion pairing QR card. */
final class DetoxMatrixRainDrawable extends Drawable {
    private static final String[] GLYPHS = {
            "ア", "イ", "ウ", "エ", "オ", "カ", "キ", "ク", "ケ", "コ",
            "サ", "シ", "ス", "セ", "ソ", "タ", "チ", "ツ", "テ", "ト",
            "A", "B", "C", "D", "E", "F", "G", "H", "0", "1", "2", "3", "7", "9"
    };
    private static final int[] RAINBOW = {
            0xFF45CEFC, 0xFF45FC5A, 0xFFFCED45, 0xFFFCB045, 0xFFFF4545, 0xFFB94FFF
    };
    private static final int COLUMN_COUNT = 9;
    private static final int TRAIL_LENGTH = 5;
    private static final int BASE_BG_ALPHA = 0xDE;

    private final float cornerRadius;
    private final float density;
    private final boolean glassMode;
    private final boolean animated;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float[] speeds = new float[COLUMN_COUNT];
    private final float[] offsets = new float[COLUMN_COUNT];

    private ValueAnimator animator;
    private long startMs;
    private long lastInvalidateMs;
    private float elapsedSec;
    private int cachedW = -1;
    private int cachedH = -1;
    private int cachedLeft = Integer.MIN_VALUE;
    private int cachedTop = Integer.MIN_VALUE;
    private int cachedBottom = Integer.MIN_VALUE;
    private int overallAlpha = 255;

    DetoxMatrixRainDrawable(float cornerRadius, float density) {
        this(cornerRadius, density, false, true);
    }

    DetoxMatrixRainDrawable(float cornerRadius, float density, boolean glassMode, boolean animated) {
        this.cornerRadius = cornerRadius;
        this.density = Math.max(1f, density);
        this.glassMode = glassMode;
        this.animated = animated;
        bgPaint.setColor(glassMode ? android.graphics.Color.TRANSPARENT : ((BASE_BG_ALPHA << 24) | 0x04060A));
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setTextSize((glassMode ? 12f : 13f) * this.density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setAlpha(glassMode ? 82 : 115);

        for (int i = 0; i < COLUMN_COUNT; i++) {
            speeds[i] = 0.22f + ((i * 37) % 19) * 0.014f;
            offsets[i] = ((i * 53) % 100) / 100f;
        }
    }

    private void ensureAnimator() {
        if (!animated || animator != null || getCallback() == null
                || Looper.myLooper() != Looper.getMainLooper()) return;
        startMs = SystemClock.uptimeMillis();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            if (!isVisible() || getCallback() == null) {
                stopAnimator();
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (lastInvalidateMs != 0L && now - lastInvalidateMs < 66L) return;
            lastInvalidateMs = now;
            elapsedSec = (now - startMs) / 1000f;
            invalidateSelf();
        });
        animator.start();
    }

    void stop() {
        stopAnimator();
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
        if (animator == null && isVisible() && getCallback() != null) ensureAnimator();

        int w = b.width();
        int h = b.height();
        if (w != cachedW || h != cachedH || b.left != cachedLeft || b.top != cachedTop || b.bottom != cachedBottom) {
            cachedW = w;
            cachedH = h;
            cachedLeft = b.left;
            cachedTop = b.top;
            cachedBottom = b.bottom;
            rect.set(b);
            textPaint.setShader(new LinearGradient(
                    0f, b.top, 0f, b.bottom, RAINBOW, null, Shader.TileMode.CLAMP));
        }

        if (!glassMode) {
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, bgPaint);
        }

        int save = canvas.save();
        canvas.clipRect(b);

        float pad = Math.min(cornerRadius * 0.45f, w * 0.1f);
        float colStep = Math.max(20f * density, (float) Math.max(1, w - pad * 2f) / COLUMN_COUNT);
        float rowStep = 16f * density;
        float span = h + TRAIL_LENGTH * rowStep;
        float alphaScale = overallAlpha / 255f;
        float maxAlpha = (glassMode ? 82f : 115f) * alphaScale;
        int minGlyphAlpha = Math.round((glassMode ? 14 : 18) * alphaScale);
        float topSafe = b.top + Math.min(rowStep * 0.55f, h * 0.15f);
        float botSafe = b.bottom - Math.min(rowStep * 0.25f, h * 0.1f);

        for (int c = 0; c < COLUMN_COUNT; c++) {
            float x = b.left + pad + colStep * (c + 0.5f);
            if (x > b.right - pad * 0.5f) break;
            float phase = (offsets[c] + elapsedSec * speeds[c]) % 1f;
            float headY = b.top - rowStep + phase * span;
            for (int k = 0; k < TRAIL_LENGTH; k++) {
                float y = headY - k * rowStep;
                if (y < topSafe || y > botSafe) continue;
                int alpha = Math.max(minGlyphAlpha, Math.round(maxAlpha * (1f - (float) k / TRAIL_LENGTH)));
                if (alpha <= 0) continue;
                textPaint.setAlpha(alpha);
                String glyph = GLYPHS[(c * 7 + k * 3) % GLYPHS.length];
                canvas.drawText(glyph, x, y, textPaint);
            }
        }
        canvas.restoreToCount(save);
    }

    @Override public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible) ensureAnimator();
        else stopAnimator();
        return changed;
    }

    @Override public void setAlpha(int alpha) {
        int next = Math.max(0, Math.min(255, alpha));
        if (overallAlpha == next) return;
        overallAlpha = next;
        if (!glassMode) {
            bgPaint.setAlpha((BASE_BG_ALPHA * overallAlpha) / 255);
        }
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        textPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
