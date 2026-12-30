<p align="center">
  <img src="res/drawable-nodpi/detox_tv_banner.png" alt="Rudra Retro TV Banner" width="600" />
</p>

<h1 align="center">Rudra Retro TV</h1>

<p align="center">
  Standalone, BYO-ROMs retro console &amp; wireless QR phone gamepad for Android TV (Leanback) and Android phones/tablets.
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/Android-API%2021--34-48F0C8?style=flat-square&labelColor=0D1426" />
  <img alt="ABIs" src="https://img.shields.io/badge/ABIs-arm64--v8a%20%7C%20armeabi--v7a-8B5CF6?style=flat-square&labelColor=0D1426" />
  <img alt="Version" src="https://img.shields.io/badge/Version-1.4.1-38BDF8?style=flat-square&labelColor=0D1426" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-C084FC?style=flat-square&labelColor=0D1426" />
</p>

> **BYO-ROMs Notice:** Zero ROMs, BIOS files, or copyrighted game assets are bundled. Bring your own legally owned game files via Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) or upload directly from your phone over local Wi-Fi.

## Highlights
- **Mobile UI Craft Polish & Tactile Hardware Components (v1.4.1):** Fixed inverted `"Start games muted"` switch, live Home game/console count sync, Portrait Grid selected-card alignment, full-height OLED Settings panel, and clipped Settings ambient glow. Unified Analogue Pocket icon + `Rudra Retro` header across Home & Library, sorted `Select console` by game count descending with lifted matte plates for dark hardware silhouettes, added real hardware PNGs to `Emulators` rows, synced toggle switches to the active Retro theme, cleaned mobile copy (`Fill screen`, sentence-case headers), and added native Canvas Uiverse-credited components: `CircuitBoardLoaderDrawable` (Vosoone — game launch & batch dialogs), `BrandRevealCardView` (Smit-Prajapati — Diagnostics & Help tab), `VoltageButtonDrawable` (Pradeepsaranbishnoi — Home `Resume` & Library `Play`), `ConsolePowerSwitchDrawable` (vinodjangid07 — Settings master switch), and `RotaryWheelView` (byllzz — `Display preset` & Library `Sort` dials).
- **Live-Themed Home & Compact Hardware Picker (v1.4.0):** Full-viewport live-themed Home screen (8 themes, `HomeAtmosphereDrawable`), compact 3-column `Select console` sheet with 22 original libretro `xmb/systematic` hardware PNGs, Analogue Pocket app icon + monochrome vector icon, PS2 fixes, 2-way `D-PAD ⇄ ANALOG` switch, and refined Cheats UI.
- **PS2 Boot Fix & Arcade/CPS2 Legacy Routing (v1.3.5):** Redirected Play! `EXTERNAL_STORAGE` into app-private writable storage (eliminating Android 11+ `/sdcard/Play Data Files` `SIGABRT`), registered `JavaVM*` with `libplay.so` (`Framework::CJavaVM::SetJavaVM`) for `PS2VM Thread`, updated Play! core options (`play_res_multi`, `play_bilinear_filtering`, `play_presentation_mode`), routed keyless/XOR CPS2 dumps (`1944`, `msh`, `mvsc`, `sfa3r1`, `sfz3j`, `vhunt2`, etc.) to `libfbalpha2012_libretro.so` with automatic region-clone zip aliasing (`mshu`, `mvscu`, `sfa3ur1`, `sfz3jr1`, `vhunt2r1`) and duplicate `_2` suffix stripping, added a clear error message for raw CD-ROM `.zip` archives, and fixed `RUDRA RETRO` header clipping on filtered mobile views.
- **Flagship Title Screen & Library Header Redesign (v1.3.4):** Branded **`RUDRA RETRO`** header lockup with live stats, grouped frosted-glass vector icon dock (`Search | Gamepad | Settings | Close`), single action row (`[colored badge All · 172 ▾] [A–Z ▾] [★] [🎲]`), dynamic cover-glow top wash, balanced Title screen with halo logo, solid `Open Library` CTA, vector icons, pinned footer, and dithered anti-banded silk waves.
- **Branded Console Picker & Locked Orientation Layouts (v1.3.4):** Full-width mobile Bottom-Sheet console selector (`All Consoles` hero + 2-column glossy hardware badges for NES, SNES, GB/GBC/GBA, Genesis, Dreamcast, Arcade, CPS, PS1, PS2, PSP, N64, Favorites) and Sort sheet (`AZ`, Clock, Star). Mobile locks **Portrait → 3-column `Grid`** and **Landscape → horizontal `Shelf`** (TV stays `Shelf`), with live `onConfigurationChanged` switching and no clutter toggle.
- **Fast Libretro CDN Cover Search & Live Shelf/Grid Refresh (v1.3.4):** Switched primary catalog lookup from rate-limited GitHub API (`403`) to `thumbnails.libretro.com` HTML directory index (`HTTP 200`), added fuzzy keyword/Roman-numeral matching + interactive multi-match `[Box]/[Title]/[Snap]` picker, and fixed async cover painting for both `GridView` and `RetroShelfView`.
- **Custom & Hack ROM Artwork Support (v1.3.3):** Pause menu **Save Frame as Cover Art**, Box art **Search cover by name** (auto-prefilled stripped title), improved ROM hack/translation tag stripping, and Libretro `Named_Titles` / `Named_Snaps` fallback.
- **Multi-System Console Shelf:** Clean D-pad TV & fullscreen portrait mobile UI with console glyphs, sorting, search, favorites, live themes, sky mood toggle, diagnostics, and low-RAM motion gating.
- **Wireless QR Phone Gamepad:** Built-in local WebSocket gamepad & ROM uploader (`port 8766`) — scan the TV QR code with any phone browser, zero extra app required.
- **Isolated `:retro` Process:** Emulation runs inside `RetroPlayerActivity` (`android:process=":retro"`) so crashes or memory spikes never disrupt the library UI.
- **16 KB Page-Size Ready:** Custom JNI bridge (`librudraretro.so`, `com.rudra.retro.RetroNativeBridge`) compiled with `-Wl,-z,max-page-size=16384`.
- **Save States, Rewind, Cheats & Shaders:** Full in-game menu with battery SRAM, memory cards, disk swapping, display filters, and RetroAchievements support.
- **Side-by-Side Safe:** Uses package `com.rudra.retro` and dedicated ports (`8766`, IPC `41983`/`41984`), so it installs cleanly alongside other launchers.

