package com.gupdate.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * One styling source for every dialog in the app: dark rounded card, same paddings, same
 * accent colours as the list rows, so nothing falls back to the platform's light Material dialog.
 */
final class Ui {

    /**
     * Android's own press ripple, masked to the card radius. The previous feedback was
     * {@code setAlpha(0.55f)}, which on a dark card reads as the row turning grey.
     */
    static Drawable ripple(Context context, Drawable content, float radiusDp) {
        if (android.os.Build.VERSION.SDK_INT < 21) return content;
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(context, radiusDp));
        // a null content drawable gives a ripple-only layer, used as a row foreground
        return new RippleDrawable(ColorStateList.valueOf(Theme.ripple), content, mask);
    }

    static int BG = Theme.card;
    static int STROKE = 0xFF2A2F3A;
    static int TEXT = Theme.textPrimary;
    static int SUB = Theme.textSecondary;
    static int ACCENT = Theme.accent;
    static int GOOD = Theme.good;

    private Ui() {
    }

    interface Pick {
        void onPick(int index);
    }

    interface Text {
        void onText(String value);
    }

    static void list(Activity activity, String title, String[] labels, int checked, final Pick pick) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            LinearLayout row = row(activity, labels[i], i == checked);
            row.setOnClickListener(v -> {
                dismiss(activity);
                if (pick != null) pick.onPick(index);
            });
            body.addView(row);
        }
        card(activity, title, body, null, null, 0.8f);
    }

    static void multi(Activity activity, String title, String[] labels, boolean[] checked,
                      final Runnable onOk) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        final CheckBox[] boxes = new CheckBox[labels.length];
        for (int i = 0; i < labels.length; i++) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(activity, 18), dp(activity, 8), dp(activity, 14), dp(activity, 8));
            CheckBox box = new CheckBox(activity);
            box.setChecked(checked[i]);
            box.setButtonTintList(ColorStateList.valueOf(ACCENT));
            boxes[i] = box;
            row.addView(box);
            TextView label = new TextView(activity);
            label.setText(labels[i]);
            label.setTextColor(TEXT);
            label.setTextSize(14f);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> box.toggle());
            body.addView(row);
        }
        card(activity, title, body, null, () -> {
            for (int i = 0; i < boxes.length; i++) checked[i] = boxes[i].isChecked();
            if (onOk != null) onOk.run();
        }, 0.7f);
    }

    static void confirm(Activity activity, String title, String message, final Runnable onOk) {
        card(activity, title, messageView(activity, message), new Runnable() {
            @Override
            public void run() {
            }
        }, () -> {
            if (onOk != null) onOk.run();
        }, 0f);
    }

    /**
     * Two-way decision with labels that say what the buttons do. {@code Ui.confirm} can only ask
     * "continue?", which is wrong whenever the alternative is a real second choice.
     */
    static void choice(Activity activity, String title, String message, String neutralLabel,
                       final Runnable onNeutral, String primaryLabel, final Runnable onPrimary) {
        card(activity, title, messageView(activity, message), neutralLabel, primaryLabel,
                onNeutral, onPrimary, 0f);
    }

    static void message(Activity activity, String title, String message) {
        card(activity, title, messageView(activity, message), null, null, 0f);
    }

    static void input(Activity activity, String title, String hint, String value,
                      boolean password, final Text onOk) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        final EditText input = new EditText(activity);
        input.setHint(hint);
        input.setText(value == null ? "" : value);
        input.setTextColor(TEXT);
        input.setHintTextColor(Theme.textFaint);
        input.setTextSize(13.5f);
        input.setSingleLine(!password);
        input.setBackgroundResource(R.drawable.bg_box);
        input.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | (password ? InputType.TYPE_TEXT_VARIATION_PASSWORD : 0));
        body.addView(input);
        card(activity, title, body, null, () -> {
            if (onOk != null) onOk.onText(input.getText().toString());
        }, 0f);
        input.requestFocus();
        input.post(() -> {
            InputMethodManager imm = activity.getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    /** Searchable single-choice picker used for binding an installed app to a tracked entry. */
    static void picker(Activity activity, String title, String hint,
                       final java.util.List<String> labels, final java.util.List<String> subtitles,
                       final Pick pick) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);

        EditText search = new EditText(activity);
        search.setHint(hint);
        search.setSingleLine(true);
        search.setTextColor(TEXT);
        search.setHintTextColor(Theme.textFaint);
        search.setTextSize(13f);
        search.setBackgroundResource(R.drawable.bg_box);
        search.setPadding(dp(activity, 12), dp(activity, 9), dp(activity, 12), dp(activity, 9));
        body.addView(search);

        final LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams containerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        containerParams.setMargins(0, dp(activity, 8), 0, 0);
        body.addView(container, containerParams);

        final Runnable render = () -> {
            container.removeAllViews();
            String needle = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            int shown = 0;
            for (int i = 0; i < labels.size() && shown < 200; i++) {
                String label = labels.get(i);
                String sub = subtitles.get(i);
                if (!needle.isEmpty()
                        && !label.toLowerCase(java.util.Locale.ROOT).contains(needle)
                        && !sub.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                    continue;
                }
                final int index = i;
                container.addView(appRow(activity, label, sub, () -> {
                    dismiss(activity);
                    if (pick != null) pick.onPick(index);
                }));
                shown++;
            }
            if (shown == 0) {
                TextView none = new TextView(activity);
                none.setText("没有匹配的应用");
                none.setTextColor(SUB);
                none.setTextSize(12.5f);
                none.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14));
                container.addView(none);
            }
        };
        render.run();
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                render.run();
            }
        });
        card(activity, title, body, null, null, 0.72f);
    }

    // ---------------------------------------------------------------- building blocks

    private static View messageView(Context context, String message) {
        TextView text = new TextView(context);
        text.setText(message);
        text.setTextColor(SUB);
        text.setTextSize(13f);
        text.setLineSpacing(dp(context, 3), 1f);
        text.setPadding(0, dp(context, 4), 0, dp(context, 4));
        return text;
    }

    private static LinearLayout appRow(Context context, String label, String sub, Runnable onClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 10));
        TextView title = new TextView(context);
        title.setText(label);
        title.setTextColor(TEXT);
        title.setTextSize(14.5f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(title);
        TextView subtitle = new TextView(context);
        subtitle.setText(sub);
        subtitle.setTextColor(SUB);
        subtitle.setTextSize(11.5f);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(subtitle);
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private static LinearLayout row(Context context, String label, boolean checked) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 18), dp(context, 13), dp(context, 16), dp(context, 13));
        TextView text = new TextView(context);
        text.setText(label);
        text.setTextSize(14.5f);
        text.setTextColor(checked ? GOOD : TEXT);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (checked) {
            TextView tick = new TextView(context);
            tick.setText("\u2713");
            tick.setTextColor(GOOD);
            tick.setTextSize(15f);
            row.addView(tick);
        }
        return row;
    }

    /**
     * Puts {@code body} into the shared dark card. {@code neutral} becomes a dismiss-only button,
     * {@code primary} a confirm button; passing both null leaves no action bar at all.
     */
    private static void card(Activity activity, String title, View body,
                             final Runnable neutral, final Runnable primary, float heightRatio) {
        card(activity, title, body, null, null, neutral, primary, heightRatio);
    }

    /**
     * Same card with caller-supplied button labels; a null label falls back to 取消 / 确定.
     */
    private static void card(Activity activity, String title, View body, String neutralLabel,
                             String primaryLabel, final Runnable neutral, final Runnable primary,
                             float heightRatio) {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(activity, 20));
        shape.setColor(BG);
        shape.setStroke(dp(activity, 1), STROKE);
        root.setBackground(shape);
        int pad = dp(activity, 18);
        root.setPadding(pad, dp(activity, 16), pad, dp(activity, 12));

        TextView header = new TextView(activity);
        header.setText(title);
        header.setTextColor(TEXT);
        header.setTextSize(17f);
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(header);

        View divider = new View(activity);
        divider.setBackgroundColor(Theme.stroke);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 0.7f)));
        dividerParams.setMargins(0, dp(activity, 12), 0, dp(activity, 4));
        root.addView(divider, dividerParams);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.addView(body);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (heightRatio > 0f) {
            int screen = activity.getResources().getDisplayMetrics().heightPixels;
            scrollParams.height = (int) (screen * heightRatio);
        }
        root.addView(scroll, scrollParams);

        if (neutral == null && primary == null) {
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            actions.setPadding(0, dp(activity, 6), 0, 0);
            actions.addView(button(activity, activity.getString(R.string.close), ACCENT,
                    v -> dismiss(activity)));
            root.addView(actions);
        }
        if (neutral != null || primary != null) {
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            actions.setPadding(0, dp(activity, 6), 0, 0);
            if (neutral != null) {
                String label = neutralLabel == null || neutralLabel.isEmpty()
                        ? activity.getString(R.string.cancel) : neutralLabel;
                actions.addView(button(activity, label, SUB, v -> {
                    dismiss(activity);
                    neutral.run();
                }));
            }
            if (primary != null) {
                String label = primaryLabel == null || primaryLabel.isEmpty()
                        ? activity.getString(R.string.ok) : primaryLabel;
                actions.addView(button(activity, label, ACCENT, v -> {
                    dismiss(activity);
                    primary.run();
                }));
            }
            root.addView(actions);
        }

        show(activity, root, heightRatio > 0f);
    }

    private static TextView button(Context context, String text, int color, View.OnClickListener l) {
        TextView button = new TextView(context);
        button.setText(text);
        button.setTextColor(color);
        button.setTextSize(14.5f);
        button.setTypeface(null, android.graphics.Typeface.BOLD);
        button.setPadding(dp(context, 16), dp(context, 10), dp(context, 10), dp(context, 10));
        button.setOnClickListener(l);
        return button;
    }

    private static void show(Activity activity, View root, boolean tall) {
        LinearLayout wrapper = new LinearLayout(activity);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setGravity(Gravity.CENTER);
        int side = dp(activity, 18);
        wrapper.setPadding(side, 0, side, 0);
        wrapper.addView(root, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.setContentView(wrapper);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.62f);
            window.setGravity(Gravity.CENTER);
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        open.put(activity, dialog);
    }

    private static final java.util.Map<Activity, Dialog> open = new java.util.WeakHashMap<>();

    private static void dismiss(Activity activity) {
        Dialog dialog = open.remove(activity);
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}