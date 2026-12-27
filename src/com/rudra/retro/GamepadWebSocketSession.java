package com.rudra.retro;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Minimal RFC 6455 WebSocket session for low-latency phone gamepad inputs.
 * Authenticates the paired session token on the first frame so tokens stay out of URLs.
 */
final class GamepadWebSocketSession {
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 1024;

    interface Bridge {
        boolean isRunning();
        boolean acceptToken(String token);
        boolean allowRate(String token);
        void onActivity();
        void onDisconnect(String token);
    }

    private GamepadWebSocketSession() { }

    static boolean isUpgradeRequest(String method, String path, Map<String, String> headers) {
        if (!"GET".equals(method) || !"/ws/gamepad".equals(path)) return false;
        String upgrade = headers.get("upgrade");
        String connection = headers.get("connection");
        String version = headers.get("sec-websocket-version");
        String key = headers.get("sec-websocket-key");
        boolean hasUpgradeToken = false;
        if (connection != null) {
            for (String part : connection.split(",")) {
                if ("upgrade".equalsIgnoreCase(part.trim())) { hasUpgradeToken = true; break; }
            }
        }
        return upgrade != null && "websocket".equalsIgnoreCase(upgrade.trim())
                && hasUpgradeToken
                && (version == null || "13".equals(version.trim()))
                && key != null && !key.trim().isEmpty();
    }

