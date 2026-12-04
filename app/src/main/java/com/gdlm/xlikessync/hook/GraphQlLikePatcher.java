package com.gdlm.xlikessync.hook;

import com.gdlm.xlikessync.IdStore;
import com.gdlm.xlikessync.TweetMeta;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure JSON & GraphQL payload helper:
 * - Patches favorited=false -> true only on tweet objects whose own rest_id/id_str matches.
 * - Extracts operationName and tweet_id from FavoriteMutation / UnfavoriteMutation requests,
 *   including stringified JSON variables ({"variables":"{\"tweet_id\":\"...\"}"}).
 */
public final class GraphQlLikePatcher {

    private static final int MAX_DEPTH = 64;
    private static final String[] ID_KEYS = {
            "tweet_id", "post_id", "tweetId", "postId", "rest_id", "id"
    };
    private static final Pattern REQ_TWEET_ID_RE = Pattern.compile(
            "\\\\?\"(?:tweet_id|post_id|tweetId|postId|rest_id)\\\\?\"\\s*:\\s*(?:\\\\?\")?(\\d{5,25})");
    private static final Pattern FORM_ID_RE =
            Pattern.compile("(?:^|[?&])id=(\\d{5,25})(?:&|$)");
    private static final Pattern OP_NAME_RE = Pattern.compile(
            "\\\\?\"operationName\\\\?\"\\s*:\\s*\\\\?\"([A-Za-z0-9_]+)\\\\?\"");

    public interface IdLookup {
        boolean contains(long id);
    }

    /** Receives the tweet bodies seen while walking a response, so they can be remembered. */
    public interface MetaSink {
        void onTweet(long id, TweetMeta meta);
    }

    private GraphQlLikePatcher() {
    }

