package com.gupdate.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles the notification's "知道了" / dismiss action without opening the app. */
public final class KeiNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && KeiNotify.ACTION_DISMISS.equals(intent.getAction())) {
            KeiNotify.cancel(context);
        }
    }
}