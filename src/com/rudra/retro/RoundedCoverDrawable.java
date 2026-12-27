package com.rudra.retro;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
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

/** Single-pass GPU rounded cover drawable (zero ViewOutlineProvider RenderTargets) with un-zoomed backdrop fit. */
final class RoundedCoverDrawable extends Drawable {
    private Bitmap bitmap;
    private final float radiusPx;
    private final boolean neutralVignette;
    private final boolean backdropFit;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF boundsF = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private BitmapShader shader;
    private LinearGradient vignetteShader;
    private int lastBitmapW, lastBitmapH;

    RoundedCoverDrawable(Bitmap bitmap, float radiusPx, int alpha255, boolean neutralVignette) {
        this(bitmap, radiusPx, alpha255, neutralVignette, false);
    }

    RoundedCoverDrawable(Bitmap bitmap, float radiusPx, int alpha255, boolean neutralVignette, boolean backdropFit) {
        this.radiusPx = radiusPx;
        this.neutralVignette = neutralVignette;
        this.backdropFit = backdropFit;
        paint.setAlpha(Math.max(0, Math.min(255, alpha255)));
        setBitmap(bitmap);
    }

    void setBitmap(Bitmap next) {
        if (this.bitmap == next && shader != null) return;
        this.bitmap = next;
        if (next != null && !next.isRecycled()) {
            shader = new BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            paint.setShader(shader);
            lastBitmapW = next.getWidth();
            lastBitmapH = next.getHeight();
            updateShaderMatrix();
        } else {
            shader = null;
            paint.setShader(null);
            lastBitmapW = 0;
            lastBitmapH = 0;
        }
        invalidateSelf();
    }

    private void updateShaderMatrix() {
        if (shader == null || bitmap == null || bitmap.isRecycled()) return;
        float bw = lastBitmapW > 0 ? lastBitmapW : bitmap.getWidth();
        float bh = lastBitmapH > 0 ? lastBitmapH : bitmap.getHeight();
        float vw = boundsF.width(), vh = boundsF.height();
        if (bw <= 0 || bh <= 0 || vw <= 0 || vh <= 0) return;

        float scale = Math.max(vw / bw, vh / bh);
        float dx = boundsF.left + (vw - bw * scale) * 0.5f;
        float dy = boundsF.top + (vh - bh * scale) * (backdropFit ? 0.22f : 0.5f);
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(dx, dy);
        shader.setLocalMatrix(shaderMatrix);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        boundsF.set(bounds);
        updateShaderMatrix();
        if (neutralVignette && boundsF.height() > 0) {
            vignetteShader = new LinearGradient(0f, boundsF.top, 0f, boundsF.bottom,
                    new int[]{0x76080A0E, 0x52080A0E, 0x92080A0E},
                    new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
            vignettePaint.setShader(vignetteShader);
        }
    }

    @Override public void draw(Canvas canvas) {
        if (shader == null || bitmap == null || bitmap.isRecycled()) return;
        canvas.drawRoundRect(boundsF, radiusPx, radiusPx, paint);
        if (neutralVignette && vignetteShader != null) {
            canvas.drawRoundRect(boundsF, radiusPx, radiusPx, vignettePaint);
        }
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return -1; }
    @Override public int getIntrinsicHeight() { return -1; }
}
