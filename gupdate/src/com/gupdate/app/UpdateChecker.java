package com.gupdate.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks GitHub Releases (and, when the entry asks for it, the latest Actions run) for every
 * supported entry. All work runs on a small fixed pool; callbacks are posted to the main thread.
 */
final class UpdateChecker {

    /** Handle for one check run; cancel() stops items that have not started yet. */
    static final class Run {
        private volatile boolean cancelled;

        void cancel() {
            cancelled = true;
        }

        boolean isCancelled() {
            return cancelled;
        }
    }

    interface Listener {
        void onItemUpdated(TrackedItem item);

        void onFinished(int ok, int failed, boolean rateLimited, boolean cancelled);
    }

    private static final int PARALLELISM = 4;
    private static final String API = "https://api.github.com";

    /** Last values GitHub reported; -1 means "no response seen yet". */
    private static volatile int rateRemaining = -1;
    private static volatile long rateResetAt = 0L;
    /** While this is in the future there is no point asking the API again in this session. */
    private static volatile long exhaustedUntil = 0L;

    private UpdateChecker() {
    }

    /** A new token means a new quota, so the session-level "exhausted" flag must go. */
    static void resetBudget() {
        exhaustedUntil = 0L;
        rateRemaining = -1;
        rateResetAt = 0L;
    }

    static int rateRemaining() {
        return rateRemaining;
    }

    /** Epoch millis when the hourly window resets, or 0 when unknown. */
    static long rateResetAt() {
        return rateResetAt;
    }

    static String rateSummary() {
        if (rateRemaining < 0) return "额度未知";
        if (rateRemaining > 0) return "剩余 " + rateRemaining + " 次";
        long minutes = rateResetAt <= 0 ? 0
                : Math.max(1, (rateResetAt - System.currentTimeMillis()) / 60000L);
        return minutes > 0 ? "已用尽 · " + minutes + " 分钟后恢复" : "已用尽";
    }

