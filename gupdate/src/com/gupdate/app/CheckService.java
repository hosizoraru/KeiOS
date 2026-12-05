package com.gupdate.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Keeps the process awake for exactly as long as a refresh is running.
 *
 * <p>Why: a check is a handful of sockets plus a thread pool. The moment the app goes to the
 * background Android treats it as cached and the freezer suspends it — the sockets stall and the
 * run silently dies halfway, which looked like "checking stops when I switch away". A foreground
 * service is the only supported way to say "I am still doing work"; it is deliberately stopped the
 * instant the run ends so the app is frozen again and costs nothing.
 */
public final class CheckService extends Service {

    static final String EXTRA_TOTAL = "total";
    private static final int NOTIFICATION_ID = 38991;
    /** Safety net: a run must never hold the process awake longer than this. */
    private static final long WATCHDOG_MS = 8L * 60L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());

    static void start(Context context, int total) {
        if (context == null) return;
        Intent intent = new Intent(context, CheckService.class).putExtra(EXTRA_TOTAL, total);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception error) {
            // A refused start (background restrictions, missing notification permission) must not
            // take the check down with it — it just runs without the keep-alive.
            Crash.note(context, "前台服务启动失败：" + error);
        }
    }

    static void stop(Context context) {
        if (context == null) return;
        try {
            context.stopService(new Intent(context, CheckService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int total = intent == null ? 0 : intent.getIntExtra(EXTRA_TOTAL, 0);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, KeiNotify.busy(this, total),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, KeiNotify.busy(this, total));
            }
        } catch (Exception error) {
            Crash.note(this, "前台通知失败：" + error);
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(Watchdog, WATCHDOG_MS);
        return START_NOT_STICKY;
    }

    private final Runnable Watchdog = new Runnable() {
        @Override
        public void run() {
            Crash.note(CheckService.this, "检测超过 8 分钟未结束，前台服务自行退出");
            stopSelf();
        }
    };

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}