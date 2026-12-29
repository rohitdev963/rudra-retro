package com.rudra.retro;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Standalone entry Activity for Rudra Retro TV (Android TV + phone/tablet).
 * Pure BYO-ROMs console shelf with 7 bundled libretro cores and QR phone gamepad pairing.
 */
public final class RetroMainActivity extends Activity {
    private RetroStationUI retro;
    private boolean libraryAutoOpened;
    private TextView statusLine;
    private TextView eyebrowView;
    private TextView openLibraryBtn;
    private XmbSilkWaveView silkBackdrop;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF0D0D0F));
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

        // Seed standalone defaults so Retro Station is active immediately on first launch.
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
        setContentView(buildLandingView());
        applyImmersiveFullscreen();
        updateStatus();
    }

    private View buildLandingView() {
        float d = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0D0D0F);
        int themeAccent = retro != null ? retro.activeThemeAccent() : RetroStationUI.retroAccentColor(this);
        XmbSilkWaveView silk = new XmbSilkWaveView(this, true);
        silk.setDaylightMode(retro != null && retro.isDaylightBackdrop());
        silk.setAccentColor(themeAccent);
        silk.setPaused(retro != null && !retro.isBackdropEnabled());
        silkBackdrop = silk;
        root.addView(silk, new FrameLayout.LayoutParams(-1, -1));

        boolean isPortrait = getResources().getDisplayMetrics().heightPixels > getResources().getDisplayMetrics().widthPixels;
        final int basePadH = Math.round((isPortrait ? 24 : 32) * d);
        final int basePadTop = Math.round(28 * d);
        final int basePadBottom = Math.round((isPortrait ? 64 : 28) * d);
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(basePadH, basePadTop, basePadH, basePadBottom);

        // Option 3 Rudra brand lockup
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        int markId = getResources().getIdentifier("detox_brand_mark", "drawable", getPackageName());
        if (markId != 0) {
            ImageView mark = new ImageView(this);
            mark.setImageBitmap(decodeRaw(markId));
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(Math.round(48 * d), Math.round(48 * d));
            mp.rightMargin = Math.round(14 * d);
            brand.addView(mark, mp);
        }
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = new TextView(this);
        boolean isTv = getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        eyebrow.setText(isTv ? "●  RETRO TV" : "●  RETRO");
        eyebrow.setTextColor(themeAccent);
        eyebrowView = eyebrow;
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        eyebrow.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        eyebrow.setLetterSpacing(0.18f);
        stack.addView(eyebrow);
        int wmId = getResources().getIdentifier("detox_wordmark", "drawable", getPackageName());
        if (wmId != 0) {
            ImageView wm = new ImageView(this);
            wm.setImageBitmap(decodeRaw(wmId));
            wm.setScaleType(ImageView.ScaleType.FIT_START);
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(Math.round(186 * d), Math.round(40 * d));
            wp.topMargin = Math.round(2 * d);
            stack.addView(wm, wp);
        } else {
            TextView title = new TextView(this);
            title.setText("RUDRA RETRO");
            title.setTextColor(Color.WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            stack.addView(title);
        }
        brand.addView(stack);
        center.addView(brand, new LinearLayout.LayoutParams(-2, -2));

        statusLine = new TextView(this);
        statusLine.setTextColor(0xFFB4C8DE);
        statusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusLine.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = Math.round(14 * d);
        sp.bottomMargin = Math.round(26 * d);
        center.addView(statusLine, sp);

        TextView openBtn = makePill("Open Library", true, isPortrait, d, () -> { if (retro != null) retro.open(); });
        openLibraryBtn = openBtn;
        TextView padBtn = makePill("QR Gamepad", false, isPortrait, d, () -> { if (retro != null) retro.pairPhones(); });
        TextView settingsBtn = makePill("Settings", false, isPortrait, d, () -> { if (retro != null) retro.settings(); });
        TextView diagBtn = makePill("Diagnostics", false, isPortrait, d, () -> RetroStationWatchdog.showDiagnosticsDialog(this));

        if (isPortrait) {
            LinearLayout gridWrap = new LinearLayout(this);
            gridWrap.setOrientation(LinearLayout.VERTICAL);
            gridWrap.setGravity(Gravity.CENTER_HORIZONTAL);
            int gap = Math.round(10 * d);

            LinearLayout row1 = new LinearLayout(this);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams g1 = new LinearLayout.LayoutParams(0, -2, 1f);
            g1.rightMargin = gap;
            row1.addView(openBtn, g1);
            row1.addView(padBtn, new LinearLayout.LayoutParams(0, -2, 1f));

            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(0, -2, 1f);
            g2.rightMargin = gap;
            row2.addView(settingsBtn, g2);
            row2.addView(diagBtn, new LinearLayout.LayoutParams(0, -2, 1f));

            gridWrap.addView(row1, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(-1, -2);
            r2Lp.topMargin = gap;
            gridWrap.addView(row2, r2Lp);
            center.addView(gridWrap, new LinearLayout.LayoutParams(-1, -2));
        } else {
            HorizontalScrollView buttonScroller = new HorizontalScrollView(this);
            buttonScroller.setHorizontalScrollBarEnabled(false);
            buttonScroller.setFillViewport(true);
            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            buttons.setGravity(Gravity.CENTER);

            LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(-2, -2);
            b1.rightMargin = Math.round(12 * d);
            buttons.addView(openBtn, b1);

            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(-2, -2);
            b2.rightMargin = Math.round(12 * d);
            buttons.addView(padBtn, b2);

            LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(-2, -2);
            b3.rightMargin = Math.round(12 * d);
            buttons.addView(settingsBtn, b3);

            buttons.addView(diagBtn);

            buttonScroller.addView(buttons, new HorizontalScrollView.LayoutParams(-1, -2));
            center.addView(buttonScroller, new LinearLayout.LayoutParams(-1, -2));
        }

        TextView foot = new TextView(this);
        foot.setText("BYO ROMs · NES · SNES · N64 · NDS · GB/GBA · Genesis\nSaturn · Dreamcast · Arcade · PS1 · PS2 · PSP · GC/Wii");
        foot.setTextColor(0x9CB4C8DE);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 11f : 11.5f);
        foot.setLineSpacing(Math.round(3 * d), 1f);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2);
        fp.topMargin = Math.round(22 * d);
        center.addView(foot, fp);

        root.addView(center, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 28 && insets != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                int l = cutout != null ? cutout.getSafeInsetLeft() : 0;
                int t = cutout != null ? cutout.getSafeInsetTop() : 0;
                int r = cutout != null ? cutout.getSafeInsetRight() : 0;
                int b = cutout != null ? cutout.getSafeInsetBottom() : 0;
                center.setPadding(basePadH + l, basePadTop + t, basePadH + r, basePadBottom + b);
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 20) root.requestApplyInsets();
        if (isTv) openBtn.requestFocus();
        return root;
    }

    private TextView makePill(String label, boolean primary, boolean compactPad, float d, Runnable onClick) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setMinHeight(Math.round(44 * d));
        int padH = Math.round((compactPad ? 14 : 22) * d);
        btn.setPadding(padH, Math.round(12 * d), padH, Math.round(12 * d));
        applyPillStyle(btn, primary, false, d);
        btn.setOnFocusChangeListener((v, focused) -> {
            applyPillStyle(btn, primary, focused, d);
            v.animate().scaleX(focused ? 1.05f : 1f).scaleY(focused ? 1.05f : 1f).setDuration(120L).start();
        });
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private void applyPillStyle(TextView btn, boolean primary, boolean focused, float d) {
        int accent = retro != null ? retro.activeThemeAccent() : RetroStationUI.retroAccentColor(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999f * d);
        if (focused) {
            bg.setColor(accent);
            bg.setStroke(Math.max(1, Math.round(2 * d)), 0xFFFFFFFF);
            btn.setTextColor(0xFF04151C);
        } else if (primary) {
            bg.setColor((accent & 0x00FFFFFF) | 0x2E000000);
            bg.setStroke(Math.max(1, Math.round(1.2f * d)), (accent & 0x00FFFFFF) | 0xAA000000);
            btn.setTextColor(0xFFF2F7FB);
        } else {
            bg.setColor(0x20152236);
            bg.setStroke(Math.max(1, Math.round(d)), 0x44B4C8DE);
            btn.setTextColor(0xFFE2ECF7);
        }
        btn.setBackground(bg);
    }

    private Bitmap decodeRaw(int resId) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(getResources(), resId, o);
    }

    private void updateStatus() {
        if (statusLine == null || retro == null) return;
        int accent = retro.activeThemeAccent();
        if (silkBackdrop != null) {
            silkBackdrop.setDaylightMode(retro.isDaylightBackdrop());
            silkBackdrop.setAccentColor(accent);
            silkBackdrop.setPaused(!retro.isBackdropEnabled());
        }
        if (eyebrowView != null) eyebrowView.setTextColor(accent);
        if (openLibraryBtn != null) applyPillStyle(openLibraryBtn, true, openLibraryBtn.isFocused(), getResources().getDisplayMetrics().density);
        String last = retro.lastPlayedTitle();
        statusLine.setVisibility(View.VISIBLE);
        if (last != null && !last.isEmpty()) {
            statusLine.setText("Last played  ·  " + RetroStationUI.cleanDisplayTitle(last));
        } else {
            statusLine.setText("No games bundled · Add your ROM folder or upload via QR Gamepad");
        }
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

    @Override protected void onResume() {
        super.onResume();
        applyImmersiveFullscreen();
        if (silkBackdrop != null) silkBackdrop.setPaused(retro != null && !retro.isBackdropEnabled());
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
        if (silkBackdrop != null) silkBackdrop.setPaused(true);
        if (retro != null) retro.pause();
        super.onPause();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (retro != null) retro.result(requestCode, resultCode, data);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (retro != null && level >= TRIM_MEMORY_RUNNING_LOW) {
            retro.trimMemory();
        }
    }

    @Override protected void onDestroy() {
        if (silkBackdrop != null) {
            silkBackdrop.setPaused(true);
            silkBackdrop = null;
        }
        if (retro != null) {
            retro.close();
            retro = null;
        }
        super.onDestroy();
    }
}
