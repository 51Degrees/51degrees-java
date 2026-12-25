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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Proves that the thumbprint of a public key is the one RFC 7638 and
 * RFC 8037 Appendix A.3 define. The 'keyid' signature parameter carries
 * this thumbprint and the element finds the key by matching it, so a
 * thumbprint that is off by one character makes every signature from that
 * agent read as naming a key the agent does not publish.
 */
public class ThumbprintTests {

    /**
     * The RFC 7517 Appendix A.1 EC public key, with the two members that
     * RFC 7638 says take no part in the thumbprint.
     */
    private static final String EC_KEY_JSON =
        "{\"kty\":\"EC\"," +
        "\"crv\":\"P-256\"," +
        "\"x\":\"MKBCTNIcKUSDii11ySs3526iDZ8AiTo7Tu6KPAqv7D4\"," +
        "\"y\":\"4Etl6SRW2YiLUrN5vfvVHuhp7x8PxltmWWlbbM4IFyM\"," +
        "\"use\":\"enc\"," +
        "\"kid\":\"1\"}";

    private static final String EC_CANONICAL_JSON =
        "{\"crv\":\"P-256\"," +
        "\"kty\":\"EC\"," +
        "\"x\":\"MKBCTNIcKUSDii11ySs3526iDZ8AiTo7Tu6KPAqv7D4\"," +
        "\"y\":\"4Etl6SRW2YiLUrN5vfvVHuhp7x8PxltmWWlbbM4IFyM\"}";

    /**
     * The key thumbprint cases the standards publish, being the name, the
     * key as JSON, the canonical JSON and the thumbprint.
     * @return the cases
     */
    static Stream<Arguments> thumbprintCases() {
        JSONArray vectors = new JSONArray(
            KeyFixtures.readText("jwk_thumbprint_vectors.json"));
        List<Arguments> cases = new ArrayList<>();
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject item = vectors.getJSONObject(i);
            cases.add(Arguments.of(
                item.getString("name"),
                item.getString("jwk"),
                new String(
                    KeyFixtures.fromHex(item.getString("precompute")),
                    StandardCharsets.UTF_8),
                item.getString("thumbprint")));
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("thumbprintCases")
    public void canonicalJsonHashesToTheStatedThumbprint(
        String name,
        String keyJson,
        String canonicalJson,
        String thumbprint) {
        assertEquals(
            thumbprint,
            JwkThumbprint.computeFromCanonicalJson(canonicalJson),
            "Hashing the canonical JSON of the '" + name + "' key should " +
                "give the thumbprint '" + thumbprint + "'.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("thumbprintCases")
    public void keyReadFromJsonGivesTheStatedThumbprint(
        String name,
        String keyJson,
        String canonicalJson,
        String thumbprint) {
        JsonWebKey key = readKey(keyJson);
        assertEquals(
            thumbprint,
            JwkThumbprint.compute(key),
            "The '" + name + "' key should fingerprint to '" + thumbprint +
                "'.");
        assertEquals(
            thumbprint,
            key.getThumbprint(),
            "The thumbprint the key remembers should be the one just " +
                "computed for the '" + name + "' key.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("thumbprintCases")
    public void canonicalJsonBuiltFromKeyIsTheStatedText(
        String name,
        String keyJson,
        String canonicalJson,
        String thumbprint) {
        assertEquals(
            canonicalJson,
            JwkThumbprint.buildCanonicalJson(readKey(keyJson)),
            "The canonical JSON of the '" + name + "' key should be the " +
                "text the standard publishes.");
    }

    @Test
    public void ed25519TestKeyGivesTheExpectedThumbprint() {
        assertEquals(
            KeyFixtures.ED25519_THUMBPRINT,
            JwkThumbprint.compute(readKey(KeyFixtures.ed25519Key())),
            "The Ed25519 test key should fingerprint to the 'keyid' the " +
                "architecture vectors signed with it name.");
    }

    @Test
    public void rsaTestKeyGivesTheExpectedThumbprint() {
        assertEquals(
            KeyFixtures.RSA_THUMBPRINT,
            JwkThumbprint.compute(readKey(KeyFixtures.rsaKey())),
            "The RSA test key should fingerprint to the 'keyid' the " +
                "architecture vectors signed with it name.");
    }

    @Test
    public void okpCanonicalJsonHoldsTheRequiredMembersInOrder() {
        assertEquals(
            "{\"crv\":\"Ed25519\"," +
                "\"kty\":\"OKP\"," +
                "\"x\":\"JrQLj5P_89iXES9-vFgrIy29clF9CC_oPPsw3c5D0bs\"}",
            JwkThumbprint.buildCanonicalJson(
                readKey(KeyFixtures.ed25519Key())),
            "An OKP key should give 'crv', 'kty' and 'x' in that order and " +
                "nothing else, so the 'kid' and the private part should be " +
                "left out.");
    }

    @Test
    public void rsaCanonicalJsonHoldsTheRequiredMembersInOrder() {
        JsonWebKey key = readKey(KeyFixtures.rsaKey());
        assertEquals(
            "{\"e\":\"" + key.getExponent() + "\"," +
                "\"kty\":\"RSA\"," +
                "\"n\":\"" + key.getModulus() + "\"}",
            JwkThumbprint.buildCanonicalJson(key),
            "An RSA key should give 'e', 'kty' and 'n' and nothing else, " +
                "so the 'kid', the 'alg' and the private part should be " +
                "left out.");
    }

    @Test
    public void ecCanonicalJsonHoldsTheRequiredMembersInOrder() {
        assertEquals(
            EC_CANONICAL_JSON,
            JwkThumbprint.buildCanonicalJson(readKey(EC_KEY_JSON)),
            "An EC key should give 'crv', 'kty', 'x' and 'y' in that " +
                "order and nothing else.");
    }

    @Test
    public void keyThatCannotBeFingerprintedGivesNoThumbprint() {
        assertNull(
            JwkThumbprint.buildCanonicalJson(null),
            "No key at all should give no canonical JSON.");
        assertNull(
            JwkThumbprint.compute(readKey("{\"kty\":\"oct\",\"k\":\"AQID\"}")),
            "A shared secret key is not one RFC 7638 fingerprints.");
        JsonWebKey incomplete = readKey("{\"kty\":\"OKP\",\"crv\":\"Ed25519\"}");
        assertNull(
            JwkThumbprint.compute(incomplete),
            "An OKP key with no 'x' member is missing a required member.");
        assertEquals(
            "",
            incomplete.getThumbprint(),
            "A key that cannot be fingerprinted remembers an empty " +
                "thumbprint, so no key id matches it.");
    }

    /**
     * A member holding a character below a space, a quote or a backslash
     * is escaped as RFC 7638 section 3.3 requires, with lower case hex.
     */
    @Test
    public void controlCharactersAndQuotesAreEscaped() {
        JsonWebKey key = readKey(
            "{\"kty\":\"OKP\",\"crv\":\"a\\u0001\\\"\\\\\",\"x\":\"b\"}");
        assertEquals(
            "{\"crv\":\"a\\u0001\\\"\\\\\",\"kty\":\"OKP\",\"x\":\"b\"}",
            JwkThumbprint.buildCanonicalJson(key));
    }

    /**
     * Read a key from its JSON the way the element does.
     */
    static JsonWebKey readKey(String keyJson) {
        Map<String, Object> source = JsonReader.tryParseObject(keyJson);
        assertNotNull(source, "The key should be read as a JSON object.");
        JsonWebKey key = JsonWebKey.parse(source);
        assertNotNull(key, "The key should be read as a key.");
        return key;
    }
}
