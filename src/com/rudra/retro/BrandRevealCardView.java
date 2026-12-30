/*
 * From Uiverse.io by Smit-Prajapati - https://uiverse.io/Smit-Prajapati/spicy-rat-83
 * MIT License, Copyright (c) Smit-Prajapati (Smit Prajapati)
 *
 * Adapted to a native Android Canvas View for Rudra Retro (auto-play + tap-to-replay).
 */
package com.rudra.retro;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Luxury dark-slate (#243137) and brushed-gold (#BD9F67) Rudra Retro brand reveal card.
 * Plays automatically once when attached and replays on tap; honors reduced-motion settings.
 */
final class BrandRevealCardView extends View {
    private static final int BG_SLATE = 0xFF243137;
    private static final int GOLD = 0xFFBD9F67;
    private static final long REVEAL_MS = 1200L;
    private static final PathInterpolator EASE_IN_OUT = new PathInterpolator(0.42f, 0f, 0.58f, 1f);

    private final float d;
    private final String versionLabel;
    private final String footerTag;
    private final boolean motionAllowed;
    private final Bitmap iconBmp;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerHairlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wordmarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF frameRect = new RectF();
    private final RectF iconRect = new RectF();
    private final RectF footerBgRect = new RectF();
    private final RectF trailRect = new RectF();
    private final Rect textBounds = new Rect();
    private final Rect iconSrc = new Rect();

    private Shader trailShader;
    private float cachedTrailW = -1f;
    private float progress = 1f;
    private ValueAnimator animator;

    BrandRevealCardView(Context context, String versionText, String footerText, boolean motionAllowed) {
        super(context);
        this.d = context.getResources().getDisplayMetrics().density;
        this.versionLabel = (versionText == null || versionText.trim().isEmpty()) ? "v1.4.0" : versionText.trim();
        this.footerTag = (footerText == null || footerText.trim().isEmpty()) ? "BYO ROMS · CONSOLE OS" : footerText.trim();
        this.motionAllowed = motionAllowed;
        this.progress = motionAllowed ? 0f : 1f;

        Bitmap loaded = null;
        int iconId = context.getResources().getIdentifier("detox_app_icon", "drawable", context.getPackageName());
        if (iconId != 0) {
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inScaled = false;
                loaded = BitmapFactory.decodeResource(context.getResources(), iconId, opts);
            } catch (RuntimeException ignored) {}
        }
        this.iconBmp = loaded;
        if (loaded != null) iconSrc.set(0, 0, loaded.getWidth(), loaded.getHeight());

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(BG_SLATE);

        outerHairlinePaint.setStyle(Paint.Style.STROKE);
        outerHairlinePaint.setStrokeWidth(Math.max(1f, 0.9f * d));
        outerHairlinePaint.setColor(0x28BD9F67);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1.5f, 1.8f * d));
        borderPaint.setColor(GOLD);

        wordmarkPaint.setStyle(Paint.Style.STROKE);
        wordmarkPaint.setStrokeWidth(Math.max(1.1f, 1.15f * d));
        wordmarkPaint.setColor(GOLD);
        wordmarkPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        wordmarkPaint.setTextSize(17.5f * d);
        wordmarkPaint.setLetterSpacing(0.08f);
        wordmarkPaint.setTextAlign(Paint.Align.LEFT);

        subPaint.setStyle(Paint.Style.FILL);
        subPaint.setColor(GOLD);
        subPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subPaint.setTextSize(10.5f * d);
        subPaint.setTextAlign(Paint.Align.CENTER);

        footerBgPaint.setStyle(Paint.Style.FILL);
        footerBgPaint.setColor(BG_SLATE);

        footerTextPaint.setStyle(Paint.Style.FILL);
        footerTextPaint.setColor(GOLD);
        footerTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        footerTextPaint.setTextSize(8f * d);
        footerTextPaint.setTextAlign(Paint.Align.CENTER);

        iconRimPaint.setStyle(Paint.Style.STROKE);
        iconRimPaint.setStrokeWidth(Math.max(1f, 1.2f * d));
        iconRimPaint.setColor(GOLD);

        iconFillPaint.setStyle(Paint.Style.FILL);
        iconFillPaint.setColor(GOLD);

        setClickable(true);
        setFocusable(true);
        setContentDescription("Rudra Retro " + this.versionLabel + ". Tap to replay reveal animation.");
        setOnClickListener(v -> replay());
    }

    void replay() {
        if (!motionAllowed) {
            progress = 1f;
            invalidate();
            return;
        }
        cancelAnimator();
        progress = 0f;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        next.setDuration(REVEAL_MS);
        next.setInterpolator(EASE_IN_OUT);
        next.addUpdateListener(a -> {
            progress = (Float) a.getAnimatedValue();
            invalidate();
        });
        animator = next;
        next.start();
    }

    private void cancelAnimator() {
        if (animator != null) {
            ValueAnimator old = animator;
            animator = null;
            old.cancel();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (motionAllowed) post(this::replay);
    }

    @Override protected void onDetachedFromWindow() {
        cancelAnimator();
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int desiredH = Math.round(148f * d);
        int h = resolveSize(desiredH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0f || h <= 0f) return;

        // Phase timelines (mirroring CSS 0.5s frame, 1.0s logo sweep, 0.5s+0.5s text tracking)
        float borderP = clamp01(progress / 0.45f);
        float revealP = clamp01(progress / 0.80f);
        float subP = clamp01((progress - 0.42f) / 0.50f);
        float trailP = (progress < 0.05f || progress > 0.85f) ? 0f
                : (progress < 0.30f ? (progress - 0.05f) / 0.25f
                : (progress < 0.65f ? 1f : 1f - (progress - 0.65f) / 0.20f));

        float cardRadius = lerp(12f * d, 10f * d, borderP);
        cardRect.set(0f, 0f, w, h);
        canvas.drawRoundRect(cardRect, cardRadius, cardRadius, bgPaint);
        canvas.drawRoundRect(cardRect, cardRadius, cardRadius, outerHairlinePaint);

        // Clip inside rounded slate card
        canvas.save();
        float inset = lerp(0f, 12f * d, borderP);
        float rotDeg = lerp(10f, 0f, borderP);
        frameRect.set(inset, inset, w - inset, h - inset);
        borderPaint.setAlpha(Math.round(255f * borderP));
        canvas.save();
        canvas.rotate(rotDeg, w * 0.5f, h * 0.5f);
        canvas.drawRoundRect(frameRect, 4f * d, 4f * d, borderPaint);
        canvas.restore();

        // Center brand lockup: icon + sliding gold-outlined "RUDRA RETRO" wordmark
        float iconSize = 32f * d;
        float gap = 10f * d;
        String wordmark = "RUDRA RETRO";
        float fullWordW = wordmarkPaint.measureText(wordmark);
        float totalW = iconSize + gap + fullWordW;
        float shownW = lerp(iconSize, totalW, revealP);
        float startX = (w - shownW) * 0.5f;
        float centerY = h * 0.44f;

        canvas.save();
        canvas.clipRect(startX - 2f * d, centerY - iconSize, startX + shownW + 2f * d, centerY + iconSize);

        // Brand icon (Analogue Pocket mark inside crisp gold border)
        iconRect.set(startX, centerY - iconSize * 0.5f, startX + iconSize, centerY + iconSize * 0.5f);
        if (iconBmp != null && !iconBmp.isRecycled()) {
            canvas.drawBitmap(iconBmp, iconSrc, iconRect, null);
        } else {
            canvas.drawRoundRect(iconRect, 6f * d, 6f * d, iconFillPaint);
        }
        canvas.drawRoundRect(iconRect, 6f * d, 6f * d, iconRimPaint);

        // Outlined brushed-gold wordmark revealed behind scanning edge
        Paint.FontMetrics wfm = wordmarkPaint.getFontMetrics();
        float wordBaseline = centerY - (wfm.ascent + wfm.descent) * 0.5f;
        canvas.drawText(wordmark, startX + iconSize + gap, wordBaseline, wordmarkPaint);

        // Trailing vertical gold sweep bar along the right reveal edge
        if (trailP > 0.01f) {
            float trailW = Math.max(18f * d, shownW * 0.24f);
            if (trailShader == null || Math.abs(cachedTrailW - trailW) > 0.5f) {
                cachedTrailW = trailW;
                trailShader = new LinearGradient(0f, 0f, trailW, 0f,
                        0x00BD9F67, GOLD, Shader.TileMode.CLAMP);
                trailPaint.setShader(trailShader);
            }
            float trailX = startX + shownW - trailW;
            trailPaint.setAlpha(Math.round(180f * trailP));
            canvas.save();
            canvas.translate(trailX, centerY - iconSize * 0.55f);
            trailRect.set(0f, 0f, trailW, iconSize * 1.1f);
            canvas.drawRect(trailRect, trailPaint);
            canvas.restore();
        }
        canvas.restore();

        // Version sublabel with expanding letter-spacing (mirroring .logo-bottom-text)
        subPaint.setAlpha(Math.round(230f * subP));
        subPaint.setLetterSpacing(lerp(0.06f, 0.34f, subP));
        canvas.drawText(versionLabel, w * 0.5f, centerY + 34f * d, subPaint);

        // Bottom cutout tag sitting directly over the inner gold border line
        if (borderP > 0.25f) {
            float fAlpha = clamp01((borderP - 0.25f) / 0.75f);
            footerTextPaint.setLetterSpacing(lerp(0.30f, 0.16f, borderP));
            footerTextPaint.getTextBounds(footerTag, 0, footerTag.length(), textBounds);
            float fPadX = 8f * d;
            float fW = footerTextPaint.measureText(footerTag) + fPadX * 2f;
            float fCenterY = h - inset;
            footerBgRect.set(w * 0.5f - fW * 0.5f, fCenterY - 8f * d, w * 0.5f + fW * 0.5f, fCenterY + 8f * d);
            footerBgPaint.setAlpha(Math.round(255f * fAlpha));
            canvas.drawRect(footerBgRect, footerBgPaint);
            footerTextPaint.setAlpha(Math.round(240f * fAlpha));
            Paint.FontMetrics ffm = footerTextPaint.getFontMetrics();
            canvas.drawText(footerTag, w * 0.5f, fCenterY - (ffm.ascent + ffm.descent) * 0.5f, footerTextPaint);
        }

        canvas.restore();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
