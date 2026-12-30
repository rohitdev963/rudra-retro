<p align="center">
  <img src="res/drawable-nodpi/detox_app_icon.png" alt="Rudra Retro Icon" width="112" />
</p>

<h1 align="center">Rudra Retro</h1>

<p align="center">
  <strong>Tactile, zero-ads, BYO-ROMs retro console &amp; wireless QR phone gamepad for Android.</strong><br />
  Live-themed UI · Mechanical rotary dials · 14 libretro cores · Pure Java Canvas + NDK · 16 KB page-size ready.
</p>

<p align="center">
  <a href="https://github.com/rohitdev963/rudra-retro/releases/latest">
    <img alt="Latest Release" src="https://img.shields.io/badge/Download-v1.4.1%20APK-48F0C8?style=flat-square&labelColor=0D1426" />
  </a>
  <img alt="Platform" src="https://img.shields.io/badge/Android-API%2021--34-38BDF8?style=flat-square&labelColor=0D1426" />
  <img alt="ABIs" src="https://img.shields.io/badge/ABIs-arm64--v8a%20%7C%20armeabi--v7a-8B5CF6?style=flat-square&labelColor=0D1426" />
  <img alt="Ads" src="https://img.shields.io/badge/Ads-Zero-34D399?style=flat-square&labelColor=0D1426" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-C084FC?style=flat-square&labelColor=0D1426" />
</p>

<p align="center">
  <a href="#screenshots">Screenshots</a> ·
  <a href="#install">Install</a> ·
  <a href="#supported-systems">Supported Systems</a> ·
  <a href="#highlights">Highlights</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="docs/PRIVACY.md">Privacy</a>
</p>

