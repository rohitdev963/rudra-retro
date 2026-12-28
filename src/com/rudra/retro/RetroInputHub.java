package com.rudra.retro;

import android.os.SystemClock;
import org.json.JSONObject;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Phone input is state only. The sole consumer is Detox's own foreground Retro player. */
final class RetroInputHub {
    private static final class RemotePadSnapshot {
        static final RemotePadSnapshot EMPTY = new RemotePadSnapshot(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0L, 0L);
        final int p1, p2, ax1, ay1, rx1, ry1, ax2, ay2, rx2, ry2;
        final long at, seq;
        RemotePadSnapshot(int p1, int p2, int ax1, int ay1, int rx1, int ry1,
                int ax2, int ay2, int rx2, int ry2, long at, long seq) {
            this.p1 = p1; this.p2 = p2;
            this.ax1 = ax1; this.ay1 = ay1; this.rx1 = rx1; this.ry1 = ry1;
            this.ax2 = ax2; this.ay2 = ay2; this.rx2 = rx2; this.ry2 = ry2;
            this.at = at; this.seq = seq;
        }
        boolean activeInputs() {
            return p1 != 0 || p2 != 0 || ax1 != 0 || ay1 != 0 || rx1 != 0 || ry1 != 0
                    || ax2 != 0 || ay2 != 0 || rx2 != 0 || ry2 != 0;
        }
        boolean timedOut() {
            return activeInputs() && SystemClock.elapsedRealtime() - at >= RetroPadState.RELEASE_MS;
        }
        boolean occupiedTimedOut() {
            return at > 0L && SystemClock.elapsedRealtime() - at >= RetroPadState.LEASE_MS;
        }
    }

    static final RetroPadState PADS = new RetroPadState();
    static final RetroPadState VIRTUAL_PAD = new RetroPadState();
    private static final String VIRTUAL_OWNER = "virtual:p1";
    private static long virtualSeq;
    private static int virtualLastMask;
    private static volatile boolean playing;
    private static volatile boolean activeFromRemote;
    private static final AtomicBoolean pauseRequested = new AtomicBoolean();
    private static final AtomicInteger pendingStateCommand = new AtomicInteger();
    private static volatile RemotePadSnapshot remotePad = RemotePadSnapshot.EMPTY;
    private static volatile int remoteOccupiedSlots;
    private static final int[] padAnalogX = new int[2], padAnalogY = new int[2], padRightAnalogX = new int[2], padRightAnalogY = new int[2];
    private static volatile long physicalState;
    private static volatile String remoteServerUrl = "", remoteServerPin = "", remotePairingUrl = "";
    private static volatile long lastQueryAt, lastRemoteActiveAt;
    private static String currentPlatform = "NES";

    static synchronized void active(boolean value, boolean ps1) { active(value, ps1 ? "PlayStation" : "NES"); }
    static synchronized void active(boolean value, String platform) {
        playing = value;
        activeFromRemote = false;
        currentPlatform = platform == null ? "NES" : platform;
        if (!value) {
            pauseRequested.set(false);
            pendingStateCommand.set(0);
            remotePad = RemotePadSnapshot.EMPTY;
            remoteOccupiedSlots = 0;
            clearAnalogArrays();
        }
        PADS.clearButtons();
        clearVirtualInput();
        if (DetoxApplication.isRetroProcess()) {
            RetroInputIpc.ensureRetroListener();
            RetroInputIpc.sendActive(value, currentPlatform);
            if (value) RetroInputIpc.sendQueryServer();
        }
    }

    static synchronized void applyRemoteActive(boolean value, String platform) {
        playing = value;
        activeFromRemote = value;
        if (value) lastRemoteActiveAt = SystemClock.elapsedRealtime();
        currentPlatform = platform == null ? "NES" : platform;
        if (!value) {
            pauseRequested.set(false);
            pendingStateCommand.set(0);
            remotePad = RemotePadSnapshot.EMPTY;
            remoteOccupiedSlots = 0;
            clearAnalogArrays();
        }
        PADS.clearButtons();
        clearVirtualInput();
    }

