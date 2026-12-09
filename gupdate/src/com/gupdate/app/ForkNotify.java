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
 * Fork 跟进页的提醒：一个固定 id、一个渠道。检测时是带进度环的常驻通知，
 * HyperOS 上同一份载荷直接渲染成超级岛；检测结束后原地变成结果态。
 *
 * 判定链和载荷结构照抄 GUpdateNotify（协议版本读 Settings.System、特性位读
 * persist.sys.feature.island、权限只做展示不二次拦截），所以两个页面里
 * 任意一个能出岛，另一个也一定出得来。
 */
final class ForkNotify {

    static final String CHANNEL_ID = "fork_progress_v1";
    static final int NOTIFICATION_ID = 42010;
    static final String ACTION_ACK = "com.gupdate.app.FORK_ACK";

    private static final String COLOR_RUNNING = "#3B82F6";
    private static final String COLOR_DONE = "#22C55E";
    private static final String COLOR_UPDATE = "#F59E0B";
    private static final String COLOR_DANGER = "#E25B6A";
    private static final String COLOR_TRACK = "#334155";
    private static final String BUSINESS = "forkhub";

    private ForkNotify() {
    }

    /**
     * 这一轮检测是否还没在岛上展开过。焦点通知的 {@code islandFirstFloat} 意思是「第一次出现时
     * 自动展开」，而每条仓库检查完都会更新一次通知——如果每次都传 true，系统就把每次更新都当成
     * 新的第一次，用户上滑收起的小岛又被顶成大岛。所以只在第一条进度上放行一次。
     */
    private static boolean floatedThisRun;

    /** 一次检测的快照。 */
    static final class State {
        int current;
        int total;
        int updates;
        int failed;
        boolean running;

        int percent() {
            int t = Math.max(1, total);
            int c = Math.max(0, Math.min(current, t));
            if (running) return Math.max(6, Math.min(96, (int) (c * 100L / t)));
            return c * 100 / t;
        }
    }

    // ------------------------------------------------------------------ 对外入口

    /** 开始/推进检测：常驻通知 + 岛内进度环。detail 是当前仓库，一行就够。 */
    static void progress(Context context, int current, int total, int updates, String detail) {
        State state = new State();
        state.current = current;
        state.total = total;
        state.updates = updates;
        state.running = true;
        post(context, state, detail);
        // 第一条候选已经浮出过，后面的进度更新只改小岛内容，不再展开。
        floatedThisRun = true;
    }

    /** 检测结束：变成可点开的结果通知（可自动消失）。 */
    static void finish(Context context, int total, int updates, int failed) {
        State state = new State();
        state.current = total;
        state.total = total;
        state.updates = updates;
        state.failed = failed;
        state.running = false;
        post(context, state, null);
        floatedThisRun = false;
    }

