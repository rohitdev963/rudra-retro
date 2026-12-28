package com.rudra.retro;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Tactile 3D push-down keycap pill drawable inspired by physical mechanical key switches.
 * Compresses cleanly into its bottom bevel lip when pressed, with zero draw() allocations.
 */
final class TactileKeyDrawable extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lip = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spec = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bodyRect = new RectF();
    private final RectF lipRect = new RectF();
    private final int faceColor;
    private final int lipColor;
    private final int focusedColor;
    private final float density;
    private final float radiusPx;
    private boolean pressed;
    private boolean focused;

    TactileKeyDrawable(int faceColor, int lipColor, int focusedColor, float radiusDp, float density) {
        this.faceColor = faceColor;
        this.lipColor = lipColor;
        this.focusedColor = focusedColor;
        this.density = Math.max(0.5f, density);
        this.radiusPx = radiusDp * this.density;
        fill.setStyle(Paint.Style.FILL);
        lip.setStyle(Paint.Style.FILL);
        spec.setStyle(Paint.Style.STROKE);
        spec.setStrokeWidth(Math.max(1f, 0.9f * this.density));
        spec.setColor(0x66FFFFFF);
    }

    @Override public boolean isStateful() { return true; }

    @Override protected boolean onStateChange(int[] state) {
        boolean p = false, f = false;
        if (state != null) {
            for (int s : state) {
                if (s == android.R.attr.state_pressed) p = true;
                else if (s == android.R.attr.state_focused) f = true;
            }
        }
        if (p != pressed || f != focused) {
            pressed = p;
            focused = f;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float lipDepth = 3.2f * density;
        float travel = pressed ? lipDepth * 0.78f : 0f;
        float r = Math.min(radiusPx, (b.height() - lipDepth) * 0.5f);

        lipRect.set(b.left, b.top + lipDepth, b.right, b.bottom);
        lip.setColor(lipColor);
        canvas.drawRoundRect(lipRect, r, r, lip);

        bodyRect.set(b.left, b.top + travel, b.right, b.bottom - lipDepth + travel);
        fill.setColor(focused ? focusedColor : faceColor);
        canvas.drawRoundRect(bodyRect, r, r, fill);

        // Subtle top inner rim specular gleam
        if (bodyRect.right - r > bodyRect.left + r) {
            canvas.drawLine(bodyRect.left + r, bodyRect.top + 0.8f * density,
                    bodyRect.right - r, bodyRect.top + 0.8f * density, spec);
        }
    }

    @Override public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        lip.setAlpha(alpha);
        spec.setAlpha(Math.round(alpha * 0.4f));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        fill.setColorFilter(colorFilter);
        lip.setColorFilter(colorFilter);
        spec.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
