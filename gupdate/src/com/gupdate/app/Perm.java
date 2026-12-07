package com.gupdate.app;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * One place that answers "is this permission actually usable right now" and how to fix it.
 * Note the difference between holding a permission and being able to use it: the notification
 * channel can be muted while POST_NOTIFICATIONS is still granted.
 */
final class Perm {

    static final int REQ_NOTIFY = 2001;
    static final int REQ_STORAGE = 2002;

    private Perm() {
    }

    static boolean notifications(Context context) {
        if (Build.VERSION.SDK_INT < 33) return true;
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** The channel exists and is not muted by the user. A missing channel counts as fine. */
    static boolean channel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        NotificationChannel channel = manager.getNotificationChannel(GUpdateNotify.CHANNEL_ID);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean install(Context context) {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return context.getPackageManager().canRequestPackageInstalls();
        } catch (Exception error) {
            return false;
        }
    }

    static boolean storage(Context context) {
        if (Build.VERSION.SDK_INT >= 29) return true;
        return context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean storageNeeded() {
        return Build.VERSION.SDK_INT < 29;
    }

    static int pending(Context context) {
        int count = 0;
        if (!notifications(context)) count++;
        if (!channel(context)) count++;
        if (!install(context)) count++;
        if (!storage(context)) count++;
        return count;
    }

    static int total() {
        return storageNeeded() ? 4 : 3;
    }

    static String summary(Context context) {
        int pending = pending(context);
        return pending == 0 ? "全部就绪" : pending + " 项待开启";
    }

    static void openNotificationSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        launch(context, intent);
    }

    static void openChannelSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        intent.putExtra(Settings.EXTRA_CHANNEL_ID, GUpdateNotify.CHANNEL_ID);
        launch(context, intent);
    }

    static void openInstallSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.getPackageName()));
        launch(context, intent);
    }

    static void openAppDetails(Context context) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + context.getPackageName()));
        launch(context, intent);
    }

    private static void launch(Context context, Intent intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Exception error) {
            openAppDetails(context);
        }
    }
}
