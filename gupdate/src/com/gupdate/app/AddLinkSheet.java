package com.gupdate.app;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The "add by link" sheet, shared by the tracked list and the star importer.
 *
 * It lives in its own class because both screens need exactly the same box and the same parsing;
 * only what happens to the parsed result differs, and that is the {@link Host}. Keeping one copy
 * also keeps the keyboard handling in one place — the reason the field used to disappear under the
 * keyboard was that the sheet sits in the activity window, which no longer resizes for the IME
 * once the app went edge to edge, so the inset has to be applied to the overlay by hand.
 */
final class AddLinkSheet {

    /** What the caller does with a recognised link. */
    interface Host {
        /** Whether this repo is already in the tracked list. */
        boolean isTracked(RepoLink link);

        /** A single repository: track it (after asking GitHub whether it exists). */
        void onRepo(RepoLink link);

        /** A user page or a star list: open the importer on it. */
        void onStars(RepoLink link);
    }

    private AddLinkSheet() {
    }

    static void show(final Activity activity, final View backdrop, String prefill, final Host host) {
        final int pad = dp(activity, 12);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_sheet);
        card.setClickable(true);
        card.setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4), dp(activity, 14));

        LinearLayout handleWrap = new LinearLayout(activity);
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, dp(activity, 7), 0, dp(activity, 3));
        View handle = new View(activity);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(Theme.stroke);
        handleBg.setCornerRadius(dp(activity, 2));
        handle.setBackground(handleBg);
        handleWrap.addView(handle, new LinearLayout.LayoutParams(dp(activity, 38), dp(activity, 4)));
        card.addView(handleWrap);

        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(activity, 14), 0, dp(activity, 8), dp(activity, 2));

        TextView title = new TextView(activity);
        title.setText(R.string.add_link_title);
        title.setTextSize(17f);
        title.setTextColor(Theme.textPrimary);
        title.setTypeface(null, Typeface.BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cancel = new TextView(activity);
        cancel.setText("取消");
        cancel.setTextSize(13.5f);
        cancel.setTextColor(Theme.textSecondary);
        cancel.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 6), dp(activity, 6));
        head.addView(cancel);
        card.addView(head);

        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), 0);

        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextSize(13.5f);
        input.setTextColor(Theme.textPrimary);
        input.setHintTextColor(Theme.textSecondary);
        input.setHint(R.string.add_link_hint);
        GradientDrawable fieldBg = new GradientDrawable();
        fieldBg.setColor(Theme.soft);
        fieldBg.setCornerRadius(dp(activity, 12));
        fieldBg.setStroke(dp(activity, 1), Theme.stroke);
        input.setBackground(fieldBg);
        input.setPadding(dp(activity, 12), dp(activity, 11), dp(activity, 12), dp(activity, 11));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        if (prefill != null) input.setText(prefill);
        column.addView(input);

        final TextView preview = new TextView(activity);
        preview.setTextSize(12f);
        preview.setTextColor(Theme.textSecondary);
        preview.setPadding(dp(activity, 2), dp(activity, 9), dp(activity, 2), dp(activity, 2));
        preview.setLineSpacing(dp(activity, 3), 1f);
        column.addView(preview);

        final TextView action = new TextView(activity);
        action.setTextSize(13.5f);
        action.setTypeface(Typeface.DEFAULT_BOLD);
        action.setGravity(Gravity.CENTER);
        action.setTextColor(Theme.accent);
        action.setMinHeight(dp(activity, 46));
        action.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
        GradientDrawable actionBg = new GradientDrawable();
        actionBg.setColor(Theme.soft);
        actionBg.setCornerRadius(dp(activity, 12));
        actionBg.setStroke(dp(activity, 1), Theme.stroke);
        action.setBackground(actionBg);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionParams.topMargin = dp(activity, 10);
        column.addView(action, actionParams);

        TextView examples = new TextView(activity);
        examples.setText(R.string.add_link_examples);
        examples.setTextSize(11f);
        examples.setTextColor(Theme.textFaint);
        examples.setPadding(dp(activity, 2), dp(activity, 10), dp(activity, 2), dp(activity, 6));
        examples.setLineSpacing(dp(activity, 2), 1f);
        column.addView(examples);

        card.addView(column, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final FrameLayout overlay = new FrameLayout(activity);
        overlay.setBackgroundColor(0x42000000);
        overlay.setClickable(true);

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.gravity = Gravity.BOTTOM;
        overlay.addView(card, cardParams);

        final ViewGroup content = activity.findViewById(android.R.id.content);
        content.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // The card keeps clear of the gesture bar by padding, and of the keyboard by lifting the
        // whole overlay: this window is edge to edge, so the IME no longer resizes it for us.
        final int navInset = Edge.navBottom(activity.getWindow().getDecorView());
        card.setPadding(dp(activity, 4), dp(activity, 4), dp(activity, 4),
                Math.max(navInset + dp(activity, 10), dp(activity, 14)));
        overlay.setOnApplyWindowInsetsListener((view, insets) -> {
            int keyboard = 0;
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                } else {
                    keyboard = insets.getSystemWindowInsetBottom();
                }
                if (keyboard > 0) {
                    // Remove the bar from the lift: with the keyboard up the bar is behind it.
                    view.setPadding(0, 0, 0, Math.max(0, keyboard - navInset));
                } else {
                    view.setPadding(0, 0, 0, 0);
                }
            } catch (Throwable error) {
                Crash.note(activity, "sheet inset " + error);
            }
            return insets;
        });
        overlay.requestApplyInsets();

        final Runnable dismiss = () -> {
            hideKeyboard(activity, input);
            overlay.animate().alpha(0f).setDuration(140).withEndAction(() -> {
                if (overlay.getParent() instanceof ViewGroup) {
                    ((ViewGroup) overlay.getParent()).removeView(overlay);
                }
                Glass.clear(backdrop);
            }).start();
        };
        cancel.setOnClickListener(v -> dismiss.run());
        overlay.setOnClickListener(v -> dismiss.run());
        card.setOnClickListener(v -> {
        });

        final Runnable refresh = () -> {
            RepoLink link = RepoLink.parse(input.getText().toString());
            boolean tracked = link.kind == RepoLink.REPO && host.isTracked(link);
            if (link.kind == RepoLink.NONE) {
                preview.setText(link.hint);
                preview.setTextColor(Theme.textSecondary);
            } else if (tracked) {
                preview.setText(link.hint + "\n已在列表里，不用再加一次");
                preview.setTextColor(Theme.danger);
            } else {
                preview.setText(link.hint);
                preview.setTextColor(Theme.textSecondary);
            }
            if (link.kind == RepoLink.REPO) {
                action.setText(tracked
                        ? "已在列表 · " + link.owner + "/" + link.repo
                        : activity.getString(R.string.add_link_add) + " " + link.owner + "/" + link.repo);
            } else if (link.kind == RepoLink.USER) {
                action.setText(R.string.add_link_stars_user);
            } else if (link.kind == RepoLink.LIST) {
                action.setText(R.string.add_link_stars_list);
            } else {
                action.setText(R.string.add_link_add);
            }
            action.setAlpha(link.kind == RepoLink.NONE ? 0.45f : 1f);
        };

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refresh.run();
            }
        });
        refresh.run();

        final Runnable submit = () -> {
            RepoLink link = RepoLink.parse(input.getText().toString());
            if (link.kind == RepoLink.NONE) {
                preview.setTextColor(Theme.danger);
                return;
            }
            if (link.kind == RepoLink.REPO && host.isTracked(link)) {
                // Nothing to do and no reason to close: the row is already there.
                preview.setText(link.hint + "\n已在列表里，不用再加一次");
                preview.setTextColor(Theme.danger);
                return;
            }
            dismiss.run();
            if (link.kind == RepoLink.REPO) {
                host.onRepo(link);
            } else {
                host.onStars(link);
            }
        };
        action.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            submit.run();
            return true;
        });

        Glass.blur(backdrop);
        overlay.setAlpha(0f);
        card.setTranslationY(dp(activity, 24));
        overlay.animate().alpha(1f).setDuration(160).start();
        card.animate().translationY(0f).setDuration(180).start();

        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager keyboard =
                    (InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(input, 0);
        }, 220L);
    }

    private static void hideKeyboard(Activity activity, View view) {
        try {
            InputMethodManager keyboard =
                    (InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(view.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}