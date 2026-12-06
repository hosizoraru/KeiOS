package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Whole-app backup: settings, the tracked list, the 清单 page preferences and the GitHub token in
 * one self-describing file. The tracked part is still the KeiOS v4 payload, so the same file can be
 * handed to KeiOS without conversion — but KeiOS will only read the items, which is expected.
 *
 * <p>Nothing here touches the file system; the caller owns the write/read of the document.
 */
final class Backup {

    static final String FORMAT = "gupdate.backup/v1";
    static final int SCHEMA = 1;

    private static final String PREFS_APP = "kei_update";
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
        SharedPreferences prefs = context.getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE);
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
        root.put("forkPane", paneJson);

        return root.toString(2);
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
        JSONObject tracked = root.optJSONObject("tracked");
        if (tracked != null) snap.tracked = ImportParser.parse(tracked.toString());
        return snap;
    }

    /** @return true when settings were actually written (the file carried a settings block). */
    static boolean applySettings(Context context, Snapshot snap) {
        boolean restored = false;
        if (snap.settingsJson != null && !snap.settingsJson.isEmpty()) {
            context.getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE)
                    .edit().putString(KEY_SETTINGS, snap.settingsJson).apply();
            restored = true;
        }
        if (snap.hasToken) {
            TrackStore.setToken(context, snap.token);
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
            JSONArray selected = pane.optJSONArray("selected");
            if (selected != null) {
                Set<String> keys = new HashSet<>();
                for (int i = 0; i < selected.length(); i++) {
                    String key = selected.optString(i, "").trim();
                    if (!key.isEmpty()) keys.add(key);
                }
                edit.putStringSet("selected", keys);
                edit.putBoolean("selectedReady", !keys.isEmpty());
            }
            edit.apply();
        }
        return restored;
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