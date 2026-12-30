package com.rudra.retro;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.UserManager;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Lightweight, 100% offline health watchdog for Rudra's Retro Station.
 * Tracks ROM launch reliability, per-console failures, scan latency, artwork errors,
 * and low-RAM pressure trims without any background threads.
 * Uses isolated "retro_watchdog" prefs so launcher backup/restore never corrupts metrics.
 */
final class RetroStationWatchdog {
    private static final String PREFS = "retro_watchdog";
    private static final String KEY_LAUNCH_ATTEMPTS = "launchAttempts";
    private static final String KEY_LAUNCH_FAILS = "launchFails";
    private static final String KEY_LAST_PLATFORM = "lastPlatform";
    private static final String KEY_LAST_GAME = "lastGame";
    private static final String KEY_LAST_SCAN_MS = "lastScanMs";
    private static final String KEY_LAST_SCAN_COUNT = "lastScanCount";
    private static final String KEY_ART_FAILS = "artFails";
    private static final String KEY_LOW_RAM_TRIMS = "lowRamTrims";
    private static final String KEY_LAST_AVAIL_MB = "lastAvailMb";
    private static final String KEY_LAST_ERROR = "lastError";
    private static final String KEY_LAST_RECOVERY = "lastRecovery";

    private static final long LOW_AVAIL_RAM_MB = 180L;
    private static final Object LOCK = new Object();
    private static String lastStatus = "HEALTHY";

    private RetroStationWatchdog() {}

    private static boolean isUnlocked(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < 24) return true;
        try {
            UserManager users = (UserManager) context.getSystemService(Context.USER_SERVICE);
            return users == null || users.isUserUnlocked();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static long availableRamMb(Context context) {
        if (context == null) return -1L;
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return -1L;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return Math.max(0L, info.availMem / (1024L * 1024L));
        } catch (RuntimeException ignored) {
            return -1L;
        }
    }

    static boolean isLowRamPressure(Context context) {
        if (DetoxSmartEngine.isLowRamDevice(context)) return true;
        long avail = availableRamMb(context);
        return avail > 0L && avail < LOW_AVAIL_RAM_MB;
    }

    private static String platformKey(String platform) {
        String clean = platform == null || platform.trim().isEmpty() ? "unknown"
                : platform.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        return "fail_" + clean;
    }

    static void recordLaunchAttempt(Context context, String platform, String title) {
        long avail = availableRamMb(context);
        synchronized (LOCK) {
            lastStatus = (avail > 0L && avail < LOW_AVAIL_RAM_MB) ? "PRESSURED" : "HEALTHY";
        }
        if (!isUnlocked(context)) return;
        try {
            SharedPreferences p = prefs(context);
            SharedPreferences.Editor ed = p.edit()
                    .putInt(KEY_LAUNCH_ATTEMPTS, p.getInt(KEY_LAUNCH_ATTEMPTS, 0) + 1)
                    .putString(KEY_LAST_PLATFORM, platform == null ? "—" : platform)
                    .putString(KEY_LAST_GAME, title == null ? "—" : title);
            if (avail >= 0L) ed.putLong(KEY_LAST_AVAIL_MB, avail);
            ed.apply();
        } catch (RuntimeException ignored) {}
    }

    static void recordLaunchFailure(Context context, String platform, String reason) {
        synchronized (LOCK) {
            lastStatus = "DEGRADED";
        }
        if (!isUnlocked(context)) return;
        try {
            SharedPreferences p = prefs(context);
            String pKey = platformKey(platform);
            p.edit()
                    .putInt(KEY_LAUNCH_FAILS, p.getInt(KEY_LAUNCH_FAILS, 0) + 1)
                    .putInt(pKey, p.getInt(pKey, 0) + 1)
                    .putString(KEY_LAST_ERROR, reason == null || reason.trim().isEmpty() ? "Launch failed" : reason.trim())
                    .apply();
        } catch (RuntimeException ignored) {}
    }

