package com.rudra.retro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Unified frosted-glass settings hub for Retro Station: presets, all bundled cores, and library tools. */
final class RetroSettingsPanel {
    interface Host {
        boolean enabled();
        void toggleEnabled();
        int themeIndex();
        boolean autoTheme();
        void toggleAutoTheme();
        String[] themeNames();
        int[] themeAccents();
        void onThemeChanged(int index);
        void onBackdropMoodChanged(boolean daylight);
        void onBackdropEnabledChanged(boolean enabled);
        void openLibrary();
        void openFolders();
        void refreshLibrary();
        void fetchAllArtwork();
        void downloadAllCheats();
        void removeUnavailable();
        void clearMetadata();
        void openRetroAchievements();
        void openTroubleshooting();
        void pickBiosFile(String platform);
    }

    private static final int TAB_GENERAL = 0;
    private static final int TAB_VIDEO_AUDIO = 1;
    private static final int TAB_EMULATORS = 2;
    private static final int TAB_LIBRARY = 3;
    private static final int TAB_HELP = 4;

    private static final String[] TAB_TITLES = {
            "General & Theme",
            "Video & Audio",
            "Emulators",
            "Library & Downloads",
            "Controls & Help"
    };

    private static final int[] AUDIO_VOLUMES = {25, 50, 75, 85, 100};

    private final Activity activity;
    private final SharedPreferences retroPrefs;
    private final SharedPreferences configPrefs;
    private final Host host;
    private AlertDialog dialog;
    private AlertDialog childDialog;
    private int activeTab = TAB_GENERAL;
    private int lastBuiltTab = -1;
    private String selectedCore;
    private String lastBuiltCore;
    private boolean biosPickFromOverview;
    private String cachedPs1BiosName;
    private boolean ps1BiosChecked;
    private int cachedSharedBiosCount;
    private List<java.io.File> cachedPs1BiosFiles = new ArrayList<>();
    private List<java.io.File> cachedSharedBiosFiles = new ArrayList<>();
    private int biosScanGeneration;
    private int rebuildCount;
    private int pendingPopTheme = -1;
    private Runnable pendingTabRebuild;
    private LinearLayout rightList;
    private ScrollView rightScroll;
    private View ambientGlow;
    private GradientDrawable cachedGlowDrawable;
    private int lastGlowAccent;
    private GradientDrawable cachedSelectedTabDrawable;
    private GradientDrawable cachedStationPillDrawable;
    private TextView stationPill;
    private TextView openLibBtn;
    private TextView closeBtn;
    private final List<TextView> tabButtons = new ArrayList<>();

    RetroSettingsPanel(Activity activity, SharedPreferences retroPrefs, Host host) {
        this.activity = activity;
        this.retroPrefs = retroPrefs;
        this.configPrefs = activity.getSharedPreferences("config", 0);
        this.host = host;
    }

    boolean showing() {
        return dialog != null && dialog.isShowing();
    }

    boolean consumeBiosPickFromOverview() {
        boolean fromOverview = biosPickFromOverview;
        biosPickFromOverview = false;
        return fromOverview;
    }

    private void dismissChildDialog() {
        if (childDialog != null) {
            AlertDialog current = childDialog;
            childDialog = null;
            CompanionInput.clearDialog(current);
            if (current.isShowing()) current.dismiss();
        }
    }

    void dismiss() {
        if (pendingTabRebuild != null && rightList != null) {
            rightList.removeCallbacks(pendingTabRebuild);
        }
        pendingTabRebuild = null;
        dismissChildDialog();
        if (dialog != null && dialog.isShowing()) {
            AlertDialog current = dialog;
            dialog = null;
            CompanionInput.clearDialog(current);
            current.dismiss();
        }
        rightList = null;
        rightScroll = null;
        ambientGlow = null;
        cachedGlowDrawable = null;
        lastGlowAccent = 0;
        cachedSelectedTabDrawable = null;
        cachedStationPillDrawable = null;
        stationPill = null;
        openLibBtn = null;
        closeBtn = null;
        tabButtons.clear();
    }

    void open(int initialTab, String initialCore) {
        this.activeTab = Math.max(0, Math.min(TAB_TITLES.length - 1, initialTab));
        this.selectedCore = initialCore;
        show();
    }

    void show() {
        dismiss();
        if (activity.isFinishing() || activity.isDestroyed()) return;

        final boolean touchMobile = !activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        final int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        final int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        final boolean portraitMobile = touchMobile && screenH > screenW;

        int accent = currentAccent();
        FrameLayout shell = new FrameLayout(activity);
        if (touchMobile) shell.setBackgroundColor(0xFF0D0D0F);
        shell.setClipChildren(true);
        shell.setClipToPadding(false);

        ambientGlow = new View(activity);
        ambientGlow.setBackground(glowDrawable(accent));
        shell.addView(ambientGlow, new FrameLayout.LayoutParams(dp(360), dp(260), Gravity.TOP | Gravity.LEFT));

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        final int basePadH = dp(portraitMobile ? 14 : 20);
        final int basePadV = dp(portraitMobile ? 12 : 16);
        container.setPadding(basePadH, basePadV, basePadH, basePadV);
        shell.addView(container, new FrameLayout.LayoutParams(-1, -1));
        if (touchMobile) {
            shell.setOnApplyWindowInsetsListener((v, insets) -> {
                if (android.os.Build.VERSION.SDK_INT >= 28 && insets != null) {
                    android.view.DisplayCutout c = insets.getDisplayCutout();
                    int l = c != null ? c.getSafeInsetLeft() : 0;
                    int t = c != null ? c.getSafeInsetTop() : 0;
                    int r = c != null ? c.getSafeInsetRight() : 0;
                    int b = c != null ? c.getSafeInsetBottom() : 0;
                    container.setPadding(basePadH + l, basePadV + t, basePadH + r, basePadV + b);
                }
                return insets;
            });
        }

        // Top header
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label("Retro Game Station", 18, Color.WHITE, true);
        titleRow.addView(heading, new LinearLayout.LayoutParams(-2, -2));

        stationPill = label(host.enabled() ? "ON" : "OFF", 10, accent, true);
        stationPill.setPadding(dp(8), dp(3), dp(8), dp(3));
        styleBadge(stationPill, accent, host.enabled());
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, -2);
        spLp.leftMargin = dp(10);
        titleRow.addView(stationPill, spLp);
        titles.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = label("Emulators, video/audio presets, themes & library tools", 12, 0xFFB8D4E6, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = dp(3);
        titles.addView(subtitle, subLp);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        openLibBtn = headerPill("Open Library", "Open Retro Station library", () -> {
            dismiss();
            host.openLibrary();
        });
        openLibBtn.setVisibility(host.enabled() ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams olLp = new LinearLayout.LayoutParams(-2, dp(34));
        olLp.rightMargin = dp(8);
        header.addView(openLibBtn, olLp);

        closeBtn = headerPill("✕", "Close settings", this::dismiss);
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(36), dp(34)));
        container.addView(header, new LinearLayout.LayoutParams(-1, -2));

