package com.gupdate.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * ETag + body cache for the releases endpoint. GitHub answers 304 when nothing changed and does
 * not charge the rate limit for it, so a repeat check costs nothing. Bodies are capped and kept in
 * one small JSON file, because without the body a 304 would leave us with nothing to parse.
 */
final class HttpCache {

    private static final String FILE = "release_cache.json";
    private static final int MAX_BODY = 96 * 1024;
    /**
     * 全部 body 加起来的上限。一条 releases 实测约 59 KB，三十条约 1.8 MB；留三倍余量给更多仓库。
     * 超过就按最后写入时间丢最旧的——丢掉的条目下一轮会走一次 200 重新取，正确性不受影响。
     */
    private static final long MAX_TOTAL = 6L * 1024L * 1024L;

    private static JSONObject root;
    private static boolean dirty;

    private HttpCache() {
    }

    private static synchronized void load(Context context) {
        if (root != null) return;
        root = new JSONObject();
        try {
            File file = new File(context.getFilesDir(), FILE);
            if (file.exists() && file.length() < 4L * 1024L * 1024L) {
                root = new JSONObject(new String(Files.readAllBytes(file.toPath()),
                        StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            root = new JSONObject();
        }
    }

    static synchronized String etag(Context context, String key) {
        load(context);
        JSONObject entry = root.optJSONObject(key);
        return entry == null ? "" : entry.optString("etag", "");
    }

    static synchronized String body(Context context, String key) {
        load(context);
        JSONObject entry = root.optJSONObject(key);
        return entry == null ? "" : entry.optString("body", "");
    }

    static synchronized void put(Context context, String key, String etag, String body) {
        load(context);
        if (etag == null || etag.isEmpty() || body == null || body.isEmpty()) return;
        // Never store a truncated body: a half JSON would be "cached", then every later 304 would
        // hand the parser a broken document and that entry could never recover.
        if (body.length() > MAX_BODY) return;
        try {
            JSONObject entry = new JSONObject();
            entry.put("etag", etag);
            entry.put("body", body);
            entry.put("at", System.currentTimeMillis());
            root.put(key, entry);
            dirty = true;
        } catch (Exception error) {
            Crash.note(context, "缓存条目写入失败：" + error);
        }
    }

    /** Drops one entry, used when its cached body turned out to be unparsable. */
    static synchronized void remove(Context context, String key) {
        load(context);
        if (root.remove(key) != null) dirty = true;
    }

    // ------------------------------------------------------------ releases.atom

    private static final String ATOM_PREFIX = "atom:";

    /**
     * atom feed 的 ETag，连同它那次报道的最新条目。分开存是因为这里只需要几个短字段：
     * 21 KB 的 XML 存下来没必要，304 时把 tag / 链接 / 日期还回去就够。
     *
     * @return {etag, tag, url, date}；没有记录时 null
     */
    static synchronized String[] atomState(Context context, String key) {
        load(context);
        JSONObject entry = root.optJSONObject(ATOM_PREFIX + key);
        if (entry == null) return null;
        return new String[]{entry.optString("etag", ""), entry.optString("tag", ""),
                entry.optString("url", ""), entry.optString("date", "")};
    }

    static synchronized void putAtomState(Context context, String key, String etag, String tag,
                                          String url, String date) {
        if (etag == null || etag.isEmpty() || tag == null || tag.isEmpty()) return;
        load(context);
        try {
            JSONObject entry = new JSONObject();
            entry.put("etag", etag);
            entry.put("tag", tag);
            entry.put("url", url == null ? "" : url);
            entry.put("date", date == null ? "" : date);
            root.put(ATOM_PREFIX + key, entry);
            dirty = true;
        } catch (Exception error) {
            Crash.note(context, "atom 缓存写入失败：" + error);
        }
    }

    /**
     * 一次检测只写一次盘。原先每个仓库一取到响应就整份重写，而这份文件是全部仓库的缓存合在
     * 一起的，三十条就写三十遍；写的时候还占着类锁，其余五个线程连 {@link #etag} 都调不了，
     * 于是并行检测被拖成了一轮一轮的串行。现在 put/remove 只把 dirty 立起来，
     * 由 {@link #flush} 在整轮跑完时统一落盘，串行化点就此消失。
     */
    static void flush(Context context) {
        String json;
        synchronized (HttpCache.class) {
            load(context);
            if (!dirty || root == null) return;
            trimOldest();
            json = root.toString();
            dirty = false;
        }
        // 文件写在锁外：其余线程照常读缓存、照常发请求，不必等这块磁盘。
        write(context, json);
    }

    /**
     * 缓存文件是全部仓库合在一起的一份 JSON，条目只增不减会一路涨到几 MB、每轮落盘都变慢。
     * 这里在写盘前按体积兜一次底，超了就从最久没更新的开始丢。
     */
    private static void trimOldest() {
        long total = 0;
        final java.util.List<String> keys = new java.util.ArrayList<>();
        java.util.Iterator<String> it = root.keys();
        while (it.hasNext()) {
            String key = it.next();
            if (key.startsWith(ATOM_PREFIX)) continue;
            JSONObject entry = root.optJSONObject(key);
            if (entry == null) continue;
            total += entry.optString("body", "").length();
            keys.add(key);
        }
        if (total <= MAX_TOTAL) return;
        java.util.Collections.sort(keys, new java.util.Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                JSONObject ea = root.optJSONObject(a);
                JSONObject eb = root.optJSONObject(b);
                long ta = ea == null ? 0 : ea.optLong("at");
                long tb = eb == null ? 0 : eb.optLong("at");
                return ta == tb ? 0 : (ta < tb ? -1 : 1);
            }
        });
        for (String key : keys) {
            if (total <= MAX_TOTAL) break;
            JSONObject entry = root.optJSONObject(key);
            total -= entry == null ? 0 : entry.optString("body", "").length();
            root.remove(key);
        }
    }

    /** 设置页显示「缓存 xx」用：直接报文件体积，不解析 JSON。 */
    static synchronized long size(Context context) {
        try {
            File file = new File(context.getFilesDir(), FILE);
            return file.exists() ? file.length() : 0L;
        } catch (Throwable error) {
            return 0L;
        }
    }

    /** 手动清理：把内存里的副本和磁盘文件一起丢掉，下一轮全部走 200 重取。 */
    static synchronized void clear(Context context) {
        root = new JSONObject();
        dirty = false;
        try {
            File file = new File(context.getFilesDir(), FILE);
            if (file.exists()) file.delete();
            File temp = new File(context.getFilesDir(), FILE + ".tmp");
            if (temp.exists()) temp.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void write(Context context, String json) {
        File target = new File(context.getFilesDir(), FILE);
        File temp = new File(context.getFilesDir(), FILE + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(json.getBytes(StandardCharsets.UTF_8));
                out.flush();
            } finally {
                out.close();
            }
            if (target.exists() && !target.delete()) return;
            if (!temp.renameTo(target)) temp.delete();
        } catch (Exception ignored) {
            temp.delete();
        }
    }
}