## Supported Platforms (Release APK Cores)
| System | Core Library |
| --- | --- |
| NES / Famicom | `libretro.so` (FCEUmm) |
| SNES / Super Famicom | `libsnes9x2010.so` (Snes9x 2010) |
| Game Boy / Color / Advance | `libmgba.so` (mGBA) |
| Genesis / Master System / Game Gear / Sega CD / SG-1000 | `libgenesis_plus_gx.so` (Genesis Plus GX) |
| PlayStation (PS1) | `libpcsx_rearmed.so` (PCSX ReARMed) |
| Arcade / CPS1–3 / Neo Geo | `libfbneo_libretro.so` + `libfbalpha2012_libretro.so` |
| Nintendo 64 | `libmupen64plus_next_gles3.so` (Mupen64Plus-Next) |
| Nintendo DS | `libmelonds.so` (melonDS) |
| PlayStation Portable (PSP) | `libppsspp.so` (PPSSPP) |
| Sega Dreamcast | `libflycast.so` (Flycast) |
| Sega Saturn | `libyabasanshiro.so` (YabaSanshiro) |
| GameCube / Wii | `libdolphin.so` (Dolphin) |
| PlayStation 2 (Experimental) | `libplay.so` (Play!) |
| JNI Bridge | `librudraretro.so` (built from `native/retro/frontend.c`) |

## Install Release APK
1. Download `Rudra-Retro-1.4.1-release.apk` from the [Releases](../../releases) page.
2. Install via ADB:

```bash
adb install -r Rudra-Retro-1.4.1-release.apk
```

Ethernet-only Android TVs are supported (`android.hardware.wifi` is marked `required="false"`).

## Build From Source
Requires **JDK 17**, **Android SDK Platform 34** + Build-Tools `34.0.0`, and **Android NDK r27+**.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=/path/to/android-ndk

# Build signed APK (generates a local debug keystore in ./signing/)
python tools/build_retro.py

# Or build unsigned without any keystore
python tools/build_retro.py --unsigned

# Include prebuilt libretro cores placed under ./prebuilt-libs/{arm64-v8a,armeabi-v7a}/
python tools/build_retro.py --prebuilt-dir /path/to/cores
```

Use `KEYSTORE_PATH`, `KEYSTORE_ALIAS`, and `KEYSTORE_PASS` environment variables to sign with your own release key. Never commit keystores.

## Architecture
- `src/com/rudra/retro/RetroMainActivity.java` — Standalone Leanback/phone entry screen
- `src/com/rudra/retro/RetroArtworkPolicy.java` — ROM hack/translation tag stripping, suggested search title normalization, and Libretro folder fallback
- `src/com/rudra/retro/RetroStationUI.java` — Console shelf, filtering, artwork/cheats fetch, QR pairing dialog
- `src/com/rudra/retro/RetroPlayerActivity.java` — Isolated `:retro` emulator host (audio, input, states, rewind)
- `src/com/rudra/retro/RetroSettingsPanel.java` — Responsive TV/portrait settings hub with themes, sky mood & core options
- `src/com/rudra/retro/CurvySearchWellDrawable.java` — Hardware-accelerated rotating conic-gradient search bar (Uiverse `curvy-earwig-22`)
- `src/com/rudra/retro/DayNightSwitchView.java` — Animated sun/moon sky mood toggle (Uiverse `strong-squid-82`)
- `src/com/rudra/retro/PhoneCompanionServer.java` — Local HTTP/WebSocket server for QR gamepad & ROM upload
- `native/retro/frontend.c` — C11 JNI bridge exporting all 25 `RetroNativeBridge` native methods

## Licenses
- Original app code: [MIT License](LICENSE).
- Third-party fonts, icons, web UI credits, and libretro core licenses: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- Security disclosures: [SECURITY.md](SECURITY.md).
