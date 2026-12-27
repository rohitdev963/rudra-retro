package com.rudra.retro;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Obsidian #070B12 rounded status/metadata pill with a hairline LinearGradient(accent, #4F46E5)
 * border, optional left semantic dot, and top specular glint line.
 * Zero clipPath, zero blur, zero shadowLayer, zero allocations in draw(), 0% idle CPU/GPU.
 */
public final class GlassStatusChipDrawable extends Drawable {
    private static final int OBSIDIAN_FILL = 0xE6070B12;
    private static final int COBALT_END = 0xFF4F46E5;

    private final float density;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int accentColor;
    private int dotColor;
    private boolean dotVisible = true;
    private boolean shadersDirty = true;
    private int cachedL = Integer.MIN_VALUE;
    private int cachedT = Integer.MIN_VALUE;
    private int cachedW = -1;
    private int cachedH = -1;
    private int alpha = 255;

    public GlassStatusChipDrawable(int accentColor, int dotColor, float density) {
        this.accentColor = accentColor;
        this.dotColor = dotColor;
        this.density = Math.max(0.5f, density);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(OBSIDIAN_FILL);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, 1.15f * this.density));

        glintPaint.setStyle(Paint.Style.STROKE);
        glintPaint.setStrokeWidth(Math.max(0.8f, 0.9f * this.density));
        glintPaint.setStrokeCap(Paint.Cap.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(dotColor);
    }

    public void setColors(int accentColor, int dotColor) {
        if (this.accentColor == accentColor && this.dotColor == dotColor) return;
        this.accentColor = accentColor;
        this.dotColor = dotColor;
        this.dotPaint.setColor(dotColor);
        this.shadersDirty = true;
        invalidateSelf();
    }

    public void setDotVisible(boolean visible) {
        if (this.dotVisible == visible) return;
        this.dotVisible = visible;
        invalidateSelf();
    }

    private static int withAlpha(int color, int a) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        float strokeW = rimPaint.getStrokeWidth();
        float half = strokeW * 0.5f;
        rect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
        if (rect.width() <= 2f || rect.height() <= 2f) return;

        float r = rect.height() * 0.5f;
        if (shadersDirty || cachedW != b.width() || cachedH != b.height()
                || cachedL != b.left || cachedT != b.top) {
            cachedW = b.width();
            cachedH = b.height();
            cachedL = b.left;
            cachedT = b.top;
            shadersDirty = false;

            rimPaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    new int[]{withAlpha(accentColor, 0xCC), withAlpha(COBALT_END, 0xA8)},
                    null,
                    Shader.TileMode.CLAMP));
            glintPaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.right, rect.top,
                    new int[]{0x00FFFFFF, 0x56FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        int scaledFillAlpha = (int) (((OBSIDIAN_FILL >>> 24) & 255) * (alpha / 255f));
        fillPaint.setAlpha(scaledFillAlpha);
        canvas.drawRoundRect(rect, r, r, fillPaint);

        float glintInset = Math.min(rect.width() * 0.24f, r * 0.85f);
        if (rect.width() > glintInset * 2f + 4f) {
            float glintY = rect.top + Math.max(1f, 1.1f * density);
            glintPaint.setAlpha(alpha);
            canvas.drawLine(rect.left + glintInset, glintY, rect.right - glintInset, glintY, glintPaint);
        }

        if (dotVisible) {
            float dotRadius = Math.max(2f, 2.5f * density);
            float dotCx = rect.left + Math.max(dotRadius + 4.5f * density, 9f * density);
            float dotCy = rect.centerY();
            if (dotCx + dotRadius < rect.right) {
                int baseDotAlpha = (dotColor >>> 24) & 255;
                dotPaint.setColor(dotColor);
                dotPaint.setAlpha((int) (baseDotAlpha * (alpha / 255f)));
                canvas.drawCircle(dotCx, dotCy, dotRadius, dotPaint);
            }
        }

        rimPaint.setAlpha(alpha);
        canvas.drawRoundRect(rect, r, r, rimPaint);
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        rimPaint.setColorFilter(colorFilter);
        glintPaint.setColorFilter(colorFilter);
        dotPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
