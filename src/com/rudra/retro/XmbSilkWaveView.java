package com.rudra.retro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Calm PSP/PS3 XMB-inspired translucent silk wave ribbons over OLED matte #0D0D0F,
 * with a restrained ambient glow that smoothly cross-fades to the active console/game accent.
 * Zero per-frame allocations during steady playback and automatic pause when hidden or in-game.
 */
final class XmbSilkWaveView extends View {
    private static final int BASE_COLOR = 0xFF0D0D0F;
    private static final int DAY_BASE_COLOR = 0xFF213E5E;
    private static final int PEARL_COLOR = 0xFFF5F5F7;
    private static final int RIBBON_COUNT = 4;
    private static final int SEGMENTS = 24;

    private static final float[] BASE_Y = {0.42f, 0.56f, 0.69f, 0.81f};
    private static final float[] BASE_Y_PORTRAIT = {0.26f, 0.63f, 0.74f, 0.85f};
    private static final float[] AMP_Y = {0.056f, 0.048f, 0.042f, 0.036f};
    private static final float[] FREQ_1 = {1.15f, 1.42f, 0.96f, 1.65f};
    private static final float[] FREQ_2 = {2.35f, 2.05f, 1.88f, 2.72f};
    private static final float[] SPEED_1 = {0.34f, -0.26f, 0.21f, -0.31f};
    private static final float[] SPEED_2 = {0.19f, 0.29f, -0.17f, 0.24f};
    private static final float[] PHASE_OFFSET = {0.2f, 1.9f, 3.7f, 5.1f};
    private static final float[] PARALLAX_WEIGHT = {0.28f, 0.52f, 0.76f, 1.0f};
    private static final int[] FILL_ALPHA = {0x18, 0x16, 0x1E, 0x26};
    private static final int[] EDGE_ALPHA = {0x22, 0x2E, 0x3C, 0x4C};
    private static final float[] EDGE_WIDTH_DP = {0.9f, 1.0f, 1.15f, 1.3f};
    private static final float[] FILL_ACCENT_MIX = {0.58f, 0.42f, 0.30f, 0.18f};
    private static final float[] EDGE_ACCENT_MIX = {0.55f, 0.38f, 0.28f, 0.20f};

    private final Paint[] ribbonFillPaints = new Paint[RIBBON_COUNT];
    private final Paint[] ribbonEdgePaints = new Paint[RIBBON_COUNT];
    private final Path[] ribbonFillPaths = new Path[RIBBON_COUNT];
    private final Path[] ribbonEdgePaths = new Path[RIBBON_COUNT];
    private final float[] sampleX = new float[SEGMENTS + 1];
    private final float[] sampleY = new float[SEGMENTS + 1];

    private final Paint glowPaintA = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaintB = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float density;
    private final boolean motionAllowed;

    private int viewW;
    private int viewH;
    private float phase = 1.4f;
    private float parallax;
    private float targetParallax;

    private float curR = 0x48;
    private float curG = 0xF0;
    private float curB = 0xC8;
    private float tgtR = 0x48;
    private float tgtG = 0xF0;
    private float tgtB = 0xC8;
    private boolean hasAccent;
    private int lastBuiltColorKey = -1;

    private long lastFrameMs;
    private boolean attached;
    private boolean windowVisible = true;
    private boolean paused;
    private boolean daylightMode;
    private float curDayMix;
    private float tgtDayMix;

