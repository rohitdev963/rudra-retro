/*
 * From Uiverse.io by vinodjangid07 - https://uiverse.io/vinodjangid07/quick-moth-22
 * MIT License, Copyright (c) vinodjangid07 (Vinod Jangid)
 *
 * Adapted to a native Android Canvas Drawable (tactile circular console power switch).
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Physical circular power button switch: gunmetal recessed OFF -> icy-cyan LED ON (#97F3FF).
 * Uses pre-allocated radial gradients (smooth 60/120fps, zero heavy blur passes) and keeps
 * the outer halo neatly contained inside its bounds.
 */
final class ConsolePowerSwitchDrawable extends Drawable {
    private static final int FILL_OFF = 0xFF636363;
    private static final int FILL_ON = 0xFF92B4B8;
    private static final int BORDER_OFF = 0xFF7E7E7E;
    private static final int BORDER_ON = 0xFFFFFFFF;
    private static final int ICON_OFF = 0xFF303030;
    private static final int ICON_ON = 0xFFFFFFFF;
    private static final int LED_CYAN = 0xFF97F3FF;
    private static final long ANIM_MS = 180L;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private final float d;
    private final int sizePx;
    private boolean checked;
    private boolean motionAllowed = true;
    private float progress;
    private int alpha = 255;
    private ValueAnimator animator;

