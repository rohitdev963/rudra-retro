package com.rudra.retro;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Optional RetroAchievements integration (token-based auth, ROM MD5 lookup & game achievements list). */
final class RetroAchievementsClient {
    private static final String PREFS = "detox_retro";
    private static final String KEY_USER = "ra_username";
    private static final String KEY_TOKEN = "ra_token";
    private static final String KEY_ENABLED = "ra_enabled";
    private static final String ENDPOINT = "https://retroachievements.org/dorequest.php";

    static final class Achievement {
        final int id, points;
        final String title, description, memAddr;
        final boolean unlocked;

        Achievement(int id, String title, String description, int points, boolean unlocked) {
            this(id, title, description, points, unlocked, "");
        }

        Achievement(int id, String title, String description, int points, boolean unlocked, String memAddr) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.points = points;
            this.unlocked = unlocked;
            this.memAddr = memAddr == null ? "" : memAddr;
        }
    }

    static final class AwardResult {
        final boolean success;
        final boolean alreadyUnlocked;
        final int score;
        final String error;

        AwardResult(boolean success, boolean alreadyUnlocked, int score, String error) {
            this.success = success;
            this.alreadyUnlocked = alreadyUnlocked;
            this.score = score;
            this.error = error == null ? "" : error;
        }
    }

    static final class GameAchievements {
        final int gameId;
        final String gameTitle;
        final List<Achievement> items;

        GameAchievements(int gameId, String gameTitle, List<Achievement> items) {
            this.gameId = gameId;
            this.gameTitle = gameTitle;
            this.items = items;
        }

        GameAchievements withUnlocked(int achievementId) {
            List<Achievement> updated = new ArrayList<>(items.size());
            for (Achievement a : items) {
                if (a.id == achievementId && !a.unlocked) {
                    updated.add(new Achievement(a.id, a.title, a.description, a.points, true, a.memAddr));
                } else {
                    updated.add(a);
                }
            }
            return new GameAchievements(gameId, gameTitle, updated);
        }

        int unlockedCount() {
            int n = 0;
            for (Achievement a : items) if (a.unlocked) n++;
            return n;
        }

        int totalPoints() {
            int n = 0;
            for (Achievement a : items) n += a.points;
            return n;
        }

        int unlockedPoints() {
            int n = 0;
            for (Achievement a : items) if (a.unlocked) n += a.points;
            return n;
        }
    }

    private RetroAchievementsClient() {}

    static boolean isLoggedIn(Context context) {
        if (context == null) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        return !prefs.getString(KEY_USER, "").isEmpty() && !prefs.getString(KEY_TOKEN, "").isEmpty();
    }

    static boolean isEnabled(Context context) {
        return isLoggedIn(context) && context.getSharedPreferences(PREFS, 0).getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        if (context != null) context.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    static String username(Context context) {
        return context == null ? "" : context.getSharedPreferences(PREFS, 0).getString(KEY_USER, "");
    }

    static void logout(Context context) {
        if (context == null) return;
        context.getSharedPreferences(PREFS, 0).edit().remove(KEY_USER).remove(KEY_TOKEN).apply();
    }

    static String login(Context context, String user, String password) throws IOException {
        if (user == null || user.trim().isEmpty() || password == null || password.isEmpty()) {
            throw new IOException("Enter both username and password");
        }
        String u = user.trim();
        String body = "r=login&u=" + enc(u) + "&p=" + enc(password);
        JSONObject res = postFormJson(ENDPOINT, body);
        if (!res.optBoolean("Success", false)) {
            String err = res.optString("Error", "Invalid RetroAchievements credentials");
            throw new IOException(err.isEmpty() ? "Login failed" : err);
        }
        String token = res.optString("Token", "");
        String canonicalUser = res.optString("User", u);
        if (token.isEmpty()) throw new IOException("RetroAchievements did not return a session token");
        context.getSharedPreferences(PREFS, 0).edit()
                .putString(KEY_USER, canonicalUser)
                .putString(KEY_TOKEN, token)
                .putBoolean(KEY_ENABLED, true)
                .apply();
        return canonicalUser;
    }

    static GameAchievements fetchForMd5(Context context, String md5) throws IOException {
        if (!isEnabled(context) || md5 == null || md5.isEmpty()) return null;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String user = prefs.getString(KEY_USER, "");
        String token = prefs.getString(KEY_TOKEN, "");
        JSONObject idRes = requestJson(ENDPOINT + "?r=gameid&m=" + enc(md5));
        if (!idRes.optBoolean("Success", false)) {
            String err = idRes.optString("Error", "RetroAchievements lookup failed");
            throw new IOException(err.isEmpty() ? "RetroAchievements lookup failed" : err);
        }
        int gameId = idRes.optInt("GameID", 0);
        if (gameId <= 0) return null;

        JSONObject patch = postFormJson(ENDPOINT, "r=patch&u=" + enc(user) + "&t=" + enc(token) + "&g=" + gameId);
        if (!patch.optBoolean("Success", false)) {
            String err = patch.optString("Error", "RetroAchievements authentication failed");
            throw new IOException(err.isEmpty() ? "RetroAchievements authentication failed" : err);
        }
        JSONObject patchData = patch.optJSONObject("PatchData");
        if (patchData == null) return null;
        String gameTitle = patchData.optString("Title", "");
        JSONArray rawAch = patchData.optJSONArray("Achievements");

        Set<Integer> unlockedIds = new HashSet<>();
        try {
            JSONObject unlocks = postFormJson(ENDPOINT, "r=unlocks&u=" + enc(user) + "&t=" + enc(token) + "&g=" + gameId + "&h=0");
            if (unlocks.optBoolean("Success", false)) {
                JSONArray list = unlocks.optJSONArray("UserUnlocks");
                if (list != null) {
                    for (int i = 0; i < list.length(); i++) unlockedIds.add(list.optInt(i));
                }
            } else {
                android.util.Log.w("DetoxRA", "RetroAchievements unlocks rejected for game " + gameId
                        + ": " + unlocks.optString("Error", "unknown error"));
            }
        } catch (Exception err) {
            android.util.Log.w("DetoxRA", "Could not fetch RetroAchievements unlocks for game " + gameId, err);
        }

        List<Achievement> items = new ArrayList<>();
        if (rawAch != null) {
            for (int i = 0; i < rawAch.length(); i++) {
                JSONObject row = rawAch.optJSONObject(i);
                if (row == null) continue;
                int id = row.optInt("ID", 0);
                if (id <= 0) continue;
                if (row.has("Flags") && row.optInt("Flags", 3) != 3) continue;
                items.add(new Achievement(
                        id,
                        row.optString("Title", "Achievement"),
                        row.optString("Description", ""),
                        row.optInt("Points", 0),
                        unlockedIds.contains(id),
                        row.optString("MemAddr", "")
                ));
            }
        }
        return new GameAchievements(gameId, gameTitle, items);
    }

    /** Starts a live gameplay session on RetroAchievements.org for Rich Presence & unlocking. */
    static boolean startSession(Context context, int gameId) throws IOException {
        if (!isEnabled(context) || gameId <= 0) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String user = prefs.getString(KEY_USER, "");
        String token = prefs.getString(KEY_TOKEN, "");
        String body = "r=startsession&u=" + enc(user) + "&t=" + enc(token) + "&g=" + gameId;
        JSONObject res = postFormJson(ENDPOINT, body);
        return res.optBoolean("Success", false);
    }

    /** Periodic keep-alive ping (every ~2 min while actively playing) updating live Rich Presence. */
    static boolean ping(Context context, int gameId, String richPresence) throws IOException {
        if (!isEnabled(context) || gameId <= 0) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String user = prefs.getString(KEY_USER, "");
        String token = prefs.getString(KEY_TOKEN, "");
        String message = richPresence == null ? "" : richPresence;
        if (message.length() > 250) message = message.substring(0, 250);
        String body = "r=ping&u=" + enc(user) + "&t=" + enc(token) + "&g=" + gameId + "&m=" + enc(message);
        JSONObject res = postFormJson(ENDPOINT, body);
        return res.optBoolean("Success", false);
    }

    /**
     * Submits an achievement unlock to RetroAchievements.org with the official MD5 verification signature:
     * MD5(achievementId + username + (hardcore ? "1" : "0")).
     * Only invoke from a verified rcheevos trigger evaluation (never speculatively).
     */
    static AwardResult awardAchievement(Context context, int achievementId, boolean hardcore) throws IOException {
        if (!isEnabled(context) || achievementId <= 0) {
            return new AwardResult(false, false, 0, "RetroAchievements not active");
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String user = prefs.getString(KEY_USER, "");
        String token = prefs.getString(KEY_TOKEN, "");
        String hc = hardcore ? "1" : "0";
        String sig = md5Hex((achievementId + user + hc).getBytes(StandardCharsets.UTF_8));
        if (sig.isEmpty()) return new AwardResult(false, false, 0, "Could not compute signature");
        String body = "r=awardachievement&u=" + enc(user) + "&t=" + enc(token)
                + "&a=" + achievementId + "&h=" + hc + "&v=" + enc(sig);
        JSONObject res = postFormJson(ENDPOINT, body);
        boolean ok = res.optBoolean("Success", false);
        String err = res.optString("Error", "");
        boolean already = !ok && err.toLowerCase(Locale.ROOT).contains("already");
        int score = res.optInt("Score", 0);
        return new AwardResult(ok, already, score, err);
    }

    static String md5Hex(String platform, byte[] romBytes, File romFile) {
        if (romBytes != null && romBytes.length > 0) {
            if ("NES".equals(platform) && romBytes.length > 16
                    && romBytes[0] == 'N' && romBytes[1] == 'E' && romBytes[2] == 'S' && romBytes[3] == 0x1A) {
                return md5HexRange(romBytes, 16, romBytes.length - 16);
            }
            if ("SNES".equals(platform) && romBytes.length > 512 && (romBytes.length % 1024) == 512) {
                return md5HexRange(romBytes, 512, romBytes.length - 512);
            }
            return md5Hex(romBytes);
        }
        return md5Hex(romFile);
    }

    static String md5Hex(File file) {
        if (file == null || !file.isFile() || file.length() <= 0 || file.length() > 4L * 1024L * 1024L * 1024L) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[65536];
            try (FileInputStream in = new FileInputStream(file)) {
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return toHex(md.digest());
        } catch (Exception ignored) {
            return "";
        }
    }

    static String md5Hex(byte[] data) {
        if (data == null || data.length == 0) return "";
        return md5HexRange(data, 0, data.length);
    }

    private static String md5HexRange(byte[] data, int offset, int length) {
        if (data == null || offset < 0 || length <= 0 || offset > data.length || length > data.length - offset) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(data, offset, length);
            return toHex(md.digest());
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b & 255));
        return sb.toString();
    }

    private static String enc(String v) throws IOException {
        return URLEncoder.encode(v == null ? "" : v, "UTF-8");
    }

    private static JSONObject requestJson(String urlString) throws IOException {
        return sendJsonRequest(urlString, null);
    }

    private static JSONObject postFormJson(String urlString, String formBody) throws IOException {
        return sendJsonRequest(urlString, formBody == null ? "" : formBody);
    }

    private static JSONObject sendJsonRequest(String urlString, String formBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("User-Agent", "RudraTVHome/1.0");
        if (formBody != null) {
            byte[] payload = formBody.getBytes(StandardCharsets.UTF_8);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setFixedLengthStreamingMode(payload.length);
            try (java.io.OutputStream outStream = conn.getOutputStream()) {
                outStream.write(payload);
            }
        }
        try {
            int code = conn.getResponseCode();
            try (InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                if (stream == null) throw new IOException("Empty response from RetroAchievements");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                int maxBytes = 2 * 1024 * 1024;
                while ((n = stream.read(buf)) > 0) {
                    if (out.size() + n > maxBytes) throw new IOException("RetroAchievements response too large");
                    out.write(buf, 0, n);
                }
                JSONObject json = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                if (code >= 400 && json.optString("Error", "").isEmpty()) {
                    throw new IOException("RetroAchievements HTTP " + code);
                }
                return json;
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Invalid RetroAchievements response", e);
        } finally {
            conn.disconnect();
        }
    }
}
