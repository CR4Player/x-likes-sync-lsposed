package com.gdlm.xlikessync;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compact sorted-long[] binary store for Tweet IDs and like.js text parser.
 *
 * Format: 4-byte ASCII "GDLM" + int32 version (1) + int32 count (N) + N * big-endian int64.
 */
public final class IdStore {

    public static final int VERSION = 1;
    private static final byte[] MAGIC = new byte[]{'G', 'D', 'L', 'M'};
    private static final int MAX_COUNT = 50_000_000;

    private static final Pattern JSON_TWEET_ID_RE =
            Pattern.compile("\"(?:tweetId|id)\"\\s*:\\s*\"(\\d{5,25})\"");
    private static final Pattern STATUS_URL_RE =
            Pattern.compile("/status/(\\d{5,25})");
    private static final Pattern PLAIN_LINE_ID_RE =
            Pattern.compile("^\\d{10,25}$");

    private IdStore() {
    }

    public static void ensureExists(File file) throws IOException {
        if (file.isFile() && file.length() >= 12) {
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        writeSortedIds(file, new long[0]);
    }

    public static void writeSortedIds(File file, long[] sortedIds) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        long[] ids = sortedIds == null ? new long[0] : sortedIds;
        File tmp = new File(parent, file.getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp), 64 * 1024))) {
            out.write(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(ids.length);
            for (long id : ids) {
                out.writeLong(id);
            }
            out.flush();
        }
        if (file.exists() && !file.delete()) {
            // Fall through to renameTo, which replaces on POSIX/Android.
        }
        if (!tmp.renameTo(file)) {
            throw new IOException("Failed to rename temp store to " + file.getAbsolutePath());
        }
    }

    public static long[] readSortedIds(File file) {
        if (file == null || !file.isFile() || file.length() < 12) {
            return new long[0];
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            return readFromStream(fis);
        } catch (Throwable ignored) {
            return new long[0];
        }
    }

    public static long[] readFromStream(InputStream in) throws IOException {
        if (in == null) {
            return new long[0];
        }
        DataInputStream dis = new DataInputStream(new BufferedInputStream(in, 64 * 1024));
        byte[] magic = new byte[4];
        try {
            dis.readFully(magic);
        } catch (EOFException e) {
            return new long[0];
        }
        if (!Arrays.equals(magic, MAGIC)) {
            throw new IOException("Invalid IdStore magic");
        }
        int version = dis.readInt();
        if (version != VERSION) {
            throw new IOException("Unsupported IdStore version: " + version);
        }
        int count = dis.readInt();
        if (count < 0 || count > MAX_COUNT) {
            throw new IOException("Invalid IdStore count: " + count);
        }
        long[] out = new long[count];
        for (int i = 0; i < count; i++) {
            out[i] = dis.readLong();
        }
        return out;
    }

    public static boolean contains(long[] sorted, long id) {
        return sorted != null && sorted.length > 0 && id > 0 && Arrays.binarySearch(sorted, id) >= 0;
    }

    public static long[] sortAndDeduplicate(long[] raw, int length) {
        if (raw == null || length <= 0) {
            return new long[0];
        }
        int valid = 0;
        for (int i = 0; i < length; i++) {
            if (raw[i] > 0) {
                raw[valid++] = raw[i];
            }
        }
        if (valid == 0) {
            return new long[0];
        }
        Arrays.sort(raw, 0, valid);
        int unique = 1;
        for (int i = 1; i < valid; i++) {
            if (raw[i] != raw[unique - 1]) {
                raw[unique++] = raw[i];
            }
        }
        return Arrays.copyOf(raw, unique);
    }

    public static long[] mergeAndDeduplicate(long[] base, Collection<Long> extra) {
        int baseLen = base == null ? 0 : base.length;
        int extraLen = extra == null ? 0 : extra.size();
        if (baseLen == 0 && extraLen == 0) {
            return new long[0];
        }
        long[] merged = new long[baseLen + extraLen];
        int pos = 0;
        if (base != null) {
            System.arraycopy(base, 0, merged, 0, baseLen);
            pos = baseLen;
        }
        if (extra != null) {
            for (Long v : extra) {
                if (v != null && v > 0) {
                    merged[pos++] = v;
                }
            }
        }
        return sortAndDeduplicate(merged, pos);
    }

    public static long parsePositiveLong(String s) {
        if (s == null) {
            return -1L;
        }
        String t = s.trim();
        if (t.isEmpty() || t.length() > 19) {
            return -1L;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') {
                return -1L;
            }
        }
        try {
            long val = Long.parseLong(t);
            return val > 0 ? val : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** Extract positive Tweet IDs from X official like.js, JSON, status URLs, or plain ID lists. */
    public static Set<Long> parseLikeJsText(String text) {
        Set<Long> out = new LinkedHashSet<Long>();
        if (text == null || text.trim().isEmpty()) {
            return out;
        }
        Matcher mJson = JSON_TWEET_ID_RE.matcher(text);
        while (mJson.find()) {
            long id = parsePositiveLong(mJson.group(1));
            if (id > 0) {
                out.add(id);
            }
        }
        Matcher mUrl = STATUS_URL_RE.matcher(text);
        while (mUrl.find()) {
            long id = parsePositiveLong(mUrl.group(1));
            if (id > 0) {
                out.add(id);
            }
        }
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            String tok = line.trim();
            if (PLAIN_LINE_ID_RE.matcher(tok).matches()) {
                long id = parsePositiveLong(tok);
                if (id > 0) {
                    out.add(id);
                }
            }
        }
        return out;
    }
}
