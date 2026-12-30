package com.rudra.retro;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.animation.PathInterpolator;

/**
 * Modern obsidian glass pill toggle switch adapted to Rudra's #48F0C8 / #00B7FF palette.
 * Supports a silky one-shot 150ms slide + subtle squish transition when motionAllowed is true,
 * settling to 0% idle CPU/GPU. Low-RAM / reduced-motion devices snap instantaneously with zero allocs.
 */
final class DetoxToggleSwitchDrawable extends Drawable {
    private static final long SLIDE_DURATION_MS = 150L;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private static final int TRACK_OFF = 0xE60A1320;
    private static final int TRACK_ON_START = 0xFF00B7FF;
    private static final int TRACK_ON_END = 0xFF48F0C8;
    private static final int TRACK_OFF_BORDER = 0x52CBD5E1;
    private static final int TRACK_ON_BORDER = 0x9948F0C8;
    private static final int ACTIVE_HALO = 0x2648F0C8;
    private static final int SPECULAR_OFF = 0x1EFFFFFF;
    private static final int SPECULAR_ON = 0x55FFFFFF;
    private static final int KNOB_SHADOW = 0x42000000;
    private static final int KNOB_OFF = 0xFFCBD5E1;
    private static final int KNOB_ON = Color.WHITE;

    private int onStartColor = TRACK_ON_START;
    private int onEndColor = TRACK_ON_END;
    private int onBorderColor = TRACK_ON_BORDER;
    private int activeHaloColor = ACTIVE_HALO;

    private final int widthPx;
    private final int heightPx;
    private final float density;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint onTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF haloRect = new RectF();
    private final RectF knobRect = new RectF();

    private LinearGradient onTrackShader;
    private int cachedLeft = Integer.MIN_VALUE;
    private int cachedTop = Integer.MIN_VALUE;
    private int cachedRight = Integer.MIN_VALUE;
    private int cachedBottom = Integer.MIN_VALUE;

    private boolean checked;
    private boolean motionAllowed;
    private float progress; // 0f = off, 1f = on
    private ValueAnimator animator;
    private int alpha = 255;

    DetoxToggleSwitchDrawable(float density, boolean checked) {
        this(density, checked, 0);
    }