> **BYO-ROMs Notice:** Zero ROMs, BIOS files, or copyrighted game assets are bundled. Bring your own legally owned game files via Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`) or upload over local Wi-Fi.

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/demo.gif" width="260" alt="Rudra Retro v1.4.1 Live Demo — Rotary Dial, Power Switch, Live Themes, Emulators & Brand Reveal" />
</p>

<p align="center">
  <img src="docs/screenshots/settings-general.png" width="205" alt="General & Theme Settings with Console Power Switch" />
  &nbsp;
  <img src="docs/screenshots/settings-video.png" width="205" alt="Video & Audio Settings with Rotary Preset Dial" />
  &nbsp;
  <img src="docs/screenshots/settings-emulators.png" width="205" alt="Emulators List with Hardware Console Icons" />
  &nbsp;
  <img src="docs/screenshots/settings-about.png" width="205" alt="Brushed Gold Brand Reveal Card" />
</p>

<p align="center">
  <sub>Live captures on Motorola Edge 50 Pro (1220×2712). No copyrighted game box art is shown in repository screenshots.</sub>
</p>

---

## Install

### Option 1: Direct APK (GitHub Releases)
1. Download **`Rudra-Retro-1.4.1-release.apk`** from [Releases](https://github.com/rohitdev963/rudra-retro/releases/latest).
2. Install directly on your phone/tablet (or via ADB):

```bash
adb install -r Rudra-Retro-1.4.1-release.apk
```

Expected SHA-256 (`v1.4.1`):
```text
3038d81bbed550ebf30534ffa466e2d2ab598f76a9aeac563d5f126d1013d7a2
```

### Option 2: Auto-Update with Obtainium
Paste this repository URL into **Obtainium** → **Add App**:
```text
https://github.com/rohitdev963/rudra-retro
```
Obtainium tracks every new GitHub Release automatically and installs verified in-place updates.

*(Android TV Leanback is also supported on API 21+, and ethernet-only devices work with `wifi` marked optional.)*

---

## Highlights

- **Tactile Hardware UI (v1.4.1):** Pure Android Canvas craft with zero WebView bloat — featuring a **Circuit Board PCB Loader**, **Brushed Gold Brand Reveal Card**, **Voltage Electric Arc Play/Resume pills**, glowing **Console Power Switch**, and **Mechanical Rotary Wheel selectors** (`Display preset` & `Sort games`) with haptic ticks.
- **Live-Themed Experience (v1.4.0–v1.4.1):** 8 curated Retro themes plus `Auto by Console`, seamless artwork-reactive studio backdrops, Analogue Pocket app icon, monochrome themed icon, unified `Rudra Retro` branding, and full-height OLED Settings.
- **Real Hardware Console Picker:** Compact 3-column `Select console` sheet sorted by game count descending with 22 authentic libretro `xmb/systematic` hardware PNG icons and lifted matte plates for dark consoles (`PS2`, `PSP`, `Genesis`, `N64`).
- **Locked Mobile Layouts:** Portrait defaults to a razor-sharp aligned 3-column **Grid**; Landscape switches automatically to a horizontal **Shelf** with zero toggle clutter.
- **Fast Cover Art & Cheats:** Uses `thumbnails.libretro.com` CDN directory lookup + fuzzy title matching + `[Box]/[Title]/[Snap]` picker, **Save Frame as Cover Art**, and Libretro `.cht` cheat import.
- **Touch Gamepad + Wireless QR Controller:** On-screen matte gamepad with 2-way `D-PAD ⇄ ANALOG` toggle, skins, haptics & layout editor — plus a built-in LAN WebSocket phone gamepad & ROM uploader (`port 8766`).
- **Isolated `:retro` Process & 16 KB Bridge:** Emulation runs in `RetroPlayerActivity` (`android:process=":retro"`). Custom JNI bridge (`librudraretro.so`) is built with `-Wl,-z,max-page-size=16384`.
- **Zero Ads & Privacy-First:** No tracking, no ads, no mandatory accounts. Optional [RetroAchievements](https://retroachievements.org) support and full [Privacy Policy](docs/PRIVACY.md).

---

## Supported Systems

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

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for upstream sources and license details (GPL, MPL-2.0, BSD-2-Clause, Non-commercial cores, CC BY 4.0 hardware icons, OFL fonts, and Uiverse.io MIT UI credits).

---

## Build From Source

Requires **JDK 17**, **Android SDK Platform 34+** & Build-Tools, and **Android NDK r27+**.

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=/path/to/android-ndk

# Build signed APK (generates a local debug keystore in ./signing/)
python tools/build_retro.py

# Build unsigned without any keystore
python tools/build_retro.py --unsigned

# Include prebuilt libretro cores from ./prebuilt-libs/{arm64-v8a,armeabi-v7a}/
python tools/build_retro.py --prebuilt-dir /path/to/cores
```

Use `KEYSTORE_PATH`, `KEYSTORE_ALIAS`, and `KEYSTORE_PASS` to sign with your own key. Never commit keystores.

---

## Recent Changelog

- **v1.4.1** — Mobile P1–P3 UI polish (fixed inverted mute switch, live Home counts, Grid card alignment, full-height OLED Settings, seamless backdrop, `Fill screen` mobile copy, hardware PNGs on Emulators tab, theme-synced switches, clean TalkBack labels) + 5 native Canvas tactile components (`CircuitBoardLoaderDrawable`, `BrandRevealCardView`, `VoltageButtonDrawable`, `ConsolePowerSwitchDrawable`, `RotaryWheelView`).
- **v1.4.0** — Full-viewport live-themed Home, compact 3-col hardware `Select console` sheet, Analogue Pocket icon + monochrome vector icon, PS2 fixes, 2-way `D-PAD ⇄ ANALOG` switch, refined Cheats UI.
- **v1.3.5** — Play! PS2 `EXTERNAL_STORAGE` + `SetJavaVM` crash fix, legacy CPS2 routing & region-clone aliases, header clip fix.
- **v1.3.4** — Fast Libretro CDN cover search (`thumbnails.libretro.com`), branded console picker, locked Portrait Grid / Landscape Shelf layouts.

---

## Contributing & Security

- Bug reports & feature requests: [GitHub Issues](https://github.com/rohitdev963/rudra-retro/issues)
- Security disclosures: [SECURITY.md](SECURITY.md)
- Contributing guide: [CONTRIBUTING.md](CONTRIBUTING.md)
