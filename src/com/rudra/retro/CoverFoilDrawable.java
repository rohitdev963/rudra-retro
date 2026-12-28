package com.rudra.retro;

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
import android.os.SystemClock;

/**
 * One-shot diagonal matte foil shimmer overlay for selected box art.
 * Runs for ~580ms on selection/flip then rests at 0% idle CPU.
 */
final class CoverFoilDrawable extends Drawable {
    private static final long DURATION_MS = 580L;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF rect = new RectF();
    private final float cornerPx;
    private LinearGradient shader;
    private float cachedW = -1f, cachedH = -1f;
    private long startMs = -1L;

    CoverFoilDrawable(float cornerPx) {
        this.cornerPx = cornerPx;
        paint.setStyle(Paint.Style.FILL);
    }

    void trigger() {
        startMs = SystemClock.uptimeMillis();
        invalidateSelf();
    }

    @Override public void draw(Canvas canvas) {
        if (startMs < 0L) return;
        Rect b = getBounds();
        if (b.isEmpty()) return;
        long elapsed = SystemClock.uptimeMillis() - startMs;
        if (elapsed >= DURATION_MS) {
            startMs = -1L;
            return;
        }
        float w = b.width(), h = b.height();
        if (shader == null || cachedW != w || cachedH != h) {
            shader = new LinearGradient(
                    0f, 0f, w * 0.55f, h * 0.55f,
                    new int[]{0x00FFFFFF, 0x16FFFFFF, 0x42FFFFFF, 0x16FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.30f, 0.50f, 0.70f, 1f},
                    Shader.TileMode.CLAMP);
            cachedW = w;
            cachedH = h;
            paint.setShader(shader);
        }
        float t = elapsed / (float) DURATION_MS;
        // Fast ease-out sweep diagonally across the cover
        float eased = 1f - (1f - t) * (1f - t) * (1f - t);
        float shiftX = -w * 0.85f + eased * (w * 2.15f);
        float shiftY = -h * 0.35f + eased * (h * 0.85f);
        matrix.setTranslate(shiftX, shiftY);
        shader.setLocalMatrix(matrix);
        rect.set(b.left, b.top, b.right, b.bottom);
        canvas.drawRoundRect(rect, cornerPx, cornerPx, paint);
        invalidateSelf();
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
    @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
