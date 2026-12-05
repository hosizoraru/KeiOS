package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

final class TrackStore {

    private static final String PREFS = "kei_update";
    private static final String KEY_ITEMS = "items";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_HISTORY = "history";

    private TrackStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<TrackedItem> load(Context context) {
        List<TrackedItem> items = new ArrayList<>();
        String raw = prefs(context).getString(KEY_ITEMS, "");
        if (raw == null || raw.isEmpty()) {
            return items;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                items.add(TrackedItem.fromJson(array.getJSONObject(i)));
            }
        } catch (Exception error) {
            // A corrupted blob must not block startup; the next save rewrites it.
            Crash.note(context, "跟踪列表读取失败，按空列表继续：" + error);
        }
        return items;
    }

    static void save(Context context, List<TrackedItem> items) {
        JSONArray array = new JSONArray();
        for (TrackedItem item : items) {
            try {
                array.put(item.toJson());
            } catch (Exception error) {
                Crash.note(context, "条目序列化失败，已跳过：" + error);
            }
        }
        prefs(context).edit().putString(KEY_ITEMS, array.toString()).apply();
    }

    static long lastCheckedAt(Context context) {
        return prefs(context).getLong(KEY_LAST_CHECK, 0L);
    }

    static void setLastCheckedAt(Context context, long value) {
        prefs(context).edit().putLong(KEY_LAST_CHECK, value).apply();
    }

    /** Newest first, at most {@code limit} records, each "timestamp|ok|failed". */
    static List<String> history(Context context) {
        List<String> out = new ArrayList<>();
        String raw = prefs(context).getString(KEY_HISTORY, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            if (!line.trim().isEmpty()) out.add(line);
        }
        return out;
    }

    static void addHistory(Context context, String record, int limit) {
        List<String> existing = history(context);
        StringBuilder sb = new StringBuilder(record);
        for (int i = 0; i < existing.size() && i < limit - 1; i++) {
            sb.append('\n').append(existing.get(i));
        }
        prefs(context).edit().putString(KEY_HISTORY, sb.toString()).apply();
    }

    static String token(Context context) {
        String value = prefs(context).getString(KEY_TOKEN, "");
        return value == null ? "" : value.trim();
    }

    static void setToken(Context context, String token) {
        prefs(context).edit().putString(KEY_TOKEN, token == null ? "" : token.trim()).apply();
    }
}