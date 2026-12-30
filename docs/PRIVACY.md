# Privacy Policy — Rudra Retro

**Effective Date:** December 30, 2026  
**Package ID:** `com.rudra.retro`  
**Repository:** https://github.com/rohitdev963/rudra-retro

Rudra Retro is a **BYO-ROMs** (bring your own legally owned game files) retro console frontend and emulator built with zero ads, zero analytics, and zero account tracking.

## What Data We Collect
- **Personal data:** None. Rudra Retro does not include analytics SDKs, ad networks, crash-reporting trackers, or cloud telemetry.
- **ROM files & saves:** Never uploaded anywhere. All ROM scanning, save states, SRAM files, memory cards, and BIOS files remain strictly on your device.

## Permissions & Network Usage
Rudra Retro requests `INTERNET`, `ACCESS_NETWORK_STATE`, and `ACCESS_WIFI_STATE` solely for optional user-triggered features:
1. **Online Box Art & Cheat Catalogs:** When browsing or tapping fetch/search, only the **stripped game title/filename** is requested from public Libretro thumbnail/cheat repositories (`thumbnails.libretro.com` and GitHub). ROM file contents are never sent.
2. **Wireless QR Phone Gamepad & Local Upload Server:** Starts an optional HTTP/WebSocket server strictly on your **local Wi-Fi LAN (`port 8766`)** so another phone browser can act as a controller or upload files directly to your device.
3. **RetroAchievements (Optional):** Disabled unless you explicitly sign in with your own `RetroAchievements.org` credentials, which are stored locally on your device.

`VIBRATE` is used solely for optional tactile haptic feedback on on-screen controls and dials.

## Local Storage & Deletion
All preferences, favorites, covers, cheats, and save states are stored in app-private storage (`allowBackup="false"`). You can clear cached metadata from **Settings → Library & Downloads**, remove folders anytime, or uninstall the app to remove all local app data.

## Third-Party Services
Optional network features contact:
- Libretro Thumbnails (`thumbnails.libretro.com`) / GitHub public cheat & thumbnail catalogs
- RetroAchievements (`retroachievements.org`, only if signed in by the user)

Each service is governed by its own privacy policy.

## Children's Privacy
Rudra Retro does not knowingly collect personal information from anyone, including children under 13.

## Contact
Questions or issues: https://github.com/rohitdev963/rudra-retro/issues