    static void serve(Socket client, InputStream in, OutputStream out,
            Map<String, String> headers, Bridge bridge) throws IOException {
        String key = headers.get("sec-websocket-key").trim();
        String accept;
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII));
            accept = Base64.encodeToString(digest, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IOException("WebSocket digest unavailable", e);
        }

        String handshake = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(handshake.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        final long authDeadlineNanos = System.nanoTime() + 5_000_000_000L;
        client.setSoTimeout(5_000);
        String authedToken = null;
        boolean awaitingPong = false;
        ByteArrayOutputStream fragmentBuf = null;
        boolean fragmentActive = false;
        try {
            while (bridge.isRunning() && !client.isClosed()) {
                if (authedToken == null) {
                    long remainingMs = (authDeadlineNanos - System.nanoTime()) / 1_000_000L;
                    if (remainingMs <= 0L) {
                        sendClose(out, 1008);
                        break;
                    }
                    client.setSoTimeout((int) Math.max(1L, Math.min(5_000L, remainingMs)));
                }
                int b0;
                try {
                    b0 = in.read();
                } catch (SocketTimeoutException timeout) {
                    if (authedToken == null || awaitingPong) break;
                    awaitingPong = true;
                    sendFrame(out, 0x9, new byte[0]);
                    continue;
                }
                if (b0 < 0) break;
                int b1 = readByte(in);
                // Reject non-zero RSV bits (no negotiated extensions).
                if ((b0 & 0x70) != 0) { sendClose(out, 1002); break; }
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                int len = b1 & 0x7F;
                if (!masked) {
                    sendClose(out, 1002);
                    break;
                }
                if (len == 126) {
                    len = (readByte(in) << 8) | readByte(in);
                } else if (len == 127) {
                    sendClose(out, 1009);
                    break;
                }
                if (len > MAX_FRAME_BYTES) {
                    sendClose(out, 1009);
                    break;
                }
                byte[] maskKey = new byte[4];
                readExact(in, maskKey, 4);
                byte[] payload = new byte[len];
                readExact(in, payload, len);
                for (int i = 0; i < len; i++) payload[i] ^= maskKey[i & 3];

                if (opcode == 0x8) {
                    if (!fin || len > 125) break;
                    sendClose(out, 1000);
                    break;
                }
                if (opcode == 0x9) {
                    if (!fin || len > 125) { sendClose(out, 1002); break; }
                    if (authedToken == null && System.nanoTime() >= authDeadlineNanos) {
                        sendClose(out, 1008);
                        break;
                    }
                    sendFrame(out, 0xA, payload);
                    continue;
                }
                if (opcode == 0xA) {
                    if (!fin || len > 125) { sendClose(out, 1002); break; }
                    if (awaitingPong) awaitingPong = false;
                    else if (authedToken == null) break;
                    continue;
                }
                byte[] messageBytes;
                if (opcode == 0x1) {
                    if (fragmentActive) {
                        sendClose(out, 1002);
                        break;
                    }
                    if (!fin) {
                        if (fragmentBuf == null) fragmentBuf = new ByteArrayOutputStream(MAX_FRAME_BYTES);
                        fragmentBuf.reset();
                        fragmentBuf.write(payload, 0, payload.length);
                        fragmentActive = true;
                        continue;
                    }
                    messageBytes = payload;
                } else if (opcode == 0x0) {
                    if (!fragmentActive || fragmentBuf == null
                            || fragmentBuf.size() + payload.length > MAX_FRAME_BYTES) {
                        sendClose(out, 1002);
                        break;
                    }
                    fragmentBuf.write(payload, 0, payload.length);
                    if (!fin) continue;
                    messageBytes = fragmentBuf.toByteArray();
                    fragmentBuf.reset();
                    fragmentActive = false;
                } else {
                    sendClose(out, 1003);
                    break;
                }

                awaitingPong = false;
                Integer parsedId = null;
                try {
                    JSONObject req = new JSONObject(new String(messageBytes, StandardCharsets.UTF_8));
                    int msgId = req.optInt("id", 0);
                    parsedId = msgId;
                    String action = req.optString("action", "");
                    boolean justAuthed = false;
                    if (authedToken == null) {
                        String candidate = req.optString("token", "");
                        if (!bridge.acceptToken(candidate)) {
                            JSONObject err = new JSONObject().put("id", msgId).put("error", "Pair first").put("expired", true);
                            sendText(out, err.toString());
                            sendClose(out, 1008);
                            break;
                        }
                        authedToken = candidate;
                        justAuthed = true;
                        client.setSoTimeout(15_000);
                    } else if (!bridge.acceptToken(authedToken)) {
                        JSONObject err = new JSONObject().put("id", msgId).put("error", "Session expired").put("expired", true);
                        sendText(out, err.toString());
                        sendClose(out, 1008);
                        break;
                    }
                    if (justAuthed && "auth".equals(action)) {
                        bridge.onActivity();
                        sendText(out, new JSONObject().put("id", msgId).put("ok", true).toString());
                        continue;
                    }
                    if (!bridge.allowRate(authedToken)) {
                        sendText(out, new JSONObject().put("id", msgId).put("error", "Controller request rate exceeded").toString());
                        continue;
                    }
                    if ("auth".equals(action)) {
                        bridge.onActivity();
                        sendText(out, new JSONObject().put("id", msgId).put("ok", true).toString());
                        continue;
                    }
                    String reply = RetroInputHub.request(authedToken, action, req);
                    if (!reply.contains("Unsupported controller request")) bridge.onActivity();
                    JSONObject outJson = new JSONObject(reply);
                    outJson.put("id", msgId);
                    sendText(out, outJson.toString());
                } catch (IOException io) {
                    throw io;
                } catch (Exception ignored) {
                    if (parsedId != null) {
                        sendText(out, "{\"id\":" + parsedId + ",\"error\":\"Invalid controller message\"}");
                    } else {
                        sendText(out, "{\"error\":\"Invalid controller message\"}");
                    }
                }
            }
        } finally {
            if (authedToken != null) bridge.onDisconnect(authedToken);
        }
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static void readExact(InputStream in, byte[] dst, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(dst, off, len - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private static void sendText(OutputStream out, String json) throws IOException {
        sendFrame(out, 0x1, json.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendClose(OutputStream out, int code) throws IOException {
        sendFrame(out, 0x8, new byte[]{(byte) ((code >> 8) & 0xFF), (byte) (code & 0xFF)});
    }

    private static void sendFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        out.write(0x80 | (opcode & 0x0F));
        int len = payload.length;
        if (len < 126) {
            out.write(len);
        } else {
            out.write(126);
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
        }
        if (len > 0) out.write(payload);
        out.flush();
    }
}
