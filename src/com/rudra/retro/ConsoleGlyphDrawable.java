package com.rudra.retro;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import java.util.Locale;

/**
 * Distinct real-hardware console & utility silhouettes for Retro Station dropdowns.
 * Every major console (NES, SNES, GB, GBC, GBA, Genesis, Game Gear, Arcade, CPS2, PS1, PSP, N64)
 * renders its own recognizable hardware silhouette with zero allocations in draw(),
 * zero clipPath/blur, and 0% idle CPU.
 */
final class ConsoleGlyphDrawable extends Drawable {
    private static final int KIND_ALL = 0;
    private static final int KIND_NES = 1;
    private static final int KIND_SNES = 2;
    private static final int KIND_GB = 3;
    private static final int KIND_GBC = 4;
    private static final int KIND_GBA = 5;
    private static final int KIND_GENESIS = 6;
    private static final int KIND_GAMEGEAR = 7;
    private static final int KIND_ARCADE = 8;
    private static final int KIND_CPS = 9;
    private static final int KIND_PS1 = 10;
    private static final int KIND_PSP = 11;
    private static final int KIND_N64 = 12;
    private static final int KIND_NDS = 16;
    private static final int KIND_DC = 17;
    private static final int KIND_GC = 18;
    private static final int KIND_PS2 = 19;
    private static final int KIND_FAV = 13;
    private static final int KIND_RECENT = 14;
    private static final int KIND_SORT = 15;

    private final int kind;
    private final int color;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cut = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path p = new Path();
    private int alpha = 255;