    private float cachedCx = -1f, cachedCy = -1f, cachedR = -1f;
    private Shader outerHaloShader;
    private Shader innerGlowShader;
    private Shader offInsetShader;

    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    ConsolePowerSwitchDrawable(float density, boolean checked) {
        this.d = Math.max(1f, density);
        this.sizePx = Math.round(48f * this.d);
        this.checked = checked;
        this.progress = checked ? 1f : 0f;
        setBounds(0, 0, sizePx, sizePx);

        haloPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        innerPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.5f, 1.8f * this.d));

        glyphGlowPaint.setStyle(Paint.Style.STROKE);
        glyphGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphGlowPaint.setStrokeJoin(Paint.Join.ROUND);

        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    void setMotionAllowed(boolean allowed) {
        if (this.motionAllowed == allowed) return;
        this.motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            progress = checked ? 1f : 0f;
            invalidateSelf();
        }
    }

    void setChecked(boolean value) {
        if (checked == value) return;
        checked = value;
        float target = value ? 1f : 0f;
        cancelAnimator();
        if (motionAllowed && Looper.myLooper() == Looper.getMainLooper()) {
            ValueAnimator next = ValueAnimator.ofFloat(progress, target);
            next.setDuration(ANIM_MS);
            next.setInterpolator(EASE_OUT);
            next.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator = next;
            next.start();
        } else {
            progress = target;
            invalidateSelf();
        }
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.cancel();
        }
    }

    @Override public int getIntrinsicWidth() {
        return sizePx;
    }

    @Override public int getIntrinsicHeight() {
        return sizePx;
    }

    private void ensureShaders(float cx, float cy, float outerR, float btnR) {
        if (outerHaloShader != null && cx == cachedCx && cy == cachedCy && outerR == cachedR) return;
        cachedCx = cx;
        cachedCy = cy;
        cachedR = outerR;
        outerHaloShader = new RadialGradient(cx, cy, outerR,
                new int[]{0xC897F3FF, 0x5897F3FF, 0x1897F3FF, 0x0097F3FF},
                new float[]{btnR / outerR * 0.85f, btnR / outerR * 1.02f, 0.82f, 1f},
                Shader.TileMode.CLAMP);
        innerGlowShader = new RadialGradient(cx, cy, btnR,
                new int[]{0x1097F3FF, 0x3897F3FF, 0xAA97F3FF},
                new float[]{0f, 0.68f, 1f},
                Shader.TileMode.CLAMP);
        offInsetShader = new RadialGradient(cx, cy, btnR,
                new int[]{0x00000000, 0x00000000, 0x70020202},
                new float[]{0f, 0.72f, 1f},
                Shader.TileMode.CLAMP);
        haloPaint.setShader(outerHaloShader);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;

        float cx = b.exactCenterX();
        float cy = b.exactCenterY();
        float outerR = Math.min(b.width(), b.height()) * 0.5f;
        float btnR = outerR * 0.70f;
        float aScale = alpha / 255f;
        float p = Math.max(0f, Math.min(1f, progress));

        ensureShaders(cx, cy, outerR, btnR);

        // 1. Icy-cyan outer LED halo when ON
        if (p > 0.01f) {
            haloPaint.setAlpha(Math.round(255f * p * aScale));
            canvas.drawCircle(cx, cy, outerR, haloPaint);
        }

        // 2. Physical button body
        fillPaint.setColor(withScaledAlpha(lerpColor(FILL_OFF, FILL_ON, p), aScale));
        canvas.drawCircle(cx, cy, btnR, fillPaint);

        // 3. Recessed OFF rim shadow / ON inner cyan bloom
        if (p < 0.99f) {
            innerPaint.setShader(offInsetShader);
            innerPaint.setAlpha(Math.round(255f * (1f - p) * aScale));
            canvas.drawCircle(cx, cy, btnR, innerPaint);
        }
        if (p > 0.01f) {
            innerPaint.setShader(innerGlowShader);
            innerPaint.setAlpha(Math.round(255f * p * aScale));
            canvas.drawCircle(cx, cy, btnR, innerPaint);
        }
        innerPaint.setShader(null);

        // 4. Crisp outer bezel border
        borderPaint.setColor(withScaledAlpha(lerpColor(BORDER_OFF, BORDER_ON, p), aScale));
        canvas.drawCircle(cx, cy, btnR - borderPaint.getStrokeWidth() * 0.5f, borderPaint);

        // 5. Power symbol (open circle arc + top vertical stem matching source SVG)
        float gR = btnR * 0.40f;
        float strokeW = Math.max(1.8f, btnR * 0.145f);
        arcRect.set(cx - gR, cy - gR + gR * 0.08f, cx + gR, cy + gR + gR * 0.08f);

        if (p > 0.05f) {
            glyphGlowPaint.setStrokeWidth(strokeW * 2.15f);
            glyphGlowPaint.setColor(withScaledAlpha((0x88 << 24) | (LED_CYAN & 0x00FFFFFF), p * aScale));
            canvas.drawArc(arcRect, -50f, 280f, false, glyphGlowPaint);
            canvas.drawLine(cx, cy - gR * 1.05f, cx, cy - gR * 0.02f, glyphGlowPaint);
        }

        glyphPaint.setStrokeWidth(strokeW);
        glyphPaint.setColor(withScaledAlpha(lerpColor(ICON_OFF, ICON_ON, p), aScale));
        canvas.drawArc(arcRect, -50f, 280f, false, glyphPaint);
        canvas.drawLine(cx, cy - gR * 1.05f, cx, cy - gR * 0.02f, glyphPaint);
    }

    private static int lerpColor(int a, int b, float t) {
        float inv = 1f - t;
        int ca = Math.round(Color.alpha(a) * inv + Color.alpha(b) * t);
        int cr = Math.round(Color.red(a) * inv + Color.red(b) * t);
        int cg = Math.round(Color.green(a) * inv + Color.green(b) * t);
        int cb = Math.round(Color.blue(a) * inv + Color.blue(b) * t);
        return Color.argb(ca, cr, cg, cb);
    }

    private static int withScaledAlpha(int color, float scale) {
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
        haloPaint.setColorFilter(colorFilter);
        fillPaint.setColorFilter(colorFilter);
        innerPaint.setColorFilter(colorFilter);
        borderPaint.setColorFilter(colorFilter);
        glyphGlowPaint.setColorFilter(colorFilter);
        glyphPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
