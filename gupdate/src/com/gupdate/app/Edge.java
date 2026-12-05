package com.gupdate.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowInsets;

/**
 * Edge to edge, and the gesture bar.
 *
 * Two separate problems live here. First, from targetSdk 35 the system lays every window out
 * edge to edge whether or not the app asked for it, so any view that assumed "y = 0 is below the
 * status bar" is now wrong and has to add the insets itself. Second, the system draws a contrast
 * scrim behind the navigation bar unless it is told not to; on this phone that scrim is the black
 * strip under the sheet, and setNavigationBarColor alone cannot remove it.
 *
 * So: bars are transparent, the contrast scrim is off, the icon appearance follows the palette,
 * and the root view pads itself by the real insets.
 */
final class Edge {

    private Edge() {
    }

    /** Must be called after setTheme/super.onCreate but before the content view is measured. */
    static void install(Activity activity) {
        try {
            installUnsafe(activity);
        } catch (Throwable error) {
            // Decorating the window is cosmetic. If an OEM build disagrees with any of it, the
            // app still has to open — that is the whole point of this guard.
            Crash.note(activity, "edge install " + error);
        }
    }

    private static void installUnsafe(Activity activity) {
        Window window = activity.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            window.setNavigationBarDividerColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            // Without this the gesture bar keeps a dark plate behind it, which is exactly the
            // black strip a translucent card is supposed to avoid.
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /**
     * Adds the status bar, navigation bar and cutout insets to whatever padding the view already
     * has, so a layout can keep its own margins and stay correct under either navigation mode.
     */
    static void fit(final View root) {
        final int padLeft = root.getPaddingLeft();
        final int padTop = root.getPaddingTop();
        final int padRight = root.getPaddingRight();
        final int padBottom = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            try {
                int left;
                int top;
                int right;
                int bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    left = bars.left;
                    top = bars.top;
                    right = bars.right;
                    bottom = bars.bottom;
                    // With edge to edge the window no longer resizes for the keyboard, so the IME
                    // inset has to be treated as bottom padding or the field sits under it.
                    bottom = Math.max(bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                } else {
                    left = insets.getSystemWindowInsetLeft();
                    top = insets.getSystemWindowInsetTop();
                    right = insets.getSystemWindowInsetRight();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                view.setPadding(padLeft + left, padTop + top, padRight + right, padBottom + bottom);
            } catch (Throwable ignored) {
                // keep the layout as it is rather than crash on a bad inset dispatch
            }
            return insets;
        });
        root.requestApplyInsets();
    }

    /** Height of the navigation bar inset, used by the translucent sheet to stay above the pill. */
    static int navBottom(View anchor) {
        try {
            WindowInsets insets = anchor.getRootWindowInsets();
            if (insets == null) return 0;
            if (Build.VERSION.SDK_INT >= 30) {
                return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            }
            return insets.getSystemWindowInsetBottom();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}