package com.rudra.retro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Receives native frames directly into reusable bitmaps; supports full-screen fill, original aspect, console bezels, rotation, and CRT/LCD filters. */
final class RetroGameView extends View {
    static final int MAX_FRAME_WIDTH = 1280;
    static final int MAX_FRAME_HEIGHT = 960;
    static final int DISPLAY_OFF = 0;
    static final int DISPLAY_CRT = 1;
    static final int DISPLAY_LCD = 2;
    static final int BEZEL_OFF = 0;
    static final int BEZEL_FRAME = 1;
    static final int BEZEL_GLOW = 2;

    private final Paint paint = new Paint();
    private final Paint scanlinePaint = new Paint();
    private final Paint lcdPaint = new Paint();
    private final Paint vignettePaint = new Paint();
    private final Paint bezelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bezelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF destination = new RectF();
    private final RectF rotatedDestination = new RectF();
    private final Rect source = new Rect();
    private Bitmap scanlineTile;
    private Bitmap lcdTile;
    private final Object frameLock = new Object();
    private final Bitmap[] framePool = new Bitmap[4];
    private Bitmap frontFrame;
    private Bitmap backFrame;
    private Bitmap acquiredFrame;
    private Bitmap drawingFrame;
    private Bitmap previousDrawnFrame;
    private final java.util.IdentityHashMap<Bitmap, Integer> capturingCounts = new java.util.IdentityHashMap<>();
    private final java.util.ArrayList<Bitmap> pendingRecycle = new java.util.ArrayList<>();
    private int bufferWidth = MAX_FRAME_WIDTH;
    private int bufferHeight = MAX_FRAME_HEIGHT;
    private int frameWidth;
    private int frameHeight;
    private volatile boolean fillScreen = true;
    private volatile float targetAspect = 4f / 3f;
    private volatile int displayFilter = DISPLAY_OFF;
    private volatile int bezelMode = BEZEL_FRAME;
    private volatile int rotation;
    private volatile int backdropColor = Color.BLACK;
    private volatile int bezelSeamColor;
    private volatile int portraitTopInsetPx;
    private final float density;
    private volatile String platform = "";
    private volatile String platformUpper = "RETRO";
    private volatile boolean smoothFilter;
    private LinearGradient cachedLeftBezelShader, cachedRightBezelShader;
    private int cachedBezelMode = -1, cachedBezelVw, cachedBezelVh;
    private float cachedBezelLeft = -1f, cachedBezelRight = -1f;
    private int cachedGlowLeftColor = 0xFF1A2636, cachedGlowRightColor = 0xFF1A2636;
    private int glowSampleCountdown;