    public static String extractOperationName(String bodyOrQuery) {
        if (bodyOrQuery == null || bodyOrQuery.isEmpty()) {
            return "";
        }
        String direct = matchOpName(bodyOrQuery);
        if (!direct.isEmpty()) {
            return direct;
        }
        if (bodyOrQuery.indexOf('%') >= 0) {
            try {
                String decoded = URLDecoder.decode(bodyOrQuery, StandardCharsets.UTF_8.name());
                return matchOpName(decoded);
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String matchOpName(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("{")) {
            try {
                JSONObject root = new JSONObject(trimmed);
                String op = optStringStrict(root, "operationName");
                if (op != null && !op.trim().isEmpty()) {
                    return op.trim();
                }
            } catch (Throwable ignored) {
            }
        }
        Matcher m = OP_NAME_RE.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        if (text.contains("UnfavoriteMutation") || text.contains("unfavorite_tweet")) {
            return "UnfavoriteMutation";
        }
        if (text.contains("FavoriteMutation") || text.contains("favorite_tweet")) {
            return "FavoriteMutation";
        }
        return "";
    }

    public static long extractTweetId(String bodyOrQuery) {
        if (bodyOrQuery == null || bodyOrQuery.isEmpty()) {
            return -1L;
        }
        long direct = matchTweetId(bodyOrQuery);
        if (direct > 0) {
            return direct;
        }
        if (bodyOrQuery.indexOf('%') >= 0) {
            try {
                String decoded = URLDecoder.decode(bodyOrQuery, StandardCharsets.UTF_8.name());
                return matchTweetId(decoded);
            } catch (Throwable ignored) {
            }
        }
        return -1L;
    }

    private static long matchTweetId(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("{")) {
            long fromJson = extractIdFromJsonPayload(trimmed);
            if (fromJson > 0) {
                return fromJson;
            }
        }
        Matcher m = REQ_TWEET_ID_RE.matcher(text);
        if (m.find()) {
            return IdStore.parsePositiveLong(m.group(1));
        }
        Matcher f = FORM_ID_RE.matcher(text);
        if (f.find()) {
            return IdStore.parsePositiveLong(f.group(1));
        }
        return -1L;
    }

    private static long extractIdFromJsonPayload(String jsonText) {
        try {
            JSONObject root = new JSONObject(jsonText);
            Object vars = root.opt("variables");
            if (vars instanceof JSONObject) {
                long v = extractIdFromObject((JSONObject) vars);
                if (v > 0) {
                    return v;
                }
            } else if (vars instanceof String) {
                String vStr = ((String) vars).trim();
                if (vStr.startsWith("{")) {
                    long v = extractIdFromObject(new JSONObject(vStr));
                    if (v > 0) {
                        return v;
                    }
                }
            }
            return extractIdFromObject(root);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static long extractIdFromObject(JSONObject obj) {
        if (obj == null) {
            return -1L;
        }
        for (String key : ID_KEYS) {
            long id = IdStore.parsePositiveLong(optStringStrict(obj, key));
            if (id > 0) {
                return id;
            }
        }
        return -1L;
    }

    /**
     * Returns modified JSON string if any tweet object's favorited state changed from false to true,
     * or null if no changes are needed.
     */
    public static String patchResponseJson(String json, IdLookup lookup, Set<Long> newlyPatchedOut) {
        return patchResponseJson(json, lookup, newlyPatchedOut, null);
    }

    /**
     * Same as {@link #patchResponseJson(String, IdLookup, Set)} but also reports every tweet body it
     * walks past to [metaSink]. The walk already visits each node, so remembering the bodies costs
     * nothing beyond the field reads.
     */
    public static String patchResponseJson(
            String json, IdLookup lookup, Set<Long> newlyPatchedOut, MetaSink metaSink) {
        if (json == null || lookup == null || !json.contains("\"favorited\"")) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(json);
            boolean modified = walkObject(root, lookup, newlyPatchedOut, metaSink, 0);
            return modified ? root.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean walkObject(
            JSONObject obj, IdLookup lookup, Set<Long> newlyPatchedOut, MetaSink metaSink, int depth) {
        if (obj == null || depth > MAX_DEPTH) {
            return false;
        }
        boolean modified = false;

        long ownId = IdStore.parsePositiveLong(optStringStrict(obj, "rest_id"));
        if (ownId <= 0) {
            ownId = IdStore.parsePositiveLong(optStringStrict(obj, "id_str"));
        }
        if (metaSink != null && ownId > 0) {
            TweetMeta meta = readMeta(obj);
            if (meta != null) {
                metaSink.onTweet(ownId, meta);
            }
        }
        if (ownId > 0 && lookup.contains(ownId)) {
            JSONObject perspective = obj.optJSONObject("perspective");
            if (patchFavoritedFlag(perspective)) {
                modified = true;
                if (newlyPatchedOut != null) {
                    newlyPatchedOut.add(ownId);
                }
            }
            JSONObject legacy = obj.optJSONObject("legacy");
            if (patchFavoritedFlag(legacy)) {
                modified = true;
                if (newlyPatchedOut != null) {
                    newlyPatchedOut.add(ownId);
                }
            }
            if (patchFavoritedFlag(obj)) {
                modified = true;
                if (newlyPatchedOut != null) {
                    newlyPatchedOut.add(ownId);
                }
            }
        }

        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            Object child = obj.opt(k);
            if (child instanceof JSONObject) {
                if (walkObject((JSONObject) child, lookup, newlyPatchedOut, metaSink, depth + 1)) {
                    modified = true;
                }
            } else if (child instanceof JSONArray) {
                if (walkArray((JSONArray) child, lookup, newlyPatchedOut, metaSink, depth + 1)) {
                    modified = true;
                }
            }
        }
        return modified;
    }

    private static boolean walkArray(
            JSONArray arr, IdLookup lookup, Set<Long> newlyPatchedOut, MetaSink metaSink, int depth) {
        if (arr == null || depth > MAX_DEPTH) {
            return false;
        }
        boolean modified = false;
        for (int i = 0; i < arr.length(); i++) {
            Object elem = arr.opt(i);
            if (elem instanceof JSONObject) {
                if (walkObject((JSONObject) elem, lookup, newlyPatchedOut, metaSink, depth + 1)) {
                    modified = true;
                }
            } else if (elem instanceof JSONArray) {
                if (walkArray((JSONArray) elem, lookup, newlyPatchedOut, metaSink, depth + 1)) {
                    modified = true;
                }
            }
        }
        return modified;
    }

    private static boolean patchFavoritedFlag(JSONObject target) {
        if (target == null) {
            return false;
        }
        Object cur = target.opt("favorited");
        if (cur instanceof Boolean && !((Boolean) cur).booleanValue()) {
            try {
                target.put("favorited", true);
                return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /**
     * Pulls the displayable parts out of one tweet object.
     *
     * Returns null when the node is not a tweet body (user results and cursors also carry rest_id),
     * which is what keeps unrelated objects out of the cache.
     */
    private static TweetMeta readMeta(JSONObject obj) {
        JSONObject details = obj.optJSONObject("details");
        JSONObject legacy = obj.optJSONObject("legacy");
        if (details == null && legacy == null) {
            return null;
        }
        String text = readText(obj, details, legacy);
        String author = readAuthor(obj);
        long created = readCreatedAt(details, legacy);
        String media = readMediaKind(details, legacy);
        if (text.isEmpty() && author.isEmpty() && created <= 0L && media.isEmpty()) {
            return null;
        }
        return new TweetMeta(text, author, created, media);
    }

    /**
     * The body of a tweet, wherever the current app build hides it.
     *
     * X moved the text out of {@code legacy} into {@code details}: a tweet now arrives as
     * {@code {"details":{"full_text":...,"created_at_ms":...,"media_entities":[...]},
     * "legacy":{"lang":...,"possibly_sensitive":...}}} and {@code legacy} no longer carries the
     * body at all. Older operations still answer with the text inside {@code legacy}, so both
     * shapes have to be readable.
     */
    private static String readText(JSONObject obj, JSONObject details, JSONObject legacy) {
        String text = "";
        JSONObject note = obj.optJSONObject("note_tweet");
        if (note != null) {
            JSONObject noteResults = note.optJSONObject("note_tweet_results");
            JSONObject noteResult = noteResults != null ? noteResults.optJSONObject("result") : null;
            if (noteResult != null) {
                text = TweetMeta.cleanText(TweetMeta.stripLinks(noteResult.optString("text", "")));
            }
        }
        if (text.isEmpty() && details != null) {
            text = TweetMeta.cleanText(TweetMeta.stripLinks(details.optString("full_text", "")));
        }
        if (text.isEmpty() && legacy != null) {
            text = TweetMeta.cleanText(TweetMeta.stripLinks(legacy.optString("full_text", "")));
        }
        if (text.isEmpty() && legacy != null) {
            text = TweetMeta.cleanText(TweetMeta.stripLinks(legacy.optString("text", "")));
        }
        return text;
    }

    /** {@code details.created_at_ms} is already epoch millis; the legacy shape sends a date string. */
    private static long readCreatedAt(JSONObject details, JSONObject legacy) {
        if (details != null) {
            long millis = details.optLong("created_at_ms", 0L);
            if (millis > 0L) {
                return millis;
            }
        }
        if (legacy != null) {
            return TweetMeta.parseCreatedAt(legacy.optString("created_at", ""));
        }
        return 0L;
    }

    private static String readAuthor(JSONObject obj) {
        JSONObject core = obj.optJSONObject("core");
        JSONObject results = core != null ? core.optJSONObject("user_results") : null;
        JSONObject user = results != null ? results.optJSONObject("result") : null;
        if (user != null) {
            JSONObject legacy = user.optJSONObject("legacy");
            String name = legacy != null ? legacy.optString("screen_name", "") : "";
            if (name.isEmpty()) {
                JSONObject inner = user.optJSONObject("core");
                name = inner != null ? inner.optString("screen_name", "") : "";
            }
            if (!name.isEmpty()) {
                return name;
            }
        }
        JSONObject legacy = obj.optJSONObject("legacy");
        if (legacy != null) {
            JSONObject inner = legacy.optJSONObject("user");
            if (inner != null) {
                return inner.optString("screen_name", "");
            }
        }
        return "";
    }

    /**
     * Only distinguishes "there is a picture" from "there is a video" - the player gallery is not
     * something the history row tries to reproduce, it only has to say what kind of post this was.
     */
    private static String readMediaKind(JSONObject details, JSONObject legacy) {
        if (details != null) {
            JSONArray media = details.optJSONArray("media_entities");
            if (media != null && media.length() > 0) {
                return mediaKindOf(media.optJSONObject(0));
            }
        }
        if (legacy != null) {
            JSONObject entities = legacy.optJSONObject("extended_entities");
            if (entities == null) {
                entities = legacy.optJSONObject("entities");
            }
            if (entities != null) {
                JSONArray media = entities.optJSONArray("media");
                if (media != null && media.length() > 0) {
                    return mediaKindOf(media.optJSONObject(0));
                }
            }
        }
        return TweetMeta.MEDIA_NONE;
    }

    /**
     * Tells a picture from a video in either shape: the new one names the media type in
     * {@code media_results.result.media_info.__typename} ("ApiVideo" / "ApiPhoto"), the old one
     * carried a plain {@code type} next to the media itself.
     */
    private static String mediaKindOf(JSONObject media) {
        if (media == null) {
            return TweetMeta.MEDIA_NONE;
        }
        JSONObject results = media.optJSONObject("media_results");
        JSONObject result = results != null ? results.optJSONObject("result") : null;
        JSONObject info = result != null ? result.optJSONObject("media_info") : null;
        String typename = info != null ? info.optString("__typename", "") : "";
        if (typename.contains("Video") || typename.contains("Gif")) {
            return TweetMeta.MEDIA_VIDEO;
        }
        String type = media.optString("type", "");
        if ("video".equals(type) || "animated_gif".equals(type)) {
            return TweetMeta.MEDIA_VIDEO;
        }
        if (typename.contains("Photo") || typename.contains("Image") || "photo".equals(type)) {
            return TweetMeta.MEDIA_PHOTO;
        }
        // The post carries media and nothing says it plays, so calling it a picture is the safe
        // reading: the row only has to tell the reader that there was no text.
        return TweetMeta.MEDIA_PHOTO;
    }

    private static String optStringStrict(JSONObject obj, String key) {
        Object val = obj.opt(key);
        if (val instanceof String) {
            return (String) val;
        }
        if (val instanceof Number) {
            return String.valueOf(val);
        }
        return null;
    }
}
