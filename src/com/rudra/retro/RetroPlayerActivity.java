package com.rudra.retro;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.hardware.input.InputManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Base64;
import android.view.InputDevice;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;

/** Native, offline libretro player (NES, SNES, GB/GBC/GBA, Genesis/SMS/GG/Sega CD/SG-1000, PlayStation, CPS1-3/Neo Geo/Arcade) with bounded input, audio and save workers. */
public final class RetroPlayerActivity extends Activity implements InputManager.InputDeviceListener {
    private volatile int audioRate = 48000;
    private static final int MAX_STATE_BYTES = 128 * 1024 * 1024;
    private static final int MAX_ENCODED_STATE_BYTES = ((MAX_STATE_BYTES + 2) / 3) * 4;
    // Android's JSON writer can escape '/' in Base64 as two bytes.
    private static final int MAX_STATE_FILE_BYTES = MAX_ENCODED_STATE_BYTES * 2 + 1024;
    private static final String FCEUMM_CORE_ID = "fceumm-77468e568d9fe9c48d684ca911f1a3fe7259fdf7";
    private static final int MAX_THUMB_B64_BYTES = 512 * 1024;
    private static final java.util.Set<String> ARCADE_BIOS_FILES = new java.util.HashSet<>(java.util.Arrays.asList(
            "neogeo.zip", "pgm.zip", "skns.zip", "qsound.zip", "qsound_hle.zip",
            "awbios.zip", "naomi.zip", "decocass.zip", "isgsm.zip", "midssio.zip",
            "nmk004.zip", "ym2608.zip", "cchip.zip"
    ));

