package com.gupdate.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Downloads a release asset with the user's token in play, so a release on a private fork is
 * reachable at all.
 *
 * <p>{@code DownloadManager} cannot carry an {@code Authorization} header — that is the whole
 * reason private repositories used to end in a bare 404. This path does its own HTTP: the token
 * goes to {@code api.github.com} only, the 302 that GitHub answers with is followed by hand so the
 * token is never forwarded to the storage host it points at.
 */
final class TokenFetch {

    interface Done {
        void onDone(File file, String error);
    }

    /** 下载进度；总长为 0 表示服务端没给 Content-Length。 */
    interface Step {
        void onStep(long done, long total);
    }

    /** 300 MB. Anything past this is not an installer someone wants installed. */
    private static final long MAX_BYTES = 300L * 1024 * 1024;
    private static final int TIMEOUT_CONNECT = 15000;
    private static final int TIMEOUT_READ = 60000;

    private static boolean busy;
    private static final Object LOCK = new Object();
    private static final java.util.ArrayDeque<Runnable> queue = new java.util.ArrayDeque<>();
    private static final int MAX_QUEUE = 3;
    /** 只有一条下载在跑（busy 保证），进度出口和取消标记放这里就够。 */
    private static volatile Step step;
    private static volatile boolean cancelled;

    private TokenFetch() {
    }

    static boolean usable(String token) {
        return token != null && !token.trim().isEmpty();
    }

    static boolean busy() {
        return busy;
    }

    /**
     * Runs on a background thread and reports back on the main thread. {@code item} is only read
     * for its owner/repo pair, to look the asset up by API when the plain URL is refused.
     *
     * <p>同时点两个不再直接报「上一个还没结束」：第二个进队列，前一个收尾后接着跑。一次一条
     * 是有意的——GitHub 的资产直链对并发并不友好，而用户看到的是「排队中」而不是「失败」。
     */
    static void start(final Context context, final TrackedItem item, final TrackedItem.Asset asset,
                      final String token, final Step progress, final Done done) {
        if (asset == null || asset.url == null || asset.url.isEmpty()) {
            done.onDone(null, "没有下载地址");
            return;
        }
        if (!usable(token)) {
            done.onDone(null, "没有 Token");
            return;
        }
        final Context app = context.getApplicationContext();
        final String raw = token.trim();
        synchronized (LOCK) {
            if (busy || !queue.isEmpty()) {
                if (queue.size() >= MAX_QUEUE) {
                    done.onDone(null, "下载队列已满，等手上这些下完再点");
                    return;
                }
                queue.add(new Runnable() {
                    @Override
                    public void run() {
                        download(app, item, asset, raw, progress, done);
                    }
                });
                // 排队中：进度等轮到自己再接管，这里不碰共享的 step
                return;
            }
            busy = true;
        }
        download(app, item, asset, raw, progress, done);
    }

