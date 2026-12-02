package com.gdlm.xlikessync.hook;

import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.widget.Toast;

import com.gdlm.xlikessync.Config;
import com.gdlm.xlikessync.IdStore;
import com.gdlm.xlikessync.SyncProvider;

import java.io.File;
import java.io.FileInputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Runtime installed inside com.twitter.android to patch GraphQL likes and guard unfavorites. */
public final class HookRuntime {

    private static final String TAG = "XLikesSync";
    private static final String EXTRA_BLOCKED = "xlikes_blocked";
    private static final String EXTRA_FAV_ID = "xlikes_fav_id";
    private static final String EXTRA_ACCOUNT_ID = "xlikes_account_id";
    private static final int MAX_JSON_BYTES = 12 * 1024 * 1024;

    private final Context context;
    private final OkHttpBridge bridge;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor();

    private final File patchedCacheFile;
    private final Object patchedFileLock = new Object();
    private final AtomicBoolean patchedSaveQueued = new AtomicBoolean(false);

    private volatile boolean enabled = true;
    private volatile boolean guardUnfavorite = true;
    private volatile boolean pushLikes = true;
    private volatile boolean showToast = true;

    private volatile long loadedIdsVersion = -1L;
    private volatile long[] sortedIds = new long[0];
    private final Set<Long> liveAddedIds = ConcurrentHashMap.newKeySet();
    private final Set<Long> patchedIds = ConcurrentHashMap.newKeySet();

    private final AtomicLong responsesScanned = new AtomicLong(0L);
    private final AtomicLong tweetsPatched = new AtomicLong(0L);
    private final AtomicLong unfavBlocked = new AtomicLong(0L);
    private final AtomicLong likesPushed = new AtomicLong(0L);
    private volatile String lastError = "";
    private volatile String xVersion = "";
    private volatile String hookTarget = "";
    private volatile String lastAccountId = "";

    private final GraphQlLikePatcher.IdLookup idLookup = new GraphQlLikePatcher.IdLookup() {
        @Override
        public boolean contains(long id) {
            return IdStore.contains(sortedIds, id) || liveAddedIds.contains(id);
        }
    };

    private HookRuntime(Context context, OkHttpBridge bridge) {
        this.context = context;
        this.bridge = bridge;
        this.patchedCacheFile = new File(context.getCacheDir(), "xlikes_patched.bin");
    }