    static boolean shouldSuggestSafeMode(Context context, String platform) {
        if (isLowRamPressure(context)) return true;
        if (!isUnlocked(context)) return false;
        try {
            return prefs(context).getInt(platformKey(platform), 0) >= 2;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static void recordScan(Context context, long durationMs, int gameCount) {
        if (!isUnlocked(context)) return;
        try {
            prefs(context).edit()
                    .putLong(KEY_LAST_SCAN_MS, Math.max(0L, durationMs))
                    .putInt(KEY_LAST_SCAN_COUNT, Math.max(0, gameCount))
                    .apply();
        } catch (RuntimeException ignored) {}
    }

    static void recordArtworkFailure(Context context) {
        if (!isUnlocked(context)) return;
        try {
            SharedPreferences p = prefs(context);
            p.edit().putInt(KEY_ART_FAILS, p.getInt(KEY_ART_FAILS, 0) + 1).apply();
        } catch (RuntimeException ignored) {}
    }

    static void recordLowRamTrim(Context context, String action) {
        long avail = availableRamMb(context);
        synchronized (LOCK) {
            lastStatus = "PRESSURED";
        }
        if (!isUnlocked(context)) return;
        try {
            SharedPreferences p = prefs(context);
            SharedPreferences.Editor ed = p.edit()
                    .putInt(KEY_LOW_RAM_TRIMS, p.getInt(KEY_LOW_RAM_TRIMS, 0) + 1)
                    .putString(KEY_LAST_RECOVERY, action == null ? "Trimmed artwork cache" : action);
            if (avail >= 0L) ed.putLong(KEY_LAST_AVAIL_MB, avail);
            ed.apply();
        } catch (RuntimeException ignored) {}
    }

    static String healthBadge(Context context) {
        if (context != null) {
            long avail = availableRamMb(context);
            if (avail > 0L && avail < LOW_AVAIL_RAM_MB) return "PRESSURED";
        }
        synchronized (LOCK) {
            return lastStatus;
        }
    }

    static void reset(Context context) {
        synchronized (LOCK) {
            lastStatus = "HEALTHY";
        }
        if (!isUnlocked(context)) return;
        try {
            prefs(context).edit().clear().apply();
        } catch (RuntimeException ignored) {}
    }

    /** Offline Rudra glass diagnostics card for Retro Station runtime health. */
    static AlertDialog showDiagnosticsDialog(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        float d = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(18 * d);
        SharedPreferences p = prefs(activity);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad, pad, Math.round(10 * d));

        String verText = "v1.4.1";
        try {
            String vn = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            if (vn != null && !vn.isEmpty()) verText = "v" + vn;
        } catch (Exception ignored) {}
        boolean allowMotion = !DetoxSmartEngine.isLowRamDevice(activity)
                && (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled());
        BrandRevealCardView brandCard = new BrandRevealCardView(activity, verText, "DIAGNOSTICS · CONSOLE OS", allowMotion);
        LinearLayout.LayoutParams bcLp = new LinearLayout.LayoutParams(-1, Math.round(140 * d));
        bcLp.bottomMargin = Math.round(14 * d);
        body.addView(brandCard, bcLp);

        String badge = healthBadge(activity);
        int badgeColor = "HEALTHY".equals(badge) ? 0xFF48F0C8
                : "PRESSURED".equals(badge) ? 0xFFFACC15
                : 0xFFFB7185;

        TextView statusTv = new TextView(activity);
        statusTv.setText("● " + badge);
        statusTv.setTextColor(badgeColor);
        statusTv.setTextSize(13f);
        statusTv.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor((badgeColor & 0x00FFFFFF) | 0x22000000);
        pillBg.setCornerRadius(999f);
        pillBg.setStroke(Math.max(1, Math.round(d)), (badgeColor & 0x00FFFFFF) | 0x88000000);
        statusTv.setBackground(pillBg);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
        stLp.bottomMargin = Math.round(12 * d);
        body.addView(statusTv, stLp);

        int launches = p.getInt(KEY_LAUNCH_ATTEMPTS, 0);
        int fails = p.getInt(KEY_LAUNCH_FAILS, 0);
        int ok = Math.max(0, launches - fails);
        long availMb = availableRamMb(activity);
        long scanMs = p.getLong(KEY_LAST_SCAN_MS, 0L);
        String[][] rows = {
                {"Available RAM now", availMb >= 0 ? availMb + " MB" : "—"},
                {"ROM launch OK", launches > 0 ? (ok + " / " + launches + " (" + Math.round(ok * 100f / launches) + "%)") : "No launches yet"},
                {"Last platform / game", p.getString(KEY_LAST_PLATFORM, "—") + " · " + p.getString(KEY_LAST_GAME, "—")},
                {"Last library scan", scanMs > 0 ? (scanMs + " ms (" + p.getInt(KEY_LAST_SCAN_COUNT, 0) + " ROMs)") : "—"},
                {"Artwork fetch errors", String.valueOf(p.getInt(KEY_ART_FAILS, 0))},
                {"Low-RAM cache trims", String.valueOf(p.getInt(KEY_LOW_RAM_TRIMS, 0))},
                {"Last error", p.getString(KEY_LAST_ERROR, "None")},
                {"Last recovery", p.getString(KEY_LAST_RECOVERY, "None")}
        };
        for (String[] row : rows) {
            LinearLayout line = new LinearLayout(activity);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, Math.round(5 * d), 0, Math.round(5 * d));
            TextView k = new TextView(activity);
            k.setText(row[0]);
            k.setTextColor(0xB8CFE2F2);
            k.setTextSize(13f);
            TextView v = new TextView(activity);
            v.setText(row[1]);
            v.setTextColor(Color.WHITE);
            v.setTextSize(13f);
            v.setGravity(Gravity.END);
            v.setMaxLines(2);
            line.addView(k, new LinearLayout.LayoutParams(0, -2, 1f));
            line.addView(v, new LinearLayout.LayoutParams(-2, -2));
            body.addView(line);
        }
        scroll.addView(body);

        AlertDialog dlog = DetoxDialogStyle.builder(activity)
                .setTitle("Retro Station Watchdog")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .setNeutralButton("Reset Stats", (dlg, which) -> {
                    reset(activity);
                    Toast.makeText(activity, "Retro watchdog stats reset", Toast.LENGTH_SHORT).show();
                })
                .create();
        dlog.show();
        return dlog;
    }
}
