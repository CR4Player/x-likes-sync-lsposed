package com.gdlm.xlikessync;

import com.gdlm.xlikessync.hook.GraphQlLikePatcher;
import com.gdlm.xlikessync.hook.OkHttpBridge;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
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
    public void metaSinkReadsTheDetailsShapeTheCurrentAppSends() {
        String json = "{"
                + "\"data\":{\"entry\":{"
                + "\"__typename\":\"Tweet\",\"rest_id\":\"1923397786399047716\","
                + "\"core\":{\"user_results\":{\"result\":{"
                + "\"__typename\":\"User\",\"legacy\":{\"profile_interstitial_type\":\"\"},"
                + "\"core\":{\"name\":\"Netflix\",\"screen_name\":\"netflix\"}}}},"
                + "\"details\":{\"full_text\":\"hello there https://t.co/abcDEF\","
                + "\"created_at_ms\":1796262349000},"
                + "\"legacy\":{\"lang\":\"en\",\"favorited\":false}}}}";
        List<Long> ids = new ArrayList<Long>();
        List<TweetMeta> metas = new ArrayList<TweetMeta>();
        GraphQlLikePatcher.patchResponseJson(
                json,
                id -> id == 1923397786399047716L,
                null,
                (id, meta) -> {
                    ids.add(id);
                    metas.add(meta);
                });
        assertEquals(1, ids.size());
        assertEquals(Long.valueOf(1923397786399047716L), ids.get(0));
        TweetMeta meta = metas.get(0);
        assertEquals("hello there", meta.text);
        assertEquals("netflix", meta.author);
        assertEquals(1796262349000L, meta.createdAt);
        assertEquals("hello there", meta.preview());
    }

    @Test
    public void imageOnlyPostPreviewsAsAPlaceholderInsteadOfLinkSoup() {
        String json = "{"
                + "\"data\":{\"entry\":{"
                + "\"__typename\":\"Tweet\",\"rest_id\":\"1923397786399047717\","
                + "\"details\":{\"full_text\":\"https://t.co/vuy2AYlKBs https://t.co/QugCNnZY7P\","
                + "\"created_at_ms\":1796262349000,"
                + "\"media_entities\":[{\"media_results\":{\"result\":{"
                + "\"__typename\":\"ApiMedia\",\"media_info\":{\"__typename\":\"ApiVideo\"}}}}]},"
                + "\"legacy\":{\"lang\":\"zxx\",\"favorited\":false}}}}";
        List<TweetMeta> metas = new ArrayList<TweetMeta>();
        GraphQlLikePatcher.patchResponseJson(
                json, id -> id == 1923397786399047717L, null, (id, meta) -> metas.add(meta));
        assertEquals(1, metas.size());
        assertEquals("", metas.get(0).text);
        assertEquals(TweetMeta.MEDIA_VIDEO, metas.get(0).media);
        assertEquals("[视频]", metas.get(0).preview());
    }

    @Test
    public void okHttpBridgeMatchesOnlyGraphQlEndpoints() {
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://api.x.com/graphql/123/HomeTimeline"));
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://x.com/i/api/graphql/456/FavoriteMutation"));
        assertTrue(OkHttpBridge.isGraphQlApiUrl("https://api.twitter.com/graphql/789/TweetDetail"));
        assertFalse(OkHttpBridge.isGraphQlApiUrl("https://pbs.twimg.com/media/foo.jpg"));
        assertFalse(OkHttpBridge.isGraphQlApiUrl("http://192.168.0.3:8766/api/archive/twitter-ids"));
    }

    @Test
    public void okHttpBridgeExtractsAccountIdFromHeaders() {
        assertEquals(
                "100001234567",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "OAuth oauth_token=\"999-abc\"",
                        "twid=u%3D8888",
                        "100001234567"));
        assertEquals(
                "2233445566",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "OAuth oauth_consumer_key=\"k\", oauth_token=\"2233445566-xyz999\"",
                        "",
                        ""));
        assertEquals(
                "77889900",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "Bearer AAAA",
                        "ct0=abc; twid=u%3D77889900; auth_token=zzz",
                        ""));
        assertEquals(
                "556677",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "",
                        "twid=\"u=556677\"",
                        "invalid-uid"));
        assertEquals("", OkHttpBridge.extractAccountIdFromHeaders("Bearer anon", "ct0=abc", ""));
    }

    @Test
    public void profilesParserPendingEntriesAndCsvHelpersWork() {
        String profilesJson = "{"
                + "\"count\": 42,"
                + "\"profiles\": ["
                + "  {\"id\": 6, \"name\": \"主号\", \"is_default\": true, \"count\": 40, \"archive_name\": \"archive.sqlite3\", \"account_id\": \"100001\", \"account_handle\": \"@main_demo\", \"identity_ready\": true},"
                + "  {\"id\": 9, \"name\": \"小号\", \"is_default\": false, \"count\": 2, \"archive_name\": \"twitter-alt.sqlite3\", \"account_id\": \"\", \"account_handle\": \"\", \"identity_ready\": false}"
                + "]}";
        List<NasSyncClient.ProfileInfo> list = NasSyncClient.parseProfilesJson(profilesJson);
        assertEquals(2, list.size());
        assertEquals(6, list.get(0).id);
        assertTrue(list.get(0).isDefault);
        assertEquals("100001", list.get(0).accountId);
        assertEquals("main_demo", list.get(0).accountHandle);
        assertTrue(list.get(0).identityReady);
        assertFalse(list.get(1).identityReady);

        assertEquals("100001:1923397786399047716", NasSyncClient.encodePendingEntry("100001", 1923397786399047716L));
        NasSyncClient.PendingEntry scoped = NasSyncClient.parsePendingEntry("100001:1923397786399047716");
        assertEquals("100001", scoped.accountId);
        assertEquals("1923397786399047716", scoped.tweetId);

        NasSyncClient.PendingEntry legacy = NasSyncClient.parsePendingEntry("1923397786399047716");
        assertEquals("", legacy.accountId);
        assertEquals("1923397786399047716", legacy.tweetId);

        Set<Integer> parsedCsv = Config.parseProfileIdCsv("9, 6, 9, -1, abc");
        assertEquals(new HashSet<Integer>(Arrays.asList(6, 9)), parsedCsv);
        assertEquals("6,9", Config.formatProfileIdCsv(parsedCsv));
    }

    @Test
    public void historyStoreRoundTripsJsonAndHandlesUrlEncodedOAuth() {
        List<HistoryStore.Entry> entries = Arrays.asList(
                new HistoryStore.Entry(1700000000000L, HistoryStore.TYPE_PATCHED, "1923397786399047716", 1, "100001", "HomeTimeline · 补亮红心"),
                new HistoryStore.Entry(1700000005000L, HistoryStore.TYPE_UNFAV_BLOCKED, "1923397786399047716", 1, "100001", "UnfavoriteMutation · 已阻止"),
                new HistoryStore.Entry(1700000010000L, HistoryStore.TYPE_PUSH_OK, "1923397786399049999", 1, "100001", "已回传至「主号」")
        );
        String encoded = HistoryStore.toJson(entries);
        List<HistoryStore.Entry> decoded = HistoryStore.parseJson(encoded);
        assertEquals(3, decoded.size());
        assertEquals(HistoryStore.TYPE_PATCHED, decoded.get(0).type);
        assertEquals("1923397786399047716", decoded.get(0).tweetId);
        assertEquals(HistoryStore.TYPE_UNFAV_BLOCKED, decoded.get(1).type);
        assertEquals(HistoryStore.TYPE_PUSH_OK, decoded.get(2).type);
        assertEquals("100001", decoded.get(2).accountId);

        assertEquals(
                "33445566",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "OAuth oauth_token%3D33445566-abc",
                        "",
                        "",
                        ""));
        assertEquals(
                "99887766",
                OkHttpBridge.extractAccountIdFromHeaders(
                        "",
                        "",
                        "",
                        "99887766"));
    }
}
