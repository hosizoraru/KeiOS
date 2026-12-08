package com.gupdate.app;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Renders one tracked entry per row, with icon, status line and an expandable detail block. */
final class TrackAdapter extends BaseAdapter {

    interface Callback {
        void onCheck(TrackedItem item);

        void onMore(TrackedItem item, View anchor);

        void onExpandToggle(TrackedItem item);

        void onOpenRelease(TrackedItem item);

        void onOpenAsset(TrackedItem item, TrackedItem.Asset asset);

        void onDownloadAsset(TrackedItem item, TrackedItem.Asset asset);

        void onStatusClick(TrackedItem item);
    }

    private final Context context;
    private final Callback callback;
    private final List<TrackedItem> items = new ArrayList<>();
    private final Set<String> expanded = new HashSet<>();
    private boolean selectionMode;
    private Set<String> selected = new HashSet<>();
    /** 资产列表「展开全部」的条目 id。原先那行文字写着展开，点了却跳浏览器，现在就地展开。 */
    private final Set<String> assetsOpen = new HashSet<>();
    private final Map<String, Drawable> iconCache = new HashMap<>();
    private final Map<String, String> versionCache = new HashMap<>();
    /** 选中框的两种着色，第一次用到时建一次；适配器随 Activity 重建，主题变了不会拿错色。 */
    private ColorStateList pickedTint;
    private ColorStateList faintTint;
    private final PackageManager pm;

    TrackAdapter(Context context, Callback callback) {
        this.context = context;
        this.callback = callback;
        this.pm = context.getPackageManager();
    }

