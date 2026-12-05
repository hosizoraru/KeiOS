package com.gupdate.app;

import java.util.Arrays;

/**
 * Plain-JVM checks for the two pieces of logic that are pure Java and have already caused real
 * bugs: version equivalence and the Star List classifier.
 *
 * <p>No JUnit, no Gradle: {@code bash test/run.sh} compiles these four classes with javac and runs
 * this main. Keep it that way — the app has zero dependencies and the tests should not become the
 * exception.
 */
public final class Tests {

    private static int failed = 0;

    public static void main(String[] args) {
        versions();
        classifier();
        System.out.println(failed == 0 ? "ALL PASS" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- version

    private static void versions() {
        same("2.6.0", "16-2.6.0");
        same("16-2.6.0", "2.6.0");
        same("2.6.0", "v2.6.0-20240101");
        same("2.6.0", "2.6");
        different("1.2.3", "2.3");
        different("2.6.0", "2.6.1");
        newer("1.10.10", "1.10.9");
        newer("2.0", "1.99.99");
        notNewer("1.10.9", "1.10.10");
        notNewer("2.6.0", "16-2.6.0");
        check("compare 缺段视 0", VersionCompare.compare("3.0", "3.0.0") == 0);
    }

    private static void same(String left, String right) {
        check("sameVersion(" + left + ", " + right + ")", VersionCompare.sameVersion(left, right));
        check("sameVersion(" + right + ", " + left + ")", VersionCompare.sameVersion(right, left));
    }

    private static void different(String left, String right) {
        check("!sameVersion(" + left + ", " + right + ")", !VersionCompare.sameVersion(left, right));
    }

    private static void newer(String candidate, String baseline) {
        check("isNewer(" + candidate + ", " + baseline + ")",
                VersionCompare.isNewer(candidate, baseline));
    }

    private static void notNewer(String candidate, String baseline) {
        check("!isNewer(" + candidate + ", " + baseline + ")",
                !VersionCompare.isNewer(candidate, baseline));
    }

    // ---------------------------------------------------------------- classifier

    private static void classifier() {
        expect("home-assistant/core", "Python", "开源家庭自动化",
                new String[]{"home-assistant", "hacs"}, StarCandidate.Q_OTHER);
        expect("topjohnwu/Magisk", "Kotlin", "Android rooting tool",
                new String[]{"android", "magisk"}, StarCandidate.Q_APP);
        expect("some/magisk-module", "Shell", "Magisk 模块，刷入后修改系统",
                new String[]{"magisk-module"}, StarCandidate.Q_OTHER);
        expect("EdgeX", "Kotlin", "Edge 手势增强 App，发布 APK",
                new String[]{"android", "apk"}, StarCandidate.Q_APP);
        expect("KsuWebUI", "Java", "WebUI for KernelSU",
                new String[]{"android"}, StarCandidate.Q_APP);
        expect("MapAdKiller", "Kotlin", "Xposed 模块，去掉地图广告",
                new String[]{"xposed"}, StarCandidate.Q_APP);
        expect("rust/cli", "Rust", "a fast command line tool",
                new String[]{"cli"}, StarCandidate.Q_OTHER);
        expect("a/empty", "Kotlin", "", new String[]{}, StarCandidate.Q_APP);
        expect("a/readme-only", "C++", "cross platform library",
                new String[]{}, StarCandidate.Q_MAYBE);
    }

    private static void expect(String repo, String language, String description,
                               String[] topics, int wanted) {
        StarCandidate candidate = new StarCandidate();
        int slash = repo.indexOf('/');
        candidate.owner = slash < 0 ? "someone" : repo.substring(0, slash);
        candidate.repo = slash < 0 ? repo : repo.substring(slash + 1);
        candidate.language = language;
        candidate.description = description;
        candidate.topics.addAll(Arrays.asList(topics));
        StarClassifier.classify(candidate);
        check("classify(" + repo + ") → " + candidate.qualityLabel()
                        + (candidate.reason.isEmpty() ? "" : " · " + candidate.reason),
                candidate.quality == wanted);
    }

    // ---------------------------------------------------------------- harness

    private static void check(String what, boolean ok) {
        if (ok) {
            System.out.println("  ok   " + what);
        } else {
            failed++;
            System.out.println("  FAIL " + what);
        }
    }
}