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
    static final String EXTRA_LABEL = "label";
    /** 软件更新和 Fork 跟进会同时占着这个服务，用引用计数决定真正起停的时机。 */
    private static final java.util.concurrent.atomic.AtomicInteger holders =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final int NOTIFICATION_ID = 38991;
    /** Safety net: a run must never hold the process awake longer than this. */
    private static final long WATCHDOG_MS = 8L * 60L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 检测期间的部分唤醒锁：只在这几分钟里拿，服务一停就放。 */
    private android.os.PowerManager.WakeLock lock;

    static void start(Context context, int total) {
        start(context, null, total);
    }

    static synchronized void start(Context context, String label, int total) {
        if (context == null) return;
        holders.incrementAndGet();
        Intent intent = new Intent(context, CheckService.class)
                .putExtra(EXTRA_TOTAL, total)
                .putExtra(EXTRA_LABEL, label == null ? "" : label);
        try {
            context.startForegroundService(intent);
        } catch (Exception error) {
            // A refused start (background restrictions, missing notification permission) must not
            // take the check down with it — it just runs without the keep-alive.
            holders.decrementAndGet();
            Crash.note(context, "前台服务启动失败：" + error);
        }
    }

    static synchronized void stop(Context context) {
        if (context == null) return;
        if (holders.decrementAndGet() > 0) return;
        holders.set(0);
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
        String label = intent == null ? "" : intent.getStringExtra(EXTRA_LABEL);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, GUpdateNotify.busy(this, label, total),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, GUpdateNotify.busy(this, label, total));
            }
        } catch (Exception error) {
            Crash.note(this, "前台通知失败：" + error);
            stopSelf();
            return START_NOT_STICKY;
        }
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(Watchdog, WATCHDOG_MS);
        holdWakeLock();
        return START_NOT_STICKY;
    }

    /**
     * 拿一把部分唤醒锁，只管「CPU 别睡、网络别被挂起」。
     *
     * <p>前台服务能挡住系统的后台冻结，但屏幕一灭设备进浅睡时，网络还是会被挂起：这时
     * 「软件更新」那边走的是系统的下载管理器（它自己有唤醒锁）照常推进，而 Fork 这一跑是
     * 应用自己发的 socket，全都停在那儿——表现就是一键检测切后台后，软件更新在动、
     * Fork 那条一直停在原地。锁带超时，服务结束即释放，不会多耗电。
     */
    private void holdWakeLock() {
        try {
            if (lock != null && lock.isHeld()) return;
            android.os.PowerManager power =
                    (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            if (power == null) return;
            lock = power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "GUpdate:check");
            lock.setReferenceCounted(false);
            lock.acquire(WATCHDOG_MS + 60L * 1000L);
        } catch (Throwable error) {
            // 拿不到锁只是没这层保护，检测照样跑。
            Crash.note(this, "唤醒锁失败：" + error);
        }
    }

    private void releaseWakeLock() {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (Throwable ignored) {
        }
        lock = null;
    }

    private final Runnable Watchdog = new Runnable() {
        @Override
        public void run() {
            Crash.note(CheckService.this, "检测超过 8 分钟未结束，前台服务自行退出");
            releaseWakeLock();
            stopSelf();
        }
    };

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releaseWakeLock();
        super.onDestroy();
    }
}