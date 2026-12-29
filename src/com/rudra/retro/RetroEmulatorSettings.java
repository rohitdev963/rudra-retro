package com.rudra.retro;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Persisted core options, display scaling, and global video/audio presets for all Retro Station cores. */
final class RetroEmulatorSettings {
    static final class Option {
        final String key, title, help, defaultValue;
        final String[] values, labels;

        Option(String key, String title, String help, String defaultValue, String[] values, String[] labels) {
            this.key = key;
            this.title = title;
            this.help = help;
            this.defaultValue = defaultValue;
            this.values = values;
            this.labels = labels;
        }

        String label(String value) {
            for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return labels[i];
            return labels[0];
        }
    }

    static final String[] CORE_PLATFORMS = {
            "PlayStation", "NES", "SNES", "GBA", "Genesis", "CPS1",
            "N64", "NDS", "PSP", "Dreamcast", "Saturn", "GameCube", "PS2"
    };

    static final String[] VIDEO_PRESET_LABELS = {
            "Sharp Pixel (Crisp)",
            "CRT Arcade (Scanlines)",
            "Smooth HD (3D / Filtering)",
            "Classic CRT Glow (Smooth + Scanlines)",
            "Custom"
    };

    private static final Option[] NES = {
            new Option("fceumm_region", "Region", "Auto follows the game's region and timing. Override only to fix a specific compatibility issue.", "Auto",
                    new String[]{"Auto", "NTSC", "PAL", "Dendy"}, new String[]{"Auto", "NTSC", "PAL", "Dendy"}),
            new Option("fceumm_nospritelimit", "Sprite limit", "Disabling the original 8-sprite limit can reduce flicker, but may create visual glitches in some games.", "disabled",
                    new String[]{"disabled", "enabled"}, new String[]{"Original hardware limit", "Remove limit"}),
            new Option("fceumm_overclocking", "CPU overclock", "Can reduce slowdowns in some games; may affect timing or compatibility.", "disabled",
                    new String[]{"disabled", "2x-Postrender", "2x-VBlank"}, new String[]{"Off", "2× · compatible", "2× · stronger"}),
            new Option("fceumm_turbo_enable", "Turbo buttons", "Applies turbo to the selected player ports.", "None",
                    new String[]{"None", "Player 1", "Player 2", "Both"}, new String[]{"Off", "Player 1", "Player 2", "Both"}),
            new Option("fceumm_turbo_delay", "Turbo repeat speed", "Lower frame counts repeat faster. Used only when Turbo buttons is enabled.", "3",
                    new String[]{"1", "2", "3", "5", "10", "15", "30", "60"}, new String[]{"1 frame", "2 frames", "3 frames", "5 frames", "10 frames", "15 frames", "30 frames", "60 frames"}),
            new Option("fceumm_palette", "Color palette", "Smooth (FBX) and Sony CXA give richer, warmer NES colors on modern LED/QLED TVs.", "smooth-fbx",
                    new String[]{"smooth-fbx", "sony-cxa2025as-us", "composite-direct-fbx", "default"}, new String[]{"Smooth (FBX) · rich", "Sony CXA · warm", "Composite Direct", "Classic default"})
    };

