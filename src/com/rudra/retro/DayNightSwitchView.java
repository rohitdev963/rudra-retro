/*
 * From Uiverse.io by Galahhad - https://uiverse.io/Galahhad/strong-squid-82
 * MIT License, Copyright (c) https://youtu.be/S6T6hrc8cQo, Galahhad (Galahad)
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Native hardware-accelerated Canvas adaptation of Uiverse strong-squid-82:
 * day/night sky toggle featuring sun (#ECCA2F) transitioning into cratered moon (#C4C9D1),
 * sliding layered clouds (#F3FDFF / #AACADF), twinkling 4-point SVG stars, translucent
 * halo rings, and exact cubic-bezier(0, -0.02, 0.4, 1.25) spring overshoot motion.
 */
final class DayNightSwitchView extends View {
    interface Listener {
        void onChanged(boolean isNight);
    }

    // CSS aspect ratio: 5.625em x 2.5em
    private static final float BASE_W = 5.625f;
    private static final float BASE_H = 2.5f;

    private static final int SKY_DAY = 0xFF3D7EAE;
    private static final int SKY_NIGHT = 0xFF1D1F2C;
    private static final int SUN_BG = 0xFFECCA2F;
    private static final int MOON_BG = 0xFFC4C9D1;
    private static final int SPOT_COLOR = 0xFF959DB1;
    private static final int CLOUD_FRONT = 0xFFF3FDFF;
    private static final int CLOUD_BACK = 0xFFAACADF;

    // 4-point star centers & radii mapped from the CSS SVG viewBox="0 0 144 55".
    private static final float[][] STARS = {
            {137.0f, 4.35f, 4.1f},
            {35.0f, 23.35f, 4.2f},
            {4.0f, 36.35f, 4.2f},
            {58.0f, 25.35f, 4.1f},
            {85.0f, 25.35f, 4.1f},
            {140.0f, 36.35f, 4.1f},
            {103.0f, 50.35f, 4.1f}
    };

    // Cloud puffs relative to container em coordinates: (cx, cyOffsetFromBottom, radius, isBack).
    private static final float[][] CLOUDS = {
            // Back layer (#AACADF)
            {0.625f, 0.312f, 0.625f, 1f},
            {1.437f, 0.125f, 0.625f, 1f},
            {2.187f, 0.062f, 0.625f, 1f},
            {2.937f, 0.312f, 0.625f, 1f},
            {3.562f, 0.000f, 0.625f, 1f},
            {4.312f, 0.437f, 0.625f, 1f},
            {4.937f, 0.625f, 0.625f, 1f},
            {5.062f, 2.125f, 1.062f, 1f},
            // Front layer (#F3FDFF)
            {0.937f, 0.000f, 0.625f, 0f},
            {1.874f, -0.312f, 0.625f, 0f},
            {2.374f, -0.375f, 0.625f, 0f},
            {3.124f, 0.000f, 0.625f, 0f},
            {3.874f, -0.312f, 0.625f, 0f},
            {4.562f, 0.062f, 0.625f, 0f},
            {5.437f, 0.312f, 0.625f, 0f},
            {5.562f, 1.750f, 1.062f, 0f}
    };

    private final float density;
    private final boolean motionAllowed;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPill = new Path();
    private final Path clipKnob = new Path();
    private final Path starPath = new Path();
    private final RectF rect = new RectF();

    private boolean checkedNight; // true = Night (Moon/Stars), false = Day (Sun/Clouds)
    private float progress;       // 0 = Day, 1 = Night
    private ValueAnimator animator;
    private Listener listener;