    void replace(List<TrackedItem> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    void setExpanded(String id, boolean value) {
        if (value) {
            expanded.add(id);
        } else {
            expanded.remove(id);
        }
        notifyDataSetChanged();
    }

    void applySelection(boolean mode, Set<String> ids) {
        this.selectionMode = mode;
        this.selected = ids;
        notifyDataSetChanged();
    }

    /** Position of an entry in the currently filtered list, or -1. */
    int indexOf(TrackedItem item) {
        return items.indexOf(item);
    }

    void invalidateInstalled() {
        versionCache.clear();
        iconCache.clear();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public TrackedItem getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        boolean fresh = convertView == null;
        View view = fresh
                ? LayoutInflater.from(context).inflate(R.layout.item_track, parent, false)
                : convertView;
        final TrackedItem item = items.get(position);
        // ripple-only foreground: the row's own card background stays untouched.
        // 只在新建时挂一次：它与行内容无关，原来每次绑定都新建一份 RippleDrawable，
        // 检测期间每 400ms 全量重绑一次就是几十个多余对象。
        if (fresh) view.setForeground(Ui.ripple(context, null, 20));

        TextView iconFallback = view.findViewById(R.id.tvIconFallback);
        ImageView icon = view.findViewById(R.id.ivIcon);
        TextView tag = view.findViewById(R.id.tvTag);
        TextView label = view.findViewById(R.id.tvLabel);
        TextView repo = view.findViewById(R.id.tvRepo);
        ImageView check = view.findViewById(R.id.btnItemCheck);
        ImageView more = view.findViewById(R.id.btnItemMore);
        ImageView expand = view.findViewById(R.id.btnItemExpand);
        TextView status = view.findViewById(R.id.tvStatusLine);
        View details = view.findViewById(R.id.details);
        TextView compare = view.findViewById(R.id.tvCompare);
        TextView published = view.findViewById(R.id.tvPublished);
        TextView body = view.findViewById(R.id.tvBody);
        LinearLayout assetList = view.findViewById(R.id.assetList);
        TextView release = view.findViewById(R.id.btnRelease);
        ImageView selectBox = view.findViewById(R.id.ivSelect);

        boolean picked = selectionMode && selected.contains(item.id);
        selectBox.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        selectBox.setImageResource(picked ? R.drawable.ic_check : R.drawable.ic_ring);
        selectBox.setImageTintList(tint(picked));

        String name = item.displayName();
        label.setText(name);
        iconFallback.setText(initial(name));

        String pkg = item.packageName == null ? "" : item.packageName.trim();
        repo.setText(pkg.isEmpty() ? item.repoKey() : pkg);

        Drawable appIcon = pkg.isEmpty() ? null : loadIcon(pkg);
        if (appIcon != null) {
            icon.setImageDrawable(appIcon);
            icon.setVisibility(View.VISIBLE);
            iconFallback.setVisibility(View.INVISIBLE);
        } else {
            icon.setVisibility(View.GONE);
            iconFallback.setVisibility(View.VISIBLE);
        }

        if (item.preferPreRelease) {
            tag.setText("预发");
            tag.setVisibility(View.VISIBLE);
        } else {
            tag.setVisibility(View.GONE);
        }

        Status statusInfo = describe(item, pkg);
        status.setText(item.checking ? context.getString(R.string.checking_row) : statusInfo.text);
        status.setTextColor(item.checking ? Theme.accent : statusInfo.color);
        if (!item.checking && statusInfo.bindable && !selectionMode) {
            status.setOnClickListener(v -> callback.onStatusClick(item));
            status.setClickable(true);
        } else {
            status.setOnClickListener(null);
            status.setClickable(false);
        }
        check.setImageResource(statusInfo.latest ? R.drawable.ic_check : R.drawable.ic_refresh);
        check.setImageTintList(ColorStateList.valueOf(statusInfo.latest ? Theme.good : Theme.textSecondary));

        boolean open = expanded.contains(item.id);
        details.setVisibility(open ? View.VISIBLE : View.GONE);
        expand.setRotation(open ? 180f : 0f);

        if (open) {
            String compareText = buildCompare(item, pkg);
            if ("auto".equals(item.pkgMatch)) {
                compareText = compareText + "\n" + context.getString(R.string.pkg_auto);
            } else if ("manual".equals(item.pkgMatch)) {
                compareText = compareText + "\n" + context.getString(R.string.pkg_manual);
            } else if ("apk".equals(item.pkgMatch)) {
                compareText = compareText + "\n" + context.getString(R.string.pkg_apk);
            }
            if (item.atomFallback) {
                compareText = compareText + "\nAtom 兜底：无附件与变更说明";
            }
            compare.setText(compareText);
            String stamp = item.latestPublishedDate.isEmpty()
                    ? (item.checkedAt > 0 ? "上次检测 " + Format.relative(item.checkedAt) : "还没有检测过")
                    : "发布于 " + item.latestPublishedDate;
            if (item.latestPreTag != null && !item.latestPreTag.isEmpty()) {
                stamp = stamp + "  ·  预发 " + item.latestPreTag;
            }
            published.setText(stamp);
            String text = item.latestBody == null ? "" : item.latestBody.trim();
            if (text.isEmpty()) {
                body.setText("（这个 Release 没有填写说明）");
                body.setMovementMethod(null);
            } else {
                body.setText(Markdown.render(text, Theme.textSecondary, Theme.textFaint,
                        Theme.accent, Theme.soft));
                body.setMovementMethod(LinkMovementMethod.getInstance());
            }
            bindAssets(assetList, item);
            release.setVisibility(item.effectiveUrl().isEmpty() ? View.GONE : View.VISIBLE);
        }

        check.setOnClickListener(v -> callback.onCheck(item));
        more.setOnClickListener(v -> callback.onMore(item, v));
        expand.setOnClickListener(v -> callback.onExpandToggle(item));
        release.setOnClickListener(v -> callback.onOpenRelease(item));

        return view;
    }

    private void bindAssets(LinearLayout container, final TrackedItem item) {
        container.removeAllViews();

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(dp(2), dp(8), dp(2), dp(6));
        TextView title = new TextView(context);
        title.setText(R.string.asset_section);
        title.setTextSize(12.5f);
        title.setTextColor(Theme.textSecondary);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!item.assets.isEmpty()) {
            TextView count = new TextView(context);
            count.setText(context.getString(R.string.asset_count, item.assets.size()));
            count.setTextSize(11f);
            count.setTextColor(Theme.textSecondary);
            header.addView(count);
        }
        container.addView(header);

        if (item.assets.isEmpty()) {
            TextView none = new TextView(context);
            none.setText(R.string.no_assets);
            none.setTextSize(12f);
            none.setTextColor(Theme.textSecondary);
            none.setBackgroundResource(R.drawable.bg_asset_row);
            none.setPadding(dp(12), dp(11), dp(12), dp(11));
            container.addView(none);
            return;
        }

        int best = AssetPicker.recommend(item, item.packageName);
        boolean showAll = assetsOpen.contains(item.id);
        int limit = showAll ? item.assets.size() : Math.min(item.assets.size(), 6);
        for (int i = 0; i < limit; i++) {
            boolean highlight = i == best && isApk(item.assets.get(i));
            container.addView(assetRow(item, item.assets.get(i), highlight), assetRowParams());
        }
        if (item.assets.size() > 6) {
            TextView more = new TextView(context);
            more.setText(showAll ? context.getString(R.string.asset_less)
                    : context.getString(R.string.asset_more, item.assets.size() - 6));
            more.setTextSize(12f);
            more.setTextColor(Theme.accent);
            more.setGravity(android.view.Gravity.CENTER);
            more.setBackgroundResource(R.drawable.bg_asset_row);
            more.setPadding(dp(10), dp(9), dp(10), dp(9));
            more.setOnClickListener(v -> {
                if (!assetsOpen.remove(item.id)) assetsOpen.add(item.id);
                notifyDataSetChanged();
            });
            LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            moreParams.topMargin = dp(6);
            container.addView(more, moreParams);
        }
    }

