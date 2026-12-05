package com.gdlm.xlikessync.hook;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.widget.Toast;

import com.gdlm.xlikessync.Config;
import com.gdlm.xlikessync.HistoryStore;
import com.gdlm.xlikessync.IdStore;
import com.gdlm.xlikessync.SyncProvider;
import com.gdlm.xlikessync.TweetMeta;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Map;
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
    /** How many tweet bodies are remembered in memory while X is running. */
    private static final int META_CACHE_SIZE = 800;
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

    /**
     * The module writes gdlm_ids.bin into its own device-protected files dir, which LSPosed
     * makes readable here, so the hook can restore hearts even when the module process is
     * dead. The ContentProvider stays the refresh path: it owns syncing and the version
     * counter, and its file descriptor is authoritative whenever it answers.
     */
    private final File idsMirrorFile;
    private final File settingsCacheFile;
    private volatile boolean idsFromMirror = false;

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
    private final AtomicBoolean diagLogged = new AtomicBoolean(false);

    private final GraphQlLikePatcher.IdLookup idLookup = new GraphQlLikePatcher.IdLookup() {
        @Override
        public boolean contains(long id) {
            return IdStore.contains(sortedIds, id) || liveAddedIds.contains(id);
        }
    };

    /**
     * Bodies of the tweets this session walked past, newest last. A like is pushed a moment after
     * the timeline that showed it, so the text is normally still here when the history row that
     * references it is written; past the cap the oldest bodies are simply dropped.
     */
    private final Map<Long, JSONObject> metaCache = Collections.synchronizedMap(
            new LinkedHashMap<Long, JSONObject>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, JSONObject> eldest) {
                    return size() > META_CACHE_SIZE;
                }
            });

    private final GraphQlLikePatcher.MetaSink metaSink = new GraphQlLikePatcher.MetaSink() {
        @Override
        public void onTweet(long id, TweetMeta meta) {
            if (id <= 0L || meta == null) {
                return;
            }
            // No size check here: the map evicts its eldest entry on its own, and refusing new ids
            // once it looks full would freeze the cache for the rest of the session - the timeline
            // scrolls past new posts, none of them get in, and every like after that point is
            // recorded without its text.
            metaCache.put(id, meta.toJson());
        }
    };

    private HookRuntime(Context context, OkHttpBridge bridge) {
        this.context = context;
        this.bridge = bridge;
        this.patchedCacheFile = new File(context.getCacheDir(), "xlikes_patched.bin");
        this.settingsCacheFile = new File(context.getCacheDir(), "xlikes_settings.properties");
        File mirror = null;
        try {
            mirror = Config.idsFile(context);
        } catch (Throwable ignored) {
            mirror = null;
        }
        this.idsMirrorFile = mirror;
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
        // Prime from the module's own files so the very first GraphQL response of a cold start
        // is already patched, even if the module process is not running to answer the provider.
        loadSettingsCache();
        reloadIdsFromMirror();
        installHook();

        bg.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                pollProviderAndReport();
            }
        }, 0L, 30L, TimeUnit.SECONDS);

        // The provider poll above is the authoritative refresh path, but when the module is
        // force-stopped or frozen it never answers. Re-reading the mirror it leaves on disk is
        // cheap (one stat + a short read when the size changed), so it gets a tighter cadence
        // to keep hearts fresh while X stays open.
        bg.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                if (idsFromMirror) {
                    reloadIdsFromMirror();
                }
            }
        }, 5L, 10L, TimeUnit.SECONDS);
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
        Bundle cfg = null;
        try {
            cfg = context.getContentResolver().call(
                    SyncProvider.BASE_URI, SyncProvider.METHOD_GET_CONFIG, null, null);
        } catch (Throwable t) {
            lastError = "provider config: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        if (cfg != null) {
            enabled = cfg.getBoolean(Config.K_ENABLED, true);
            guardUnfavorite = cfg.getBoolean(Config.K_GUARD_UNFAVORITE, true);
            pushLikes = cfg.getBoolean(Config.K_PUSH_LIKES, true);
            showToast = cfg.getBoolean(Config.K_SHOW_TOAST, true);
            saveSettingsCache();
            long remoteVer = cfg.getLong(Config.K_IDS_VERSION, 0L);
            if (remoteVer != loadedIdsVersion) {
                reloadIdsFromProvider(remoteVer);
            }
        } else {
            // Provider unreachable: the module may have been force-stopped or frozen. Keep the
            // last known switches and fall back to the ids file the module already wrote.
            loadSettingsCache();
            reloadIdsFromMirror();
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
                idsFromMirror = false;
                lastError = "";
                XposedBridge.log(TAG + ": loaded " + next.length + " IDs (v" + remoteVer + ")");
            }
        } catch (Throwable t) {
            lastError = "load ids.bin: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            XposedBridge.log(TAG + ": " + lastError);
            reloadIdsFromMirror();
        }
    }

    /**
     * Restore hearts from the module's own ids.bin. Works without the module process, but the
     * file is only refreshed by a successful NAS sync, so it is a fallback and not the source
     * of truth: whenever the provider answers again its descriptor wins.
     */
    private volatile long mirrorSize = -1L;
    private volatile long mirrorMtime = -1L;

    private void reloadIdsFromMirror() {
        File mirror = idsMirrorFile;
        if (mirror == null || !mirror.isFile()) {
            return;
        }
        long size = mirror.length();
        long mtime = mirror.lastModified();
        if (size == mirrorSize && mtime == mirrorMtime) {
            return;
        }
        long[] next;
        try (FileInputStream fis = new FileInputStream(mirror)) {
            next = IdStore.readFromStream(fis);
        } catch (Throwable t) {
            if (!idsFromMirror) {
                lastError = "mirror ids.bin: " + t.getClass().getSimpleName() + ": " + t.getMessage();
                XposedBridge.log(TAG + ": " + lastError);
            }
            return;
        }
        if (next.length == sortedIds.length && Arrays.equals(next, sortedIds)) {
            return;
        }
        sortedIds = next;
        idsFromMirror = true;
        mirrorSize = size;
        mirrorMtime = mtime;
        XposedBridge.log(TAG + ": loaded " + next.length + " IDs from module storage");
    }

    private void loadSettingsCache() {
        if (!settingsCacheFile.isFile()) {
            return;
        }
        Properties props = new Properties();
        try (FileInputStream fis = new FileInputStream(settingsCacheFile)) {
            props.load(fis);
        } catch (Throwable ignored) {
            return;
        }
        enabled = readCacheBool(props, Config.K_ENABLED, enabled);
        guardUnfavorite = readCacheBool(props, Config.K_GUARD_UNFAVORITE, guardUnfavorite);
        pushLikes = readCacheBool(props, Config.K_PUSH_LIKES, pushLikes);
        showToast = readCacheBool(props, Config.K_SHOW_TOAST, showToast);
    }

    private static boolean readCacheBool(Properties props, String key, boolean fallback) {
        String raw = props.getProperty(key);
        if (raw == null) {
            return fallback;
        }
        return "true".equalsIgnoreCase(raw.trim()) || "1".equals(raw.trim());
    }

    private void saveSettingsCache() {
        Properties props = new Properties();
        props.setProperty(Config.K_ENABLED, Boolean.toString(enabled));
        props.setProperty(Config.K_GUARD_UNFAVORITE, Boolean.toString(guardUnfavorite));
        props.setProperty(Config.K_PUSH_LIKES, Boolean.toString(pushLikes));
        props.setProperty(Config.K_SHOW_TOAST, Boolean.toString(showToast));
        File tmp = new File(settingsCacheFile.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            props.store(fos, "cached by XLikesSync hook");
            fos.flush();
        } catch (Throwable ignored) {
            return;
        }
        // renameTo does not replace on every device, so drop the stale copy first; losing one
        // write only costs a poll cycle, and the provider repopulates it 30s later.
        if (!tmp.renameTo(settingsCacheFile)) {
            settingsCacheFile.delete();
            if (!tmp.renameTo(settingsCacheFile)) {
                tmp.delete();
            }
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
                    String reqUid = bridge.extractAccountIdFromRequest(req);
                    if (reqUid.isEmpty() && lastAccountId.isEmpty()) {
                        reqUid = readAccountIdFromXAppContext();
                    }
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
                            String blockUid = !reqUid.isEmpty() ? reqUid : lastAccountId;
                            flushTweetMeta(Collections.singleton(tid));
                            appendHistoryToProvider(
                                    HistoryStore.TYPE_UNFAV_BLOCKED,
                                    String.valueOf(tid),
                                    1,
                                    blockUid,
                                    (op.isEmpty() ? "Unfavorite" : op) + " · 已阻止误取消历史归档点赞");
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
                    String respUrl = bridge.getResponseUrl(resp);
                    boolean isGqlUrl = OkHttpBridge.isGraphQlApiUrl(respUrl);
                    boolean isRestUrl = isRestFavoriteUrl(respUrl);
                    String respUid = "";
                    if (isGqlUrl || isRestUrl) {
                        respUid = bridge.extractAccountIdFromResponse(resp);
                        if (respUid.isEmpty() && lastAccountId.isEmpty()) {
                            respUid = readAccountIdFromXAppContext();
                        }
                        if (!respUid.isEmpty() && !respUid.equals(lastAccountId)) {
                            lastAccountId = respUid;
                            scheduleReportStats();
                        }
                        if (diagLogged.compareAndSet(false, true)) {
                            XposedBridge.log(TAG + ": first API resp uid="
                                    + (lastAccountId.isEmpty() ? "-" : lastAccountId)
                                    + " headers=[" + bridge.debugHeaderNames(resp) + "]");
                        }
                    }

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
                                String extraUid = acctObj instanceof String ? ((String) acctObj).trim() : "";
                                String favUid = !respUid.isEmpty()
                                        ? respUid
                                        : (!extraUid.isEmpty()
                                                ? extraUid
                                                : (!lastAccountId.isEmpty() ? lastAccountId : readAccountIdFromXAppContext()));
                                likesPushed.incrementAndGet();
                                flushTweetMeta(Collections.singleton(favId));
                                pushLikeToProvider(favId, favUid);
                                XposedBridge.log(TAG + ": pushed new like " + favId
                                        + " uid=" + (favUid.isEmpty() ? "-" : favUid)
                                        + " (http " + code + ")");
                            }
                            scheduleReportStats();
                        }
                    }

                    if (sortedIds.length == 0 && liveAddedIds.isEmpty()) {
                        return;
                    }
                    if (!isGqlUrl) {
                        return;
                    }
                    String json = bridge.peekJsonBodyIfEligible(resp, MAX_JSON_BYTES);
                    if (json == null) {
                        return;
                    }
                    responsesScanned.incrementAndGet();

                    Set<Long> newlyPatched = new HashSet<Long>();
                    final List<Long> walkedIds = new ArrayList<Long>();
                    String patchedJson = GraphQlLikePatcher.patchResponseJson(json, idLookup, newlyPatched,
                            new GraphQlLikePatcher.MetaSink() {
                                @Override
                                public void onTweet(long id, TweetMeta meta) {
                                    metaSink.onTweet(id, meta);
                                    walkedIds.add(id);
                                }
                            });
                    if (patchedJson != null && !newlyPatched.isEmpty()) {
                        param.setResult(bridge.replaceResponseBody(resp, patchedJson));
                        tweetsPatched.addAndGet(newlyPatched.size());
                        if (patchedIds.addAll(newlyPatched)) {
                            scheduleSavePatchedCache();
                        }
                        String opName = OkHttpBridge.extractGraphQlOperation(respUrl);
                        String opLabel = opName.isEmpty() ? "GraphQL" : opName;
                        if (newlyPatched.size() <= 8) {
                            for (Long pid : newlyPatched) {
                                appendHistoryToProvider(
                                        HistoryStore.TYPE_PATCHED,
                                        String.valueOf(pid),
                                        1,
                                        lastAccountId,
                                        opLabel + " · 补亮红心");
                            }
                        } else {
                            Long firstId = newlyPatched.iterator().next();
                            appendHistoryToProvider(
                                    HistoryStore.TYPE_PATCHED,
                                    String.valueOf(firstId),
                                    newlyPatched.size(),
                                    lastAccountId,
                                    opLabel + " · 批量补亮 " + newlyPatched.size() + " 条");
                        }
                        scheduleReportStats();
                    }
                    // Keep the body of every archived tweet this response happened to carry, not
                    // just the ones whose heart had to be rewritten: that is what makes a row
                    // opened from the history page come back with its text.
                    Set<Long> metaIds = new HashSet<Long>();
                    for (Long walkedId : walkedIds) {
                        if (idLookup.contains(walkedId)) {
                            metaIds.add(walkedId);
                        }
                    }
                    flushTweetMeta(metaIds);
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

    /**
     * Hands the bodies of [ids] to the module, which is the only place that can store them: the
     * hook runs inside X and its own filesystem would be wiped with the app's data.
     */
    private void flushTweetMeta(final Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        final JSONObject batch = new JSONObject();
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            JSONObject meta = metaCache.get(id);
            if (meta == null) {
                continue;
            }
            try {
                batch.put(String.valueOf(id), meta);
            } catch (Throwable ignored) {
            }
        }
        if (batch.length() == 0) {
            return;
        }
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Bundle extras = new Bundle();
                    extras.putString(SyncProvider.EXTRA_TWEET_META_JSON, batch.toString());
                    context.getContentResolver().call(
                            SyncProvider.BASE_URI,
                            SyncProvider.METHOD_PUT_TWEET_META,
                            null,
                            extras);
                } catch (Throwable t) {
                    lastError = "tweet_meta: " + t.getClass().getSimpleName();
                }
            }
        });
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

    private void appendHistoryToProvider(
            final String type,
            final String tweetId,
            final int count,
            final String accountId,
            final String detail) {
        bg.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Bundle extras = new Bundle();
                    extras.putString(SyncProvider.EXTRA_HIST_TYPE, type);
                    extras.putString(SyncProvider.EXTRA_HIST_TWEET_ID, tweetId);
                    extras.putInt(SyncProvider.EXTRA_HIST_COUNT, count);
                    extras.putString(SyncProvider.EXTRA_HIST_ACCOUNT_ID, accountId != null ? accountId : "");
                    extras.putString(SyncProvider.EXTRA_HIST_DETAIL, detail);
                    context.getContentResolver().call(
                            SyncProvider.BASE_URI,
                            SyncProvider.METHOD_APPEND_HISTORY,
                            null,
                            extras);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private String readAccountIdFromXAppContext() {
        String[] prefNames = new String[]{
                "active_user_info",
                context.getPackageName() + "_preferences",
                "user_prefs",
                "current_account"
        };
        String[] keyCandidates = new String[]{
                "current_user_id",
                "active_user_id",
                "last_active_user_id",
                "authenticated_user_id"
        };
        for (String name : prefNames) {
            try {
                SharedPreferences sp = context.getSharedPreferences(name, Context.MODE_PRIVATE);
                Map<String, ?> all = sp.getAll();
                if (all == null || all.isEmpty()) {
                    continue;
                }
                for (String key : keyCandidates) {
                    Object val = all.get(key);
                    String uid = extractPositiveUid(val);
                    if (!uid.isEmpty()) {
                        return uid;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String extractPositiveUid(Object raw) {
        if (raw == null) {
            return "";
        }
        String s = String.valueOf(raw).trim();
        if (s.length() >= 5 && s.length() <= 20) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < '0' || c > '9') {
                    return "";
                }
            }
            return s;
        }
        return "";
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
