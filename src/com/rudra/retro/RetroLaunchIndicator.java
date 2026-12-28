package com.rudra.retro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Analogue Pocket / retro arcade stepped 12-segment LED progress bar for ROM & disc staging.
 * Supports determinate percent (0..100) and smooth stepped sweep when indeterminate.
 */
final class RetroLaunchIndicator extends View implements Runnable {
    private static final long FRAME_INTERVAL_MS = 65L;
    private static final int SEGMENTS = 12;
    private final Paint slotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint litPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final RectF seg = new RectF();
    private final float density;
    private int step;
    private int progressPercent = -1;
    private boolean running;

    RetroLaunchIndicator(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        slotPaint.setStyle(Paint.Style.FILL);
        litPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, 1.2f * density));
        borderPaint.setColor(0xFF3A3A48);
    }

    void setProgressPercent(int pct) {
        int clamped = pct < 0 ? -1 : Math.min(100, pct);
        if (progressPercent != clamped) {
            progressPercent = clamped;
            if (clamped < 0 && isWindowActive()) {
                removeCallbacks(this);
                post(this);
            } else if (clamped >= 0) {
                removeCallbacks(this);
            }
            invalidate();
        }
    }

    private boolean isWindowActive() {
        return running && progressPercent < 0 && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
    }

    void setRunning(boolean active) {
        if (running == active) return;
        running = active;
        removeCallbacks(this);
        if (isWindowActive()) post(this);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float barW = Math.min(w, 220f * density);
        float barH = Math.min(h, 22f * density);
        float left = (w - barW) * 0.5f;
        float top = (h - barH) * 0.5f;
        box.set(left, top, left + barW, top + barH);
        float r = 6f * density;
        slotPaint.setColor(0xFF121218);
        canvas.drawRoundRect(box, r, r, slotPaint);
        canvas.drawRoundRect(box, r, r, borderPaint);

        float pad = 4f * density;
        float gap = 3f * density;
        float innerW = barW - pad * 2f - gap * (SEGMENTS - 1);
        float segW = Math.max(1f, innerW / SEGMENTS);
        float segH = barH - pad * 2f;
        int filledCount = progressPercent >= 0 ? Math.round((progressPercent / 100f) * SEGMENTS) : -1;

        for (int i = 0; i < SEGMENTS; i++) {
            float sx = left + pad + i * (segW + gap);
            seg.set(sx, top + pad, sx + segW, top + pad + segH);
            if (filledCount >= 0) {
                litPaint.setColor(i < filledCount ? 0xFFF5F5F7 : 0xFF23232D);
            } else {
                int dist = (i - step + SEGMENTS) % SEGMENTS;
                if (dist == 0) litPaint.setColor(0xFFF5F5F7);
                else if (dist == 1 || dist == SEGMENTS - 1) litPaint.setColor(0x99F5F5F7);
                else if (dist == 2 || dist == SEGMENTS - 2) litPaint.setColor(0x44F5F5F7);
                else litPaint.setColor(0xFF23232D);
            }
            canvas.drawRoundRect(seg, 2.5f * density, 2.5f * density, litPaint);
        }
    }

    @Override public void run() {
        if (!isWindowActive()) return;
        step = (step + 1) % SEGMENTS;
        invalidate();
        postDelayed(this, FRAME_INTERVAL_MS);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        removeCallbacks(this);
        if (visibility == VISIBLE && isWindowActive()) post(this);
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(this);
        if (visibility == VISIBLE && isWindowActive()) post(this);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isWindowActive()) {
            removeCallbacks(this);
            post(this);
        }
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(this);
        super.onDetachedFromWindow();
    }
}
