package com.gupdate.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 底部面板这套基建：遮罩、卡片、标题行、可滚区域、上限高度、菜单行。
 *
 * <p>原来是 {@code MainActivity} 里约三百行的一段，跟列表、筛选、检测都没关系，只是叠在窗口
 * 最上层的一层视图。抽出来之后它自己管自己那份 overlay 状态，Activity 只决定「模糊谁」。
 */
final class Sheets {

    private final Activity act;
    private View overlay;
    private View blurred;

    Sheets(Activity act) {
        this.act = act;
    }

    void show(int titleRes, View body, boolean tall, Runnable onSave) {
        showText(act.getString(titleRes), body, tall, onSave, null);
    }

    /**
     * 弹一层底部面板。{@code blurTarget} 是要打毛玻璃的页面根视图；面板关掉时按同一份清掉。
     */
    void showText(CharSequence titleText, View body, boolean tall, final Runnable onSave,
                  View blurTarget) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet);
        root.setPadding(dp(4), dp(4), dp(4), dp(12));

        LinearLayout handleWrap = new LinearLayout(act);
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, dp(7), 0, dp(3));
        View handle = new View(act);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(Theme.stroke);
        handleBg.setCornerRadius(dp(2));
        handle.setBackground(handleBg);
        handleWrap.addView(handle, new LinearLayout.LayoutParams(dp(38), dp(4)));
        root.addView(handleWrap);

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(10), 0, dp(10), dp(6));

        ImageView close = new ImageView(act);
        close.setImageResource(R.drawable.ic_close);
        close.setImageTintList(ColorStateList.valueOf(Theme.iconTint));
        close.setBackgroundResource(R.drawable.bg_float);
        close.setPadding(dp(8), dp(8), dp(8), dp(8));
        close.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(dp(36), dp(36));
        buttonParams.setMargins(dp(4), dp(4), dp(4), dp(4));
        head.addView(close, buttonParams);

        TextView title = new TextView(act);
        title.setText(titleText);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(17f);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(title, weightParams());

        ImageView done = new ImageView(act);
        done.setImageResource(R.drawable.ic_check);
        done.setImageTintList(ColorStateList.valueOf(Theme.accent));
        done.setBackgroundResource(R.drawable.bg_float);
        done.setPadding(dp(9), dp(9), dp(9), dp(9));
        done.setOnClickListener(v -> {
            if (onSave != null) onSave.run();
            dismiss();
        });
        head.addView(done, buttonParams);
        root.addView(head);

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout padded = new LinearLayout(act);
        padded.setOrientation(LinearLayout.VERTICAL);
        padded.setPadding(dp(12), 0, dp(12), dp(4));
        padded.addView(body);
        scroll.addView(padded);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // The sheet lives inside the activity window instead of a dialog window. A dialog is laid
        // out inside the safe area on this device, so its card could never reach the physical
        // bottom and the gap below it showed the system navigation strip. The activity window is
        // already edge to edge, so a plain overlay covers that strip with the card's own colour.
        final FrameLayout layer = new FrameLayout(act);
        // Lighter than a normal scrim: the blur already separates the sheet from the list.
        layer.setBackgroundColor(0x42000000);
        layer.setClickable(true);
        layer.setOnClickListener(v -> dismiss());

        FrameLayout.LayoutParams rootParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootParams.gravity = Gravity.BOTTOM;
        root.setClickable(true);
        root.setOnClickListener(v -> {
        });
        layer.addView(root, rootParams);

        // The card reaches the physical bottom edge (it is glass, the pill floats on it), but its
        // last row must stay above the gesture bar, so the inset is padding, not a gap.
        int navInset = Edge.navBottom(act.getWindow().getDecorView());
        root.setPadding(dp(4), dp(4), dp(4), Math.max(navInset + dp(10), dp(14)));

        ViewGroup host = act.findViewById(android.R.id.content);
        host.addView(layer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = layer;
        blurred = blurTarget;

        Glass.blur(blurTarget);

        layer.setAlpha(0f);
        root.setTranslationY(dp(24));
        layer.animate().alpha(1f).setDuration(160).start();
        root.animate().translationY(0f).setDuration(180).start();

        final int maxHeight = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.84f);
        root.post(() -> capSheet(root, head, scroll, maxHeight, tall));
    }

    /**
     * Keeps a sheet inside the screen. Before this the menu simply grew past the bottom edge and the
     * last rows could not be reached; the content now scrolls instead of being clipped.
     */
    private void capSheet(LinearLayout root, View head, ScrollView scroll, int maxHeight,
                          boolean tall) {
        if (scroll == null) return;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) scroll.getLayoutParams();
        int overhead = root.getPaddingTop() + root.getPaddingBottom() + head.getHeight() + dp(10);
        int available = Math.max(dp(200), maxHeight - overhead);
        View content = scroll.getChildAt(0);
        int contentHeight = content == null ? 0 : content.getHeight();
        int target;
        if (tall) {
            target = available;
        } else if (contentHeight > available) {
            target = available;
        } else {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            scroll.setLayoutParams(params);
            return;
        }
        params.height = target;
        scroll.setLayoutParams(params);
    }

    void dismiss() {
        final View gone = overlay;
        final View wasBlurred = blurred;
        overlay = null;
        blurred = null;
        if (gone == null) return;
        gone.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            if (gone.getParent() instanceof ViewGroup) {
                ((ViewGroup) gone.getParent()).removeView(gone);
            }
            Glass.clear(wasBlurred);
        }).start();
    }

    boolean showing() {
        return overlay != null;
    }

    // ------------------------------------------------------------------ 菜单行

    View quickAction(int iconRes, CharSequence label, View.OnClickListener listener) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, dp(10), 0, dp(10));
        ImageView icon = new ImageView(act);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Theme.textPrimary));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        iconParams.gravity = Gravity.CENTER;
        box.addView(icon, iconParams);
        TextView labelView = new TextView(act);
        labelView.setText(label);
        labelView.setTextColor(Theme.textSecondary);
        labelView.setTextSize(11.5f);
        labelView.setGravity(Gravity.CENTER);
        labelView.setPadding(0, dp(6), 0, 0);
        box.addView(labelView);
        box.setOnClickListener(listener);
        return box;
    }

    /** 一行菜单：图标 + 标题 + 说明 + 箭头。 */
    void row(LinearLayout parent, int iconRes, CharSequence titleText, CharSequence subtitle,
             View.OnClickListener listener) {
        LinearLayout line = new LinearLayout(act);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(8), dp(10), dp(8), dp(10));

        ImageView icon = new ImageView(act);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Theme.textSecondary));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconParams.setMargins(dp(4), 0, dp(14), 0);
        line.addView(icon, iconParams);

        LinearLayout texts = new LinearLayout(act);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(act);
        title.setText(titleText);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(15f);
        texts.addView(title);
        TextView sub = new TextView(act);
        sub.setText(subtitle);
        sub.setTextColor(Theme.textSecondary);
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(2), 0, 0);
        texts.addView(sub);
        line.addView(texts, weightParams());

        TextView arrow = new TextView(act);
        arrow.setText("\u203a");
        arrow.setTextColor(Theme.textFaint);
        arrow.setTextSize(18f);
        line.addView(arrow);

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0x00000000);
        shape.setCornerRadius(dp(12));
        line.setBackground(Ui.ripple(act, shape, 12));
        line.setOnClickListener(listener);
        parent.addView(line);
    }

    LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int value) {
        return Math.round(value * act.getResources().getDisplayMetrics().density);
    }
}