    /** 真正的下载体：最多试两次，第二次从断点续。 */
    private static void download(final Context app, final TrackedItem item,
                            final TrackedItem.Asset asset, final String token,
                            final Step progress, final Done done) {
        step = progress;
        cancelled = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                File file = null;
                String error = null;
                try {
                    file = attempt(app, item, asset, token);
                } catch (Exception failure) {
                    error = explain(failure);
                } finally {
                    busy = false;
                    step = null;
                }
                final File result = file;
                final String message = error;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        done.onDone(result, message);
                    }
                });
                pump();
            }
        }, "gupdate-fetch").start();
    }

    /** 网络抖动值得再试一次；4xx、取消、超限不重试。 */
    private static File attempt(Context context, TrackedItem item, TrackedItem.Asset asset,
                                String token) throws Exception {
        Exception last = null;
        for (int round = 0; round < 2; round++) {
            try {
                return fetch(context, item, asset, token);
            } catch (Exception failure) {
                last = failure;
                if (!retryable(failure) || cancelled) throw failure;
            }
        }
        throw last == null ? new IOException("下载失败") : last;
    }

    private static boolean retryable(Exception failure) {
        String message = failure.getMessage() == null ? "" : failure.getMessage();
        if (message.contains("已取消") || message.contains("超过上限")
                || message.contains("HTTP 4") || message.contains("HTTP 5")) {
            return false;
        }
        return failure instanceof IOException;
    }

    private static void pump() {
        final Runnable next;
        synchronized (LOCK) {
            next = queue.poll();
            if (next == null) {
                busy = false;
                return;
            }
            busy = true;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                next.run();
            }
        });
    }

    private static File fetch(Context context, TrackedItem item, TrackedItem.Asset asset,
                              String token) throws Exception {
        File dir = ApkProvider.dirFor(context);
        if (dir == null) throw new IOException("外部目录不可用");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
        String name = DownloadHelper.safeName(asset.name);
        File target = new File(dir, name);
        File part = new File(dir, name + ".part");

        int code;
        try {
            code = direct(asset.url, token, part);
        } catch (Refused refused) {
            // The plain release URL answered with something other than a file — normal for a
            // private repository, where that link is only valid inside a browser session. Ask the
            // API which asset it is instead, then fetch it with the token attached.
            code = byApi(item, asset, token, part);
        }
        if (!served(code)) throw new IOException("下载失败 HTTP " + code);
        if (target.exists() && !target.delete()) throw new IOException("无法覆盖旧文件");
        if (!part.renameTo(target)) throw new IOException("无法保存文件");
        return target;
    }

    /** 200 表示从头给的，206 表示接着已有片段续传；其它状态都交给 {@link Refused}。 */
    private static boolean served(int code) {
        return code == 200 || code == 206;
    }

    /** 200/206 when the URL served the bytes itself; throws {@link Refused} when it did not. */
    private static int direct(String url, String token, File part) throws IOException {
        long offset = part.exists() ? part.length() : 0L;
        HttpURLConnection connection = open(url);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/octet-stream");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
        }
        int code = connection.getResponseCode();
        if (code == 206) {
            dump(connection, part, offset);
            return 206;
        }
        if (code == 200) {
            // 服务端不理 Range：从头重来，旧片段作废
            dump(connection, part, 0);
            return 200;
        }
        connection.disconnect();
        throw new Refused(code);
    }

    /** Looks the asset up by name through the releases API and fetches it. Returns the last code. */
    private static int byApi(TrackedItem item, TrackedItem.Asset asset, String token, File part)
            throws Exception {
        if (item == null || item.owner == null || item.repo == null
                || item.owner.isEmpty() || item.repo.isEmpty()) {
            throw new IOException("私有仓库需要先绑定仓库");
        }
        String list = "https://api.github.com/repos/" + item.owner + "/" + item.repo
                + "/releases?per_page=20";
        String body = Http.get(list, token);
        String wanted = asset.name == null ? "" : asset.name.trim();
        String assetUrl = "";
        JSONArray releases = new JSONArray(body);
        for (int i = 0; i < releases.length() && assetUrl.isEmpty(); i++) {
            JSONArray assets = releases.optJSONObject(i) == null
                    ? null : releases.optJSONObject(i).optJSONArray("assets");
            if (assets == null) continue;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject one = assets.optJSONObject(j);
                if (one == null) continue;
                if (wanted.equalsIgnoreCase(one.optString("name", "").trim())) {
                    assetUrl = one.optString("url", "");
                    break;
                }
            }
        }
        if (empty(assetUrl)) throw new IOException("这个仓库里找不到 " + wanted);
        HttpURLConnection connection = open(assetUrl);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/octet-stream");
        int code = connection.getResponseCode();
        try {
            if (code == 302 || code == 301 || code == 307 || code == 308) {
                String next = connection.getHeaderField("Location");
                if (empty(next)) throw new IOException("跳转缺少地址");
                // Storage host: a signed URL that rejects a token, so it goes out bare.
                return plain(next, part);
            }
            if (code == 200) {
                dump(connection, part, 0);
                return 200;
            }
        } finally {
            connection.disconnect();
        }
        return code;
    }

    private static int plain(String url, File part) throws IOException {
        long offset = part.exists() ? part.length() : 0L;
        HttpURLConnection connection = open(url);
        connection.setRequestProperty("Accept", "application/octet-stream");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
        }
        try {
            int code = connection.getResponseCode();
            if (code == 206) {
                dump(connection, part, offset);
                return 206;
            }
            if (code != 200) return code;
            dump(connection, part, 0);
            return 200;
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT_CONNECT);
        connection.setReadTimeout(TIMEOUT_READ);
        connection.setRequestProperty("User-Agent", "G-Update");
        return connection;
    }

    /**
     * 把响应写进 {@code part}。{@code offset > 0} 表示这是续传：追加写，进度从已有字节起算。
     * 中途失败不删片段，留给下一次 Range 接着要——真放弃了再由 {@link ApkProvider#cleanOld} 收尸。
     */
    private static void dump(HttpURLConnection connection, File part, long offset)
            throws IOException {
        long length = connection.getContentLengthLong();
        long expected = length > 0 ? length + offset : -1L;
        if (expected > MAX_BYTES) {
            throw new IOException("文件 " + (expected / 1024 / 1024) + " MB，超过上限");
        }
        InputStream input = connection.getInputStream();
        OutputStream output = new FileOutputStream(part, offset > 0);
        byte[] chunk = new byte[65536];
        long total = offset;
        long lastAt = 0;
        try {
            report(total, expected);
            int read;
            while ((read = input.read(chunk)) > 0) {
                total += read;
                if (total > MAX_BYTES) throw new IOException("文件超过上限");
                if (cancelled) throw new IOException("已取消");
                output.write(chunk, 0, read);
                long now = SystemClock.elapsedRealtime();
                // 通知栏一秒刷几十次没有意义，250ms 一帧足够看出在动。
                if (lastAt == 0 || now - lastAt >= 250 || (expected > 0 && total >= expected)) {
                    lastAt = now;
                    report(total, expected);
                }
            }
            output.flush();
            report(total, expected > 0 ? expected : total);
        } finally {
            try {
                output.close();
            } catch (Exception ignored) {
            }
            input.close();
            // 取消就作废；其它中断保留片段，重试时续传
            if (cancelled) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    /** 进度只往主线程送，界面和通知都在那边。 */
    private static void report(final long done, final long total) {
        final Step sink = step;
        if (sink == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (step == sink) sink.onStep(done, total);
            }
        });
    }

    /** 用户在通知栏点了「取消」；下一次读块时退出。 */
    static void cancel() {
        if (busy) cancelled = true;
    }

    private static String explain(Exception failure) {
        String message = failure.getMessage();
        if (message == null || message.isEmpty()) message = failure.toString();
        if (failure instanceof java.net.UnknownHostException) return "网络不通，检查一下连接";
        if (failure instanceof java.net.SocketTimeoutException) return "下载超时，稍后再试";
        if (message.contains("404")) return "找不到这个文件（私有仓库请确认 Token 有 repo 权限）";
        if (message.contains("401") || message.contains("403") || message.contains("429")) {
            return GhClient.describe(failure);
        }
        return String.format(Locale.ROOT, "%s", message);
    }

    private static boolean empty(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** Signal that the plain URL did not serve bytes, carrying the code it answered with. */
    private static final class Refused extends IOException {
        Refused(int code) {
            super("HTTP " + code);
        }
    }
}