package com.rudra.retro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.View;

/** Smooth Gradflow/Stripe-inspired drifting mesh gradient orbs and PS5-style soft bokeh particles. */
final class RetroStationTerrainView extends View implements Runnable {
    // 29ms vsync-aligned gate hits every 2nd vsync cleanly (30fps on 60Hz, 25fps on 50Hz).
    private static final long FRAME_INTERVAL_MS = 29L;
    private static final int ORB_COUNT = 2;
    private static final int BOKEH_COUNT = 12;
    private static final int ORB_TEX_SIZE = 96;
    private static final int BOKEH_TEX_SIZE = 48;

    private static final int[][][] THEME_ORBS = {
            { // 0: Cyber Cyan
                    {0x8A0EA5E9, 0x3F0EA5E9, 0x000EA5E9},
                    {0x743B82F6, 0x343B82F6, 0x003B82F6}
            },
            { // 1: NES Crimson
                    {0x88E11D48, 0x3EE11D48, 0x00E11D48},
                    {0x6EF97316, 0x30F97316, 0x00F97316}
            },
            { // 2: PlayStation Midnight
                    {0x8A6366F1, 0x3F6366F1, 0x006366F1},
                    {0x748B5CF6, 0x348B5CF6, 0x008B5CF6}
            },
            { // 3: CRT Phosphor Mint
                    {0x8210B981, 0x3A10B981, 0x0010B981},
                    {0x7214B8A6, 0x3214B8A6, 0x0014B8A6}
            },
            { // 4: Synthwave Sunset
                    {0x84EC4899, 0x3EEC4899, 0x00EC4899},
                    {0x74A855F7, 0x34A855F7, 0x00A855F7}
            },
            { // 5: Analogue Obsidian
                    {0x7264748B, 0x3264748B, 0x0064748B},
                    {0x64D4AF37, 0x2BD4AF37, 0x00D4AF37}
            },
            { // 6: Arcade Tangerine
                    {0x86F97316, 0x3EF97316, 0x00F97316},
                    {0x722563EB, 0x322563EB, 0x002563EB}
            },
            { // 7: Game Boy Matrix
                    {0x7E84CC16, 0x3A84CC16, 0x0084CC16},
                    {0x6E10B981, 0x3210B981, 0x0010B981}
            }
    };

    private static final int[] THEME_BOKEH = {
            0xFFBAE6FD, // Cyber Cyan
            0xFFFECDD3, // NES Crimson
            0xFFDDD6FE, // PlayStation Midnight
            0xFFA7F3D0, // CRT Phosphor Mint
            0xFFFDE68A, // Synthwave Sunset
            0xFFFEF3C7, // Analogue Obsidian
            0xFFFED7AA, // Arcade Tangerine
            0xFFECFCCB  // Game Boy Matrix
    };