        View topRule = new View(activity);
        topRule.setBackgroundColor(0x24FFFFFF);
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(-1, dp(1));
        ruleLp.topMargin = dp(12);
        ruleLp.bottomMargin = dp(12);
        container.addView(topRule, ruleLp);

        // Two-pane body (TV / landscape) or top tab strip + full-width list (portrait phone)
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(portraitMobile ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        container.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout navRail = new LinearLayout(activity);
        navRail.setOrientation(portraitMobile ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        navRail.setPadding(dp(portraitMobile ? 6 : 8), dp(portraitMobile ? 6 : 8), dp(portraitMobile ? 6 : 8), dp(portraitMobile ? 6 : 8));
        GradientDrawable railBg = new GradientDrawable();
        railBg.setCornerRadius(dp(14));
        railBg.setColor(0x260A1420);
        railBg.setStroke(Math.max(1, dp(1)), 0x1EFFFFFF);
        navRail.setBackground(railBg);
        if (portraitMobile) {
            android.widget.HorizontalScrollView railScroll = new android.widget.HorizontalScrollView(activity);
            railScroll.setHorizontalScrollBarEnabled(false);
            railScroll.addView(navRail, new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
            LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(-1, -2);
            rsLp.bottomMargin = dp(10);
            body.addView(railScroll, rsLp);
        } else {
            LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(dp(206), -1);
            railLp.rightMargin = dp(14);
            body.addView(navRail, railLp);
        }

        tabButtons.clear();
        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int tabIdx = i;
            TextView tab = new TextView(activity);
            tab.setId(View.generateViewId());
            tab.setText(TAB_TITLES[i]);
            tab.setIncludeFontPadding(false);
            MenuTypography.set(tab, false, (portraitMobile ? 12 : 13) * activity.getResources().getDisplayMetrics().scaledDensity);
            tab.setPadding(dp(portraitMobile ? 12 : 12), dp(portraitMobile ? 8 : 11), dp(portraitMobile ? 12 : 12), dp(portraitMobile ? 8 : 11));
            tab.setSingleLine(true);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            tab.setFocusable(true);
            tab.setClickable(true);
            tab.setOnClickListener(v -> {
                cancelPendingTabRebuild();
                activeTab = tabIdx;
                selectedCore = null;
                refreshTabs();
                rebuildRightPane(false);
            });
            tab.setOnFocusChangeListener((v, focused) -> {
                if (focused && activeTab != tabIdx) {
                    activeTab = tabIdx;
                    selectedCore = null;
                    refreshTabs();
                    scheduleTabRebuild();
                } else {
                    refreshTabs();
                }
            });
            tab.setOnKeyListener((v, key, event) -> {
                if (key == KeyEvent.KEYCODE_BUTTON_A && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    v.performClick();
                    return true;
                }
                if (key == KeyEvent.KEYCODE_DPAD_RIGHT && event.getAction() == KeyEvent.ACTION_DOWN) {
                    focusFirstRightRow();
                    return true;
                }
                return false;
            });
            DetoxPointerFocus.install(tab);
            LinearLayout.LayoutParams tlp = portraitMobile
                    ? new LinearLayout.LayoutParams(-2, -2)
                    : new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) {
                if (portraitMobile) tlp.leftMargin = dp(6);
                else tlp.topMargin = dp(4);
            }
            navRail.addView(tab, tlp);
            tabButtons.add(tab);
        }
        for (int i = 0; i < tabButtons.size(); i++) {
            TextView tab = tabButtons.get(i);
            tab.setNextFocusUpId(i > 0 ? tabButtons.get(i - 1).getId() : (host.enabled() ? openLibBtn.getId() : closeBtn.getId()));
            tab.setNextFocusDownId(i + 1 < tabButtons.size() ? tabButtons.get(i + 1).getId() : tab.getId());
        }
        lastBuiltTab = -1;
        lastBuiltCore = null;
        refreshPs1BiosAsync();

        rightScroll = new ScrollView(activity);
        rightScroll.setVerticalScrollBarEnabled(false);
        rightList = new LinearLayout(activity);
        rightList.setOrientation(LinearLayout.VERTICAL);
        rightList.setPadding(dp(2), dp(2), dp(4), dp(8));
        rightScroll.addView(rightList, new FrameLayout.LayoutParams(-1, -2));
        body.addView(rightScroll, portraitMobile
                ? new LinearLayout.LayoutParams(-1, 0, 1)
                : new LinearLayout.LayoutParams(0, -1, 1));

        AlertDialog created = new AlertDialog.Builder(
                activity,
                touchMobile ? android.R.style.Theme_Material_NoActionBar_Fullscreen : android.R.style.Theme_Material_Dialog_Alert)
                .setView(shell).create();
        if (!touchMobile) DetoxDialogStyle.prepareEntrance(created);
        created.setOnShowListener(ignored -> {
            styleAndPosition(created);
            if (!touchMobile) DetoxDialogStyle.animateEntrance(created);
        });
        SettingsNavigationPolicy.BackGate gate = new SettingsNavigationPolicy.BackGate();
        created.setOnKeyListener((d, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_BUTTON_B) return false;
            if (!gate.accept(KeyEvent.KEYCODE_BACK, event.getAction(), event.getRepeatCount())) return true;
            if (activeTab == TAB_EMULATORS && selectedCore != null) {
                selectedCore = null;
                gate.reset();
                rebuildRightPane(true);
            } else {
                dismiss();
            }
            return true;
        });
        created.setOnDismissListener(d -> {
            CompanionInput.clearDialog(created);
            if (dialog == created) {
                dialog = null;
                dismissChildDialog();
                cancelPendingTabRebuild();
                rightList = null;
                rightScroll = null;
                ambientGlow = null;
                stationPill = null;
                openLibBtn = null;
                closeBtn = null;
                cachedGlowDrawable = null;
                lastGlowAccent = 0;
                cachedSelectedTabDrawable = null;
                cachedStationPillDrawable = null;
                tabButtons.clear();
            }
        });

