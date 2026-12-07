package com.gupdate.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the island / notification「关闭」action: closes the ongoing notification, app stays shut. */
public final class GUpdateNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (GUpdateNotify.ACTION_DISMISS.equals(intent.getAction())) {
            GUpdateNotify.cancel(context);
            return;
        }
        if (DownloadNotify.ACTION_CANCEL.equals(intent.getAction())) {
            TokenFetch.cancel();
            return;
        }
        if (DownloadNotify.ACTION_CLOSE.equals(intent.getAction())) {
            DownloadNotify.clear(context);
        }
    }
}