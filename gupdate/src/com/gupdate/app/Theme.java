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
    /** 语义色：警告（分叉 / 待核实）、模块（紫）、浅一档的危险色。浅深两套，不再散在调用点。 */
    static int warn;
    static int violet;
    static int dangerSoft;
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
        boolean night = isNight(context);
        warn = night ? 0xFFE0A85A : 0xFFB26A00;
        violet = night ? 0xFFB39BFF : 0xFF7C4DFF;
        dangerSoft = night ? 0xFFFF8A80 : 0xFFC0322B;

        Ui.BG = card;
        Ui.STROKE = stroke;
        Ui.TEXT = textPrimary;
        Ui.SUB = textSecondary;
        Ui.ACCENT = accent;
        Ui.GOOD = good;
    }

    // ------------------------------------------------------------ 字号刻度

    /** 全 App 只有这几档字：说明 / 标签 / 正文 / 行标题 / 区块标题。 */
    static final float CAPTION = 11.5f;
    static final float LABEL = 12.5f;
    static final float BODY = 13.5f;
    static final float ROW = 14f;
    static final float TITLE = 15f;
    static final float HEAD = 17f;

    /**
     * 把随手写的字号吸附到刻度上：以前代码里有 10.5/11/11.5/12/12.5/13/13.5/14/14.5/15/16/17
     * 十一种，同一种语义在三个页面里能差半号。18 以上是个别字形（勾、徽标、大数字），不参与。
     */
    // ------------------------------------------------------------ 间距

    /**
     * 间距刻度：只保留这 8 个值。以前全库散着 19 种 dp 数，说一句「紧凑一点」得逐个文件找。
     * 这次只把重复的数字收成名字，数值本身没动——排版保持不变，以后要调只改这里。
     */
    static final int GAP_2 = 2;
    static final int GAP_4 = 4;
    static final int GAP_6 = 6;
    static final int GAP_8 = 8;
    static final int GAP_10 = 10;
    static final int GAP_12 = 12;
    static final int GAP_14 = 14;
    static final int GAP_16 = 16;

    static float size(float raw) {
        if (raw < 12f) return CAPTION;
        if (raw < 13f) return LABEL;
        if (raw < 14f) return BODY;
        if (raw < 14.5f) return ROW;
        if (raw < 16f) return TITLE;
        if (raw < 18f) return HEAD;
        return raw;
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