        dialog = created;
        Window pre = created.getWindow();
        if (pre != null) {
            if (touchMobile) {
                pre.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT);
            } else {
                pre.setGravity(Gravity.CENTER);
                pre.setLayout(modalWidth(), modalHeight());
            }
        }
        refreshTabs();
        rebuildRightPane(false);
        created.show();
        CompanionInput.dialog(created);
        tabButtons.get(activeTab).requestFocus();
    }

    private void refreshTabs() {
        int accent = currentAccent();
        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);
        for (int i = 0; i < tabButtons.size(); i++) {
            TextView tab = tabButtons.get(i);
            boolean selected = i == activeTab;
            boolean focused = tab.hasFocus();
            if (focused) {
                tab.setBackground(DetoxDialogStyle.menuRow(true, highContrast, dp(10)));
                tab.setTextColor(Color.WHITE);
                tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else if (selected) {
                if (cachedSelectedTabDrawable == null) {
                    cachedSelectedTabDrawable = new GradientDrawable();
                    cachedSelectedTabDrawable.setCornerRadius(dp(10));
                }
                cachedSelectedTabDrawable.setColor((accent & 0x00FFFFFF) | 0x29000000);
                cachedSelectedTabDrawable.setStroke(Math.max(1, dp(1)), (accent & 0x00FFFFFF) | 0x80000000);
                if (tab.getBackground() != cachedSelectedTabDrawable) tab.setBackground(cachedSelectedTabDrawable);
                tab.setTextColor(accent);
                tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else {
                tab.setBackground(DetoxDialogStyle.menuRow(false, false, dp(10)));
                tab.setTextColor(0xD0DCE9F5);
                tab.setTypeface(Typeface.DEFAULT);
            }
        }
        if (ambientGlow != null && (cachedGlowDrawable == null || lastGlowAccent != accent)) {
            lastGlowAccent = accent;
            if (cachedGlowDrawable == null) {
                cachedGlowDrawable = glowDrawable(accent);
                ambientGlow.setBackground(cachedGlowDrawable);
            } else {
                cachedGlowDrawable.setColors(new int[]{(accent & 0x00FFFFFF) | 0x36000000, 0x00000000});
            }
        }
        if (stationPill != null) {
            stationPill.setText(host.enabled() ? "ON" : "OFF");
            if (cachedStationPillDrawable == null) {
                cachedStationPillDrawable = new GradientDrawable();
                cachedStationPillDrawable.setCornerRadius(dp(9));
            }
            boolean on = host.enabled();
            cachedStationPillDrawable.setColor(on ? ((accent & 0x00FFFFFF) | 0x29000000) : 0x22FFFFFF);
            cachedStationPillDrawable.setStroke(Math.max(1, dp(1)), on ? ((accent & 0x00FFFFFF) | 0x80000000) : 0x33FFFFFF);
            if (stationPill.getBackground() != cachedStationPillDrawable) stationPill.setBackground(cachedStationPillDrawable);
        }
        if (openLibBtn != null) openLibBtn.setVisibility(host.enabled() ? View.VISIBLE : View.GONE);
        if (!tabButtons.isEmpty()) {
            int upTarget = (host.enabled() && openLibBtn != null)
                    ? openLibBtn.getId()
                    : (closeBtn != null ? closeBtn.getId() : tabButtons.get(0).getId());
            tabButtons.get(0).setNextFocusUpId(upTarget);
            int activeTabId = tabButtons.get(Math.max(0, Math.min(tabButtons.size() - 1, activeTab))).getId();
            if (openLibBtn != null) openLibBtn.setNextFocusDownId(activeTabId);
            if (closeBtn != null) closeBtn.setNextFocusDownId(activeTabId);
        }
    }

    private void rebuildRightPane(boolean focusFirst) {
        if (rightList == null) return;
        boolean sameView = activeTab == lastBuiltTab
                && ((selectedCore == null && lastBuiltCore == null)
                || (selectedCore != null && selectedCore.equals(lastBuiltCore)));
        int prevScrollY = (!focusFirst && sameView && rightScroll != null) ? rightScroll.getScrollY() : 0;
        rebuildCount++;
        lastBuiltTab = activeTab;
        lastBuiltCore = selectedCore;
        rightList.removeAllViews();
        switch (activeTab) {
            case TAB_GENERAL:
                buildGeneralTab();
                break;
            case TAB_VIDEO_AUDIO:
                buildVideoAudioTab();
                break;
            case TAB_EMULATORS:
                if (selectedCore == null) buildEmulatorsOverview();
                else buildCoreOptions(selectedCore);
                break;
            case TAB_LIBRARY:
                buildLibraryTab();
                break;
            case TAB_HELP:
            default:
                buildHelpTab();
                break;
        }
        if (rightScroll != null) {
            if (focusFirst || !sameView) rightScroll.scrollTo(0, 0);
            else rightScroll.post(() -> { if (rightScroll != null) rightScroll.scrollTo(0, prevScrollY); });
        }
        if (focusFirst) focusFirstRightRow();
    }

    private void buildGeneralTab() {
        addSectionHeader("Station & Backdrop");
        addSettingRow(
                "Retro Game Station",
                host.enabled() ? "Enabled" : "Disabled",
                "Show the Retro Station shelf on the Gaming screen.",
                true,
                () -> {
                    host.toggleEnabled();
                    refreshTabs();
                    rebuildRightPane(false);
                });

        boolean isMobileDevice = !activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        boolean backdropOn = retroPrefs.getBoolean("terrainBackdropEnabled", true);
        addSettingRow(
                isMobileDevice ? "Animated silk backdrop" : "Animated wireframe backdrop",
                backdropOn ? "On" : "Off",
                isMobileDevice
                        ? "Animates the flowing silk waves behind the title screen and game shelf."
                        : "Renders the parallax retro terrain behind the game shelf.",
                true,
                () -> {
                    boolean next = !retroPrefs.getBoolean("terrainBackdropEnabled", true);
                    retroPrefs.edit().putBoolean("terrainBackdropEnabled", next).apply();
                    host.onBackdropEnabledChanged(next);
                    Toast.makeText(activity, "Animated backdrop " + (next ? "on" : "off"), Toast.LENGTH_SHORT).show();
                    rebuildRightPane(false);
                });

        boolean daylightOn = retroPrefs.getBoolean("retroDaylightBackdrop", false);
        addDayNightRow(daylightOn);

        boolean autoOn = host.autoTheme();
        addSettingRow(
                "Auto theme by console",
                autoOn ? "On" : "Off",
                "Automatically shifts palette as you browse PlayStation, SNES, NES, GBA/GB/GBC, Sega (Genesis/CD/SMS/GG/SG-1000), and Arcade (CPS1–3/Neo Geo).",
                true,
                () -> {
                    host.toggleAutoTheme();
                    refreshTabs();
                    rebuildRightPane(false);
                });

        String[] themes = host.themeNames();
        int[] accents = host.themeAccents();
        int idx = host.themeIndex();
        addSectionHeader("Signature Themes (" + themes.length + ")");

        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);
        for (int rowStart = 0; rowStart < themes.length; rowStart += 2) {
            LinearLayout pair = new LinearLayout(activity);
            pair.setTag("theme_pair_" + (rowStart / 2));
            pair.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
            plp.bottomMargin = dp(7);
            for (int col = 0; col < 2; col++) {
                int i = rowStart + col;
                if (i >= themes.length) {
                    pair.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
                    continue;
                }
                final int themePick = i;
                boolean picked = !autoOn && i == idx;
                int swAccent = accents[Math.max(0, Math.min(accents.length - 1, i))];

                LinearLayout card = new LinearLayout(activity);
                card.setId(View.generateViewId());
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setPadding(dp(12), dp(10), dp(12), dp(10));
                card.setFocusable(true);
                card.setClickable(true);
                card.setBackground(themeCardBg(false, picked, swAccent, highContrast));

                View dot = new View(activity);
                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(swAccent);
                dotBg.setStroke(Math.max(1, dp(1)), 0xAAFFFFFF);
                dot.setBackground(dotBg);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(14), dp(14));
                dlp.rightMargin = dp(10);
                card.addView(dot, dlp);

                TextView nameView = label(themes[i], 12, picked ? Color.WHITE : 0xDCEAF6FF, picked);
                nameView.setSingleLine(true);
                nameView.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1));

                if (picked) {
                    DetoxCheckBadgeDrawable badge = new DetoxCheckBadgeDrawable(swAccent, activity.getResources().getDisplayMetrics().density);
                    boolean allowMotion = motionAllowed();
                    badge.setMotionAllowed(allowMotion);
                    View checkView = new View(activity);
                    checkView.setBackground(badge);
                    LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(badge.getIntrinsicWidth(), badge.getIntrinsicHeight());
                    checkLp.leftMargin = dp(6);
                    card.addView(checkView, checkLp);
                    if (pendingPopTheme == i) {
                        pendingPopTheme = -1;
                        if (allowMotion) checkView.post(badge::playPop);
                    }
                }

                card.setOnFocusChangeListener((v, focused) -> {
                        card.setBackground(themeCardBg(focused, picked, swAccent, highContrast));
                        if (focused && rightScroll != null && rightScroll.getHeight() > 0) {
                            int topY = pair.getTop() - dp(12);
                            int botY = pair.getBottom() + dp(12);
                            int sy = rightScroll.getScrollY();
                            int sh = rightScroll.getHeight();
                            if (topY < sy) rightScroll.smoothScrollTo(0, Math.max(0, topY));
                            else if (botY > sy + sh) rightScroll.smoothScrollTo(0, botY - sh);
                        }
                });
                card.setOnClickListener(v -> {
                    pendingPopTheme = themePick;
                    host.onThemeChanged(themePick);
                    refreshTabs();
                    rebuildRightPane(false);
                    focusThemeCard(themePick);
                });
                final int finalCol = col;
                card.setOnKeyListener((v, key, event) -> {
                    if (key == KeyEvent.KEYCODE_BUTTON_A && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                        v.performClick();
                        return true;
                    }
                    if (finalCol == 0 && key == KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (activeTab < tabButtons.size()) tabButtons.get(activeTab).requestFocus();
                        return true;
                    }
                    return false;
                });
                DetoxPointerFocus.install(card);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
                if (col == 0) clp.rightMargin = dp(7);
                pair.addView(card, clp);
            }
            rightList.addView(pair, plp);
        }
    }

    private GradientDrawable themeCardBg(boolean focused, boolean picked, int accent, boolean highContrast) {
        if (focused) return DetoxDialogStyle.menuRow(true, highContrast, dp(12));
        if (picked) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor((accent & 0x00FFFFFF) | 0x29000000);
            bg.setStroke(Math.max(1, dp(1)), (accent & 0x00FFFFFF) | 0xA8000000);
            return bg;
        }
        return DetoxDialogStyle.menuRow(false, false, dp(12));
    }

    private void cancelPendingTabRebuild() {
        if (pendingTabRebuild != null && rightList != null) {
            rightList.removeCallbacks(pendingTabRebuild);
        }
        pendingTabRebuild = null;
    }

    private void scheduleTabRebuild() {
        cancelPendingTabRebuild();
        if (rightList == null) return;
        Runnable task = () -> {
            pendingTabRebuild = null;
            if (showing() && rightList != null) rebuildRightPane(false);
        };
        pendingTabRebuild = task;
        rightList.postDelayed(task, 90L);
    }

    private void focusThemeCard(int themeIdx) {
        String targetTag = "theme_pair_" + (themeIdx / 2);
        int col = themeIdx % 2;
        for (int i = 0; i < rightList.getChildCount(); i++) {
            View child = rightList.getChildAt(i);
            if (targetTag.equals(child.getTag()) && child instanceof LinearLayout) {
                LinearLayout row = (LinearLayout) child;
                if (col < row.getChildCount()) row.getChildAt(col).requestFocus();
                return;
            }
        }
    }

    private void buildVideoAudioTab() {
        addSectionHeader("Quick Video Preset");
        int preset = RetroEmulatorSettings.currentVideoPreset(configPrefs);
        addSettingRow(
                "Display preset",
                RetroEmulatorSettings.VIDEO_PRESET_LABELS[preset],
                "Select to cycle: Sharp Pixel, CRT Arcade, Smooth HD (recommended for 3D), Classic CRT Glow.",
                true,
                () -> {
                    int next = (RetroEmulatorSettings.currentVideoPreset(configPrefs) + 1) % 4;
                    RetroEmulatorSettings.applyVideoPreset(configPrefs, next);
                    Toast.makeText(activity, "Preset: " + RetroEmulatorSettings.VIDEO_PRESET_LABELS[next], Toast.LENGTH_SHORT).show();
                    rebuildRightPane(false);
                });

        addSectionHeader("Picture & Audio Defaults");
        boolean smooth = configPrefs.getBoolean("retroSmoothFilter", false);
        addSettingRow(
                "Picture filter",
                smooth ? "Smooth" : "Sharp Pixel",
                "Smooth softens scaled pixels (great for PS1); Sharp keeps crisp 8-bit/16-bit pixels.",
                true,
                () -> {
                    configPrefs.edit().putBoolean("retroSmoothFilter", !smooth).apply();
                    rebuildRightPane(false);
                });

        int displayFilter = configPrefs.getInt("retroDisplayFilter",
                configPrefs.getBoolean("retroCrtScanlines", false) ? RetroGameView.DISPLAY_CRT : RetroGameView.DISPLAY_OFF);
        String filterLabel = displayFilter == RetroGameView.DISPLAY_CRT ? "CRT Scanlines"
                : displayFilter == RetroGameView.DISPLAY_LCD ? "LCD Grid" : "Off";
        addSettingRow(
                "Display filter",
                filterLabel,
                "Adds CRT scanlines or a handheld LCD subpixel grid across the emulator screen.",
                displayFilter != RetroGameView.DISPLAY_OFF,
                false,
                () -> {
                    int nextFilter = (displayFilter + 1) % 3;
                    configPrefs.edit()
                            .putInt("retroDisplayFilter", nextFilter)
                            .putBoolean("retroCrtScanlines", nextFilter == RetroGameView.DISPLAY_CRT)
                            .apply();
                    rebuildRightPane(false);
                });

        int bezelMode = configPrefs.getInt("retroBezelMode", RetroGameView.BEZEL_FRAME);
        String bezelLabel = bezelMode == RetroGameView.BEZEL_FRAME ? "Console Frame"
                : bezelMode == RetroGameView.BEZEL_GLOW ? "Ambient Glow" : "Off";
        addSettingRow(
                "Console bezel",
                bezelLabel,
                "Side-bar framing or ambient color glow when playing in Original aspect mode.",
                bezelMode != RetroGameView.BEZEL_OFF,
                false,
                () -> {
                    int nextBezel = (bezelMode + 1) % 3;
                    configPrefs.edit().putInt("retroBezelMode", nextBezel).apply();
                    rebuildRightPane(false);
                });

        boolean showFps = configPrefs.getBoolean("retroShowFps", false);
        addSettingRow(
                "FPS counter",
                showFps ? "On" : "Off",
                "Shows a compact real-time framerate badge during gameplay.",
                true,
                () -> {
                    configPrefs.edit().putBoolean("retroShowFps", !showFps).apply();
                    rebuildRightPane(false);
                });

        int vol = configPrefs.getInt("retroAudioVolume", 85);
        addSettingRow(
                "In-game audio volume",
                vol + "%",
                "Default emulator volume level when launching games (cycles 25% / 50% / 75% / 85% / 100%).",
                true,
                () -> {
                    int nextVol = nextVolumeStep(vol);
                    configPrefs.edit().putInt("retroAudioVolume", nextVol).apply();
                    rebuildRightPane(false);
                });

        boolean startMuted = configPrefs.getBoolean("retroStartMuted", false);
        addSettingRow(
                "Start games muted",
                startMuted ? "Muted" : "Sound On",
                "Launch games silent by default (still toggleable in the pause menu).",
                false,
                () -> {
                    configPrefs.edit().putBoolean("retroStartMuted", !startMuted).apply();
                    rebuildRightPane(false);
                });

        addSectionHeader("Gameplay & Controls");
        boolean autoResume = configPrefs.getBoolean("retroAutoResume", true);
        addSettingRow(
                "Auto-resume latest save",
                autoResume ? "On" : "Off",
                "Automatically load the newest save state when launching a game.",
                true,
                () -> {
                    configPrefs.edit().putBoolean("retroAutoResume", !autoResume).apply();
                    rebuildRightPane(false);
                });

        boolean swapButtons = configPrefs.getBoolean("retroSwapFaceButtons", false);
        addSettingRow(
                "Swap A/B · X/Y buttons",
                swapButtons ? "Swapped" : "Standard",
                "Swaps confirm/cancel face layout on controllers for Japanese vs Western layouts.",
                false,
                () -> {
                    configPrefs.edit().putBoolean("retroSwapFaceButtons", !swapButtons).apply();
                    rebuildRightPane(false);
                });
    }

    private void buildEmulatorsOverview() {
        addSectionHeader("Bundled Consoles · Tap to configure");
        for (String platform : RetroEmulatorSettings.CORE_PLATFORMS) {
            if (!RetroEmulators.supports(activity, platform)) continue;
            RetroEmulatorSettings.Option[] opts = RetroEmulatorSettings.optionsForPlatform(platform);
            boolean fill = RetroEmulatorSettings.fillScreen(activity, platform);
            String title = RetroEmulatorSettings.platformDisplayName(platform);
            String aspectLabel = fill ? "Fill TV" : "Original aspect";
            String biosNote = "";
            if ("PlayStation".equals(platform)) {
                String biosBadge = !ps1BiosChecked ? "BIOS: Checking…"
                        : (cachedPs1BiosName != null ? "BIOS: " + cachedPs1BiosName : "BIOS: Built-in HLE");
                biosNote = " · " + biosBadge;
            }
            String summary = opts.length + " core options · " + aspectLabel + biosNote + " (saved for next launch)";
            addSettingRow(
                    title,
                    "Configure ›",
                    summary,
                    false,
                    () -> {
                        selectedCore = platform;
                        rebuildRightPane(true);
                    });
        }

        addSectionHeader("BIOS & System Files");
        String ps1BiosValue = !ps1BiosChecked ? "Checking…" : (cachedPs1BiosName != null ? cachedPs1BiosName + " ›" : "Add file ›");
        addSettingRow(
                "Add PlayStation BIOS",
                ps1BiosValue,
                "Import scph5501.bin / scph1001.bin into " + RetroEmulatorSettings.systemDirLabel("PlayStation") + ".",
                false,
                () -> {
                    biosPickFromOverview = true;
                    host.pickBiosFile("PlayStation");
                });
        int sharedBiosCount = cachedSharedBiosCount;
        addSettingRow(
                "Add Console / Arcade BIOS",
                !ps1BiosChecked ? "Checking…" : (sharedBiosCount > 0 ? sharedBiosCount + " file(s) ›" : "Add file ›"),
                "Import disksys.rom (FDS), gba_bios.bin, gb_bios.bin, Sega CD BIOS, or neogeo.zip (Neo Geo / Arcade) into " + RetroEmulatorSettings.systemDirLabel("NES") + ".",
                false,
                () -> {
                    biosPickFromOverview = true;
                    host.pickBiosFile("NES");
                });

        addSectionHeader("Performance Maintenance");
        addSettingRow(
                "Reset all cores to fast defaults",
                "Restore 60fps ›",
                "Resets PS1, SNES, NES, GBA/GB/GBC, Sega (Genesis/CD/SMS/GG/SG-1000), and Arcade (CPS1–3/Neo Geo) options to balanced smooth defaults.",
                false,
                () -> {
                    RetroEmulatorSettings.resetAllToDefaults(activity);
                    Toast.makeText(activity, "All core options reset to fast defaults (next launch)", Toast.LENGTH_SHORT).show();
                    rebuildRightPane(false);
                });
    }

    private void buildCoreOptions(String platform) {
        addSettingRow(
                "← Back to all emulators",
                RetroEmulatorSettings.platformDisplayName(platform),
                "Return to the list of bundled emulator cores.",
                false,
                () -> {
                    selectedCore = null;
                    rebuildRightPane(true);
                });

        addSectionHeader(RetroEmulatorSettings.platformDisplayName(platform) + " · BIOS & Firmware");
        if ("PlayStation".equals(platform)) {
            String biosFile = cachedPs1BiosName;
            addSettingRow(
                    "PS1 BIOS detection",
                    !ps1BiosChecked ? "Checking…" : (biosFile != null ? "Real · " + biosFile : "Built-in HLE"),
                    biosFile != null
                            ? "Using authentic PlayStation BIOS from " + RetroEmulatorSettings.systemDirLabel(platform) + "/" + biosFile + "."
                            : "No scph5501.bin / scph1001.bin found — built-in HLE runs most games automatically.",
                    false,
                    () -> {
                        biosPickFromOverview = false;
                        host.pickBiosFile(platform);
                    });
        }
        addSettingRow(
                "Add BIOS file",
                "Pick file ›",
                "Expected: " + RetroEmulatorSettings.biosHintForPlatform(platform) + " → " + RetroEmulatorSettings.systemDirLabel(platform) + ".",
                false,
                () -> {
                    biosPickFromOverview = false;
                    host.pickBiosFile(platform);
                });
        List<java.io.File> installedBios = "PlayStation".equals(platform) ? cachedPs1BiosFiles : cachedSharedBiosFiles;
        for (java.io.File bf : installedBios) {
            long kb = Math.max(1L, bf.length() / 1024L);
            String sizeText = bf.length() >= 1024 * 1024
                    ? String.format(java.util.Locale.US, "%.1f MB", bf.length() / (1024f * 1024f))
                    : kb + " KB";
            final String fileName = bf.getName();
            addSettingRow(
                    fileName,
                    sizeText + " · Remove ›",
                    "Installed in " + RetroEmulatorSettings.systemDirLabel(platform) + ". Select to remove.",
                    false,
                    () -> {
                        dismissChildDialog();
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        AlertDialog confirm = DetoxDialogStyle.builder(activity)
                                .setTitle("Remove BIOS file?")
                                .setMessage("Remove " + fileName + " from " + RetroEmulatorSettings.systemDirLabel(platform) + "?")
                                .setPositiveButton("Remove", (d, w) -> {
                                    Thread remover = new Thread(() -> {
                                        boolean ok = RetroEmulatorSettings.deleteBiosFile(activity, platform, fileName);
                                        activity.runOnUiThread(() -> {
                                            if (activity.isFinishing() || activity.isDestroyed()) return;
                                            Toast.makeText(activity, ok ? "Removed " + fileName : "Could not remove " + fileName, Toast.LENGTH_SHORT).show();
                                            invalidateBiosCache();
                                            refreshPs1BiosAsync();
                                            if (showing() && activeTab == TAB_EMULATORS) rebuildRightPane(false);
                                        });
                                    }, "Detox-RetroBiosDelete");
                                    remover.setDaemon(true);
                                    remover.start();
                                })
                                .setNegativeButton("Cancel", null)
                                .create();
                        confirm.setOnDismissListener(d -> {
                            CompanionInput.clearDialog(confirm);
                            if (childDialog == confirm) childDialog = null;
                        });
                        childDialog = confirm;
                        confirm.show();
                        CompanionInput.dialog(confirm);
                    });
        }

        addSectionHeader("Core Options");
        boolean fill = RetroEmulatorSettings.fillScreen(activity, platform);
        addSettingRow(
                "Screen aspect",
                fill ? "Fill TV screen" : "Original aspect",
                "Fill TV stretches edge-to-edge; Original keeps the console's native proportions.",
                true,
                () -> {
                    RetroEmulatorSettings.saveFillScreen(activity, platform, !fill);
                    Toast.makeText(activity, "Screen aspect saved for next launch", Toast.LENGTH_SHORT).show();
                    rebuildRightPane(false);
                });

        RetroEmulatorSettings.Option[] options = RetroEmulatorSettings.optionsForPlatform(platform);
        for (RetroEmulatorSettings.Option option : options) {
            String currentVal = RetroEmulatorSettings.value(activity, platform, option);
            String currentLabel = option.label(currentVal);
            addSettingRow(
                    option.title,
                    currentLabel,
                    option.help,
                    true,
                    () -> {
                        String nextVal = nextOptionValue(option, currentVal);
                        RetroEmulatorSettings.save(activity, platform, option, nextVal);
                        Toast.makeText(activity, option.title + ": " + option.label(nextVal) + " (next launch)", Toast.LENGTH_SHORT).show();
                        rebuildRightPane(false);
                    });
        }

        addSettingRow(
                "Reset " + RetroEmulatorSettings.platformDisplayName(platform) + " options",
                "Fast defaults ›",
                "Restores recommended 60fps options for this console without changing saved games.",
                false,
                () -> {
                    RetroEmulatorSettings.resetPlatformToDefaults(activity, platform);
                    Toast.makeText(activity, RetroEmulatorSettings.platformDisplayName(platform) + " reset to fast defaults", Toast.LENGTH_SHORT).show();
                    rebuildRightPane(false);
                });
    }

    private void buildLibraryTab() {
        addSectionHeader("ROM Folders & Scanning");
        addSettingRow("Game library folders", "Manage ›", "Add or remove folders scanned for ROMs and disc images.", false, host::openFolders);
        addSettingRow("Refresh library", "Scan now ›", "Rescan all configured folders for newly added games.", false, host::refreshLibrary);

        addSectionHeader("Online Box Art & Cheats");
        addSettingRow("Auto-fetch missing box art", "Download ›", "Matches games by title against online cover art catalogs (existing covers stay intact).", false, host::fetchAllArtwork);
        addSettingRow("Auto-download cheats", "Fetch all ›", "Downloads .cht cheat files for your library where available.", false, host::downloadAllCheats);
        String raValue = RetroAchievementsClient.isLoggedIn(activity) ? RetroAchievementsClient.username(activity) + " ›" : "Sign in ›";
        addSettingRow("RetroAchievements", raValue, "Connect your RetroAchievements.org account to track game achievements and unlock popups.", false, host::openRetroAchievements);

        addSectionHeader("Maintenance");
        addSettingRow("Remove unavailable games", "Clean ›", "Removes entries whose ROM files are no longer accessible.", false, host::removeUnavailable);
        addSettingRow("Clear metadata cache", "Reset ›", "Clears cached lists, favorites and cheats without touching ROMs, covers, or save states.", false, host::clearMetadata);
    }

    private void buildHelpTab() {
        addSectionHeader("Supported Consoles & Formats");
        addInfoCard("PlayStation (PS1)",
                "PlayStation (.chd/.cue/.bin/.m3u). Multi-track .cue sheets load sibling .bin files automatically.");
        addInfoCard("8-bit & 16-bit Consoles, Handhelds & Arcade",
                "NES (.nes), SNES (.sfc/.smc), GBA (.gba), GB/GBC (.gb/.gbc), Sega Genesis / CD / SMS / GG / SG-1000 (.md/.gen/.chd/.cue/.sms/.gg/.sg), Arcade CPS1/CPS2/CPS3/Neo Geo (.zip — neogeo.zip BIOS for Neo Geo). Local or online PNG/JPG covers match by ROM name.");
        addSectionHeader("Controllers & In-Game Shortcuts");
        addInfoCard("TV Remote, USB/Bluetooth & Phone Gamepad",
                "Press Back or hold Select + Start during gameplay to open Save/Load Slots, CRT Scanlines, Smooth Filter, Fast-Forward, and Phone Gamepad QR pairing.");
        addSettingRow("Full troubleshooting guide", "Open ›", "View complete detailed help note.", false, host::openTroubleshooting);
    }

    private void addSectionHeader(String title) {
        TextView h = label(title.toUpperCase(), 10, currentAccent(), true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = rightList.getChildCount() == 0 ? dp(2) : dp(12);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(4);
        rightList.addView(h, lp);
    }

    void invalidateBiosCache() {
        biosScanGeneration++;
        ps1BiosChecked = false;
        cachedPs1BiosName = null;
        cachedSharedBiosCount = 0;
        cachedPs1BiosFiles = new ArrayList<>();
        cachedSharedBiosFiles = new ArrayList<>();
    }

    private void refreshPs1BiosAsync() {
        final int scanGen = ++biosScanGeneration;
        Thread worker = new Thread(() -> {
            String detected = RetroEmulatorSettings.detectedPs1BiosName(activity);
            List<java.io.File> ps1Files = RetroEmulatorSettings.listBiosFiles(activity, "PlayStation");
            List<java.io.File> sharedFiles = RetroEmulatorSettings.listBiosFiles(activity, "NES");
            activity.runOnUiThread(() -> {
                if (scanGen != biosScanGeneration || activity.isFinishing() || activity.isDestroyed()) return;
                boolean changed = !ps1BiosChecked
                        || (detected == null ? cachedPs1BiosName != null : !detected.equals(cachedPs1BiosName))
                        || cachedSharedBiosCount != sharedFiles.size()
                        || cachedPs1BiosFiles.size() != ps1Files.size();
                cachedPs1BiosName = detected;
                cachedPs1BiosFiles = ps1Files;
                cachedSharedBiosFiles = sharedFiles;
                cachedSharedBiosCount = sharedFiles.size();
                ps1BiosChecked = true;
                if (changed && showing() && activeTab == TAB_EMULATORS && rightList != null) {
                    View focused = rightList.findFocus();
                    int focusIdx = focused != null ? indexOfFocusableRow(focused) : -1;
                    rebuildRightPane(false);
                    if (focusIdx >= 0) restoreRowFocus(focusIdx);
                }
            });
        }, "Detox-RetroBiosScan");
        worker.setDaemon(true);
        worker.start();
    }

    private void addInfoCard(String title, String body) {
        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);
        LinearLayout card = new LinearLayout(activity);
        card.setId(View.generateViewId());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setFocusable(true);
        card.setBackground(DetoxDialogStyle.menuRow(false, highContrast, dp(12)));

        card.addView(label(title, 13, Color.WHITE, true), new LinearLayout.LayoutParams(-1, -2));
        TextView sub = label(body, 11, 0xC8D8E8F5, false);
        sub.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(4);
        card.addView(sub, slp);

        card.setOnFocusChangeListener((v, focused) -> {
            card.setBackground(DetoxDialogStyle.menuRow(focused, highContrast, dp(12)));
            if (focused && rightScroll != null && rightScroll.getHeight() > 0) {
                int topY = card.getTop() - dp(12);
                int botY = card.getBottom() + dp(12);
                int sy = rightScroll.getScrollY();
                int sh = rightScroll.getHeight();
                if (topY < sy) rightScroll.smoothScrollTo(0, Math.max(0, topY));
                else if (botY > sy + sh) rightScroll.smoothScrollTo(0, botY - sh);
            }
        });
        card.setOnKeyListener((v, key, event) -> {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == KeyEvent.ACTION_DOWN) {
                if (activeTab < tabButtons.size()) tabButtons.get(activeTab).requestFocus();
                return true;
            }
            return false;
        });

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(6);
        rightList.addView(card, clp);
    }

    private void addDayNightRow(boolean initialDaylight) {
        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);
        LinearLayout row = new LinearLayout(activity);
        row.setId(View.generateViewId());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(DetoxDialogStyle.menuRow(false, highContrast, dp(12)));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleView = label("Sky mood (Night / Day)", 14, Color.WHITE, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        DayNightSwitchView toggle = new DayNightSwitchView(activity, !initialDaylight, motionAllowed());
        toggle.setFocusable(false);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(66), dp(29));
        swLp.leftMargin = dp(10);
        top.addView(toggle, swLp);
        row.addView(top, new LinearLayout.LayoutParams(-1, -2));

        TextView hintView = label(
                initialDaylight ? "Daylight slate sky active · Tap to return to OLED Night" : "OLED Night active · Tap to switch to Daylight slate sky",
                11, 0xB8CFE2F2, false);
        hintView.setPadding(0, dp(3), 0, 0);
        row.addView(hintView, new LinearLayout.LayoutParams(-1, -2));

        toggle.setListener(isNight -> {
            boolean daylight = !isNight;
            retroPrefs.edit().putBoolean("retroDaylightBackdrop", daylight).apply();
            hintView.setText(daylight
                    ? "Daylight slate sky active · Tap to return to OLED Night"
                    : "OLED Night active · Tap to switch to Daylight slate sky");
            host.onBackdropMoodChanged(daylight);
        });
        row.setOnClickListener(v -> toggle.toggle());
        row.setOnFocusChangeListener((v, focused) ->
                row.setBackground(DetoxDialogStyle.menuRow(focused, highContrast, dp(12))));

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.bottomMargin = dp(7);
        rightList.addView(row, rlp);
    }

    private void addSettingRow(String title, String value, String hint, boolean accentValue, Runnable action) {
        addSettingRow(title, value, hint, accentValue, true, action);
    }

    private void addSettingRow(String title, String value, String hint, boolean accentValue, boolean allowSwitch, Runnable action) {
        int accent = currentAccent();
        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);

        LinearLayout row = new LinearLayout(activity);
        row.setId(View.generateViewId());
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(DetoxDialogStyle.menuRow(false, highContrast, dp(12)));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleView = label(title, 14, Color.WHITE, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

        if (allowSwitch && ("On".equalsIgnoreCase(value) || "Off".equalsIgnoreCase(value)
                || "Enabled".equalsIgnoreCase(value) || "Disabled".equalsIgnoreCase(value)
                || "Sound On".equalsIgnoreCase(value) || "Muted".equalsIgnoreCase(value))) {
            boolean isOn = "On".equalsIgnoreCase(value) || "Enabled".equalsIgnoreCase(value) || "Sound On".equalsIgnoreCase(value);
            DetoxToggleSwitchDrawable sw = new DetoxToggleSwitchDrawable(activity.getResources().getDisplayMetrics().density, isOn);
            sw.setMotionAllowed(motionAllowed());
            View swView = new View(activity);
            swView.setBackground(sw);
            LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(sw.getIntrinsicWidth(), sw.getIntrinsicHeight());
            swLp.leftMargin = dp(10);
            top.addView(swView, swLp);
        } else {
            TextView pill = label(value, 11, accentValue ? accent : 0xFFEAF4FC, true);
            pill.setPadding(dp(10), dp(4), dp(10), dp(4));
            styleBadge(pill, accentValue ? accent : 0xFFB0C8DC, accentValue);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
            plp.leftMargin = dp(10);
            top.addView(pill, plp);
        }
        row.addView(top, new LinearLayout.LayoutParams(-1, -2));

        if (hint != null && !hint.isEmpty()) {
            TextView hintView = label(hint, 11, 0xB8CFE2F2, false);
            hintView.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.topMargin = dp(4);
            row.addView(hintView, hlp);
        }

        row.setOnFocusChangeListener((v, focused) -> {
            row.setBackground(DetoxDialogStyle.menuRow(focused, highContrast, dp(12)));
            if (focused) {
                if (rightScroll != null) {
                    int topY = row.getTop() - dp(12);
                    int botY = row.getBottom() + dp(12);
                    int sy = rightScroll.getScrollY();
                    int sh = rightScroll.getHeight();
                    if (sh > 0) {
                        if (topY < sy) rightScroll.smoothScrollTo(0, Math.max(0, topY));
                        else if (botY > sy + sh) rightScroll.smoothScrollTo(0, botY - sh);
                    }
                }
            }
        });
        row.setOnClickListener(v -> {
            int rowIndex = indexOfFocusableRow(row);
            String beforeCore = selectedCore;
            int beforeRebuild = rebuildCount;
            action.run();
            if (showing() && rightList != null && rowIndex >= 0 && rebuildCount != beforeRebuild
                    && ((beforeCore == null && selectedCore == null) || (beforeCore != null && beforeCore.equals(selectedCore)))) {
                restoreRowFocus(rowIndex);
            }
        });
        row.setOnKeyListener((v, key, event) -> {
            if (key == KeyEvent.KEYCODE_BUTTON_A && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                v.performClick();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == KeyEvent.ACTION_DOWN) {
                if (activeTab < tabButtons.size()) tabButtons.get(activeTab).requestFocus();
                return true;
            }
            return false;
        });
        DetoxPointerFocus.install(row);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.bottomMargin = dp(7);
        rightList.addView(row, rlp);
    }

    private int indexOfFocusableRow(View target) {
        int focusIndex = 0;
        for (int i = 0; i < rightList.getChildCount(); i++) {
            View child = rightList.getChildAt(i);
            if (!child.isFocusable()) continue;
            if (child == target) return focusIndex;
            focusIndex++;
        }
        return -1;
    }

    private void restoreRowFocus(int focusIndex) {
        if (rightList == null) return;
        rightList.post(() -> {
            if (rightList == null || !showing()) return;
            int current = 0;
            for (int i = 0; i < rightList.getChildCount(); i++) {
                View child = rightList.getChildAt(i);
                if (!child.isFocusable()) continue;
                if (current == focusIndex) {
                    child.requestFocus();
                    return;
                }
                current++;
            }
            focusFirstRightRow();
        });
    }

    private void focusFirstRightRow() {
        if (rightList == null) return;
        rightList.post(() -> {
            if (rightList == null || !showing()) return;
            for (int i = 0; i < rightList.getChildCount(); i++) {
                View child = rightList.getChildAt(i);
                if (child.isFocusable()) {
                    child.requestFocus();
                    return;
                }
            }
        });
    }

    private TextView headerPill(String text, String desc, Runnable action) {
        boolean highContrast = configPrefs.getBoolean("highContrastFocus", false);
        TextView btn = label(text, 12, Color.WHITE, true);
        btn.setId(View.generateViewId());
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        btn.setContentDescription(desc);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setBackground(DetoxDialogStyle.menuRow(false, highContrast, dp(10)));
        btn.setOnFocusChangeListener((v, focused) -> btn.setBackground(
                DetoxDialogStyle.menuRow(focused, highContrast, dp(10))));
        btn.setOnClickListener(v -> action.run());
        btn.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_BUTTON_A) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) v.performClick();
            return true;
        });
        DetoxPointerFocus.install(btn);
        return btn;
    }

    private void styleBadge(TextView badge, int accent, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(9));
        bg.setColor(active ? ((accent & 0x00FFFFFF) | 0x29000000) : 0x22FFFFFF);
        bg.setStroke(Math.max(1, dp(1)), active ? ((accent & 0x00FFFFFF) | 0x80000000) : 0x33FFFFFF);
        badge.setBackground(bg);
    }

    private GradientDrawable glowDrawable(int accent) {
        GradientDrawable glow = new GradientDrawable();
        glow.setShape(GradientDrawable.OVAL);
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(dp(220));
        glow.setGradientCenter(0.24f, 0.25f);
        glow.setColors(new int[]{(accent & 0x00FFFFFF) | 0x36000000, 0x00000000});
        return glow;
    }

    private String nextOptionValue(RetroEmulatorSettings.Option option, String current) {
        for (int i = 0; i < option.values.length; i++) {
            if (option.values[i].equals(current)) {
                return option.values[(i + 1) % option.values.length];
            }
        }
        return option.values[0];
    }

    private int nextVolumeStep(int current) {
        for (int i = 0; i < AUDIO_VOLUMES.length; i++) {
            if (AUDIO_VOLUMES[i] > current) return AUDIO_VOLUMES[i];
        }
        return AUDIO_VOLUMES[0];
    }

    private int currentAccent() {
        int[] accents = host.themeAccents();
        int idx = Math.max(0, Math.min(accents.length - 1, host.themeIndex()));
        return accents[idx];
    }

    private void styleAndPosition(AlertDialog target) {
        boolean touchMobile = !activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        Window window = target.getWindow();
        if (window == null) return;
        if (touchMobile) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF0D0D0F));
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                window.setAttributes(lp);
                window.setDecorFitsSystemWindows(false);
                android.view.WindowInsetsController ctrl = window.getInsetsController();
                if (ctrl != null) {
                    ctrl.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    ctrl.hide(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.navigationBars());
                }
            } else if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.view.WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT);
            for (String name : new String[]{"parentPanel", "topPanel", "contentPanel", "customPanel", "custom", "buttonPanel"}) {
                int id = target.getContext().getResources().getIdentifier(name, "id", "android");
                View panel = id == 0 ? null : target.findViewById(id);
                if (panel != null) { panel.setBackgroundColor(Color.TRANSPARENT); panel.setPadding(0, 0, 0, 0); }
            }
            return;
        }
        DetoxDialogStyle.apply(target, configPrefs.getBoolean("menuBlur", false), dp(1));
        window.setBackgroundDrawable(DetoxDialogStyle.menuSurface(dp(20), dp(1)));
        DetoxDialogStyle.attachTerrainBackdrop(window.getDecorView(), dp(20));
        window.setGravity(Gravity.CENTER);
        window.setLayout(modalWidth(), modalHeight());
    }

    private int modalWidth() {
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        boolean touchMobile = !activity.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        if (touchMobile) return Math.max(dp(300), screenW - dp(24));
        return Math.min(dp(820), Math.max(dp(560), screenW - dp(40)));
    }

    private int modalHeight() {
        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        return Math.min(dp(490), Math.max(dp(340), screenH - dp(44)));
    }

    private TextView label(String text, int sp, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        MenuTypography.set(view, bold, sp * activity.getResources().getDisplayMetrics().scaledDensity);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return view;
    }

    private boolean motionAllowed() {
        return !DetoxSmartEngine.isLowRamDevice(activity)
                && TvMotionPolicy.motionAllowed(
                        configPrefs.getBoolean("gamingMotion", true),
                        configPrefs.contains("launcherMotionPreset"),
                        configPrefs.getInt("launcherMotionPreset", 0),
                        configPrefs.getInt("launcherAnimationMode", 0),
                        android.os.Build.VERSION.SDK_INT < 26
                                || android.animation.ValueAnimator.areAnimatorsEnabled());
    }

    private int dp(int n) {
        return Math.round(n * activity.getResources().getDisplayMetrics().density);
    }
}
