package com.rudra.retro;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Small, temporary, PIN-paired HTTP companion for the Detox home screen. */
final class PhoneCompanionServer implements Runnable {
    interface Listener {
        String appsJson();
        boolean onRemoteKey(String key);
        void onPaired();
        void onSessionStopped();
        boolean onLaunch(String packageName);
        boolean onTextReceived(String text);
        void onWallpaperReceived(File image);
        void onVideoReceived(File video);
        default String experienceRequest(String operation,JSONObject body){return "{\"error\":\"Dashboard unavailable\"}";}
    }

    private static final int PORT = 8766;
    private static final Object BIND_LOCK = new Object();
    private static volatile PhoneCompanionServer activeServer;
    private volatile Thread acceptThread;
    private final boolean gamepadOnlyServer;

    static PhoneCompanionServer activeServer() {
        PhoneCompanionServer current=activeServer;
        return current!=null&&current.isRunning()?current:null;
    }
    private static final int MAX_JSON = 16 * 1024;
    private static final int MAX_PHOTO = 24 * 1024 * 1024;
    private static final long MAX_VIDEO = 512L * 1024L * 1024L;
    private static final int MAX_VIDEO_CHUNK = 2 * 1024 * 1024;
    private static final long IDLE_LIMIT_MS = 10 * 60 * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Context context;
    private final Listener listener;
    private final String pin;
    private final String address;
    private final File uploadFile;
    private final File uploadVideoFile;
    private volatile ServerSocket server;
    private final java.util.Set<Socket> activeClients = Collections.synchronizedSet(new java.util.HashSet<>());
    private static final int MAX_PENDING_WS_PER_IP = 2;
    private static final int MAX_PENDING_WALLPAPERS = 4;
    private static final int MAX_PENDING_VIDEOS = 2;
    private static final long WS_AUTH_DEADLINE_MS = 2_000L;
    private static final int MAX_BAD_PIN_PER_IP = 5;
    private static final int MAX_BAD_PIN_GLOBAL = 40;
    private final Object htmlCacheLock = new Object();
    private volatile byte[] cachedRawHtmlBytes;
    private volatile byte[] cachedThemedHtmlBytes;
    private volatile int cachedHtmlTheme = -1;
    private volatile java.util.concurrent.ExecutorService clientWorkers;
    private volatile java.util.concurrent.ExecutorService wsWorkers;
    private volatile java.util.concurrent.ScheduledExecutorService wsAuthTimers;
    private final Object pairLock = new Object();
    private final Object wallpaperUploadLock = new Object();
    private final Object videoUploadLock = new Object();
    private final Object romUploadLock = new Object();
    private final Object coverUploadLock = new Object();
    private static final class RetroLaunch {
        final String id;
        final java.util.concurrent.atomic.AtomicReference<String> state =
                new java.util.concurrent.atomic.AtomicReference<>("pending");

        final long expiresAt = android.os.SystemClock.elapsedRealtime()+45000;
        RetroLaunch(String id) { this.id=id; }

