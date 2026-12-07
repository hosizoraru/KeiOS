package com.gupdate.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/**
 * One place that knows where the app keeps its data.
 *
 * <p>The file used to be called {@code kei_update}, a leftover from the KeiOS shell this app was
 * carved out of. New installs write {@code gupdate}; existing installs are migrated once, on the
 * first access, by copying every key over so a user never loses their list or settings on upgrade.
 */
final class Prefs {

    /** Current file. */
    static final String NAME = "gupdate";
    /** Read-only source of the one-time migration; never written again. */
    private static final String LEGACY = "kei_update";

    private static boolean migrated;

    private Prefs() {
    }

    static SharedPreferences app(Context context) {
        migrate(context);
        return context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** Copies the legacy file once. Safe to call from any thread; the copy is idempotent. */
    @SuppressWarnings("unchecked")
    private static synchronized void migrate(Context context) {
        if (migrated) return;
        try {
            SharedPreferences target = context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
            if (target.getAll().isEmpty()) {
                SharedPreferences legacy = context.getSharedPreferences(LEGACY,
                        Context.MODE_PRIVATE);
                Map<String, ?> all = legacy.getAll();
                if (!all.isEmpty()) {
                    SharedPreferences.Editor edit = target.edit();
                    for (Map.Entry<String, ?> entry : all.entrySet()) {
                        String key = entry.getKey();
                        Object value = entry.getValue();
                        if (value instanceof String) {
                            edit.putString(key, (String) value);
                        } else if (value instanceof Boolean) {
                            edit.putBoolean(key, (Boolean) value);
                        } else if (value instanceof Integer) {
                            edit.putInt(key, (Integer) value);
                        } else if (value instanceof Long) {
                            edit.putLong(key, (Long) value);
                        } else if (value instanceof Float) {
                            edit.putFloat(key, (Float) value);
                        } else if (value instanceof java.util.Set) {
                            //noinspection unchecked
                            edit.putStringSet(key, (java.util.Set<String>) value);
                        }
                    }
                    edit.commit();
                    Crash.note(context, "偏好从 " + LEGACY + " 迁移到 " + NAME + "：" + all.size() + " 项");
                }
            }
            migrated = true;
        } catch (Throwable error) {
            // A failed migration must not block startup; the app simply starts with the defaults.
            Crash.note(context, "偏好迁移失败：" + error);
            migrated = true;
        }
    }
}