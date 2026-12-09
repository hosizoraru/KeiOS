package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** Persisted user preferences for the check pipeline and the list presentation. */
final class Settings {

    private static final String KEY = "settings_v2";

    boolean prereleaseAll = true;
    boolean prereleaseSub = true;
    boolean aggressiveFilter = true;
    boolean preciseVersion = false;
    boolean scanSystem = false;
    boolean deepProfile = false;
    /** 冷启动（每次打开 App）是否自动跑一遍检测；关掉之后只在手动点刷新时检测。 */
    boolean autoCheckOnLaunch = true;

    /** APK 交给系统浏览器（第三方下载器）而不是内置 DownloadManager。 */
    boolean externalDownload = false;
    /** 下完直接拉起系统安装器，不再多问一句“现在安装？”——批量更新时这句会被点 N 次。 */
    boolean autoInstall = false;

    /**
     * 只在 Wi‑Fi 下下载安装包。打开后移动网络直接拒绝，不弹窗也不偷偷走流量；
     * 关着时在移动网络上每轮只问一次「这个包 xx MB，继续下？」。
     */
    boolean wifiOnly = false;
    /** system / light / dark */
    String displayMode = "system";

    /** 0 = 最近检测, 1 = 名称, 2 = 更新优先 — same order as the sort sheet. */
    int sortMode = 0;
    boolean orderAsc = false;
    /** 0 = 全部, 1 = 有更新, 2 = 失败, 3 = 预发行 — same order as the filter sheet. */
    int filterMode = 0;

    /** Super Island (HyperOS Focus notification). Off by default, same as the original. */
    boolean superIsland = false;
    /** summary_only / start_only / start_and_finish — same three values as the original. */
    String islandFloatBehavior = "start_and_finish";
    /** Build the island payload even when the capability signals are missing. */
    boolean islandBypass = false;

    /** Repos the user pressed "忽略" on in the Star List importer, as owner/repo. */
    final java.util.Set<String> starIgnored = new java.util.HashSet<>();

    boolean firstFloat() {
        return !"summary_only".equals(islandFloatBehavior);
    }

    boolean finishFloat() {
        return "start_and_finish".equals(islandFloatBehavior);
    }

    String floatBehaviorLabel() {
        switch (islandFloatBehavior) {
            case "summary_only": return "只在控制台留卡片";
            case "start_only": return "只在开始时弹出";
            default: return "开始和结束都弹出";
        }
    }

    static Settings load(Context context) {
        Settings settings = new Settings();
        String raw = prefs(context).getString(KEY, "");
        if (raw == null || raw.isEmpty()) return settings;
        try {
            JSONObject o = new JSONObject(raw);
            settings.prereleaseAll = o.optBoolean("prereleaseAll", true);
            settings.autoCheckOnLaunch = o.optBoolean("autoCheckOnLaunch", true);
            settings.prereleaseSub = o.optBoolean("prereleaseSub", true);
            settings.aggressiveFilter = o.optBoolean("aggressiveFilter", true);
            settings.preciseVersion = o.optBoolean("preciseVersion", false);
            settings.scanSystem = o.optBoolean("scanSystem", false);
            settings.deepProfile = o.optBoolean("deepProfile", false);
            settings.externalDownload = o.optBoolean("externalDownload", false);
            settings.autoInstall = o.optBoolean("autoInstall", false);
            settings.wifiOnly = o.optBoolean("wifiOnly", false);
            settings.displayMode = o.optString("displayMode", "system");
            settings.sortMode = o.optInt("sortMode", 0);
            settings.orderAsc = o.optBoolean("orderAsc", false);
            settings.filterMode = o.optInt("filterMode", 0);
            settings.superIsland = o.optBoolean("superIsland", false);
            settings.islandFloatBehavior = o.optString("islandFloatBehavior",
                    o.optBoolean("islandFloat", true) ? "start_and_finish" : "summary_only");
            settings.islandBypass = o.optBoolean("islandBypass", false);
            org.json.JSONArray ignored = o.optJSONArray("starIgnored");
            if (ignored != null) {
                for (int i = 0; i < ignored.length(); i++) {
                    String key = ignored.optString(i, "").trim().toLowerCase(java.util.Locale.ROOT);
                    if (!key.isEmpty()) settings.starIgnored.add(key);
                }
            }
        } catch (Exception error) {
            Crash.note(context, "设置读取失败，用默认值：" + error);
        }
        return settings;
    }

    void save(Context context) {
        try {
            JSONObject o = new JSONObject();
            o.put("prereleaseAll", prereleaseAll);
            o.put("autoCheckOnLaunch", autoCheckOnLaunch);
            o.put("prereleaseSub", prereleaseSub);
            o.put("aggressiveFilter", aggressiveFilter);
            o.put("preciseVersion", preciseVersion);
            o.put("scanSystem", scanSystem);
            o.put("deepProfile", deepProfile);
            o.put("externalDownload", externalDownload);
            o.put("autoInstall", autoInstall);
            o.put("wifiOnly", wifiOnly);
            o.put("displayMode", displayMode);
            o.put("sortMode", sortMode);
            o.put("orderAsc", orderAsc);
            o.put("filterMode", filterMode);
            o.put("superIsland", superIsland);
            o.put("islandFloatBehavior", islandFloatBehavior);
            o.put("islandBypass", islandBypass);
            org.json.JSONArray ignored = new org.json.JSONArray();
            for (String key : starIgnored) ignored.put(key);
            o.put("starIgnored", ignored);
            prefs(context).edit().putString(KEY, o.toString()).apply();
        } catch (Exception error) {
            Crash.note(context, "设置保存失败：" + error);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return Prefs.app(context);
    }
}