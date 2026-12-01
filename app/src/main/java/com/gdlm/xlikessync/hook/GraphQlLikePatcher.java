package com.gdlm.xlikessync.hook;

import com.gdlm.xlikessync.IdStore;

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
        if (json == null || lookup == null || !json.contains("\"favorited\"")) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(json);
            boolean modified = walkObject(root, lookup, newlyPatchedOut, 0);
            return modified ? root.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean walkObject(JSONObject obj, IdLookup lookup, Set<Long> newlyPatchedOut, int depth) {
        if (obj == null || depth > MAX_DEPTH) {
            return false;
        }
        boolean modified = false;

        long ownId = IdStore.parsePositiveLong(optStringStrict(obj, "rest_id"));
        if (ownId <= 0) {
            ownId = IdStore.parsePositiveLong(optStringStrict(obj, "id_str"));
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
                if (walkObject((JSONObject) child, lookup, newlyPatchedOut, depth + 1)) {
                    modified = true;
                }
            } else if (child instanceof JSONArray) {
                if (walkArray((JSONArray) child, lookup, newlyPatchedOut, depth + 1)) {
                    modified = true;
                }
            }
        }
        return modified;
    }

    private static boolean walkArray(JSONArray arr, IdLookup lookup, Set<Long> newlyPatchedOut, int depth) {
        if (arr == null || depth > MAX_DEPTH) {
            return false;
        }
        boolean modified = false;
        for (int i = 0; i < arr.length(); i++) {
            Object elem = arr.opt(i);
            if (elem instanceof JSONObject) {
                if (walkObject((JSONObject) elem, lookup, newlyPatchedOut, depth + 1)) {
                    modified = true;
                }
            } else if (elem instanceof JSONArray) {
                if (walkArray((JSONArray) elem, lookup, newlyPatchedOut, depth + 1)) {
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
