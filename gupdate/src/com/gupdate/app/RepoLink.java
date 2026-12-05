package com.gupdate.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns whatever the user pasted into a target this app can act on.
 *
 * Real input is never clean. People paste the page they happen to be looking at: a release page, a
 * file inside the repo, an ssh clone command, a link with "?tab=readme-ov-file" glued on, or a
 * link forwarded through a chat app that added a trailing full stop. All of those point at the same
 * repository, so the rule here is to accept the mess, find owner/repo, and only reject when there
 * is genuinely nothing to act on.
 *
 * Kept dependency-free on purpose: this is the one piece of parsing worth unit-testing on a plain
 * JVM, and it does not need a Context.
 */
final class RepoLink {

    static final int NONE = 0;
    /** A single repository: owner/repo. */
    static final int REPO = 1;
    /** A user or org page: their public stars can be imported. */
    static final int USER = 2;
    /** A star list page: github.com/stars/owner/lists/slug. */
    static final int LIST = 3;

    /** Paths that exist under github.com but are not users. */
    private static final String[] RESERVED = {
            "www", "features", "topics", "marketplace", "explore", "login", "join", "pricing",
            "settings", "notifications", "sponsors", "about", "site", "security", "enterprise",
            "collections", "trending", "new", "organizations", "account", "apps", "codespaces",
            "readme", "events", "dashboard", "search", "starred",
    };

    final int kind;
    final String owner;
    final String repo;
    /** For LIST: the list slug; for USER: owner. Empty otherwise. */
    final String listId;
    /** What the input was understood as, phrased for the UI. */
    final String hint;

    private RepoLink(int kind, String owner, String repo, String listId, String hint) {
        this.kind = kind;
        this.owner = owner;
        this.repo = repo;
        this.listId = listId;
        this.hint = hint;
    }

    static RepoLink none() {
        return new RepoLink(NONE, "", "", "", "无法识别，粘贴仓库、用户主页或星标列表链接");
    }

    boolean isRepo() {
        return kind == REPO;
    }

    /** owner/repo, or the owner alone for a user page. */
    String key() {
        if (kind == REPO) return (owner + "/" + repo).toLowerCase(Locale.ROOT);
        if (kind == USER) return owner.toLowerCase(Locale.ROOT);
        return "";
    }

    String repoUrl() {
        return "https://github.com/" + owner + "/" + repo;
    }

    static RepoLink parse(String raw) {
        String text = clean(raw);
        if (text.isEmpty()) return none();

        // git@github.com:owner/repo.git and ssh://git@github.com/owner/repo both mean the same
        // thing; the colon form is not a URL, so it is rewritten before anything else looks at it.
        String lower = text.toLowerCase(Locale.ROOT);
        int at = lower.indexOf("git@github.com");
        if (at >= 0) {
            text = text.substring(at + "git@github.com".length());
            if (text.startsWith(":")) text = "/" + text.substring(1);
        }
        lower = text.toLowerCase(Locale.ROOT);
        int host = lower.indexOf("github.com");
        if (host > 0 && lower.charAt(host - 1) == '.') {
            // gist.github.com / raw.github.com are not repo pages, even though the hostname ends
            // the same way. Only the bare host and www are worth reading a path from.
            int labelStart = host - 1;
            while (labelStart > 0 && Character.isLetterOrDigit(lower.charAt(labelStart - 1))) {
                labelStart--;
            }
            String label = lower.substring(labelStart, host - 1);
            if (!label.equals("www")) return none();
            host = labelStart;
        }
        if (host >= 0) {
            text = text.substring(host + "github.com".length());
            if (text.startsWith(":") || text.startsWith("/")) text = text.substring(1);
        } else if (lower.contains("://")) {
            // Some other host. Nothing here can resolve it.
            return none();
        }

        text = cutQuery(text);
        if (text.startsWith("http:") || text.startsWith("https:")) {
            // "github.com/x" without scheme is the common paste; anything else left is noise.
            text = text.substring(text.indexOf("//") + 2);
        }
        List<String> segments = segments(text);
        if (segments.isEmpty()) return none();

        String first = segments.get(0);
        if (equal(first, "users") || equal(first, "orgs")) {
            segments = segments.subList(1, segments.size());
            if (segments.isEmpty()) return none();
            first = segments.get(0);
        }
        if (equal(first, "stars") && segments.size() >= 4 && equal(segments.get(2), "lists")) {
            String owner = validOwner(segments.get(1)) ? segments.get(1) : "";
            String slug = slug(segments.get(3));
            if (!owner.isEmpty() && !slug.isEmpty()) {
                return new RepoLink(LIST, owner, "", slug,
                        "星标列表 " + owner + " / " + slug + " · 可导入其中的公开仓库");
            }
            return none();
        }
        if (isReserved(first)) return none();

        if (segments.size() == 1) {
            if (!validOwner(first)) return none();
            return new RepoLink(USER, first, "", "",
                    "用户 " + first + " · 可导入他的公开 stars");
        }

        String owner = segments.get(0);
        String repo = stripGit(segments.get(1));
        if (!validOwner(owner) || !validRepo(repo)) return none();
        return new RepoLink(REPO, owner, repo, "", "仓库 " + owner + "/" + repo);
    }