    DayNightSwitchView(Context context, boolean initialNight, boolean motionAllowed) {
        super(context);
        this.density = Math.max(0.5f, context.getResources().getDisplayMetrics().density);
        this.checkedNight = initialNight;
        this.progress = initialNight ? 1f : 0f;
        this.motionAllowed = motionAllowed;

        paint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        setClickable(true);
        setFocusable(true);
        setContentDescription(initialNight ? "Backdrop mood: Night" : "Backdrop mood: Day");
        setOnClickListener(v -> toggle());
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    boolean isNight() {
        return checkedNight;
    }

    void toggle() {
        setNight(!checkedNight, true, true);
    }

    void setNight(boolean night, boolean animate, boolean notify) {
        if (this.checkedNight == night && animate) return;
        this.checkedNight = night;
        setContentDescription(night ? "Backdrop mood: Night" : "Backdrop mood: Day");
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        float target = night ? 1f : 0f;
        if (animate && motionAllowed) {
            animator = ValueAnimator.ofFloat(progress, target);
            animator.setDuration(500L);
            animator.setInterpolator(new PathInterpolator(0f, -0.02f, 0.4f, 1.25f));
            animator.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            progress = target;
            invalidate();
        }
        if (notify && listener != null) {
            listener.onChanged(night);
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int defW = Math.round(66f * density);
        int defH = Math.round(defW * (BASE_H / BASE_W));
        int w = resolveSize(defW, widthMeasureSpec);
        int h = resolveSize(defH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float em = Math.min(w / BASE_W, h / BASE_H);
        float pw = BASE_W * em;
        float ph = BASE_H * em;
        float left = (w - pw) * 0.5f;
        float top = (h - ph) * 0.5f;
        float radius = ph * 0.5f;
        float pClamped = Math.max(0f, Math.min(1f, progress));

        rect.set(left, top, left + pw, top + ph);
        clipPill.rewind();
        clipPill.addRoundRect(rect, radius, radius, Path.Direction.CW);

        // Outer soft focus/bevel rim
        if (isFocused()) {
            strokePaint.setColor(0xFFFFFFFF);
            strokePaint.setStrokeWidth(Math.max(1.5f, 1.6f * density));
            canvas.drawRoundRect(rect, radius, radius, strokePaint);
        }

        canvas.save();
        canvas.clipPath(clipPill);

        // Sky backdrop (#3D7EAE Day -> #1D1F2C Night)
        paint.setColor(lerpColor(SKY_DAY, SKY_NIGHT, pClamped));
        canvas.drawRect(rect, paint);

        // Clouds sliding downward as night arrives
        float cloudDrop = progress * 4.062f * em;
        float baseBottom = top + ph + 0.05f * em;
        // Back clouds first
        paint.setColor(CLOUD_BACK);
        for (float[] c : CLOUDS) {
            if (c[3] < 0.5f) continue;
            canvas.drawCircle(left + c[0] * em, baseBottom - c[1] * em + cloudDrop, c[2] * em, paint);
        }
        // Front clouds
        paint.setColor(CLOUD_FRONT);
        for (float[] c : CLOUDS) {
            if (c[3] >= 0.5f) continue;
            canvas.drawCircle(left + c[0] * em, baseBottom - c[1] * em + cloudDrop, c[2] * em, paint);
        }

        // Stars sliding down from top into left/center sky as night arrives
        float starBoxW = 2.75f * em;
        float starBoxH = starBoxW * (55f / 144f);
        float starLeft = left + 0.34f * em;
        float starTargetTop = top + (ph - starBoxH) * 0.5f;
        float starStartTop = top - starBoxH - 0.6f * em;
        float starTop = starStartTop + (starTargetTop - starStartTop) * progress;
        float starScale = starBoxW / 144f;
        paint.setColor(Color.WHITE);
        paint.setAlpha(Math.round(255f * pClamped));
        for (float[] s : STARS) {
            drawFourPointStar(canvas, starLeft + s[0] * starScale, starTop + s[1] * starScale, s[2] * starScale);
        }
        paint.setAlpha(255);

        // Knob + translucent concentric halos sliding left -> right with overshoot
        float knobDia = 2.125f * em;
        float knobR = knobDia * 0.5f;
        float travelStartX = left + (ph - knobDia) * 0.5f + knobR;
        float travelEndX = left + pw - (ph - knobDia) * 0.5f - knobR;
        float cx = travelStartX + (travelEndX - travelStartX) * progress;
        float cy = top + ph * 0.5f;

        // Concentric translucent halo circles matching CSS box-shadows
        paint.setColor(0x19FFFFFF);
        canvas.drawCircle(cx, cy, 1.687f * em + 1.25f * em, paint);
        canvas.drawCircle(cx, cy, 1.687f * em + 0.625f * em, paint);
        canvas.drawCircle(cx, cy, 1.687f * em, paint);

        // Subtle knob drop shadow
        paint.setColor(0x38000000);
        canvas.drawCircle(cx + 0.05f * em, cy + 0.11f * em, knobR, paint);

        // Sun body
        paint.setColor(SUN_BG);
        canvas.drawCircle(cx, cy, knobR, paint);

        // Inner sun rim shading
        strokePaint.setColor(0x88FEFFEF);
        strokePaint.setStrokeWidth(Math.max(1f, 0.07f * em));
        canvas.drawCircle(cx - 0.04f * em, cy - 0.04f * em, knobR - 0.04f * em, strokePaint);

        // Moon sliding in from right inside knob clip
        clipKnob.rewind();
        clipKnob.addCircle(cx, cy, knobR, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipKnob);

        float moonX = cx + (1f - progress) * knobDia;
        paint.setColor(MOON_BG);
        canvas.drawCircle(moonX, cy, knobR, paint);

        // 3 craters (#959DB1) matching CSS positions inside moon
        float mLeft = moonX - knobR;
        float mTop = cy - knobR;
        paint.setColor(SPOT_COLOR);
        canvas.drawCircle(mLeft + (0.312f + 0.375f) * em, mTop + (0.75f + 0.375f) * em, 0.375f * em, paint);
        canvas.drawCircle(mLeft + (1.375f + 0.1875f) * em, mTop + (0.937f + 0.1875f) * em, 0.1875f * em, paint);
        canvas.drawCircle(mLeft + (0.812f + 0.125f) * em, mTop + (0.312f + 0.125f) * em, 0.125f * em, paint);

        canvas.restore(); // end knob clip

        // Subtle top-inner rim shadow inside pill
        strokePaint.setColor(0x3D000000);
        strokePaint.setStrokeWidth(Math.max(1f, 0.11f * em));
        canvas.drawRoundRect(rect, radius, radius, strokePaint);

        canvas.restore(); // end pill clip

        // Subtle outer bottom gloss border
        strokePaint.setColor(0x66FFFFFF);
        strokePaint.setStrokeWidth(Math.max(1f, 0.055f * em));
        canvas.drawRoundRect(rect, radius, radius, strokePaint);
    }

    private void drawFourPointStar(Canvas canvas, float cx, float cy, float r) {
        float inner = r * 0.24f;
        starPath.rewind();
        starPath.moveTo(cx, cy - r);
        starPath.quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + r, cy);
        starPath.quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + r);
        starPath.quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - r, cy);
        starPath.quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - r);
        starPath.close();
        canvas.drawPath(starPath, paint);
    }

    private static int lerpColor(int a, int b, float t) {
        float inv = 1f - t;
        int r = Math.round(Color.red(a) * inv + Color.red(b) * t);
        int g = Math.round(Color.green(a) * inv + Color.green(b) * t);
        int bl = Math.round(Color.blue(a) * inv + Color.blue(b) * t);
        return Color.rgb(r, g, bl);
    }
}
