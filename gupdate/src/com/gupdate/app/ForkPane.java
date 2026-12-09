package com.gupdate.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.StyleSpan;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 「Fork 跟进」页：把原来 Fork Hub 那个独立 app 的能力搬进 G-Update。
 *
 * 三块内容：
 * 1) 更新：列出自家的 fork，和上游 compare，只有「落后且本地没改动」才允许快进；
 * 2) 仓库：全部 fork 的清单，勾选参与检测的那几项；
 * 3) 打包清单：只读展示控制仓库里的 release-targets.json（打包流水线按它出 Release）。
 *
 * 页面不继承 Activity，根视图由这里自建，外观全部取 Theme 里的同一套颜色，所以和
 * 「软件更新」页共用主题、共用底栏，深色浅色切换都不用单独处理。
 */
final class ForkPane {

    private static final String API = "https://api.github.com";

    private static final String[] MIRRORS = {
            "https://raw.githubusercontent.com/shinnaluo/G-Update/main/",
            "https://cdn.jsdelivr.net/gh/shinnaluo/G-Update@main/",
            "https://fastly.jsdelivr.net/gh/shinnaluo/G-Update@main/",
            "https://gh-proxy.com/https://raw.githubusercontent.com/shinnaluo/G-Update/main/",
            "https://ghfast.top/https://raw.githubusercontent.com/shinnaluo/G-Update/main/"
    };

    private static final int TAB_UPDATE = 0;
    private static final int TAB_REPOS = 1;
    private static final int TAB_TARGETS = 2;

    /** 一轮对比的总预算：够跑完二十来条，又不至于让界面无限停在「正在对比」。 */
    private static final long RUN_BUDGET_MS = 150000L;

    /** 多久没有任何进展就算「被打断」：切回前台或再次点刷新时据此作废重跑。 */
    private static final long STALL_MS = 30000L;

    private final Activity act;
    private final MainActivity main;
    private final SharedPreferences prefs;
    private final FrameLayout outer;
    private final LinearLayout root;
    private final LinearLayout toolbar;
    private final LinearLayout summaryHost;
    private final LinearLayout content;
    private final TextView hintView;
    private final TextView pullHint;
    private ScrollView scrollView;
    private TextView fab;
    private boolean pulling;
    private float pullStartY;
    private final TextView[] tabCells = new TextView[3];

    private String hub;
    private String login = "";
    private String scopes = "";
    private int rateLeft = -1;

    /**
     * 四个状态词只在这里写一遍：筛选提示、统计胶囊、重试行都引用它。
     * 以前同一句话在三个地方各写一遍，改叫法时最容易只改到一半。
     */
    static final String S_AHEAD = "可更新";
    static final String S_PENDING = "待核实";
    static final String S_FAILED = "失败";
    static final String S_UPTODATE = "已最新";

    private JSONArray forks;
    /**
     * 对比结果：4 路并发写、UI 线程边跑边读（统计、进度、列表），所以用并发容器。
     * 迭代是弱一致的——跑到一半看到的结果少几条无所谓，收尾会整体重绘一次。
     */
    private final Map<String, String[]> results =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 本轮跑到一半的结果，超时闹钟用它把已比完的那部分先落盘，不整轮丢掉。 */
    private volatile Map<String, String[]> runPartial;
    private final Map<String, String> kinds = new HashMap<>();
    private final Set<String> selected = new HashSet<>();

    private String targetsRaw;
    private String targetsErr;
    private boolean targetsLoading;

    private int tab = TAB_UPDATE;
    private int filter = 0;
    private int kindFilter = -1;
    private String query = "";
    private int sortRepos = 0;
    private int sortTargets = 0;
    private boolean sortAsc = false;

    private long lastAt;
    private boolean busy;
    private long busySince;
    /** 最近一次「有进展」的时间：进度条动过、通知换过数字都算。切回前台靠它判断是不是被打断。 */
    private volatile long progressAt;
    /** 想跑但当时跑不了（已经在跑 / 在后台）：留个记号，等能跑的时候补上。 */
    private boolean pendingKick;
    /** 这一轮因为额度见底提前收手：收尾文案要说清是限流，不是"没更新"。 */
    private volatile boolean rateLimitedRun;
    private boolean autoTried;
    private String busyRepo = "";
    private String actionMsg = "";
    private String lastError = "";

    /** 派发成功且找到本次运行页之后才有值：仓库全名 → 运行页。卡片上的「前往」只看这张表。 */
    private final Map<String, String> buildLinks =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 多项目几乎同时派发时，把结果攒 1.2 秒合发一条岛，避免连出好几个超级岛。 */
    private final Handler buildHandler = new Handler(Looper.getMainLooper());
    private final List<String[]> pendingBuilds = new ArrayList<>();
    private Runnable buildFlush;

    /** Set once the page is gone for good; every worker → UI hop checks it before touching views. */
    private volatile boolean destroyed;
    /** 用户按了「取消」：正在跑的对比在下一个仓库之前停下，结果按已完成的部分保留。 */
    private volatile boolean cancelRequested;
    /** 「软件更新」页刚被手动刷过：这次冷启动的 Fork 自动跑就跳过，别一次手势两路检测。 */
    private volatile boolean kickoffCancelled;
    /** Bumped by each new run and by the watchdog, so a superseded run cannot write its result. */
    private int runGen;

    ForkPane(MainActivity activity) {
        this.act = activity;
        this.main = activity;
        this.prefs = activity.getSharedPreferences("fork_pane", Context.MODE_PRIVATE);
        this.hub = prefs.getString("hub", "shinnaluo/G-Update");
        this.sortRepos = prefs.getInt("sortRepos", 0);
        this.sortTargets = prefs.getInt("sortTargets", 0);
        this.sortAsc = prefs.getBoolean("sortAsc", true);
        this.lastAt = prefs.getLong("lastAt", 0L);
        if (this.sortRepos > 1) this.sortRepos = 1;
        loadCache();
        loadBuildLinks();

        outer = new FrameLayout(activity);
        root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.surface);
        root.setPadding(dp(Theme.GAP_14), dp(Theme.GAP_12), dp(Theme.GAP_14), 0);

        root.addView(header());

        // 下拉刷新的提示条。它必须浮在内容之上、不参与排版：一旦塞进这条竖着的线性流里，
        // 由 GONE 变 VISIBLE 的瞬间会把下面的 tab 栏和滚动区整体挤下去，手指还在屏幕上
        // 就会看到来回一跳。挂到 outer 上、下拉时按 tab 栏底边定位，布局始终不动。
        pullHint = line("", 12, Theme.accent, false);
        pullHint.setGravity(Gravity.CENTER);
        pullHint.setText(act.getString(R.string.pull_hint));
        pullHint.setVisibility(View.GONE);
        pullHint.setPadding(0, dp(Theme.GAP_4), 0, dp(Theme.GAP_6));

        hintView = line("", 12, Theme.textSecondary, false);
        hintView.setPadding(0, dp(Theme.GAP_6), 0, 0);
        hintView.setTextIsSelectable(true);
        hintView.setVisibility(View.GONE);
        root.addView(hintView);

        summaryHost = new LinearLayout(activity);
        summaryHost.setOrientation(LinearLayout.VERTICAL);
        summaryHost.setPadding(0, dp(Theme.GAP_10), 0, 0);
        root.addView(summaryHost);

        toolbar = new LinearLayout(activity);
        toolbar.setOrientation(LinearLayout.VERTICAL);
        toolbar.setPadding(0, dp(Theme.GAP_8), 0, 0);
        root.addView(toolbar);

        scrollView = new ScrollView(activity);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        // 底部多留一段：右下角那个一键更新按钮浮在上面，最后一排要能滚出来。
        scrollView.setPadding(0, dp(Theme.GAP_8), 0, dp(124));
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Edge.fit(root);

        outer.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        outer.addView(pullHint, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        // 右下角独立的一键更新：和菜单里那条同一个动作，但不用翻菜单。
        fab = pill("一键更新", true, this::updateAll);
        fab.setContentDescription("一键快进所有落后的 fork");
        fab.setTextSize(Theme.size(13f));
        fab.setPadding(dp(18), dp(11), dp(18), dp(11));
        fab.setElevation(dp(6));
        FrameLayout.LayoutParams fabParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        // 底栏是浮起来的胶囊，按钮要落在它上面；真实高度由 MainActivity 量完回填，
        // 这里的 74dp 只是第一帧的估值（54dp 胶囊 + 8dp 内边距 + 一点气）。
        fabParams.setMargins(0, 0, dp(Theme.GAP_16), dp(74));
        outer.addView(fab, fabParams);

        installPullToRefresh();
        render();
    }

    View view() {
        return outer;
    }