    XmbSilkWaveView(Context context, boolean motionAllowed) {
        super(context);
        this.density = Math.max(0.5f, context.getResources().getDisplayMetrics().density);
        this.motionAllowed = motionAllowed;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        for (int i = 0; i < RIBBON_COUNT; i++) {
            Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            fp.setStyle(Paint.Style.FILL);
            fp.setDither(true);
            ribbonFillPaints[i] = fp;

            Paint ep = new Paint(Paint.ANTI_ALIAS_FLAG);
            ep.setStyle(Paint.Style.STROKE);
            ep.setStrokeWidth(Math.max(1f, EDGE_WIDTH_DP[i] * density));
            ep.setStrokeCap(Paint.Cap.ROUND);
            ep.setStrokeJoin(Paint.Join.ROUND);
            ribbonEdgePaints[i] = ep;

            ribbonFillPaths[i] = new Path();
            ribbonEdgePaths[i] = new Path();
        }
        glowPaintA.setStyle(Paint.Style.FILL);
        glowPaintA.setDither(true);
        glowPaintB.setStyle(Paint.Style.FILL);
        glowPaintB.setDither(true);
        sheenPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setDither(true);
    }

    void setAccentColor(int argb) {
        int r = Color.red(argb);
        int g = Color.green(argb);
        int b = Color.blue(argb);
        // Keep overly dark covers legible on matte OLED backgrounds.
        float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        if (lum < 72f) {
            float boost = (72f - lum) * 0.65f;
            r = Math.min(255, Math.round(r + boost));
            g = Math.min(255, Math.round(g + boost));
            b = Math.min(255, Math.round(b + boost));
        }
        tgtR = r;
        tgtG = g;
        tgtB = b;
        if (!hasAccent) {
            hasAccent = true;
            curR = r;
            curG = g;
            curB = b;
            lastBuiltColorKey = -1;
            rebuildShadersIfNeeded();
        }
        if (!motionAllowed) {
            curR = tgtR;
            curG = tgtG;
            curB = tgtB;
            lastBuiltColorKey = -1;
            rebuildShadersIfNeeded();
            invalidate();
        } else if (isRunning()) {
            postInvalidateOnAnimation();
        } else {
            curR = tgtR;
            curG = tgtG;
            curB = tgtB;
            lastBuiltColorKey = -1;
            rebuildShadersIfNeeded();
            invalidate();
        }
    }

    void setParallaxFraction(float fraction) {
        targetParallax = Math.max(-1f, Math.min(1f, fraction));
        if (!motionAllowed) {
            parallax = targetParallax;
            invalidate();
        }
    }

    void setDaylightMode(boolean daylight) {
        if (this.daylightMode == daylight) return;
        this.daylightMode = daylight;
        tgtDayMix = daylight ? 1f : 0f;
        lastBuiltColorKey = -1;
        if (!motionAllowed) {
            curDayMix = tgtDayMix;
            rebuildShadersIfNeeded();
            invalidate();
        } else {
            postInvalidateOnAnimation();
        }
    }

