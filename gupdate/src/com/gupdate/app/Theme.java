package com.gupdate.app;

import android.content.Context;
import android.content.res.Configuration;
import android.util.TypedValue;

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

    /** The theme to apply before the content view is inflated. */
    static int themeRes(Context context, Settings settings) {
        boolean light;
        switch (settings.displayMode) {
            case MODE_LIGHT:
                light = true;
                break;
            case MODE_DARK:
                light = false;
                break;
            default:
                light = !isNight(context);
                break;
        }
        return light ? R.style.AppTheme_Light : R.style.AppTheme;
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