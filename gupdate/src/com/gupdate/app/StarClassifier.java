package com.gupdate.app;

import java.util.Locale;

/** Port of the original GitHubStarImportClassifier scoring rules. */
final class StarClassifier {

    private static final String[] ANDROID_SIGNALS = {
            "android", "apk", "fdroid", "f-droid", "jetpack compose", "compose android",
            "material you", "shizuku", "magisk", "xposed", "lsposed", "termux", "miui",
    };

    private static final String[] OTHER_SIGNALS = {
            "windows", "win32", "macos", "linux", "desktop", "server", "backend", "cli",
            "command line", "powershell", "vscode", "browser extension", "chrome extension",
            "npm", "nodejs", "python package", "docker", "homebrew",
    };

    private StarClassifier() {
    }

    static void classify(StarCandidate candidate) {
        if (candidate.archived || candidate.fork) {
            candidate.quality = StarCandidate.Q_ARCHIVED;
            return;
        }
        String searchable = (candidate.fullName() + " " + candidate.description + " "
                + candidate.language).toLowerCase(Locale.ROOT);
        int androidScore = 0;
        for (String signal : ANDROID_SIGNALS) {
            if (searchable.contains(signal)) androidScore += 2;
        }
        String language = candidate.language.trim().toLowerCase(Locale.ROOT);
        if ("kotlin".equals(language)) androidScore += 2;
        else if ("java".equals(language)) androidScore += 1;

        int otherScore = 0;
        for (String signal : OTHER_SIGNALS) {
            if (searchable.contains(signal)) otherScore += 1;
        }

        if (androidScore >= 3 && otherScore <= 2) {
            candidate.quality = StarCandidate.Q_ANDROID;
        } else if (androidScore >= 2) {
            candidate.quality = StarCandidate.Q_REVIEW;
        } else if (otherScore >= 2) {
            candidate.quality = StarCandidate.Q_OTHER;
        } else {
            candidate.quality = StarCandidate.Q_REVIEW;
        }
    }
}
