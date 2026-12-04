package com.gdlm.xlikessync;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Shared constants and device-protected storage helpers. */
public final class Config {

    public static final String TARGET_PKG = "com.twitter.android";
    public static final String AUTHORITY = "com.gdlm.xlikessync.provider";

    public static final String PREFS = "xlikes_prefs";
    public static final String STATS_PREFS = "xlikes_stats";
    public static final String IDS_FILENAME = "gdlm_ids.bin";

    public static final String K_SERVER_URL = "server_url";
    public static final String K_SYNC_TOKEN = "sync_token";
    public static final String K_ENABLED = "enabled";
    public static final String K_GUARD_UNFAVORITE = "guard_unfavorite";
    public static final String K_PUSH_LIKES = "push_likes";
    public static final String K_SHOW_TOAST = "show_toast";
    public static final String K_SYNC_INTERVAL_MIN = "sync_interval_min";

    public static final String K_ETAG = "etag";
    public static final String K_IDS_VERSION = "ids_version";
    public static final String K_IDS_COUNT = "ids_count";
    public static final String K_LAST_SYNC_TS = "last_sync_ts";
    public static final String K_LAST_SYNC_STATUS = "last_sync_status";
    public static final String K_PENDING_PUSH_IDS = "pending_push_ids";
    public static final String K_COLOR_MODE = "color_mode";
    public static final String K_BLUR_ENABLED = "appearance_blur";
    public static final String K_FLOATING_BAR = "appearance_floating_bar";
    public static final String K_LIQUID_GLASS = "appearance_liquid_glass";
    public static final String K_UI_SCALE = "appearance_scale";
    public static final String K_HISTORY_MAX = "history_max_records";

    public static final String K_PROFILE_FILTER_CUSTOM = "profile_filter_custom";
    public static final String K_SELECTED_PROFILE_IDS = "selected_profile_ids";
    public static final String K_PROFILES_CACHE_JSON = "profiles_cache_json";
    public static final String K_IMPORT_PROFILE_ID = "import_profile_id";
    public static final String K_LAST_PUSH_STATUS = "last_push_status";

    public static final String S_HOOK_ACTIVE = "hook_active";
    public static final String S_X_VERSION = "x_version";
    public static final String S_HOOK_TARGET = "hook_target";
    public static final String S_RESPONSES_SCANNED = "responses_scanned";
    public static final String S_TWEETS_PATCHED = "tweets_patched";
    public static final String S_UNFAV_BLOCKED = "unfav_blocked";
    public static final String S_LIKES_PUSHED = "likes_pushed";
    public static final String S_PATCHED_CACHE_SIZE = "patched_cache_size";
    public static final String S_LAST_ERROR = "last_error";
    public static final String S_LAST_HEARTBEAT_TS = "last_heartbeat_ts";
    public static final String S_LAST_ACCOUNT_ID = "last_account_id";

    public static final String EXTRA_ACCOUNT_ID = "account_id";

    private Config() {
    }

    public static Context deviceProtected(Context ctx) {
        Context app = ctx.getApplicationContext();
        Context base = app != null ? app : ctx;
        Context dp = base.createDeviceProtectedStorageContext();
        return dp != null ? dp : base;
    }

    public static SharedPreferences prefs(Context ctx) {
        return deviceProtected(ctx).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static SharedPreferences statsPrefs(Context ctx) {
        return deviceProtected(ctx).getSharedPreferences(STATS_PREFS, Context.MODE_PRIVATE);
    }

    public static File idsFile(Context ctx) {
        return new File(deviceProtected(ctx).getFilesDir(), IDS_FILENAME);
    }

    public static String normalizeServerUrl(String url) {
        if (url == null) {
            return "";
        }
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static Set<String> getPendingPushIds(SharedPreferences sp) {
        Set<String> raw = sp.getStringSet(K_PENDING_PUSH_IDS, Collections.<String>emptySet());
        return raw == null ? new HashSet<String>() : new HashSet<String>(raw);
    }

    public static Set<Integer> parseProfileIdCsv(String csv) {
        Set<Integer> out = new TreeSet<Integer>();
        if (csv == null || csv.trim().isEmpty()) {
            return out;
        }
        for (String part : csv.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                int id = Integer.parseInt(trimmed);
                if (id > 0) {
                    out.add(id);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static String formatProfileIdCsv(Collection<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return "";
        }
        Set<Integer> sorted = new TreeSet<Integer>();
        for (Integer id : ids) {
            if (id != null && id > 0) {
                sorted.add(id);
            }
        }
        if (sorted.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<String>(sorted.size());
        for (Integer id : sorted) {
            parts.add(String.valueOf(id));
        }
        return String.join(",", parts);
    }
}
