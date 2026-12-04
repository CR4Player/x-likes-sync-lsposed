package com.gdlm.xlikessync;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded tweet-id -> {@link TweetMeta} cache shared by the hook and the settings page.
 *
 * The hook owns the writes: it is the only component that ever sees a tweet body, and it hands
 * batches over through {@link SyncProvider}. The UI only reads, and only for the rows it is about
 * to draw. Keeping this out of {@link HistoryStore} means history rows stay small and a tweet body
 * is written once no matter how many times the row types reference it.
 */
public final class TweetMetaStore {

    public static final String FILENAME = "xlikes_tweet_meta.json";

    /** Roughly one timeline page cache per thousand likes; the file stays under ~1.5 MB. */
    private static final int MAX_ENTRIES = 2000;

    private static final Object LOCK = new Object();

    private TweetMetaStore() {
    }

    public static File file(Context ctx) {
        return new File(Config.deviceProtected(ctx).getFilesDir(), FILENAME);
    }

    /** Everything currently known, keyed by tweet id. Empty when the file is missing or broken. */
    public static Map<String, TweetMeta> snapshot(Context ctx) {
        if (ctx == null) {
            return Collections.emptyMap();
        }
        synchronized (LOCK) {
            JSONObject raw = loadRaw(ctx);
            Map<String, TweetMeta> out = new LinkedHashMap<String, TweetMeta>();
            Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                TweetMeta meta = TweetMeta.fromJson(raw.optJSONObject(key));
                if (meta != null) {
                    out.put(key, meta);
                }
            }
            return out;
        }
    }

    /** Merges one batch of {tweetId: meta} objects, dropping the oldest entries past the cap. */
    public static void merge(Context ctx, JSONObject incoming) {
        if (ctx == null || incoming == null || incoming.length() == 0) {
            return;
        }
        synchronized (LOCK) {
            JSONObject raw = loadRaw(ctx);
            Iterator<String> keys = incoming.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject meta = incoming.optJSONObject(key);
                if (meta != null) {
                    try {
                        raw.put(key, meta);
                    } catch (org.json.JSONException ignored) {
                        // A key the parser refuses simply does not get cached.
                    }
                }
            }
            if (raw.length() > MAX_ENTRIES) {
                List<String> ids = new ArrayList<String>();
                Iterator<String> all = raw.keys();
                while (all.hasNext()) {
                    ids.add(all.next());
                }
                for (int i = 0; i < ids.size() - MAX_ENTRIES; i++) {
                    raw.remove(ids.get(i));
                }
            }
            saveRaw(ctx, raw);
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) {
            return;
        }
        synchronized (LOCK) {
            File target = file(ctx);
            if (target.exists() && !target.delete()) {
                return;
            }
        }
    }

    private static JSONObject loadRaw(Context ctx) {
        File target = file(ctx);
        if (!target.isFile()) {
            return new JSONObject();
        }
        long size = target.length();
        if (size <= 0L) {
            return new JSONObject();
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(target);
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(size, 1 << 20));
            byte[] buf = new byte[8192];
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
            String json = new String(out.toByteArray(), StandardCharsets.UTF_8);
            return new JSONObject(json);
        } catch (Throwable ignored) {
            return new JSONObject();
        } finally {
            closeQuietly(in);
        }
    }

    private static void saveRaw(Context ctx, JSONObject raw) {
        File target = file(ctx);
        File tmp = new File(target.getParentFile(), FILENAME + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(raw.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
            out = null;
            if (!tmp.renameTo(target)) {
                // renameTo does not replace on every filesystem; drop the stale file first.
                if (!target.delete() || !tmp.renameTo(target)) {
                    return;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuietly(out);
            if (tmp.exists()) {
                tmp.delete();
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Throwable ignored) {
        }
    }
}
