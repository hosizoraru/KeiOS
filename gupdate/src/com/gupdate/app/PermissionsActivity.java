package com.gupdate.app;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Permission health check: one row per permission, its real state, and the one tap that fixes it.
 * Rebuilt in onResume so coming back from a system page shows the new state immediately.
 */
public final class PermissionsActivity extends Activity {

    private LinearLayout rows;
    private TextView summary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(Theme.themeRes(this, Settings.load(this)));
        super.onCreate(savedInstanceState);
        Theme.load(this);
        Theme.applyBars(getWindow(), Theme.light(this, Settings.load(this)));
        Edge.install(this);
        setContentView(build());
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.surface);
        Edge.fit(root);
        
        root.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(26);
        back.setTextColor(Theme.textSecondary);
        back.setPadding(0, 0, dp(10), 0);
        back.setOnClickListener(v -> finish());
        header.addView(back);

        TextView title = new TextView(this);
        title.setText(R.string.perm_title);
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Theme.textPrimary);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(13);
        close.setTextColor(Theme.accent);
        close.setPadding(dp(8), dp(6), 0, dp(6));
        close.setOnClickListener(v -> finish());
        header.addView(close);
        root.addView(header);

        summary = new TextView(this);
        summary.setTextSize(12.5f);
        summary.setTextColor(Theme.textSecondary);
        summary.setPadding(dp(2), dp(8), dp(2), dp(4));
        root.addView(summary);

        TextView hint = new TextView(this);
        hint.setText(R.string.perm_hint);
        hint.setTextSize(11.5f);
        hint.setTextColor(Theme.textFaint);
        hint.setPadding(dp(2), 0, dp(2), dp(10));
        root.addView(hint);

        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        root.addView(rows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void rebuild() {
        if (rows == null) return;
        rows.removeAllViews();
        int pending = Perm.pending(this);
        summary.setText(pending == 0
                ? "全部就绪 · " + Perm.total() + " 项"
                : pending + " / " + Perm.total() + " 项待开启");
        summary.setTextColor(pending == 0 ? Theme.good : Theme.lime);

        boolean notify = Perm.notifications(this);
        rows.addView(row(getString(R.string.perm_notify), getString(R.string.perm_notify_desc),
                notify, false, getString(R.string.perm_grant), () -> {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},
                                Perm.REQ_NOTIFY);
                    } else {
                        Perm.openNotificationSettings(this);
                    }
                }));

        boolean channel = Perm.channel(this);
        rows.addView(row(getString(R.string.perm_channel), getString(R.string.perm_channel_desc),
                channel, !notify, getString(R.string.perm_open),
                () -> Perm.openChannelSettings(this)));

        boolean install = Perm.install(this);
        rows.addView(row(getString(R.string.perm_install), getString(R.string.perm_install_desc),
                install, false, getString(R.string.perm_open),
                () -> Perm.openInstallSettings(this)));

        if (Perm.storageNeeded()) {
            boolean storage = Perm.storage(this);
            rows.addView(row(getString(R.string.perm_storage), getString(R.string.perm_storage_desc),
                    storage, false, getString(R.string.perm_grant), () -> {
                        requestPermissions(
                                new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"},
                                Perm.REQ_STORAGE);
                    }));
        }

        TextView footer = new TextView(this);
        footer.setText("改完返回这一页，状态会自动重新检测。");
        footer.setTextSize(11.5f);
        footer.setTextColor(Theme.textFaint);
        footer.setPadding(dp(2), dp(10), dp(2), 0);
        rows.addView(footer);
    }

    /** One permission: title, why it matters, state chip and the action that fixes it. */
    private View row(String title, String desc, boolean granted, boolean irrelevant,
                     String actionLabel, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(12), dp(11), dp(12), dp(10));

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(14f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(Theme.textPrimary);
        card.addView(name);

        TextView detail = new TextView(this);
        detail.setText(desc);
        detail.setTextSize(11.5f);
        detail.setTextColor(Theme.textSecondary);
        detail.setLineSpacing(dp(2), 1f);
        detail.setPadding(0, dp(4), 0, dp(8));
        card.addView(detail);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);

        TextView chip = new TextView(this);
        chip.setTextSize(10.5f);
        chip.setPadding(dp(8), dp(3), dp(8), dp(3));
        if (irrelevant) {
            chip.setText(R.string.perm_na);
            chip.setTextColor(Theme.textFaint);
        } else if (granted) {
            chip.setText(R.string.perm_on);
            chip.setTextColor(Theme.good);
        } else {
            chip.setText(R.string.perm_off);
            chip.setTextColor(Theme.danger);
        }
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(Theme.soft);
        chipBg.setCornerRadius(dp(6));
        chip.setBackground(chipBg);
        bottom.addView(chip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View spacer = new View(this);
        bottom.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        if (!granted && !irrelevant) {
            TextView button = new TextView(this);
            button.setText(actionLabel);
            button.setTextSize(12f);
            button.setTextColor(0xFF0B0B0C);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Theme.accent);
            bg.setCornerRadius(dp(9));
            button.setBackground(bg);
            button.setPadding(dp(14), dp(7), dp(14), dp(7));
            button.setOnClickListener(v -> action.run());
            bottom.addView(button);
        }

        card.addView(bottom);

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setPadding(0, 0, 0, dp(8));
        wrapper.addView(card);
        return wrapper;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            rebuild();
            return;
        }
        String permission = requestCode == Perm.REQ_NOTIFY
                ? "android.permission.POST_NOTIFICATIONS"
                : "android.permission.WRITE_EXTERNAL_STORAGE";
        boolean canAskAgain = shouldShowRequestPermissionRationale(permission);
        if (canAskAgain) {
            Ui.message(this, getString(R.string.perm_denied), getString(R.string.perm_denied_retry));
            rebuild();
            return;
        }
        Ui.confirm(this, getString(R.string.perm_denied_forever),
                getString(R.string.perm_denied_forever),
                () -> Perm.openAppDetails(this));
        rebuild();
    }
}
