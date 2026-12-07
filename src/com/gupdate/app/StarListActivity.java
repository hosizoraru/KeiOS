package com.gupdate.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Star List importer, ported from the original KeiOS page: three sources, quality
 * classification, view filters, APK verification and conflict handling.
 */
public final class StarListActivity extends Activity {

    static final int SOURCE_MINE = 0;
    static final int SOURCE_USER = 1;
    static final int SOURCE_LIST = 2;

    /** Set by the link router in the main screen: open on this source with this query filled in. */
    static final String EXTRA_SOURCE = "source";
    static final String EXTRA_QUERY = "query";

    private static final int FILTER_ALL = 0;
    private static final int FILTER_VERIFIED = 2;
    private static final int FILTER_SELECTED = 3;

    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());

    private final List<StarCandidate> all = new ArrayList<>();
    private final List<StarCandidate> visible = new ArrayList<>();
    private final Set<Integer> qualityFilter = new HashSet<>();
    private StarCandidate lastToggled;
    private long lastToggleAt;
    private final Set<String> trackedKeys = new HashSet<>();
    /** The screen, kept for the backdrop blur while a sheet is open. */
    private View root;

    private Settings settings;
    private String token = "";
    private int source = SOURCE_MINE;
    private int filter = FILTER_ALL;
    private boolean loading = false;

    private EditText input;
    private EditText search;
    private String query = "";
    private TextView tokenHint;
    private TextView loadButton;
    private TextView status;
    private TextView importButton;
    private TextView countLabel;
    private TextView[] sourceChips = new TextView[3];
    private TextView viewFilterChip;
    private TextView[] qualityChips = new TextView[4];
    private StarAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(Theme.themeRes(this, Settings.load(this)));
        super.onCreate(savedInstanceState);
        Theme.load(this);
        Theme.applyBars(getWindow(), Theme.light(this, Settings.load(this)));
        Edge.install(this);
        settings = Settings.load(this);
        token = TrackStore.token(this);

        // Only apps by default: a starred list is mostly not apps, and showing everything first
        // is what made the importer unusable.
        qualityFilter.add(StarCandidate.Q_APP);

        for (TrackedItem item : TrackStore.load(this)) {
            trackedKeys.add((item.owner + "/" + item.repo).toLowerCase(Locale.ROOT));
        }

        setContentView(buildRoot());
        selectSource(SOURCE_MINE);
        applyLinkIntent();
        refreshChips();
        renderList();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------ layout

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private View buildRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.surface);
        Edge.fit(root);
        this.root = root;
        

        // Pinned: the title bar and the type strip. The import form below them scrolls away with
        // the list, so the first screen is not eaten by it.
        root.addView(buildHeader());
        root.addView(buildTypeBar());

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(dp(14), 0, dp(14), dp(6));
        list.setClipToPadding(false);
        list.addHeaderView(buildSourceRow(), null, false);
        list.addHeaderView(buildInputRow(), null, false);
        list.addHeaderView(buildLoadButton(), null, false);
        list.addHeaderView(buildStatus(), null, false);
        list.addHeaderView(buildSearchRow(), null, false);
        list.addHeaderView(buildActionRow(), null, false);

        adapter = new StarAdapter();
        list.setAdapter(adapter);
        // 两条路都接上：行自身的点击在某些 ROM 上会被 ListView 的触摸判定吃掉，只剩列表这一层；
        // 用 debounce 保证同一次点击只翻转一次。
        list.setOnItemClickListener((parent, view, position, id) -> {
            int index = position - list.getHeaderViewsCount();
            if (index < 0 || index >= visible.size()) return;
            toggleOnce(visible.get(index));
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            int index = position - list.getHeaderViewsCount();
            if (index < 0 || index >= visible.size()) return false;
            toggleIgnore(visible.get(index));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(buildBottomBar());
        return root;
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(4));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(26);
        back.setTextColor(Theme.textSecondary);
        back.setPadding(0, 0, dp(10), 0);
        back.setOnClickListener(v -> finish());
        row.addView(back);

        TextView title = new TextView(this);
        title.setText("Star List 导入");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Theme.textPrimary);
        row.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView add = new TextView(this);
        add.setText(R.string.add_link_title);
        add.setTextSize(13);
        add.setTextColor(Theme.textSecondary);
        add.setPadding(dp(8), dp(6), dp(10), dp(6));
        add.setOnClickListener(v -> showAddLink());
        row.addView(add);

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(13);
        close.setTextColor(Theme.accent);
        close.setPadding(dp(8), dp(6), 0, dp(6));
        close.setOnClickListener(v -> finish());
        row.addView(close);
        return row;
    }

    private View buildSourceRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(14), dp(4), dp(14), 0);
        String[] labels = {"我的", "用户", "列表"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(8), dp(10), dp(8));
            chip.setOnClickListener(v -> selectSource(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            params.setMargins(0, 0, i == labels.length - 1 ? 0 : dp(8), 0);
            row.addView(chip, params);
            sourceChips[i] = chip;
        }
        return row;
    }

    private View buildInputRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), 0);

        input = new EditText(this);
        input.setHintTextColor(Theme.textFaint);
        input.setTextColor(Theme.textPrimary);
        input.setTextSize(13);
        input.setSingleLine(true);
        input.setBackground(round(Theme.card, Theme.stroke, 12, 1));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setOnFocusChangeListener((v, focused) -> {
            if (!focused) normalizeInput();
        });
        box.addView(input);

        tokenHint = new TextView(this);
        tokenHint.setTextSize(11.5f);
        tokenHint.setTextColor(Theme.textFaint);
        tokenHint.setPadding(dp(2), dp(6), 0, 0);
        box.addView(tokenHint);
        return box;
    }

    private View buildLoadButton() {
        loadButton = new TextView(this);
        loadButton.setText("读取并预览");
        loadButton.setTextSize(13.5f);
        loadButton.setTypeface(Typeface.DEFAULT_BOLD);
        loadButton.setGravity(Gravity.CENTER);
        loadButton.setTextColor(Theme.accent);
        loadButton.setBackground(round(Theme.soft, Theme.stroke, 12, 1));
        loadButton.setMinHeight(dp(46));
        loadButton.setPadding(0, dp(12), 0, dp(12));
        loadButton.setOnClickListener(v -> load());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(14), dp(10), dp(14), 0);
        loadButton.setLayoutParams(params);
        return loadButton;
    }

    /** Search by owner/repo, description or topic — the fastest way through a 500-row list. */
    private View buildSearchRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), 0);

        search = new EditText(this);
        search.setHint("搜索仓库名 / 描述 / topic");
        search.setHintTextColor(Theme.textFaint);
        search.setTextColor(Theme.textPrimary);
        search.setTextSize(13);
        search.setSingleLine(true);
        search.setBackground(round(Theme.card, Theme.stroke, 12, 1));
        search.setPadding(dp(12), dp(9), dp(12), dp(9));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                renderList();
            }
        });
        box.addView(search);
        return box;
    }

    private View buildStatus() {
        status = new TextView(this);
        status.setTextSize(12);
        status.setTextColor(Theme.textSecondary);
        status.setPadding(dp(16), dp(8), dp(16), dp(2));
        status.setText("已追踪的仓库不会再列出来。");
        return status;
    }

    private View buildTypeBar() {
        LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        holder.setBackgroundColor(Theme.surface);
        holder.setPadding(0, dp(6), 0, dp(2));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(14), 0, dp(14), 0);
        String[] names = {"App", "待确认", "非 App", "归档"};
        for (int i = 0; i < names.length; i++) {
            final int quality = i;
            TextView chip = new TextView(this);
            chip.setTextSize(12.5f);
            chip.setPadding(dp(11), dp(8), dp(11), dp(8));
            chip.setOnClickListener(v -> {
                if (!qualityFilter.remove(quality)) qualityFilter.add(quality);
                refreshChips();
                renderList();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMargins(0, 0, dp(8), 0);
            row.addView(chip, params);
            qualityChips[i] = chip;
        }

        TextView view = new TextView(this);
        view.setTextSize(12.5f);
        view.setPadding(dp(11), dp(8), dp(11), dp(8));
        view.setOnClickListener(v -> pickViewFilter());
        viewFilterChip = view;
        LinearLayout.LayoutParams viewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        viewParams.setMargins(0, 0, dp(8), 0);
        row.addView(view, viewParams);

        scroll.addView(row);
        holder.addView(scroll);
        return holder;
    }

    /** View filter moved off the toolbar: three options in one sheet instead of three chips. */
    private void pickViewFilter() {
        String[] labels = {"全部", "已验证 APK", "已选择"};
        int checked = filter == FILTER_VERIFIED ? 1 : filter == FILTER_SELECTED ? 2 : 0;
        Ui.list(this, "视图", labels, checked, index -> {
            filter = index == 1 ? FILTER_VERIFIED : index == 2 ? FILTER_SELECTED : FILTER_ALL;
            refreshChips();
            renderList();
        });
    }

    private View buildActionRow() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(10), dp(14), dp(2));

        // 默认不勾选任何项目；批量动作只留"选推荐"，其余都是清理类，单独一行且降低视觉权重。
        LinearLayout primary = new LinearLayout(this);
        primary.setOrientation(LinearLayout.HORIZONTAL);
        primary.addView(pillButton("选推荐", Theme.good, v -> {
            for (StarCandidate candidate : all) {
                if (!candidate.tracked && !isIgnored(candidate)
                        && candidate.quality == StarCandidate.Q_APP) {
                    candidate.selected = true;
                }
            }
            refreshChips();
            renderList();
        }), weight());
        primary.addView(pillButton("验证 APK", Theme.accent, v -> verifySelected()), weight());
        col.addView(primary);

        LinearLayout secondary = new LinearLayout(this);
        secondary.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.topMargin = dp(8);
        secondary.setLayoutParams(gap);
        secondary.addView(pillButton("清空选择", Theme.textSecondary, v -> {
            for (StarCandidate candidate : all) candidate.selected = false;
            refreshChips();
            renderList();
        }), weight());
        secondary.addView(pillButton("恢复忽略", Theme.textSecondary, v -> {
            if (settings.starIgnored.isEmpty()) {
                toast("没有被忽略的项目");
                return;
            }
            settings.starIgnored.clear();
            settings.save(this);
            toast("已恢复忽略");
            refreshChips();
            renderList();
        }), weight());
        col.addView(secondary);
        return col;
    }

    private TextView pillButton(String text, int color, View.OnClickListener listener) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(13.5f);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(color);
        button.setBackground(round(Theme.soft, Theme.stroke, 12, 1));
        button.setMinHeight(dp(46));
        button.setPadding(dp(10), dp(12), dp(10), dp(12));
        button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(0, 0, dp(6), 0);
        return params;
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(14), dp(14));
        bar.setBackgroundColor(Theme.surface);

        countLabel = new TextView(this);
        countLabel.setTextSize(13);
        countLabel.setTextColor(Theme.textSecondary);
        bar.addView(countLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        importButton = new TextView(this);
        importButton.setText("导入已选");
        importButton.setTextSize(14);
        importButton.setTypeface(Typeface.DEFAULT_BOLD);
        importButton.setTextColor(Theme.good);
        importButton.setBackground(round(Theme.soft, Theme.stroke, 12, 1));
        importButton.setPadding(dp(20), dp(11), dp(20), dp(11));
        importButton.setOnClickListener(v -> importSelected());
        bar.addView(importButton);
        return bar;
    }

    private GradientDrawable round(int color, int strokeColor, int radius, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (strokeWidth > 0) {
            drawable.setStroke(dp(strokeWidth), strokeColor);
        }
        return drawable;
    }

    // ------------------------------------------------------------ state

    private void selectSource(int index) {
        source = index;
        if (index == SOURCE_MINE) {
            input.setVisibility(View.GONE);
            tokenHint.setVisibility(View.VISIBLE);
        } else {
            input.setVisibility(View.VISIBLE);
            tokenHint.setVisibility(View.VISIBLE);
            input.setHint(index == SOURCE_USER
                    ? "用户名或主页链接，例如 hosizoraru"
                    : "https://github.com/stars/用户/lists/分类");
        }
        refreshChips();
    }

    private void refreshChips() {
        for (int i = 0; i < sourceChips.length; i++) {
            boolean active = i == source;
            sourceChips[i].setTextColor(active ? Theme.accent : Theme.textSecondary);
            sourceChips[i].setBackground(active
                    ? roundWithStroke(Theme.soft, Theme.accent, 10)
                    : round(Theme.soft, 0, 10, 0));
        }
        if (viewFilterChip != null) {
            boolean active = filter != FILTER_ALL;
            viewFilterChip.setText(viewFilterLabel());
            viewFilterChip.setTextColor(active ? Theme.accent : Theme.textFaint);
            viewFilterChip.setBackground(active
                    ? roundWithStroke(Theme.soft, Theme.accent, 10)
                    : roundSet(Theme.soft));
        }
        int[] qualities = {StarCandidate.Q_APP, StarCandidate.Q_MAYBE,
                StarCandidate.Q_OTHER, StarCandidate.Q_ARCHIVED};
        String[] names = {"App", "待确认", "非 App", "归档"};
        for (int i = 0; i < qualityChips.length; i++) {
            int count = countQuality(qualities[i]);
            boolean active = qualityFilter.contains(qualities[i]);
            qualityChips[i].setText(names[i] + " " + count);
            qualityChips[i].setTextColor(active ? qualityColor(qualities[i]) : Theme.textFaint);
            qualityChips[i].setBackground(active
                    ? roundWithStroke(Theme.soft, qualityColor(qualities[i]), 10)
                    : roundSet(Theme.soft));
        }
        int selected = 0;
        int ignored = settings.starIgnored.size();
        for (StarCandidate candidate : all) if (candidate.selected) selected++;
        countLabel.setText("已选 " + selected + " / " + listable());
        importButton.setEnabled(selected > 0);
        importButton.setAlpha(selected > 0 ? 1f : 0.5f);
        importButton.setText(selected > 0 ? "导入 " + selected + " 项" : "导入已选");

        if (source == SOURCE_MINE) {
            tokenHint.setText(TextUtils.isEmpty(token)
                    ? "需要先在「GitHub 抓取方案」里填写 API Token"
                    : "将读取当前 Token 所属账号的 /user/starred");
            loadButton.setEnabled(!TextUtils.isEmpty(token) && !loading);
            loadButton.setAlpha(TextUtils.isEmpty(token) ? 0.5f : 1f);
        } else {
            tokenHint.setText(source == SOURCE_USER
                    ? "读取他人的公开 stars，不需要 Token"
                    : "粘贴 Star List 分类链接，例如 https://github.com/stars/octocat/lists/android");
            loadButton.setEnabled(!loading);
            loadButton.setAlpha(loading ? 0.5f : 1f);
        }
    }

    private GradientDrawable roundSet(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(10));
        return drawable;
    }

    private GradientDrawable roundWithStroke(int color, int stroke, int radius) {
        GradientDrawable drawable = round(color, stroke, radius, 1);
        return drawable;
    }

    private String viewFilterLabel() {
        switch (filter) {
            case FILTER_VERIFIED: return "视图·已验证";
            case FILTER_SELECTED: return "视图·已选";
            default: return "视图";
        }
    }

    private int qualityColor(int quality) {
        switch (quality) {
            case StarCandidate.Q_APP: return Theme.good;
            case StarCandidate.Q_MAYBE: return Theme.accent;
            case StarCandidate.Q_OTHER: return Theme.textSecondary;
            case StarCandidate.Q_ARCHIVED: return Theme.danger;
            default: return Theme.accent;
        }
    }

    /** Rows that can appear in the list: not tracked, not ignored. */
    private int listable() {
        int count = 0;
        for (StarCandidate candidate : all) {
            if (candidate.tracked || isIgnored(candidate)) continue;
            count++;
        }
        return count;
    }

    private int countQuality(int quality) {
        int count = 0;
        for (StarCandidate candidate : all) {
            if (candidate.quality != quality) continue;
            if (candidate.tracked || isIgnored(candidate)) continue;
            count++;
        }
        return count;
    }

    private boolean isIgnored(StarCandidate candidate) {
        return settings.starIgnored.contains(candidate.fullName().toLowerCase(Locale.ROOT));
    }

    private void toggleIgnore(StarCandidate candidate) {
        String key = candidate.fullName().toLowerCase(Locale.ROOT);
        if (!settings.starIgnored.remove(key)) {
            settings.starIgnored.add(key);
            candidate.selected = false;
            toast("已忽略 " + candidate.fullName() + "，可用「恢复忽略」找回");
        } else {
            toast("已恢复 " + candidate.fullName());
        }
        settings.save(this);
        refreshChips();
        renderList();
    }

    /**
     * The main screen can hand over a user page or a star list link, so the user lands here with the
     * source already chosen and the field already filled — and it loads without a second tap.
     */
    private void applyLinkIntent() {
        Intent intent = getIntent();
        if (intent == null) return;
        String query = intent.getStringExtra(EXTRA_QUERY);
        int source = intent.getIntExtra(EXTRA_SOURCE, -1);
        if (source < 0 || TextUtils.isEmpty(query)) return;
        selectSource(source);
        input.setText(query);
        input.setSelection(input.getText().length());
        main.postDelayed(this::load, 260L);
    }

    // ------------------------------------------------------------ load

    /**
     * Pasting a link is the normal way in, and the link pasted is whatever page the user happened to
     * be looking at: a repo, a profile with "?tab=repositories" on the end, a star list. Each of them
     * says clearly which user it belongs to, so the source and the field are corrected rather than
     * rejected.
     */
    private void normalizeInput() {
        String raw = input.getText().toString().trim();
        if (raw.isEmpty()) return;
        RepoLink link = RepoLink.parse(raw);
        String fixed;
        String note;
        if (link.kind == RepoLink.LIST) {
            fixed = "https://github.com/stars/" + link.owner + "/lists/" + link.listId;
            note = "已修正为星标列表 " + link.owner + " / " + link.listId;
            selectSource(SOURCE_LIST);
        } else if (link.kind == RepoLink.REPO) {
            fixed = link.owner;
            note = "这是仓库链接，已改成它的作者 " + link.owner + "，读的是这个人的公开 stars";
            selectSource(SOURCE_USER);
        } else if (link.kind == RepoLink.USER) {
            fixed = link.owner;
            note = "已修正为用户名 " + link.owner;
            selectSource(SOURCE_USER);
        } else {
            return;
        }
        if (fixed.equals(input.getText().toString())) return;
        input.setText(fixed);
        input.setSelection(input.getText().length());
        status.setText(note);
    }

    /** Same paste box as the tracked list; here a repo becomes a tracked row, stars open the list. */
    private void showAddLink() {
        AddLinkSheet.show(this, root, input.getText().toString().trim(),
                new AddLinkSheet.Host() {
                    @Override
                    public boolean isTracked(RepoLink link) {
                        return trackedKeys.contains((link.owner + "/" + link.repo)
                                .toLowerCase(Locale.ROOT));
                    }

                    @Override
                    public void onRepo(RepoLink link) {
                        addRepo(link);
                    }

                    @Override
                    public void onStars(RepoLink link) {
                        repoint(link);
                    }
                });
    }

    /** A repo link points this screen at its owner; a list link at that list. */
    private void repoint(RepoLink link) {
        if (link.kind == RepoLink.LIST) {
            selectSource(SOURCE_LIST);
            input.setText("https://github.com/stars/" + link.owner + "/lists/" + link.listId);
        } else {
            selectSource(SOURCE_USER);
            input.setText(link.owner);
        }
        input.setSelection(input.getText().length());
        load();
    }

    /**
     * Adds a single repo from here. It is checked against GitHub first for the same reason as on the
     * main screen: a typo should fail now, not on every refresh from now on.
     */
    private void addRepo(final RepoLink link) {
        status.setText("正在确认 " + link.owner + "/" + link.repo + "…");
        worker.execute(() -> {
            final UpdateChecker.Probe probe =
                    UpdateChecker.probeRepo(link.owner, link.repo, TrackStore.token(this));
            final TrackedItem added = probe.found ? RepoAdd.add(this, link) : null;
            main.post(() -> {
                if (!probe.found) {
                    status.setText("没加进去：" + probe.message);
                    toast("没加进去：" + probe.message);
                    return;
                }
                if (added == null) {
                    status.setText("已经在追踪列表里：" + link.owner + "/" + link.repo);
                    toast("已经在追踪列表里");
                    return;
                }
                trackedKeys.add((link.owner + "/" + link.repo).toLowerCase(Locale.ROOT));
                for (StarCandidate candidate : all) {
                    if (candidate.owner.equalsIgnoreCase(link.owner)
                            && candidate.repo.equalsIgnoreCase(link.repo)) {
                        candidate.tracked = true;
                        candidate.selected = false;
                    }
                }
                setResult(RESULT_OK);
                status.setText("已加入追踪列表：" + link.owner + "/" + link.repo
                        + "，回到上一页会自动检测");
                toast("已加入 " + link.owner + "/" + link.repo);
                refreshChips();
                renderList();
            });
        });
    }

    private void load() {
        if (loading) return;
        if (source != SOURCE_MINE) normalizeInput();
        final String value = input.getText().toString().trim();
        if (source == SOURCE_MINE && TextUtils.isEmpty(token)) {
            toast("先在「GitHub 抓取方案」里填写 API Token");
            return;
        }
        if (source == SOURCE_USER && value.isEmpty()) {
            toast("请填写用户名或主页链接");
            return;
        }
        if (source == SOURCE_LIST && value.isEmpty()) {
            toast("请粘贴 Star List 链接");
            return;
        }
        loading = true;
        loadButton.setText("读取中…");
        refreshChips();
        status.setText("正在读取…");

        worker.execute(() -> {
            try {
                List<StarCandidate> fetched;
                if (source == SOURCE_MINE) {
                    fetched = StarFetcher.fetchMyStars(token, 1000, null);
                } else if (source == SOURCE_USER) {
                    fetched = StarFetcher.fetchUserStars(value, token, 1000, null);
                } else {
                    fetched = StarFetcher.fetchStarList(value, token, 1000, null);
                }
                main.post(() -> onLoaded(fetched));
            } catch (Exception error) {
                String message = error.getMessage() == null ? "读取失败" : error.getMessage();
                main.post(() -> {
                    loading = false;
                    loadButton.setText("读取并预览");
                    status.setText("读取失败：" + message);
                    refreshChips();
                });
            }
        });
    }

    private void onLoaded(List<StarCandidate> fetched) {
        loading = false;
        loadButton.setText("读取并预览");
        all.clear();
        all.addAll(fetched);
        int importable = 0;
        for (StarCandidate candidate : all) {
            candidate.tracked = trackedKeys.contains(candidate.fullName().toLowerCase(Locale.ROOT));
            if (!candidate.tracked) importable++;
        }
        int apps = countQuality(StarCandidate.Q_APP);
        int maybe = countQuality(StarCandidate.Q_MAYBE);
        int other = countQuality(StarCandidate.Q_OTHER);
        status.setText("读取 " + all.size() + " 个仓库：App " + apps + " · 待确认 " + maybe
                + " · 非 App " + other + " · 已追踪 " + (all.size() - importable)
                + (apps == 0
                ? "。没识别出 App，点「待确认」或用搜索找具体仓库。"
                : "。默认只列出 App，勾选要导入的再点底部导入。"));
        refreshChips();
        renderList();
    }

    private void renderList() {
        visible.clear();
        for (StarCandidate candidate : all) {
            // already tracked repos are never listed again, so nothing here needs explaining
            if (candidate.tracked) continue;
            if (isIgnored(candidate)) continue;
            if (!qualityFilter.contains(candidate.quality)) continue;
            if (!query.isEmpty() && !matches(candidate)) continue;
            switch (filter) {
                case FILTER_VERIFIED:
                    if (!candidate.verified) continue;
                    break;
                case FILTER_SELECTED:
                    if (!candidate.selected) continue;
                    break;
                default:
                    break;
            }
            visible.add(candidate);
        }
        java.util.Collections.sort(visible, (left, right) -> {
            if (left.quality != right.quality) return left.quality - right.quality;
            return Integer.compare(right.stars, left.stars);
        });
        if (adapter != null) adapter.notifyDataSetChanged();
        if (all.isEmpty()) {
            // keep the original hint
        } else if (visible.isEmpty()) {
            status.setText("当前筛选下没有仓库，换个筛选或类型试试。");
        }
    }

    private boolean matches(StarCandidate candidate) {
        if (candidate.fullName().toLowerCase(Locale.ROOT).contains(query)) return true;
        if (candidate.description.toLowerCase(Locale.ROOT).contains(query)) return true;
        if (candidate.language.toLowerCase(Locale.ROOT).contains(query)) return true;
        for (String topic : candidate.topics) {
            if (topic.toLowerCase(Locale.ROOT).contains(query)) return true;
        }
        return false;
    }

    /** Guards against the row listener and the list listener both firing for one tap. */
    private void toggleOnce(StarCandidate candidate) {
        long now = SystemClock.uptimeMillis();
        if (candidate == lastToggled && now - lastToggleAt < 120) return;
        lastToggled = candidate;
        lastToggleAt = now;
        toggle(candidate);
    }

    private void toggle(StarCandidate candidate) {
        candidate.selected = !candidate.selected;
        refreshChips();
        adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------ verify

    private void verifySelected() {
        List<StarCandidate> targets = new ArrayList<>();
        for (StarCandidate candidate : visible) {
            if (candidate.selected && !candidate.verified && !candidate.verifying) {
                targets.add(candidate);
            }
        }
        if (targets.isEmpty()) {
            toast("先勾选要验证的仓库");
            return;
        }
        if (targets.size() > 20) {
            targets = targets.subList(0, 20);
            toast("一次最多验证 20 个，已取前 20 个");
        }
        status.setText("正在下载最新 Release 的 APK 读取包名…");
        for (final StarCandidate candidate : targets) {
            candidate.verifying = true;
            adapter.notifyDataSetChanged();
            worker.execute(() -> {
                String pkg = null;
                String error = null;
                try {
                    pkg = StarFetcher.verifyApk(candidate.owner, candidate.repo, token);
                } catch (Exception failure) {
                    error = failure.getMessage();
                }
                final String resultPkg = pkg;
                final String resultError = error;
                main.post(() -> {
                    candidate.verifying = false;
                    if (resultPkg != null) {
                        candidate.verified = true;
                        candidate.pkg = resultPkg;
                        candidate.error = "";
                    } else {
                        candidate.error = resultError == null ? "验证失败" : resultError;
                    }
                    adapter.notifyDataSetChanged();
                    refreshChips();
                });
            });
        }
    }

    // ------------------------------------------------------------ import

    private void importSelected() {
        List<StarCandidate> picked = new ArrayList<>();
        for (StarCandidate candidate : all) {
            if (candidate.selected) picked.add(candidate);
        }
        if (picked.isEmpty()) return;

        List<TrackedItem> items = TrackStore.load(this);
        int added = 0;
        int updated = 0;
        int skipped = 0;
        for (StarCandidate candidate : picked) {
            TrackedItem existing = null;
            for (TrackedItem item : items) {
                if (item.owner.equalsIgnoreCase(candidate.owner)
                        && item.repo.equalsIgnoreCase(candidate.repo)) {
                    existing = item;
                    break;
                }
            }
            if (existing != null) {
                // already tracked: the importer no longer lists these, so this only happens when
                // the repo was added from another screen in between
                if (existing.packageName.isEmpty() && !candidate.pkg.isEmpty()) {
                    existing.packageName = candidate.pkg;
                    existing.pkgMatch = "apk";
                    updated++;
                } else {
                    skipped++;
                }
                continue;
            }
            TrackedItem item = new TrackedItem();
            item.owner = candidate.owner;
            item.repo = candidate.repo;
            item.repoUrl = "https://github.com/" + candidate.fullName();
            item.appLabel = candidate.repo;
            item.sourceMode = "github_repository";
            item.packageName = candidate.pkg;
            item.pkgMatch = candidate.pkg.isEmpty() ? "" : "apk";
            item.id = TrackedItem.buildId(item.owner, item.repo, item.packageName);
            items.add(item);
            added++;
        }
        TrackStore.save(this, items);

        StringBuilder message = new StringBuilder();
        message.append("新增 ").append(added).append(" 项");
        if (updated > 0) message.append(" · 更新 ").append(updated).append(" 项");
        if (skipped > 0) message.append(" · 跳过 ").append(skipped).append(" 项已追踪");
        toast(message.toString());
        setResult(RESULT_OK);
        finish();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------ adapter

    private final class StarAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return visible.size();
        }

        @Override
        public StarCandidate getItem(int position) {
            return visible.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            StarCandidate candidate = visible.get(position);

            LinearLayout card = new LinearLayout(StarListActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setBackgroundResource(R.drawable.bg_card);
            card.setPadding(dp(12), dp(11), dp(12), dp(11));
            card.setLayoutParams(new ListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView check = new ImageView(StarListActivity.this);
            check.setImageResource(candidate.selected ? R.drawable.ic_check : R.drawable.ic_ring);
            check.setImageTintList(ColorStateList.valueOf(
                    candidate.selected ? Theme.good : Theme.textFaint));
            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(dp(20), dp(20));
            checkParams.setMargins(0, dp(2), dp(10), 0);
            card.addView(check, checkParams);

            LinearLayout text = new LinearLayout(StarListActivity.this);
            text.setOrientation(LinearLayout.VERTICAL);
            card.addView(text, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(StarListActivity.this);
            name.setText(candidate.fullName());
            name.setTextSize(14.5f);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(candidate.tracked ? Theme.textSecondary : Theme.textPrimary);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(name);

            if (!candidate.description.trim().isEmpty()) {
                TextView desc = new TextView(StarListActivity.this);
                desc.setText(candidate.description.trim());
                desc.setTextSize(12);
                desc.setTextColor(Theme.textSecondary);
                desc.setMaxLines(2);
                desc.setEllipsize(TextUtils.TruncateAt.END);
                desc.setPadding(0, dp(3), 0, 0);
                text.addView(desc);
            }

            if (!candidate.reason.isEmpty()) {
                TextView reason = new TextView(StarListActivity.this);
                reason.setText(candidate.reason);
                reason.setTextSize(11f);
                reason.setTextColor(qualityColor(candidate.quality));
                reason.setPadding(0, dp(3), 0, 0);
                text.addView(reason);
            }

            StringBuilder meta = new StringBuilder();
            if (!candidate.language.trim().isEmpty()) meta.append(candidate.language).append(" · ");
            meta.append("★").append(candidate.stars).append(" · ")
                    .append(candidate.qualityLabel());
            if (candidate.tracked) meta.append(" · 已追踪");
            if (candidate.verifying) meta.append(" · 验证中…");
            else if (candidate.verified) meta.append(" · 包名 ").append(candidate.pkg);
            else if (!candidate.error.isEmpty()) meta.append(" · ").append(candidate.error);

            TextView metaView = new TextView(StarListActivity.this);
            metaView.setText(meta.toString());
            metaView.setTextSize(11);
            metaView.setTextColor(candidate.verified ? Theme.good
                    : candidate.error.isEmpty() ? Theme.textFaint : Theme.danger);
            metaView.setPadding(0, dp(4), 0, 0);
            text.addView(metaView);

            LinearLayout wrapper = new LinearLayout(StarListActivity.this);
            wrapper.setOrientation(LinearLayout.VERTICAL);
            wrapper.setPadding(0, 0, 0, dp(8));
            wrapper.addView(card);
            wrapper.setBackgroundResource(R.drawable.bg_card);
            wrapper.setForeground(Ui.ripple(StarListActivity.this, null, 10));
            wrapper.setClickable(true);
            wrapper.setOnClickListener(v -> toggleOnce(candidate));
            wrapper.setOnLongClickListener(v -> {
                toggleIgnore(candidate);
                return true;
            });
            return wrapper;
        }
    }
}
