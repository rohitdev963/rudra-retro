package com.rudra.retro;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Lightweight loopback UDP bridge between PhoneCompanionServer (main process) and RetroPlayerActivity (:retro). */
final class RetroInputIpc {
    interface PrefSyncListener {
        void onPrefSync(String store, String key, String type, String value);
    }

    private static final int MAIN_PORT = 41983;
    private static final int RETRO_PORT = 41984;
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static volatile boolean mainListenerStarted;
    private static volatile boolean retroListenerStarted;
    private static volatile String ipcSecret;
    private static volatile Context appContext;
    private static volatile PrefSyncListener prefSyncListener;
    private static DatagramSocket sendSocket;
    private static DatagramPacket sendPacket;
    private static final AtomicLong PAD_SEQ = new AtomicLong(System.currentTimeMillis() * 1000L);
    private static volatile String pendingPadPayload;
    private static final AtomicBoolean padDrainScheduled = new AtomicBoolean();
    private static final ExecutorService SEND_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Detox-RetroIpc-Send");
        t.setDaemon(true);
        return t;
    });

    private RetroInputIpc() {}

    static void setPrefSyncListener(PrefSyncListener listener) {
        prefSyncListener = listener;
    }

    static void init(Context context) {
        if (context == null) return;
        if (appContext == null) appContext = context.getApplicationContext();
        if (ipcSecret != null) return;
        synchronized (RetroInputIpc.class) {
            if (ipcSecret != null) return;
            File filesDir = context.getApplicationContext().getFilesDir();
            if (filesDir != null && !filesDir.isDirectory()) filesDir.mkdirs();
            File keyFile = new File(filesDir, ".retro-ipc-key");
            File lockFile = new File(filesDir, ".retro-ipc-key.lock");
            try (RandomAccessFile raf = new RandomAccessFile(lockFile, "rw");
                 FileLock ignored = raf.getChannel().lock()) {
                String existing = readSecret(keyFile);
                if (existing != null) {
                    ipcSecret = existing;
                    return;
                }
                byte[] raw = new byte[16];
                new SecureRandom().nextBytes(raw);
                StringBuilder hex = new StringBuilder(32);
                for (byte b : raw) hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
                String created = hex.toString();
                File tmp = new File(filesDir, ".retro-ipc-key." + android.os.Process.myPid() + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(created.getBytes(StandardCharsets.US_ASCII));
                    out.getFD().sync();
                }
                if (keyFile.exists() || !tmp.renameTo(keyFile)) {
                    tmp.delete();
                    String raced = readSecret(keyFile);
                    if (raced != null) created = raced;
                }
                ipcSecret = created;
            } catch (Exception ignored) {
                String existing = readSecret(keyFile);
                if (existing != null) ipcSecret = existing;
            }
        }
    }

    private static String readSecret(File keyFile) {
        if (!keyFile.isFile() || keyFile.length() < 16 || keyFile.length() > 128) return null;
        byte[] buf = new byte[(int) keyFile.length()];
        try (FileInputStream in = new FileInputStream(keyFile)) {
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n < 0) break;
                total += n;
            }
            String s = new String(buf, 0, total, StandardCharsets.US_ASCII).trim();
            return s.length() >= 16 ? s : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    static void ensureMainListener() {
        if (mainListenerStarted || DetoxApplication.isRetroProcess()) return;
        synchronized (RetroInputIpc.class) {
            if (mainListenerStarted) return;
            mainListenerStarted = true;
            DatagramSocket prebound = tryBind(MAIN_PORT);
            Thread t = new Thread(() -> listenLoop(MAIN_PORT, true, prebound), "Detox-RetroIpc-Main");
            t.setDaemon(true);
            t.start();
        }
    }

    static void ensureRetroListener() {
        if (retroListenerStarted || !DetoxApplication.isRetroProcess()) return;
        synchronized (RetroInputIpc.class) {
            if (retroListenerStarted) return;
            retroListenerStarted = true;
            DatagramSocket prebound = tryBind(RETRO_PORT);
            Thread t = new Thread(() -> listenLoop(RETRO_PORT, false, prebound), "Detox-RetroIpc-Retro");
            t.setDaemon(true);
            t.start();
        }
    }

    private static DatagramSocket tryBind(int port) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(LOOPBACK, port));
            return socket;
        } catch (IOException ignored) {
            if (socket != null) socket.close();
            return null;
        }
    }

    static void sendActive(boolean active, String platform) {
        if (!DetoxApplication.isRetroProcess()) return;
        String cleanPlatform = safeField(platform);
        String msg = "ACTIVE|" + (active ? "1" : "0") + "|" + (cleanPlatform.isEmpty() ? "NES" : cleanPlatform);
        send(MAIN_PORT, msg);
    }

    static void sendPhysicalCount(int count, int slotMask) {
        if (!DetoxApplication.isRetroProcess()) return;
        send(MAIN_PORT, "PHYS|" + Math.max(0, count) + "|" + (slotMask & 3));
    }

    static void sendPrefSync(String store, String key, String type, String value) {
        if (!DetoxApplication.isRetroProcess()) return;
        String msg = "PREF|" + escapeField(store) + "|" + escapeField(key) + "|" + escapeField(type) + "|" + escapeField(value);
        send(MAIN_PORT, msg);
    }

    static void sendQueryActive() {
        if (DetoxApplication.isRetroProcess()) return;
        send(RETRO_PORT, "QUERY");
    }

    static void sendQueryServer() {
        if (!DetoxApplication.isRetroProcess()) return;
        send(MAIN_PORT, "QUERY_SERVER");
    }

    static void sendServer(String url, String pin, String pairingUrl) {
        if (DetoxApplication.isRetroProcess()) return;
        String msg = "SERVER|" + safeField(url) + "|" + safeField(pin) + "|" + safeField(pairingUrl);
        send(RETRO_PORT, msg);
    }

    private static String safeField(String v) {
        return v == null ? "" : v.replace('|', ' ').trim();
    }

    private static String escapeField(String v) {
        if (v == null || v.isEmpty()) return "";
        StringBuilder out = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '%') out.append("%25");
            else if (c == '|') out.append("%7C");
            else if (c == '\n') out.append("%0A");
            else if (c == '\r') out.append("%0D");
            else out.append(c);
        }
        return out.toString();
    }

    private static String unescapeField(String v) {
        if (v == null || v.indexOf('%') < 0) return v == null ? "" : v;
        StringBuilder out = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '%' && i + 2 < v.length()) {
                String hex = v.substring(i + 1, i + 3);
                if ("25".equals(hex)) { out.append('%'); i += 2; continue; }
                if ("7C".equals(hex)) { out.append('|'); i += 2; continue; }
                if ("0A".equals(hex)) { out.append('\n'); i += 2; continue; }
                if ("0D".equals(hex)) { out.append('\r'); i += 2; continue; }
            }
            out.append(c);
        }
        return out.toString();
    }

    static void sendPad(int p1, int p2, int ax1, int ay1, int rx1, int ry1,
            int ax2, int ay2, int rx2, int ry2, boolean pause, int occupiedSlots) {
        if (DetoxApplication.isRetroProcess()) return;
        final String prefix = "PAD|" + p1 + "|" + p2 + "|" + ax1 + "|" + ay1 + "|" + rx1 + "|" + ry1
                + "|" + (pause ? "1" : "0") + "|";
        final String suffix = "|" + ax2 + "|" + ay2 + "|" + rx2 + "|" + ry2
                + "|" + (occupiedSlots & 3);
        if (pause) {
            // Allocate sequence number on the single sender thread so pause never trails a newer seq.
            SEND_EXECUTOR.execute(() -> sendNow(RETRO_PORT, prefix + PAD_SEQ.incrementAndGet() + suffix));
            return;
        }
        // Coalesce rapid non-pause PAD snapshots so stalls never replay stale button states.
        pendingPadPayload = prefix + "\0" + suffix;
        if (padDrainScheduled.compareAndSet(false, true)) {
            SEND_EXECUTOR.execute(() -> {
                while (true) {
                    String latest = pendingPadPayload;
                    pendingPadPayload = null;
                    if (latest != null) {
                        int sep = latest.indexOf('\0');
                        String wire = sep >= 0
                                ? latest.substring(0, sep) + PAD_SEQ.incrementAndGet() + latest.substring(sep + 1)
                                : latest;
                        sendNow(RETRO_PORT, wire);
                    }
                    padDrainScheduled.set(false);
                    if (pendingPadPayload == null || !padDrainScheduled.compareAndSet(false, true)) break;
                }
            });
        }
    }

    static void sendStateCommand(int cmd) {
        if (DetoxApplication.isRetroProcess()) return;
        send(RETRO_PORT, "STATE|" + cmd);
    }

    private static void send(int port, String payload) {
        SEND_EXECUTOR.execute(() -> sendNow(port, payload));
    }

    private static void sendNow(int port, String payload) {
        try {
            if (sendSocket == null || sendSocket.isClosed()) sendSocket = new DatagramSocket();
            String secret = ipcSecret;
            if (secret == null) return;
            String wire = secret + "|" + payload;
            byte[] data = wire.getBytes(StandardCharsets.UTF_8);
            if (sendPacket == null) sendPacket = new DatagramPacket(data, data.length, LOOPBACK, port);
            else {
                sendPacket.setData(data, 0, data.length);
                sendPacket.setAddress(LOOPBACK);
                sendPacket.setPort(port);
            }
            sendSocket.send(sendPacket);
        } catch (Exception ignored) {
            if (sendSocket != null) {
                sendSocket.close();
                sendSocket = null;
            }
            sendPacket = null;
        }
    }

    private static void listenLoop(int port, boolean isMain, DatagramSocket prebound) {
        DatagramSocket candidate = prebound;
        for (int attempt = 0; attempt < 10; attempt++) {
            DatagramSocket socket = candidate != null ? candidate : tryBind(port);
            candidate = null;
            if (socket != null) {
                try (DatagramSocket managed = socket) {
                    byte[] buf = new byte[4096];
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    while (true) {
                        packet.setLength(buf.length);
                        managed.receive(packet);
                        String raw = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                        String msg = unwrapAuthenticated(raw);
                        if (msg == null) continue;
                        if (isMain) handleMainMessage(msg);
                        else handleRetroMessage(msg);
                    }
                } catch (Exception ignored) {
                }
            }
            if (attempt < 9) {
                try { Thread.sleep(150L); }
                catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (isMain) mainListenerStarted = false;
        else retroListenerStarted = false;
    }

    private static String unwrapAuthenticated(String raw) {
        String expected = ipcSecret;
        // Fail closed until IPC secret is initialized so loopback packets cannot bypass auth.
        if (expected == null) return null;
        int sep = raw.indexOf('|');
        if (sep <= 0) return null;
        String supplied = raw.substring(0, sep);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), supplied.getBytes(StandardCharsets.US_ASCII))) {
            return null;
        }
        return raw.substring(sep + 1);
    }

    private static void handleMainMessage(String msg) {
        if ("QUERY_SERVER".equals(msg)) {
            PhoneCompanionServer active = PhoneCompanionServer.activeServer();
            if (active != null && active.isRunning()) {
                sendServer(active.url(), active.pin(), active.pairingUrl());
            } else {
                sendServer("", "", "");
            }
            RetroInputHub.syncRemoteSlots();
            return;
        }
        if (msg.startsWith("PHYS|")) {
            String[] parts = msg.split("\\|", 3);
            try {
                int count = Integer.parseInt(parts[1]);
                int mask = parts.length >= 3 ? Integer.parseInt(parts[2]) : (count <= 0 ? 0 : count == 1 ? 1 : 3);
                RetroInputHub.setPhysicalControllersPresent(count, mask);
            } catch (NumberFormatException ignored) {
            }
            return;
        }
        if (msg.startsWith("PREF|")) {
            String[] parts = msg.split("\\|", 5);
            if (parts.length == 5) {
                String store = unescapeField(parts[1]);
                String key = unescapeField(parts[2]);
                String type = unescapeField(parts[3]);
                String value = unescapeField(parts[4]);
                persistRemotePref(appContext, store, key, type, value);
                PrefSyncListener listener = prefSyncListener;
                if (listener != null) listener.onPrefSync(store, key, type, value);
            }
            return;
        }
        if (!msg.startsWith("ACTIVE|")) return;
        String[] parts = msg.split("\\|", 3);
        if (parts.length < 3) return;
        RetroInputHub.applyRemoteActive("1".equals(parts[1]), parts[2]);
    }

    private static void handleRetroMessage(String msg) {
        if ("QUERY".equals(msg)) {
            sendActive(RetroInputHub.active(), RetroInputHub.currentPlatformName());
            sendPhysicalCount(RetroInputHub.physicalControllersPresent(), RetroInputHub.physicalOccupiedSlots());
            return;
        }
        if (msg.startsWith("SERVER|")) {
            String[] parts = msg.split("\\|", 4);
            if (parts.length >= 4) RetroInputHub.applyRemoteServer(parts[1], parts[2], parts[3]);
            return;
        }
        if (msg.startsWith("STATE|")) {
            try {
                RetroInputHub.applyRemoteStateCommand(Integer.parseInt(msg.substring("STATE|".length())));
            } catch (NumberFormatException ignored) {
            }
            return;
        }
        if (!msg.startsWith("PAD|")) return;
        String[] parts = msg.split("\\|", 14);
        if (parts.length < 8) return;
        try {
            int p1 = Integer.parseInt(parts[1]);
            int p2 = Integer.parseInt(parts[2]);
            int ax1 = Integer.parseInt(parts[3]);
            int ay1 = Integer.parseInt(parts[4]);
            int rx1 = Integer.parseInt(parts[5]);
            int ry1 = Integer.parseInt(parts[6]);
            boolean pause = "1".equals(parts[7]);
            long seq = parts.length >= 9 ? Long.parseLong(parts[8]) : 0L;
            int ax2 = parts.length >= 13 ? Integer.parseInt(parts[9]) : 0;
            int ay2 = parts.length >= 13 ? Integer.parseInt(parts[10]) : 0;
            int rx2 = parts.length >= 13 ? Integer.parseInt(parts[11]) : 0;
            int ry2 = parts.length >= 13 ? Integer.parseInt(parts[12]) : 0;
            int slots = parts.length >= 14 ? Integer.parseInt(parts[13]) : ((p1 != 0 ? 1 : 0) | (p2 != 0 ? 2 : 0));
            RetroInputHub.applyRemotePad(p1, p2, ax1, ay1, rx1, ry1, ax2, ay2, rx2, ry2, pause, seq, slots);
        } catch (NumberFormatException ignored) {
        }
    }

    private static void persistRemotePref(Context context, String store, String key, String type, String value) {
        if (context == null || key == null || key.isEmpty() || type == null) return;
        if (!("config".equals(store) || "detox_retro_emulators".equals(store) || "detox_retro".equals(store))) return;
        android.content.SharedPreferences sp = context.getSharedPreferences(store, Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor ed = sp.edit();
        if ("bool".equals(type)) ed.putBoolean(key, "1".equals(value) || "true".equalsIgnoreCase(value));
        else if ("int".equals(type)) {
            try { ed.putInt(key, Integer.parseInt(value)); } catch (NumberFormatException ignored) { return; }
        } else if ("long".equals(type)) {
            try { ed.putLong(key, Long.parseLong(value)); } catch (NumberFormatException ignored) { return; }
        } else if ("float".equals(type)) {
            try { ed.putFloat(key, Float.parseFloat(value)); } catch (NumberFormatException ignored) { return; }
        } else if ("str".equals(type)) {
            ed.putString(key, value == null ? "" : value);
        } else {
            return;
        }
        ed.apply();
    }
}
