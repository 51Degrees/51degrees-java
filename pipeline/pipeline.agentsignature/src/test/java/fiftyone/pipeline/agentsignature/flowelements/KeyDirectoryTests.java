/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2026 51 Degrees Mobile Experts Limited, Davidson House,
 * Forbury Square, Reading, Berkshire, United Kingdom RG1 3EU.
 *
 * This Original Work is licensed under the European Union Public Licence
 * (EUPL) v.1.2 and is subject to its terms as set out below.
 *
 * If a copy of the EUPL was not distributed with this file, You can obtain
 * one at https://opensource.org/licenses/EUPL-1.2.
 *
 * The 'Compatible Licences' set out in the Appendix to the EUPL (as may be
 * amended by the European Commission) shall be deemed incompatible for
 * the purposes of the Work and the provisions of the compatibility
 * clause in Article 5 of the EUPL shall not apply.
 *
 * If using the Work as, or as part of, a network application, by
 * including the attribution notice(s) required under Article 5 of the EUPL
 * in the end user terms of the application under an appropriate heading,
 * such notice(s) shall fulfill the requirements of that article.
 * ********************************************************************* */

package fiftyone.pipeline.agentsignature.flowelements;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves how a key directory and an agent card are read: which keys are
 * kept, how a key id finds its key, how a key's times are read in seconds,
 * milliseconds and text, and which cards are refused.
 */
public class KeyDirectoryTests {

    /** The time the signatures in these tests are made at. */
    private static final long SIGNING_TIME = 1735689600L;

    private static final String CARD_URL = "https://example.com/bot";

    private static final String CARD_KEY_URL =
        "https://example.com/.well-known/http-message-signatures-directory";

    @Test
    public void directory_KeepsKeysPurposeAndSignatureAgent() {
        KeyDirectory directory = KeyDirectory.tryParse(
            "{\"purpose\":\"ai\",\"signature_agent\":\"https://a.test\"," +
                "\"keys\":[" + publicEd25519("one", null) + "," +
                "{\"no\":\"kty\"},7," + publicEd25519("two", null) + "]}");
        assertNotNull(directory);
        assertEquals(
            2,
            directory.getKeys().size(),
            "Only the two members that are objects with a key type are " +
                "keys.");
        assertEquals("ai", directory.getPurpose());
        assertEquals("https://a.test", directory.getSignatureAgent());
        assertFalse(directory.timesWereInMilliseconds());
    }

    @Test
    public void directoryWithNoKeys_IsRefused() {
        assertNull(KeyDirectory.tryParse("{\"keys\":[]}"));
        assertNull(KeyDirectory.tryParse("{\"keys\":[{\"x\":\"y\"}]}"));
        assertNull(KeyDirectory.tryParse("{\"keys\":{}}"));
        assertNull(KeyDirectory.tryParse("{}"));
        assertNull(KeyDirectory.tryParse("[]"));
        assertNull(KeyDirectory.tryParse("{ \"keys\": [ { \"kty\": "));
    }

    /**
     * A key id is matched against the thumbprint first and the 'kid' only
     * after that, so a key whose 'kid' is another key's thumbprint does not
     * take that key's place.
     */
    @Test
    public void findKey_MatchesTheThumbprintBeforeTheKid() {
        KeyDirectory directory = KeyDirectory.tryParse(
            "{\"keys\":[" +
                "{\"kty\":\"OKP\",\"crv\":\"Ed25519\",\"kid\":\"" +
                KeyFixtures.ED25519_THUMBPRINT + "\"," +
                "\"x\":\"11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo\"}," +
                publicEd25519("test-key-ed25519", null) + "]}");
        assertNotNull(directory);
        JsonWebKey byThumbprint =
            directory.findKey(KeyFixtures.ED25519_THUMBPRINT);
        assertSame(
            directory.getKeys().get(1),
            byThumbprint,
            "The key whose own thumbprint matches should be found, not " +
                "the one whose 'kid' does.");
        assertSame(
            directory.getKeys().get(1),
            directory.findKey("test-key-ed25519"),
            "A key id that is no key's thumbprint should find the key " +
                "whose 'kid' it is.");
        assertNull(directory.findKey("unknown"));
        assertNull(directory.findKey(""));
        assertNull(directory.findKey(null));
    }

