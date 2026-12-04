package com.gdlm.xlikessync;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * What one tweet looked like: the text (or the fact that it is an image / video post), who wrote it
 * and when it was posted.
 *
 * The module never talks to the X API, so the only place this can come from is a GraphQL response
 * the hook already has in hand while it rewrites hearts. Entries are stored per tweet id and looked
 * up when the history page is drawn, which is why the id alone is not what gets shown: an id says
 * nothing about which tweet it was.
 */
public final class TweetMeta {

    public static final String MEDIA_NONE = "";
    public static final String MEDIA_PHOTO = "photo";
    public static final String MEDIA_VIDEO = "video";
    public final String text;
    public final String author;
    /** When the tweet was posted, in epoch millis. 0 when X never showed us the date. */
    public final long createdAt;
    public final String media;

    public TweetMeta(String text, String author, long createdAt, String media) {
        this.text = text != null ? text : "";
        this.author = author != null ? author : "";
        this.createdAt = Math.max(0L, createdAt);
        this.media = media != null ? media : MEDIA_NONE;
    }

    /**
     * True when a response has nothing left to teach us: a post keeps its body, its author and its
     * date forever, so every later sighting of the same id is a duplicate.
     */
    public boolean isComplete() {
        return !author.isEmpty() && createdAt > 0L && (!text.isEmpty() || !media.isEmpty());
    }

    /**
     * The single line the history page prints. Image-only and video-only posts have no text at all,
     * and a row that shows nothing but a timestamp is exactly the problem this replaces.
     */
    public String preview() {
        if (!text.isEmpty()) {
            return text;
        }
        if (MEDIA_PHOTO.equals(media)) {
            return "[图片]";
        }
        if (MEDIA_VIDEO.equals(media)) {
            return "[视频]";
        }
        return "";
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("t", text);
            obj.put("a", author);
            obj.put("d", createdAt);
            obj.put("m", media);
        } catch (Throwable ignored) {
        }
        return obj;
    }

    public static TweetMeta fromJson(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String text = cleanText(obj.optString("t", ""));
        String author = cleanText(obj.optString("a", ""));
        long created = obj.optLong("d", 0L);
        String media = obj.optString("m", "");
        if (text.isEmpty() && author.isEmpty() && created <= 0L && media.isEmpty()) {
            return null;
        }
        return new TweetMeta(text, author, created, media);
    }

    /** Collapses the line breaks X keeps in tweet text so the preview stays one line. */
    public static String cleanText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        boolean lastSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean space = Character.isWhitespace(c) || c == '\u2028' || c == '\u2029';
            if (space) {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                }
                lastSpace = true;
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') {
            end--;
        }
        sb.setLength(end);
        return sb.toString();
    }

    /**
     * Drops the shortened links X keeps at the end of a post.
     *
     * A post that is nothing but a picture or a video carries no words at all, only the t.co URLs of
     * its own media, and those would fill the preview line with something the reader cannot use.
     */
    public static String stripLinks(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return raw.replaceAll("https?://t\\.co/\\w+", " ");
    }

    /** Turns X's "Wed Oct 10 20:19:39 +0000 2018" into epoch millis. */
    public static long parseCreatedAt(String raw) {
        if (raw == null) {
            return 0L;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return 0L;
        }
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("EEE MMM dd HH:mm:ss Z yyyy", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = fmt.parse(trimmed);
            return date != null ? date.getTime() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}
