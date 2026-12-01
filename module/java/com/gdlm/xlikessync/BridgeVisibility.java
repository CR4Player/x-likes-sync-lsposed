package com.gdlm.xlikessync;

import android.content.Context;
import android.content.Intent;

/**
 * Issues a read URI permission grant to com.twitter.android so Android 11+ package
 * visibility allows X (targetSdk 36) to resolve SyncProvider.
 */
public final class BridgeVisibility {

    private BridgeVisibility() {
    }

    public static void grant(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            ctx.grantUriPermission(
                    Config.TARGET_PKG,
                    SyncProvider.BASE_URI,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        try {
            ctx.grantUriPermission(
                    Config.TARGET_PKG,
                    SyncProvider.IDS_URI,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
    }
}
