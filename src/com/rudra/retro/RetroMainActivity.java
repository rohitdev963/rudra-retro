package com.rudra.retro;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Standalone entry Activity for Rudra Retro (Android TV + phone/tablet).
 * Full-viewport handheld console OS Home synced to the active Retro Theme:
 * soft artwork-reactive backdrop + machined Analogue Pocket micro-dot grain,
 * full-bleed Showcase Hero, generous Jump Back In shelf, bold Open Library
 * & utility keys, and vivid real libretro hardware console lineup.
 */
public final class RetroMainActivity extends Activity {
    private static final int BG_DEEP = 0xFF0C0E13;
    private static final int INK_PRIMARY = 0xFFF5F6FA;
    private static final int INK_SECONDARY = 0xFFD0D5E2;
    private static final int INK_MUTED = 0xFF9399AA;
    private static final Typeface TITLE_FONT = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private static final String[] CONSOLE_STRIP = {
            "NES", "SNES", "N64", "GB", "GBA", "Genesis", "Dreamcast", "PS1", "PS2", "PSP", "CPS2", "Arcade"
    };

    private RetroStationUI retro;
    private boolean libraryAutoOpened;
    private volatile int homeLoadGen;

    private HomeAtmosphereDrawable atmosphere;
    private ImageView backdropArt;
    private View themeDot;
    private TextView themeLabel;
    private TextView verSub;

    private FrameLayout heroCard;
    private ImageView heroSoftWash;
    private ImageView heroBackdrop;
    private ImageView heroPortraitInset;
    private LinearLayout heroConsoleChip;
    private ImageView heroConsoleIcon;
    private TextView heroConsoleText;
    private TextView heroTitle;
    private TextView heroMeta;
    private TextView heroAction;
    private VoltageButtonDrawable heroVoltage;

    private LinearLayout browseCard;
    private FrameLayout browseIconWrap;
    private TextView browseCount;
    private final List<LinearLayout> utilTiles = new ArrayList<>();

