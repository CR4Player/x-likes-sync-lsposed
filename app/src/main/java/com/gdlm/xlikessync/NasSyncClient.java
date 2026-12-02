package com.gdlm.xlikessync;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** HTTP client syncing Tweet IDs with gallery-dl-manager's /api/archive/twitter-ids. */
public final class NasSyncClient {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 25_000;
    private static final int PUSH_BATCH_SIZE = 2000;
    private static final int MAX_RESP_BYTES = 512 * 1024;

    private static final Object SYNC_LOCK = new Object();
    private static final Object FILE_LOCK = new Object();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BG_SYNC_QUEUED = new AtomicBoolean(false);

    private NasSyncClient() {
    }

    public static final class SyncResult {
        public final boolean ok;
        public final boolean notModified;
        public final int httpCode;
        public final int count;
        public final String message;

        public SyncResult(boolean ok, boolean notModified, int httpCode, int count, String message) {
            this.ok = ok;
            this.notModified = notModified;
            this.httpCode = httpCode;
            this.count = count;
            this.message = message;
        }
    }

    public static final class ParsedPayload {
        public final String etag;
        public final long[] sortedIds;

        public ParsedPayload(String etag, long[] sortedIds) {
            this.etag = etag;
            this.sortedIds = sortedIds;
        }
    }

    public static final class ProfileInfo {
        public final int id;
        public final String name;
        public final boolean isDefault;
        public final int count;
        public final String archiveName;
        public final String accountId;
        public final String accountHandle;
        public final boolean identityReady;

        public ProfileInfo(
                int id,
                String name,
                boolean isDefault,
                int count,
                String archiveName,
                String accountId,
                String accountHandle,
                boolean identityReady) {
            this.id = id;
            this.name = name;
            this.isDefault = isDefault;
            this.count = count;
            this.archiveName = archiveName;
            this.accountId = accountId;
            this.accountHandle = accountHandle;
            this.identityReady = identityReady;
        }

        public String displayLabel() {
            StringBuilder sb = new StringBuilder(name);
            if (isDefault) {
                sb.append(" (默认)");
            }
            if (!accountHandle.isEmpty()) {
                sb.append(" · @").append(accountHandle);
            } else if (!accountId.isEmpty()) {
                sb.append(" · UID ").append(accountId);
            }
            return sb.toString();
        }
    }

    public static final class ProfilesResult {
        public final boolean ok;
        public final int httpCode;
        public final List<ProfileInfo> profiles;
        public final String message;

        public ProfilesResult(boolean ok, int httpCode, List<ProfileInfo> profiles, String message) {
            this.ok = ok;
            this.httpCode = httpCode;
            this.profiles = profiles != null ? profiles : Collections.<ProfileInfo>emptyList();
            this.message = message;
        }
    }

    public static final class PendingEntry {
        public final String accountId;
        public final String tweetId;

        public PendingEntry(String accountId, String tweetId) {
            this.accountId = accountId != null ? accountId : "";
            this.tweetId = tweetId != null ? tweetId : "";
        }
    }

    private static final class PostResult {
        final int httpCode;
        final String reason;
        final String profileName;
        final String error;

        PostResult(int httpCode, String reason, String profileName, String error) {
            this.httpCode = httpCode;
            this.reason = reason != null ? reason : "";
            this.profileName = profileName != null ? profileName : "";
            this.error = error != null ? error : "";
        }

        boolean isOk() {
            return httpCode >= 200 && httpCode < 300;
        }
    }

    public static String encodePendingEntry(String accountId, long tweetId) {
        String cleanUid = accountId != null ? accountId.trim() : "";
        return cleanUid.isEmpty() ? String.valueOf(tweetId) : (cleanUid + ":" + tweetId);
    }

