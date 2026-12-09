package com.gupdate.app;

import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 设置页：底栏收掉之后，三个页面（软件更新 / Fork 跟进 / 发现）的入口和原来每个 ⋯ 菜单
 * 里的东西都摆在这里。
 *
 * <p>为什么从 bottom sheet 换成整页：sheet 只有一屏高，条目一多就要在里面滚，找一个
 * 「通知设置」得先滚过「排序」。整页能分组、能加小标题，找东西从「滚」变成「看标题」；
 * 而且页面切换和全局开关放在一起，够用时也不用在两个 sheet 之间来回跳。
 */
final class SettingsPane {

    private final MainActivity act;
    private final FrameLayout root;
    private final ScrollView scroll;
    private final LinearLayout body;
    /** 屏幕左边缘的一条透明窄带：只有从它起手往右划才算返回。 */
    private final View edgeStrip;

    SettingsPane(MainActivity activity) {
        this.act = activity;
        root = new FrameLayout(activity);
        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.surface);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(14), dp(18), dp(32));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Edge.fit(scroll);
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 页面里的行都是可点的，直接给 ScrollView 挂触摸监听收不到落在行上的手势；
        // 所以单独在左边缘盖一条透明窄带，手势从它这里起手。
        // 18dp 刚好压住页面 18dp 的左边距，不会挡到任何一行。
        edgeStrip = new View(activity);
        FrameLayout.LayoutParams stripParams = new FrameLayout.LayoutParams(
                dp(18), ViewGroup.LayoutParams.MATCH_PARENT);
        stripParams.gravity = Gravity.START;
        root.addView(edgeStrip, stripParams);
        installSwipeBack();
    }

    View view() {
        return root;
    }

    /** 每次切进来都重建：排序、token、重试数这些副标题是活的，缓存一份会显示过期状态。 */
    void onShown() {
        body.removeAllViews();

        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(act);
        title.setText("设置");
        title.setTextSize(24f);
        title.setTextColor(Theme.textPrimary);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(head);

        section("通用设置", act.buildCommonBody());
        section("软件更新", act.buildUpdateBody());

        LinearLayout fork = new LinearLayout(act);
        fork.setOrientation(LinearLayout.VERTICAL);
        act.buildForkSettingsRows(fork);
        section("Fork 跟进", fork);
    }

    /**
     * 一组设置 = 小标题 + 一张卡片。卡片和主界面的项目卡用同一套底色/描边/圆角，
     * 组与组之间靠它分开，不用再画一条贯穿全屏的分隔线。
     */
    private void section(String title, View rows) {
        group(title);
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Theme.card);
        bg.setStroke(1, Theme.stroke);
        card.setBackground(bg);
        card.setPadding(dp(6), dp(4), dp(6), dp(4));
        card.addView(rows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(6);
        body.addView(card, params);
    }

    private void group(String text) {
        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(11f);
        view.setTextColor(Theme.textFaint);
        view.setPadding(dp(10), dp(18), dp(10), dp(4));
        body.addView(view);
    }

    /**
     * 从屏幕左边缘往右划就退回上一页，替掉右上角那个「关闭」。
     *
     * <p>必须是「从边缘起手」：页面本身要上下滚，随便哪里往右拖都算返回的话，
     * 滚列表时会误触。窄带只拦横划，页面其余部分的手势完全不受影响。
     */
    private void installSwipeBack() {
        final float density = act.getResources().getDisplayMetrics().density;
        final float trigger = 76f * density;
        final float[] start = new float[2];
        final float[] pull = new float[1];
        edgeStrip.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = event.getX();
                    start[1] = event.getY();
                    pull[0] = 0f;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - start[0];
                    float dy = event.getY() - start[1];
                    if (dx > 0 && dx > Math.abs(dy)) pull[0] = dx;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pull[0] >= trigger) act.backFromSettings();
                    pull[0] = 0f;
                    return true;
                default:
                    return false;
            }
        });
    }

    private int dp(float value) {
        return (int) (value * act.getResources().getDisplayMetrics().density + 0.5f);
    }
}
