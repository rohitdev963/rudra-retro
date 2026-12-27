package com.rudra.retro;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;

/** Lightweight standalone RAM, network, and Retro launch-safety helper for Rudra Retro TV. */
final class DetoxSmartEngine {
    private static final String PREFS = "rudra_retro_smart";
    private static volatile Boolean cachedLowRam;

    static boolean isLowRamDevice(Context context) {
        Boolean cached = cachedLowRam;
        if (cached != null) return cached;
        boolean low = false;
        try {
            ActivityManager am = context == null ? null
                    : (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                if (Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice()) {
                    low = true;
                } else {
                    ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    low = (Build.VERSION.SDK_INT >= 16 && mi.totalMem > 0L && mi.totalMem <= 1700L * 1024L * 1024L);
                }
            }
        } catch (RuntimeException ignored) {}
        cachedLowRam = low;
        return low;
    }

    static boolean shouldAutoReduceMotion(Context context) {
        return isLowRamDevice(context);
    }

    static long availableRamMb(Context context) {
        try {
            ActivityManager am = context == null ? null
                    : (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return -1L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem / (1024L * 1024L);
        } catch (RuntimeException ignored) {
            return -1L;
        }
    }

    static boolean isNetworkOnline(Context context) {
        try {
            ConnectivityManager cm = context == null ? null
                    : (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            if (Build.VERSION.SDK_INT >= 23) {
                Network net = cm.getActiveNetwork();
                if (net == null) return false;
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
            @SuppressWarnings("deprecation")
            NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    static boolean recordRetroLaunchStart(Context context, String gameId) {
        if (context == null || gameId == null) return false;
        SharedPreferences p = context.getSharedPreferences(PREFS, 0);
        int strikes = p.getInt("strikes_" + gameId, 0) + 1;
        p.edit().putInt("strikes_" + gameId, strikes).apply();
        return strikes >= 2;
    }

    static void recordRetroCleanExit(Context context, String gameId) {
        if (context == null || gameId == null) return;
        context.getSharedPreferences(PREFS, 0).edit().remove("strikes_" + gameId).apply();
    }

    static void recordLastContext(Context context, String mode, String label) {
        if (context == null) return;
        context.getSharedPreferences(PREFS, 0).edit()
                .putString("lastMode", mode == null ? "" : mode)
                .putString("lastLabel", label == null ? "" : label)
                .apply();
    }

    private DetoxSmartEngine() {}
}
