package com.gupdate.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fetches starred repositories from the API or from a public Star List page. */
final class StarFetcher {

    interface Progress {
        void onPage(int loaded);
    }

    private static final int PAGE_SIZE = 100;
    private static final int MAX_LIMIT = 1000;

    private static final Pattern REPO_HREF = Pattern.compile(
            "href=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEXT_PAGE = Pattern.compile(
            "rel=[\"']next[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern USERNAME = Pattern.compile(
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?");

    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "about", "apps", "collections", "contact", "events", "explore", "features",
            "github", "marketplace", "new", "notifications", "organizations", "pricing",
            "settings", "sponsors", "topics", "trending", "login", "join", "site", "security",
            "enterprise", "readme", "search", "team", "customer-stories", "solutions"));

    private StarFetcher() {
    }

    static List<StarCandidate> fetchMyStars(String token, int limit, Progress progress)
            throws Exception {
        if (token == null || token.trim().isEmpty()) {
            throw new IOException("导入自己的 stars 需要先在抓取方案里填写 GitHub API Token");
        }
        return fetchApi("/user/starred", token, limit, progress);
    }

    static List<StarCandidate> fetchUserStars(String input, String token, int limit,
                                              Progress progress) throws Exception {
        String user = normalizeUser(input);
        if (user.isEmpty()) throw new IOException("请填写 GitHub 用户名或主页链接");
        return fetchApi("/users/" + URLEncoder.encode(user, "UTF-8") + "/starred",
                token, limit, progress);
    }

    static List<StarCandidate> fetchStarList(String input, String token, int limit,
                                             Progress progress) throws Exception {
        String path = normalizeListPath(input);
        if (path.isEmpty()) {
            throw new IOException("请粘贴 https://github.com/stars/用户/lists/分类 链接");
        }
        int capped = Math.min(Math.max(limit, 1), MAX_LIMIT);
        List<StarCandidate> found = new ArrayList<>();
        int page = 1;
        boolean more = true;
        while (found.size() < capped && more) {
            String separator = path.contains("?") ? "&" : "?";
            Http.Response response = Http.getWeb(
                    "https://github.com" + path + separator + "page=" + page, token);
            List<StarCandidate> pageItems = parseListPage(response.body);
            for (StarCandidate candidate : pageItems) {
                if (found.size() >= capped) break;
                boolean duplicate = false;
                for (StarCandidate existing : found) {
                    if (existing.owner.equalsIgnoreCase(candidate.owner)
                            && existing.repo.equalsIgnoreCase(candidate.repo)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) found.add(candidate);
            }
            more = pageItems.size() > 0
                    && (response.hasNext || NEXT_PAGE.matcher(response.body).find());
            page++;
            if (progress != null) progress.onPage(found.size());
        }
        return found;
    }

    /** Downloads the latest release APK and reads its real package name. */
    static String verifyApk(String owner, String repo, String token) throws Exception {
        String release = Http.get("https://api.github.com/repos/" + owner + "/" + repo
                + "/releases/latest", token);
        JSONObject json = new JSONObject(release);
        JSONArray assets = json.optJSONArray("assets");
        if (assets == null || assets.length() == 0) throw new IOException("这个 Release 没有附件");
        JSONObject best = null;
        long bestSize = Long.MAX_VALUE;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
            if (!name.endsWith(".apk")) continue;
            boolean otherAbi = name.contains("armeabi") || name.contains("x86")
                    || name.contains("universal");
            long size = asset.optLong("size", 0);
            long rank = (otherAbi ? 1L << 40 : 0) + size;
            if (rank < bestSize) {
                bestSize = rank;
                best = asset;
            }
        }
        if (best == null) throw new IOException("最新 Release 里没有 .apk 资产");
        long size = best.optLong("size", 0);
        if (size > 64L * 1024L * 1024L) throw new IOException("安装包超过 64 MB 上限");
        byte[] bytes = Http.download(best.optString("browser_download_url", ""), token,
                64L * 1024L * 1024L);
        String pkg = PkgProbe.packageOfApk(PkgProbe.stream(bytes));
        if (pkg == null || pkg.isEmpty()) throw new IOException("读不出包名");
        return pkg;
    }

    private static List<StarCandidate> fetchApi(String firstPath, String token, int limit,
                                                Progress progress) throws Exception {
        int capped = Math.min(Math.max(limit, 1), MAX_LIMIT);
        List<StarCandidate> found = new ArrayList<>();
        int page = 1;
        boolean more = true;
        while (found.size() < capped && more) {
            String url = "https://api.github.com" + firstPath
                    + "?per_page=" + PAGE_SIZE + "&page=" + page;
            Http.Response response = Http.getResponse(url, token, "application/vnd.github+json");
            JSONArray array = new JSONArray(response.body);
            for (int i = 0; i < array.length() && found.size() < capped; i++) {
                StarCandidate candidate = toCandidate(array.optJSONObject(i));
                if (candidate != null) found.add(candidate);
            }
            more = response.hasNext && array.length() > 0;
            page++;
            if (progress != null) progress.onPage(found.size());
        }
        return found;
    }

    private static StarCandidate toCandidate(JSONObject repo) {
        if (repo == null) return null;
        String full = repo.optString("full_name", "");
        int slash = full.indexOf('/');
        if (slash <= 0) return null;
        StarCandidate candidate = new StarCandidate();
        candidate.owner = full.substring(0, slash);
        candidate.repo = full.substring(slash + 1);
        candidate.description = repo.optString("description", "");
        candidate.language = repo.optString("language", "");
        candidate.stars = repo.optInt("stargazers_count", 0);
        candidate.archived = repo.optBoolean("archived", false);
        candidate.fork = repo.optBoolean("fork", false);
        JSONArray topics = repo.optJSONArray("topics");
        if (topics != null) {
            for (int i = 0; i < topics.length(); i++) {
                String topic = topics.optString(i, "").trim();
                if (!topic.isEmpty()) candidate.topics.add(topic);
            }
        }
        StarClassifier.classify(candidate);
        return candidate;
    }

    private static List<StarCandidate> parseListPage(String html) {
        List<StarCandidate> items = new ArrayList<>();
        Matcher matcher = REPO_HREF.matcher(html);
        while (matcher.find()) {
            String href = matcher.group(1);
            String[] segments = repoPath(href);
            if (segments == null) continue;
            StarCandidate candidate = new StarCandidate();
            candidate.owner = segments[0];
            candidate.repo = segments[1];
            candidate.fromList = true;
            StarClassifier.classify(candidate);
            items.add(candidate);
        }
        return items;
    }

    private static String[] repoPath(String href) {
        String path = href;
        int scheme = path.indexOf("://");
        if (scheme >= 0) {
            int slash = path.indexOf('/', scheme + 3);
            if (slash < 0) return null;
            path = path.substring(slash);
        }
        if (!path.startsWith("/")) return null;
        String clean = path.substring(1);
        int cut = clean.indexOf('?');
        if (cut >= 0) clean = clean.substring(0, cut);
        cut = clean.indexOf('#');
        if (cut >= 0) clean = clean.substring(0, cut);
        String[] parts = clean.split("/");
        if (parts.length < 2) return null;
        String owner = parts[0];
        String repo = parts[1];
        if (RESERVED.contains(owner.toLowerCase(Locale.ROOT))) return null;
        if (!USERNAME.matcher(owner).matches()) return null;
        if (!repo.matches("[A-Za-z0-9_.-]+")) return null;
        if (repo.isEmpty()) return null;
        return new String[]{owner, repo};
    }

    static String normalizeUser(String input) {
        String raw = input == null ? "" : input.trim();
        if (raw.isEmpty()) return "";
        if (raw.startsWith("@")) raw = raw.substring(1);
        if (raw.contains("github.com")) {
            String rest = raw.substring(raw.indexOf("github.com") + "github.com".length());
            rest = rest.startsWith("/") ? rest.substring(1) : rest;
            int cut = rest.indexOf('?');
            if (cut >= 0) rest = rest.substring(0, cut);
            int slash = rest.indexOf('/');
            if (slash >= 0) rest = rest.substring(0, slash);
            raw = rest;
        }
        return USERNAME.matcher(raw).matches() ? raw : "";
    }

    static String normalizeListPath(String input) {
        String raw = input == null ? "" : input.trim();
        if (raw.isEmpty()) return "";
        int at = raw.indexOf("github.com");
        if (at >= 0) {
            raw = raw.substring(at + "github.com".length());
        }
        int cut = raw.indexOf('?');
        if (cut >= 0) raw = raw.substring(0, cut);
        if (!raw.startsWith("/")) raw = "/" + raw;
        String[] parts = raw.split("/");
        List<String> keep = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) keep.add(part);
        }
        if (keep.size() >= 4
                && "stars".equalsIgnoreCase(keep.get(0))
                && "lists".equalsIgnoreCase(keep.get(2))) {
            return "/stars/" + keep.get(1) + "/lists/" + keep.get(3);
        }
        if (keep.size() == 2 && "stars".equalsIgnoreCase(keep.get(0))) {
            return "/stars/" + keep.get(1) + "/lists";
        }
        return "";
    }
}
