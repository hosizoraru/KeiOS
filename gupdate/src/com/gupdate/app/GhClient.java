package com.gupdate.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

/**
 * 全 App 唯一的 GitHub HTTP 层。
 *
 * <p>以前有两份：一份在 {@code UpdateChecker} 里（带 ETag/304、限流判定、Atom 兜底），
 * 一份是给 Fork 页用的 {@code ForkApi}（超时更短、没有缓存、403 只当普通错误）。结果是
 * 同一次一键检测，两页对"限流了怎么办""额度还剩多少"给出不同答案，配额也各记各的。
 *
 * <p>现在合并成这一处：统一超时、统一 304/ETag、统一额度计数与"限流到什么时候"的判定，
 * 也统一把状态码翻成人话（{@link #describe}）。{@code ForkApi} 和 {@code UpdateChecker}
 * 都只是这上面的薄壳。
 *
 * <p>读完 body 不 {@code disconnect()}：连接还给 keep-alive 池，三十条仓库不用握三十次手。
 */
final class GhClient {

    static final String BASE = "https://api.github.com";

    /** 默认超时：检测跑在后台线程里，宁可慢一点也别动不动就判超时。 */
    private static final int CONNECT_MS = 15000;
    private static final int READ_MS = 20000;
    /** 改仓库、派发 workflow 这类写操作给长一点的读超时。 */
    private static final int READ_WRITE_MS = 25000;

    /** GitHub 最近一次报的额度；-1 表示这一轮还没拿到过响应头。 */
    static volatile int remaining = -1;
    static volatile long resetAt = 0L;
    /** 到这个时刻之前再问 API 也是白问（403/429 且额度确实见底）。 */
    static volatile long exhaustedUntil = 0L;

    private GhClient() {
    }

    /** 一次响应：状态码、正文、ETag，外加这两个响应头。 */
    static final class Reply {
        final int code;
        final String body;
        final String etag;
        final int remaining;
        final long resetAt;

        Reply(int code, String body, String etag, int remaining, long resetAt) {
            this.code = code;
            this.body = body;
            this.etag = etag;
            this.remaining = remaining;
            this.resetAt = resetAt;
        }
    }

    /** 额度见底，调用方据此整轮降级或收手，不必逐条等 403。 */
    static final class LimitedException extends IOException {
        LimitedException(String message) {
            super(message);
        }
    }

    /** 换了 token 就是换了额度，会话级的「已用尽」必须清掉。 */
    static void resetBudget() {
        exhaustedUntil = 0L;
        remaining = -1;
        resetAt = 0L;
    }

    /** 给设置页写的一行额度摘要。 */
    static String summary() {
        if (remaining < 0) return "额度未知";
        if (remaining > 0) return "剩余 " + remaining + " 次";
        long minutes = resetAt <= 0 ? 0
                : Math.max(1, (resetAt - System.currentTimeMillis()) / 60000L);
        return minutes > 0 ? "已用尽 · " + minutes + " 分钟后恢复" : "已用尽";
    }

    /** 现在是不是还在「问了也白问」的窗口里。 */
    static boolean exhausted() {
        return System.currentTimeMillis() < exhaustedUntil;
    }

    static Reply get(String path, String token, String etag) throws IOException {
        return get(path, token, etag, "application/vnd.github+json", CONNECT_MS, READ_MS);
    }

    static Reply get(String path, String token, String etag, String accept) throws IOException {
        return get(path, token, etag, accept, CONNECT_MS, READ_MS);
    }

