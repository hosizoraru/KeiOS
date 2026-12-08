package com.gupdate.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;

/**
 * One fixed notification id, one channel, four terminal states, and — on HyperOS with the Focus
 * protocol — the Super Island payload. The id/colour copy is inherited from the KeiOS shell this
 * app was carved out of; it is kept only so an in-place upgrade does not leave an orphan channel.
 */
final class GUpdateNotify {

    private static final int FIRST_ITEM_ID = 40001;

    static final String CHANNEL_ID = "github_refresh_channel_v2";
    /** Quiet channel for the foreground-service notification; never used for results. */
    static final String BUSY_CHANNEL_ID = "gupdate_busy_v1";
    static final int NOTIFICATION_ID = 38990;
    static final String ACTION_DISMISS = "com.gupdate.app.DISMISS_NOTIFICATION";

    private static final String COLOR_RUNNING = "#3B82F6";
    private static final String COLOR_SUCCESS = "#22C55E";
    private static final String COLOR_UPDATE = "#22C55E";
    private static final String COLOR_DANGER = "#E25B6A";
    private static final String COLOR_NEUTRAL = "#64748B";
    private static final String COLOR_TRACK = "#334155";
    private static final String MI_BUSINESS = "gupdate";

    private GUpdateNotify() {
    }

    /** Snapshot of one refresh, shaped like the original RefreshState. */
    static final class State {
        int current;
        int total;
        int preReleaseUpdates;
        int stableUpdates;
        int failed;
        boolean running;
        boolean cancelled;
        String scope = "";
        String scopeCompact = "";

        int updateCount() {
            return Math.max(0, preReleaseUpdates + stableUpdates);
        }
    }

    // ------------------------------------------------------------------ channel