    static synchronized void setVirtualMask(int mask) {
        int allowed = hasTriggers() ? 0x3fff
                : (extendedButtons() ? 0xfff : 0xff);
        int clean = playing ? (mask & allowed) : 0;
        long now = SystemClock.elapsedRealtime();
        if (VIRTUAL_PAD.slot(VIRTUAL_OWNER, now) == 0) {
            VIRTUAL_PAD.claimPreferred(VIRTUAL_OWNER, false, now, 1);
        }
        if (clean == virtualLastMask && clean != 0) {
            VIRTUAL_PAD.touch(VIRTUAL_OWNER, now);
            return;
        }
        virtualLastMask = clean;
        VIRTUAL_PAD.update(VIRTUAL_OWNER, ++virtualSeq, clean, now, true, false, extendedButtons());
    }

    static synchronized void clearVirtualInput() {
        virtualLastMask = 0;
        VIRTUAL_PAD.clearButtons();
    }

    static synchronized int consumeVirtualMask(long now) {
        if (!playing) return 0;
        return VIRTUAL_PAD.mask(1, now);
    }

    static boolean hasActiveRemoteInput() {
        if (!playing) return false;
        RemotePadSnapshot snap = remotePad;
        return !snap.timedOut() && snap.activeInputs();
    }

    private static void clearAnalogArrays() {
        padAnalogX[0] = padAnalogX[1] = 0;
        padAnalogY[0] = padAnalogY[1] = 0;
        padRightAnalogX[0] = padRightAnalogX[1] = 0;
        padRightAnalogY[0] = padRightAnalogY[1] = 0;
    }

    static void setPhysicalControllersPresent(int count, int slotMask) {
        int clamped = Math.max(0, count);
        int cleanMask = clamped == 0 ? 0 : (slotMask & 3);
        physicalState = ((long) clamped << 2) | cleanMask;
        if (DetoxApplication.isRetroProcess()) {
            RetroInputIpc.sendPhysicalCount(clamped, cleanMask);
        }
    }

    static int physicalControllersPresent() {
        return (int) (physicalState >>> 2);
    }

    static int physicalOccupiedSlots() {
        return (int) (physicalState & 3L);
    }

    static boolean isRemoteSlotOccupied(int slot) {
        if (!playing || (slot != 1 && slot != 2)) return false;
        RemotePadSnapshot snap = remotePad;
        if (snap.occupiedTimedOut()) return false;
        int bit = 1 << (slot - 1);
        return (remoteOccupiedSlots & bit) != 0 || remoteMask(slot) != 0;
    }

    static synchronized void syncRemoteSlots() {
        if (DetoxApplication.isRetroProcess()) return;
        long now = SystemClock.elapsedRealtime();
        int expired = PADS.expireState(now);
        clearExpiredAnalog(expired, PADS.count(now));
        if (expired != 0 || PADS.count(now) > 0) {
            sendPadSnapshot(now, false);
        }
    }