    @Test
    public void keyTimesInSeconds_AreRead() {
        JsonWebKey key = keyWithTimes(
            "\"nbf\":" + (SIGNING_TIME - 600) +
                ",\"exp\":" + (SIGNING_TIME + 600));
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME - 600), key.getNotBefore());
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME + 600), key.getExpires());
        assertFalse(key.timesWereInMilliseconds());
        assertTrue(key.isValidAt(Instant.ofEpochSecond(SIGNING_TIME)));
    }

    @Test
    public void keyTimesInMilliseconds_AreDividedBy1000() {
        JsonWebKey key = keyWithTimes(
            "\"nbf\":" + ((SIGNING_TIME - 600) * 1000) +
                ",\"exp\":" + ((SIGNING_TIME + 600) * 1000));
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME - 600), key.getNotBefore());
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME + 600), key.getExpires());
        assertTrue(key.timesWereInMilliseconds());
        assertTrue(key.isValidAt(Instant.ofEpochSecond(SIGNING_TIME)));
        KeyDirectory directory = KeyDirectory.tryParse(
            "{\"keys\":[" + publicEd25519(
                "k", "\"exp\":" + ((SIGNING_TIME + 600) * 1000)) + "]}");
        assertNotNull(directory);
        assertTrue(directory.timesWereInMilliseconds());
    }

    @Test
    public void keyTimesAsText_AreRead() {
        JsonWebKey key = keyWithTimes(
            "\"nbf\":\"" + (SIGNING_TIME - 600) +
                "\",\"exp\":\"" + (SIGNING_TIME + 600) + "\"");
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME - 600), key.getNotBefore());
        assertEquals(
            Instant.ofEpochSecond(SIGNING_TIME + 600), key.getExpires());
    }

    @Test
    public void keyExpiryBeforeTheSigningTime_IsEnforced() {
        String[] expiries = {
            "\"exp\":" + (SIGNING_TIME - 600),
            "\"exp\":" + ((SIGNING_TIME - 600) * 1000),
            "\"exp\":\"" + (SIGNING_TIME - 600) + "\"",
            "\"exp\":" + (SIGNING_TIME - 600) + ".5"
        };
        for (String expiry : expiries) {
            JsonWebKey key = keyWithTimes(expiry);
            assertFalse(
                key.isValidAt(Instant.ofEpochSecond(SIGNING_TIME)),
                "The key limit '" + expiry + "' ended before the " +
                    "signature was made, so the key should not be valid " +
                    "then. A valid key here means the limit was dropped " +
                    "while being read.");
        }
    }

    @Test
    public void keyNotYetValid_IsNotValid() {
        JsonWebKey key = keyWithTimes("\"nbf\":" + (SIGNING_TIME + 1));
        assertFalse(key.isValidAt(Instant.ofEpochSecond(SIGNING_TIME)));
        assertTrue(key.isValidAt(Instant.ofEpochSecond(SIGNING_TIME + 1)));
    }

    /**
     * A time outside the years 1 to 9999 cannot be held by the other
     * implementations of the element, so it is read as no limit here too.
     */
    @Test
    public void keyTimeOutsideTheRange_IsNoLimit() {
        JsonWebKey key = keyWithTimes(
            "\"nbf\":-62135596801,\"exp\":99999999999");
        assertNull(key.getNotBefore());
        assertEquals(Instant.ofEpochSecond(99999999999L), key.getExpires());
        JsonWebKey beyond = keyWithTimes("\"exp\":253402300800");
        // 253402300800 is above the millisecond threshold, so it is read as
        // milliseconds, which is a time in 1978.
        assertEquals(Instant.ofEpochSecond(253402300L), beyond.getExpires());
        JsonWebKey tooEarly = keyWithTimes("\"exp\":-62135596801");
        assertNull(tooEarly.getExpires());
    }

    @Test
    public void cardFixtures_ValidOnesAreRead() {
        JSONObject withKeyUrl = fixtureCard("jwks-uri-card");
        AgentCard keyUrlCard = AgentCard.tryParse(
            withKeyUrl.getJSONObject("card").toString(),
            withKeyUrl.getString("url"));
        assertNotNull(keyUrlCard);
        assertEquals(CARD_URL, keyUrlCard.getClientId());
        assertEquals("Example Bot", keyUrlCard.getClientName());
        assertEquals(CARD_KEY_URL, keyUrlCard.getJwksUri());
        assertNull(keyUrlCard.getJwks());
        assertEquals("ExampleBot", keyUrlCard.getProductToken());
        assertEquals("tdm", keyUrlCard.getPurpose());
        assertEquals("fetcher", keyUrlCard.getTrigger());
        assertEquals(
            "Mozilla/5.0 ExampleBot",
            keyUrlCard.getExpectedUserAgent());
        assertEquals(1, keyUrlCard.getContacts().size());
        assertEquals(
            "mailto:bot-support@example.com",
            keyUrlCard.getContacts().get(0));

        JSONObject withInlineKeys = fixtureCard("jwks-card");
        AgentCard inlineCard = AgentCard.tryParse(
            withInlineKeys.getJSONObject("card").toString(),
            withInlineKeys.getString("url"));
        assertNotNull(inlineCard);
        assertEquals(CARD_URL, inlineCard.getClientId());
        assertNull(inlineCard.getJwksUri());
        assertNotNull(inlineCard.getJwks());
        assertEquals(1, inlineCard.getJwks().getKeys().size());
        assertEquals(
            KeyFixtures.ED25519_THUMBPRINT,
            inlineCard.getJwks().getKeys().get(0).getThumbprint());
    }

    @Test
    public void cardFixtures_InvalidOnesAreRefused() {
        for (String name : new String[]{
            "jwks-and-jwks-uri", "client-id-mismatch"}) {
            JSONObject vector = fixtureCard(name);
            assertNull(
                AgentCard.tryParse(
                    vector.getJSONObject("card").toString(),
                    vector.getString("url")),
                "The '" + name + "' card should be refused, because the " +
                    "fixture marks it invalid.");
        }
    }

    @Test
    public void card_WithNestedFieldsAndInlineKeys_IsRead() {
        String card =
            "{" +
                "\"client_id\":\"" + CARD_URL + "\"," +
                "\"client_name\":\"Standard Bot\"," +
                "\"contacts\":[\"mailto:bot-support@example.com\",5]," +
                "\"jwks\":{\"keys\":[" +
                publicEd25519("test-key-ed25519", null) + "]}," +
                "\"web_bot_auth\":{" +
                "\"rfc9309-product-token\":\"StandardBot\"," +
                "\"purpose\":\"tdm\"," +
                "\"trigger\":\"fetcher\"" +
                "}" +
                "}";
        AgentCard parsed = AgentCard.tryParse(card, CARD_URL);
        assertNotNull(parsed);
        assertEquals("Standard Bot", parsed.getClientName());
        assertEquals("StandardBot", parsed.getProductToken());
        assertEquals("tdm", parsed.getPurpose());
        assertEquals(
            1,
            parsed.getContacts().size(),
            "Only the contacts that are text are kept.");
        assertEquals(
            KeyFixtures.ED25519_THUMBPRINT,
            parsed.getJwks().getKeys().get(0).getThumbprint());
    }

    @Test
    public void card_ThatCannotBeRead_IsRefused() {
        assertNull(AgentCard.tryParse("{", CARD_URL));
        assertNull(AgentCard.tryParse("{}", CARD_URL));
        assertNull(
            AgentCard.tryParse("{\"client_id\":\"\"}", ""),
            "An empty client id is refused even where the address is " +
                "empty.");
        assertNull(
            AgentCard.tryParse(
                "{\"client_id\":\"" + CARD_URL + "\",\"jwks\":{\"keys\":[]}}",
                CARD_URL),
            "A card whose inline keys hold no key is refused.");
        assertNotNull(
            AgentCard.tryParse(
                "{\"client_id\":\"" + CARD_URL + "\"}",
                CARD_URL),
            "A card naming no keys at all is read, as the registry index " +
                "keeps only cards with a key address.");
        assertNotNull(
            AgentCard.tryParse(
                "{\"client_id\":\"" + CARD_URL + "\",\"jwks_uri\":\"\"," +
                    "\"jwks\":{\"keys\":[" +
                    publicEd25519("k", null) + "]}}",
                CARD_URL),
            "An empty jwks_uri beside inline keys is not two key sources.");
    }

    private static JSONObject fixtureCard(String name) {
        JSONArray cards = new JSONArray(
            KeyFixtures.readText("web_bot_auth_signature_agent_card_v1.json"));
        for (int i = 0; i < cards.length(); i++) {
            if (name.equals(cards.getJSONObject(i).getString("name"))) {
                return cards.getJSONObject(i);
            }
        }
        throw new IllegalStateException("No card fixture named " + name);
    }

    private static JsonWebKey keyWithTimes(String timeFields) {
        KeyDirectory directory = KeyDirectory.tryParse(
            "{\"keys\":[" + publicEd25519("k", timeFields) + "]}");
        assertNotNull(directory);
        return directory.getKeys().get(0);
    }

    /**
     * The public part of the RFC 9421 Appendix B.1.4 key as JSON, with the
     * key id and any extra fields given.
     */
    static String publicEd25519(String keyId, String extraFields) {
        Map<String, Object> key =
            JsonReader.tryParseObject(KeyFixtures.ed25519Key());
        assertNotNull(key);
        return "{\"kty\":\"OKP\",\"crv\":\"Ed25519\"," +
            "\"kid\":\"" + keyId + "\",\"x\":\"" + key.get("x") + "\"" +
            (extraFields == null ? "" : "," + extraFields) +
            "}";
    }
}
