package com.gupdate.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 超级岛上点「关闭」时把 Fork 跟进那条通知收掉，不打开应用。 */
public final class ForkNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && ForkNotify.ACTION_ACK.equals(intent.getAction())) {
            ForkNotify.cancel(context);
        }
    }
}