    static Run checkAll(final Context context, final List<TrackedItem> items, final String token,
                        final Settings settings, final Listener listener) {
        final Run run = new Run();
        final Settings prefs = settings == null ? new Settings() : settings;
        final Handler main = new Handler(Looper.getMainLooper());
        final ExecutorService pool = Executors.newFixedThreadPool(PARALLELISM);
        final AtomicInteger pending = new AtomicInteger();
        final AtomicInteger ok = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();
        final AtomicInteger rateLimited = new AtomicInteger();

        for (final TrackedItem item : items) {
            if (!item.supported()) {
                continue;
            }
            pending.incrementAndGet();
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    if (run.isCancelled()) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (pending.decrementAndGet() == 0) {
                                    pool.shutdown();
                                    listener.onFinished(ok.get(), failed.get(), rateLimited.get() > 0, run.isCancelled());
                                }
                            }
                        });
                        return;
                    }
                    try {
                        checkItem(context, item, token, prefs);
                        ok.incrementAndGet();
                    } catch (RateLimitedException limited) {
                        rateLimited.incrementAndGet();
                        item.error = limited.getMessage() == null
                                ? "GitHub 限流" : limited.getMessage();
                        failed.incrementAndGet();
                    } catch (Exception error) {
                        item.error = shortMessage(error);
                        failed.incrementAndGet();
                    }
                    item.checkedAt = System.currentTimeMillis();
                    final TrackedItem done = item;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onItemUpdated(done);
                            if (pending.decrementAndGet() == 0) {
                                pool.shutdown();
                                listener.onFinished(ok.get(), failed.get(), rateLimited.get() > 0, run.isCancelled());
                            }
                        }
                    });
                }
            });
        }

        if (pending.get() == 0) {
            pool.shutdown();
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onFinished(0, 0, false, false);
                }
            });
            return run;
        }
        pool.shutdown();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!pool.awaitTermination(180, TimeUnit.SECONDS)) {
                        pool.shutdownNow();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }).start();
        return run;
    }

    /**
     * API first. If the hourly quota is gone, the same entry is retried over releases.atom, which
     * needs no credentials: we lose assets and release notes but still learn the tag and date.
     */
    private static void checkItem(Context context, TrackedItem item, String token,
                                  Settings settings) throws Exception {
        item.error = "";
        item.atomFallback = false;
        boolean apiWorked = true;
        if (System.currentTimeMillis() < exhaustedUntil) {
            // quota already gone a moment ago; go straight to Atom instead of 28 doomed requests
            apiWorked = false;
            checkAtom(item);
            item.atomFallback = true;
            if (item.latestTag.isEmpty()) throw new IOException("GitHub 额度已用尽");
            return;
        }
        try {
            checkRelease(context, item, token, settings);
        } catch (RateLimitedException limited) {
            apiWorked = false;
            checkAtom(item);
            item.atomFallback = true;
            if (item.latestTag.isEmpty()) {
                throw new IOException(limited.getMessage() == null
                        ? "限流且订阅无可读条目" : limited.getMessage());
            }
        }
        if (apiWorked && item.checkActionsUpdates && token != null && !token.isEmpty()) {
            // Without a token the hourly quota is 60; one extra request per entry would eat it.
            try {
                checkActions(item, token);
            } catch (RateLimitedException ignored) {
                // the release itself is already known; Actions detail is optional
            }
        }
    }

    private static void checkRelease(Context context, TrackedItem item, String token,
                                     Settings settings) throws Exception {
        String url = API + "/repos/" + item.owner + "/" + item.repo + "/releases?per_page=10";
        String key = item.repoKey();
        Response response = get(url, token, HttpCache.etag(context, key));
        if (response.code == 304) {
            String cached = HttpCache.body(context, key);
            if (cached.isEmpty()) {
                // cache was pruned but the tag stayed: ask for the body unconditionally
                response = get(url, token, "");
            } else {
                response = new Response(200, cached, response.remaining, response.resetAt, "");
            }
        }
        if (response.code == 404) {
            throw new IOException("仓库不存在或没有权限");
        }
        if (response.code == 200) {
            JSONArray releases;
            try {
                releases = new JSONArray(response.body);
            } catch (org.json.JSONException broken) {
                // A cached body that no longer parses would fail this entry forever; drop it so
                // the next run asks for a full response again.
                HttpCache.remove(context, key);
                throw new IOException("Release 数据解析失败，已清缓存");
            }
            JSONObject picked = null;
            JSONObject fallback = null;
            JSONObject pre = null;
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null || release.optBoolean("draft")) {
                    continue;
                }
                if (fallback == null) {
                    fallback = release;
                }
                if (release.optBoolean("prerelease")) {
                    if (pre == null) pre = release;
                } else if (picked == null) {
                    picked = release;
                }
            }
            if (settings.prereleaseAll && pre != null) {
                item.latestPreTag = pre.optString("tag_name", "");
                item.latestPreUrl = pre.optString("html_url", "");
            } else {
                item.latestPreTag = "";
                item.latestPreUrl = "";
            }
            if (picked == null) {
                picked = fallback;
            }
            if (picked == null) {
                item.latestTag = "";
                item.latestUrl = "";
                item.latestPublishedDate = "";
                item.latestBody = "";
                item.assets = new ArrayList<>();
                return;
            }
            item.latestTag = picked.optString("tag_name", "");
            item.latestUrl = picked.optString("html_url", "");
            item.latestPublishedDate = dateOf(picked.optString("published_at", ""));
            item.latestBody = trimBody(picked.optString("body", ""));
            item.assets = readAssets(picked.optJSONArray("assets"), settings.aggressiveFilter);
            HttpCache.put(context, key, response.etag, response.body);
            HttpCache.save(context);
            return;
        }
        throw new IOException("HTTP " + response.code);
    }

    private static void checkActions(TrackedItem item, String token) throws Exception {
        String url = API + "/repos/" + item.owner + "/" + item.repo + "/actions/runs?per_page=1";
        Response response = get(url, token, "");
        if (response.code != 200) {
            return;
        }
        JSONObject root = new JSONObject(response.body);
        JSONArray runs = root.optJSONArray("workflow_runs");
        if (runs == null || runs.length() == 0) {
            return;
        }
        JSONObject run = runs.optJSONObject(0);
        if (run == null) {
            return;
        }
        long id = run.optLong("id", 0L);
        item.latestRunId = id;
        item.latestRunUrl = run.optString("html_url", "");
        item.latestRunDate = dateOf(run.optString("created_at", ""));
        item.newBuild = item.lastSeenRunId > 0L && id > item.lastSeenRunId;
        if (id > item.lastSeenRunId) {
            item.lastSeenRunId = id;
        }
    }

    /**
     * Validates a token with one cheap request. Returns {login, remaining, limit} so the sheet can
     * say "Token 有效：@name · 剩余 4,982/5000" instead of saving a typo and finding out later.
     */
    static String[] probeToken(String token) throws Exception {
        Response response = get("https://api.github.com/user", token, "");
        if (response.code == 401) throw new IOException("401 未授权");
        if (response.code == 403) throw new IOException("403 被限流");
        if (response.code != 200) throw new IOException("HTTP " + response.code);
        JSONObject user = new JSONObject(response.body);
        int limit = 5000;
        return new String[]{user.optString("login"), String.valueOf(response.remaining),
                String.valueOf(limit)};
    }

    private static final class Response {
        final int code;
        final String body;
        final int remaining;
        final long resetAt;
        final String etag;

        Response(int code, String body, int remaining, long resetAt, String etag) {
            this.code = code;
            this.body = body;
            this.remaining = remaining;
            this.resetAt = resetAt;
            this.etag = etag;
        }
    }

    private static final class RateLimitedException extends IOException {
        RateLimitedException(String message) {
            super(message);
        }
    }

    private static Response get(String url, String token, String etag) throws IOException {
        return get(url, token, etag, "application/vnd.github+json");
    }

    private static Response get(String url, String token, String etag, String accept)
            throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", accept == null || accept.isEmpty()
                    ? "application/vnd.github+json" : accept);
            if (accept == null || accept.isEmpty() || !accept.contains("atom")) {
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            }
            connection.setRequestProperty("User-Agent", "KeiUpdate/1.0 (Android)");
            if (etag != null && !etag.isEmpty()) {
                connection.setRequestProperty("If-None-Match", etag);
            }
            if (token != null && !token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            int code = connection.getResponseCode();
            int remaining = intOf(connection.getHeaderField("X-RateLimit-Remaining"));
            long resetAt = longOf(connection.getHeaderField("X-RateLimit-Reset"));
            if (remaining >= 0) {
                rateRemaining = remaining;
                if (resetAt > 0) rateResetAt = resetAt * 1000L;
            }
            String newEtag = connection.getHeaderField("ETag");
            if (code == 304) {
                return new Response(304, "", remaining, rateResetAt, newEtag);
            }
            boolean exhausted = code == 403 || code == 429;
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = stream == null ? "" : readAll(stream);
            if (exhausted && (remaining == 0 || body.contains("rate limit"))) {
                exhaustedUntil = rateResetAt > System.currentTimeMillis()
                        ? rateResetAt
                        : System.currentTimeMillis() + 15L * 60L * 1000L;
                long minutes = rateResetAt <= 0 ? 0
                        : Math.max(1, (rateResetAt - System.currentTimeMillis()) / 60000L);
                throw new RateLimitedException(minutes > 0
                        ? "GitHub 限流 · " + minutes + " 分钟后恢复"
                        : "GitHub 限流");
            }
            if (code == 401) {
                throw new IOException("token 无效");
            }
            return new Response(code, body, remaining, rateResetAt, newEtag);
        } finally {
            connection.disconnect();
        }
    }

    private static int intOf(String value) {
        try {
            return value == null ? -1 : Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long longOf(String value) {
        try {
            return value == null ? 0L : Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        try {
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
        } finally {
            stream.close();
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static List<TrackedItem.Asset> readAssets(JSONArray array, boolean aggressive) {
        List<TrackedItem.Asset> assets = new ArrayList<>();
        if (array == null) {
            return assets;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.optJSONObject(i);
            if (entry == null) continue;
            String name = entry.optString("name", "");
            String url = entry.optString("browser_download_url", "");
            if (name.isEmpty() || url.isEmpty()) continue;
            if (aggressive && isOtherAbi(name, array)) continue;
            TrackedItem.Asset asset = new TrackedItem.Asset();
            asset.name = name;
            asset.size = entry.optLong("size", 0L);
            asset.url = url;
            assets.add(asset);
        }
        return assets;
    }

    /** Drops arm32/x86 splits when every asset looks architecture-specific and arm64 exists. */
    private static boolean isOtherAbi(String name, JSONArray all) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        boolean arm32 = lower.contains("armeabi") || lower.contains("x86_64") || lower.contains("x86");
        if (!arm32) return false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject entry = all.optJSONObject(i);
            if (entry == null) continue;
            if (entry.optString("name", "").toLowerCase(java.util.Locale.ROOT).contains("arm64-v8a")) {
                return true;
            }
        }
        return false;
    }

    private static void checkAtom(TrackedItem item) throws Exception {
        String url = "https://github.com/" + item.owner + "/" + item.repo + "/releases.atom";
        Response response = get(url, "", "", "application/atom+xml");
        if (response.code == 404) {
            throw new IOException("仓库不存在或没有权限");
        }
        if (response.code != 200) {
            if (response.code == 403 || response.code == 429) {
                throw new IOException("访问被限流");
            }
            throw new IOException("HTTP " + response.code);
        }
        String xml = response.body;
        int start = xml.indexOf("<entry>");
        if (start < 0) {
            item.latestTag = "";
            item.latestUrl = "";
            item.latestPublishedDate = "";
            item.latestBody = "";
            item.assets = new ArrayList<>();
            return;
        }
        int end = xml.indexOf("</entry>", start);
        String entry = end > start ? xml.substring(start, end) : xml.substring(start);
        String tag = match(entry, "<title>(.*?)</title>");
        String href = match(entry, "href=\"([^\"]+)\"");
        String updated = match(entry, "<updated>(.*?)</updated>");
        item.latestTag = tag == null ? "" : unescape(tag.trim());
        item.latestUrl = href == null ? "" : href.trim();
        item.latestPublishedDate = dateOf(updated == null ? "" : updated.trim());
        item.latestBody = "";
        item.assets = new ArrayList<>();
        item.latestPreTag = "";
    }

    private static String match(String text, String pattern) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile(pattern, java.util.regex.Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String unescape(String text) {
        return text.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static String trimBody(String body) {
        if (body == null) return "";
        String text = body.trim();
        return text.length() > 3000 ? text.substring(0, 3000) + "…" : text;
    }

    private static String dateOf(String iso) {
        if (iso == null) return "";
        String trimmed = iso.trim();
        return trimmed.length() >= 10 ? trimmed.substring(0, 10) : trimmed;
    }

    private static String shortMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) {
            return error.getClass().getSimpleName();
        }
        return message.length() > 60 ? message.substring(0, 60) : message;
    }
}