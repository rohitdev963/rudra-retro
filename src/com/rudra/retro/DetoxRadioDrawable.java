package com.rudra.retro;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Polished glass radio ring with crisp specular inner dot for Detox menu choices (0% idle CPU/GPU). */
final class DetoxRadioDrawable extends Drawable {
    private static final int ACCENT = 0xFF5CE1E6;
    private static final int ACCENT_HALO = 0x2B5CE1E6;
    private static final int RING_UNCHECKED = 0x73C2D6E6;
    private static final int WELL_UNCHECKED = 0x260A1320;
    private static final int WELL_CHECKED = 0x28102838;
    private static final int INNER_GLINT = 0xB8FFFFFF;

    private final int sidePx;
    private final boolean checked;
    private final Paint wellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int alpha = 255;

    DetoxRadioDrawable(float density, boolean checked) {
        float d = Math.max(1f, density);
        this.sidePx = Math.round(20f * d);
        this.checked = checked;
        setBounds(0, 0, sidePx, sidePx);

        wellPaint.setStyle(Paint.Style.FILL);
        wellPaint.setColor(checked ? WELL_CHECKED : WELL_UNCHECKED);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(Math.max(1.5f, 1.7f * d));
        ringPaint.setColor(checked ? ACCENT : RING_UNCHECKED);

        innerRimPaint.setStyle(Paint.Style.STROKE);
        innerRimPaint.setStrokeWidth(Math.max(0.7f, 0.75f * d));
        innerRimPaint.setColor(checked ? 0x55FFFFFF : 0x22FFFFFF);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(ACCENT);

        glintPaint.setStyle(Paint.Style.FILL);
        glintPaint.setColor(INNER_GLINT);

        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setColor(ACCENT_HALO);
    }

    @Override public int getIntrinsicWidth() {
        return sidePx;
    }

    @Override public int getIntrinsicHeight() {
        return sidePx;
    }

    private int scaleAlpha(int baseAlpha) {
        return (baseAlpha * alpha + 127) / 255;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float cx = b.exactCenterX();
        float cy = b.exactCenterY();
        float r = Math.min(b.width(), b.height()) * 0.37f;

        if (checked) {
            canvas.drawCircle(cx, cy, r * 1.28f, haloPaint);
        }
        canvas.drawCircle(cx, cy, r, wellPaint);
        canvas.drawCircle(cx, cy, r, ringPaint);
        canvas.drawCircle(cx, cy, Math.max(0f, r - ringPaint.getStrokeWidth() * 0.6f), innerRimPaint);
        if (checked) {
            float dotR = r * 0.48f;
            canvas.drawCircle(cx, cy, dotR, dotPaint);
            canvas.drawCircle(cx - dotR * 0.28f, cy - dotR * 0.28f, Math.max(0.7f, dotR * 0.26f), glintPaint);
        }
    }

    @Override public void setAlpha(int value) {
        int next = Math.max(0, Math.min(255, value));
        if (alpha == next) return;
        alpha = next;
        wellPaint.setAlpha(scaleAlpha(checked ? 0x28 : 0x26));
        ringPaint.setAlpha(scaleAlpha(checked ? 0xFF : 0x73));
        innerRimPaint.setAlpha(scaleAlpha(checked ? 0x55 : 0x22));
        dotPaint.setAlpha(alpha);
        glintPaint.setAlpha(scaleAlpha(0xB8));
        haloPaint.setAlpha(scaleAlpha(0x2B));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        wellPaint.setColorFilter(colorFilter);
        ringPaint.setColorFilter(colorFilter);
        innerRimPaint.setColorFilter(colorFilter);
        dotPaint.setColorFilter(colorFilter);
        glintPaint.setColorFilter(colorFilter);
        haloPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
