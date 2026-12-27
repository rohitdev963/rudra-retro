package com.rudra.retro;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Tracks and bounds temporary Retro staging and download caches in app cacheDir. */
final class RetroCacheManager {
    private static final String[] RETRO_CACHE_DIRS = {
            "retro-ps1-discs",
            "retro-segacd-discs",
            "retro-cue-discs",
            "retro-m3u-discs",
            "retro-roms"
    };
    private static final long GLOBAL_HARD_CAP_BYTES = 3072L * 1024L * 1024L;

    private RetroCacheManager() {}

    static long stagingCacheBytes(Context context) {
        if (context == null) return 0L;
        File cacheDir = context.getCacheDir();
        if (cacheDir == null || !cacheDir.isDirectory()) return 0L;
        long total = 0L;
        for (String name : RETRO_CACHE_DIRS) {
            total += directoryBytes(new File(cacheDir, name));
        }
        total += directoryBytes(new File(cacheDir, "verified-updates"));
        File[] children = cacheDir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (!child.isFile()) continue;
                String name = child.getName();
                if (name.startsWith("phone-video-") || name.startsWith("phone-wallpaper-")
                        || name.startsWith("phone-rom-") || name.startsWith("phone-companion-")) {
                    total += child.length();
                }
            }
        }
        return total;
    }

    static void clearStagingCaches(Context context) {
        if (context == null) return;
        File cacheDir = context.getCacheDir();
        if (cacheDir == null || !cacheDir.isDirectory()) return;
        if (!RetroInputHub.active()) {
            long now = System.currentTimeMillis();
            for (String name : RETRO_CACHE_DIRS) {
                deleteStaleRecursively(new File(cacheDir, name), now, 300_000L);
            }
        }
        PhoneCompanionServer.cleanupOrphanedCache(context);
    }

    private static final class CacheEntry {
        final List<File> targets = new ArrayList<>();
        long lastModified;
    }

    /** Trims oldest entries in Retro disc caches before staging a large image. */
    static void makeRoomForDisc(File cacheRoot, File activeDir, long neededBytes) {
        makeRoomForDisc(cacheRoot, activeDir, null, neededBytes);
    }

    static void makeRoomForDisc(File cacheRoot, File activeDir, String activePrefix, long neededBytes) {
        if (cacheRoot == null || !cacheRoot.isDirectory()) return;
        boolean hasActivePrefix = activePrefix != null && !activePrefix.isEmpty();
        // When no specific active prefix is provided while a game is actively running,
        // skip evicting disc caches to avoid deleting files in use by the running session.
        if (!hasActivePrefix && RetroInputHub.active()) return;
        long total = 0L;
        List<CacheEntry> candidates = new ArrayList<>();
        for (String dirName : RETRO_CACHE_DIRS) {
            File dir = new File(cacheRoot, dirName);
            if (!dir.isDirectory()) continue;
            File[] files = dir.listFiles();
            if (files == null) continue;
            if ("retro-ps1-discs".equals(dirName) || "retro-segacd-discs".equals(dirName)) {
                java.util.Map<String, CacheEntry> ps1Groups = new java.util.HashMap<>();
                for (File file : files) {
                    long len = file.isDirectory() ? directoryBytes(file) : file.length();
                    total += len;
                    String name = file.getName();
                    if (name.startsWith("ps1-cache-") && file.isFile()) {
                        int dot = name.lastIndexOf('.');
                        String prefix = dot > 0 ? name.substring(0, dot) : name;
                        if (hasActivePrefix && activePrefix.equals(prefix)) continue;
                        CacheEntry group = ps1Groups.get(prefix);
                        if (group == null) {
                            group = new CacheEntry();
                            ps1Groups.put(prefix, group);
                            candidates.add(group);
                        }
                        group.targets.add(file);
                        group.lastModified = Math.max(group.lastModified, file.lastModified());
                    } else if (activeDir == null || !dir.equals(activeDir)) {
                        if (hasActivePrefix && name.startsWith(activePrefix)) continue;
                        if (name.startsWith("local-cue-")) continue;
                        CacheEntry entry = new CacheEntry();
                        entry.targets.add(file);
                        entry.lastModified = file.lastModified();
                        candidates.add(entry);
                    }
                }
                continue;
            }
            boolean dirIsActive = activeDir != null && dir.equals(activeDir);
            for (File file : files) {
                if (file.isDirectory()) {
                    long len = directoryBytes(file);
                    total += len;
                    if (!dirIsActive && (activeDir == null || !file.equals(activeDir))) {
                        CacheEntry entry = new CacheEntry();
                        entry.targets.add(file);
                        entry.lastModified = file.lastModified();
                        candidates.add(entry);
                    }
                } else if (file.isFile() && !"retro-roms".equals(dirName)) {
                    long len = file.length();
                    total += len;
                    if (!dirIsActive) {
                        CacheEntry entry = new CacheEntry();
                        entry.targets.add(file);
                        entry.lastModified = file.lastModified();
                        candidates.add(entry);
                    }
                } else if (file.isFile()) {
                    total += file.length();
                }
            }
        }
        long usable = cacheRoot.getUsableSpace();
        long dynamicCap = Math.min(GLOBAL_HARD_CAP_BYTES, Math.max(512L * 1024L * 1024L, (usable + total) / 2L));
        long targetMaxTotal = Math.max(0L, dynamicCap - Math.max(0L, neededBytes));
        if (total <= targetMaxTotal && usable >= neededBytes + 96L * 1024L * 1024L) return;
        candidates.sort(Comparator.comparingLong(entry -> entry.lastModified));
        for (CacheEntry victim : candidates) {
            long freed = 0L;
            for (File target : victim.targets) {
                long len = target.isDirectory() ? directoryBytes(target) : target.length();
                deleteRecursively(target);
                if (!target.exists()) freed += len;
            }
            if (freed > 0L) {
                total = Math.max(0L, total - freed);
                usable = cacheRoot.getUsableSpace();
                if (total <= targetMaxTotal && usable >= neededBytes + 96L * 1024L * 1024L) break;
            }
        }
    }

    private static long directoryBytes(File dir) {
        if (dir == null || !dir.isDirectory()) return 0L;
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long sum = 0L;
        for (File file : files) {
            sum += file.isDirectory() ? directoryBytes(file) : file.length();
        }
        return sum;
    }

    private static void deleteStaleRecursively(File target, long now, long graceMs) {
        if (target == null || !target.exists()) return;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) deleteStaleRecursively(child, now, graceMs);
            }
            String[] remaining = target.list();
            if (remaining != null && remaining.length == 0) target.delete();
            return;
        }
        if (now - target.lastModified() > graceMs) target.delete();
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) return;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursively(child);
            }
        }
        target.delete();
    }
}
