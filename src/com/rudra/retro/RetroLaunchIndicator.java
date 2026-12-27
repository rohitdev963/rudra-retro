package com.rudra.retro;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;

/** Playful running-hamster activity indicator shown until the first emulator frame is presented. */
final class RetroLaunchIndicator extends View implements Runnable {
    private static final long FRAME_INTERVAL_MS = 29L;
    private final DetoxHamsterLoaderDrawable hamsterDrawable;
    private float phase;
    private long lastTickMs;
    private boolean running;

    RetroLaunchIndicator(Context context) {
        super(context);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hamsterDrawable = new DetoxHamsterLoaderDrawable();
        hamsterDrawable.setSelfAnimate(false);
    }

    private boolean isWindowActive() {
        return running && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE;
    }

    void setRunning(boolean active) {
        if (running == active) return;
        running = active;
        removeCallbacks(this);
        if (isWindowActive()) {
            lastTickMs = SystemClock.uptimeMillis();
            post(this);
        } else {
            lastTickMs = 0L;
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        hamsterDrawable.setBounds(0, 0, width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;
        hamsterDrawable.draw(canvas);
    }

    @Override public void run() {
        if (!isWindowActive()) {
            lastTickMs = 0L;
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (lastTickMs > 0 && now > lastTickMs && now - lastTickMs < FRAME_INTERVAL_MS) {
            postOnAnimation(this);
            return;
        }
        long delta = lastTickMs > 0 && now > lastTickMs ? Math.min(100L, now - lastTickMs) : FRAME_INTERVAL_MS;
        lastTickMs = now;
        phase = (phase + delta / 1000f) % 1f;
        hamsterDrawable.setPhase(phase);
        invalidate();
        postOnAnimation(this);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncSchedule(visibility == VISIBLE && isWindowActive());
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncSchedule(visibility == VISIBLE && isWindowActive());
    }

    private void syncSchedule(boolean active) {
        removeCallbacks(this);
        if (active) {
            lastTickMs = SystemClock.uptimeMillis();
            post(this);
        } else {
            lastTickMs = 0L;
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isWindowActive()) syncSchedule(true);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(this);
        lastTickMs = 0L;
        super.onDetachedFromWindow();
    }
}
