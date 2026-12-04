package com.gdlm.xlikessync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Re-issues the provider URI grant after APK replacement and after a reboot. */
public class GrantReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        // BOOT_COMPLETED is delivered from a short-lived context, so hand the real state off
        // before granting: the URI permissions are per-process grants that the framework
        // reissues once the activity manager has the app record.
        Context app = context.getApplicationContext();
        BridgeVisibility.grant(app != null ? app : context);
    }
}