        boolean pending() {
            if(android.os.SystemClock.elapsedRealtime()>=expiresAt)state.compareAndSet("pending","expired");
            return "pending".equals(state.get());
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, RetroLaunch> retroLaunches =
            new java.util.concurrent.ConcurrentHashMap<>();
    private volatile String cachedAppsJson;
    private volatile long cachedAppsJsonAt;
    private final Object appsCacheLock = new Object();
    private volatile boolean running;
    private volatile String sessionToken;
    private final java.util.Set<String> gamepadTokens=Collections.synchronizedSet(new java.util.HashSet<>());
    private final Map<String,Long> gamepadTokenSeen=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger wsConnections = new java.util.concurrent.atomic.AtomicInteger();
    private final Map<String,long[]> padRates=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,long[]> wsPadRates=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,Socket> activeWsSessions=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,java.util.concurrent.atomic.AtomicInteger> pendingWsByIp=new java.util.concurrent.ConcurrentHashMap<>();
    private volatile long lastRequestAt;
    private volatile long lastGamepadPruneAt;
    private final Map<String,long[]> badPinByIp = new HashMap<>();
    private int globalBadPinAttempts;
    private long globalBadPinLockedUntil;
    private volatile String resumableVideoId;
    private volatile File resumableVideoFile;
    private volatile long resumableVideoSize;
    private volatile String resumableVideoExtension;

    PhoneCompanionServer(Context context, Listener listener) throws IOException {
        this(context,listener,false);
    }

    PhoneCompanionServer(Context context, Listener listener, boolean gamepadOnlyServer) throws IOException {
        this.gamepadOnlyServer=gamepadOnlyServer;
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.address = localWifiAddress(context);
        this.pin = String.format(Locale.US, "%06d", RANDOM.nextInt(1_000_000));
        String stagingPrefix=CompanionSessionPolicy.newUploadPrefix();
        this.uploadFile = new File(context.getCacheDir(), stagingPrefix+"-wallpaper.upload");
        this.uploadVideoFile = new File(context.getCacheDir(), stagingPrefix+"-video.upload");
    }

    String url() { return "http://" + address + ":" + PORT; }
    String pairingUrl() { return url() + "/?pin=" + pin; }
    String pin() { return pin; }
    boolean isRunning() { return running; }
    boolean isPaired() { return sessionToken != null || !gamepadTokens.isEmpty(); }

    void start() throws IOException {
        if (running) return;
        ServerSocket socket;
        synchronized (BIND_LOCK) {
            PhoneCompanionServer previous = activeServer;
            if (previous != null && previous != this) {
                previous.stop();
            }
            socket = bindPortWithRetry();
            server = socket;
            running = true;
            activeServer = this;
        }
        if (!DetoxApplication.isRetroProcess()) {
            RetroInputIpc.ensureMainListener();
            RetroInputIpc.sendServer(url(), pin(), pairingUrl());
            writeActiveCache(true);
        }
        lastRequestAt = android.os.SystemClock.elapsedRealtime();
        if (uploadFile.exists()) uploadFile.delete();
        if (uploadVideoFile.exists()) uploadVideoFile.delete();
        clientWorkers = new java.util.concurrent.ThreadPoolExecutor(
                6, 18, 30L, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(32),
                r -> {
                    Thread worker = new Thread(r, "DetoxPhoneCompanionClient");
                    worker.setDaemon(true);
                    return worker;
                });
        wsWorkers = java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread worker = new Thread(r, "DetoxPhoneCompanionWs");
            worker.setDaemon(true);
            return worker;
        });
        wsAuthTimers = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread timer = new Thread(r, "RudraCompanionWsAuth");
            timer.setDaemon(true);
            return timer;
        });
        // Only after acquiring this server's port: no other live pairing listener owns these remnants.
        try {
            clientWorkers.execute(() -> cleanupOrphanedUploads(context, uploadFile.getName(), uploadVideoFile.getName(), false));
        } catch (java.util.concurrent.RejectedExecutionException ignored) { }
        Thread thread = new Thread(this, "DetoxPhoneCompanion");
        thread.setDaemon(true);
        synchronized (BIND_LOCK) {
            acceptThread = thread;
            thread.start();
        }
    }

    private ServerSocket bindPortWithRetry() throws IOException {
        java.net.InetAddress bindAddr = InetAddress.getByName(address);
        java.net.BindException lastBind = null;
        int[] delaysMs = {60, 100, 140, 180, 220, 260};
        for (int attempt = 0; attempt <= delaysMs.length; attempt++) {
            ServerSocket candidate = new ServerSocket();
            try {
                candidate.setReuseAddress(true);
                candidate.bind(new InetSocketAddress(bindAddr, PORT), 16);
                candidate.setSoTimeout(30_000);
                return candidate;
            } catch (java.net.BindException busy) {
                lastBind = busy;
                try { candidate.close(); } catch (IOException ignored) { }
                if (attempt >= delaysMs.length) break;
                try { Thread.sleep(delaysMs[attempt]); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (IOException error) {
                try { candidate.close(); } catch (IOException ignored) { }
                throw error;
            }
        }
        throw new IOException("Pairing port " + PORT + " is still closing. Please try again in a moment.", lastBind);
    }

    void stop() {
        running = false;
        boolean clearGlobal = false;
        Thread listenerThread;
        synchronized (BIND_LOCK) {
            if (activeServer == this) {
                activeServer = null;
                clearGlobal = true;
            }
            listenerThread = acceptThread;
            acceptThread = null;
        }
        if (clearGlobal && !DetoxApplication.isRetroProcess()) {
            writeActiveCache(false);
            RetroInputIpc.sendServer("","","");
        }
        java.util.ArrayList<String> allTokens = new java.util.ArrayList<>();
        synchronized (pairLock) {
            if (sessionToken != null) allTokens.add(sessionToken);
            synchronized (gamepadTokens) {
                allTokens.addAll(gamepadTokens);
                gamepadTokens.clear();
            }
            gamepadTokenSeen.clear();
            sessionToken = null;
            padRates.clear();
            wsPadRates.clear();
            activeWsSessions.clear();
            pendingWsByIp.clear();
            badPinByIp.clear();
            globalBadPinAttempts = 0;
            globalBadPinLockedUntil = 0L;
            retroLaunches.clear();
        }
        RetroInputHub.clearAllPhones(allTokens);
        ServerSocket socket = server;
        server = null;
        if (socket != null) try { socket.close(); } catch (IOException ignored) {}
        synchronized (activeClients) {
            for (Socket client : activeClients) {
                try { client.close(); } catch (IOException ignored) {}
            }
            activeClients.clear();
        }
        if (listenerThread != null && listenerThread != Thread.currentThread()) {
            listenerThread.interrupt();
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                try { listenerThread.join(300L); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        java.util.concurrent.ScheduledExecutorService authPool = wsAuthTimers;
        wsAuthTimers = null;
        if (authPool != null) authPool.shutdownNow();
        java.util.concurrent.ExecutorService workers = clientWorkers;
        clientWorkers = null;
        if (workers != null) workers.shutdownNow();
        java.util.concurrent.ExecutorService wsPool = wsWorkers;
        wsWorkers = null;
        if (wsPool != null) wsPool.shutdownNow();
        synchronized (videoUploadLock) {
            File partialVideo = resumableVideoFile;
            resumableVideoId = null;
            resumableVideoFile = null;
            resumableVideoSize = 0L;
            resumableVideoExtension = null;
            if (partialVideo != null) partialVideo.delete();
            uploadVideoFile.delete();
        }
        synchronized (wallpaperUploadLock) {
            uploadFile.delete();
        }
    }

    @Override public void run() {
        try {
        while (running) {
            ServerSocket active = server;
            if (active == null) break;
            Socket accepted;
            try {
                accepted = active.accept();
            } catch (SocketTimeoutException timeout) {
                long nowMs = android.os.SystemClock.elapsedRealtime();
                maybePruneIdleGamepadTokens(nowMs);
                long idleLimit = resumableVideoFile != null && resumableVideoFile.exists()
                        ? 30L * 60L * 1000L : IDLE_LIMIT_MS;
                if (nowMs - lastRequestAt >= idleLimit) stop();
                continue;
            } catch (IOException serverError) {
                if (running) {
                    DetoxDiagnostics.recordFailure("DetoxCompanion", "Phone companion", "listener stopped unexpectedly", serverError);
                    stop();
                }
                break;
            }
            java.util.concurrent.ExecutorService workers = clientWorkers;
            if (!running || workers == null) {
                try { accepted.close(); } catch (IOException ignored) {}
                continue;
            }
            try {
                workers.execute(() -> handleClient(accepted));
            } catch (java.util.concurrent.RejectedExecutionException saturated) {
                try (Socket rejected = accepted) {
                    respond(new BufferedOutputStream(rejected.getOutputStream()), 503, "Busy", "application/json",
                            "{\"error\":\"Companion is busy; retry shortly\"}");
                } catch (IOException ignored) {}
            }
        }
        } finally {
            stop();
            listener.onSessionStopped();
        }
    }

    private void handleClient(Socket accepted) {
        activeClients.add(accepted);
        boolean[] handedOff = new boolean[1];
        try {
            if (!running) return;
            accepted.setSoTimeout(15_000);
            accepted.setTcpNoDelay(true);
            try {
                serveInternal(accepted, handedOff);
            } catch (IOException clientError) {
                // A phone browser closing one request must not tear down the whole companion.
                Log.d("DetoxCompanion", "Phone companion request ended early: " + clientError.getClass().getSimpleName());
            }
        } catch (IOException clientCloseError) {
            // Isolate individual client disconnects; keep accepting the next request.
            Log.d("DetoxCompanion", "Phone companion client disconnected");
        } catch (RuntimeException malformedRequest) {
            // Malformed local requests must not bring down the launcher or server loop.
            Log.w("DetoxCompanion", "Rejected malformed phone companion request", malformedRequest);
        } finally {
            if (!handedOff[0]) {
                activeClients.remove(accepted);
                try { accepted.close(); } catch (IOException ignored) {}
            }
        }
    }
    private static boolean isLoopbackOrInvalidMirrorHost(String rawUrl) {
        try {
            java.net.URI uri = java.net.URI.create(rawUrl);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return true;
            String lower = host.toLowerCase(Locale.US);
            if ("localhost".equals(lower) || lower.endsWith(".localhost")
                    || "0.0.0.0".equals(lower) || "::1".equals(lower) || "[::1]".equals(lower)
                    || "::".equals(lower) || "[::]".equals(lower)) return true;
            if (lower.startsWith("127.")) return true;
            return false;
        } catch (Exception ignored) {
            return true;
        }
    }
    private static boolean isMirrorEndpointReachable(String rawUrl) {
        try {
            java.net.URI uri = java.net.URI.create(rawUrl);
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
            if (host == null || host.isEmpty()) return false;
            try (Socket probe = new Socket()) {
                probe.connect(new java.net.InetSocketAddress(host, port), 300);
                return true;
            }
        } catch (Exception ignored) {
            return false;
        }
    }
    private static String normalizedClientIp(Socket client) {
        if (client == null || client.getInetAddress() == null) return "";
        String host = client.getInetAddress().getHostAddress();
        if (host == null) return "";
        if (host.startsWith("::ffff:")) host = host.substring(7);
        int zone = host.indexOf('%');
        if (zone > 0) host = host.substring(0, zone);
        return host.indexOf(':') >= 0 ? "" : host.trim();
    }
    private void serveInternal(Socket client, boolean[] handedOff) throws IOException {
        BufferedInputStream input = new BufferedInputStream(client.getInputStream());
        BufferedOutputStream output = new BufferedOutputStream(client.getOutputStream());
        String clientIp = normalizedClientIp(client);
        String requestLine = readLine(input, 4096);
        if (requestLine == null) return;
        String[] request = requestLine.split(" ", 3);
        if (request.length != 3 || !CompanionRequestPolicy.validRequestLine(request[0], request[1], request[2])) {
            respond(output, 400, "Bad request", "text/plain", "Bad request"); return;
        }
        String method = request[0];
        String path = request[1].split("\\?", 2)[0];
        Map<String, String> headers = new HashMap<>();
        int headerBytes = 0;
        String line;
        boolean headersComplete = false;
        while ((line = readLine(input, 8192)) != null) {
            if (line.isEmpty()) { headersComplete = true; break; }
            headerBytes += line.length();
            if (headerBytes > 24 * 1024) { respond(output, 431, "Headers too large", "text/plain", "Headers too large"); return; }
            int colon = line.indexOf(':');
            if (colon <= 0) { respond(output, 400, "Bad header", "text/plain", "Malformed header"); return; }
            String name = line.substring(0, colon).toLowerCase(Locale.US);
            if (!CompanionRequestPolicy.validHeaderName(name) || headers.containsKey(name)
                    || !CompanionRequestPolicy.validHeaderValue(line.substring(colon + 1))) {
                respond(output, 400, "Bad header", "text/plain", "Duplicate or invalid header"); return;
            }
            headers.put(name, line.substring(colon + 1).trim());
        }
        if (!headersComplete) { respond(output, 400, "Bad request", "text/plain", "Incomplete headers"); return; }
        if (!validRequestAuthority(headers)) {
            respond(output, 421, "Misdirected request", "text/plain", "This companion address is not valid for this request.");
            return;
        }
        if (!CompanionRequestPolicy.validBodyFraming(method, headers.containsKey("content-length"),
                headers.containsKey("transfer-encoding"))) {
            respond(output, 400, "Invalid body framing", "text/plain", "Unsupported or missing request length"); return;
        }
        int length = parseLength(headers.get("content-length"));
        if (length < 0) { respond(output, 400, "Invalid content length", "text/plain", "Invalid request"); return; }

        if("GET".equals(method)&&"/retro-gamepad.js".equals(path)){try(java.io.InputStream asset=context.getAssets().open("retro/gamepad.js")){respondBytes(output,200,"OK","application/javascript; charset=utf-8",RetroLibrary.limited(asset,128*1024));}return;}
        if (GamepadWebSocketSession.isUpgradeRequest(method, path, headers)) {
            final String ipKey = clientIp.isEmpty() ? "unknown" : clientIp;
            final java.util.concurrent.atomic.AtomicInteger ipPending =
                    pendingWsByIp.computeIfAbsent(ipKey, k -> new java.util.concurrent.atomic.AtomicInteger());
            if (ipPending.incrementAndGet() > MAX_PENDING_WS_PER_IP) {
                if (ipPending.decrementAndGet() <= 0) pendingWsByIp.remove(ipKey, ipPending);
                respond(output, 429, "Busy", "application/json", "{\"error\":\"Too many pending controller connections\"}");
                return;
            }
            final java.util.concurrent.atomic.AtomicBoolean pendingReleased = new java.util.concurrent.atomic.AtomicBoolean(false);
            final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.ScheduledFuture<?>> authTimeoutRef =
                    new java.util.concurrent.atomic.AtomicReference<>();
            final Runnable releasePending = () -> {
                if (pendingReleased.compareAndSet(false, true)) {
                    java.util.concurrent.ScheduledFuture<?> f = authTimeoutRef.getAndSet(null);
                    if (f != null) f.cancel(false);
                    if (ipPending.decrementAndGet() <= 0) pendingWsByIp.remove(ipKey, ipPending);
                }
            };
            if (wsConnections.incrementAndGet() > 6) {
                wsConnections.decrementAndGet();
                releasePending.run();
                respond(output, 429, "Busy", "application/json", "{\"error\":\"Too many controller streams\"}");
                return;
            }
            final String[] boundToken = new String[1];
            GamepadWebSocketSession.Bridge bridge = new GamepadWebSocketSession.Bridge() {
                @Override public boolean isRunning() { return running; }
                @Override public boolean acceptToken(String candidate) {
                    if (!isAuthorizedToken(candidate)) return false;
                    if (boundToken[0] == null) {
                        boundToken[0] = candidate;
                        releasePending.run();
                        Socket prev = activeWsSessions.put(candidate, client);
                        if (prev != null && prev != client) {
                            try { prev.close(); } catch (IOException ignored) { }
                        }
                    }
                    return true;
                }
                @Override public boolean allowRate(String tok) { return checkWsPadRate(tok); }
                @Override public void onActivity() { lastRequestAt = android.os.SystemClock.elapsedRealtime(); }
                @Override public void onDisconnect(String tok) {
                    if (activeWsSessions.remove(tok, client)) RetroInputHub.releasePhone(tok);
                }
            };
            java.util.concurrent.ExecutorService wsPool = wsWorkers;
            if (!running || wsPool == null) {
                wsConnections.decrementAndGet();
                releasePending.run();
                respond(output, 503, "Busy", "application/json", "{\"error\":\"Companion is stopping; retry shortly\"}");
                return;
            }
            try {
                handedOff[0] = true;
                java.util.concurrent.ScheduledExecutorService authPool = wsAuthTimers;
                if (authPool != null && !authPool.isShutdown()) {
                    try {
                        authTimeoutRef.set(authPool.schedule(() -> {
                            if (boundToken[0] == null) {
                                try { client.close(); } catch (IOException ignored) { }
                            }
                        }, WS_AUTH_DEADLINE_MS, java.util.concurrent.TimeUnit.MILLISECONDS));
                    } catch (java.util.concurrent.RejectedExecutionException ignored) { }
                }
                wsPool.execute(() -> {
                    try (Socket wsSocket = client) {
                        GamepadWebSocketSession.serve(wsSocket, input, output, headers, bridge);
                    } catch (IOException | RuntimeException ignored) {
                    } finally {
                        releasePending.run();
                        wsConnections.decrementAndGet();
                        activeClients.remove(client);
                    }
                });
                return;
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                handedOff[0] = false;
                releasePending.run();
                wsConnections.decrementAndGet();
                respond(output, 503, "Busy", "application/json", "{\"error\":\"Companion is busy; retry shortly\"}");
                return;
            }
        }
        if ("GET".equals(method) && "/".equals(path)) {
            byte[] page = readAsset();
            respondBytes(output, 200, "OK", "text/html; charset=utf-8", page);
            return;
        }
        if ("POST".equals(method) && "/pair".equals(path)) {
            if (length > 256) { respond(output, 413, "Too large", "application/json", "{\"error\":\"request too large\"}"); return; }
            JSONObject body = readJson(input, length);
            String supplied = body.optString("pin", "");
            String newToken;
            boolean gamepadOnly;
            synchronized (pairLock) {
                if (!running) {
                    respond(output, 503, "Stopping", "application/json", "{\"error\":\"companion session is stopping\"}");
                    return;
                }
                long nowMs = android.os.SystemClock.elapsedRealtime();
                String pinIpKey = clientIp.isEmpty() ? "unknown" : clientIp;
                if (globalBadPinLockedUntil > nowMs) {
                    respond(output, 429, "Locked", "application/json", "{\"error\":\"too many attempts across the network; wait 60 seconds and retry\"}");
                    return;
                }
                if (globalBadPinAttempts >= MAX_BAD_PIN_GLOBAL && globalBadPinLockedUntil > 0L) {
                    globalBadPinAttempts = 0;
                    globalBadPinLockedUntil = 0L;
                }
                long[] ipState = badPinByIp.get(pinIpKey);
                if (ipState != null && ipState[1] > nowMs) {
                    respond(output, 429, "Locked", "application/json", "{\"error\":\"too many attempts; wait 30 seconds and retry\"}");
                    return;
                }
                if (ipState != null && ipState[0] >= MAX_BAD_PIN_PER_IP && ipState[1] > 0L) {
                    badPinByIp.remove(pinIpKey);
                    ipState = null;
                }
                if (!constantTimeEquals(pin, supplied)) {
                    if (ipState == null) {
                        if (badPinByIp.size() >= 64) badPinByIp.clear();
                        ipState = new long[]{0L, 0L};
                        badPinByIp.put(pinIpKey, ipState);
                    }
                    ipState[0]++;
                    if (ipState[0] >= MAX_BAD_PIN_PER_IP) ipState[1] = nowMs + 30_000L;
                    globalBadPinAttempts++;
                    if (globalBadPinAttempts >= MAX_BAD_PIN_GLOBAL) globalBadPinLockedUntil = nowMs + 60_000L;
                    respond(output, 401, "Unauthorized", "application/json", "{\"error\":\"pairing code is incorrect\"}");
                    return;
                }
                badPinByIp.remove(pinIpKey);
                globalBadPinAttempts = 0;
                globalBadPinLockedUntil = 0L;
                byte[] tokenBytes = new byte[24];
                RANDOM.nextBytes(tokenBytes);
                newToken=Base64.encodeToString(tokenBytes, Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
                gamepadOnly=gamepadOnlyServer||body.optBoolean("gamepad",false)||sessionToken!=null;
                if(gamepadOnly){
                    pruneIdleGamepadTokens(nowMs);
                    int activePhones = gamepadTokens.size() + (sessionToken != null ? 1 : 0);
                    if(activePhones>=2){respond(output,429,"Full","application/json","{\"error\":\"Phone controller sessions are full; stop an unused session first\"}");return;}
                    gamepadTokens.add(newToken);
                    gamepadTokenSeen.put(newToken, nowMs);
                }else sessionToken=newToken;
                lastRequestAt = android.os.SystemClock.elapsedRealtime();
            }
            JSONObject paired = new JSONObject();
            try { paired.put("token", newToken);paired.put("gamepadOnly",gamepadOnly); } catch (Exception ignored) {}
            listener.onPaired();
            respond(output, 200, "OK", "application/json", paired.toString());
            return;
        }
        if (!authorized(headers)) { respond(output, 401, "Unauthorized", "application/json", "{\"error\":\"pair with the code shown on the TV\"}"); return; }
        lastRequestAt = android.os.SystemClock.elapsedRealtime();

        String requester=headers.get("authorization").substring(7);
        boolean gamepadOnly=gamepadTokens.contains(requester);
        if(gamepadOnly){
            gamepadTokenSeen.put(requester, lastRequestAt);
            if(!path.startsWith("/api/gamepad/")&&!"/api/ping".equals(path)&&!"/api/stop".equals(path)){
                respond(output,403,"Restricted","application/json","{\"error\":\"This paired phone has gamepad-only access\"}");return;
            }
        }
        if(path.startsWith("/api/gamepad/library/")){
            retroPicker(method,path,length,input,output,requester);
            return;
        }
        if(path.startsWith("/api/gamepad/")){
            if(!"POST".equals(method)||length>512){respond(output,400,"Invalid controller request","application/json","{\"error\":\"Controller requests must be POST and at most 512 bytes\"}");return;}
            maybePruneIdleGamepadTokens(lastRequestAt);
            if(!checkPadRate(requester)){respond(output,429,"Rate limited","application/json","{\"error\":\"Controller request rate exceeded\"}");return;}
            JSONObject body=readJson(input,length);
            String reply=RetroInputHub.request(requester,path.substring("/api/gamepad/".length()),body);
            boolean error=reply.contains("\"error\":");respond(output,error?409:200,error?"Unavailable":"OK","application/json",reply);return;
        }

        if ("GET".equals(method) && "/api/apps".equals(path)) {
            String appsJson = cachedAppsJson;
            long now = android.os.SystemClock.elapsedRealtime();
            if (appsJson == null || now - cachedAppsJsonAt > 60_000L) {
                synchronized (appsCacheLock) {
                    now = android.os.SystemClock.elapsedRealtime();
                    appsJson = cachedAppsJson;
                    if (appsJson == null || now - cachedAppsJsonAt > 60_000L) {
                        appsJson = listener.appsJson();
                        cachedAppsJson = appsJson;
                        cachedAppsJsonAt = now;
                    }
                }
            }
            respond(output, 200, "OK", "application/json; charset=utf-8", appsJson);
        } else if (("GET".equals(method)&&"/api/experience".equals(path))
                || ("POST".equals(method)&&("/api/assistant".equals(path)||"/api/experience".equals(path)))) {
            if(length>MAX_JSON){respond(output,413,"Too large","application/json","{\"error\":\"Request too large\"}");return;}
            JSONObject body="POST".equals(method)?readJson(input,length):new JSONObject();
            String operation="GET".equals(method)?"state":"/api/assistant".equals(path)?"ask":"action";
            String reply=listener.experienceRequest(operation,body);
            boolean failed=reply.contains("\"error\":");
            respond(output,failed?409:200,failed?"Unavailable":"OK","application/json; charset=utf-8",reply);
        } else if ("POST".equals(method) && "/api/key".equals(path)) {
            if (length > MAX_JSON) { respond(output, 413, "Too large", "application/json", "{\"error\":\"request too large\"}"); return; }
            String key = readJson(input, length).optString("key", "");
            if (!("up".equals(key) || "down".equals(key) || "left".equals(key) || "right".equals(key)
                    || "ok".equals(key) || "back".equals(key) || "volume-up".equals(key)
                    || "volume-down".equals(key) || "home".equals(key) || "settings".equals(key)
                    || "play-pause".equals(key) || "mute".equals(key) || "menu".equals(key)
                    || "launcher-settings".equals(key))) {
                respond(output, 400, "Bad key", "application/json", "{\"error\":\"unsupported key\"}"); return;
            }
            if (!listener.onRemoteKey(key)) {
                respond(output, 409, "Unavailable", "application/json", "{\"error\":\"TV launcher is not ready to receive remote input\"}");
                return;
            }
            respond(output, 200, "OK", "application/json", "{\"ok\":true}");
        } else if ("POST".equals(method) && "/api/launch".equals(path)) {
            if (length > MAX_JSON) { respond(output, 413, "Too large", "application/json", "{\"error\":\"request too large\"}"); return; }
            String pkg = readJson(input, length).optString("package", "");
            if (pkg.length() > 180 || !pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) {
                respond(output, 400, "Bad app", "application/json", "{\"error\":\"invalid app\"}"); return;
            }
            if (!listener.onLaunch(pkg)) {
                respond(output, 404, "App unavailable", "application/json", "{\"error\":\"That app is no longer available on the TV. Refresh the app list.\"}"); return;
            }
            respond(output, 200, "OK", "application/json", "{\"ok\":true}");
        } else if ("POST".equals(method) && "/api/text".equals(path)) {
            if (length > MAX_JSON) { respond(output, 413, "Too large", "application/json", "{\"error\":\"text is too long\"}"); return; }
            String text = readJson(input, length).optString("text", "");
            if (text.trim().isEmpty() || text.length() > 2000) {
                respond(output, 400, "Invalid text", "application/json", "{\"error\":\"Enter up to 2,000 characters of text.\"}"); return;
            }
            if (!listener.onTextReceived(text)) {
                respond(output, 409, "Unavailable", "application/json", "{\"error\":\"TV clipboard is unavailable.\"}"); return;
            }
            respond(output, 200, "OK", "application/json", "{\"ok\":true,\"message\":\"Text copied to the TV clipboard.\"}");
        } else if ("POST".equals(method) && "/api/fling".equals(path)) {
            if (length > MAX_JSON) { respond(output, 413, "Too large", "application/json", "{\"error\":\"url is too long\"}"); return; }
            String url = readJson(input, length).optString("url", "").trim();
            if (url.isEmpty() || url.length() > 2048 || !(url.startsWith("https://") || url.startsWith("http://"))) {
                respond(output, 400, "Invalid URL", "application/json", "{\"error\":\"Enter a valid http:// or https:// link.\"}"); return;
            }
            try {
                android.content.Intent view = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(view);
                respond(output, 200, "OK", "application/json", "{\"ok\":true,\"message\":\"Link opened on TV.\"}");
            } catch (Exception e) {
                respond(output, 409, "Unavailable", "application/json", "{\"error\":\"No app on TV can open that link.\"}");
            }
        } else if ("POST".equals(method) && "/api/mirror".equals(path)) {
            respond(output, 501, "Unavailable", "application/json", "{\"error\":\"Screen mirror is available in Rudra TV Launcher, not standalone Rudra Retro.\"}");
        } else if ("GET".equals(method) && "/api/ping".equals(path)) {
            maybePruneIdleGamepadTokens(lastRequestAt);
            String autoMirror = clientIp.isEmpty() ? "" : "http://" + clientIp + ":8080";
            try {
                JSONObject ping = new JSONObject()
                        .put("ok", true)
                        .put("scope", "detox")
                        .put("gamepadOnly", gamepadOnly)
                        .put("launcherReady", CompanionInput.ready())
                        .put("mirrorUrl", autoMirror);
                respond(output, 200, "OK", "application/json", ping.toString());
            } catch (Exception ignored) {
                respond(output, 200, "OK", "application/json", "{\"ok\":true,\"scope\":\"detox\",\"gamepadOnly\":"+gamepadOnly+",\"launcherReady\":"+CompanionInput.ready()+"}");
            }
        } else if ("POST".equals(method) && "/api/video/start".equals(path)) {
            if (length > MAX_JSON) { respond(output, 413, "Too large", "application/json", "{\"error\":\"request too large\"}"); return; }
            JSONObject body = readJson(input, length);
            long size = body.optLong("size", 0L);
            String filename = body.optString("name", "video.mp4");
            String extension = videoExtension(filename, body.optString("type", "video/mp4"));
            if (extension == null || size <= 0 || size > MAX_VIDEO) {
                respond(output, 413, "Video too large or unsupported", "application/json", "{\"error\":\"Choose a supported video up to 512 MB and leave enough free TV storage for import.\"}"); return;
            }
            synchronized (videoUploadLock) {
                long available = availableCacheBytes();
                if (2L * size + 128L * 1024L * 1024L > available) {
                    respond(output, 413, "Video too large or unsupported", "application/json", "{\"error\":\"Choose a supported video up to 512 MB and leave enough free TV storage for import.\"}"); return;
                }
                if (countPendingMediaFiles(true) >= MAX_PENDING_VIDEOS) {
                    respond(output, 429, "Too many pending videos", "application/json", "{\"error\":\"Finish cropping the previous video on the TV before sending another.\"}"); return;
                }
                if (resumableVideoFile != null && resumableVideoFile.exists()) resumableVideoFile.delete();
                byte[] idBytes = new byte[18]; RANDOM.nextBytes(idBytes);
                resumableVideoId = Base64.encodeToString(idBytes, Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
                resumableVideoFile = new File(context.getCacheDir(), "phone-video-" + resumableVideoId + ".part");
                resumableVideoSize = size;
                resumableVideoExtension = extension;
                try {
                    if (!resumableVideoFile.createNewFile()) throw new IOException("could not create temporary upload");
                    JSONObject response = new JSONObject();
                    response.put("id", resumableVideoId);
                    response.put("offset", 0);
                    respond(output, 200, "OK", "application/json", response.toString());
                } catch (Exception error) {
                    if (resumableVideoFile != null && resumableVideoFile.exists()) resumableVideoFile.delete();
                    resumableVideoId = null; resumableVideoFile = null; resumableVideoSize = 0; resumableVideoExtension = null;
                    respond(output, 500, "Server error", "application/json", "{\"error\":\"Could not start video transfer.\"}");
                }
            }
        } else if ("GET".equals(method) && "/api/video/status".equals(path)) {
            synchronized (videoUploadLock) {
                if (!matchesVideoUpload(headers.get("x-upload-id")) || resumableVideoFile == null || !resumableVideoFile.isFile()) {
                    respond(output, 404, "Upload not found", "application/json", "{\"error\":\"Video transfer expired. Start it again.\"}"); return;
                }
                try {
                    JSONObject response = new JSONObject();
                    response.put("id", resumableVideoId);
                    response.put("offset", resumableVideoFile.length());
                    response.put("size", resumableVideoSize);
                    respond(output, 200, "OK", "application/json", response.toString());
                } catch (Exception error) { respond(output, 500, "Server error", "application/json", "{\"error\":\"Could not read transfer state.\"}"); }
            }
        } else if ("POST".equals(method) && "/api/video/chunk".equals(path)) {
            client.setSoTimeout(60_000);
            synchronized (videoUploadLock) {
                if (!matchesVideoUpload(headers.get("x-upload-id")) || resumableVideoFile == null || !resumableVideoFile.isFile()) {
                    respond(output, 404, "Upload not found", "application/json", "{\"error\":\"Video transfer expired. Start it again.\"}"); return;
                }
                long offset = parseLong(headers.get("x-upload-offset"), -1L);
                long current = resumableVideoFile.length();
                if (offset != current) {
                    respond(output, 409, "Offset mismatch", "application/json", "{\"error\":\"Transfer position changed. Resume from the reported position.\",\"offset\":" + current + "}"); return;
                }
                if (length <= 0 || length > MAX_VIDEO_CHUNK || current + length > resumableVideoSize) {
                    respond(output, 413, "Invalid video chunk", "application/json", "{\"error\":\"Invalid video chunk size.\"}"); return;
                }
                try (FileOutputStream file = new FileOutputStream(resumableVideoFile, true)) {
                    byte[] buffer = new byte[32 * 1024];
                    int remaining = length;
                    while (remaining > 0) {
                        int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
                        if (count < 0) throw new IOException("incomplete video chunk");
                        file.write(buffer, 0, count);
                        remaining -= count;
                    }
                    file.getFD().sync();
                } catch (IOException error) {
                    long actual = resumableVideoFile != null && resumableVideoFile.exists() ? resumableVideoFile.length() : 0L;
                    respond(output, 400, "Incomplete chunk", "application/json", "{\"error\":\"Chunk was interrupted. Resume from the reported position.\",\"offset\":" + actual + "}"); return;
                }
                respond(output, 200, "OK", "application/json", "{\"ok\":true,\"offset\":" + resumableVideoFile.length() + "}");
            }
        } else if ("POST".equals(method) && "/api/video/finish".equals(path)) {
            File received;
            synchronized (videoUploadLock) {
                if (!matchesVideoUpload(headers.get("x-upload-id")) || resumableVideoFile == null || !resumableVideoFile.isFile()) {
                    respond(output, 404, "Upload not found", "application/json", "{\"error\":\"Video transfer expired. Start it again.\"}"); return;
                }
                if (resumableVideoFile.length() != resumableVideoSize) {
                    respond(output, 409, "Video incomplete", "application/json", "{\"error\":\"Video is incomplete. Resume uploading before applying it.\"}"); return;
                }
                if (countPendingMediaFiles(true) >= MAX_PENDING_VIDEOS) {
                    respond(output, 429, "Too many pending videos", "application/json", "{\"error\":\"Finish cropping the previous video on the TV before sending another.\"}"); return;
                }
                received = new File(context.getCacheDir(), "phone-video-" + System.nanoTime() + "." + resumableVideoExtension);
                if (!resumableVideoFile.renameTo(received)) {
                    respond(output, 500, "Storage error", "application/json", "{\"error\":\"Could not finalize the uploaded video.\"}"); return;
                }
                resumableVideoId = null; resumableVideoFile = null; resumableVideoSize = 0; resumableVideoExtension = null;
            }
            respond(output, 202, "Accepted", "application/json", "{\"ok\":true,\"message\":\"Video received; crop and apply it on the TV.\"}");
            listener.onVideoReceived(received);
        } else if ("POST".equals(method) && "/api/stop".equals(path)) {
            respond(output, 200, "OK", "application/json", "{\"ok\":true,\"message\":\"session stopped\"}");
            if(gamepadOnly){
                synchronized (pairLock) {
                    gamepadTokens.remove(requester);
                    gamepadTokenSeen.remove(requester);
                    retroLaunches.remove(requester);
                    padRates.remove(requester);
                    wsPadRates.remove(requester);
                    Socket oldWs = activeWsSessions.remove(requester);
                    if (oldWs != null) { try { oldWs.close(); } catch (IOException ignored) { } }
                }
                RetroInputHub.releasePhone(requester);
            }else stop();
        } else if ("GET".equals(method) && "/api/retro/games".equals(path)) {
            try {
                org.json.JSONArray gamesJson = new org.json.JSONArray();
                for (RetroLibrary.Game g : new RetroLibrary(context).games()) {
                    if (g.available && g.platform != null && RetroEmulators.supports(context, g.platform)) {
                        gamesJson.put(new JSONObject().put("id", g.id).put("title", g.title()).put("platform", g.platform));
                    }
                }
                respond(output, 200, "OK", "application/json; charset=utf-8", new JSONObject().put("games", gamesJson).toString());
            } catch (Exception err) {
                respond(output, 500, "Server error", "application/json", "{\"error\":\"Could not read Retro library\"}");
            }
        } else if ("POST".equals(method) && "/api/retro/rom".equals(path)) {
            if (length <= 0) {
                respond(output, 400, "Bad request", "application/json", "{\"error\":\"send a non-empty ROM file\"}"); return;
            }
            if (length > RetroGamePolicy.MAX_ROM_BYTES) {
                respond(output, 413, "ROM too large", "application/json", "{\"error\":\"send a ROM up to 128 MB\"}"); return;
            }
            String fileName = decodeUploadFileName(headers.get("x-file-name"));
            if (fileName == null || fileName.trim().isEmpty()) {
                respond(output, 400, "Missing filename", "application/json", "{\"error\":\"missing X-File-Name\"}"); return;
            }
            String preBase = new File(fileName.replace('\\', '/')).getName().trim();
            if (RetroGamePolicy.platform(preBase) == null) {
                respond(output, 415, "Unsupported ROM", "application/json", "{\"error\":\"Unsupported ROM file extension\"}"); return;
            }
            client.setSoTimeout(60_000);
            synchronized (romUploadLock) {
                long available = availableCacheBytes();
                if (2L * length + 64L * 1024L * 1024L > available) {
                    respond(output, 413, "Insufficient storage", "application/json", "{\"error\":\"Not enough free TV storage for this ROM upload.\"}"); return;
                }
                File tempRom = File.createTempFile("phone-rom-", ".part", context.getCacheDir());
                try {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    try (FileOutputStream romOut = new FileOutputStream(tempRom)) {
                        byte[] buffer = new byte[32 * 1024];
                        int remaining = length;
                        while (remaining > 0) {
                            int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
                            if (count < 0) throw new IOException("incomplete upload");
                            romOut.write(buffer, 0, count);
                            md.update(buffer, 0, count);
                            remaining -= count;
                        }
                        romOut.getFD().sync();
                    }
                    byte[] digest = md.digest();
                    StringBuilder sha = new StringBuilder(digest.length * 2);
                    for (byte b : digest) sha.append(String.format(Locale.ROOT, "%02x", b & 255));
                    RetroLibrary.Game imported = new RetroLibrary(context).importUploadedRom(fileName, tempRom, length, sha.toString());
                    RetroStationUI.notifyLibraryChanged(null);
                    respond(output, 200, "OK", "application/json",
                            new JSONObject().put("ok", true).put("message", "Added " + imported.title() + " (" + imported.platform + ") to Retro Station.").toString());
                } catch (IOException uploadErr) {
                    if ("incomplete upload".equals(uploadErr.getMessage())) throw uploadErr;
                    respond(output, 415, "Unsupported ROM", "application/json",
                            "{\"error\":" + JSONObject.quote(uploadErr.getMessage() == null ? "Unsupported ROM file" : uploadErr.getMessage()) + "}");
                } catch (Exception err) {
                    respond(output, 415, "Unsupported ROM", "application/json",
                            "{\"error\":" + JSONObject.quote(err.getMessage() == null ? "Unsupported ROM file" : err.getMessage()) + "}");
                } finally {
                    tempRom.delete();
                }
            }
        } else if ("POST".equals(method) && "/api/retro/cover".equals(path)) {
            client.setSoTimeout(60_000);
            String mime = headers.get("content-type");
            if (!("image/jpeg".equalsIgnoreCase(mime) || "image/png".equalsIgnoreCase(mime)
                    || "image/webp".equalsIgnoreCase(mime))) {
                respond(output, 415, "Unsupported image", "application/json", "{\"error\":\"send a JPEG, PNG, or WebP cover image\"}"); return;
            }
            if (length <= 0) {
                respond(output, 400, "Bad request", "application/json", "{\"error\":\"send a non-empty cover image\"}"); return;
            }
            if (length > 4 * 1024 * 1024) {
                respond(output, 413, "Image too large", "application/json", "{\"error\":\"send a cover image up to 4 MB\"}"); return;
            }
            String gameId = headers.get("x-game-id");
            if (gameId == null || gameId.trim().isEmpty()) {
                respond(output, 400, "Missing game id", "application/json", "{\"error\":\"select a game first\"}"); return;
            }
            String trimmedGameId = gameId.trim();
            RetroLibrary retroLib = new RetroLibrary(context);
            final RetroLibrary.Game targetGame;
            try {
                targetGame = retroLib.get(trimmedGameId);
            } catch (Exception e) {
                respond(output, 500, "Error", "application/json", "{\"error\":\"could not verify selected game\"}"); return;
            }
            if (targetGame == null) {
                respond(output, 404, "Game not found", "application/json", "{\"error\":\"selected game was not found\"}"); return;
            }
            synchronized (coverUploadLock) {
                byte[] raw = new byte[length];
                int offset = 0;
                while (offset < length) {
                    int count = input.read(raw, offset, length - offset);
                    if (count < 0) throw new IOException("incomplete upload");
                    offset += count;
                }
                try {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
                    long pixels = (long) bounds.outWidth * (long) bounds.outHeight;
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || pixels > 100_000_000L) {
                        throw new IOException("Image dimensions are invalid or too large");
                    }
                    BitmapFactory.Options decode = new BitmapFactory.Options();
                    int sample = 1;
                    while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 1200) sample *= 2;
                    decode.inSampleSize = sample;
                    android.graphics.Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, decode);
                    if (bmp == null) throw new IOException("Invalid image");
                    try {
                        retroLib.setCover(trimmedGameId, bmp);
                    } finally {
                        bmp.recycle();
                    }
                    RetroStationUI.notifyLibraryChanged(trimmedGameId);
                    respond(output, 200, "OK", "application/json", "{\"ok\":true,\"message\":\"Box art updated on TV.\"}");
                } catch (Exception err) {
                    respond(output, 400, "Cover failed", "application/json",
                            "{\"error\":" + JSONObject.quote(err.getMessage() == null ? "Could not apply cover" : err.getMessage()) + "}");
                }
            }
        } else if ("POST".equals(method) && "/api/wallpaper".equals(path)) {
            client.setSoTimeout(60_000);
            String mime = headers.get("content-type");
            String baseMime = mime == null ? "" : mime.split(";", 2)[0].trim().toLowerCase(Locale.US);
            if (!("image/jpeg".equals(baseMime) || "image/png".equals(baseMime)
                    || "image/webp".equals(baseMime)) || length <= 0 || length > MAX_PHOTO) {
                respond(output, 415, "Unsupported image", "application/json", "{\"error\":\"send a JPEG, PNG, or WebP image up to 24 MB\"}"); return;
            }
            File received;
            synchronized (wallpaperUploadLock) {
                if (countPendingMediaFiles(false) >= MAX_PENDING_WALLPAPERS) {
                    respond(output, 429, "Too many pending photos", "application/json", "{\"error\":\"Finish cropping the previous photo on the TV before sending another.\"}"); return;
                }
                if (uploadFile.exists()) uploadFile.delete();
                try (FileOutputStream file = new FileOutputStream(uploadFile)) {
                    byte[] buffer = new byte[16 * 1024];
                    int remaining = length;
                    while (remaining > 0) {
                        int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
                        if (count < 0) throw new IOException("incomplete upload");
                        file.write(buffer, 0, count);
                        remaining -= count;
                    }
                    file.flush();
                } catch (IOException error) {
                    uploadFile.delete();
                    respond(output, 400, "Incomplete upload", "application/json", "{\"error\":\"upload did not finish\"}");
                    return;
                }
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(uploadFile.getAbsolutePath(), bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > 100_000_000L) {
                    uploadFile.delete();
                    respond(output, 415, "Invalid image", "application/json", "{\"error\":\"file is not a supported photo\"}");
                    return;
                }
                received = new File(context.getCacheDir(), "phone-wallpaper-" + System.nanoTime() + ".image");
                if (!uploadFile.renameTo(received)) {
                    uploadFile.delete();
                    respond(output, 500, "Storage error", "application/json", "{\"error\":\"Could not save uploaded photo on the TV.\"}");
                    return;
                }
            }
            respond(output, 202, "Accepted", "application/json", "{\"ok\":true,\"message\":\"Photo received; finish cropping on the TV.\"}");
            listener.onWallpaperReceived(received);
        } else if ("POST".equals(method) && "/api/video".equals(path)) {
            client.setSoTimeout(60_000);
            String mime = headers.get("content-type");
            String extension = videoExtension(headers.get("x-file-name"), mime);
            if (extension == null || length <= 0 || length > MAX_VIDEO) {
                respond(output, 413, "Video too large or unsupported", "application/json", "{\"error\":\"Send a supported video up to 512 MB with enough free TV storage for the upload and imported copy.\"}"); return;
            }
            File received;
            synchronized (videoUploadLock) {
                long available = availableCacheBytes();
                if (2L * length + 128L * 1024L * 1024L > available) {
                    respond(output, 413, "Video too large or unsupported", "application/json", "{\"error\":\"Send a supported video up to 512 MB with enough free TV storage for the upload and imported copy.\"}"); return;
                }
                if (countPendingMediaFiles(true) >= MAX_PENDING_VIDEOS) {
                    respond(output, 429, "Too many pending videos", "application/json", "{\"error\":\"Finish cropping the previous video on the TV before sending another.\"}"); return;
                }
                if (uploadVideoFile.exists()) uploadVideoFile.delete();
                try (FileOutputStream file = new FileOutputStream(uploadVideoFile)) {
                    byte[] buffer = new byte[64 * 1024];
                    int remaining = length;
                    while (remaining > 0) {
                        int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
                        if (count < 0) throw new IOException("incomplete upload");
                        file.write(buffer, 0, count);
                        remaining -= count;
                    }
                    file.getFD().sync();
                } catch (IOException error) {
                    uploadVideoFile.delete();
                    respond(output, 400, "Incomplete upload", "application/json", "{\"error\":\"Video upload did not finish. Try again.\"}"); return;
                }
                received = new File(context.getCacheDir(), "phone-video-" + System.nanoTime() + "." + extension);
                if (!uploadVideoFile.renameTo(received)) {
                    uploadVideoFile.delete();
                    respond(output, 500, "Storage error", "application/json", "{\"error\":\"Could not save uploaded video on the TV.\"}"); return;
                }
            }
            respond(output, 202, "Accepted", "application/json", "{\"ok\":true,\"message\":\"Video received; crop and apply it on the TV.\"}");
            listener.onVideoReceived(received);
        } else {
            respond(output, 404, "Not found", "application/json", "{\"error\":\"not found\"}");
        }
    }

    private void retroPicker(String method,String path,int length,BufferedInputStream input,
            BufferedOutputStream output,String requester) throws IOException {
        String action=path.substring("/api/gamepad/library/".length());
        if(!"POST".equals(method)||length>512){
            respond(output,400,"Invalid request","application/json","{\"error\":\"Invalid game picker request\"}");
            return;
        }
        JSONObject body=readJson(input,length);
        try {
            String requestId=body.optString("requestId");
            if("status".equals(action)||"cancel".equals(action)){
                RetroLaunch request=retroLaunches.get(requester);
                boolean matches=request!=null&&request.id.equals(requestId);
                if(matches&&"cancel".equals(action))request.state.compareAndSet("pending","cancelled");
                if(matches)request.pending();
                String state=matches?request.state.get():"expired";
                respond(output,200,"OK","application/json",new JSONObject().put("state",state).toString());
                return;
            }
            if(!context.getSharedPreferences("detox_retro",0).getBoolean("enabled",false)||!RetroStationUI.phonePickerReady()){
                respond(output,409,"Unavailable","application/json","{\"error\":\"Open Gaming on the TV with Retro Station enabled.\"}");
                return;
            }
            RetroLibrary library=new RetroLibrary(context);
            if("list".equals(action)){
                org.json.JSONArray games=new org.json.JSONArray();
                for(RetroLibrary.Game game:library.games()){
                    if(game.available&&game.platform!=null&&RetroEmulators.supports(context,game.platform)){
                        String title=game.title();
                        games.put(new JSONObject().put("id",game.id)
                                .put("title",title.substring(0,Math.min(180,title.length())))
                                .put("platform",game.platform)
                                .put("cover",RetroLibrary.hasCover(context,game)));
                    }
                }
                respond(output,200,"OK","application/json; charset=utf-8",new JSONObject().put("games",games).toString());
                return;
            }
            RetroLibrary.Game game=library.get(body.optString("id"));
            if(game==null||!game.available||game.platform==null||!RetroEmulators.supports(context,game.platform))throw new IOException("Game unavailable");
            if("cover".equals(action)){
                android.graphics.Bitmap cover=RetroLibrary.loadCover(context,game);
                if(cover!=null){
                    java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                    try {cover.compress(android.graphics.Bitmap.CompressFormat.JPEG,85,bytes);}
                    finally {cover.recycle();}
                    respondBytes(output,200,"OK","image/jpeg",bytes.toByteArray());
                }else respond(output,404,"Unavailable","application/json","{\"error\":\"Cover unavailable\"}");
                return;
            }
            if("launch".equals(action)){
                if(!requestId.matches("[0-9a-f]{32}"))throw new IOException("Invalid request ID");
                RetroLaunch request=new RetroLaunch(requestId);
                RetroLaunch current=retroLaunches.compute(requester,(token,old)->
                        old!=null&&(old.pending()||old.id.equals(requestId))?old:request);
                if(current==request){
                    RetroStationUI.requestPhoneLaunch(game,()->running&&retroLaunches.get(requester)==request
                            &&request.pending()
                            &&(gamepadTokens.contains(requester)||requester.equals(sessionToken)),
                            state->request.state.compareAndSet("pending",state));
                }else if(!current.id.equals(requestId)){
                    respond(output,409,"Pending","application/json","{\"error\":\"A game request is already waiting on the TV.\"}");
                    return;
                }
                respond(output,202,"Accepted","application/json","{\"state\":\"pending\"}");
                return;
            }
        }catch(Exception ignored){}
        respond(output,404,"Unavailable","application/json","{\"error\":\"Game or picker action unavailable\"}");
    }

    private void maybePruneIdleGamepadTokens(long nowMs) {
        if (nowMs - lastGamepadPruneAt < 5_000L) return;
        lastGamepadPruneAt = nowMs;
        pruneIdleGamepadTokens(nowMs);
        RetroInputHub.syncRemoteSlots();
    }

    private void pruneIdleGamepadTokens(long nowMs) {
        RetroInputHub.PADS.expireState(nowMs);
        synchronized (gamepadTokens) {
            java.util.Iterator<String> it = gamepadTokens.iterator();
            while (it.hasNext()) {
                String tok = it.next();
                Long seenAt = gamepadTokenSeen.get(tok);
                if (RetroInputHub.PADS.slot("phone:" + tok, nowMs) == 0
                        && seenAt != null && nowMs - seenAt >= 45_000L) {
                    it.remove();
                    gamepadTokenSeen.remove(tok);
                    padRates.remove(tok);
                    wsPadRates.remove(tok);
                    Socket oldWs = activeWsSessions.remove(tok);
                    if (oldWs != null) { try { oldWs.close(); } catch (IOException ignored) { } }
                    retroLaunches.remove(tok);
                }
            }
        }
    }

    private boolean checkPadRate(String requester) {
        return checkRateMap(padRates, requester, 90L);
    }

    private boolean checkWsPadRate(String requester) {
        return checkRateMap(wsPadRates, requester, 160L);
    }

    private static boolean checkRateMap(Map<String, long[]> map, String requester, long limit) {
        long now = android.os.SystemClock.elapsedRealtime();
        long[] rate = map.computeIfAbsent(requester, k -> new long[]{now, 0});
        synchronized (rate) {
            if (now - rate[0] >= 1000L) {
                rate[0] = now;
                rate[1] = 0;
            }
            return ++rate[1] <= limit;
        }
    }

    private boolean isAuthorizedToken(String supplied) {
        if (supplied == null || supplied.isEmpty()) return false;
        String token = sessionToken;
        if (token != null && constantTimeEquals(token, supplied)) return true;
        synchronized (gamepadTokens) {
            for (String value : gamepadTokens) {
                if (constantTimeEquals(value, supplied)) {
                    gamepadTokenSeen.put(value, android.os.SystemClock.elapsedRealtime());
                    return true;
                }
            }
        }
        return false;
    }

    private boolean authorized(Map<String, String> headers) {
        String auth = headers.get("authorization");
        if (auth == null || !auth.startsWith("Bearer ")) return false;
        return isAuthorizedToken(auth.substring(7));
    }

    /** Rejects DNS-rebinding and cross-origin browser requests while allowing non-browser clients. */
    private boolean validRequestAuthority(Map<String, String> headers) {
        String expectedHost = address + ":" + PORT;
        String host = headers.get("host");
        if (host == null || !expectedHost.equalsIgnoreCase(host)) return false;
        String origin = headers.get("origin");
        return origin == null || origin.isEmpty()
                || ("http://" + expectedHost).equalsIgnoreCase(origin);
    }

    private boolean matchesVideoUpload(String id) {
        return resumableVideoId != null && id != null && constantTimeEquals(resumableVideoId, id);
    }

    private long availableCacheBytes() {
        try {
            File cacheDir = context.getCacheDir();
            if (cacheDir == null) return 0L;
            return new android.os.StatFs(cacheDir.getAbsolutePath()).getAvailableBytes();
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    private static long parseLong(String value, long fallback) {
        try { return value == null ? fallback : Long.parseLong(value); }
        catch (NumberFormatException error) { return fallback; }
    }

    private static String videoExtension(String filename, String mime) {
        String ext = null;
        if (filename != null) {
            String safe = filename.replace('\\', '/');
            int slash = safe.lastIndexOf('/');
            if (slash >= 0) safe = safe.substring(slash + 1);
            int dot = safe.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < safe.length()) ext = safe.substring(dot + 1).toLowerCase(Locale.US);
        }
        if (ext == null || ext.isEmpty()) {
            if (mime != null && mime.toLowerCase(Locale.US).startsWith("video/")) {
                String subtype = mime.substring(mime.indexOf('/') + 1).toLowerCase(Locale.US).split(";", 2)[0].trim();
                if ("quicktime".equals(subtype)) ext = "mov";
                else if ("x-matroska".equals(subtype)) ext = "mkv";
                else if ("3gpp".equals(subtype)) ext = "3gp";
                else if ("mp4".equals(subtype) || "webm".equals(subtype) || "mpeg".equals(subtype)) ext = subtype;
            }
        }
        return java.util.Arrays.asList("mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp", "ts", "mpg", "mpeg").contains(ext) ? ext : null;
    }
    private int countPendingMediaFiles(boolean video) {
        File cacheDir = context.getCacheDir();
        if (cacheDir == null) return 0;
        File[] files = cacheDir.listFiles((dir, name) -> video
                ? name.startsWith("phone-video-") && !name.endsWith(".part") && name.lastIndexOf('.') > "phone-video-".length()
                : name.startsWith("phone-wallpaper-") && name.endsWith(".image"));
        return files == null ? 0 : files.length;
    }

    private byte[] readAsset() throws IOException {
        int themeIdx = DetoxThemeEngine.presetIndex(context);
        byte[] cached = cachedThemedHtmlBytes;
        if (cached != null && cachedHtmlTheme == themeIdx) return cached;
        synchronized (htmlCacheLock) {
            themeIdx = DetoxThemeEngine.presetIndex(context);
            if (cachedThemedHtmlBytes != null && cachedHtmlTheme == themeIdx) return cachedThemedHtmlBytes;
            byte[] raw = cachedRawHtmlBytes;
            if (raw == null) {
                try (BufferedInputStream in = new BufferedInputStream(context.getAssets().open("phone_companion.html"));
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) >= 0) out.write(b, 0, n);
                    raw = out.toByteArray();
                    cachedRawHtmlBytes = raw;
                }
            }
            byte[] themed = DetoxThemeEngine.themeCompanionHtml(context, raw);
            cachedThemedHtmlBytes = themed;
            cachedHtmlTheme = themeIdx;
            return themed;
        }
    }

    private static JSONObject readJson(BufferedInputStream input, int length) throws IOException {
        if (length == 0) return new JSONObject();
        byte[] body = new byte[length];
        int offset = 0;
        while (offset < length) {
            int count = input.read(body, offset, length - offset);
            if (count < 0) throw new IOException("incomplete body");
            offset += count;
        }
        try { return new JSONObject(new String(body, StandardCharsets.UTF_8)); }
        catch (Exception error) { return new JSONObject(); }
    }

    private static int parseLength(String value) {
        if (value == null) return 0;
        try { int n = Integer.parseInt(value); return n < 0 ? -1 : n; }
        catch (NumberFormatException error) { return -1; }
    }

    private static String readLine(BufferedInputStream input, int limit) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') break;
            if (value != '\r') line.write(value);
            if (line.size() > limit) throw new IOException("line too long");
        }
        if (value == -1 && line.size() == 0) return null;
        return new String(line.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void respond(BufferedOutputStream out, int status, String reason, String type, String body) throws IOException {
        respondBytes(out, status, reason, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void respondBytes(BufferedOutputStream out, int status, String reason, String type, byte[] body) throws IOException {
        String header = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static void invalidateActiveAppsCache() {
        PhoneCompanionServer current = activeServer;
        if (current != null) {
            synchronized (current.appsCacheLock) {
                current.cachedAppsJson = null;
                current.cachedAppsJsonAt = 0L;
            }
        }
    }

    static void cleanupOrphanedCache(Context context) {
        if (context == null || activeServer != null) return;
        cleanupOrphanedUploads(context, "", "", true);
    }

    private static void cleanupOrphanedUploads(Context context, String keepWallpaperUpload, String keepVideoUpload, boolean aggressive) {
        File cacheDir = context.getCacheDir();
        if (cacheDir == null) return;
        long staleBefore = System.currentTimeMillis() - 10L * 60_000L;
        File[] stale = cacheDir.listFiles((dir, name) -> {
            if (CompanionSessionPolicy.stagedUpload(name) && !name.equals(keepWallpaperUpload) && !name.equals(keepVideoUpload)) return true;
            if (name.startsWith("phone-video-") && name.endsWith(".part")) return true;
            if (name.startsWith("phone-rom-") && name.endsWith(".part")) return true;
            boolean finalizedMedia = (name.startsWith("phone-video-") && name.lastIndexOf('.') > "phone-video-".length())
                    || (name.startsWith("phone-wallpaper-") && name.endsWith(".image"));
            return finalizedMedia && (aggressive || new File(dir, name).lastModified() < staleBefore);
        });
        if (stale != null) for (File f : stale) if (f.isFile()) f.delete();
    }

    private static boolean isLanCandidate(NetworkCapabilities caps) {
        if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false;
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private static boolean isExcludedInterfaceName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.startsWith("tun") || lower.startsWith("tap") || lower.startsWith("ppp")
                || lower.startsWith("wg") || lower.startsWith("ipsec") || lower.startsWith("rmnet")
                || lower.startsWith("ccmni") || lower.startsWith("v4-") || lower.startsWith("dummy");
    }

    private static String localWifiAddress(Context context) throws IOException {
        try {
            ConnectivityManager connectivity = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivity != null) {
                if (Build.VERSION.SDK_INT >= 23) {
                    Network active = connectivity.getActiveNetwork();
                    if (active != null && isLanCandidate(connectivity.getNetworkCapabilities(active))) {
                        String activeAddress = firstLocalAddress(connectivity.getLinkProperties(active));
                        if (activeAddress != null) return activeAddress;
                    }
                }
                Network[] all = connectivity.getAllNetworks();
                if (all != null) {
                    for (Network net : all) {
                        if (isLanCandidate(connectivity.getNetworkCapabilities(net))) {
                            String addr = firstLocalAddress(connectivity.getLinkProperties(net));
                            if (addr != null) return addr;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                int ip = wifi.getConnectionInfo().getIpAddress();
                if (ip != 0) return String.format(Locale.US, "%d.%d.%d.%d", ip & 255, (ip >> 8) & 255,
                        (ip >> 16) & 255, (ip >> 24) & 255);
            }
        } catch (Exception ignored) {}
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces != null) {
            for (NetworkInterface nic : Collections.list(interfaces)) {
                if (!nic.isUp() || nic.isLoopback() || isExcludedInterfaceName(nic.getName())) continue;
                for (InetAddress candidate : Collections.list(nic.getInetAddresses()))
                    if (candidate instanceof Inet4Address && candidate.isSiteLocalAddress() && !candidate.isLoopbackAddress())
                        return candidate.getHostAddress();
            }
        }
        throw new IOException("Connect the TV to your home network, then try again.");
    }

    private void writeActiveCache(boolean active) {
        File cacheFile = new File(context.getCacheDir(), "companion-active.txt");
        if (!active) { cacheFile.delete(); return; }
        File tmp = new File(context.getCacheDir(), "companion-active.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((url() + "\n" + pin + "\n" + pairingUrl()).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) { tmp.delete(); return; }
        tmp.renameTo(cacheFile);
    }

    static String[] readActiveFromCache(Context context) {
        File cacheFile = new File(context.getCacheDir(), "companion-active.txt");
        if (!cacheFile.isFile() || cacheFile.length() <= 0 || cacheFile.length() > 1024) return null;
        try (FileInputStream in = new FileInputStream(cacheFile)) {
            byte[] buf = new byte[(int) cacheFile.length()];
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n < 0) break;
                total += n;
            }
            String[] lines = new String(buf, 0, total, StandardCharsets.UTF_8).split("\n", 3);
            if (lines.length == 3 && !lines[0].isEmpty() && !lines[1].isEmpty() && !lines[2].isEmpty()) return lines;
        } catch (IOException ignored) { }
        return null;
    }

    private static String decodeUploadFileName(String raw) {
        if (raw == null || raw.isEmpty() || raw.indexOf('%') < 0) return raw;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '%' && i + 2 < raw.length()) {
                int hi = Character.digit(raw.charAt(i + 1), 16);
                int lo = Character.digit(raw.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] utf = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            bytes.write(utf, 0, utf.length);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String firstLocalAddress(LinkProperties properties) {
        if (properties == null) return null;
        for (LinkAddress link : properties.getLinkAddresses()) {
            InetAddress address = link.getAddress();
            if (address instanceof Inet4Address && address.isSiteLocalAddress() && !address.isLoopbackAddress())
                return address.getHostAddress();
        }
        return null;
    }
}
