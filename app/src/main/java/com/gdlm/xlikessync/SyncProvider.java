package com.gdlm.xlikessync;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Binder/FD bridge exposing settings and sorted ids.bin to com.twitter.android.
 * Avoids XSharedPreferences SELinux issues on Android 17 and avoids X process cleartext HTTP limits.
 */
public class SyncProvider extends ContentProvider {

    private static final String TAG = "XLikesSync";

    public static final Uri BASE_URI = Uri.parse("content://" + Config.AUTHORITY);
    public static final Uri IDS_URI = Uri.parse("content://" + Config.AUTHORITY + "/ids.bin");

    public static final String METHOD_GET_CONFIG = "get_config";
    public static final String METHOD_PUSH_LIKE = "push_like";
    public static final String METHOD_REPORT_STATS = "report_stats";
    public static final String METHOD_APPEND_HISTORY = "append_history";
    public static final String METHOD_PUT_TWEET_META = "put_tweet_meta";

    public static final String EXTRA_HIST_TYPE = "hist_type";
    public static final String EXTRA_HIST_TWEET_ID = "hist_tweet_id";
    public static final String EXTRA_HIST_COUNT = "hist_count";
    public static final String EXTRA_HIST_ACCOUNT_ID = "hist_account_id";
    public static final String EXTRA_HIST_DETAIL = "hist_detail";
    public static final String EXTRA_TWEET_META_JSON = "tweet_meta_json";

    @Override
    public boolean onCreate() {
        BridgeVisibility.grant(getContext());
        return true;
    }