    DetoxToggleSwitchDrawable(float density, boolean checked, int accentColor) {
        this.density = Math.max(1f, density);
        this.heightPx = Math.round(24f * this.density);
        this.widthPx = Math.round(44f * this.density);
        this.checked = checked;
        this.progress = checked ? 1f : 0f;
        if (accentColor != 0) setAccentColor(accentColor);
        setBounds(0, 0, widthPx, heightPx);

        trackPaint.setStyle(Paint.Style.FILL);
        onTrackPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, this.density));
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(Math.max(1.2f, 1.5f * this.density));
        specularPaint.setStyle(Paint.Style.STROKE);
        specularPaint.setStrokeWidth(Math.max(0.8f, 0.85f * this.density));
        specularPaint.setStrokeCap(Paint.Cap.ROUND);
        shadowPaint.setStyle(Paint.Style.FILL);
        knobPaint.setStyle(Paint.Style.FILL);
    }

    void setAccentColor(int accent) {
        int rgb = accent & 0x00FFFFFF;
        int r = (accent >> 16) & 0xFF, g = (accent >> 8) & 0xFF, b = accent & 0xFF;
        int deepR = Math.round(r * 0.72f), deepG = Math.round(g * 0.72f), deepB = Math.round(b * 0.72f);
        int nextStart = 0xFF000000 | (deepR << 16) | (deepG << 8) | deepB;
        int nextEnd = 0xFF000000 | rgb;
        if (onStartColor == nextStart && onEndColor == nextEnd) return;
        onStartColor = nextStart;
        onEndColor = nextEnd;
        onBorderColor = 0x99000000 | rgb;
        activeHaloColor = 0x26000000 | rgb;
        onTrackShader = null;
        invalidateSelf();
    }

    void setMotionAllowed(boolean allowed) {
        if (motionAllowed == allowed) return;
        motionAllowed = allowed;
        if (!allowed) {
            cancelAnimator();
            float target = checked ? 1f : 0f;
            if (progress != target) {
                progress = target;
                invalidateSelf();
            }
        }
    }

    boolean isChecked() {
        return checked;
    }

    void setChecked(boolean value) {
        setChecked(value, motionAllowed);
    }

    void setChecked(boolean value, boolean animate) {
        if (checked == value) return;
        checked = value;
        float target = value ? 1f : 0f;
        cancelAnimator();
        if (animate && motionAllowed && Looper.myLooper() == Looper.getMainLooper()) {
            final float start = progress;
            ValueAnimator next = ValueAnimator.ofFloat(start, target);
            next.setDuration(SLIDE_DURATION_MS);
            next.setInterpolator(EASE_OUT);
            next.addUpdateListener(anim -> {
                progress = (Float) anim.getAnimatedValue();
                invalidateSelf();
            });
            next.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                        progress = target;
                        invalidateSelf();
                    }
                }

                @Override public void onAnimationCancel(Animator animation) {
                    if (animator == animation) {
                        animator = null;
                    }
                }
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
            ValueAnimator running = animator;
            animator = null;
            running.cancel();
        }
    }

    private void ensureShaders(Rect b) {
        if (onTrackShader != null
                && cachedLeft == b.left && cachedTop == b.top
                && cachedRight == b.right && cachedBottom == b.bottom) {
            return;
        }
        cachedLeft = b.left;
        cachedTop = b.top;
        cachedRight = b.right;
        cachedBottom = b.bottom;
        onTrackShader = new LinearGradient(
                b.left, b.centerY(), b.right, b.centerY(),
                onStartColor, onEndColor, Shader.TileMode.CLAMP);
        onTrackPaint.setShader(onTrackShader);
    }

    @Override public int getIntrinsicWidth() {
        return widthPx;
    }

    @Override public int getIntrinsicHeight() {
        return heightPx;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        ensureShaders(b);

        float h = b.height();
        float strokeW = borderPaint.getStrokeWidth();
        float haloInset = Math.max(0.5f, 0.75f * density);
        float trackInset = haloInset + strokeW * 0.5f;
        float alphaScale = alpha / 255f;
        float p = Math.max(0f, Math.min(1f, progress));

        trackRect.set(b.left + trackInset, b.top + trackInset, b.right - trackInset, b.bottom - trackInset);
        float radius = trackRect.height() * 0.5f;

        if (p > 0.01f) {
            float haloPad = strokeW * 0.6f;
            haloRect.set(trackRect.left - haloPad, trackRect.top - haloPad,
                    trackRect.right + haloPad, trackRect.bottom + haloPad);
            haloPaint.setColor(withScaledAlpha(activeHaloColor, alphaScale * p));
            canvas.drawRoundRect(haloRect, radius + haloPad, radius + haloPad, haloPaint);
        }

        // Dark obsidian off-track base
        trackPaint.setColor(withScaledAlpha(TRACK_OFF, alphaScale));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        // Theme-synced gradient on-track fill
        if (p > 0.01f) {
            onTrackPaint.setAlpha(Math.max(0, Math.min(255, Math.round(alpha * p))));
            canvas.drawRoundRect(trackRect, radius, radius, onTrackPaint);
        }

        // Crisp hairline rim border
        borderPaint.setColor(withScaledAlpha(lerpColor(TRACK_OFF_BORDER, onBorderColor, p), alphaScale));
        canvas.drawRoundRect(trackRect, radius, radius, borderPaint);

        // Subtle inner top specular catchlight
        float specY = trackRect.top + strokeW + Math.max(0.8f, 0.8f * density);
        float specInsetX = radius * 0.72f;
        if (trackRect.right - specInsetX > trackRect.left + specInsetX) {
            specularPaint.setColor(withScaledAlpha(lerpColor(SPECULAR_OFF, SPECULAR_ON, p), alphaScale));
            canvas.drawLine(trackRect.left + specInsetX, specY, trackRect.right - specInsetX, specY, specularPaint);
        }

        // Sliding pill/circle knob with subtle mid-transition horizontal stretch
        float innerH = trackRect.height();
        float pad = Math.max(2f, innerH * 0.13f);
        float knobR = (innerH - pad * 2f) * 0.5f;
        float knobCy = trackRect.centerY();
        float minCx = trackRect.left + pad + knobR;
        float maxCx = trackRect.right - pad - knobR;
        float knobCx = minCx + (maxCx - minCx) * p;

        // Smooth bell curve peaking at p = 0.5 for tactile stretch (0 at rest!)
        float stretch = 4f * p * (1f - p);
        float knobHalfW = knobR * (1f + stretch * 0.22f);
        float knobHalfH = knobR * (1f - stretch * 0.06f);
        float shadowOffY = Math.max(0.8f, h * 0.045f);

        shadowPaint.setColor(withScaledAlpha(KNOB_SHADOW, alphaScale));
        knobRect.set(knobCx - knobHalfW, knobCy - knobHalfH + shadowOffY,
                knobCx + knobHalfW, knobCy + knobHalfH + shadowOffY);
        canvas.drawRoundRect(knobRect, knobHalfH, knobHalfH, shadowPaint);

        knobPaint.setColor(withScaledAlpha(lerpColor(KNOB_OFF, KNOB_ON, p), alphaScale));
        knobRect.set(knobCx - knobHalfW, knobCy - knobHalfH,
                knobCx + knobHalfW, knobCy + knobHalfH);
        canvas.drawRoundRect(knobRect, knobHalfH, knobHalfH, knobPaint);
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
        trackPaint.setColorFilter(colorFilter);
        onTrackPaint.setColorFilter(colorFilter);
        borderPaint.setColorFilter(colorFilter);
        haloPaint.setColorFilter(colorFilter);
        specularPaint.setColorFilter(colorFilter);
        shadowPaint.setColorFilter(colorFilter);
        knobPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
