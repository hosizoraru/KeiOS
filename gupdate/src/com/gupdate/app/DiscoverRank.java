package com.gupdate.app;

import java.util.Locale;

/**
 * 发现页的本地重排刻度：GitHub 的 best match 之后，再按“名字命中得多准”压一档。
 * 抽成纯函数是为了能进 JVM 测试——这条规则以前只靠一次手工搜索（搜 kazumi）验证。
 */
final class DiscoverRank {

    private DiscoverRank() {
    }

    /** 名字里的命中程度：0 完全等于，1 前缀，2 中间包含，3 只有描述命中。 */
    static int rank(String name, String query) {
        if (name == null || query == null) return 3;
        String lowerName = name.toLowerCase(Locale.ROOT);
        String needle = query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return 3;
        if (lowerName.equals(needle)) return 0;
        if (lowerName.startsWith(needle)) return 1;
        if (lowerName.contains(needle)) return 2;
        return 3;
    }
}
