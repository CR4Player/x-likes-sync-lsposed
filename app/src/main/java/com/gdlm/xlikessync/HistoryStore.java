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
    /** How many entries are kept when the user has not picked a size. */
    public static final int DEFAULT_MAX_RECORDS = 300;
    public static final int MIN_MAX_RECORDS = 100;
    /** Hard ceiling, so a bad preference value cannot make every append rewrite a huge file. */
    public static final int HARD_MAX_RECORDS = 2000;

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
            int limit = maxRecords(ctx);
            List<Entry> next = new ArrayList<Entry>(Math.min(limit, cur.size() + 1));
            Entry row = folded(cur, item);
            next.add(row);
            for (int i = 0; i < cur.size() && next.size() < limit; i++) {
                Entry old = cur.get(i);
                if (sameRow(old, item)) {
                    continue;
                }
                next.add(old);
            }
            writeToFile(target, next);
        }
    }

    /**
     * One row per post and kind of event.
     *
     * The same heart gets rewritten again and again - X forgets the flag, a second device opens the
     * same timeline, a cached timeline is replayed - and a list where one post appears five times is
     * a list nobody reads. Folding the repeats keeps the total in {@code count}, so the row still
     * says how often it happened.
     */
    private static Entry folded(List<Entry> cur, Entry item) {
        int total = item.count;
        String accountId = item.accountId;
        for (Entry old : cur) {
            if (sameRow(old, item)) {
                total += old.count;
                if (accountId.isEmpty()) {
                    accountId = old.accountId;
                }
            }
        }
        return new Entry(item.ts, item.type, item.tweetId, total, accountId, item.detail);
    }

    private static boolean sameRow(Entry a, Entry b) {
        return a.tweetId != null && !a.tweetId.isEmpty()
                && a.tweetId.equals(b.tweetId)
                && a.type.equals(b.type);
    }

    public static List<Entry> loadAll(Context ctx) {
        if (ctx == null) {
            return Collections.emptyList();
        }
        synchronized (LOCK) {
            List<Entry> all = loadFromFile(file(ctx));
            int limit = maxRecords(ctx);
            if (all.size() <= limit) {
                return all;
            }
            return new ArrayList<Entry>(all.subList(0, limit));
        }
    }

    /** Parsed cap the user picked in settings, clamped to a usable range. */
    public static int maxRecords(Context ctx) {
        int picked = DEFAULT_MAX_RECORDS;
        if (ctx != null) {
            try {
                picked = Config.prefs(ctx).getInt(Config.K_HISTORY_MAX, DEFAULT_MAX_RECORDS);
            } catch (Throwable ignored) {
                picked = DEFAULT_MAX_RECORDS;
            }
        }
        return Math.max(MIN_MAX_RECORDS, Math.min(HARD_MAX_RECORDS, picked));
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
            for (int i = 0; i < arr.length() && out.size() < HARD_MAX_RECORDS; i++) {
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
            for (int i = 0; i < entries.size() && i < HARD_MAX_RECORDS; i++) {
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