    /**
     * GET 一个 GitHub 路径。{@code path} 可以是 {@code /repos/...}，也可以是完整 URL
     * （releases.atom 走 github.com，不在这台 API 主机上）。
     */
    static Reply get(String path, String token, String etag, String accept,
                     int connectMs, int readMs) throws IOException {
        // 5xx 是 GitHub 自己抽风，不是我们的请求有问题：等半秒再问一次，多半就过了。
        // 只重试一次，且只在 5xx 上重试——403/401 重试只会白白多花额度。
        IOException failure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(500L * attempt);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                return getOnce(path, token, etag, accept, connectMs, readMs);
            } catch (ServerException error) {
                failure = error;
            }
        }
        throw failure == null ? new IOException("HTTP 5xx") : failure;
    }

    /** 只在 5xx 上抛，调用方据此决定重不重试。 */
    static final class ServerException extends IOException {
        ServerException(String message) {
            super(message);
        }
    }

    private static Reply getOnce(String path, String token, String etag, String accept,
                                 int connectMs, int readMs) throws IOException {
        String url = path.startsWith("http") ? path : BASE + path;
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(connectMs);
        connection.setReadTimeout(readMs);
        connection.setRequestMethod("GET");
        boolean atom = accept != null && accept.contains("atom");
        connection.setRequestProperty("Accept",
                accept == null || accept.isEmpty() ? "application/vnd.github+json" : accept);
        if (!atom) connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        connection.setRequestProperty("User-Agent", "G-Update/1.0 (Android)");
        connection.setRequestProperty("Accept-Encoding", "gzip");
        if (etag != null && !etag.isEmpty()) {
            connection.setRequestProperty("If-None-Match", etag);
        }
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        int code = connection.getResponseCode();
        int left = parseRemaining(connection);
        String newEtag = connection.getHeaderField("ETag");
        // 304 没有正文，也必须把这条连接收掉：一轮三十个仓库全命中缓存时，
        // 不读不关会把套接字一直挂着等 GC。
        if (code == 304) {
            closeQuietly(connection);
            return new Reply(304, "", newEtag, left, resetAt);
        }

        String body = read(stream(connection, code));
        // 401 是「号不对」，不是「额度没了」：不能把它记成限流，否则整轮都会提早收手。
        if (exhaustedBy(code, left, body)) {
            markExhausted();
            closeQuietly(connection);
            throw new LimitedException(limitMessage(code));
        }
        if (code == 401) {
            closeQuietly(connection);
            throw new IOException("HTTP 401 " + clip(message(body), 100));
        }
        if (code >= 500) {
            closeQuietly(connection);
            throw new ServerException("HTTP " + code + " " + clip(message(body), 100));
        }
        if (code >= 400) {
            closeQuietly(connection);
            throw new IOException("HTTP " + code + " " + clip(message(body), 100));
        }
        return new Reply(code, body, newEtag, left, resetAt);
    }

    /** POST/PATCH 一个路径。200/201/202/204 都算成功（dispatch 会回 204）。 */
    static Reply send(String method, String path, String token, String payload) throws IOException {
        String url = path.startsWith("http") ? path : BASE + path;
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(CONNECT_MS);
        connection.setReadTimeout(READ_WRITE_MS);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", "G-Update/1.0 (Android)");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        if (token != null && !token.isEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        connection.setDoOutput(true);
        byte[] data = payload == null ? new byte[0] : payload.getBytes("UTF-8");
        connection.setFixedLengthStreamingMode(data.length);
        OutputStream out = connection.getOutputStream();
        out.write(data);
        out.close();
        int code = connection.getResponseCode();
        int left = parseRemaining(connection);
        String body = read(stream(connection, code));
        if (code == 200 || code == 201 || code == 202 || code == 204) {
            return new Reply(code, body, null, left, resetAt);
        }
        // 401 是「号不对」，不是「额度没了」：不能把它记成限流，否则整轮都会提早收手。
        if (exhaustedBy(code, left, body)) {
            markExhausted();
            throw new LimitedException(limitMessage(code));
        }
        if (code == 401) throw new IOException("HTTP 401 " + clip(message(body), 100));
        throw new IOException("HTTP " + code + " " + clip(message(body), 110));
    }

    /**
     * 把一批状态码翻成同一套中文。
     *
     * <p>{@code detail} 是下游从异常里带回来的正文（可能为空）。403 还要说清是权限还是额度：
     * 额度见底时提示"稍后重试"，权限不足时提示要哪些 scope——这两种在界面上是两种动作。
     */
    static String describe(int code, String detail) {
        String clip = clip(detail == null ? "" : detail.trim(), 80);
        switch (code) {
            case 401:
                return "token 无效或已过期（401），点设置重新填一个";
            case 403:
                if (exhausted()) return "GitHub 限流，额度恢复后自动重试";
                return "403 被拒" + (clip.isEmpty() ? "" : "：" + clip)
                        + "（仓库要 Contents: Read and write，派发打包还要 Actions: Read and write）";
            case 404:
                return "404：仓库或分支不存在";
            case 410:
                return "410：仓库已被禁用";
            case 422:
                return "422 冲突" + (clip.isEmpty() ? "" : "：" + clip);
            case 429:
                return "GitHub 限流，稍后重试";
            default:
                return code > 0 ? "HTTP " + code + (clip.isEmpty() ? "" : "：" + clip) : clip;
        }
    }

    /** 从异常里抠状态码再翻译；抠不出就沿用异常自己那句话。 */
    static String describe(Throwable error) {
        String raw = error == null ? "" : String.valueOf(error.getMessage());
        int code = codeOf(raw);
        if (code > 0) return describe(code, afterCode(raw, code));
        if (error instanceof LimitedException) return raw.isEmpty() ? "GitHub 限流" : raw;
        if (raw.isEmpty() || raw.equals("null")) {
            return error == null ? "未知错误" : error.getClass().getSimpleName();
        }
        return raw;
    }

    /** token 上带了哪些 scope：读 /user 的响应头，不额外花额度。 */
    static String scopes(String token) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BASE + "/user").openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "G-Update/1.0 (Android)");
            int code = connection.getResponseCode();
            String value = connection.getHeaderField("X-OAuth-Scopes");
            if (code != 200 || value == null) return "";
            return value.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                if (connection != null) connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 内部

    private static void markExhausted() {
        exhaustedUntil = resetAt > System.currentTimeMillis()
                ? resetAt
                : System.currentTimeMillis() + 15L * 60L * 1000L;
    }

    private static String limitMessage(int code) {
        long minutes = resetAt <= 0 ? 0 : Math.max(1, (resetAt - System.currentTimeMillis()) / 60000L);
        if (code == 401) return "Token 无效或已过期（401）";
        return minutes > 0 ? "GitHub 限流 · " + minutes + " 分钟后恢复" : "GitHub 限流，稍后重试";
    }

    /** 403/429 只有"额度真的见底"才算限流；纯粹的权限不足不该被当成额度问题。 */
    private static boolean exhaustedBy(int code, int left, String body) {
        if (code == 429) return true;
        if (code != 403) return false;
        return left == 0 || (body != null && body.contains("rate limit"));
    }

    private static int parseRemaining(HttpURLConnection connection) {
        String left = connection.getHeaderField("X-RateLimit-Remaining");
        String reset = connection.getHeaderField("X-RateLimit-Reset");
        int value = -1;
        try {
            if (left != null) value = Integer.parseInt(left.trim());
        } catch (NumberFormatException ignored) {
        }
        try {
            if (reset != null) {
                long at = Long.parseLong(reset.trim()) * 1000L;
                if (at > 0) resetAt = at;
            }
        } catch (NumberFormatException ignored) {
        }
        if (value >= 0) remaining = value;
        return value;
    }

    /** 错误响应走错误流，成功响应按 gzip 解一次（只有声明了 gzip 才会真的压缩）。 */
    private static InputStream stream(HttpURLConnection connection, int code) throws IOException {
        InputStream raw = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (raw == null) return null;
        String encoding = connection.getContentEncoding();
        if (encoding != null && encoding.toLowerCase().contains("gzip")) {
            try {
                return new GZIPInputStream(raw);
            } catch (IOException error) {
                return raw;
            }
        }
        return raw;
    }

    static String read(InputStream in) throws IOException {
        return read(in, 0);
    }

    /** cap > 0 时最多读这么多字节，用来给大响应封顶。 */
    static String read(InputStream in, int cap) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int total = 0;
        try {
            int got;
            while ((got = in.read(chunk)) > 0) {
                if (cap > 0 && total + got > cap) {
                    buffer.write(chunk, 0, Math.max(0, cap - total));
                    break;
                }
                buffer.write(chunk, 0, got);
                total += got;
            }
        } finally {
            in.close();
        }
        return buffer.toString("UTF-8");
    }

    /** GitHub 的错误正文是 {"message": "..."}，抠不出就退回原文前 80 字。 */
    static String message(String body) {
        if (body == null || body.isEmpty()) return "";
        try {
            return new org.json.JSONObject(body).optString("message", clip(body, 80));
        } catch (Throwable error) {
            return clip(body, 80);
        }
    }

    static String clip(String text, int max) {
        if (text == null) return "";
        String flat = text.replace('\n', ' ').trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    private static int codeOf(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        // 只认「HTTP 401」这种带协议名的写法。以前是拿裸子串去找，403 的正文里
        // 一旦出现「…4010 次…」这样的数字就会被当成 401，把「额度用尽」说成「token 过期」。
        java.util.regex.Matcher found = java.util.regex.Pattern
                .compile("(?i)\\bHTTP[/ ]?(\\d{3})\\b").matcher(raw);
        if (found.find()) {
            try {
                return Integer.parseInt(found.group(1));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        // 有些老异常只写了三位码打头，这种情况仍然认。
        java.util.regex.Matcher bare = java.util.regex.Pattern
                .compile("^(\\d{3})(?![0-9])").matcher(raw.trim());
        if (bare.find()) {
            try {
                return Integer.parseInt(bare.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static String afterCode(String raw, int code) {
        int at = raw.indexOf("HTTP");
        if (at < 0) at = raw.indexOf(String.valueOf(code));
        if (at < 0) return "";
        String tail = raw.substring(at);
        int digits = tail.indexOf(String.valueOf(code));
        if (digits < 0) return "";
        return tail.substring(digits + String.valueOf(code).length()).trim();
    }

    /** 关连接不抛：调用点都在异常分支上，再抛一个只会盖掉真正的原因。 */
    private static void closeQuietly(HttpURLConnection connection) {
        try {
            connection.disconnect();
        } catch (Throwable ignored) {
        }
    }
}
