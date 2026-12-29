package com.rudra.retro;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.ArrayList;
import java.util.List;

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
        default void onEditModeDone() { }
        default void onAnalogChanged(int ax, int ay) { }
        default void onLeftModeChanged(int mode) { }
        default void onQuickSaveRequested() { }
        default void onToggleFastForwardRequested() { }
    }

    static final int SKIN_DARK = 0;
    static final int SKIN_SNES = 1;
    static final int SKIN_PURPLE = 2;
    static final String[] SKIN_LABELS = {"Matte Dark", "SNES Classic", "Atomic Purple"};
    static final String[] HAPTIC_LABELS = {"Off", "Light", "Medium", "Strong"};
    static final int LEFT_MODE_DPAD = 0;
    static final int LEFT_MODE_ANALOG = 1;
    static final String[] LEFT_MODE_LABELS = {"D-Pad", "Analog Stick"};
    static final String[] LEFT_MODE_SHORT = {"D-PAD", "ANALOG"};

    private static final String PREFS_PAD = "detox_retro_gamepad";
    private static final int GROUP_NONE = -1;
    private static final int GROUP_DPAD = 0;
    private static final int GROUP_FACE = 1;
    private static final int GROUP_L1 = 2;
    private static final int GROUP_R1 = 3;
    private static final int GROUP_L2 = 4;
    private static final int GROUP_R2 = 5;
    private static final int GROUP_SELECT = 6;
    private static final int GROUP_START = 7;
    private static final int GROUP_COUNT = 8;
    private static final String[] GROUP_KEYS = {"dpad", "face", "l1", "r1", "l2", "r2", "select", "start"};
    private static final float[] ALPHA_STEPS = {1.0f, 0.78f, 0.55f, 0.38f};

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
    private final RectF rectQs = new RectF(), hitQs = new RectF();
    private final RectF rectFf = new RectF(), hitFf = new RectF();
    private final RectF rectStickMode = new RectF(), hitStickMode = new RectF();
    private final List<Rect> exclusionRects = new ArrayList<>(2);
    private final Rect exclLeft = new Rect(), exclRight = new Rect();
    private int skinMode;
    private int hapticLevel = 2;
    private boolean clickSoundEnabled;
    private final Vibrator vibrator;
    private boolean fastForwardActive;
    private long saveLedFlashUntilMs;
    private final Runnable ledFadeInvalidate = this::invalidate;
    private int leftMode = LEFT_MODE_DPAD;
    private float stickCx, stickCy, stickRadius, stickGrabRadius;
    private float stickKnobX, stickKnobY;
    private int stickPointerId = MotionEvent.INVALID_POINTER_ID;
    private int stickModePointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean stickModePressed;
    private int qsPointerId = MotionEvent.INVALID_POINTER_ID;
    private int ffPointerId = MotionEvent.INVALID_POINTER_ID;
    private boolean qsPressed, ffPressed;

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

    // Interactive layout editor state (per-platform normalized offsets + scale + opacity)
    private final SharedPreferences padPrefs;
    private final float[] groupDx = new float[GROUP_COUNT];
    private final float[] groupDy = new float[GROUP_COUNT];
    private float padScale = 1.0f;
    private float userAlpha = 1.0f;
    private boolean editMode;
    private int dragGroup = GROUP_NONE;
    private int dragPointerId = MotionEvent.INVALID_POINTER_ID;
    private float dragStartX, dragStartY, dragOrigDx, dragOrigDy;
    private int editorBtnPointerId = MotionEvent.INVALID_POINTER_ID;
    private int editorBtnActive = -1;
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF editorBar = new RectF();
    private final RectF edScaleDown = new RectF(), edScaleUp = new RectF();
    private final RectF edOpacity = new RectF(), edReset = new RectF(), edDone = new RectF();
    private final RectF faceBounds = new RectF();

    RetroVirtualGamepadView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        this.padPrefs = context.getSharedPreferences(PREFS_PAD, Context.MODE_PRIVATE);
        this.vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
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

        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(Math.max(1.2f, 1.25f * density));
        dashPaint.setPathEffect(new DashPathEffect(new float[]{5f * density, 4f * density}, 0f));

        setPlatform("NES");
    }

    boolean isEditMode() { return editMode; }

    void setEditMode(boolean enabled) {
        if (this.editMode == enabled) return;
        this.editMode = enabled;
        dragGroup = GROUP_NONE;
        dragPointerId = MotionEvent.INVALID_POINTER_ID;
        editorBtnPointerId = MotionEvent.INVALID_POINTER_ID;
        editorBtnActive = -1;
        resetInputState();
        if (enabled) {
            controlsVisible = true;
            controlsAlpha = 1f;
            cancelVisibilityFade();
        }
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    private String padPrefPrefix() {
        return "pad." + platform.toLowerCase(java.util.Locale.ROOT).replace(' ', '_') + ".";
    }

    private void loadPadLayout() {
        String p = padPrefPrefix();
        padScale = clamp(padPrefs.getFloat(p + "scale", 1.0f), 0.70f, 1.35f);
        userAlpha = clamp(padPrefs.getFloat(p + "alpha", 1.0f), 0.35f, 1.0f);
        skinMode = padPrefs.getInt("global.skin", SKIN_DARK);
        hapticLevel = Math.max(0, Math.min(3, padPrefs.getInt("global.hapticLevel", 2)));
        clickSoundEnabled = padPrefs.getBoolean("global.clickSound", false);
        if (isAnalogPlatform(platform)) {
            if (padPrefs.contains(p + "leftMode")) {
                leftMode = padPrefs.getInt(p + "leftMode", LEFT_MODE_DPAD) == LEFT_MODE_ANALOG
                        ? LEFT_MODE_ANALOG : LEFT_MODE_DPAD;
            } else {
                leftMode = padPrefs.getBoolean(p + "analogStick", false) ? LEFT_MODE_ANALOG : LEFT_MODE_DPAD;
            }
        } else {
            leftMode = LEFT_MODE_DPAD;
        }
        for (int i = 0; i < GROUP_COUNT; i++) {
            groupDx[i] = clamp(padPrefs.getFloat(p + GROUP_KEYS[i] + ".dx", 0f), -0.45f, 0.45f);
            groupDy[i] = clamp(padPrefs.getFloat(p + GROUP_KEYS[i] + ".dy", 0f), -0.45f, 0.45f);
        }
    }

    static boolean isAnalogPlatform(String plat) {
        return "N64".equals(plat) || "PSP".equals(plat) || "Dreamcast".equals(plat)
                || "GameCube".equals(plat) || "Wii".equals(plat) || "PS2".equals(plat);
    }

    int getSkinMode() { return skinMode; }

    int getHapticLevel() { return hapticLevel; }

    void setHapticLevel(int level) {
        hapticLevel = Math.max(0, Math.min(3, level));
        padPrefs.edit().putInt("global.hapticLevel", hapticLevel).apply();
        pulseHaptic(false);
    }

    boolean isClickSoundEnabled() { return clickSoundEnabled; }

    void setClickSoundEnabled(boolean enabled) {
        clickSoundEnabled = enabled;
        padPrefs.edit().putBoolean("global.clickSound", enabled).apply();
        setSoundEffectsEnabled(enabled);
    }

    @SuppressWarnings("deprecation")
    private void pulseHaptic(boolean light) {
        if (clickSoundEnabled) playSoundEffect(SoundEffectConstants.CLICK);
        if (hapticLevel == 0) return;
        long ms = light
                ? (hapticLevel == 1 ? 6L : hapticLevel == 2 ? 11L : 18L)
                : (hapticLevel == 1 ? 12L : hapticLevel == 2 ? 22L : 34L);
        try {
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    int amp = hapticLevel == 1 ? 70 : (hapticLevel == 2 ? 150 : 255);
                    vibrator.vibrate(VibrationEffect.createOneShot(ms, amp));
                } else {
                    vibrator.vibrate(ms);
                }
                return;
            }
        } catch (RuntimeException ignored) { }
        performHapticFeedback(light ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.VIRTUAL_KEY);
    }

    void setSkinMode(int skin) {
        skinMode = ((skin % 3) + 3) % 3;
        padPrefs.edit().putInt("global.skin", skinMode).apply();
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    int getLeftControlMode() { return leftMode; }

    private boolean showDpadControl() { return leftMode == LEFT_MODE_DPAD || !isAnalogPlatform(platform); }

    private boolean showStickControl() {
        return isAnalogPlatform(platform) && leftMode == LEFT_MODE_ANALOG;
    }

    void setLeftControlMode(int mode) {
        int next = (isAnalogPlatform(platform) && mode == LEFT_MODE_ANALOG) ? LEFT_MODE_ANALOG : LEFT_MODE_DPAD;
        leftMode = next;
        padPrefs.edit().putInt(padPrefPrefix() + "leftMode", next)
                .putBoolean(padPrefPrefix() + "analogStick", next == LEFT_MODE_ANALOG).apply();
        stickPointerId = MotionEvent.INVALID_POINTER_ID;
        dpadPointerId = MotionEvent.INVALID_POINTER_ID;
        if (next == LEFT_MODE_ANALOG) {
            if ((currentMask & ((1 << BIT_UP) | (1 << BIT_DOWN) | (1 << BIT_LEFT) | (1 << BIT_RIGHT))) != 0) {
                currentMask &= ~((1 << BIT_UP) | (1 << BIT_DOWN) | (1 << BIT_LEFT) | (1 << BIT_RIGHT));
                lastDpadMask = 0;
                lastEmittedMask = currentMask;
                if (listener != null) listener.onPadMaskChanged(currentMask);
            }
        } else {
            if (listener != null) listener.onAnalogChanged(0, 0);
        }
        computeLayout(getWidth(), getHeight());
        stickKnobX = stickCx;
        stickKnobY = stickCy;
        invalidate();
    }

    void cycleLeftControlMode() {
        if (!isAnalogPlatform(platform)) return;
        setLeftControlMode(leftMode == LEFT_MODE_ANALOG ? LEFT_MODE_DPAD : LEFT_MODE_ANALOG);
        if (listener != null) listener.onLeftModeChanged(leftMode);
    }

    void setFastForwardActive(boolean active) {
        if (this.fastForwardActive == active) return;
        this.fastForwardActive = active;
        invalidate();
    }

    void flashSaveLed() {
        saveLedFlashUntilMs = android.os.SystemClock.elapsedRealtime() + 1200L;
        removeCallbacks(ledFadeInvalidate);
        invalidate();
        postDelayed(ledFadeInvalidate, 1250L);
    }

    private void savePadLayout() {
        String p = padPrefPrefix();
        SharedPreferences.Editor ed = padPrefs.edit()
                .putFloat(p + "scale", padScale)
                .putFloat(p + "alpha", userAlpha);
        for (int i = 0; i < GROUP_COUNT; i++) {
            ed.putFloat(p + GROUP_KEYS[i] + ".dx", groupDx[i]);
            ed.putFloat(p + GROUP_KEYS[i] + ".dy", groupDy[i]);
        }
        ed.apply();
    }

    private void resetPadLayout() {
        padScale = 1.0f;
        userAlpha = 1.0f;
        for (int i = 0; i < GROUP_COUNT; i++) {
            groupDx[i] = 0f;
            groupDy[i] = 0f;
        }
        savePadLayout();
        computeLayout(getWidth(), getHeight());
        invalidate();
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
        loadPadLayout();
        computeLayout(getWidth(), getHeight());
        invalidate();
    }

    private void applyPlatformLabels() {
        boolean nes = "NES".equals(platform);
        boolean ps1 = "PlayStation".equals(platform) || "PS2".equals(platform);
        boolean psp = "PSP".equals(platform);
        boolean n64 = "N64".equals(platform);
        boolean nds = "NDS".equals(platform);
        boolean dc = "Dreamcast".equals(platform);
        boolean saturn = "Saturn".equals(platform);
        boolean gc = "GameCube".equals(platform) || "Wii".equals(platform);
        boolean snes = "SNES".equals(platform);
        boolean gba = "GBA".equals(platform);
        boolean gb = "GB".equals(platform) || "GBC".equals(platform);
        boolean genesis = "Genesis".equals(platform) || "Sega CD".equals(platform);
        boolean sms = "Master System".equals(platform) || "SG-1000".equals(platform);
        boolean arcade = RetroEmulators.isArcadePlatform(platform);

        hasDiamond = ps1 || psp || n64 || nds || dc || saturn || gc || snes || genesis || arcade;
        hasShoulders = ps1 || psp || n64 || nds || dc || saturn || gc || snes || gba || genesis || arcade;
        hasTriggers = ps1 || n64 || saturn || gc || dc;

        labelSelect = arcade ? "COIN" : ((genesis || saturn) ? "MODE" : "SELECT");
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
        } else if (ps1 || psp) {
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
            labelL1 = psp ? "L" : "L1"; labelR1 = psp ? "R" : "R1"; labelL2 = "L2"; labelR2 = "R2";
        } else if (n64) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "A";
            faceLabel[FACE_EAST] = "C↓";
            faceLabel[FACE_WEST] = "B";
            faceLabel[FACE_NORTH] = "C↑";
            setFaceColor(FACE_SOUTH, 0x2558B0, 0x163670, 0xEEF4FF);
            setFaceColor(FACE_EAST, 0xB88918, 0x7A570A, 0xFFF7DC);
            setFaceColor(FACE_WEST, 0x267A45, 0x154A28, 0xEBFFF1);
            setFaceColor(FACE_NORTH, 0xB88918, 0x7A570A, 0xFFF7DC);
            labelL1 = "L"; labelR1 = "R"; labelL2 = "Z"; labelR2 = "C→";
        } else if (gc) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "A";
            faceLabel[FACE_EAST] = "X";
            faceLabel[FACE_WEST] = "B";
            faceLabel[FACE_NORTH] = "Y";
            setFaceColor(FACE_SOUTH, 0x268A6B, 0x165441, 0xEAFFF8);
            setFaceColor(FACE_EAST, 0x454552, 0x292932, 0xEAEAEF);
            setFaceColor(FACE_WEST, 0xA83240, 0x691D26, 0xFFF0F2);
            setFaceColor(FACE_NORTH, 0x454552, 0x292932, 0xEAEAEF);
            labelL1 = "L"; labelR1 = "R"; labelL2 = "ZL"; labelR2 = "Z";
        } else if (dc) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "A";
            faceLabel[FACE_EAST] = "B";
            faceLabel[FACE_WEST] = "X";
            faceLabel[FACE_NORTH] = "Y";
            setFaceColor(FACE_SOUTH, 0xA8363E, 0x691F24, 0xFFF0F2);
            setFaceColor(FACE_EAST, 0x2A63B0, 0x183B6B, 0xEEF5FF);
            setFaceColor(FACE_WEST, 0xB8891A, 0x7A570C, 0xFFF7DC);
            setFaceColor(FACE_NORTH, 0x298047, 0x164E2B, 0xEBFFF1);
            labelL1 = "L"; labelR1 = "R"; labelL2 = "L2"; labelR2 = "R2";
        } else if (snes || nds) {
            faceBit[FACE_SOUTH] = 0;
            faceBit[FACE_EAST] = 1;
            faceBit[FACE_WEST] = 8;
            faceBit[FACE_NORTH] = 9;
            faceLabel[FACE_SOUTH] = "B";
            faceLabel[FACE_EAST] = "A";
            faceLabel[FACE_WEST] = "Y";
            faceLabel[FACE_NORTH] = "X";
            setFaceColor(FACE_SOUTH, nds ? 0x3C3C46 : 0x63558C, nds ? 0x222229 : 0x3D325D, 0xF2EFF7);
            setFaceColor(FACE_EAST, nds ? 0x3C3C46 : 0x63558C, nds ? 0x222229 : 0x3D325D, 0xF2EFF7);
            setFaceColor(FACE_WEST, 0x454552, 0x292932, 0xDCDCE6);
            setFaceColor(FACE_NORTH, 0x454552, 0x292932, 0xDCDCE6);
            labelL1 = "L"; labelR1 = "R";
        } else if (genesis || saturn) {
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
            labelL1 = saturn ? "L" : "X"; labelR1 = saturn ? "R" : "Z"; labelL2 = "X"; labelR2 = "Z";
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
        qsPointerId = MotionEvent.INVALID_POINTER_ID;
        ffPointerId = MotionEvent.INVALID_POINTER_ID;
        stickModePointerId = MotionEvent.INVALID_POINTER_ID;
        togglePressed = false;
        menuPressed = false;
        qsPressed = false;
        ffPressed = false;
        stickModePressed = false;
        stickPointerId = MotionEvent.INVALID_POINTER_ID;
        stickKnobX = stickCx;
        stickKnobY = stickCy;
        if (listener != null) listener.onAnalogChanged(0, 0);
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
        removeCallbacks(ledFadeInvalidate);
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

        boolean isPortrait = h > w;
        float gameW = (fillScreen && !isPortrait) ? w : Math.min(w, h * targetAspect);
        float bezelW = Math.max(0f, (w - gameW) * 0.5f);
        hasWideBezels = !isPortrait && !fillScreen && bezelW >= dp(112);

        float leftUsable = hasWideBezels ? Math.max(dp(100), bezelW - safeLeft) : dp(156);
        float rightUsable = hasWideBezels ? Math.max(dp(100), bezelW - safeRight) : dp(156);
        float minBezelUsable = Math.min(leftUsable, rightUsable);
        float edgePad = dp(14);

        if (isPortrait) {
            dpadRadius = clamp((w - safeLeft - safeRight) * 0.165f, dp(48), dp(66)) * padScale;
            dpadCx = safeLeft + edgePad + dpadRadius + dp(6);
            dpadCy = h - safeBottom - dp(76) - dpadRadius;
        } else if (hasWideBezels) {
            dpadRadius = clamp(Math.min(availH * 0.185f, minBezelUsable * 0.43f), dp(48), dp(72)) * padScale;
            dpadCx = safeLeft + leftUsable * 0.5f;
            dpadCy = h - safeBottom - dp(56) - dpadRadius;
        } else {
            dpadRadius = clamp(availH * 0.18f, dp(52), dp(70)) * padScale;
            dpadCx = safeLeft + edgePad + dpadRadius;
            dpadCy = h - safeBottom - dp(16) - dpadRadius;
        }
        dpadCx = clamp(dpadCx + groupDx[GROUP_DPAD] * w, safeLeft + dpadRadius * 0.8f, w - safeRight - dpadRadius * 0.8f);
        dpadCy = clamp(dpadCy + groupDy[GROUP_DPAD] * h, safeTop + dpadRadius * 0.8f, h - safeBottom - dpadRadius * 0.8f);
        stickRadius = dpadRadius;
        stickCx = dpadCx;
        stickCy = dpadCy;
        stickGrabRadius = stickRadius * 1.38f;
        if (stickPointerId == MotionEvent.INVALID_POINTER_ID) {
            stickKnobX = stickCx;
            stickKnobY = stickCy;
        }
        dpadGrabRadius = dpadRadius * 1.38f;
        dpadArmHalfW = dpadRadius * 0.295f;
        dpadArmLen = dpadRadius * 0.90f;
        buildUnifiedCrossPath(dpadCx, dpadCy, dpadArmHalfW, dpadArmLen, dp(6.5f));

        // Cache matte skin shaders (zero allocations inside onDraw)
        int bodyAlpha = (hasWideBezels || isPortrait) ? 0xFF : 0xD2;
        int dpadTopRgb = skinMode == SKIN_SNES ? 0x62626C : (skinMode == SKIN_PURPLE ? 0x4E3980 : 0x32323A);
        int dpadBotRgb = skinMode == SKIN_SNES ? 0x3E3E47 : (skinMode == SKIN_PURPLE ? 0x291B4C : 0x1B1B20);
        int dimpTopRgb = skinMode == SKIN_SNES ? 0x383842 : (skinMode == SKIN_PURPLE ? 0x21153F : 0x151519);
        int dimpBotRgb = skinMode == SKIN_SNES ? 0x52525E : (skinMode == SKIN_PURPLE ? 0x3B2866 : 0x28282F);
        dpadBodyPaint.setStyle(Paint.Style.FILL);
        dpadBodyPaint.setShader(new LinearGradient(
                0f, dpadCy - dpadArmLen, 0f, dpadCy + dpadArmLen,
                withRgbAlpha(dpadTopRgb, bodyAlpha), withRgbAlpha(dpadBotRgb, bodyAlpha), Shader.TileMode.CLAMP));

        dimplePaint.setStyle(Paint.Style.FILL);
        dimplePaint.setShader(new LinearGradient(
                0f, dpadCy - dpadArmHalfW * 0.72f, 0f, dpadCy + dpadArmHalfW * 0.72f,
                withRgbAlpha(dimpTopRgb, bodyAlpha), withRgbAlpha(dimpBotRgb, bodyAlpha), Shader.TileMode.CLAMP));

        float faceCx = isPortrait ? (w - safeRight - edgePad - dpadRadius - dp(6))
                : hasWideBezels ? (w - safeRight - rightUsable * 0.5f) : (w - safeRight - edgePad - dpadRadius);
        float faceCy = isPortrait ? (h - safeBottom - dp(76) - dpadRadius)
                : hasWideBezels ? (h - safeBottom - dp(56) - dpadRadius) : (h - safeBottom - dp(16) - dpadRadius);
        faceCx = clamp(faceCx + groupDx[GROUP_FACE] * w, safeLeft + dpadRadius * 0.8f, w - safeRight - dpadRadius * 0.8f);
        faceCy = clamp(faceCy + groupDy[GROUP_FACE] * h, safeTop + dpadRadius * 0.8f, h - safeBottom - dpadRadius * 0.8f);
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
            faceBounds.set(faceCx - spread - faceBtnRadius, faceCy - spread - faceBtnRadius,
                    faceCx + spread + faceBtnRadius, faceCy + spread + faceBtnRadius);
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
            faceBounds.set(faceCx - dx - faceBtnRadius, faceCy - dy - faceBtnRadius,
                    faceCx + dx + faceBtnRadius, faceCy + dy + faceBtnRadius);
        }
        int faceCount = hasDiamond ? 4 : 2;
        for (int i = 0; i < faceCount; i++) {
            faceBodyPaints[i].setStyle(Paint.Style.FILL);
            faceBodyPaints[i].setShader(new LinearGradient(
                    0f, faceY[i] - faceBtnRadius, 0f, faceY[i] + faceBtnRadius,
                    withRgbAlpha(faceTopRgb[i], bodyAlpha), withRgbAlpha(faceBotRgb[i], bodyAlpha),
                    Shader.TileMode.CLAMP));
        }

        // Top bezel corner icons: PAD + QS + [D-PAD/ANALOG/D+ANA] (top-left) and FF + MENU (top-right)
        float chromeH = dp(28);
        float toggleW = dp(48);
        float menuW = dp(44);
        float pillSmW = dp(38);
        float modeW = dp(56);
        rectToggle.set(safeLeft + edgePad, safeTop + topPad, safeLeft + edgePad + toggleW, safeTop + topPad + chromeH);
        rectQs.set(rectToggle.right + dp(6), safeTop + topPad, rectToggle.right + dp(6) + pillSmW, safeTop + topPad + chromeH);
        rectStickMode.set(rectQs.right + dp(6), safeTop + topPad, rectQs.right + dp(6) + modeW, safeTop + topPad + chromeH);
        rectMenu.set(w - safeRight - edgePad - menuW, safeTop + topPad, w - safeRight - edgePad, safeTop + topPad + chromeH);
        rectFf.set(rectMenu.left - dp(6) - pillSmW, safeTop + topPad, rectMenu.left - dp(6), safeTop + topPad + chromeH);
        float hitBottomChrome = rectToggle.top + dp(36);
        hitToggle.set(Math.max(0f, rectToggle.left - dp(10)), 0f, rectToggle.right + dp(4), hitBottomChrome);
        hitQs.set(rectQs.left - dp(2), 0f, rectQs.right + dp(3), hitBottomChrome);
        hitStickMode.set(rectStickMode.left - dp(3), 0f, rectStickMode.right + dp(8), hitBottomChrome);
        hitMenu.set(rectMenu.left - dp(4), 0f, w, hitBottomChrome);
        hitFf.set(rectFf.left - dp(8), 0f, rectFf.right + dp(2), hitBottomChrome);

        // Android 10+ edge-swipe Back gesture exclusion over D-pad & Face cluster (max 200dp vertical/side).
        if (Build.VERSION.SDK_INT >= 29) {
            int maxBandH = Math.round(dp(196));
            int exclW = Math.round(Math.min(w * 0.25f, Math.max(bezelW, dpadRadius * 2.2f + safeLeft)));
            int lyTop = Math.round(clamp(dpadCy - maxBandH * 0.5f, 0f, Math.max(0f, h - maxBandH)));
            int ryTop = Math.round(clamp(faceCy - maxBandH * 0.5f, 0f, Math.max(0f, h - maxBandH)));
            exclLeft.set(0, lyTop, exclW, Math.min(h, lyTop + maxBandH));
            exclRight.set(Math.max(0, w - exclW), ryTop, w, Math.min(h, ryTop + maxBandH));
            exclusionRects.clear();
            exclusionRects.add(exclLeft);
            exclusionRects.add(exclRight);
            setSystemGestureExclusionRects(exclusionRects);
        }

        // Shoulder triggers directly beneath top corner pills (plus user drag offsets).
        // Extra portrait clearance prevents L2/R2 from touching D-Pad Up or Triangle.
        float shoulderW = (hasWideBezels
                ? clamp(minBezelUsable * 0.72f, dp(72), dp(104))
                : clamp(dpadRadius * 1.24f, dp(68), dp(92))) * (0.85f + 0.15f * padScale);
        float shoulderH = dp(30) * (0.85f + 0.15f * padScale);
        float shoulderTop = isPortrait ? (h - safeBottom - dp(hasTriggers ? 222 : 196) - dpadRadius) : (safeTop + dp(48));
        float baseLeftX = hasWideBezels ? (safeLeft + leftUsable * 0.5f - shoulderW * 0.5f) : (safeLeft + edgePad);
        float baseRightX = hasWideBezels ? (w - safeRight - rightUsable * 0.5f + shoulderW * 0.5f) : (w - safeRight - edgePad);
        float l1Left = clamp(baseLeftX + groupDx[GROUP_L1] * w, safeLeft, w - safeRight - shoulderW);
        float l1Top = clamp(shoulderTop + groupDy[GROUP_L1] * h, safeTop, h - safeBottom - shoulderH);
        rectL1.set(l1Left, l1Top, l1Left + shoulderW, l1Top + shoulderH);
        hitL1.set(rectL1.left - dp(8), rectL1.top - dp(6), rectL1.right + dp(8), rectL1.bottom + (hasTriggers ? dp(4) : dp(10)));

        float r1Right = clamp(baseRightX + groupDx[GROUP_R1] * w, safeLeft + shoulderW, w - safeRight);
        float r1Top = clamp(shoulderTop + groupDy[GROUP_R1] * h, safeTop, h - safeBottom - shoulderH);
        rectR1.set(r1Right - shoulderW, r1Top, r1Right, r1Top + shoulderH);
        hitR1.set(rectR1.left - dp(8), rectR1.top - dp(6), rectR1.right + dp(8), rectR1.bottom + (hasTriggers ? dp(4) : dp(10)));

        float trigTop = shoulderTop + shoulderH + dp(8);
        float trigW = shoulderW * 0.88f;
        float trigH = dp(26) * (0.85f + 0.15f * padScale);
        float l2BaseLeft = hasWideBezels ? (safeLeft + leftUsable * 0.5f - trigW * 0.5f) : baseLeftX;
        float r2BaseRight = hasWideBezels ? (w - safeRight - rightUsable * 0.5f + trigW * 0.5f) : baseRightX;
        float l2Left = clamp(l2BaseLeft + groupDx[GROUP_L2] * w, safeLeft, w - safeRight - trigW);
        float l2Top = clamp(trigTop + groupDy[GROUP_L2] * h, safeTop, h - safeBottom - trigH);
        rectL2.set(l2Left, l2Top, l2Left + trigW, l2Top + trigH);
        hitL2.set(rectL2.left - dp(8), rectL2.top - dp(4), rectL2.right + dp(8), rectL2.bottom + dp(10));

        float r2Right = clamp(r2BaseRight + groupDx[GROUP_R2] * w, safeLeft + trigW, w - safeRight);
        float r2Top = clamp(trigTop + groupDy[GROUP_R2] * h, safeTop, h - safeBottom - trigH);
        rectR2.set(r2Right - trigW, r2Top, r2Right, r2Top + trigH);
        hitR2.set(rectR2.left - dp(8), rectR2.top - dp(4), rectR2.right + dp(8), rectR2.bottom + dp(10));

        // Classic angled matte rubber SELECT / START pills inside bottom dark bezels (plus user drag offsets)
        float pillW = dp(58) * (0.88f + 0.12f * padScale);
        float pillH = dp(19) * (0.88f + 0.12f * padScale);
        if (hasWideBezels) {
            selectTiltDeg = -14f;
            float baseSelCx = safeLeft + leftUsable * 0.5f;
            float baseStaCx = w - safeRight - rightUsable * 0.5f;
            float pillCy = h - safeBottom - dp(25);
            float selCx = clamp(baseSelCx + groupDx[GROUP_SELECT] * w, safeLeft + pillW * 0.5f, w - safeRight - pillW * 0.5f);
            float selCy = clamp(pillCy + groupDy[GROUP_SELECT] * h, safeTop + pillH, h - safeBottom - pillH * 0.5f);
            float staCx = clamp(baseStaCx + groupDx[GROUP_START] * w, safeLeft + pillW * 0.5f, w - safeRight - pillW * 0.5f);
            float staCy = clamp(pillCy + groupDy[GROUP_START] * h, safeTop + pillH, h - safeBottom - pillH * 0.5f);
            rectSelect.set(selCx - pillW * 0.5f, selCy - pillH * 0.5f, selCx + pillW * 0.5f, selCy + pillH * 0.5f);
            rectStart.set(staCx - pillW * 0.5f, staCy - pillH * 0.5f, staCx + pillW * 0.5f, staCy + pillH * 0.5f);
            hitSelect.set(rectSelect.left - dp(12), selCy - dp(22), rectSelect.right + dp(12), selCy + dp(22));
            hitStart.set(rectStart.left - dp(12), staCy - dp(22), rectStart.right + dp(12), staCy + dp(22));
        } else {
            selectTiltDeg = 0f;
            float pillBottom = h - safeBottom - dp(14);
            float baseSelLeft = safeLeft + edgePad + dpadRadius * 2f + dp(14);
            float baseStaRight = w - safeRight - edgePad - dpadRadius * 2f - dp(14);
            float selLeft = clamp(baseSelLeft + groupDx[GROUP_SELECT] * w, safeLeft, w - safeRight - pillW);
            float selTop = clamp(pillBottom - pillH + groupDy[GROUP_SELECT] * h, safeTop, h - safeBottom - pillH);
            float staRight = clamp(baseStaRight + groupDx[GROUP_START] * w, safeLeft + pillW, w - safeRight);
            float staTop = clamp(pillBottom - pillH + groupDy[GROUP_START] * h, safeTop, h - safeBottom - pillH);
            rectSelect.set(selLeft, selTop, selLeft + pillW, selTop + pillH);
            rectStart.set(staRight - pillW, staTop, staRight, staTop + pillH);
            hitSelect.set(rectSelect.left - dp(8), rectSelect.top - dp(14), rectSelect.right + dp(8), rectSelect.bottom + dp(14));
            hitStart.set(rectStart.left - dp(8), rectStart.top - dp(14), rectStart.right + dp(8), rectStart.bottom + dp(14));
        }

        // Top-center floating Editor HUD bar geometry
        float barW = Math.min(w - safeLeft - safeRight - dp(24), dp(374));
        float barH = dp(40);
        float barLeft = (w - barW) * 0.5f;
        float barTop = safeTop + dp(10);
        editorBar.set(barLeft, barTop, barLeft + barW, barTop + barH);
        float pad = dp(5);
        float btnH = barH - pad * 2f;
        float x = barLeft + pad;
        edScaleDown.set(x, barTop + pad, x + dp(34), barTop + pad + btnH); x = edScaleDown.right + dp(40);
        edScaleUp.set(x, barTop + pad, x + dp(34), barTop + pad + btnH); x = edScaleUp.right + dp(8);
        edOpacity.set(x, barTop + pad, x + dp(68), barTop + pad + btnH);
        float doneW = dp(64);
        edDone.set(barLeft + barW - pad - doneW, barTop + pad, barLeft + barW - pad, barTop + pad + btnH);
        edReset.set(edDone.left - dp(6) - dp(58), barTop + pad, edDone.left - dp(6), barTop + pad + btnH);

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

    private int hitTestEditorBar(float x, float y) {
        if (edScaleDown.contains(x, y)) return 0;
        if (edScaleUp.contains(x, y)) return 1;
        if (edOpacity.contains(x, y)) return 2;
        if (edReset.contains(x, y)) return 3;
        if (edDone.contains(x, y)) return 4;
        return -1;
    }

    private int hitTestEditGroup(float x, float y) {
        float dx = x - dpadCx, dy = y - dpadCy;
        if ((dx * dx + dy * dy) <= (dpadRadius * 1.18f) * (dpadRadius * 1.18f)) return GROUP_DPAD;
        if (x >= faceBounds.left - dp(10) && x <= faceBounds.right + dp(10)
                && y >= faceBounds.top - dp(10) && y <= faceBounds.bottom + dp(10)) return GROUP_FACE;
        if (hasShoulders) {
            if (hitL1.contains(x, y)) return GROUP_L1;
            if (hitR1.contains(x, y)) return GROUP_R1;
            if (hasTriggers) {
                if (hitL2.contains(x, y)) return GROUP_L2;
                if (hitR2.contains(x, y)) return GROUP_R2;
            }
        }
        if (hitSelect.contains(x, y)) return GROUP_SELECT;
        if (hitStart.contains(x, y)) return GROUP_START;
        return GROUP_NONE;
    }

    private boolean handleEditTouch(MotionEvent event) {
        int action = event.getActionMasked();
        int idx = event.getActionIndex();
        int pid = event.getPointerId(idx);
        float x = event.getX(idx), y = event.getY(idx);
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int btn = hitTestEditorBar(x, y);
            if (btn >= 0) {
                editorBtnPointerId = pid;
                editorBtnActive = btn;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (editorBar.contains(x, y)) return true;
            if (dragPointerId == MotionEvent.INVALID_POINTER_ID) {
                int g = hitTestEditGroup(x, y);
                if (g != GROUP_NONE) {
                    dragGroup = g;
                    dragPointerId = pid;
                    dragStartX = x;
                    dragStartY = y;
                    dragOrigDx = groupDx[g];
                    dragOrigDy = groupDy[g];
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    invalidate();
                    return true;
                }
            }
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (dragPointerId != MotionEvent.INVALID_POINTER_ID && dragGroup != GROUP_NONE) {
                int pIdx = event.findPointerIndex(dragPointerId);
                if (pIdx >= 0 && getWidth() > 0 && getHeight() > 0) {
                    // Pure 1:1 direct manipulation — zero easing, zero lag.
                    groupDx[dragGroup] = clamp(dragOrigDx + (event.getX(pIdx) - dragStartX) / getWidth(), -0.45f, 0.45f);
                    groupDy[dragGroup] = clamp(dragOrigDy + (event.getY(pIdx) - dragStartY) / getHeight(), -0.45f, 0.45f);
                    computeLayout(getWidth(), getHeight());
                    invalidate();
                }
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            if (pid == editorBtnPointerId) {
                int btn = editorBtnActive;
                editorBtnPointerId = MotionEvent.INVALID_POINTER_ID;
                editorBtnActive = -1;
                if (hitTestEditorBar(x, y) == btn) {
                    if (btn == 0) {
                        padScale = clamp(Math.round((padScale - 0.05f) * 20f) / 20f, 0.70f, 1.35f);
                        savePadLayout(); computeLayout(getWidth(), getHeight());
                    } else if (btn == 1) {
                        padScale = clamp(Math.round((padScale + 0.05f) * 20f) / 20f, 0.70f, 1.35f);
                        savePadLayout(); computeLayout(getWidth(), getHeight());
                    } else if (btn == 2) {
                        int curIdx = 0;
                        for (int i = 0; i < ALPHA_STEPS.length; i++) {
                            if (Math.abs(userAlpha - ALPHA_STEPS[i]) < 0.08f) { curIdx = i; break; }
                        }
                        userAlpha = ALPHA_STEPS[(curIdx + 1) % ALPHA_STEPS.length];
                        savePadLayout();
                    } else if (btn == 3) {
                        resetPadLayout();
                    } else if (btn == 4) {
                        savePadLayout();
                        setEditMode(false);
                        if (listener != null) listener.onEditModeDone();
                        return true;
                    }
                }
                invalidate();
                return true;
            }
            if (pid == dragPointerId) {
                dragPointerId = MotionEvent.INVALID_POINTER_ID;
                dragGroup = GROUP_NONE;
                savePadLayout();
                invalidate();
                return true;
            }
            return true;
        } else if (action == MotionEvent.ACTION_CANCEL) {
            dragPointerId = MotionEvent.INVALID_POINTER_ID;
            dragGroup = GROUP_NONE;
            editorBtnPointerId = MotionEvent.INVALID_POINTER_ID;
            editorBtnActive = -1;
            invalidate();
            return true;
        }
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (getVisibility() != VISIBLE) return false;
        if (editMode) return handleEditTouch(event);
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
            if (controlsVisible && hitQs.contains(x, y)) {
                qsPointerId = actionPointerId;
                qsPressed = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (controlsVisible && hitFf.contains(x, y)) {
                ffPointerId = actionPointerId;
                ffPressed = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (controlsVisible && isAnalogPlatform(platform) && hitStickMode.contains(x, y)) {
                stickModePointerId = actionPointerId;
                stickModePressed = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            if (!controlsVisible) {
                return false;
            }
            cancelVisibilityFade();
            if (showStickControl()) {
                float sx = x - stickCx;
                float sy = y - stickCy;
                if (stickPointerId == MotionEvent.INVALID_POINTER_ID && (sx * sx + sy * sy) <= stickGrabRadius * stickGrabRadius) {
                    stickPointerId = actionPointerId;
                }
            }
            if (showDpadControl() && actionPointerId != stickPointerId) {
                float dx = x - dpadCx;
                float dy = y - dpadCy;
                if (dpadPointerId == MotionEvent.INVALID_POINTER_ID && (dx * dx + dy * dy) <= dpadGrabRadius * dpadGrabRadius) {
                    dpadPointerId = actionPointerId;
                }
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
            if (qsPointerId != MotionEvent.INVALID_POINTER_ID) {
                int idx = event.findPointerIndex(qsPointerId);
                qsPressed = idx >= 0 && hitQs.contains(event.getX(idx), event.getY(idx));
            }
            if (ffPointerId != MotionEvent.INVALID_POINTER_ID) {
                int idx = event.findPointerIndex(ffPointerId);
                ffPressed = idx >= 0 && hitFf.contains(event.getX(idx), event.getY(idx));
            }
            if (stickModePointerId != MotionEvent.INVALID_POINTER_ID) {
                int idx = event.findPointerIndex(stickModePointerId);
                stickModePressed = idx >= 0 && hitStickMode.contains(event.getX(idx), event.getY(idx));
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
            if (actionPointerId == qsPointerId) {
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                boolean fire = qsPressed && hitQs.contains(x, y);
                qsPointerId = MotionEvent.INVALID_POINTER_ID;
                qsPressed = false;
                if (fire && listener != null) listener.onQuickSaveRequested();
                invalidate();
            }
            if (actionPointerId == ffPointerId) {
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                boolean fire = ffPressed && hitFf.contains(x, y);
                ffPointerId = MotionEvent.INVALID_POINTER_ID;
                ffPressed = false;
                if (fire && listener != null) listener.onToggleFastForwardRequested();
                invalidate();
            }
            if (actionPointerId == stickModePointerId) {
                float x = event.getX(actionIndex);
                float y = event.getY(actionIndex);
                boolean fire = stickModePressed && hitStickMode.contains(x, y);
                stickModePointerId = MotionEvent.INVALID_POINTER_ID;
                stickModePressed = false;
                if (fire) cycleLeftControlMode();
                invalidate();
                return true;
            }
            if (actionPointerId == stickPointerId) {
                stickPointerId = MotionEvent.INVALID_POINTER_ID;
                stickKnobX = stickCx;
                stickKnobY = stickCy;
                if (listener != null) listener.onAnalogChanged(0, 0);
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

                if (pid == stickPointerId && showStickControl()) {
                    float dx = x - stickCx, dy = y - stickCy;
                    float maxR = stickRadius * 0.72f;
                    float dist = (float) Math.sqrt(dx * dx + dy * dy);
                    float mag = Math.min(1f, dist / Math.max(1f, maxR));
                    float nx = dist > 0.5f ? dx / dist : 0f;
                    float ny = dist > 0.5f ? dy / dist : 0f;
                    stickKnobX = stickCx + nx * maxR * mag;
                    stickKnobY = stickCy + ny * maxR * mag;
                    if (listener != null) {
                        listener.onAnalogChanged(Math.round(nx * mag * 32767f), Math.round(ny * mag * 32767f));
                    }
                    ownsAnyPointer = true;
                    continue;
                }
                if (pid == dpadPointerId && showDpadControl()) {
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
            pulseHaptic(false);
        } else if (newDpad != 0 && newDpad != lastDpadMask) {
            pulseHaptic(true);
        }

        boolean changed = newMask != currentMask;
        currentMask = newMask;
        lastDpadMask = newDpad;
        if (newMask != lastEmittedMask) {
            lastEmittedMask = newMask;
            if (listener != null) listener.onPadMaskChanged(newMask);
        }
        if (changed || togglePressed || menuPressed || qsPressed || ffPressed || stickModePressed
                || (showStickControl() && stickPointerId != MotionEvent.INVALID_POINTER_ID)) {
            invalidate();
        }
        return ownsAnyPointer;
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
        if (!editMode) {
            drawCornerChrome(canvas);
        }

        if (controlsAlpha <= 0.01f && !editMode) return;
        float a = editMode ? Math.max(0.76f, userAlpha) : (controlsAlpha * userAlpha);

        if (getHeight() > getWidth()) {
            drawPortraitHandheldDeck(canvas, a);
        } else if (hasWideBezels) {
            drawHardwareBezelDetails(canvas, a);
        }

        if (showDpadControl()) {
            drawUnifiedDpad(canvas, a);
        }
        if (showStickControl()) {
            drawAnalogStick(canvas, a);
        }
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

        if (editMode) {
            drawEditGuidesAndBar(canvas);
        }
    }

    private void drawEditGuidesAndBar(Canvas canvas) {
        // Subtle dashed wireframe bounds around each movable control
        drawGroupGuideCircle(canvas, dpadCx, dpadCy, dpadRadius * 1.08f, dragGroup == GROUP_DPAD);
        drawGroupGuideRect(canvas, faceBounds, dp(14), dragGroup == GROUP_FACE);
        if (hasShoulders) {
            drawGroupGuideRect(canvas, rectL1, dp(10), dragGroup == GROUP_L1);
            drawGroupGuideRect(canvas, rectR1, dp(10), dragGroup == GROUP_R1);
            if (hasTriggers) {
                drawGroupGuideRect(canvas, rectL2, dp(10), dragGroup == GROUP_L2);
                drawGroupGuideRect(canvas, rectR2, dp(10), dragGroup == GROUP_R2);
            }
        }
        drawGroupGuideRect(canvas, rectSelect, dp(10), dragGroup == GROUP_SELECT);
        drawGroupGuideRect(canvas, rectStart, dp(10), dragGroup == GROUP_START);

        // Top-center floating matte editor toolbar
        float br = editorBar.height() * 0.5f;
        fillPaint.setColor(0xF014141A);
        canvas.drawRoundRect(editorBar, br, br, fillPaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(1f)));
        strokePaint.setColor(0x44FFFFFF);
        canvas.drawRoundRect(editorBar, br, br, strokePaint);

        drawEditorPill(canvas, edScaleDown, "−", false, editorBtnActive == 0);
        textPaint.setTextSize(dp(11.5f));
        textPaint.setColor(0xFFF0F0F5);
        float scaleCx = (edScaleDown.right + edScaleUp.left) * 0.5f;
        float barBase = editorBar.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
        canvas.drawText(Math.round(padScale * 100f) + "%", scaleCx, barBase, textPaint);
        drawEditorPill(canvas, edScaleUp, "+", false, editorBtnActive == 1);
        drawEditorPill(canvas, edOpacity, "α " + Math.round(userAlpha * 100f) + "%", false, editorBtnActive == 2);
        drawEditorPill(canvas, edReset, "Reset", false, editorBtnActive == 3);
        drawEditorPill(canvas, edDone, "Done", true, editorBtnActive == 4);
    }

    private void drawGroupGuideCircle(Canvas canvas, float cx, float cy, float r, boolean active) {
        dashPaint.setColor(active ? 0xFFF5F5F7 : 0x66FFFFFF);
        canvas.drawCircle(cx, cy, r, dashPaint);
    }

    private void drawGroupGuideRect(Canvas canvas, RectF rect, float radius, boolean active) {
        tmpRect.set(rect.left - dp(4), rect.top - dp(4), rect.right + dp(4), rect.bottom + dp(4));
        dashPaint.setColor(active ? 0xFFF5F5F7 : 0x66FFFFFF);
        canvas.drawRoundRect(tmpRect, radius, radius, dashPaint);
    }

    private void drawEditorPill(Canvas canvas, RectF r, String label, boolean primary, boolean pressed) {
        float cr = r.height() * 0.5f;
        fillPaint.setColor(primary ? (pressed ? 0xFFDCDCE4 : 0xFFF5F5F7) : (pressed ? 0xFF3E3E48 : 0xFF26262F));
        canvas.drawRoundRect(r, cr, cr, fillPaint);
        textPaint.setTextSize(dp(11.5f));
        textPaint.setColor(primary ? 0xFF0E0E10 : 0xFFF0F0F5);
        float base = r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f;
        canvas.drawText(label, r.centerX(), base, textPaint);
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

        if (controlsVisible) {
            // Subtle QS (Quick Save) & FF (2× Fast-Forward) bezel pills
            fillPaint.setColor(qsPressed ? 0xFF3A3A44 : idleFill);
            canvas.drawRoundRect(rectQs, r, r, fillPaint);
            strokePaint.setColor(qsPressed ? 0x66FFFFFF : idleStroke);
            canvas.drawRoundRect(rectQs, r, r, strokePaint);
            textPaint.setTextSize(dp(10.5f));
            textPaint.setColor(0xDCE8E8EE);
            canvas.drawText("QS", rectQs.centerX(), rectQs.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint);

            fillPaint.setColor(fastForwardActive ? 0xFFF5F5F7 : (ffPressed ? 0xFF3A3A44 : idleFill));
            canvas.drawRoundRect(rectFf, r, r, fillPaint);
            strokePaint.setColor(fastForwardActive ? 0xFFFFFFFF : (ffPressed ? 0x66FFFFFF : idleStroke));
            canvas.drawRoundRect(rectFf, r, r, strokePaint);
            textPaint.setColor(fastForwardActive ? 0xFF0E0E10 : 0xDCE8E8EE);
            canvas.drawText("FF", rectFf.centerX(), rectFf.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint);

            if (isAnalogPlatform(platform)) {
                boolean activeAnalog = leftMode != LEFT_MODE_DPAD;
                fillPaint.setColor(activeAnalog ? 0xFF232833 : (stickModePressed ? 0xFF3A3A44 : idleFill));
                canvas.drawRoundRect(rectStickMode, r, r, fillPaint);
                strokePaint.setColor(activeAnalog ? 0x77FFFFFF : (stickModePressed ? 0x66FFFFFF : idleStroke));
                canvas.drawRoundRect(rectStickMode, r, r, strokePaint);
                textPaint.setTextSize(dp(10.2f));
                textPaint.setColor(activeAnalog ? 0xFFF5F5F7 : 0xDCE8E8EE);
                canvas.drawText(LEFT_MODE_SHORT[leftMode], rectStickMode.centerX(),
                        rectStickMode.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint);
            }
        }
    }

    private void drawAnalogStick(Canvas canvas, float a) {
        float wellR = stickRadius * 0.96f;
        fillPaint.setColor(withAlpha(skinMode == SKIN_SNES ? 0x383840 : 0x0E0E12, a, hasWideBezels ? 0xFF : 0x80));
        canvas.drawCircle(stickCx, stickCy, wellR, fillPaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(1.1f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x22));
        canvas.drawCircle(stickCx, stickCy, wellR, strokePaint);

        float knobR = stickRadius * 0.52f;
        shadowPaint.setColor(withAlpha(0x000000, a, 0x80));
        canvas.drawCircle(stickKnobX, stickKnobY + dp(2.4f), knobR, shadowPaint);
        int capCol = skinMode == SKIN_SNES ? 0x585862 : (skinMode == SKIN_PURPLE ? 0x503A88 : 0x2E2E37);
        fillPaint.setColor(withAlpha(capCol, a, 0xFF));
        canvas.drawCircle(stickKnobX, stickKnobY, knobR, fillPaint);
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x34));
        canvas.drawCircle(stickKnobX, stickKnobY, knobR, strokePaint);
        // Concave inner ring
        strokePaint.setColor(withAlpha(0x000000, a, 0x55));
        canvas.drawCircle(stickKnobX, stickKnobY, knobR * 0.62f, strokePaint);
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

    /** Sculpted Analogue Pocket-inspired handheld deck plate, machined rim, speaker grille & Power LED. */
    private void drawPortraitHandheldDeck(Canvas canvas, float a) {
        float w = getWidth(), h = getHeight();
        float deckTop = h * 0.625f;
        int deckColTop = skinMode == SKIN_SNES ? 0x292A33 : (skinMode == SKIN_PURPLE ? 0x1D1333 : 0x17181E);
        int deckColBot = skinMode == SKIN_SNES ? 0x1E1F26 : (skinMode == SKIN_PURPLE ? 0x120B21 : 0x0E0F13);
        fillPaint.setShader(new LinearGradient(0f, deckTop, 0f, h,
                withAlpha(deckColTop, a, 0xFA),
                withAlpha(deckColBot, a, 0xFF),
                Shader.TileMode.CLAMP));
        canvas.drawRect(0f, deckTop, w, h, fillPaint);
        fillPaint.setShader(null);
        // Subtle machined top shoulder bevel & recessed specular hairline
        strokePaint.setStrokeWidth(Math.max(1f, dp(1f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x28));
        canvas.drawLine(dp(18), deckTop + 0.5f, w - dp(18), deckTop + 0.5f, strokePaint);
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.8f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x10));
        canvas.drawLine(0f, deckTop + dp(2), w, deckTop + dp(2), strokePaint);
        // Subtle recessed inner console bezel corners flanking the lower deck
        float padX = dp(10), padTop = deckTop + dp(10), padBot = h - Math.max(dp(10), safeBottom * 0.4f);
        if (padBot > padTop + dp(40)) {
            tmpRect.set(padX, padTop, w - padX, padBot);
            strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x0D));
            canvas.drawRoundRect(tmpRect, dp(22), dp(22), strokePaint);
        }
        drawHardwareBezelDetails(canvas, a);
    }

    /** Engraved 6-slot diagonal speaker grille + subtle hardware Power LED (green=1×, amber=2× FF, ivory=Saved). */
    private void drawHardwareBezelDetails(Canvas canvas, float a) {
        float w = getWidth(), h = getHeight();
        boolean isPortrait = h > w;
        // Speaker grille slits tucked cleanly in lower-right corner bezel
        float gx = w - safeRight - dp(isPortrait ? 48 : 38);
        float gy = h - safeBottom - dp(isPortrait ? 18 : 10);
        strokePaint.setStrokeWidth(Math.max(1.2f, dp(1.8f)));
        strokePaint.setColor(withAlpha(0x000000, a, 0x99));
        for (int i = 0; i < 6; i++) {
            float sx = gx + i * dp(5.2f);
            canvas.drawLine(sx, gy, sx + dp(4.5f), gy - dp(10.5f), strokePaint);
        }
        strokePaint.setStrokeWidth(Math.max(1f, dp(0.8f)));
        strokePaint.setColor(withAlpha(0xFFFFFF, a, 0x12));
        for (int i = 0; i < 6; i++) {
            float sx = gx + i * dp(5.2f) + dp(0.9f);
            canvas.drawLine(sx, gy, sx + dp(4.5f), gy - dp(10.5f), strokePaint);
        }
        // Hardware Power LED dot
        boolean savedFlash = android.os.SystemClock.elapsedRealtime() < saveLedFlashUntilMs;
        int ledRgb = savedFlash ? 0xF5F5F7 : (fastForwardActive ? 0xF59E0B : 0x34D399);
        float ledX = isPortrait ? (w * 0.5f) : (safeLeft + dp(20));
        float ledY = isPortrait ? (h * 0.625f + dp(14)) : (h - safeBottom - dp(14));
        fillPaint.setColor(withAlpha(ledRgb, a, savedFlash ? 0x66 : 0x3C));
        canvas.drawCircle(ledX, ledY, dp(5.5f), fillPaint);
        fillPaint.setColor(withAlpha(ledRgb, a, 0xEE));
        canvas.drawCircle(ledX, ledY, dp(2.4f), fillPaint);
    }
}