    /**
     * 只有结论没有过程的场景（快进、派发流水线之类）。能出岛就出岛，出不了就退成一条普通通知。
     *
     * @return 是否真的提示出去了。true 的话调用方不要再补 toast，否则一次操作会有两种提示。
     */
    static boolean result(Context context, String title, String detail) {
        try {
            if (!permitted(context)) return false;
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return false;
            ensureChannel(context, manager);
            Notification.Builder builder = baseBuilder(context, manager, title, detail);
            builder.setAutoCancel(true);
            String accent = COLOR_DONE;
            boolean island = false;
            try {
                island = canUseSuperIsland(context) || Settings.load(context).islandBypass;
                if (GUpdateNotify.running) island = false;
            } catch (Throwable ignored) {
            }
            if (island) {
                State state = new State();
                state.total = 1;
                state.current = 1;
                Bundle extras = islandExtras(context, state, title, detail, accent);
                if (extras != null) builder.addExtras(extras);
            }
            manager.notify(NOTIFICATION_ID, builder.build());
            floatedThisRun = false;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void cancel(Context context) {
        floatedThisRun = false;
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 能力判定

    static boolean canUseSuperIsland(Context context) {
        if (!isHyperOs()) return false;
        if (focusProtocolVersion(context) < 3) return false;
        // 焦点授权状态只做展示：真被系统拦掉时它自己会忽略载荷，这里不再二次卡住
        return supportsIslandFeature();
    }

    /** 设置行里显示的一行能力摘要，方便自查为什么没出岛。 */
    static String capabilitySummary(Context context) {
        String version = getProp("ro.mi.os.version.name", "");
        StringBuilder sb = new StringBuilder();
        sb.append(version.length() == 0 ? "非 HyperOS" : "HyperOS " + version);
        sb.append(" · 协议 v").append(focusProtocolVersion(context));
        sb.append(supportsIslandFeature() ? " · 有岛特性" : " · 无岛特性");
        sb.append(hasFocusPermission(context) ? " · 已授权焦点通知" : " · 未授权焦点通知");
        return sb.toString();
    }

    static boolean isHyperOs() {
        String name = getProp("ro.mi.os.version.name", "");
        return name.startsWith("OS") || name.toLowerCase().contains("hyperos");
    }

    /** HyperOS 的焦点协议版本放在 Settings.System，不是 Settings.Global。 */
    static int focusProtocolVersion(Context context) {
        try {
            int v = android.provider.Settings.System.getInt(
                    context.getContentResolver(), "notification_focus_protocol", 0);
            if (v > 0) return v;
        } catch (Throwable ignored) {
        }
        try {
            return android.provider.Settings.Global.getInt(
                    context.getContentResolver(), "notification_focus_protocol", 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static boolean supportsIslandFeature() {
        String v = getProp("persist.sys.feature.island", "false").trim().toLowerCase();
        return "1".equals(v) || "y".equals(v) || "yes".equals(v)
                || "true".equals(v) || "on".equals(v);
    }

    static boolean hasFocusPermission(Context context) {
        try {
            Bundle extras = new Bundle();
            extras.putString("package", context.getPackageName());
            Bundle result = context.getContentResolver().call(
                    Uri.parse("content://miui.statusbar.notification.public"),
                    "canShowFocus", null, extras);
            return result != null && result.getBoolean("canShowFocus", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String getProp(String key, String fallback) {
        try {
            Class<?> type = Class.forName("android.os.SystemProperties");
            Method get = type.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, fallback);
            return value == null ? fallback : value.toString();
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------ 通知本体

    private static boolean permitted(Context context) {
        return Build.VERSION.SDK_INT < 33
                || context.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
    }

    private static void ensureChannel(Context context, NotificationManager manager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Fork 跟进进度", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("检测 fork 是否有上游提交时显示，结束后自动收起");
        channel.setShowBadge(false);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
    }

    private static String title(State s) {
        if (s.running) return "正在检测 fork";
        if (s.updates > 0 && s.failed > 0) return s.updates + " 个可更新 · " + s.failed + " 个没查到";
        if (s.updates > 0) return s.updates + " 个 fork 可更新";
        if (s.failed > 0) return "检测完成，" + s.failed + " 个没查到";
        return "全部已是最新";
    }

    /** 标题已经带了结论，正文只放仓库名或总数，不再重复同一个数字。 */
    private static String content(State s, String detail) {
        if (s.running) {
            return detail != null && detail.length() > 0 ? detail : "准备开始";
        }
        return s.total > 0 ? "共比对 " + s.total + " 个" : "没有可对比的仓库";
    }

    private static String accent(State s) {
        if (s.running) return COLOR_RUNNING;
        if (s.updates > 0) return COLOR_UPDATE;
        if (s.failed > 0) return COLOR_DANGER;
        return COLOR_DONE;
    }

    private static String label(State s) {
        if (s.running) return s.percent() + "%";
        if (s.updates > 0) return "可更新";
        if (s.failed > 0) return "有失败";
        return "完成";
    }

    private static void post(Context context, State state, String detail) {
        try {
            if (!permitted(context)) return;
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            ensureChannel(context, manager);

            String title = title(state);
            String content = content(state, detail);
            String accent = accent(state);

            Notification.Builder builder = baseBuilder(context, manager, title, content);
            builder.setOngoing(state.running);
            builder.setOnlyAlertOnce(true);
            builder.setAutoCancel(!state.running);
            if (state.total > 0) {
                builder.setProgress(state.total, state.current, false);
            }
            boolean island = false;
            try {
                island = canUseSuperIsland(context) || Settings.load(context).islandBypass;
                // 软件更新正在检测时让出超级岛：两边同时出岛会互相顶掉，只能看到一个进度。
                if (GUpdateNotify.running) island = false;
            } catch (Throwable ignored) {
            }
            if (island) {
                Bundle extras = islandExtras(context, state, title, content, accent);
                if (extras != null) builder.addExtras(extras);
            }
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (Throwable ignored) {
        }
    }

    private static Notification.Builder baseBuilder(Context context, NotificationManager manager,
                                                    String title, String content) {
        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID);
        builder.setSmallIcon(context.getApplicationInfo().icon)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(openIntent(context))
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setPriority(Notification.PRIORITY_HIGH)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setShowWhen(true);
        builder.setColorized(true);
        builder.setColor(0xFF3B82F6);
        return builder;
    }

    private static Intent openApp(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra("fork_mode", true);
        return intent;
    }

    private static PendingIntent openIntent(Context context) {
        return PendingIntent.getActivity(context, NOTIFICATION_ID, openApp(context),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent ackIntent(Context context) {
        Intent intent = new Intent(context, ForkNotifyReceiver.class);
        intent.setAction(ACTION_ACK);
        return PendingIntent.getBroadcast(context, 7, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ------------------------------------------------------------------ 超级岛载荷

    private static Bundle islandExtras(Context context, State state, String title, String content,
                                       String accent) {
        try {
            int iconRes = context.getApplicationInfo().icon;
            Icon display = Icon.createWithResource(context, iconRes);
            Icon small = Icon.createWithResource(context, iconRes);

            Bundle pictures = new Bundle();
            pictures.putParcelable("key_logo_display", display);
            pictures.putParcelable("key_logo_light", small);
            pictures.putParcelable("key_logo_dark", small);

            Notification.Action openAction = new Notification.Action.Builder(
                    small, "打开", openIntent(context)).build();
            Notification.Action ackAction = new Notification.Action.Builder(
                    small, "关闭", ackIntent(context)).build();
            Bundle actions = new Bundle();
            actions.putParcelable("key_action_open", openAction);
            actions.putParcelable("key_action_ack", ackAction);

            JSONObject param = new JSONObject();
            param.put("protocol", 1);
            param.put("updatable", true);
            // enableFloat = 「通知更新时是否自动展开」。结果态以前也开着，于是连着几个项目派发时
            // 每更新一次都把岛重新弹成大岛，看着像冒出来好几个；现在只靠 islandFirstFloat
            // 在每轮第一次出现时展开，后续更新只改内容，同一个岛原地刷新。
            param.put("enableFloat", false);
            param.put("islandFirstFloat", state.running ? !floatedThisRun : true);
            // 结果态原来只停 1 秒，一闪就没，紧接着下一条又弹，更像一串岛。给 8 秒看完，
            // 期间来的新结果继续复用同一个 notifyId，不会另起一个岛。
            param.put("timeout", state.running ? 6 : 8);
            param.put("business", BUSINESS);
            param.put("notifyId", String.valueOf(NOTIFICATION_ID));
            param.put("orderId", "fork_check");
            param.put("isShowNotification", true);
            param.put("ticker", title);
            param.put("tickerPic", "key_logo_light");
            param.put("tickerPicDark", "key_logo_dark");
            param.put("outEffectSrc", "outer_glow");

            int progress = state.percent();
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
                text.put("title", label(state));
                text.put("showHighlightColor", true);
                text.put("narrowFont", true);
                JSONObject progressText = new JSONObject();
                progressText.put("progressInfo", ring);
                progressText.put("textInfo", text);
                big.put("progressTextInfo", progressText);
            } else {
                JSONObject text = new JSONObject();
                text.put("title", label(state));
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
            island.put("business", BUSINESS);
            island.put("bigIslandArea", big);
            island.put("smallIslandArea", smallArea);
            param.put("param_island", island);

            JSONObject baseInfo = new JSONObject();
            baseInfo.put("type", 2);
            baseInfo.put("title", title);
            baseInfo.put("content", content);
            baseInfo.put("specialTitle", label(state));
            baseInfo.put("colorTitle", accent);
            baseInfo.put("colorTitleDark", accent);
            baseInfo.put("colorSpecialTitle", "#FFFFFF");
            baseInfo.put("colorSpecialTitleDark", "#FFFFFF");
            baseInfo.put("colorSpecialBg", accent);
            baseInfo.put("colorContent", "#FFFFFF");
            baseInfo.put("colorContentDark", "#CBD5E1");
            param.put("baseInfo", baseInfo);

            if (state.running) {
                JSONObject expanded = new JSONObject();
                expanded.put("progress", progress);
                expanded.put("isCCW", true);
                expanded.put("colorProgress", accent);
                expanded.put("colorProgressEnd", accent);
                param.put("progressInfo", expanded);
            }

            JSONObject picInfo = new JSONObject();
            picInfo.put("type", 1);
            picInfo.put("pic", "key_logo_display");
            picInfo.put("picDark", "key_logo_display");
            param.put("picInfo", picInfo);

            if (!state.running) {
                JSONArray buttons = new JSONArray();
                buttons.put(actionJson("key_action_open", "打开"));
                buttons.put(actionJson("key_action_ack", "关闭"));
                param.put("textButton", buttons);
            }

            Bundle extras = new Bundle();
            extras.putString("miui.focus.param",
                    new JSONObject().put("param_v2", param).toString());
            extras.putBundle("miui.focus.pics", pictures);
            extras.putBundle("miui.focus.actions", actions);
            return extras;
        } catch (Throwable ignored) {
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
}