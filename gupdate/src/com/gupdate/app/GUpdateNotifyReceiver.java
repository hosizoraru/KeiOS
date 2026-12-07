package com.gupdate.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the notification's "知道了" / dismiss action without opening the app. */
public final class GUpdateNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && GUpdateNotify.ACTION_DISMISS.equals(intent.getAction())) {
            GUpdateNotify.cancel(context);
        }
    }
}