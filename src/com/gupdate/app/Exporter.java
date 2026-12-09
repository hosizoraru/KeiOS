package com.gupdate.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the tracked-list payload as "gupdate.github.tracked/v4". The field layout is unchanged
 * from the KeiOS v4 payload this app grew out of — only the format banner and the file name are
 * ours now — so files exported by either side still import cleanly into the other.
 */
final class Exporter {

    private Exporter() {
    }

    /**
     * @param localTypes package name -> "user" / "system" for installed apps; used only for the
     *                   local/localAppType fields the original app writes but never depends on.
     */
    static String build(List<TrackedItem> items, Map<String, String> localTypes)
            throws Exception {
        return buildObject(items, localTypes).toString(2);
    }

    /** Same payload as {@link #build}, unformatted — used by the whole-app backup. */
    static JSONObject buildObject(List<TrackedItem> items, Map<String, String> localTypes)
            throws Exception {
        JSONArray array = new JSONArray();
        int preferPre = 0;
        int actions = 0;
        int intervalOverride = 0;
        for (TrackedItem item : items) {
            array.put(toJson(item, localTypes));
            if (item.preferPreRelease) preferPre++;
            if (item.checkActionsUpdates) actions++;
            if (!"follow_global".equals(item.updateIntervalMode)) intervalOverride++;
        }

        JSONObject sourceCounts = new JSONObject();
        int github = 0;
        int git = 0;
        int direct = 0;
        int fdroid = 0;
        for (TrackedItem item : items) {
            switch (item.sourceMode) {
                case "git_repository": git++; break;
                case "direct_apk": direct++; break;
                case "fdroid_repository": fdroid++; break;
                default: github++; break;
            }
        }
        sourceCounts.put("githubRepositoryCount", github);
        sourceCounts.put("gitRepositoryCount", git);
        sourceCounts.put("directApkCount", direct);
        sourceCounts.put("fdroidRepositoryCount", fdroid);

        JSONObject optionCounts = new JSONObject();
        optionCounts.put("preferPreReleaseCount", preferPre);
        optionCounts.put("latestReleaseDownloadCount", 0);
        optionCounts.put("actionsUpdateCount", actions);
        optionCounts.put("updateIntervalOverrideCount", intervalOverride);
        optionCounts.put("preciseApkVersionOverrideCount", 0);

        JSONObject features = new JSONObject();
        features.put("fdroidRepositorySource", true);
        features.put("fdroidDefaultUpdateIntervalHours", 6);
        features.put("fdroidCustomUpdateIntervalMaxHours", 24);
        features.put("externalBuildUntilRelease", true);
        features.put("webDavMergeCompatible", true);

        JSONObject root = new JSONObject();
        root.put("format", "gupdate.github.tracked/v4");
        root.put("schemaVersion", 4);
        root.put("schemaFeatures", features);
        root.put("exportedAtMillis", System.currentTimeMillis());
        root.put("itemCount", items.size());
        root.put("sourceCounts", sourceCounts);
        root.put("optionCounts", optionCounts);
        root.put("items", array);
        return root;
    }

    static String fileName() {
        return fileName("gupdate-tracks-");
    }

    static String fileName(String prefix) {
        String stamp = new SimpleDateFormat("yyMMdd-HHmm", Locale.getDefault()).format(new Date());
        return prefix + stamp + ".json";
    }

    private static JSONObject toJson(TrackedItem item, Map<String, String> localTypes) throws Exception {
        String localType = "unknown";
        if (localTypes != null && item.packageName != null && !item.packageName.isEmpty()) {
            String value = localTypes.get(item.packageName);
            if (value != null) localType = value;
        }

        JSONObject settings = new JSONObject();
        settings.put("sourceMode", item.sourceMode);
        settings.put("preferPreRelease", item.preferPreRelease);
        settings.put("alwaysShowLatestReleaseDownloadButton", false);
        settings.put("checkActionsUpdates", item.checkActionsUpdates);
        settings.put("externalBuildUntilRelease", false);
        settings.put("updateIntervalMode", item.updateIntervalMode);
        settings.put("actionsUpdateIntervalMode", "follow_global");
        settings.put("preciseApkVersionMode", "follow_global");
        boolean ignoring = item.ignoredTag != null && !item.ignoredTag.isEmpty();
        String ignoreMode = ignoring ? "current_stable" : "none";
        String ignoredKey = ignoring ? item.ignoredTag : "";
        settings.put("ignoreMode", ignoreMode);
        settings.put("ignoredStableReleaseKey", ignoredKey);
        settings.put("ignoredPreReleaseKey", "");
        settings.put("localAppType", localType);

        JSONObject source = new JSONObject();
        source.put("mode", item.sourceMode);
        source.put("url", item.repoUrl);
        source.put("owner", item.owner);
        source.put("repo", item.repo);
        source.put("packageName", item.packageName);

        JSONObject local = new JSONObject();
        local.put("appType", localType);
        local.put("isSystemApp", "system".equals(localType));

        JSONObject repository = new JSONObject();
        repository.put("archived", false);
        repository.put("fork", false);

        JSONObject o = new JSONObject();
        o.put("sourceMode", item.sourceMode);
        o.put("repoUrl", item.repoUrl);
        o.put("packageName", item.packageName);
        o.put("appLabel", item.appLabel);
        o.put("source", source);
        o.put("settings", settings);
        o.put("local", local);
        o.put("preferPreRelease", item.preferPreRelease);
        o.put("checkPreRelease", item.preferPreRelease);
        o.put("alwaysShowLatestReleaseDownloadButton", false);
        o.put("alwaysShowLatestReleaseDownload", false);
        o.put("checkActionsUpdates", item.checkActionsUpdates);
        o.put("externalBuildUntilRelease", false);
        o.put("updateIntervalMode", item.updateIntervalMode);
        o.put("actionsUpdateIntervalMode", "follow_global");
        o.put("preciseApkVersionMode", "follow_global");
        o.put("ignoreMode", ignoreMode);
        o.put("ignoredStableReleaseKey", ignoredKey);
        o.put("ignoredPreReleaseKey", "");
        o.put("localAppType", localType);
        o.put("repository", repository);
        o.put("repositoryArchived", false);
        o.put("repositoryFork", false);
        if (!"direct_apk".equals(item.sourceMode)) {
            o.put("owner", item.owner);
            o.put("repo", item.repo);
        }
        return o;
    }
}