    public static PendingEntry parsePendingEntry(String raw) {
        if (raw == null) {
            return new PendingEntry("", "");
        }
        String trimmed = raw.trim();
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            String uid = trimmed.substring(0, colon).trim();
            long tid = IdStore.parsePositiveLong(trimmed.substring(colon + 1));
            return tid > 0 ? new PendingEntry(uid, String.valueOf(tid)) : new PendingEntry("", "");
        }
        long tid = IdStore.parsePositiveLong(trimmed);
        return tid > 0 ? new PendingEntry("", String.valueOf(tid)) : new PendingEntry("", "");
    }

    public static List<ProfileInfo> parseProfilesJson(String json) {
        List<ProfileInfo> out = new ArrayList<ProfileInfo>();
        if (json == null || json.trim().isEmpty()) {
            return out;
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("profiles");
            if (arr == null) {
                return out;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                int id = obj.optInt("id", 0);
                if (id <= 0) {
                    continue;
                }
                String name = obj.optString("name", "档案 #" + id).trim();
                if (name.isEmpty()) {
                    name = "档案 #" + id;
                }
                boolean isDefault = obj.optBoolean("is_default", false);
                int count = obj.optInt("count", 0);
                String archiveName = obj.optString("archive_name", "");
                String accountId = obj.optString("account_id", "").trim();
                String accountHandle = obj.optString("account_handle", "").trim();
                if (accountHandle.startsWith("@")) {
                    accountHandle = accountHandle.substring(1).trim();
                }
                boolean identityReady = obj.has("identity_ready")
                        ? obj.optBoolean("identity_ready", false)
                        : (!accountId.isEmpty() || !accountHandle.isEmpty());
                out.add(new ProfileInfo(id, name, isDefault, count, archiveName,
                        accountId, accountHandle, identityReady));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static List<ProfileInfo> loadCachedProfiles(SharedPreferences sp) {
        if (sp == null) {
            return Collections.emptyList();
        }
        return parseProfilesJson(sp.getString(Config.K_PROFILES_CACHE_JSON, ""));
    }

    public static ProfilesResult fetchProfiles(Context ctx) {
        SharedPreferences sp = Config.prefs(ctx);
        String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
        String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
        if (server.isEmpty() || token.isEmpty()) {
            return new ProfilesResult(false, 0, loadCachedProfiles(sp), "未配置 NAS 地址或 Token");
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(server + "/api/archive/twitter-profiles");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = readStreamUtf8Capped(stream, MAX_RESP_BYTES);
            if (code >= 200 && code < 300) {
                List<ProfileInfo> list = parseProfilesJson(body);
                sp.edit().putString(Config.K_PROFILES_CACHE_JSON, body).apply();
                return new ProfilesResult(true, code, list, "已获取 " + list.size() + " 个服务器凭据");
            }
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                return new ProfilesResult(false, code, loadCachedProfiles(sp),
                        "Token 校验失败: HTTP " + code);
            }
            return new ProfilesResult(false, code, loadCachedProfiles(sp), "获取凭据列表失败: HTTP " + code);
        } catch (Throwable t) {
            return new ProfilesResult(false, 0, loadCachedProfiles(sp),
                    "连接失败: " + t.getClass().getSimpleName());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static ProfilesResult testConnection(Context ctx) {
        ProfilesResult res = fetchProfiles(ctx);
        if (res.ok) {
            return new ProfilesResult(
                    true,
                    res.httpCode,
                    res.profiles,
                    "连接成功，已发现 " + res.profiles.size() + " 个 Twitter 凭据");
        }
        return res;
    }

    private static boolean isAccountSelectedForDisplay(SharedPreferences sp, String accountId) {
        if (!sp.getBoolean(Config.K_PROFILE_FILTER_CUSTOM, false)) {
            return true;
        }
        Set<Integer> selected = Config.parseProfileIdCsv(sp.getString(Config.K_SELECTED_PROFILE_IDS, ""));
        if (selected.isEmpty()) {
            return false;
        }
        if (accountId == null || accountId.trim().isEmpty()) {
            return false;
        }
        String cleanUid = accountId.trim();
        List<ProfileInfo> profiles = loadCachedProfiles(sp);
        if (profiles.isEmpty()) {
            return true;
        }
        ProfileInfo matched = null;
        for (ProfileInfo p : profiles) {
            if (cleanUid.equals(p.accountId)) {
                matched = p;
                break;
            }
        }
        if (matched == null) {
            return true;
        }
        return selected.contains(matched.id);
    }

    public static void syncIfDueAsync(final Context ctx) {
        final SharedPreferences sp = Config.prefs(ctx);
        int intervalMin = sp.getInt(Config.K_SYNC_INTERVAL_MIN, 30);
        if (intervalMin <= 0) {
            return;
        }
        String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
        String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
        if (server.isEmpty() || token.isEmpty()) {
            return;
        }
        long lastTs = sp.getLong(Config.K_LAST_SYNC_TS, 0L);
        long intervalMs = intervalMin * 60_000L;
        if (System.currentTimeMillis() - lastTs < intervalMs) {
            return;
        }
        if (!BG_SYNC_QUEUED.compareAndSet(false, true)) {
            return;
        }
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    syncNow(ctx, false);
                } finally {
                    BG_SYNC_QUEUED.set(false);
                }
            }
        });
    }

    public static void pushLikeAsync(final Context ctx, final long tweetId) {
        pushLikeAsync(ctx, tweetId, "");
    }

    public static void pushLikeAsync(final Context ctx, final long tweetId, final String accountId) {
        if (tweetId <= 0) {
            return;
        }
        final String cleanUid = accountId != null ? accountId.trim() : "";
        final String tidStr = String.valueOf(tweetId);
        final SharedPreferences sp = Config.prefs(ctx);
        if (cleanUid.isEmpty()) {
            String msg = "未检测到当前 X 账号 UID，已跳过回传";
            sp.edit().putString(Config.K_LAST_PUSH_STATUS, msg).apply();
            HistoryStore.append(ctx, HistoryStore.TYPE_PUSH_REJECTED, tidStr, 1, "", msg);
            return;
        }
        final String pendingEntry = encodePendingEntry(cleanUid, tweetId);

        if (isAccountSelectedForDisplay(sp, cleanUid)) {
            persistSingleLocalId(ctx, sp, tweetId);
        }

        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
                String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
                if (server.isEmpty() || token.isEmpty()) {
                    addPendingId(sp, pendingEntry);
                    String msg = "未配置 NAS，已加入待补传队列";
                    sp.edit().putString(Config.K_LAST_PUSH_STATUS, msg).apply();
                    HistoryStore.append(ctx, HistoryStore.TYPE_PUSH_FAILED, tidStr, 1, cleanUid, msg);
                    return;
                }
                try {
                    PostResult pr = postIds(
                            server, token, Collections.singletonList(tidStr), "browser", cleanUid, "", 0);
                    if (pr.isOk()) {
                        if (isAccountSelectedForDisplay(sp, cleanUid)) {
                            persistSingleLocalId(ctx, sp, tweetId);
                        }
                        String target = !pr.profileName.isEmpty() ? pr.profileName : ("UID " + cleanUid);
                        String msg = "已回传至「" + target + "」";
                        sp.edit().putString(Config.K_LAST_PUSH_STATUS, msg).apply();
                        HistoryStore.append(ctx, HistoryStore.TYPE_PUSH_OK, tidStr, 1, cleanUid, msg);
                    } else if (pr.httpCode == HttpURLConnection.HTTP_FORBIDDEN) {
                        String detail = !pr.error.isEmpty()
                                ? pr.error
                                : ("UID " + cleanUid + " 未匹配服务器凭据，已拒绝回传");
                        sp.edit().putString(Config.K_LAST_PUSH_STATUS, detail).apply();
                        HistoryStore.append(
                                ctx, HistoryStore.TYPE_PUSH_REJECTED, tidStr, 1, cleanUid, detail);
                    } else {
                        addPendingId(sp, pendingEntry);
                        String msg = "回传失败已排队 (HTTP " + pr.httpCode + ")";
                        sp.edit().putString(Config.K_LAST_PUSH_STATUS, msg).apply();
                        HistoryStore.append(
                                ctx, HistoryStore.TYPE_PUSH_FAILED, tidStr, 1, cleanUid, msg);
                    }
                } catch (Throwable t) {
                    addPendingId(sp, pendingEntry);
                    String msg = "网络异常已排队: " + t.getClass().getSimpleName();
                    sp.edit().putString(Config.K_LAST_PUSH_STATUS, msg).apply();
                    HistoryStore.append(ctx, HistoryStore.TYPE_PUSH_FAILED, tidStr, 1, cleanUid, msg);
                }
            }
        });
    }

    private static void persistSingleLocalId(Context ctx, SharedPreferences sp, long tweetId) {
        synchronized (FILE_LOCK) {
            try {
                File f = Config.idsFile(ctx);
                long[] cur = IdStore.readSortedIds(f);
                if (!IdStore.contains(cur, tweetId)) {
                    long[] next = IdStore.mergeAndDeduplicate(cur, Collections.singletonList(tweetId));
                    IdStore.writeSortedIds(f, next);
                    long ver = sp.getLong(Config.K_IDS_VERSION, 0L) + 1L;
                    sp.edit()
                            .putLong(Config.K_IDS_VERSION, ver)
                            .putInt(Config.K_IDS_COUNT, next.length)
                            .apply();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public static SyncResult importLocalIds(Context ctx, Collection<Long> ids, boolean uploadToNas) {
        return importLocalIds(ctx, ids, uploadToNas, null);
    }

    public static SyncResult importLocalIds(
            Context ctx,
            Collection<Long> ids,
            boolean uploadToNas,
            ProfileInfo targetProfile) {
        if (ids == null || ids.isEmpty()) {
            return new SyncResult(false, false, 0, Config.prefs(ctx).getInt(Config.K_IDS_COUNT, 0),
                    "未解析到有效的 Tweet ID");
        }
        int totalCount;
        synchronized (FILE_LOCK) {
            try {
                File f = Config.idsFile(ctx);
                long[] cur = IdStore.readSortedIds(f);
                long[] next = IdStore.mergeAndDeduplicate(cur, ids);
                IdStore.writeSortedIds(f, next);
                totalCount = next.length;
                SharedPreferences sp = Config.prefs(ctx);
                long ver = sp.getLong(Config.K_IDS_VERSION, 0L) + 1L;
                sp.edit()
                        .putLong(Config.K_IDS_VERSION, ver)
                        .putInt(Config.K_IDS_COUNT, totalCount)
                        .putString(Config.K_LAST_SYNC_STATUS, "本地导入成功，共 " + totalCount + " 条")
                        .apply();
            } catch (IOException e) {
                return new SyncResult(false, false, 0, 0, "写入本地缓存失败: " + e.getMessage());
            }
        }

        if (!uploadToNas) {
            return new SyncResult(true, false, 0, totalCount,
                    "已导入本地缓存，当前共 " + totalCount + " 条");
        }

        SharedPreferences sp = Config.prefs(ctx);
        String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
        String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
        if (server.isEmpty() || token.isEmpty()) {
            return new SyncResult(true, false, 0, totalCount,
                    "已导入本地缓存（未配置 NAS，跳过上传），共 " + totalCount + " 条");
        }

        ProfileInfo resolved = targetProfile;
        if (resolved == null) {
            ProfilesResult profRes = fetchProfiles(ctx);
            List<ProfileInfo> candidates = profRes.profiles;
            for (ProfileInfo p : candidates) {
                if (p.identityReady && p.isDefault) {
                    resolved = p;
                    break;
                }
            }
            if (resolved == null) {
                for (ProfileInfo p : candidates) {
                    if (p.identityReady) {
                        resolved = p;
                        break;
                    }
                }
            }
        }
        if (resolved == null || !resolved.identityReady) {
            return new SyncResult(true, false, 0, totalCount,
                    "已导入本地缓存；请先在 NAS 绑定该凭据的 X UID / @handle 后再上传");
        }

        List<String> list = new ArrayList<String>(ids.size());
        for (Long id : ids) {
            if (id != null && id > 0) {
                list.add(String.valueOf(id));
            }
        }
        try {
            for (int i = 0; i < list.size(); i += PUSH_BATCH_SIZE) {
                int end = Math.min(i + PUSH_BATCH_SIZE, list.size());
                PostResult pr = postIds(
                        server,
                        token,
                        list.subList(i, end),
                        "archive_js",
                        resolved.accountId,
                        resolved.accountHandle,
                        resolved.id);
                if (!pr.isOk()) {
                    String errDetail = !pr.error.isEmpty() ? pr.error : ("HTTP " + pr.httpCode);
                    return new SyncResult(true, false, pr.httpCode, totalCount,
                            "本地已导入 " + ids.size() + " 条，上传 NAS 失败：" + errDetail);
                }
            }
            return new SyncResult(true, false, 200, totalCount,
                    "已导入 " + ids.size() + " 条并同步至「" + resolved.name + "」（本地共 " + totalCount + " 条）");
        } catch (IOException e) {
            return new SyncResult(true, false, 0, totalCount,
                    "本地已导入，上传 NAS 失败: " + e.getMessage());
        }
    }

    public static SyncResult syncNow(Context ctx, boolean force) {
        synchronized (SYNC_LOCK) {
            SharedPreferences sp = Config.prefs(ctx);
            String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
            String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
            int curCount = sp.getInt(Config.K_IDS_COUNT, 0);
            if (server.isEmpty() || token.isEmpty()) {
                String msg = "未配置 NAS 地址或 Token";
                sp.edit().putString(Config.K_LAST_SYNC_STATUS, msg).apply();
                return new SyncResult(false, false, 0, curCount, msg);
            }

            // Step A: Refresh server profile directory for identity & display filtering.
            fetchProfiles(ctx);

            // Step B: Flush pending offline/failed pushes per account before pulling.
            flushPendingPushes(ctx, sp, server, token);

            boolean customFilter = sp.getBoolean(Config.K_PROFILE_FILTER_CUSTOM, false);
            Set<Integer> selectedProfiles = Config.parseProfileIdCsv(
                    sp.getString(Config.K_SELECTED_PROFILE_IDS, ""));
            long now = System.currentTimeMillis();

            if (customFilter && selectedProfiles.isEmpty()) {
                synchronized (FILE_LOCK) {
                    try {
                        IdStore.writeSortedIds(Config.idsFile(ctx), new long[0]);
                    } catch (IOException ignored) {
                    }
                    long ver = sp.getLong(Config.K_IDS_VERSION, 0L) + 1L;
                    String msg = "未勾选任何凭据（本地展示已清空）";
                    sp.edit()
                            .putLong(Config.K_IDS_VERSION, ver)
                            .putInt(Config.K_IDS_COUNT, 0)
                            .putLong(Config.K_LAST_SYNC_TS, now)
                            .putString(Config.K_ETAG, "")
                            .putString(Config.K_LAST_SYNC_STATUS, msg)
                            .apply();
                    return new SyncResult(true, false, 200, 0, msg);
                }
            }

            String endpoint = server + "/api/archive/twitter-ids";
            if (customFilter) {
                endpoint += "?profile_ids=" + Config.formatProfileIdCsv(selectedProfiles);
            }

            // Step C: Pull filtered or unified IDs from NAS.
            HttpURLConnection conn = null;
            try {
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestProperty("Authorization", "Bearer " + token);
                conn.setRequestProperty("Accept", "application/json");
                String etag = (sp.getString(Config.K_ETAG, "") + "").trim();
                if (!force && !etag.isEmpty()) {
                    conn.setRequestProperty("If-None-Match", "\"" + etag + "\"");
                }

                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    String msg = "已是最新 (304)，共 " + curCount + " 条";
                    sp.edit()
                            .putLong(Config.K_LAST_SYNC_TS, now)
                            .putString(Config.K_LAST_SYNC_STATUS, msg)
                            .apply();
                    return new SyncResult(true, true, 304, curCount, msg);
                }
                if (code < 200 || code >= 300) {
                    String msg = "同步失败: HTTP " + code;
                    sp.edit().putString(Config.K_LAST_SYNC_STATUS, msg).apply();
                    return new SyncResult(false, false, code, curCount, msg);
                }

                ParsedPayload parsed;
                try (Reader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8), 64 * 1024)) {
                    parsed = parseIdsPayload(reader);
                }

                int totalCount;
                synchronized (FILE_LOCK) {
                    Set<String> pending = Config.getPendingPushIds(sp);
                    List<Long> extra = new ArrayList<Long>(pending.size());
                    for (String s : pending) {
                        PendingEntry entry = parsePendingEntry(s);
                        long v = IdStore.parsePositiveLong(entry.tweetId);
                        if (v > 0 && isAccountSelectedForDisplay(sp, entry.accountId)) {
                            extra.add(v);
                        }
                    }
                    long[] finalIds = extra.isEmpty()
                            ? parsed.sortedIds
                            : IdStore.mergeAndDeduplicate(parsed.sortedIds, extra);
                    IdStore.writeSortedIds(Config.idsFile(ctx), finalIds);
                    totalCount = finalIds.length;
                    long ver = sp.getLong(Config.K_IDS_VERSION, 0L) + 1L;
                    SharedPreferences.Editor ed = sp.edit()
                            .putLong(Config.K_IDS_VERSION, ver)
                            .putInt(Config.K_IDS_COUNT, totalCount)
                            .putLong(Config.K_LAST_SYNC_TS, now)
                            .putString(Config.K_LAST_SYNC_STATUS, "同步成功，共 " + totalCount + " 条");
                    if (parsed.etag != null && !parsed.etag.isEmpty()) {
                        ed.putString(Config.K_ETAG, parsed.etag);
                    }
                    ed.apply();
                }
                return new SyncResult(true, false, code, totalCount, "同步成功，共 " + totalCount + " 条");
            } catch (Throwable t) {
                String err = t.getClass().getSimpleName() + ": " + t.getMessage();
                String msg = "连接 NAS 失败: " + err;
                sp.edit().putString(Config.K_LAST_SYNC_STATUS, msg).apply();
                return new SyncResult(false, false, 0, curCount, msg);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
    }

    private static void flushPendingPushes(Context ctx, SharedPreferences sp, String server, String token) {
        Set<String> pending;
        synchronized (FILE_LOCK) {
            pending = Config.getPendingPushIds(sp);
        }
        if (pending.isEmpty()) {
            return;
        }

        List<String> toRemove = new ArrayList<String>();
        Map<String, List<String>> rawByUid = new LinkedHashMap<String, List<String>>();
        Map<String, List<String>> tidsByUid = new LinkedHashMap<String, List<String>>();

        for (String raw : pending) {
            PendingEntry entry = parsePendingEntry(raw);
            if (entry.tweetId.isEmpty() || entry.accountId.isEmpty()) {
                toRemove.add(raw);
                continue;
            }
            List<String> rawList = rawByUid.get(entry.accountId);
            if (rawList == null) {
                rawList = new ArrayList<String>();
                rawByUid.put(entry.accountId, rawList);
                tidsByUid.put(entry.accountId, new ArrayList<String>());
            }
            rawList.add(raw);
            tidsByUid.get(entry.accountId).add(entry.tweetId);
        }

        try {
            for (Map.Entry<String, List<String>> group : tidsByUid.entrySet()) {
                String uid = group.getKey();
                List<String> tids = group.getValue();
                List<String> raws = rawByUid.get(uid);
                for (int i = 0; i < tids.size(); i += PUSH_BATCH_SIZE) {
                    int end = Math.min(i + PUSH_BATCH_SIZE, tids.size());
                    List<String> chunkTids = tids.subList(i, end);
                    PostResult pr = postIds(
                            server, token, chunkTids, "browser", uid, "", 0);
                    if (pr.isOk()) {
                        toRemove.addAll(raws.subList(i, end));
                        String target = !pr.profileName.isEmpty() ? pr.profileName : ("UID " + uid);
                        HistoryStore.append(
                                ctx,
                                HistoryStore.TYPE_PUSH_OK,
                                chunkTids.get(0),
                                chunkTids.size(),
                                uid,
                                "离线补传 " + chunkTids.size() + " 条至「" + target + "」");
                    } else if (pr.httpCode == HttpURLConnection.HTTP_FORBIDDEN) {
                        toRemove.addAll(raws.subList(i, end));
                        String detail = !pr.error.isEmpty()
                                ? pr.error
                                : ("UID " + uid + " 未匹配服务器凭据，已放弃补传");
                        sp.edit().putString(Config.K_LAST_PUSH_STATUS, detail).apply();
                        HistoryStore.append(
                                ctx,
                                HistoryStore.TYPE_PUSH_REJECTED,
                                chunkTids.get(0),
                                chunkTids.size(),
                                uid,
                                detail);
                    } else {
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (!toRemove.isEmpty()) {
            synchronized (FILE_LOCK) {
                Set<String> cur = Config.getPendingPushIds(sp);
                cur.removeAll(toRemove);
                sp.edit().putStringSet(Config.K_PENDING_PUSH_IDS, cur).apply();
            }
        }
    }

    private static void addPendingId(SharedPreferences sp, String entry) {
        synchronized (FILE_LOCK) {
            Set<String> cur = Config.getPendingPushIds(sp);
            if (cur.add(entry)) {
                sp.edit().putStringSet(Config.K_PENDING_PUSH_IDS, cur).apply();
            }
        }
    }

    private static PostResult postIds(
            String server,
            String token,
            List<String> ids,
            String source,
            String accountId,
            String accountHandle,
            int profileId) throws IOException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("add", new JSONArray(ids));
            payload.put("source", source);
            if (accountId != null && !accountId.trim().isEmpty()) {
                payload.put("account_id", accountId.trim());
            }
            if (accountHandle != null && !accountHandle.trim().isEmpty()) {
                payload.put("account_handle", accountHandle.trim());
            }
            if (profileId > 0) {
                payload.put("profile_id", profileId);
            }
        } catch (Exception e) {
            throw new IOException("Failed to serialize JSON", e);
        }
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = null;
        try {
            URL url = new URL(server + "/api/archive/twitter-ids");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body);
                os.flush();
            }
            int code = conn.getResponseCode();
            String respText = readStreamUtf8Capped(
                    code >= 400 ? conn.getErrorStream() : conn.getInputStream(), 64 * 1024);
            String reason = "";
            String profileName = "";
            String error = "";
            if (!respText.isEmpty()) {
                try {
                    JSONObject obj = new JSONObject(respText);
                    reason = obj.optString("reason", "");
                    profileName = obj.optString("profile_name", "");
                    error = obj.optString("error", "");
                } catch (Throwable ignored) {
                }
            }
            return new PostResult(code, reason, profileName, error);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readStreamUtf8Capped(InputStream is, int maxBytes) {
        if (is == null) {
            return "";
        }
        try (InputStream stream = is) {
            StringBuilder sb = new StringBuilder();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while (total < maxBytes && (n = stream.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                total += n;
                sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
            return sb.toString();
        } catch (IOException ignored) {
            return "";
        }
    }

    /**
     * Lightweight streaming parser for {"count":N,"etag":"...","ids":[...]} that avoids
     * allocating 100k+ String objects inside org.json.JSONArray.
     */
    public static ParsedPayload parseIdsPayload(Reader reader) throws IOException {
        JsonCursor cur = new JsonCursor(reader);
        String etag = "";
        int cap = 1024;
        long[] ids = new long[cap];
        int len = 0;

        if (!cur.skipWsTo('{')) {
            throw new IOException("Expected JSON object");
        }
        while (true) {
            int ch = cur.nextNonWs();
            if (ch == -1 || ch == '}') {
                break;
            }
            if (ch == ',') {
                continue;
            }
            if (ch != '"') {
                throw new IOException("Expected key string in JSON object");
            }
            String key = cur.readString();
            if (!cur.skipWsTo(':')) {
                throw new IOException("Expected ':' after key " + key);
            }
            if ("etag".equals(key)) {
                int vch = cur.nextNonWs();
                if (vch == '"') {
                    etag = cur.readString();
                } else {
                    cur.unread(vch);
                    cur.skipValue();
                }
            } else if ("ids".equals(key)) {
                int vch = cur.nextNonWs();
                if (vch == '[') {
                    while (true) {
                        int ich = cur.nextNonWs();
                        if (ich == -1 || ich == ']') {
                            break;
                        }
                        if (ich == ',') {
                            continue;
                        }
                        long id;
                        if (ich == '"') {
                            id = cur.readLongString();
                        } else if (ich >= '0' && ich <= '9') {
                            cur.unread(ich);
                            id = cur.readBarePositiveLong();
                        } else {
                            cur.unread(ich);
                            cur.skipValue();
                            id = -1L;
                        }
                        if (id > 0) {
                            if (len == ids.length) {
                                int nextCap = ids.length < 1_000_000 ? ids.length * 2 : ids.length + 250_000;
                                ids = Arrays.copyOf(ids, nextCap);
                            }
                            ids[len++] = id;
                        }
                    }
                } else {
                    cur.unread(vch);
                    cur.skipValue();
                }
            } else {
                cur.skipValue();
            }
        }
        return new ParsedPayload(etag, IdStore.sortAndDeduplicate(ids, len));
    }

    private static final class JsonCursor {
        private final Reader reader;
        private int pushed = -2;

        JsonCursor(Reader reader) {
            this.reader = reader;
        }

        int read() throws IOException {
            if (pushed != -2) {
                int c = pushed;
                pushed = -2;
                return c;
            }
            return reader.read();
        }

        void unread(int c) {
            pushed = c;
        }

        int nextNonWs() throws IOException {
            while (true) {
                int c = read();
                if (c == -1) {
                    return -1;
                }
                if (c != ' ' && c != '\n' && c != '\r' && c != '\t') {
                    return c;
                }
            }
        }

        boolean skipWsTo(char target) throws IOException {
            int c = nextNonWs();
            return c == target;
        }

        String readString() throws IOException {
            StringBuilder sb = new StringBuilder();
            while (true) {
                int c = read();
                if (c == -1 || c == '"') {
                    break;
                }
                if (c == '\\') {
                    int esc = read();
                    if (esc == -1) {
                        break;
                    }
                    switch (esc) {
                        case '"':
                        case '\\':
                        case '/':
                            sb.append((char) esc);
                            break;
                        case 'b':
                            sb.append('\b');
                            break;
                        case 'f':
                            sb.append('\f');
                            break;
                        case 'n':
                            sb.append('\n');
                            break;
                        case 'r':
                            sb.append('\r');
                            break;
                        case 't':
                            sb.append('\t');
                            break;
                        case 'u':
                            char[] hex = new char[4];
                            for (int i = 0; i < 4; i++) {
                                int h = read();
                                hex[i] = h == -1 ? '0' : (char) h;
                            }
                            try {
                                sb.append((char) Integer.parseInt(new String(hex), 16));
                            } catch (NumberFormatException ignored) {
                            }
                            break;
                        default:
                            sb.append((char) esc);
                            break;
                    }
                } else {
                    sb.append((char) c);
                }
            }
            return sb.toString();
        }

        long readLongString() throws IOException {
            long val = 0L;
            int digits = 0;
            boolean valid = true;
            while (true) {
                int c = read();
                if (c == -1 || c == '"') {
                    break;
                }
                if (valid && c >= '0' && c <= '9' && digits < 19) {
                    long next = val * 10L + (c - '0');
                    if (next < val) {
                        valid = false;
                    } else {
                        val = next;
                        digits++;
                    }
                } else {
                    valid = false;
                }
            }
            return (valid && digits > 0 && val > 0) ? val : -1L;
        }

        long readBarePositiveLong() throws IOException {
            long val = 0L;
            int digits = 0;
            boolean valid = true;
            while (true) {
                int c = read();
                if (c >= '0' && c <= '9') {
                    if (valid && digits < 19) {
                        long next = val * 10L + (c - '0');
                        if (next < val) {
                            valid = false;
                        } else {
                            val = next;
                            digits++;
                        }
                    } else {
                        valid = false;
                    }
                } else {
                    if (c != -1) {
                        unread(c);
                    }
                    break;
                }
            }
            return (valid && digits > 0 && val > 0) ? val : -1L;
        }

        void skipValue() throws IOException {
            int c = nextNonWs();
            if (c == -1) {
                return;
            }
            if (c == '"') {
                readString();
                return;
            }
            if (c == '{' || c == '[') {
                int depth = 1;
                while (depth > 0) {
                    int n = read();
                    if (n == -1) {
                        return;
                    }
                    if (n == '"') {
                        readString();
                    } else if (n == '{' || n == '[') {
                        depth++;
                    } else if (n == '}' || n == ']') {
                        depth--;
                    }
                }
                return;
            }
            while (true) {
                int n = read();
                if (n == -1 || n == ',' || n == '}' || n == ']' || n == ' ' || n == '\n' || n == '\r' || n == '\t') {
                    if (n != -1) {
                        unread(n);
                    }
                    return;
                }
            }
        }
    }
}