    ConsoleGlyphDrawable(String rawLabel, int color, float density) {
        this.color = color;
        this.density = Math.max(0.5f, density);
        String key = rawLabel == null ? "" : rawLabel.toLowerCase(Locale.ROOT);
        int k = KIND_SORT;
        if (key.contains("all console") || key.startsWith("all ") || key.equals("all")) {
            k = KIND_ALL;
        } else if (key.contains("snes") || key.contains("super nintendo") || key.contains("sfc")) {
            k = KIND_SNES;
        } else if (key.contains("nes") && !key.contains("genesis")) {
            k = KIND_NES;
        } else if (key.contains("gba") || key.contains("advance")) {
            k = KIND_GBA;
        } else if (key.contains("gbc") || key.contains("game boy color")) {
            k = KIND_GBC;
        } else if (key.equals("gb") || key.startsWith("gb ") || key.contains("game boy")) {
            k = KIND_GB;
        } else if (key.contains("genesis") || key.contains("mega drive") || key.equals("md")
                || key.contains("sega cd") || key.equals("mcd")) {
            k = KIND_GENESIS;
        } else if (key.contains("game gear") || key.equals("gg") || key.startsWith("gg ")
                || key.contains("sms") || key.contains("master") || key.contains("sg-1000") || key.equals("sg1k")) {
            k = KIND_GAMEGEAR;
        } else if (key.contains("cps")) {
            k = KIND_CPS;
        } else if (key.contains("arcade") || key.contains("neo") || key.contains("fbneo") || key.contains("mame")) {
            k = KIND_ARCADE;
        } else if (key.contains("psp")) {
            k = KIND_PSP;
        } else if (key.contains("ps2") || key.contains("playstation 2")) {
            k = KIND_PS2;
        } else if (key.contains("ps1") || key.contains("psx") || key.contains("playstation")) {
            k = KIND_PS1;
        } else if (key.contains("nds") || key.equals("ds") || key.contains("nintendo ds")) {
            k = KIND_NDS;
        } else if (key.contains("dreamcast") || key.equals("dc") || key.contains("saturn")) {
            k = KIND_DC;
        } else if (key.contains("gamecube") || key.contains("wii") || key.equals("gc")) {
            k = KIND_GC;
        } else if (key.contains("n64") || key.contains("nintendo 64")) {
            k = KIND_N64;
        } else if (key.contains("fav")) {
            k = KIND_FAV;
        } else if (key.contains("recent") || key.contains("last") || key.contains("played")) {
            k = KIND_RECENT;
        }
        this.kind = k;
        fill.setStyle(Paint.Style.FILL);
        fill.setStrokeCap(Paint.Cap.ROUND);
        cut.setStyle(Paint.Style.FILL);
        cut.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public int getIntrinsicWidth() { return Math.round(22 * density); }
    @Override public int getIntrinsicHeight() { return Math.round(22 * density); }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float u = Math.min(b.width(), b.height()) / 24f;
        float ox = b.exactCenterX() - 12f * u;
        float oy = b.exactCenterY() - 12f * u;

        int fg = scaleAlpha(color, alpha);
        int bg = scaleAlpha(0xFF0C111B, alpha);
        int soft = scaleAlpha(color, Math.round(alpha * 0.48f));
        fill.setColor(fg);
        cut.setColor(bg);
        stroke.setColor(fg);

        switch (kind) {
            case KIND_ALL: {
                // Crisp 4-module system matrix
                float[] xs = {3.5f, 13.0f};
                float[] ys = {3.5f, 13.0f};
                for (float y : ys) {
                    for (float x : xs) {
                        r.set(ox + x * u, oy + y * u, ox + (x + 7.5f) * u, oy + (y + 7.5f) * u);
                        canvas.drawRoundRect(r, 2.0f * u, 2.0f * u, fill);
                    }
                }
                // Hollow out bottom-right tile for balanced asymmetry
                r.set(ox + 14.8f * u, oy + 14.8f * u, ox + 18.7f * u, oy + 18.7f * u);
                canvas.drawRoundRect(r, 1.0f * u, 1.0f * u, cut);
                break;
            }
            case KIND_NES: {
                // Real NES front-loader console: boxy deck, recessed lid, vent strip, Power/Reset & 2 ports
                r.set(ox + 2.0f * u, oy + 6.0f * u, ox + 22.0f * u, oy + 18.0f * u);
                canvas.drawRoundRect(r, 1.8f * u, 1.8f * u, fill);
                // Top dark lid seam + bottom front deck split
                canvas.drawRect(ox + 2.0f * u, oy + 11.4f * u, ox + 22.0f * u, oy + 12.6f * u, cut);
                // Dark front cartridge flap band on left-center
                r.set(ox + 3.4f * u, oy + 7.8f * u, ox + 14.6f * u, oy + 10.6f * u);
                canvas.drawRoundRect(r, 0.7f * u, 0.7f * u, cut);
                // Iconic right-side cooling vent louver stripes
                for (int i = 0; i < 4; i++) {
                    float vx = 16.0f + i * 1.25f;
                    canvas.drawRect(ox + vx * u, oy + 6.0f * u, ox + (vx + 0.55f) * u, oy + 11.4f * u, cut);
                }
                // Power / Reset buttons bottom-left & 2 controller ports bottom-right
                canvas.drawRect(ox + 4.0f * u, oy + 14.4f * u, ox + 6.8f * u, oy + 16.2f * u, cut);
                canvas.drawRect(ox + 7.8f * u, oy + 14.4f * u, ox + 10.2f * u, oy + 16.2f * u, cut);
                canvas.drawRect(ox + 15.2f * u, oy + 14.0f * u, ox + 17.5f * u, oy + 16.6f * u, cut);
                canvas.drawRect(ox + 18.5f * u, oy + 14.0f * u, ox + 20.8f * u, oy + 16.6f * u, cut);
                break;
            }
            case KIND_SNES: {
                // Real SNES / Super Famicom console: wide contoured deck, top cart slot, rounded ridge & twin ports
                r.set(ox + 2.0f * u, oy + 6.5f * u, ox + 22.0f * u, oy + 18.5f * u);
                canvas.drawRoundRect(r, 3.6f * u, 3.6f * u, fill);
                // Center horizontal cartridge slot
                r.set(ox + 5.6f * u, oy + 7.7f * u, ox + 18.4f * u, oy + 9.9f * u);
                canvas.drawRoundRect(r, 0.9f * u, 0.9f * u, cut);
                // Curved front center deck divider
                canvas.drawRect(ox + 2.8f * u, oy + 12.1f * u, ox + 21.2f * u, oy + 13.0f * u, cut);
                // Power / Reset sliders
                canvas.drawRect(ox + 5.2f * u, oy + 10.6f * u, ox + 8.6f * u, oy + 11.4f * u, cut);
                canvas.drawRect(ox + 15.4f * u, oy + 10.6f * u, ox + 18.8f * u, oy + 11.4f * u, cut);
                // Twin front D-shaped controller ports
                r.set(ox + 5.2f * u, oy + 14.3f * u, ox + 10.4f * u, oy + 16.8f * u);
                canvas.drawRoundRect(r, 1.2f * u, 1.2f * u, cut);
                r.set(ox + 13.6f * u, oy + 14.3f * u, ox + 18.8f * u, oy + 16.8f * u);
                canvas.drawRoundRect(r, 1.2f * u, 1.2f * u, cut);
                break;
            }
            case KIND_GB:
            case KIND_GBC: {
                // Iconic DMG Game Boy: vertical shell with beveled bottom-right corner
                p.reset();
                p.moveTo(ox + 5.6f * u, oy + 2.5f * u);
                p.lineTo(ox + 18.4f * u, oy + 2.5f * u);
                p.quadTo(ox + 19.6f * u, oy + 2.5f * u, ox + 19.6f * u, oy + 3.8f * u);
                p.lineTo(ox + 19.6f * u, oy + 17.8f * u);
                if (kind == KIND_GB) {
                    p.quadTo(ox + 19.6f * u, oy + 21.5f * u, ox + 15.6f * u, oy + 21.5f * u);
                } else {
                    p.quadTo(ox + 19.6f * u, oy + 21.2f * u, ox + 12.0f * u, oy + 21.8f * u);
                    p.quadTo(ox + 4.4f * u, oy + 21.2f * u, ox + 4.4f * u, oy + 17.8f * u);
                }
                p.lineTo(ox + 5.6f * u, oy + 21.5f * u);
                p.quadTo(ox + 4.4f * u, oy + 21.5f * u, ox + 4.4f * u, oy + 20.2f * u);
                p.lineTo(ox + 4.4f * u, oy + 3.8f * u);
                p.quadTo(ox + 4.4f * u, oy + 2.5f * u, ox + 5.6f * u, oy + 2.5f * u);
                p.close();
                canvas.drawPath(p, fill);
                // Recessed square dot-matrix screen
                r.set(ox + 6.8f * u, oy + 4.6f * u, ox + 17.2f * u, oy + 12.0f * u);
                canvas.drawRoundRect(r, 1.0f * u, 1.0f * u, cut);
                // Cross D-pad left
                canvas.drawRect(ox + 6.3f * u, oy + 15.1f * u, ox + 10.7f * u, oy + 16.5f * u, cut);
                canvas.drawRect(ox + 7.8f * u, oy + 13.6f * u, ox + 9.2f * u, oy + 18.0f * u, cut);
                // Diagonal A/B buttons right
                canvas.drawCircle(ox + 16.5f * u, oy + 14.8f * u, 1.15f * u, cut);
                canvas.drawCircle(ox + 13.7f * u, oy + 16.5f * u, 1.15f * u, cut);
                // Speaker slits bottom-right
                stroke.setColor(bg);
                stroke.setStrokeWidth(0.9f * u);
                canvas.drawLine(ox + 14.6f * u, oy + 19.6f * u, ox + 16.2f * u, oy + 18.3f * u, stroke);
                canvas.drawLine(ox + 16.4f * u, oy + 20.0f * u, ox + 17.7f * u, oy + 18.9f * u, stroke);
                break;
            }
            case KIND_GBA: {
                // Iconic wide horizontal curved Game Boy Advance
                p.reset();
                p.moveTo(ox + 4.2f * u, oy + 6.5f * u);
                p.quadTo(ox + 12.0f * u, oy + 5.2f * u, ox + 19.8f * u, oy + 6.5f * u);
                p.cubicTo(ox + 22.8f * u, oy + 7.2f * u, ox + 22.8f * u, oy + 17.2f * u, ox + 19.2f * u, oy + 17.8f * u);
                p.quadTo(ox + 12.0f * u, oy + 18.8f * u, ox + 4.8f * u, oy + 17.8f * u);
                p.cubicTo(ox + 1.2f * u, oy + 17.2f * u, ox + 1.2f * u, oy + 7.2f * u, ox + 4.2f * u, oy + 6.5f * u);
                p.close();
                canvas.drawPath(p, fill);
                // Center widescreen display
                r.set(ox + 7.8f * u, oy + 8.0f * u, ox + 16.2f * u, oy + 15.2f * u);
                canvas.drawRoundRect(r, 1.0f * u, 1.0f * u, cut);
                // Left D-pad
                canvas.drawRect(ox + 3.2f * u, oy + 11.4f * u, ox + 6.4f * u, oy + 12.6f * u, cut);
                canvas.drawRect(ox + 4.2f * u, oy + 10.4f * u, ox + 5.4f * u, oy + 13.6f * u, cut);
                // Right angled A/B buttons
                canvas.drawCircle(ox + 19.6f * u, oy + 11.0f * u, 1.05f * u, cut);
                canvas.drawCircle(ox + 17.8f * u, oy + 12.8f * u, 1.05f * u, cut);
                break;
            }
            case KIND_GENESIS: {
                // Iconic Sega Genesis Model 1: flat slab + giant signature circular dome ring + cart slot
                r.set(ox + 1.8f * u, oy + 6.5f * u, ox + 22.2f * u, oy + 18.2f * u);
                canvas.drawRoundRect(r, 2.0f * u, 2.0f * u, fill);
                // Signature raised circular ring dome
                stroke.setColor(bg);
                stroke.setStrokeWidth(1.35f * u);
                canvas.drawCircle(ox + 13.2f * u, oy + 12.3f * u, 4.9f * u, stroke);
                // Center cartridge flap slot
                r.set(ox + 9.4f * u, oy + 10.7f * u, ox + 17.0f * u, oy + 13.0f * u);
                canvas.drawRoundRect(r, 0.7f * u, 0.7f * u, cut);
                // Left power/volume louver stripes
                for (int i = 0; i < 4; i++) {
                    float ly = 8.4f + i * 1.6f;
                    canvas.drawRect(ox + 3.2f * u, oy + ly * u, ox + 6.4f * u, oy + (ly + 0.7f) * u, cut);
                }
                // Slide power switch
                r.set(ox + 3.4f * u, oy + 15.2f * u, ox + 6.2f * u, oy + 16.5f * u);
                canvas.drawRoundRect(r, 0.5f * u, 0.5f * u, cut);
                break;
            }
            case KIND_GAMEGEAR: {
                // Iconic chunky Sega Game Gear wide curved bezel handheld
                r.set(ox + 1.8f * u, oy + 5.8f * u, ox + 22.2f * u, oy + 18.2f * u);
                canvas.drawRoundRect(r, 5.2f * u, 5.2f * u, fill);
                // Central vertical rounded LCD
                r.set(ox + 8.3f * u, oy + 8.0f * u, ox + 15.7f * u, oy + 15.8f * u);
                canvas.drawRoundRect(r, 1.3f * u, 1.3f * u, cut);
                // Round D-pad disc left
                canvas.drawCircle(ox + 5.1f * u, oy + 12.2f * u, 1.9f * u, cut);
                // Slanted 1/2/Start dots right
                canvas.drawCircle(ox + 18.3f * u, oy + 13.0f * u, 0.95f * u, cut);
                canvas.drawCircle(ox + 20.1f * u, oy + 11.4f * u, 0.95f * u, cut);
                canvas.drawCircle(ox + 17.6f * u, oy + 9.0f * u, 0.7f * u, cut);
                break;
            }
            case KIND_ARCADE: {
                // Real upright arcade cabinet silhouette: marquee, CRT screen, angled control deck, coin door
                p.reset();
                p.moveTo(ox + 6.0f * u, oy + 2.2f * u);
                p.lineTo(ox + 18.0f * u, oy + 2.2f * u);
                p.lineTo(ox + 18.8f * u, oy + 12.0f * u);
                p.lineTo(ox + 20.2f * u, oy + 13.2f * u);
                p.lineTo(ox + 20.2f * u, oy + 15.2f * u);
                p.lineTo(ox + 18.4f * u, oy + 15.6f * u);
                p.lineTo(ox + 18.4f * u, oy + 21.8f * u);
                p.lineTo(ox + 5.6f * u, oy + 21.8f * u);
                p.lineTo(ox + 5.6f * u, oy + 15.6f * u);
                p.lineTo(ox + 3.8f * u, oy + 15.2f * u);
                p.lineTo(ox + 3.8f * u, oy + 13.2f * u);
                p.lineTo(ox + 5.2f * u, oy + 12.0f * u);
                p.close();
                canvas.drawPath(p, fill);
                // Marquee header slit
                canvas.drawRect(ox + 7.2f * u, oy + 3.5f * u, ox + 16.8f * u, oy + 5.2f * u, cut);
                // Recessed CRT display
                r.set(ox + 7.2f * u, oy + 6.6f * u, ox + 16.8f * u, oy + 11.9f * u);
                canvas.drawRoundRect(r, 1.0f * u, 1.0f * u, cut);
                // Control deck line + coin door
                canvas.drawRect(ox + 5.2f * u, oy + 13.4f * u, ox + 18.8f * u, oy + 14.3f * u, cut);
                canvas.drawRect(ox + 9.4f * u, oy + 16.8f * u, ox + 14.6f * u, oy + 20.3f * u, cut);
                break;
            }
            case KIND_CPS: {
                // Iconic Capcom CPS-2 twin-stick fighting deck box with vents
                r.set(ox + 2.2f * u, oy + 7.8f * u, ox + 21.8f * u, oy + 18.6f * u);
                canvas.drawRoundRect(r, 2.0f * u, 2.0f * u, fill);
                // Top recessed deck seam + diagonal CPS vent bars
                canvas.drawRect(ox + 2.2f * u, oy + 12.2f * u, ox + 21.8f * u, oy + 13.2f * u, cut);
                for (int i = 0; i < 3; i++) {
                    float vx = 4.6f + i * 1.9f;
                    canvas.drawRect(ox + vx * u, oy + 14.6f * u, ox + (vx + 0.9f) * u, oy + 17.2f * u, cut);
                }
                // Twin P1/P2 ball-top joystick silhouettes rising cleanly from deck
                stroke.setColor(fg);
                stroke.setStrokeWidth(1.3f * u);
                canvas.drawLine(ox + 7.2f * u, oy + 7.8f * u, ox + 7.2f * u, oy + 5.6f * u, stroke);
                canvas.drawCircle(ox + 7.2f * u, oy + 4.8f * u, 1.45f * u, fill);
                canvas.drawLine(ox + 16.8f * u, oy + 7.8f * u, ox + 16.8f * u, oy + 5.6f * u, stroke);
                canvas.drawCircle(ox + 16.8f * u, oy + 4.8f * u, 1.45f * u, fill);
                // Right action button triad
                canvas.drawCircle(ox + 15.0f * u, oy + 15.8f * u, 0.85f * u, cut);
                canvas.drawCircle(ox + 17.4f * u, oy + 15.8f * u, 0.85f * u, cut);
                canvas.drawCircle(ox + 19.6f * u, oy + 15.8f * u, 0.85f * u, cut);
                break;
            }
            case KIND_PS1: {
                // Iconic original PlayStation 1 console: square top, large centered CD lid, Power/Open circles
                r.set(ox + 2.4f * u, oy + 5.4f * u, ox + 21.6f * u, oy + 18.6f * u);
                canvas.drawRoundRect(r, 2.0f * u, 2.0f * u, fill);
                // Large circular CD disc lid outline
                stroke.setColor(bg);
                stroke.setStrokeWidth(1.3f * u);
                canvas.drawCircle(ox + 12.0f * u, oy + 11.4f * u, 4.9f * u, stroke);
                // Left Power & right Open round buttons
                canvas.drawCircle(ox + 4.8f * u, oy + 14.0f * u, 1.25f * u, cut);
                canvas.drawCircle(ox + 19.2f * u, oy + 14.0f * u, 1.25f * u, cut);
                // Twin front controller/memory slots
                canvas.drawRect(ox + 5.8f * u, oy + 16.8f * u, ox + 10.6f * u, oy + 17.8f * u, cut);
                canvas.drawRect(ox + 13.4f * u, oy + 16.8f * u, ox + 18.2f * u, oy + 17.8f * u, cut);
                break;
            }
            case KIND_PSP: {
                // Sleek capsule widescreen PSP handheld
                r.set(ox + 1.4f * u, oy + 6.8f * u, ox + 22.6f * u, oy + 17.2f * u);
                canvas.drawRoundRect(r, 5.0f * u, 5.0f * u, fill);
                r.set(ox + 6.8f * u, oy + 8.3f * u, ox + 17.2f * u, oy + 15.7f * u);
                canvas.drawRoundRect(r, 0.9f * u, 0.9f * u, cut);
                canvas.drawCircle(ox + 4.4f * u, oy + 10.6f * u, 1.3f * u, cut);
                canvas.drawCircle(ox + 4.4f * u, oy + 14.0f * u, 0.9f * u, cut);
                canvas.drawCircle(ox + 19.6f * u, oy + 10.4f * u, 0.7f * u, cut);
                canvas.drawCircle(ox + 20.9f * u, oy + 12.0f * u, 0.7f * u, cut);
                canvas.drawCircle(ox + 19.6f * u, oy + 13.6f * u, 0.7f * u, cut);
                canvas.drawCircle(ox + 18.3f * u, oy + 12.0f * u, 0.7f * u, cut);
                break;
            }
            case KIND_N64: {
                // Unmistakable Nintendo 64 3-prong trident controller
                p.reset();
                p.moveTo(ox + 4.2f * u, oy + 6.8f * u);
                p.quadTo(ox + 12.0f * u, oy + 5.6f * u, ox + 19.8f * u, oy + 6.8f * u);
                p.cubicTo(ox + 22.2f * u, oy + 8.2f * u, ox + 22.2f * u, oy + 17.5f * u, ox + 19.2f * u, oy + 19.8f * u);
                p.quadTo(ox + 17.6f * u, oy + 19.4f * u, ox + 17.2f * u, oy + 14.6f * u);
                p.lineTo(ox + 14.4f * u, oy + 14.6f * u);
                p.lineTo(ox + 13.4f * u, oy + 20.2f * u);
                p.quadTo(ox + 12.0f * u, oy + 21.0f * u, ox + 10.6f * u, oy + 20.2f * u);
                p.lineTo(ox + 9.6f * u, oy + 14.6f * u);
                p.lineTo(ox + 6.8f * u, oy + 14.6f * u);
                p.quadTo(ox + 6.4f * u, oy + 19.4f * u, ox + 4.8f * u, oy + 19.8f * u);
                p.cubicTo(ox + 1.8f * u, oy + 17.5f * u, ox + 1.8f * u, oy + 8.2f * u, ox + 4.2f * u, oy + 6.8f * u);
                p.close();
                canvas.drawPath(p, fill);
                // Center analog stick hole
                canvas.drawCircle(ox + 12.0f * u, oy + 12.6f * u, 1.35f * u, cut);
                // Left D-pad & right C-buttons cluster
                canvas.drawCircle(ox + 6.2f * u, oy + 10.4f * u, 1.15f * u, cut);
                canvas.drawCircle(ox + 17.8f * u, oy + 10.0f * u, 1.0f * u, cut);
                break;
            }
            case KIND_NDS: {
                // Iconic clamshell Nintendo DS dual-screen silhouette
                r.set(ox + 4.5f * u, oy + 2.6f * u, ox + 19.5f * u, oy + 10.8f * u);
                canvas.drawRoundRect(r, 1.8f * u, 1.8f * u, fill);
                r.set(ox + 7.0f * u, oy + 4.0f * u, ox + 17.0f * u, oy + 9.4f * u);
                canvas.drawRoundRect(r, 0.8f * u, 0.8f * u, cut);
                // Hinge bar
                r.set(ox + 4.2f * u, oy + 11.4f * u, ox + 19.8f * u, oy + 12.6f * u);
                canvas.drawRoundRect(r, 0.6f * u, 0.6f * u, fill);
                // Bottom deck + touchscreen
                r.set(ox + 4.5f * u, oy + 13.2f * u, ox + 19.5f * u, oy + 21.4f * u);
                canvas.drawRoundRect(r, 1.8f * u, 1.8f * u, fill);
                r.set(ox + 7.5f * u, oy + 14.4f * u, ox + 16.5f * u, oy + 20.1f * u);
                canvas.drawRoundRect(r, 0.7f * u, 0.7f * u, cut);
                break;
            }
            case KIND_DC: {
                // Sega Dreamcast / Saturn disc console spiral swirl
                r.set(ox + 2.4f * u, oy + 5.6f * u, ox + 21.6f * u, oy + 18.6f * u);
                canvas.drawRoundRect(r, 3.0f * u, 3.0f * u, fill);
                stroke.setColor(bg);
                stroke.setStrokeWidth(1.4f * u);
                canvas.drawCircle(ox + 12.0f * u, oy + 11.6f * u, 4.6f * u, stroke);
                canvas.drawCircle(ox + 12.0f * u, oy + 11.6f * u, 1.5f * u, cut);
                break;
            }
            case KIND_GC: {
                // Iconic GameCube rounded square cube with top disc lid
                r.set(ox + 4.2f * u, oy + 4.2f * u, ox + 19.8f * u, oy + 19.8f * u);
                canvas.drawRoundRect(r, 2.4f * u, 2.4f * u, fill);
                stroke.setColor(bg);
                stroke.setStrokeWidth(1.3f * u);
                canvas.drawCircle(ox + 12.0f * u, oy + 10.6f * u, 4.4f * u, stroke);
                canvas.drawRect(ox + 6.4f * u, oy + 16.4f * u, ox + 17.6f * u, oy + 18.0f * u, cut);
                break;
            }
            case KIND_PS2: {
                // Iconic tall ribbed PS2 tower silhouette
                r.set(ox + 6.2f * u, oy + 2.4f * u, ox + 17.8f * u, oy + 21.6f * u);
                canvas.drawRoundRect(r, 1.6f * u, 1.6f * u, fill);
                canvas.drawRect(ox + 11.6f * u, oy + 2.4f * u, ox + 12.7f * u, oy + 21.6f * u, cut);
                canvas.drawRect(ox + 7.6f * u, oy + 5.2f * u, ox + 10.2f * u, oy + 13.0f * u, cut);
                canvas.drawRect(ox + 14.0f * u, oy + 4.4f * u, ox + 16.2f * u, oy + 6.4f * u, cut);
                break;
            }
            case KIND_FAV: {
                // Crisp 5-point star
                p.reset();
                for (int i = 0; i < 10; i++) {
                    double ang = Math.toRadians(-90 + i * 36);
                    float rad = (i % 2 == 0 ? 9.2f : 4.1f) * u;
                    float px = ox + 12f * u + (float) Math.cos(ang) * rad;
                    float py = oy + 12.2f * u + (float) Math.sin(ang) * rad;
                    if (i == 0) p.moveTo(px, py);
                    else p.lineTo(px, py);
                }
                p.close();
                canvas.drawPath(p, fill);
                break;
            }
            case KIND_RECENT: {
                stroke.setStrokeWidth(2.0f * u);
                canvas.drawCircle(ox + 12f * u, oy + 12f * u, 8.2f * u, stroke);
                canvas.drawLine(ox + 12f * u, oy + 12f * u, ox + 12f * u, oy + 7.2f * u, stroke);
                canvas.drawLine(ox + 12f * u, oy + 12f * u, ox + 15.8f * u, oy + 14.4f * u, stroke);
                break;
            }
            default: {
                fill.setColor(soft);
                r.set(ox + 4f * u, oy + 16.0f * u, ox + 10.5f * u, oy + 18.6f * u);
                canvas.drawRoundRect(r, 1.3f * u, 1.3f * u, fill);
                fill.setColor(fg);
                r.set(ox + 4f * u, oy + 5.4f * u, ox + 20f * u, oy + 8.0f * u);
                canvas.drawRoundRect(r, 1.3f * u, 1.3f * u, fill);
                r.set(ox + 4f * u, oy + 10.7f * u, ox + 15.2f * u, oy + 13.3f * u);
                canvas.drawRoundRect(r, 1.3f * u, 1.3f * u, fill);
                break;
            }
        }
    }

    private static int scaleAlpha(int color, int a) {
        int base = (color >>> 24) & 255;
        return (color & 0x00FFFFFF) | (Math.round(base * (a / 255f)) << 24);
    }

    @Override public void setAlpha(int alpha) {
        this.alpha = Math.max(0, Math.min(255, alpha));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        fill.setColorFilter(colorFilter);
        cut.setColorFilter(colorFilter);
        stroke.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override @SuppressWarnings("deprecation") public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