    private void enforceAllowedCaller() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == 0 || uid == 2000) {
            return;
        }
        Context ctx = getContext();
        if (ctx != null) {
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (String pkg : pkgs) {
                    if (Config.TARGET_PKG.equals(pkg)) {
                        return;
                    }
                }
            }
        }
        throw new SecurityException("Unauthorized caller uid=" + uid);
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        enforceAllowedCaller();
        Context ctx = getContext();
        if (ctx == null) {
            return new Bundle();
        }
        if (METHOD_GET_CONFIG.equals(method)) {
            SharedPreferences sp = Config.prefs(ctx);
            Bundle out = new Bundle();
            out.putBoolean(Config.K_ENABLED, sp.getBoolean(Config.K_ENABLED, true));
            out.putBoolean(Config.K_GUARD_UNFAVORITE, sp.getBoolean(Config.K_GUARD_UNFAVORITE, true));
            out.putBoolean(Config.K_PUSH_LIKES, sp.getBoolean(Config.K_PUSH_LIKES, true));
            out.putBoolean(Config.K_SHOW_TOAST, sp.getBoolean(Config.K_SHOW_TOAST, true));
            out.putLong(Config.K_IDS_VERSION, sp.getLong(Config.K_IDS_VERSION, 0L));
            out.putInt(Config.K_IDS_COUNT, sp.getInt(Config.K_IDS_COUNT, 0));
            out.putLong(Config.K_LAST_SYNC_TS, sp.getLong(Config.K_LAST_SYNC_TS, 0L));
            out.putString(Config.K_LAST_SYNC_STATUS, sp.getString(Config.K_LAST_SYNC_STATUS, ""));
            NasSyncClient.syncIfDueAsync(ctx);
            return out;
        }
        if (METHOD_PUSH_LIKE.equals(method)) {
            long tweetId = IdStore.parsePositiveLong(arg);
            String accountId = extras != null ? extras.getString(Config.EXTRA_ACCOUNT_ID, "") : "";
            Bundle out = new Bundle();
            if (tweetId > 0) {
                NasSyncClient.pushLikeAsync(ctx, tweetId, accountId);
                out.putBoolean("ok", true);
            } else {
                out.putBoolean("ok", false);
            }
            return out;
        }
        if (METHOD_REPORT_STATS.equals(method)) {
            if (extras != null) {
                SharedPreferences.Editor ed = Config.statsPrefs(ctx).edit();
                if (extras.containsKey(Config.S_HOOK_ACTIVE)) {
                    ed.putBoolean(Config.S_HOOK_ACTIVE, extras.getBoolean(Config.S_HOOK_ACTIVE));
                }
                if (extras.containsKey(Config.S_X_VERSION)) {
                    ed.putString(Config.S_X_VERSION, extras.getString(Config.S_X_VERSION, ""));
                }
                if (extras.containsKey(Config.S_HOOK_TARGET)) {
                    ed.putString(Config.S_HOOK_TARGET, extras.getString(Config.S_HOOK_TARGET, ""));
                }
                if (extras.containsKey(Config.S_RESPONSES_SCANNED)) {
                    ed.putLong(Config.S_RESPONSES_SCANNED, extras.getLong(Config.S_RESPONSES_SCANNED));
                }
                if (extras.containsKey(Config.S_TWEETS_PATCHED)) {
                    ed.putLong(Config.S_TWEETS_PATCHED, extras.getLong(Config.S_TWEETS_PATCHED));
                }
                if (extras.containsKey(Config.S_UNFAV_BLOCKED)) {
                    ed.putLong(Config.S_UNFAV_BLOCKED, extras.getLong(Config.S_UNFAV_BLOCKED));
                }
                if (extras.containsKey(Config.S_LIKES_PUSHED)) {
                    ed.putLong(Config.S_LIKES_PUSHED, extras.getLong(Config.S_LIKES_PUSHED));
                }
                if (extras.containsKey(Config.S_PATCHED_CACHE_SIZE)) {
                    ed.putInt(Config.S_PATCHED_CACHE_SIZE, extras.getInt(Config.S_PATCHED_CACHE_SIZE));
                }
                if (extras.containsKey(Config.S_LAST_ERROR)) {
                    ed.putString(Config.S_LAST_ERROR, extras.getString(Config.S_LAST_ERROR, ""));
                }
                if (extras.containsKey(Config.S_LAST_HEARTBEAT_TS)) {
                    ed.putLong(Config.S_LAST_HEARTBEAT_TS, extras.getLong(Config.S_LAST_HEARTBEAT_TS));
                }
                if (extras.containsKey(Config.S_LAST_ACCOUNT_ID)) {
                    ed.putString(Config.S_LAST_ACCOUNT_ID, extras.getString(Config.S_LAST_ACCOUNT_ID, ""));
                }
                ed.commit();
            }
            Bundle out = new Bundle();
            out.putBoolean("ok", true);
            return out;
        }
        if (METHOD_APPEND_HISTORY.equals(method)) {
            if (extras != null) {
                HistoryStore.append(
                        ctx,
                        extras.getString(EXTRA_HIST_TYPE, ""),
                        extras.getString(EXTRA_HIST_TWEET_ID, ""),
                        extras.getInt(EXTRA_HIST_COUNT, 1),
                        extras.getString(EXTRA_HIST_ACCOUNT_ID, ""),
                        extras.getString(EXTRA_HIST_DETAIL, ""));
            }
            Bundle out = new Bundle();
            out.putBoolean("ok", true);
            return out;
        }
        if (METHOD_PUT_TWEET_META.equals(method)) {
            String payload = extras != null ? extras.getString(EXTRA_TWEET_META_JSON, "") : "";
            if (payload != null && !payload.isEmpty()) {
                try {
                    TweetMetaStore.merge(ctx, new org.json.JSONObject(payload));
                } catch (Throwable t) {
                    Log.e(TAG, "put_tweet_meta failed", t);
                }
            }
            Bundle out = new Bundle();
            out.putBoolean("ok", true);
            return out;
        }
        return new Bundle();
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        enforceAllowedCaller();
        if (mode == null || !"r".equals(mode)) {
            throw new SecurityException("Read-only provider");
        }
        String path = uri != null ? uri.getPath() : null;
        if (!"/ids.bin".equals(path)) {
            throw new FileNotFoundException("Unknown path: " + path);
        }
        Context ctx = getContext();
        if (ctx == null) {
            throw new FileNotFoundException("Missing context");
        }
        File file = Config.idsFile(ctx);
        try {
            IdStore.ensureExists(file);
        } catch (IOException e) {
            Log.e(TAG, "ensureExists failed", e);
            throw new FileNotFoundException("Failed to initialize ids.bin: " + e.getMessage());
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return "application/octet-stream";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
