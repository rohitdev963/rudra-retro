package com.rudra.retro;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Native Android TV Liquid Glass unfolding dropdown menu: smoothly unfolds from its trigger
 * anchor with specular frosted glass surface, group dividers, and destructive rose actions.
 */
final class LiquidGlassDropdown {
    private static final PathInterpolator UNFOLD_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final PathInterpolator FOLD_EASE = new PathInterpolator(0.4f, 0f, 1f, 1f);

    static final class Item {
        final String label;
        final String glyph;
        final boolean destructive;
        final boolean separatorBefore;

        Item(String label, String glyph, boolean destructive, boolean separatorBefore) {
            this.label = label == null ? "" : label;
            this.glyph = glyph;
            this.destructive = destructive;
            this.separatorBefore = separatorBefore;
        }
    }

    interface Pick {
        void onSelect(int index);
    }

    static final class BuiltMenu {
        final LinearLayout container;
        final List<LinearLayout> rows;
        final int estimatedWidthPx;
        final int estimatedHeightPx;

        BuiltMenu(LinearLayout container, List<LinearLayout> rows, int estimatedWidthPx, int estimatedHeightPx) {
            this.container = container;
            this.rows = rows;
            this.estimatedWidthPx = estimatedWidthPx;
            this.estimatedHeightPx = estimatedHeightPx;
        }
    }

    private LiquidGlassDropdown() {}

