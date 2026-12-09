package com.gupdate.app;

import java.util.regex.Pattern;

/**
 * Release 说明的纯文本化：把 GitHub 上那种 details/summary 折叠日志、img/br/p 标签
 * 压成能直接读的几行。抽出来单独一个类（不碰 android.text）只是为了让这段正则有测试可跑——
 * 以前它埋在 {@link Markdown} 里，改一行正则没有任何东西会报警。
 */
final class ReleaseText {

    private static final Pattern SUMMARY =
            Pattern.compile("<summary[^>]*>(.*?)</summary>",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ANY_TAG = Pattern.compile("<[^>]+>");

    private ReleaseText() {
    }

    static String plain(String source) {
        if (source == null) return "";
        String text = source.replace("\r\n", "\n").replace('\r', '\n');
        text = SUMMARY.matcher(text).replaceAll("\u25B8 $1\n");
        text = text.replaceAll("(?i)<br\\s*/?>", "\n");
        text = text.replaceAll("(?i)</?(p|div|li|tr)(\\s[^>]*)?>", "\n");
        text = ANY_TAG.matcher(text).replaceAll("");
        text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&mdash;", "\u2014").replace("&ndash;", "\u2013");
        while (text.contains("\n\n\n")) text = text.replace("\n\n\n", "\n\n");
        return text;
    }
}
