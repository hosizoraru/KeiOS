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
            root.put(key, entry);
            dirty = true;
        } catch (Exception error) {
            Crash.note(context, "缓存条目写入失败：" + error);
        }
    }

    /** Drops one entry, used when its cached body turned out to be unparsable. */
    static synchronized void remove(Context context, String key) {
        load(context);
        if (root.remove(key) != null) {
            dirty = true;
            save(context);
        }
    }

    static synchronized void clear(Context context) {
        load(context);
        root = new JSONObject();
        dirty = true;
        save(context);
    }

    static synchronized void save(Context context) {
        if (!dirty || root == null) return;
        dirty = false;
        File target = new File(context.getFilesDir(), FILE);
        File temp = new File(context.getFilesDir(), FILE + ".tmp");
        try {
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(bytes);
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
