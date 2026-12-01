package com.gdlm.xlikessync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Re-issues provider URI visibility grant after APK replacement. */
public class GrantReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        BridgeVisibility.grant(context);
    }
}
