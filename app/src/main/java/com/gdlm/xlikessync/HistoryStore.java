package com.gdlm.xlikessync;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded persistent history log (patched likes, blocked unfavorites, and NAS push events). */
public final class HistoryStore {

    public static final String FILENAME = "xlikes_history.json";
    public static final int MAX_RECORDS = 300;

    public static final String TYPE_PATCHED = "PATCHED";
    public static final String TYPE_UNFAV_BLOCKED = "UNFAV_BLOCKED";
    public static final String TYPE_PUSH_OK = "PUSH_OK";
    public static final String TYPE_PUSH_REJECTED = "PUSH_REJECTED";
    public static final String TYPE_PUSH_FAILED = "PUSH_FAILED";

    private static final Object LOCK = new Object();

    private HistoryStore() {
    }

    public static final class Entry {
        public final long ts;
        public final String type;
        public final String tweetId;
        public final int count;
        public final String accountId;
        public final String detail;

        public Entry(long ts, String type, String tweetId, int count, String accountId, String detail) {
            this.ts = ts;
            this.type = type != null ? type : "";
            this.tweetId = tweetId != null ? tweetId : "";
            this.count = Math.max(1, count);
            this.accountId = accountId != null ? accountId : "";
            this.detail = detail != null ? detail : "";
        }
    }

    public static File file(Context ctx) {
        return new File(Config.deviceProtected(ctx).getFilesDir(), FILENAME);
    }

    public static void append(Context ctx, String type, String tweetId, int count, String accountId, String detail) {
        if (ctx == null || type == null || type.isEmpty()) {
            return;
        }
        Entry item = new Entry(System.currentTimeMillis(), type, tweetId, count, accountId, detail);
        synchronized (LOCK) {
            File target = file(ctx);
            List<Entry> cur = loadFromFile(target);
            List<Entry> next = new ArrayList<Entry>(Math.min(MAX_RECORDS, cur.size() + 1));
            next.add(item);
            for (int i = 0; i < cur.size() && next.size() < MAX_RECORDS; i++) {
                next.add(cur.get(i));
            }
            writeToFile(target, next);
        }
    }

    public static List<Entry> loadAll(Context ctx) {
        if (ctx == null) {
            return Collections.emptyList();
        }
        synchronized (LOCK) {
            return loadFromFile(file(ctx));
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) {
            return;
        }
        synchronized (LOCK) {
            File target = file(ctx);
            if (target.exists()) {
                target.delete();
            }
        }
    }

    public static List<Entry> parseJson(String json) {
        List<Entry> out = new ArrayList<Entry>();
        if (json == null || json.trim().isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length() && out.size() < MAX_RECORDS; i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                long ts = obj.optLong("ts", 0L);
                String type = obj.optString("type", "").trim();
                String tweetId = obj.optString("tweet_id", "").trim();
                int count = obj.optInt("count", 1);
                String accountId = obj.optString("account_id", "").trim();
                String detail = obj.optString("detail", "");
                if (!type.isEmpty()) {
                    out.add(new Entry(ts, type, tweetId, count, accountId, detail));
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static String toJson(List<Entry> entries) {
        JSONArray arr = new JSONArray();
        if (entries != null) {
            for (int i = 0; i < entries.size() && i < MAX_RECORDS; i++) {
                Entry e = entries.get(i);
                if (e == null) {
                    continue;
                }
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("ts", e.ts);
                    obj.put("type", e.type);
                    obj.put("tweet_id", e.tweetId);
                    obj.put("count", e.count);
                    obj.put("account_id", e.accountId);
                    obj.put("detail", e.detail);
                    arr.put(obj);
                } catch (Throwable ignored) {
                }
            }
        }
        return arr.toString();
    }

    private static List<Entry> loadFromFile(File f) {
        if (f == null || !f.isFile()) {
            return Collections.emptyList();
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return parseJson(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
    }

    private static void writeToFile(File target, List<Entry> list) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(toJson(list).getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (IOException ignored) {
            if (tmp.exists()) {
                tmp.delete();
            }
            return;
        }
        if (!tmp.renameTo(target)) {
            target.delete();
            tmp.renameTo(target);
        }
    }
}
