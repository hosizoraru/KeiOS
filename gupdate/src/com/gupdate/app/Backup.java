package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Whole-app backup: settings, the tracked list, the 清单 page preferences and the GitHub token in
 * one self-describing file. The tracked block keeps the same {@code gupdate.github.tracked/v4}
 * payload the plain export writes, so a backup file degrades gracefully into a list import.
 *
 * <p>Nothing here touches the file system; the caller owns the write/read of the document.
 */
final class Backup {

    static final String FORMAT = "gupdate.backup/v1";
    static final int SCHEMA = 1;

    private static final String PREFS_PANE = "fork_pane";
    private static final String KEY_SETTINGS = "settings_v2";
    private static final String KEY_TOKEN = "token";

    /** What a parsed backup carries; every field may be absent. */
    static final class Snapshot {
        String settingsJson = "";
        String token = "";
        boolean hasToken;
        JSONObject pane;
        ImportParser.Result tracked;
        /** 上次检测时间与检测历史；老备份没有这两块，has* 为 false。 */
        long lastCheck;
        boolean hasLastCheck;
        String historyText = "";
        boolean hasHistory;
        /** 每条的上次检测结果（版本号、Assets、失败原因），按 id 覆盖回去。 */
        List<TrackedItem> runState;
        String versionName = "";
        int versionCode;
        long exportedAtMillis;
    }

    private Backup() {
    }

    /**
     * Cheap sniff before the real parse: a backup must not be handed to the tracks-only parser, and
     * the tracks-only file must keep working exactly as before.
     */
    static boolean looksLikeBackup(String raw) {
        if (raw == null) return false;
        String text = stripBom(raw.trim());
        if (!text.startsWith("{")) return false;
        return text.contains("gupdate.backup/");
    }

    static String build(Context context, List<TrackedItem> items, Map<String, String> localTypes)
            throws Exception {
        SharedPreferences prefs = Prefs.app(context);
        SharedPreferences pane = context.getSharedPreferences(PREFS_PANE, Context.MODE_PRIVATE);

        JSONObject root = new JSONObject();
        root.put("format", FORMAT);
        root.put("schemaVersion", SCHEMA);
        root.put("app", context.getPackageName());
        root.put("versionName", versionName(context));
        root.put("versionCode", versionCode(context));
        root.put("exportedAtMillis", System.currentTimeMillis());
        root.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(new Date()));
        root.put("settings", readObject(prefs.getString(KEY_SETTINGS, "")));
        root.put("tracked", Exporter.buildObject(items, localTypes));
        // 检测状态另放一块：last_check / history / 每条上次结果。清单本身仍走 tracked，
        // 这样备份文件丢进「只认清单」的旧版本里也能退化成一次普通导入。
        root.put("state", buildState(context, items));

        // 只有真的有 token 才写；没写等于「这次备份不涉及 token」，恢复时不会把本机已有的清掉。
        String token = prefs.getString(KEY_TOKEN, "");
        if (token != null && !token.trim().isEmpty()) root.put("token", token.trim());

        JSONObject paneJson = new JSONObject();
        paneJson.put("hub", pane.getString("hub", "shinnaluo/G-Update"));
        paneJson.put("sortRepos", pane.getInt("sortRepos", 0));
        paneJson.put("sortTargets", pane.getInt("sortTargets", 0));
        paneJson.put("sortAsc", pane.getBoolean("sortAsc", true));
        paneJson.put("kinds", pane.getString("kinds", ""));
        paneJson.put("selected", new JSONArray(pane.getStringSet("selected", new HashSet<String>())));
        // 是不是「用户动过选择」必须原样带走：空集合配 selectedReady=false 是「还没选过」，
        // 配 true 才是「选了零项」，反推会把后者当成前者。
        paneJson.put("selectedReady", pane.getBoolean("selectedReady", false));
        // Fork 页的列表缓存与上次刷新时间：不带上，恢复后那一页要重新拉一次才有内容。
        paneJson.put("forks", pane.getString("forks", ""));
        paneJson.put("lastAt", pane.getLong("lastAt", 0L));
        root.put("forkPane", paneJson);