    private static final Option[] PS1 = {
            new Option("pcsx_rearmed_region", "Region", "Auto detects game timing. NTSC is typically 60 Hz; PAL is typically 50 Hz.", "auto",
                    new String[]{"auto", "NTSC", "PAL"}, new String[]{"Auto", "NTSC", "PAL"}),
            new Option("pcsx_rearmed_bios", "BIOS", "Auto uses a compatible BIOS from Rudra's PS1 system folder if present, otherwise core HLE. HLE can be forced for troubleshooting.", "auto",
                    new String[]{"auto", "HLE"}, new String[]{"Auto", "Built-in HLE"}),
            new Option("pcsx_rearmed_drc", "Dynamic recompiler", "Recommended On for speed. Turn off only to troubleshoot a game-specific compatibility issue.", "enabled",
                    new String[]{"enabled", "disabled"}, new String[]{"On · faster", "Off · compatibility"}),
            new Option("pcsx_rearmed_gpu_thread_rendering", "Threaded GPU rendering", "Runs PS1 GPU rasterization on a dedicated thread. Keep On for smooth 60fps on multi-core TVs.", "enabled",
                    new String[]{"enabled", "auto", "disabled"}, new String[]{"On · fast", "Auto", "Off · single-thread"}),
            new Option("pcsx_rearmed_neon_enhancement_enable", "Enhanced 3D resolution", "Native 1× is fastest and smooth 60fps on TVs; 2× HD sharpens 3D polygons at 4× higher CPU cost.", "disabled",
                    new String[]{"disabled", "enabled"}, new String[]{"Off · original (Fast)", "On · 2x HD"}),
            new Option("pcsx_rearmed_neon_enhancement_no_main", "Enhanced resolution speed hack", "Keep Off for best visual accuracy; turn On only if a game slows down in 2x HD.", "disabled",
                    new String[]{"disabled", "enabled"}, new String[]{"Off · best quality", "On · speed hack"}),
            new Option("pcsx_rearmed_dithering", "Color dithering", "Off gives cleaner flat gradients and saves CPU time; On restores original PS1 dithering.", "disabled",
                    new String[]{"disabled", "enabled"}, new String[]{"Off · crisp & fast", "On · original"}),
            new Option("pcsx_rearmed_frameskip_type", "Frameskip", "Off preserves every rendered frame. Fixed interval reduces rendering load but makes motion less smooth; choose it only if a game struggles to keep up.", "disabled",
                    new String[]{"disabled", "fixed_interval"}, new String[]{"Off · full frames", "Fixed interval"}),
            new Option("pcsx_rearmed_frameskip_interval", "Frameskip interval", "Used only with Fixed interval. Smaller values preserve more visual smoothness.", "3",
                    new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "10"}, new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "10"}),
            new Option("pcsx_rearmed_spu_interpolation", "Audio interpolation", "Simple is lighter; Gaussian is closer to original hardware; Cubic uses more processing.", "simple",
                    new String[]{"simple", "gaussian", "cubic", "off"}, new String[]{"Simple · light", "Gaussian · balanced", "Cubic · high quality", "Off · lowest load"})
    };

    private static final Option[] SNES = {
            new Option("snes9x_2010_threaded_ppu", "Threaded PPU renderer", "Renders scanlines on a worker thread for smoother speed on demanding games.", "enabled",
                    new String[]{"enabled", "disabled"}, new String[]{"On · fast", "Off · accurate"}),
            new Option("snes9x_2010_audio_interpolation", "Audio interpolation", "Gaussian closely matches the original Sony SPC700 hardware sound chip.", "gaussian",
                    new String[]{"gaussian", "cubic", "sinc"}, new String[]{"Gaussian · original", "Cubic · crisp", "Sinc · highest"}),
            new Option("snes9x_2010_overclock_cycles", "CPU / SuperFX overclock", "Reduces frame drops in demanding SuperFX or SA-1 games.", "disabled",
                    new String[]{"disabled", "light", "compatible", "max"}, new String[]{"Original clock", "Light · safe", "Compatible", "Max"})
    };

    private static final Option[] MGBA = {
            new Option("mgba_color_correction", "LCD color correction", "Balances oversaturated GBA/GBC palettes designed for non-backlit handheld screens.", "Auto",
                    new String[]{"Auto", "GBA", "GBC", "OFF"}, new String[]{"Auto by system", "GBA LCD", "GBC", "Off · vivid colors"}),
            new Option("mgba_interframe_blending", "Interframe blending", "Smooths flicker and transparency tricks used in classic handheld titles.", "mix_smart",
                    new String[]{"mix_smart", "lcd_ghosting", "lcd_ghosting_fast", "OFF"}, new String[]{"Smart", "LCD Ghosting", "LCD Ghosting · fast", "Off"})
    };

    private static final Option[] GENESIS = {
            new Option("genesis_plus_gx_ym2413", "Master System FM sound", "Enables the YM2413 FM synth expansion for supported Master System games.", "enabled",
                    new String[]{"enabled", "disabled", "auto"}, new String[]{"On", "Off", "Auto"}),
            new Option("genesis_plus_gx_audio_filter", "Audio filter", "Low-pass softens harsh FM highs to match original Mega Drive hardware.", "low-pass",
                    new String[]{"low-pass", "disabled"}, new String[]{"Low-pass · warm", "Off · crisp"}),
            new Option("genesis_plus_gx_lowpass_range", "Low-pass intensity", "Strength of the Genesis hardware low-pass filter.", "60",
                    new String[]{"45", "60", "75"}, new String[]{"45% · bright", "60% · balanced", "75% · warm"})
    };

    private static final Option[] FBNEO = {
            new Option("fbneo-cpu-speed-adjust", "CPU clock", "Overclocking the emulated arcade CPU can reduce slowdown in heavy CPS1/CPS2 scenes.", "100%",
                    new String[]{"100%", "125%", "150%", "200%"}, new String[]{"100% · original", "125% · light", "150% · smooth", "200% · max"}),
            new Option("fbneo-frameskip-type", "Frameskip", "Skips frames only if needed to maintain full speed on slower hardware.", "disabled",
                    new String[]{"disabled", "Fixed", "Auto"}, new String[]{"Off · 60fps", "Fixed", "Auto"}),
            new Option("fbneo-fixed-frameskip", "Fixed frameskip interval", "Number of frames skipped when Frameskip is set to Fixed.", "1",
                    new String[]{"0", "1", "2"}, new String[]{"0 · none", "1 frame", "2 frames"}),
            new Option("fbneo-samplerate", "Audio sample rate", "Higher rates give cleaner QSound and FM audio.", "48000",
                    new String[]{"48000", "44100"}, new String[]{"48 kHz", "44.1 kHz"})
    };

    private static final Option[] N64 = {
            new Option("mupen64plus-rdp-plugin", "RDP renderer", "GLideN64 offers the best balance of speed and visual accuracy on Android GLES3.", "gliden64",
                    new String[]{"gliden64", "angrylion"}, new String[]{"GLideN64 · fast", "Angrylion · accurate"}),
            new Option("mupen64plus-cpucore", "CPU core", "Dynamic recompiler delivers much faster gameplay.", "dynamic_recompiler",
                    new String[]{"dynamic_recompiler", "cached_interpreter", "pure_interpreter"}, new String[]{"Dynarec · fast", "Cached", "Interpreter"}),
            new Option("mupen64plus-43screensize", "Internal resolution", "320×240 is fastest; 640×480 sharpens 3D polygons.", "320x240",
                    new String[]{"320x240", "640x480", "960x720"}, new String[]{"1× (320×240)", "2× (640×480)", "3× (960×720)"})
    };

    private static final Option[] NDS = {
            new Option("melonds_screen_layout", "Screen layout", "Pick top/bottom stacked or side-by-side layout for dual DS displays.", "Top/Bottom",
                    new String[]{"Top/Bottom", "Left/Right", "Top Only", "Bottom Only"}, new String[]{"Top / Bottom", "Side by Side", "Top Only", "Bottom Only"}),
            new Option("melonds_jit_enable", "CPU JIT", "Enables dynamic recompilation for smooth Nintendo DS speed.", "enabled",
                    new String[]{"enabled", "disabled"}, new String[]{"On · fast", "Off · accurate"})
    };

    private static final Option[] PSP = {
            new Option("ppsspp_cpu_core", "CPU core", "JIT is strongly recommended for full-speed PSP playback.", "JIT",
                    new String[]{"JIT", "Interpreter"}, new String[]{"JIT · fast", "Interpreter"}),
            new Option("ppsspp_internal_resolution", "Internal resolution", "480×272 is native fast; 960×544 gives sharp 2× HD.", "480x272",
                    new String[]{"480x272", "960x544", "1440x816"}, new String[]{"1× Native", "2× HD", "3× FHD"}),
            new Option("ppsspp_auto_frameskip", "Auto frameskip", "Helps demanding 3D titles keep smooth audio.", "disabled",
                    new String[]{"disabled", "enabled"}, new String[]{"Off", "On"})
    };

    private static final Option[] DREAMCAST = {
            new Option("reicast_internal_resolution", "Internal resolution", "640×480 is native Dreamcast resolution.", "640x480",
                    new String[]{"640x480", "1280x960"}, new String[]{"1× (640×480)", "2× (1280×960)"}),
            new Option("reicast_alpha_sorting", "Alpha sorting", "Per-strip is fastest on mobile GPUs.", "per-strip (fast, least accurate)",
                    new String[]{"per-strip (fast, least accurate)", "per-triangle (normal)"}, new String[]{"Fast · per-strip", "Normal · per-triangle"})
    };

    private static final Option[] SATURN = {
            new Option("yabasanshiro_resolution_mode", "Resolution", "Original keeps best Saturn compatibility and speed.", "original",
                    new String[]{"original", "2x"}, new String[]{"1× Original", "2× HD"}),
            new Option("yabasanshiro_frameskip", "Frameskip", "Auto skips frames only on heavy 3D scenes.", "enabled",
                    new String[]{"enabled", "disabled"}, new String[]{"On · smooth", "Off"})
    };

    private static final Option[] DOLPHIN = {
            new Option("dolphin_efb_scale", "Internal resolution", "1× native is recommended for smooth mobile speed.", "x1 (640 x 528)",
                    new String[]{"x1 (640 x 528)", "x2 (1280 x 1056)"}, new String[]{"1× Native", "2× HD"}),
            new Option("dolphin_cpu_core", "CPU core", "JIT64/ARM64 JIT delivers best Dolphin speed.", "JIT64",
                    new String[]{"JIT64", "CachedInterpreter"}, new String[]{"JIT · fast", "Cached"})
    };

    private static final Option[] PS2 = {
            new Option("play_res_multi", "Resolution multiplier", "1× native gives best speed on Play! PS2 core.", "1x",
                    new String[]{"1x", "2x", "4x", "8x"}, new String[]{"1× Native", "2× HD", "4× QHD", "8× UHD"}),
            new Option("play_bilinear_filtering", "Bilinear filtering", "Smooths textures slightly; off preserves sharper pixel edges.", "false",
                    new String[]{"false", "true"}, new String[]{"Off · sharp", "On · smooth"}),
            new Option("play_presentation_mode", "Presentation mode", "Controls how Play! maps the PS2 framebuffer before Rudra scaling.", "Fit Screen",
                    new String[]{"Fit Screen", "Fill Screen", "Original Size"}, new String[]{"Fit Screen", "Fill Screen", "Original Size"})
    };

    static String platformDisplayName(String platform) {
        if ("GBA".equals(platform) || "GB".equals(platform) || "GBC".equals(platform)) return "Game Boy / GBA (mGBA)";
        if (RetroEmulators.isSegaPlatform(platform)) return "Sega Genesis / CD / SMS / GG / SG-1000";
        if (RetroEmulators.isArcadePlatform(platform)) return "Arcade / Neo Geo / CPS1–3 (FBNeo)";
        if ("PlayStation".equals(platform)) return "PlayStation (PS1)";
        if ("N64".equals(platform)) return "Nintendo 64 (Mupen64Plus-Next)";
        if ("NDS".equals(platform)) return "Nintendo DS (melonDS)";
        if ("PSP".equals(platform)) return "PlayStation Portable (PPSSPP)";
        if ("Dreamcast".equals(platform)) return "Sega Dreamcast (Flycast)";
        if ("Saturn".equals(platform)) return "Sega Saturn (YabaSanshiro)";
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return "GameCube / Wii (Dolphin)";
        if ("PS2".equals(platform)) return "PlayStation 2 (Play! · Experimental)";
        return platform;
    }

    static Option[] optionsForPlatform(String platform) {
        if ("PlayStation".equals(platform)) return PS1.clone();
        if ("NES".equals(platform)) return NES.clone();
        if ("SNES".equals(platform)) return SNES.clone();
        if ("GBA".equals(platform) || "GB".equals(platform) || "GBC".equals(platform)) return MGBA.clone();
        if (RetroEmulators.isSegaPlatform(platform)) return GENESIS.clone();
        if (RetroEmulators.isArcadePlatform(platform)) return FBNEO.clone();
        if ("N64".equals(platform)) return N64.clone();
        if ("NDS".equals(platform)) return NDS.clone();
        if ("PSP".equals(platform)) return PSP.clone();
        if ("Dreamcast".equals(platform)) return DREAMCAST.clone();
        if ("Saturn".equals(platform)) return SATURN.clone();
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return DOLPHIN.clone();
        if ("PS2".equals(platform)) return PS2.clone();
        return new Option[0];
    }

    private static final int PERF_DEFAULTS_VERSION = 2;
    private static final String KEY_PERF_MIGRATED_VERSION = "detox_perf_defaults_version";
    private static final String[] PERF_MIGRATION_KEYS = {
            "ps1.pcsx_rearmed_gpu_thread_rendering",
            "ps1.pcsx_rearmed_neon_enhancement_enable",
            "ps1.pcsx_rearmed_dithering",
            "ps1.pcsx_rearmed_frameskip_type",
            "snes.snes9x_2010_threaded_ppu"
    };
    private static volatile boolean perfMigrated;

    private static SharedPreferences preferences(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("detox_retro_emulators", Context.MODE_PRIVATE);
        if (!perfMigrated) {
            synchronized (RetroEmulatorSettings.class) {
                if (!perfMigrated) {
                    if (prefs.getInt(KEY_PERF_MIGRATED_VERSION, 0) < PERF_DEFAULTS_VERSION) {
                        SharedPreferences.Editor ed = prefs.edit();
                        for (String key : PERF_MIGRATION_KEYS) ed.remove(key);
                        ed.putInt(KEY_PERF_MIGRATED_VERSION, PERF_DEFAULTS_VERSION).apply();
                    }
                    perfMigrated = true;
                }
            }
        }
        return prefs;
    }

    /** Clears saved core overrides for one platform so fast 60fps defaults apply on next launch. */
    static void resetPlatformToDefaults(Context context, String platform) {
        SharedPreferences prefs = preferences(context);
        SharedPreferences.Editor ed = prefs.edit();
        String prefix = groupPrefix(platform);
        for (Option option : optionsForPlatform(platform)) {
            ed.remove(prefix + option.key);
        }
        ed.apply();
    }

    /** Clears saved core overrides across all bundled consoles back to fast 60fps defaults. */
    static void resetAllToDefaults(Context context) {
        SharedPreferences prefs = preferences(context);
        SharedPreferences.Editor ed = prefs.edit();
        for (String platform : CORE_PLATFORMS) {
            String prefix = groupPrefix(platform);
            for (Option option : optionsForPlatform(platform)) {
                ed.remove(prefix + option.key);
            }
        }
        ed.putInt(KEY_PERF_MIGRATED_VERSION, PERF_DEFAULTS_VERSION).apply();
    }

    private static String groupPrefix(String platform) {
        if ("PlayStation".equals(platform)) return "ps1.";
        if ("NES".equals(platform)) return "nes.";
        if ("GBA".equals(platform) || "GB".equals(platform) || "GBC".equals(platform)) return "mgba.";
        if (RetroEmulators.isSegaPlatform(platform)) return "genesis.";
        if (RetroEmulators.isArcadePlatform(platform)) return "fbneo.";
        if ("SNES".equals(platform)) return "snes.";
        if ("N64".equals(platform)) return "n64.";
        if ("NDS".equals(platform)) return "nds.";
        if ("PSP".equals(platform)) return "psp.";
        if ("Dreamcast".equals(platform)) return "dc.";
        if ("Saturn".equals(platform)) return "saturn.";
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return "dolphin.";
        if ("PS2".equals(platform)) return "ps2.";
        return "platform." + platform + ".";
    }

    private static String displayKey(String platform) {
        if ("PlayStation".equals(platform)) return "ps1.display_fill";
        if ("NES".equals(platform)) return "nes.display_fill";
        return groupPrefix(platform) + "display_fill";
    }

    static boolean fillScreen(Context context, String platform) {
        return fillScreen(context, platform, true);
    }

    static boolean fillScreen(Context context, String platform, boolean defaultFill) {
        return preferences(context).getBoolean(displayKey(platform), defaultFill);
    }

    static void saveFillScreen(Context context, String platform, boolean fill) {
        preferences(context).edit().putBoolean(displayKey(platform), fill).apply();
    }

    static String value(Context context, String platform, Option option) {
        return readOption(context, groupPrefix(platform) + option.key, option);
    }

    static void save(Context context, String platform, Option option, String value) {
        writeOption(context, groupPrefix(platform) + option.key, option, value);
    }

    private static String readOption(Context context, String prefKey, Option option) {
        String saved = preferences(context).getString(prefKey, option.defaultValue);
        for (String allowed : option.values) if (allowed.equals(saved)) return saved;
        return option.defaultValue;
    }

    private static void writeOption(Context context, String prefKey, Option option, String value) {
        for (String allowed : option.values) {
            if (allowed.equals(value)) {
                preferences(context).edit().putString(prefKey, value).apply();
                return;
            }
        }
    }

    static String[] keysForPlatform(String platform) {
        Option[] all = optionsForPlatform(platform);
        String[] out = new String[all.length];
        for (int i = 0; i < all.length; i++) out[i] = all[i].key;
        return out;
    }

    static String[] valuesForPlatform(Context context, String platform) {
        Option[] all = optionsForPlatform(platform);
        String[] out = new String[all.length];
        for (int i = 0; i < all.length; i++) out[i] = value(context, platform, all[i]);
        return out;
    }

    static int currentVideoPreset(SharedPreferences cfg) {
        boolean smooth = cfg.getBoolean("retroSmoothFilter", false);
        int displayFilter = cfg.getInt("retroDisplayFilter",
                cfg.getBoolean("retroCrtScanlines", false) ? RetroGameView.DISPLAY_CRT : RetroGameView.DISPLAY_OFF);
        if (displayFilter < RetroGameView.DISPLAY_OFF || displayFilter >= RetroGameView.DISPLAY_LCD) {
            return 4;
        }
        boolean scanlines = displayFilter == RetroGameView.DISPLAY_CRT;
        if (!smooth && !scanlines) return 0;
        if (!smooth && scanlines) return 1;
        if (smooth && !scanlines) return 2;
        return 3;
    }

    static void applyVideoPreset(SharedPreferences cfg, int index) {
        boolean smooth = index == 2 || index == 3;
        boolean scanlines = index == 1 || index == 3;
        cfg.edit().putBoolean("retroSmoothFilter", smooth)
                .putBoolean("retroCrtScanlines", scanlines)
                .putInt("retroDisplayFilter", scanlines ? RetroGameView.DISPLAY_CRT : RetroGameView.DISPLAY_OFF)
                .apply();
    }

    private static final long MIN_BIOS_BYTES = 1024L;
    private static final long MIN_PS1_BIOS_BYTES = 128L * 1024L;
    private static final long MAX_BIOS_BYTES = 32L * 1024L * 1024L;

    private static final String[] PS1_BIOS_NAMES = {
            "scph5501.bin", "scph5500.bin", "scph5502.bin",
            "psxonpsp660.bin", "scph1001.bin", "scph7001.bin", "scph101.bin"
    };

    static File systemDir(Context context, String platform) {
        return new File(context.getFilesDir(), "PlayStation".equals(platform) ? "retro-ps1-system" : "retro-system");
    }

    static String systemDirLabel(String platform) {
        return "PlayStation".equals(platform) ? "files/retro-ps1-system" : "files/retro-system";
    }

    static String biosHintForPlatform(String platform) {
        if ("PlayStation".equals(platform)) return "scph5501.bin, scph5500.bin, scph5502.bin or scph1001.bin";
        if ("NES".equals(platform)) return "disksys.rom (FDS games only; regular .nes needs no BIOS)";
        if ("GBA".equals(platform)) return "gba_bios.bin (optional; mGBA has built-in BIOS)";
        if ("GB".equals(platform)) return "gb_bios.bin (optional boot logo)";
        if ("GBC".equals(platform)) return "gbc_bios.bin (optional boot logo)";
        if (RetroEmulators.isSegaPlatform(platform))
            return "Optional Sega BIOS files (bios_CD_U.bin / bios_CD_E.bin / bios_CD_J.bin, bios_U.sms, etc.)";
        if ("Dreamcast".equals(platform))
            return "Optional dc_boot.bin & dc_flash.bin inside files/retro-system/dc/ (Flycast HLE works for many games)";
        if ("Saturn".equals(platform))
            return "Optional saturn_bios.bin inside files/retro-system/ (YabaSanshiro has built-in HLE BIOS)";
        if ("NDS".equals(platform))
            return "Optional bios7.bin, bios9.bin & firmware.bin inside files/retro-system/ (melonDS built-in BIOS works)";
        if ("PSP".equals(platform))
            return "No BIOS needed (PPSSPP includes HLE firmware)";
        if ("N64".equals(platform))
            return "No BIOS needed (Mupen64Plus-Next runs .z64 / .n64 / .v64 directly)";
        if ("GameCube".equals(platform) || "Wii".equals(platform))
            return "No BIOS needed (Dolphin runs .rvz / .gcz / .wbfs / .iso directly)";
        if ("PS2".equals(platform))
            return "No BIOS needed (Play! uses HLE BIOS; compatibility & speed vary by device)";
        if (RetroEmulators.isArcadePlatform(platform))
            return "neogeo.zip / parent BIOS archives (placed in system folder, system/fbneo/, or ROM folder)";
        return "Optional emulator BIOS / firmware file";
    }

    static List<File> listBiosFiles(Context context, String platform) {
        List<File> out = new ArrayList<>();
        File dir = systemDir(context, platform);
        synchronized (BIOS_LOCK) {
            File[] files = dir.listFiles();
            if (files == null) return out;
            Arrays.sort(files, Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT)));
            for (File f : files) {
                if (f.isFile() && !f.getName().startsWith(".") && f.length() > 0) out.add(f);
            }
        }
        return out;
    }

    private static final Object BIOS_LOCK = new Object();

    static String importBiosFile(Context context, String platform, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) {
            throw new IOException("Select a BIOS file from the file picker");
        }
        String displayName = queryDisplayName(context, uri);
        String cleanName = sanitizeBiosName(displayName);
        if (cleanName == null) {
            throw new IOException("Could not determine a valid BIOS filename");
        }
        // Libretro cores on Android/Linux match standard BIOS filenames in lowercase.
        String lowerName = cleanName.toLowerCase(Locale.ROOT);
        File dir = systemDir(context, platform);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("BIOS storage directory is unavailable");
        }
        File target = new File(dir, lowerName);
        File tmp = new File(dir, "." + lowerName + "." + Thread.currentThread().getId() + "." + System.currentTimeMillis() + ".tmp");
        long total = 0L;
        synchronized (BIOS_LOCK) {
            File lockFile = new File(dir, ".bios.lock");
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(lockFile, "rw");
                 java.nio.channels.FileLock fl = raf.getChannel().lock()) {
                try (InputStream in = context.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IOException("Could not read selected BIOS file");
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > MAX_BIOS_BYTES) throw new IOException("BIOS file is too large (max 32 MB)");
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                } catch (IOException err) {
                    tmp.delete();
                    throw err;
                }
                long minBytes = "PlayStation".equals(platform) ? MIN_PS1_BIOS_BYTES : MIN_BIOS_BYTES;
                if (total < minBytes) {
                    tmp.delete();
                    throw new IOException("PlayStation".equals(platform)
                            ? "Selected file is too small for a PS1 BIOS (expected at least 128 KB)"
                            : "Selected file is too small to be a valid BIOS");
                }
                if (!tmp.renameTo(target)) {
                    File backup = null;
                    if (target.exists()) {
                        backup = new File(dir, "." + lowerName + ".bak." + System.currentTimeMillis());
                        if (!target.renameTo(backup)) {
                            tmp.delete();
                            throw new IOException("Could not replace existing BIOS file");
                        }
                    }
                    if (!tmp.renameTo(target)) {
                        if (backup != null && backup.exists()) backup.renameTo(target);
                        tmp.delete();
                        throw new IOException("Could not save BIOS file");
                    }
                    if (backup != null && backup.exists()) backup.delete();
                }
            }
        }
        String sizeLabel = total >= 1024 * 1024
                ? String.format(Locale.US, "%.1f MB", total / (1024f * 1024f))
                : Math.max(1L, total / 1024L) + " KB";
        return "Added BIOS: " + lowerName + " (" + sizeLabel + ")";
    }

    static boolean deleteBiosFile(Context context, String platform, String fileName) {
        String clean = sanitizeBiosName(fileName);
        if (clean == null) return false;
        String lower = clean.toLowerCase(Locale.ROOT);
        File dir = systemDir(context, platform);
        synchronized (BIOS_LOCK) {
            File target = new File(dir, lower);
            if (!target.isFile() && !lower.equals(clean)) {
                target = new File(dir, clean);
            }
            if (!target.isFile()) return false;
            try {
                String dirCanon = dir.getCanonicalPath() + File.separator;
                String targetCanon = target.getCanonicalPath();
                if (!targetCanon.startsWith(dirCanon)) return false;
            } catch (IOException ignored) {
                return false;
            }
            File lockFile = new File(dir, ".bios.lock");
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(lockFile, "rw");
                 java.nio.channels.FileLock fl = raf.getChannel().lock()) {
                return target.isFile() && target.delete();
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    private static String queryDisplayName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && !c.isNull(idx)) return c.getString(idx);
            }
        } catch (Exception ignored) { }
        String last = uri.getLastPathSegment();
        if (last != null) {
            int slash = Math.max(last.lastIndexOf('/'), last.lastIndexOf(':'));
            return slash >= 0 ? last.substring(slash + 1) : last;
        }
        return null;
    }

    private static String sanitizeBiosName(String raw) {
        if (raw == null) return null;
        String name = new File(raw.replace('\\', '/')).getName().trim();
        if (name.isEmpty() || name.startsWith(".") || name.contains("..") || name.contains(":") || name.length() > 120) {
            return null;
        }
        return name.replaceAll("[^A-Za-z0-9._()\\- ]", "_");
    }

    /** Returns detected PS1 BIOS filename inside app files/retro-ps1-system, or null when using HLE. */
    static String detectedPs1BiosName(Context context) {
        File sysDir = systemDir(context, "PlayStation");
        synchronized (BIOS_LOCK) {
            File[] files = sysDir.listFiles();
            if (files == null) return null;
            for (String preferred : PS1_BIOS_NAMES) {
                for (File f : files) {
                    if (f.isFile() && f.length() >= MIN_PS1_BIOS_BYTES && f.getName().equalsIgnoreCase(preferred)) {
                        return f.getName();
                    }
                }
            }
        }
        return null;
    }

    private RetroEmulatorSettings() { }
}