    private RetroLibrary.Game currentHeroGame;
    private int currentArtTone = 0xFF3E4A6B;
    private int currentThemeAccent = 0xFF4FD6E7;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(BG_DEEP));
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                w.setAttributes(lp);
                w.setDecorFitsSystemWindows(false);
            } else if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
        }

        SharedPreferences cfg = getSharedPreferences("config", 0);
        if (!cfg.getBoolean("rudraRetroSeeded", false)) {
            cfg.edit()
                    .putBoolean("rudraRetroSeeded", true)
                    .putString("font", "jakarta")
                    .putInt("fontScalePercent", 100)
                    .putInt("fontColor", Color.WHITE)
                    .apply();
        }
        SharedPreferences rp = getSharedPreferences("detox_retro", 0);
        if (!rp.contains("enabled")) {
            rp.edit().putBoolean("enabled", true).apply();
        }

        retro = new RetroStationUI(this, this::updateStatus);
        setContentView(buildHomeView());
        applyImmersiveFullscreen();
        updateStatus();
    }

    private View buildHomeView() {
        final float d = getResources().getDisplayMetrics().density;
        final boolean isPortrait = getResources().getDisplayMetrics().heightPixels > getResources().getDisplayMetrics().widthPixels;
        final boolean isTv = getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        final int padH = Math.round((isPortrait ? 20 : 32) * d);
        final int padTop = Math.round((isPortrait ? 20 : 16) * d);
        final int padBottom = Math.round((isPortrait ? 20 : 16) * d);

        utilTiles.clear();
        currentThemeAccent = retro != null ? retro.activeThemeAccent() : RetroStationUI.retroAccentColor(this);

        FrameLayout root = new FrameLayout(this);

        // Layer 1: Theme-synced rich radial studio backdrop + machined Analogue Pocket dot-matrix texture
        atmosphere = new HomeAtmosphereDrawable(currentThemeAccent, currentArtTone, d);
        root.setBackground(atmosphere);

        // Layer 2: Soft downscaled artwork wash (fades smoothly into full viewport — zero horizontal seam)
        backdropArt = new ImageView(this);
        backdropArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropArt.setAlpha(0f);
        backdropArt.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(backdropArt, new FrameLayout.LayoutParams(-1, -1));

        View backdropVeil = new View(this);
        backdropVeil.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x5C090B10, 0xA80B0D13, 0xDC0C0E13, 0xEE0C0E13}));
        backdropVeil.setAlpha(0.86f);
        backdropVeil.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(backdropVeil, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(padH, padTop, padH, padBottom);

        // 1. Bold Console Header (52dp Analogue Pocket mark + 26sp title + live Theme Switcher pill)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        int appIconId = getResources().getIdentifier("detox_app_icon", "drawable", getPackageName());
        if (appIconId != 0) {
            ImageView appMark = new ImageView(this);
            appMark.setImageBitmap(decodeRaw(appIconId));
            appMark.setScaleType(ImageView.ScaleType.CENTER_CROP);
            appMark.setContentDescription("Rudra Retro icon");
            roundOutline(appMark, 14f * d);
            LinearLayout.LayoutParams amLp = new LinearLayout.LayoutParams(Math.round(52 * d), Math.round(52 * d));
            amLp.rightMargin = Math.round(14 * d);
            header.addView(appMark, amLp);
        }

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView brandTitle = new TextView(this);
        brandTitle.setText(isTv ? "Rudra Retro TV" : "Rudra Retro");
        brandTitle.setTextColor(INK_PRIMARY);
        brandTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        brandTitle.setTypeface(TITLE_FONT);
        brandTitle.setLetterSpacing(-0.025f);
        brandTitle.setIncludeFontPadding(false);
        titleCol.addView(brandTitle);

        verSub = new TextView(this);
        verSub.setText("v" + appVersionName());
        verSub.setTextColor(INK_MUTED);
        verSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        verSub.setFontFeatureSettings("tnum");
        verSub.setIncludeFontPadding(false);
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(-2, -2);
        vsLp.topMargin = Math.round(3 * d);
        titleCol.addView(verSub, vsLp);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        // Live theme swatch pill — cycles all 8 Retro themes directly on Home!
        LinearLayout themeChip = new LinearLayout(this);
        themeChip.setOrientation(LinearLayout.HORIZONTAL);
        themeChip.setGravity(Gravity.CENTER_VERTICAL);
        themeChip.setPadding(Math.round(13 * d), 0, Math.round(14 * d), 0);
        themeChip.setBackground(themedCardBg(0xD8151822, 0x36FFFFFF, 999f * d, d));
        themeChip.setFocusable(true);
        themeChip.setClickable(true);
        themeChip.setContentDescription("Switch Retro theme");
        themeChip.setOnClickListener(v -> {
            if (retro != null) {
                retro.cycleThemeFromHome();
                applyThemeTint(d);
            }
        });

        themeDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(currentThemeAccent);
        themeDot.setBackground(dotBg);
        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(Math.round(11 * d), Math.round(11 * d));
        tdLp.rightMargin = Math.round(8 * d);
        themeChip.addView(themeDot, tdLp);

        themeLabel = new TextView(this);
        themeLabel.setText(retro != null ? retro.homeThemeLabel() : "Cyan");
        themeLabel.setTextColor(INK_PRIMARY);
        themeLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        themeLabel.setTypeface(TITLE_FONT);
        themeLabel.setIncludeFontPadding(false);
        themeChip.addView(themeLabel);
        themeChip.setMinimumHeight(Math.round(48 * d));
        header.addView(themeChip, new LinearLayout.LayoutParams(-2, Math.round(48 * d)));

        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.bottomMargin = Math.round((isPortrait ? 24 : 16) * d);
        page.addView(header, hLp);

        // 2. Full-Width Cinematic Showcase Hero Card (390dp tall on portrait — zero Jump Back In clutter!)
        final int heroH = Math.round((isPortrait ? 390 : 250) * d);
        heroCard = new FrameLayout(this);
        heroCard.setBackground(heroFrameBg(currentThemeAccent, currentArtTone, d));
        roundOutline(heroCard, 24f * d);
        heroCard.setElevation(Math.round(14 * d));
        heroCard.setFocusable(true);
        heroCard.setClickable(true);
        heroCard.setOnClickListener(v -> {
            if (retro == null) return;
            if (currentHeroGame != null) retro.launchFromHome(currentHeroGame);
            else retro.open();
        });

        heroSoftWash = new ImageView(this);
        heroSoftWash.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroSoftWash.setAlpha(0.62f);
        heroSoftWash.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heroCard.addView(heroSoftWash, new FrameLayout.LayoutParams(-1, -1));

        heroBackdrop = new ImageView(this);
        heroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroBackdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heroCard.addView(heroBackdrop, new FrameLayout.LayoutParams(-1, -1));

        View heroScrim = new View(this);
        heroScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x08080A0F, 0x38090B11, 0xEA0B0D14}));
        heroScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        heroCard.addView(heroScrim, new FrameLayout.LayoutParams(-1, -1));

        // Optional sharp uncropped cover frame shown only for vertical (portrait) box arts (e.g. PS2/PSP)
        heroPortraitInset = new ImageView(this);
        heroPortraitInset.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroPortraitInset.setVisibility(View.GONE);
        heroPortraitInset.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        roundOutline(heroPortraitInset, 14f * d);
        heroPortraitInset.setElevation(Math.round(10 * d));
        FrameLayout.LayoutParams piLp = new FrameLayout.LayoutParams(Math.round(134 * d), Math.round(182 * d), Gravity.END | Gravity.CENTER_VERTICAL);
        piLp.rightMargin = Math.round(20 * d);
        heroCard.addView(heroPortraitInset, piLp);

        // Bottom-left hero copy + inline hardware chip + tactile Resume visual pill (single focus stop on heroCard!)
        LinearLayout heroBottom = new LinearLayout(this);
        heroBottom.setOrientation(LinearLayout.VERTICAL);
        heroBottom.setClipChildren(false);
        heroBottom.setClipToPadding(false);
        heroBottom.setPadding(Math.round(22 * d), Math.round(16 * d), Math.round(22 * d), Math.round(26 * d));

        heroTitle = new TextView(this);
        heroTitle.setText("Your retro shelf");
        heroTitle.setTextColor(Color.WHITE);
        heroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 32 : 28);
        heroTitle.setTypeface(TITLE_FONT);
        heroTitle.setLetterSpacing(-0.028f);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroTitle.setIncludeFontPadding(false);
        heroBottom.addView(heroTitle, new LinearLayout.LayoutParams(-1, -2));

        // Inline meta row: compact hardware console badge + "Last played · 1m" (keeps cover artwork 100% unobstructed!)
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);

        heroConsoleChip = new LinearLayout(this);
        heroConsoleChip.setOrientation(LinearLayout.HORIZONTAL);
        heroConsoleChip.setGravity(Gravity.CENTER_VERTICAL);
        heroConsoleChip.setPadding(Math.round(8 * d), Math.round(4 * d), Math.round(10 * d), Math.round(4 * d));
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(0xD412151E);
        chipBg.setCornerRadius(999f * d);
        chipBg.setStroke(Math.max(1, Math.round(0.9f * d)), 0x36FFFFFF);
        heroConsoleChip.setBackground(chipBg);
        heroConsoleChip.setVisibility(View.GONE);

        heroConsoleIcon = new ImageView(this);
        heroConsoleIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        heroConsoleIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams hciLp = new LinearLayout.LayoutParams(Math.round(19 * d), Math.round(19 * d));
        hciLp.rightMargin = Math.round(6 * d);
        heroConsoleChip.addView(heroConsoleIcon, hciLp);

        heroConsoleText = new TextView(this);
        heroConsoleText.setTextColor(INK_PRIMARY);
        heroConsoleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        heroConsoleText.setTypeface(TITLE_FONT);
        heroConsoleText.setIncludeFontPadding(false);
        heroConsoleChip.addView(heroConsoleText);
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(-2, -2);
        ccLp.rightMargin = Math.round(10 * d);
        metaRow.addView(heroConsoleChip, ccLp);

        heroMeta = new TextView(this);
        heroMeta.setText("Add ROMs to start playing");
        heroMeta.setTextColor(INK_SECONDARY);
        heroMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        heroMeta.setFontFeatureSettings("tnum");
        heroMeta.setSingleLine(true);
        heroMeta.setEllipsize(TextUtils.TruncateAt.END);
        metaRow.addView(heroMeta, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout.LayoutParams hmLp = new LinearLayout.LayoutParams(-1, -2);
        hmLp.topMargin = Math.round(8 * d);
        hmLp.bottomMargin = Math.round(16 * d);
        heroBottom.addView(metaRow, hmLp);

        heroAction = new TextView(this);
        heroAction.setText("Open Library");
        heroAction.setTextColor(Color.WHITE);
        heroAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        heroAction.setTypeface(TITLE_FONT);
        heroAction.setGravity(Gravity.CENTER);
        heroAction.setSingleLine(true);
        heroAction.setMinWidth(Math.round(170 * d));
        heroAction.setPadding(Math.round(28 * d), 0, Math.round(30 * d), 0);
        HomeIcon playIco = new HomeIcon(HomeIcon.ICON_PLAY, Color.WHITE, d);
        playIco.setBounds(0, 0, Math.round(18 * d), Math.round(18 * d));
        heroAction.setCompoundDrawables(playIco, null, null, null);
        heroAction.setCompoundDrawablePadding(Math.round(9 * d));
        if (heroVoltage != null) heroVoltage.stop();
        heroVoltage = new VoltageButtonDrawable(d);
        SharedPreferences mPrefs = getSharedPreferences("config", 0);
        boolean homeMotion = !DetoxSmartEngine.isLowRamDevice(this)
                && TvMotionPolicy.motionAllowed(
                        mPrefs.getBoolean("gamingMotion", true),
                        mPrefs.contains("launcherMotionPreset"),
                        mPrefs.getInt("launcherMotionPreset", 0),
                        mPrefs.getInt("launcherAnimationMode", 0),
                        Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled());
        heroVoltage.setMotionAllowed(homeMotion);
        heroAction.setBackground(heroVoltage);
        heroVoltage.start();
        heroAction.setFocusable(false);
        heroAction.setClickable(false);
        heroAction.setDuplicateParentStateEnabled(true);
        heroBottom.addView(heroAction, new LinearLayout.LayoutParams(-2, Math.round(54 * d)));

        heroCard.addView(heroBottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, heroH);
        heroLp.bottomMargin = Math.round(22 * d);
        page.addView(heroCard, heroLp);

        // 3. Primary Full-Width Open Library Card (94dp tall, 58dp icon well, 21sp bold label)
        browseCard = new LinearLayout(this);
        browseCard.setOrientation(LinearLayout.HORIZONTAL);
        browseCard.setGravity(Gravity.CENTER_VERTICAL);
        browseCard.setMinimumHeight(Math.round(94 * d));
        browseCard.setPadding(Math.round(18 * d), Math.round(16 * d), Math.round(20 * d), Math.round(16 * d));
        browseCard.setBackground(themedCardBg(0xD9171A24, blendStroke(currentThemeAccent, 0x4D), 20f * d, d));
        browseCard.setFocusable(true);
        browseCard.setClickable(true);
        browseCard.setOnClickListener(v -> { if (retro != null) retro.open(); });

        browseIconWrap = new FrameLayout(this);
        browseIconWrap.setBackground(themedIconWell(currentThemeAccent, d));
        ImageView browseIco = new ImageView(this);
        browseIco.setImageDrawable(new HomeIcon(HomeIcon.ICON_GRID, INK_PRIMARY, d));
        browseIco.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        browseIconWrap.addView(browseIco, new FrameLayout.LayoutParams(Math.round(31 * d), Math.round(31 * d), Gravity.CENTER));
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(Math.round(58 * d), Math.round(58 * d));
        biLp.rightMargin = Math.round(16 * d);
        browseCard.addView(browseIconWrap, biLp);

        LinearLayout browseCopy = new LinearLayout(this);
        browseCopy.setOrientation(LinearLayout.VERTICAL);
        TextView browseTitle = new TextView(this);
        browseTitle.setText("Open Library");
        browseTitle.setTextColor(INK_PRIMARY);
        browseTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        browseTitle.setTypeface(TITLE_FONT);
        browseTitle.setLetterSpacing(-0.015f);
        browseTitle.setIncludeFontPadding(false);
        browseCopy.addView(browseTitle);

        browseCount = new TextView(this);
        browseCount.setText("Explore consoles & ROM folders");
        browseCount.setTextColor(INK_SECONDARY);
        browseCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        browseCount.setFontFeatureSettings("tnum");
        browseCount.setIncludeFontPadding(false);
        LinearLayout.LayoutParams bcLp = new LinearLayout.LayoutParams(-2, -2);
        bcLp.topMargin = Math.round(4 * d);
        browseCopy.addView(browseCount, bcLp);
        browseCard.addView(browseCopy, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(INK_SECONDARY);
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        chev.setIncludeFontPadding(false);
        browseCard.addView(chev);

        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(-1, -2);
        brLp.bottomMargin = Math.round(14 * d);
        page.addView(browseCard, brLp);

        // 4. Big Chunky 3-Tile Utility Row (128dp tall, 42dp bold icons, 15.5sp centered labels!)
        LinearLayout utilRow = new LinearLayout(this);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);
        int uGap = Math.round(11 * d);
        utilRow.addView(makeUtilTile("QR Gamepad", HomeIcon.ICON_PAD, d, () -> { if (retro != null) retro.pairPhones(); }),
                weightLp(0, uGap));
        utilRow.addView(makeUtilTile("Settings", HomeIcon.ICON_GEAR, d, () -> { if (retro != null) retro.settings(); }),
                weightLp(0, uGap));
        utilRow.addView(makeUtilTile("Diagnostics", HomeIcon.ICON_DIAG, d, () -> RetroStationWatchdog.showDiagnosticsDialog(this)),
                weightLp(0, 0));
        page.addView(utilRow, new LinearLayout.LayoutParams(-1, -2));

        // Flexible spacer balances the bottom dock cleanly over the lit themed backdrop
        page.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));

        // 5. Vivid Real Hardware Console Lineup Dock (32dp crisp PNGs!) + BYO caption
        View footRule = new View(this);
        footRule.setBackgroundColor(0x20FFFFFF);
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
        frLp.topMargin = Math.round(20 * d);
        frLp.bottomMargin = Math.round(16 * d);
        page.addView(footRule, frLp);

        HorizontalScrollView stripScroll = new HorizontalScrollView(this);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setHorizontalFadingEdgeEnabled(true);
        stripScroll.setFadingEdgeLength(Math.round(36 * d));
        stripScroll.setFillViewport(true);
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER);
        for (int i = 0; i < CONSOLE_STRIP.length; i++) {
            Bitmap hw = ConsoleGlyphDrawable.hardwareBitmap(this, CONSOLE_STRIP[i]);
            if (hw == null) continue;
            ImageView sv = new ImageView(this);
            sv.setImageBitmap(hw);
            sv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            sv.setAlpha(0.95f);
            sv.setContentDescription(CONSOLE_STRIP[i] + " supported");
            LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(32 * d));
            if (i > 0) svLp.leftMargin = Math.round(12 * d);
            strip.addView(sv, svLp);
        }
        stripScroll.addView(strip);
        page.addView(stripScroll, new LinearLayout.LayoutParams(-1, -2));

        TextView byo = new TextView(this);
        byo.setText("BYO ROMs · Zero games bundled");
        byo.setTextColor(0xC2A3AAB9);
        byo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        byo.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams byoLp = new LinearLayout.LayoutParams(-1, -2);
        byoLp.topMargin = Math.round(12 * d);
        page.addView(byo, byoLp);

        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 28 && insets != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                int l = cutout != null ? cutout.getSafeInsetLeft() : 0;
                int t = cutout != null ? cutout.getSafeInsetTop() : 0;
                int r = cutout != null ? cutout.getSafeInsetRight() : 0;
                int b = cutout != null ? cutout.getSafeInsetBottom() : 0;
                page.setPadding(padH + l, padTop + t, padH + r, padBottom + b);
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 20) root.requestApplyInsets();
        if (isTv) heroCard.requestFocus();
        return root;
    }

    private LinearLayout.LayoutParams weightLp(int startGap, int endGap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = startGap;
        lp.rightMargin = endGap;
        return lp;
    }

    private View makeUtilTile(String label, int iconKind, float d, Runnable onClick) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(Math.round(112 * d));
        tile.setPadding(Math.round(8 * d), Math.round(14 * d), Math.round(8 * d), Math.round(14 * d));
        tile.setBackground(themedCardBg(0xD8151822, 0x24FFFFFF, 18f * d, d));
        tile.setFocusable(true);
        tile.setClickable(true);
        tile.setOnClickListener(v -> onClick.run());

        ImageView ic = new ImageView(this);
        ic.setImageDrawable(new HomeIcon(iconKind, INK_PRIMARY, d));
        ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(42 * d), Math.round(42 * d));
        ilp.bottomMargin = Math.round(12 * d);
        tile.addView(ic, ilp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(INK_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tv.setTypeface(TITLE_FONT);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setIncludeFontPadding(false);
        tile.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        utilTiles.add(tile);
        return tile;
    }

    private void applyThemeTint(float d) {
        currentThemeAccent = retro != null ? retro.activeThemeAccent() : RetroStationUI.retroAccentColor(this);
        if (atmosphere != null) atmosphere.setColors(currentThemeAccent, currentArtTone);
        if (themeDot != null && themeDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) themeDot.getBackground()).setColor(currentThemeAccent);
        }
        if (themeLabel != null && retro != null) themeLabel.setText(retro.homeThemeLabel());
        if (heroCard != null) heroCard.setBackground(heroFrameBg(currentThemeAccent, currentArtTone, d));
        if (browseCard != null) browseCard.setBackground(themedCardBg(0xD9171A24, blendStroke(currentThemeAccent, 0x4D), 20f * d, d));
        if (browseIconWrap != null) browseIconWrap.setBackground(themedIconWell(currentThemeAccent, d));
        for (LinearLayout t : utilTiles) {
            t.setBackground(themedCardBg(0xD8151822, blendStroke(currentThemeAccent, 0x26), 18f * d, d));
        }
    }

    private int blendStroke(int accent, int alpha) {
        int r = (((accent >> 16) & 0xFF) + 220) / 2;
        int g = (((accent >> 8) & 0xFF) + 224) / 2;
        int b = ((accent & 0xFF) + 235) / 2;
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    private GradientDrawable themedIconWell(int accent, float d) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{(accent & 0x00FFFFFF) | 0x48000000, 0xFF21242E});
        gd.setCornerRadius(14f * d);
        gd.setStroke(Math.max(1, Math.round(0.9f * d)), (accent & 0x00FFFFFF) | 0x62000000);
        return gd;
    }

    private StateListDrawable themedCardBg(int fill, int stroke, float r, float d) {
        GradientDrawable idle = new GradientDrawable();
        idle.setColor(fill);
        idle.setCornerRadius(r);
        idle.setStroke(Math.max(1, Math.round(0.9f * d)), stroke);
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(0xE8242836);
        pressed.setCornerRadius(r);
        pressed.setStroke(Math.max(1, Math.round(1.2f * d)), 0x56FFFFFF);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sld.addState(new int[]{android.R.attr.state_focused}, pressed);
        sld.addState(new int[0], idle);
        return sld;
    }

    private GradientDrawable heroFrameBg(int accent, int tone, float d) {
        int aRgb = accent & 0x00FFFFFF;
        int tRgb = tone & 0x00FFFFFF;
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{tRgb | 0x55000000, 0xFF151822, aRgb | 0x22000000});
        bg.setCornerRadius(24f * d);
        bg.setStroke(Math.max(1, Math.round(1.1f * d)), blendStroke(accent, 0x52));
        return bg;
    }

    private void roundOutline(View v, float r) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
    }

    private void updateStatus() {
        if (retro == null || heroTitle == null) return;
        final float d = getResources().getDisplayMetrics().density;
        int count = RetroStationUI.cachedGameCount();
        int consoles = retro.cachedConsoleCount();
        if (verSub != null) {
            verSub.setText(consoles > 0
                    ? "v" + appVersionName() + " · " + consoles + (consoles == 1 ? " system" : " systems")
                    : "v" + appVersionName());
        }
        if (browseCount != null) {
            browseCount.setText(count > 0
                    ? count + (count == 1 ? " game" : " games") + " across " + consoles + (consoles == 1 ? " console" : " consoles")
                    : "Browse your ROM collection");
        }

        final RetroLibrary.Game lastGame = retro.lastPlayedGame();
        currentHeroGame = lastGame;
        final int gen = ++homeLoadGen;

        if (lastGame != null) {
            String cleanHeroTitle = RetroStationUI.cleanDisplayTitle(lastGame.title());
            heroTitle.setText(cleanHeroTitle);
            String pt = lastGame.playTimeMs >= 5_000L ? " · " + RetroLibrary.formatPlayTime(lastGame.playTimeMs) : "";
            heroMeta.setText("Last played" + pt);
            heroAction.setText("Resume");
            heroCard.setContentDescription("Resume " + cleanHeroTitle + " on " + shortConsoleLabel(lastGame.platform));
            Bitmap hw = ConsoleGlyphDrawable.hardwareBitmap(this, lastGame.platform);
            if (hw != null) {
                heroConsoleIcon.setImageBitmap(hw);
                heroConsoleText.setText(shortConsoleLabel(lastGame.platform));
                heroConsoleChip.setVisibility(View.VISIBLE);
            } else {
                heroConsoleChip.setVisibility(View.GONE);
            }
            int fallbackTone = ConsoleGlyphDrawable.brandAccentFor(lastGame.platform);
            currentArtTone = fallbackTone;
            applyThemeTint(d);
            heroPortraitInset.setVisibility(View.GONE);
            if (heroSoftWash != null) heroSoftWash.setImageDrawable(null);
            if (hw != null) {
                heroBackdrop.setScaleType(ImageView.ScaleType.FIT_CENTER);
                heroBackdrop.setPadding(Math.round(90 * d), Math.round(30 * d), Math.round(90 * d), Math.round(120 * d));
                heroBackdrop.setImageBitmap(hw);
            }
            new Thread(() -> {
                Bitmap bmp = null;
                try { bmp = RetroLibrary.loadCover(getApplicationContext(), lastGame); } catch (RuntimeException ignored) {}
                final Bitmap loaded = bmp;
                final Bitmap soft = loaded != null ? softDownscale(loaded) : null;
                final int tone = loaded != null ? sampleTone(loaded, fallbackTone) : fallbackTone;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || gen != homeLoadGen) return;
                    if (loaded != null) {
                        currentArtTone = tone;
                        applyThemeTint(d);
                        float ratio = loaded.getWidth() / (float) Math.max(1, loaded.getHeight());
                        boolean isTall = ratio < 0.87f;
                        boolean isWide = ratio > 1.18f;
                        if (isTall) {
                            if (heroSoftWash != null) heroSoftWash.setImageBitmap(soft != null ? soft : loaded);
                            heroBackdrop.setPadding(0, 0, 0, 0);
                            heroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            heroBackdrop.setImageBitmap(soft != null ? soft : loaded);
                            heroPortraitInset.setImageBitmap(loaded);
                            heroPortraitInset.setVisibility(View.VISIBLE);
                        } else if (isWide) {
                            heroPortraitInset.setVisibility(View.GONE);
                            if (heroSoftWash != null) heroSoftWash.setImageBitmap(soft != null ? soft : loaded);
                            heroBackdrop.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            heroBackdrop.setPadding(Math.round(16 * d), Math.round(16 * d), Math.round(16 * d), Math.round(148 * d));
                            heroBackdrop.setImageBitmap(loaded);
                        } else {
                            heroPortraitInset.setVisibility(View.GONE);
                            if (heroSoftWash != null) heroSoftWash.setImageDrawable(null);
                            heroBackdrop.setPadding(0, 0, 0, 0);
                            heroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            heroBackdrop.setImageBitmap(loaded);
                        }
                        if (soft != null && backdropArt != null) {
                            backdropArt.setImageBitmap(soft);
                            backdropArt.animate().alpha(0.28f).setDuration(320L).start();
                        }
                    }
                });
            }, "HomeHeroArt").start();
        } else {
            String fallbackTitle = retro.lastPlayedTitle();
            heroTitle.setText(fallbackTitle != null && !fallbackTitle.isEmpty()
                    ? RetroStationUI.cleanDisplayTitle(fallbackTitle)
                    : "Your retro shelf");
            heroMeta.setText(count > 0 ? count + " games ready" : "Add a ROM folder to begin");
            heroAction.setText("Open Library");
            heroCard.setContentDescription("Open Retro Library");
            heroConsoleChip.setVisibility(View.GONE);
            heroPortraitInset.setVisibility(View.GONE);
            if (heroSoftWash != null) heroSoftWash.setImageDrawable(null);
            applyThemeTint(d);
            Bitmap defHw = ConsoleGlyphDrawable.hardwareBitmap(this, "N64");
            if (defHw != null) {
                heroBackdrop.setScaleType(ImageView.ScaleType.FIT_CENTER);
                heroBackdrop.setPadding(Math.round(90 * d), Math.round(30 * d), Math.round(90 * d), Math.round(120 * d));
                heroBackdrop.setImageBitmap(defHw);
            }
        }
    }

    private String appVersionName() {
        try {
            String vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (vn != null && !vn.isEmpty()) return vn;
        } catch (Exception ignored) {}
        return "1.4.1";
    }

    private static String shortConsoleLabel(String platform) {
        if (platform == null) return "";
        if ("PlayStation".equals(platform)) return "PS1";
        if ("Dreamcast".equals(platform)) return "Dreamcast";
        return platform;
    }

    private static Bitmap softDownscale(Bitmap src) {
        try {
            int tw = 36, th = Math.max(20, Math.round(36f * src.getHeight() / Math.max(1, src.getWidth())));
            return Bitmap.createScaledBitmap(src, tw, th, true);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int sampleTone(Bitmap bmp, int fallback) {
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w <= 0 || h <= 0) return fallback;
            long rs = 0, gs = 0, bs = 0; int n = 0;
            for (int y = h / 5; y < (h * 4) / 5; y += Math.max(1, h / 10)) {
                for (int x = w / 5; x < (w * 4) / 5; x += Math.max(1, w / 10)) {
                    int c = bmp.getPixel(x, y);
                    int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                    int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                    if (mx < 36 || (mx > 240 && mn > 225)) continue;
                    rs += r; gs += g; bs += b; n++;
                }
            }
            if (n == 0) return fallback;
            return 0xFF000000 | ((int)(rs / n) << 16) | ((int)(gs / n) << 8) | (int)(bs / n);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /**
     * Theme-synced machined studio atmosphere:
     * deep tinted slate base + corner radial lighting from active Retro Theme & hero artwork
     * + delicate Analogue Pocket anodized micro-dot lattice (zero wavy AI blobs).
     */
    private static final class HomeAtmosphereDrawable extends Drawable {
        private final float d;
        private int accent;
        private int artTone;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        HomeAtmosphereDrawable(int accent, int artTone, float density) {
            this.accent = accent;
            this.artTone = artTone;
            this.d = Math.max(0.5f, density);
        }

        void setColors(int accent, int artTone) {
            if (this.accent == accent && this.artTone == artTone) return;
            this.accent = accent;
            this.artTone = artTone;
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;

            int aRgb = accent & 0x00FFFFFF;
            int tRgb = artTone & 0x00FFFFFF;
            int topBase = blendDark(accent, 0xFF131620, 0.14f);
            int midBase = blendDark(accent, 0xFF0D0F16, 0.08f);
            int botBase = blendDark(accent, 0xFF090B10, 0.05f);

            paint.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{topBase, midBase, botBase},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(b, paint);

            // Soft theme studio light from top-right
            paint.setShader(new RadialGradient(w * 0.88f, h * 0.08f, Math.max(w, h) * 0.58f,
                    new int[]{aRgb | 0x42000000, aRgb | 0x18000000, 0x00000000},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(b, paint);

            // Warm artwork bloom from mid-left
            paint.setShader(new RadialGradient(w * 0.12f, h * 0.30f, Math.max(w, h) * 0.52f,
                    new int[]{tRgb | 0x36000000, tRgb | 0x12000000, 0x00000000},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(b, paint);

            // Quiet bottom lift so the console strip sits on lit anodized aluminum, not dead pitch black
            paint.setShader(new RadialGradient(w * 0.5f, h * 0.96f, w * 0.72f,
                    new int[]{aRgb | 0x26000000, 0x00000000},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(b, paint);
            paint.setShader(null);

            // Tactile machined micro-dot lattice (Analogue Pocket screen/chassis grain)
            float step = 22f * d;
            float r = Math.max(0.8f, 0.95f * d);
            for (float y = step * 0.5f; y < h; y += step) {
                float fade = Math.max(0.18f, 1f - (y / h) * 0.78f);
                int alpha = Math.round(22 * fade);
                dotPaint.setColor((alpha << 24) | 0xE6ECFF);
                for (float x = step * 0.5f; x < w; x += step) {
                    c.drawCircle(x, y, r, dotPaint);
                }
            }
        }

        private static int blendDark(int accent, int base, float t) {
            int br = (base >> 16) & 0xFF, bg = (base >> 8) & 0xFF, bb = base & 0xFF;
            int ar = (accent >> 16) & 0xFF, ag = (accent >> 8) & 0xFF, ab = accent & 0xFF;
            int r = Math.round(br + (ar - br) * t);
            int g = Math.round(bg + (ag - bg) * t);
            int bl = Math.round(bb + (ab - bb) * t);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private static final class HomeIcon extends Drawable {
        static final int ICON_GRID = 1, ICON_PAD = 2, ICON_GEAR = 3, ICON_DIAG = 4, ICON_PLAY = 5;
        private final int kind, color;
        private final float d;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Path path = new Path();
        HomeIcon(int kind, int color, float density) {
            this.kind = kind; this.color = color; this.d = Math.max(0.5f, density);
            p.setColor(color); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override public int getIntrinsicWidth() { return Math.round(24 * d); }
        @Override public int getIntrinsicHeight() { return Math.round(24 * d); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds(); if (b.isEmpty()) return;
            float u = Math.min(b.width(), b.height()) / 24f;
            float ox = b.exactCenterX() - 12f * u, oy = b.exactCenterY() - 12f * u;
            p.setColor(color);
            switch (kind) {
                case ICON_PLAY:
                    path.reset();
                    path.moveTo(ox + 6.5f * u, oy + 4.4f * u);
                    path.lineTo(ox + 19.5f * u, oy + 12f * u);
                    path.lineTo(ox + 6.5f * u, oy + 19.6f * u);
                    path.close();
                    p.setStyle(Paint.Style.FILL);
                    c.drawPath(path, p);
                    break;
                case ICON_GRID:
                    p.setStyle(Paint.Style.FILL);
                    for (float y : new float[]{3.5f, 13.5f}) for (float x : new float[]{3.5f, 13.5f}) {
                        rf.set(ox + x * u, oy + y * u, ox + (x + 7f) * u, oy + (y + 7f) * u);
                        c.drawRoundRect(rf, 2.0f * u, 2.0f * u, p);
                    }
                    break;
                case ICON_PAD:
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    rf.set(ox + 2.5f * u, oy + 6.5f * u, ox + 21.5f * u, oy + 17.8f * u);
                    c.drawRoundRect(rf, 5.2f * u, 5.2f * u, p);
                    c.drawLine(ox + 6.2f * u, oy + 12.2f * u, ox + 10.6f * u, oy + 12.2f * u, p);
                    c.drawLine(ox + 8.4f * u, oy + 10f * u, ox + 8.4f * u, oy + 14.4f * u, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(ox + 16.4f * u, oy + 10.8f * u, 1.35f * u, p);
                    c.drawCircle(ox + 14.2f * u, oy + 13.6f * u, 1.35f * u, p);
                    break;
                case ICON_GEAR:
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    c.drawLine(ox + 3.5f * u, oy + 7f * u, ox + 20.5f * u, oy + 7f * u, p);
                    c.drawLine(ox + 3.5f * u, oy + 12f * u, ox + 20.5f * u, oy + 12f * u, p);
                    c.drawLine(ox + 3.5f * u, oy + 17f * u, ox + 20.5f * u, oy + 17f * u, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(ox + 15.2f * u, oy + 7f * u, 2.5f * u, p);
                    c.drawCircle(ox + 8.8f * u, oy + 12f * u, 2.5f * u, p);
                    c.drawCircle(ox + 13.8f * u, oy + 17f * u, 2.5f * u, p);
                    break;
                default:
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    path.reset();
                    path.moveTo(ox + 2.5f * u, oy + 13f * u);
                    path.lineTo(ox + 7.2f * u, oy + 13f * u);
                    path.lineTo(ox + 9.8f * u, oy + 5.8f * u);
                    path.lineTo(ox + 14.2f * u, oy + 18.4f * u);
                    path.lineTo(ox + 16.8f * u, oy + 13f * u);
                    path.lineTo(ox + 21.5f * u, oy + 13f * u);
                    c.drawPath(path, p);
                    break;
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private Bitmap decodeRaw(int resId) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(getResources(), resId, o);
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveFullscreen() {
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = w.getInsetsController();
            if (ctrl != null) {
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                return;
            }
        }
        View decor = w.getDecorView();
        if (decor == null) return;
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveFullscreen();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyImmersiveFullscreen();
        setContentView(buildHomeView());
        updateStatus();
        if (retro != null) retro.onConfigurationChanged(newConfig);
    }

    @Override protected void onResume() {
        super.onResume();
        applyImmersiveFullscreen();
        if (heroVoltage != null) heroVoltage.start();
        if (retro != null) retro.resume();
        updateStatus();
        if (!libraryAutoOpened) {
            libraryAutoOpened = true;
            getWindow().getDecorView().post(() -> {
                if (!isFinishing() && !isDestroyed() && retro != null) retro.open();
            });
        }
    }

    @Override protected void onPause() {
        if (heroVoltage != null) heroVoltage.stop();
        if (retro != null) retro.pause();
        super.onPause();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (retro != null) retro.result(requestCode, resultCode, data);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (retro != null && level >= TRIM_MEMORY_RUNNING_LOW) retro.trimMemory();
    }

    @Override protected void onDestroy() {
        homeLoadGen++;
        if (heroVoltage != null) { heroVoltage.stop(); heroVoltage = null; }
        if (retro != null) {
            retro.close();
            retro = null;
        }
        super.onDestroy();
    }
}
