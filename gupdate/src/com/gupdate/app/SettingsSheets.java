package com.gupdate.app;

import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 设置页那几张 sheet 的构建器：排序、显示模式、通知、本次结果、检查新版本、检测历史、诊断、
 * 检测设置。
 *
 * <p>为什么单独一个类：这些 builder 跟列表、筛选、检测一点关系都没有，只是"往一张 sheet 里
 * 摆行"，但每一块都有几十行。它们挤在 {@code MainActivity} 里时，那个类涨到 3363 行，
 * 离 3500 的行数闸门只剩 137 行——下一个功能都放不进去。搬出来之后主类只剩"什么时候弹哪张
 * sheet"这一层决定，具体怎么摆都归这里。
 *
 * <p>为什么不是继续往 {@link SettingsPane} 里塞：那个类管的是设置页的整页骨架（滚动、
 * 分组卡、边缘返回手势），跟这些独立弹层不是一回事，混在一起会让它自己也变成第二个大杂烩。
 */
final class SettingsSheets {

    private final MainActivity act;

    SettingsSheets(MainActivity act) {
        this.act = act;
    }

    void showSortSheet() {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView hint = act.sectionLabel(R.string.sort_title);
        body.addView(hint);
        final String[] labels = {
                act.getString(R.string.sort_recent),
                act.getString(R.string.sort_name),
                act.getString(R.string.sort_update),
        };
        for (int i = 0; i < labels.length; i++) {
            final int which = i;
            body.addView(act.choiceRow(labels[i], act.sortMode == which, v -> {
                act.dismissSheet();
                act.sortMode = which;
                act.settings.sortMode = which;
                act.settings.save(act);
                act.applyFilter();
                act.updateHeader();
            }));
        }
        body.addView(act.sectionLabel(R.string.menu_order));
        for (int i = 0; i < 2; i++) {
            final boolean ascending = i == 0;
            body.addView(act.choiceRow(
                    act.getString(ascending ? R.string.order_asc : R.string.order_desc),
                    act.orderAsc == ascending, v -> {
                        act.dismissSheet();
                        act.orderAsc = ascending;
                        act.settings.orderAsc = act.orderAsc;
                        act.settings.save(act);
                        act.applyFilter();
                        act.updateHeader();
                    }));
        }
        act.showSheet(R.string.menu_sort, body, false, null);
    }

