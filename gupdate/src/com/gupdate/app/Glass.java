package com.gupdate.app;

import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/**
 * Backdrop blur for the sheets.
 *
 * Android has no "blur what is behind me" primitive for ordinary views, so the trick is the other
 * way round: blur the content that sits underneath, then draw a translucent card on top of it.
 * RenderEffect needs API 31; below that the sheet keeps its flat tint and the dim scrim does the
 * depth work, which still reads fine, just not frosted.
 *
 * The effect is applied only while a sheet is open and cleared the moment it closes, because a
 * blurred layer is re-rasterised on every frame it changes.
 */
final class Glass {

    /** Blur radius in px at density 1; scaled per device so it looks the same everywhere. */
    private static final float RADIUS_DP = 22f;

    private Glass() {
    }

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 31;
    }

    static void blur(View view) {
        if (view == null || !supported()) return;
        try {
            float radius = RADIUS_DP * view.getResources().getDisplayMetrics().density;
            view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        } catch (Throwable error) {
            // A driver that refuses the effect just gets the flat translucent sheet instead.
            Crash.note(view.getContext(), "blur " + error);
        }
    }

    static void clear(View view) {
        if (view == null || !supported()) return;
        try {
            view.setRenderEffect(null);
        } catch (Throwable ignored) {
        }
    }
}