    /**
     * 底栏胶囊量出高度后回填：一键更新按钮抬到胶囊上方，不压住三格与导航条。
     *
     * <p>以前写死 74dp，是按「54dp 胶囊 + 8dp 内边距 + 无导航条」估的；三格胶囊在带手势条 /
     * 三键导航的机器上实际更高，按钮就压进了胶囊右格。改成量完再摆，两种导航都算得上。
     */
    void setBottomInset(int barHeightPx) {
        if (fab == null || outer == null) return;
        ViewGroup.LayoutParams raw = fab.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) raw;
        int margin = Math.max(0, barHeightPx) + dp(12);
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin;
            fab.setLayoutParams(params);
        }
        if (scrollView == null) return;
        int button = fab.getHeight();
        if (button <= 0) button = fab.getMeasuredHeight();
        if (button <= 0) button = dp(40);
        // 列表最后一张卡要能滚到按钮上方，不然按钮会盖住它。
        int pad = margin + button + dp(14);
        if (scrollView.getPaddingBottom() != pad) {
            scrollView.setPadding(0, dp(Theme.GAP_8), 0, pad);
        }
    }

    /**
     * 顶栏那一枚刷新现在两页一起跑：Fork 页这一侧走这里。
     *
     * <p>返回这次是否真的开跑了——已经在跑、没有 Token 都不算。理由是这样调用方只用一个布尔就能
     * 决定要不要补一句提示，不必再分辨「忙」和「缺 Token」；缺 Token 时静默跳过，绝不抢着弹登录面板，
     * 否则用户点的是主页刷新，跳出来一个 Token 输入框会很突兀。
     */
    boolean startRefreshQuietly() {
        main.skipPendingLaunchCheck();
        if (busy) {
            // 上一轮很久没进展（后台被冻住 / 线程没了）：别让「正在跑」把新请求挡回去，
            // 作废它、这一轮重开。
            if (System.currentTimeMillis() - progressAt >= STALL_MS) {
                abandonRun("上一轮没有进展，重开");
            } else {
                pendingKick = true;
                return false;
            }
        }
        if (token().isEmpty()) return false;
        refreshAll();
        return true;
    }

    /** 顶栏同时刷新时，用来判断这一页是不是本来就在跑。 */
    boolean isBusy() {
        return busy;
    }

    /**
     * 用户在「软件更新」页手动刷了：只取消这次冷启动后面那次「自动跑一遍」，
     * 不影响之后第一次切到本页时的那次自动对比。
     */
    void skipPendingKickoff() {
        kickoffCancelled = true;
    }

    /**
     * Every worker → UI hop goes through here. A finished page must never be touched again: the old
     * code posted straight to the activity, so a run that outlived the page still called
     * {@code render()} on a dead view tree (and occasionally on a rebuilt one).
     */
    private void ui(Runnable action) {
        act.runOnUiThread(() -> {
            if (destroyed || act.isFinishing() || act.isDestroyed()) return;
            action.run();
        });
    }

    /** Called from {@code MainActivity.onDestroy()}; makes every in-flight run drop its result. */
    void onDestroy() {
        destroyed = true;
        runGen++;
        if (buildFlush != null) {
            buildHandler.removeCallbacks(buildFlush);
            buildFlush = null;
        }
        pendingBuilds.clear();
    }

    /**
     * 下拉刷新：和「软件更新」页同一套手感——只在列表已经在顶端时才接管，往下拉 62dp 松手触发。
     */
    /** 上一次给提示条设的文案；同一句不重复设，拖拽时少一次 requestLayout。 */
    private int pullLabel;

    private void installPullToRefresh() {
        final int threshold = dp(62);
        scrollView.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pulling = !busy && scrollView.getScrollY() == 0;
                    pullStartY = event.getY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!pulling) break;
                    float delta = event.getY() - pullStartY;
                    if (delta <= 0) {
                        scrollView.setTranslationY(0f);
                        pullHint.setVisibility(View.GONE);
                        break;
                    }
                    float shift = Math.min(delta * 0.42f, dp(110));
                    scrollView.setTranslationY(shift);
                    // 贴在 tab 栏底边：提示条自己在 outer 里，改 y 不会让任何东西重新排版。
                    pullHint.setY(toolbar.getBottom());
                    pullHint.setVisibility(View.VISIBLE);
                    setPullLabel(shift >= threshold ? R.string.pull_release : R.string.pull_hint);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!pulling) break;
                    boolean trigger = scrollView.getTranslationY() >= threshold;
                    scrollView.animate().translationY(0f).setDuration(160).start();
                    pulling = false;
                    if (trigger) {
                        setPullLabel(R.string.pull_loading);
                        // 下拉只认这一页：主页那次「冷启动自动检测」如果还没发生，就此取消。
                        main.skipPendingLaunchCheck();
                        refreshAll();
                    } else {
                        pullHint.setVisibility(View.GONE);
                    }
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private void setPullLabel(int label) {
        if (label == pullLabel) return;
        pullLabel = label;
        pullHint.setText(label);
    }

    /**
     * 上一次跑被打断（进程被杀、系统冻住）时 busy 会一直挂着，刷新按钮点了也没反应。
     * 超过 3 分钟还挂着就当作死掉，清状态、收掉残留的进度通知。
     */
    private void recoverStaleRun() {
        if (!busy || busySince <= 0) return;
        if (System.currentTimeMillis() - busySince < 180000L) return;
        busy = false;
        busySince = 0;
        busyRepo = "";
        // 旧线程可能还活着，代号一加，它回来时写不进任何东西。
        runGen++;
        actionMsg = "上次检测被系统打断，重新跑一次";
        ForkNotify.cancel(act);
        Crash.note(act, "fork run watchdog reset");
    }

    /** 冷启动时由 MainActivity 调一次：和「软件更新」的自动检测并行跑，不用先切到这一页。 */
    void kickoff() {
        if (kickoffCancelled) return;
        if (!main.autoCheckOnLaunch()) return;
        if (autoTried || busy || !results.isEmpty() || token().isEmpty()) return;
        autoTried = true;
        refreshAll();
    }

    /** 底栏切回来时调用：没刷新过就自动跑一次——但「启动时自动检测」关着的时候不跑。 */
    void onShown() {
        recoverStaleRun();
        // 先给后台被打断的那一轮收个尾：切回这一页本身就该是一次「回来看看」。
        onForeground();
        if (!main.autoCheckOnLaunch()) {
            if (!busy && results.isEmpty() && actionMsg.isEmpty()) {
                actionMsg = "自动检测已关闭，点右上角刷新手动对比";
            }
            render();
            return;
        }
        render();
        if (!autoTried && !busy && results.isEmpty() && !token().isEmpty()) {
            autoTried = true;
            refreshAll();
        }
    }

    // ------------------------------------------------------------ 结构

    private View header() {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // 标题和「软件更新」页一致都用 GitHub：两页现在是同一个 App 的两半，
        // 头顶写着不同名字反而像进了两个软件。当前在哪一页由底栏那枚胶囊说明。
        TextView title = line(act.getString(R.string.title), 24, Theme.textPrimary, true);
        row.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(circleButton(R.drawable.ic_refresh, act.getString(R.string.refresh),
                this::refreshAll));
        row.addView(circleButton(R.drawable.ic_more, act.getString(R.string.menu),
                main::openSettings));
        return row;
    }

    private View circleButton(int icon, String label, final Runnable click) {
        ImageView view = new ImageView(act);
        view.setImageResource(icon);
        // 程序造的按钮没有 XML 里的 contentDescription，读屏软件会把它们念成「图像」。
        view.setContentDescription(label);
        view.setBackgroundResource(R.drawable.bg_float);
        view.setPadding(dp(9), dp(9), dp(9), dp(9));
        view.setColorFilter(Theme.iconTint);
        view.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(40), dp(40));
        params.leftMargin = dp(8);
        view.setLayoutParams(params);
        return view;
    }

    /** 页面切换：和「软件更新」卡里那条分段栏同一套尺寸、同一套选中态。 */
    private View segments() {
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setBackgroundResource(R.drawable.bg_chip);
        wrap.setPadding(dp(3), dp(3), dp(3), dp(3));

        String[] labels = {"更新", "仓库", "打包清单"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView cell = new TextView(act);
            cell.setText(labels[i]);
            cell.setTextSize(Theme.size(12f));
            cell.setGravity(Gravity.CENTER);
            cell.setMinHeight(dp(28));
            cell.setPadding(0, dp(5), 0, dp(5));
            cell.setOnClickListener(v -> {
                if (tab == index) return;
                tab = index;
                render();
                if (index == TAB_TARGETS) loadTargets();
            });
            tabCells[i] = cell;
            wrap.addView(cell, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return wrap;
    }

    private void styleTabs() {
        for (int i = 0; i < tabCells.length; i++) {
            TextView cell = tabCells[i];
            if (cell == null) continue;
            boolean on = tab == i;
            cell.setTextColor(on ? Theme.textPrimary : Theme.textSecondary);
            cell.setBackgroundResource(on ? R.drawable.bg_seg_on : 0);
            cell.getPaint().setFakeBoldText(on);
            cell.invalidate();
        }
    }

    private void render() {
        if (pullHint != null) {
            // 主页那条也是这样：刷新一开始挂上，一直留到跑完，中途不闪断。
            boolean hold = pulling || busy;
            pullHint.setY(toolbar.getBottom());
            pullHint.setVisibility(hold ? View.VISIBLE : View.GONE);
            if (!hold) pullLabel = 0;
        }
        if (fab != null) {
            int ahead = aheadCount();
            fab.setText(ahead > 0 ? "一键更新 " + ahead : "一键更新");
        }
        summaryHost.removeAllViews();
        summaryHost.addView(summaryCard(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        styleTabs();
        styleHint();
        toolbar.removeAllViews();
        if (tab == TAB_REPOS) buildRepoBar();
        else if (tab == TAB_UPDATE) buildUpdateBar();
        renderList();
    }

    private void styleHint() {
        if (busy) return;
        if (lastError.length() > 0) {
            setHint(lastError, Theme.danger);
            return;
        }
        if (filter != 0 && tab == TAB_UPDATE) {
            String[] names = {"", S_AHEAD, S_PENDING, S_FAILED, S_UPTODATE};
            setHint("筛选中：" + names[Math.min(filter, 4)] + " · 再点一下同一个统计格就回到全部",
                    Theme.textSecondary);
            return;
        }
        if (kindFilter >= 0 && tab == TAB_TARGETS) {
            String[] names = {"APK 软件", "HA 集成", "面具模块", "其他"};
            setHint("筛选中：" + names[Math.min(kindFilter, 3)] + " · 再点一下同一个统计格就回到全部",
                    Theme.textSecondary);
            return;
        }
        if (actionMsg.length() > 0) {
            setHint(actionMsg, Theme.textSecondary);
            return;
        }
        setHint("", Theme.textSecondary);
    }

    private void setHint(String text, int color) {
        String value = text == null ? "" : text;
        hintView.setTextColor(color);
        hintView.setText(value);
        hintView.setVisibility(value.length() == 0 ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------ 工具条

    /** 搜索栏：两页共用一套尺寸与清空手势，只有 hint 不同。 */
    private View searchBar(String hint) {
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_search);
        bar.setMinimumHeight(dp(46));
        bar.setPadding(dp(Theme.GAP_12), 0, dp(Theme.GAP_8), 0);

        ImageView icon = new ImageView(act);
        icon.setImageResource(R.drawable.ic_search);
        icon.setColorFilter(Theme.textSecondary);
        bar.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        final EditText field = new EditText(act);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setTextSize(Theme.size(14f));
        field.setTextColor(Theme.textPrimary);
        field.setHintTextColor(Theme.textFaint);
        field.setBackground(null);
        field.setPadding(dp(Theme.GAP_8), dp(11), 0, dp(11));
        field.setText(query);
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                renderList();
            }
        });
        bar.addView(field, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = line("清空", 13, Theme.textSecondary, false);
        clear.setPadding(dp(Theme.GAP_10), dp(Theme.GAP_10), dp(Theme.GAP_6), dp(Theme.GAP_10));
        clear.setOnClickListener(v -> {
            if (field.getText().length() > 0) field.setText("");
        });
        bar.addView(clear);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barParams.topMargin = dp(2);
        bar.setLayoutParams(barParams);
        return bar;
    }

    /**
     * 「更新」页的搜索栏：fork 多起来之后（几十上百条），靠滚动找某一条太难。
     * 只按名字过滤，不动统计胶囊那一层筛选，两者叠加。
     */
    private void buildUpdateBar() {
        toolbar.addView(searchBar("搜索 fork 或上游仓库名"));
    }

    /** 「仓库」页：搜索框 + 已选摘要 + 全选/全不选，样式照「软件更新」那条搜索栏。 */
    private void buildRepoBar() {
        toolbar.addView(searchBar("搜索 fork（owner/repo）"));
        int total = forks == null ? 0 : forks.length();
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(Theme.GAP_8), 0, 0);
        row.addView(line("已选 " + selected.size() + "/" + total, 12, Theme.textSecondary, false));
        row.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView all = chip("全选", false, () -> {
            selected.clear();
            if (forks != null) {
                for (int i = 0; i < forks.length(); i++) {
                    JSONObject o = forks.optJSONObject(i);
                    if (o != null) selected.add(o.optString("full_name"));
                }
            }
            saveSelection();
            render();
        });
        row.addView(all);
        TextView none = chip("全不选", false, () -> {
            selected.clear();
            saveSelection();
            render();
        });
        LinearLayout.LayoutParams noneParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noneParams.leftMargin = dp(6);
        row.addView(none, noneParams);
        toolbar.addView(row);
    }

    private void showSortSheet(final boolean targets) {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        if (!targets) {
            TextView note = line("先按状态分组：可更新 → 已分叉 → 上游重写 → 待核实 → 失败 → 领先未提交 → 已最新；"
                    + "组内再按下面选的方式排。", 11.5f, Theme.textFaint, false);
            note.setLineSpacing(dp(2), 1f);
            note.setPadding(dp(18), 0, dp(18), dp(Theme.GAP_8));
            body.addView(note);
        }
        final String[] labels = targets
                ? new String[]{"按类型", "按名称", "按分支"}
                : new String[]{"按名称", "按项目类型"};
        int current = targets ? sortTargets : sortRepos;
        if (current < 0 || current >= labels.length) current = 0;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            body.addView(main.choiceRow(labels[i], i == current, v -> {
                main.closeSheet();
                if (targets) {
                    sortTargets = index;
                    prefs.edit().putInt("sortTargets", index).apply();
                } else {
                    sortRepos = index;
                    prefs.edit().putInt("sortRepos", index).apply();
                }
                render();
            }));
        }
        View divider = new View(act);
        divider.setBackgroundColor(Theme.stroke);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
        dividerParams.leftMargin = dp(18);
        dividerParams.rightMargin = dp(18);
        dividerParams.topMargin = dp(6);
        dividerParams.bottomMargin = dp(6);
        body.addView(divider, dividerParams);
        body.addView(main.choiceRow(sortAsc ? "正序 ↑" : "倒序 ↓", false, v -> {
            main.closeSheet();
            sortAsc = !sortAsc;
            prefs.edit().putBoolean("sortAsc", sortAsc).apply();
            render();
        }));
        main.showSheetText(targets ? "清单排序" : "仓库排序", body, false, null);
    }

    // ------------------------------------------------------------ 列表

    private void renderList() {
        content.removeAllViews();
        if (tab != TAB_TARGETS && token().isEmpty()) {
            content.addView(tokenCard());
            return;
        }
        if (tab == TAB_TARGETS) {
            renderTargets();
            return;
        }
        if (forks == null) {
            content.addView(emptyCard(token().isEmpty()
                    ? "还没读到 fork。点右上角刷新，第一次会问你要 GitHub token。"
                    : "还没有数据，点右上角刷新。"));
            return;
        }
        if (tab == TAB_UPDATE && results.isEmpty()) {
            content.addView(emptyCard("还没比对过。点右上角刷新，会逐个和上游比较提交。"));
            return;
        }
        List<JSONObject> rows = visibleForks();
        if (rows.isEmpty()) {
            content.addView(emptyCard(tab == TAB_UPDATE
                    ? (filter == 0 ? "没有需要处理的仓库。" : "这个筛选下没有仓库。")
                    : "没有匹配的 fork。"));
            return;
        }
        for (JSONObject repo : rows) content.addView(forkCard(repo));
    }

    private List<JSONObject> visibleForks() {
        List<JSONObject> out = new ArrayList<>();
        List<JSONObject> all = sortedForks();
        for (JSONObject repo : all) {
            String full = repo.optString("full_name");
            if (query.length() > 0 && !matchesQuery(repo)) continue;
            if (tab == TAB_REPOS) {
                out.add(repo);
                continue;
            }
            String[] r = results.get(full);
            if (r == null) continue;
            String status = r[0];
            boolean keep;
            switch (filter) {
                case 1:
                    keep = "ahead".equals(status);
                    break;
                case 2:
                    keep = "diverged".equals(status) || "unknown".equals(status)
                            || "upstream_rewritten".equals(status);
                    break;
                case 3:
                    keep = "error".equals(status);
                    break;
                case 4:
                    keep = "behind".equals(status) || "identical".equals(status);
                    break;
                default:
                    keep = true;
            }
            if (keep) out.add(repo);
        }
        return out;
    }

    /** 搜索命中：fork 自己的全名，或上游仓库名（很多人只记得上游）。 */
    private boolean matchesQuery(JSONObject repo) {
        String needle = query.toLowerCase(Locale.ROOT);
        if (needle.length() == 0) return true;
        String full = repo.optString("full_name", "").toLowerCase(Locale.ROOT);
        if (full.contains(needle)) return true;
        JSONObject parent = repo.optJSONObject("parent");
        String upstream = parent == null ? "" : parent.optString("full_name", "")
                .toLowerCase(Locale.ROOT);
        return upstream.contains(needle);
    }

    /**
     * 只重比这一条。
     *
     * <p>1.13.49 起，一轮里没比出来的条目会记成「对比超时」，以前只能整轮重跑——
     * 二十来条白跑一遍，额度和时间都浪费。这里单独跑一个 compare，回来只改这一行，
     * 进度与通知都按「一条」处理。
     */
    private void retryOne(final JSONObject repo) {
        final String full = repo.optString("full_name");
        if (token().isEmpty()) {
            openToken();
            return;
        }
        if (busy) {
            toast("正在跑，等这次跑完");
            return;
        }
        busy = true;
        busySince = System.currentTimeMillis();
        progressAt = busySince;
        rateLimitedRun = false;
        final int gen = runGen;
        setHint("正在重比 " + shortName(full) + "…", Theme.textSecondary);
        render();
        CheckService.start(act, "Fork 跟进", 1);
        new Thread(() -> {
            String[] result;
            try {
                try {
                    result = compare(repo);
                } catch (Throwable error) {
                    result = new String[]{"error", "0", "0", "", apiError(error)};
                }
                final String[] fresh = result;
                ui(() -> {
                    if (gen != runGen) {
                        render();
                        return;
                    }
                    busy = false;
                    busySince = 0;
                    results.put(full, fresh);
                    boolean limited = "error".equals(fresh[0]) && GhClient.exhausted();
                    if (!"error".equals(fresh[0])) {
                        lastAt = System.currentTimeMillis();
                        prefs.edit().putLong("lastAt", lastAt).apply();
                    }
                    saveResults();
                    actionMsg = limited ? "GitHub 限流，额度恢复后重试"
                            : "已重比 " + shortName(full);
                    setHint(actionMsg, limited ? Theme.danger : Theme.textSecondary);
                    render();
                    finishNotify();
                    if (!retryQueue.isEmpty()) {
                        retryNext();
                    } else if (retryTotal > 0) {
                        retryTotal = 0;
                        toast("失败项已重跑完");
                    }
                });
            } finally {
                // 这一条自己也占一份前台服务引用，只还自己这一份。
                CheckService.stop(act);
            }
        }).start();
    }

    /** 批量重试的队列：一条跑完接着跑下一条，不并发，免得把额度一次打空。 */
    private final java.util.ArrayDeque<JSONObject> retryQueue = new java.util.ArrayDeque<>();
    private int retryTotal;

    private void retryFailed() {
        if (busy) {
            toast("正在跑，等这次跑完");
            return;
        }
        if (forks == null) {
            toast("还没有读到 fork，先刷新一次");
            return;
        }
        retryQueue.clear();
        for (int i = 0; i < forks.length(); i++) {
            JSONObject repo = forks.optJSONObject(i);
            if (repo == null) continue;
            String[] r = results.get(repo.optString("full_name"));
            if (r != null && "error".equals(r[0])) retryQueue.add(repo);
        }
        if (retryQueue.isEmpty()) {
            toast("没有失败的条目");
            return;
        }
        retryTotal = retryQueue.size();
        retryNext();
    }

    private void retryNext() {
        JSONObject repo = retryQueue.poll();
        if (repo == null) return;
        retryOne(repo);
    }

    /**
     * 顶部那张卡：和「软件更新」用的是同一张——渐变底、标题 + 标签、右侧状态胶囊、
     * 下面一排统计胶囊，最底下那条分段栏就是页面切换。
     */
    private View summaryCard() {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_header);
        card.setPadding(dp(Theme.GAP_14), dp(Theme.GAP_12), dp(Theme.GAP_14), dp(Theme.GAP_12));
        if (tab == TAB_TARGETS) buildTargetsCard(card);
        else buildSyncCard(card);
        LinearLayout.LayoutParams segParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        segParams.topMargin = dp(10);
        card.addView(segments(), segParams);
        return card;
    }

    private void buildSyncCard(LinearLayout card) {
        int total = 0, ahead = 0, pending = 0, failed = 0;
        for (Map.Entry<String, String[]> entry : results.entrySet()) {
            String[] r = entry.getValue();
            total++;
            if (r == null || r.length == 0) {
                failed++;
                continue;
            }
            if ("ahead".equals(r[0])) ahead++;
            else if ("diverged".equals(r[0]) || "unknown".equals(r[0])
                    || "upstream_rewritten".equals(r[0])) pending++;
            else if ("error".equals(r[0])) failed++;
        }
        int upto = Math.max(0, total - ahead - pending - failed);

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(line("仓库同步", 17, Theme.textPrimary, true));
        TextView tag = line("API", 10.5f, Theme.accent, false);
        tag.setBackgroundResource(R.drawable.bg_tag);
        tag.setPadding(dp(7), dp(Theme.GAP_2), dp(7), dp(Theme.GAP_2));
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagParams.leftMargin = dp(8);
        top.addView(tag, tagParams);

        top.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        // 跑的时候只留「刷新中… + 取消」：这一行左边还有「仓库同步 API」，
        // 四枚胶囊挤在 360dp 上会换行；跑完再恢复成「@账号 + 时间 + 状态」。
        if (busy) {
            top.addView(chip(act.getString(R.string.checking), Theme.accent, R.drawable.bg_tag));
            // 转圈的小进步条：「软件更新」页刷新时状态词右边就有这么一枚，两页对齐。
            ProgressBar spinner = new ProgressBar(act, null, android.R.attr.progressBarStyleSmall);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(Theme.accent));
            LinearLayout.LayoutParams spinnerParams = new LinearLayout.LayoutParams(dp(14), dp(14));
            spinnerParams.leftMargin = dp(8);
            top.addView(spinner, spinnerParams);
            LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cancelParams.leftMargin = dp(8);
            top.addView(cancelChip(), cancelParams);
        } else {
            String account = accountText();
            if (account.length() > 0) {
                top.addView(softPill(account));
            }
            LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (account.length() > 0) timeParams.leftMargin = dp(6);
            top.addView(softPill(agoText()), timeParams);
            LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stateParams.leftMargin = dp(6);
            top.addView(statusPill(), stateParams);
        }
        card.addView(top);

        LinearLayout stats = new LinearLayout(act);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsParams.topMargin = dp(9);
        card.addView(stats, statsParams);
        stats.addView(statPill(S_AHEAD, ahead, Theme.accent, 1), weight());
        stats.addView(statPill(S_PENDING, pending, Theme.warn, 2), weight());
        stats.addView(statPill(S_FAILED, failed, Theme.danger, 3), weight());
        stats.addView(statPill(S_UPTODATE, upto, Theme.good, 4), weight());
        if (failed > 0 && !busy) {
            // 失败项一条条点「重试」太慢：这里一次性把失败的排成队重跑一遍。
            LinearLayout retryRow = new LinearLayout(act);
            retryRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            retryParams.topMargin = dp(8);
            retryRow.addView(pill("重试失败 " + failed + " 条", false, this::retryFailed));
            card.addView(retryRow, retryParams);
        }
    }

    private void buildTargetsCard(LinearLayout card) {
        int total = 0, apk = 0, ha = 0, mod = 0, other = 0;
        JSONArray items = targetsArray();
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                total++;
                int index = kindIndex(item.optString("kind"));
                if (index == 0) apk++;
                else if (index == 1) ha++;
                else if (index == 2) mod++;
                else other++;
            }
        }

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(line("打包清单", 17, Theme.textPrimary, true));
        TextView tag = line("只读", 10.5f, Theme.textSecondary, false);
        tag.setBackgroundResource(R.drawable.bg_tag);
        tag.setPadding(dp(7), dp(Theme.GAP_2), dp(7), dp(Theme.GAP_2));
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagParams.leftMargin = dp(8);
        top.addView(tag, tagParams);
        top.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(softPill(total + " 个目标"));
        TextView reload = line("重新读取", 10.5f, Theme.accent, false);
        reload.setBackgroundResource(R.drawable.bg_tag);
        reload.setPadding(dp(9), dp(3), dp(9), dp(3));
        reload.setOnClickListener(v -> loadTargets());
        LinearLayout.LayoutParams reloadParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        reloadParams.leftMargin = dp(6);
        top.addView(reload, reloadParams);
        card.addView(top);

        LinearLayout stats = new LinearLayout(act);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsParams.topMargin = dp(9);
        card.addView(stats, statsParams);
        stats.addView(kindPill("APK", apk, Theme.accent, 0), weight());
        stats.addView(kindPill("HA", ha, Theme.good, 1), weight());
        stats.addView(kindPill("模块", mod, Theme.violet, 2), weight());
        stats.addView(kindPill("其他", other, Theme.textSecondary, 3), weight());
    }

    private JSONArray targetsArray() {
        if (targetsRaw == null) return null;
        try {
            return new JSONObject(targetsRaw).optJSONArray("targets");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int kindIndex(String kind) {
        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (value.equals("android") || value.equals("apk") || value.equals("app")) return 0;
        if (value.equals("ha") || value.equals("ha-integration") || value.equals("hacs")
                || value.equals("integration")) return 1;
        if (value.equals("module") || value.equals("magisk") || value.equals("magisk-module")) return 2;
        return 3;
    }

    private View kindPill(String label, int value, int color, final int index) {
        boolean on = kindFilter == index;
        SpannableString text = new SpannableString(label + " " + value);
        text.setSpan(new StyleSpan(Typeface.BOLD), label.length() + 1, text.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView view = new TextView(act);
        view.setText(text, TextView.BufferType.SPANNABLE);
        view.setTextSize(Theme.size(11f));
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setPadding(dp(3), dp(7), dp(3), dp(7));
        view.setTextColor(color);
        view.setContentDescription(label + " " + value + "，点按只显示这一类");
        view.setBackground(round(withAlpha(color, on ? 0x26 : 0x0F), 10,
                withAlpha(color, on ? 0x66 : 0x26)));
        view.setOnClickListener(v -> {
            kindFilter = kindFilter == index ? -1 : index;
            render();
        });
        return view;
    }

    private String accountText() {
        return login.length() > 0 ? "@" + login : "";
    }

    /**
     * 状态行里的每一枚胶囊都走这里：30dp 高、11sp、左右 10dp 内边距、居中。
     * 「软件更新」页那三枚（时间 / 状态 / 取消）用的是同一组数值，两页放在一起才看不出差别。
     */
    private TextView chip(String text, int color, int background) {
        TextView view = line(text, 11, color, false);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setMinHeight(dp(30));
        view.setPadding(dp(Theme.GAP_10), 0, dp(Theme.GAP_10), 0);
        view.setBackgroundResource(background);
        return view;
    }

    private TextView softPill(String text) {
        return chip(text, Theme.textSecondary, R.drawable.bg_tag);
    }

    /**
     * 状态胶囊：和「软件更新」页同一个词表 —— 空闲 / 刷新中… / 已刷新。
     * 以前这里写「刷新」（看着像按钮，点下去确实也是刷新），而加载中写「刷新中…」、
     * 加载完写「已刷新」，同一件事在另一页叫「空闲 / 正在检测…」，两页对不上。
     */
    private TextView statePill(String label, int color, int background) {
        return chip(label, color, background);
    }

    /** 只在这一跑还在跑的时候出现；点一下就是「别比了」。 */
    private TextView cancelChip() {
        TextView view = chip(act.getString(cancelRequested ? R.string.cancelling : R.string.cancel),
                Theme.danger, R.drawable.bg_tag);
        view.setContentDescription("取消本次仓库对比");
        view.setOnClickListener(v -> cancelRun());
        return view;
    }

    private void cancelRun() {
        if (!busy || cancelRequested) return;
        cancelRequested = true;
        actionMsg = act.getString(R.string.cancelling);
        render();
    }

    private View statusPill() {
        if (busy) {
            return statePill(act.getString(R.string.checking), Theme.accent, R.drawable.bg_tag);
        }
        if (lastAt > 0) {
            return statePill(act.getString(R.string.state_done), Theme.good,
                    R.drawable.bg_chip_green);
        }
        return statePill(act.getString(R.string.state_idle), Theme.textSecondary,
                R.drawable.bg_tag);
    }

    /** 时间胶囊：和「软件更新」页同一套措辞，不再自己算一遍。 */
    private String agoText() {
        return lastAt <= 0 ? act.getString(R.string.never_checked) : Format.relative(lastAt);
    }

    private View statPill(String label, int value, int color, final int index) {
        boolean on = filter == index;
        SpannableString text = new SpannableString(label + " " + value);
        text.setSpan(new StyleSpan(Typeface.BOLD), label.length() + 1, text.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView view = new TextView(act);
        view.setText(text, TextView.BufferType.SPANNABLE);
        view.setTextSize(Theme.size(11f));
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setPadding(dp(3), dp(7), dp(3), dp(7));
        view.setTextColor(color);
        view.setContentDescription(label + " " + value + "，点按只显示这一类");
        view.setBackground(round(withAlpha(color, on ? 0x26 : 0x0F), 10,
                withAlpha(color, on ? 0x66 : 0x26)));
        view.setOnClickListener(v -> {
            if (tab != TAB_UPDATE) {
                tab = TAB_UPDATE;
                filter = index;
            } else {
                filter = filter == index ? 0 : index;
            }
            render();
        });
        return view;
    }

    /** 给「设置 · 本次结果」用：{可更新, 失败, 共比过}。整页没有数据时都返回 0。 */
    int[] snapshot() {
        int ahead = 0, failed = 0, total = 0;
        for (Map.Entry<String, String[]> entry : results.entrySet()) {
            String[] r = entry.getValue();
            total++;
            if (r == null || r.length == 0) {
                failed++;
                continue;
            }
            if ("ahead".equals(r[0])) ahead++;
            else if ("error".equals(r[0])) failed++;
        }
        return new int[]{ahead, failed, total};
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.leftMargin = dp(3);
        params.rightMargin = dp(3);
        return params;
    }

    private View forkCard(final JSONObject repo) {
        final String full = repo.optString("full_name");
        final String branch = repo.optString("default_branch", "main");
        String[] r = results.get(full);
        String kind = kinds.get(full);

        LinearLayout card = card();

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(badge(full, kind));

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(line(shortName(full), 15, Theme.textPrimary, true));
        JSONObject parent = repo.optJSONObject("parent");
        String upstream = parent == null ? "" : parent.optString("full_name", "");
        col.addView(line(upstream.length() > 0 ? "上游 " + upstream : "上游未解析",
                11, Theme.textFaint, false));
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colParams.leftMargin = dp(10);
        top.addView(col, colParams);

        if (tab == TAB_REPOS) {
            boolean on = selected.contains(full);
            TextView mark = line(on ? "✓" : "○", 18, on ? Theme.accent : Theme.textFaint, false);
            mark.setGravity(Gravity.CENTER);
            top.addView(mark, new LinearLayout.LayoutParams(dp(28), dp(28)));
        } else {
            top.addView(tagChip(kindLabel(kind), kindColor(kind)));
        }
        card.addView(top);

        if (r != null && r.length > 0) {
            card.addView(line(statusText(r), 12.5f, statusColor(r[0]), false));
            if (r.length > 4 && r[4] != null && r[4].length() > 0) {
                card.addView(line(r[4], 11, Theme.textFaint, false));
            }
        } else {
            card.addView(line(selected.contains(full) ? "已选，刷新后参与对比" : "未选",
                    12, Theme.textFaint, false));
        }

        if (tab == TAB_UPDATE) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(Theme.GAP_10), 0, 0);

            if (r != null && "ahead".equals(r[0])) {
                boolean running = full.equals(busyRepo);
                TextView go = pill(running ? "更新中…" : "快进更新", true,
                        () -> confirmUpdate(repo, branch, full));
                row.addView(go);
                row.addView(gap());
            }
            if (r != null && "error".equals(r[0])) {
                row.addView(pill("重试", false, () -> retryOne(repo)));
                row.addView(gap());
            }
            row.addView(pill(busyRepo.equals(full) && busy ? "派发中…" : "打包", false,
                    () -> doBuild(repo, kind)));
            row.addView(gap());
            final String url = r != null && r.length > 3 && r[3].length() > 0
                    ? r[3] : "https://github.com/" + full;
            row.addView(pill("对比", false, () -> open(url)));
            final String goUrl = buildLinks.get(full);
            if (goUrl != null && goUrl.length() > 0) {
                row.addView(gap());
                row.addView(pill("前往", false, () -> open(goUrl)));
            }
            card.addView(row);
        } else {
            card.setOnClickListener(v -> {
                if (!selected.add(full)) selected.remove(full);
                saveSelection();
                renderList();
            });
            card.setOnLongClickListener(v -> {
                open("https://github.com/" + full);
                return true;
            });
        }
        return card;
    }

    private View gap() {
        View view = new View(act);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(8), 1));
        return view;
    }

    private View badge(String full, String kind) {
        TextView view = new TextView(act);
        String name = shortName(full);
        view.setText(name.length() > 0 ? name.substring(0, 1).toUpperCase(Locale.ROOT) : "?");
        view.setTextSize(Theme.size(15f));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        int color = kindColor(kind);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setBackground(round(withAlpha(color, 0x22), 18, withAlpha(color, 0x55)));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        return view;
    }

    private TextView tagChip(String label, int color) {
        TextView view = new TextView(act);
        view.setText(label);
        view.setTextSize(Theme.size(10.5f));
        view.setTextColor(color);
        view.setPadding(dp(Theme.GAP_8), dp(3), dp(Theme.GAP_8), dp(3));
        view.setBackground(round(withAlpha(color, 0x1A), 8, withAlpha(color, 0x44)));
        return view;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private String statusText(String[] r) {
        String status = r[0];
        if ("ahead".equals(status)) return "落后上游 " + r[1] + " 个提交 · 可快进";
        if ("diverged".equals(status)) return "已分叉 · 落后 " + r[1] + " / 领先 " + r[2];
        if ("upstream_rewritten".equals(status)) return "上游重写了历史 · 需要手动处理";
        if ("behind".equals(status)) return "领先上游 " + r[2] + " 个提交（上游没新提交）";
        if ("identical".equals(status)) return "已是最新";
        if ("unknown".equals(status)) return "上游未解析";
        if ("error".equals(status)) return "对比失败";
        return status;
    }

    private int statusColor(String status) {
        if ("ahead".equals(status)) return Theme.danger;
        if ("diverged".equals(status) || "upstream_rewritten".equals(status)) return Theme.warn;
        if ("behind".equals(status) || "identical".equals(status)) return Theme.good;
        return Theme.textSecondary;
    }

    private View emptyCard(String message) {
        LinearLayout card = card();
        TextView view = line(message, 12.5f, Theme.textSecondary, false);
        view.setLineSpacing(dp(3), 1f);
        card.addView(view);
        return card;
    }

    // ------------------------------------------------------------ 清单

    private void renderTargets() {
        if (targetsRaw == null && targetsErr == null && !targetsLoading) {
            loadTargets();
            return;
        }
        content.removeAllViews();
        if (targetsRaw == null) {
            content.addView(emptyCard(targetsLoading
                    ? "正在读取 release-targets.json…"
                    : "读不到 release-targets.json。" + (targetsErr == null ? "" : "\n" + targetsErr)));
            return;
        }
        JSONArray items = null;
        try {
            items = new JSONObject(targetsRaw).optJSONArray("targets");
        } catch (Throwable error) {
            content.addView(emptyCard("release-targets.json 解析失败：" + messageOf(error)));
            return;
        }
        if (items == null) {
            content.addView(emptyCard("release-targets.json 里没有 targets 数组。"));
            return;
        }

        LinearLayout note = new LinearLayout(act);
        note.setOrientation(LinearLayout.VERTICAL);
        note.setBackgroundResource(R.drawable.bg_box);
        note.setPadding(dp(Theme.GAP_12), dp(Theme.GAP_10), dp(Theme.GAP_12), dp(Theme.GAP_10));
        TextView line1 = line("打包流水线照这份清单给 fork 出 Release：哪些仓库、什么类型、哪个分支，"
                + "都写在 G-Update 仓库 main 分支的 release-targets.json 里。手机端只读。", 11.5f,
                Theme.textSecondary, false);
        line1.setLineSpacing(dp(3), 1f);
        note.addView(line1);
        TextView line2 = line("和「仓库」页的勾选不重复：勾选只决定这台手机对比谁，不会写回仓库。",
                11.5f, Theme.textFaint, false);
        line2.setLineSpacing(dp(3), 1f);
        line2.setPadding(0, dp(Theme.GAP_4), 0, 0);
        note.addView(line2);
        LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteParams.bottomMargin = dp(10);
        content.addView(note, noteParams);

        List<JSONObject> ordered = sortedTargets(items);
        int shown = 0;
        for (JSONObject target : ordered) {
            if (kindFilter >= 0 && kindIndex(target.optString("kind")) != kindFilter) continue;
            content.addView(targetCard(target));
            shown++;
        }
        if (shown == 0) content.addView(emptyCard("这个类型下没有目标。"));
    }

    private View targetCard(final JSONObject target) {
        final String repo = target.optString("repo");
        String kind = target.optString("kind");
        String branch = target.optString("branch", "main");

        LinearLayout card = card();
        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(badge(repo, kind));

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(line(repo, 14.5f, Theme.textPrimary, true));
        col.addView(line("分支 " + branch, 11, Theme.textFaint, false));
        LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colParams.leftMargin = dp(10);
        top.addView(col, colParams);
        top.addView(tagChip(kindLabel(kind), kindColor(kind)));
        card.addView(top);

        card.setOnClickListener(v -> {
            if (repo.length() > 0) open("https://github.com/" + repo);
        });
        return card;
    }

    private void loadTargets() {
        if (targetsLoading) return;
        targetsLoading = true;
        targetsErr = null;
        if (tab == TAB_TARGETS) renderTargets();
        new Thread(() -> {
            String body = null;
            String lastError = null;
            for (String mirror : MIRRORS) {
                try {
                    body = fetch(mirror + "release-targets.json", 6000, 10000);
                    if (body != null && body.trim().length() > 0) break;
                } catch (Throwable error) {
                    lastError = messageOf(error);
                }
            }
            final String raw = body;
            final String error = lastError;
            ui(() -> {
                targetsLoading = false;
                targetsRaw = raw;
                targetsErr = raw == null
                        ? ("镜像全部失败：" + (error == null ? "超时" : error))
                        : null;
                if (tab == TAB_TARGETS) renderTargets();
            });
        }).start();
    }

    private List<JSONObject> sortedTargets(JSONArray items) {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) out.add(item);
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int result;
                if (sortTargets == 1) {
                    result = a.optString("repo").compareToIgnoreCase(b.optString("repo"));
                } else if (sortTargets == 2) {
                    result = a.optString("branch", "main")
                            .compareToIgnoreCase(b.optString("branch", "main"));
                } else {
                    result = kindLabel(a.optString("kind"))
                            .compareTo(kindLabel(b.optString("kind")));
                }
                if (result == 0) {
                    result = a.optString("repo").compareToIgnoreCase(b.optString("repo"));
                }
                return sortAsc ? result : -result;
            }
        });
        return out;
    }

    // ------------------------------------------------------------ 刷新 / 更新 / 打包

    private void refreshAll() {
        recoverStaleRun();
        if (busy) {
            toast("正在跑，等这次跑完");
            return;
        }
        if (token().isEmpty()) {
            if (pullHint != null) pullHint.setVisibility(View.GONE);
            openToken();
            return;
        }
        busy = true;
        // 和「软件更新」页一样：不论下拉还是点刷新，都挂一条「正在刷新…」到跑完。
        setPullLabel(R.string.pull_loading);
        pullHint.setY(toolbar.getBottom());
        pullHint.setVisibility(View.VISIBLE);
        actionMsg = "";
        lastError = "";
        cancelRequested = false;
        busySince = System.currentTimeMillis();
        progressAt = busySince;
        pendingKick = false;
        rateLimitedRun = false;
        final int gen = ++runGen;
        setHint("正在读取账号…", Theme.textSecondary);
        render();
        // 前台服务保命：切到后台会被系统冻住，socket 停摆，这一跑就卡在半路。
        CheckService.start(act, "Fork 跟进", selected.size());
        armWatchdog(gen);

        new Thread(() -> {
            try {
            Map<String, String[]> fresh =
                    new java.util.concurrent.ConcurrentHashMap<>();
            runPartial = fresh;
            String failure = null;
            try {
                JSONObject me = new JSONObject(api("/user"));
                login = me.optString("login", "");
                scopes = ForkApi.scopes(token());
            } catch (Throwable error) {
                failure = apiError(error);
            }
            if (failure == null) {
                try {
                    JSONArray array = new JSONArray();
                    for (int page = 1; page <= 4; page++) {
                        String body = api("/user/repos?per_page=100&affiliation=owner"
                                + "&sort=updated&page=" + page);
                        JSONArray pageArray = new JSONArray(body);
                        for (int i = 0; i < pageArray.length(); i++) {
                            JSONObject item = pageArray.optJSONObject(i);
                            if (item != null && item.optBoolean("fork", false)) array.put(item);
                        }
                        if (pageArray.length() < 100) break;
                    }
                    forks = array;
                    prefs.edit().putString("forks", array.toString()).apply();
                    if (!prefs.getBoolean("selectedReady", false)) {
                        selected.clear();
                        for (int i = 0; i < array.length(); i++) {
                            JSONObject item = array.optJSONObject(i);
                            if (item != null) selected.add(item.optString("full_name"));
                        }
                        saveSelection();
                    }
                } catch (Throwable error) {
                    if (forks == null) failure = apiError(error);
                }
            }

            if (failure == null && forks != null) {
                List<JSONObject> todo = selectedForks();
                // 检测期间先不清屏：列表继续画上一次的结论，等这一轮跑完再整体替换，
                // 中途不会出现「所有仓库都变成未知」的空档。
                ForkNotify.progress(act, 0, todo.size(), 0, null);

                for (JSONObject repo : todo) {
                    String full = repo.optString("full_name");
                    String branch = repo.optString("default_branch", "main");
                    // 类型是几乎不变的东西（模块 / HA / APK）：缓存里有就不再花一次请求去探。
                    // 二十来条 fork 每轮省下一半请求，额度和耗时都直接受益。
                    String kind = kinds.get(full);
                    if (kind == null || kind.isEmpty()) {
                        // 额度已经见底就不要再探了，整轮收手，剩下的留到下次。
                        if (GhClient.exhausted()) {
                            rateLimitedRun = true;
                            break;
                        }
                        kind = detectKind(full, branch);
                        if (kind.length() > 0) kinds.put(full, kind);
                    }
                    // 这一段是串行的、一条一次请求，二十来条能走半分钟：也算「有进展」，
                    // 不然切回前台会误判成被打断。
                    progressAt = System.currentTimeMillis();
                }
                saveKinds();

                // 一条仓库就是一次 compare 请求，串行跑九条要九次 RTT。改成 4 路并发，
                // 每条只在拿结果时碰一次共享 map，顺序无所谓，进度条按完成数走。
                final int total = todo.size();
                final java.util.concurrent.atomic.AtomicInteger finished =
                        new java.util.concurrent.atomic.AtomicInteger();
                java.util.concurrent.ExecutorService pool =
                        java.util.concurrent.Executors.newFixedThreadPool(4);
                for (JSONObject repo : todo) {
                    final JSONObject target = repo;
                    if (GhClient.exhausted()) {
                        // 额度见底：不再逐条撞 403，剩下的统一记成「限流」。
                        rateLimitedRun = true;
                        fresh.put(target.optString("full_name"),
                                new String[]{"error", "0", "0", "", "GitHub 限流，额度恢复后重试"});
                        finished.incrementAndGet();
                        continue;
                    }
                    pool.execute(() -> {
                        // A newer run (or the page being torn down) makes this work pointless.
                        if (gen != runGen || cancelRequested || !busy) return;
                        final String full = target.optString("full_name");
                        String[] result;
                        try {
                            result = compare(target);
                        } catch (Throwable error) {
                            result = new String[]{"error", "0", "0", "", apiError(error)};
                        }
                        fresh.put(full, result);
                        final int current = finished.incrementAndGet();
                        ui(() -> {
                            // 这一跑已经收尾（超时闹钟先响过了）就什么都不做：
                            // 否则会把「正在对比 24/25」和 96% 的通知重新贴回界面，看起来像卡死。
                            if (gen != runGen || !busy) return;
                            progressAt = System.currentTimeMillis();
                            setHint("正在对比 " + current + "/" + total + "：" + full,
                                    Theme.textSecondary);
                            ForkNotify.progress(act, current, total, aheadCount(),
                                    current + "/" + total + " · " + shortName(full));
                        });
                    });
                }
                pool.shutdown();
                boolean drained;
                try {
                    drained = pool.awaitTermination(120, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    drained = false;
                }
                if (!drained) {
                    // 120 秒还没全部回来：不等了。没结果的按「对比超时」记一笔，
                    // 分母补齐才不会永远停在 96%；线程池直接打断，别留下挂着的连接。
                    Crash.note(act, "fork compare timeout " + fresh.size() + "/" + total);
                    pool.shutdownNow();
                    for (JSONObject repo : todo) {
                        String full = repo.optString("full_name");
                        if (!fresh.containsKey(full)) {
                            fresh.put(full, new String[]{"error", "0", "0",
                                    "https://github.com/" + full,
                                    "对比超时（GitHub 这次没回），点刷新重试", "0"});
                        }
                    }
                }
                prefs.edit().putString("forks", forks.toString()).apply();
            }

            final String error = failure;
            final boolean cancelled = cancelRequested;
            if (gen != runGen) return;
            ui(() -> {
                busy = false;
                busySince = 0;
                cancelRequested = false;
                // 前台服务的引用不在这里放：那一份由跑这条链的线程在 finally 里还，
                // 界面这层管不管得上都不影响服务计数。
                if (cancelled) {
                    // 取消也保留了已经比完的那部分：不更新时间戳，但状态不再是「刷新中」。
                    results.putAll(fresh);
                    saveResults();
                    actionMsg = act.getString(R.string.state_cancelled) + " · 已比 " + fresh.size()
                            + "/" + selected.size();
                    lastError = "";
                    ForkNotify.cancel(act);
                    runPartial = null;
                    render();
                    return;
                }
                if (error != null) {
                    lastError = error;
                    setHint(error, Theme.danger);
                } else {
                    actionMsg = "";
                    results.clear();
                    results.putAll(fresh);
                    saveResults();
                    lastAt = System.currentTimeMillis();
                    prefs.edit().putLong("lastAt", lastAt).apply();
                    lastError = "";
                    actionMsg = rateLimitedRun
                            ? "GitHub 限流，已比完的先留着，额度恢复后点刷新继续"
                            : "更新于 " + new SimpleDateFormat("HH:mm", Locale.CHINA)
                            .format(new Date());
                    setHint(actionMsg, rateLimitedRun ? Theme.danger : Theme.textSecondary);
                    finishNotify();
                }
                runPartial = null;
                render();
                // 跑着的时候又被要求刷一次（顶栏那一枚两页一起刷）：这一轮刚收尾，把排队的那次接上。
                if (pendingKick) {
                    pendingKick = false;
                    new Handler(Looper.getMainLooper()).postDelayed(ForkPane.this::refreshAll, 300L);
                }
            });
            } finally {
                // 每一轮只释放自己那一份前台服务引用。收尾走没走到界面都无所谓，
                // 这里必还一次——否则引用计数会漂移：要么服务提前停（后台被冻住、跑一半没了），
                // 要么永远不停（一直在通知栏挂着，耗电）。
                CheckService.stop(act);
            }
        }).start();
    }

    /**
     * 这一跑的兜底闹钟：最多 {@link #RUN_BUDGET_MS}，到点还在跑就按超时收尾。
     *
     * <p>卡住有两种形态，界面上都表现成「正在对比 N/N」不动：一种是把 compare 挂住超过
     * {@code awaitTermination} 的等待，池子撒手后那 4 条工作线程还活着，稍后又按旧数字把进度和
     * 通知重发一遍；另一种是这条汇总线程中途抛异常悄悄结束，{@code busy} 再没人复位，前台服务
     * 也不收。闹钟到点统一 reset 并说明原因，不让界面和通知停在 96% 上。
     */
    private void armWatchdog(final int gen) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (gen != runGen || !busy) return;
            Crash.note(act, "fork run timeout");
            busy = false;
            busySince = 0;
            cancelRequested = false;
            // 服务引用留给跑这条链的线程去还：这里如果也 stop 一次，两边的计数就错位了。
            ForkNotify.cancel(act);
            lastError = "";
            // 已经比完的那几条照实用上，剩下的保持上一次的结论——总比整轮丢掉强。
            Map<String, String[]> partial = runPartial;
            if (partial != null && !partial.isEmpty()) {
                results.putAll(partial);
                saveResults();
            }
            setHint("这轮对比超时，已收尾；点刷新重跑没比完的那几条", Theme.danger);
            render();
        }, RUN_BUDGET_MS);
    }

    // ------------------------------------------------------------ 前台回来后的自愈

    /**
     * 切回前台时由 {@code MainActivity.onResume()} 调：后台被打断的那一轮要自己接上。
     *
     * <p>以前这里只有「点刷新重来」一条路：切到后台时系统一旦把进程冻住（前台服务没占住、
     * 或服务被系统收掉），Fork 这一轮的 socket 停摆、界面也收不到回调，看起来就是「排着队
     * 一直不动」；而「软件更新」那页每次请求各自推进，停一下也能续。现在回前台先看两件事：
     * 还在跑但很久没进展，就作废重跑；有个「想跑但当时跑不了」的请求，就补上。
     */
    void onForeground() {
        long now = System.currentTimeMillis();
        if (busy) {
            if (now - progressAt < STALL_MS) return;
            abandonRun("上次对比在后台被打断，已自动重跑");
            toast("上次对比在后台被打断，已自动重跑");
            if (!token().isEmpty()) refreshAll();
            return;
        }
        if (pendingKick && !token().isEmpty()) {
            pendingKick = false;
            refreshAll();
        }
    }

    /**
     * 作废当前这一轮，但不碰前台服务：那一份由跑这条链的线程在 finally 里还。
     * 代号一加，旧线程回来时写不进界面，也不会盖掉新一轮的状态。
     */
    private void abandonRun(String reason) {
        Crash.note(act, "fork run abandoned: " + reason);
        runGen++;
        busy = false;
        busySince = 0;
        progressAt = 0;
        cancelRequested = false;
        runPartial = null;
        lastError = "";
        actionMsg = reason;
        ForkNotify.cancel(act);
        render();
    }

    private void finishNotify() {
        int updates = 0, failed = 0, total = 0;
        for (Map.Entry<String, String[]> entry : results.entrySet()) {
            String[] r = entry.getValue();
            total++;
            if (r == null || r.length == 0) {
                failed++;
                continue;
            }
            if ("ahead".equals(r[0])) updates++;
            else if ("error".equals(r[0]) || "unknown".equals(r[0])) failed++;
        }
        ForkNotify.finish(act, total, updates, failed);
    }

    private int aheadCount() {
        int count = 0;
        for (String[] r : results.values()) {
            if (r != null && r.length > 0 && "ahead".equals(r[0])) count++;
        }
        return count;
    }

    private List<JSONObject> selectedForks() {
        List<JSONObject> out = new ArrayList<>();
        if (forks == null) return out;
        for (int i = 0; i < forks.length(); i++) {
            JSONObject item = forks.optJSONObject(i);
            if (item != null && selected.contains(item.optString("full_name"))) out.add(item);
        }
        return out;
    }

    private void confirmUpdate(final JSONObject repo, final String branch, final String full) {
        String[] r = results.get(full);
        String scale = "";
        if (r != null && r.length > 5) {
            int commits = toInt(r[1]);
            int files = toInt(r[5]);
            if (commits > 0) {
                scale = "上游领先 " + commits + " 个提交"
                        + (files > 0 ? "、涉及 " + files + " 个文件" : "") + "。\n\n";
            }
        }
        Ui.confirm(act, "快进更新 " + full,
                scale + "会用上游最新提交快进你的 " + branch + " 分支。\n\n"
                        + "这条只在「上游有新提交、你本地没改动」时出现，不会覆盖你的提交。\n"
                        + "更新完可以直接点「打包」出包。",
                () -> doUpdate(repo, branch, full));
    }

    private void doUpdate(final JSONObject repo, final String branch, final String full) {
        busy = true;
        busySince = System.currentTimeMillis();
        busyRepo = full;
        actionMsg = full + " 正在快进…";
        CheckService.start(act, "Fork 快进", 1);
        renderList();
        new Thread(() -> {
            String message;
            try {
                JSONObject body = new JSONObject();
                body.put("branch", branch);
                String response = apiCall("POST", "/repos/" + full + "/merge-upstream",
                        body.toString());
                String type = pick(response, "\"merge_type\":\"");
                message = type.length() > 0 ? "已更新（" + type + "）" : "已更新";
                try {
                    results.put(full, compare(repo));
                    saveResults();
                } catch (Throwable ignored) {
                }
            } catch (Throwable error) {
                message = "更新失败：" + apiError(error);
            }
            final String result = message;
            ui(() -> {
                busy = false;
                busySince = 0;
                CheckService.stop(act);
                busyRepo = "";
                actionMsg = full + " " + result;
                render();
                if (!ForkNotify.result(act, "快进完成", full + " " + result)) toast(result);
            });
        }).start();
    }

    private void updateAll() {
        if (busy) {
            toast("正在跑，等这次跑完");
            return;
        }
        List<JSONObject> todo = new ArrayList<>();
        for (JSONObject repo : selectedForks()) {
            String[] r = results.get(repo.optString("full_name"));
            if (r != null && "ahead".equals(r[0])) todo.add(repo);
        }
        if (todo.isEmpty()) {
            toast("没有可快进的仓库");
            return;
        }
        Ui.confirm(act, "一键快进 " + todo.size() + " 个仓库",
                "只处理「落后上游、你本地没改动」的仓库，逐个快进。\n\n"
                        + "已分叉、上游重写历史、双方都有改动的那几个不会动，需要你手动核实。",
                () -> doUpdateAll(todo));
    }

    private void doUpdateAll(final List<JSONObject> list) {
        busy = true;
        busySince = System.currentTimeMillis();
        actionMsg = "正在批量快进…";
        CheckService.start(act, "Fork 快进", list.size());
        renderList();
        new Thread(() -> {
            int ok = 0, fail = 0, done = 0;
            List<JSONObject> doneRepos = new ArrayList<>();
            for (JSONObject repo : list) {
                done++;
                final String full = repo.optString("full_name");
                final int current = done;
                ui(() -> setHint("快进 " + current + "/" + list.size() + "：" + full,
                        Theme.textSecondary));
                try {
                    JSONObject body = new JSONObject();
                    body.put("branch", repo.optString("default_branch", "main"));
                    apiCall("POST", "/repos/" + full + "/merge-upstream", body.toString());
                    ok++;
                } catch (Throwable error) {
                    fail++;
                }
                // 不在这里逐个 compare：快进本身必须一条一条走，但复查可以等全部合完再并发，
                // 批量快进九个仓库就少掉八次串行 RTT 的等待。
                doneRepos.add(repo);
            }
            // 复查和刷新页同一个套路：4 路并发，每条只碰一次共享 map。
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(4);
            for (JSONObject repo : doneRepos) {
                final JSONObject target = repo;
                pool.execute(() -> {
                    try {
                        results.put(target.optString("full_name"), compare(target));
                        saveResults();
                    } catch (Throwable ignored) {
                    }
                });
            }
            pool.shutdown();
            try {
                pool.awaitTermination(120, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            final int success = ok, failed = fail;
            ui(() -> {
                busy = false;
                busySince = 0;
                CheckService.stop(act);
                actionMsg = "快进完成：成功 " + success + (failed > 0 ? "，失败 " + failed : "");
                render();
                if (!ForkNotify.result(act, "批量快进完成", actionMsg)) toast(actionMsg);
            });
        }).start();
    }

    private void doBuild(final JSONObject repo, String kindIn) {
        final String full = repo.optString("full_name");
        String name = repo.optString("name");
        if (name.length() == 0 && full.indexOf('/') > 0) name = full.substring(full.indexOf('/') + 1);
        final String target = name;
        final String kind = kindIn;
        busy = true;
        busySince = System.currentTimeMillis();
        busyRepo = full;
        actionMsg = full + " 正在派发打包…";
        renderList();
        CheckService.start(act, "Fork 打包", 1);
        new Thread(() -> {
            String message;
            try {
                boolean android = "android".equals(kind);
                if (kind == null || kind.length() == 0) {
                    android = "android".equals(detectKind(full, repo.optString("default_branch", "main")));
                }
                JSONObject inputs = new JSONObject();
                String workflow;
                if (android) {
                    workflow = "build-android.yml";
                    inputs.put("repos", target);
                } else {
                    workflow = "release-forks.yml";
                    inputs.put("only", target);
                }
                JSONObject body = new JSONObject();
                body.put("ref", "main");
                body.put("inputs", inputs);
                apiCall("POST", "/repos/" + hub + "/actions/workflows/" + workflow + "/dispatches",
                        body.toString());
                message = "已派发" + (android ? " APK 构建" : " 打包发布")
                        + "，流水线跑完在对应 fork 的 Release 里";
                // 找到运行页只记下来，派发后不再自动跳走：要不要去看，交给卡片上的「前往」。
                final String runUrl = waitRun(workflow);
                if (runUrl.length() > 0) {
                    buildLinks.put(full, runUrl);
                    saveBuildLinks();
                }
            } catch (Throwable error) {
                message = "派发失败：" + apiError(error);
            }
            final String result = message;
            final boolean ok = result.startsWith("已派发");
            ui(() -> {
                busy = false;
                busySince = 0;
                CheckService.stop(act);
                busyRepo = "";
                actionMsg = full + " " + result;
                render();
                queueBuildResult(full, ok, result);
            });
        }).start();
    }

    /**
     * 攒一小批再发：连着派发几个项目时，结果在 1.2 秒窗口里合并成同一条岛。
     * 岛本身走 {@link ForkNotify} 的固定 id，合并后不会一条项目一个岛。
     */
    private void queueBuildResult(String full, boolean ok, String result) {
        pendingBuilds.add(new String[]{full, ok ? "1" : "0", result});
        if (buildFlush == null) {
            buildFlush = this::flushBuilds;
            buildHandler.postDelayed(buildFlush, 1200);
        }
    }

    private void flushBuilds() {
        buildFlush = null;
        if (pendingBuilds.isEmpty()) return;
        List<String[]> batch = new ArrayList<>(pendingBuilds);
        pendingBuilds.clear();

        int success = 0;
        int failed = 0;
        String firstError = "";
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < batch.size(); i++) {
            String[] item = batch.get(i);
            boolean good = "1".equals(item[1]);
            if (good) {
                success++;
            } else {
                failed++;
                if (firstError.length() == 0) firstError = item[2];
            }
            if (i < 3) {
                if (names.length() > 0) names.append('、');
                names.append(shortName(item[0]));
            }
        }
        String title;
        String detail;
        if (batch.size() == 1) {
            title = failed > 0 ? "打包派发失败" : "打包已派发";
            detail = failed > 0 ? firstError
                    : shortName(batch.get(0)[0]) + " 已派发，跑完在对应 fork 的 Release 里";
        } else {
            title = batch.size() + " 个项目打包：" + success + " 成功"
                    + (failed > 0 ? "，" + failed + " 失败" : "");
            detail = names.toString() + (batch.size() > 3 ? " 等 " + batch.size() + " 个" : "");
        }
        if (!ForkNotify.result(act, title, detail)) toast(detail);
    }

    private void loadBuildLinks() {
        String raw = prefs.getString("buildLinks", "");
        if (raw.length() == 0) return;
        try {
            JSONObject saved = new JSONObject(raw);
            JSONArray names = saved.names();
            if (names == null) return;
            for (int i = 0; i < names.length(); i++) {
                String key = names.optString(i);
                String value = saved.optString(key, "");
                if (key.length() > 0 && value.length() > 0) buildLinks.put(key, value);
            }
        } catch (Throwable ignored) {
        }
    }

    private void saveBuildLinks() {
        try {
            JSONObject out = new JSONObject();
            for (Map.Entry<String, String> entry : buildLinks.entrySet()) {
                out.put(entry.getKey(), entry.getValue());
            }
            prefs.edit().putString("buildLinks", out.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 派发后找这次运行（最多等 90 秒），拿到就返回运行页地址。 */
    private String waitRun(String workflow) {
        for (int i = 0; i < 15; i++) {
            try {
                Thread.sleep(6000);
            } catch (InterruptedException error) {
                return "";
            }
            if (cancelRequested) return "";
            try {
                String body = api("/repos/" + hub + "/actions/runs?per_page=5");
                JSONArray runs = new JSONObject(body).optJSONArray("workflow_runs");
                if (runs == null) continue;
                for (int k = 0; k < runs.length(); k++) {
                    JSONObject run = runs.optJSONObject(k);
                    if (run == null) continue;
                    if (run.optString("path", "").indexOf(workflow) < 0) continue;
                    String url = run.optString("html_url", "");
                    if (url.length() > 0) return url;
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    // ------------------------------------------------------------ 菜单

    /**
     * 设置页里「Fork 跟进」这一组。原来这页 ⋯ 菜单里的动作全摆进去，点之前先切回本页，
     * 因为刷新、快进的进度和结果都长在这一页上，停在设置页看不见。
     */
    void buildSettingsRows(LinearLayout body) {
        // 刷新和快进本来就在 Fork 页顶上，这里再放一遍等于让人点两次同一件事，
        // 设置页只留「只能在设置里改」的东西：排序、Hub、体检。
        main.addSheetRowText(body, R.drawable.ic_filter, "排序",
                (tab == TAB_TARGETS
                        ? new String[]{"按类型", "按名称", "按分支"}[sortTargets]
                        : "内置顺序 · 按" + (sortRepos == 1 ? "类型" : "名称"))
                        + (sortAsc ? " 正序" : " 倒序"), v -> {
                    main.setPage(1);
                    showSortSheet(tab == TAB_TARGETS);
                });
        main.addSheetRowText(body, R.drawable.ic_swap, "Hub 仓库", hub, v -> editHub());
        main.addSheetRowText(body, R.drawable.ic_check, "权限体检",
                "通知 / 超级岛 / token scope", v -> showCheckup());
    }

    /** Token 只有一份，输入界面就是「软件更新」里那个面板，这里只负责跳过去。 */
    private void openToken() {
        main.closeSheet();
        main.showFetchSheet();
    }

    private View tokenCard() {
        LinearLayout card = card();
        card.addView(line("还没填 GitHub Token", 15, Theme.textPrimary, true));
        TextView body = line("两个页面共用同一份 token：在「软件更新」的菜单 → GitHub Token 里填一次，"
                + "这里刷新时直接用。", 12, Theme.textSecondary, false);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, dp(Theme.GAP_4), 0, dp(Theme.GAP_10));
        card.addView(body);
        card.addView(pill("去填写 Token", true, this::openToken));
        return card;
    }

    /** 主界面把 token 存好之后回这里：重新拉一遍。 */
    void onTokenChanged() {
        autoTried = false;
        results.clear();
        render();
        if (!token().isEmpty()) refreshAll();
    }

    private void editHub() {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);

        TextView explain = line("派发打包和查运行状态都在这个仓库上，要能跑 workflow。",
                12, Theme.textSecondary, false);
        explain.setPadding(0, dp(Theme.GAP_2), 0, dp(Theme.GAP_10));
        body.addView(explain);

        final EditText field = new EditText(act);
        field.setText(hub);
        field.setSingleLine(true);
        field.setTextSize(Theme.size(13f));
        field.setTextColor(Theme.textPrimary);
        field.setBackgroundResource(R.drawable.bg_box);
        field.setPadding(dp(Theme.GAP_12), dp(Theme.GAP_10), dp(Theme.GAP_12), dp(Theme.GAP_10));
        body.addView(field);

        body.addView(main.choiceRow("保存", false, v -> {
            String trimmed = field.getText().toString().trim();
            if (trimmed.indexOf('/') <= 0) {
                toast("要写成 owner/repo");
                return;
            }
            hub = trimmed;
            prefs.edit().putString("hub", hub).apply();
            main.closeSheet();
            render();
        }));
        main.showSheetText("Hub 仓库", body, false, null);
    }

    private void showCheckup() {
        StringBuilder sb = new StringBuilder();
        sb.append("账号：").append(login.length() > 0 ? "@" + login : "还没读取，先刷新一次").append('\n');
        sb.append("Token scope：").append(scopes.length() > 0 ? scopes
                : "读不到（fine-grained token 没有这个头）").append('\n');
        sb.append("剩余额度：").append(rateLeft >= 0 ? rateLeft + " 次/小时" : "未知").append('\n');
        sb.append("Hub 仓库：").append(hub).append('\n');
        sb.append("超级岛：").append(ForkNotify.capabilitySummary(act)).append('\n');
        sb.append("通知权限：").append(notifyAllowed() ? "已授权" : "未授权，去系统设置里打开").append('\n');
        sb.append('\n').append("快进要 repo + workflow 写权限；只有 public_repo 会 403。");

        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView text = line(sb.toString(), 12.5f, Theme.textSecondary, false);
        text.setLineSpacing(dp(4), 1f);
        text.setBackgroundResource(R.drawable.bg_box);
        text.setPadding(dp(Theme.GAP_14), dp(Theme.GAP_12), dp(Theme.GAP_14), dp(Theme.GAP_12));
        body.addView(text);
        main.showSheetText("权限体检", body, false, null);
    }

    private boolean notifyAllowed() {
        try {
            return android.os.Build.VERSION.SDK_INT < 33
                    || act.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable error) {
            return false;
        }
    }

    // ------------------------------------------------------------ GitHub 调用

    private String token() {
        String value = TrackStore.token(act);
        return value == null ? "" : value.trim();
    }

    private String api(String path) throws Exception {
        return apiRaw(path, 0);
    }

    private String apiRaw(String path, int capBytes) throws Exception {
        return ForkApi.raw(token(), path, capBytes, left -> rateLeft = left);
    }

    private String apiCall(String method, String path, String payload) throws Exception {
        return ForkApi.call(token(), method, path, payload, left -> rateLeft = left);
    }

    private String apiError(Throwable error) {
        String base = GhClient.describe(error);
        String message = messageOf(error);
        // 403 在 Fork 页最常见的是 scope 不够，把当前 token 的 scope 一起摊出来，省一次排查。
        if (message.indexOf("403") >= 0 && scopes.length() > 0) {
            return base + " · 当前 scope：" + scopes;
        }
        return base;
    }

    /** 看仓库根目录判断类型：module.prop→面具模块，custom_components→HA，Gradle+app→APK，其余→其他。 */
    private String detectKind(String full, String branch) {
        try {
            String body = api("/repos/" + full + "/contents/?ref=" + branch);
            Set<String> names = new HashSet<>();
            JSONArray array = new JSONArray(body);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item != null) names.add(item.optString("name"));
            }
            if (names.contains("module.prop")) return "module";
            if (names.contains("custom_components")) return "ha-integration";
            boolean gradle = names.contains("settings.gradle") || names.contains("settings.gradle.kts")
                    || names.contains("gradlew") || names.contains("build.gradle")
                    || names.contains("build.gradle.kts");
            if (gradle && names.contains("app")) return "android";
            return "other";
        } catch (Throwable error) {
            return "";
        }
    }

    private String[] compare(JSONObject repo) throws Exception {
        String full = repo.optString("full_name");
        String branch = repo.optString("default_branch", "main");

        String[] upstream = resolveUpstream(repo);
        if (upstream == null) {
            return new String[]{"unknown", "0", "0", "https://github.com/" + full,
                    "拿不到上游仓库（可能已删除或转私有）", "0"};
        }
        String basehead = branch + "..." + owner(upstream[0]) + ":" + upstream[1];
        String url = "https://github.com/" + full + "/compare/" + basehead;
        String body = null;
        String firstError = null;
        try {
            body = apiRaw("/repos/" + full + "/compare/" + basehead, 262144);
        } catch (Throwable error) {
            firstError = apiError(error);
        }
        if (body == null) {
            String alternative = branch + "..." + owner(upstream[0]) + ":" + branch;
            if (!alternative.equals(basehead)) {
                try {
                    body = apiRaw("/repos/" + full + "/compare/" + alternative, 262144);
                    url = "https://github.com/" + full + "/compare/" + alternative;
                } catch (Throwable ignored) {
                }
            }
        }
        if (body == null) {
            return new String[]{"error", "0", "0", url,
                    firstError == null ? "对比失败" : firstError, "0"};
        }
        String status = pick(body, "\"status\":\"");
        if (status.length() == 0) {
            return new String[]{"error", "0", "0", url, "返回内容看不懂", "0"};
        }
        int ahead = pickInt(body, "\"ahead_by\":");
        int behind = pickInt(body, "\"behind_by\":");
        return new String[]{status, String.valueOf(ahead), String.valueOf(behind), url, "",
                String.valueOf(countFiles(body))};
    }

    private String[] resolveUpstream(JSONObject repo) {
        JSONObject parent = repo.optJSONObject("parent");
        if (parent == null) parent = repo.optJSONObject("source");
        if (parent != null && parent.optString("full_name").length() > 0) {
            return new String[]{parent.optString("full_name"),
                    parent.optString("default_branch", "main")};
        }
        try {
            JSONObject one = new JSONObject(api("/repos/" + repo.optString("full_name")));
            JSONObject found = one.optJSONObject("parent");
            if (found == null) found = one.optJSONObject("source");
            if (found != null && found.optString("full_name").length() > 0) {
                try {
                    repo.put("parent", found);
                } catch (Throwable ignored) {
                }
                return new String[]{found.optString("full_name"),
                        found.optString("default_branch", "main")};
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ------------------------------------------------------------ 缓存

    private void loadCache() {
        try {
            String raw = prefs.getString("forks", "");
            if (raw != null && raw.length() > 0) forks = new JSONArray(raw);
        } catch (Throwable ignored) {
        }
        try {
            String raw = prefs.getString("kinds", "");
            if (raw != null && raw.length() > 0) {
                JSONObject object = new JSONObject(raw);
                java.util.Iterator<String> keys = object.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    kinds.put(key, object.optString(key));
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String raw = prefs.getString("results", "");
            if (raw != null && raw.length() > 0) {
                JSONObject object = new JSONObject(raw);
                java.util.Iterator<String> keys = object.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONArray row = object.optJSONArray(key);
                    if (row == null || row.length() < 4) continue;
                    String[] value = new String[row.length()];
                    for (int i = 0; i < row.length(); i++) value[i] = row.optString(i, "");
                    results.put(key, value);
                }
            }
        } catch (Throwable ignored) {
        }
        Set<String> saved = prefs.getStringSet("selected", null);
        if (saved != null) selected.addAll(saved);
        if (forks != null && !prefs.getBoolean("selectedReady", false)) {
            for (int i = 0; i < forks.length(); i++) {
                JSONObject item = forks.optJSONObject(i);
                if (item != null) selected.add(item.optString("full_name"));
            }
        }
    }

    private void saveSelection() {
        prefs.edit().putStringSet("selected", new HashSet<>(selected))
                .putBoolean("selectedReady", true).apply();
    }

    private void saveKinds() {
        try {
            JSONObject object = new JSONObject();
            for (Map.Entry<String, String> entry : kinds.entrySet()) {
                object.put(entry.getKey(), entry.getValue());
            }
            prefs.edit().putString("kinds", object.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 上一次检测的结论落盘：下次进页面先按这份画，等新一轮跑完再整体换掉。 */
    private void saveResults() {
        try {
            JSONObject object = new JSONObject();
            for (Map.Entry<String, String[]> entry : results.entrySet()) {
                String[] row = entry.getValue();
                if (row == null) continue;
                JSONArray array = new JSONArray();
                for (int i = 0; i < row.length; i++) array.put(row[i] == null ? "" : row[i]);
                object.put(entry.getKey(), array);
            }
            prefs.edit().putString("results", object.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 排序

    /**
     * 排序：状态永远是第一层（可更新 → 待核实 → 失败 → 已最新 → 未比对），
     * 「名称 / 项目类型」只在同一组里起作用，正序倒序也只作用于组内。
     */
    private List<JSONObject> sortedForks() {
        List<JSONObject> out = new ArrayList<>();
        if (forks == null) return out;
        for (int i = 0; i < forks.length(); i++) {
            JSONObject item = forks.optJSONObject(i);
            if (item != null) out.add(item);
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                int rankA = repoRank(a);
                int rankB = repoRank(b);
                if (rankA != rankB) return rankA - rankB;
                int result;
                if (sortRepos == 1) {
                    result = kindLabel(kinds.get(a.optString("full_name")))
                            .compareTo(kindLabel(kinds.get(b.optString("full_name"))));
                } else {
                    result = a.optString("full_name").compareToIgnoreCase(b.optString("full_name"));
                }
                if (result == 0) {
                    result = a.optString("full_name").compareToIgnoreCase(b.optString("full_name"));
                }
                return sortAsc ? result : -result;
            }
        });
        return out;
    }

    /**
     * 内置的底层顺序，数字越小越靠前：
     * 0 可更新（落后、本地没改动，能直接快进）
     * 1 已分叉（双方都有提交）
     * 2 上游重写了历史（落后 0 提交但要手动处理）
     * 3 待核实（上游没解析出来）
     * 4 失败（API / 对比报错）
     * 5 领先上游（上游没有新提交，只是自己走得远）
     * 6 已最新
     * 7 未比对
     */
    private int repoRank(JSONObject repo) {
        String[] r = results.get(repo.optString("full_name"));
        if (r != null && r.length > 0) {
            if ("ahead".equals(r[0])) return 0;
            if ("diverged".equals(r[0])) return 1;
            if ("upstream_rewritten".equals(r[0])) return 2;
            if ("unknown".equals(r[0])) return 3;
            if ("error".equals(r[0])) return 4;
            if ("behind".equals(r[0])) return 5;
            if ("identical".equals(r[0])) return 6;
        }
        return 7;
    }

    // ------------------------------------------------------------ 小工具

    private String shortName(String full) {
        int index = full.indexOf('/');
        return index >= 0 ? full.substring(index + 1) : full;
    }

    private static String owner(String full) {
        int index = full.indexOf('/');
        return index > 0 ? full.substring(0, index) : full;
    }

    private static String kindLabel(String kind) {
        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (value.equals("android") || value.equals("apk") || value.equals("app")) return "APK 软件";
        if (value.equals("ha") || value.equals("ha-integration") || value.equals("hacs")
                || value.equals("integration")) return "HA 集成";
        if (value.equals("module") || value.equals("magisk") || value.equals("magisk-module")) return "面具模块";
        return "其他";
    }

    private int kindColor(String kind) {
        String value = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if (value.equals("android") || value.equals("apk") || value.equals("app")) return Theme.accent;
        if (value.equals("ha") || value.equals("ha-integration") || value.equals("hacs")
                || value.equals("integration")) return Theme.good;
        if (value.equals("module") || value.equals("magisk") || value.equals("magisk-module")) return Theme.violet;
        return Theme.textSecondary;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(Theme.GAP_14), dp(Theme.GAP_12), dp(Theme.GAP_14), dp(Theme.GAP_12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(10);
        card.setLayoutParams(params);
        return card;
    }

    private TextView pill(String text, boolean primary, final Runnable click) {
        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(Theme.size(12.5f));
        view.setGravity(Gravity.CENTER);
        view.setTextColor(primary ? 0xFFFFFFFF : Theme.textPrimary);
        view.setBackground(round(primary ? Theme.accent : Theme.soft, 10,
                primary ? 0 : Theme.stroke));
        view.setPadding(dp(Theme.GAP_14), dp(Theme.GAP_8), dp(Theme.GAP_14), dp(Theme.GAP_8));
        view.setOnClickListener(v -> click.run());
        return view;
    }

    private TextView chip(String text, boolean on, final Runnable click) {
        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(Theme.size(12f));
        view.setGravity(Gravity.CENTER);
        view.setTextColor(on ? Theme.textPrimary : Theme.textSecondary);
        view.setBackground(round(on ? Theme.card : Theme.soft, 10, on ? Theme.stroke : 0));
        view.setPadding(dp(11), dp(7), dp(11), dp(7));
        view.setOnClickListener(v -> click.run());
        return view;
    }

    private TextView line(String text, float size, int color, boolean bold) {
        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(Theme.size(size));
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private GradientDrawable round(int fill, float radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) drawable.setStroke(1, strokeColor);
        return drawable;
    }

    private int dp(float value) {
        return (int) (value * act.getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String message) {
        try {
            Toast.makeText(act, message, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    private void open(String url) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable error) {
            toast("打不开链接：" + messageOf(error));
        }
    }

    private static String messageOf(Throwable error) {
        String message = error == null ? "" : error.getMessage();
        if (message == null) return error == null ? "" : error.getClass().getSimpleName();
        return message;
    }


    /** 从 JSON 原文里抠一个字符串值：key 里已经带了左引号，读到下一个引号为止。 */
    private static String pick(String source, String key) {
        if (source == null) return "";
        int index = source.indexOf(key);
        if (index < 0) return "";
        int start = index + key.length();
        int end = start;
        while (end < source.length()) {
            char c = source.charAt(end);
            if (c == '"' || c == ',' || c == '\n' || c == '}') break;
            end++;
        }
        return source.substring(start, end).trim();
    }

    private static int pickInt(String source, String key) {
        if (source == null) return 0;
        int index = source.indexOf(key);
        if (index < 0) return 0;
        int start = index + key.length();
        int end = start;
        while (end < source.length()
                && (Character.isDigit(source.charAt(end)) || source.charAt(end) == '-')) end++;
        try {
            return Integer.parseInt(source.substring(start, end));
        } catch (Throwable error) {
            return 0;
        }
    }

    private static int toInt(String value) {
        if (value == null) return 0;
        try {
            return Integer.parseInt(value.trim());
        } catch (Throwable error) {
            return 0;
        }
    }

    /** /compare 的响应里 files 数组有多少项，数 filename 出现次数就够了，不解析整个树。 */
    private static int countFiles(String body) {
        if (body == null) return 0;
        int start = body.indexOf("\"files\":");
        if (start < 0) return 0;
        int count = 0;
        int from = start;
        while (count < 400) {
            int at = body.indexOf("\"filename\":", from);
            if (at < 0) break;
            count++;
            from = at + 11;
        }
        return count;
    }

    /** 清单文件走镜像；本地直连 raw.githubusercontent.com 会超时。传输层统一交给 GhClient。 */
    private static String fetch(String url, int connectMs, int readMs) throws Exception {
        return GhClient.get(url, "", "", "text/plain", connectMs, readMs).body;
    }
}