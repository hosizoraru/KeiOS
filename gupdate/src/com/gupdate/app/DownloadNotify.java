package com.gupdate.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.app.DownloadManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 自带下载（带 Token 那条路）的进度通知。
 *
 * <p>走 {@code DownloadManager} 时进度由系统通知负责，看得见；带 Token 自己拉流时原来只有
 * 一句「已开始下载」的 toast，之后就是几十兆的静默，用户只能猜。这里补一条同形态的通知：
 * 确定进度条 + 「已下 / 总量 · 百分比」+ 取消按钮，结束换成结果。
 */
final class DownloadNotify {

    static final String CHANNEL_ID = "gupdate_download_v1";
    /** 和检测结果、前台服务通知都错开，三条同时存在也互不覆盖。 */
    static final int ID = 38994;
    static final String ACTION_CANCEL = "com.gupdate.app.CANCEL_DOWNLOAD";
    /** 岛上的「关闭」：下载已结束，只收通知。 */
    static final String ACTION_CLOSE = "com.gupdate.app.CLOSE_DOWNLOAD";
    /** 取消系统下载器里的那条（自带 Token 那条走 {@link #ACTION_CANCEL}）。 */
    static final String ACTION_CANCEL_DM = "com.gupdate.app.CANCEL_DM";
    static final String EXTRA_ID = "dm_id";

    /** 系统下载器那条路的轮询器；同一时刻只跟一条，多任务交给 DownloadManager 自己排队。 */
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable watcher;

    /**
     * 让 DownloadManager 的下载也有一条自己的进度通知。
     *
     * <p>它的系统通知只有「正在下载」一个笼统状态，取消了也看不出进度；这里每 500ms 查一次
     * 队列，喂同一套通知与超级岛，两条下载路径的观感就一致了。结束状态仍由完成广播负责，
     * 这里只负责把它收掉。
     */
    static void watch(final Context context, final long id, final String name) {
        watch(context, id, name, null);
    }

