package com.gupdate.app;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;

/**
 * The surface wash and the bottom fade, built in code instead of XML.
 *
 * Both used to be shape drawables whose gradient stops pointed at theme attributes. That works on
 * AOSP, but a gradient whose colours are resolved through the theme is exactly the kind of thing
 * that can blow up during inflation on an OEM build, and an inflation failure at startup is an
 * unrecoverable crash. Building the drawables from already-resolved colours removes the question
 * entirely and also makes them follow the in-app light/dark switch instead of the system one.
 */
final class Backdrop {

    private Backdrop() {
    }

    /** Flat surface plus a soft accent bloom hanging from the top edge. */
    static void wash(View view) {
        if (view == null) return;
        try {
            GradientDrawable solid = new GradientDrawable();
            solid.setShape(GradientDrawable.RECTANGLE);
            solid.setColor(Theme.surface);

            GradientDrawable bloom = new GradientDrawable();
            bloom.setShape(GradientDrawable.RECTANGLE);
            bloom.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            bloom.setGradientCenter(0.5f, 0f);
            bloom.setGradientRadius(420f * view.getResources().getDisplayMetrics().density);
            bloom.setColors(new int[]{withAlpha(Theme.accent, 0x26), Color.TRANSPARENT});

            view.setBackground(new LayerDrawable(new Drawable[]{solid, bloom}));
        } catch (Throwable ignored) {
            view.setBackgroundColor(Theme.surface);
        }
    }

    /** Rows dissolve into the surface at the bottom edge instead of being cut by the pill. */
    static void fade(View view) {
        if (view == null) return;
        try {
            view.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.TRANSPARENT, Theme.surface}));
        } catch (Throwable ignored) {
            view.setBackgroundColor(Color.TRANSPARENT);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