    private LinearLayout.LayoutParams assetRowParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(6);
        return params;
    }

    /** One asset: type badge, name, size + arch chips, download affordance. */
    private View assetRow(final TrackedItem item, final TrackedItem.Asset asset, boolean best) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(8), dp(10));
        row.setBackground(Ui.ripple(context, context.getDrawable(
                best ? R.drawable.bg_asset_row_best : R.drawable.bg_asset_row), 12));

        String type = extensionOf(asset.name);
        TextView badge = new TextView(context);
        badge.setText(type);
        badge.setGravity(android.view.Gravity.CENTER);
        badge.setTextSize(10f);
        badge.setTypeface(null, android.graphics.Typeface.BOLD);
        badge.setTextColor(typeColor(type));
        badge.setBackgroundResource(R.drawable.bg_asset_badge);
        row.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.leftMargin = dp(10);
        textParams.rightMargin = dp(8);
        row.addView(texts, textParams);

        TextView name = new TextView(context);
        name.setText(asset.name);
        name.setTextSize(13.5f);
        name.setTextColor(Theme.textPrimary);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setLineSpacing(dp(1), 1f);
        texts.addView(name);

        LinearLayout chips = new LinearLayout(context);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chipRow = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipRow.topMargin = dp(5);
        texts.addView(chips, chipRow);

        String size = Format.size(asset.size);
        if (!size.isEmpty()) {
            chips.addView(chip(size, false));
        }
        String arch = archOf(asset.name);
        if (!arch.isEmpty()) {
            chips.addView(chip(arch, false));
        }
        if (best) {
            chips.addView(chip(context.getString(R.string.asset_recommended), true));
        }

        // 原来整行点了是「用浏览器打开」，只有右侧小图标才是下载——APK 行这么分工很容易点错。
        // 现在按类型分：APK 行整行就是下载，别的文件整行才是打开，按钮上也直接写字。
        final boolean apk = isApk(asset);
        TextView action = new TextView(context);
        action.setText(apk ? R.string.asset_download : R.string.asset_open);
        action.setTextSize(12f);
        action.setTypeface(null, android.graphics.Typeface.BOLD);
        action.setTextColor(apk ? (best ? Theme.good : Theme.accent) : Theme.textSecondary);
        action.setGravity(android.view.Gravity.CENTER);
        action.setBackgroundResource(apk ? R.drawable.bg_chip_green : R.drawable.bg_chip);
        action.setPadding(dp(9), dp(3), dp(9), dp(3));
        action.setContentDescription("下载 " + asset.name);
        row.addView(action);

        action.setOnClickListener(v -> callback.onDownloadAsset(item, asset));
        row.setOnClickListener(v -> {
            if (apk) {
                callback.onDownloadAsset(item, asset);
            } else {
                callback.onOpenAsset(item, asset);
            }
        });
        return row;
    }

    private TextView chip(String text, boolean highlight) {
        TextView chip = new TextView(context);
        chip.setText(text);
        chip.setTextSize(10.5f);
        chip.setTextColor(highlight ? Theme.good : Theme.textSecondary);
        chip.setBackgroundResource(highlight ? R.drawable.bg_chip_green : R.drawable.bg_chip);
        chip.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(5);
        chip.setLayoutParams(params);
        return chip;
    }

    private static boolean isApk(TrackedItem.Asset asset) {
        return asset.name != null && asset.name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    private static String extensionOf(String name) {
        if (name == null) return "FILE";
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot < 0 || dot == lower.length() - 1) return "FILE";
        String ext = lower.substring(dot + 1);
        if (ext.length() > 4) ext = ext.substring(0, 4);
        return ext.toUpperCase(Locale.ROOT);
    }

    private static int typeColor(String type) {
        switch (type) {
            case "APK": return Theme.good;
            case "XAPK":
            case "APKS": return Theme.lime;
            case "ZIP":
            case "AAB": return Theme.accent;
            default: return Theme.textSecondary;
        }
    }

    /** Architecture guessed from the asset name, since GitHub gives us nothing else. */
    private static String archOf(String name) {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.contains("arm64") || lower.contains("aarch64")) return "arm64-v8a";
        if (lower.contains("armeabi") || lower.contains("armv7")) return "armeabi-v7a";
        if (lower.contains("x86_64")) return "x86_64";
        if (lower.contains("x86")) return "x86";
        if (lower.contains("universal") || lower.contains("all")) return "通用";
        return "";
    }

    private String buildCompare(TrackedItem item, String pkg) {
        String latest = item.effectiveTag().isEmpty() ? "—" : item.effectiveTag();
        String installed = pkg.isEmpty() ? "" : installedVersion(pkg);
        if (installed.isEmpty()) {
            return "最新版本 " + latest + " · 本机未安装";
        }
        String verdict;
        if (VersionCompare.sameVersion(latest, installed)) {
            verdict = "✓ 已是最新" + noteFor(latest, installed);
        } else if (VersionCompare.isNewer(latest, installed)) {
            verdict = "↑ 可以更新";
        } else {
            verdict = "本地版本领先于跟踪版本";
        }
        return "已安装 " + installed + "  →  最新 " + latest + "\n" + verdict;
    }

    private Status describe(TrackedItem item, String pkg) {
        if (!item.error.isEmpty()) {
            return new Status("检测失败 · " + item.error, Theme.danger, false, false);
        }
        if (!item.supported()) {
            return new Status("这个来源模式暂不支持（仅 GitHub 仓库）", Theme.textSecondary, false, false);
        }
        if (item.latestTag.isEmpty()) {
            return new Status("未检测 · 点右侧刷新试试", Theme.textSecondary, false, false);
        }
        String latest = item.effectiveTag();
        if (pkg.isEmpty()) {
            return new Status("最新 " + latest + " · 未绑定包名（点这里绑定）", Theme.textSecondary, false, true);
        }
        String installed = installedVersion(pkg);
        if (installed.isEmpty()) {
            return new Status("最新 " + latest + " · 本机未安装（点这里绑定）", Theme.textSecondary, false, true);
        }
        if (VersionCompare.sameVersion(latest, installed)) {
            return new Status("已是最新 · " + installed + noteFor(latest, installed), Theme.good, true, false);
        }
        if (VersionCompare.isNewer(latest, installed)) {
            if (item.ignoredCurrent()) {
                return new Status("已安装 " + installed + " · " + latest + " 已被忽略",
                        Theme.textSecondary, true, false);
            }
            return new Status("已安装 " + installed + " → 有新版本 " + latest, Theme.lime, false, false);
        }
        return new Status("本地 " + installed + " 高于 " + latest, Theme.textSecondary, true, false);
    }

    /** Explains a tag that only matches after ignoring a build prefix, so the row is not confusing. */
    private static String noteFor(String tag, String installed) {
        if (VersionCompare.compare(tag, installed) == 0) return "";
        return "（tag 前缀视作构建号）";
    }

    private ColorStateList tint(boolean picked) {
        if (pickedTint == null) {
            pickedTint = ColorStateList.valueOf(Theme.good);
            faintTint = ColorStateList.valueOf(Theme.textFaint);
        }
        return picked ? pickedTint : faintTint;
    }

    private Drawable loadIcon(String pkg) {
        if (iconCache.containsKey(pkg)) {
            return iconCache.get(pkg);
        }
        Drawable drawable = null;
        try {
            drawable = pm.getApplicationIcon(pkg);
        } catch (Exception ignored) {
        }
        iconCache.put(pkg, drawable);
        return drawable;
    }

    private String installedVersion(String pkg) {
        if (versionCache.containsKey(pkg)) {
            String cached = versionCache.get(pkg);
            return cached == null ? "" : cached;
        }
        String version = "";
        try {
            PackageInfo info = pm.getPackageInfo(pkg, 0);
            if (info.versionName != null) version = info.versionName;
        } catch (Exception ignored) {
        }
        versionCache.put(pkg, version);
        return version;
    }

    private static String initial(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) return "?";
        return trimmed.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class Status {
        final String text;
        final int color;
        final boolean latest;
        final boolean bindable;

        Status(String text, int color, boolean latest, boolean bindable) {
            this.text = text;
            this.color = color;
            this.latest = latest;
            this.bindable = bindable;
        }
    }
}