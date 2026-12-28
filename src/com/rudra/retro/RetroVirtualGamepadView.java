package com.rudra.retro;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Delta / Analogue Pocket-inspired matte physical multi-touch gamepad overlay for landscape mobile play.
 * Automatically docks controls into side bezels at 4:3 / original aspect ratios so gameplay stays unobstructed.
 * Uses libretro joypad masks matching native/retro/frontend.c exactly (NES A/B swap handled per core).
 */
final class RetroVirtualGamepadView extends View {
    interface Listener {
        void onPadMaskChanged(int mask);
        void onMenuRequested();
        void onControlsVisibilityChanged(boolean visible);
    }

    // Exact bit indices from native/retro/frontend.c map_joypad_bit()
    private static final int BIT_SELECT = 2;
    private static final int BIT_START = 3;
    private static final int BIT_UP = 4;
    private static final int BIT_DOWN = 5;
    private static final int BIT_LEFT = 6;
    private static final int BIT_RIGHT = 7;
    private static final int BIT_L1 = 10;
    private static final int BIT_R1 = 11;
    private static final int BIT_L2 = 12;
    private static final int BIT_R2 = 13;

    private static final float SIN_22_5 = 0.38268343f;
    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.23f, 1f, 0.32f, 1f);

    private static final int FACE_SOUTH = 0;
    private static final int FACE_EAST = 1;
    private static final int FACE_WEST = 2;
    private static final int FACE_NORTH = 3;

    private final Listener listener;
    private final float density;

    // Pre-allocated drawing tools (zero allocations inside onDraw / onTouchEvent)
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dpadBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint[] faceBodyPaints = {
            new Paint(Paint.ANTI_ALIAS_FLAG),
            new Paint(Paint.ANTI_ALIAS_FLAG),
            new Paint(Paint.ANTI_ALIAS_FLAG),
            new Paint(Paint.ANTI_ALIAS_FLAG)
    };
    private final Paint pillBodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();
    private final Path chevronPath = new Path();
    private final Path dpadCrossPath = new Path();

    // Core layout descriptors
    private String platform = "NES";
    private boolean hasDiamond;
    private boolean hasShoulders;
    private boolean hasTriggers;
    private final float[] faceX = new float[4];
    private final float[] faceY = new float[4];
    private final int[] faceBit = new int[4];
    private final String[] faceLabel = {"B", "A", "Y", "X"};
    private final int[] faceTopRgb = {0x9E3642, 0x9E3642, 0x3F3F48, 0x3F3F48};
    private final int[] faceBotRgb = {0x691F29, 0x691F29, 0x26262C, 0x26262C};
    private final int[] faceLegendRgb = {0xF3ECEE, 0xF3ECEE, 0xEAEAEF, 0xEAEAEF};
    private String labelL1 = "L", labelR1 = "R", labelL2 = "L2", labelR2 = "R2";
    private String labelSelect = "SELECT", labelStart = "START";

    // Display framing
    private boolean fillScreen = false;
    private float targetAspect = 4f / 3f;
    private boolean hasWideBezels = true;
    private int accentColor = 0xFFF5F5F7;

    // Cached geometry
    private int safeLeft, safeTop, safeRight, safeBottom;
    private float dpadCx, dpadCy, dpadRadius, dpadGrabRadius;
    private float dpadArmHalfW, dpadArmLen;
    private float faceBtnRadius;
    private float selectTiltDeg = -14f;
    private final RectF rectL1 = new RectF(), hitL1 = new RectF();
    private final RectF rectR1 = new RectF(), hitR1 = new RectF();
    private final RectF rectL2 = new RectF(), hitL2 = new RectF();
    private final RectF rectR2 = new RectF(), hitR2 = new RectF();
    private final RectF rectSelect = new RectF(), hitSelect = new RectF();
    private final RectF rectStart = new RectF(), hitStart = new RectF();
    private final RectF rectToggle = new RectF(), hitToggle = new RectF();
    private final RectF rectMenu = new RectF(), hitMenu = new RectF();

    // Visibility state
    private boolean controlsVisible = true;
    private float controlsAlpha = 1f;
    private ValueAnimator visibilityAnimator;

    // Input tracking state
    private int currentMask;
    private int lastDpadMask;
    private int lastEmittedMask;
    private int dpadPointerId = MotionEvent.INVALID_POINTER_ID;
    private int togglePointerId = MotionEvent.INVALID_POINTER_ID;
    private int menuPointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean togglePressed;
    private boolean menuPressed;

    RetroVirtualGamepadView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        setFocusable(false);
        setFocusableInTouchMode(false);
        setSoundEffectsEnabled(false);
        setWillNotDraw(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        fillPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, 0.9f * density));
        specPaint.setStyle(Paint.Style.STROKE);
        specPaint.setStrokeWidth(Math.max(1f, 1.0f * density));
        specPaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);

        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(Math.max(1.3f, 1.55f * density));
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        setPlatform("NES");
    }

    private float dp(float v) {
        return v * density;
    }

    void setAccentColor(int color) {
        // Keep physical matte hardware neutral; retain setter for API compatibility.
        this.accentColor = (color & 0x00FFFFFF) | 0xFF000000;
    }

    void setGameArea(boolean fillScreen, float aspectRatio) {
        float clamped = Math.max(0.5f, Math.min(2.2f, aspectRatio));
        if (this.fillScreen == fillScreen && Math.abs(this.targetAspect - clamped) < 0.005f) return;
        this.fillScreen = fillScreen;
        this.targetAspect = clamped;
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    void setPlatform(String name) {
        String clean = (name == null || name.isEmpty()) ? "NES" : name;
        this.platform = clean;
        applyPlatformLabels();
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    private void applyPlatformLabels() {
        boolean nes = "NES".equals(platform);
        boolean ps1 = "PlayStation".equals(platform);
        boolean snes = "SNES".equals(platform);
        boolean gba = "GBA".equals(platform);
        boolean gb = "GB".equals(platform) || "GBC".equals(platform);
        boolean genesis = "Genesis".equals(platform) || "Sega CD".equals(platform);
        boolean sms = "Master System".equals(platform) || "SG-1000".equals(platform);
        boolean arcade = RetroEmulators.isArcadePlatform(platform);

        hasDiamond = ps1 || snes || genesis || arcade;
        hasShoulders = ps1 || snes || gba || genesis || arcade;
        hasTriggers = ps1;

        labelSelect = arcade ? "COIN" : (genesis ? "MODE" : "SELECT");
        labelStart = "START";

        if (nes) {
            // native/retro/frontend.c maps A -> bit 0 and B -> bit 1 specifically for nes_core.
            faceBit[FACE_SOUTH] = 1;
            faceBit[FACE_EAST] = 0;
            faceBit[FACE_WEST] = -1;
            faceBit[FACE_NORTH] = -1;
            faceLabel[FACE_SOUTH] = "B";
            faceLabel[FACE_EAST] = "A";
            setFaceColor(FACE_SOUTH, 0x9E3440, 0x671D26, 0xF3ECEE);
            setFaceColor(FACE_EAST, 0x9E3440, 0x671D26, 0xF3ECEE);
        } else if (ps1) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "×";
            faceLabel[FACE_EAST] = "○";
            faceLabel[FACE_WEST] = "□";
            faceLabel[FACE_NORTH] = "△";
            setFaceColor(FACE_SOUTH, 0x383842, 0x1F1F26, 0xA8BCE0);
            setFaceColor(FACE_EAST, 0x383842, 0x1F1F26, 0xE0A2AB);
            setFaceColor(FACE_WEST, 0x383842, 0x1F1F26, 0xCEAFDF);
            setFaceColor(FACE_NORTH, 0x383842, 0x1F1F26, 0x9ACDBB);
            labelL1 = "L1"; labelR1 = "R1"; labelL2 = "L2"; labelR2 = "R2";
        } else if (snes) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "B";
            faceLabel[FACE_EAST] = "A";
            faceLabel[FACE_WEST] = "Y";
            faceLabel[FACE_NORTH] = "X";
            setFaceColor(FACE_SOUTH, 0x63558C, 0x3D325D, 0xF2EFF7);
            setFaceColor(FACE_EAST, 0x63558C, 0x3D325D, 0xF2EFF7);
            setFaceColor(FACE_WEST, 0x454552, 0x292932, 0xDCDCE6);
            setFaceColor(FACE_NORTH, 0x454552, 0x292932, 0xDCDCE6);
            labelL1 = "L"; labelR1 = "R";
        } else if (genesis) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "B";
            faceLabel[FACE_EAST] = "C";
            faceLabel[FACE_WEST] = "A";
            faceLabel[FACE_NORTH] = "Y";
            setFaceColor(FACE_SOUTH, 0x3C3C46, 0x222229, 0xEFEFF2);
            setFaceColor(FACE_EAST, 0x9F6434, 0x673D1E, 0xF5EFE8);
            setFaceColor(FACE_WEST, 0x3C3C46, 0x222229, 0xEFEFF2);
            setFaceColor(FACE_NORTH, 0x3C3C46, 0x222229, 0xEFEFF2);
            labelL1 = "X"; labelR1 = "Z";
        } else if (arcade) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "LK";
            faceLabel[FACE_EAST] = "MK";
            faceLabel[FACE_WEST] = "LP";
            faceLabel[FACE_NORTH] = "MP";
            setFaceColor(FACE_SOUTH, 0x3C3C46, 0x222229, 0xEFEFF2);
            setFaceColor(FACE_EAST, 0x9E3440, 0x671D26, 0xF3ECEE);
            setFaceColor(FACE_WEST, 0x9F6434, 0x673D1E, 0xF5EFE8);
            setFaceColor(FACE_NORTH, 0x3C3C46, 0x222229, 0xEFEFF2);
            labelL1 = "HP"; labelR1 = "HK";
        } else if (gb) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = -1;
            faceBit[FACE_NORTH] = -1;
            faceLabel[FACE_SOUTH] = "B";
            faceLabel[FACE_EAST] = "A";
            setFaceColor(FACE_SOUTH, 0x87324C, 0x561D30, 0xF3ECF0);
            setFaceColor(FACE_EAST, 0x87324C, 0x561D30, 0xF3ECF0);
        } else {
            // GBA, SMS, GG, SG-1000
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = -1;
            faceBit[FACE_NORTH] = -1;
            faceLabel[FACE_SOUTH] = sms ? "1" : "B";
            faceLabel[FACE_EAST] = sms ? "2" : "A";
            setFaceColor(FACE_SOUTH, 0x41414B, 0x26262E, 0xF0F0F4);
            setFaceColor(FACE_EAST, 0x41414B, 0x26262E, 0xF0F0F4);
            labelL1 = "L"; labelR1 = "R";
        }
    }

    private void setFaceColor(int idx, int topRgb, int botRgb, int legendRgb) {
        faceTopRgb[idx] = topRgb;
        faceBotRgb[idx] = botRgb;
        faceLegendRgb[idx] = legendRgb;
    }

    void setSafeInsets(int left, int top, int right, int bottom) {
        int l = Math.max(0, left), t = Math.max(0, top), r = Math.max(0, right), b = Math.max(0, bottom);
        if (l == safeLeft && t == safeTop && r == safeRight && b == safeBottom) return;
        safeLeft = l; safeTop = t; safeRight = r; safeBottom = b;
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    boolean areControlsVisible() {
        return controlsVisible;
    }

    boolean hasWideBezels() {
        return hasWideBezels;
    }

    void setControlsVisible(boolean visible, boolean animate) {
        if (controlsVisible == visible && visibilityAnimator == null) return;
        boolean changed = controlsVisible != visible;
        controlsVisible = visible;
        if (!visible) {
            resetPadButtonsOnly();
        }
        if (visibilityAnimator != null) {
            visibilityAnimator.cancel();
            visibilityAnimator = null;
        }
        float target = visible ? 1f : 0f;
        if (!animate || Math.abs(controlsAlpha - target) < 0.01f) {
            controlsAlpha = target;
            invalidate();
        } else {
            visibilityAnimator = ValueAnimator.ofFloat(controlsAlpha, target);
            visibilityAnimator.setDuration(155L);
            visibilityAnimator.setInterpolator(EASE_OUT);
            visibilityAnimator.addUpdateListener(anim -> {
                controlsAlpha = (Float) anim.getAnimatedValue();
                invalidate();
            });
            visibilityAnimator.start();
        }
        if (changed && listener != null) {
            listener.onControlsVisibilityChanged(visible);
        }
    }

    void resetInputState() {
        togglePointerId = MotionEvent.INVALID_POINTER_ID;
        menuPointerId = MotionEvent.INVALID_POINTER_ID;
        togglePressed = false;
        menuPressed = false;
        resetPadButtonsOnly();
    }

    private void resetPadButtonsOnly() {
        dpadPointerId = MotionEvent.INVALID_POINTER_ID;
        boolean hadMask = currentMask != 0 || lastEmittedMask != 0 || lastDpadMask != 0;
        currentMask = 0;
        lastDpadMask = 0;
        if (hadMask) {
            lastEmittedMask = 0;
            if (listener != null) listener.onPadMaskChanged(0);
            invalidate();
        }
    }

    private void cancelVisibilityFade() {
        if (visibilityAnimator != null) {
            visibilityAnimator.cancel();
            visibilityAnimator = null;
            controlsAlpha = controlsVisible ? 1f : 0f;
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeLayout(w, h);
    }

    @Override protected void onDetachedFromWindow() {
        cancelVisibilityFade();
        resetInputState();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            resetInputState();
        }
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private void computeLayout(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float availH = Math.max(dp(240), h - safeTop - safeBottom);
        float topPad = dp(10);

        float gameW = fillScreen ? w : Math.min(w, h * targetAspect);
        float bezelW = Math.max(0f, (w - gameW) * 0.5f);
        hasWideBezels = !fillScreen && bezelW >= dp(112);

        float leftUsable = hasWideBezels ? Math.max(dp(100), bezelW - safeLeft) : dp(156);
        float rightUsable = hasWideBezels ? Math.max(dp(100), bezelW - safeRight) : dp(156);
        float minBezelUsable = Math.min(leftUsable, rightUsable);
        float edgePad = dp(14);

        if (hasWideBezels) {
            dpadRadius = clamp(Math.min(availH * 0.185f, minBezelUsable * 0.43f), dp(48), dp(72));
            dpadCx = safeLeft + leftUsable * 0.5f;
            dpadCy = h - safeBottom - dp(56) - dpadRadius;
        } else {
            dpadRadius = clamp(availH * 0.18f, dp(52), dp(70));
            dpadCx = safeLeft + edgePad + dpadRadius;
            dpadCy = h - safeBottom - dp(16) - dpadRadius;
        }
        dpadGrabRadius = dpadRadius * 1.38f;
        dpadArmHalfW = dpadRadius * 0.295f;
        dpadArmLen = dpadRadius * 0.90f;
        buildUnifiedCrossPath(dpadCx, dpadCy, dpadArmHalfW, dpadArmLen, dp(6.5f));

        // Cache matte shaders (zero allocations inside onDraw)
        int bodyAlpha = hasWideBezels ? 0xFF : 0xD2;
        dpadBodyPaint.setStyle(Paint.Style.FILL);
        dpadBodyPaint.setShader(new LinearGradient(
                0f, dpadCy - dpadArmLen, 0f, dpadCy + dpadArmLen,
                withRgbAlpha(0x32323A, bodyAlpha), withRgbAlpha(0x1B1B20, bodyAlpha), Shader.TileMode.CLAMP));

        dimplePaint.setStyle(Paint.Style.FILL);
        dimplePaint.setShader(new LinearGradient(
                0f, dpadCy - dpadArmHalfW * 0.72f, 0f, dpadCy + dpadArmHalfW * 0.72f,
                withRgbAlpha(0x151519, bodyAlpha), withRgbAlpha(0x28282F, bodyAlpha), Shader.TileMode.CLAMP));

        float faceCx = hasWideBezels ? (w - safeRight - rightUsable * 0.5f) : (w - safeRight - edgePad - dpadRadius);
        float faceCy = dpadCy;
        if (hasDiamond) {
            float spread = dpadRadius * 0.61f;
            faceBtnRadius = dpadRadius * 0.355f;
            faceX[FACE_SOUTH] = faceCx;
            faceY[FACE_SOUTH] = faceCy + spread;
            faceX[FACE_EAST] = faceCx + spread;
            faceY[FACE_EAST] = faceCy;
            faceX[FACE_WEST] = faceCx - spread;
            faceY[FACE_WEST] = faceCy;
            faceX[FACE_NORTH] = faceCx;
            faceY[FACE_NORTH] = faceCy - spread;
        } else {
            float dx = dpadRadius * 0.43f;
            float dy = dpadRadius * 0.25f;
            faceBtnRadius = dpadRadius * 0.415f;
            faceX[FACE_SOUTH] = faceCx - dx;
            faceY[FACE_SOUTH] = faceCy + dy;
            faceX[FACE_EAST] = faceCx + dx;
            faceY[FACE_EAST] = faceCy - dy;
            faceX[FACE_WEST] = -1000f;
            faceY[FACE_WEST] = -1000f;
            faceX[FACE_NORTH] = -1000f;
            faceY[FACE_NORTH] = -1000f;
        }
        int faceCount = hasDiamond ? 4 : 2;
        for (int i = 0; i < faceCount; i++) {
            faceBodyPaints[i].setStyle(Paint.Style.FILL);
            faceBodyPaints[i].setShader(new LinearGradient(
                    0f, faceY[i] - faceBtnRadius, 0f, faceY[i] + faceBtnRadius,
                    withRgbAlpha(faceTopRgb[i], bodyAlpha), withRgbAlpha(faceBotRgb[i], bodyAlpha),
                    Shader.TileMode.CLAMP));
        }

        // Top bezel corner icons: PAD toggle (top-left) and MENU (top-right)
        float chromeH = dp(28);
        float toggleW = dp(48);
        float menuW = dp(44);
        rectToggle.set(safeLeft + edgePad, safeTop + topPad, safeLeft + edgePad + toggleW, safeTop + topPad + chromeH);
        rectMenu.set(w - safeRight - edgePad - menuW, safeTop + topPad, w - safeRight - edgePad, safeTop + topPad + chromeH);
        float hitBottomChrome = rectToggle.top + dp(36);
        hitToggle.set(Math.max(0f, rectToggle.left - dp(10)), 0f, rectToggle.right + dp(12), hitBottomChrome);
        hitMenu.set(rectMenu.left - dp(12), 0f, w, hitBottomChrome);

        // Shoulder triggers directly beneath top corner pills
        float shoulderW = hasWideBezels
                ? clamp(minBezelUsable * 0.72f, dp(72), dp(104))
                : clamp(dpadRadius * 1.24f, dp(68), dp(92));
        float shoulderH = dp(30);
        float shoulderTop = safeTop + dp(48);
        float l1Left = hasWideBezels ? (dpadCx - shoulderW * 0.5f) : (safeLeft + edgePad);
        float r1Right = hasWideBezels ? (faceCx + shoulderW * 0.5f) : (w - safeRight - edgePad);
        rectL1.set(l1Left, shoulderTop, l1Left + shoulderW, shoulderTop + shoulderH);
        hitL1.set(rectL1.left - dp(8), shoulderTop - dp(6), rectL1.right + dp(8), rectL1.bottom + (hasTriggers ? dp(4) : dp(10)));

        rectR1.set(r1Right - shoulderW, shoulderTop, r1Right, shoulderTop + shoulderH);
        hitR1.set(rectR1.left - dp(8), shoulderTop - dp(6), rectR1.right + dp(8), rectR1.bottom + (hasTriggers ? dp(4) : dp(10)));

        float trigTop = rectL1.bottom + dp(8);
        float trigW = shoulderW * 0.88f;
        float l2Left = hasWideBezels ? (dpadCx - trigW * 0.5f) : rectL1.left;
        float r2Right = hasWideBezels ? (faceCx + trigW * 0.5f) : rectR1.right;
        rectL2.set(l2Left, trigTop, l2Left + trigW, trigTop + dp(26));
        hitL2.set(rectL2.left - dp(8), rectL2.top - dp(4), rectL2.right + dp(8), rectL2.bottom + dp(10));

        rectR2.set(r2Right - trigW, trigTop, r2Right, trigTop + dp(26));
        hitR2.set(rectR2.left - dp(8), rectR2.top - dp(4), rectR2.right + dp(8), rectR2.bottom + dp(10));

        // Classic angled matte rubber SELECT / START pills inside bottom dark bezels
        float pillW = dp(58);
        float pillH = dp(19);
        if (hasWideBezels) {
            selectTiltDeg = -14f;
            float pillCy = h - safeBottom - dp(25);
            rectSelect.set(dpadCx - pillW * 0.5f, pillCy - pillH * 0.5f, dpadCx + pillW * 0.5f, pillCy + pillH * 0.5f);
            rectStart.set(faceCx - pillW * 0.5f, pillCy - pillH * 0.5f, faceCx + pillW * 0.5f, pillCy + pillH * 0.5f);
            hitSelect.set(rectSelect.left - dp(12), pillCy - dp(22), rectSelect.right + dp(12), h);
            hitStart.set(rectStart.left - dp(12), pillCy - dp(22), rectStart.right + dp(12), h);
        } else {
            selectTiltDeg = 0f;
            float pillBottom = h - safeBottom - dp(14);
            float selLeft = dpadCx + dpadRadius + dp(14);
            float staRight = faceCx - dpadRadius - dp(14);
            rectSelect.set(selLeft, pillBottom - pillH, selLeft + pillW, pillBottom);
            rectStart.set(staRight - pillW, pillBottom - pillH, staRight, pillBottom);
            hitSelect.set(rectSelect.left - dp(8), pillBottom - dp(44), rectSelect.right + dp(8), h);
            hitStart.set(rectStart.left - dp(8), pillBottom - dp(44), rectStart.right + dp(8), h);
        }

        pillBodyPaint.setStyle(Paint.Style.FILL);
        pillBodyPaint.setShader(new LinearGradient(
                0f, rectSelect.top, 0f, rectSelect.bottom,
                withRgbAlpha(0x34343C, bodyAlpha), withRgbAlpha(0x1E1E24, bodyAlpha),
                Shader.TileMode.CLAMP));
    }

    /** Builds a single seamless 12-vertex rounded cross silhouette with zero internal overlap seams. */
    private void buildUnifiedCrossPath(float cx, float cy, float hw, float len, float r) {
        dpadCrossPath.reset();
        float cr = Math.min(r, hw * 0.65f);
        // Start top arm left-top corner, trace clockwise
        dpadCrossPath.moveTo(cx - hw + cr, cy - len);
        dpadCrossPath.lineTo(cx + hw - cr, cy - len);
        dpadCrossPath.quadTo(cx + hw, cy - len, cx + hw, cy - len + cr);
        dpadCrossPath.lineTo(cx + hw, cy - hw);
        dpadCrossPath.lineTo(cx + len - cr, cy - hw);
        dpadCrossPath.quadTo(cx + len, cy - hw, cx + len, cy - hw + cr);
        dpadCrossPath.lineTo(cx + len, cy + hw - cr);
        dpadCrossPath.quadTo(cx + len, cy + hw, cx + len - cr, cy + hw);
        dpadCrossPath.lineTo(cx + hw, cy + hw);
        dpadCrossPath.lineTo(cx + hw, cy + len - cr);
        dpadCrossPath.quadTo(cx + hw, cy + len, cx + hw - cr, cy + len);
        dpadCrossPath.lineTo(cx - hw + cr, cy + len);
        dpadCrossPath.quadTo(cx - hw, cy + len, cx - hw, cy + len - cr);
        dpadCrossPath.lineTo(cx - hw, cy + hw);
        dpadCrossPath.lineTo(cx - len + cr, cy + hw);
        dpadCrossPath.quadTo(cx - len, cy + hw, cx - len, cy + hw - cr);
        dpadCrossPath.lineTo(cx - len, cy - hw + cr);
        dpadCrossPath.quadTo(cx - len, cy - hw, cx - len + cr, cy - hw);
        dpadCrossPath.lineTo(cx - hw, cy - hw);
        dpadCrossPath.lineTo(cx - hw, cy - len + cr);
        dpadCrossPath.quadTo(cx - hw, cy - len, cx - hw + cr, cy - len);
        dpadCrossPath.close();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (getVisibility() != VISIBLE) return false;
        int action = event.getActionMasked();
        int actionIndex = event.getActionIndex();
        int actionPointerId = event.getPointerId(actionIndex);

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = event.getX(actionIndex);
            float y = event.getY(actionIndex);
            if (hitToggle.contains(x, y)) {
                togglePointerId = actionPointerId;
                togglePressed = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (hitMenu.contains(x, y)) {
                menuPointerId = actionPointerId;
                menuPressed = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (!controlsVisible) {
                return false;
            }
            cancelVisibilityFade();
            float dx = x - dpadCx;
            float dy = y - dpadCy;
            if (dpadPointerId == MotionEvent.INVALID_POINTER_ID && (dx * dx + dy * dy) <= dpadGrabRadius * dpadGrabRadius) {
                dpadPointerId = actionPointerId;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (togglePointerId != MotionEvent.INVALID_POINTER_ID) {
                int idx = event.findPointerIndex(togglePointerId);
                togglePressed = idx >= 0 && hitToggle.contains(event.getX(idx), event.getY(idx));
            }
            if (menuPointerId != MotionEvent.INVALID_POINTER_ID) {
                int idx = event.findPointerIndex(menuPointerId);
                menuPressed = idx >= 0 && hitMenu.contains(event.getX(idx), event.getY(idx));
            }
            if (!controlsVisible && togglePointerId == MotionEvent.INVALID_POINTER_ID && menuPointerId == MotionEvent.INVALID_POINTER_ID) {
                return false;
            }
        } else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
            if (actionPointerId == togglePointerId) {
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                boolean fire = togglePressed && hitToggle.contains(x, y);
                togglePointerId = MotionEvent.INVALID_POINTER_ID;
                togglePressed = false;
                if (fire) {
                    setControlsVisible(!controlsVisible, true);
                }
                invalidate();
            }
            if (actionPointerId == menuPointerId) {
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                boolean fire = menuPressed && hitMenu.contains(x, y);
                menuPointerId = MotionEvent.INVALID_POINTER_ID;
                menuPressed = false;
                if (fire && listener != null) {
                    resetInputState();
                    listener.onMenuRequested();
                    return true;
                }
                invalidate();
            }
            if (actionPointerId == dpadPointerId) {
                dpadPointerId = MotionEvent.INVALID_POINTER_ID;
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            resetInputState();
            return true;
        }

        if (!controlsVisible) {
            boolean ownsChrome = togglePointerId != MotionEvent.INVALID_POINTER_ID
                    || menuPointerId != MotionEvent.INVALID_POINTER_ID
                    || action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_POINTER_UP;
            if (ownsChrome) invalidate();
            return ownsChrome;
        }

        int skipIdx = (action == MotionEvent.ACTION_POINTER_UP) ? actionIndex : -1;
        boolean clearAll = (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL);
        int newDpad = 0;
        int newButtons = 0;
        boolean ownsAnyPointer = togglePointerId != MotionEvent.INVALID_POINTER_ID
                || menuPointerId != MotionEvent.INVALID_POINTER_ID;

        if (!clearAll) {
            int count = event.getPointerCount();
            float faceHitSq = (faceBtnRadius * 1.15f) * (faceBtnRadius * 1.15f);
            for (int i = 0; i < count; i++) {
                if (i == skipIdx) continue;
                int pid = event.getPointerId(i);
                if (pid == togglePointerId || pid == menuPointerId) continue;
                float x = event.getX(i);
                float y = event.getY(i);

                if (pid == dpadPointerId) {
                    newDpad |= resolveDpadMask(x - dpadCx, y - dpadCy);
                    ownsAnyPointer = true;
                    continue;
                }

                // Face buttons (supports thumb roll & simultaneous diagonal chords)
                boolean hitFace = false;
                int faceCount = hasDiamond ? 4 : 2;
                for (int b = 0; b < faceCount; b++) {
                    int bit = faceBit[b];
                    if (bit < 0) continue;
                    float fx = x - faceX[b];
                    float fy = y - faceY[b];
                    if ((fx * fx + fy * fy) <= faceHitSq) {
                        newButtons |= (1 << bit);
                        hitFace = true;
                    }
                }
                if (hitFace) {
                    ownsAnyPointer = true;
                    continue;
                }

                if (hasShoulders) {
                    if (hitL1.contains(x, y)) { newButtons |= (1 << BIT_L1); ownsAnyPointer = true; continue; }
                    if (hitR1.contains(x, y)) { newButtons |= (1 << BIT_R1); ownsAnyPointer = true; continue; }
                    if (hasTriggers) {
                        if (hitL2.contains(x, y)) { newButtons |= (1 << BIT_L2); ownsAnyPointer = true; continue; }
                        if (hitR2.contains(x, y)) { newButtons |= (1 << BIT_R2); ownsAnyPointer = true; continue; }
                    }
                }
                if (hitSelect.contains(x, y)) { newButtons |= (1 << BIT_SELECT); ownsAnyPointer = true; continue; }
                if (hitStart.contains(x, y)) { newButtons |= (1 << BIT_START); ownsAnyPointer = true; }
            }
        }

        int newMask = newDpad | newButtons;
        int addedButtons = (newButtons & ~currentMask);
        if (addedButtons != 0) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        } else if (newDpad != 0 && newDpad != lastDpadMask) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }

        boolean changed = newMask != currentMask;
        currentMask = newMask;
        lastDpadMask = newDpad;
        if (newMask != lastEmittedMask) {
            lastEmittedMask = newMask;
            if (listener != null) listener.onPadMaskChanged(newMask);
        }
        if (changed || togglePressed || menuPressed) {
            invalidate();
        }
        return ownsAnyPointer || action == MotionEvent.ACTION_DOWN;
    }

    private int resolveDpadMask(float dx, float dy) {
        float distSq = dx * dx + dy * dy;
        float deadzone = dpadRadius * 0.19f;
        if (distSq < deadzone * deadzone) return 0;
        float dist = (float) Math.sqrt(distSq);
        float nx = dx / dist;
        float ny = dy / dist;
        int mask = 0;
        if (nx <= -SIN_22_5) mask |= (1 << BIT_LEFT);
        else if (nx >= SIN_22_5) mask |= (1 << BIT_RIGHT);
        if (ny <= -SIN_22_5) mask |= (1 << BIT_UP);
        else if (ny >= SIN_22_5) mask |= (1 << BIT_DOWN);
        return mask;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;

        // Top bezel corner icons remain tucked away from the center game HUD
        drawCornerChrome(canvas);

        if (controlsAlpha <= 0.01f) return;
        float a = controlsAlpha;

        drawUnifiedDpad(canvas, a);
        drawMatteFaceButtons(canvas, a);
        if (hasShoulders) {
            drawMatteShoulder(canvas, rectL1, labelL1, isPressed(BIT_L1), a);
            drawMatteShoulder(canvas, rectR1, labelR1, isPressed(BIT_R1), a);
            if (hasTriggers) {
                drawMatteShoulder(canvas, rectL2, labelL2, isPressed(BIT_L2), a);
                drawMatteShoulder(canvas, rectR2, labelR2, isPressed(BIT_R2), a);
            }
        }
        drawRubberPill(canvas, rectSelect, labelSelect, isPressed(BIT_SELECT), selectTiltDeg, a);
        drawRubberPill(canvas, rectStart, labelStart, isPressed(BIT_START), selectTiltDeg, a);
    }

    private boolean isPressed(int bit) {
        return bit >= 0 && (currentMask & (1 << bit)) != 0;
    }

    private static int withRgbAlpha(int rgb, int a) {
        return (rgb & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24);
    }

    private static int withAlpha(int rgb, float alphaFrac, int baseAlpha) {
        int a = Math.max(0, Math.min(255, Math.round(baseAlpha * alphaFrac)));
        return (rgb & 0x00FFFFFF) | (a << 24);
    }

    private void drawCornerChrome(Canvas canvas) {
        float r = rectToggle.height() * 0.5f;
        int idleFill = hasWideBezels ? 0xD91A1A20 : 0xA8111115;
        int idleStroke = hasWideBezels ? 0x1EFFFFFF : 0x26FFFFFF;

        // Top-left PAD toggle pill (compact icon + subtle dot when hidden)
        fillPaint.setColor(togglePressed ? 0xFF3A3A44 : idleFill);
        canvas.drawRoundRect(rectToggle, r, r, fillPaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        strokePaint.setColor(togglePressed ? 0x66FFFFFF : (!controlsVisible ? 0x7AFFFFFF : idleStroke));
        canvas.drawRoundRect(rectToggle, r, r, strokePaint);

        float gcx = rectToggle.centerX() - (controlsVisible ? 0f : dp(4));
        float gcy = rectToggle.centerY();
        int glyphCol = controlsVisible ? 0xCCE8E8EE : 0xFFF5F5F7;
        iconPaint.setColor(glyphCol);
        tmpRect.set(gcx - dp(8.5f), gcy - dp(5), gcx + dp(8.5f), gcy + dp(5));
        canvas.drawRoundRect(tmpRect, dp(4), dp(4), iconPaint);
        canvas.drawLine(gcx - dp(4.8f), gcy, gcx - dp(1.8f), gcy, iconPaint);
        canvas.drawLine(gcx - dp(3.3f), gcy - dp(1.5f), gcx - dp(3.3f), gcy + dp(1.5f), iconPaint);
        fillPaint.setColor(glyphCol);
        canvas.drawCircle(gcx + dp(3.8f), gcy, dp(1.2f), fillPaint);
        if (!controlsVisible) {
            fillPaint.setColor(0xFFF5F5F7);
            canvas.drawCircle(rectToggle.right - dp(9.5f), gcy, dp(2.2f), fillPaint);
        }

        // Top-right MENU pill (compact 3-bar hamburger)
        fillPaint.setColor(menuPressed ? 0xFF3A3A44 : idleFill);
        canvas.drawRoundRect(rectMenu, r, r, fillPaint);
        strokePaint.setColor(menuPressed ? 0x66FFFFFF : idleStroke);
        canvas.drawRoundRect(rectMenu, r, r, strokePaint);

        float mx = rectMenu.centerX();
        float my = rectMenu.centerY();
        iconPaint.setColor(0xE0F0F0F5);
        canvas.drawLine(mx - dp(6), my - dp(4), mx + dp(6), my - dp(4), iconPaint);
        canvas.drawLine(mx - dp(6), my, mx + dp(6), my, iconPaint);
        canvas.drawLine(mx - dp(6), my + dp(4), mx + dp(6), my + dp(4), iconPaint);
    }

    private void drawUnifiedDpad(Canvas canvas, float a) {
        int aByte = Math.round(255 * a);
        // Subtle recessed socket dish in matte bezel
        fillPaint.setColor(withAlpha(0x0E0E12, a, hasWideBezels ? 0xFF : 0x66));
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.03f, fillPaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x10));
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 1.03f, strokePaint);

        // Soft vertical drop shadow under cross
        canvas.save();
        canvas.translate(0f, dp(2.2f));
        shadowPaint.setColor(withAlpha(0x000000, a, 0x7A));
        canvas.drawPath(dpadCrossPath, shadowPaint);
        canvas.restore();

        // Single seamless unified matte graphite cross
        dpadBodyPaint.setAlpha(aByte);
        canvas.drawPath(dpadCrossPath, dpadBodyPaint);

        // Subtle outer rim & top-edge specular bevel highlight
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x1A));
        canvas.drawPath(dpadCrossPath, strokePaint);

        specPaint.setColor(withAlpha(0xFFFFFF, a, 0x22));
        float topLineY = dpadCy - dpadArmLen + dp(1.2f);
        canvas.drawLine(dpadCx - dpadArmHalfW + dp(6), topLineY, dpadCx + dpadArmHalfW - dp(6), topLineY, specPaint);

        // Active directional highlight strictly inside the outer arm tip (no dark center seams!)
        drawDpadTipHighlight(canvas, 0, isPressed(BIT_UP), a);
        drawDpadTipHighlight(canvas, 1, isPressed(BIT_DOWN), a);
        drawDpadTipHighlight(canvas, 2, isPressed(BIT_LEFT), a);
        drawDpadTipHighlight(canvas, 3, isPressed(BIT_RIGHT), a);

        // Soft recessed circular center thumb dimple
        float dimpleR = dpadArmHalfW * 0.72f;
        dimplePaint.setAlpha(aByte);
        canvas.drawCircle(dpadCx, dpadCy, dimpleR, dimplePaint);
        specPaint.setColor(withAlpha(0xFFFFFF, a, 0x14));
        tmpRect.set(dpadCx - dimpleR, dpadCy - dimpleR, dpadCx + dimpleR, dpadCy + dimpleR);
        canvas.drawArc(tmpRect, 25f, 130f, false, specPaint);

        // Engraved directional chevrons
        drawDpadChevron(canvas, 0, isPressed(BIT_UP), a);
        drawDpadChevron(canvas, 1, isPressed(BIT_DOWN), a);
        drawDpadChevron(canvas, 2, isPressed(BIT_LEFT), a);
        drawDpadChevron(canvas, 3, isPressed(BIT_RIGHT), a);
    }

    private void drawDpadTipHighlight(Canvas canvas, int dir, boolean pressed, float a) {
        if (!pressed) return;
        float pad = dp(2.5f);
        float tipInner = dpadArmHalfW * 0.92f;
        if (dir == 0) tmpRect.set(dpadCx - dpadArmHalfW + pad, dpadCy - dpadArmLen + pad, dpadCx + dpadArmHalfW - pad, dpadCy - tipInner);
        else if (dir == 1) tmpRect.set(dpadCx - dpadArmHalfW + pad, dpadCy + tipInner, dpadCx + dpadArmHalfW - pad, dpadCy + dpadArmLen - pad);
        else if (dir == 2) tmpRect.set(dpadCx - dpadArmLen + pad, dpadCy - dpadArmHalfW + pad, dpadCx - tipInner, dpadCy + dpadArmHalfW - pad);
        else tmpRect.set(dpadCx + tipInner, dpadCy - dpadArmHalfW + pad, dpadCx + dpadArmLen - pad, dpadCy + dpadArmHalfW - pad);
        fillPaint.setColor(withAlpha(0xFFFFFF, a, 0x24));
        canvas.drawRoundRect(tmpRect, dp(4.5f), dp(4.5f), fillPaint);
    }

    private void drawDpadChevron(Canvas canvas, int dir, boolean pressed, float a) {
        float ch = dp(4.5f);
        float cw = dp(5.5f);
        float dist = dpadArmLen * 0.68f;
        float cx = dpadCx + (dir == 2 ? -dist : (dir == 3 ? dist : 0f));
        float cy = dpadCy + (dir == 0 ? -dist : (dir == 1 ? dist : 0f));
        chevronPath.reset();
        if (dir == 0) {
            chevronPath.moveTo(cx - cw, cy + ch * 0.5f);
            chevronPath.lineTo(cx, cy - ch * 0.7f);
            chevronPath.lineTo(cx + cw, cy + ch * 0.5f);
        } else if (dir == 1) {
            chevronPath.moveTo(cx - cw, cy - ch * 0.5f);
            chevronPath.lineTo(cx, cy + ch * 0.7f);
            chevronPath.lineTo(cx + cw, cy - ch * 0.5f);
        } else if (dir == 2) {
            chevronPath.moveTo(cx + ch * 0.5f, cy - cw);
            chevronPath.lineTo(cx - ch * 0.7f, cy);
            chevronPath.lineTo(cx + ch * 0.5f, cy + cw);
        } else {
            chevronPath.moveTo(cx - ch * 0.5f, cy - cw);
            chevronPath.lineTo(cx + ch * 0.7f, cy);
            chevronPath.lineTo(cx - ch * 0.5f, cy + cw);
        }
        iconPaint.setStrokeWidth(Math.max(1.2f, dp(1.5f)));
        iconPaint.setColor(withAlpha(pressed ? 0xFFFFFF : 0xDCDCE4, a, pressed ? 0xEE : 0x52));
        canvas.drawPath(chevronPath, iconPaint);
    }

    private void drawMatteFaceButtons(Canvas canvas, float a) {
        int aByte = Math.round(255 * a);
        int faceCount = hasDiamond ? 4 : 2;
        for (int i = 0; i < faceCount; i++) {
            int bit = faceBit[i];
            if (bit < 0) continue;
            boolean pressed = isPressed(bit);
            float cx = faceX[i];
            float cy = faceY[i];
            float r = faceBtnRadius * (pressed ? 0.94f : 1f);

            // Outer recessed bezel socket ring
            fillPaint.setColor(withAlpha(0x0E0E12, a, hasWideBezels ? 0xFF : 0x6E));
            canvas.drawCircle(cx, cy, faceBtnRadius * 1.13f, fillPaint);
            specPaint.setColor(withAlpha(0xFFFFFF, a, 0x10));
            tmpRect.set(cx - faceBtnRadius * 1.13f, cy - faceBtnRadius * 1.13f,
                    cx + faceBtnRadius * 1.13f, cy + faceBtnRadius * 1.13f);
            canvas.drawArc(tmpRect, 20f, 140f, false, specPaint);

            // Soft drop shadow (tightens when pressed down)
            shadowPaint.setColor(withAlpha(0x000000, a, pressed ? 0x45 : 0x80));
            canvas.drawCircle(cx, cy + dp(pressed ? 0.7f : 2.0f), r, shadowPaint);

            // Domed matte vertical gradient body
            faceBodyPaints[i].setAlpha(aByte);
            canvas.drawCircle(cx, cy, r, faceBodyPaints[i]);
            if (pressed) {
                fillPaint.setColor(withAlpha(0x000000, a, 0x2C));
                canvas.drawCircle(cx, cy, r, fillPaint);
            }

            // Crisp dark hairline edge + subtle top inner specular rim
            strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
            strokePaint.setColor(withAlpha(0x000000, a, 0x60));
            canvas.drawCircle(cx, cy, r, strokePaint);
            specPaint.setColor(withAlpha(0xFFFFFF, a, pressed ? 0x16 : 0x36));
            tmpRect.set(cx - r + dp(1.4f), cy - r + dp(1.4f), cx + r - dp(1.4f), cy + r - dp(1.4f));
            canvas.drawArc(tmpRect, 212f, 116f, false, specPaint);

            String label = faceLabel[i];
            textPaint.setTextSize(label.length() > 1 ? faceBtnRadius * 0.54f : faceBtnRadius * 0.76f);
            textPaint.setColor(withAlpha(faceLegendRgb[i], a, pressed ? 0xFF : 0xE6));
            float baseline = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f;
            canvas.drawText(label, cx, baseline, textPaint);
        }
    }

    private void drawMatteShoulder(Canvas canvas, RectF rect, String label, boolean pressed, float a) {
        float rad = dp(9);
        float inset = pressed ? dp(1.2f) : 0f;
        tmpRect.set(rect.left + inset, rect.top + inset + dp(1.2f), rect.right - inset, rect.bottom - inset + dp(1.2f));
        shadowPaint.setColor(withAlpha(0x000000, a, 0x60));
        canvas.drawRoundRect(tmpRect, rad, rad, shadowPaint);

        tmpRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset);
        int fill = pressed ? withAlpha(0x454550, a, 0xFF) : withAlpha(0x23232A, a, hasWideBezels ? 0xF5 : 0xCC);
        fillPaint.setColor(fill);
        canvas.drawRoundRect(tmpRect, rad, rad, fillPaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, pressed ? 0x38 : 0x1A));
        canvas.drawRoundRect(tmpRect, rad, rad, strokePaint);

        textPaint.setTextSize(dp(11f));
        textPaint.setColor(withAlpha(pressed ? 0xFFFFFF : 0xDCDCE4, a, 0xEE));
        float baseline = tmpRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
        canvas.drawText(label, tmpRect.centerX(), baseline, textPaint);
    }

    private void drawRubberPill(Canvas canvas, RectF rect, String label, boolean pressed, float tiltDeg, float a) {
        int aByte = Math.round(255 * a);
        canvas.save();
        if (Math.abs(tiltDeg) > 0.1f) {
            canvas.rotate(tiltDeg, rect.centerX(), rect.centerY());
        }
        float rad = rect.height() * 0.5f;
        float inset = pressed ? dp(1.0f) : 0f;
        tmpRect.set(rect.left + inset, rect.top + inset + dp(1.3f), rect.right - inset, rect.bottom - inset + dp(1.3f));
        shadowPaint.setColor(withAlpha(0x000000, a, 0x68));
        canvas.drawRoundRect(tmpRect, rad, rad, shadowPaint);

        tmpRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset);
        pillBodyPaint.setAlpha(aByte);
        canvas.drawRoundRect(tmpRect, rad, rad, pillBodyPaint);
        if (pressed) {
            fillPaint.setColor(withAlpha(0xFFFFFF, a, 0x22));
            canvas.drawRoundRect(tmpRect, rad, rad, fillPaint);
        }
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.9f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, pressed ? 0x38 : 0x1C));
        canvas.drawRoundRect(tmpRect, rad, rad, strokePaint);

        textPaint.setTextSize(dp(label.length() > 5 ? 8.2f : 9f));
        textPaint.setColor(withAlpha(pressed ? 0xFFFFFF : 0xC8C8D2, a, 0xF0));
        float baseline = tmpRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
        canvas.drawText(label, tmpRect.centerX(), baseline, textPaint);
        canvas.restore();
    }
}
