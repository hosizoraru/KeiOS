package com.gupdate.app;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

/**
 * Palette resolved from the applied theme, so every programmatic view follows the light/dark
 * switch without duplicating colour constants.
 */
final class Theme {

    static final String MODE_SYSTEM = "system";
    static final String MODE_LIGHT = "light";
    static final String MODE_DARK = "dark";

    static int surface;
    static int card;
    static int stroke;
    static int soft;
    static int softStroke;
    static int textPrimary;
    static int textSecondary;
    static int textFaint;
    static int accent;
    static int good;
    static int lime;
    static int danger;
    static int iconTint;
    /** Ripple tint: white haze on dark cards, ink haze on light ones. */
    static int ripple = 0x1FFFFFFF;

    private Theme() {
    }

    static void load(Context context) {
        surface = attr(context, R.attr.kSurface);
        card = attr(context, R.attr.kCard);
        stroke = attr(context, R.attr.kStroke);
        soft = attr(context, R.attr.kSoft);
        softStroke = attr(context, R.attr.kSoftStroke);
        textPrimary = attr(context, R.attr.kTextPrimary);
        textSecondary = attr(context, R.attr.kTextSecondary);
        textFaint = attr(context, R.attr.kTextFaint);
        accent = attr(context, R.attr.kAccent);
        good = attr(context, R.attr.kGood);
        lime = attr(context, R.attr.kLime);
        danger = attr(context, R.attr.kDanger);
        iconTint = attr(context, R.attr.kIconTint);

        Ui.BG = card;
        Ui.STROKE = stroke;
        Ui.TEXT = textPrimary;
        Ui.SUB = textSecondary;
        Ui.ACCENT = accent;
        Ui.GOOD = good;
    }

    static boolean isNight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Whether the current display mode resolves to the light palette. */
    static boolean light(Context context, Settings settings) {
        switch (settings.displayMode) {
            case MODE_LIGHT:
                return true;
            case MODE_DARK:
                return false;
            default:
                return !isNight(context);
        }
    }

    /** The theme to apply before the content view is inflated. */
    static int themeRes(Context context, Settings settings) {
        return light(context, settings) ? R.style.AppTheme_Light : R.style.AppTheme;
    }

    /**
     * Icon appearance for the transparent system bars.
     *
     * The colours themselves are set in {@link Edge#install}: both bars are transparent and the
     * contrast scrim is disabled, so whatever the window draws shows through the gesture bar.
     * Only the light/dark icon switch is left to do here, and it has to be redone whenever the
     * theme changes because the appearance flag is per window, not per theme.
     */
    static void applyBars(Window window, boolean light) {
        if (window == null) return;
        try {
            applyBarsUnsafe(window, light);
        } catch (Throwable error) {
            Crash.note(window.getContext(), "bars " + error);
        }
    }

    private static void applyBarsUnsafe(Window window, boolean light) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                controller.setSystemBarsAppearance(light ? mask : 0, mask);
            }
            return;
        }
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (light) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
        decor.setSystemUiVisibility(flags);
    }

    static String label(Settings settings) {
        switch (settings.displayMode) {
            case MODE_LIGHT: return "浅色";
            case MODE_DARK: return "深色";
            default: return "跟随系统";
        }
    }

    private static int attr(Context context, int attrRes) {
        TypedValue value = new TypedValue();
        if (!context.getTheme().resolveAttribute(attrRes, value, true)) {
            return 0xFF000000;
        }
        return value.data;
    }
}