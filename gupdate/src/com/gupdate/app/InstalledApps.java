package com.gupdate.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The installed-app inventory plus the name heuristics used to bind a tracked entry to a package
 * when the package name recorded in the export does not match what is actually installed.
 */
final class InstalledApps {

    static final class App {
        final String label;
        final String pkg;
        final boolean system;

        App(String label, String pkg, boolean system) {
            this.label = label;
            this.pkg = pkg;
            this.system = system;
        }
    }

    private static List<App> cache;

    private InstalledApps() {
    }

    static synchronized List<App> all(Context context) {
        if (cache != null) return cache;
        PackageManager pm = context.getPackageManager();
        Map<String, App> found = new LinkedHashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(launcher, 0);
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (found.containsKey(pkg)) continue;
            CharSequence label = info.loadLabel(pm);
            boolean system = (info.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            found.put(pkg, new App(label == null ? pkg : label.toString(), pkg, system));
        }
        cache = new ArrayList<>(found.values());
        Collections.sort(cache, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return cache;
    }

    static synchronized void invalidate() {
        cache = null;
    }

    static synchronized boolean contains(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (App app : all(context)) {
            if (app.pkg.equals(pkg)) return true;
        }
        return false;
    }

    static synchronized boolean isSystem(Context context, String pkg) {
        if (pkg == null) return false;
        for (App app : all(context)) {
            if (app.pkg.equals(pkg)) return app.system;
        }
        return false;
    }

    /**
     * Guesses the package for a tracked entry: exact normalised name match first, then a unique
     * containment match. Returns null when nothing is convincing enough to touch the entry.
     */
    static synchronized String guess(Context context, String[] candidates) {
        List<App> apps = all(context);
        for (String candidate : candidates) {
            String key = normalize(candidate);
            if (key.length() < 3) continue;
            for (App app : apps) {
                if (normalize(app.label).equals(key)) {
                    return app.pkg;
                }
            }
        }
        for (String candidate : candidates) {
            String key = normalize(candidate);
            if (key.length() < 4) continue;
            String hit = null;
            int hits = 0;
            for (App app : apps) {
                String label = normalize(app.label);
                if (label.isEmpty()) continue;
                if (label.contains(key) || key.contains(label)) {
                    hit = app.pkg;
                    hits++;
                }
            }
            if (hits == 1) return hit;
        }
        return null;
    }

    /**
     * Matches a declared package name against installed ones with the usual channel suffixes
     * ignored ({@code com.foo.app} vs {@code com.foo.app.debug}/{@code .beta}).
     */
    static synchronized String similarPackage(Context context, String declared) {
        if (declared == null) return null;
        String base = declared.trim().toLowerCase(Locale.ROOT);
        if (base.isEmpty()) return null;
        base = base.replaceAll("\\.(debug|beta|alpha|nightly|dev|release|prod|pro|free|plus)$", "");
        String hit = null;
        int hits = 0;
        for (App app : all(context)) {
            String pkg = app.pkg.toLowerCase(Locale.ROOT);
            String stripped = pkg.replaceAll(
                    "\\.(debug|beta|alpha|nightly|dev|release|prod|pro|free|plus)$", "");
            if (pkg.equals(base) || stripped.equals(base)) {
                return app.pkg;
            }
            if (stripped.startsWith(base + ".") || base.startsWith(stripped + ".")) {
                hit = app.pkg;
                hits++;
            }
        }
        return hits == 1 ? hit : null;
    }

    /** Lower-case, drops separators, parenthetical suffixes, "for android" and trailing version bits. */
    static String normalize(String raw) {
        if (raw == null) return "";
        String text = raw.toLowerCase(Locale.ROOT);
        int bracket = text.indexOf('(');
        if (bracket > 0) text = text.substring(0, bracket);
        bracket = text.indexOf('（');
        if (bracket > 0) text = text.substring(0, bracket);
        text = text.replace("for android", "").replace("android", "");
        text = text.replaceAll("[\\s\\-_·.,'’\"!！:：/\\\\|+&]", "");
        text = text.replaceAll("(apk|app|client|客户端)$", "");
        return text.trim();
    }

    /** Strips common repo-name noise so "someapp-android" can match an app called "SomeApp". */
    /**
     * A readable label from a repository name: "Foo-Android" → "Foo", "bar_app" → "bar app".
     * Used when a repo is added by link and no export tells us what the app calls itself.
     */
    static String guessLabel(String repo) {
        if (repo == null) return "";
        String value = repo.replace('_', ' ').replace('.', ' ').trim();
        String lower = value.toLowerCase(Locale.ROOT);
        String[] noise = {"android", "app", "apk", "client", "mobile", "release", "releases"};
        for (String word : noise) {
            if (lower.endsWith(" " + word)) {
                value = value.substring(0, value.length() - word.length() - 1).trim();
                lower = value.toLowerCase(Locale.ROOT);
            } else if (lower.equals(word)) {
                return repo;
            }
        }
        return value.isEmpty() ? repo : value;
    }

    static String repoHint(String repo) {
        if (repo == null) return "";
        String text = repo.toLowerCase(Locale.ROOT);
        text = text.replaceAll("[-_.]?(android|apk|app|release|client)$", "");
        text = text.replaceAll("^official[-_.]?", "");
        return text;
    }
}