    public static void start(Application app, Context context, ClassLoader loader) {
        try {
            OkHttpBridge bridge = OkHttpBridge.create(loader);
            HookRuntime runtime = new HookRuntime(context, bridge);
            runtime.init();
            XposedBridge.log(TAG + ": attached to " + Config.TARGET_PKG
                    + " (" + runtime.xVersion + ") via " + runtime.hookTarget
                    + " requestBodyReader=" + bridge.hasRequestBodyReader()
                    + " diag=[" + bridge.getRequestBodyReaderDiag() + "]");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": failed to initialize: " + t);
        }
    }

    private void init() {
        try {
            xVersion = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            xVersion = "unknown";
        }
        hookTarget = bridge.getTargetMethod().getDeclaringClass().getSimpleName()
                + "." + bridge.getTargetMethod().getName();

        loadPatchedCache();
        installHook();

        bg.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                pollProviderAndReport();
            }
        }, 0L, 30L, TimeUnit.SECONDS);
    }

    private void loadPatchedCache() {
        synchronized (patchedFileLock) {
            long[] cached = IdStore.readSortedIds(patchedCacheFile);
            for (long id : cached) {
                if (id > 0) {
                    patchedIds.add(id);
                }
            }
        }
    }

    private void scheduleSavePatchedCache() {
        if (!patchedSaveQueued.compareAndSet(false, true)) {
            return;
        }
        bg.schedule(new Runnable() {
            @Override
            public void run() {
                patchedSaveQueued.set(false);
                savePatchedCacheNow();
            }
        }, 2L, TimeUnit.SECONDS);
    }

    private void savePatchedCacheNow() {
        synchronized (patchedFileLock) {
            try {
                long[] snapshot = IdStore.mergeAndDeduplicate(new long[0], patchedIds);
                IdStore.writeSortedIds(patchedCacheFile, snapshot);
            } catch (Throwable ignored) {
            }
        }
    }

    private void pollProviderAndReport() {
        try {
            Bundle cfg = context.getContentResolver().call(
                    SyncProvider.BASE_URI, SyncProvider.METHOD_GET_CONFIG, null, null);
            if (cfg != null) {
                enabled = cfg.getBoolean(Config.K_ENABLED, true);
                guardUnfavorite = cfg.getBoolean(Config.K_GUARD_UNFAVORITE, true);
                pushLikes = cfg.getBoolean(Config.K_PUSH_LIKES, true);
                showToast = cfg.getBoolean(Config.K_SHOW_TOAST, true);
                long remoteVer = cfg.getLong(Config.K_IDS_VERSION, 0L);
                if (remoteVer != loadedIdsVersion) {
                    reloadIdsFromProvider(remoteVer);
                }
            }
        } catch (Throwable t) {
            lastError = "provider config: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        reportStatsNow();
    }

    private void reloadIdsFromProvider(long remoteVer) {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(
                SyncProvider.IDS_URI, "r")) {
            if (pfd == null) {
                return;
            }
            try (FileInputStream fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                long[] next = IdStore.readFromStream(fis);
                sortedIds = next;
                loadedIdsVersion = remoteVer;
                lastError = "";
                XposedBridge.log(TAG + ": loaded " + next.length + " IDs (v" + remoteVer + ")");
            }
        } catch (Throwable t) {
            lastError = "load ids.bin: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            XposedBridge.log(TAG + ": " + lastError);
        }
    }

    private void reportStatsNow() {
        try {
            Bundle stats = new Bundle();
            stats.putBoolean(Config.S_HOOK_ACTIVE, true);
            stats.putString(Config.S_X_VERSION, xVersion);
            stats.putString(Config.S_HOOK_TARGET, hookTarget);
            stats.putLong(Config.S_RESPONSES_SCANNED, responsesScanned.get());
            stats.putLong(Config.S_TWEETS_PATCHED, tweetsPatched.get());
            stats.putLong(Config.S_UNFAV_BLOCKED, unfavBlocked.get());
            stats.putLong(Config.S_LIKES_PUSHED, likesPushed.get());
            stats.putInt(Config.S_PATCHED_CACHE_SIZE, patchedIds.size());
            stats.putString(Config.S_LAST_ERROR, lastError);
            stats.putLong(Config.S_LAST_HEARTBEAT_TS, System.currentTimeMillis());
            stats.putString(Config.S_LAST_ACCOUNT_ID, lastAccountId);
            context.getContentResolver().call(
                    SyncProvider.BASE_URI, SyncProvider.METHOD_REPORT_STATS, null, stats);
        } catch (Throwable ignored) {
        }
    }

    private void installHook() {
        XposedBridge.hookMethod(bridge.getTargetMethod(), new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (!enabled) {
                    return;
                }
                try {
                    Object req = bridge.getCallRequest(param.thisObject);
                    if (req == null) {
                        return;
                    }
                    String url = bridge.getRequestUrl(req);
                    boolean isGql = OkHttpBridge.isGraphQlApiUrl(url);
                    boolean isRestFav = isRestFavoriteUrl(url);
                    if (!isGql && !isRestFav) {
                        return;
                    }
                    String reqUid = OkHttpBridge.extractAccountIdFromHeaders(
                            bridge.getRequestHeader(req, "Authorization"),
                            bridge.getRequestHeader(req, "Cookie"),
                            bridge.getRequestHeader(req, "x-act-as-user-id"));
                    if (!reqUid.isEmpty()) {
                        lastAccountId = reqUid;
                    }
                    String method = bridge.getRequestMethod(req);
                    String body = "POST".equalsIgnoreCase(method) ? bridge.readRequestBodySafely(req) : "";
                    String op = OkHttpBridge.extractGraphQlOperation(url).toLowerCase(Locale.ROOT);
                    if (op.isEmpty() && isGql) {
                        String fromBody = GraphQlLikePatcher.extractOperationName(body);
                        if (fromBody.isEmpty()) {
                            fromBody = GraphQlLikePatcher.extractOperationName(url);
                        }
                        op = fromBody.toLowerCase(Locale.ROOT);
                    }
                    boolean unfav = isUnfavoriteOp(op) || isRestUnfavoriteUrl(url);
                    boolean fav = !unfav && (isFavoriteOp(op) || isRestFavoriteCreateUrl(url));
                    long tid = (unfav || fav) ? extractIdFromPayload(body, url) : -1L;

                    String action = "IGNORED";
                    if (unfav) {
                        if (guardUnfavorite && tid > 0 && patchedIds.contains(tid)) {
                            param.setObjectExtra(EXTRA_BLOCKED, Boolean.TRUE);
                            param.setResult(bridge.buildBlockedUnfavoriteResponse(req));
                            unfavBlocked.incrementAndGet();
                            if (showToast) {
                                showToastMsg("已保护历史归档点赞，阻止误取消");
                            }
                            scheduleReportStats();
                            action = "BLOCKED";
                        } else if (!guardUnfavorite) {
                            action = "GUARD_OFF";
                        } else {
                            action = "NOT_IN_PATCHED";
                        }
                    } else if (fav && tid > 0) {
                        param.setObjectExtra(EXTRA_FAV_ID, Long.valueOf(tid));
                        String uidToUse = !reqUid.isEmpty() ? reqUid : lastAccountId;
                        if (!uidToUse.isEmpty()) {
                            param.setObjectExtra(EXTRA_ACCOUNT_ID, uidToUse);
                        }
                        action = "FAV_TRACKED";
                    }

                    if ((fav || unfav) && "POST".equalsIgnoreCase(method)) {
                        String err = bridge.getLastReqReadError();
                        String preview = (tid <= 0 && !body.isEmpty())
                                ? " body=" + body.substring(0, Math.min(120, body.length()))
                                : "";
                        XposedBridge.log(TAG + ": POST " + stripQuery(url)
                                + " op=" + (op.isEmpty() ? "-" : op)
                                + " bodyLen=" + body.length()
                                + " tid=" + tid
                                + " action=" + action
                                + preview
                                + (err.isEmpty() ? "" : " reqErr=" + err));
                    }
                } catch (Throwable t) {
                    lastError = "beforeHook: " + t.getClass().getSimpleName();
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!enabled || param.hasThrowable()
                        || Boolean.TRUE.equals(param.getObjectExtra(EXTRA_BLOCKED))) {
                    return;
                }
                Object resp = param.getResult();
                if (resp == null) {
                    return;
                }
                try {
                    Object favObj = param.getObjectExtra(EXTRA_FAV_ID);
                    if (favObj instanceof Long) {
                        long favId = ((Long) favObj).longValue();
                        int code = bridge.getResponseCode(resp);
                        if (code >= 200 && code < 300) {
                            liveAddedIds.add(favId);
                            if (patchedIds.remove(favId)) {
                                scheduleSavePatchedCache();
                            }
                            if (pushLikes) {
                                Object acctObj = param.getObjectExtra(EXTRA_ACCOUNT_ID);
                                String favUid = acctObj instanceof String ? (String) acctObj : lastAccountId;
                                likesPushed.incrementAndGet();
                                pushLikeToProvider(favId, favUid != null ? favUid : "");
                                XposedBridge.log(TAG + ": pushed new like " + favId
                                        + " uid=" + (favUid != null && !favUid.isEmpty() ? favUid : "-")
                                        + " (http " + code + ")");
                            }
                            scheduleReportStats();
                        }
                    }

                    if (sortedIds.length == 0 && liveAddedIds.isEmpty()) {
                        return;
                    }
                    String url = bridge.getResponseUrl(resp);
                    if (!OkHttpBridge.isGraphQlApiUrl(url)) {
                        return;
                    }
                    String json = bridge.peekJsonBodyIfEligible(resp, MAX_JSON_BYTES);
                    if (json == null) {
                        return;
                    }
                    responsesScanned.incrementAndGet();

                    Set<Long> newlyPatched = new HashSet<Long>();
                    String patchedJson = GraphQlLikePatcher.patchResponseJson(json, idLookup, newlyPatched);
                    if (patchedJson != null && !newlyPatched.isEmpty()) {
                        param.setResult(bridge.replaceResponseBody(resp, patchedJson));
                        tweetsPatched.addAndGet(newlyPatched.size());
                        if (patchedIds.addAll(newlyPatched)) {
                            scheduleSavePatchedCache();
                        }
                        scheduleReportStats();
                    }
                } catch (Throwable t) {
                    lastError = "afterHook: " + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
            }
        });
    }

    private static boolean isUnfavoriteOp(String op) {
        return "unfavoritemutation".equals(op)
                || "unfavoritetweet".equals(op)
                || "unfavoritepost".equals(op)
                || "destroyfavorite".equals(op)
                || "unfavorite_tweet".equals(op);
    }

    private static boolean isFavoriteOp(String op) {
        return "favoritemutation".equals(op)
                || "favoritetweet".equals(op)
                || "favoritepost".equals(op)
                || "createfavorite".equals(op)
                || "favorite_tweet".equals(op);
    }

    private static boolean isRestFavoriteUrl(String url) {
        return isRestFavoriteCreateUrl(url) || isRestUnfavoriteUrl(url);
    }

    private static boolean isRestFavoriteCreateUrl(String url) {
        return url != null && url.contains("/1.1/favorites/create.json");
    }

    private static boolean isRestUnfavoriteUrl(String url) {
        return url != null && url.contains("/1.1/favorites/destroy.json");
    }

    private static String stripQuery(String url) {
        if (url == null) {
            return "";
        }
        int q = url.indexOf('?');
        return q >= 0 ? url.substring(0, q) : url;
    }

    private static long extractIdFromPayload(String body, String url) {
        long id = GraphQlLikePatcher.extractTweetId(body);
        if (id > 0) {
            return id;
        }
        return GraphQlLikePatcher.extractTweetId(url);
    }

    private void pushLikeToProvider(final long tweetId, final String accountId) {
        final String cleanUid = accountId != null ? accountId.trim() : "";
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Bundle extras = new Bundle();
                    if (!cleanUid.isEmpty()) {
                        extras.putString(Config.EXTRA_ACCOUNT_ID, cleanUid);
                    }
                    context.getContentResolver().call(
                            SyncProvider.BASE_URI,
                            SyncProvider.METHOD_PUSH_LIKE,
                            String.valueOf(tweetId),
                            extras);
                } catch (Throwable t) {
                    lastError = "push_like: " + t.getClass().getSimpleName();
                }
            }
        });
    }

    private void scheduleReportStats() {
        bg.execute(new Runnable() {
            @Override
            public void run() {
                reportStatsNow();
            }
        });
    }

    private void showToastMsg(final String msg) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