    static GradientDrawable liquidGlassSurface(float density, boolean opaque, float radiusDp) {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                opaque
                        ? new int[]{0xF6181A20, 0xF5111217, 0xF40C0D11}
                        : new int[]{0xE81A1C23, 0xE2121318, 0xDC0D0E12});
        bg.setCornerRadius(Math.round(radiusDp * density));
        bg.setStroke(Math.max(1, Math.round(density)), 0x2AFFFFFF);
        return bg;
    }

    static GradientDrawable liquidRowBackground(boolean focused, boolean destructive, boolean highContrast, float density) {
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setCornerRadius(Math.round(10f * density));
        if (focused) {
            rowBg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            if (destructive) {
                rowBg.setColors(new int[]{0x38FF526E, 0x1EC42B48});
                rowBg.setStroke(Math.max(1, Math.round((highContrast ? 2f : 1f) * density)),
                        highContrast ? Color.WHITE : 0xAAFF8DA0);
            } else {
                rowBg.setColors(new int[]{0x28FFFFFF, 0x12FFFFFF});
                rowBg.setStroke(Math.max(1, Math.round((highContrast ? 2f : 1f) * density)),
                        highContrast ? Color.WHITE : 0x66FFFFFF);
            }
        } else {
            rowBg.setColor(Color.TRANSPARENT);
            rowBg.setStroke(0, Color.TRANSPARENT);
        }
        return rowBg;
    }

    static boolean isDestructiveLabel(String label) {
        if (label == null) return false;
        String lower = label.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("remove")
                || lower.startsWith("delete")
                || lower.startsWith("uninstall")
                || lower.startsWith("hide from")
                || lower.startsWith("close ");
    }

    static String defaultGlyphForLabel(String label) {
        if (label == null) return "•";
        String lower = label.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("move")) return "⇅";
        if (lower.contains("replace") || lower.contains("restore")) return "↻";
        if (lower.contains("icon") || lower.contains("edit") || lower.contains("rename")) return "✎";
        if (lower.contains("open") || lower.contains("details")) return "↗";
        if (lower.contains("favorite")) return "★";
        if (lower.contains("cheat")) return "✦";
        if (lower.contains("flip")) return "⟲";
        if (lower.contains("cover") || lower.contains("artwork")) return "▣";
        if (lower.contains("hide")) return "◐";
        if (lower.contains("remove") || lower.contains("delete") || lower.contains("uninstall")) return "✕";
        if (lower.contains("close") || lower.contains("cancel")) return "←";
        return "•";
    }

    static BuiltMenu buildMenu(
            Context context,
            String headingText,
            List<Item> items,
            float density,
            float textSizePx,
            Typeface typeface,
            boolean opaqueSurface,
            boolean highContrast,
            boolean motionAllowed,
            int minWidthPx,
            int rowHeightPx,
            Pick pick,
            Runnable onBack) {
        int pad = Math.max(4, Math.round(7f * density));
        int cornerRadiusDp = 16;
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.setBackground(liquidGlassSurface(density, opaqueSurface, cornerRadiusDp));
        box.setElevation(Math.round(14f * density));

        int totalHeight = pad * 2;
        float widest = minWidthPx;

        if (headingText != null && !headingText.trim().isEmpty()) {
            TextView heading = new TextView(context);
            heading.setText(headingText.trim());
            heading.setTextColor(0xFFA8D3E8);
            float headingTextPx = Math.max(10f * density, textSizePx * 0.78f);
            heading.setTextSize(TypedValue.COMPLEX_UNIT_PX, headingTextPx);
            heading.setTypeface(typeface != null ? typeface : Typeface.create("sans-serif-medium", Typeface.BOLD), Typeface.BOLD);
            heading.setLetterSpacing(0.06f);
            heading.setSingleLine(true);
            heading.setEllipsize(TextUtils.TruncateAt.END);
            int hp = Math.round(10f * density);
            int vp = Math.round(4f * density);
            int bottomPad = vp + Math.round(2f * density);
            heading.setPadding(hp, vp, hp, bottomPad);
            heading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            box.addView(heading, new LinearLayout.LayoutParams(-1, -2));
            totalHeight += Math.round(headingTextPx * 1.35f) + vp + bottomPad;
            widest = Math.max(widest, heading.getPaint().measureText(headingText.trim()) + hp * 2 + pad * 2);

            View topSep = new View(context);
            topSep.setBackgroundColor(0x1EFFFFFF);
            LinearLayout.LayoutParams topSepLp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(density)));
            topSepLp.bottomMargin = Math.round(4f * density);
            box.addView(topSep, topSepLp);
            totalHeight += Math.round(5f * density);
        }

        List<LinearLayout> rows = new ArrayList<>(items.size());
        final boolean[] committed = {false};
        final boolean[] backDown = {false};

        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            final Item item = items.get(i);
            if (item.separatorBefore && i > 0) {
                View sep = new View(context);
                sep.setBackgroundColor(0x24FFFFFF);
                LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(density)));
                int vGap = Math.round(4f * density);
                sepLp.setMargins(Math.round(8f * density), vGap, Math.round(8f * density), vGap);
                box.addView(sep, sepLp);
                totalHeight += vGap * 2 + Math.max(1, Math.round(density));
            }

            LinearLayout row = new LinearLayout(context);
            row.setId(View.generateViewId());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setClickable(true);
            int rowHPad = Math.round(10f * density);
            row.setPadding(rowHPad, 0, rowHPad, 0);
            row.setMinimumHeight(rowHeightPx);
            final GradientDrawable unfocusedBg = liquidRowBackground(false, item.destructive, highContrast, density);
            final GradientDrawable focusedBg = liquidRowBackground(true, item.destructive, highContrast, density);
            row.setBackground(unfocusedBg);

            final TextView glyphView = new TextView(context);
            glyphView.setText(item.glyph != null ? item.glyph : defaultGlyphForLabel(item.label));
            glyphView.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx * 0.92f);
            glyphView.setTextColor(item.destructive ? 0xFFFF8698 : 0xB8CBE3F5);
            glyphView.setGravity(Gravity.CENTER);
            glyphView.setIncludeFontPadding(false);
            glyphView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int glyphSize = Math.round(20f * density);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(glyphSize, glyphSize);
            glp.rightMargin = Math.round(8f * density);
            row.addView(glyphView, glp);

            final TextView labelView = new TextView(context);
            labelView.setText(item.label);
            labelView.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx);
            labelView.setTypeface(typeface != null ? typeface : Typeface.DEFAULT);
            labelView.setTextColor(item.destructive ? 0xFFFF98A6 : 0xFFE8F4FA);
            labelView.setSingleLine(true);
            labelView.setEllipsize(TextUtils.TruncateAt.END);
            labelView.setIncludeFontPadding(false);
            labelView.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(labelView, new LinearLayout.LayoutParams(0, -2, 1f));

            widest = Math.max(widest,
                    labelView.getPaint().measureText(item.label) + glyphSize + Math.round(34f * density) + pad * 2);

            final boolean[] confirmDown = {false};
            row.setOnFocusChangeListener((view, focused) -> {
                if (!focused) confirmDown[0] = false;
                row.setBackground(focused ? focusedBg : unfocusedBg);
                labelView.setTextColor(focused
                        ? (item.destructive ? 0xFFFFE2E7 : Color.WHITE)
                        : (item.destructive ? 0xFFFF98A6 : 0xFFE8F4FA));
                glyphView.setTextColor(focused
                        ? (item.destructive ? 0xFFFFB2BE : 0xFF9FE8FF)
                        : (item.destructive ? 0xFFFF8698 : 0xB8CBE3F5));
                if (motionAllowed) {
                    view.animate().cancel();
                    float s = focused ? (highContrast ? 1.025f : 1.015f) : 1f;
                    view.animate().scaleX(s).scaleY(s).setDuration(90L).start();
                }
            });

            row.setOnKeyListener((view, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (event.getRepeatCount() == 0 && !committed[0]) backDown[0] = true;
                        return true;
                    }
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        boolean fire = backDown[0] && !event.isCanceled() && event.getRepeatCount() == 0 && !committed[0];
                        backDown[0] = false;
                        if (fire && onBack != null) {
                            committed[0] = true;
                            box.setEnabled(false);
                            onBack.run();
                        }
                    }
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_BUTTON_A
                        || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                        || keyCode == KeyEvent.KEYCODE_ENTER
                        || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (event.getRepeatCount() == 0 && !committed[0]) confirmDown[0] = true;
                        return true;
                    }
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        boolean fire = confirmDown[0] && !event.isCanceled() && event.getRepeatCount() == 0 && !committed[0];
                        confirmDown[0] = false;
                        if (fire) view.performClick();
                    }
                    return true;
                }
                return false;
            });

            row.setOnClickListener(view -> {
                if (committed[0]) return;
                committed[0] = true;
                box.setEnabled(false);
                if (pick != null) pick.onSelect(index);
            });

            DetoxPointerFocus.install(row);
            rows.add(row);
            box.addView(row, new LinearLayout.LayoutParams(-1, rowHeightPx));
            totalHeight += rowHeightPx;
        }

        int count = rows.size();
        for (int i = 0; i < count; i++) {
            LinearLayout r = rows.get(i);
            r.setNextFocusUpId(rows.get((i + count - 1) % count).getId());
            r.setNextFocusDownId(rows.get((i + 1) % count).getId());
            r.setNextFocusLeftId(r.getId());
            r.setNextFocusRightId(r.getId());
        }

        return new BuiltMenu(box, rows, (int) Math.ceil(widest), totalHeight);
    }

    static int[] computeAnchoredBounds(
            View anchor,
            int menuWidth,
            int menuHeight,
            int screenW,
            int screenH,
            int margin,
            int verticalGapPx,
            boolean preferCenter) {
        int[] loc = new int[2];
        int anchorW = anchor != null ? anchor.getWidth() : 0;
        int anchorH = anchor != null ? anchor.getHeight() : 0;
        if (anchor != null) {
            anchor.getLocationOnScreen(loc);
        } else {
            loc[0] = (screenW - menuWidth) / 2;
            loc[1] = (screenH - menuHeight) / 2;
        }
        int targetX = preferCenter || anchorW <= menuWidth
                ? loc[0] + (anchorW - menuWidth) / 2
                : loc[0];
        int x = Math.max(margin, Math.min(targetX, screenW - menuWidth - margin));

        int y;
        if (preferCenter && anchorH > 0) {
            y = loc[1] + (anchorH - menuHeight) / 2;
        } else {
            y = loc[1] + anchorH + verticalGapPx;
            if (y + menuHeight > screenH - margin) {
                y = loc[1] - menuHeight - Math.max(margin / 2, verticalGapPx / 2);
            }
        }
        y = Math.max(margin, Math.min(y, screenH - menuHeight - margin));

        float pivotX = Math.max(0f, Math.min(menuWidth, (loc[0] + anchorW * 0.5f) - x));
        float anchorCenterY = loc[1] + anchorH * 0.5f;
        float pivotY = Math.max(0f, Math.min(menuHeight, anchorCenterY - y));
        return new int[]{x, y, Math.round(pivotX), Math.round(pivotY)};
    }

    static void animateUnfold(View surface, float pivotX, float pivotY, boolean motionAllowed) {
        if (surface == null) return;
        surface.animate().cancel();
        surface.setPivotX(pivotX);
        surface.setPivotY(pivotY);
        if (!motionAllowed) {
            surface.setScaleX(1f);
            surface.setScaleY(1f);
            surface.setAlpha(1f);
            return;
        }
        surface.setScaleX(0.76f);
        surface.setScaleY(0.36f);
        surface.setAlpha(0f);
        surface.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(UNFOLD_EASE)
                .start();
    }

    static void animateFoldAndFinish(View surface, float pivotX, float pivotY, boolean motionAllowed, Runnable finishAction) {
        if (surface == null || !motionAllowed || !surface.isAttachedToWindow()) {
            if (finishAction != null) finishAction.run();
            return;
        }
        surface.animate().cancel();
        surface.setPivotX(pivotX);
        surface.setPivotY(pivotY);
        surface.animate()
                .scaleX(0.78f)
                .scaleY(0.38f)
                .alpha(0f)
                .setDuration(130L)
                .setInterpolator(FOLD_EASE)
                .withEndAction(() -> {
                    if (finishAction != null) finishAction.run();
                })
                .start();
    }
}
