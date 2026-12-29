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
    private TextView topStatusChip;
    private TextView openLibraryBtn;
    private View logoHalo;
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
        boolean isTv = getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        final int basePadH = Math.round((isPortrait ? 22 : 34) * d);
        final int basePadTop = Math.round((isPortrait ? 22 : 18) * d);
        final int basePadBottom = Math.round((isPortrait ? 24 : 18) * d);

        // Top architectural bar: live status dot chip + quiet version pill
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(basePadH, basePadTop, basePadH, 0);

        TextView statusChip = new TextView(this);
        statusChip.setText("●  Ready");
        statusChip.setTextColor(0xFFD6E0EC);
        statusChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        statusChip.setSingleLine(true);
        statusChip.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
        GradientDrawable scBg = new GradientDrawable();
        scBg.setCornerRadius(999f * d);
        scBg.setColor(0xB0141822);
        scBg.setStroke(Math.max(1, Math.round(d)), 0x2AFFFFFF);
        statusChip.setBackground(scBg);
        topStatusChip = statusChip;
        topBar.addView(statusChip, new LinearLayout.LayoutParams(-2, -2));

        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        String verLabel = "v1.3.4";
        try {
            String vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (vn != null && !vn.isEmpty()) verLabel = "v" + vn;
        } catch (Exception ignored) {}
        TextView verPill = new TextView(this);
        verPill.setText(verLabel);
        verPill.setTextColor(0xA8C8D4E4);
        verPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        verPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        verPill.setPadding(Math.round(10 * d), Math.round(5 * d), Math.round(10 * d), Math.round(5 * d));
        GradientDrawable vpBg = new GradientDrawable();
        vpBg.setCornerRadius(999f * d);
        vpBg.setColor(0x90141822);
        vpBg.setStroke(Math.max(1, Math.round(d)), 0x20FFFFFF);
        verPill.setBackground(vpBg);
        topBar.addView(verPill, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(basePadH, 0, basePadH, Math.round((isPortrait ? 18 : 8) * d));

        // Option 3 Rudra brand lockup with subtle harmonizing ambient halo behind cyan R mark
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        int markId = getResources().getIdentifier("detox_brand_mark", "drawable", getPackageName());
        if (markId != 0) {
            FrameLayout markWrap = new FrameLayout(this);
            View halo = new View(this);
            halo.setBackground(makeLogoHalo(themeAccent));
            logoHalo = halo;
            markWrap.addView(halo, new FrameLayout.LayoutParams(Math.round(78 * d), Math.round(78 * d), Gravity.CENTER));
            ImageView mark = new ImageView(this);
            mark.setImageBitmap(decodeRaw(markId));
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            markWrap.addView(mark, new FrameLayout.LayoutParams(Math.round(50 * d), Math.round(50 * d), Gravity.CENTER));
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(Math.round(64 * d), Math.round(64 * d));
            mp.rightMargin = Math.round(10 * d);
            brand.addView(markWrap, mp);
        }
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = new TextView(this);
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
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(Math.round(192 * d), Math.round(42 * d));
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
        statusLine.setTextColor(0xB8C4D4E6);
        statusLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusLine.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = Math.round(10 * d);
        sp.bottomMargin = Math.round(28 * d);
        center.addView(statusLine, sp);

        TextView openBtn = makePill("Open Library", true, isPortrait, LandingIcon.ICON_GRID, d, () -> { if (retro != null) retro.open(); });
        openLibraryBtn = openBtn;
        TextView padBtn = makePill("QR Gamepad", false, isPortrait, LandingIcon.ICON_PAD, d, () -> { if (retro != null) retro.pairPhones(); });
        TextView settingsBtn = makePill("Settings", false, isPortrait, LandingIcon.ICON_GEAR, d, () -> { if (retro != null) retro.settings(); });
        TextView diagBtn = makePill("Diagnostics", false, isPortrait, LandingIcon.ICON_DIAG, d, () -> RetroStationWatchdog.showDiagnosticsDialog(this));

        if (isPortrait) {
            LinearLayout gridWrap = new LinearLayout(this);
            gridWrap.setOrientation(LinearLayout.VERTICAL);
            gridWrap.setGravity(Gravity.CENTER_HORIZONTAL);
            int gap = Math.round(12 * d);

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

        // Bottom pinned console footer
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomBar.setPadding(basePadH, 0, basePadH, basePadBottom);

        View footLine = new View(this);
        footLine.setBackgroundColor(0x1CFFFFFF);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
        flLp.bottomMargin = Math.round(12 * d);
        bottomBar.addView(footLine, flLp);

        TextView foot = new TextView(this);
        foot.setText("NES · SNES · N64 · NDS · GB/GBA · Genesis · Dreamcast · PS1 · PS2 · PSP · Arcade");
        foot.setTextColor(0xB4C4D4E6);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 10f : 10.5f);
        foot.setLetterSpacing(0.03f);
        foot.setGravity(Gravity.CENTER);
        bottomBar.addView(foot, new LinearLayout.LayoutParams(-1, -2));

        TextView byo = new TextView(this);
        byo.setText("BYO ROMs · Zero games bundled");
        byo.setTextColor(0x709FB2C8);
        byo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        byo.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams byoLp = new LinearLayout.LayoutParams(-2, -2);
        byoLp.topMargin = Math.round(4 * d);
        bottomBar.addView(byo, byoLp);

        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(center, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 28 && insets != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                int l = cutout != null ? cutout.getSafeInsetLeft() : 0;
                int t = cutout != null ? cutout.getSafeInsetTop() : 0;
                int r = cutout != null ? cutout.getSafeInsetRight() : 0;
                int b = cutout != null ? cutout.getSafeInsetBottom() : 0;
                topBar.setPadding(basePadH + l, basePadTop + t, basePadH + r, 0);
                center.setPadding(basePadH + l, 0, basePadH + r, Math.round((isPortrait ? 18 : 8) * d));
                bottomBar.setPadding(basePadH + l, 0, basePadH + r, basePadBottom + b);
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 20) root.requestApplyInsets();
        if (isTv) openBtn.requestFocus();
        return root;
    }

    private GradientDrawable makeLogoHalo(int accent) {
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(Math.round(38 * getResources().getDisplayMetrics().density));
        g.setColors(new int[]{(accent & 0x00FFFFFF) | 0x38000000, 0x1A22D3EE, 0x00000000});
        return g;
    }

    private TextView makePill(String label, boolean primary, boolean compactPad, int iconKind, float d, Runnable onClick) {
        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTag(iconKind);
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setGravity(Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setMinHeight(Math.round(48 * d));
        int padH = Math.round((compactPad ? 14 : 20) * d);
        btn.setPadding(padH, Math.round(12 * d), padH, Math.round(12 * d));
        btn.setCompoundDrawablePadding(Math.round(7 * d));
        if (primary) btn.setElevation(Math.round(8 * d));
        applyPillStyle(btn, primary, false, d);
        btn.setOnFocusChangeListener((v, focused) -> {
            applyPillStyle(btn, primary, focused, d);
            v.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f).setDuration(120L).start();
        });
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private void applyPillStyle(TextView btn, boolean primary, boolean focused, float d) {
        int accent = retro != null ? retro.activeThemeAccent() : RetroStationUI.retroAccentColor(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(999f * d);
        int textColor;
        if (focused) {
            bg.setColor(accent);
            bg.setStroke(Math.max(1, Math.round(2 * d)), 0xFFFFFFFF);
            textColor = 0xFF061018;
        } else if (primary) {
            bg.setColor(accent);
            bg.setStroke(Math.max(1, Math.round(1f * d)), 0x55FFFFFF);
            textColor = 0xFF0A0D12;
        } else {
            bg.setColor(0xC2141822);
            bg.setStroke(Math.max(1, Math.round(d)), 0x30FFFFFF);
            textColor = 0xFFEBF2FA;
        }
        btn.setTextColor(textColor);
        btn.setBackground(bg);
        Object tag = btn.getTag();
        if (tag instanceof Integer) {
            LandingIcon ic = new LandingIcon((Integer) tag, primary || focused ? textColor : (accent & 0x00FFFFFF) | 0xD8000000, d);
            int sz = Math.round(16 * d);
            ic.setBounds(0, 0, sz, sz);
            btn.setCompoundDrawables(ic, null, null, null);
        }
    }

    private static final class LandingIcon extends android.graphics.drawable.Drawable {
        static final int ICON_GRID = 1, ICON_PAD = 2, ICON_GEAR = 3, ICON_DIAG = 4;
        private final int kind, color;
        private final float d;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rf = new android.graphics.RectF();
        private final android.graphics.Path path = new android.graphics.Path();
        LandingIcon(int kind, int color, float density) {
            this.kind = kind; this.color = color; this.d = Math.max(0.5f, density);
            p.setColor(color); p.setStrokeCap(android.graphics.Paint.Cap.ROUND); p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }
        @Override public int getIntrinsicWidth() { return Math.round(16 * d); }
        @Override public int getIntrinsicHeight() { return Math.round(16 * d); }
        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds(); if (b.isEmpty()) return;
            float u = Math.min(b.width(), b.height()) / 24f;
            float ox = b.exactCenterX() - 12f * u, oy = b.exactCenterY() - 12f * u;
            p.setColor(color);
            switch (kind) {
                case ICON_GRID:
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    for (float y : new float[]{4f, 13.5f}) for (float x : new float[]{4f, 13.5f}) {
                        rf.set(ox + x * u, oy + y * u, ox + (x + 6.5f) * u, oy + (y + 6.5f) * u);
                        c.drawRoundRect(rf, 1.8f * u, 1.8f * u, p);
                    }
                    break;
                case ICON_PAD:
                    p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    rf.set(ox + 3f * u, oy + 7f * u, ox + 21f * u, oy + 17.5f * u);
                    c.drawRoundRect(rf, 4.8f * u, 4.8f * u, p);
                    c.drawLine(ox + 6.5f * u, oy + 12.2f * u, ox + 10.5f * u, oy + 12.2f * u, p);
                    c.drawLine(ox + 8.5f * u, oy + 10.2f * u, ox + 8.5f * u, oy + 14.2f * u, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(ox + 16f * u, oy + 11f * u, 1.2f * u, p);
                    c.drawCircle(ox + 14f * u, oy + 13.4f * u, 1.2f * u, p);
                    break;
                case ICON_GEAR:
                    p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    c.drawLine(ox + 4f * u, oy + 7.5f * u, ox + 20f * u, oy + 7.5f * u, p);
                    c.drawLine(ox + 4f * u, oy + 12f * u, ox + 20f * u, oy + 12f * u, p);
                    c.drawLine(ox + 4f * u, oy + 16.5f * u, ox + 20f * u, oy + 16.5f * u, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(ox + 15f * u, oy + 7.5f * u, 2.3f * u, p);
                    c.drawCircle(ox + 9f * u, oy + 12f * u, 2.3f * u, p);
                    c.drawCircle(ox + 13.5f * u, oy + 16.5f * u, 2.3f * u, p);
                    break;
                default:
                    p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(2.1f * u);
                    path.reset();
                    path.moveTo(ox + 3f * u, oy + 13f * u);
                    path.lineTo(ox + 7.5f * u, oy + 13f * u);
                    path.lineTo(ox + 10f * u, oy + 6.5f * u);
                    path.lineTo(ox + 14f * u, oy + 18f * u);
                    path.lineTo(ox + 16.5f * u, oy + 13f * u);
                    path.lineTo(ox + 21f * u, oy + 13f * u);
                    c.drawPath(path, p);
                    break;
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); invalidateSelf(); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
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
        if (logoHalo != null) logoHalo.setBackground(makeLogoHalo(accent));
        if (topStatusChip != null) {
            int count = RetroStationUI.cachedGameCount();
            String dot = "●  ";
            String label = count > 0 ? dot + count + (count == 1 ? " game ready" : " games ready") : dot + "Ready";
            android.text.SpannableString chipSp = new android.text.SpannableString(label);
            chipSp.setSpan(new android.text.style.ForegroundColorSpan(accent), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            topStatusChip.setText(chipSp);
        }
        if (openLibraryBtn != null) applyPillStyle(openLibraryBtn, true, openLibraryBtn.isFocused(), getResources().getDisplayMetrics().density);
        String last = retro.lastPlayedTitle();
        statusLine.setVisibility(View.VISIBLE);
        if (last != null && !last.isEmpty()) {
            statusLine.setText("Last played  ·  " + RetroStationUI.cleanDisplayTitle(last));
        } else {
            statusLine.setText("Add your ROM folder or upload via QR Gamepad");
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

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyImmersiveFullscreen();
        setContentView(buildLandingView());
        updateStatus();
        if (retro != null) retro.onConfigurationChanged(newConfig);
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
