package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;

/**
 * 一条「已经下好、还没装」的安装包。
 *
 * <p>原来这条记录只活在 {@link InstallFlow.Pending} 里：下载在后台跑完的那一刻，如果
 * Activity 已经因为内存压力被回收，回调拿到的是一个死掉的界面，确认框弹不出来，用户点通知
 * 回到 App 也只剩首页——几十兆的包躺在私有目录里没人再提。
 *
 * <p>所以落一份盘：谁、哪个包、什么时候下的。回前台时 {@code InstallFlow} 拿它补弹安装，
 * 超过一天或文件没了就自己作废。
 */
final class PendingStore {

    private static final String PREFS = "pending_install";
    private static final String KEY = "record";
    /** 一天的窗口：再久用户多半已经自己装了或不要了。 */
    private static final long MAX_AGE_MS = 24L * 60 * 60 * 1000;

    static final class Record {
        String path = "";
        String label = "";
        String itemId = "";
        String assetName = "";
        long savedAt = 0L;

        File file() {
            return path.isEmpty() ? null : new File(path);
        }

        boolean usable() {
            File f = file();
            return f != null && f.isFile() && f.length() > 0
                    && savedAt > 0 && System.currentTimeMillis() - savedAt < MAX_AGE_MS;
        }
    }

    private PendingStore() {
    }

    static void save(Context context, File file, String label, TrackedItem item,
                     TrackedItem.Asset asset) {
        if (context == null || file == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("path", file.getAbsolutePath());
            o.put("label", label == null ? "" : label);
            o.put("itemId", item == null ? "" : item.id);
            o.put("assetName", asset == null ? "" : asset.name);
            o.put("savedAt", System.currentTimeMillis());
            prefs(context).edit().putString(KEY, o.toString()).apply();
        } catch (Exception error) {
            Log.w("G-Update", "记录待安装失败", error);
        }
    }

    static Record load(Context context) {
        if (context == null) return null;
        String raw = prefs(context).getString(KEY, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Record record = new Record();
            record.path = o.optString("path", "");
            record.label = o.optString("label", "");
            record.itemId = o.optString("itemId", "");
            record.assetName = o.optString("assetName", "");
            record.savedAt = o.optLong("savedAt", 0L);
            return record;
        } catch (Exception broken) {
            clear(context);
            return null;
        }
    }

    /** 装起来了、用户不要了、或者文件没了，都从这里抹掉。 */
    static void clear(Context context) {
        if (context == null) return;
        prefs(context).edit().remove(KEY).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
