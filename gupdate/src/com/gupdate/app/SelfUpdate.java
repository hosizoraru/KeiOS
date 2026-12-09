package com.gupdate.app;

import android.content.Context;
import android.content.pm.PackageInfo;

/**
 * 检查 G-Update 自己的新版本。
 *
 * <p>App 一直在追别人仓库的 Release，却从不追自己——用户装了 1.13.49 之后只能回仓库看有没有新版。
 * 这里读自己的 `releases/latest`（一次请求，额度友好），和当前 versionName 比一比。
 */
final class SelfUpdate {

    private static final String REPO = "shinnaluo/G-Update";

    private SelfUpdate() {
    }

    static String versionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Throwable error) {
            return "";
        }
    }

    /**
     * 同步检查，调用方自己放进后台线程。返回一句人话：有新版本 / 已是最新 / 为什么没查到。
     */
    static String check(Context context, String token) {
        String own = versionName(context);
        try {
            GhClient.Reply reply = GhClient.get("/repos/" + REPO + "/releases/latest",
                    token == null ? "" : token.trim(), "");
            if (reply.code == 404) return "仓库里还没有正式版 Release";
            if (reply.code != 200) return "没取到版本信息（HTTP " + reply.code + "）";
            String tag = new org.json.JSONObject(reply.body).optString("tag_name", "");
            if (tag.isEmpty()) return "还没有发过正式版";
            if (VersionCompare.isNewer(tag, own)) return "有新版本 " + tag + "（当前 " + own + "）";
            return "已是最新（" + own + "）";
        } catch (Throwable error) {
            return GhClient.describe(error);
        }
    }
}
