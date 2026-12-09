package com.gupdate.app;

import java.io.InputStream;

/**
 * GitHub REST 的薄壳，专给 Fork 页用：把 token、额度回填和「HTTP 码 + 正文」这层包一下。
 *
 * <p>真正的 HTTP 早已收进 {@link GhClient}——以前这里和 {@code UpdateChecker} 各有一份，
 * 超时、限流判定、额度计数都不一样，一次一键检测两页各说各话。这里只剩协议约定：
 * Fork 侧读得快一点（连接 8 秒），写操作（快进、派发）给长一点的读超时。
 */
final class ForkApi {

    static final String BASE = GhClient.BASE;

    /** 每次响应都把 X-RateLimit-Remaining 报回去，界面拿它显示「剩余额度」。 */
    interface Rate {
        void onRemaining(int left);
    }

    private ForkApi() {
    }

    /** GET 一个路径。capBytes > 0 时最多读这么多字节，用来给大响应封顶。 */
    static String raw(String token, String path, int capBytes, Rate sink) throws Exception {
        GhClient.Reply reply = GhClient.get(path, token, "", "application/vnd.github+json", 8000, 20000);
        if (sink != null && reply.remaining >= 0) sink.onRemaining(reply.remaining);
        return capBytes > 0 ? clip(reply.body, capBytes) : reply.body;
    }

    /** POST 一个路径，返回 body。200/201/202/204 都算成功（dispatch 会回 204）。 */
    static String call(String token, String method, String path, String payload, Rate sink)
            throws Exception {
        GhClient.Reply reply = GhClient.send(method, path, token, payload);
        if (sink != null && reply.remaining >= 0) sink.onRemaining(reply.remaining);
        return reply.body;
    }

    /** token 上带了哪些 scope，读 /user 的响应头即可，不额外花额度。 */
    static String scopes(String token) {
        return GhClient.scopes(token);
    }

    /** 错误翻成人话，口径和软件更新那边一致。 */
    static String describe(Throwable error) {
        return GhClient.describe(error);
    }

    static String message(String body) {
        return GhClient.message(body);
    }

    static String clip(String text, int max) {
        return GhClient.clip(text, max);
    }

    static String read(InputStream in, int cap) throws Exception {
        return GhClient.read(in, cap);
    }
}
