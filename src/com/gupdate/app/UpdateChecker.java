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

    /**
     * 一条条目基本就是一次 Atom 请求，卡在 RTT 上，加并发几乎线性提速。
     * 6 是在手机上测下来既不触发 GitHub 二次限流、又能在 2 秒内跑完三十条的值。
     */
    /** 同时发出去的检测路数；界面里也要显示，所以不放 private。 */
    static final int PARALLELISM = 6;
    private static final String API = "https://api.github.com";
    /** How long to stop trying releases.atom after github.com refused to answer at all. */
    private static final long ATOM_BLOCK_MS = 10L * 60L * 1000L;

    /** Last values GitHub reported; -1 means "no response seen yet". */
    private static volatile int rateRemaining = -1;
    private static volatile long rateResetAt = 0L;
    /** While this is in the future there is no point asking the API again in this session. */
    private static volatile long exhaustedUntil = 0L;
    /** While this is in the future releases.atom is treated as unreachable for this session. */
    private static volatile long atomBlockedUntil = 0L;

    private UpdateChecker() {
    }

    /** A new token means a new quota, so the session-level "exhausted" flag must go. */
    static void resetBudget() {
        exhaustedUntil = 0L;
        rateRemaining = -1;
        rateResetAt = 0L;
    }

    static String rateSummary() {
        if (rateRemaining < 0) return "额度未知";
        if (rateRemaining > 0) return "剩余 " + rateRemaining + " 次";
        long minutes = rateResetAt <= 0 ? 0
                : Math.max(1, (rateResetAt - System.currentTimeMillis()) / 60000L);
        return minutes > 0 ? "已用尽 · " + minutes + " 分钟后恢复" : "已用尽";
    }

    /** Result of a one-off "does this repo exist" lookup, used right after a link is added. */
    static final class Probe {
        final boolean found;
        final String message;

        Probe(boolean found, String message) {
            this.found = found;
            this.message = message;
        }
    }

    /**
     * Confirms a repository before it is written to the list, so a typo fails immediately instead
     * of turning into a row that fails on every refresh. Network trouble is not a verdict: the
     * caller adds the entry anyway and lets the next check decide.
     */
    static Probe probeRepo(String owner, String repo, String token) {
        try {
            Response response = get(API + "/repos/" + owner + "/" + repo, token, "");
            if (response.code == 200) return new Probe(true, "");
            if (response.code == 404) return new Probe(false, "仓库不存在或为私有");
            if (response.code == 401) return new Probe(false, "token 无效");
            if (response.code == 410) return new Probe(false, "仓库已被禁用");
            return new Probe(true, ""); // anything else: let the real check decide
        } catch (RateLimitedException limited) {
            return new Probe(true, limited.getMessage());
        } catch (Exception error) {
            return new Probe(true, "");
        }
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
                } finally {
                    // 一轮跑完（含取消、含超时）统一写一次缓存，写盘在工作线程上，不占主线程。
                    HttpCache.flush(context);
                }
            }
        }).start();
        return run;
    }

    /**
     * Change detection starts from the repo's {@code releases.atom} feed, which costs no API quota.
     *
     * <p>Why: without a token GitHub allows 60 API requests per hour, so thirty tracked repos cannot
     * even be checked once, and every check that returns 304 still counts. Atom gives us the newest
     * tag for free; when that tag equals the newest tag in the cached API response, the cached detail
     * (assets, notes, prerelease flags) is still accurate and no API call is needed at all. Only a
     * repository that actually published something spends a request.
     *
     * <p>When the quota really is gone, Atom alone is used as before: the tag and date are correct,
     * assets and release notes are missing, and the row says so.
     */
    private static void checkItem(Context context, TrackedItem item, String token,
                                  Settings settings) throws Exception {
        item.error = "";
        item.atomFallback = false;

        AtomEntry atom = fetchAtom(item);
        boolean reusedCache = false;
        if (atom != null && !atom.tag.isEmpty()) {
            String cached = HttpCache.body(context, item.repoKey());
            if (!cached.isEmpty() && atom.tag.equals(newestTagOf(cached))
                    && applyReleases(item, cached, settings)) {
                reusedCache = true;
            }
        }

        if (!reusedCache) {
            boolean atomOnly = false;
            if (System.currentTimeMillis() < exhaustedUntil) {
                // quota already gone a moment ago; do not fire 28 doomed requests
                atomOnly = true;
            } else {
                try {
                    checkRelease(context, item, token, settings);
                } catch (RateLimitedException limited) {
                    atomOnly = true;
                    if (atom == null) atom = fetchAtom(item);
                    if (atom == null || atom.tag.isEmpty()) {
                        throw new IOException(limited.getMessage() == null
                                ? "限流且订阅无可读条目" : limited.getMessage());
                    }
                }
            }
            if (atomOnly) {
                if (atom == null) atom = fetchAtom(item);
                if (atom == null || atom.tag.isEmpty()) throw new IOException("GitHub 额度已用尽");
                applyAtom(item, atom);
                item.atomFallback = true;
            }
        }

        if (item.checkActionsUpdates && token != null && !token.isEmpty()) {
            // Without a token the hourly quota is 60; one extra request per entry would eat it.
            try {
                checkActions(item, token);
            } catch (RateLimitedException ignored) {
                // the release itself is already known; Actions detail is optional
            } catch (Exception ignored) {
                // a broken Actions response must not turn a good release check into a failure
            }
        }
    }

    private static void checkRelease(Context context, TrackedItem item, String token,
                                     Settings settings) throws Exception {
        String url = API + "/repos/" + item.owner + "/" + item.repo + "/releases?per_page=10";
        String key = item.repoKey();
        Response response = get(url, token, HttpCache.etag(context, key));
        boolean fromCache = false;
        if (response.code == 304) {
            String cached = HttpCache.body(context, key);
            if (cached.isEmpty()) {
                // cache was pruned but the tag stayed: ask for the body unconditionally
                response = get(url, token, "");
            } else {
                response = new Response(200, cached, response.remaining, response.resetAt, "");
                fromCache = true;
            }
        }
        if (response.code == 404) {
            throw new IOException("仓库不存在或没有权限");
        }
        if (response.code != 200) {
            throw new IOException("HTTP " + response.code);
        }
        if (!applyReleases(item, response.body, settings)) {
            // A cached body that no longer parses would fail this entry forever; drop it so the
            // next run asks for a full response again.
            HttpCache.remove(context, key);
            throw new IOException("Release 数据解析失败，已清缓存");
        }
        if (!fromCache && response.etag != null && !response.etag.isEmpty()) {
            // 只入内存，落盘留给这一轮结束时统一做：这里每写一次都会把其余线程挡在缓存锁外。
            HttpCache.put(context, key, response.etag, response.body);
        }
    }

    /**
     * Turns a {@code /releases} response into the item's latest fields. Shared by the fresh, the
     * 304 and the "Atom says nothing changed, reuse the cache" paths so all three agree.
     */
    private static boolean applyReleases(TrackedItem item, String json, Settings settings) {
        if (json == null || json.trim().isEmpty()) return false;
        JSONArray releases;
        try {
            releases = new JSONArray(json);
        } catch (org.json.JSONException broken) {
            return false;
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
        if (settings != null && settings.prereleaseAll && pre != null) {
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
            return true;
        }
        item.latestTag = picked.optString("tag_name", "");
        item.latestUrl = picked.optString("html_url", "");
        item.latestPublishedDate = dateOf(picked.optString("published_at", ""));
        item.latestBody = trimBody(picked.optString("body", ""));
        item.assets = readAssets(picked.optJSONArray("assets"),
                settings != null && settings.aggressiveFilter);
        return true;
    }

    /** Newest tag inside a cached {@code /releases} body, drafts skipped; "" when unusable. */
    private static String newestTagOf(String json) {
        try {
            JSONArray releases = new JSONArray(json);
            for (int i = 0; i < releases.length(); i++) {
                JSONObject release = releases.optJSONObject(i);
                if (release == null || release.optBoolean("draft")) continue;
                String tag = release.optString("tag_name", "");
                if (!tag.isEmpty()) return tag;
            }
        } catch (Exception ignored) {
            // fall through: caller treats "" as "cannot compare, ask the API"
        }
        return "";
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
        // 读完就结束，不 disconnect()：主动断开会把连接从 keep-alive 池里扔掉，
        // 下一条仓库又要重新握手。三十条条目等于三十次 TLS 握手，这才是检测慢的主因。
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", accept == null || accept.isEmpty()
                ? "application/vnd.github+json" : accept);
        if (accept == null || accept.isEmpty() || !accept.contains("atom")) {
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        }
        connection.setRequestProperty("User-Agent", "G-Update/1.0 (Android)");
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
            asset.digest = entry.optString("digest", "");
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

    /** What the Atom feed tells us about the newest entry; no assets, no notes, no pre flag. */
    private static final class AtomEntry {
        String tag = "";
        String url = "";
        String date = "";
    }

    /**
     * Reads the newest entry of {@code releases.atom}. Returns null when the feed is unreachable or
     * unparsable — the caller then simply asks the API, exactly like before.
     */
    private static AtomEntry fetchAtom(TrackedItem item) {
        if (System.currentTimeMillis() < atomBlockedUntil) return null;
        String url = "https://github.com/" + item.owner + "/" + item.repo + "/releases.atom";
        try {
            Response response = get(url, "", "", "application/atom+xml");
            if (response.code != 200) {
                if (response.code == 404) {
                    // A missing feed is a real answer (no releases); do not retry it every run.
                    return new AtomEntry();
                }
                throw new IOException("HTTP " + response.code);
            }
            atomBlockedUntil = 0L;
            String xml = response.body;
            int start = xml.indexOf("<entry>");
            if (start < 0) return new AtomEntry();
            int end = xml.indexOf("</entry>", start);
            String entry = end > start ? xml.substring(start, end) : xml.substring(start);
            AtomEntry parsed = new AtomEntry();
            String tag = match(entry, "<title>(.*?)</title>");
            String href = match(entry, "href=\"([^\"]+)\"");
            String updated = match(entry, "<updated>(.*?)</updated>");
            parsed.tag = tag == null ? "" : unescape(tag.trim());
            parsed.url = href == null ? "" : href.trim();
            parsed.date = dateOf(updated == null ? "" : updated.trim());
            return parsed;
        } catch (Exception ignored) {
            // github.com unreachable (proxy, no DNS, captive portal): stop paying the timeout on
            // every single item and go straight to the API for the next few minutes.
            atomBlockedUntil = System.currentTimeMillis() + ATOM_BLOCK_MS;
            return null;
        }
    }

    private static void applyAtom(TrackedItem item, AtomEntry atom) {
        item.latestTag = atom.tag;
        item.latestUrl = atom.url;
        item.latestPublishedDate = atom.date;
        item.latestBody = "";
        item.assets = new ArrayList<>();
        item.latestPreTag = "";
        item.latestPreUrl = "";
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