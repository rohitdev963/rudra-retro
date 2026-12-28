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
    private XmbSilkWaveView silkBackdrop;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xFF0D0D0F));
            if (Build.VERSION.SDK_INT >= 28) {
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
        updateStatus();
    }

    private View buildLandingView() {
        float d = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0D0D0F);
        XmbSilkWaveView silk = new XmbSilkWaveView(this, true);
        silk.setAccentColor(0xFF48F0C8);
        silkBackdrop = silk;
        root.addView(silk, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(Math.round(32 * d), Math.round(28 * d), Math.round(32 * d), Math.round(28 * d));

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
        eyebrow.setTextColor(0xFF48F0C8);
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

        HorizontalScrollView buttonScroller = new HorizontalScrollView(this);
        buttonScroller.setHorizontalScrollBarEnabled(false);
        buttonScroller.setFillViewport(true);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);

        TextView openBtn = makePill("Open Library", true, d, () -> { if (retro != null) retro.open(); });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(-2, -2);
        b1.rightMargin = Math.round(12 * d);
        buttons.addView(openBtn, b1);

        TextView padBtn = makePill("QR Gamepad", false, d, () -> { if (retro != null) retro.pairPhones(); });
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(-2, -2);
        b2.rightMargin = Math.round(12 * d);
        buttons.addView(padBtn, b2);

        TextView settingsBtn = makePill("Settings", false, d, () -> { if (retro != null) retro.settings(); });
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(-2, -2);
        b3.rightMargin = Math.round(12 * d);
        buttons.addView(settingsBtn, b3);

        TextView diagBtn = makePill("Diagnostics", false, d, () -> RetroStationWatchdog.showDiagnosticsDialog(this));
        buttons.addView(diagBtn);

        buttonScroller.addView(buttons, new HorizontalScrollView.LayoutParams(-1, -2));
        center.addView(buttonScroller, new LinearLayout.LayoutParams(-1, -2));

        TextView foot = new TextView(this);
        foot.setText("BYO ROMs · NES · SNES · N64 · NDS · GB/GBA · Genesis · Saturn · DC · Arcade · PS1/PS2 · PSP · GC/Wii");
        foot.setTextColor(0x70B4C8DE);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, -2);
        fp.topMargin = Math.round(22 * d);
        center.addView(foot, fp);

        root.addView(center, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        final int basePadH = Math.round(32 * d);
        final int basePadV = Math.round(28 * d);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 28 && insets != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                int l = cutout != null ? cutout.getSafeInsetLeft() : 0;
                int t = cutout != null ? cutout.getSafeInsetTop() : 0;
                int r = cutout != null ? cutout.getSafeInsetRight() : 0;
                int b = cutout != null ? cutout.getSafeInsetBottom() : 0;
                center.setPadding(basePadH + l, basePadV + t, basePadH + r, basePadV + b);
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 20) root.requestApplyInsets();
        if (isTv) openBtn.requestFocus();
        return root;
    }

    private TextView makePill(String label, boolean primary, float d, Runnable onClick) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setMinHeight(Math.round(44 * d));
        btn.setPadding(Math.round(22 * d), Math.round(12 * d), Math.round(22 * d), Math.round(12 * d));
        applyPillStyle(btn, primary, false, d);
        btn.setOnFocusChangeListener((v, focused) -> {
            applyPillStyle(btn, primary, focused, d);
            v.animate().scaleX(focused ? 1.05f : 1f).scaleY(focused ? 1.05f : 1f).setDuration(120L).start();
        });
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private void applyPillStyle(TextView btn, boolean primary, boolean focused, float d) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999f * d);
        if (focused) {
            bg.setColor(0xFF48F0C8);
            bg.setStroke(Math.max(1, Math.round(2 * d)), 0xFFFFFFFF);
            btn.setTextColor(0xFF04151C);
        } else if (primary) {
            bg.setColor(0x2E48F0C8);
            bg.setStroke(Math.max(1, Math.round(1.2f * d)), 0xAA48F0C8);
            btn.setTextColor(0xFFE8FFF9);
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
        String last = retro.lastPlayedTitle();
        statusLine.setVisibility(View.VISIBLE);
        if (last != null && !last.isEmpty()) {
            statusLine.setText("Last played  ·  " + RetroStationUI.cleanDisplayTitle(last));
        } else {
            statusLine.setText("No games bundled · Add your ROM folder or upload via QR Gamepad");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (silkBackdrop != null) silkBackdrop.setPaused(false);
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
