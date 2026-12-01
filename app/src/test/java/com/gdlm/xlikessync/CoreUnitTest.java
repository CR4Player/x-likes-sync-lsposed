package com.gdlm.xlikessync;

import com.gdlm.xlikessync.hook.GraphQlLikePatcher;
import com.gdlm.xlikessync.hook.OkHttpBridge;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.StringReader;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CoreUnitTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void idStoreRoundTripMergeAndParseLikeJs() throws Exception {
        File storeFile = new File(tmp.getRoot(), "gdlm_ids.bin");
        long[] initial = IdStore.mergeAndDeduplicate(null, Arrays.asList(300L, 100L, 300L, -5L));
        assertArrayEquals(new long[]{100L, 300L}, initial);

        IdStore.writeSortedIds(storeFile, initial);
        long[] loaded = IdStore.readSortedIds(storeFile);
        assertArrayEquals(initial, loaded);
        assertTrue(IdStore.contains(loaded, 300L));
        assertFalse(IdStore.contains(loaded, 200L));

        String sampleLikeJs = "window.YTD.like.part0 = [\n"
                + "  { \"like\" : { \"tweetId\" : \"1923397786399047716\", "
                + "\"expandedUrl\" : \"https://x.com/user/status/1923397786399047716\" } },\n"
                + "  { \"like\" : { \"tweetId\" : \"1923397786399049999\" } }\n"
                + "];\n"
                + "https://twitter.com/a/status/1888888888888888888\n"
                + "1777777777777777777\n";
        Set<Long> parsed = IdStore.parseLikeJsText(sampleLikeJs);
        assertEquals(4, parsed.size());
        assertTrue(parsed.contains(1923397786399047716L));
        assertTrue(parsed.contains(1923397786399049999L));
        assertTrue(parsed.contains(1888888888888888888L));
        assertTrue(parsed.contains(1777777777777777777L));
    }

    @Test
    public void nasPayloadParserExtractsEtagAndSortedUniqueIds() throws Exception {
        String payload = "{"
                + "\"count\": 3,"
                + "\"etag\": \"etag-v42\","
                + "\"ids\": [\"1923397786399047716\", 1234567890, \"1923397786399047716\", \"invalid\"]"
                + "}";
        NasSyncClient.ParsedPayload parsed = NasSyncClient.parseIdsPayload(new StringReader(payload));
        assertEquals("etag-v42", parsed.etag);
        assertArrayEquals(new long[]{1234567890L, 1923397786399047716L}, parsed.sortedIds);
    }

    @Test
    public void graphQlPatcherHandlesStringifiedVariablesAndPerspective() throws Exception {
        String stringifiedFav = "{\"variables\":\"{\\\"tweet_id\\\":\\\"1923397786399047716\\\"}\","
                + "\"operationName\":\"FavoriteMutation\",\"queryId\":\"abc123\"}";
        assertEquals("FavoriteMutation", GraphQlLikePatcher.extractOperationName(stringifiedFav));
        assertEquals(1923397786399047716L, GraphQlLikePatcher.extractTweetId(stringifiedFav));

        String stringifiedUnfav = "{\"variables\":\"{\\\"tweet_id\\\":\\\"1923397786399047716\\\"}\","
                + "\"operationName\":\"UnfavoriteMutation\",\"queryId\":\"xyz789\"}";
        assertEquals("UnfavoriteMutation", GraphQlLikePatcher.extractOperationName(stringifiedUnfav));
        assertEquals(1923397786399047716L, GraphQlLikePatcher.extractTweetId(stringifiedUnfav));

        String timelineJson = "{"
                + "\"data\":{\"timeline\":["
                + "  {\"rest_id\":\"1923397786399047716\",\"perspective\":{\"favorited\":false},\"legacy\":{\"favorited\":false}},"
                + "  {\"rest_id\":\"999999999999999999\",\"perspective\":{\"favorited\":false},\"legacy\":{\"favorited\":false}}"
                + "]}}";
        Set<Long> newlyPatched = new HashSet<Long>();
        String patched = GraphQlLikePatcher.patchResponseJson(
                timelineJson,
                id -> id == 1923397786399047716L,
                newlyPatched);
        assertNotNull(patched);
        assertTrue(newlyPatched.contains(1923397786399047716L));
        assertEquals(1, newlyPatched.size());

        JSONObject root = new JSONObject(patched);
        JSONObject matched = root.getJSONObject("data").getJSONArray("timeline").getJSONObject(0);
        JSONObject unmatched = root.getJSONObject("data").getJSONArray("timeline").getJSONObject(1);
        assertTrue(matched.getJSONObject("perspective").getBoolean("favorited"));
        assertTrue(matched.getJSONObject("legacy").getBoolean("favorited"));
        assertFalse(unmatched.getJSONObject("perspective").getBoolean("favorited"));

        assertNull(GraphQlLikePatcher.patchResponseJson(patched, id -> id == 1923397786399047716L, null));
    }

    @Test
    public void okHttpBridgeMatchesOnlyGraphQlEndpoints() {
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://api.x.com/graphql/123/HomeTimeline"));
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://x.com/i/api/graphql/456/FavoriteMutation"));
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://api.twitter.com/graphql/789/TweetDetail"));
        assertFalse(OkHttpBridge.isGraphQlApiUrl("https://pbs.twimg.com/media/foo.jpg"));
        assertFalse(OkHttpBridge.isGraphQlApiUrl("http://192.168.0.3:8766/api/archive/twitter-ids"));
    }
}