    static synchronized void releasePhone(String token) {
        if (token == null || token.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        String owner = "phone:" + token;
        int s = PADS.slot(owner, now);
        if (s == 1 || s == 2) {
            int idx = s - 1;
            padAnalogX[idx] = padAnalogY[idx] = padRightAnalogX[idx] = padRightAnalogY[idx] = 0;
        }
        PADS.release(owner);
        if (PADS.count(now) == 0) clearAnalogArrays();
        if (!DetoxApplication.isRetroProcess()) sendPadSnapshot(now, false);
    }

    static synchronized void clearAllPhones(Iterable<String> tokens) {
        clearAnalogArrays();
        if (tokens != null) {
            for (String token : tokens) {
                if (token != null && !token.isEmpty()) PADS.release("phone:" + token);
            }
        }
        if (!DetoxApplication.isRetroProcess()) {
            RetroInputIpc.sendPad(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, 0);
        }
    }

    private static void clearExpiredAnalog(int expiredFlags, int activeCount) {
        if ((expiredFlags & 2) != 0 || activeCount == 0) {
            padAnalogX[0] = padAnalogY[0] = padRightAnalogX[0] = padRightAnalogY[0] = 0;
        }
        if ((expiredFlags & 4) != 0 || activeCount == 0) {
            padAnalogX[1] = padAnalogY[1] = padRightAnalogX[1] = padRightAnalogY[1] = 0;
        }
    }

    static void applyRemoteServer(String url, String pin, String pairing) {
        remoteServerUrl = url == null ? "" : url;
        remoteServerPin = pin == null ? "" : pin;
        remotePairingUrl = pairing == null ? "" : pairing;
    }
    static String remoteServerUrl() { return remoteServerUrl; }
    static String remoteServerPin() { return remoteServerPin; }
    static String remotePairingUrl() { return remotePairingUrl; }
    static String currentPlatformName() { return currentPlatform; }

    static synchronized void applyRemotePad(int p1, int p2, int ax1, int ay1, int rx1, int ry1,
            int ax2, int ay2, int rx2, int ry2, boolean pause, long seq, int occupiedSlots) {
        if (!playing) {
            remotePad = RemotePadSnapshot.EMPTY;
            remoteOccupiedSlots = 0;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        RemotePadSnapshot prev = remotePad;
        boolean seqExpired = prev.at > 0L && now - prev.at >= RetroPadState.LEASE_MS;
        if (!seqExpired && seq > 0 && prev.seq > 0 && seq <= prev.seq) return;
        if (pause) pauseRequested.set(true);
        remoteOccupiedSlots = occupiedSlots & 3;
        remotePad = new RemotePadSnapshot(p1, p2, ax1, ay1, rx1, ry1, ax2, ay2, rx2, ry2,
                now, seq > 0 ? seq : (seqExpired ? 0L : prev.seq));
    }

    static int remoteMask(int slot) {
        if (!playing) return 0;
        RemotePadSnapshot snap = remotePad;
        if (snap.timedOut()) return 0;
        return slot == 1 ? snap.p1 : slot == 2 ? snap.p2 : 0;
    }

    static int analogX() { return analogX(1); }
    static int analogY() { return analogY(1); }
    static int rightAnalogX() { return rightAnalogX(1); }
    static int rightAnalogY() { return rightAnalogY(1); }

    static int analogX(int slot) {
        if (!playing || slot < 1 || slot > 2) return 0;
        RemotePadSnapshot snap = remotePad;
        int remoteVal = snap.timedOut() ? 0 : (slot == 1 ? snap.ax1 : snap.ax2);
        return remoteVal != 0 ? remoteVal : padAnalogX[slot - 1];
    }
    static int analogY(int slot) {
        if (!playing || slot < 1 || slot > 2) return 0;
        RemotePadSnapshot snap = remotePad;
        int remoteVal = snap.timedOut() ? 0 : (slot == 1 ? snap.ay1 : snap.ay2);
        return remoteVal != 0 ? remoteVal : padAnalogY[slot - 1];
    }
    static int rightAnalogX(int slot) {
        if (!playing || slot < 1 || slot > 2) return 0;
        RemotePadSnapshot snap = remotePad;
        int remoteVal = snap.timedOut() ? 0 : (slot == 1 ? snap.rx1 : snap.rx2);
        return remoteVal != 0 ? remoteVal : padRightAnalogX[slot - 1];
    }
    static int rightAnalogY(int slot) {
        if (!playing || slot < 1 || slot > 2) return 0;
        RemotePadSnapshot snap = remotePad;
        int remoteVal = snap.timedOut() ? 0 : (slot == 1 ? snap.ry1 : snap.ry2);
        return remoteVal != 0 ? remoteVal : padRightAnalogY[slot - 1];
    }

    static boolean consumePauseRequest() { return pauseRequested.getAndSet(false); }
    static void applyRemoteStateCommand(int cmd) { if (playing && (cmd == 1 || cmd == 2)) pendingStateCommand.set(cmd); }
    static int consumeStateCommand() { return pendingStateCommand.getAndSet(0); }

    private static String systemSlug() {
        if ("PlayStation".equals(currentPlatform)) return "ps1";
        if ("PS2".equals(currentPlatform)) return "ps2";
        if ("PSP".equals(currentPlatform)) return "psp";
        if ("N64".equals(currentPlatform)) return "n64";
        if ("NDS".equals(currentPlatform)) return "nds";
        if ("Dreamcast".equals(currentPlatform)) return "dc";
        if ("Saturn".equals(currentPlatform)) return "saturn";
        if ("GameCube".equals(currentPlatform)) return "gc";
        if ("Wii".equals(currentPlatform)) return "wii";
        if ("SNES".equals(currentPlatform)) return "snes";
        if ("GBA".equals(currentPlatform)) return "gba";
        if ("GB".equals(currentPlatform)) return "gb";
        if ("GBC".equals(currentPlatform)) return "gbc";
        if ("Genesis".equals(currentPlatform) || "Sega CD".equals(currentPlatform)) return "genesis";
        if ("Master System".equals(currentPlatform) || "SG-1000".equals(currentPlatform)) return "sms";
        if ("Game Gear".equals(currentPlatform)) return "gg";
        if (RetroEmulators.isArcadePlatform(currentPlatform)) return "arcade";
        return "nes";
    }
    private static boolean hasTriggers() {
        return "PlayStation".equals(currentPlatform) || "PS2".equals(currentPlatform)
                || "N64".equals(currentPlatform) || "Saturn".equals(currentPlatform)
                || "GameCube".equals(currentPlatform) || "Wii".equals(currentPlatform)
                || "Dreamcast".equals(currentPlatform);
    }
    private static boolean extendedButtons() {
        return hasTriggers() || "PSP".equals(currentPlatform) || "NDS".equals(currentPlatform)
                || "SNES".equals(currentPlatform) || "GBA".equals(currentPlatform)
                || "Genesis".equals(currentPlatform) || "Sega CD".equals(currentPlatform)
                || RetroEmulators.isArcadePlatform(currentPlatform);
    }
    static boolean active() { return playing; }

    private static void sendPadSnapshot(long now, boolean pause) {
        RetroInputIpc.sendPad(
                PADS.mask(1, now), PADS.mask(2, now),
                padAnalogX[0], padAnalogY[0], padRightAnalogX[0], padRightAnalogY[0],
                padAnalogX[1], padAnalogY[1], padRightAnalogX[1], padRightAnalogY[1],
                pause, PADS.occupiedSlots(now));
    }

    static synchronized String request(String token, String action, JSONObject body) {
        RetroInputIpc.ensureMainListener();
        long now = SystemClock.elapsedRealtime();
        if (!DetoxApplication.isRetroProcess()) {
            if (!playing && now - lastQueryAt >= 400L) {
                lastQueryAt = now;
                RetroInputIpc.sendQueryActive();
            } else if (playing && activeFromRemote) {
                if (now - lastRemoteActiveAt >= 5000L) {
                    applyRemoteActive(false, currentPlatform);
                    lastQueryAt = now;
                    RetroInputIpc.sendQueryActive();
                } else if (now - lastQueryAt >= 2000L) {
                    lastQueryAt = now;
                    RetroInputIpc.sendQueryActive();
                }
            }
        }
        int expired = PADS.expireState(now);
        clearExpiredAnalog(expired, PADS.count(now));
        if (expired != 0) sendPadSnapshot(now, false);
        String owner = "phone:" + token;
        try {
            if ("leave".equals(action)) {
                int s = PADS.slot(owner);
                if (s == 1 || s == 2) {
                    int idx = s - 1;
                    padAnalogX[idx] = padAnalogY[idx] = padRightAnalogX[idx] = padRightAnalogY[idx] = 0;
                }
                PADS.release(owner);
                sendPadSnapshot(now, false);
                return "{\"ok\":true,\"slot\":0}";
            }
            if ("join".equals(action)) {
                long ps = physicalState;
                int phys = (int) (ps >>> 2);
                int physMask = (int) (ps & 3L);
                if (phys > 0 && physMask == 0) physMask = phys == 1 ? 1 : 3;
                int existing = PADS.slot(owner, now);
                int claimed;
                if (existing != 0 && (physMask & (1 << (existing - 1))) == 0) {
                    claimed = PADS.claimPreferred(owner, true, now, existing);
                } else {
                    if (existing != 0) {
                        int oldIdx = existing - 1;
                        padAnalogX[oldIdx] = padAnalogY[oldIdx] = padRightAnalogX[oldIdx] = padRightAnalogY[oldIdx] = 0;
                        PADS.release(owner);
                    }
                    if (phys >= 2 || (physMask & 3) == 3) {
                        claimed = 0;
                    } else {
                        int occupied = PADS.occupiedSlots(now) | physMask;
                        if ((occupied & 1) == 0) claimed = PADS.claimPreferred(owner, true, now, 1);
                        else if ((occupied & 2) == 0) claimed = PADS.claimPreferred(owner, true, now, 2);
                        else claimed = 0;
                    }
                }
                if (claimed == 0) return "{\"error\":\"Both controller slots are occupied\"}";
                sendPadSnapshot(now, false);
            } else if ("input".equals(action)) {
                boolean reset = body.optBoolean("reset", false);
                Object seq = body.opt("seq"), mask = body.opt("mask");
                if (!(seq instanceof Number) || !(mask instanceof Number)
                        || ((seq instanceof Double || seq instanceof Float) && Math.rint(((Number) seq).doubleValue()) != ((Number) seq).doubleValue())
                        || ((seq instanceof Double || seq instanceof Float) && ((Number) seq).doubleValue() >= 9007199254740992.0)
                        || ((mask instanceof Double || mask instanceof Float) && Math.rint(((Number) mask).doubleValue()) != ((Number) mask).doubleValue())
                        || ((mask instanceof Double || mask instanceof Float) && ((Number) mask).doubleValue() >= 9007199254740992.0))
                    return "{\"error\":\"Invalid, stale or expired controller input\"}";
                long seqValue = ((Number) seq).longValue();
                long maskValue = ((Number) mask).longValue();
                if (seqValue < 0 || seqValue >= Long.MAX_VALUE || maskValue < 0L || maskValue > 0x3fffL)
                    return "{\"error\":\"Invalid, stale or expired controller input\"}";
                boolean extended = extendedButtons();
                String expectedLayout = extended ? "ps1" : "nes";
                String layout = body.optString("layout", expectedLayout);
                boolean layoutMismatch = !layout.equals(expectedLayout);
                int buttons = layoutMismatch ? 0 : (int) maskValue;
                if (!extended && buttons > 255)
                    return "{\"error\":\"Invalid, stale or expired controller input\"}";
                if (!PADS.update(owner, seqValue, playing && !reset ? buttons : 0, now, playing, reset, extended))
                    return "{\"error\":\"Invalid, stale or expired controller input\"}";
                int slotIdx = PADS.slot(owner, now) - 1;
                if (slotIdx == 0 || slotIdx == 1) {
                    if (!playing || reset || layoutMismatch) {
                        padAnalogX[slotIdx] = padAnalogY[slotIdx] = padRightAnalogX[slotIdx] = padRightAnalogY[slotIdx] = 0;
                    } else {
                        double lx = body.optDouble("lx", 0.0), ly = body.optDouble("ly", 0.0);
                        double rx = body.optDouble("rx", 0.0), ry = body.optDouble("ry", 0.0);
                        if (!Double.isFinite(lx)) lx = 0.0;
                        if (!Double.isFinite(ly)) ly = 0.0;
                        if (!Double.isFinite(rx)) rx = 0.0;
                        if (!Double.isFinite(ry)) ry = 0.0;
                        padAnalogX[slotIdx] = (int) Math.round(Math.max(-1.0, Math.min(1.0, lx)) * 32767.0);
                        padAnalogY[slotIdx] = (int) Math.round(Math.max(-1.0, Math.min(1.0, ly)) * 32767.0);
                        padRightAnalogX[slotIdx] = (int) Math.round(Math.max(-1.0, Math.min(1.0, rx)) * 32767.0);
                        padRightAnalogY[slotIdx] = (int) Math.round(Math.max(-1.0, Math.min(1.0, ry)) * 32767.0);
                    }
                }
                sendPadSnapshot(now, false);
            } else if ("pause".equals(action)) {
                if (playing) {
                    if (DetoxApplication.isRetroProcess()) pauseRequested.set(true);
                    sendPadSnapshot(now, true);
                }
                return "{\"ok\":true}";
            } else if ("quicksave".equals(action) || "quickload".equals(action)) {
                if (!playing) return "{\"error\":\"Start a game on the TV first\"}";
                int cmd = "quicksave".equals(action) ? 1 : 2;
                if (DetoxApplication.isRetroProcess()) pendingStateCommand.set(cmd);
                RetroInputIpc.sendStateCommand(cmd);
                return "{\"ok\":true,\"command\":\"" + action + "\"}";
            } else if ("status".equals(action)) {
                PADS.touch(owner, now);
                if (PADS.slot(owner, now) != 0) sendPadSnapshot(now, false);
            } else return "{\"error\":\"Unsupported controller request\"}";
            boolean extended = extendedButtons();
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("slot", PADS.slot(owner));
            out.put("players", PADS.count(now));
            out.put("active", playing);
            out.put("layout", extended ? "ps1" : "nes");
            out.put("system", systemSlug());
            if ("join".equals(action)) out.put("lastSeq", Math.max(0L, PADS.sequence(owner, now)));
            out.put("backend", "Rudra " + currentPlatform);
            out.put("buttons", extended ? "cross,circle,select,start,up,down,left,right,square,triangle,l1,r1,l2,r2" : "a,b,select,start,up,down,left,right");
            return out.toString();
        } catch (Exception e) {
            return "{\"error\":\"Invalid controller message\"}";
        }
    }
    private RetroInputHub() {}
}
