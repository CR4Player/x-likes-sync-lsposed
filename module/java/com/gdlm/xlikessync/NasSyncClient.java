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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** HTTP client syncing Tweet IDs with gallery-dl-manager's /api/archive/twitter-ids. */
public final class NasSyncClient {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 25_000;
    private static final int PUSH_BATCH_SIZE = 2000;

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
        if (tweetId <= 0) {
            return;
        }
        final String tidStr = String.valueOf(tweetId);
        // Immediately persist into local ids.bin so restarts or refreshes see it right away.
        synchronized (FILE_LOCK) {
            try {
                File f = Config.idsFile(ctx);
                long[] cur = IdStore.readSortedIds(f);
                if (!IdStore.contains(cur, tweetId)) {
                    long[] next = IdStore.mergeAndDeduplicate(cur, Arrays.asList(tweetId));
                    IdStore.writeSortedIds(f, next);
                    SharedPreferences sp = Config.prefs(ctx);
                    long ver = sp.getLong(Config.K_IDS_VERSION, 0L) + 1L;
                    sp.edit()
                            .putLong(Config.K_IDS_VERSION, ver)
                            .putInt(Config.K_IDS_COUNT, next.length)
                            .apply();
                }
            } catch (Throwable ignored) {
            }
        }

        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                SharedPreferences sp = Config.prefs(ctx);
                String server = Config.normalizeServerUrl(sp.getString(Config.K_SERVER_URL, ""));
                String token = (sp.getString(Config.K_SYNC_TOKEN, "") + "").trim();
                if (server.isEmpty() || token.isEmpty()) {
                    addPendingId(sp, tidStr);
                    return;
                }
                try {
                    int code = postIds(server, token, Arrays.asList(tidStr), "browser");
                    if (code < 200 || code >= 300) {
                        addPendingId(sp, tidStr);
                    }
                } catch (Throwable t) {
                    addPendingId(sp, tidStr);
                }
            }
        });
    }

    public static SyncResult importLocalIds(Context ctx, Collection<Long> ids, boolean uploadToNas) {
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

        List<String> list = new ArrayList<String>(ids.size());
        for (Long id : ids) {
            if (id != null && id > 0) {
                list.add(String.valueOf(id));
            }
        }
        try {
            for (int i = 0; i < list.size(); i += PUSH_BATCH_SIZE) {
                int end = Math.min(i + PUSH_BATCH_SIZE, list.size());
                int code = postIds(server, token, list.subList(i, end), "archive_js");
                if (code < 200 || code >= 300) {
                    return new SyncResult(true, false, code, totalCount,
                            "本地已导入 " + ids.size() + " 条，上传 NAS 返回 HTTP " + code);
                }
            }
            return new SyncResult(true, false, 200, totalCount,
                    "已导入 " + ids.size() + " 条并同步至 NAS（总计 " + totalCount + " 条）");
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

            // Step A: Flush pending offline/failed pushes before pulling.
            flushPendingPushes(sp, server, token);

            // Step B: Pull unified IDs from NAS.
            HttpURLConnection conn = null;
            try {
                URL url = new URL(server + "/api/archive/twitter-ids");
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
                long now = System.currentTimeMillis();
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
                        long v = IdStore.parsePositiveLong(s);
                        if (v > 0) {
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

    private static void flushPendingPushes(SharedPreferences sp, String server, String token) {
        Set<String> pending;
        synchronized (FILE_LOCK) {
            pending = Config.getPendingPushIds(sp);
        }
        if (pending.isEmpty()) {
            return;
        }
        List<String> list = new ArrayList<String>(pending);
        List<String> flushed = new ArrayList<String>();
        try {
            for (int i = 0; i < list.size(); i += PUSH_BATCH_SIZE) {
                int end = Math.min(i + PUSH_BATCH_SIZE, list.size());
                List<String> chunk = list.subList(i, end);
                int code = postIds(server, token, chunk, "browser");
                if (code >= 200 && code < 300) {
                    flushed.addAll(chunk);
                } else {
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (!flushed.isEmpty()) {
            synchronized (FILE_LOCK) {
                Set<String> cur = Config.getPendingPushIds(sp);
                cur.removeAll(flushed);
                sp.edit().putStringSet(Config.K_PENDING_PUSH_IDS, cur).apply();
            }
        }
    }

    private static void addPendingId(SharedPreferences sp, String idStr) {
        synchronized (FILE_LOCK) {
            Set<String> cur = Config.getPendingPushIds(sp);
            if (cur.add(idStr)) {
                sp.edit().putStringSet(Config.K_PENDING_PUSH_IDS, cur).apply();
            }
        }
    }

    private static int postIds(String server, String token, List<String> ids, String source) throws IOException {
        JSONObject payload = new JSONObject();
        try {
            payload.put("add", new JSONArray(ids));
            payload.put("source", source);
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
            drainQuietly(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            return code;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void drainQuietly(InputStream is) {
        if (is == null) {
            return;
        }
        try {
            byte[] buf = new byte[1024];
            while (is.read(buf) != -1) {
                // drain
            }
            is.close();
        } catch (IOException ignored) {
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
