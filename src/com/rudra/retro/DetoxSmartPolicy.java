package com.rudra.retro;

/**
 * Pure, zero-Android policy rules for Detox's offline invisible intelligence.
 * No network, no chatbot, deterministic decisions safe for low-RAM TVs.
 */
final class DetoxSmartPolicy {
    static final long LOW_RAM_THRESHOLD_MB = 320L;
    static final long VIDEO_LOW_RAM_THRESHOLD_MB = 480L;
    static final int HIGH_JANK_DROPPED_PERCENT = 28;
    static final long AUTO_CLEAN_MIN_BYTES = 512L * 1024L * 1024L;
    static final long AUTO_CLEAN_COOLDOWN_MS = 6L * 60L * 60L * 1000L;
    static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;
    static final int MAX_HABIT_ENTRIES = 60;
    static final int MAX_SUGGESTED_APPS = 4;
    static final long BEDTIME_IDLE_MS = 45L * 60L * 1000L;
    static final int RETRO_SAFE_MODE_FAILS = 2;

    /** Perceptual luminance [0..255] of an ARGB color. */
    static int colorLuminance(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
    }

    /** Wallpaper Readability Guard: adds extra protective scrim only for bright wallpapers. */
    static float readabilityScrimAlpha(int wallpaperAccentArgb, boolean enabled) {
        if (!enabled) return 0f;
        int lum = colorLuminance(wallpaperAccentArgb);
        if (lum < 145) return 0f;
        float t = Math.min(1f, (lum - 145f) / 110f);
        return 0.14f + 0.18f * t;
    }

    /** Combined Night Harmony + Readability tint alpha capped safely so artwork stays vivid. */
    static float combinedOverlayAlpha(int hour24, int wallpaperAccentArgb, boolean nightEnabled, boolean readabilityEnabled) {
        float night = nightDimAlpha(hour24, nightEnabled);
        float read = readabilityScrimAlpha(wallpaperAccentArgb, readabilityEnabled);
        return Math.min(0.42f, Math.max(night, read) + Math.min(night, read) * 0.35f);
    }

    /** Live dropped-frame percentage from frame sampler counters. */
    static int droppedPercent(long frames, long slowIntervals) {
        if (frames <= 0L || slowIntervals <= 0L) return 0;
        return (int) Math.min(100L, Math.round(100.0 * slowIntervals / frames));
    }

    /** Bedtime Auto-Fade: triggers late-night gentle fade-out after extended inactivity. */
    static boolean shouldBedtimeFade(int hour24, int minute, long idleMs, boolean enabled) {
        if (!enabled || idleMs < BEDTIME_IDLE_MS) return false;
        int h = ((hour24 % 24) + 24) % 24;
        return (h > 22) || (h == 22 && minute >= 30) || (h < 5);
    }

    /** Suggest Retro Safe Mode after repeated unexpected exits/crashes for the same game. */
    static boolean shouldOfferRetroSafeMode(int failCount) {
        return failCount >= RETRO_SAFE_MODE_FAILS;
    }

    /** 0 = Morning (5–11), 1 = Afternoon (12–16), 2 = Evening (17–21), 3 = Night (22–4). */
    static int timeBucket(int hour24) {
        int h = ((hour24 % 24) + 24) % 24;
        if (h >= 5 && h < 12) return 0;
        if (h >= 12 && h < 17) return 1;
        if (h >= 17 && h < 22) return 2;
        return 3;
    }

    static String bucketName(int bucket) {
        switch (bucket) {
            case 0: return "Morning";
            case 1: return "Afternoon";
            case 2: return "Evening";
            default: return "Night";
        }
    }

    /** Adaptive Performance Guard: step down heavy overlays when RAM or frame health degrades. */
    static boolean shouldStepDownMotion(long availRamMb, boolean lowMemoryFlag,
                                        int droppedPercent, boolean videoActive) {
        if (lowMemoryFlag) return true;
        if (availRamMb > 0L && availRamMb <= LOW_RAM_THRESHOLD_MB) return true;
        if (droppedPercent >= HIGH_JANK_DROPPED_PERCENT) return true;
        return videoActive && availRamMb > 0L && availRamMb <= VIDEO_LOW_RAM_THRESHOLD_MB;
    }

    /** Subtle eye-friendly Night Harmony tint alpha (0 = daylight, 0.22 = late night). */
    static float nightDimAlpha(int hour24, boolean enabled) {
        if (!enabled) return 0f;
        int h = ((hour24 % 24) + 24) % 24;
        if (h >= 22 || h < 5) return 0.22f;
        if (h >= 20 || h < 6) return 0.10f;
        return 0f;
    }

    /** Self-Care Storage: auto-clean only when cache is large and cooldown has elapsed. */
    static boolean shouldAutoCleanCache(long cacheBytes, long lastCleanAtMs, long nowMs, boolean gameActive) {
        if (gameActive || cacheBytes < AUTO_CLEAN_MIN_BYTES) return false;
        if (lastCleanAtMs <= 0L || nowMs < lastCleanAtMs) return true;
        return nowMs - lastCleanAtMs >= AUTO_CLEAN_COOLDOWN_MS;
    }

    /** Time-of-day habit relevance score combining bucket affinity, frequency, and recency. */
    static int scoreHabit(int bucketHits, int totalHits, long lastOpenMs, long nowMs) {
        int base = Math.max(0, bucketHits) * 4 + Math.max(0, totalHits);
        if (lastOpenMs <= 0L || nowMs < lastOpenMs) return base;
        long ageMs = nowMs - lastOpenMs;
        int recency = ageMs < ONE_DAY_MS ? 4 : ageMs < (3L * ONE_DAY_MS) ? 2 : ageMs < (7L * ONE_DAY_MS) ? 1 : 0;
        return base + recency;
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) return String.format(java.util.Locale.ROOT, "%.2f GB", mb / 1024.0);
        if (mb >= 10.0) return String.format(java.util.Locale.ROOT, "%.0f MB", mb);
        return String.format(java.util.Locale.ROOT, "%.1f MB", mb);
    }

    private DetoxSmartPolicy() {}
}
