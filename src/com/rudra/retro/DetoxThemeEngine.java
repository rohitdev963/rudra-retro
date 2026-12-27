package com.rudra.retro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;

/** Unified global accent theme across Home, Gaming, Retro, Dialogs and Phone Companion Web UI. */
final class DetoxThemeEngine {
    static final String[] NAMES = {
            "Crimson Rose",
            "Cyber Cyan",
            "Emerald Mint",
            "Royal Indigo",
            "Amber Gold",
            "OLED Minimal"
    };
    static final int[] ACCENTS = {
            0xFFF43F5E,
            0xFF4FD6E7,
            0xFF34D399,
            0xFF818CF8,
            0xFFF59E0B,
            0xFFE2E8F0
    };
    private static final String[] HEX_MAIN = {"#f43f5e", "#4fd6e7", "#34d399", "#818cf8", "#f59e0b", "#e2e8f0"};
    private static final String[] HEX_DARK = {"#be123c", "#0891b2", "#059669", "#4f46e5", "#d97706", "#64748b"};
    private static final String[] HEX_LIGHT = {"#fda4af", "#a5f3fc", "#6ee7b7", "#c7d2fe", "#fde68a", "#f1f5f9"};
    private static final String[] HEX_DARKER = {"#9f1239", "#0e7490", "#047857", "#3730a3", "#b45309", "#334155"};
    private static final String[] HEX_WARM = {"#fb923c", "#38bdf8", "#2dd4bf", "#a78bfa", "#fb923c", "#94a3b8"};
    private static final String[] HEX_BG = {"#0b0709", "#060d14", "#06110e", "#080914", "#110c05", "#07090e"};
    private static final String[] RGB_MAIN = {"244,63,94", "79,214,231", "52,211,153", "129,140,248", "245,158,11", "226,232,240"};
    private static final String[] RGB_DEEP = {"225,29,72", "8,145,178", "5,150,105", "79,70,229", "217,119,6", "100,116,139"};
    private static final String[] RGB_DARKER = {"159,18,57", "14,116,144", "4,120,87", "55,48,163", "180,83,9", "51,65,85"};
    private static final String[] RGB_WARM = {"251,146,60", "56,189,248", "45,212,191", "167,139,250", "251,146,60", "148,163,184"};

    private static final String KEY_THEME = "detoxGlobalTheme";
    private static final Object HTML_CACHE_LOCK = new Object();
    private static byte[] cachedRawSource;
    private static int cachedRawLength;
    private static int cachedRawHash;
    private static final byte[][] CACHED_THEMED_HTML = new byte[NAMES.length][];

    private DetoxThemeEngine() {}

    static int presetIndex(Context context) {
        if (context == null) return 0;
        SharedPreferences prefs = context.getSharedPreferences("config", 0);
        int idx = prefs.getInt(KEY_THEME, 0);
        return Math.max(0, Math.min(NAMES.length - 1, idx));
    }

    static void setPreset(Context context, int index) {
        if (context == null) return;
        int clamped = Math.max(0, Math.min(NAMES.length - 1, index));
        context.getSharedPreferences("config", 0).edit()
                .putInt(KEY_THEME, clamped)
                .putBoolean("detoxGlobalThemeActive", true)
                .putString("homePremiumTheme", "classic")
                .apply();
    }

    static int accent(Context context) {
        return ACCENTS[presetIndex(context)];
    }

    static byte[] themeCompanionHtml(Context context, byte[] rawHtml) {
        int idx = presetIndex(context);
        if (idx == 0 || rawHtml == null) return rawHtml;
        int len = rawHtml.length;
        int hash = java.util.Arrays.hashCode(rawHtml);
        synchronized (HTML_CACHE_LOCK) {
            if (cachedRawSource != rawHtml && (cachedRawLength != len || cachedRawHash != hash)) {
                java.util.Arrays.fill(CACHED_THEMED_HTML, null);
                cachedRawSource = rawHtml;
                cachedRawLength = len;
                cachedRawHash = hash;
            }
            if (CACHED_THEMED_HTML[idx] != null) return CACHED_THEMED_HTML[idx];
            String html = new String(rawHtml, StandardCharsets.UTF_8);
            html = html.replace("#f43f5e", HEX_MAIN[idx])
                    .replace("#e11d48", HEX_DARK[idx])
                    .replace("#be123c", HEX_DARK[idx])
                    .replace("#fda4af", HEX_LIGHT[idx])
                    .replace("#9f1239", HEX_DARKER[idx])
                    .replace("#fb923c", HEX_WARM[idx])
                    .replace("#0b0709", HEX_BG[idx])
                    .replace("244,63,94", RGB_MAIN[idx])
                    .replace("225,29,72", RGB_DEEP[idx])
                    .replace("159,18,57", RGB_DARKER[idx])
                    .replace("251,146,60", RGB_WARM[idx]);
            byte[] themed = html.getBytes(StandardCharsets.UTF_8);
            CACHED_THEMED_HTML[idx] = themed;
            return themed;
        }
    }

    static AlertDialog showThemePicker(Activity activity, Runnable onChanged) {
        return showThemePicker(activity, onChanged, null);
    }

    static AlertDialog showThemePicker(Activity activity, Runnable onChanged, Runnable onBack) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        int current = presetIndex(activity);
        String[] labels = new String[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) {
            labels[i] = (i == current ? "●  " : "○  ") + NAMES[i];
        }
        AlertDialog dialog = DetoxDialogStyle.builder(activity, onBack)
                .setTitle("Rudra Global Theme")
                .setItems(labels, (d, which) -> {
                    setPreset(activity, which);
                    if (onChanged != null) onChanged.run();
                })
                .setNegativeButton(onBack != null ? "Back" : "Close", (d, w) -> {
                    if (onBack != null) onBack.run();
                })
                .create();
        dialog.show();
        return dialog;
    }
}
