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

    /** 一次检查的结果：一句人话、有没有新版本、真要装的话去哪一页。 */
    static final class Result {
        final String message;
        final String url;
        final boolean newer;

        Result(String message, String url, boolean newer) {
            this.message = message;
            this.url = url == null ? "" : url;
            this.newer = newer;
        }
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
     * 同步检查，调用方自己放进后台线程。有新版本时把发布页地址一起带回来——
     * 只说「有新版本」而不给下一步，等于只报了坏消息。
     */
    static Result check(Context context, String token) {
        String own = versionName(context);
        try {
            GhClient.Reply reply = GhClient.get("/repos/" + REPO + "/releases/latest",
                    token == null ? "" : token.trim(), "");
            if (reply.code == 404) return new Result("仓库里还没有正式版 Release", "", false);
            if (reply.code != 200) {
                return new Result("没取到版本信息（HTTP " + reply.code + "）", "", false);
            }
            org.json.JSONObject release = new org.json.JSONObject(reply.body);
            String tag = release.optString("tag_name", "");
            String page = release.optString("html_url", "");
            if (tag.isEmpty()) return new Result("还没有发过正式版", "", false);
            if (VersionCompare.isNewer(tag, own)) {
                return new Result("有新版本 " + tag + "（当前 " + own + "）", page, true);
            }
            return new Result("已是最新（" + own + "）", page, false);
        } catch (Throwable error) {
            return new Result(GhClient.describe(error), "", false);
        }
    }
}