    RetroGameView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        paint.setFilterBitmap(false);
        paint.setDither(false);
        ensureScanlineShader();
        ensureLcdShader();
        vignettePaint.setStyle(Paint.Style.STROKE);
        vignettePaint.setColor(0x50000000);
        bezelTextPaint.setTypeface(DetoxUiKit.boldTypeface());
        bezelTextPaint.setLetterSpacing(0.14f);
        setFocusable(false);
    }

    private void ensureScanlineShader() {
        if (scanlineTile != null && !scanlineTile.isRecycled()) return;
        Bitmap tile = Bitmap.createBitmap(1, 4, Bitmap.Config.ARGB_8888);
        tile.setPixel(0, 0, 0x00000000);
        tile.setPixel(0, 1, 0x00000000);
        tile.setPixel(0, 2, 0x46000000);
        tile.setPixel(0, 3, 0x18000000);
        scanlineTile = tile;
        scanlinePaint.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    private void ensureLcdShader() {
        if (lcdTile != null && !lcdTile.isRecycled()) return;
        Bitmap tile = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int c = (x == 3 && y == 3) ? 0x42000000 : (x == 3 || y == 3) ? 0x2C000000 : 0x00000000;
                tile.setPixel(x, y, c);
            }
        }
        lcdTile = tile;
        lcdPaint.setShader(new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
    }

    private static int[] bufferSizeForPlatform(String name) {
        if ("NES".equals(name) || "GBA".equals(name) || "GB".equals(name) || "GBC".equals(name)
                || "Master System".equals(name) || "Game Gear".equals(name) || "SG-1000".equals(name)) {
            return new int[] { 320, 256 };
        }
        if ("SNES".equals(name) || "Genesis".equals(name) || "Sega CD".equals(name)) {
            return new int[] { 512, 576 };
        }
        if (RetroEmulators.isArcadePlatform(name)) {
            return new int[] { 768, 640 };
        }
        return new int[] { MAX_FRAME_WIDTH, MAX_FRAME_HEIGHT };
    }

    private boolean isCapturedLocked(Bitmap bitmap) {
        Integer count = capturingCounts.get(bitmap);
        return count != null && count > 0;
    }

    private void drainPendingRecycleLocked() {
        for (int i = pendingRecycle.size() - 1; i >= 0; i--) {
            Bitmap b = pendingRecycle.get(i);
            if (b == null || b.isRecycled()) {
                pendingRecycle.remove(i);
                continue;
            }
            if (b != frontFrame && b != backFrame && b != acquiredFrame
                    && b != drawingFrame && b != previousDrawnFrame && !isCapturedLocked(b)) {
                pendingRecycle.remove(i);
                b.recycle();
            }
        }
    }

    private void ensureFrameBuffersLocked() {
        drainPendingRecycleLocked();
        boolean needsAlloc = backFrame == null || framePool[0] == null || framePool[0].isRecycled()
                || framePool[0].getWidth() != bufferWidth || framePool[0].getHeight() != bufferHeight;
        if (!needsAlloc) return;
        for (int i = 0; i < framePool.length; i++) {
            Bitmap old = framePool[i];
            if (old != null && !old.isRecycled()) {
                if (old != acquiredFrame && old != drawingFrame && old != previousDrawnFrame && !isCapturedLocked(old)) {
                    old.recycle();
                } else if (!pendingRecycle.contains(old)) {
                    pendingRecycle.add(old);
                }
            }
            framePool[i] = Bitmap.createBitmap(bufferWidth, bufferHeight, Bitmap.Config.ARGB_8888);
        }
        frontFrame = null;
        drawingFrame = null;
        previousDrawnFrame = null;
        backFrame = framePool[0];
        frameWidth = 0;
        frameHeight = 0;
    }

    Bitmap acquireFrameBitmap() {
        synchronized (frameLock) {
            ensureFrameBuffersLocked();
            acquiredFrame = backFrame;
            return backFrame;
        }
    }

    void release() {
        synchronized (frameLock) {
            Bitmap inFlight = acquiredFrame;
            frontFrame = null;
            backFrame = null;
            drawingFrame = null;
            previousDrawnFrame = null;
            for (int i = 0; i < framePool.length; i++) {
                Bitmap b = framePool[i];
                framePool[i] = null;
                if (b != null && !b.isRecycled()) {
                    if (b == inFlight || isCapturedLocked(b)) {
                        if (!pendingRecycle.contains(b)) pendingRecycle.add(b);
                    } else {
                        b.recycle();
                    }
                }
            }
            drainPendingRecycleLocked();
            frameWidth = 0;
            frameHeight = 0;
        }
        scanlinePaint.setShader(null);
        lcdPaint.setShader(null);
        if (scanlineTile != null && !scanlineTile.isRecycled()) scanlineTile.recycle();
        scanlineTile = null;
        if (lcdTile != null && !lcdTile.isRecycled()) lcdTile.recycle();
        lcdTile = null;
        cachedLeftBezelShader = null;
        cachedRightBezelShader = null;
        cachedBezelMode = -1;
    }

    void setFillScreen(boolean fill) {
        if (fillScreen == fill) return;
        fillScreen = fill;
        postInvalidateOnAnimation();
    }

    void setAspectRatio(float aspect) {
        float clamped = Math.max(0.5f, Math.min(2.2f, aspect));
        if (Math.abs(targetAspect - clamped) < 0.005f) return;
        targetAspect = clamped;
        postInvalidateOnAnimation();
    }

    void setRotation(int libretroRotation) {
        int clamped = libretroRotation & 3;
        if (rotation == clamped) return;
        rotation = clamped;
        postInvalidateOnAnimation();
    }

    void setPortraitTopInset(int topPx) {
        portraitTopInsetPx = Math.max(0, topPx);
        postInvalidate();
    }

    void copyDestinationRect(RectF out) {
        out.set(destination);
    }

    void setBackdropColor(int color) {
        if (backdropColor == color) return;
        backdropColor = color;
        postInvalidateOnAnimation();
    }

    void setBezelSeamColor(int color) {
        if (bezelSeamColor == color) return;
        bezelSeamColor = color;
        postInvalidateOnAnimation();
    }

    void setDisplayFilter(int mode) {
        int clamped = Math.max(DISPLAY_OFF, Math.min(DISPLAY_LCD, mode));
        if (displayFilter == clamped) return;
        displayFilter = clamped;
        postInvalidateOnAnimation();
    }

    void setBezelMode(int mode) {
        int clamped = Math.max(BEZEL_OFF, Math.min(BEZEL_GLOW, mode));
        if (bezelMode == clamped) return;
        bezelMode = clamped;
        postInvalidateOnAnimation();
    }

    void setPlatform(String platformName) {
        String clean = platformName == null ? "Retro" : platformName;
        int[] size = bufferSizeForPlatform(clean);
        synchronized (frameLock) {
            if (clean.equals(platform) && framePool[0] != null
                    && bufferWidth == size[0] && bufferHeight == size[1]) return;
            platform = clean;
            platformUpper = clean.toUpperCase(java.util.Locale.ROOT);
            if (bufferWidth != size[0] || bufferHeight != size[1] || framePool[0] == null) {
                bufferWidth = size[0];
                bufferHeight = size[1];
                ensureFrameBuffersLocked();
            }
        }
        postInvalidateOnAnimation();
    }

    void setSmoothFilter(boolean enabled) {
        if (smoothFilter == enabled) return;
        smoothFilter = enabled;
        paint.setFilterBitmap(enabled);
        paint.setDither(enabled);
        postInvalidateOnAnimation();
    }

    Bitmap captureThumbnail() {
        final Bitmap frame;
        final int fw;
        final int fh;
        synchronized (frameLock) {
            frame = frontFrame;
            fw = frameWidth;
            fh = frameHeight;
            if (frame == null || fw <= 0 || fh <= 0 || frame.isRecycled()
                    || fw > frame.getWidth() || fh > frame.getHeight()) return null;
            Integer existing = capturingCounts.get(frame);
            capturingCounts.put(frame, existing == null ? 1 : existing + 1);
        }
        try {
            int tw = 240, th = 180;
            Bitmap thumb = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(thumb);
            Rect src = new Rect(0, 0, fw, fh);
            int rot = rotation;
            Paint thumbPaint = new Paint();
            thumbPaint.setFilterBitmap(smoothFilter);
            thumbPaint.setDither(smoothFilter);
            if (rot == 0) {
                c.drawBitmap(frame, src, new Rect(0, 0, tw, th), thumbPaint);
            } else {
                float degrees = ((4 - rot) & 3) * 90f;
                c.save();
                c.rotate(degrees, tw * 0.5f, th * 0.5f);
                if (rot == 1 || rot == 3) {
                    float dw = th;
                    float dh = tw;
                    c.drawBitmap(frame, src, new RectF((tw - dw) * 0.5f, (th - dh) * 0.5f, (tw + dw) * 0.5f, (th + dh) * 0.5f), thumbPaint);
                } else {
                    c.drawBitmap(frame, src, new Rect(0, 0, tw, th), thumbPaint);
                }
                c.restore();
            }
            return thumb;
        } finally {
            synchronized (frameLock) {
                Integer remaining = capturingCounts.get(frame);
                if (remaining == null || remaining <= 1) capturingCounts.remove(frame);
                else capturingCounts.put(frame, remaining - 1);
                drainPendingRecycleLocked();
            }
        }
    }

    void present(Bitmap completedFrame, int width, int height) {
        if (completedFrame == null || width <= 0 || height <= 0
                || width > completedFrame.getWidth() || height > completedFrame.getHeight()) return;
        synchronized (frameLock) {
            if (completedFrame == acquiredFrame) acquiredFrame = null;
            if (completedFrame != backFrame) {
                drainPendingRecycleLocked();
                return;
            }
            frontFrame = completedFrame;
            frameWidth = width;
            frameHeight = height;
            Bitmap next = null;
            for (Bitmap candidate : framePool) {
                if (candidate != null && !candidate.isRecycled()
                        && candidate != frontFrame && candidate != drawingFrame
                        && candidate != previousDrawnFrame && !isCapturedLocked(candidate)) {
                    next = candidate;
                    break;
                }
            }
            if (next == null) {
                for (Bitmap candidate : framePool) {
                    if (candidate != null && !candidate.isRecycled()
                            && candidate != frontFrame && candidate != drawingFrame
                            && !isCapturedLocked(candidate)) {
                        next = candidate;
                        break;
                    }
                }
            }
            backFrame = next != null ? next : completedFrame;
            drainPendingRecycleLocked();
        }
        postInvalidateOnAnimation();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(backdropColor);
        final Bitmap frame;
        final int fw;
        final int fh;
        synchronized (frameLock) {
            frame = frontFrame;
            fw = frameWidth;
            fh = frameHeight;
            if (frame == null || fw <= 0 || fh <= 0 || frame.isRecycled()
                    || fw > frame.getWidth() || fh > frame.getHeight()) return;
            if (drawingFrame != frame) {
                previousDrawnFrame = drawingFrame;
                drawingFrame = frame;
                drainPendingRecycleLocked();
            }
        }
        int rot = rotation;
        boolean oddRot = (rot == 1 || rot == 3);
        boolean isPortrait = getHeight() > getWidth();
        if (fillScreen && !isPortrait) {
            destination.set(0, 0, getWidth(), getHeight());
        } else if (isPortrait) {
            float aspect = targetAspect > 0f ? targetAspect : (4f / 3f);
            if (oddRot && aspect > 1f) aspect = 1f / aspect;
            float maxH = Math.max(density * 140f, (getHeight() - portraitTopInsetPx) * 0.56f);
            float width = getWidth();
            float height = width / aspect;
            if (height > maxH) { height = maxH; width = height * aspect; }
            float left = (getWidth() - width) * 0.5f;
            float top = portraitTopInsetPx + density * 42f;
            if (top + height > getHeight() * 0.62f) top = Math.max(portraitTopInsetPx, getHeight() * 0.62f - height);
            destination.set(left, top, left + width, top + height);
        } else {
            float aspect = targetAspect > 0f ? targetAspect : (4f / 3f);
            if (oddRot && aspect > 1f) aspect = 1f / aspect;
            float width = Math.min(getWidth(), getHeight() * aspect);
            float height = width / aspect;
            if (height > getHeight()) { height = getHeight(); width = height * aspect; }
            float left = (getWidth() - width) * 0.5f;
            float top = (getHeight() - height) * 0.5f;
            destination.set(left, top, left + width, top + height);
        }
        source.set(0, 0, fw, fh);
        if (!fillScreen && bezelMode != BEZEL_OFF && (destination.left > 2f || destination.top > 2f)) {
            drawBezel(canvas, frame, fw, fh);
        } else if (!fillScreen && bezelSeamColor != 0 && destination.left > 1f) {
            float seamW = Math.max(1f, density);
            bezelPaint.setShader(null);
            bezelPaint.setStyle(Paint.Style.STROKE);
            bezelPaint.setStrokeWidth(seamW);
            bezelPaint.setColor(bezelSeamColor);
            canvas.drawLine(destination.left - seamW * 0.5f, destination.top, destination.left - seamW * 0.5f, destination.bottom, bezelPaint);
            canvas.drawLine(destination.right + seamW * 0.5f, destination.top, destination.right + seamW * 0.5f, destination.bottom, bezelPaint);
            bezelPaint.setStyle(Paint.Style.FILL);
        }
        if (rot == 0) {
            canvas.drawBitmap(frame, source, destination, paint);
            if (displayFilter == DISPLAY_CRT) {
                ensureScanlineShader();
                canvas.drawRect(destination, scanlinePaint);
            }
        } else {
            float degrees = ((4 - rot) & 3) * 90f;
            float cx = destination.centerX();
            float cy = destination.centerY();
            float dw = oddRot ? destination.height() : destination.width();
            float dh = oddRot ? destination.width() : destination.height();
            rotatedDestination.set(cx - dw * 0.5f, cy - dh * 0.5f, cx + dw * 0.5f, cy + dh * 0.5f);
            canvas.save();
            canvas.rotate(degrees, cx, cy);
            canvas.drawBitmap(frame, source, rotatedDestination, paint);
            if (displayFilter == DISPLAY_CRT) {
                ensureScanlineShader();
                canvas.drawRect(rotatedDestination, scanlinePaint);
            }
            canvas.restore();
        }
        if (displayFilter == DISPLAY_CRT) {
            float border = Math.max(6f, destination.width() * 0.012f);
            vignettePaint.setStrokeWidth(border);
            canvas.drawRect(destination.left + border * 0.5f, destination.top + border * 0.5f,
                    destination.right - border * 0.5f, destination.bottom - border * 0.5f, vignettePaint);
        } else if (displayFilter == DISPLAY_LCD) {
            ensureLcdShader();
            canvas.drawRect(destination, lcdPaint);
        }
    }

    private void ensureBezelShaders(int mode, int vw, int vh) {
        if (cachedBezelMode == mode && cachedBezelVw == vw && cachedBezelVh == vh
                && Math.abs(cachedBezelLeft - destination.left) < 0.5f
                && Math.abs(cachedBezelRight - destination.right) < 0.5f
                && cachedLeftBezelShader != null && cachedRightBezelShader != null) {
            return;
        }
        cachedBezelMode = mode;
        cachedBezelVw = vw;
        cachedBezelVh = vh;
        cachedBezelLeft = destination.left;
        cachedBezelRight = destination.right;
        if (mode == BEZEL_GLOW) {
            cachedLeftBezelShader = new LinearGradient(destination.left, 0f, 0f, 0f,
                    0x0004060A, 0xFF04060A, Shader.TileMode.CLAMP);
            cachedRightBezelShader = new LinearGradient(destination.right, 0f, vw, 0f,
                    0x0004060A, 0xFF04060A, Shader.TileMode.CLAMP);
        } else {
            cachedLeftBezelShader = new LinearGradient(0f, 0f, destination.left, 0f,
                    0xFF070B12, 0xFF101724, Shader.TileMode.CLAMP);
            cachedRightBezelShader = new LinearGradient(destination.right, 0f, vw, 0f,
                    0xFF101724, 0xFF070B12, Shader.TileMode.CLAMP);
        }
    }

    private void drawBezel(Canvas canvas, Bitmap frame, int fw, int fh) {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0) return;
        if (bezelMode == BEZEL_GLOW) {
            if (destination.left > 2f) {
                if (glowSampleCountdown-- <= 0) {
                    glowSampleCountdown = 3;
                    cachedGlowLeftColor = sampleEdgeColor(frame, fw, fh, true);
                    cachedGlowRightColor = sampleEdgeColor(frame, fw, fh, false);
                }
                ensureBezelShaders(BEZEL_GLOW, vw, vh);
                bezelPaint.setStyle(Paint.Style.FILL);
                bezelPaint.setShader(null);
                bezelPaint.setColor(0xFF04060A);
                canvas.drawRect(0f, 0f, destination.left, vh, bezelPaint);
                canvas.drawRect(destination.right, 0f, vw, vh, bezelPaint);

                bezelPaint.setColor((cachedGlowLeftColor & 0x00FFFFFF) | 0x66000000);
                canvas.drawRect(0f, 0f, destination.left, vh, bezelPaint);
                bezelPaint.setShader(cachedLeftBezelShader);
                canvas.drawRect(0f, 0f, destination.left, vh, bezelPaint);

                bezelPaint.setShader(null);
                bezelPaint.setColor((cachedGlowRightColor & 0x00FFFFFF) | 0x66000000);
                canvas.drawRect(destination.right, 0f, vw, vh, bezelPaint);
                bezelPaint.setShader(cachedRightBezelShader);
                canvas.drawRect(destination.right, 0f, vw, vh, bezelPaint);
                bezelPaint.setShader(null);
            }
            return;
        }
        int accent = platformAccent(platform);
        int accentSoft = (accent & 0x00FFFFFF) | 0x2E000000;
        int accentGlow = (accent & 0x00FFFFFF) | 0x88000000;
        if (destination.left > 2f) {
            ensureBezelShaders(BEZEL_FRAME, vw, vh);
            bezelPaint.setStyle(Paint.Style.FILL);
            bezelPaint.setShader(cachedLeftBezelShader);
            canvas.drawRect(0f, 0f, destination.left, vh, bezelPaint);
            bezelPaint.setShader(cachedRightBezelShader);
            canvas.drawRect(destination.right, 0f, vw, vh, bezelPaint);
            bezelPaint.setShader(null);

            float barW = destination.left;
            float stripeXLeft = Math.max(4f, destination.left - Math.max(4f, barW * 0.06f));
            float stripeXRight = Math.min(vw - 4f, destination.right + Math.max(4f, barW * 0.06f));
            bezelPaint.setColor(accentGlow);
            bezelPaint.setStrokeWidth(Math.max(2f, vw * 0.0022f));
            canvas.drawLine(stripeXLeft, vh * 0.10f, stripeXLeft, vh * 0.90f, bezelPaint);
            canvas.drawLine(stripeXRight, vh * 0.10f, stripeXRight, vh * 0.90f, bezelPaint);

            bezelPaint.setColor(accentSoft);
            bezelPaint.setStrokeWidth(Math.max(1f, vh * 0.002f));
            for (int i = 0; i < 6; i++) {
                float y = vh * (0.20f + i * 0.025f);
                canvas.drawLine(barW * 0.18f, y, barW * 0.72f, y, bezelPaint);
                canvas.drawLine(destination.right + barW * 0.28f, y, vw - barW * 0.18f, y, bezelPaint);
            }

            if (barW >= 64f) {
                float textSize = Math.max(11f, Math.min(18f, barW * 0.11f));
                bezelTextPaint.setTextSize(textSize);
                bezelTextPaint.setColor((accent & 0x00FFFFFF) | 0xAA000000);
                bezelTextPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(platformUpper, barW * 0.5f, vh * 0.88f, bezelTextPaint);
                canvas.drawText("RUDRA", destination.right + barW * 0.5f, vh * 0.88f, bezelTextPaint);
            }
        }
        bezelPaint.setStyle(Paint.Style.STROKE);
        bezelPaint.setStrokeWidth(Math.max(2f, vw * 0.002f));
        bezelPaint.setColor((accent & 0x00FFFFFF) | 0x55000000);
        canvas.drawRect(destination.left - 1f, destination.top - 1f, destination.right + 1f, destination.bottom + 1f, bezelPaint);
        bezelPaint.setStyle(Paint.Style.FILL);
    }

    private static int sampleEdgeColor(Bitmap frame, int fw, int fh, boolean left) {
        if (frame == null || frame.isRecycled() || fw <= 2 || fh <= 4) return 0xFF1A2636;
        int x = left ? Math.min(fw - 1, 2) : Math.max(0, fw - 3);
        int r = 0, g = 0, b = 0;
        for (int i = 1; i <= 2; i++) {
            int y = Math.min(fh - 1, (fh * i) / 3);
            int px = frame.getPixel(x, y);
            r += Color.red(px);
            g += Color.green(px);
            b += Color.blue(px);
        }
        return Color.rgb(r >> 1, g >> 1, b >> 1);
    }

    private static int platformAccent(String name) {
        if ("NES".equals(name)) return 0xFFE53935;
        if ("SNES".equals(name)) return 0xFF9C7CE8;
        if ("PlayStation".equals(name)) return 0xFF3E8BFF;
        if ("GBA".equals(name)) return 0xFF7B5CFF;
        if ("GB".equals(name) || "GBC".equals(name)) return 0xFF8BC34A;
        if ("Genesis".equals(name)) return 0xFF00BCD4;
        if ("Sega CD".equals(name)) return 0xFF3B82F6;
        if ("SG-1000".equals(name)) return 0xFF14B8A6;
        if ("CPS1".equals(name)) return 0xFFFF9800;
        if ("CPS2".equals(name)) return 0xFF38BDF8;
        if ("CPS3".equals(name)) return 0xFFF43F5E;
        if ("Neo Geo".equals(name)) return 0xFFFACC15;
        if ("Arcade".equals(name)) return 0xFFFB923C;
        return 0xFF4FD6E7;
    }
}
