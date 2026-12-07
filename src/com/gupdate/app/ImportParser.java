package com.gupdate.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a tracked-list payload: ours ("gupdate.github.tracked/v4"), the KeiOS v1-v4 files this app
 * still accepts, a bare array, {@code trackedItems}, or a {@code payload} wrapper. The format string
 * is reported but never validated, so a future schema bump cannot lock an old file out.
 *
 * <p>Both writers emit the same values in a flat form and a nested {@code source}/{@code settings}
 * form; either is accepted here. Entries whose repo cannot be resolved are dropped and counted.
 */
final class ImportParser {

    static final class Result {
        final List<TrackedItem> items = new ArrayList<>();
        int total = 0;
        int invalid = 0;
        /** Rows that parsed fine but belong to a source this build cannot follow. */
        int unsupported = 0;
        int duplicates = 0;
        String format = "";
    }

    private ImportParser() {
    }

    static Result parse(String raw) throws Exception {
        String text = stripBom(raw == null ? "" : raw.trim());
        if (text.isEmpty()) {
            throw new IllegalArgumentException("文件是空的");
        }
        JSONArray array;
        String format = "";
        if (text.startsWith("[")) {
            array = new JSONArray(text);
        } else {
            JSONObject root = new JSONObject(text);
            format = root.optString("format", "");
            JSONObject holder = root;
            if (root.optJSONObject("payload") != null) {
                holder = root.optJSONObject("payload");
                if (format.isEmpty()) {
                    format = holder.optString("format", "");
                }
            }
            array = holder.optJSONArray("items");
            if (array == null) {
                array = holder.optJSONArray("trackedItems");
            }
            if (array == null) {
                throw new IllegalArgumentException(
                        format.isEmpty() ? "没有 items 字段，可能不是跟踪清单" : "格式 " + format + " 里没有 items");
            }
        }

        Result result = new Result();
        result.format = format;
        result.total = array.length();
        Map<String, TrackedItem> merged = new LinkedHashMap<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            if (object == null) {
                result.invalid++;
                continue;
            }
            TrackedItem item = readItem(object);
            if (item == null) {
                if (!object.optString("repoUrl").isEmpty()
                        || object.optJSONObject("source") != null) {
                    result.unsupported++;
                } else {
                    result.invalid++;
                }
                continue;
            }
            if (merged.containsKey(item.id)) {
                // The format keeps the first occurrence of an id; later copies only bump the counter.
                result.duplicates++;
                continue;
            }
            merged.put(item.id, item);
        }
        result.items.addAll(merged.values());
        return result;
    }

    private static TrackedItem readItem(JSONObject object) {
        JSONObject source = object.optJSONObject("source");
        JSONObject settings = object.optJSONObject("settings");

        TrackedItem item = new TrackedItem();
        item.sourceMode = firstNonEmpty(
                object.optString("sourceMode"),
                source == null ? "" : source.optString("mode"),
                "github_repository");
        item.owner = firstNonEmpty(
                object.optString("owner"),
                source == null ? "" : source.optString("owner"));
        item.repo = firstNonEmpty(
                object.optString("repo"),
                source == null ? "" : source.optString("repo"));
        item.repoUrl = firstNonEmpty(
                object.optString("repoUrl"),
                source == null ? "" : source.optString("url"));
        item.packageName = firstNonEmpty(
                object.optString("packageName"),
                source == null ? "" : source.optString("packageName"));
        item.appLabel = object.optString("appLabel", "");
        item.preferPreRelease = object.optBoolean("preferPreRelease", false)
                || object.optBoolean("checkPreRelease", false)
                || (settings != null && settings.optBoolean("preferPreRelease", false));
        item.checkActionsUpdates = object.optBoolean("checkActionsUpdates", false)
                || (settings != null && settings.optBoolean("checkActionsUpdates", false));
        item.updateIntervalMode = firstNonEmpty(
                object.optString("updateIntervalMode"),
                settings == null ? "" : settings.optString("updateIntervalMode"),
                "follow_global");
        String ignoreMode = firstNonEmpty(
                settings == null ? "" : settings.optString("ignoreMode"),
                object.optString("ignoreMode"),
                "none");
        String ignoredKey = firstNonEmpty(
                settings == null ? "" : settings.optString("ignoredStableReleaseKey"),
                object.optString("ignoredStableReleaseKey"));
        if (("current_stable".equals(ignoreMode) || "all_versions".equals(ignoreMode))
                && !ignoredKey.isEmpty()) {
            item.ignoredTag = ignoredKey;
        }
        item.sourceMode = normalizeMode(item.sourceMode);

        if (item.owner.isEmpty() || item.repo.isEmpty()) {
            String[] pair = splitRepoUrl(item.repoUrl);
            if (pair != null) {
                if (item.owner.isEmpty()) item.owner = pair[0];
                if (item.repo.isEmpty()) item.repo = pair[1];
            }
        }
        if (item.repoUrl.isEmpty() && !item.owner.isEmpty() && !item.repo.isEmpty()) {
            item.repoUrl = "https://github.com/" + item.owner + "/" + item.repo;
        }
        if (item.owner.isEmpty() || item.repo.isEmpty()) {
            return null;
        }
        if (item.appLabel.isEmpty()) {
            item.appLabel = item.repo;
        }
        item.id = TrackedItem.buildId(item.owner, item.repo, item.packageName);
        return item;
    }

    /** Accepts the storage ids KeiOS writes plus the short aliases its own reader tolerates. */
    private static String normalizeMode(String value) {
        String mode = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        switch (mode) {
            case "git":
            case "gitee":
            case "gitlab":
                return "git_repository";
            case "github":
            case "repo":
            case "repository":
            case "":
                return "github_repository";
            case "direct":
            case "apk":
            case "subscription":
            case "subscription_project":
                return "direct_apk";
            case "fdroid":
            case "f-droid":
            case "f_droid":
            case "izzy":
            case "izzyondroid":
            case "izzy_on_droid":
                return "fdroid_repository";
            default:
                return mode;
        }
    }

    /** Returns {owner, repo} from a GitHub URL, or null when it is not a GitHub repo URL. */
    private static String[] splitRepoUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        String text = url.trim();
        int scheme = text.indexOf("://");
        if (scheme >= 0) {
            text = text.substring(scheme + 3);
        }
        int slash = text.indexOf('/');
        if (slash < 0) {
            return null;
        }
        String host = text.substring(0, slash).toLowerCase(Locale.ROOT);
        if (!host.equals("github.com") && !host.equals("www.github.com")) {
            return null;
        }
        String path = text.substring(slash + 1);
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int hash = path.indexOf('#');
        if (hash >= 0) {
            path = path.substring(0, hash);
        }
        String[] parts = path.split("/");
        if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return null;
        }
        String repo = parts[1];
        if (repo.endsWith(".git")) {
            repo = repo.substring(0, repo.length() - 4);
        }
        return new String[]{parts[0], repo};
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String stripBom(String text) {
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }
}