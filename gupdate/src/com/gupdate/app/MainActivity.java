package com.gupdate.app;

import android.app.Activity;
import android.view.WindowInsets;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.inputmethod.InputMethodManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;


import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements TrackAdapter.Callback {

    private static final int REQ_PICK = 1001;
    private static final int REQ_EXPORT = 1002;
    private static final int REQ_STAR = 1003;
    private static final long MAX_IMPORT_BYTES = 64L * 1024L * 1024L;

    private static final int SORT_RECENT = 0;
    private static final int SORT_NAME = 1;
    private static final int SORT_UPDATE = 2;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_UPDATE = 1;
    private static final int FILTER_FAILED = 2;
    private static final int FILTER_PRE = 3;
    /** Channel view: everything that follows stable releases (the complement of FILTER_PRE). */
    private static final int FILTER_STABLE = 4;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** 包名 → 已安装版本；15 秒内复用，见 {@link #installedVersion(String)}。 */
    private final java.util.Map<String, String> installedCache =
            java.util.Collections.synchronizedMap(new java.util.HashMap<String, String>());
    private long installedCacheAt;
    private static final long INSTALLED_TTL_MS = 15000L;

    private ListView listView;
    private TextView emptyView;
    private TextView pullView;
    private TextView checkedAtView;
    private TextView stateView;
    private TextView totalView;
    private TextView stableView;
    private TextView preView;
    private TextView failedView;
    private TextView sourceView;
    private ProgressBar progressView;
    private EditText searchInput;
    private TextView cancelView;
    private LinearLayout filterBar;
    private final TextView[] filterCells = new TextView[5];
    private View emptyStateView;
    private View selectionBar;
    private TextView selectionCountView;

    private TrackAdapter adapter;
    private Settings settings;
    private final List<TrackedItem> allItems = new ArrayList<>();
    private final Set<String> expanded = new HashSet<>();
    /** DownloadManager id → what we asked for, so a finished download can be checked and installed. */
    private final Map<Long, Pending> pendingDownloads = new LinkedHashMap<>();

    /** One in-flight download: what to call it, and which entry/asset it belongs to. */
    private static final class Pending {
        final String label;
        final TrackedItem item;
        final TrackedItem.Asset asset;
        /** 带 Token 自己下的文件；为空表示 DownloadManager 的队列里那份。 */
        final File localFile;
        long downloadId = DownloadHelper.NOT_OURS;

        Pending(String label, TrackedItem item, TrackedItem.Asset asset) {
            this(label, item, asset, null);
        }

        Pending(String label, TrackedItem item, TrackedItem.Asset asset, File localFile) {
            this.label = label;
            this.item = item;
            this.asset = asset;
            this.localFile = localFile;
        }
    }
    private android.content.BroadcastReceiver downloadReceiver;
    private String focusId = "";
    /** 本次检测里有新版本的仓库，只留前 6 个，写进检测历史用。 */
    private final List<String> changedThisRun = new ArrayList<>();
    /** Kept so a download can resume by itself after the install or storage prompt. */
    private TrackedItem pendingDownloadItem;
    private TrackedItem.Asset pendingDownloadAsset;

    private int sortMode = SORT_RECENT;
    private boolean orderAsc = false;
    private int filterMode = FILTER_ALL;
    /** Failed entries in the last run; drives the "retry failed" row and the clickable stat cell. */
    private int failedCount = 0;
    private String query = "";
    private boolean checking;
    private boolean pulling;
    private UpdateChecker.Run currentRun;
    private boolean selectionMode;
    private boolean launchCheckStarted;
    /** 用户已经手动刷了某一页：这一轮冷启动就不要再自动跑另一页，免得一次手势冒出两路检测。 */
    private volatile boolean launchCheckCancelled;
    /** True for the on-launch check: it refreshes quietly instead of firing notifications. */
    private boolean autoCheckRun;
    private long lastProgressAt;
    private boolean refreshPosted;
    private final Set<String> selection = new HashSet<>();

    private float pullStartY;
    private String pendingExport;
    /** true 时 pendingExport 是整机备份，写盘后的提示语不一样。 */
    private boolean pendingBackup;
    private View sheetOverlay;
    private View screen;

    /** 底栏切页：true 表示当前停在「Fork 跟进」。 */
    private boolean forkMode;
    private ForkPane forkPane;
    private View forkRoot;
    private LinearLayout bottomBar;
    private final LinearLayout[] bottomCells = new LinearLayout[2];
    private final ImageView[] bottomIcons = new ImageView[2];
    private final TextView[] bottomLabels = new TextView[2];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        settings = Settings.load(this);
        setTheme(Theme.themeRes(this, settings));
        super.onCreate(savedInstanceState);
        Crash.install(this);
        // Anything that can throw while the screen is being built lands in the handler below, so a
        // bad device or a bad resource can never turn into an unreadable crash dialog.
        try {
            Theme.load(this);
        Theme.ripple = Theme.light(this, settings) ? 0x14000000 : 0x1FFFFFFF;
        Edge.install(this);
        Theme.applyBars(getWindow(), Theme.light(this, settings));
        setContentView(R.layout.activity_main);
        screen = findViewById(R.id.screen);
        Backdrop.wash(screen);
        Edge.fit(screen);

        listView = findViewById(R.id.list);
        emptyView = findViewById(R.id.tvEmpty);
        pullView = findViewById(R.id.tvPull);
        checkedAtView = findViewById(R.id.tvCheckedAt);
        stateView = findViewById(R.id.tvState);
        totalView = findViewById(R.id.tvTotal);
        for (int id : new int[]{R.id.tvTotal, R.id.tvStable, R.id.tvPre, R.id.tvFailed,
                R.id.tvCheckedAt, R.id.tvSelectionCount}) {
            TextView numeric = findViewById(id);
            if (numeric != null) numeric.setFontFeatureSettings("tnum");
        }
        stableView = findViewById(R.id.tvStable);
        preView = findViewById(R.id.tvPre);
        failedView = findViewById(R.id.tvFailed);
        sourceView = findViewById(R.id.tvSource);
        progressView = findViewById(R.id.progress);
        searchInput = findViewById(R.id.etSearch);
        cancelView = findViewById(R.id.tvCancel);
        filterBar = findViewById(R.id.filterBar);
        buildFilterBar();
        emptyStateView = findViewById(R.id.emptyState);
        selectionBar = findViewById(R.id.selectionBar);
        selectionCountView = findViewById(R.id.tvSelectionCount);

        settings = Settings.load(this);
        sortMode = settings.sortMode;
        orderAsc = settings.orderAsc;
        filterMode = settings.filterMode;
        GUpdateNotify.ensureChannel(this);
        maybeAskNotificationPermission();
        adapter = new TrackAdapter(this, this);
        listView.setAdapter(adapter);

        allItems.addAll(TrackStore.load(this));

        // 右上角统一成「刷新 + 更多」：两个页面同一个位置、同一个图标，点下去刷当前这一页。
        findViewById(R.id.btnRefresh).setOnClickListener(v -> onHeaderRefresh());
        findViewById(R.id.btnMenu).setOnClickListener(v -> showMenu());
        findViewById(R.id.btnSearchClose).setOnClickListener(v -> searchInput.setText(""));
        findViewById(R.id.btnEmptyAction).setOnClickListener(v -> pickFile());
        cancelView.setOnClickListener(v -> {
            if (currentRun != null) {
                currentRun.cancel();
                cancelView.setText(R.string.cancelling);
                cancelView.setEnabled(false);
            }
        });
        // 四个数字胶囊就是四种视图的入口，和 Fork 页那排统计胶囊同一套交互：
        // 点一下筛过去，再点一下回到全部，当前生效的那一枚加粗。
        totalView.setOnClickListener(v -> setFilter(FILTER_ALL, true));
        stableView.setOnClickListener(v -> toggleFilter(FILTER_STABLE));
        preView.setOnClickListener(v -> toggleFilter(FILTER_PRE));
        // The "失败 N" cell is the natural way into the failed subset: 10 failures mixed into 30
        // rows are impossible to locate by scrolling.
        failedView.setOnClickListener(v -> {
            if (failedCount == 0) {
                toast("这次没有失败项");
                return;
            }
            toggleFilter(FILTER_FAILED);
        });
        findViewById(R.id.btnSelectAll).setOnClickListener(v -> selectAllVisible());
        findViewById(R.id.btnSelectionDone).setOnClickListener(v -> exitSelection());
        findViewById(R.id.btnSelectionDelete).setOnClickListener(v -> deleteSelection());
        findViewById(R.id.btnSelectionCheck).setOnClickListener(v -> checkSelection());

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                applyFilter();
            }
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            TrackedItem item = adapter.getItem(position);
            if (selectionMode) {
                toggleSelection(item);
            } else {
                onExpandToggle(item);
            }
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            enterSelection(adapter.getItem(position));
            return true;
        });
        installPullToRefresh();
        registerDownloadReceiver();

        updateHeader();
        applyFilter();
        handleIntent(getIntent());
        postLaunchCheck();
        try {
            installBottomBar();
            if (getIntent() != null && getIntent().getBooleanExtra("fork_mode", false)) {
                setForkMode(true);
            }
            // Fork 跟进也在冷启动时自动跑一遍，和上面那次软件更新检测并行，谁都不等谁。
            if (settings == null || settings.autoCheckOnLaunch) {
                main.postDelayed(() -> {
                    if (gone()) return;
                    if (forkPane != null) forkPane.kickoff();
                }, 1500L);
            }
        } catch (Throwable error) {
            // 底栏是附加功能：装不上就退回单页，不能让整个列表跟着白屏。
            Crash.note(this, "bottom bar " + error);
        }
        } catch (Throwable error) {
            showStartupFailure(error);
        }
    }

    /**
     * 底栏：把「软件更新」和「Fork 跟进」放进同一个窗口，按钮切页。
     *
     * 做法是把原来的根视图从 content 里搬进一个 FrameLayout，与 Fork 页并列，
     * 底栏压在两者下方；两页各留 74dp 底部空白，切换只换可见性，不重建任何一页，
     * 所以软件更新页的滚动位置、选中态在来回切时都不会丢。
     *
     * 视觉上不再是通栏底栏 + 一条硬分隔线：改成一块浮起来的胶囊，左右各留 14dp，
     * 底部再抬 10dp 避让手势条，选中格自己带一枚圆角胶囊。
     */
    private void installBottomBar() {
        ViewGroup decor = findViewById(android.R.id.content);
        if (decor == null || decor.getChildCount() == 0 || screen == null) return;
        // 先把 Fork 页建好再动原来的视图树：这一页构造失败时，主界面还完整留在屏幕上。
        ForkPane pane = new ForkPane(this);
        View paneRoot = pane.view();
        paneRoot.setVisibility(View.GONE);

        View base = decor.getChildAt(0);
        decor.removeView(base);

        FrameLayout host = new FrameLayout(this);
        // 两页现在都不给自己留底部空白了，页面本身铺满 host，不用再给 host 补一层底色。
        host.addView(base, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        forkPane = pane;
        forkRoot = paneRoot;
        host.addView(forkRoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 底栏本体透明，真正的视觉是里面那枚胶囊，页面滚动时不会撞上一条硬边。
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(Color.TRANSPARENT);
        bottomBar.setPadding(dp(12), 0, dp(12), dp(8));
        host.addView(bottomBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        bottomBar.setOnApplyWindowInsetsListener((view, insets) -> {
            int nav = 0;
            try {
                nav = Build.VERSION.SDK_INT >= 30
                        ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                        : insets.getSystemWindowInsetBottom();
            } catch (Throwable ignored) {
            }
            view.setPadding(dp(12), 0, dp(12), nav + dp(8));
            return insets;
        });

        FrameLayout.LayoutParams baseParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        // 不再给底栏让出空白：内容要能从胶囊底下滚过去，胶囊才看得出是半透明的。
        // 列表自己留底部 padding，最后一张卡片仍然能滚到底栏上方。
        baseParams.bottomMargin = 0;
        base.setLayoutParams(baseParams);
        FrameLayout.LayoutParams forkParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        forkParams.bottomMargin = 0;
        forkRoot.setLayoutParams(forkParams);

        decor.addView(host, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rebuildBottomBar();
    }

    /** 胶囊外壳 + 两格，只在构建时做一次；切页只改状态，不重建视图。 */
    private void rebuildBottomBar() {
        if (bottomBar == null) return;
        bottomBar.removeAllViews();

        LinearLayout capsule = new LinearLayout(this);
        capsule.setOrientation(LinearLayout.HORIZONTAL);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable shell = new GradientDrawable();
        // 半透明白：内容从底下滚过去时能隐约看见，跟参考图一个路子。不做阴影，
        // 只留一圈几乎看不见的描边定边界，阴影在浅色下会晕成灰框。
        shell.setColor(withAlpha(Theme.card, 0xB8));
        shell.setCornerRadius(dp(27));
        shell.setStroke(Math.max(1, dp(1) / 2), withAlpha(Theme.softStroke, 0x59));
        capsule.setBackground(shell);
        capsule.setElevation(0);
        capsule.setClipToOutline(false);
        // 内边距给选中胶囊留出呼吸位，选中块的四角不会顶到外壳。
        capsule.setPadding(dp(5), dp(4), dp(5), dp(4));

        String[] labels = {"软件更新", "Fork 跟进"};
        int[] icons = {R.drawable.ic_refresh, R.drawable.ic_swap};
        for (int i = 0; i < 2; i++) {
            final boolean fork = i == 1;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setClickable(true);

            ImageView icon = new ImageView(this);
            icon.setImageResource(icons[i]);
            cell.addView(icon, new LinearLayout.LayoutParams(dp(21), dp(21)));

            TextView text = new TextView(this);
            text.setText(labels[i]);
            text.setTextSize(11f);
            text.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textParams.topMargin = dp(2);
            cell.addView(text, textParams);

            cell.setOnClickListener(v -> setForkMode(fork));
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            cellParams.leftMargin = dp(3);
            cellParams.rightMargin = dp(3);
            capsule.addView(cell, cellParams);

            bottomCells[i] = cell;
            bottomIcons[i] = icon;
            bottomLabels[i] = text;
        }

        bottomBar.addView(capsule, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));
        paintBottomBar();
    }

    /** 只刷新两格的选中态：底、图标、文字、字重。 */
    private void paintBottomBar() {
        for (int i = 0; i < 2; i++) {
            LinearLayout cell = bottomCells[i];
            if (cell == null) continue;
            boolean active = (i == 1) == forkMode;
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(dp(21));
            background.setColor(active ? withAlpha(Theme.soft, 0xFF) : Color.TRANSPARENT);
            // 选中块不再描边：底色差已经够分辨，多一条线反而显硬。
            cell.setBackground(background);
            if (bottomIcons[i] != null) {
                bottomIcons[i].setColorFilter(active ? Theme.accent : Theme.textSecondary);
            }
            TextView label = bottomLabels[i];
            if (label != null) {
                label.setTextColor(active ? Theme.accent : Theme.textSecondary);
                label.getPaint().setFakeBoldText(active);
                label.invalidate();
            }
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /** Fork 页手动刷新时叫一声：这一轮冷启动的「软件更新」自动检测就不必再跑了。 */
    void skipPendingLaunchCheck() {
        launchCheckCancelled = true;
    }

    /** 「启动时自动检测」现在也管 Fork 页：进了这一页要不要自己跑，问的就是这个开关。 */
    boolean autoCheckOnLaunch() {
        return settings == null || settings.autoCheckOnLaunch;
    }

    private void setForkMode(boolean on) {
        forkMode = on;
        if (screen != null) screen.setVisibility(on ? View.GONE : View.VISIBLE);
        if (forkRoot != null) forkRoot.setVisibility(on ? View.VISIBLE : View.GONE);
        paintBottomBar();
        if (on) {
            if (searchInput != null) {
                searchInput.clearFocus();
                hideKeyboard();
            }
            if (forkPane != null) forkPane.onShown();
        }
    }

    /**
     * Last resort: if building the list fails, still show something readable instead of dying.
     * A crash before the window is up leaves no way to read the trace, and this round was exactly
     * that case, so the message goes straight on screen.
     */
    private void showStartupFailure(Throwable error) {
        Crash.note(this, "startup " + error);
        try {
            StringWriter buffer = new StringWriter();
            buffer.write("启动失败\n\n");
            error.printStackTrace(new PrintWriter(buffer));
            TextView view = new TextView(this);
            view.setText(buffer.toString());
            view.setTextSize(12f);
            view.setTextColor(0xFFFF8A80);
            view.setBackgroundColor(0xFF0B0B0C);
            view.setPadding(dp(16), dp(24), dp(16), dp(24));
            view.setTextIsSelectable(true);
            setContentView(view);
        } catch (Throwable ignored) {
            // nothing left to try
        }
    }

    /**
     * Every cold start checks once, automatically — the user's rule: no background job, but opening
     * the app should not need a second tap. Resuming from recents does not re-check.
     */
    private void postLaunchCheck() {
        // 冷启动自动检测是可关的：开关在「设置 → 启动时自动检测」，
        // 关掉之后冷启动什么都不跑，只留手动刷新。
        if (settings == null || !settings.autoCheckOnLaunch) return;
        if (launchCheckStarted) return;
        launchCheckStarted = true;
        main.postDelayed(() -> {
            if (launchCheckCancelled) return;
            if (checking || allItems.isEmpty() || isFinishing()) return;
            autoCheckRun = true;
            startCheck(new ArrayList<>(allItems), false);
        }, 400L);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        if (intent != null && intent.getBooleanExtra("fork_mode", false)) {
            setForkMode(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            InstalledApps.invalidate();
            adapter.invalidateInstalled();
            autoMatchPackages();
            adapter.notifyDataSetChanged();
            updateHeader();
            resumePendingDownload();
        }
    }

    /** Comes back from "install unknown apps": continue the download the user had started. */
    private void resumePendingDownload() {
        if (pendingDownloadAsset == null || pendingDownloadItem == null) return;
        if (!Perm.install(this) || !Perm.storage(this)) return;
        TrackedItem item = pendingDownloadItem;
        TrackedItem.Asset asset = pendingDownloadAsset;
        pendingDownloadItem = null;
        pendingDownloadAsset = null;
        downloadAsset(item, asset);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == 2002 && granted && pendingDownloadAsset != null) {
            resumePendingDownload();
            return;
        }
        if (!granted && requestCode == 2001) {
            toast("没有通知权限，检测结果不会提醒");
        }
    }

    @Override
    protected void onDestroy() {
        // Let the Fork page drop whatever it still has in flight before the view tree goes away.
        if (forkPane != null) forkPane.onDestroy();
        if (downloadReceiver != null) {
            try {
                unregisterReceiver(downloadReceiver);
            } catch (Exception ignored) {
            }
            downloadReceiver = null;
        }
        worker.shutdownNow();
        if (isFinishing()) CheckService.stop(this);
        super.onDestroy();
    }

    // ------------------------------------------------------------ pull to refresh

    private void installPullToRefresh() {
        final int threshold = dp(62);
        listView.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pulling = !checking
                            && listView.getFirstVisiblePosition() == 0
                            && (listView.getChildCount() == 0 || listView.getChildAt(0).getTop() >= 0);
                    pullStartY = event.getY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!pulling) break;
                    float delta = event.getY() - pullStartY;
                    if (delta <= 0) {
                        listView.setTranslationY(0f);
                        pullView.setVisibility(View.GONE);
                        break;
                    }
                    float shift = Math.min(delta * 0.42f, dp(110));
                    listView.setTranslationY(shift);
                    pullView.setVisibility(View.VISIBLE);
                    pullView.setText(shift >= threshold ? R.string.pull_release : R.string.pull_hint);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!pulling) break;
                    boolean trigger = listView.getTranslationY() >= threshold;
                    listView.animate().translationY(0f).setDuration(160).start();
                    pulling = false;
                    if (trigger) {
                        pullView.setText(R.string.pull_loading);
                        // 下拉只认这一页：Fork 页那次「冷启动自动跑」如果还没发生，就此取消。
                        if (forkPane != null) {
                            forkPane.skipPendingKickoff();
                        }
                        startCheck(allItems, false);
                    } else {
                        pullView.setVisibility(View.GONE);
                    }
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private void hidePull() {
        pullView.setVisibility(View.GONE);
        listView.setTranslationY(0f);
    }

    // ------------------------------------------------------------ import / export

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String focus = intent.getStringExtra("focus_id");
        if (focus != null && !focus.isEmpty()) {
            focusId = focus;
            intent.removeExtra("focus_id");
            main.postDelayed(this::focusTracked, 500L);
        }
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            String uri = intent.getData().toString();
            // Opening the app from a GitHub link means "track this repo / import these stars";
            // anything else is treated as a config file, which is the old behaviour.
            if (isGithubLink(uri) && RepoLink.parse(uri).kind != RepoLink.NONE) {
                handleSharedLink(uri);
            } else {
                importUri(intent.getData());
            }
        } else if (Intent.ACTION_SEND.equals(action)) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null && !text.trim().isEmpty()) {
                // Someone shared a repo page with the app: that is "track this", not "import a
                // config file". The parser decides; JSON falls through to the importer.
                if (RepoLink.parse(text).kind != RepoLink.NONE) {
                    handleSharedLink(text.trim());
                } else {
                    importText(text);
                }
            }
        }
    }

    private static boolean isGithubLink(String value) {
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("github.com");
    }

    /**
     * A link arriving from outside is usually one repo the user wants tracked, so recording it has
     * to work in one tap. Star pages are the exception: they carry dozens of repos, so they open the
     * star browser preloaded instead of silently adding everything.
     */
    private void handleSharedLink(final String raw) {
        final RepoLink link = RepoLink.parse(raw);
        if (link.kind == RepoLink.REPO) {
            main.post(() -> {
                if (RepoAdd.isTracked(MainActivity.this, link)) {
                    toast(getString(R.string.add_link_duplicate, link.owner + "/" + link.repo));
                } else {
                    addRepoByLink(link);
                }
            });
            return;
        }
        main.post(() -> openStarListFor(link));
    }

    /** Scrolls to the row a notification pointed at and expands it. */
    private void focusTracked() {
        if (focusId == null || focusId.isEmpty()) return;
        query = "";
        if (searchInput != null) searchInput.setText("");
        filterMode = FILTER_ALL;
        expanded.add(focusId);
        adapter.setExpanded(focusId, true);
        applyFilter();
        for (int i = 0; i < adapter.getCount(); i++) {
            if (focusId.equals(adapter.getItem(i).id)) {
                final int position = i;
                listView.post(() -> listView.setSelection(position));
                break;
            }
        }
    }

    /** 导出分两种：整机备份（可恢复）与只含跟踪清单的纯列表。 */
    private void showExportSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        addSheetRow(body, R.drawable.ic_share, R.string.export_backup,
                getString(R.string.export_backup_hint), v -> {
                    dismissSheet();
                    exportBackup();
                });
        addSheetRow(body, R.drawable.ic_download, R.string.export_tracks,
                getString(R.string.export_tracks_hint), v -> {
                    dismissSheet();
                    exportTracking();
                });
        showSheet(R.string.export_title, body, false, null);
    }

    /** 设置 + 清单 + 清单页偏好 + Token，一个文件；清单为空也允许备份。 */
    private void exportBackup() {
        String json;
        try {
            json = Backup.build(this, allItems, localTypes());
        } catch (Exception error) {
            toast(getString(R.string.export_failed, messageOf(error)));
            return;
        }
        pendingExport = json;
        pendingBackup = true;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, Backup.fileName());
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (ActivityNotFoundException error) {
            shareExport(json);
        }
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_PICK);
        } catch (ActivityNotFoundException error) {
            toast("没有可用的文件选择器");
        }
    }

    private void exportTracking() {
        if (allItems.isEmpty()) {
            toast("没有可导出的条目");
            return;
        }
        String json;
        try {
            json = buildExportJson();
        } catch (Exception error) {
            toast(getString(R.string.export_failed, messageOf(error)));
            return;
        }
        pendingExport = json;
        String name = Exporter.fileName();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (ActivityNotFoundException error) {
            shareExport(json);
        }
    }

    private void shareExport(String json) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, json);
        try {
            startActivity(Intent.createChooser(send, getString(R.string.export_title)));
        } catch (ActivityNotFoundException error) {
            toast("没有可分享的应用");
        }
    }

    private String buildExportJson() throws Exception {
        return Exporter.build(allItems, localTypes());
    }

    private Map<String, String> localTypes() {
        Map<String, String> types = new LinkedHashMap<>();
        for (InstalledApps.App app : InstalledApps.all(this)) {
            types.put(app.pkg, app.system ? "system" : "user");
        }
        return types;
    }

    private void writeExport(Uri uri) {
        if (pendingExport == null) return;
        try {
            OutputStream out = getContentResolver().openOutputStream(uri, "wt");
            if (out == null) throw new IOException("无法写入");
            out.write(pendingExport.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
            if (pendingBackup) {
                toast(getString(R.string.export_backup_done, allItems.size()));
            } else {
                toast(getString(R.string.export_done, allItems.size()));
                toast(getString(R.string.share_hint));
            }
        } catch (Exception error) {
            toast(getString(R.string.export_failed, messageOf(error)));
        } finally {
            pendingExport = null;
            pendingBackup = false;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_STAR) {
            if (resultCode == RESULT_OK) {
                allItems.clear();
                allItems.addAll(TrackStore.load(this));
                adapter.invalidateInstalled();
                updateHeader();
                applyFilter();
            }
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQ_PICK) {
            importUri(data.getData());
        } else if (requestCode == REQ_EXPORT) {
            writeExport(data.getData());
        }
    }

    private void importUri(final Uri uri) {
        setState("正在读取配置…");
        worker.execute(() -> {
            try {
                String text = readUri(uri);
                if (Backup.looksLikeBackup(text)) {
                    final Backup.Snapshot snap = Backup.parse(text);
                    main.post(() -> applyBackup(snap));
                } else {
                    final ImportParser.Result result = ImportParser.parse(text);
                    main.post(() -> applyImport(result));
                }
            } catch (final Exception error) {
                main.post(() -> {
                    setState(getString(R.string.import_failed, messageOf(error)));
                    toast(getString(R.string.import_failed, messageOf(error)));
                });
            }
        });
    }

    private void importText(final String text) {
        setState("正在解析分享内容…");
        worker.execute(() -> {
            try {
                if (Backup.looksLikeBackup(text)) {
                    final Backup.Snapshot snap = Backup.parse(text);
                    main.post(() -> applyBackup(snap));
                    return;
                }
                final ImportParser.Result result = ImportParser.parse(text);
                main.post(() -> applyImport(result));
            } catch (final Exception error) {
                main.post(() -> {
                    setState(getString(R.string.import_failed, messageOf(error)));
                    toast(getString(R.string.import_failed, messageOf(error)));
                });
            }
        });
    }

    private void applyImport(ImportParser.Result result) {
        Merge.Plan plan = previewMerge(result);
        if (plan.hasConflicts()) {
            // 覆盖一条「与本地定义不同」的条目不是小事，先把是哪几条摆出来再让用户选。
            Ui.choice(this,
                    getString(R.string.import_merge_title),
                    getString(R.string.import_merge_message, plan.changed.size(),
                            plan.conflictNames(6)),
                    getString(R.string.import_only_new),
                    () -> finishImport(result, false),
                    getString(R.string.import_overwrite, plan.changed.size()),
                    () -> finishImport(result, true));
            return;
        }
        finishImport(result, true);
    }

    private void finishImport(ImportParser.Result result, boolean overwrite) {
        int[] counts = commitImport(result, overwrite);
        setState(getString(R.string.state_done));
        String message = getString(R.string.import_done, counts[0], counts[1],
                result.invalid, result.unsupported);
        if (counts[2] > 0) message += " · " + getString(R.string.import_kept, counts[2]);
        toast(message);
    }

    /** Projects the live list and the parsed file into the pure planner, without touching anything. */
    private Merge.Plan previewMerge(ImportParser.Result result) {
        List<Merge.Entry> local = new ArrayList<>();
        for (TrackedItem item : allItems) local.add(entryOf(item));
        List<Merge.Entry> incoming = new ArrayList<>();
        for (TrackedItem item : result.items) incoming.add(entryOf(item));
        return Merge.plan(local, incoming);
    }

    private static Merge.Entry entryOf(TrackedItem item) {
        return new Merge.Entry(item.id, item.displayName(), signatureOf(item));
    }

    /** Everything that defines an entry — deliberately excluding everything the last check wrote. */
    private static String signatureOf(TrackedItem item) {
        return item.owner + "/" + item.repo
                + "|" + item.packageName
                + "|" + item.appLabel
                + "|" + item.sourceMode
                + "|" + item.updateIntervalMode
                + "|" + item.preferPreRelease
                + "|" + item.checkActionsUpdates
                + "|" + item.ignoredTag;
    }

    /**
     * Merges parsed rows into the live list and persists.
     *
     * @param overwrite false keeps the local definition of every conflicting row (only new rows land)
     * @return {added, updated, kept}
     */
    private int[] commitImport(ImportParser.Result result, boolean overwrite) {
        Map<String, TrackedItem> merged = new LinkedHashMap<>();
        for (TrackedItem item : allItems) {
            merged.put(item.id, item);
        }
        int added = 0;
        int updated = 0;
        int kept = 0;
        for (TrackedItem item : result.items) {
            TrackedItem previous = merged.get(item.id);
            if (previous == null) {
                merged.put(item.id, item);
                added++;
                continue;
            }
            carryOver(previous, item);
            if (signatureOf(previous).equals(signatureOf(item))) {
                // Same definition: keep the local object, it is the one holding the last result.
                continue;
            }
            if (!overwrite) {
                kept++;
                continue;
            }
            merged.put(item.id, item);
            updated++;
        }
        allItems.clear();
        allItems.addAll(merged.values());
        TrackStore.save(this, allItems);
        autoMatchPackages();
        updateHeader();
        applyFilter();
        return new int[]{added, updated, kept};
    }

    /** Whole-app restore: 设置、清单页偏好、Token 和清单一起回来。 */
    private void applyBackup(Backup.Snapshot snap) {
        String beforeMode = settings == null ? "" : settings.displayMode;
        boolean settingsRestored = Backup.applySettings(this, snap);
        Merge.Plan plan = snap.tracked == null ? null : previewMerge(snap.tracked);
        int[] counts = snap.tracked == null ? new int[]{0, 0, 0} : commitImport(snap.tracked, true);
        settings = Settings.load(this);
        sortMode = settings.sortMode;
        orderAsc = settings.orderAsc;
        filterMode = settings.filterMode;
        updateHeader();
        applyFilter();
        setState(settingsRestored ? getString(R.string.restore_settings_applied) : "配置已恢复");
        String message = getString(R.string.restore_done, Backup.describe(snap),
                counts[0], counts[1]);
        // 恢复一定覆盖，但覆盖了哪几条要说得出来，否则「怎么变了个名字」无从追。
        if (plan != null && plan.hasConflicts()) {
            message += " · " + getString(R.string.restore_overwrite, plan.changed.size())
                    + "：" + plan.conflictNames(3);
        }
        toast(message);
        // 主题与清单页偏好都是构建时读的，改了就得重建界面；只换设置不重建会「看着没变」。
        if (settingsRestored && (!beforeMode.equals(settings.displayMode) || forkMode)) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    recreate();
                }
            }, 900);
        }
    }

    /** Keeps the last check result when re-importing an entry that already exists. */
    private static void carryOver(TrackedItem previous, TrackedItem next) {
        if (next.checkedAt > 0) return;
        next.checkedAt = previous.checkedAt;
        next.latestTag = previous.latestTag;
        next.latestUrl = previous.latestUrl;
        next.latestPublishedDate = previous.latestPublishedDate;
        next.latestBody = previous.latestBody;
        next.latestPreTag = previous.latestPreTag;
        next.latestPreUrl = previous.latestPreUrl;
        next.assets = previous.assets;
        next.latestRunId = previous.latestRunId;
        next.latestRunUrl = previous.latestRunUrl;
        next.latestRunDate = previous.latestRunDate;
        next.lastSeenRunId = previous.lastSeenRunId;
        next.newBuild = previous.newBuild;
        next.error = previous.error;
    }

    /**
     * Binds entries whose declared package is missing (or not installed) to an installed app whose
     * name matches. Manual bindings are never overwritten.
     */
    /**
     * Fuzzy matching runs against every installed app, so it belongs on the worker thread: on the
     * main thread it was the single heaviest thing in onResume. Only the guesses are computed off
     * thread; the entries themselves are written on the main thread so a bind never races a write.
     */
    private void autoMatchPackages() {
        final List<TrackedItem> snapshot = new ArrayList<>(allItems);
        worker.execute(() -> {
            final Map<TrackedItem, String> guesses = new LinkedHashMap<>();
            InstalledApps.all(this);
            for (TrackedItem item : snapshot) {
                if ("manual".equals(item.pkgMatch) || !item.supported()) continue;
                String pkg = item.packageName == null ? "" : item.packageName.trim();
                if (!pkg.isEmpty() && !installedVersion(pkg).isEmpty()) continue;
                String guess = pkg.isEmpty() ? null : InstalledApps.similarPackage(this, pkg);
                if (guess == null) {
                    guess = InstalledApps.guess(this, new String[]{
                            item.appLabel,
                            InstalledApps.repoHint(item.repo),
                            item.repo,
                    });
                }
                if (guess != null && !guess.equals(pkg)) {
                    guesses.put(item, guess);
                }
            }
            if (guesses.isEmpty()) return;
            main.post(() -> {
                boolean changed = false;
                for (Map.Entry<TrackedItem, String> entry : guesses.entrySet()) {
                    TrackedItem item = entry.getKey();
                    if (!allItems.contains(item)) continue;
                    item.packageName = entry.getValue();
                    item.pkgMatch = "auto";
                    changed = true;
                }
                if (!changed) return;
                TrackStore.save(this, allItems);
                adapter.notifyDataSetChanged();
                updateHeader();
            });
        });
    }

    private void showBindPicker(final TrackedItem item) {
        final List<InstalledApps.App> apps = InstalledApps.all(this);
        final String repo = item.repo == null ? "" : item.repo;
        final String label = item.appLabel == null ? "" : item.appLabel;

        final java.util.Map<String, Integer> scores = new java.util.HashMap<>();
        final List<Integer> order = new ArrayList<>();
        for (int i = 0; i < apps.size(); i++) {
            InstalledApps.App app = apps.get(i);
            int score = Math.max(nameScore(repo, app.label), nameScore(repo, app.pkg));
            score = Math.max(score, nameScore(label, app.label));
            scores.put(app.pkg + "#" + i, score);
            order.add(i);
        }
        order.sort((left, right) -> {
            int a = scores.get(apps.get(left).pkg + "#" + left);
            int b = scores.get(apps.get(right).pkg + "#" + right);
            if (a != b) return b - a;
            return apps.get(left).label.compareToIgnoreCase(apps.get(right).label);
        });

        final List<InstalledApps.App> sorted = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        final List<String> subtitles = new ArrayList<>();
        int suggested = 0;
        for (int index : order) {
            InstalledApps.App app = apps.get(index);
            int score = scores.get(app.pkg + "#" + index);
            boolean strong = score >= 55 && suggested < 3;
            if (strong) suggested++;
            sorted.add(app);
            labels.add(strong ? "★ " + app.label : app.label);
            subtitles.add(strong ? app.pkg + " · 推荐" : app.pkg);
        }

        String title = suggested > 0
                ? getString(R.string.bind_title) + " · ★ 推荐 " + suggested
                : getString(R.string.bind_title);
        Ui.picker(this, title, getString(R.string.bind_hint), labels, subtitles, index -> {
            InstalledApps.App picked = sorted.get(index);
            item.packageName = picked.pkg;
            item.pkgMatch = "manual";
            TrackStore.save(MainActivity.this, allItems);
            adapter.invalidateInstalled();
            adapter.notifyDataSetChanged();
            updateHeader();
            toast(getString(R.string.bind_done, picked.label));
        });
    }

    /** 0-100 similarity used only to order the binding list; exact beats prefix beats fuzzy. */
    private static int nameScore(String a, String b) {
        String left = normalizeName(a);
        String right = normalizeName(b);
        if (left.isEmpty() || right.isEmpty()) return 0;
        if (left.equals(right)) return 100;
        if (left.length() >= 4 && (left.contains(right) || right.contains(left))) return 78;
        int dice = (int) Math.round(dice(left, right) * 100);
        return Math.min(70, dice);
    }

    private static String normalizeName(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        String lower = value.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) out.append(c);
        }
        return out.toString();
    }

    private static double dice(String a, String b) {
        if (a.length() < 2 || b.length() < 2) return a.equals(b) ? 1 : 0;
        java.util.Map<String, Integer> grams = new java.util.HashMap<>();
        for (int i = 0; i < a.length() - 1; i++) {
            String gram = a.substring(i, i + 2);
            grams.put(gram, grams.getOrDefault(gram, 0) + 1);
        }
        int hits = 0;
        int total = b.length() - 1;
        for (int i = 0; i < b.length() - 1; i++) {
            String gram = b.substring(i, i + 2);
            Integer count = grams.get(gram);
            if (count != null && count > 0) {
                grams.put(gram, count - 1);
                hits++;
            }
        }
        return (2.0 * hits) / (a.length() - 1 + total);
    }

    /**
     * Downloads the smallest APK asset of the latest release and reads its manifest package, which
     * is the only reliable link between a repo and the app actually installed on the phone.
     */
    private void probeAssetPackage(final TrackedItem item) {
        TrackedItem.Asset asset = pickApkAsset(item);
        if (asset == null) {
            toast(getString(R.string.probe_no_apk));
            return;
        }
        final TrackedItem.Asset target = asset;
        toast(getString(R.string.probe_start, asset.name));
        worker.execute(() -> {
            String found = null;
            String failure = null;
            try {
                byte[] bytes = Http.download(target.url, TrackStore.token(MainActivity.this),
                        64L * 1024L * 1024L);
                found = PkgProbe.packageOfApk(PkgProbe.stream(bytes));
            } catch (Exception error) {
                failure = messageOf(error);
            }
            final String pkg = found;
            final String error = failure;
            main.post(() -> {
                if (error != null) {
                    toast(getString(R.string.probe_failed, error));
                    return;
                }
                item.packageName = pkg;
                item.pkgMatch = "apk";
                TrackStore.save(MainActivity.this, allItems);
                adapter.invalidateInstalled();
                adapter.notifyDataSetChanged();
                updateHeader();
                toast(installedVersion(pkg).isEmpty()
                        ? getString(R.string.probe_ok_missing, pkg)
                        : getString(R.string.probe_ok, pkg));
            });
        });
    }

    /** Smallest .apk asset, preferring arm64 builds when several architectures are published. */
    private static TrackedItem.Asset pickApkAsset(TrackedItem item) {
        return AssetPicker.pick(item, item.packageName);
    }

    // ------------------------------------------------------------ check

    private void startCheck(final List<TrackedItem> targets, final boolean perItem) {
        if (checking) {
            hidePull();
            return;
        }
        if (targets.isEmpty()) {
            hidePull();
            toast("先导入配置");
            return;
        }
        final List<TrackedItem> snapshot = new ArrayList<>(targets);
        final boolean silent = autoCheckRun;
        autoCheckRun = false;
        checking = true;
        CheckService.start(this, snapshot.size());
        if (perItem) {
            for (TrackedItem item : snapshot) item.checking = true;
            adapter.notifyDataSetChanged();
        }
        maybeAskNotificationPermission();
        final GUpdateNotify.State notifyState = new GUpdateNotify.State();
        notifyState.total = snapshot.size();
        notifyState.scope = perItem
                ? getString(R.string.scope_single)
                : getString(R.string.scope_all, snapshot.size());
        notifyState.scopeCompact = perItem
                ? getString(R.string.scope_single)
                : getString(R.string.scope_all_compact, snapshot.size());
        // Always notify, including the on-launch check: the island is how the user knows a
        // refresh is actually running and what it found. "silent" now only mutes the toasts.
        if (perItem) {
            GUpdateNotify.progress(this, notifyState);
            setState(getString(R.string.checking), Theme.accent);
        } else {
            GUpdateNotify.progress(this, notifyState);
            progressView.setVisibility(View.VISIBLE);
            pullView.setVisibility(View.VISIBLE);
            pullView.setText(R.string.pull_loading);
            setState(getString(R.string.checking), Theme.accent);
            cancelView.setVisibility(View.VISIBLE);
            cancelView.setEnabled(true);
            cancelView.setText(R.string.cancel);
        }

        changedThisRun.clear();
        currentRun = UpdateChecker.checkAll(this, snapshot, TrackStore.token(this), settings, new UpdateChecker.Listener() {
            @Override
            public void onItemUpdated(TrackedItem item) {
                if (gone()) return;
                notifyState.current++;
                if (!item.error.isEmpty()) {
                    notifyState.failed++;
                } else {
                    String installed = installedVersion(item.packageName);
                    if (!installed.isEmpty()
                            && VersionCompare.isNewer(item.effectiveTag(), installed)) {
                        if (item.preferPreRelease) {
                            notifyState.preReleaseUpdates++;
                        } else {
                            notifyState.stableUpdates++;
                        }
                        if (changedThisRun.size() < 6) {
                            changedThisRun.add(item.repo == null || item.repo.isEmpty()
                                    ? item.displayName() : item.owner + "/" + item.repo);
                        }
                    }
                }
                postProgress(notifyState);
                scheduleListRefresh();
            }

            @Override
            public void onFinished(int ok, int failed, boolean rateLimited, boolean cancelled) {
                if (gone()) return;
                checking = false;
                currentRun = null;
                // From here on the process may be frozen again like any other background app.
                CheckService.stop(MainActivity.this);
                cancelView.setVisibility(View.GONE);
                for (TrackedItem item : snapshot) item.checking = false;
                if (!perItem) {
                    progressView.setVisibility(View.GONE);
                    hidePull();
                }
                TrackStore.save(MainActivity.this, allItems);
                if (!perItem) {
                    long now = System.currentTimeMillis();
                    TrackStore.setLastCheckedAt(MainActivity.this, now);
                    StringBuilder record = new StringBuilder()
                            .append(now).append('|').append(ok).append('|').append(failed);
                    if (!changedThisRun.isEmpty()) {
                        record.append('|');
                        for (int i = 0; i < changedThisRun.size(); i++) {
                            if (i > 0) record.append('、');
                            record.append(changedThisRun.get(i).replace('|', '/'));
                        }
                    }
                    TrackStore.addHistory(MainActivity.this, record.toString(), 30);
                    setState(cancelled
                                    ? getString(R.string.state_cancelled) + " · " + ok + "/" + snapshot.size()
                                    : getString(R.string.state_done),
                            cancelled ? Theme.textSecondary : Theme.good);
                    autoMatchPackages();
                } else {
                    setState(getString(R.string.state_done) + " · 1", Theme.good);
                }
                updateHeader();
                adapter.notifyDataSetChanged();
                if (rateLimited) {
                    toast(getString(R.string.need_token));
                }
                boolean fellBack = false;
                for (TrackedItem each : snapshot) {
                    if (each.atomFallback) {
                        fellBack = true;
                        break;
                    }
                }
                if (fellBack && !silent) {
                    toast("部分条目由 Atom 兜底：只有版本号和日期，没有安装包与说明");
                }
                if (cancelled) {
                    notifyState.current = notifyState.total;
                    recountNotifyUpdates(notifyState);
                    boolean shown = GUpdateNotify.cancelled(MainActivity.this, notifyState);
                    toastIfUnnotified(shown, perItem, silent, ok, failed);
                    return;
                }
                recountNotifyUpdates(notifyState);
                notifyState.current = notifyState.total;
                if (!perItem) {
                    postItemNotifications(snapshot);
                }
                boolean shown;
                if (notifyState.failed > 0 && ok == 0) {
                    shown = GUpdateNotify.failed(MainActivity.this, notifyState);
                } else {
                    shown = GUpdateNotify.completed(MainActivity.this, notifyState);
                }
                toastIfUnnotified(shown, perItem, silent, ok, failed);
            }
        });
    }

    /**
     * Progress notifications are throttled: with 28 entries the shade would get 28 updates in a
     * couple of seconds and the system starts dropping them.
     */
    /**
     * 结果只在通知栏 / 超级岛说一次。通知被权限或系统挡掉时（shown=false）才用 toast 补一句，
     * 免得到时候什么都没提示。单条重测（perItem）和静默检测本来就不该出声。
     */
    private void toastIfUnnotified(boolean shown, boolean perItem, boolean silent,
                                   int ok, int failed) {
        if (shown || perItem || silent) return;
        toast(getString(R.string.check_done, ok, failed));
    }

    private void postProgress(GUpdateNotify.State state) {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastProgressAt < 400L && state.current < state.total) return;
        lastProgressAt = now;
        GUpdateNotify.progress(this, state);
    }

    /**
     * A finished entry used to trigger a full rebind immediately, so 28 entries meant 28 rebinds
     * inside a couple of seconds and the list visibly flickered. Coalesce them into one pass.
     */
    private void scheduleListRefresh() {
        if (refreshPosted) return;
        refreshPosted = true;
        main.postDelayed(() -> {
            refreshPosted = false;
            if (gone()) return;
            if (adapter != null) adapter.notifyDataSetChanged();
            updateHeader();
        }, 220L);
    }

    /**
     * One notification per updated repo, capped at five so a large list cannot flood the shade.
     * Entries whose latest tag is ignored are skipped, and that includes the summary count above.
     */
    private void postItemNotifications(List<TrackedItem> snapshot) {
        List<TrackedItem> updated = new ArrayList<>();
        for (TrackedItem item : snapshot) {
            if (!item.error.isEmpty() || item.ignoredCurrent()) continue;
            if (item.packageName == null || item.packageName.isEmpty()) continue;
            String installed = installedVersion(item.packageName);
            if (installed.isEmpty()) continue;
            if (VersionCompare.isNewer(item.effectiveTag(), installed)) updated.add(item);
        }
        if (updated.size() > 5) return;
        for (TrackedItem item : updated) {
            GUpdateNotify.update(this, item, installedVersion(item.packageName));
        }
    }

    private void recountNotifyUpdates(GUpdateNotify.State state) {
        state.preReleaseUpdates = 0;
        state.stableUpdates = 0;
        state.failed = 0;
        for (TrackedItem item : allItems) {
            if (!item.error.isEmpty()) {
                state.failed++;
                continue;
            }
            String installed = installedVersion(item.packageName);
            if (installed.isEmpty()) continue;
            if (!VersionCompare.isNewer(item.effectiveTag(), installed)) continue;
            if (item.ignoredCurrent()) continue;
            if (item.preferPreRelease) {
                state.preReleaseUpdates++;
            } else {
                state.stableUpdates++;
            }
        }
    }

    private void maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2001);
    }

    private String notifySummary() {
        if (!settings.superIsland) return "普通通知 · 超级岛未开启";
        return "超级岛 " + (GUpdateNotify.canUseSuperIsland(this) ? "可用" : "不可用") + " · "
                + settings.floatBehaviorLabel();
    }

    private void showDisplayModeDialog() {
        final String[] keys = {Theme.MODE_SYSTEM, Theme.MODE_LIGHT, Theme.MODE_DARK};
        String[] labels = {
                getString(R.string.mode_system),
                getString(R.string.mode_light),
                getString(R.string.mode_dark),
        };
        int checked = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(settings.displayMode)) checked = i;
        }
        showChoiceSheet(R.string.menu_display_mode, labels, checked,
                getString(R.string.mode_hint), which -> {
                    settings.displayMode = keys[which];
                    settings.save(MainActivity.this);
                    recreate();
                });
    }

    private void showNotifySettings() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_header);
        int pad = dp(14);
        card.setPadding(pad, dp(12), pad, dp(12));

        TextView title = new TextView(this);
        title.setText(R.string.notify_capability);
        title.setTextColor(Theme.accent);
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView capability = new TextView(this);
        capability.setText(GUpdateNotify.capabilitySummary(this));
        capability.setTextColor(Theme.textSecondary);
        capability.setTextSize(11.5f);
        capability.setLineSpacing(dp(2), 1f);
        capability.setPadding(0, dp(5), 0, 0);
        card.addView(capability);

        TextView hint = new TextView(this);
        hint.setText(GUpdateNotify.canUseSuperIsland(this)
                ? R.string.notify_hint_ok
                : R.string.notify_hint_fallback);
        hint.setTextColor(GUpdateNotify.canUseSuperIsland(this) ? Theme.good : Theme.lime);
        hint.setTextSize(11f);
        hint.setPadding(0, dp(5), 0, 0);
        card.addView(hint);
        body.addView(card);

        body.addView(sectionLabel(R.string.notify_section));
        addToggleText(body, R.string.opt_super_island, getString(R.string.opt_super_island_desc),
                settings.superIsland, value -> {
                    settings.superIsland = value;
                    if (value) maybeAskNotificationPermission();
                });
        addSheetRow(body, R.drawable.ic_share, R.string.opt_island_float,
                settings.floatBehaviorLabel(), v -> {
                    dismissSheet();
                    showFloatBehaviorDialog();
                });
        addToggleText(body, R.string.opt_island_bypass,
                getString(R.string.opt_island_bypass_desc), settings.islandBypass,
                value -> settings.islandBypass = value);

        body.addView(sectionLabel(R.string.notify_system_section));
        addSheetRow(body, R.drawable.ic_check, R.string.notify_permission_title,
                notificationPermissionLabel(), v -> openNotificationSettings());
        addSheetRow(body, R.drawable.ic_bell, R.string.menu_notify_test,
                getString(R.string.notify_test_desc), v -> {
                    dismissSheet();
                    sendTestNotification();
                });

        showSheet(R.string.menu_notify, body, true, null);
    }

    private void showFloatBehaviorDialog() {
        final String[] keys = {"summary_only", "start_only", "start_and_finish"};
        String[] labels = {
                getString(R.string.float_summary_only),
                getString(R.string.float_start_only),
                getString(R.string.float_start_finish),
        };
        int checked = 2;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(settings.islandFloatBehavior)) checked = i;
        }
        showChoiceSheet(R.string.opt_island_float, labels, checked,
                getString(R.string.float_hint), which -> {
                    settings.islandFloatBehavior = keys[which];
                    settings.save(MainActivity.this);
                    toast(getString(R.string.saved) + " · " + settings.floatBehaviorLabel());
                });
    }

    private String notificationPermissionLabel() {
        boolean granted = Build.VERSION.SDK_INT < 33
                || checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
        return granted ? getString(R.string.notify_permission_on)
                : getString(R.string.notify_permission_off);
    }

    private void openNotificationSettings() {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception error) {
            toast(error.getMessage() == null ? "无法打开通知设置" : error.getMessage());
        }
    }

    private void sendTestNotification() {
        final GUpdateNotify.State state = new GUpdateNotify.State();
        state.total = Math.max(1, allItems.size());
        state.scope = getString(R.string.scope_all, allItems.size());
        state.scopeCompact = getString(R.string.scope_all_compact, allItems.size());
        state.current = 0;
        GUpdateNotify.progress(this, state);
        main.postDelayed(() -> {
            state.current = state.total;
            state.stableUpdates = 1;
            state.preReleaseUpdates = 0;
            GUpdateNotify.completed(this, state);
        }, 1200);
        main.postDelayed(() -> {
            state.failed = 1;
            GUpdateNotify.completed(this, state);
        }, 3600);
        toast(getString(R.string.notify_test_sent));
    }

    // ------------------------------------------------------------ header

    private void updateHeader() {
        long last = TrackStore.lastCheckedAt(this);
        checkedAtView.setText(last <= 0 ? getString(R.string.never_checked) : Format.relative(last));
        boolean fallback = false;
        for (TrackedItem each : allItems) {
            if (each.atomFallback) {
                fallback = true;
                break;
            }
        }
        sourceView.setText(fallback ? "API·兜底" : "API");

        int stableTotal = 0;
        int stableLatest = 0;
        int preTotal = 0;
        int preLatest = 0;
        failedCount = 0;

        for (TrackedItem item : allItems) {
            if (!item.error.isEmpty()) failedCount++;
            if (!item.supported() || item.latestTag.isEmpty()) continue;
            String installed = installedVersion(item.packageName);
            boolean latest = !installed.isEmpty()
                    && VersionCompare.sameVersion(item.effectiveTag(), installed);
            if (item.preferPreRelease) {
                preTotal++;
                if (latest) preLatest++;
            } else {
                stableTotal++;
                if (latest) stableLatest++;
            }
        }

        updateTotalLabel();
        stableView.setText(getString(R.string.stat_stable, stableLatest, stableTotal));
        preView.setText(getString(R.string.stat_pre, preLatest, preTotal));
        failedView.setText(getString(R.string.stat_failed, failedCount));
        failedView.setAlpha(failedCount > 0 ? 1f : 0.6f);
        paintStatPills();

        styleFilterBar();
    }

    /** 让当前生效的那一枚数字胶囊看起来是生效的：和筛选栏用同一套「加粗 = 选中」约定。 */
    private void paintStatPills() {
        paintStatPill(totalView, filterMode == FILTER_ALL);
        paintStatPill(stableView, filterMode == FILTER_STABLE);
        paintStatPill(preView, filterMode == FILTER_PRE);
        paintStatPill(failedView, filterMode == FILTER_FAILED);
    }

    private void paintStatPill(TextView view, boolean on) {
        if (view == null) return;
        if (view.getPaint().isFakeBoldText() == on) return;
        view.getPaint().setFakeBoldText(on);
        view.invalidate();
    }

    /** 筛选中时头条数字改成「可见 / 总数」，列表变短这件事就有出处。 */
    private void updateTotalLabel() {
        int total = allItems.size();
        int visible = adapter == null ? total : adapter.getCount();
        totalView.setText(filterMode == FILTER_ALL || total == 0
                ? String.valueOf(total) : visible + "/" + total);
    }

    /**
     * A result that arrives after the activity is gone must not touch the view tree. Every delayed
     * or background hop checks this first; the platform one ("CalledFromWrongThreadException" on a
     * dead window) is not worth risk for two lines of defence.
     */
    private boolean gone() {
        return isFinishing() || isDestroyed();
    }

    private void setState(String text) {
        stateView.setText(text);
        stateView.setTextColor(Theme.textSecondary);
    }

    private void setState(String text, int color) {
        stateView.setText(text);
        stateView.setTextColor(color);
    }

    // ------------------------------------------------------------ list

    private void applyFilter() {
        List<TrackedItem> visible = new ArrayList<>();
        String needle = query.toLowerCase(Locale.ROOT);
        for (TrackedItem item : allItems) {
            if (!matchesFilter(item)) continue;
            if (!needle.isEmpty() && !matchesQuery(item, needle)) continue;
            visible.add(item);
        }
        Collections.sort(visible, comparator());
        if (orderAsc) Collections.reverse(visible);
        adapter.replace(visible);
        updateTotalLabel();

        boolean empty = visible.isEmpty();
        emptyStateView.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);
        findViewById(R.id.btnEmptyAction).setVisibility(allItems.isEmpty() ? View.VISIBLE : View.GONE);
        if (empty && !allItems.isEmpty() && !query.isEmpty()) {
            emptyView.setText("没有匹配「" + query + "」的条目");
        } else if (empty) {
            emptyView.setText(R.string.empty);
        }
    }

    private boolean matchesFilter(TrackedItem item) {
        switch (filterMode) {
            case FILTER_UPDATE:
                String installed = installedVersion(item.packageName);
                return !installed.isEmpty() && !item.latestTag.isEmpty()
                        && VersionCompare.isNewer(item.effectiveTag(), installed);
            case FILTER_FAILED:
                return !item.error.isEmpty();
            case FILTER_PRE:
                return item.preferPreRelease;
            case FILTER_STABLE:
                return !item.preferPreRelease;
            default:
                return true;
        }
    }

    private static boolean matchesQuery(TrackedItem item, String needle) {
        return item.displayName().toLowerCase(Locale.ROOT).contains(needle)
                || item.packageName.toLowerCase(Locale.ROOT).contains(needle)
                || item.repoKey().toLowerCase(Locale.ROOT).contains(needle);
    }

    private Comparator<TrackedItem> comparator() {
        Comparator<TrackedItem> installedFirst = (a, b) -> {
            boolean aInstalled = !installedVersion(a.packageName).isEmpty();
            boolean bInstalled = !installedVersion(b.packageName).isEmpty();
            if (aInstalled == bInstalled) return 0;
            return aInstalled ? -1 : 1;
        };
        return installedFirst.thenComparing(primaryComparator());
    }

    private Comparator<TrackedItem> primaryComparator() {
        if (sortMode == SORT_NAME) {
            return (a, b) -> a.displayName().compareToIgnoreCase(b.displayName());
        }
        if (sortMode == SORT_UPDATE) {
            return (a, b) -> {
                int ra = rank(a);
                int rb = rank(b);
                if (ra != rb) return ra - rb;
                return a.displayName().compareToIgnoreCase(b.displayName());
            };
        }
        return (a, b) -> Long.compare(b.checkedAt, a.checkedAt);
    }

    private int rank(TrackedItem item) {
        if (!item.error.isEmpty()) return 2;
        String installed = installedVersion(item.packageName);
        if (!installed.isEmpty() && !item.latestTag.isEmpty()
                && VersionCompare.isNewer(item.effectiveTag(), installed)) {
            return 0;
        }
        return 1;
    }

    /** Re-runs only the entries that failed last time, instead of all of them. */
    private void retryFailed() {
        List<TrackedItem> targets = new ArrayList<>();
        for (TrackedItem item : allItems) {
            if (!item.error.isEmpty() && item.supported()) targets.add(item);
        }
        if (targets.isEmpty()) {
            toast("没有需要重试的条目");
            return;
        }
        startCheck(targets, false);
    }

    /**
     * Sort basis and direction used to be two menu rows and two sheets; they are one decision, so
     * they are one sheet. Tapping any row applies immediately, no confirm step.
     */
    private void showSortSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView hint = sectionLabel(R.string.sort_title);
        body.addView(hint);
        final String[] labels = {
                getString(R.string.sort_recent),
                getString(R.string.sort_name),
                getString(R.string.sort_update),
        };
        for (int i = 0; i < labels.length; i++) {
            final int which = i;
            body.addView(choiceRow(labels[i], sortMode == which, v -> {
                dismissSheet();
                sortMode = which;
                settings.sortMode = which;
                settings.save(MainActivity.this);
                applyFilter();
                updateHeader();
            }));
        }
        body.addView(sectionLabel(R.string.menu_order));
        for (int i = 0; i < 2; i++) {
            final boolean ascending = i == 0;
            body.addView(choiceRow(
                    getString(ascending ? R.string.order_asc : R.string.order_desc),
                    orderAsc == ascending, v -> {
                        dismissSheet();
                        orderAsc = ascending;
                        settings.orderAsc = orderAsc;
                        settings.save(MainActivity.this);
                        applyFilter();
                        updateHeader();
                    }));
        }
        showSheet(R.string.menu_sort, body, false, null);
    }

    /**
     * Four filters, laid out flat in the header instead of behind a sheet. They are mutually
     * exclusive and cheap to switch, so a segmented row is one tap shorter than open/pick/close,
     * and the current filter is always visible without opening anything.
     */
    private void buildFilterBar() {
        int[] modes = {FILTER_ALL, FILTER_STABLE, FILTER_UPDATE, FILTER_FAILED, FILTER_PRE};
        int[] labels = {R.string.seg_all, R.string.seg_stable, R.string.seg_update,
                R.string.seg_failed, R.string.seg_pre};
        for (int i = 0; i < modes.length; i++) {
            final int mode = modes[i];
            TextView cell = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            cell.setLayoutParams(lp);
            cell.setGravity(Gravity.CENTER);
            cell.setText(labels[i]);
            cell.setTextSize(12f);
            cell.setMinHeight(dp(28));
            cell.setPadding(0, dp(5), 0, dp(5));
            cell.setOnClickListener(v -> setFilter(mode, true));
            filterCells[i] = cell;
            filterBar.addView(cell);
        }
        styleFilterBar();
    }

    /** 胶囊点击：同一枚再点一次就回到「全部」，和 Fork 页的统计胶囊同一套手感。 */
    private void toggleFilter(int mode) {
        setFilter(filterMode == mode ? FILTER_ALL : mode, true);
    }

    private void setFilter(int mode, boolean notify) {
        if (filterMode == mode) return;
        filterMode = mode;
        settings.filterMode = mode;
        settings.save(this);
        styleFilterBar();
        applyFilter();
        updateHeader();
    }

    private void styleFilterBar() {
        int[] modes = {FILTER_ALL, FILTER_STABLE, FILTER_UPDATE, FILTER_FAILED, FILTER_PRE};
        for (int i = 0; i < filterCells.length; i++) {
            TextView cell = filterCells[i];
            if (cell == null) continue;
            boolean on = filterMode == modes[i];
            cell.setTextColor(on ? Theme.textPrimary : Theme.textSecondary);
            cell.setBackgroundResource(on ? R.drawable.bg_seg_on : 0);
            cell.getPaint().setFakeBoldText(on);
            cell.invalidate();
        }
    }

    // ------------------------------------------------------------ menu sheet

    /** 顶栏刷新：在「Fork 跟进」页就刷 Fork，在「软件更新」页就重新检测一遍。 */
    private void onHeaderRefresh() {
        if (forkMode && forkPane != null) {
            forkPane.refreshNow();
            return;
        }
        if (checking) {
            toast("正在检测，等这次跑完");
            return;
        }
        if (forkPane != null) {
            forkPane.skipPendingKickoff();
        }
        startCheck(allItems, false);
    }

    private void showMenu() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, 0, 0, dp(10));
        actions.addView(quickAction(R.drawable.ic_add, R.string.add_link_title, v -> {
            dismissSheet();
            showAddSheet("");
        }), weightParams());
        actions.addView(quickAction(R.drawable.ic_share, R.string.export_title, v -> {
            dismissSheet();
            showExportSheet();
        }), weightParams());
        actions.addView(quickAction(R.drawable.ic_download, R.string.import_title, v -> {
            dismissSheet();
            pickFile();
        }), weightParams());
        actions.addView(quickAction(R.drawable.ic_star, R.string.menu_starlist, v -> {
            dismissSheet();
            showStarList();
        }), weightParams());
        body.addView(actions);

        // 顺序按「多久动一次」排：天天点的在上面，配完就不用管的沉到底。
        addSheetRow(body, R.drawable.ic_swap, R.string.menu_sort,
                sortLabel() + " · " + (orderAsc ? getString(R.string.order_asc)
                        : getString(R.string.order_desc)), v -> {
                    dismissSheet();
                    showSortSheet();
                });
        addSheetRow(body, R.drawable.ic_check, R.string.menu_check_settings,
                "预发行 / 资源过滤 / 外部下载", v -> {
                    dismissSheet();
                    showCheckSettings();
                });
        addSheetRow(body, R.drawable.ic_share, R.string.menu_fetch_mode,
                TextUtils.isEmpty(TrackStore.token(this)) ? "未填写 · 限流自动兜底" : "已填写 · 限流自动兜底", v -> {
                    dismissSheet();
                    showFetchSheet();
                });
        addSheetRow(body, R.drawable.ic_refresh, R.string.menu_auto_check,
                settings.autoCheckOnLaunch ? "开 · 打开就检测一遍"
                        : "关 · 只在手动刷新时检测", v -> {
                    settings.autoCheckOnLaunch = !settings.autoCheckOnLaunch;
                    settings.save(this);
                    dismissSheet();
                    Toast.makeText(this, settings.autoCheckOnLaunch
                            ? "冷启动会自动检测，Fork 页也照旧"
                            : "冷启动和 Fork 页都不再自动检测", Toast.LENGTH_SHORT).show();
                });
        if (failedCount > 0) {
            addSheetRow(body, R.drawable.ic_refresh, R.string.menu_retry_failed,
                    getString(R.string.menu_retry_failed_count, failedCount), v -> {
                        dismissSheet();
                        retryFailed();
                    });
        }
        addSheetRow(body, R.drawable.ic_clock, R.string.menu_history, "最近 30 次", v -> {
            dismissSheet();
            showHistory();
        });
        addSheetRow(body, R.drawable.ic_check, R.string.menu_display_mode, Theme.label(settings),
                v -> {
                    dismissSheet();
                    showDisplayModeDialog();
                });
        addSheetRow(body, R.drawable.ic_bell, R.string.menu_notify,
                notifySummary(), v -> {
                    dismissSheet();
                    showNotifySettings();
                });
        addSheetRow(body, R.drawable.ic_bug, R.string.menu_debug, "复制 / 导出", v -> {
            dismissSheet();
            showDebug();
        });
        // 权限：装好就不再动的那种，放最后。
        addSheetRow(body, R.drawable.ic_check, R.string.menu_permissions, Perm.summary(this), v -> {
            dismissSheet();
            startActivity(new Intent(this, PermissionsActivity.class));
        });

        showSheet(R.string.menu, body, false, null);
    }

    private interface IntSink {
        void onPick(int index);
    }

    /** Same bottom-sheet grammar as the main menu: one row per option, tick on the active one. */
    private void showChoiceSheet(int titleRes, String[] labels, int checked, String hint,
                                 final IntSink sink) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        if (hint != null) {
            TextView note = new TextView(this);
            note.setText(hint);
            note.setTextColor(Theme.textSecondary);
            note.setTextSize(11.5f);
            note.setPadding(dp(10), 0, dp(10), dp(6));
            body.addView(note);
        }
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            body.addView(choiceRow(labels[i], i == checked, v -> {
                dismissSheet();
                sink.onPick(index);
            }));
        }
        showSheet(titleRes, body, false, null);
    }

    View choiceRow(String label, boolean checked, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(13), dp(16), dp(13));
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(15f);
        text.setTextColor(checked ? Theme.good : Theme.textPrimary);
        row.addView(text, weightParams());
        TextView mark = new TextView(this);
        mark.setText(checked ? "\u2713" : "");
        mark.setTextColor(Theme.good);
        mark.setTextSize(15f);
        row.addView(mark);
        GradientDrawable rowShape = new GradientDrawable();
        rowShape.setColor(0x00000000);
        rowShape.setCornerRadius(dp(12));
        row.setBackground(Ui.ripple(this, rowShape, 12));
        row.setOnClickListener(listener);
        return row;
    }

    private CharSequence sortLabel() {
        if (sortMode == SORT_NAME) return getString(R.string.sort_name);
        if (sortMode == SORT_UPDATE) return getString(R.string.sort_update);
        return getString(R.string.sort_recent);
    }

    private void showHistory() {
        List<String> history = TrackStore.history(this);
        StringBuilder sb = new StringBuilder();
        if (history.isEmpty()) {
            sb.append(getString(R.string.history_empty));
        } else {
            int limit = Math.min(history.size(), 12);
            for (int i = 0; i < limit; i++) {
                String[] parts = history.get(i).split("\\|");
                if (parts.length < 3) continue;
                long time = 0L;
                try {
                    time = Long.parseLong(parts[0]);
                } catch (NumberFormatException ignored) {
                }
                sb.append(Format.clock(time))
                        .append("   成功 ").append(parts[1])
                        .append(" · 失败 ").append(parts[2]);
                if (parts.length > 3 && !parts[3].trim().isEmpty()) {
                    sb.append("\n        有新版：").append(parts[3]);
                }
                sb.append('\n');
            }
        }
        Ui.message(this, getString(R.string.history_title), sb.toString().trim());
    }

    private void showDebug() {
        final String text = debugText();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(2), 0, dp(2));

        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(12f);
        view.setTextColor(Theme.textPrimary);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setLineSpacing(dp(4), 1f);
        view.setBackgroundResource(R.drawable.bg_header);
        int pad = dp(14);
        view.setPadding(pad, pad, pad, pad);
        body.addView(view);

        addSheetRow(body, R.drawable.ic_share, R.string.debug_copy, "整段文本进剪贴板", v -> {
            copy(text);
            toast("诊断信息已复制");
        });
        addSheetRow(body, R.drawable.ic_download, R.string.debug_export,
                "写进 下载/" + DownloadHelper.FOLDER, v -> {
                    dismissSheet();
                    exportDebug(text);
                });

        showSheet(R.string.debug_title, body, false, null);
    }

    /** 诊断正文：一行一件事，能直接贴进 issue 或聊天窗口。 */
    private String debugText() {
        StringBuilder sb = new StringBuilder();
        sb.append("G-Update ").append(appVersion()).append('\n');
        sb.append("机型 ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE)
                .append("（SDK ").append(Build.VERSION.SDK_INT).append("）\n");
        sb.append("时间 ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date())).append('\n');
        sb.append("跟踪项 ").append(allItems.size()).append(" 项\n");
        sb.append("抓取方式 GitHub API（403 时自动 Atom 兜底）")
                .append(TextUtils.isEmpty(TrackStore.token(this)) ? "（无 token）" : "（已填 token）")
                .append('\n');
        sb.append("上次检测 ").append(TrackStore.lastCheckedAt(this) <= 0
                ? "从未" : Format.clock(TrackStore.lastCheckedAt(this))).append('\n');
        int errors = 0;
        for (TrackedItem item : allItems) {
            if (!item.error.isEmpty()) errors++;
        }
        sb.append("失败项 ").append(errors).append(" 项\n");
        sb.append("GitHub 额度 ").append(UpdateChecker.rateSummary()).append('\n');
        sb.append("权限 ").append(Perm.summary(this)).append('\n');
        sb.append("显示模式 ").append(Theme.label(settings))
                .append(" · 启动检测 ").append(settings.autoCheckOnLaunch ? "开" : "关")
                .append(" · 外部下载 ").append(settings.externalDownload ? "开" : "关").append('\n');
        if (errors > 0) {
            sb.append("\n最近错误\n");
            int shown = 0;
            for (TrackedItem item : allItems) {
                if (item.error.isEmpty()) continue;
                sb.append("· ").append(item.displayName()).append("：").append(item.error).append('\n');
                if (++shown >= 8) break;
            }
        }
        String crash = Crash.latest(this);
        sb.append("\n上次崩溃 ").append(crash.isEmpty() ? "无" : "有记录").append('\n');
        if (!crash.isEmpty()) {
            sb.append(crash.length() > 1200 ? crash.substring(0, 1200) + "\n…" : crash);
        }
        return sb.toString();
    }

    private String appVersion() {
        try {
            android.content.pm.PackageInfo info =
                    getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "?" : info.versionName;
        } catch (Exception ignored) {
            return "?";
        }
    }

    /** 导出成 txt：Q 以上走 MediaStore 写「下载/G-Update」，更老的直接写公共目录。 */
    private void exportDebug(String text) {
        String name = "gupdate-debug-"
                + new SimpleDateFormat("yyMMdd-HHmm", Locale.CHINA).format(new Date()) + ".txt";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS + "/" + DownloadHelper.FOLDER);
                Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException("无法创建文件");
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new IOException("无法写入文件");
                try {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                } finally {
                    out.close();
                }
            } else {
                File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS), DownloadHelper.FOLDER);
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建目录");
                java.io.FileWriter writer = new java.io.FileWriter(new File(dir, name));
                try {
                    writer.write(text);
                } finally {
                    writer.close();
                }
            }
            toast("已导出到 下载/" + DownloadHelper.FOLDER + "/" + name);
        } catch (Exception error) {
            Crash.note(this, "导出诊断失败 " + error);
            toast("导出失败，已改为复制");
            copy(text);
        }
    }

    // ------------------------------------------------------------ check settings sheet

    private void showCheckSettings() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(summaryBox());
        body.addView(sectionLabel(R.string.check_strategy));

        addToggle(body, R.string.opt_prerelease_all, R.string.opt_prerelease_all_desc,
                settings.prereleaseAll, value -> settings.prereleaseAll = value);
        addToggle(body, R.string.opt_prerelease_sub, R.string.opt_prerelease_sub_desc,
                settings.prereleaseSub, value -> settings.prereleaseSub = value);
        addToggle(body, R.string.opt_aggressive, R.string.opt_aggressive_desc,
                settings.aggressiveFilter, value -> settings.aggressiveFilter = value);
        addToggle(body, R.string.opt_precise, R.string.opt_precise_desc,
                settings.preciseVersion, value -> settings.preciseVersion = value);
        addToggle(body, R.string.opt_scan_system, R.string.opt_scan_system_desc,
                settings.scanSystem, value -> settings.scanSystem = value);
        addToggle(body, R.string.opt_deep, R.string.opt_deep_desc,
                settings.deepProfile, value -> settings.deepProfile = value);

        body.addView(sectionLabel(R.string.download_section));
        addToggle(body, R.string.opt_external_download, R.string.opt_external_download_desc,
                settings.externalDownload, value -> {
                    settings.externalDownload = value;
                    settings.save(this);
                });

        showSheet(R.string.menu_check_settings, body, true, null);
    }

    private View summaryBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_header);
        int pad = dp(14);
        box.setPadding(pad, pad, pad, pad);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.current_settings);
        title.setTextColor(Theme.accent);
        title.setTextSize(16f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        titleRow.addView(title, weightParams());
        TextView synced = new TextView(this);
        synced.setText(R.string.settings_synced);
        synced.setTextColor(Theme.good);
        synced.setTextSize(11f);
        synced.setBackgroundResource(R.drawable.bg_chip);
        synced.setPadding(dp(9), dp(3), dp(9), dp(3));
        titleRow.addView(synced);
        box.addView(titleRow);

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setPadding(0, dp(10), 0, 0);
        first.addView(summaryCell(R.string.settings_tracked, allItems.size() + " 项"));
        first.addView(summaryCell(R.string.settings_fetch, "API + Atom 兜底"));
        box.addView(first);

        LinearLayout second = new LinearLayout(this);
        second.setOrientation(LinearLayout.HORIZONTAL);
        second.setPadding(0, dp(8), 0, 0);
        second.addView(summaryCell(R.string.settings_entry, getString(R.string.settings_registered)));
        second.addView(summaryCell(R.string.settings_scope, "Release"));
        box.addView(second);
        return box;
    }

    private View summaryCell(int labelRes, String value) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setBackgroundResource(R.drawable.bg_box);
        cell.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextColor(Theme.textSecondary);
        label.setTextSize(11f);
        cell.addView(label);
        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextColor(Theme.textPrimary);
        valueView.setTextSize(13f);
        valueView.setTypeface(null, android.graphics.Typeface.BOLD);
        cell.addView(valueView);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(dp(4), 0, dp(4), 0);
        cell.setLayoutParams(params);
        return cell;
    }

    // ------------------------------------------------------------ fetch sheet

    /**
     * Token only. Atom is no longer a mode the user picks — the checker falls back to it by itself
     * when the API quota is gone, so exposing it as an option only invited a wrong choice.
     */
    void showFetchSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(summaryBox());

        TextView explain = new TextView(this);
        explain.setText(R.string.fetch_explain);
        explain.setTextColor(Theme.textSecondary);
        explain.setTextSize(12f);
        explain.setLineSpacing(dp(3), 1f);
        explain.setBackgroundResource(R.drawable.bg_box);
        explain.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams explainParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        explainParams.topMargin = dp(10);
        body.addView(explain, explainParams);

        TextView tokenLabel = new TextView(this);
        tokenLabel.setText(R.string.token_title);
        tokenLabel.setTextColor(Theme.textSecondary);
        tokenLabel.setTextSize(12f);
        tokenLabel.setPadding(0, dp(12), 0, dp(6));
        body.addView(tokenLabel);

        final EditText tokenInput = new EditText(this);
        tokenInput.setHint(R.string.token_hint);
        tokenInput.setText(TrackStore.token(this));
        tokenInput.setTextColor(Theme.textPrimary);
        tokenInput.setTextSize(13f);
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setBackgroundResource(R.drawable.bg_box);
        tokenInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        body.addView(tokenInput);

        TextView quota = new TextView(this);
        quota.setText("当前额度：" + UpdateChecker.rateSummary());
        quota.setTextColor(Theme.textFaint);
        quota.setTextSize(11.5f);
        quota.setPadding(dp(2), dp(8), 0, 0);
        body.addView(quota);

        TextView clear = new TextView(this);
        clear.setText("清除 Token");
        clear.setTextColor(Theme.danger);
        clear.setTextSize(12.5f);
        clear.setPadding(dp(2), dp(12), 0, dp(4));
        clear.setOnClickListener(v -> {
            tokenInput.setText("");
            TrackStore.setToken(this, "");
            UpdateChecker.resetBudget();
            settings.save(this);
            updateHeader();
            toast("Token 已清除，将按每小时 60 次运行，超限时用 Atom 兜底");
        });
        body.addView(clear);

        showSheet(R.string.fetch_title, body, false, () -> {
            String value = tokenInput.getText().toString().trim();
            boolean replaced = !value.equals(TrackStore.token(this));
            TrackStore.setToken(this, value);
            if (replaced) UpdateChecker.resetBudget();
            updateHeader();
            toast(getString(R.string.saved));
            if (forkMode && forkPane != null) forkPane.onTokenChanged();
            if (value.isEmpty()) {
                quota.setText("当前额度：" + UpdateChecker.rateSummary());
            } else if (replaced) {
                quota.setText(R.string.token_checking);
                quota.setTextColor(Theme.textFaint);
                worker.execute(() -> {
                    String summary = null;
                    String failure = null;
                    try {
                        String[] probe = UpdateChecker.probeToken(value);
                        summary = getString(R.string.token_ok, probe[0],
                                Integer.parseInt(probe[1]), Integer.parseInt(probe[2]));
                    } catch (Exception error) {
                        failure = messageOf(error);
                    }
                    final String ok = summary;
                    final String bad = failure;
                    main.post(() -> {
                        if (isFinishing()) return;
                        if (ok != null) {
                            quota.setText(ok);
                            quota.setTextColor(Theme.good);
                        } else {
                            quota.setText(getString(R.string.token_bad, bad));
                            quota.setTextColor(Theme.danger);
                        }
                    });
                });
            }
        });
    }

    // ------------------------------------------------------------ star list

    private void showStarList() {
        startActivityForResult(new Intent(this, StarListActivity.class), REQ_STAR);
    }

    @Override
    public void onBackPressed() {
        if (sheetOverlay != null) {
            dismissSheet();
            return;
        }
        if (forkMode) {
            setForkMode(false);
            return;
        }
        if (selectionMode) {
            exitSelection();
            return;
        }
        if (!query.isEmpty()) {
            searchInput.setText("");
            searchInput.clearFocus();
            hideKeyboard();
            return;
        }
        if (searchInput.hasFocus()) {
            searchInput.clearFocus();
            hideKeyboard();
            return;
        }
        if (!expanded.isEmpty()) {
            expanded.clear();
            adapter.notifyDataSetChanged();
            return;
        }
        super.onBackPressed();
    }

    private void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
    }

    // ------------------------------------------------------------ multi select

    private void enterSelection(TrackedItem item) {
        selectionMode = true;
        selection.clear();
        if (item != null) selection.add(item.id);
        selectionBar.setVisibility(View.VISIBLE);
        adapter.applySelection(true, selection);
        updateSelectionBar();
    }

    private void toggleSelection(TrackedItem item) {
        if (!selection.remove(item.id)) selection.add(item.id);
        if (selection.isEmpty()) {
            exitSelection();
            return;
        }
        adapter.applySelection(true, selection);
        updateSelectionBar();
    }

    private void selectAllVisible() {
        boolean all = selection.size() == adapter.getCount();
        selection.clear();
        if (!all) {
            for (int i = 0; i < adapter.getCount(); i++) {
                selection.add(adapter.getItem(i).id);
            }
        }
        adapter.applySelection(true, selection);
        updateSelectionBar();
    }

    private void exitSelection() {
        selectionMode = false;
        selection.clear();
        selectionBar.setVisibility(View.GONE);
        adapter.applySelection(false, selection);
    }

    private void updateSelectionBar() {
        selectionCountView.setText("已选 " + selection.size());
        ((TextView) findViewById(R.id.btnSelectAll)).setText(
                selection.size() == adapter.getCount() && adapter.getCount() > 0
                        ? getString(R.string.select_all_off) : getString(R.string.select_all));
    }

    private List<TrackedItem> selectedItems() {
        List<TrackedItem> picked = new ArrayList<>();
        for (TrackedItem item : allItems) {
            if (selection.contains(item.id)) picked.add(item);
        }
        return picked;
    }

    private void checkSelection() {
        List<TrackedItem> picked = selectedItems();
        if (picked.isEmpty()) return;
        exitSelection();
        startCheck(picked, false);
    }

    private void deleteSelection() {
        final List<TrackedItem> picked = selectedItems();
        if (picked.isEmpty()) return;
        Ui.confirm(this, "删除跟踪项", "删除选中的 " + picked.size() + " 项？", () -> {
            allItems.removeAll(picked);
            TrackStore.save(this, allItems);
            exitSelection();
            updateHeader();
            applyFilter();
            showUndo("已删除 " + picked.size() + " 项", () -> {
                allItems.addAll(picked);
                TrackStore.save(this, allItems);
                updateHeader();
                applyFilter();
            });
        });
    }

    @Override
    public void onStatusClick(TrackedItem item) {
        showBindPicker(item);
    }

    // ------------------------------------------------------------ undo bar

    private Runnable pendingUndo;
    private View undoBar;
    private final Handler undoHandler = new Handler(Looper.getMainLooper());

    private void showUndo(String text, final Runnable restore) {
        final ViewGroup root = findViewById(android.R.id.content);
        if (undoBar != null) {
            root.removeView(undoBar);
            undoBar = null;
        }
        pendingUndo = restore;

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(14);
        bar.setPadding(pad, pad, pad, pad);

        TextView message = new TextView(this);
        message.setText(text);
        message.setTextColor(Theme.textSecondary);
        message.setTextSize(13);
        LinearLayout.LayoutParams messageParams =
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bar.addView(message, messageParams);

        TextView action = new TextView(this);
        action.setText(R.string.undo);
        action.setTextColor(Theme.accent);
        action.setTextSize(13);
        action.setTypeface(action.getTypeface(), android.graphics.Typeface.BOLD);
        action.setPadding(dp(10), dp(6), dp(4), dp(6));
        action.setOnClickListener(v -> {
            if (pendingUndo != null) pendingUndo.run();
            hideUndo();
        });
        bar.addView(action);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM;
        params.setMargins(dp(12), 0, dp(12), dp(16));
        root.addView(bar, params);
        undoBar = bar;
        bar.setTranslationY(dp(24));
        bar.setAlpha(0f);
        bar.animate().translationY(0f).alpha(1f).setDuration(160).start();

        undoHandler.removeCallbacksAndMessages(null);
        undoHandler.postDelayed(this::hideUndo, 5000);
    }

    private void hideUndo() {
        undoHandler.removeCallbacksAndMessages(null);
        pendingUndo = null;
        if (undoBar != null) {
            final View bar = undoBar;
            undoBar = null;
            ViewGroup root = findViewById(android.R.id.content);
            bar.animate().alpha(0f).translationY(dp(24)).setDuration(140)
                    .withEndAction(() -> root.removeView(bar)).start();
        }
    }

    private int indexOf(String id) {
        for (int i = 0; i < allItems.size(); i++) {
            if (allItems.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    // ------------------------------------------------------------ add by link

    /**
     * The sheet is shared with the star importer ({@link AddLinkSheet}); this screen only decides
     * what happens to the result: a repo gets watched, a star page opens the importer.
     */
    private void showAddSheet(String prefill) {
        AddLinkSheet.show(this, screen, prefill, new AddLinkSheet.Host() {
            @Override
            public boolean isTracked(RepoLink link) {
                return RepoAdd.isTracked(MainActivity.this, link);
            }

            @Override
            public void onRepo(RepoLink link) {
                addRepoByLink(link);
            }

            @Override
            public void onStars(RepoLink link) {
                openStarListFor(link);
            }
        });
    }

    /**
     * Validates the repo, then writes the entry and immediately checks that one item, so the row
     * shows a version instead of "从未检查" after adding.
     */
    private void addRepoByLink(final RepoLink link) {
        setState("正在确认 " + link.owner + "/" + link.repo + "…");
        worker.execute(() -> {
            final UpdateChecker.Probe probe =
                    UpdateChecker.probeRepo(link.owner, link.repo, TrackStore.token(this));
            final TrackedItem added = probe.found ? RepoAdd.add(this, link) : null;
            main.post(() -> {
                setState(getString(R.string.state_idle));
                if (!probe.found) {
                    toast(getString(R.string.add_link_failed, probe.message));
                    return;
                }
                if (added == null) {
                    toast(getString(R.string.add_link_duplicate, link.owner + "/" + link.repo));
                    return;
                }
                allItems.clear();
                allItems.addAll(TrackStore.load(this));
                updateHeader();
                applyFilter();
                toast(getString(R.string.add_link_done, link.owner + "/" + link.repo)
                        + (probe.message.isEmpty() ? "" : " · " + probe.message));
                startCheck(Collections.singletonList(added), true);
            });
        });
    }

    /** The other two shapes of a GitHub link are star imports, so they open that page preloaded. */
    private void openStarListFor(RepoLink link) {
        Intent intent = new Intent(this, StarListActivity.class);
        if (link.kind == RepoLink.LIST) {
            intent.putExtra(StarListActivity.EXTRA_SOURCE, StarListActivity.SOURCE_LIST);
            intent.putExtra(StarListActivity.EXTRA_QUERY,
                    "https://github.com/stars/" + link.owner + "/lists/" + link.listId);
        } else {
            intent.putExtra(StarListActivity.EXTRA_SOURCE, StarListActivity.SOURCE_USER);
            intent.putExtra(StarListActivity.EXTRA_QUERY, link.owner);
        }
        startActivityForResult(intent, REQ_STAR);
    }

    // ------------------------------------------------------------ sheet plumbing

    private void showSheet(int titleRes, View body, boolean tall, final Runnable onSave) {
        showSheetText(getString(titleRes), body, tall, onSave);
    }

    /** 同一个底部面板，标题直接给字符串：Fork 页的菜单没有对应的 string 资源。 */
    void showSheetText(CharSequence titleText, View body, boolean tall, final Runnable onSave) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet);
        root.setPadding(dp(4), dp(4), dp(4), dp(12));

        LinearLayout handleWrap = new LinearLayout(this);
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, dp(7), 0, dp(3));
        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(Theme.stroke);
        handleBg.setCornerRadius(dp(2));
        handle.setBackground(handleBg);
        handleWrap.addView(handle, new LinearLayout.LayoutParams(dp(38), dp(4)));
        root.addView(handleWrap);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(10), 0, dp(10), dp(6));

        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_close);
        close.setImageTintList(ColorStateList.valueOf(Theme.iconTint));
        close.setBackgroundResource(R.drawable.bg_float);
        close.setPadding(dp(8), dp(8), dp(8), dp(8));
        close.setOnClickListener(v -> dismissSheet());
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(dp(36), dp(36));
        buttonParams.setMargins(dp(4), dp(4), dp(4), dp(4));
        head.addView(close, buttonParams);

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(17f);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(title, weightParams());

        ImageView done = new ImageView(this);
        done.setImageResource(R.drawable.ic_check);
        done.setImageTintList(ColorStateList.valueOf(Theme.accent));
        done.setBackgroundResource(R.drawable.bg_float);
        done.setPadding(dp(9), dp(9), dp(9), dp(9));
        done.setOnClickListener(v -> {
            if (onSave != null) onSave.run();
            dismissSheet();
        });
        head.addView(done, buttonParams);
        root.addView(head);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout padded = new LinearLayout(this);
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
        final FrameLayout overlay = new FrameLayout(this);
        // Lighter than a normal scrim: the blur already separates the sheet from the list.
        overlay.setBackgroundColor(0x42000000);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> dismissSheet());

        FrameLayout.LayoutParams rootParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rootParams.gravity = Gravity.BOTTOM;
        root.setClickable(true);
        root.setOnClickListener(v -> {
        });
        overlay.addView(root, rootParams);

        // The card reaches the physical bottom edge (it is glass, the pill floats on it), but its
        // last row must stay above the gesture bar, so the inset is padding, not a gap.
        int navInset = Edge.navBottom(this.getWindow().getDecorView());
        root.setPadding(dp(4), dp(4), dp(4), Math.max(navInset + dp(10), dp(14)));

        ViewGroup host = findViewById(android.R.id.content);
        host.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheetOverlay = overlay;

        Glass.blur(forkMode && forkRoot != null ? forkRoot : screen);

        overlay.setAlpha(0f);
        root.setTranslationY(dp(24));
        overlay.animate().alpha(1f).setDuration(160).start();
        root.animate().translationY(0f).setDuration(180).start();

        final int maxHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.84f);        root.post(() -> capSheet(root, head, scroll, maxHeight, tall));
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

    void closeSheet() {
        dismissSheet();
    }

    private void dismissSheet() {
        final View overlay = sheetOverlay;
        sheetOverlay = null;
        if (overlay == null) return;
        overlay.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
            Glass.clear(screen);
            if (forkRoot != null) Glass.clear(forkRoot);
        }).start();
    }

    private View quickAction(int iconRes, int labelRes, View.OnClickListener listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, dp(10), 0, dp(10));
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Theme.textPrimary));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        iconParams.gravity = Gravity.CENTER;
        box.addView(icon, iconParams);
        TextView label = new TextView(this);
        label.setText(labelRes);
        label.setTextColor(Theme.textSecondary);
        label.setTextSize(11.5f);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(6), 0, 0);
        box.addView(label);
        box.setOnClickListener(listener);
        return box;
    }

    private void addSheetRow(LinearLayout parent, int iconRes, int titleRes, String subtitle,
                             View.OnClickListener listener) {
        addSheetRowText(parent, iconRes, getString(titleRes), subtitle, listener);
    }

    /** 同一条菜单行，标题是字符串而不是资源 id。 */
    void addSheetRowText(LinearLayout parent, int iconRes, CharSequence titleText, String subtitle,
                         View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(10), dp(8), dp(10));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Theme.textSecondary));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconParams.setMargins(dp(4), 0, dp(14), 0);
        row.addView(icon, iconParams);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(15f);
        texts.addView(title);
        TextView sub = new TextView(this);
        sub.setText(subtitle);
        sub.setTextColor(Theme.textSecondary);
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(2), 0, 0);
        texts.addView(sub);
        row.addView(texts, weightParams());

        TextView arrow = new TextView(this);
        arrow.setText("\u203a");
        arrow.setTextColor(Theme.textFaint);
        arrow.setTextSize(18f);
        row.addView(arrow);

        GradientDrawable sheetShape = new GradientDrawable();
        sheetShape.setColor(0x00000000);
        sheetShape.setCornerRadius(dp(12));
        row.setBackground(Ui.ripple(this, sheetShape, 12));
        row.setOnClickListener(listener);
        parent.addView(row);
    }

    private void addToggle(LinearLayout parent, int titleRes, int descRes, boolean value,
                           final BoolSink sink) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(12), dp(4), dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(15f);
        texts.addView(title);
        TextView desc = new TextView(this);
        desc.setText(descRes);
        desc.setTextColor(Theme.textSecondary);
        desc.setTextSize(11.5f);
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts, weightParams());

        Switch toggle = new Switch(this);
        toggle.setChecked(value);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            sink.set(checked);
            settings.save(this);
        });
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row);
    }

    private void addToggleText(LinearLayout parent, int titleRes, CharSequence descText,
                               boolean value, final BoolSink sink) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(12), dp(4), dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(Theme.textPrimary);
        title.setTextSize(15f);
        texts.addView(title);
        TextView desc = new TextView(this);
        desc.setText(descText);
        desc.setTextColor(Theme.textSecondary);
        desc.setTextSize(11.5f);
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(3), 0, 0);
        texts.addView(desc);
        row.addView(texts, weightParams());

        Switch toggle = new Switch(this);
        toggle.setChecked(value);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            sink.set(checked);
            settings.save(this);
        });
        row.addView(toggle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row);
    }

    private interface BoolSink {
        void set(boolean value);
    }

    TextView sectionLabel(int textRes) {
        TextView label = new TextView(this);
        label.setText(textRes);
        label.setTextColor(Theme.textPrimary);
        label.setTextSize(16f);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setPadding(dp(2), dp(12), 0, dp(4));
        return label;
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    // ------------------------------------------------------------ row actions

    @Override
    public void onCheck(TrackedItem item) {
        List<TrackedItem> one = new ArrayList<>();
        one.add(item);
        startCheck(one, true);
    }

    @Override
    public void onMore(final TrackedItem item, View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.menu_open_repo);
        menu.getMenu().add(0, 2, 1, R.string.menu_copy);
        menu.getMenu().add(0, 3, 2, R.string.menu_copy_pkg);
        if (!item.assets.isEmpty()) {
            menu.getMenu().add(0, 7, 3, R.string.menu_probe);
        }
        if (item.ignoredCurrent()) {
            menu.getMenu().add(0, 9, 4, "取消忽略 " + item.effectiveTag());
        } else if (!item.latestTag.isEmpty()) {
            menu.getMenu().add(0, 8, 4, "忽略 " + item.effectiveTag());
        }
        menu.getMenu().add(0, 5, 4, R.string.menu_bind);
        if (!TextUtils.isEmpty(item.packageName)) {
            menu.getMenu().add(0, 6, 4, R.string.menu_unbind);
        }
        menu.getMenu().add(0, 4, 5, R.string.menu_remove);
        menu.setOnMenuItemClickListener(entry -> {
            switch (entry.getItemId()) {
                case 1:
                    openUrl(item.repoUrl);
                    return true;
                case 2:
                    copy(item.repoKey());
                    return true;
                case 3:
                    if (TextUtils.isEmpty(item.packageName)) {
                        toast("这条没有包名");
                    } else {
                        copy(item.packageName);
                    }
                    return true;
                case 7:
                    probeAssetPackage(item);
                    return true;
                case 8:
                    item.ignoredTag = item.effectiveTag();
                    TrackStore.save(MainActivity.this, allItems);
                    adapter.notifyDataSetChanged();
                    updateHeader();
                    toast("已忽略 " + item.ignoredTag + "，出现新版本会重新提示");
                    return true;
                case 9:
                    item.ignoredTag = "";
                    TrackStore.save(MainActivity.this, allItems);
                    adapter.notifyDataSetChanged();
                    updateHeader();
                    toast("已取消忽略");
                    return true;
                case 5:
                    showBindPicker(item);
                    return true;
                case 6:
                    item.packageName = "";
                    item.pkgMatch = "";
                    TrackStore.save(MainActivity.this, allItems);
                    adapter.notifyDataSetChanged();
                    updateHeader();
                    toast(getString(R.string.bind_cleared));
                    return true;
                case 4:
                    confirmRemove(item);
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    @Override
    public void onExpandToggle(TrackedItem item) {
        boolean open = !expanded.contains(item.id);
        if (open) {
            expanded.add(item.id);
        } else {
            expanded.remove(item.id);
        }
        adapter.setExpanded(item.id, open);
        updateHeader();
    }

    @Override
    public void onOpenRelease(TrackedItem item) {
        openUrl(item.effectiveUrl());
    }

    @Override
    public void onOpenAsset(TrackedItem item, TrackedItem.Asset asset) {
        openUrl(asset.url);
    }

    @Override
    public void onDownloadAsset(TrackedItem item, TrackedItem.Asset asset) {
        downloadAsset(item, asset);
    }

    /** Built-in download via DownloadManager; the receiver below prompts to install when done. */
    private void downloadAsset(TrackedItem item, TrackedItem.Asset asset) {
        String name = asset.name == null ? "" : asset.name.toLowerCase(Locale.ROOT);
        if (!name.endsWith(".apk")) {
            toast("这个文件不是 APK，交给浏览器处理");
            openUrl(asset.url);
            return;
        }
        // 外部下载器开关：开着就不碰内置下载，直接把直链丢给系统浏览器，
        // 让浏览器 / 第三方下载器自己接（它们有自己的续传、多线程和目录选择）。
        if (settings != null && settings.externalDownload) {
            toast("已交给系统浏览器下载");
            openUrl(asset.url);
            return;
        }
        if (!Perm.install(this)) {
            pendingDownloadItem = item;
            pendingDownloadAsset = asset;
            Ui.confirm(this, "需要安装授权",
                    "系统还没允许 G-Update 安装应用，先开启再继续下载？",
                    () -> Perm.openInstallSettings(this));
            return;
        }
        pendingDownloadItem = null;
        pendingDownloadAsset = null;
        // 有 Token 就走自带的下载：DownloadManager 加不了 Authorization，私有仓库的资产
        // 在它手里只会得到一个 404。公共仓库走这条路也一样能下，省得分两条逻辑。
        String token = TrackStore.token(this);
        if (TokenFetch.usable(token)) {
            startTokenDownload(item, asset, token.trim());
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 2002);
            toast("需要存储权限才能下载，请再点一次下载");
            return;
        }
        long id = DownloadHelper.enqueue(this, asset,
                item.displayName() + " · " + Format.size(asset.size));
        if (id == DownloadHelper.NOT_OURS) {
            toast("无法创建下载任务，改用浏览器");
            openUrl(asset.url);
            return;
        }
        pendingDownloads.put(id,
                new Pending(item.displayName() + " · " + Format.size(asset.size), item, asset));
        toast("已加入下载，完成后会提示安装");
    }

    /** 带 Token 的下载：自己拉流，落在应用私有目录，装的时候经 ApkProvider 交出去。 */
    private void startTokenDownload(final TrackedItem item, final TrackedItem.Asset asset,
                                    final String token) {
        final String label = item.displayName() + " · " + Format.size(asset.size);
        toast("已开始下载（带授权）");
        TokenFetch.start(this, item, asset, token, (file, error) -> {
            if (file == null) {
                toast("下载失败：" + error);
                return;
            }
            offerInstall(new Pending(label, item, asset, file), DownloadHelper.NOT_OURS);
        });
    }

    private void confirmRemove(final TrackedItem item) {
        Ui.confirm(this, getString(R.string.remove_title),
                getString(R.string.remove_message, item.displayName()), () -> {
                    allItems.remove(item);
                    TrackStore.save(MainActivity.this, allItems);
                    updateHeader();
                    applyFilter();
                    showUndo(getString(R.string.deleted_undo, item.displayName()), () -> {
                        allItems.add(item);
                        TrackStore.save(MainActivity.this, allItems);
                        updateHeader();
                        applyFilter();
                    });
                });
    }

    // ------------------------------------------------------------ downloads

    private void registerDownloadReceiver() {
        downloadReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, Intent intent) {
                if (!android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE
                        .equals(intent.getAction())) {
                    return;
                }
                long id = intent.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID,
                        DownloadHelper.NOT_OURS);
                final Pending pending = pendingDownloads.remove(id);
                if (pending == null) return;
                if (!DownloadHelper.isFinished(MainActivity.this, id)) {
                    toast("下载失败：" + pending.label);
                    return;
                }
                offerInstall(pending, id);
            }
        };
        android.content.IntentFilter filter =
                new android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        Intent sticky;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sticky = registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            sticky = registerReceiver(downloadReceiver, filter);
        }
        if (sticky != null) {
            long id = sticky.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID,
                    DownloadHelper.NOT_OURS);
            Pending pending = pendingDownloads.remove(id);
            if (pending != null) {
                offerInstall(pending, id);
            }
        }
    }

    /**
     * The three ways an install dies without an explanation are decided here, before the installer
     * is even opened: the file is not the app we bound, it was signed with another key, or it wants
     * a newer Android than this phone runs. All three are readable from the downloaded file.
     */
    private void offerInstall(final Pending pending, final long downloadId) {
        pending.downloadId = downloadId;
        final DownloadHelper.ApkInfo apk = pending.localFile != null
                ? DownloadHelper.inspectFile(this, pending.localFile)
                : DownloadHelper.inspectDownload(this,
                        pending.asset == null ? "" : pending.asset.name);
        if (apk != null) {
            if (apk.minSdk > Build.VERSION.SDK_INT) {
                Ui.message(this, "装不上：版本要求更高",
                        (pending.label == null ? "这个安装包" : pending.label)
                                + " 要求 Android API " + apk.minSdk
                                + "，本机是 API " + Build.VERSION.SDK_INT + "。\n\n"
                                + "这不是签名或下载的问题，系统会直接拒绝。可以到仓库里找兼容旧系统的"
                                + "安装包，或者等作者下调 minSdk。");
                return;
            }
            String bound = pending.item == null || pending.item.packageName == null
                    ? "" : pending.item.packageName.trim();
            if (!apk.packageName.isEmpty() && !bound.isEmpty() && !bound.equals(apk.packageName)) {
                Ui.confirm(this, "安装包和绑定不一致",
                        "下载的安装包其实是 " + apk.packageName + "，你给这条绑定的是 " + bound
                                + "。\n\n装下去会变成一个单独的 App，不会更新你原来那个。确定继续？",
                        () -> fireInstaller(pending));
                return;
            }
            String target = bound.isEmpty() ? apk.packageName : bound;
            DownloadHelper.ApkInfo installed = DownloadHelper.inspectInstalled(this, target);
            if (installed != null && !installed.signers.isEmpty()
                    && !DownloadHelper.sameSigner(installed, apk)) {
                Ui.message(this, "装不上：签名不一致",
                        "本机 " + target + " 的证书是 " + installed.signerShort()
                                + "…，这个安装包是 " + apk.signerShort() + "…。\n\n"
                                + "Android 不允许用不同证书覆盖安装，会直接报「应用未安装」。"
                                + "想装只能先卸载旧版本，但那会清掉这个 App 的数据——"
                                + "所以更可能是作者换了签名，值得先去仓库确认一下。");
                return;
            }
        }
        fireInstaller(pending);
    }

    private void fireInstaller(final Pending pending) {
        Ui.confirm(this, "下载完成",
                (pending.label == null ? "安装包" : pending.label) + " 已下载，现在安装？",
                () -> {
                    boolean opened = pending.localFile != null
                            ? DownloadHelper.installFile(MainActivity.this, pending.localFile)
                            : DownloadHelper.install(MainActivity.this, pending.downloadId);
                    if (!opened) toast("无法启动安装器，请到下载目录手动安装");
                });
    }

    // ------------------------------------------------------------ helpers

    /**
     * 已安装版本带一层 15 秒缓存：一轮检测里这一行要被问几十次（进度、通知、列表绑定），
     * 每次都 getPackageInfo 就是几十次跨进程调用，全压在 UI 线程上。
     */
    private String installedVersion(String packageName) {
        if (packageName == null || packageName.trim().isEmpty()) return "";
        String key = packageName.trim();
        long now = System.currentTimeMillis();
        if (now - installedCacheAt > INSTALLED_TTL_MS) {
            installedCache.clear();
            installedCacheAt = now;
        }
        String cached = installedCache.get(key);
        if (cached != null) return cached;
        String value = "";
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(key, 0);
            value = info.versionName == null ? "" : info.versionName;
        } catch (Exception ignored) {
            value = "";
        }
        installedCache.put(key, value);
        return value;
    }

    private void openUrl(String url) {
        if (url == null || url.isEmpty()) {
            toast("这条还没有链接");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException error) {
            toast("没有可以打开链接的应用");
        }
    }

    private void copy(String text) {
        ClipboardManager manager = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (manager == null) return;
        manager.setPrimaryClip(ClipData.newPlainText("kei", text));
        toast(getString(R.string.copied));
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String readUri(Uri uri) throws IOException {
        InputStream input = getContentResolver().openInputStream(uri);
        if (input == null) {
            throw new IOException("无法打开文件");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        long total = 0L;
        int read;
        try {
            while ((read = input.read(chunk)) > 0) {
                total += read;
                if (total > MAX_IMPORT_BYTES) {
                    throw new IOException("文件过大");
                }
                buffer.write(chunk, 0, read);
            }
        } finally {
            input.close();
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String messageOf(Exception error) {
        String message = error.getMessage();
        return message == null || message.isEmpty() ? error.getClass().getSimpleName() : message;
    }
}
