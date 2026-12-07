package com.gupdate.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One tracked entry plus whatever the last check learned about it. */
final class TrackedItem {

    static final class Asset {
        String name = "";
        long size = 0L;
        String url = "";
        /** GitHub 现在给每个资产算的 sha256（形如 {@code sha256:abcd…}），下完拿它验一遍。 */
        String digest = "";
    }

    String id = "";
    String owner = "";
    String repo = "";
    String repoUrl = "";
    String packageName = "";
    String appLabel = "";
    String sourceMode = "github_repository";
    String updateIntervalMode = "follow_global";
    boolean preferPreRelease = false;
    boolean checkActionsUpdates = false;

    long checkedAt = 0L;
    String latestTag = "";
    String latestUrl = "";
    String latestPublishedDate = "";
    String latestBody = "";
    String latestPreTag = "";
    String latestPreUrl = "";
    List<Asset> assets = new ArrayList<>();

    /** A tag the user asked to stop flagging; cleared by "取消忽略" or when a newer tag appears. */
    String ignoredTag = "";

    long latestRunId = 0L;
    String latestRunUrl = "";
    String latestRunDate = "";
    long lastSeenRunId = 0L;
    boolean newBuild = false;

    String error = "";
    /** Transient: this row's last result came from the Atom fallback, so it has no assets. */
    boolean atomFallback;
    /** Transient (not persisted): this row is being checked on its own. */
    boolean checking;
    /** How packageName was obtained: "" (from the export), "auto" (name match), "manual". */
    String pkgMatch = "";

    static String buildId(String owner, String repo, String packageName) {
        return (owner + "/" + repo).toLowerCase(Locale.ROOT) + "|" + (packageName == null ? "" : packageName);
    }

    String displayName() {
        if (appLabel != null && !appLabel.trim().isEmpty()) return appLabel.trim();
        if (repo != null && !repo.isEmpty()) return repo;
        return repoUrl;
    }

    String repoKey() {
        return owner + "/" + repo;
    }

    /** The tag this entry actually recommends: the pre-release one when it prefers those. */
    String effectiveTag() {
        if (preferPreRelease && latestPreTag != null && !latestPreTag.isEmpty()) {
            return latestPreTag;
        }
        return latestTag;
    }

    boolean ignoredCurrent() {
        if (ignoredTag == null || ignoredTag.isEmpty()) return false;
        return VersionCompare.sameVersion(effectiveTag(), ignoredTag);
    }

    String effectiveUrl() {
        if (preferPreRelease && latestPreUrl != null && !latestPreUrl.isEmpty()) {
            return latestPreUrl;
        }
        return latestUrl;
    }

    boolean supported() {
        return "github_repository".equals(sourceMode) && !owner.isEmpty() && !repo.isEmpty();
    }

    JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("owner", owner);
        o.put("repo", repo);
        o.put("repoUrl", repoUrl);
        o.put("packageName", packageName);
        o.put("appLabel", appLabel);
        o.put("sourceMode", sourceMode);
        o.put("updateIntervalMode", updateIntervalMode);
        o.put("preferPreRelease", preferPreRelease);
        o.put("checkActionsUpdates", checkActionsUpdates);
        o.put("checkedAt", checkedAt);
        o.put("latestTag", latestTag);
        o.put("latestUrl", latestUrl);
        o.put("latestPublishedDate", latestPublishedDate);
        o.put("latestBody", latestBody);
        o.put("latestPreTag", latestPreTag);
        o.put("latestPreUrl", latestPreUrl);
        JSONArray assetArray = new JSONArray();
        for (Asset asset : assets) {
            JSONObject entry = new JSONObject();
            entry.put("name", asset.name);
            entry.put("size", asset.size);
            entry.put("url", asset.url);
            if (asset.digest != null && !asset.digest.isEmpty()) {
                entry.put("digest", asset.digest);
            }
            assetArray.put(entry);
        }
        o.put("assets", assetArray);
        o.put("latestRunId", latestRunId);
        o.put("latestRunUrl", latestRunUrl);
        o.put("latestRunDate", latestRunDate);
        o.put("lastSeenRunId", lastSeenRunId);
        o.put("newBuild", newBuild);
        o.put("error", error);
        o.put("pkgMatch", pkgMatch);
        o.put("ignoredTag", ignoredTag);
        return o;
    }

    static TrackedItem fromJson(JSONObject o) {
        TrackedItem item = new TrackedItem();
        item.id = o.optString("id");
        item.owner = o.optString("owner");
        item.repo = o.optString("repo");
        item.repoUrl = o.optString("repoUrl");
        item.packageName = o.optString("packageName");
        item.appLabel = o.optString("appLabel");
        item.sourceMode = o.optString("sourceMode", "github_repository");
        item.updateIntervalMode = o.optString("updateIntervalMode", "follow_global");
        item.preferPreRelease = o.optBoolean("preferPreRelease", false);
        item.checkActionsUpdates = o.optBoolean("checkActionsUpdates", false);
        item.checkedAt = o.optLong("checkedAt", 0L);
        item.latestTag = o.optString("latestTag");
        item.latestUrl = o.optString("latestUrl");
        item.latestPublishedDate = o.optString("latestPublishedDate");
        item.latestBody = o.optString("latestBody");
        item.latestPreTag = o.optString("latestPreTag");
        item.latestPreUrl = o.optString("latestPreUrl");
        JSONArray assetArray = o.optJSONArray("assets");
        if (assetArray != null) {
            for (int i = 0; i < assetArray.length(); i++) {
                JSONObject entry = assetArray.optJSONObject(i);
                if (entry == null) continue;
                Asset asset = new Asset();
                asset.name = entry.optString("name");
                asset.size = entry.optLong("size", 0L);
                asset.url = entry.optString("url");
                asset.digest = entry.optString("digest");
                item.assets.add(asset);
            }
        }
        item.latestRunId = o.optLong("latestRunId", 0L);
        item.latestRunUrl = o.optString("latestRunUrl");
        item.latestRunDate = o.optString("latestRunDate");
        item.lastSeenRunId = o.optLong("lastSeenRunId", 0L);
        item.newBuild = o.optBoolean("newBuild", false);
        item.error = o.optString("error");
        item.pkgMatch = o.optString("pkgMatch");
        item.ignoredTag = o.optString("ignoredTag");
        if (item.id.isEmpty()) {
            item.id = buildId(item.owner, item.repo, item.packageName);
        }
        return item;
    }
}