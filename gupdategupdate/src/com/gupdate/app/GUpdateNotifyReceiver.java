package com.gupdate.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the island / notification「关闭」action: closes the ongoing notification, app stays shut. */
public final class GUpdateNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && GUpdateNotify.ACTION_DISMISS.equals(intent.getAction())) {
            GUpdateNotify.cancel(context);
        }
    }
}