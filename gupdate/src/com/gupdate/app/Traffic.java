package com.gupdate.app;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * 下载前的流量把关。
 *
 * <p>安装包动辄上百兆，而以前整条下载链路对「现在是 Wi‑Fi 还是流量」一无所知：
 * 在高速上点一下更新，一个包就没了。这里只做两件事——
 * 设置里开了「仅 Wi‑Fi 下载」就直接拒绝；没开而在移动网络上，本轮问一次再下。
 *
 * <p>判费性质只看 {@code NET_CAPABILITY_NOT_METERED}：运营商计费热点、平板插卡、
 * 流量卡共享都算计费。取不到网络信息时按「不计费」处理，宁可少拦一次，也别把 Wi‑Fi 用户拦住。
 */
final class Traffic {

    /** 本轮已经问过一次移动网络确认：问过就放行，不再一个包问一遍。 */
    private static boolean confirmed;

    private Traffic() {
    }

    static boolean metered(Context context) {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            Network network = manager.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null) return false;
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false;
            return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Throwable error) {
            Crash.note(context, "流量判断失败，按不计费处理：" + error);
            return false;
        }
    }

    /** 设置里开了「仅 Wi‑Fi 下载」，而当前是移动网络。 */
    static boolean blocked(Activity context, Settings settings) {
        return settings != null && settings.wifiOnly && metered(context);
    }

    static boolean confirmed() {
        return confirmed;
    }

    /**
     * 移动网络下的一次确认。已经问过就返回 true，调用方直接往下走；
     * 第一次问的时候返回 false，并把确认后的动作挂到弹层的「继续」上。
     */
    static boolean askOnce(Activity context, long size, String what, final Runnable go) {
        if (confirmed) return true;
        String label = what == null || what.isEmpty() ? "这个安装包" : what;
        Ui.confirm(context, "正在使用移动网络",
                label + (size > 0 ? "（" + Format.size(size) + "）" : "")
                        + "，要现在下载吗？\n这一轮不再重复提醒，可在设置里打开「仅 Wi-Fi 下载」。",
                () -> {
                    // 只有点了「继续」才记账：取消了下次还得再问一遍，不能默默走流量。
                    confirmed = true;
                    if (go != null) go.run();
                });
        return false;
    }
}