    /** Removes the invisible characters chat apps like to prepend, plus wrapping punctuation. */
    private static String clean(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\u200B' || ch == '\u200C' || ch == '\u200D' || ch == '\uFEFF'
                    || ch == '\u00A0' || ch == '\n' || ch == '\r' || ch == '\t') {
                continue;
            }
            out.append(ch);
        }
        String text = out.toString().trim();
        // Chinese input and some keyboards produce full-width punctuation around pasted links.
        text = text.replace('：', ':').replace('／', '/').replace('＠', '@');
        while (text.length() > 0 && ".,;)]}>'\"、。，）】」』".indexOf(text.charAt(text.length() - 1)) >= 0) {
            text = text.substring(0, text.length() - 1);
        }
        while (text.length() > 0 && "([{<（【「『".indexOf(text.charAt(0)) >= 0) {
            text = text.substring(1);
        }
        return text.trim();
    }

    private static String cutQuery(String text) {
        int q = text.indexOf('?');
        if (q >= 0) text = text.substring(0, q);
        int h = text.indexOf('#');
        if (h >= 0) text = text.substring(0, h);
        return text;
    }

    private static List<String> segments(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '/' || ch == '\\') {
                if (buffer.length() > 0) {
                    out.add(buffer.toString());
                    buffer.setLength(0);
                }
            } else {
                buffer.append(ch);
            }
        }
        if (buffer.length() > 0) out.add(buffer.toString());
        return out;
    }

    private static String stripGit(String repo) {
        String value = repo;
        if (value.toLowerCase(Locale.ROOT).endsWith(".git")) {
            value = value.substring(0, value.length() - 4);
        }
        return value;
    }

    private static String slug(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_';
            if (ok) out.append(ch);
        }
        return out.toString();
    }

    private static boolean equal(String left, String right) {
        return left != null && left.equalsIgnoreCase(right);
    }

    private static boolean isReserved(String value) {
        for (String word : RESERVED) {
            if (equal(value, word)) return true;
        }
        return false;
    }

    /** GitHub allows letters, digits and single hyphens, up to 39 characters. */
    private static boolean validOwner(String value) {
        if (value == null || value.isEmpty() || value.length() > 39) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '-';
            if (!ok) return false;
        }
        return value.charAt(0) != '-' && value.charAt(value.length() - 1) != '-';
    }

    /** Repositories additionally allow dots and underscores. */
    private static boolean validRepo(String value) {
        if (value == null || value.isEmpty() || value.length() > 100) return false;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.';
            if (!ok) return false;
        }
        return !value.equals(".") && !value.equals("..");
    }
}