    void setPaused(boolean paused) {
        if (this.paused == paused) return;
        this.paused = paused;
        if (!paused && isRunning()) {
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    private boolean isRunning() {
        return attached && windowVisible && !paused && motionAllowed;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        windowVisible = getWindowVisibility() == View.VISIBLE;
        if (isRunning()) {
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = visibility == View.VISIBLE;
        if (isRunning()) {
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        viewW = w;
        viewH = h;
        lastBuiltColorKey = -1;
        rebuildShadersIfNeeded();
    }

    private void rebuildShadersIfNeeded() {
        if (viewW <= 0 || viewH <= 0) return;
        int qr = (Math.round(curR) >> 1) << 1;
        int qg = (Math.round(curG) >> 1) << 1;
        int qb = (Math.round(curB) >> 1) << 1;
        int qd = Math.round(curDayMix * 16f);
        int key = (qd << 24) | (qr << 16) | (qg << 8) | qb;
        if (key == lastBuiltColorKey) return;
        lastBuiltColorKey = key;

        int accentRgb = Color.rgb(qr, qg, qb);
        int secondaryRgb = blendRgb(accentRgb, 0xFF6B7AA1, 0.55f);

        float radiusA = Math.max(viewW, viewH) * 0.72f;
        glowPaintA.setShader(new RadialGradient(
                0f, 0f, radiusA,
                new int[]{withAlpha(accentRgb, 0x20), withAlpha(accentRgb, 0x0F), withAlpha(accentRgb, 0x05), 0x00000000},
                new float[]{0f, 0.34f, 0.68f, 1f},
                Shader.TileMode.CLAMP));

        float radiusB = Math.max(viewW, viewH) * 0.62f;
        glowPaintB.setShader(new RadialGradient(
                0f, 0f, radiusB,
                new int[]{withAlpha(secondaryRgb, 0x18), withAlpha(secondaryRgb, 0x0A), withAlpha(secondaryRgb, 0x03), 0x00000000},
                new float[]{0f, 0.36f, 0.70f, 1f},
                Shader.TileMode.CLAMP));

        sheenPaint.setShader(new LinearGradient(
                0f, 0f, 0f, viewH * (0.34f + 0.14f * curDayMix),
                new int[]{withAlpha(blendRgb(PEARL_COLOR, 0xFFCBE8FF, curDayMix), Math.round(0x0C + 0x20 * curDayMix)), 0x00000000},
                null,
                Shader.TileMode.CLAMP));

        float[] baseArr = viewH > viewW ? BASE_Y_PORTRAIT : BASE_Y;
        for (int i = 0; i < RIBBON_COUNT; i++) {
            int fillTint = blendRgb(PEARL_COLOR, accentRgb, FILL_ACCENT_MIX[i] * (1f - 0.35f * curDayMix));
            int edgeTint = blendRgb(PEARL_COLOR, accentRgb, EDGE_ACCENT_MIX[i] * (1f - 0.35f * curDayMix));
            int fAlpha = Math.round(FILL_ALPHA[i] * (1f + 0.45f * curDayMix));
            int eAlpha = Math.round(EDGE_ALPHA[i] * (1f + 0.35f * curDayMix));
            float topY = viewH * Math.max(0f, baseArr[i] - AMP_Y[i] * 1.45f);
            float botY = viewH * Math.min(1f, baseArr[i] + 0.34f);
            ribbonFillPaints[i].setShader(new LinearGradient(
                    0f, topY, 0f, botY,
                    new int[]{withAlpha(fillTint, fAlpha), withAlpha(fillTint, fAlpha / 3), 0x00000000},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP));
            ribbonEdgePaints[i].setColor(withAlpha(edgeTint, eAlpha));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        if (viewW <= 0 || viewH <= 0) return;

        long now = SystemClock.uptimeMillis();
        if (isRunning()) {
            float dt = lastFrameMs == 0L ? 0.016f : Math.min(0.05f, Math.max(0f, (now - lastFrameMs) / 1000f));
            lastFrameMs = now;
            phase += dt;
            float lerpColor = Math.min(1f, dt * 2.4f);
            curR += (tgtR - curR) * lerpColor;
            curG += (tgtG - curG) * lerpColor;
            curB += (tgtB - curB) * lerpColor;
            float lerpParallax = Math.min(1f, dt * 3.8f);
            parallax += (targetParallax - parallax) * lerpParallax;
            curDayMix += (tgtDayMix - curDayMix) * Math.min(1f, dt * 3.6f);
        } else if (Math.abs(tgtDayMix - curDayMix) > 0.005f) {
            curDayMix = tgtDayMix;
        }
        rebuildShadersIfNeeded();

        // Base matte OLED Night (#0D0D0F) <-> twilight Daylight (#213E5E)
        canvas.drawColor(blendRgb(BASE_COLOR, DAY_BASE_COLOR, curDayMix));

        // Subtle drifting ambient radial glow (whisper of Aurora mood behind silk waves)
        float gAx = viewW * (0.76f + 0.10f * (float) Math.sin(phase * 0.14f));
        float gAy = viewH * (0.24f + 0.09f * (float) Math.cos(phase * 0.11f));
        canvas.save();
        canvas.translate(gAx, gAy);
        canvas.drawCircle(0f, 0f, Math.max(viewW, viewH) * 0.68f, glowPaintA);
        canvas.restore();

        float gBx = viewW * (0.20f + 0.11f * (float) Math.cos(phase * 0.10f + 1.2f));
        float gBy = viewH * (0.76f + 0.08f * (float) Math.sin(phase * 0.13f + 0.6f));
        canvas.save();
        canvas.translate(gBx, gBy);
        canvas.drawCircle(0f, 0f, Math.max(viewW, viewH) * 0.58f, glowPaintB);
        canvas.restore();

        // Faint top satin sheen
        canvas.drawRect(0f, 0f, viewW, viewH * 0.34f, sheenPaint);

        // 4 overlapping PSP / PS3 XMB silk ribbons
        float spanStart = -viewW * 0.08f;
        float spanWidth = viewW * 1.16f;
        float twoPi = (float) (Math.PI * 2.0);
        float[] baseArr = viewH > viewW ? BASE_Y_PORTRAIT : BASE_Y;
        for (int i = 0; i < RIBBON_COUNT; i++) {
            float baseY = viewH * baseArr[i];
            float amp = viewH * AMP_Y[i];
            float p1 = phase * SPEED_1[i] + PHASE_OFFSET[i] + parallax * 0.48f * PARALLAX_WEIGHT[i];
            float p2 = phase * SPEED_2[i] - PHASE_OFFSET[i] * 0.65f + parallax * 0.25f * PARALLAX_WEIGHT[i];

            for (int s = 0; s <= SEGMENTS; s++) {
                float u = s / (float) SEGMENTS;
                float x = spanStart + u * spanWidth;
                float w1 = (float) Math.sin(u * twoPi * FREQ_1[i] + p1);
                float w2 = (float) Math.sin(u * twoPi * FREQ_2[i] + p2);
                // Gentle breath envelope keeps ribbons sleek across narrow portrait and wide landscape.
                float y = baseY + amp * (w1 * 0.72f + w2 * 0.28f) + (u - 0.5f) * viewH * 0.045f * (i % 2 == 0 ? 1f : -1f);
                sampleX[s] = x;
                sampleY[s] = y;
            }

            Path edge = ribbonEdgePaths[i];
            Path fill = ribbonFillPaths[i];
            edge.rewind();
            fill.rewind();

            edge.moveTo(sampleX[0], sampleY[0]);
            fill.moveTo(sampleX[0], sampleY[0]);
            for (int s = 0; s < SEGMENTS; s++) {
                float midX = (sampleX[s] + sampleX[s + 1]) * 0.5f;
                float midY = (sampleY[s] + sampleY[s + 1]) * 0.5f;
                edge.quadTo(sampleX[s], sampleY[s], midX, midY);
                fill.quadTo(sampleX[s], sampleY[s], midX, midY);
            }
            edge.lineTo(sampleX[SEGMENTS], sampleY[SEGMENTS]);
            fill.lineTo(sampleX[SEGMENTS], sampleY[SEGMENTS]);
            fill.lineTo(spanStart + spanWidth, viewH);
            fill.lineTo(spanStart, viewH);
            fill.close();

            canvas.drawPath(fill, ribbonFillPaints[i]);
            canvas.drawPath(edge, ribbonEdgePaints[i]);
        }

        if (isRunning()) {
            postInvalidateOnAnimation();
        }
    }

    private static int withAlpha(int rgb, int alpha) {
        return (rgb & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }

    private static int blendRgb(int c1, int c2, float ratio) {
        float t = Math.max(0f, Math.min(1f, ratio));
        float inv = 1f - t;
        int r = Math.round(Color.red(c1) * inv + Color.red(c2) * t);
        int g = Math.round(Color.green(c1) * inv + Color.green(c2) * t);
        int b = Math.round(Color.blue(c1) * inv + Color.blue(c2) * t);
        return Color.rgb(r, g, b);
    }
}