    /**
     * 同上，但任务失败时回调一下：镜像回退需要在这一刻知道「这条走不通了」，
     * 才有机会换下一条地址重下，而不是留一个失败条目让用户自己发现。
     */
    static void watch(final Context context, final long id, final String name,
                      final Runnable onFailed) {
        stopWatch();
        final Context app = context.getApplicationContext();
        watcher = new Runnable() {
            @Override
            public void run() {
                long[] state = DownloadHelper.progress(app, id);
                long status = state[0];
                long done = state[1];
                long total = state[2];
                if (status == DownloadManager.STATUS_FAILED) {
                    watcher = null;
                    if (onFailed != null) {
                        try {
                            onFailed.run();
                        } catch (Throwable ignored) {
                        }
                    }
                    return;
                }
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    watcher = null;
                    return;
                }
                if (done > 0 || total > 0) {
                    progress(app, name, Math.max(0L, done), Math.max(0L, total), id);
                }
                if (watcher == this) HANDLER.postDelayed(this, 500L);
            }
        };
        HANDLER.postDelayed(watcher, 500L);
    }

    static void stopWatch() {
        if (watcher != null) {
            HANDLER.removeCallbacks(watcher);
            watcher = null;
        }
    }

    private DownloadNotify() {
    }

    /**
     * 这一轮下载是否还没在岛上展开过。{@code islandFirstFloat} 是「第一次出现时自动展开」，
     * 而下载进度一秒推好几次；每次都传 true 就成了「每次刷新都展开」，用户收起来的小岛会被顶回大岛。
     */
    private static volatile boolean startFloatPending = true;

    static boolean progress(Context context, String name, long done, long total) {
        return progress(context, name, done, total, DownloadHelper.NOT_OURS);
    }

    /** {@code dmId > 0} 表示这是系统下载器那条：取消按钮要撤它，而不是置本地标记。 */
    static boolean progress(Context context, String name, long done, long total, long dmId) {
        Notification.Builder builder = builder(context, "正在下载 · " + shortName(name));
        String text;
        int percent = 0;
        if (total > 0) {
            percent = (int) Math.min(100, done * 100 / total);
            text = Format.size(done) + " / " + Format.size(total) + " · " + percent + "%";
            builder.setProgress(100, percent, false);
            builder.setSubText(percent + "%");
        } else {
            text = Format.size(done) + " 已下载";
            builder.setProgress(0, 0, true);
        }
        builder.setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(false)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_close),
                        "取消", dmId > 0 ? cancelDmIntent(context, dmId) : cancelIntent(context))
                        .build());
        boolean island = addIsland(context, builder, name, done, total, true, null, dmId);
        boolean posted = post(context, builder);
        // 岛被别家占着（比如检测正在跑）时不算数，下次真正能出岛时仍然要展开一次。
        if (island) startFloatPending = false;
        return posted;
    }

    /** 结束态：短提示，点开就回到 App 继续安装。 */
    static void finished(Context context, String name) {
        Notification.Builder builder = builder(context, "下载完成 · " + shortName(name))
                .setContentText("点按回到 G-Update 安装")
                .setOngoing(false)
                .setAutoCancel(true);
        addIsland(context, builder, name, 0, 0, false, null, DownloadHelper.NOT_OURS);
        post(context, builder);
        startFloatPending = true;
    }

    static void failed(Context context, String name, String error) {
        Notification.Builder builder = builder(context, "下载失败 · " + shortName(name))
                .setContentText(error == null || error.isEmpty() ? "稍后再试" : error)
                .setOngoing(false)
                .setAutoCancel(true);
        addIsland(context, builder, name, 0, 0, false, error, DownloadHelper.NOT_OURS);
        post(context, builder);
        startFloatPending = true;
    }

    static void clear(Context context) {
        startFloatPending = true;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(ID);
    }

    // ------------------------------------------------------------------ 内部

    private static Notification.Builder builder(Context context, String title) {
        ensureChannel(context);
        return new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentIntent(openIntent(context))
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setShowWhen(false);
    }

    private static boolean post(Context context, Notification.Builder builder) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        try {
            manager.notify(ID, builder.build());
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    private static void ensureChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "下载进度", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("下载安装包时的进度与结果");
        channel.setShowBadge(false);
        channel.enableVibration(false);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }

    private static PendingIntent openIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent cancelIntent(Context context) {
        Intent intent = new Intent(context, GUpdateNotifyReceiver.class);
        intent.setAction(ACTION_CANCEL);
        return PendingIntent.getBroadcast(context, 2, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent cancelDmIntent(Context context, long id) {
        Intent intent = new Intent(context, GUpdateNotifyReceiver.class);
        intent.setAction(ACTION_CANCEL_DM);
        intent.putExtra(EXTRA_ID, id);
        return PendingIntent.getBroadcast(context, 4, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static PendingIntent closeIntent(Context context) {
        Intent intent = new Intent(context, GUpdateNotifyReceiver.class);
        intent.setAction(ACTION_CLOSE);
        return PendingIntent.getBroadcast(context, 3, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ------------------------------------------------------------------ 超级岛

    private static final String MI_BUSINESS = "gupdate";
    private static final String COLOR_RUNNING = "#3B82F6";
    private static final String COLOR_SUCCESS = "#22C55E";
    private static final String COLOR_DANGER = "#E25B6A";
    private static final String COLOR_TRACK = "#334155";

    /**
     * 焦点通知（超级岛）载荷：结构跟 {@link GUpdateNotify} 那份一致，只是 progress 换成下载
     * 百分比、右侧文案换成「下载中 / 完成 / 失败」。检测正在跑时不发——岛上只能站一个。
     */
    private static boolean addIsland(Context context, Notification.Builder builder, String name,
                                     long done, long total, boolean running, String error,
                                     long dmId) {
        if (!Settings.load(context).superIsland) return false;
        if (GUpdateNotify.running) return false;
        if (!GUpdateNotify.canUseSuperIsland(context)) return false;
        Bundle extras = islandExtras(context, name, done, total, running, error, dmId);
        if (extras == null) return false;
        builder.addExtras(extras);
        return true;
    }

    private static Bundle islandExtras(Context context, String name, long done, long total,
                                       boolean running, String error, long dmId) {
        try {
            Settings settings = Settings.load(context);
            String accent = !running ? (error == null ? COLOR_SUCCESS : COLOR_DANGER)
                    : COLOR_RUNNING;
            int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
            String small = !running ? (error == null ? "完成" : "失败") : "下载中";
            String content = !running
                    ? (error == null ? "已下载，点按安装" : (error.isEmpty() ? "稍后再试" : error))
                    : (total > 0
                    ? Format.size(done) + " / " + Format.size(total)
                    : Format.size(done) + " 已下载");

            Icon display = Icon.createWithResource(context, R.mipmap.ic_launcher);
            Icon light = Icon.createWithResource(context, R.drawable.ic_download);
            Bundle pictures = new Bundle();
            pictures.putParcelable("key_logo_display", display);
            pictures.putParcelable("key_logo_light", light);
            pictures.putParcelable("key_logo_dark", light);

            Notification.Action open = new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_download),
                    "打开", openIntent(context)).build();
            Notification.Action stop = new Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_close),
                    running ? "取消" : "关闭",
                    running ? (dmId > 0 ? cancelDmIntent(context, dmId) : cancelIntent(context))
                            : closeIntent(context)).build();
            Bundle actions = new Bundle();
            actions.putParcelable("key_action_open", open);
            actions.putParcelable("key_action_stop", stop);

            JSONObject param = new JSONObject();
            param.put("protocol", 1);
            param.put("updatable", true);
            // enableFloat「更新时自动展开」原来是开的，进度一秒推好几次，等于用户把大岛收成小岛后
            // 立刻又被顶回去。现在只让第一次出现和结束这两下展开，中间只改小岛上的数字。
            param.put("enableFloat", running ? false : settings.finishFloat());
            param.put("islandFirstFloat", running
                    ? (settings.firstFloat() && startFloatPending) : settings.finishFloat());
            param.put("timeout", running ? 6 : 1);
            param.put("business", MI_BUSINESS);
            param.put("notifyId", String.valueOf(ID));
            param.put("orderId", "gupdate_download");
            param.put("isShowNotification", true);
            param.put("ticker", running ? "正在下载" : (error == null ? "下载完成" : "下载失败"));
            param.put("tickerPic", "key_logo_light");
            param.put("tickerPicDark", "key_logo_dark");
            param.put("outEffectSrc", "outer_glow");

            JSONObject islandPic = new JSONObject();
            islandPic.put("type", 1);
            islandPic.put("pic", "key_logo_display");

            JSONObject ring = new JSONObject();
            ring.put("progress", percent);
            ring.put("isCCW", true);
            ring.put("colorReach", accent);
            ring.put("colorUnReach", COLOR_TRACK);

            JSONObject big = new JSONObject();
            JSONObject left = new JSONObject();
            left.put("type", 1);
            left.put("picInfo", islandPic);
            big.put("imageTextInfoLeft", left);

            JSONObject text = new JSONObject();
            text.put("showHighlightColor", true);
            text.put("narrowFont", true);
            if (running) {
                text.put("title", percent + "%");
                JSONObject progressText = new JSONObject();
                progressText.put("progressInfo", ring);
                progressText.put("textInfo", text);
                big.put("progressTextInfo", progressText);
            } else {
                text.put("title", small);
                JSONObject right = new JSONObject();
                right.put("type", 3);
                right.put("textInfo", text);
                big.put("imageTextInfoRight", right);
            }

            JSONObject smallArea = new JSONObject();
            if (running) {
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
            baseInfo.put("title", shortName(name));
            baseInfo.put("content", content);
            baseInfo.put("specialTitle", small);
            baseInfo.put("colorTitle", accent);
            baseInfo.put("colorTitleDark", accent);
            baseInfo.put("colorSpecialTitle", "#FFFFFF");
            baseInfo.put("colorSpecialTitleDark", "#FFFFFF");
            baseInfo.put("colorSpecialBg", accent);
            baseInfo.put("colorContent", "#FFFFFF");
            baseInfo.put("colorContentDark", "#CBD5E1");
            param.put("baseInfo", baseInfo);

            if (running) {
                JSONObject expandedProgress = new JSONObject();
                expandedProgress.put("progress", percent);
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

            if (!running) {
                JSONArray buttons = new JSONArray();
                buttons.put(actionJson("key_action_open", "打开"));
                buttons.put(actionJson("key_action_stop", "关闭"));
                param.put("textButton", buttons);
            }

            Bundle extras = new Bundle();
            extras.putString("miui.focus.param",
                    new JSONObject().put("param_v2", param).toString());
            extras.putBundle("miui.focus.pics", pictures);
            extras.putBundle("miui.focus.actions", actions);
            return extras;
        } catch (Exception error0) {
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

    /** 通知标题别被超长文件名撑爆。 */
    private static String shortName(String name) {
        if (name == null || name.trim().isEmpty()) return "安装包";
        String value = name.trim();
        return value.length() > 32 ? value.substring(0, 29) + "…" : value;
    }
}
