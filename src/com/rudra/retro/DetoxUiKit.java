package com.rudra.retro;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

/** Shared UI typeface cache and lightweight drawable helpers. */
final class DetoxUiKit {
    private static volatile Typeface boldTypeface;

    private DetoxUiKit() {}

    static Typeface boldTypeface() {
        if (boldTypeface == null) {
            boldTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);
        }
        return boldTypeface;
    }

    static GradientDrawable pill(int fillColor, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && strokeColor != 0) d.setStroke(strokePx, strokeColor);
        return d;
    }
}