        return root.toString(2);
    }

    /** 变更说明只留前 4000 字：整份塞进备份会让文件翻几倍，卡片里也看不完。 */
    private static final int BODY_CAP = 4000;

    private static JSONObject buildState(Context context, List<TrackedItem> items)
            throws Exception {
        JSONObject state = new JSONObject();
        state.put("lastCheck", TrackStore.lastCheckedAt(context));
        JSONArray history = new JSONArray();
        for (String line : TrackStore.history(context)) history.put(line);
        state.put("history", history);
        // 整条 TrackedItem 存进来：定义字段与 tracked 块重复，但换机恢复后版本号、Assets、
        // 失败原因能立刻显示，不用等第一轮检测。
        JSONArray rows = new JSONArray();
        for (TrackedItem item : items) {
            JSONObject row = item.toJson();
            String body = row.optString("latestBody", "");
            if (body.length() > BODY_CAP) row.put("latestBody", body.substring(0, BODY_CAP) + "…");
            rows.put(row);
        }
        state.put("items", rows);
        return state;
    }

    static String fileName() {
        return Exporter.fileName("gupdate-backup-");
    }

    static Snapshot parse(String raw) throws Exception {
        String text = stripBom(raw == null ? "" : raw.trim());
        if (text.isEmpty()) throw new IllegalArgumentException("文件是空的");
        JSONObject root = new JSONObject(text);
        String format = root.optString("format", "");
        if (!format.startsWith("gupdate.backup/")) {
            throw new IllegalArgumentException("不是 G-Update 备份文件（format=" + format + "）");
        }
        Snapshot snap = new Snapshot();
        JSONObject settings = root.optJSONObject("settings");
        if (settings != null) snap.settingsJson = settings.toString();
        snap.versionName = root.optString("versionName", "");
        snap.versionCode = root.optInt("versionCode", 0);
        snap.exportedAtMillis = root.optLong("exportedAtMillis", 0L);
        if (root.has("token")) {
            snap.token = root.optString("token", "").trim();
            snap.hasToken = true;
        }
        snap.pane = root.optJSONObject("forkPane");
        JSONObject state = root.optJSONObject("state");
        if (state != null) {
            if (state.has("lastCheck")) {
                snap.lastCheck = state.optLong("lastCheck", 0L);
                snap.hasLastCheck = true;
            }
            JSONArray history = state.optJSONArray("history");
            if (history != null) {
                StringBuilder joined = new StringBuilder();
                for (int i = 0; i < history.length(); i++) {
                    String line = history.optString(i, "").trim();
                    if (line.isEmpty()) continue;
                    if (joined.length() > 0) joined.append('\n');
                    joined.append(line);
                }
                snap.historyText = joined.toString();
                snap.hasHistory = true;
            }
            JSONArray rows = state.optJSONArray("items");
            if (rows != null) {
                snap.runState = new ArrayList<>();
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    TrackedItem saved = TrackedItem.fromJson(row);
                    if (saved.checkedAt > 0 || !saved.error.isEmpty()) snap.runState.add(saved);
                }
            }
        }
        JSONObject tracked = root.optJSONObject("tracked");
        if (tracked != null) snap.tracked = ImportParser.parse(tracked.toString());
        return snap;
    }

    /**
     * @param restoreState 只在「清空后恢复」时为 true：检测状态属于快照，合并模式下写回去会让
     *                     头部突然显示成几个月前，历史也被别人的记录顶掉
     * @return true when settings were actually written (the file carried a settings block)
     */
    static boolean applySettings(Context context, Snapshot snap, boolean restoreState) {
        boolean restored = false;
        if (snap.settingsJson != null && !snap.settingsJson.isEmpty()) {
            Prefs.app(context)
                    .edit().putString(KEY_SETTINGS, snap.settingsJson).apply();
            restored = true;
        }
        if (snap.hasToken) {
            TrackStore.setToken(context, snap.token);
        }
        if (restoreState && (snap.hasLastCheck || snap.hasHistory)) {
            SharedPreferences.Editor edit = Prefs.app(context).edit();
            if (snap.hasLastCheck) edit.putLong("last_check", snap.lastCheck);
            if (snap.hasHistory) edit.putString("history", snap.historyText);
            edit.apply();
        }
        JSONObject pane = snap.pane;
        if (pane != null) {
            SharedPreferences.Editor edit = context
                    .getSharedPreferences(PREFS_PANE, Context.MODE_PRIVATE).edit();
            String hub = pane.optString("hub", "").trim();
            if (!hub.isEmpty()) edit.putString("hub", hub);
            if (pane.has("sortRepos")) edit.putInt("sortRepos", pane.optInt("sortRepos", 0));
            if (pane.has("sortTargets")) edit.putInt("sortTargets", pane.optInt("sortTargets", 0));
            if (pane.has("sortAsc")) edit.putBoolean("sortAsc", pane.optBoolean("sortAsc", true));
            if (pane.has("kinds")) edit.putString("kinds", pane.optString("kinds", ""));
            if (pane.has("forks")) edit.putString("forks", pane.optString("forks", ""));
            if (pane.has("lastAt")) edit.putLong("lastAt", pane.optLong("lastAt", 0L));
            JSONArray selected = pane.optJSONArray("selected");
            if (selected != null) {
                Set<String> keys = new HashSet<>();
                for (int i = 0; i < selected.length(); i++) {
                    String key = selected.optString(i, "").trim();
                    if (!key.isEmpty()) keys.add(key);
                }
                edit.putStringSet("selected", keys);
                // 老备份没有这个字段时按「有内容才算选过」兜底，新备份一律原样写回。
                edit.putBoolean("selectedReady", pane.has("selectedReady")
                        ? pane.optBoolean("selectedReady", false) : !keys.isEmpty());
            }
            edit.apply();
        }
        return restored;
    }

    /**
     * 把备份里的「上次检测结果」按 id 盖回当前列表。定义字段已经在导入时定好了，
     * 这里只搬检测结果，不动 owner / repo / 忽略 tag。
     *
     * @return 实际盖回的条数
     */
    static int applyRunState(List<TrackedItem> live, List<TrackedItem> stored) {
        if (stored == null || stored.isEmpty()) return 0;
        Map<String, TrackedItem> byId = new HashMap<>();
        for (TrackedItem item : live) byId.put(item.id, item);
        int applied = 0;
        for (TrackedItem saved : stored) {
            TrackedItem target = byId.get(saved.id);
            if (target == null) continue;
            target.checkedAt = saved.checkedAt;
            target.latestTag = saved.latestTag;
            target.latestUrl = saved.latestUrl;
            target.latestPublishedDate = saved.latestPublishedDate;
            target.latestBody = saved.latestBody;
            target.latestPreTag = saved.latestPreTag;
            target.latestPreUrl = saved.latestPreUrl;
            target.assets = saved.assets;
            target.latestRunId = saved.latestRunId;
            target.latestRunUrl = saved.latestRunUrl;
            target.latestRunDate = saved.latestRunDate;
            target.lastSeenRunId = saved.lastSeenRunId;
            target.newBuild = saved.newBuild;
            target.error = saved.error;
            applied++;
        }
        return applied;
    }

    static String describe(Snapshot snap) {
        StringBuilder sb = new StringBuilder();
        sb.append(snap.versionName.isEmpty() ? "未知版本" : snap.versionName);
        if (snap.exportedAtMillis > 0) {
            sb.append(" 于 ").append(new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(snap.exportedAtMillis))).append(" 导出");
        }
        return sb.toString();
    }

    private static JSONObject readObject(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    private static String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text == null ? "" : text;
    }

    private static String versionName(Context context) {
        PackageInfo info = info(context);
        return info == null || info.versionName == null ? "" : info.versionName;
    }

    private static int versionCode(Context context) {
        PackageInfo info = info(context);
        return info == null ? 0 : info.versionCode;
    }

    private static PackageInfo info(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        } catch (Exception error) {
            return null;
        }
    }
}