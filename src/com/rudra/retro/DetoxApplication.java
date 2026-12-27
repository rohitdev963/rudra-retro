package com.rudra.retro;

import android.app.Application;
import android.os.Build;
import android.os.SystemClock;

/** Standalone Application for Rudra Retro TV: initializes cross-process gamepad IPC and crash guard. */
public final class DetoxApplication extends Application {
    private static final long CRASH_WINDOW_MS = 120000L;
    private static final long BLOCK_DURATION_MS = 300000L;
    private static final long BOOT_EPOCH_TOLERANCE_MS = 120000L;
    private static volatile Boolean cachedRetroProcess;

    private static boolean isUserUnlocked(android.content.Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < 24) return true;
        try {
            android.os.UserManager users = (android.os.UserManager) context.getSystemService(android.content.Context.USER_SERVICE);
            return users == null || users.isUserUnlocked();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static boolean isRetroProcess() {
        Boolean cached = cachedRetroProcess;
        if (cached != null) return cached;
        boolean retro;
        if (Build.VERSION.SDK_INT >= 28) {
            String name = Application.getProcessName();
            retro = name != null && name.endsWith(":retro");
        } else {
            retro = readCmdlineProcessName().endsWith(":retro");
        }
        cachedRetroProcess = retro;
        return retro;
    }

    private static String readCmdlineProcessName() {
        byte[] buf = new byte[128];
        try (java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline")) {
            int n = in.read(buf);
            if (n <= 0) return "";
            int end = 0;
            while (end < n && buf[end] != 0) end++;
            return new String(buf, 0, end, java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        RetroInputIpc.init(this);
        if (isRetroProcess()) return;
        RetroInputIpc.ensureMainListener();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            if (isUserUnlocked(this)) {
                try {
                    android.content.SharedPreferences p = getSharedPreferences("recovery", 0);
                    long now = SystemClock.elapsedRealtime();
                    long epoch = System.currentTimeMillis() - now;
                    long last = p.getLong("lastCrash", 0L);
                    boolean sameBoot = Math.abs(epoch - p.getLong("bootEpoch", epoch)) < BOOT_EPOCH_TOLERANCE_MS;
                    long elapsed = now - last;
                    int count = (sameBoot && last > 0L && elapsed >= 0L && elapsed < CRASH_WINDOW_MS)
                            ? p.getInt("crashes", 0) + 1 : 1;
                    p.edit().putInt("crashes", count).putLong("lastCrash", now).putLong("bootEpoch", epoch).commit();
                } catch (RuntimeException ignored) { }
            }
            if (previous != null) previous.uncaughtException(thread, error);
            else android.os.Process.killProcess(android.os.Process.myPid());
        });
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (isRetroProcess()) return;
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_LOW
                || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            RetroStationUI.trimStaticCaches();
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        if (isRetroProcess()) return;
        RetroStationUI.trimStaticCaches();
    }

    static boolean blocked(android.content.Context c) {
        if (isRetroProcess() || !isUserUnlocked(c)) return false;
        try {
            android.content.SharedPreferences p = c.getSharedPreferences("recovery", 0);
            if (p.getInt("crashes", 0) < 3) return false;
            long now = SystemClock.elapsedRealtime();
            long epoch = System.currentTimeMillis() - now;
            boolean sameBoot = Math.abs(epoch - p.getLong("bootEpoch", epoch)) < BOOT_EPOCH_TOLERANCE_MS;
            long elapsed = now - p.getLong("lastCrash", 0L);
            if (sameBoot && elapsed >= 0L && elapsed < BLOCK_DURATION_MS) return true;
            p.edit().putInt("crashes", 0).putLong("bootEpoch", epoch).apply();
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
