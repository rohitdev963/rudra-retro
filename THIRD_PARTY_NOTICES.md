# Third-Party Notices

Rudra Retro TV includes or interacts with the following third-party open-source components:

## Fonts (SIL Open Font License 1.1)
- **JetBrains Mono** — `assets/fonts/JetBrainsMono-OFL.txt`
- **Plus Jakarta Sans** — `assets/fonts/PlusJakartaSans-OFL.txt`
- **Outfit** — `assets/fonts/Outfit-OFL.txt`
- **Oxanium** — `assets/fonts/Oxanium-OFL.txt`
- **Silkscreen** — `assets/fonts/Silkscreen-OFL.txt`

## 3D Artwork (CC0 1.0)
- **realvjy/3dicons** — `assets/licenses/3dicons/`

## Console Hardware Icons (CC BY 4.0)
- **Libretro RetroArch Assets — Systematic theme** (`libretro/retroarch-assets/xmb/systematic/png/`) — CC BY 4.0, used in `res/drawable-nodpi/sys_*.png` for authentic console picker hardware icons.

## Companion Web UI Credits (MIT)
- Adapted UI micro-interactions in `assets/phone_companion.html` retain upstream MIT credits for **barisdogansutcu** (`average-chipmunk-44`) and **neerajbaniwal** (`hungry-mule-59`).

## Native Android Canvas UI Credits (MIT — Uiverse.io)
- **`CircuitBoardLoaderDrawable.java`** — adapted from **Vosoone** (`smooth-penguin-53`, MIT License)
- **`BrandRevealCardView.java`** — adapted from **Smit-Prajapati** (`spicy-rat-83`, MIT License)
- **`VoltageButtonDrawable.java`** — adapted from **Pradeepsaranbishnoi** (`dull-mole-49`, MIT License)
- **`ConsolePowerSwitchDrawable.java`** — adapted from **vinodjangid07** (`quick-moth-22`, MIT License)
- **`RotaryWheelView.java`** — adapted from **byllzz** (`little-wombat-0`, MIT License)
- **`DetoxMatrixRainDrawable.java`** — adapted from **whoisyourdeadie** / **bianca-git** (`smart-lionfish-44`, MIT License)

## Libretro API & Bundled Cores (Release APK)
The signed release APK bundles precompiled `arm64-v8a` and `armeabi-v7a` libretro cores (not stored in Git history due to binary size). Upstream sources and licenses:
- **Libretro API header (`native/retro/include/libretro.h`)** — MIT License (`libretro/libretro-common`)
- **FCEUmm (`libretro.so`)** — GPL-2.0 (`libretro/libretro-fceumm`), see `assets/licenses/fceumm/`
- **PCSX ReARMed (`libpcsx_rearmed.so`)** — GPL-2.0 (`libretro/pcsx_rearmed`), see `assets/licenses/pcsx-rearmed/`
- **Snes9x 2010 (`libsnes9x2010.so`)** — Non-commercial / Snes9x License (`libretro/snes9x2010`)
- **mGBA (`libmgba.so`)** — MPL-2.0 (`mgba-emu/mgba`)
- **Genesis Plus GX (`libgenesis_plus_gx.so`)** — Non-commercial / Genesis Plus GX License (`libretro/Genesis-Plus-GX`)
- **FinalBurn Neo (`libfbneo_libretro.so`)** — Non-commercial / FBNeo License (`libretro/FBNeo`)
- **FB Alpha 2012 (`libfbalpha2012_libretro.so`)** — Non-commercial / FBA License (`libretro/fbalpha2012`)
- **Mupen64Plus-Next GLES3 (`libmupen64plus_next_gles3.so`)** — GPL-2.0 (`libretro/mupen64plus-libretro-nx`)
- **melonDS (`libmelonds.so`)** — GPL-3.0 (`melonDS-emu/melonDS` / `libretro/melonDS`)
- **PPSSPP (`libppsspp.so`)** — GPL-2.0 (`hrydgard/ppsspp`)
- **Flycast (`libflycast.so`)** — GPL-2.0 (`flyinghead/flycast`)
- **YabaSanshiro (`libyabasanshiro.so`)** — GPL-2.0 (`devmiyax/yabause`)
- **Dolphin (`libdolphin.so`)** — GPL-2.0 (`dolphin-emu/dolphin`)
- **Play! (`libplay.so`)** — BSD-2-Clause (`jpd002/Play-`) — experimental PS2 core

> No commercial ROMs, BIOS files, or copyrighted game assets are included in this repository or in any release APK. Users supply their own legally owned files.
