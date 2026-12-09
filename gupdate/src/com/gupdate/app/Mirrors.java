package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Release 资产的候选地址：国内直连 github.com 的资产经常卡住或超时，失败一次之后换成加速代理，
 * 并把「这条前缀能用」记进 SharedPreferences，下一个包直接走它，不再重演那次失败。
 *
 * <p>两种用法分工明确：
 * <ul>
 *   <li>{@link #route} 不联网，只按记忆改写地址，给「点更新就下载」那条主路径用，
 *       所以它不会给点击加任何等待；</li>
 *   <li>{@link #pick} 真去探一下（Range: bytes=0-0 拉 1 个字节），给详情页那种
 *       本来就有「正在准备」提示的新入口用。</li>
 * </ul>
 *
 * <p>探测用 GET 而不是 HEAD：GitHub 资产地址会 302 到 objects.githubusercontent.com，
 * HEAD 跟着跳转走的路径和真下载一样，但不少代理站对 HEAD 返回 405，用它判断会误杀。
 */
final class Mirrors {

    private static final String[] PROXIES = {
            "https://gh-proxy.com/",
            "https://ghfast.top/"
    };
    private static final String PREFS = "mirrors";
    private static final String KEY_PREFIX = "prefix";
    private static final int TIMEOUT_MS = 4000;

    private Mirrors() {
    }

    /** 只对 GitHub 的下载地址做镜像：其他域名没有对应的加速站。 */
    static boolean supported(String url) {
        return url != null && (url.startsWith("https://github.com/")
                || url.startsWith("https://raw.githubusercontent.com/")
                || url.startsWith("https://objects.githubusercontent.com/"));
    }

    /** 不联网：有记忆就按记忆改写，没有就原样返回。null/空串都算直连。 */
    static String route(Context context, String url) {
        if (!supported(url)) return url;
        String prefix = remembered(context);
        return prefix + url;
    }

    /**
     * 出错了往后退一格：直连 → 第一个代理 → 第二个代理。换到的前缀会被记住，
     * 之后 {@link #route} 直接用它。没有下一格可退时返回 null。
     */
    static String escalate(Context context, String url) {
        if (!supported(url)) return null;
        List<String> order = new ArrayList<>();
        order.add("");
        for (String proxy : PROXIES) order.add(proxy);
        int at = order.indexOf(remembered(context));
        if (at < 0) at = 0;
        if (at + 1 >= order.size()) return null;
        String next = order.get(at + 1);
        persist(context, next);
        return next + url;
    }

    /**
     * 挑一个能用的地址。全部探测失败时返回直连地址，让下载器自己去报错——
     * 这比返回空字符串让上层再判断分支要少一层。
     */
    static String pick(Context context, String url) {
        if (!supported(url)) return url;
        List<String> order = new ArrayList<>();
        order.add(remembered(context));
        for (String proxy : PROXIES) {
            if (!order.contains(proxy)) order.add(proxy);
        }
        if (!order.contains("")) order.add("");
        for (String prefix : order) {
            String target = prefix + url;
            if (reachable(target)) {
                persist(context, prefix);
                return target;
            }
        }
        persist(context, "");
        return url;
    }

    /** 当前记住的前缀；"" 是直连，也是没写过时的默认。 */
    static String remembered(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String value = prefs.getString(KEY_PREFIX, "");
            return value == null ? "" : value;
        } catch (Throwable ignored) {
            return "";
        }
    }

    static void persist(Context context, String prefix) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_PREFIX, prefix == null ? "" : prefix).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 四个里没有一个回 2xx/3xx 就判不可达，交给下一个候选。 */
    private static boolean reachable(String target) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(target).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "G-Update-Android");
            connection.setRequestProperty("Range", "bytes=0-0");
            int code = connection.getResponseCode();
            return code >= 200 && code < 400;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