    void showDisplayModeDialog() {
        final String[] keys = {Theme.MODE_SYSTEM, Theme.MODE_LIGHT, Theme.MODE_DARK};
        String[] labels = {
                act.getString(R.string.mode_system),
                act.getString(R.string.mode_light),
                act.getString(R.string.mode_dark),
        };
        int checked = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(act.settings.displayMode)) checked = i;
        }
        act.showChoiceSheet(R.string.menu_display_mode, labels, checked,
                act.getString(R.string.mode_hint), which -> {
                    act.settings.displayMode = keys[which];
                    act.settings.save(act);
                    act.recreate();
                });
    }

    void showFloatBehaviorDialog() {
        final String[] keys = {"summary_only", "start_only", "start_and_finish"};
        String[] labels = {
                act.getString(R.string.float_summary_only),
                act.getString(R.string.float_start_only),
                act.getString(R.string.float_start_finish),
        };
        int checked = 2;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(act.settings.islandFloatBehavior)) checked = i;
        }
        act.showChoiceSheet(R.string.opt_island_float, labels, checked,
                act.getString(R.string.float_hint), which -> {
                    act.settings.islandFloatBehavior = keys[which];
                    act.settings.save(act);
                    act.toast(act.getString(R.string.saved) + " · " + act.settings.floatBehaviorLabel());
                });
    }

    String notificationPermissionLabel() {
        boolean granted = Build.VERSION.SDK_INT < 33
                || act.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
        return granted ? act.getString(R.string.notify_permission_on)
                : act.getString(R.string.notify_permission_off);
    }

    void showNotifySettings() {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_header);
        int pad = act.dp(14);
        card.setPadding(pad, act.dp(Theme.GAP_12), pad, act.dp(Theme.GAP_12));

        TextView title = new TextView(act);
        title.setText(R.string.notify_capability);
        title.setTextColor(Theme.accent);
        title.setTextSize(Theme.size(13f));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView capability = new TextView(act);
        capability.setText(GUpdateNotify.capabilitySummary(act));
        capability.setTextColor(Theme.textSecondary);
        capability.setTextSize(Theme.size(11.5f));
        capability.setLineSpacing(act.dp(2), 1f);
        capability.setPadding(0, act.dp(5), 0, 0);
        card.addView(capability);

        TextView hint = new TextView(act);
        hint.setText(GUpdateNotify.canUseSuperIsland(act)
                ? R.string.notify_hint_ok
                : R.string.notify_hint_fallback);
        hint.setTextColor(GUpdateNotify.canUseSuperIsland(act) ? Theme.good : Theme.lime);
        hint.setTextSize(Theme.size(11f));
        hint.setPadding(0, act.dp(5), 0, 0);
        card.addView(hint);
        body.addView(card);

        body.addView(act.sectionLabel(R.string.notify_section));
        act.addToggleText(body, R.string.opt_super_island, act.getString(R.string.opt_super_island_desc),
                act.settings.superIsland, value -> {
                    act.settings.superIsland = value;
                    if (value) act.maybeAskNotificationPermission();
                });
        act.addSheetRow(body, R.drawable.ic_share, R.string.opt_island_float,
                act.settings.floatBehaviorLabel(), v -> {
                    act.dismissSheet();
                    act.showFloatBehaviorDialog();
                });
        act.addToggleText(body, R.string.opt_island_bypass,
                act.getString(R.string.opt_island_bypass_desc), act.settings.islandBypass,
                value -> act.settings.islandBypass = value);

        body.addView(act.sectionLabel(R.string.notify_system_section));
        act.addSheetRow(body, R.drawable.ic_check, R.string.notify_permission_title,
                notificationPermissionLabel(), v -> act.openNotificationSettings());
        act.addSheetRow(body, R.drawable.ic_bell, R.string.menu_notify_test,
                act.getString(R.string.notify_test_desc), v -> {
                    act.dismissSheet();
                    act.sendTestNotification();
                });

        act.showSheet(R.string.menu_notify, body, true, null);
    }

    String overviewSummary() {
        int updates = 0;
        for (TrackedItem item : act.allItems) {
            if (!item.supported() || item.latestTag.isEmpty()) continue;
            String installed = act.installedVersion(item.packageName);
            if (installed.isEmpty()) continue;
            if (VersionCompare.isNewer(item.effectiveTag(), installed)) updates++;
        }
        int[] fork = act.forkPane == null ? new int[]{0, 0, 0} : act.forkPane.snapshot();
        long at = TrackStore.lastCheckedAt(act);
        if (updates == 0 && fork[2] == 0 && act.failedCount == 0) return "还没有跑过检测";
        return "软件 " + updates + " 个可升级 · Fork " + fork[0] + " 个可快进"
                + (at > 0 ? " · " + Format.relative(at) : "");
    }

    void showOverview() {
        int updates = 0;
        int latest = 0;
        for (TrackedItem item : act.allItems) {
            if (!item.supported() || item.latestTag.isEmpty()) continue;
            String installed = act.installedVersion(item.packageName);
            if (installed.isEmpty()) continue;
            if (VersionCompare.isNewer(item.effectiveTag(), installed)) updates++;
            else latest++;
        }
        int[] fork = act.forkPane == null ? new int[]{0, 0, 0} : act.forkPane.snapshot();
        if (updates == 0 && fork[2] == 0 && act.failedCount == 0) {
            act.toast("还没有跑过检测，先点一次刷新");
            return;
        }
        // 以前这里是一段纯文本，看完还得自己去底栏找那一页。现在每行都点到对应的页。
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(act.dp(Theme.GAP_4), act.dp(Theme.GAP_2), act.dp(Theme.GAP_4), act.dp(Theme.GAP_2));

        act.sheets.row(body, R.drawable.ic_refresh, "软件更新",
                updates + " 个可升级 · " + latest + " 个已最新"
                        + (act.failedCount > 0 ? " · " + act.failedCount + " 个失败" : "")
                        + "，共 " + act.allItems.size() + " 个跟踪项",
                v -> {
                    act.dismissSheet();
                    act.setPage(0);
                });
        act.sheets.row(body, R.drawable.ic_swap, "Fork 跟进",
                "比过 " + fork[2] + " 个 · " + fork[0] + " 个可快进"
                        + (fork[1] > 0 ? " · " + fork[1] + " 个失败" : ""),
                v -> {
                    act.dismissSheet();
                    act.setPage(1);
                });
        act.sheets.row(body, R.drawable.ic_ring, "GitHub 额度", GhClient.summary(), null);

        act.showSheet(R.string.menu_overview, body, false, null);
    }

    /** 自己的新版本：一次请求；有新版本时不光报一声，还给出打开发布页/复制链接两个动作。 */
    void checkSelfUpdate() {
        final String token = TrackStore.token(act);
        act.toast("正在检查新版本…");
        new Thread(() -> {
            final SelfUpdate.Result result = SelfUpdate.check(act, token);
            act.runOnUiThread(() -> {
                if (!result.newer || result.url.isEmpty()) {
                    act.toast(result.message);
                    return;
                }
                LinearLayout body = new LinearLayout(act);
                body.setOrientation(LinearLayout.VERTICAL);
                body.setPadding(act.dp(Theme.GAP_4), act.dp(Theme.GAP_2), act.dp(Theme.GAP_4), act.dp(Theme.GAP_2));
                act.sheets.row(body, R.drawable.ic_download, "打开发布页", result.message,
                        v -> {
                            act.dismissSheet();
                            act.openUrl(result.url);
                        });
                act.sheets.row(body, R.drawable.ic_share, "复制下载链接", result.url, v -> {
                    act.copy(result.url);
                    act.toast("链接已复制，粘到浏览器就能下");
                });
                act.showSheet(R.string.menu_self_update, body, false, null);
            });
        }).start();
    }

    void showHistory() {
        List<String> history = TrackStore.history(act);
        StringBuilder sb = new StringBuilder();
        if (history.isEmpty()) {
            sb.append(act.getString(R.string.history_empty));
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
        Ui.message(act, act.getString(R.string.history_title), sb.toString().trim());
    }

    void showDebug() {
        final String text = act.debugText();
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, act.dp(Theme.GAP_2), 0, act.dp(Theme.GAP_2));

        TextView view = new TextView(act);
        view.setText(text);
        view.setTextSize(Theme.size(12f));
        view.setTextColor(Theme.textPrimary);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setLineSpacing(act.dp(4), 1f);
        view.setBackgroundResource(R.drawable.bg_header);
        int pad = act.dp(14);
        view.setPadding(pad, pad, pad, pad);
        body.addView(view);

        act.addSheetRow(body, R.drawable.ic_share, R.string.debug_copy, "整段文本进剪贴板", v -> {
            act.copy(text);
            act.toast("诊断信息已复制");
        });
        act.addSheetRow(body, R.drawable.ic_download, R.string.debug_export,
                "写进 下载/" + DownloadHelper.FOLDER, v -> {
                    act.dismissSheet();
                    act.exportDebug(text);
                });

        act.showSheet(R.string.debug_title, body, false, null);
    }

    String debugText() {
        StringBuilder sb = new StringBuilder();
        sb.append("G-Update ").append(act.appVersion()).append('\n');
        sb.append("机型 ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE)
                .append("（SDK ").append(Build.VERSION.SDK_INT).append("）\n");
        sb.append("时间 ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date())).append('\n');
        sb.append("跟踪项 ").append(act.allItems.size()).append(" 项\n");
        sb.append("抓取方式 GitHub API（403 时自动 Atom 兜底）")
                .append(TextUtils.isEmpty(TrackStore.token(act)) ? "（无 token）" : "（已填 token）")
                .append('\n');
        sb.append("上次检测 ").append(TrackStore.lastCheckedAt(act) <= 0
                ? "从未" : Format.clock(TrackStore.lastCheckedAt(act)))
                .append(act.lastCheckMs > 0
                        ? " · 耗时 " + String.format(Locale.CHINA, "%.1f", act.lastCheckMs / 1000.0) + " 秒"
                        : "")
                .append(" · 并发 ").append(UpdateChecker.parallelism(TrackStore.token(act)))
                .append('\n');
        int errors = 0;
        for (TrackedItem item : act.allItems) {
            if (!item.error.isEmpty()) errors++;
        }
        sb.append("失败项 ").append(errors).append(" 项\n");
        sb.append("GitHub 额度 ").append(UpdateChecker.rateSummary()).append('\n');
        sb.append("权限 ").append(Perm.summary(act)).append('\n');
        sb.append("显示模式 ").append(Theme.label(act.settings))
                .append(" · 启动检测 ").append(act.settings.autoCheckOnLaunch ? "开" : "关")
                .append(" · 外部下载 ").append(act.settings.externalDownload ? "开" : "关").append('\n');
        if (errors > 0) {
            sb.append("\n最近错误\n");
            int shown = 0;
            for (TrackedItem item : act.allItems) {
                if (item.error.isEmpty()) continue;
                sb.append("· ").append(item.displayName()).append("：").append(item.error).append('\n');
                if (++shown >= 8) break;
            }
        }
        String crash = Crash.latest(act);
        sb.append("\n上次崩溃 ").append(crash.isEmpty() ? "无" : "有记录").append('\n');
        if (!crash.isEmpty()) {
            sb.append(crash.length() > 1200 ? crash.substring(0, 1200) + "\n…" : crash);
        }
        return sb.toString();
    }

    void showCheckSettings() {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(act.summaryBox());
        body.addView(act.sectionLabel(R.string.check_strategy));

        act.addToggle(body, R.string.opt_prerelease_all, R.string.opt_prerelease_all_desc,
                act.settings.prereleaseAll, value -> act.settings.prereleaseAll = value);
        act.addToggle(body, R.string.opt_prerelease_sub, R.string.opt_prerelease_sub_desc,
                act.settings.prereleaseSub, value -> act.settings.prereleaseSub = value);
        act.addToggle(body, R.string.opt_aggressive, R.string.opt_aggressive_desc,
                act.settings.aggressiveFilter, value -> act.settings.aggressiveFilter = value);
        act.addToggle(body, R.string.opt_precise, R.string.opt_precise_desc,
                act.settings.preciseVersion, value -> act.settings.preciseVersion = value);
        act.addToggle(body, R.string.opt_scan_system, R.string.opt_scan_system_desc,
                act.settings.scanSystem, value -> act.settings.scanSystem = value);
        act.addToggle(body, R.string.opt_deep, R.string.opt_deep_desc,
                act.settings.deepProfile, value -> act.settings.deepProfile = value);

        body.addView(act.sectionLabel(R.string.download_section));
        act.addToggle(body, R.string.opt_external_download, R.string.opt_external_download_desc,
                act.settings.externalDownload, value -> {
                    act.settings.externalDownload = value;
                    act.settings.save(act);
                });
        act.addToggle(body, R.string.opt_auto_install, R.string.opt_auto_install_desc,
                act.settings.autoInstall, value -> {
                    act.settings.autoInstall = value;
                    act.settings.save(act);
                });
        act.addToggle(body, R.string.opt_wifi_only, R.string.opt_wifi_only_desc,
                act.settings.wifiOnly, value -> {
                    act.settings.wifiOnly = value;
                    act.settings.save(act);
                });

        // 缓存以前只有上限没有入口：用户看不到它占了多少，也没法手动清掉重新拉一遍。
        final long cache = HttpCache.size(act);
        act.addSheetRow(body, R.drawable.ic_refresh, R.string.menu_cache,
                cache <= 0 ? "没有缓存" : Format.size(cache) + " · 点一下清空", v -> {
                    HttpCache.clear(act);
                    act.dismissSheet();
                    act.toast(act.getString(R.string.cache_cleared));
                });

        act.showSheet(R.string.menu_check_settings, body, true, null);
    }
}