    private static final Object GLOBAL_NATIVE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicLong NATIVE_GENERATION = new java.util.concurrent.atomic.AtomicLong();
    private static volatile long activeNativeGeneration;
    private static final ExecutorService NATIVE_SHUTDOWN_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Detox-Retro-Shutdown");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService saveIo = Executors.newSingleThreadExecutor();
    private final ExecutorService raIo = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Detox-Retro-RA");
        t.setDaemon(true);
        return t;
    });
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Object nativeLock = GLOBAL_NATIVE_LOCK;
    private final Object audioLock = new Object();
    private final Map<Integer, String> devices = new HashMap<>();
    private final Map<Integer, Integer> keys = new HashMap<>(), axes = new HashMap<>();

    private InputManager inputManager;
    private RetroLibrary library;
    private RetroLibrary.Game game;
    private RetroGameView gameView;
    private RetroVirtualGamepadView virtualGamepad;
    private boolean touchChromeEnabled;
    private boolean virtualGamepadManualShow;
    private boolean editingGamepad;
    private boolean autoHideNoticeShown;
    private volatile boolean remoteAutoHidePosted;
    private int safeLeft, safeTop, safeRight, safeBottom;
    private TextView status;
    private LinearLayout loadingOverlay;
    private CircuitBoardLoaderDrawable circuitLoader;
    private RetroLaunchIndicator launchIndicator;
    private AlertDialog menu;
    private volatile PhoneCompanionServer ownedPairingServer;
    private String gameId, romHash;
    private volatile String pendingError, raError;
    private volatile boolean playStation;
    private volatile boolean usingFba2012;
    private volatile String currentPlatform = "NES";
    private int displayFilter;
    private int bezelMode = RetroGameView.BEZEL_FRAME;
    private boolean smoothFilter;
    private boolean fillScreen = true;
    private boolean autoResume = true;
    private boolean autoSaveOnPause = true;
    private volatile boolean turboEnabled;
    private int turboFrameTick;
    private volatile int virtualAnalogX, virtualAnalogY;
    private final android.graphics.RectF ndsDestRect = new android.graphics.RectF();
    private static final int REQ_EXPORT_SAVE = 9101;
    private static final int REQ_IMPORT_SAVE = 9102;
    private boolean swapFaceButtons;
    private boolean showFpsHud;
    private volatile boolean runAheadEnabled;
    private volatile boolean runAheadDisabledToastShown;
    private volatile boolean rewindAllowed = true;
    private volatile int speedMode; // 0 = 1x, 1 = 2x Fast, 2 = 0.5x Slow-Mo
    private static final int MAX_REWIND_STATES = 24;
    private static final int MAX_REWIND_STATE_BYTES = 512 * 1024;
    private static final int MAX_REWIND_TOTAL_BYTES = 6 * 1024 * 1024;
    private static final long SNAP_INTERVAL_MS = 12_000L;
    private final java.util.ArrayDeque<byte[]> rewindBuffer = new java.util.ArrayDeque<>();
    private long rewindTotalBytes;
    private int rewindFrameTick;
    private int snapFrameIndex;
    private long lastSnapAtMs;
    private Map<Integer, Integer> customRemap;
    private RetroAchievementsClient.GameAchievements raGame;
    private volatile boolean raSessionActive;
    private static final long RA_PING_INTERVAL_MS = 120_000L;
    private final Runnable raPingTask = new Runnable() {
        @Override public void run() {
            if (closed || !resumed || !raSessionActive || raGame == null) return;
            final int gid = raGame.gameId;
            final String title = raGame.gameTitle == null || raGame.gameTitle.isEmpty() ? currentPlatform : raGame.gameTitle;
            final String presence = "Playing " + title + " on Rudra TV";
            raIo.execute(() -> {
                if (closed || !raSessionActive) return;
                try { RetroAchievementsClient.ping(RetroPlayerActivity.this, gid, presence); }
                catch (Exception ignored) { }
            });
            ui.postDelayed(this, RA_PING_INTERVAL_MS);
        }
    };
    private LinearLayout raToastOverlay;
    private TextView raToastTitle, raToastSubtitle, fpsHudOverlay;
    private long playSessionStartMs;
    private RetroChdStaging.Disc stagedDisc;
    private AtomicFile memoryCard;
    private AtomicFile saveRamFile;
    private volatile double fps = 60.0;
    private float audioVolume = 0.85f;
    private int trackSampleRate;
    private long inputSequence;
    private volatile boolean ready, resumed, closed, pausedMenu, muted, fastForward, runnerOn, audioOn, nativeStarted, firstFramePresented, fatalError;
    private volatile long nativeGeneration;
    private boolean selectStartHeld;
    private Thread runnerThread;
    private volatile Thread audioThread;
    private AudioTrack audioTrack;
    private volatile boolean releaseAudioOnThreadExit;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        configureImmersiveWindow();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyRetroPrefsSnapshot(getIntent());
        gameId = getIntent().getStringExtra("game");
        library = new RetroLibrary(this);
        boolean smartSafeMode = DetoxSmartEngine.recordRetroLaunchStart(this, gameId);
        DetoxSmartEngine.recordLastContext(this, "retro", "Retro Station");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff05080d);
        root.setFocusable(true);
        root.setFocusableInTouchMode(false);
        root.requestFocus();
        android.content.SharedPreferences cfg = getSharedPreferences("config", 0);
        touchChromeEnabled = hasTouchscreenHardware() && !isTelevisionDevice();
        displayFilter = smartSafeMode ? RetroGameView.DISPLAY_OFF
                : cfg.getInt("retroDisplayFilter", cfg.getBoolean("retroCrtScanlines", false) ? RetroGameView.DISPLAY_CRT : RetroGameView.DISPLAY_OFF);
        bezelMode = touchChromeEnabled
                ? cfg.getInt("retroMobileBezelMode", RetroGameView.BEZEL_OFF)
                : cfg.getInt("retroBezelMode", RetroGameView.BEZEL_FRAME);
        smoothFilter = !smartSafeMode && cfg.getBoolean("retroSmoothFilter", false);
        if (smartSafeMode) android.widget.Toast.makeText(this, "Safe mode active for smooth play", android.widget.Toast.LENGTH_SHORT).show();
        autoResume = cfg.getBoolean("retroAutoResume", true);
        swapFaceButtons = cfg.getBoolean("retroSwapFaceButtons", false);
        showFpsHud = cfg.getBoolean("retroShowFps", false);
        runAheadEnabled = cfg.getBoolean("retroRunAhead", false);
        if (!cfg.getBoolean("retroAudioUnmuteV131", false)) {
            cfg.edit().putBoolean("retroStartMuted", false).putBoolean("retroAudioUnmuteV131", true).apply();
        }
        muted = cfg.getBoolean("retroStartMuted", false);
        audioVolume = Math.max(10, Math.min(100, cfg.getInt("retroAudioVolume", 100))) / 100f;
        gameView = new RetroGameView(this);
        gameView.setBackdropColor(touchChromeEnabled ? 0xFF111115 : Color.BLACK);
        gameView.setBezelSeamColor(touchChromeEnabled ? 0xFF26262E : 0);
        gameView.setDisplayFilter(displayFilter);
        gameView.setBezelMode(bezelMode);
        gameView.setSmoothFilter(smoothFilter);
        gameView.setOnTouchListener((v, ev) -> {
            if (!"NDS".equals(currentPlatform) || !ready || pausedMenu || closed) return false;
            int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                synchronized (nativeLock) { if (isActiveNativeLocked()) RetroNativeBridge.nativeSetPointer(false, 0, 0); }
                return true;
            }
            gameView.copyDestinationRect(ndsDestRect);
            if (ndsDestRect.isEmpty()) return false;
            float x = ev.getX(), y = ev.getY();
            if (x < ndsDestRect.left || x > ndsDestRect.right || y < ndsDestRect.top || y > ndsDestRect.bottom) {
                synchronized (nativeLock) { if (isActiveNativeLocked()) RetroNativeBridge.nativeSetPointer(false, 0, 0); }
                return false;
            }
            int nx = Math.round(((x - ndsDestRect.left) / ndsDestRect.width()) * 65534f - 32767f);
            int ny = Math.round(((y - ndsDestRect.top) / ndsDestRect.height()) * 65534f - 32767f);
            synchronized (nativeLock) { if (isActiveNativeLocked()) RetroNativeBridge.nativeSetPointer(true, nx, ny); }
            return true;
        });
        autoSaveOnPause = getSharedPreferences("config", 0).getBoolean("retroAutoSaveOnPause", true);
        turboEnabled = getSharedPreferences("config", 0).getBoolean("retroTurboAB", false);
        root.addView(gameView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        virtualGamepad = new RetroVirtualGamepadView(this, new RetroVirtualGamepadView.Listener() {
            @Override public void onPadMaskChanged(int mask) {
                RetroInputHub.setVirtualMask(mask);
            }
            @Override public void onMenuRequested() {
                if (!closed && resumed) {
                    if (ready) pauseMenu(); else finish();
                }
            }
            @Override public void onControlsVisibilityChanged(boolean visible) {
                virtualGamepadManualShow = visible;
                if (!visible) RetroInputHub.clearVirtualInput();
                updateHudInsets();
            }
            @Override public void onEditModeDone() {
                editingGamepad = false;
                resumeGame();
            }
            @Override public void onAnalogChanged(int ax, int ay) {
                virtualAnalogX = ax;
                virtualAnalogY = ay;
            }
            @Override public void onLeftModeChanged(int mode) {
                int clamped = mode == RetroVirtualGamepadView.LEFT_MODE_ANALOG
                        ? RetroVirtualGamepadView.LEFT_MODE_ANALOG : RetroVirtualGamepadView.LEFT_MODE_DPAD;
                Toast.makeText(RetroPlayerActivity.this,
                        "Controls: " + RetroVirtualGamepadView.LEFT_MODE_LABELS[clamped], Toast.LENGTH_SHORT).show();
            }
            @Override public void onQuickSaveRequested() {
                if (ready && !closed && !pausedMenu) {
                    if (!RetroEmulators.supportsSaveStates(currentPlatform)) {
                        Toast.makeText(RetroPlayerActivity.this, currentPlatform + " uses in-game Memory Card saves", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (virtualGamepad != null) virtualGamepad.flashSaveLed();
                    save(0, false);
                }
            }
            @Override public void onToggleFastForwardRequested() {
                if (!ready || closed) return;
                speedMode = (speedMode == 1) ? 0 : 1;
                fastForward = (speedMode == 1);
                if (virtualGamepad != null) virtualGamepad.setFastForwardActive(fastForward);
                synchronized (nativeLock) {
                    if (isActiveNativeLocked()) {
                        RetroNativeBridge.nativeSetFastForward(fastForward);
                        RetroNativeBridge.nativeFlushAudio();
                    }
                }
                Toast.makeText(RetroPlayerActivity.this, fastForward ? "2× Fast Forward" : "1× Normal Speed", Toast.LENGTH_SHORT).show();
            }
        });
        virtualGamepad.setAccentColor(RetroStationUI.retroAccentColor(this));
        virtualGamepad.setControlsVisible(touchChromeEnabled && !hasConnectedHardwareGamepad(), false);
        virtualGamepad.setVisibility(View.GONE);
        root.addView(virtualGamepad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        fpsHudOverlay = new TextView(this);
        fpsHudOverlay.setTextColor(0xFF9FE8EF);
        fpsHudOverlay.setTextSize(11);
        fpsHudOverlay.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        fpsHudOverlay.setMinEms(8);
        fpsHudOverlay.setGravity(Gravity.CENTER);
        fpsHudOverlay.setPadding(dp(9), dp(4), dp(9), dp(4));
        android.graphics.drawable.GradientDrawable fpsBg = new android.graphics.drawable.GradientDrawable();
        fpsBg.setCornerRadius(dp(8));
        fpsBg.setColor(0xB809121B);
        fpsBg.setStroke(Math.max(1, dp(1)), 0x559FE8EF);
        fpsHudOverlay.setBackground(fpsBg);
        fpsHudOverlay.setText("--.- fps");
        fpsHudOverlay.setVisibility(showFpsHud ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams fpsLp = new FrameLayout.LayoutParams(-2, -2);
        fpsLp.gravity = Gravity.TOP | Gravity.START;
        fpsLp.topMargin = dp(14);
        fpsLp.leftMargin = dp(18);
        root.addView(fpsHudOverlay, fpsLp);

        raToastOverlay = new LinearLayout(this);
        raToastOverlay.setOrientation(LinearLayout.VERTICAL);
        raToastOverlay.setPadding(dp(16), dp(11), dp(18), dp(11));
        android.graphics.drawable.GradientDrawable raBg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{0xEE182032, 0xEC271C38});
        raBg.setCornerRadius(dp(14));
        raBg.setStroke(Math.max(2, dp(1)), 0xCCFFD86B);
        raToastOverlay.setBackground(raBg);
        raToastOverlay.setVisibility(View.GONE);
        raToastTitle = new TextView(this);
        raToastTitle.setTextColor(0xFFFFD86B);
        raToastTitle.setTextSize(12);
        raToastTitle.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        raToastSubtitle = new TextView(this);
        raToastSubtitle.setTextColor(0xFFE6F4FF);
        raToastSubtitle.setTextSize(11);
        raToastOverlay.addView(raToastTitle);
        raToastOverlay.addView(raToastSubtitle);
        FrameLayout.LayoutParams raLp = new FrameLayout.LayoutParams(-2, -2);
        raLp.gravity = Gravity.TOP | Gravity.END;
        raLp.topMargin = dp(18);
        raLp.rightMargin = dp(20);
        root.addView(raToastOverlay, raLp);
        loadingOverlay=new LinearLayout(this);loadingOverlay.setOrientation(LinearLayout.VERTICAL);
        loadingOverlay.setGravity(Gravity.CENTER_HORIZONTAL);loadingOverlay.setPadding(dp(20),dp(16),dp(20),dp(16));
        loadingOverlay.setBackground(DetoxDialogStyle.menuSurface(dp(18),dp(1)));
        circuitLoader=new CircuitBoardLoaderDrawable("Loading");
        ImageView circuitView=new ImageView(this);
        circuitView.setImageDrawable(circuitLoader);
        circuitView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        loadingOverlay.addView(circuitView,new LinearLayout.LayoutParams(dp(264),dp(165)));
        status = new TextView(this);
        status.setText("Loading game…");
        status.setTextColor(0xffe6f7ff);
        status.setTextSize(13);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0,dp(4),0,dp(10));
        status.setContentDescription("Loading game");
        loadingOverlay.addView(status,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        launchIndicator=new RetroLaunchIndicator(this);
        loadingOverlay.addView(launchIndicator,new LinearLayout.LayoutParams(dp(200),dp(10)));
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.gravity = Gravity.CENTER;
        root.addView(loadingOverlay, statusParams);
        android.content.SharedPreferences motionPrefs=getSharedPreferences("config",0);
        boolean launchMotion=TvMotionPolicy.motionAllowed(motionPrefs.getBoolean("gamingMotion",true),
                motionPrefs.contains("launcherMotionPreset"),motionPrefs.getInt("launcherMotionPreset",0),
                motionPrefs.getInt("launcherAnimationMode",0),Build.VERSION.SDK_INT<26
                        ||android.animation.ValueAnimator.areAnimatorsEnabled());
        circuitLoader.setMotionAllowed(launchMotion);
        circuitLoader.start();
        launchIndicator.setRunning(launchMotion);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 28 && insets != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    safeLeft = cutout.getSafeInsetLeft();
                    safeTop = cutout.getSafeInsetTop();
                    safeRight = cutout.getSafeInsetRight();
                    safeBottom = cutout.getSafeInsetBottom();
                } else {
                    safeLeft = safeTop = safeRight = safeBottom = 0;
                }
                if (virtualGamepad != null) virtualGamepad.setSafeInsets(safeLeft, safeTop, safeRight, safeBottom);
                if (gameView != null) gameView.setPortraitTopInset(safeTop);
                updateHudInsets();
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 20) root.requestApplyInsets();

        inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        RetroInputIpc.ensureRetroListener();
        RetroInputIpc.sendQueryServer();
        io.execute(this::loadGame);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void configureImmersiveWindow() {
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            if (lp.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
        }
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private boolean isTelevisionDevice() {
        UiModeManager uiMode = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        return uiMode != null && uiMode.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    private boolean hasTouchscreenHardware() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    private boolean hasConnectedHardwareGamepad() {
        int[] ids = InputDevice.getDeviceIds();
        if (ids == null) return false;
        for (int id : ids) {
            InputDevice dev = InputDevice.getDevice(id);
            if (dev == null || dev.isVirtual()) continue;
            int src = dev.getSources();
            if ((src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) {
                return true;
            }
            if ((src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    && (src & InputDevice.SOURCE_CLASS_JOYSTICK) != 0
                    && dev.getMotionRange(MotionEvent.AXIS_X) != null
                    && dev.getMotionRange(MotionEvent.AXIS_Y) != null) {
                String name = dev.getName() == null ? "" : dev.getName().toLowerCase(java.util.Locale.ROOT);
                if (!name.contains("sensor") && !name.contains("accel") && !name.contains("gyro")) {
                    return true;
                }
            }
        }
        return false;
    }

    private void updateHudInsets() {
        if (fpsHudOverlay != null && fpsHudOverlay.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fpsHudOverlay.getLayoutParams();
            boolean padShown = virtualGamepad != null && virtualGamepad.getVisibility() == View.VISIBLE
                    && virtualGamepad.areControlsVisible();
            boolean hasShoulderRow = padShown && (
                    "PlayStation".equals(currentPlatform) || "SNES".equals(currentPlatform)
                    || "GBA".equals(currentPlatform) || "Genesis".equals(currentPlatform)
                    || RetroEmulators.isDiscPlatform(currentPlatform) || "N64".equals(currentPlatform)
                    || "NDS".equals(currentPlatform) || RetroEmulators.isArcadePlatform(currentPlatform));
            int topOffset = touchChromeEnabled
                    ? (hasShoulderRow ? (("PlayStation".equals(currentPlatform) || "PS2".equals(currentPlatform)
                        || "GameCube".equals(currentPlatform) || "Wii".equals(currentPlatform)) ? dp(118) : dp(86)) : dp(46))
                    : dp(14);
            lp.leftMargin = safeLeft + dp(14);
            lp.topMargin = safeTop + topOffset;
            fpsHudOverlay.setLayoutParams(lp);
        }
        if (raToastOverlay != null && raToastOverlay.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raToastOverlay.getLayoutParams();
            lp.rightMargin = safeRight + dp(20);
            lp.topMargin = safeTop + dp(18);
            raToastOverlay.setLayoutParams(lp);
        }
    }

    private void updateVirtualGamepadVisibility() {
        if (virtualGamepad == null) return;
        boolean showChrome = touchChromeEnabled && firstFramePresented && pendingError == null && !closed
                && (!pausedMenu || editingGamepad);
        if (!showChrome) {
            virtualGamepad.resetInputState();
            RetroInputHub.clearVirtualInput();
            virtualGamepad.setVisibility(View.GONE);
        } else {
            virtualGamepad.setVisibility(View.VISIBLE);
        }
        updateHudInsets();
    }

    private void startGamepadEditor() {
        if (virtualGamepad == null || !touchChromeEnabled) return;
        if (menu != null) { CompanionInput.clearDialog(menu); menu.dismiss(); menu = null; }
        editingGamepad = true;
        pausedMenu = true;
        clearPhysical();
        virtualGamepad.setEditMode(true);
        updateVirtualGamepadVisibility();
        sync();
    }

    private void autoHideVirtualGamepad(String message) {
        if (!touchChromeEnabled || virtualGamepad == null || !virtualGamepad.areControlsVisible()) return;
        if (virtualGamepadManualShow) return;
        virtualGamepad.setControlsVisible(false, true);
        RetroInputHub.clearVirtualInput();
        updateHudInsets();
        if (!autoHideNoticeShown && !closed && resumed) {
            autoHideNoticeShown = true;
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
    }

    private void applyRetroPrefsSnapshot(android.content.Intent intent) {
        if (intent == null) return;
        String raw = intent.getStringExtra("retroPrefsSnapshot");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(raw);
            applyStoreSnapshot("config", root.optJSONObject("config"), true);
            applyStoreSnapshot("detox_retro_emulators", root.optJSONObject("detox_retro_emulators"), false);
            applyStoreSnapshot("detox_retro", root.optJSONObject("detox_retro"), false);
        } catch (Exception ignored) { }
    }

    private void applyStoreSnapshot(String storeName, JSONObject storeObj, boolean onlyRemoveRetroPrefix) {
        if (storeObj == null) return;
        android.content.SharedPreferences prefs = getSharedPreferences(storeName, 0);
        android.content.SharedPreferences.Editor ed = prefs.edit();
        if (onlyRemoveRetroPrefix) {
            for (String existing : prefs.getAll().keySet()) {
                if (existing != null && existing.startsWith("retro") && !storeObj.has(existing)) {
                    ed.remove(existing);
                }
            }
        } else {
            ed.clear();
        }
        java.util.Iterator<String> keys = storeObj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject entry = storeObj.optJSONObject(key);
            if (entry == null) continue;
            String type = entry.optString("t", "");
            if ("bool".equals(type)) ed.putBoolean(key, entry.optBoolean("v", false));
            else if ("int".equals(type)) ed.putInt(key, entry.optInt("v", 0));
            else if ("long".equals(type)) ed.putLong(key, entry.optLong("v", 0L));
            else if ("float".equals(type)) ed.putFloat(key, (float) entry.optDouble("v", 0.0));
            else if ("str".equals(type)) ed.putString(key, entry.optString("v", ""));
        }
        ed.apply();
    }

    private boolean isActiveNativeLocked() {
        return nativeStarted && nativeGeneration != 0L && activeNativeGeneration == nativeGeneration;
    }

    private void disableRunAheadWithNotice(String message) {
        runAheadEnabled = false;
        if (!runAheadDisabledToastShown) {
            runAheadDisabledToastShown = true;
            ui.post(() -> {
                if (!closed) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        }
    }

    private static boolean isDiscPlatform(String platform) {
        return RetroEmulators.isDiscPlatform(platform);
    }

    private static boolean needsAnalogMirror(String platform) {
        return "N64".equals(platform) || "PSP".equals(platform) || "Dreamcast".equals(platform)
                || "GameCube".equals(platform) || "Wii".equals(platform) || "PS2".equals(platform);
    }

    private static String displayFillKey(String platform) {
        if ("PlayStation".equals(platform)) return "ps1.display_fill";
        if ("NES".equals(platform)) return "nes.display_fill";
        if ("GBA".equals(platform) || "GB".equals(platform) || "GBC".equals(platform)) return "mgba.display_fill";
        if (RetroEmulators.isSegaPlatform(platform)) return "genesis.display_fill";
        if (RetroEmulators.isArcadePlatform(platform)) return "fbneo.display_fill";
        if ("SNES".equals(platform)) return "snes.display_fill";
        if ("N64".equals(platform)) return "n64.display_fill";
        if ("NDS".equals(platform)) return "nds.display_fill";
        if ("PSP".equals(platform)) return "psp.display_fill";
        if ("Dreamcast".equals(platform)) return "dc.display_fill";
        if ("Saturn".equals(platform)) return "saturn.display_fill";
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return "dolphin.display_fill";
        if ("PS2".equals(platform)) return "ps2.display_fill";
        return "platform." + platform + ".display_fill";
    }

    private void loadGame() {
        RetroChdStaging.Disc disc = null;
        try {
            if (gameId == null || gameId.isEmpty()) throw new IOException("Game is no longer in the library");
            RetroLibrary.Game selected = library.get(gameId);
            String expectedPlatform = selected.platform;
            currentPlatform = expectedPlatform == null ? "NES" : expectedPlatform;
            playStation = "PlayStation".equals(currentPlatform);
            if(expectedPlatform==null||!RetroGamePolicy.isCompatiblePlatform(selected.name,expectedPlatform))
                throw new IOException("The selected game's system does not match its emulator; saved cheats were not applied");
            File nativeDirectory = new File(getApplicationInfo().nativeLibraryDir);
            String coreLib = RetroEmulators.coreLibrary(expectedPlatform);
            File core = coreLib == null ? null : new File(nativeDirectory, coreLib);
            if (core == null || !core.isFile()) throw new IOException("This build is missing the game’s emulator core");
            String hash;
            String md5 = "";
            File romFile;
            String selectedExt = RetroGamePolicy.extension(selected.name);
            if ("cue".equals(selectedExt) || "m3u".equals(selectedExt)) {
                android.net.Uri cueSource = android.net.Uri.parse(selected.uri);
                if ("file".equals(cueSource.getScheme()) && cueSource.getPath() != null && new File(cueSource.getPath()).isFile()) {
                    romFile = new File(cueSource.getPath());
                } else {
                    ui.post(() -> { if (!closed) status.setText("Preparing " + currentPlatform + " disc…"); });
                    romFile = "m3u".equals(selectedExt) ? stageM3uBundle(selected) : stageCueBundle(selected);
                }
                hash = RetroLibrary.hash((selected.uri + ":" + selected.size).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ui.post(() -> { if (!closed) status.setText("Starting " + currentPlatform + "…"); });
            } else if ("PlayStation".equals(currentPlatform) || "Sega CD".equals(currentPlatform)) {
                android.net.Uri source = android.net.Uri.parse(selected.uri);
                boolean bin = "bin".equals(RetroGamePolicy.extension(selected.name));
                File uploadedFile = library.uploadedFile(selected.uri);
                File directFile = uploadedFile != null && uploadedFile.isFile() ? uploadedFile
                        : ("file".equals(source.getScheme()) && source.getPath() != null ? new File(source.getPath()) : null);
                File cache = new File(getCacheDir(), playStation ? "retro-ps1-discs" : "retro-segacd-discs");
                if (directFile != null && directFile.isFile()) {
                    disc = RetroChdStaging.prepareLocalDisc(directFile, cache, bin);
                } else {
                    long[] sourceInfo = queryDiscSource(source, selected.size);
                    long sourceSize = sourceInfo[0];
                    long lastModified = sourceInfo[1];
                    String revision = sourceSize > 0
                            ? selected.uri + "\n" + sourceSize + "\n" + (lastModified >= 0 ? lastModified : "no-mtime") + "\n" + (bin ? "bin" : "chd")
                            : null;
                    disc = RetroChdStaging.cached(cache, revision, sourceSize, bin);
                    if (disc == null) {
                        ui.post(() -> { if (!closed) status.setText("Preparing " + currentPlatform + " disc…"); });
                        RetroChdStaging.ProgressListener progress = (copied, total) -> {
                            if (closed) return;
                            String label = total > 0
                                    ? "Preparing " + currentPlatform + " disc… " + Math.min(99, (int) (copied * 100L / total)) + "%"
                                    : "Preparing " + currentPlatform + " disc… " + (copied / (1024 * 1024)) + " MB";
                            final int pct = total > 0 ? Math.min(99, (int) (copied * 100L / total)) : -1;
                            ui.post(() -> { if (!closed) { status.setText(label); if (launchIndicator != null) launchIndicator.setProgressPercent(pct); } });
                        };
                        try (InputStream input = getContentResolver().openInputStream(source)) {
                            disc = revision != null
                                    ? RetroChdStaging.stageCached(input, cache, revision, sourceSize, bin, progress)
                                    : bin ? RetroChdStaging.stageBin(input, cache) : RetroChdStaging.stage(input, cache);
                        }
                    }
                }
                ui.post(() -> { if (!closed) status.setText("Starting " + currentPlatform + "…"); });
                hash = disc.hash;
                romFile = disc.file;
            } else if (RetroEmulators.isStreamedPlatform(currentPlatform) || selected.size > RetroGamePolicy.MAX_ROM_BYTES) {
                android.net.Uri source = android.net.Uri.parse(selected.uri);
                File uploadedFile = library.uploadedFile(selected.uri);
                File directFile = uploadedFile != null && uploadedFile.isFile() ? uploadedFile
                        : ("file".equals(source.getScheme()) && source.getPath() != null ? new File(source.getPath()) : null);
                String keepExt = selectedExt.isEmpty() ? defaultExtensionForPlatform(currentPlatform) : selectedExt;
                hash = RetroLibrary.hash((selected.uri + ":" + selected.size).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (directFile != null && directFile.isFile()) {
                    romFile = directFile;
                } else {
                    File streamCache = new File(getCacheDir(), "retro-stream-games");
                    if (!streamCache.isDirectory() && !streamCache.mkdirs()) throw new IOException("Game cache unavailable");
                    File cachedFile = new File(streamCache, hash + "." + keepExt);
                    if (cachedFile.isFile() && cachedFile.length() > 0L && (selected.size <= 0L || cachedFile.length() == selected.size)) {
                        romFile = cachedFile;
                    } else {
                        File tmpFile = new File(streamCache, hash + ".tmp");
                        ui.post(() -> { if (!closed) status.setText("Preparing " + currentPlatform + " game…"); });
                        long totalBytes = selected.size;
                        long copied = 0L;
                        try (InputStream in = getContentResolver().openInputStream(source);
                             java.io.FileOutputStream out = new java.io.FileOutputStream(tmpFile)) {
                            if (in == null) throw new IOException("Game file unavailable");
                            byte[] buf = new byte[128 * 1024];
                            int n;
                            long lastUi = 0L;
                            while ((n = in.read(buf)) > 0) {
                                if (closed) { tmpFile.delete(); throw new IOException("Game loading cancelled"); }
                                out.write(buf, 0, n);
                                copied += n;
                                long now = System.currentTimeMillis();
                                if (now - lastUi > 200L) {
                                    lastUi = now;
                                    final long cSnap = copied;
                                    String label = totalBytes > 0
                                            ? "Preparing " + currentPlatform + "… " + Math.min(99, (int) (cSnap * 100L / totalBytes)) + "%"
                                            : "Preparing " + currentPlatform + "… " + (cSnap / (1024 * 1024)) + " MB";
                                    final int pct = totalBytes > 0 ? Math.min(99, (int) (cSnap * 100L / totalBytes)) : -1;
                                    ui.post(() -> { if (!closed) { status.setText(label); if (launchIndicator != null) launchIndicator.setProgressPercent(pct); } });
                                }
                            }
                            out.getFD().sync();
                        }
                        if (!tmpFile.renameTo(cachedFile)) { tmpFile.delete(); throw new IOException("Could not cache game file"); }
                        romFile = cachedFile;
                    }
                }
                ui.post(() -> { if (!closed) status.setText("Starting " + currentPlatform + "…"); });
            } else {
                RetroLibrary.RomPayload payload = library.loadRom(selected);
                byte[] rom = payload.bytes;
                String romExt = payload.extension;
                hash = RetroLibrary.hash(rom);
                md5 = RetroAchievementsClient.md5Hex(currentPlatform, rom, null);
                romFile = cacheRom(hash, rom, romExt, selected.name);
            }
            usingFba2012 = false;
            if (RetroEmulators.isArcadePlatform(currentPlatform) && romFile != null && romFile.isFile()) {
                File[] arcadePair = resolveArcadeCoreAndRom(core, romFile);
                core = arcadePair[0];
                romFile = arcadePair[1];
                usingFba2012 = core.getName().contains("fbalpha2012");
            }
            final File finalRomFile = romFile;
            final String finalSelectedExt = selectedExt;
            final String finalMd5 = md5;
            File systemDirectory = new File(getFilesDir(), playStation ? "retro-ps1-system" : "retro-system");
            File saveDirectory = new File(getFilesDir(), playStation ? "retro-ps1-cards" : "retro-battery-saves");
            if (!systemDirectory.isDirectory() && !systemDirectory.mkdirs()) throw new IOException("Emulator system storage is unavailable");
            if (!saveDirectory.isDirectory() && !saveDirectory.mkdirs()) throw new IOException("Emulator save storage is unavailable");
            if (RetroEmulators.isArcadePlatform(currentPlatform)) {
                stageArcadeSiblingBios(selected, systemDirectory);
            }
            applyPerGameProfileIfSaved(hash);
            double rate;
            int sampleRate;
            synchronized (nativeLock) {
                if (closed) throw new IOException("Game loading cancelled");
                stagedDisc = disc;
                String[] optKeys = RetroEmulatorSettings.keysForPlatform(currentPlatform);
                String[] optVals = RetroEmulatorSettings.valuesForPlatform(this, currentPlatform);
                if (usingFba2012) {
                    for (int i = 0; i < optKeys.length && i < optVals.length; i++) {
                        if ("fbneo-cpu-speed-adjust".equals(optKeys[i]) && optVals[i] != null && optVals[i].endsWith("%")) {
                            optVals[i] = optVals[i].substring(0, optVals[i].length() - 1);
                        }
                    }
                }
                java.util.List<String> validCheatCodes = new java.util.ArrayList<>();
                int skippedCheats = 0;
                if (RetroEmulators.supportsCheats(expectedPlatform) && selected.cheats != null) {
                    for (int i = 0; i < selected.cheats.size(); i++) {
                        RetroLibrary.Cheat cheat = selected.cheats.get(i);
                        if (cheat == null || !cheat.enabled) continue;
                        if (!RetroCheatPolicy.isValid(expectedPlatform, cheat.code)) {
                            skippedCheats++;
                            android.util.Log.w("DetoxRetro", "Skipping invalid cheat on " + expectedPlatform + ": " + cheat.code);
                            continue;
                        }
                        validCheatCodes.add(RetroCheatPolicy.normalize(expectedPlatform, cheat.code));
                    }
                }
                final int skippedCheatCount = skippedCheats;
                activeNativeGeneration = 0L;
                rate = RetroNativeBridge.nativeStart(core.getAbsolutePath(), romFile.getAbsolutePath(), systemDirectory.getAbsolutePath(), saveDirectory.getAbsolutePath(),
                        optKeys, optVals);
                if (!(rate >= 20.0 && rate <= 120.0)) throw new IOException("The emulator could not open this game");
                long gen = NATIVE_GENERATION.incrementAndGet();
                activeNativeGeneration = gen;
                nativeGeneration = gen;
                nativeStarted = true;
                long serSize = RetroNativeBridge.nativeSerializeSize();
                rewindAllowed = !isDiscPlatform(currentPlatform)
                        && !RetroEmulators.isArcadePlatform(currentPlatform)
                        && serSize > 0L
                        && serSize <= MAX_REWIND_STATE_BYTES;
                if (RetroEmulators.supportsCheats(expectedPlatform)) {
                    String[] cheatCodes = validCheatCodes.toArray(new String[0]);
                    boolean[] cheatEnabled = new boolean[cheatCodes.length];
                    java.util.Arrays.fill(cheatEnabled, true);
                    RetroNativeBridge.nativeSetCheats(cheatCodes, cheatEnabled);
                }
                sampleRate = RetroNativeBridge.nativeAudioSampleRate();
                if (playStation) restoreMemoryCard(new AtomicFile(new File(saveDirectory, hash + ".mcr")));
                else restoreSaveRam(new AtomicFile(new File(saveDirectory, hash + ".srm")));
                if (skippedCheatCount > 0) {
                    ui.post(() -> {
                        if (!closed) Toast.makeText(this, "Skipped " + skippedCheatCount + " incompatible cheat(s)", Toast.LENGTH_SHORT).show();
                    });
                }
            }
            final boolean saveStatesSupported = RetroEmulators.supportsSaveStates(currentPlatform);
            int initialSlot = saveStatesSupported ? getIntent().getIntExtra(RetroEmulators.EXTRA_SAVE_SLOT, -1) : -1;
            final boolean skippedUnsupportedSlot = !saveStatesSupported && getIntent().getIntExtra(RetroEmulators.EXTRA_SAVE_SLOT, -1) >= 0;
            byte[] initialState = null;
            if (initialSlot >= 0 && !closed) {
                try { initialState = readState(getFilesDir(), hash, initialSlot, expectedPlatform, usingFba2012); }
                catch (Exception ignored) { }
            } else if (saveStatesSupported && autoResume && !closed) {
                SlotState latest = readLatestCompatibleState(getFilesDir(), hash, expectedPlatform, usingFba2012);
                if (latest != null) {
                    initialSlot = latest.slot;
                    initialState = latest.state;
                }
            }
            final int resumeSlot = initialSlot;
            boolean restored = false;
            if (resumeSlot >= 0 && initialState != null && !closed) {
                synchronized (nativeLock) {
                    if (!closed && isActiveNativeLocked()) restored = RetroNativeBridge.nativeLoadState(initialState);
                }
            }
            final boolean resumeSucceeded = restored;
            ui.post(() -> {
                if (closed) { stopNativeAsync(); return; }
                game = selected;
                romHash = hash;
                fps = rate;
                audioRate = sampleRate;
                customRemap = RetroRemapPolicy.loadKeyToRetroMap(this, currentPlatform);
                fillScreen = RetroEmulatorSettings.fillScreen(this, currentPlatform, !touchChromeEnabled);
                float aspect = platformAspectRatio(currentPlatform);
                gameView.setPlatform(currentPlatform);
                gameView.setFillScreen(fillScreen);
                gameView.setAspectRatio(aspect);
                if (virtualGamepad != null) {
                    virtualGamepad.setAccentColor(RetroStationUI.retroAccentColor(this));
                    virtualGamepad.setGameArea(fillScreen, aspect);
                    virtualGamepad.setPlatform(currentPlatform);
                }
                ready = true;
                startPlayTimer();
        if (raSessionActive) { ui.removeCallbacks(raPingTask); ui.postDelayed(raPingTask, RA_PING_INTERVAL_MS); }
                status.setText("Starting game…");
                status.setContentDescription("Starting game");
                synchronized (nativeLock) {
                    if (isActiveNativeLocked() && !closed) {
                        RetroNativeBridge.nativeSetMuted(muted);
                        RetroNativeBridge.nativeSetFastForward(fastForward);
                    }
                }
                sync();
                if (resumeSlot >= 0) {
                    Toast.makeText(this, resumeSucceeded ? "Save loaded"
                            : "Save unavailable or incompatible. Started a new game.", Toast.LENGTH_SHORT).show();
                } else if (skippedUnsupportedSlot) {
                    Toast.makeText(this, currentPlatform + " uses in-game Memory Card saves. Started a fresh session.", Toast.LENGTH_SHORT).show();
                }
                io.execute(() -> {
                    try { library.played(selected.id); } catch (Exception ignored) { }
                });
                if (RetroAchievementsClient.isEnabled(this)) {
                    raIo.execute(() -> {
                        if (closed) return;
                        String effectiveMd5 = finalMd5;
                        if (effectiveMd5.isEmpty() && finalRomFile != null && finalRomFile.isFile()
                                && !"cue".equals(finalSelectedExt) && !"m3u".equals(finalSelectedExt)) {
                            effectiveMd5 = RetroAchievementsClient.md5Hex(currentPlatform, null, finalRomFile);
                        }
                        if (effectiveMd5.isEmpty() || closed) return;
                        try {
                            raError = null;
                            RetroAchievementsClient.GameAchievements fetched = RetroAchievementsClient.fetchForMd5(this, effectiveMd5);
                            if (fetched != null && !closed) {
                                boolean started = false;
                                try { started = RetroAchievementsClient.startSession(this, fetched.gameId); }
                                catch (Exception ignored) { }
                                final boolean liveSession = started;
                                ui.post(() -> {
                                    if (closed) return;
                                    raGame = fetched;
                                    raSessionActive = liveSession;
                                    ui.removeCallbacks(raPingTask);
                                    if (liveSession && resumed) ui.postDelayed(raPingTask, RA_PING_INTERVAL_MS);
                                    int unlocked = fetched.unlockedCount();
                                    String subtitle = fetched.gameTitle + " · " + unlocked + "/" + fetched.items.size()
                                            + " (" + fetched.unlockedPoints() + "/" + fetched.totalPoints() + " pts)"
                                            + (liveSession ? " · LIVE" : "");
                                    showRaToast("RetroAchievements Connected", subtitle);
                                });
                            }
                        } catch (Exception err) {
                            raError = safe(err);
                        }
                    });
                }
            });
        } catch (Exception | LinkageError error) {
            stopNative();
            if (disc != null) disc.close();
            String message = safe(error);
            ui.post(() -> {
                if (closed) return;
                pendingError = message;
                status.setText(message);
                hideLaunchOverlay();
                if (resumed) showLoadError();
            });
        }
    }

    private void restoreMemoryCard(AtomicFile card) throws Exception {
        byte[] data = null;
        try (InputStream input = card.openRead()) {
            data = RetroLibrary.limited(input, 128 * 1024);
        } catch (java.io.FileNotFoundException missing) {
            if (card.getBaseFile().exists()) throw missing;
        }
        if (data != null && !RetroNativeBridge.nativeWriteMemoryCard(data))
            throw new IOException("Could not read the PlayStation memory card");
        memoryCard = card;
    }

    private void restoreSaveRam(AtomicFile sram) {
        byte[] data = null;
        try (InputStream input = sram.openRead()) {
            data = RetroLibrary.limited(input, 16 * 1024 * 1024);
        } catch (java.io.FileNotFoundException missing) {
            if (sram.getBaseFile().exists()) return;
            saveRamFile = sram;
            return;
        } catch (Exception ignored) {
            return;
        }
        if (data != null && data.length > 0) {
            RetroNativeBridge.nativeWriteSaveRam(data);
        }
        saveRamFile = sram;
    }

    /** Reads optional SAF revision metadata so the large staged disc can be safely reused. */
    private long[] queryDiscSource(Uri source, long fallbackSize) {
        long size = fallbackSize;
        long modified = -1;
        String[] columns = {android.provider.DocumentsContract.Document.COLUMN_SIZE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        try (Cursor cursor = getContentResolver().query(source, columns, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int sizeColumn = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_SIZE);
                int modifiedColumn = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn);
                if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) modified = cursor.getLong(modifiedColumn);
            }
        } catch (RuntimeException ignored) {
            // Some SAF providers omit revision metadata; launch still works without cache reuse.
        }
        return new long[]{size, modified};
    }

    private void flushMemoryCard() {
        AtomicFile card = memoryCard;
        if (card == null) return;
        FileOutputStream output = null;
        try {
            byte[] data = RetroNativeBridge.nativeReadMemoryCard();
            if (data == null) throw new IOException("Memory card data is unavailable");
            output = card.startWrite();
            output.write(data);
            card.finishWrite(output);
        } catch (Exception failure) {
            if (output != null) card.failWrite(output);
            android.util.Log.w("DetoxRetro", "Could not save PlayStation memory card", failure);
        }
    }

    private void flushSaveRam() {
        AtomicFile sram = saveRamFile;
        if (sram == null) return;
        FileOutputStream output = null;
        try {
            byte[] data = RetroNativeBridge.nativeReadSaveRam();
            if (data == null || data.length == 0) return;
            output = sram.startWrite();
            output.write(data);
            sram.finishWrite(output);
        } catch (Exception failure) {
            if (output != null) sram.failWrite(output);
            android.util.Log.w("DetoxRetro", "Could not save battery SRAM", failure);
        }
    }

    private File cacheRom(String hash, byte[] bytes, String ext, String originalName) throws IOException {
        File directory = new File(getCacheDir(), "retro-roms");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Temporary ROM storage is unavailable");
        String suffix = (ext == null || ext.isEmpty()) ? defaultExtensionForPlatform(currentPlatform) : ext;
        File target;
        File temporary;
        if ("zip".equalsIgnoreCase(suffix) && originalName != null && !originalName.trim().isEmpty()) {
            // FBNeo identifies arcade romsets by the exact .zip filename (e.g. dino.zip, mvsc.zip).
            String rawBase = new File(originalName.trim()).getName();
            if (RetroEmulators.isArcadePlatform(currentPlatform)) {
                rawBase = rawBase.replaceAll("\\s*[\\(\\[][^\\)\\]]*[\\)\\]]", "").trim();
                rawBase = rawBase.replaceFirst("_[0-9]+(\\.zip)$", "$1");
            }
            String baseName = rawBase.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (baseName.isEmpty() || ".".equals(baseName) || "..".equals(baseName)) baseName = hash + ".zip";
            if (!baseName.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) baseName = baseName + ".zip";
            File subDir = new File(directory, hash);
            if (!subDir.isDirectory() && !subDir.mkdirs()) throw new IOException("Temporary ROM storage is unavailable");
            target = new File(subDir, baseName);
            temporary = new File(subDir, baseName + ".tmp");
            if (RetroEmulators.isArcadePlatform(currentPlatform)) {
                String lowerBase = baseName.toLowerCase(java.util.Locale.ROOT);
                String alias = "mvsc.zip".equals(lowerBase) ? "mvscu.zip"
                        : "msh.zip".equals(lowerBase) ? "mshu.zip"
                        : ("sfa3.zip".equals(lowerBase) || "sfa3r1.zip".equals(lowerBase)) ? "sfa3ur1.zip"
                        : "sfz3j.zip".equals(lowerBase) ? "sfz3jr1.zip"
                        : "vhunt2.zip".equals(lowerBase) ? "vhunt2r1.zip"
                        : null;
                if (alias != null) {
                    File existingAlias = new File(subDir, alias);
                    if (existingAlias.isFile() && existingAlias.length() == bytes.length) return existingAlias;
                }
            }
        } else {
            target = new File(directory, hash + "." + suffix);
            temporary = new File(directory, hash + "." + suffix + ".tmp");
        }
        if (target.isFile() && target.length() == bytes.length) return target;
        try (FileOutputStream out = new FileOutputStream(temporary)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (!temporary.renameTo(target)) {
            if (target.exists() && !target.delete()) throw new IOException("Could not replace the temporary ROM copy");
            if (!temporary.renameTo(target)) throw new IOException("Could not stage the ROM file for the emulator");
        }
        return target;
    }

    private static String defaultExtensionForPlatform(String platform) {
        if ("SNES".equals(platform)) return "sfc";
        if ("GBA".equals(platform)) return "gba";
        if ("GB".equals(platform)) return "gb";
        if ("GBC".equals(platform)) return "gbc";
        if ("N64".equals(platform)) return "z64";
        if ("NDS".equals(platform)) return "nds";
        if ("PSP".equals(platform)) return "iso";
        if ("Dreamcast".equals(platform)) return "chd";
        if ("Saturn".equals(platform)) return "chd";
        if ("GameCube".equals(platform)) return "rvz";
        if ("Wii".equals(platform)) return "wbfs";
        if ("PS2".equals(platform)) return "iso";
        if ("Genesis".equals(platform)) return "md";
        if ("Sega CD".equals(platform)) return "chd";
        if ("SG-1000".equals(platform)) return "sg";
        if ("Master System".equals(platform)) return "sms";
        if ("Game Gear".equals(platform)) return "gg";
        if (RetroEmulators.isArcadePlatform(platform)) return "zip";
        if ("PlayStation".equals(platform)) return "chd";
        return "nes";
    }

    /** Routes legacy XOR-encrypted and keyless CPS2 arcade zips to libfbalpha2012_libretro.so and aligns region romset filenames. */
    private File[] resolveArcadeCoreAndRom(File defaultCore, File romFile) throws IOException {
        File fallback = RetroEmulators.fallbackArcadeCore(this);
        boolean hasXor = false, hasKey = false;
        boolean hasMvcu03d = false, hasMshu03 = false, hasSz3u03 = false, hasSz3j03a = false, hasVh2j03 = false, hasNffu03 = false;
        boolean hasCps2LegacyProg = false;
        boolean hasDiscImage = false, hasRomLikeEntry = false;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(romFile)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry ze = entries.nextElement();
                if (ze.isDirectory()) continue;
                String entry = ze.getName().toLowerCase(java.util.Locale.ROOT);
                int slash = entry.lastIndexOf('/');
                String base = slash >= 0 ? entry.substring(slash + 1) : entry;
                if (base.endsWith(".ccd") || base.endsWith(".img") || base.endsWith(".sub")
                        || base.endsWith(".cue") || base.endsWith(".chd") || base.endsWith(".iso")) {
                    hasDiscImage = true;
                    continue;
                }
                if (base.endsWith(".html") || base.endsWith(".txt") || base.endsWith(".nfo")
                        || base.endsWith(".tif") || base.endsWith(".png") || base.endsWith(".jpg")) {
                    continue;
                }
                hasRomLikeEntry = true;
                if (base.matches("^[a-z0-9_]{3,10}x\\.[0-9]{2,3}[a-z]?$")) hasXor = true;
                if (base.endsWith(".key")) hasKey = true;
                if ("mvcu.03d".equals(base)) hasMvcu03d = true;
                else if ("mshu.03".equals(base)) hasMshu03 = true;
                else if ("sz3u.03".equals(base)) hasSz3u03 = true;
                else if ("sz3j.03a".equals(base)) hasSz3j03a = true;
                else if ("vh2j.03".equals(base)) hasVh2j03 = true;
                else if ("nffu.03".equals(base)) hasNffu03 = true;
                if ("nffu.03".equals(base) || "nffe.03".equals(base) || "mvcu.03d".equals(base)
                        || "mshu.03".equals(base) || "mvsu.03d".equals(base) || "sz3u.03".equals(base)
                        || "sz3j.03a".equals(base) || "vh2j.03".equals(base) || "vm3u.03d".equals(base)
                        || "xmnu.03e".equals(base) || "smbe.03b".equals(base) || "cscj.03".equals(base)) {
                    hasCps2LegacyProg = true;
                }
            }
        } catch (Exception ignored) {
            return new File[]{defaultCore, romFile};
        }
        if (hasDiscImage && !hasRomLikeEntry) {
            throw new IOException("This .zip contains a CD image (.ccd/.img/.sub), not an arcade romset. Extract it or convert it to .chd.");
        }
        String lowerName = romFile.getName().toLowerCase(java.util.Locale.ROOT);
        String stem = lowerName.endsWith(".zip") ? lowerName.substring(0, lowerName.length() - 4) : lowerName;
        String cleanStem = stem.replaceFirst("_[0-9]+$", "");
        String targetName = cleanStem + ".zip";
        boolean useLegacyFba = fallback != null && (hasXor || (!hasKey && (hasCps2LegacyProg || hasNffu03)));
        if (useLegacyFba) {
            if ("mvsc".equals(cleanStem) && hasMvcu03d) targetName = "mvscu.zip";
            else if ("msh".equals(cleanStem) && hasMshu03) targetName = "mshu.zip";
            else if (("sfa3".equals(cleanStem) || "sfa3r1".equals(cleanStem)) && hasSz3u03) targetName = "sfa3ur1.zip";
            else if ("sfz3j".equals(cleanStem) && hasSz3j03a) targetName = "sfz3jr1.zip";
            else if ("vhunt2".equals(cleanStem) && hasVh2j03) targetName = "vhunt2r1.zip";
        }
        File targetRom = romFile;
        if (!targetName.equalsIgnoreCase(romFile.getName())) {
            File candidate = new File(romFile.getParentFile(), targetName);
            if (candidate.isFile() && candidate.length() == romFile.length()) {
                targetRom = candidate;
            } else if ((!candidate.exists() || candidate.delete()) && romFile.renameTo(candidate)) {
                targetRom = candidate;
            }
        }
        if (useLegacyFba) {
            android.util.Log.i("DetoxRetro", "Routing legacy arcade romset " + targetRom.getName() + " to " + fallback.getName());
            return new File[]{fallback, targetRom};
        }
        return new File[]{defaultCore, targetRom};
    }

    private void stageArcadeSiblingBios(RetroLibrary.Game selected, File systemDirectory) {
        if (selected == null || selected.folder == null || !selected.folder.startsWith("content://")
                || selected.uri == null || !selected.uri.startsWith("content://")) return;
        try {
            java.util.Set<String> missing = new java.util.HashSet<>();
            String selfName = selected.name == null ? "" : new File(selected.name.replace('\\', '/')).getName().toLowerCase(java.util.Locale.ROOT);
            for (String biosName : ARCADE_BIOS_FILES) {
                if (biosName.equals(selfName)) continue;
                File dest = new File(systemDirectory, biosName);
                if (!dest.isFile() || dest.length() == 0L) missing.add(biosName);
            }
            if (missing.isEmpty()) return;
            android.net.Uri tree = android.net.Uri.parse(selected.folder);
            android.net.Uri romUri = android.net.Uri.parse(selected.uri);
            java.util.Map<String, android.net.Uri> found = findSiblingUris(tree, romUri, missing);
            for (java.util.Map.Entry<String, android.net.Uri> entry : found.entrySet()) {
                if (closed) return;
                File dest = new File(systemDirectory, entry.getKey());
                if (dest.isFile() && dest.length() > 0L) continue;
                File tmp = new File(systemDirectory, "." + entry.getKey() + "." + Thread.currentThread().getId() + ".tmp");
                long total = 0L;
                byte[] buf = new byte[32768];
                try (InputStream in = getContentResolver().openInputStream(entry.getValue());
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) continue;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 32L * 1024L * 1024L) throw new IOException("BIOS archive exceeds 32 MiB limit");
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                } catch (IOException copyError) {
                    tmp.delete();
                    continue;
                }
                if (total > 0L && !tmp.renameTo(dest)) {
                    tmp.delete();
                }
            }
        } catch (Exception ignored) { }
    }

    private static String safe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? "The game could not be opened" : message;
    }

    private void showLoadError() {
        if (closed || pendingError == null || !resumed) return;
        pausedMenu = true;
        sync();
        showMenu(DetoxDialogStyle.builder(this).setTitle(currentPlatform + " player").setMessage(pendingError)
                .setPositiveButton("Exit", (dialog, which) -> finish()).create(), true, null, this::finish);
    }

    private AtomicFile stateFile(int slot) throws IOException {
        AtomicFile file = stateFile(getFilesDir(), romHash, slot, currentPlatform);
        File directory = file.getBaseFile().getParentFile();
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("Save storage unavailable");
        return file;
    }

    private static AtomicFile stateFile(File filesDir, String hash, int slot, String platform) throws IOException {
        if (slot < 0 || slot > 2 || hash == null || !hash.matches("[0-9a-f]{64}")) throw new IOException("Invalid save slot");
        if ("PlayStation".equals(platform)) return new AtomicFile(new File(new File(filesDir, "retro-ps1-states"), hash + "-" + slot + ".pcsx.json"));
        if ("NES".equals(platform)) return new AtomicFile(new File(new File(filesDir, "retro-saves"), hash + "-" + slot + ".fceumm.json"));
        return new AtomicFile(new File(new File(filesDir, "retro-states"), hash + "-" + slot + "." + coreSlug(platform) + ".json"));
    }

    private static final class SlotState {
        final int slot;
        final byte[] state;
        SlotState(int slot, byte[] state) { this.slot = slot; this.state = state; }
    }

    static int latestCompatibleSlot(File filesDir, String hash, String platform) throws IOException {
        SlotState latest = readLatestCompatibleState(filesDir, hash, platform, null);
        return latest != null ? latest.slot : -1;
    }

    private static SlotState readLatestCompatibleState(File filesDir, String hash, String platform, Boolean fba2012) throws IOException {
        if (!RetroEmulators.supportsSaveStates(platform)) return null;
        long[] mtimes = new long[3];
        Integer[] order = {0, 1, 2};
        for (int slot = 0; slot < 3; slot++) {
            File base = stateFile(filesDir, hash, slot, platform).getBaseFile();
            File backup = new File(base.getPath() + ".bak");
            File committed = backup.isFile() ? backup : base;
            mtimes[slot] = committed.isFile() ? committed.lastModified() : -1L;
        }
        java.util.Arrays.sort(order, (a, b) -> Long.compare(mtimes[b], mtimes[a]));
        for (int slot : order) {
            if (mtimes[slot] < 0L) break;
            try {
                return new SlotState(slot, readState(filesDir, hash, slot, platform, fba2012));
            } catch (Exception ignored) { }
        }
        return null;
    }

    private static float platformAspectRatio(String platform) {
        if ("GBA".equals(platform)) return 3f / 2f;
        if ("GB".equals(platform) || "GBC".equals(platform) || "Game Gear".equals(platform)) return 10f / 9f;
        return 4f / 3f;
    }

    private static String platformAspectLabel(String platform) {
        if ("GBA".equals(platform)) return "Original 3:2";
        if ("GB".equals(platform) || "GBC".equals(platform) || "Game Gear".equals(platform)) return "Original 10:9";
        return "Original 4:3";
    }

    private static byte[] readState(File filesDir, String hash, int slot, String platform, Boolean fba2012) throws Exception {
        try (InputStream input = stateFile(filesDir, hash, slot, platform).openRead()) {
            byte[] file = RetroLibrary.limited(input, MAX_STATE_FILE_BYTES);
            JSONObject document = new JSONObject(new String(file, StandardCharsets.UTF_8));
            String docCore = document.optString("core");
            boolean coreOk;
            if (fba2012 != null) {
                coreOk = coreId(platform, fba2012).equals(docCore);
            } else if (RetroEmulators.isArcadePlatform(platform)) {
                coreOk = "fbneo-v1".equals(docCore) || "fbalpha2012-v1".equals(docCore);
            } else {
                coreOk = coreId(platform, false).equals(docCore);
            }
            if (!stateFormat(platform).equals(document.optString("format")) || !coreOk ||
                    !hash.equals(document.optString("rom")) || document.optInt("slot", -1) != slot)
                throw new IOException("Save state does not match this game, slot or core version");
            String gzipped = document.optString("stateGzip", "");
            if (!gzipped.isEmpty()) {
                byte[] compressed = Base64.decode(gzipped, Base64.DEFAULT);
                try (java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(compressed))) {
                    byte[] state = RetroLibrary.limited(gz, MAX_STATE_BYTES);
                    if (state.length == 0) throw new IOException("Invalid save-state data");
                    return state;
                }
            }
            String encoded = document.optString("state", "");
            if (encoded.length() > MAX_ENCODED_STATE_BYTES) throw new IOException("Save state exceeds the 128 MiB limit");
            byte[] state = Base64.decode(encoded, Base64.DEFAULT);
            if (state.length == 0 || state.length > MAX_STATE_BYTES) throw new IOException("Invalid save-state data");
            return state;
        }
    }

    private static android.graphics.Bitmap readThumbnail(File filesDir, String hash, int slot, String platform) {
        try (InputStream rawIn = stateFile(filesDir, hash, slot, platform).openRead()) {
            String thumb = extractThumbFieldFromStream(rawIn);
            if (thumb == null || thumb.isEmpty()) return null;
            byte[] bytes = Base64.decode(thumb, Base64.DEFAULT);
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String extractThumbFieldFromStream(InputStream in) throws IOException {
        byte[] marker = "\"thumb\":\"".getBytes(StandardCharsets.US_ASCII);
        java.io.BufferedInputStream bis = new java.io.BufferedInputStream(in, 16384);
        int match = 0;
        long scanned = 0L;
        int b;
        while ((b = bis.read()) != -1) {
            if (++scanned > MAX_STATE_FILE_BYTES) return null;
            if (b == (marker[match] & 0xff)) {
                match++;
                if (match == marker.length) {
                    StringBuilder out = new StringBuilder(4096);
                    while ((b = bis.read()) != -1) {
                        if (b == '"') return out.toString();
                        if (b == '\\') {
                            int next = bis.read();
                            if (next == -1) return null;
                            if (next == '/') out.append('/');
                            else return null;
                        } else {
                            out.append((char) b);
                        }
                        if (out.length() > MAX_THUMB_B64_BYTES) return null;
                    }
                    return null;
                }
            } else {
                match = (b == (marker[0] & 0xff)) ? 1 : 0;
            }
        }
        return null;
    }

    private static String coreSlug(String platform) {
        if ("SNES".equals(platform)) return "snes9x2010";
        if ("GBA".equals(platform) || "GB".equals(platform) || "GBC".equals(platform)) return "mgba";
        if (RetroEmulators.isSegaPlatform(platform)) return "gpgx";
        if (RetroEmulators.isArcadePlatform(platform)) return "fbneo";
        if ("N64".equals(platform)) return "mupen64plus_next_gles3";
        if ("NDS".equals(platform)) return "melonds";
        if ("PSP".equals(platform)) return "ppsspp";
        if ("Dreamcast".equals(platform)) return "flycast";
        if ("Saturn".equals(platform)) return "yabasanshiro";
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return "dolphin";
        if ("PS2".equals(platform)) return "play";
        return "fceumm";
    }

    private static String stateFormat(String platform) {
        if ("PlayStation".equals(platform)) return "detox.ps1";
        if ("NES".equals(platform)) return "detox.nes";
        return "detox." + coreSlug(platform);
    }

    private static String coreId(String platform, boolean fba2012) {
        if ("PlayStation".equals(platform)) return "pcsx-rearmed-7b0e8f8fadfbce3d170d195b9d9eecaabfa08c8e";
        if ("NES".equals(platform)) return FCEUMM_CORE_ID;
        if (fba2012 && RetroEmulators.isArcadePlatform(platform)) return "fbalpha2012-v1";
        return coreSlug(platform) + "-v1";
    }

    private File legacyStateFile(String hash, int slot) throws IOException {
        if (slot < 0 || slot > 2 || hash == null) throw new IOException("Invalid save slot");
        return new File(new File(getFilesDir(), "retro-saves"), hash + "-" + slot + ".json");
    }

    private void sync() {
        boolean active = ready && resumed && !closed && !pausedMenu && !fatalError;
        RetroInputHub.active(active, currentPlatform);
        if (active) {
            startRunner();
            startAudio();
        } else {
            stopRunner();
            pauseAudio();
        }
    }

    private void hideLaunchOverlay(){
        if(circuitLoader!=null)circuitLoader.stop();
        if(launchIndicator!=null)launchIndicator.setRunning(false);
        if(loadingOverlay!=null)loadingOverlay.setVisibility(View.GONE);
        updateVirtualGamepadVisibility();
    }

    private synchronized void startRunner() {
        if (runnerThread != null || !ready || closed || fatalError) return;
        runnerOn = true;
        runnerThread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
            long period = Math.max(1L, (long) (1_000_000_000.0 / fps));
            long target = System.nanoTime();
            long fpsWindowStart = target;
            int fpsFrames = 0;
            int avCheckTick = 0;
            try {
                while (runnerOn && !closed) {
                    int mode = speedMode;
                    fastForward = mode == 1;
                    long step = mode == 1 ? Math.max(1L, period / 2L) : mode == 2 ? period * 2L : period;
                    target += step;
                    long now = SystemClock.elapsedRealtime();
                    int one = RetroInputHub.PADS.mask(1, now) | RetroInputHub.remoteMask(1) | RetroInputHub.consumeVirtualMask(now);
                    int two = RetroInputHub.PADS.mask(2, now) | RetroInputHub.remoteMask(2);
                    if (touchChromeEnabled && !remoteAutoHidePosted
                            && virtualGamepad != null && virtualGamepad.areControlsVisible()
                            && !virtualGamepadManualShow && RetroInputHub.hasActiveRemoteInput()) {
                        remoteAutoHidePosted = true;
                        ui.post(() -> {
                            remoteAutoHidePosted = false;
                            autoHideVirtualGamepad("Phone gamepad active · Tap PAD to show touch controls");
                        });
                    }
                    int size;
                    synchronized (nativeLock) {
                        if (!runnerOn || closed || !isActiveNativeLocked()) break;
                        android.graphics.Bitmap frameTarget = gameView.acquireFrameBitmap();
                        int p0x, p0y, p0rx, p0ry, p1x, p1y, p1rx, p1ry;
                        synchronized (analogLock) {
                            p0x = physAnalog[0][0]; p0y = physAnalog[0][1]; p0rx = physAnalog[0][2]; p0ry = physAnalog[0][3];
                            p1x = physAnalog[1][0]; p1y = physAnalog[1][1]; p1rx = physAnalog[1][2]; p1ry = physAnalog[1][3];
                        }
                        if (turboEnabled && ((one & 0x3) != 0)) {
                            turboFrameTick++;
                            if ((turboFrameTick & 2) != 0) one &= ~0x3;
                        }
                        int ax0 = p0x != 0 ? p0x : (virtualAnalogX != 0 ? virtualAnalogX : RetroInputHub.analogX());
                        int ay0 = p0y != 0 ? p0y : (virtualAnalogY != 0 ? virtualAnalogY : RetroInputHub.analogY());
                        int rx0 = p0rx != 0 ? p0rx : RetroInputHub.rightAnalogX();
                        int ry0 = p0ry != 0 ? p0ry : RetroInputHub.rightAnalogY();
                        if (ax0 == 0 && ay0 == 0 && needsAnalogMirror(currentPlatform) && (one & 0xF0) != 0) {
                            if ((one & (1 << 6)) != 0) ax0 = -32767;
                            else if ((one & (1 << 7)) != 0) ax0 = 32767;
                            if ((one & (1 << 4)) != 0) ay0 = -32767;
                            else if ((one & (1 << 5)) != 0) ay0 = 32767;
                        }
                        RetroNativeBridge.nativeSetAnalog(0, ax0, ay0, rx0, ry0);
                        int ax1 = p1x != 0 ? p1x : RetroInputHub.analogX(2);
                        int ay1 = p1y != 0 ? p1y : RetroInputHub.analogY(2);
                        int rx1 = p1rx != 0 ? p1rx : RetroInputHub.rightAnalogX(2);
                        int ry1 = p1ry != 0 ? p1ry : RetroInputHub.rightAnalogY(2);
                        RetroNativeBridge.nativeSetAnalog(1, ax1, ay1, rx1, ry1);
                        boolean useRunAhead = runAheadEnabled && !RetroEmulators.isStreamedPlatform(currentPlatform)
                                && !"N64".equals(currentPlatform) && mode == 0
                                && !RetroEmulators.isArcadePlatform(currentPlatform);
                        if (useRunAhead) {
                            int baseSize = RetroNativeBridge.nativeRunFrame(one, two, frameTarget);
                            if (baseSize < 0) {
                                size = baseSize;
                            } else {
                                long serSize = RetroNativeBridge.nativeSerializeSize();
                                if (serSize > 0L && serSize <= MAX_REWIND_STATE_BYTES) {
                                    byte[] checkpoint = RetroNativeBridge.nativeSaveState();
                                    if (checkpoint != null && checkpoint.length > 0 && checkpoint.length <= MAX_REWIND_STATE_BYTES) {
                                        RetroNativeBridge.nativeSetAudioSuppressed(true);
                                        try {
                                            size = RetroNativeBridge.nativeRunFrame(one, two, frameTarget);
                                        } finally {
                                            RetroNativeBridge.nativeSetAudioSuppressed(false);
                                        }
                                        if (size >= 0 && !RetroNativeBridge.nativeLoadState(checkpoint)) {
                                            disableRunAheadWithNotice("Run-Ahead unavailable for this game");
                                        }
                                    } else {
                                        size = baseSize;
                                        disableRunAheadWithNotice("Run-Ahead disabled (state too large)");
                                    }
                                } else {
                                    size = baseSize;
                                    disableRunAheadWithNotice("Run-Ahead disabled for this game");
                                }
                            }
                        } else {
                            size = RetroNativeBridge.nativeRunFrame(one, two, frameTarget);
                        }
                        if (size >= 0 && rewindAllowed && ready && !pausedMenu && (++rewindFrameTick % 20 == 0)) {
                            captureRewindStateLocked();
                        }
                        if (size < 0) {
                            runnerOn = false;
                            fatalError = true;
                            String fatalMsg = currentPlatform + " core stopped while starting this game. Try resetting core options to fast defaults in Retro Settings.";
                            pendingError = fatalMsg;
                            ui.post(() -> {
                                if (!closed) {
                                    hideLaunchOverlay();
                                    error(fatalMsg);
                                }
                            });
                            break;
                        }
                        if (avCheckTick++ == 0 || (avCheckTick & 31) == 0) {
                            double latestFps = RetroNativeBridge.nativeCurrentFps();
                            if (latestFps >= 20.0 && latestFps <= 120.0 && Math.abs(latestFps - fps) > 0.25) {
                                fps = latestFps;
                                period = Math.max(1L, (long) (1_000_000_000.0 / fps));
                            }
                            int latestRate = RetroNativeBridge.nativeAudioSampleRate();
                            if (latestRate >= 8000 && latestRate <= 192000 && latestRate != audioRate) {
                                audioRate = latestRate;
                                ui.post(() -> {
                                    if (!closed && ready && resumed && !pausedMenu && !fatalError) {
                                        pauseAudio();
                                        synchronized (audioLock) {
                                            if (audioTrack != null && (audioThread == null || !audioThread.isAlive())) {
                                                try { audioTrack.release(); } catch (RuntimeException ignored) { }
                                                audioTrack = null;
                                                trackSampleRate = 0;
                                            }
                                        }
                                        startAudio();
                                    }
                                });
                            }
                        }
                        int width = (size >>> 16) & 0xffff;
                        int height = size & 0xffff;
                        if (width > 0 && height > 0) {
                            gameView.setRotation(RetroNativeBridge.nativeGetRotation());
                            gameView.present(frameTarget, width, height);
                            maybeCaptureLiveSnap();
                            fpsFrames++;
                            if (showFpsHud && !pausedMenu) {
                                long nowNs = System.nanoTime();
                                long elapsedNs = nowNs - fpsWindowStart;
                                if (elapsedNs >= 500_000_000L) {
                                    double measured = fpsFrames * 1_000_000_000.0 / elapsedNs;
                                    String label = String.format(java.util.Locale.US, "%.1f fps", measured);
                                    fpsFrames = 0;
                                    fpsWindowStart = nowNs;
                                    ui.post(() -> {
                                        if (!closed && fpsHudOverlay != null && showFpsHud) {
                                            fpsHudOverlay.setText(label);
                                        }
                                    });
                                }
                            } else {
                                fpsFrames = 0;
                                fpsWindowStart = System.nanoTime();
                            }
                            if(!firstFramePresented){
                                firstFramePresented=true;
                                gameView.setRotation(RetroNativeBridge.nativeGetRotation());
                                ui.post(()->{if(!closed&&pendingError==null)hideLaunchOverlay();});
                            }
                        }
                        if (RetroInputHub.consumePauseRequest()) ui.post(this::pauseMenu);
                        int remoteCmd = RetroInputHub.consumeStateCommand();
                        if (remoteCmd == 1) ui.post(() -> quickStateFromPhone(true));
                        else if (remoteCmd == 2) ui.post(() -> quickStateFromPhone(false));
                    }
                    long remaining = target - System.nanoTime();
                    if (remaining > 0) LockSupport.parkNanos(remaining);
                    else if (remaining < -period) target = System.nanoTime();
                    if (Thread.interrupted() && !runnerOn) break;
                }
            } finally {
                synchronized (nativeLock) {
                    if (isActiveNativeLocked()) {
                        try { RetroNativeBridge.nativeReleaseHwContext(); } catch (RuntimeException | LinkageError ignored) { }
                    }
                }
            }
            synchronized (RetroPlayerActivity.this) {
                if (runnerThread == Thread.currentThread()) runnerThread = null;
            }
            if (ready && resumed && !closed && !pausedMenu && !fatalError) ui.post(this::sync);
        }, "Detox-" + currentPlatform + "-Frames");
        runnerThread.setDaemon(true);
        runnerThread.start();
    }

    private void stopRunner() {
        Thread thread;
        synchronized (this) {
            runnerOn = false;
            thread = runnerThread;
            if (thread != null) thread.interrupt();
        }
        if (thread != null && thread != Thread.currentThread()) {
            try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        synchronized (this) { if (runnerThread == thread && (thread == null || !thread.isAlive())) runnerThread = null; }
    }

    private void startAudio() {
        synchronized (audioLock) {
            if (audioThread != null || closed) return;
            try {
                if (audioTrack != null && trackSampleRate != audioRate) {
                    try { audioTrack.release(); } catch (RuntimeException ignored) { }
                    audioTrack = null;
                }
                if (audioTrack == null) {
                    int minimum = AudioTrack.getMinBufferSize(audioRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
                    if (minimum <= 0) minimum = 16384;
                    int buffer = Math.max(minimum * 4, 49152);
                    android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_GAME)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build();
                    AudioFormat format = new AudioFormat.Builder()
                            .setSampleRate(audioRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build();
                    audioTrack = new AudioTrack(attrs, format, buffer, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
                    if (audioTrack.getState() != AudioTrack.STATE_INITIALIZED) throw new IllegalStateException("Audio output is unavailable");
                    trackSampleRate = audioRate;
                    audioTrack.setVolume(audioVolume);
                }
                audioTrack.setVolume(audioVolume);
                try {
                    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
                } catch (RuntimeException ignored) { }
                audioTrack.play();
                releaseAudioOnThreadExit = false;
                audioOn = true;
                AudioTrack track = audioTrack;
                audioThread = new Thread(() -> audioLoop(track), "Detox-Retro-Audio");
                audioThread.setDaemon(true);
                audioThread.start();
            } catch (RuntimeException error) {
                audioOn = false;
                audioThread = null;
                if (audioTrack != null) {
                    try { audioTrack.release(); } catch (RuntimeException ignored) { }
                    audioTrack = null;
                }
                trackSampleRate = 0;
                Toast.makeText(this, "Sound unavailable · gameplay continues", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void audioLoop(AudioTrack track) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] samples = new short[8192];
        Thread current = Thread.currentThread();
        try {
            while (audioOn && !closed && audioThread == current) {
                int count = RetroNativeBridge.nativeReadAudio(samples);
                if (count > 0 && audioThread == current) {
                    if (speedMode != 0 && count >= samples.length) {
                        RetroNativeBridge.nativeFlushAudio();
                    }
                    try {
                        int written = track.write(samples, 0, count);
                        if (written < 0) {
                            synchronized (audioLock) {
                                releaseAudioOnThreadExit = true;
                            }
                            ui.post(() -> {
                                if (!closed && ready && resumed && !pausedMenu && !fatalError) {
                                    pauseAudio();
                                    synchronized (audioLock) {
                                        if (audioTrack == track && (audioThread == null || !audioThread.isAlive())) {
                                            try { audioTrack.release(); } catch (RuntimeException ignored) { }
                                            audioTrack = null;
                                            trackSampleRate = 0;
                                        }
                                    }
                                    startAudio();
                                }
                            });
                            break;
                        }
                    } catch (IllegalStateException ignored) { }
                } else {
                    try { Thread.sleep(1); }
                    catch (InterruptedException e) { if (!audioOn) break; }
                }
            }
        } finally {
            synchronized (audioLock) {
                if (audioThread == current) audioThread = null;
                if (releaseAudioOnThreadExit && track != null) {
                    try { track.release(); } catch (RuntimeException ignored) { }
                    if (audioTrack == track) {
                        audioTrack = null;
                        trackSampleRate = 0;
                    }
                    releaseAudioOnThreadExit = false;
                }
            }
        }
    }

    private void pauseAudio() {
        Thread thread;
        AudioTrack track;
        synchronized (audioLock) {
            audioOn = false;
            thread = audioThread;
            track = audioTrack;
            if (track != null) {
                try { track.pause(); track.flush(); }
                catch (IllegalStateException ignored) { }
            }
        }
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
            try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        synchronized (audioLock) {
            if (audioThread == thread && (thread == null || !thread.isAlive())) {
                audioThread = null;
            }
        }
        if (nativeStarted) {
            try { RetroNativeBridge.nativeFlushAudio(); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }

    private void showMenu(AlertDialog dialog) {
        showMenu(dialog, true, null);
    }

    private void showMenu(AlertDialog dialog, boolean attachDefaultKeyListener) {
        showMenu(dialog, attachDefaultKeyListener, null);
    }

    private void showMenu(AlertDialog dialog, boolean attachDefaultKeyListener, Runnable onDismiss) {
        showMenu(dialog, attachDefaultKeyListener, onDismiss, this::resumeGame);
    }

    private void showMenu(AlertDialog dialog, boolean attachDefaultKeyListener, Runnable onDismiss, Runnable onCancelOrBack) {
        if (closed || !resumed) {
            if (onDismiss != null) onDismiss.run();
            return;
        }
        Runnable cancelAction = onCancelOrBack != null ? onCancelOrBack : this::resumeGame;
        if (menu != null) { CompanionInput.clearDialog(menu); menu.dismiss(); }
        menu = dialog;
        dialog.setOnDismissListener(ignored -> {
            CompanionInput.clearDialog(dialog);
            if (menu == dialog) menu = null;
            if (onDismiss != null) onDismiss.run();
        });
        dialog.setOnCancelListener(ignored -> cancelAction.run());
        if (attachDefaultKeyListener) {
            dialog.setOnKeyListener((ignored, key, event) -> {
                if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_BUTTON_B) return false;
                if (event.getAction() == KeyEvent.ACTION_UP) { dialog.dismiss(); cancelAction.run(); }
                return true;
            });
        }
        dialog.show();
        CompanionInput.dialog(dialog);
    }

    private void resumeGame() {
        if (menu != null) { CompanionInput.clearDialog(menu); menu.dismiss(); menu = null; }
        if (editingGamepad && virtualGamepad != null) {
            editingGamepad = false;
            virtualGamepad.setEditMode(false);
        }
        pendingError = null;
        pausedMenu = false;
        updateVirtualGamepadVisibility();
        startPlayTimer();
        if (raSessionActive) { ui.removeCallbacks(raPingTask); ui.postDelayed(raPingTask, RA_PING_INTERVAL_MS); }
        if (gameView != null) {
            gameView.invalidate();
            if (gameView.getParent() instanceof View) ((View) gameView.getParent()).requestFocus();
        }
        sync();
    }

    private LinearLayout createPauseSheetHeader(String eyebrowText, String titleText, String pillText, int accent) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = new TextView(this);
        eyebrow.setText(eyebrowText);
        eyebrow.setTextColor(0xFF9494A2);
        eyebrow.setTextSize(10.5f);
        eyebrow.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        eyebrow.setLetterSpacing(0.11f);
        MenuTypography.skip(eyebrow);
        TextView titleView = new TextView(this);
        titleView.setText(titleText);
        titleView.setTextColor(0xFFF5F5F7);
        titleView.setTextSize(19);
        titleView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        MenuTypography.skip(titleView);
        titleCol.addView(eyebrow);
        titleCol.addView(titleView);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        if (pillText != null && !pillText.isEmpty()) {
            TextView pill = new TextView(this);
            pill.setText(pillText);
            pill.setTextColor(0xFFD8D8E2);
            pill.setTextSize(9.5f);
            pill.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            pill.setLetterSpacing(0.12f);
            pill.setPadding(dp(10), dp(4), dp(10), dp(4));
            android.graphics.drawable.GradientDrawable pillBg = new android.graphics.drawable.GradientDrawable();
            pillBg.setCornerRadius(dp(999));
            pillBg.setColor(0xFF23232B);
            pillBg.setStroke(dp(1), 0xFF383844);
            pill.setBackground(pillBg);
            MenuTypography.skip(pill);
            header.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        }
        return header;
    }

    private void applyPauseDialogWindow(AlertDialog dialog, int maxWidthDp) {
        if (dialog.getWindow() != null) {
            int maxW = Math.min(dp(maxWidthDp), Math.round(getResources().getDisplayMetrics().widthPixels * 0.90f));
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(0.72f);
            android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
            frame.setColor(0xF7141419);
            frame.setCornerRadius(dp(20));
            frame.setStroke(dp(1), 0xFF2C2C36);
            dialog.getWindow().setBackgroundDrawable(frame);
            dialog.getWindow().setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void addPauseSectionLabel(LinearLayout sheet, String text, int topMarginDp) {
        TextView sectionLabel = new TextView(this);
        sectionLabel.setText(text);
        sectionLabel.setTextColor(0xFF7E7E8C);
        sectionLabel.setTextSize(9.5f);
        sectionLabel.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        sectionLabel.setLetterSpacing(0.14f);
        MenuTypography.skip(sectionLabel);
        LinearLayout.LayoutParams sectionLp = new LinearLayout.LayoutParams(-2, -2);
        sectionLp.topMargin = dp(topMarginDp);
        sectionLp.bottomMargin = dp(7);
        sheet.addView(sectionLabel, sectionLp);
    }

    private void addPauseGridRow(LinearLayout parent, View left, View right, int topMarginDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.topMargin = dp(topMarginDp);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, -1, 1f);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, -1, 1f);
        rLp.leftMargin = dp(8);
        row.addView(left, lLp);
        row.addView(right, rLp);
        parent.addView(row, rowLp);
    }

    private void pauseMenu() {
        if (!resumed || closed || pendingError != null) return;
        recordPlayTime();
        pausedMenu = true;
        clearPhysical();
        updateVirtualGamepadVisibility();
        sync();
        boolean highContrast = getSharedPreferences("config", 0).getBoolean("highContrastFocus", false);
        int accent = 0xFFF5F5F7;

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));

        String playedSuffix = (game != null && game.playTimeMs >= 5_000L)
                ? " · " + RetroLibrary.formatPlayTime(game.playTimeMs).toUpperCase(java.util.Locale.ROOT)
                : "";
        String eyebrowText = (currentPlatform == null ? "RETRO" : currentPlatform.toUpperCase(java.util.Locale.ROOT)) + playedSuffix;
        String titleText = game != null ? game.title() : (currentPlatform + " Session");
        sheet.addView(createPauseSheetHeader(eyebrowText, titleText, "Paused", accent),
                new LinearLayout.LayoutParams(-1, -2));

        // Primary matte-ivory Resume pill (unmistakable hierarchy, zero clutter)
        View resumeTile = pauseActionTile("Resume Game", true, accent, highContrast, this::resumeGame);
        LinearLayout.LayoutParams resumeLp = new LinearLayout.LayoutParams(-1, dp(46));
        resumeLp.topMargin = dp(14);
        sheet.addView(resumeTile, resumeLp);

        // Clean uniform 2-column grid (Analogue OS / Delta cadence, zero emojis)
        boolean saveStatesSupported = RetroEmulators.supportsSaveStates(currentPlatform);
        addPauseSectionLabel(sheet, "Saves & controls", 14);
        addPauseGridRow(sheet,
                pauseActionTile(saveStatesSupported ? "Quick Save · S1" : "Quick Save · Off", false, accent, highContrast, () -> save(0, false)),
                pauseActionTile(saveStatesSupported ? "Save / Load Slots" : "Save States · N/A", false, accent, highContrast, () -> slots(true)),
                0);
        addPauseGridRow(sheet,
                pauseToggleTile("Speed",
                        () -> speedMode == 1 ? "2×" : speedMode == 2 ? "0.5×" : "1×",
                        () -> speedMode != 0, accent, highContrast, () -> {
                            speedMode = (speedMode + 1) % 3;
                            fastForward = speedMode == 1;
                            synchronized (nativeLock) {
                                if (isActiveNativeLocked()) {
                                    RetroNativeBridge.nativeSetFastForward(fastForward);
                                    RetroNativeBridge.nativeFlushAudio();
                                }
                            }
                        }),
                pauseToggleTile("Audio", () -> muted ? "Muted" : "On", () -> !muted, accent, highContrast, () -> {
                    muted = !muted;
                    synchronized (nativeLock) {
                        if (isActiveNativeLocked()) RetroNativeBridge.nativeSetMuted(muted);
                    }
                }),
                8);
        View rightTool = touchChromeEnabled
                ? pauseActionTile("Edit Gamepad", false, accent, highContrast, this::startGamepadEditor)
                : pauseActionTile("Gamepad QR", false, accent, highContrast, this::showControllerPairing);
        addPauseGridRow(sheet,
                pauseActionTile("Rewind · " + rewindSecondsLabel(), false, accent, highContrast, this::performRewind),
                rightTool,
                8);

        addPauseSectionLabel(sheet, "Settings", 12);
        addPauseGridRow(sheet,
                pauseActionTile("Video & Display  ›", false, accent, highContrast, this::showPauseVideoMenu),
                pauseActionTile("Controls & Game  ›", false, accent, highContrast, this::showPauseControlsMenu),
                0);
        View saveCoverTile = pauseActionTile("Save Frame as Cover Art", false, accent, highContrast, this::saveCurrentFrameAsCover);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(-1, dp(40));
        scLp.topMargin = dp(8);
        sheet.addView(saveCoverTile, scLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
        footerLp.topMargin = dp(14);
        if (touchChromeEnabled) {
            View qrLink = pauseActionTile("Phone QR", false, accent, highContrast, this::showControllerPairing);
            footer.addView(qrLink, new LinearLayout.LayoutParams(-2, dp(38)));
            View spacer = new View(this);
            footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        } else {
            TextView hint = new TextView(this);
            hint.setText("Press Back or B to resume");
            hint.setTextColor(0xFF7E7E8C);
            hint.setTextSize(11.5f);
            MenuTypography.skip(hint);
            footer.addView(hint, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        View exitTile = pauseActionTile("Exit Game", false, 0xFFF87171, highContrast, this::finish);
        footer.addView(exitTile, new LinearLayout.LayoutParams(-2, dp(38)));
        sheet.addView(footer, footerLp);

        ScrollView scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setFillViewport(false);
        scroller.addView(sheet);
        AlertDialog dialog = DetoxDialogStyle.builder(this).setView(scroller).create();
        showMenu(dialog);
        applyPauseDialogWindow(dialog, 488);
        resumeTile.post(resumeTile::requestFocus);
    }

    private void showPauseVideoMenu() {
        boolean highContrast = getSharedPreferences("config", 0).getBoolean("highContrastFocus", false);
        int accent = RetroStationUI.retroAccentColor(this);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));
        sheet.addView(createPauseSheetHeader("PAUSE MENU", "Video & Display", null, accent),
                new LinearLayout.LayoutParams(-1, -2));

        View[] items = {
                pauseToggleTile("Aspect Ratio", () -> fillScreen ? (touchChromeEnabled ? "Fill Screen" : "Fill TV") : platformAspectLabel(currentPlatform), () -> fillScreen, accent, highContrast, () -> {
                    fillScreen = !fillScreen;
                    RetroEmulatorSettings.saveFillScreen(this, currentPlatform, fillScreen);
                    RetroInputIpc.sendPrefSync("detox_retro_emulators", displayFillKey(currentPlatform), "bool", String.valueOf(fillScreen));
                    float nextAspect = platformAspectRatio(currentPlatform);
                    gameView.setAspectRatio(nextAspect);
                    gameView.setFillScreen(fillScreen);
                    if (virtualGamepad != null) {
                        virtualGamepad.setGameArea(fillScreen, nextAspect);
                    }
                }),
                pauseToggleTile("Picture Filter", () -> smoothFilter ? "Smooth" : "Sharp", () -> smoothFilter, accent, highContrast, () -> {
                    smoothFilter = !smoothFilter;
                    getSharedPreferences("config", 0).edit().putBoolean("retroSmoothFilter", smoothFilter).apply();
                    RetroInputIpc.sendPrefSync("config", "retroSmoothFilter", "bool", String.valueOf(smoothFilter));
                    gameView.setSmoothFilter(smoothFilter);
                }),
                pauseToggleTile("Display Filter",
                        () -> displayFilter == RetroGameView.DISPLAY_CRT ? "CRT Scan"
                                : displayFilter == RetroGameView.DISPLAY_LCD ? "LCD Grid" : "Off",
                        () -> displayFilter != RetroGameView.DISPLAY_OFF, accent, highContrast, () -> {
                            displayFilter = (displayFilter + 1) % 3;
                            getSharedPreferences("config", 0).edit()
                                    .putInt("retroDisplayFilter", displayFilter)
                                    .putBoolean("retroCrtScanlines", displayFilter == RetroGameView.DISPLAY_CRT)
                                    .apply();
                            RetroInputIpc.sendPrefSync("config", "retroDisplayFilter", "int", String.valueOf(displayFilter));
                            RetroInputIpc.sendPrefSync("config", "retroCrtScanlines", "bool", String.valueOf(displayFilter == RetroGameView.DISPLAY_CRT));
                            gameView.setDisplayFilter(displayFilter);
                        }),
                pauseToggleTile("Console Bezel",
                        () -> bezelMode == RetroGameView.BEZEL_FRAME ? "Console Frame"
                                : bezelMode == RetroGameView.BEZEL_GLOW ? "Ambient Glow" : "Off",
                        () -> bezelMode != RetroGameView.BEZEL_OFF, accent, highContrast, () -> {
                            bezelMode = (bezelMode + 1) % 3;
                            String bezelPrefKey = touchChromeEnabled ? "retroMobileBezelMode" : "retroBezelMode";
                            getSharedPreferences("config", 0).edit().putInt(bezelPrefKey, bezelMode).apply();
                            RetroInputIpc.sendPrefSync("config", bezelPrefKey, "int", String.valueOf(bezelMode));
                            gameView.setBezelMode(bezelMode);
                        }),
                pauseToggleTile("FPS HUD", () -> showFpsHud ? "On" : "Off", () -> showFpsHud, accent, highContrast, () -> {
                    showFpsHud = !showFpsHud;
                    getSharedPreferences("config", 0).edit().putBoolean("retroShowFps", showFpsHud).apply();
                    RetroInputIpc.sendPrefSync("config", "retroShowFps", "bool", String.valueOf(showFpsHud));
                    if (fpsHudOverlay != null) fpsHudOverlay.setVisibility(showFpsHud ? View.VISIBLE : View.GONE);
                })
        };
        LinearLayout.LayoutParams firstLp = new LinearLayout.LayoutParams(-1, -2);
        firstLp.topMargin = dp(12);
        firstLp.bottomMargin = dp(7);
        for (int i = 0; i < items.length; i++) {
            LinearLayout.LayoutParams lp = i == 0 ? firstLp : new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) lp.bottomMargin = dp(7);
            sheet.addView(items[i], lp);
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
        footerLp.topMargin = dp(8);
        View backTile = pauseActionTile("‹  Back to Pause", false, accent, highContrast, this::pauseMenu);
        footer.addView(backTile, new LinearLayout.LayoutParams(-2, -2));
        sheet.addView(footer, footerLp);

        AlertDialog dialog = DetoxDialogStyle.builder(this).setView(wrapScrollSheet(sheet)).create();
        showMenu(dialog, true, null, this::pauseMenu);
        applyPauseDialogWindow(dialog, 460);
        items[0].post(items[0]::requestFocus);
    }

    private void showPauseControlsMenu() {
        boolean highContrast = getSharedPreferences("config", 0).getBoolean("highContrastFocus", false);
        int accent = RetroStationUI.retroAccentColor(this);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));
        sheet.addView(createPauseSheetHeader("PAUSE MENU", "Controls & Game", null, accent),
                new LinearLayout.LayoutParams(-1, -2));

        java.util.List<View> items = new java.util.ArrayList<>();
        items.add(pauseToggleTile("Volume", () -> Math.round(audioVolume * 100f) + "%", () -> !muted, accent, highContrast, () -> {
            int pct = Math.round(audioVolume * 100f);
            int nextPct = pct < 50 ? 50 : pct < 75 ? 75 : pct < 85 ? 85 : pct < 100 ? 100 : 25;
            audioVolume = nextPct / 100f;
            getSharedPreferences("config", 0).edit().putInt("retroAudioVolume", nextPct).apply();
            RetroInputIpc.sendPrefSync("config", "retroAudioVolume", "int", String.valueOf(nextPct));
            synchronized (audioLock) {
                if (audioTrack != null) {
                    try { audioTrack.setVolume(audioVolume); }
                    catch (IllegalStateException ignored) { }
                }
            }
        }));
        if (virtualGamepad != null) {
            virtualGamepad.setFastForwardActive(fastForward);
        }
        items.add(pauseToggleTile("Face Buttons", () -> swapFaceButtons ? "Swap A/B·X/Y" : "Standard", () -> swapFaceButtons, accent, highContrast, () -> {
            swapFaceButtons = !swapFaceButtons;
            getSharedPreferences("config", 0).edit().putBoolean("retroSwapFaceButtons", swapFaceButtons).apply();
            RetroInputIpc.sendPrefSync("config", "retroSwapFaceButtons", "bool", String.valueOf(swapFaceButtons));
        }));
        items.add(pauseActionTile("Remap Buttons", false, accent, highContrast, this::showRemapDialog));
        items.add(pauseToggleTile("Auto-Resume", () -> autoResume ? "On" : "Off", () -> autoResume, accent, highContrast, () -> {
            autoResume = !autoResume;
            getSharedPreferences("config", 0).edit().putBoolean("retroAutoResume", autoResume).apply();
            RetroInputIpc.sendPrefSync("config", "retroAutoResume", "bool", String.valueOf(autoResume));
        }));
        items.add(pauseToggleTile("Auto-Save on Pause", () -> autoSaveOnPause ? "On" : "Off", () -> autoSaveOnPause, accent, highContrast, () -> {
            autoSaveOnPause = !autoSaveOnPause;
            getSharedPreferences("config", 0).edit().putBoolean("retroAutoSaveOnPause", autoSaveOnPause).apply();
        }));
        items.add(pauseToggleTile("Turbo A / B", () -> turboEnabled ? "On" : "Off", () -> turboEnabled, accent, highContrast, () -> {
            turboEnabled = !turboEnabled;
            getSharedPreferences("config", 0).edit().putBoolean("retroTurboAB", turboEnabled).apply();
        }));
        if (touchChromeEnabled && virtualGamepad != null) {
            items.add(pauseToggleTile("Gamepad Skin",
                    () -> RetroVirtualGamepadView.SKIN_LABELS[virtualGamepad.getSkinMode()],
                    () -> virtualGamepad.getSkinMode() != RetroVirtualGamepadView.SKIN_DARK,
                    accent, highContrast,
                    () -> virtualGamepad.setSkinMode((virtualGamepad.getSkinMode() + 1) % 3)));
            items.add(pauseToggleTile("Haptics",
                    () -> RetroVirtualGamepadView.HAPTIC_LABELS[virtualGamepad.getHapticLevel()],
                    () -> virtualGamepad.getHapticLevel() > 0,
                    accent, highContrast,
                    () -> virtualGamepad.setHapticLevel((virtualGamepad.getHapticLevel() + 1) % 4)));
            items.add(pauseToggleTile("Button Click",
                    () -> virtualGamepad.isClickSoundEnabled() ? "On" : "Off",
                    () -> virtualGamepad.isClickSoundEnabled(),
                    accent, highContrast,
                    () -> virtualGamepad.setClickSoundEnabled(!virtualGamepad.isClickSoundEnabled())));
            if (RetroVirtualGamepadView.isAnalogPlatform(currentPlatform)) {
                items.add(pauseToggleTile("Left Control",
                        () -> RetroVirtualGamepadView.LEFT_MODE_LABELS[virtualGamepad.getLeftControlMode()],
                        () -> virtualGamepad.getLeftControlMode() != RetroVirtualGamepadView.LEFT_MODE_DPAD,
                        accent, highContrast,
                        () -> virtualGamepad.cycleLeftControlMode()));
            }
        }
        if (game != null) {
            String cheatLabel = RetroEmulators.supportsCheats(currentPlatform)
                    ? ("Cheats (" + countEnabledCheats(game.cheats) + "/" + (game.cheats == null ? 0 : game.cheats.size()) + ")  ›")
                    : "Cheats · N/A";
            items.add(pauseActionTile(cheatLabel, false, accent, highContrast, this::showPauseCheatsMenu));
        }
        items.add(pauseToggleTile("Game Profile",
                () -> hasPerGameProfile(romHash) ? "Custom · Reset" : "Save This Game",
                () -> hasPerGameProfile(romHash),
                accent, highContrast,
                () -> {
                    if (hasPerGameProfile(romHash)) {
                        clearPerGameProfile(romHash);
                        Toast.makeText(this, "Cleared per-game settings", Toast.LENGTH_SHORT).show();
                    } else {
                        savePerGameProfile(romHash);
                        Toast.makeText(this, "Saved aspect, filter & pad for this game", Toast.LENGTH_SHORT).show();
                    }
                }));
        items.add(pauseActionTile("Export Save (.srm/.mcr)", false, accent, highContrast, this::startExportSave));
        items.add(pauseActionTile("Import Save (.srm/.mcr)", false, accent, highContrast, this::startImportSave));
        if (!isDiscPlatform(currentPlatform) && !RetroEmulators.isArcadePlatform(currentPlatform)) {
            items.add(pauseToggleTile("Run-Ahead", () -> runAheadEnabled ? "1 Frame" : "Off", () -> runAheadEnabled, accent, highContrast, () -> {
                runAheadEnabled = !runAheadEnabled;
                getSharedPreferences("config", 0).edit().putBoolean("retroRunAhead", runAheadEnabled).apply();
                RetroInputIpc.sendPrefSync("config", "retroRunAhead", "bool", String.valueOf(runAheadEnabled));
            }));
        }

        int diskCount = 0;
        int currentDiscIdx = 0;
        if (isDiscPlatform(currentPlatform)) {
            synchronized (nativeLock) {
                if (isActiveNativeLocked()) {
                    diskCount = RetroNativeBridge.nativeGetDiskCount();
                    currentDiscIdx = RetroNativeBridge.nativeGetDiskIndex();
                }
            }
        }
        if (diskCount > 1) {
            int currentDisc = Math.max(1, Math.min(diskCount, currentDiscIdx + 1));
            items.add(pauseActionTile("Swap Disc (" + currentDisc + "/" + diskCount + ")", false, accent, highContrast, this::showSwapDiscDialog));
        }
        if (RetroAchievementsClient.isLoggedIn(this) || raGame != null) {
            String raLabel = raGame != null ? "Achievements (" + raGame.items.size() + ")" : "RetroAchievements";
            items.add(pauseActionTile(raLabel, false, accent, highContrast, this::showAchievementsDialog));
        }

        for (int i = 0; i < items.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            if (i == 0) lp.topMargin = dp(12);
            lp.bottomMargin = dp(7);
            sheet.addView(items.get(i), lp);
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
        footerLp.topMargin = dp(8);
        View backTile = pauseActionTile("‹  Back to Pause", false, accent, highContrast, this::pauseMenu);
        footer.addView(backTile, new LinearLayout.LayoutParams(-2, -2));
        sheet.addView(footer, footerLp);

        AlertDialog dialog = DetoxDialogStyle.builder(this).setView(wrapScrollSheet(sheet)).create();
        showMenu(dialog, true, null, this::pauseMenu);
        applyPauseDialogWindow(dialog, 460);
        items.get(0).post(items.get(0)::requestFocus);
    }

    private ScrollView wrapScrollSheet(LinearLayout sheet) {
        ScrollView scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setFillViewport(false);
        scroller.addView(sheet);
        return scroller;
    }

    private View pauseActionTile(String label, boolean primary, int accent, boolean highContrast, Runnable onClick) {
        TextView tile = new TextView(this);
        tile.setText(label);
        tile.setGravity(Gravity.CENTER);
        tile.setSingleLine(true);
        tile.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tile.setTextSize(primary ? 14f : 12.5f);
        tile.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        tile.setPadding(dp(14), dp(11), dp(14), dp(11));
        tile.setFocusable(true);
        tile.setClickable(true);
        MenuTypography.skip(tile);
        final boolean danger = !primary && accent == 0xFFF87171;
        Runnable style = () -> {
            boolean focused = tile.hasFocus();
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(12));
            if (primary) {
                bg.setColor(focused ? 0xFFFFFFFF : 0xFFF5F5F7);
                bg.setStroke(dp(focused ? 2 : 0), 0xFFFFFFFF);
                tile.setTextColor(0xFF0E0E10);
            } else if (danger) {
                bg.setColor(focused ? 0xFF471C22 : 0xFF281519);
                bg.setStroke(dp(1), focused ? 0xFFF87171 : 0xFF4F242B);
                tile.setTextColor(0xFFFCA5A5);
            } else {
                bg.setColor(focused ? 0xFF34343F : 0xFF202028);
                bg.setStroke(dp(focused ? 2 : 1), focused ? 0xFFE5E5EC : 0xFF2E2E3A);
                tile.setTextColor(focused ? 0xFFFFFFFF : 0xFFE8E8F0);
            }
            tile.setBackground(bg);
        };
        style.run();
        tile.setOnFocusChangeListener((v, focused) -> {
            style.run();
            v.animate().scaleX(focused ? 1.02f : 1f).scaleY(focused ? 1.02f : 1f).setDuration(90L).start();
        });
        tile.setOnClickListener(v -> onClick.run());
        tile.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_A && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                v.performClick();
                return true;
            }
            return false;
        });
        DetoxPointerFocus.install(tile);
        return tile;
    }

    private View pauseToggleTile(String label, java.util.function.Supplier<String> valueText,
                                 java.util.function.BooleanSupplier activeState, int accent,
                                 boolean highContrast, Runnable toggleAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(13), dp(10), dp(10), dp(10));
        card.setFocusable(true);
        card.setClickable(true);

        TextView nameView = new TextView(this);
        nameView.setText(label);
        nameView.setTextColor(0xFFE8E8F0);
        nameView.setTextSize(12.5f);
        nameView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        nameView.setSingleLine(true);
        MenuTypography.skip(nameView);
        card.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = new TextView(this);
        badge.setTextSize(10.5f);
        badge.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        badge.setSingleLine(true);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        MenuTypography.skip(badge);
        card.addView(badge, new LinearLayout.LayoutParams(-2, -2));

        Runnable refresh = () -> {
            boolean focused = card.hasFocus();
            boolean on = activeState.getAsBoolean();
            badge.setText(valueText.get());
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(focused ? 0xFF34343F : 0xFF202028);
            bg.setStroke(dp(focused ? 2 : 1), focused ? 0xFFE5E5EC : 0xFF2E2E3A);
            card.setBackground(bg);

            android.graphics.drawable.GradientDrawable badgeBg = new android.graphics.drawable.GradientDrawable();
            badgeBg.setCornerRadius(dp(999));
            badgeBg.setColor(on ? 0xFFF5F5F7 : 0xFF2D2D38);
            badge.setBackground(badgeBg);
            badge.setTextColor(on ? 0xFF0E0E10 : 0xFFA2A2B2);
        };
        refresh.run();
        card.setOnFocusChangeListener((v, focused) -> {
            refresh.run();
            v.animate().scaleX(focused ? 1.02f : 1f).scaleY(focused ? 1.02f : 1f).setDuration(90L).start();
        });
        card.setOnClickListener(v -> {
            toggleAction.run();
            refresh.run();
        });
        card.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BUTTON_A && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                v.performClick();
                return true;
            }
            return false;
        });
        DetoxPointerFocus.install(card);
        return card;
    }

    private void showControllerPairing() {
        PhoneCompanionServer session = PhoneCompanionServer.activeServer();
        String knownUrl = null, knownPin = null, knownPairingUrl = null;
        boolean localOwned = false;
        if (session != null && session.isRunning()) {
            knownUrl = session.url();
            knownPin = session.pin();
            knownPairingUrl = session.pairingUrl();
            localOwned = session == ownedPairingServer;
        } else if (!RetroInputHub.remoteServerUrl().isEmpty() && !RetroInputHub.remotePairingUrl().isEmpty()) {
            knownUrl = RetroInputHub.remoteServerUrl();
            knownPin = RetroInputHub.remoteServerPin();
            knownPairingUrl = RetroInputHub.remotePairingUrl();
        }
        final PhoneCompanionServer initialSession = session;
        final String initUrl = knownUrl, initPin = knownPin, initPairing = knownPairingUrl;
        final boolean initOwned = localOwned;
        final int side = Math.max(dp(140), Math.min(dp(220), getResources().getDisplayMetrics().heightPixels / 3));
        io.execute(() -> {
            PhoneCompanionServer resolvedSession = initialSession;
            String sessionUrl = initUrl, sessionPin = initPin, sessionPairingUrl = initPairing;
            boolean isOwned = initOwned;
            String errorDetail = null;
            if (sessionUrl == null || sessionPairingUrl == null) {
                try {
                    PhoneCompanionServer started = new PhoneCompanionServer(this, new PhoneCompanionServer.Listener() {
                        @Override public String appsJson() { return "[]"; }
                        @Override public boolean onRemoteKey(String key) { return false; }
                        @Override public boolean onLaunch(String name) { return false; }
                        @Override public boolean onTextReceived(String text) { return false; }
                        @Override public void onPaired() { }
                        @Override public void onSessionStopped() { }
                        @Override public void onWallpaperReceived(File file) { file.delete(); }
                        @Override public void onVideoReceived(File file) { file.delete(); }
                    }, true);
                    started.start();
                    if (closed) {
                        started.stop();
                        return;
                    }
                    resolvedSession = started;
                    ownedPairingServer = started;
                    sessionUrl = started.url();
                    sessionPin = started.pin();
                    sessionPairingUrl = started.pairingUrl();
                    isOwned = true;
                } catch (IOException | RuntimeException error) {
                    if (!RetroInputHub.remoteServerUrl().isEmpty() && !RetroInputHub.remotePairingUrl().isEmpty()) {
                        sessionUrl = RetroInputHub.remoteServerUrl();
                        sessionPin = RetroInputHub.remoteServerPin();
                        sessionPairingUrl = RetroInputHub.remotePairingUrl();
                    } else {
                        String[] cached = PhoneCompanionServer.readActiveFromCache(this);
                        if (cached != null) {
                            sessionUrl = cached[0];
                            sessionPin = cached[1];
                            sessionPairingUrl = cached[2];
                        } else {
                            errorDetail = error.getMessage();
                        }
                    }
                }
            }
            if (sessionUrl == null || sessionPairingUrl == null) {
                final String detail = errorDetail;
                ui.post(() -> {
                    if (closed || !resumed || !pausedMenu) return;
                    showMenu(DetoxDialogStyle.builder(this).setTitle("Phone gamepad unavailable")
                            .setMessage(detail != null && !detail.trim().isEmpty()
                                    ? detail
                                    : "Could not start pairing. Check that the TV is connected to your home network, then try again.")
                            .setPositiveButton("Back", (d, w) -> pauseMenu()).create());
                });
                return;
            }
            String scanUrl = sessionPairingUrl + "&gamepad=1";
            final android.graphics.Bitmap qrBitmap = PhoneCompanionQr.make(scanUrl, side);
            final PhoneCompanionServer pairingSession = resolvedSession;
            final String finalUrl = sessionUrl, finalPin = sessionPin;
            final boolean finalOwned = isOwned;
            ui.post(() -> {
                if (closed || !resumed || !pausedMenu) {
                    if (qrBitmap != null && !qrBitmap.isRecycled()) qrBitmap.recycle();
                    return;
                }
                android.widget.ScrollView scroller = new android.widget.ScrollView(this);
                scroller.setFillViewport(true);
                DetoxDialogStyle.enableMatrixBackdrop(scroller);
                LinearLayout content = new LinearLayout(this);
                content.setOrientation(LinearLayout.VERTICAL);
                content.setGravity(Gravity.CENTER_HORIZONTAL);
                content.setPadding(dp(16), dp(8), dp(16), dp(8));
                TextView instructions = new TextView(this);
                instructions.setText("Scan with your phone on the same home network to connect automatically.");
                instructions.setTextColor(0xfff5faff);
                instructions.setTextSize(15);
                instructions.setGravity(Gravity.CENTER);
                content.addView(instructions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                ImageView qr = new ImageView(this);
                qr.setContentDescription("Phone gamepad pairing QR code");
                qr.setBackgroundColor(Color.WHITE);
                qr.setPadding(dp(6), dp(6), dp(6), dp(6));
                qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (qrBitmap != null) {
                    qr.setImageBitmap(qrBitmap);
                    LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(side, side);
                    qrLp.topMargin = dp(10);
                    qrLp.bottomMargin = dp(6);
                    content.addView(qr, qrLp);
                }

                TextView details = new TextView(this);
                details.setText(finalUrl + "/?gamepad=1\nPairing code: " + finalPin
                        + "\nConsole: " + (currentPlatform == null ? "NES" : currentPlatform));
                details.setTextColor(0xfff5faff);
                details.setTextSize(14);
                details.setGravity(Gravity.CENTER);
                details.setPadding(0, dp(6), 0, 0);
                content.addView(details, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                scroller.addView(content);

                AlertDialog.Builder builder = DetoxDialogStyle.builder(this).setTitle("Connect phone gamepad")
                        .setView(scroller)
                        .setPositiveButton("Resume game", (d, w) -> resumeGame())
                        .setNegativeButton("Back", (d, w) -> pauseMenu());
                if (finalOwned && pairingSession != null) {
                    builder.setNeutralButton("Stop pairing", (d, w) -> {
                        io.execute(pairingSession::stop);
                        ownedPairingServer = null;
                        pauseMenu();
                    });
                }
                showMenu(builder.create(), true, () -> {
                    if (qrBitmap != null && !qrBitmap.isRecycled()) qrBitmap.recycle();
                }, this::pauseMenu);
            });
        });
    }

    private static File committedStateFile(File base) {
        if (base == null) return null;
        File backup = new File(base.getPath() + ".bak");
        return backup.isFile() ? backup : (base.isFile() ? base : null);
    }

    private void slots(boolean save) {
        if (!ready) { showMenu(DetoxDialogStyle.builder(this).setTitle(currentPlatform + " player").setMessage("Wait for the game to load first").setPositiveButton("Back", (d, w) -> pauseMenu()).create()); return; }
        if (!RetroEmulators.supportsSaveStates(currentPlatform)) {
            showMenu(DetoxDialogStyle.builder(this)
                    .setTitle(currentPlatform + " save states disabled")
                    .setMessage("Use in-game Memory Card saves on Play! PS2. Libretro save states are disabled on this core because they can freeze or crash during save/load.")
                    .setPositiveButton("Back", (d, w) -> pauseMenu()).create(), true, null, this::pauseMenu);
            return;
        }
        final String snapshotHash = romHash;
        final String snapshotPlatform = currentPlatform;
        io.execute(() -> {
            String[] labels = new String[3];
            android.graphics.Bitmap[] thumbs = new android.graphics.Bitmap[3];
            boolean[] exists = new boolean[3];
            boolean[] hasLegacy = new boolean[3];
            String errMsg = null;
            for (int i = 0; i < labels.length; i++) {
                try {
                    File base = stateFile(getFilesDir(), snapshotHash, i, snapshotPlatform).getBaseFile();
                    File committed = committedStateFile(base);
                    if (committed != null) {
                        exists[i] = true;
                        Date date = new Date(committed.lastModified());
                        labels[i] = "Slot " + (i + 1) + " · " + android.text.format.DateFormat.getDateFormat(this).format(date) + " " + android.text.format.DateFormat.getTimeFormat(this).format(date);
                        thumbs[i] = readThumbnail(getFilesDir(), snapshotHash, i, snapshotPlatform);
                    } else if ("NES".equals(snapshotPlatform) && legacyStateFile(snapshotHash, i).exists()) {
                        hasLegacy[i] = true;
                        labels[i] = "Slot " + (i + 1) + " · old JSNES save kept";
                    } else {
                        labels[i] = "Slot " + (i + 1) + " · Empty";
                    }
                } catch (Exception e) {
                    errMsg = e.getMessage();
                    break;
                }
            }
            final String finalErr = errMsg;
            ui.post(() -> {
                if (closed || !resumed || !pausedMenu) {
                    for (android.graphics.Bitmap b : thumbs) if (b != null && !b.isRecycled()) b.recycle();
                    return;
                }
                if (finalErr != null) {
                    for (android.graphics.Bitmap b : thumbs) if (b != null && !b.isRecycled()) b.recycle();
                    error(finalErr);
                    return;
                }
                LinearLayout gallerySheet = new LinearLayout(this);
                gallerySheet.setOrientation(LinearLayout.VERTICAL);
                gallerySheet.setPadding(dp(20), dp(18), dp(20), dp(16));
                int accent = RetroStationUI.retroAccentColor(this);
                gallerySheet.addView(createPauseSheetHeader(currentPlatform + " · SAVE GALLERY",
                        save ? "Save game state" : "Load game state", null, accent),
                        new LinearLayout.LayoutParams(-1, -2));

                LinearLayout cardRow = new LinearLayout(this);
                cardRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
                rowLp.topMargin = dp(14);
                View firstCard = null;
                for (int i = 0; i < 3; i++) {
                    final int slot = i;
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setGravity(Gravity.CENTER_HORIZONTAL);
                    card.setPadding(dp(10), dp(10), dp(10), dp(10));
                    card.setFocusable(true);
                    card.setClickable(true);
                    android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
                    cardBg.setCornerRadius(dp(12));
                    cardBg.setColor(0x22FFFFFF);
                    cardBg.setStroke(dp(1), 0x38FFFFFF);
                    card.setBackground(cardBg);

                    ImageView preview = new ImageView(this);
                    preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    if (thumbs[i] != null && !thumbs[i].isRecycled()) {
                        preview.setImageBitmap(thumbs[i]);
                    } else {
                        preview.setBackgroundColor(0xFF0E1622);
                    }
                    LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(-1, dp(104));
                    imgLp.bottomMargin = dp(8);
                    card.addView(preview, imgLp);

                    TextView slotBadge = new TextView(this);
                    slotBadge.setText("SLOT " + (i + 1) + (exists[i] ? "" : hasLegacy[i] ? " · LEGACY" : " · EMPTY"));
                    slotBadge.setTextColor(exists[i] ? accent : 0xFFAABCCB);
                    slotBadge.setTextSize(11.5f);
                    slotBadge.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
                    card.addView(slotBadge);

                    TextView sub = new TextView(this);
                    int dotIdx = labels[i].indexOf(" · ");
                    sub.setText(dotIdx >= 0 ? labels[i].substring(dotIdx + 3) : labels[i]);
                    sub.setTextColor(0xFFEAF3FF);
                    sub.setTextSize(11f);
                    sub.setGravity(Gravity.CENTER);
                    sub.setMaxLines(2);
                    sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
                    subLp.topMargin = dp(3);
                    card.addView(sub, subLp);

                    card.setOnFocusChangeListener((v, has) -> {
                        cardBg.setColor(has ? ((accent & 0x00FFFFFF) | 0x36000000) : 0x22FFFFFF);
                        cardBg.setStroke(dp(has ? 2 : 1), has ? accent : 0x38FFFFFF);
                        v.animate().scaleX(has ? 1.03f : 1f).scaleY(has ? 1.03f : 1f).setDuration(90).start();
                    });
                    card.setOnClickListener(v -> {
                        if (save && exists[slot]) {
                            String overwriteMsg = playStation
                                    ? "Replace the PlayStation save state in this slot?"
                                    : "NES".equals(snapshotPlatform)
                                            ? "Replace this FCEUmm save in this slot? Older JSNES saves are stored separately and remain untouched."
                                            : "Replace the " + snapshotPlatform + " save state in this slot?";
                            showMenu(DetoxDialogStyle.builder(this).setTitle("Overwrite slot " + (slot + 1) + "?")
                                    .setMessage(overwriteMsg)
                                    .setPositiveButton("Overwrite", (d, w) -> save(slot)).setNegativeButton("Cancel", (d, w) -> slots(true)).create(),
                                    true, null, () -> slots(true));
                        } else if (save) save(slot);
                        else if (exists[slot]) load(slot);
                        else if ("NES".equals(snapshotPlatform) && hasLegacy[slot]) {
                            showMenu(DetoxDialogStyle.builder(this).setTitle("Older save state")
                                    .setMessage("This slot contains a JSNES state. FCEUmm cannot load that format; the old file is preserved. Save a new FCEUmm state to use this slot.")
                                    .setPositiveButton("Back", (d, w) -> slots(false)).create(),
                                    true, null, () -> slots(false));
                        } else slots(false);
                    });
                    if (firstCard == null) firstCard = card;
                    LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, -2, 1f);
                    if (i > 0) cardLp.leftMargin = dp(10);
                    cardRow.addView(card, cardLp);
                }
                gallerySheet.addView(cardRow, rowLp);

                View backBtn = pauseActionTile("Back to Pause", false, accent, false, this::pauseMenu);
                LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(-2, -2);
                backLp.topMargin = dp(14);
                backLp.gravity = Gravity.END;
                gallerySheet.addView(backBtn, backLp);

                AlertDialog galleryDialog = DetoxDialogStyle.builder(this).setView(gallerySheet).create();
                showMenu(galleryDialog, true, () -> {
                    for (android.graphics.Bitmap b : thumbs) if (b != null && !b.isRecycled()) b.recycle();
                }, this::pauseMenu);
                applyPauseDialogWindow(galleryDialog, 560);
                if (firstCard != null) firstCard.post(firstCard::requestFocus);
            });
        });
    }

    private void quickStateFromPhone(boolean saveState) {
        if (closed || !ready) return;
        if (!RetroEmulators.supportsSaveStates(currentPlatform)) {
            Toast.makeText(this, currentPlatform + " uses in-game Memory Card saves", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (saveState) {
                save(0, false);
            } else if (committedStateFile(stateFile(0).getBaseFile()) != null) {
                load(0, false);
            } else {
                Toast.makeText(this, "Slot 1 is empty — Quick Save first", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Quick state error: " + safe(e), Toast.LENGTH_SHORT).show();
        }
    }

    private void saveAutoStateLocked() {
        if (!RetroEmulators.supportsSaveStates(currentPlatform)) return;
        try {
            byte[] state = RetroNativeBridge.nativeSaveState();
            if (state == null || state.length == 0 || state.length > MAX_STATE_BYTES) return;
            java.io.ByteArrayOutputStream gzOut = new java.io.ByteArrayOutputStream(Math.min(state.length / 4, 512 * 1024));
            try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(gzOut)) {
                gz.write(state);
            }
            byte[] compressed = gzOut.toByteArray();
            JSONObject document = new JSONObject()
                    .put("format", stateFormat(currentPlatform))
                    .put("core", coreId(currentPlatform, usingFba2012))
                    .put("rom", romHash)
                    .put("slot", 0)
                    .put("stateGzip", Base64.encodeToString(compressed, Base64.NO_WRAP));
            byte[] contents = document.toString().getBytes(StandardCharsets.UTF_8);
            if (contents.length > MAX_STATE_FILE_BYTES) return;
            AtomicFile target = stateFile(0);
            FileOutputStream stream = null;
            try { stream = target.startWrite(); stream.write(contents); target.finishWrite(stream); }
            catch (Exception err) { if (stream != null) target.failWrite(stream); }
        } catch (Exception ignored) { }
    }

    private void save(int slot) { save(slot, true); }

    private void save(int slot, boolean reopenSlots) {
        if (closed || !ready) return;
        if (!RetroEmulators.supportsSaveStates(currentPlatform)) {
            Toast.makeText(this, currentPlatform + " uses in-game Memory Card saves (save states disabled)", Toast.LENGTH_SHORT).show();
            return;
        }
        final android.graphics.Bitmap thumb = gameView.captureThumbnail();
        if (saveIo.isShutdown()) {
            if (thumb != null) thumb.recycle();
            return;
        }
        saveIo.execute(() -> {
            try {
                byte[] state;
                synchronized (nativeLock) {
                    if (closed || !isActiveNativeLocked()) throw new IOException("Game is no longer running");
                    state = RetroNativeBridge.nativeSaveState();
                }
                if (state == null || state.length == 0 || state.length > MAX_STATE_BYTES) throw new IOException("The emulator could not create a save state");
                java.io.ByteArrayOutputStream gzOut = new java.io.ByteArrayOutputStream(Math.min(state.length / 4, 2 * 1024 * 1024));
                try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(gzOut)) {
                    gz.write(state);
                }
                state = null;
                byte[] compressed = gzOut.toByteArray();
                JSONObject document = new JSONObject().put("format", stateFormat(currentPlatform)).put("core", coreId(currentPlatform, usingFba2012)).put("rom", romHash)
                        .put("slot", slot).put("stateGzip", Base64.encodeToString(compressed, Base64.NO_WRAP));
                compressed = null;
                if (thumb != null) {
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    android.graphics.Bitmap.CompressFormat fmt = Build.VERSION.SDK_INT >= 30 ? android.graphics.Bitmap.CompressFormat.WEBP_LOSSY : android.graphics.Bitmap.CompressFormat.PNG;
                    if (thumb.compress(fmt, 80, baos)) document.put("thumb", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP));
                }
                byte[] contents = document.toString().getBytes(StandardCharsets.UTF_8);
                document = null;
                if (contents.length > MAX_STATE_FILE_BYTES) throw new IOException("Save state exceeds the 128 MiB limit");
                AtomicFile target = stateFile(slot);
                FileOutputStream stream = null;
                try { stream = target.startWrite(); stream.write(contents); target.finishWrite(stream); }
                catch (Exception error) { if (stream != null) target.failWrite(stream); throw error; }
                ui.post(() -> {
                    if (!closed && resumed) {
                        Toast.makeText(this, reopenSlots ? "Slot " + (slot + 1) + " saved" : "Quick saved to Slot " + (slot + 1), Toast.LENGTH_SHORT).show();
                        if (reopenSlots) slots(true);
                    }
                });
            } catch (Exception error) {
                ui.post(() -> {
                    if (reopenSlots) error("Could not save state: " + safe(error));
                    else if (!closed) Toast.makeText(this, "Quick save failed: " + safe(error), Toast.LENGTH_SHORT).show();
                });
            } finally {
                if (thumb != null) thumb.recycle();
            }
        });
    }

    private void load(int slot) { load(slot, true); }

    private void load(int slot, boolean reopenPause) {
        if (!RetroEmulators.supportsSaveStates(currentPlatform)) {
            Toast.makeText(this, currentPlatform + " uses in-game Memory Card saves (save states disabled)", Toast.LENGTH_SHORT).show();
            return;
        }
        io.execute(() -> {
            try {
                byte[] state = readState(getFilesDir(), romHash, slot, currentPlatform, usingFba2012);
                boolean loaded;
                synchronized (nativeLock) {
                    if (closed || !isActiveNativeLocked()) return;
                    loaded = RetroNativeBridge.nativeLoadState(state);
                }
                ui.post(() -> {
                    if (closed) return;
                    if (!loaded) {
                        if (reopenPause) error("The emulator rejected this save state");
                        else Toast.makeText(this, "Save slot could not be loaded", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Toast.makeText(this, reopenPause ? "Save loaded" : "Loaded Slot " + (slot + 1), Toast.LENGTH_SHORT).show();
                    if (reopenPause) pauseMenu();
                });
            } catch (Exception error) {
                ui.post(() -> {
                    if (!closed) {
                        if (reopenPause) error("Could not load state: " + safe(error));
                        else Toast.makeText(this, "Quick load failed: " + safe(error), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void error(String message) {
        if (closed) return;
        boolean fatal = !ready || fatalError;
        String text = message == null ? "Game unavailable" : message;
        if (fatal) pendingError = text;
        pausedMenu = true;
        sync();
        Runnable onCancel = fatal ? this::finish : this::pauseMenu;
        showMenu(DetoxDialogStyle.builder(this).setTitle(currentPlatform + " player").setMessage(text)
                .setPositiveButton("Exit", (dialog, which) -> finish()).create(), true, null, onCancel);
    }

    private void stopNativeAsync() {
        NATIVE_SHUTDOWN_IO.execute(this::stopNative);
    }

    private void stopNative() {
        synchronized (nativeLock) {
            if (isActiveNativeLocked()) {
                nativeStarted = false;
                nativeGeneration = 0L;
                activeNativeGeneration = 0L;
                try {
                    if (playStation) flushMemoryCard();
                    else flushSaveRam();
                } finally {
                    memoryCard = null;
                    saveRamFile = null;
                    try { RetroNativeBridge.nativeStop(); } catch (RuntimeException | LinkageError ignored) { }
                }
            } else {
                nativeStarted = false;
                nativeGeneration = 0L;
                memoryCard = null;
                saveRamFile = null;
            }
            if (stagedDisc != null) {
                stagedDisc.close();
                stagedDisc = null;
            }
        }
    }

    private File stageCueBundle(RetroLibrary.Game selected) throws IOException {
        android.net.Uri cueUri = android.net.Uri.parse(selected.uri);
        return stageTrackBundle(selected, "retro-cue-discs", RetroLibrary.cueReferencedFiles(getContentResolver(), cueUri));
    }

    private File stageM3uBundle(RetroLibrary.Game selected) throws IOException {
        android.net.Uri m3uUri = android.net.Uri.parse(selected.uri);
        java.util.List<String> discRefs = RetroLibrary.m3uReferencedFiles(getContentResolver(), m3uUri);
        if (discRefs.isEmpty()) throw new IOException("Playlist (.m3u) contains no disc entries");
        String key = RetroLibrary.hash(selected.uri.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        File cacheParent = new File(getCacheDir(), "retro-m3u-discs");
        if (!cacheParent.isDirectory() && !cacheParent.mkdirs()) throw new IOException("Disc cache is unavailable");
        File bundleDir = new File(cacheParent, key);
        if (!bundleDir.isDirectory() && !bundleDir.mkdirs()) throw new IOException("Disc cache is unavailable");
        File[] staleDirs = cacheParent.listFiles();
        if (staleDirs != null) {
            for (File d : staleDirs) if (!d.getName().equals(key)) deleteRecursively(d);
        }
        RetroCacheManager.makeRoomForDisc(getCacheDir(), bundleDir, 512L * 1024L * 1024L);
        if (selected.folder != null && selected.folder.startsWith("content://")) {
            android.net.Uri tree = android.net.Uri.parse(selected.folder);
            java.util.Map<String, android.net.Uri> found = resolveRelativeUris(tree, m3uUri, discRefs);
            for (String r : discRefs) {
                android.net.Uri discUri = found.get(r.toLowerCase(java.util.Locale.ROOT));
                if (discUri == null) throw new IOException("Missing disc referenced by M3U: " + r);
                File stagedDiscFile = safeSubFile(bundleDir, r.replace('\\', '/'));
                copyUriToFile(discUri, stagedDiscFile, 1536L * 1024L * 1024L);
                if ("cue".equals(RetroGamePolicy.extension(r))) {
                    java.util.List<String> cueBins = RetroLibrary.cueReferencedFiles(getContentResolver(), discUri);
                    if (!cueBins.isEmpty()) {
                        java.util.Set<String> neededBins = new java.util.HashSet<>();
                        for (String b : cueBins) neededBins.add(cueTrackBasename(b).toLowerCase(java.util.Locale.ROOT));
                        java.util.Map<String, android.net.Uri> foundBins = findSiblingUris(tree, discUri, neededBins);
                        for (String b : cueBins) {
                            String binName = cueTrackBasename(b);
                            String binKey = binName.toLowerCase(java.util.Locale.ROOT);
                            android.net.Uri binUri = foundBins.get(binKey);
                            if (binUri == null && !r.equals(new File(r).getName())) {
                                binUri = findSiblingUris(tree, m3uUri, java.util.Collections.singleton(binKey)).get(binKey);
                            }
                            if (binUri == null) throw new IOException("Missing disc track referenced by CUE: " + binName);
                            copyUriToFile(binUri, safeSubFile(stagedDiscFile.getParentFile(), binName), 1536L * 1024L * 1024L);
                        }
                    }
                }
            }
        }
        File m3uOut = new File(bundleDir, new File(selected.name.replace('\\', '/')).getName());
        StringBuilder playlist = new StringBuilder();
        for (String r : discRefs) playlist.append(r).append('\n');
        try (FileOutputStream fos = new FileOutputStream(m3uOut)) {
            fos.write(playlist.toString().getBytes(StandardCharsets.UTF_8));
        }
        return m3uOut;
    }

    private File stageTrackBundle(RetroLibrary.Game selected, String folderName, java.util.List<String> refs) throws IOException {
        android.net.Uri descriptorUri = android.net.Uri.parse(selected.uri);
        String key = RetroLibrary.hash(selected.uri.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        File cacheParent = new File(getCacheDir(), folderName);
        if (!cacheParent.isDirectory() && !cacheParent.mkdirs()) throw new IOException("Disc cache is unavailable");
        File bundleDir = new File(cacheParent, key);
        if (!bundleDir.isDirectory() && !bundleDir.mkdirs()) throw new IOException("Disc cache is unavailable");
        File[] staleDirs = cacheParent.listFiles();
        if (staleDirs != null) {
            for (File d : staleDirs) {
                if (!d.getName().equals(key)) deleteRecursively(d);
            }
        }
        RetroCacheManager.makeRoomForDisc(getCacheDir(), bundleDir, 512L * 1024L * 1024L);
        File descriptorOut = new File(bundleDir, new File(selected.name.replace('\\', '/')).getName());
        copyUriToFile(descriptorUri, descriptorOut, 512L * 1024L);
        if (refs != null && !refs.isEmpty() && selected.folder != null && selected.folder.startsWith("content://")) {
            java.util.Set<String> needed = new java.util.HashSet<>();
            for (String r : refs) needed.add(cueTrackBasename(r).toLowerCase(java.util.Locale.ROOT));
            java.util.Map<String, android.net.Uri> found = findSiblingUris(android.net.Uri.parse(selected.folder), descriptorUri, needed);
            for (String r : refs) {
                String trackName = cueTrackBasename(r);
                android.net.Uri trackUri = found.get(trackName.toLowerCase(java.util.Locale.ROOT));
                if (trackUri == null) throw new IOException("Missing disc track referenced by CUE: " + trackName);
                copyUriToFile(trackUri, safeSubFile(bundleDir, trackName), 1536L * 1024L * 1024L);
            }
        }
        return descriptorOut;
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) return;
        File[] children = target.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        target.delete();
    }

    private static String cueTrackBasename(String ref) throws IOException {
        if (ref == null || ref.trim().isEmpty()) throw new IOException("Invalid disc track reference");
        String base = new File(ref.replace('\\', '/')).getName();
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            throw new IOException("Invalid disc track reference: " + ref);
        }
        return base;
    }

    private void copyUriToFile(android.net.Uri uri, File out, long limit) throws IOException {
        boolean isCue = out.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".cue");
        if (out.isFile() && out.length() > 0 && !isCue) {
            long expectedSize = queryDiscSource(uri, -1L)[0];
            if (expectedSize <= 0 || out.length() == expectedSize) return;
        }
        File temp = new File(out.getParentFile(), out.getName() + ".part");
        long total = 0L;
        long lastReport = 0L;
        byte[] buf = new byte[512 * 1024];
        try (InputStream in = getContentResolver().openInputStream(uri);
             java.io.FileOutputStream fos = new java.io.FileOutputStream(temp)) {
            if (in == null) throw new IOException("Could not open " + out.getName());
            int n;
            while ((n = in.read(buf)) > 0) {
                if (closed) throw new IOException("Game loading cancelled");
                total += n;
                if (total > limit) throw new IOException("Disc track exceeds the staging limit");
                fos.write(buf, 0, n);
                if (total - lastReport >= 8L * 1024L * 1024L) {
                    lastReport = total;
                    final long mb = total / (1024L * 1024L);
                    ui.post(() -> { if (!closed) status.setText("Preparing " + currentPlatform + " disc… " + mb + " MB"); });
                }
            }
        } catch (IOException error) {
            temp.delete();
            throw error;
        }
        if (out.exists() && !out.delete()) { temp.delete(); throw new IOException("Could not replace cached track"); }
        if (!temp.renameTo(out)) { temp.delete(); throw new IOException("Could not finalize cached track"); }
        if (out.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".cue")) {
            normalizeCueTrackFilenames(out);
        }
    }

    private static void normalizeCueTrackFilenames(File cueFile) {
        try (InputStream in = new java.io.FileInputStream(cueFile)) {
            String raw = new String(RetroLibrary.limited(in, 512 * 1024), java.nio.charset.StandardCharsets.ISO_8859_1);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?im)^(\\s*FILE\\s+)(?:\"([^\"]+)\"|(\\S+))(.*)$").matcher(raw);
            StringBuffer sb = new StringBuffer();
            boolean changed = false;
            while (m.find()) {
                String path = m.group(2) != null ? m.group(2) : m.group(3);
                String base = path == null ? "" : new File(path.replace('\\', '/')).getName();
                if (!base.isEmpty() && !base.equals(path)) changed = true;
                String rep = m.group(1) + "\"" + base + "\"" + m.group(4);
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
            }
            m.appendTail(sb);
            if (changed) {
                try (FileOutputStream out = new FileOutputStream(cueFile)) {
                    out.write(sb.toString().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                }
            }
        } catch (Exception ignored) { }
    }

    private static File safeSubFile(File baseDir, String relPath) throws IOException {
        File parent = baseDir;
        String[] parts = relPath.split("/");
        for (int i = 0; i < parts.length; i++) {
            String seg = parts[i];
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) {
                throw new IOException("Invalid disc path in playlist: " + relPath);
            }
            parent = new File(parent, seg);
        }
        String baseCanon = baseDir.getCanonicalPath() + File.separator;
        String targetCanon = parent.getCanonicalPath();
        if (!targetCanon.startsWith(baseCanon)) {
            throw new IOException("Invalid disc path in playlist: " + relPath);
        }
        File targetDir = parent.getParentFile();
        if (targetDir != null && !targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("Disc cache is unavailable");
        }
        return parent;
    }

    private java.util.Map<String, android.net.Uri> resolveRelativeUris(android.net.Uri tree, android.net.Uri baseUri, java.util.List<String> relPaths) {
        java.util.Map<String, android.net.Uri> out = new java.util.HashMap<>();
        java.util.Map<String, java.util.Set<String>> byDir = new java.util.HashMap<>();
        for (String rel : relPaths) {
            int slash = rel.lastIndexOf('/');
            String dirKey = slash > 0 ? rel.substring(0, slash).toLowerCase(java.util.Locale.ROOT) : "";
            String fileName = (slash >= 0 ? rel.substring(slash + 1) : rel).toLowerCase(java.util.Locale.ROOT);
            java.util.Set<String> set = byDir.get(dirKey);
            if (set == null) {
                set = new java.util.HashSet<>();
                byDir.put(dirKey, set);
            }
            set.add(fileName);
        }
        String baseDoc = parentDocumentId(tree, baseUri);
        for (java.util.Map.Entry<String, java.util.Set<String>> entry : byDir.entrySet()) {
            String dirKey = entry.getKey();
            String dirDoc = baseDoc;
            if (!dirKey.isEmpty()) {
                for (String seg : dirKey.split("/")) {
                    dirDoc = findChildDirectoryId(tree, dirDoc, seg);
                    if (dirDoc == null) break;
                }
            }
            if (dirDoc == null) continue;
            java.util.Map<String, android.net.Uri> foundInDir = findDirectChildren(tree, dirDoc, entry.getValue());
            for (java.util.Map.Entry<String, android.net.Uri> hit : foundInDir.entrySet()) {
                String fullKey = dirKey.isEmpty() ? hit.getKey() : (dirKey + "/" + hit.getKey());
                out.put(fullKey, hit.getValue());
            }
        }
        return out;
    }

    private static String parentDocumentId(android.net.Uri tree, android.net.Uri fileUri) {
        String cueDoc = android.provider.DocumentsContract.getDocumentId(fileUri);
        int slash = cueDoc.lastIndexOf('/');
        int colon = cueDoc.lastIndexOf(':');
        return slash > colon ? cueDoc.substring(0, slash)
                : (colon >= 0 && colon + 1 < cueDoc.length() && cueDoc.indexOf('/', colon) < 0
                        ? cueDoc.substring(0, colon + 1)
                        : android.provider.DocumentsContract.getTreeDocumentId(tree));
    }

    private String findChildDirectoryId(android.net.Uri tree, String parentDoc, String targetLower) {
        String[] proj = {
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (android.database.Cursor c = getContentResolver().query(
                android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDoc), proj, null, null, null)) {
            if (c != null) while (c.moveToNext()) {
                String doc = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (doc != null && name != null && android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)
                        && targetLower.equals(name.toLowerCase(java.util.Locale.ROOT))) {
                    return doc;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private java.util.Map<String, android.net.Uri> findSiblingUris(android.net.Uri tree, android.net.Uri cueUri, java.util.Set<String> needed) {
        return findDirectChildren(tree, parentDocumentId(tree, cueUri), needed);
    }

    private java.util.Map<String, android.net.Uri> findDirectChildren(android.net.Uri tree, String parentDoc, java.util.Set<String> needed) {
        java.util.Map<String, android.net.Uri> out = new java.util.HashMap<>();
        String[] proj = { android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME };
        try (android.database.Cursor c = getContentResolver().query(
                android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDoc), proj, null, null, null)) {
            if (c != null) while (c.moveToNext()) {
                String doc = c.getString(0), name = c.getString(1);
                if (doc != null && name != null && needed.contains(name.toLowerCase(java.util.Locale.ROOT))) {
                    out.put(name.toLowerCase(java.util.Locale.ROOT), android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, doc));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private int button(int code) {
        return RetroRemapPolicy.resolveButton(currentPlatform, code, swapFaceButtons, customRemap);
    }

    private int physicalSlotMask() {
        int mask = 0;
        for (String owner : devices.values()) {
            int s = RetroInputHub.PADS.slot(owner);
            if (s == 1 || s == 2) mask |= 1 << (s - 1);
        }
        return mask;
    }

    private void physical(int device) {
        long now = SystemClock.elapsedRealtime();
        String owner = devices.get(device);
        if (owner == null) {
            owner = "device:" + device;
            int occ = RetroInputHub.PADS.occupiedSlots(now);
            int preferred = ((occ & 1) == 0 && !RetroInputHub.isRemoteSlotOccupied(1)) ? 1
                    : (((occ & 2) == 0 && !RetroInputHub.isRemoteSlotOccupied(2)) ? 2 : 0);
            int assigned = preferred == 0 ? 0 : RetroInputHub.PADS.claimPreferred(owner, false, now, preferred);
            if (assigned == 0 || RetroInputHub.isRemoteSlotOccupied(assigned)) {
                RetroInputHub.PADS.release(owner);
                Toast.makeText(this, "Both player slots are occupied; disconnect a phone first", Toast.LENGTH_SHORT).show();
                return;
            }
            devices.put(device, owner);
            RetroInputHub.setPhysicalControllersPresent(devices.size(), physicalSlotMask());
        }
        int mask = (keys.containsKey(device) ? keys.get(device) : 0) | (axes.containsKey(device) ? axes.get(device) : 0);
        if (mask != 0 && touchChromeEnabled) {
            autoHideVirtualGamepad("Controller detected · Tap PAD to show touch controls");
        }
        boolean combo = (mask & 12) == 12;
        if (combo && !selectStartHeld && resumed && !closed && !pausedMenu) {
            selectStartHeld = true;
            ui.post(this::pauseMenu);
        } else if (!combo) {
            selectStartHeld = false;
        }
        RetroInputHub.PADS.update(owner, ++inputSequence, mask, now);
    }

    private void clearPhysical() {
        for (String owner : devices.values()) RetroInputHub.PADS.release(owner);
        devices.clear(); keys.clear(); axes.clear();
        selectStartHeld = false;
        if (virtualGamepad != null) virtualGamepad.resetInputState();
        RetroInputHub.clearVirtualInput();
        synchronized (analogLock) {
            for (int i = 0; i < physAnalog.length; i++) java.util.Arrays.fill(physAnalog[i], 0);
        }
        RetroInputHub.setPhysicalControllersPresent(0, 0);
    }

    private void startPlayTimer() {
        if (ready && resumed && !pausedMenu && !closed && playSessionStartMs == 0L) {
            playSessionStartMs = SystemClock.elapsedRealtime();
        }
    }

    private void recordPlayTime() {
        if (playSessionStartMs <= 0L || game == null) return;
        long delta = SystemClock.elapsedRealtime() - playSessionStartMs;
        playSessionStartMs = 0L;
        if (delta < 1000L) return;
        game.playTimeMs = Math.max(0L, game.playTimeMs) + delta;
        final String id = game.id;
        if (!saveIo.isShutdown()) {
            saveIo.execute(() -> { try { library.addPlayTime(id, delta); } catch (Exception ignored) { } });
        }
    }

    private void showRaToast(String title, String subtitle) {
        if (closed || raToastOverlay == null) return;
        raToastTitle.setText("🏆  " + title);
        raToastSubtitle.setText(subtitle == null ? "" : subtitle);
        raToastOverlay.setAlpha(0f);
        raToastOverlay.setVisibility(View.VISIBLE);
        raToastOverlay.animate().alpha(1f).setDuration(220L).start();
        ui.removeCallbacks(hideRaToast);
        ui.postDelayed(hideRaToast, 4200L);
    }

    private final Runnable hideRaToast = () -> {
        if (raToastOverlay != null) {
            raToastOverlay.animate().alpha(0f).setDuration(220L)
                    .withEndAction(() -> { if (raToastOverlay != null) raToastOverlay.setVisibility(View.GONE); }).start();
        }
    };

    private void showSwapDiscDialog() {
        int count;
        int current;
        synchronized (nativeLock) {
            if (!isActiveNativeLocked()) return;
            count = RetroNativeBridge.nativeGetDiskCount();
            current = RetroNativeBridge.nativeGetDiskIndex();
        }
        if (count <= 1) return;
        String[] labels = new String[count];
        for (int i = 0; i < count; i++) {
            labels[i] = "Disc " + (i + 1) + (i == current ? "  (Current)" : "");
        }
        AlertDialog d = DetoxDialogStyle.builder(this)
                .setTitle("Swap " + currentPlatform + " Disc")
                .setItems(labels, (dlg, which) -> {
                    boolean ok;
                    synchronized (nativeLock) {
                        ok = isActiveNativeLocked() && RetroNativeBridge.nativeSwapDisk(which);
                    }
                    Toast.makeText(this, ok ? ("Switched to Disc " + (which + 1)) : "Could not swap disc", Toast.LENGTH_SHORT).show();
                    if (ok) resumeGame(); else pauseMenu();
                })
                .setNegativeButton("Back", (dlg, w) -> pauseMenu())
                .create();
        showMenu(d, true, null, this::pauseMenu);
    }

    private void showRemapDialog() {
        java.util.List<RetroRemapPolicy.Action> actions = RetroRemapPolicy.actionsForPlatform(currentPlatform);
        String[] labels = new String[actions.size() + 1];
        for (int i = 0; i < actions.size(); i++) {
            RetroRemapPolicy.Action a = actions.get(i);
            int key = RetroRemapPolicy.findMappedKeyForRetro(customRemap, a.retroId);
            labels[i] = a.label + "  →  " + RetroRemapPolicy.keyLabel(key);
        }
        labels[actions.size()] = "Reset to Defaults";
        AlertDialog d = DetoxDialogStyle.builder(this)
                .setTitle("Remap " + currentPlatform + " Buttons")
                .setItems(labels, (dlg, which) -> {
                    if (which == actions.size()) {
                        RetroRemapPolicy.clearMappings(this, currentPlatform);
                        customRemap = RetroRemapPolicy.loadKeyToRetroMap(this, currentPlatform);
                        RetroInputIpc.sendPrefSync("detox_retro", "remap_" + currentPlatform, "str", "");
                        Toast.makeText(this, "Reset " + currentPlatform + " buttons to default", Toast.LENGTH_SHORT).show();
                        showRemapDialog();
                    } else {
                        captureRemapButton(actions.get(which));
                    }
                })
                .setNegativeButton("Back", (dlg, w) -> pauseMenu())
                .create();
        showMenu(d, true, null, this::pauseMenu);
    }

    private void captureRemapButton(RetroRemapPolicy.Action action) {
        AlertDialog capture = DetoxDialogStyle.builder(this)
                .setTitle("Remap: " + action.label)
                .setMessage("Press any physical controller button now…\n(Press Back or B to cancel)")
                .setNegativeButton("Cancel", (d, w) -> showRemapDialog())
                .create();
        capture.setOnKeyListener((dlg, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                if (event.getAction() == KeyEvent.ACTION_UP) { dlg.dismiss(); showRemapDialog(); }
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                    && (KeyEvent.isGamepadButton(keyCode) || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                RetroRemapPolicy.setMapping(this, currentPlatform, action.retroId, keyCode);
                customRemap = RetroRemapPolicy.loadKeyToRetroMap(this, currentPlatform);
                String rawMap = getSharedPreferences("detox_retro", 0).getString("remap_" + currentPlatform, "");
                RetroInputIpc.sendPrefSync("detox_retro", "remap_" + currentPlatform, "str", rawMap);
                dlg.dismiss();
                Toast.makeText(this, action.label + " → " + RetroRemapPolicy.keyLabel(keyCode), Toast.LENGTH_SHORT).show();
                showRemapDialog();
                return true;
            }
            return false;
        });
        showMenu(capture, false, null, this::showRemapDialog);
    }

    private void showAchievementsDialog() {
        if (raGame == null) {
            String msg;
            if (!RetroAchievementsClient.isLoggedIn(this)) {
                msg = "Sign in to RetroAchievements from Retro Settings to track and unlock achievements.";
            } else if (raError != null && !raError.isEmpty()) {
                msg = "Logged in as " + RetroAchievementsClient.username(this)
                        + ".\n\nCould not reach RetroAchievements (" + raError + "). Check your connection or sign in again.";
            } else {
                msg = "Logged in as " + RetroAchievementsClient.username(this) + ".\n\nNo matching RetroAchievements set found for this ROM hash.";
            }
            showMenu(DetoxDialogStyle.builder(this)
                    .setTitle("RetroAchievements")
                    .setMessage(msg)
                    .setNegativeButton("Back", (d, w) -> pauseMenu())
                    .create(), true, null, this::pauseMenu);
            return;
        }
        String[] rows = new String[raGame.items.size() + 1];
        rows[0] = (raSessionActive ? "● LIVE Session · " : "○ Read-only · ")
                + raGame.unlockedCount() + "/" + raGame.items.size() + " unlocked · "
                + raGame.unlockedPoints() + "/" + raGame.totalPoints() + " pts\n"
                + "Live trigger unlocking requires bundled rcheevos evaluator (coming soon).";
        for (int i = 0; i < raGame.items.size(); i++) {
            RetroAchievementsClient.Achievement a = raGame.items.get(i);
            rows[i + 1] = (a.unlocked ? "🏆 " : "🔒 ") + a.title + " (" + a.points + " pts)\n" + a.description;
        }
        showMenu(DetoxDialogStyle.builder(this)
                .setTitle(raGame.gameTitle + " · Achievements")
                .setItems(rows, null)
                .setNegativeButton("Back", (d, w) -> pauseMenu())
                .create(), true, null, this::pauseMenu);
    }

    @Override protected void onResume() {
        super.onResume();
        configureImmersiveWindow();
        resumed = true;
        CompanionInput.resume(this);
        if (inputManager != null) inputManager.registerInputDeviceListener(this, ui);
        sync();
        startPlayTimer();
        if (raSessionActive) { ui.removeCallbacks(raPingTask); ui.postDelayed(raPingTask, RA_PING_INTERVAL_MS); }
        if (pendingError != null) showLoadError();
        if (pausedMenu && menu == null && pendingError == null) pauseMenu();
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(raPingTask);
        recordPlayTime();
        RetroInputHub.active(false, currentPlatform);
        clearPhysical();
        stopRunner();
        pauseAudio();
        if (ready && !closed && !saveIo.isShutdown()) {
            final boolean doAutoState = autoSaveOnPause && !fatalError && !isDiscPlatform(currentPlatform) && RetroEmulators.supportsSaveStates(currentPlatform) && romHash != null;
            saveIo.execute(() -> {
                synchronized (nativeLock) {
                    if (isActiveNativeLocked()) {
                        if (playStation) flushMemoryCard();
                        else flushSaveRam();
                        if (doAutoState) {
                            saveAutoStateLocked();
                        }
                    }
                }
            });
        }
        if (menu != null) { CompanionInput.clearDialog(menu); menu.dismiss(); menu = null; }
        if (inputManager != null) inputManager.unregisterInputDeviceListener(this);
        CompanionInput.pause(this);
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) configureImmersiveWindow();
        if (!focused) clearPhysical();
        sync();
    }

    private void captureRewindStateLocked() {
        try {
            byte[] snap = RetroNativeBridge.nativeSaveState();
            if (snap == null || snap.length == 0 || snap.length > MAX_REWIND_STATE_BYTES) return;
            synchronized (rewindBuffer) {
                while (!rewindBuffer.isEmpty() && (rewindBuffer.size() >= MAX_REWIND_STATES
                        || rewindTotalBytes + snap.length > MAX_REWIND_TOTAL_BYTES)) {
                    byte[] dropped = rewindBuffer.pollFirst();
                    if (dropped != null) rewindTotalBytes -= dropped.length;
                }
                rewindBuffer.addLast(snap);
                rewindTotalBytes += snap.length;
            }
        } catch (RuntimeException | LinkageError ignored) { }
    }

    private String rewindSecondsLabel() {
        int count;
        synchronized (rewindBuffer) { count = rewindBuffer.size(); }
        if (count <= 0) return !rewindAllowed ? "N/A" : "Empty";
        return Math.max(1, Math.round(count / 3f)) + "s";
    }

    private void performRewind() {
        if (!rewindAllowed || !ready) {
            android.widget.Toast.makeText(this, "Rewind unavailable for this core", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        byte[] target = null;
        java.util.ArrayList<byte[]> poppedStates = new java.util.ArrayList<>(6);
        synchronized (rewindBuffer) {
            // Step back ~2 seconds (6 snapshots) per tap.
            for (int i = 0; i < 6 && !rewindBuffer.isEmpty(); i++) {
                byte[] popped = rewindBuffer.pollLast();
                if (popped != null) {
                    rewindTotalBytes -= popped.length;
                    poppedStates.add(popped);
                    target = popped;
                }
            }
        }
        if (target == null) {
            android.widget.Toast.makeText(this, "No rewind history yet — play a moment first", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ok;
        synchronized (nativeLock) {
            ok = isActiveNativeLocked() && RetroNativeBridge.nativeLoadState(target);
            if (ok) RetroNativeBridge.nativeFlushAudio();
        }
        if (ok) {
            android.widget.Toast.makeText(this, "Rewound ~2s", android.widget.Toast.LENGTH_SHORT).show();
            resumeGame();
        } else {
            synchronized (rewindBuffer) {
                for (int i = poppedStates.size() - 1; i >= 0; i--) {
                    byte[] restored = poppedStates.get(i);
                    if (rewindBuffer.size() < MAX_REWIND_STATES
                            && rewindTotalBytes + restored.length <= MAX_REWIND_TOTAL_BYTES) {
                        rewindBuffer.addLast(restored);
                        rewindTotalBytes += restored.length;
                    }
                }
            }
            android.widget.Toast.makeText(this, "Rewind state failed", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void saveCurrentFrameAsCover() {
        if (closed || gameId == null || gameId.isEmpty() || library == null || gameView == null || io.isShutdown()) {
            android.widget.Toast.makeText(this, "No active frame to save", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final android.graphics.Bitmap full = gameView.captureThumbnail();
        if (full == null) {
            android.widget.Toast.makeText(this, "Could not capture game frame", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        final String idSnapshot = gameId;
        android.widget.Toast.makeText(this, "Saving frame as cover art…", android.widget.Toast.LENGTH_SHORT).show();
        try {
            io.execute(() -> {
                android.graphics.Bitmap out = full;
                boolean ok = false;
                try {
                    int maxW = 480;
                    if (full.getWidth() > maxW && full.getHeight() > 0) {
                        int targetH = Math.max(1, Math.round(full.getHeight() * (maxW / (float) full.getWidth())));
                        out = android.graphics.Bitmap.createScaledBitmap(full, maxW, targetH, true);
                    }
                    library.setCover(idSnapshot, out);
                    try {
                        new File(getFilesDir(), "retro_cover_dirty").createNewFile();
                    } catch (Exception ignored) {}
                    ok = true;
                } catch (Exception ignored) {
                } finally {
                    if (out != full && !out.isRecycled()) out.recycle();
                    if (!full.isRecycled()) full.recycle();
                }
                final boolean saved = ok;
                ui.post(() -> {
                    if (closed || isFinishing()) return;
                    android.widget.Toast.makeText(this,
                            saved ? "Saved current frame as cover art" : "Could not save cover art",
                            android.widget.Toast.LENGTH_SHORT).show();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException shutdown) {
            if (!full.isRecycled()) full.recycle();
        }
    }

    private void maybeCaptureLiveSnap() {
        if (closed || gameId == null || gameId.isEmpty() || !ready || pausedMenu || io.isShutdown()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastSnapAtMs < SNAP_INTERVAL_MS) return;
        lastSnapAtMs = now;
        final android.graphics.Bitmap full = gameView.captureThumbnail();
        if (full == null) return;
        final int idx = snapFrameIndex++ % 6;
        final String idSnapshot = gameId;
        try {
            io.execute(() -> {
                android.graphics.Bitmap scaled = null;
                try {
                    File dir = RetroStationUI.snapDir(getApplicationContext(), idSnapshot);
                    if (!dir.isDirectory() && !dir.mkdirs()) return;
                    scaled = android.graphics.Bitmap.createScaledBitmap(full, 160, 120, true);
                    File out = new File(dir, "frame_" + idx + ".jpg");
                    File tmp = new File(dir, "frame_" + idx + ".tmp");
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp)) {
                        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, fos);
                        fos.flush();
                    }
                    if (!tmp.renameTo(out)) {
                        if (out.exists()) out.delete();
                        tmp.renameTo(out);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (scaled != null && scaled != full && !scaled.isRecycled()) scaled.recycle();
                    if (!full.isRecycled()) full.recycle();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException shutdown) {
            if (!full.isRecycled()) full.recycle();
        }
    }

    @Override protected void onDestroy() {
        closed = true;
        synchronized (rewindBuffer) { rewindBuffer.clear(); rewindTotalBytes = 0L; }
        DetoxSmartEngine.recordRetroCleanExit(this, gameId);
        recordPlayTime();
        RetroInputHub.active(false, false);
        clearPhysical();
        stopRunner();
        if (circuitLoader != null) circuitLoader.stop();
        if (launchIndicator != null) launchIndicator.setRunning(false);
        if (gameView != null) gameView.release();
        pauseAudio();
        synchronized (audioLock) {
            if (audioTrack != null) {
                if (audioThread == null || !audioThread.isAlive()) {
                    try { audioTrack.release(); } catch (RuntimeException ignored) { }
                    audioTrack = null;
                    trackSampleRate = 0;
                } else {
                    releaseAudioOnThreadExit = true;
                }
            }
        }
        if (inputManager != null) inputManager.unregisterInputDeviceListener(this);
        io.shutdownNow();
        saveIo.shutdown();
        raIo.shutdownNow();
        if (menu != null) { CompanionInput.clearDialog(menu); menu.dismiss(); menu = null; }
        if (ownedPairingServer != null) {
            PhoneCompanionServer toStop = ownedPairingServer;
            ownedPairingServer = null;
            NATIVE_SHUTDOWN_IO.execute(toStop::stop);
        }
        stopNativeAsync();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private boolean hasPerGameProfile(String hash) {
        return hash != null && getSharedPreferences("detox_retro_per_game", 0).getBoolean("pg." + hash + ".active", false);
    }

    private static int countEnabledCheats(java.util.List<RetroLibrary.Cheat> list) {
        if (list == null) return 0;
        int n = 0;
        for (RetroLibrary.Cheat c : list) if (c != null && c.enabled) n++;
        return n;
    }

    private java.util.List<RetroLibrary.Cheat> copyCheats(java.util.List<RetroLibrary.Cheat> source) {
        java.util.List<RetroLibrary.Cheat> out = new java.util.ArrayList<>();
        if (source != null) {
            for (RetroLibrary.Cheat c : source) {
                if (c != null) out.add(new RetroLibrary.Cheat(c.code, c.description, c.enabled));
            }
        }
        return out;
    }

    private void applyActiveCheatsAsync(java.util.List<RetroLibrary.Cheat> list) {
        if (closed || game == null) return;
        final String targetPlatform = currentPlatform;
        final String targetId = game.id;
        final java.util.List<RetroLibrary.Cheat> snapshot = copyCheats(list);
        game.cheats = snapshot;
        io.execute(() -> {
            try { library.setCheats(targetId, snapshot); } catch (Exception ignored) { }
            if (!RetroEmulators.supportsCheats(targetPlatform)) return;
            java.util.List<String> codes = new java.util.ArrayList<>();
            for (RetroLibrary.Cheat c : snapshot) {
                if (c != null && c.enabled && RetroCheatPolicy.isValid(targetPlatform, c.code)) {
                    codes.add(RetroCheatPolicy.normalize(targetPlatform, c.code));
                }
            }
            String[] arr = codes.toArray(new String[0]);
            boolean[] en = new boolean[arr.length];
            java.util.Arrays.fill(en, true);
            synchronized (nativeLock) {
                if (isActiveNativeLocked()) {
                    try { RetroNativeBridge.nativeSetCheats(arr, en); }
                    catch (RuntimeException | LinkageError ignored) { }
                }
            }
        });
    }

    private void showPauseCheatsMenu() {
        if (game == null) return;
        if (!RetroEmulators.supportsCheats(currentPlatform)) {
            showMenu(DetoxDialogStyle.builder(this)
                    .setTitle(currentPlatform + " cheats unavailable")
                    .setMessage(RetroCheatPolicy.hint(currentPlatform))
                    .setPositiveButton("Back", (d, w) -> showPauseControlsMenu()).create(),
                    true, null, this::showPauseControlsMenu);
            return;
        }
        boolean highContrast = getSharedPreferences("config", 0).getBoolean("highContrastFocus", false);
        int accent = RetroStationUI.retroAccentColor(this);
        java.util.List<RetroLibrary.Cheat> saved = copyCheats(game.cheats);
        int enabledCount = countEnabledCheats(saved);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(18), dp(20), dp(16));
        sheet.addView(createPauseSheetHeader(currentPlatform + " · CHEATS",
                enabledCount + " / " + saved.size() + " Active", "LIVE", accent),
                new LinearLayout.LayoutParams(-1, -2));

        TextView note = new TextView(this);
        note.setText("Applied live to the running core (some games apply changes after restart).");
        note.setTextColor(0xFF9EA2B2);
        note.setTextSize(11.5f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(6);
        noteLp.bottomMargin = dp(10);
        sheet.addView(note, noteLp);

        View firstFocus = null;
        if (!saved.isEmpty()) {
            boolean anyOff = enabledCount < saved.size();
            addPauseGridRow(sheet,
                    pauseActionTile(anyOff ? "Enable All" : "Disable All", false, accent, highContrast, () -> {
                        for (RetroLibrary.Cheat c : saved) c.enabled = anyOff;
                        applyActiveCheatsAsync(saved);
                        Toast.makeText(this, anyOff ? "All cheats enabled" : "All cheats disabled", Toast.LENGTH_SHORT).show();
                        showPauseCheatsMenu();
                    }),
                    pauseActionTile("+ Add Cheat", false, accent, highContrast, () -> showPauseAddCheatDialog(saved)),
                    0);
            for (int i = 0; i < saved.size(); i++) {
                final int idx = i;
                final RetroLibrary.Cheat c = saved.get(idx);
                String label = (c.description == null || c.description.trim().isEmpty()) ? c.code : c.description.trim();
                View row = pauseToggleTile(label, () -> c.enabled ? "On" : "Off", () -> c.enabled, accent, highContrast, () -> {
                    c.enabled = !c.enabled;
                    applyActiveCheatsAsync(saved);
                });
                if (firstFocus == null) firstFocus = row;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(7);
                sheet.addView(row, lp);
            }
        } else {
            TextView empty = new TextView(this);
            empty.setText("No cheats saved for this game yet. Add a code below or import a .cht file from the library.");
            empty.setTextColor(0xFFD2D8E4);
            empty.setTextSize(12.5f);
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-1, -2);
            eLp.bottomMargin = dp(10);
            sheet.addView(empty, eLp);
            View addBtn = pauseActionTile("+ Add Cheat Code", true, accent, highContrast, () -> showPauseAddCheatDialog(saved));
            firstFocus = addBtn;
            sheet.addView(addBtn, new LinearLayout.LayoutParams(-1, dp(42)));
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
        footerLp.topMargin = dp(12);
        View backTile = pauseActionTile("‹  Back to Controls", false, accent, highContrast, this::showPauseControlsMenu);
        footer.addView(backTile, new LinearLayout.LayoutParams(-2, -2));
        sheet.addView(footer, footerLp);

        AlertDialog dialog = DetoxDialogStyle.builder(this).setView(wrapScrollSheet(sheet)).create();
        showMenu(dialog, true, null, this::showPauseControlsMenu);
        applyPauseDialogWindow(dialog, 480);
        if (firstFocus != null) firstFocus.post(firstFocus::requestFocus);
    }

    private void showPauseAddCheatDialog(java.util.List<RetroLibrary.Cheat> saved) {
        if (saved.size() >= RetroCheatPolicy.MAX_CHEATS_PER_GAME) {
            Toast.makeText(this, "Limit of " + RetroCheatPolicy.MAX_CHEATS_PER_GAME + " cheats reached", Toast.LENGTH_SHORT).show();
            return;
        }
        android.widget.EditText descInput = new android.widget.EditText(this);
        descInput.setSingleLine(true);
        descInput.setHint("Label (optional, e.g. Infinite Lives)");
        descInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100)});
        android.widget.EditText codeInput = new android.widget.EditText(this);
        codeInput.setSingleLine(!"PlayStation".equals(currentPlatform));
        codeInput.setHint("Cheat code");
        codeInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | ("NES".equals(currentPlatform) ? 0 : android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        codeInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(RetroCheatPolicy.MAX_CODE_LENGTH)});
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(6), dp(18), dp(4));
        box.addView(descInput, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
        cLp.topMargin = dp(8);
        box.addView(codeInput, cLp);
        AlertDialog editor = DetoxDialogStyle.builder(this)
                .setTitle("Add " + currentPlatform + " cheat")
                .setMessage(RetroCheatPolicy.hint(currentPlatform))
                .setView(box)
                .setPositiveButton("Save & Apply", (d, w) -> {
                    String code = RetroCheatPolicy.normalize(currentPlatform, codeInput.getText().toString());
                    if (!RetroCheatPolicy.isValid(currentPlatform, code)) {
                        Toast.makeText(this, "Unsupported cheat format", Toast.LENGTH_SHORT).show();
                        showPauseAddCheatDialog(saved);
                        return;
                    }
                    for (RetroLibrary.Cheat existing : saved) {
                        if (existing.code.equals(code)) {
                            Toast.makeText(this, "Cheat already saved", Toast.LENGTH_SHORT).show();
                            showPauseCheatsMenu();
                            return;
                        }
                    }
                    saved.add(new RetroLibrary.Cheat(code, descInput.getText().toString().trim(), true));
                    applyActiveCheatsAsync(saved);
                    Toast.makeText(this, "Cheat saved & applied", Toast.LENGTH_SHORT).show();
                    showPauseCheatsMenu();
                })
                .setNegativeButton("Cancel", (d, w) -> showPauseCheatsMenu())
                .create();
        showMenu(editor, true, null, this::showPauseCheatsMenu);
        codeInput.post(codeInput::requestFocus);
    }

    private void savePerGameProfile(String hash) {
        if (hash == null || hash.isEmpty()) return;
        android.content.SharedPreferences.Editor ed = getSharedPreferences("detox_retro_per_game", 0).edit()
                .putBoolean("pg." + hash + ".active", true)
                .putBoolean("pg." + hash + ".fill", fillScreen)
                .putInt("pg." + hash + ".filter", displayFilter);
        if (virtualGamepad != null) {
            int mode = virtualGamepad.getLeftControlMode();
            ed.putInt("pg." + hash + ".skin", virtualGamepad.getSkinMode())
              .putInt("pg." + hash + ".leftMode", mode)
              .putBoolean("pg." + hash + ".stick", mode == RetroVirtualGamepadView.LEFT_MODE_ANALOG);
        }
        ed.apply();
    }

    private void clearPerGameProfile(String hash) {
        if (hash == null || hash.isEmpty()) return;
        String p = "pg." + hash + ".";
        getSharedPreferences("detox_retro_per_game", 0).edit()
                .remove(p + "active").remove(p + "fill").remove(p + "filter")
                .remove(p + "skin").remove(p + "leftMode").remove(p + "stick").apply();
    }

    private void applyPerGameProfileIfSaved(String hash) {
        if (!hasPerGameProfile(hash)) return;
        android.content.SharedPreferences pg = getSharedPreferences("detox_retro_per_game", 0);
        String p = "pg." + hash + ".";
        fillScreen = pg.getBoolean(p + "fill", fillScreen);
        displayFilter = pg.getInt(p + "filter", displayFilter);
        final int skin = pg.getInt(p + "skin", -1);
        final int leftMode = pg.contains(p + "leftMode")
                ? pg.getInt(p + "leftMode", RetroVirtualGamepadView.LEFT_MODE_DPAD)
                : (pg.getBoolean(p + "stick", false) ? RetroVirtualGamepadView.LEFT_MODE_ANALOG : RetroVirtualGamepadView.LEFT_MODE_DPAD);
        ui.post(() -> {
            if (gameView != null) {
                gameView.setFillScreen(fillScreen);
                gameView.setDisplayFilter(displayFilter);
            }
            if (virtualGamepad != null) {
                if (skin >= 0) virtualGamepad.setSkinMode(skin);
                virtualGamepad.setLeftControlMode(leftMode);
            }
        });
    }

    private void startExportSave() {
        if (romHash == null || romHash.isEmpty()) { Toast.makeText(this, "No active save yet", Toast.LENGTH_SHORT).show(); return; }
        String ext = playStation ? ".mcr" : ".srm";
        String base = (game != null ? game.title() : currentPlatform).replaceAll("[^A-Za-z0-9._-]+", "_");
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, base + ext);
            startActivityForResult(intent, REQ_EXPORT_SAVE);
        } catch (RuntimeException err) {
            Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    private void startImportSave() {
        if (romHash == null || romHash.isEmpty()) { Toast.makeText(this, "No active game", Toast.LENGTH_SHORT).show(); return; }
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
            startActivityForResult(intent, REQ_IMPORT_SAVE);
        } catch (RuntimeException err) {
            Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null || romHash == null) return;
        final android.net.Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_SAVE) {
            saveIo.execute(() -> {
                try {
                    byte[] bytes;
                    synchronized (nativeLock) {
                        if (!isActiveNativeLocked()) throw new IOException("Game not running");
                        bytes = playStation ? RetroNativeBridge.nativeReadMemoryCard() : RetroNativeBridge.nativeReadSaveRam();
                    }
                    if (bytes == null || bytes.length == 0) throw new IOException("No battery save data found");
                    try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new IOException("Could not open destination");
                        out.write(bytes);
                    }
                    ui.post(() -> Toast.makeText(this, "Save exported (" + (bytes.length / 1024) + " KB)", Toast.LENGTH_SHORT).show());
                } catch (Exception err) {
                    ui.post(() -> Toast.makeText(this, "Export failed: " + err.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
        } else if (requestCode == REQ_IMPORT_SAVE) {
            saveIo.execute(() -> {
                try {
                    byte[] bytes;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IOException("Could not open save file");
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n, total = 0;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > 8 * 1024 * 1024) throw new IOException("Save file too large");
                            bos.write(buf, 0, n);
                        }
                        bytes = bos.toByteArray();
                    }
                    boolean ok;
                    synchronized (nativeLock) {
                        if (!isActiveNativeLocked()) throw new IOException("Game not running");
                        ok = playStation ? RetroNativeBridge.nativeWriteMemoryCard(bytes) : RetroNativeBridge.nativeWriteSaveRam(bytes);
                    }
                    ui.post(() -> Toast.makeText(this, ok ? "Save imported!" : "Core rejected save file", Toast.LENGTH_SHORT).show());
                } catch (Exception err) {
                    ui.post(() -> Toast.makeText(this, "Import failed: " + err.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (menu != null && menu.isShowing()) return super.dispatchKeyEvent(event);
        if (editingGamepad) {
            if (code == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                resumeGame();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (ready) pauseMenu(); else finish();
            }
            return true;
        }
        int bit = button(code);
        if (bit >= 0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() > 0) return true;
            if (ready && !pausedMenu) {
                int mask = keys.containsKey(event.getDeviceId()) ? keys.get(event.getDeviceId()) : 0;
                mask = event.getAction() == KeyEvent.ACTION_UP ? mask & ~(1 << bit) : mask | (1 << bit);
                keys.put(event.getDeviceId(), mask);
                physical(event.getDeviceId());
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private final Object analogLock = new Object();
    private final int[][] physAnalog = new int[2][4];

    private static int scaleAxis(float v) {
        if (Math.abs(v) < 0.12f) return 0;
        return Math.round(Math.max(-1f, Math.min(1f, v)) * 32767f);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) != 0 &&
                event.getAction() == MotionEvent.ACTION_MOVE && ready && !pausedMenu) {
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X), hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            float lx = event.getAxisValue(MotionEvent.AXIS_X), ly = event.getAxisValue(MotionEvent.AXIS_Y);
            float x = Math.abs(hatX) > .5f ? hatX : lx;
            float y = Math.abs(hatY) > .5f ? hatY : ly;
            int mask = (x < -.5f ? 64 : x > .5f ? 128 : 0) | (y < -.5f ? 16 : y > .5f ? 32 : 0);
            if (playStation) {
                float lt = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE));
                float rt = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS));
                if (lt > .5f) mask |= (1 << 12);
                if (rt > .5f) mask |= (1 << 13);
            }
            int devId = event.getDeviceId();
            axes.put(devId, mask);
            physical(devId);
            String owner = devices.get(devId);
            int slot = owner != null ? RetroInputHub.PADS.slot(owner) : 0;
            if (slot == 1 || slot == 2) {
                int port = slot - 1;
                synchronized (analogLock) {
                    float rx = event.getAxisValue(MotionEvent.AXIS_Z);
                    float ry = event.getAxisValue(MotionEvent.AXIS_RZ);
                    if (Math.abs(rx) < 0.01f && Math.abs(ry) < 0.01f) {
                        rx = event.getAxisValue(MotionEvent.AXIS_RX);
                        ry = event.getAxisValue(MotionEvent.AXIS_RY);
                    }
                    physAnalog[port][0] = scaleAxis(lx);
                    physAnalog[port][1] = scaleAxis(ly);
                    physAnalog[port][2] = scaleAxis(rx);
                    physAnalog[port][3] = scaleAxis(ry);
                    if (touchChromeEnabled && (Math.abs(physAnalog[port][0]) > 6500
                            || Math.abs(physAnalog[port][1]) > 6500
                            || Math.abs(physAnalog[port][2]) > 6500
                            || Math.abs(physAnalog[port][3]) > 6500)) {
                        autoHideVirtualGamepad("Controller detected · Tap PAD to show touch controls");
                    }
                }
            }
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override public void onInputDeviceAdded(int id) { }
    @Override public void onInputDeviceChanged(int id) { onInputDeviceRemoved(id); }
    @Override public void onInputDeviceRemoved(int id) {
        String owner = devices.remove(id);
        int slot = owner != null ? RetroInputHub.PADS.slot(owner) : 0;
        if (owner != null) RetroInputHub.PADS.release(owner);
        keys.remove(id); axes.remove(id);
        if (slot == 1 || slot == 2) {
            synchronized (analogLock) {
                java.util.Arrays.fill(physAnalog[slot - 1], 0);
            }
        }
        RetroInputHub.setPhysicalControllersPresent(devices.size(), physicalSlotMask());
    }
}