    static void ensureChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notify_channel_name),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(R.string.notify_channel_desc));
        channel.setShowBadge(false);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
    }

    // ------------------------------------------------------------------ states

    /** 软件更新是否正在检测：Fork 页据此让出超级岛，两个进度才不互相顶掉。 */
    static volatile boolean running;

    /**
     * 这一轮是否还没在岛上展开过。{@code islandFirstFloat} 是「第一次出现时自动展开」，而每条
     * 仓库检查完都会推一次进度——每次都传 true 就成了「每次更新都展开」，用户上滑收起的小岛会被
     * 顶回大岛。所以只放行第一条。
     */
    private static volatile boolean startFloatPending = true;

    static void progress(Context context, State state) {
        state.running = true;
        running = true;
        post(context, state);
        startFloatPending = false;
    }

    /** 返回值是"这条结果真的落到通知栏/超级岛上了"，调用方据此决定还要不要 toast。 */
    static boolean completed(Context context, State state) {
        state.running = false;
        running = false;
        startFloatPending = true;
        return post(context, state);
    }

    static boolean failed(Context context, State state) {
        state.running = false;
        running = false;
        state.failed = Math.max(1, state.failed);
        startFloatPending = true;
        return post(context, state);
    }

    static boolean cancelled(Context context, State state) {
        state.running = false;
        running = false;
        state.cancelled = true;
        startFloatPending = true;
        return post(context, state);
    }

    /** One notification per repo that has a newer release, each deep-linking to its own row. */
    static void update(Context context, TrackedItem item, String installedVersion) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        ensureChannel(context);
        int id = itemNotificationId(context, item);
        Intent intent = openApp(context);
        intent.putExtra("focus_id", item.id);
        PendingIntent content = PendingIntent.getActivity(context, id, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String latest = item.effectiveTag();
        String text = installedVersion == null || installedVersion.isEmpty()
                ? "发现新版本 " + latest
                : "已安装 " + installedVersion + "  →  可更新到 " + latest;
        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(item.displayName() + " · " + latest)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(content)
                .setAutoCancel(true)
                .setGroup("gupdate_items")
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .setColorized(true)
                .setColor(parseColor(COLOR_UPDATE));
        try {
            manager.notify(id, builder.build());
        } catch (SecurityException ignored) {
        }
    }

    /**
     * Notification ids used to be {@code 39000 + hash % 400}, which collides: with 50 tracked repos
     * two of them share an id about 95% of the time, and the second notification overwrites the
     * first. Allocate once per repo, keep the mapping on disk, never reuse a number.
     */
    static int itemNotificationId(Context context, TrackedItem item) {
        String key = item.id;
        if (key == null || key.isEmpty()) key = item.owner + "/" + item.repo;
        android.content.SharedPreferences prefs =
                context.getSharedPreferences("notify_ids", Context.MODE_PRIVATE);
        org.json.JSONObject map;
        try {
            map = new org.json.JSONObject(prefs.getString("map", "{}"));
        } catch (Exception broken) {
            map = new org.json.JSONObject();
        }
        int existing = map.optInt(key, 0);
        if (existing >= FIRST_ITEM_ID) return existing;
        int next = prefs.getInt("next", FIRST_ITEM_ID);
        if (next < FIRST_ITEM_ID || next > 49999) next = FIRST_ITEM_ID;
        try {
            map.put(key, next);
        } catch (Exception ignored) {
            return next;
        }
        prefs.edit().putString("map", map.toString()).putInt("next", next + 1).apply();
        return next;
    }

    static void cancel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(NOTIFICATION_ID);
    }

    // ------------------------------------------------------------------ build

    private static boolean post(Context context, State state) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        ensureChannel(context);

        boolean island = Settings.load(context).superIsland
                && canUseSuperIsland(context);
        String title = island ? miTitle(context, state) : title(context, state);
        String content = island ? miContent(context, state) : content(context, state);
        String accent = accent(state);
        int percent = percent(state);

        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(openIntent(context))
                .setCategory(Notification.CATEGORY_STATUS)
                .setPriority(Notification.PRIORITY_MAX)
                .setOngoing(state.running)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .setDeleteIntent(dismissIntent(context))
                .setShowWhen(!state.running);

        if (state.running) {
            builder.setProgress(100, percent, false);
            builder.setSubText(percent + "%");
        } else {
            builder.setColorized(true);
            builder.setColor(parseColor(accent));
            builder.setStyle(new Notification.BigTextStyle().bigText(content));
        }

        if (island) {
            Bundle extras = islandExtras(context, state, title, content, accent);
            if (extras != null) builder.addExtras(extras);
        }

        try {
            manager.notify(NOTIFICATION_ID, builder.build());
            return true;
        } catch (SecurityException ignored) {
            // notification permission revoked between the check and the post
            return false;
        }
    }

    /**
     * The foreground-service notification. Deliberately quiet and on its own low-importance
     * channel: it exists to keep the process schedulable while a refresh runs, not to announce
     * anything. It is removed the moment the run ends, so nothing lingers in the shade.
     */
    static android.app.Notification busy(Context context, int total) {
        return busy(context, null, total);
    }

    static android.app.Notification busy(Context context, String label, int total) {
        ensureBusyChannel(context);
        String who = label == null || label.trim().isEmpty() ? "G-Update" : label.trim();
        String text = total > 0
                ? "共 " + total + " 项，结束后自动释放"
                : "结束后自动释放";
        android.app.Notification.Builder builder =
                new android.app.Notification.Builder(context, BUSY_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_refresh)
                        .setContentTitle(who + " 后台检测中")
                        .setContentText(text)
                        .setContentIntent(openIntent(context))
                        .setOngoing(true)
                        .setShowWhen(false)
                        .setSound(null)
                        .setCategory(android.app.Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(
                    android.app.Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return builder.build();
    }

    private static void ensureBusyChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (manager.getNotificationChannel(BUSY_CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                BUSY_CHANNEL_ID,
                "后台检测",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("检测更新期间保持运行，结束后自动消失");
        channel.setShowBadge(false);
        channel.enableVibration(false);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }

    private static Intent openApp(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return intent;
    }

    private static PendingIntent openIntent(Context context) {
        return PendingIntent.getActivity(context, 0, openApp(context),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent dismissIntent(Context context) {
        Intent intent = new Intent(context, GUpdateNotifyReceiver.class);
        intent.setAction(ACTION_DISMISS);
        return PendingIntent.getBroadcast(context, 1, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ------------------------------------------------------------------ copy

    private static String title(Context context, State state) {
        if (state.running) return context.getString(R.string.notify_title_running);
        if (state.cancelled) return context.getString(R.string.notify_title_cancelled);
        if (state.failed > 0 && state.current < state.total) {
            return context.getString(R.string.notify_title_failed);
        }
        if (state.failed > 0) return context.getString(R.string.notify_title_partial);
        return context.getString(R.string.notify_title_completed);
    }

    private static String content(Context context, State state) {
        String body = state.failed > 0
                ? context.getString(R.string.notify_content_failed,
                state.current, state.total, state.preReleaseUpdates, state.stableUpdates,
                state.failed)
                : context.getString(R.string.notify_content,
                state.current, state.total, state.preReleaseUpdates, state.stableUpdates);
        return context.getString(R.string.notify_content_scoped, state.scope, body);
    }

    private static String miTitle(Context context, State state) {
        if (state.running) return context.getString(R.string.notify_mi_title_running);
        if (state.cancelled) return context.getString(R.string.notify_mi_title_cancelled);
        if (state.failed > 0 && state.current < state.total) {
            return context.getString(R.string.notify_mi_title_failed);
        }
        if (state.failed > 0) return context.getString(R.string.notify_mi_title_partial);
        return context.getString(R.string.notify_mi_title_completed);
    }

    private static String miContent(Context context, State state) {
        String fraction = state.current + "/" + state.total;
        String scope = state.scopeCompact;
        if (state.failed > 0 && state.updateCount() > 0) {
            return context.getString(R.string.notify_mi_content_both,
                    scope, fraction, state.updateCount(), state.failed);
        }
        if (state.failed > 0) {
            return context.getString(R.string.notify_mi_content_failed,
                    scope, fraction, state.failed);
        }
        if (state.updateCount() > 0) {
            return context.getString(R.string.notify_mi_content_update,
                    scope, fraction, state.updateCount());
        }
        return context.getString(R.string.notify_mi_content_base, scope, fraction);
    }

    private static String statusLabel(Context context, State state) {
        if (state.running) return context.getString(R.string.notify_label_running);
        if (state.cancelled) return context.getString(R.string.notify_label_cancelled);
        if (state.failed > 0) {
            return context.getString(R.string.notify_label_failed, state.failed);
        }
        if (state.updateCount() > 0) {
            return context.getString(R.string.notify_label_updates, state.updateCount());
        }
        return context.getString(R.string.notify_label_completed);
    }

    private static String accent(State state) {
        if (state.running) return COLOR_RUNNING;
        if (state.cancelled) return COLOR_NEUTRAL;
        if (state.failed > 0) return COLOR_DANGER;
        if (state.updateCount() > 0) return COLOR_UPDATE;
        return COLOR_SUCCESS;
    }

    private static int percent(State state) {
        int total = Math.max(1, state.total);
        int current = Math.max(0, Math.min(state.current, total));
        if (state.running) {
            // Keeps the ring off the extremes while work is in flight, same as the original.
            int raw = (int) (current * 100L / total);
            return Math.max(6, Math.min(96, raw));
        }
        return current * 100 / total;
    }

    // ------------------------------------------------------------------ super island

    /** True only when the device can actually render a Focus/Island payload. */
    static boolean canUseSuperIsland(Context context) {
        if (!isHyperOs()) return false;
        if (focusProtocolVersion(context) < 3) return false;
        if (Settings.load(context).islandBypass) return true;
        return supportsIslandFeature() && hasFocusPermission(context);
    }

    /** Human-readable capability line for the settings row. */
    static String capabilitySummary(Context context) {
        String version = getProp("ro.mi.os.version.name", "");
        String protocol = String.valueOf(focusProtocolVersion(context));
        StringBuilder sb = new StringBuilder();
        sb.append(version.isEmpty() ? "非 HyperOS" : "HyperOS " + version);
        sb.append(" · 协议 v").append(protocol);
        sb.append(supportsIslandFeature() ? " · 支持超级岛" : " · 无超级岛特性");
        sb.append(hasFocusPermission(context) ? " · 已授权焦点通知" : " · 未授权焦点通知");
        return sb.toString();
    }

    static boolean isHyperOs() {
        return getProp("ro.mi.os.version.name", "").startsWith("OS");
    }

    static int focusProtocolVersion(Context context) {
        try {
            return android.provider.Settings.System.getInt(context.getContentResolver(),
                    "notification_focus_protocol", 0);
        } catch (Exception error) {
            return 0;
        }
    }

    static boolean supportsIslandFeature() {
        String value = getProp("persist.sys.feature.island", "false").trim().toLowerCase();
        return "1".equals(value) || "y".equals(value) || "yes".equals(value)
                || "true".equals(value) || "on".equals(value);
    }

    static boolean hasFocusPermission(Context context) {
        try {
            Bundle extras = new Bundle();
            extras.putString("package", context.getPackageName());
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://miui.statusbar.notification.public"),
                    "canShowFocus", null, extras);
            return result != null && result.getBoolean("canShowFocus", false);
        } catch (Exception error) {
            return false;
        }
    }

    private static String getProp(String key, String fallback) {
        try {
            Class<?> type = Class.forName("android.os.SystemProperties");
            Method get = type.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, fallback);
            return value == null ? fallback : value.toString();
        } catch (Exception error) {
            return fallback;
        }
    }

    /**
     * Builds the Focus V3 bundle: {@code miui.focus.param} JSON plus the picture and action
     * bundles its keys point at. Structure mirrors MiFocusNotificationTemplate for a refresh.
     */
    private static Bundle islandExtras(Context context, State state, String title, String content,
                                       String accent) {
        try {
            Settings settings = Settings.load(context);
            Icon display = Icon.createWithResource(context, R.mipmap.ic_launcher);
            Icon small = Icon.createWithResource(context, R.drawable.ic_check);

            Bundle pictures = new Bundle();
            pictures.putParcelable("key_logo_display", display);
            pictures.putParcelable("key_logo_light", small);
            pictures.putParcelable("key_logo_dark", small);

            Notification.Action open = new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_check),
                    context.getString(R.string.notify_open), openIntent(context)).build();
            Notification.Action ack = new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_check),
                    context.getString(R.string.notify_ack), dismissIntent(context)).build();
            Bundle actions = new Bundle();
            actions.putParcelable("key_action_open", open);
            actions.putParcelable("key_action_ack", ack);

            JSONObject param = new JSONObject();
            param.put("protocol", 1);
            param.put("updatable", true);
            // 文档口径：enableFloat 是「通知更新时是否自动展开」，islandFirstFloat 是「第一次出现时
            // 是否展开」。原来两者都绑在 firstFloat 上，于是每条仓库跑完都把用户收起的岛顶开一次。
            // 现在进度期间永不自动展开，只有本轮第一条和结束那下各展一次。
            param.put("enableFloat", state.running ? false : settings.finishFloat());
            param.put("islandFirstFloat", state.running
                    ? (settings.firstFloat() && startFloatPending)
                    : settings.finishFloat());
            param.put("timeout", state.running ? 6 : 1);
            param.put("business", MI_BUSINESS);
            param.put("notifyId", String.valueOf(NOTIFICATION_ID));
            param.put("orderId", "github_refresh");
            param.put("isShowNotification", true);
            param.put("ticker", title);
            param.put("tickerPic", "key_logo_light");
            param.put("tickerPicDark", "key_logo_dark");
            param.put("outEffectSrc", "outer_glow");

            int progress = percent(state);
            JSONObject islandPic = new JSONObject();
            islandPic.put("type", 1);
            islandPic.put("pic", "key_logo_display");

            JSONObject ring = new JSONObject();
            ring.put("progress", progress);
            ring.put("isCCW", true);
            ring.put("colorReach", accent);
            ring.put("colorUnReach", COLOR_TRACK);

            JSONObject big = new JSONObject();
            JSONObject left = new JSONObject();
            left.put("type", 1);
            left.put("picInfo", islandPic);
            big.put("imageTextInfoLeft", left);

            if (state.running) {
                JSONObject text = new JSONObject();
                text.put("title", state.current + "/" + state.total);
                text.put("showHighlightColor", true);
                text.put("narrowFont", true);
                JSONObject progressText = new JSONObject();
                progressText.put("progressInfo", ring);
                progressText.put("textInfo", text);
                big.put("progressTextInfo", progressText);
            } else {
                JSONObject text = new JSONObject();
                text.put("title", statusLabel(context, state));
                text.put("showHighlightColor", true);
                text.put("narrowFont", true);
                JSONObject right = new JSONObject();
                right.put("type", 3);
                right.put("textInfo", text);
                big.put("imageTextInfoRight", right);
            }

            JSONObject smallArea = new JSONObject();
            if (state.running) {
                JSONObject combine = new JSONObject();
                combine.put("picInfo", islandPic);
                combine.put("progressInfo", ring);
                smallArea.put("combinePicInfo", combine);
            } else {
                smallArea.put("picInfo", islandPic);
            }

            JSONObject island = new JSONObject();
            island.put("islandProperty", 1);
            island.put("highlightColor", accent);
            island.put("business", MI_BUSINESS);
            island.put("bigIslandArea", big);
            island.put("smallIslandArea", smallArea);
            param.put("param_island", island);

            JSONObject baseInfo = new JSONObject();
            baseInfo.put("type", 2);
            baseInfo.put("title", title);
            baseInfo.put("content", content);
            baseInfo.put("specialTitle", statusLabel(context, state));
            baseInfo.put("colorTitle", accent);
            baseInfo.put("colorTitleDark", accent);
            baseInfo.put("colorSpecialTitle", "#FFFFFF");
            baseInfo.put("colorSpecialTitleDark", "#FFFFFF");
            baseInfo.put("colorSpecialBg", accent);
            baseInfo.put("colorContent", "#FFFFFF");
            baseInfo.put("colorContentDark", "#CBD5E1");
            param.put("baseInfo", baseInfo);

            if (state.running) {
                JSONObject expandedProgress = new JSONObject();
                expandedProgress.put("progress", progress);
                expandedProgress.put("isCCW", true);
                expandedProgress.put("colorProgress", accent);
                expandedProgress.put("colorProgressEnd", accent);
                param.put("progressInfo", expandedProgress);
            }

            JSONObject picInfo = new JSONObject();
            picInfo.put("type", 1);
            picInfo.put("pic", "key_logo_display");
            picInfo.put("picDark", "key_logo_display");
            param.put("picInfo", picInfo);

            if (!state.running) {
                JSONArray buttons = new JSONArray();
                buttons.put(actionJson("key_action_open", context.getString(R.string.notify_open)));
                buttons.put(actionJson("key_action_ack", context.getString(R.string.notify_ack)));
                param.put("textButton", buttons);
            }

            Bundle extras = new Bundle();
            extras.putString("miui.focus.param",
                    new JSONObject().put("param_v2", param).toString());
            extras.putBundle("miui.focus.pics", pictures);
            extras.putBundle("miui.focus.actions", actions);
            return extras;
        } catch (Exception error) {
            return null;
        }
    }

    private static JSONObject actionJson(String key, String title) throws Exception {
        JSONObject action = new JSONObject();
        action.put("type", 2);
        action.put("action", key);
        action.put("actionTitle", title);
        action.put("clickWithCollapse", true);
        return action;
    }

    static int parseColor(String color) {
        return android.graphics.Color.parseColor(color);
    }
}