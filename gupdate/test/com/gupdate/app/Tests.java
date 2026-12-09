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
        links();
        merges();
        releaseText();
        discoverRank();
        System.out.println(failed == 0 ? "ALL PASS" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- links

    /**
     * Every case here is something a real person actually pasted or shared: release pages, deep
     * links, clone commands, chat-app noise. The point is not elegance but that none of them ends up
     * as the wrong kind of target.
     */
    private static void links() {
        RepoLink plain = RepoLink.parse("https://github.com/shinnaluo/KeiOS");
        check("普通仓库链接", plain.kind == RepoLink.REPO
                && plain.owner.equals("shinnaluo") && plain.repo.equals("KeiOS"));
        check("仓库链接生成 repoUrl", plain.repoUrl().equals("https://github.com/shinnaluo/KeiOS"));

        check("releases 页", RepoLink.parse("https://github.com/a/b/releases").kind == RepoLink.REPO);
        check("releases/tag 页",
                RepoLink.parse("https://github.com/a/b/releases/tag/v1.2.3").repo.equals("b"));
        check("tree 深链",
                RepoLink.parse("https://github.com/a/b/tree/main/src").repo.equals("b"));
        check("blob 深链",
                RepoLink.parse("https://github.com/a/b/blob/main/README.md").repo.equals("b"));
        check("query 尾巴",
                RepoLink.parse("https://github.com/a/b?tab=readme-ov-file").repo.equals("b"));
        check("锚点",
                RepoLink.parse("https://github.com/a/b#readme").repo.equals("b"));
        check(".git 结尾",
                RepoLink.parse("https://github.com/a/b.git").repo.equals("b"));
        check("ssh 克隆命令",
                RepoLink.parse("git clone git@github.com:a/b.git").repo.equals("b"));
        check("ssh url",
                RepoLink.parse("ssh://git@github.com/a/b").repo.equals("b"));
        check("裸 owner/repo", RepoLink.parse("shinnaluo/KeiOS").kind == RepoLink.REPO);
        check("无协议域名",
                RepoLink.parse("github.com/a/b").kind == RepoLink.REPO);
        check("聊天软件全角标点",
                RepoLink.parse("【https://github.com/a/b】").repo.equals("b"));
        check("中文句号收尾",
                RepoLink.parse("看看这个 https://github.com/a/b。").repo.equals("b"));
        check("零宽字符",
                RepoLink.parse("\u200Bhttps://github.com/a/b").repo.equals("b"));
        check("换行夹带",
                RepoLink.parse("https://github.com/a/b\n").repo.equals("b"));
        check("大小写不敏感 host",
                RepoLink.parse("https://GitHub.com/a/b").kind == RepoLink.REPO);

        RepoLink user = RepoLink.parse("https://github.com/shinnaluo");
        // The two shapes people actually paste into the star importer.
        check("仓库链接取作者",
                RepoLink.parse("https://github.com/Alien-Et/synapse-gateway").owner
                        .equals("Alien-Et"));
        RepoLink reposTab = RepoLink.parse("https://github.com/Alien-Et?tab=repositories");
        check("?tab=repositories 仍是用户",
                reposTab.kind == RepoLink.USER && reposTab.owner.equals("Alien-Et"));
        check("仓库链接带 ?tab",
                RepoLink.parse("https://github.com/Alien-Et/synapse-gateway?tab=readme")
                        .repo.equals("synapse-gateway"));

        check("用户主页", user.kind == RepoLink.USER && user.owner.equals("shinnaluo"));
        check("带 /users/ 前缀",
                RepoLink.parse("https://github.com/users/shinnaluo").kind == RepoLink.USER);
        check("带末尾斜杠",
                RepoLink.parse("https://github.com/shinnaluo/").kind == RepoLink.USER);

        RepoLink list = RepoLink.parse("https://github.com/stars/shinnaluo/lists/android");
        check("星标列表", list.kind == RepoLink.LIST
                && list.owner.equals("shinnaluo") && list.listId.equals("android"));

        check("保留字不是用户", RepoLink.parse("https://github.com/settings").kind == RepoLink.NONE);
        check("topics 不是用户", RepoLink.parse("https://github.com/topics/android").kind
                == RepoLink.NONE);
        check("gist 不是仓库", RepoLink.parse("https://gist.github.com/a/abcdef").kind
                == RepoLink.NONE);
        check("别的域名", RepoLink.parse("https://gitlab.com/a/b").kind == RepoLink.NONE);
        check("空串", RepoLink.parse("").kind == RepoLink.NONE);
        check("null", RepoLink.parse(null).kind == RepoLink.NONE);
        check("纯中文", RepoLink.parse("帮我加一下这个仓库").kind == RepoLink.NONE);
        check("JSON 不当链接", RepoLink.parse("{\"items\":[]}").kind == RepoLink.NONE);
        check("非法 owner 下划线", RepoLink.parse("https://github.com/a_b/c").kind == RepoLink.NONE);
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

    // ---------------------------------------------------------------- merge

    /**
     * The import used to answer "更新了 5 项" without saying which five definitions it replaced.
     * These cases pin down the three outcomes the confirm sheet is built on.
     */
    private static void merges() {
        Merge.Entry localA = new Merge.Entry("a/b|pkg.a", "A", "sig1");
        Merge.Entry localB = new Merge.Entry("c/d|pkg.b", "B", "sig2");
        Merge.Entry newC = new Merge.Entry("e/f|pkg.c", "C", "sig3");
        Merge.Entry sameA = new Merge.Entry("a/b|pkg.a", "A", "sig1");
        Merge.Entry changedB = new Merge.Entry("c/d|pkg.b", "B 改了名", "sig2-changed");

        Merge.Plan plan = Merge.plan(
                Arrays.asList(localA, localB),
                Arrays.asList(sameA, changedB, newC));
        check("合并：新增 1 条", plan.added.size() == 1 && plan.added.get(0).label.equals("C"));
        check("合并：只有定义不同的那条算冲突",
                plan.changed.size() == 1 && plan.changed.get(0).label.equals("B 改了名"));
        check("合并：内容相同的不算冲突", plan.identical == 1);
        check("合并：冲突名单点到名字", plan.conflictNames(6).equals("B 改了名"));

        Merge.Plan quiet = Merge.plan(Arrays.asList(localA), Arrays.asList(sameA, newC));
        check("合并：没有冲突时不弹确认", !quiet.hasConflicts() && quiet.added.size() == 1);

        Merge.Plan capped = Merge.plan(Arrays.asList(localA, localB), Arrays.asList(
                new Merge.Entry("a/b|pkg.a", "A", "x"), new Merge.Entry("c/d|pkg.b", "B", "y")));
        check("合并：列表超过上限时给总数", capped.conflictNames(1).equals("A 等 2 条"));

        Merge.Plan emptyKey = Merge.plan(Arrays.asList(localA),
                Arrays.asList(new Merge.Entry("", "坏行", "sig")));
        check("合并：没有 id 的行直接丢掉", emptyKey.added.isEmpty());
    }

    // ---------------------------------------------------------------- release notes

    /** 折叠日志和散装 HTML 都得压成能读的几行，不能把 "&lt;details&gt;" 原样摆给用户。 */
    private static void releaseText() {
        String folded = "<details><summary>What's Changed</summary>"
                + "<p>Add GeckoView</p><li>Fix crash on rotate</li></details>";
        String out = ReleaseText.plain(folded);
        check("说明：summary 变成一行标题", out.contains("\u25B8 What's Changed"));
        check("说明：标签一个不剩", !out.contains("<") && !out.contains(">"));
        check("说明：段落变成换行", out.contains("Add GeckoView\n"));

        String entities = "&lt;html&gt; &amp; &quot;quoted&quot; &nbsp;end";
        String plain = ReleaseText.plain(entities);
        check("说明：实体还原", plain.contains("<html> & \"quoted\"") && plain.contains(" end"));

        String br = "line1<br/>line2<br />line3";
        check("说明：br 换行", ReleaseText.plain(br).split("\n").length == 3);

        check("说明：null 安全", ReleaseText.plain(null).isEmpty());
        check("说明：多余空行收成一段", !ReleaseText.plain("a\n\n\n\nb").contains("\n\n\n"));
    }

    // ---------------------------------------------------------------- discover ranking

    /** 搜 kazumi 时 Predidit/Kazumi 必须压过 KazumiRules——这条以前只靠一次手工搜索验证。 */
    private static void discoverRank() {
        check("发现：名字完全等于排第一", DiscoverRank.rank("kazumi", "kazumi") == 0);
        check("发现：前缀第二", DiscoverRank.rank("KazumiRules", "kazumi") == 1);
        check("发现：中间包含第三", DiscoverRank.rank("Predidit-Kazumi-Web", "kazumi") == 2);
        check("发现：只有描述命中垫底", DiscoverRank.rank("notes", "kazumi") == 3);
        check("发现：大小写无关", DiscoverRank.rank("Kazumi", "KAZUMI") == 0);
        check("发现：空查询不算命中", DiscoverRank.rank("anything", "  ") == 3);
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