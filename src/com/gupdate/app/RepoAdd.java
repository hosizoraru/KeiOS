package com.gupdate.app;

import android.content.Context;

import java.util.List;

/**
 * Writing a link-parsed repository into the tracked list, from either screen.
 *
 * The work is the same wherever it is triggered — guess a package, build an id, avoid duplicates,
 * save — so it lives here instead of being copied into the sheet host of every activity.
 */
final class RepoAdd {

    private RepoAdd() {
    }

    static boolean isTracked(Context context, RepoLink link) {
        return find(context, link) != null;
    }

    static TrackedItem find(Context context, RepoLink link) {
        for (TrackedItem item : TrackStore.load(context)) {
            if (item.owner.equalsIgnoreCase(link.owner) && item.repo.equalsIgnoreCase(link.repo)) {
                return item;
            }
        }
        return null;
    }

    /** Builds the row as it would be stored, without touching the list. */
    static TrackedItem build(Context context, RepoLink link) {
        String label = InstalledApps.guessLabel(link.repo);
        String guess = InstalledApps.guess(context, new String[]{
                link.repo, InstalledApps.repoHint(link.repo), label});
        TrackedItem item = new TrackedItem();
        item.owner = link.owner;
        item.repo = link.repo;
        item.repoUrl = link.repoUrl();
        item.appLabel = label;
        item.sourceMode = "github_repository";
        if (guess != null) {
            item.packageName = guess;
            item.pkgMatch = "auto";
        }
        item.id = TrackedItem.buildId(item.owner, item.repo, item.packageName);
        return item;
    }

    /**
     * Appends the repository. Returns null when it was already there, so callers can say so
     * instead of silently doing nothing.
     */
    static TrackedItem add(Context context, RepoLink link) {
        List<TrackedItem> items = TrackStore.load(context);
        for (TrackedItem existing : items) {
            if (existing.owner.equalsIgnoreCase(link.owner)
                    && existing.repo.equalsIgnoreCase(link.repo)) {
                return null;
            }
        }
        TrackedItem item = build(context, link);
        items.add(item);
        TrackStore.save(context, items);
        return item;
    }
}