    private static final float[] ORB_RADIUS_FRAC = {0.58f, 0.52f};
    private static final float[] ORB_SPEED_X = {0.38f, 0.28f};
    private static final float[] ORB_SPEED_Y = {0.26f, 0.36f};
    private static final float[] ORB_PHASE_X = {0.0f, 2.1f};
    private static final float[] ORB_PHASE_Y = {1.2f, 0.4f};

    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bokehPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint topRimPaint = new Paint();
    private final android.graphics.Matrix sheenMatrix = new android.graphics.Matrix();
    private LinearGradient sheenShader;
    private float sheenCornerRadius;
    private final Bitmap[] orbBitmaps = new Bitmap[ORB_COUNT];
    private Bitmap bokehBitmap;
    private int textureGeneration;
    private static final java.util.concurrent.ExecutorService TEX_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "Detox-TerrainTex");
                t.setDaemon(true);
                return t;
            });

    private final Rect orbSrc = new Rect(0, 0, ORB_TEX_SIZE, ORB_TEX_SIZE);
    private final Rect bokehSrc = new Rect(0, 0, BOKEH_TEX_SIZE, BOKEH_TEX_SIZE);
    private final RectF dstRect = new RectF();

    private final float[] bokehX = new float[BOKEH_COUNT];
    private final float[] bokehY = new float[BOKEH_COUNT];
    private final float[] bokehSpeed = new float[BOKEH_COUNT];
    private final float[] bokehDrift = new float[BOKEH_COUNT];
    private final float[] bokehPhase = new float[BOKEH_COUNT];
    private final float[] bokehRadius = new float[BOKEH_COUNT];
    private final int[] bokehAlpha = new int[BOKEH_COUNT];
    private final float[] bokehDepth = new float[BOKEH_COUNT];

    private final boolean terrainEnabled;
    private final boolean animationAllowed;
    private final boolean neutralGlassSheen;
    private final float density;

    private int themeIndex;
    private int currentAccent = 0xFF38BDF8;
    private int targetAccent = 0xFF38BDF8;
    private int lastBokehColor;
    private final SparseArray<PorterDuffColorFilter> bokehFilterCache = new SparseArray<>();
    private float currentParallax;
    private float targetParallax;

    private long accumulatedMs;
    private long lastTickMs;
    private long pausedUntilMs;
    private boolean framesActive;
    private int viewWidth;
    private int viewHeight;

    static RetroStationTerrainView glassSheen(Context context, boolean motionAllowed, float cornerRadiusPx) {
        RetroStationTerrainView view = new RetroStationTerrainView(context, true, motionAllowed, true);
        view.sheenCornerRadius = Math.max(0f, cornerRadiusPx);
        return view;
    }

    RetroStationTerrainView(Context context, boolean enabled, boolean motionAllowed) {
        this(context, enabled, motionAllowed, false);
    }

    private RetroStationTerrainView(Context context, boolean enabled, boolean motionAllowed, boolean glassOnly) {
        super(context);
        terrainEnabled = enabled;
        animationAllowed = motionAllowed;
        neutralGlassSheen = glassOnly;
        density = context.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setFocusable(false);
        setFocusableInTouchMode(false);
        setClickable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        // Deterministic PS5-style soft bokeh particles (zero runtime allocation).
        for (int i = 0; i < BOKEH_COUNT; i++) {
            float seed = (i * 0.6180339f) % 1f;
            float seed2 = ((i * 1.3247179f) + 0.17f) % 1f;
            float seed3 = ((i * 0.7548777f) + 0.43f) % 1f;
            bokehX[i] = (i + 0.5f) / BOKEH_COUNT;
            bokehY[i] = seed;
            bokehSpeed[i] = 0.022f + seed2 * 0.030f;
            bokehDrift[i] = (seed3 - 0.5f) * 0.018f;
            bokehPhase[i] = seed * 6.283185f;
            bokehRadius[i] = (4.0f + seed2 * 14.0f) * density;
            bokehAlpha[i] = 36 + Math.round(seed * 60f);
            bokehDepth[i] = 0.4f + (i / (float) BOKEH_COUNT) * 0.8f;
        }
    }

    void setTheme(int index) {
        int clamped = Math.max(0, Math.min(THEME_ORBS.length - 1, index));
        if (themeIndex == clamped) return;
        themeIndex = clamped;
        lastBokehColor = 0;
        if (!terrainEnabled || neutralGlassSheen || !isAttachedToWindow()) return;
        final int gen = ++textureGeneration;
        final int targetTheme = clamped;
        TEX_WORKER.execute(() -> {
            Bitmap[] built = createOrbBitmaps(targetTheme);
            post(() -> {
                if (gen != textureGeneration || !isAttachedToWindow()) {
                    for (Bitmap b : built) if (b != null) b.recycle();
                    return;
                }
                for (int i = 0; i < orbBitmaps.length; i++) {
                    if (orbBitmaps[i] != null) orbBitmaps[i].recycle();
                    orbBitmaps[i] = built[i];
                }
                invalidate();
            });
        });
    }

    void setAccentColor(int accent) {
        if (accent == 0 || targetAccent == accent) return;
        targetAccent = accent;
        if (!framesActive && terrainEnabled) invalidate();
    }

    void setParallaxFraction(float fraction) {
        float clamped = Math.max(-1f, Math.min(1f, fraction));
        if (Math.abs(targetParallax - clamped) < 0.001f) return;
        targetParallax = clamped;
        if (!framesActive && terrainEnabled) invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureTexturesAsync();
        startFrames();
    }

    @Override protected void onDetachedFromWindow() {
        stopFrames();
        releaseTextures();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startFrames();
        else stopFrames();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && getWindowVisibility() == VISIBLE) startFrames();
        else stopFrames();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) startFrames();
        else stopFrames();
    }

    private void startFrames() {
        if (!terrainEnabled || !animationAllowed || framesActive || !isAttachedToWindow()
                || !isShown() || getWindowVisibility() != VISIBLE) return;
        framesActive = true;
        long now = SystemClock.uptimeMillis();
        lastTickMs = now;
        // Let dialog entrance settle before the ambient loop claims its first vsync.
        long initialDelay = Math.max(FRAME_INTERVAL_MS, Math.max(220L, pausedUntilMs - now));
        postDelayed(this, initialDelay);
    }

    private void stopFrames() {
        if (framesActive) {
            long now = SystemClock.uptimeMillis();
            if (lastTickMs > 0 && now > lastTickMs) accumulatedMs += (now - lastTickMs);
            lastTickMs = 0L;
        }
        framesActive = false;
        removeCallbacks(this);
    }

    void pauseDuringScroll(long durationMs) {
        pausedUntilMs = SystemClock.uptimeMillis() + Math.max(0L, durationMs);
    }

    @Override public void run() {
        if (!framesActive || !terrainEnabled || !isShown() || getWindowVisibility() != VISIBLE) {
            stopFrames();
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now < pausedUntilMs) {
            lastTickMs = now;
            postDelayed(this, Math.max(FRAME_INTERVAL_MS, pausedUntilMs - now));
            return;
        }
        if (lastTickMs > 0 && now > lastTickMs) {
            long delta = now - lastTickMs;
            if (delta < FRAME_INTERVAL_MS) {
                postOnAnimation(this);
                return;
            }
            accumulatedMs += delta;
        }
        lastTickMs = now;
        invalidate();
        postOnAnimation(this);
    }

    private static Bitmap[] createOrbBitmaps(int themeIdx) {
        int[][] orbColors = THEME_ORBS[themeIdx];
        float[] stops = {0f, 0.45f, 1f};
        float halfOrb = ORB_TEX_SIZE * 0.5f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bitmap[] out = new Bitmap[ORB_COUNT];
        for (int i = 0; i < ORB_COUNT; i++) {
            Bitmap bmp = Bitmap.createBitmap(ORB_TEX_SIZE, ORB_TEX_SIZE, Bitmap.Config.ARGB_8888);
            p.setShader(new RadialGradient(halfOrb, halfOrb, halfOrb, orbColors[i], stops, Shader.TileMode.CLAMP));
            new Canvas(bmp).drawCircle(halfOrb, halfOrb, halfOrb, p);
            out[i] = bmp;
        }
        return out;
    }

    private void ensureTexturesAsync() {
        if (!terrainEnabled || neutralGlassSheen) return;
        topRimPaint.setColor(0x26FFFFFF);
        boolean needOrbs = false;
        for (Bitmap b : orbBitmaps) if (b == null || b.isRecycled()) { needOrbs = true; break; }
        final boolean buildBokeh = bokehBitmap == null || bokehBitmap.isRecycled();
        if (!needOrbs && !buildBokeh) return;
        final int gen = ++textureGeneration;
        final int targetTheme = themeIndex;
        final boolean buildOrbs = needOrbs;
        TEX_WORKER.execute(() -> {
            Bitmap[] builtOrbs = buildOrbs ? createOrbBitmaps(targetTheme) : null;
            Bitmap builtBokeh = buildBokeh ? createBokehBitmap() : null;
            post(() -> {
                if (gen != textureGeneration || !isAttachedToWindow()) {
                    if (builtOrbs != null) for (Bitmap b : builtOrbs) if (b != null) b.recycle();
                    if (builtBokeh != null) builtBokeh.recycle();
                    return;
                }
                if (builtOrbs != null) {
                    for (int i = 0; i < orbBitmaps.length; i++) {
                        if (orbBitmaps[i] != null) orbBitmaps[i].recycle();
                        orbBitmaps[i] = builtOrbs[i];
                    }
                }
                if (builtBokeh != null) {
                    if (bokehBitmap != null) bokehBitmap.recycle();
                    bokehBitmap = builtBokeh;
                }
                invalidate();
            });
        });
    }

    private static Bitmap createBokehBitmap() {
        float halfBokeh = BOKEH_TEX_SIZE * 0.5f;
        int[] bokehColors = {0xFFFFFFFF, 0x59FFFFFF, 0x00FFFFFF};
        float[] bokehStops = {0f, 0.5f, 1f};
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Bitmap bmp = Bitmap.createBitmap(BOKEH_TEX_SIZE, BOKEH_TEX_SIZE, Bitmap.Config.ARGB_8888);
        p.setShader(new RadialGradient(halfBokeh, halfBokeh, halfBokeh, bokehColors, bokehStops, Shader.TileMode.CLAMP));
        new Canvas(bmp).drawCircle(halfBokeh, halfBokeh, halfBokeh, p);
        return bmp;
    }

    private void releaseTextures() {
        textureGeneration++;
        for (int i = 0; i < orbBitmaps.length; i++) {
            if (orbBitmaps[i] != null) {
                orbBitmaps[i].recycle();
                orbBitmaps[i] = null;
            }
        }
        if (bokehBitmap != null) {
            bokehBitmap.recycle();
            bokehBitmap = null;
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Passive backdrop: never expand a WRAP_CONTENT dialog/menu during FrameLayout pass 1.
        int w = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(widthMeasureSpec) : 0;
        int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
                ? MeasureSpec.getSize(heightMeasureSpec) : 0;
        setMeasuredDimension(w, h);
    }

    void setCornerRadius(float cornerRadiusPx) {
        sheenCornerRadius = Math.max(0f, cornerRadiusPx);
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        viewWidth = width;
        viewHeight = height;
        if (width > 0 && height > 0) {
            if (neutralGlassSheen) {
                float span = Math.max(width, height) * 0.85f;
                sheenShader = new LinearGradient(0f, 0f, span, span * 0.45f,
                        new int[]{0x00FFFFFF, 0x09FFFFFF, 0x16FFFFFF, 0x09FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.28f, 0.50f, 0.72f, 1f},
                        Shader.TileMode.CLAMP);
                sheenPaint.setShader(sheenShader);
            } else {
                ensureTexturesAsync();
            }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!terrainEnabled) return;
        int width = viewWidth, height = viewHeight;
        if (width <= 0 || height <= 0) return;

        float seconds = animationAllowed ? accumulatedMs / 1000f : 0f;
        if (neutralGlassSheen) {
            if (sheenShader == null) return;
            // Subtle Apple tvOS-style diagonal specular sheen across frosted glass.
            float cycle = (seconds * 0.14f) % 1f;
            float travel = -0.65f + cycle * 2.1f;
            sheenMatrix.setTranslate(width * travel, height * travel * 0.35f);
            sheenShader.setLocalMatrix(sheenMatrix);
            dstRect.set(0f, 0f, width, height);
            canvas.drawRoundRect(dstRect, sheenCornerRadius, sheenCornerRadius, sheenPaint);
            return;
        }

        if (currentAccent != targetAccent) {
            int next = lerpColor(currentAccent, targetAccent, framesActive ? 0.08f : 1f);
            currentAccent = next == currentAccent ? targetAccent : next;
        }
        if (currentParallax != targetParallax) {
            if (!framesActive || Math.abs(targetParallax - currentParallax) < 0.002f) currentParallax = targetParallax;
            else currentParallax += (targetParallax - currentParallax) * 0.10f;
        }

        int bokehColor = blendRgb(THEME_BOKEH[themeIndex], currentAccent, 0.35f) | 0xFF000000;
        if (lastBokehColor == 0 || currentAccent == targetAccent && bokehColor != lastBokehColor
                || ((bokehColor ^ lastBokehColor) & 0x00F0F0F0) != 0) {
            lastBokehColor = bokehColor;
            int filterKey = (bokehColor & 0x00F0F0F0) | 0xFF000000;
            PorterDuffColorFilter filter = bokehFilterCache.get(filterKey);
            if (filter == null) {
                if (bokehFilterCache.size() >= 32) bokehFilterCache.clear();
                filter = new PorterDuffColorFilter(filterKey, PorterDuff.Mode.SRC_IN);
                bokehFilterCache.put(filterKey, filter);
            }
            bokehPaint.setColorFilter(filter);
        }

        float parallaxPx = currentParallax * 22f * density;
        float maxDim = Math.max(width, height);

        // 1. Gradflow/Stripe-style drifting mesh gradient orbs (bounded overdraw for 60fps Android TV).
        for (int i = 0; i < ORB_COUNT; i++) {
            Bitmap orb = orbBitmaps[i];
            if (orb == null || orb.isRecycled()) continue;
            float cx = width * (0.5f + 0.34f * (float) Math.sin(seconds * ORB_SPEED_X[i] + ORB_PHASE_X[i]))
                    - parallaxPx * (i + 1) * 0.35f;
            float cy = height * (0.5f + 0.32f * (float) Math.cos(seconds * ORB_SPEED_Y[i] + ORB_PHASE_Y[i]));
            float radius = maxDim * ORB_RADIUS_FRAC[i];
            dstRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawBitmap(orb, orbSrc, dstRect, orbPaint);
        }

        // 2. PS5-style subtle floating soft bokeh particles.
        if (bokehBitmap != null && !bokehBitmap.isRecycled()) {
            for (int i = 0; i < BOKEH_COUNT; i++) {
                float yFrac = (bokehY[i] - seconds * bokehSpeed[i]) % 1f;
                if (yFrac < 0f) yFrac += 1f;
                float xFrac = (bokehX[i] + seconds * bokehDrift[i]
                        + 0.014f * (float) Math.sin(seconds * 0.5f + bokehPhase[i])) % 1f;
                if (xFrac < 0f) xFrac += 1f;

                float cx = xFrac * width - parallaxPx * 0.55f * bokehDepth[i];
                float cy = yFrac * height;
                float fade = (float) Math.sin(yFrac * Math.PI);
                float pulse = 0.72f + 0.28f * (float) Math.sin(seconds * 1.1f + bokehPhase[i]);
                int alpha = Math.round(bokehAlpha[i] * fade * pulse);
                if (alpha <= 2) continue;

                float r = bokehRadius[i];
                bokehPaint.setAlpha(alpha);
                dstRect.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawBitmap(bokehBitmap, bokehSrc, dstRect, bokehPaint);
            }
        }

        // 3. Top glass specular rim (avoid expensive per-frame fullscreen BitmapShader tiling on TV GPUs).
        canvas.drawRect(0f, 0f, width, Math.max(1f, density), topRimPaint);
    }

    private static int lerpColor(int from, int to, float t) {
        if (t >= 1f) return to;
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }

    private static int blendRgb(int baseArgb, int accentArgb, float amount) {
        int a = Color.alpha(baseArgb);
        int r = Math.round(Color.red(baseArgb) * (1f - amount) + Color.red(accentArgb) * amount);
        int g = Math.round(Color.green(baseArgb) * (1f - amount) + Color.green(accentArgb) * amount);
        int b = Math.round(Color.blue(baseArgb) * (1f - amount) + Color.blue(accentArgb) * amount);
        return Color.argb(a, r, g, b);
    }
}
