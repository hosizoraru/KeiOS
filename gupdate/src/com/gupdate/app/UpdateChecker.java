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
     * 一条条目就是一次请求，卡在 RTT 上，加并发几乎线性提速。
     *
     * <p>无 Token 时走 github.com 的 atom，6 路是手机上测下来既不触发二次限流、又能在两秒内
     * 跑完三十条的值；有 Token 时全走 api.github.com，304 又不计配额，8 路更划算。
     * 界面里要显示当前值，所以不放 private。
     */
    static final int PARALLELISM = 6;
    static final int PARALLELISM_TOKEN = 8;

    static int parallelism(String token) {
        return token == null || token.isEmpty() ? PARALLELISM : PARALLELISM_TOKEN;
    }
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
        final ExecutorService pool = Executors.newFixedThreadPool(parallelism(token));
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
     * 一条目标走哪条路，取决于有没有 Token。
     *
     * <p>有 Token：直接请求 {@code /releases} 并带 ETag。实测 304 既不扣配额、也没有响应体
     * （前后 {@code X-RateLimit-Remaining} 一样），所以没变化的仓库这一轮约 300 字节、一次往返；
     * 有变化也只一次往返就拿到全量数据。以前先读 atom 再决定，等于每条都白付一份 21 KB 的全文。
     *
     * <p>无 Token：GitHub 只给 60 次/小时，三十条目标连一轮都不够，所以仍然先读不耗配额的
     * {@code releases.atom}。这份 feed 也支持 If-None-Match，304 时直接用上次记下的 tag，
     * 不再重复下载 21 KB。额度真用尽时只剩 atom：tag 与日期准，附件与说明缺。
     */
    private static void checkItem(Context context, TrackedItem item, String token,
                                  Settings settings) throws Exception {
        item.error = "";
        item.atomFallback = false;
        boolean hasToken = token != null && !token.isEmpty();

        if (hasToken) {
            try {
                checkRelease(context, item, token, settings);
            } catch (RateLimitedException limited) {
                fallBackToAtom(context, item, null, limited.getMessage());
            }
        } else {
            checkWithoutToken(context, item, token, settings);
        }

        if (item.checkActionsUpdates && hasToken) {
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

    /**
     * 无 Token 那条路：atom 先行，tag 与缓存一致就完全不打 API；不一致才花一次配额。
     */
    private static void checkWithoutToken(Context context, TrackedItem item, String token,
                                          Settings settings) throws Exception {
        AtomEntry atom = fetchAtom(context, item);
        if (atom != null && !atom.tag.isEmpty()) {
            String cached = HttpCache.body(context, item.repoKey());
            if (!cached.isEmpty() && atom.tag.equals(newestTagOf(cached))
                    && applyReleases(item, cached, settings)) {
                return;
            }
        }
        if (System.currentTimeMillis() < exhaustedUntil) {
            // 额度刚刚用尽，别再发三十条注定 403 的请求。
            fallBackToAtom(context, item, atom, null);
            return;
        }
        try {
            checkRelease(context, item, token, settings);
        } catch (RateLimitedException limited) {
            fallBackToAtom(context, item, atom, limited.getMessage());
        }
    }

    /** 额度不够时只用 atom：版本号和日期是准的，安装包与说明缺失，行内会标出来。 */
    private static void fallBackToAtom(Context context, TrackedItem item, AtomEntry known,
                                       String message) throws Exception {
        AtomEntry atom = known == null ? fetchAtom(context, item) : known;
        if (atom == null || atom.tag.isEmpty()) {
            throw new IOException(message == null || message.isEmpty()
                    ? "GitHub 额度已用尽" : message);
        }
        applyAtom(item, atom);
        item.atomFallback = true;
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
        /** true 表示这是 304 之后从快照还原的，内容与上次一模一样。 */
        boolean notModified;
    }

    /**
     * Reads the newest entry of {@code releases.atom}. Returns null when the feed is unreachable or
     * unparsable — the caller then simply asks the API, exactly like before.
     *
     * <p>带 ETag 请求：feed 没变时 GitHub 回 304，就把上次记下的 tag / 链接 / 日期照原样还回去，
     * 少下载一整份 21 KB 的 XML，也省掉一次解析。快照丢了（缓存被清过）才会重新无条件拉一次。
     */
    private static AtomEntry fetchAtom(Context context, TrackedItem item) {
        return fetchAtom(context, item, false);
    }

    private static AtomEntry fetchAtom(Context context, TrackedItem item, boolean unconditional) {
        if (System.currentTimeMillis() < atomBlockedUntil) return null;
        String key = item.repoKey();
        String url = "https://github.com/" + item.owner + "/" + item.repo + "/releases.atom";
        try {
            String[] saved = unconditional ? null : HttpCache.atomState(context, key);
            Response response = get(url, "", saved == null ? "" : saved[0], "application/atom+xml");
            if (response.code == 304) {
                if (saved == null || saved[1].isEmpty()) return fetchAtom(context, item, true);
                AtomEntry reused = new AtomEntry();
                reused.tag = saved[1];
                reused.url = saved[2];
                reused.date = saved[3];
                reused.notModified = true;
                return reused;
            }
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
            String tag = match(P_TITLE, entry);
            String href = match(P_HREF, entry);
            String updated = match(P_UPDATED, entry);
            parsed.tag = tag == null ? "" : unescape(tag.trim());
            parsed.url = href == null ? "" : href.trim();
            parsed.date = dateOf(updated == null ? "" : updated.trim());
            if (response.etag != null && !response.etag.isEmpty() && !parsed.tag.isEmpty()) {
                HttpCache.putAtomState(context, key, response.etag, parsed.tag, parsed.url,
                        parsed.date);
            }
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

    /**
     * 三个模式固定，编译一次就够。以前每个仓库调三次 {@code Pattern.compile}，一轮 atom 走完要
     * 编译九十次；pattern 是常量，没必要每次重来。
     */
    private static final java.util.regex.Pattern P_TITLE = java.util.regex.Pattern
            .compile("<title>(.*?)</title>", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern P_HREF = java.util.regex.Pattern
            .compile("href=\"([^\"]+)\"", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern P_UPDATED = java.util.regex.Pattern
            .compile("<updated>(.*?)</updated>", java.util.regex.Pattern.DOTALL);

    private static String match(java.util.regex.Pattern pattern, String text) {
        java.util.regex.Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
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