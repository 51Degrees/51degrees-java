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
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Checks the signatures of the six worked examples RFC 9421 Appendix B.2
 * prints against the keys of Appendix B.1, over the signature bases the
 * appendix prints, and checks how each key settles its algorithm. Building
 * those signature bases from the headers is tested with the signature
 * base itself.
 */
public class Rfc9421AppendixBVerificationTests {

    private static final String FIXTURE_NAME = "rfc9421_appendix_b.json";

    private static final String EC_THUMBPRINT =
        "ydQXMtvbsOsZyFir-Y7A8t7fKEM1gbKPvyFkdpu4fvI";

    private static final String EC_CANONICAL_JSON =
        "{\"crv\":\"P-256\"," +
        "\"kty\":\"EC\"," +
        "\"x\":\"qIVYZVLCrPZHGHjP17CTW0_-D9Lfw0EkjqF7xB4FivA\"," +
        "\"y\":\"Mc4nN9LTDOBhfoUeg8Ye9WedFRhnZXZJA12Qp0zZ6F0\"}";

    @Test
    public void allSixExamplesArePresent() {
        JSONArray vectors = readVectors();
        assertEquals(6, vectors.length());
        List<String> sections = new ArrayList<>();
        for (int i = 0; i < vectors.length(); i++) {
            sections.add(vectors.getJSONObject(i).getString("section"));
        }
        assertEquals(
            "[B.2.1, B.2.2, B.2.3, B.2.4, B.2.5, B.2.6]",
            sections.toString(),
            "The fixture should hold the six sections of RFC 9421 " +
                "Appendix B.2 in order.");
    }

    /**
     * The examples whose algorithm the element verifies.
     * @return the section and the example
     */
    static Stream<Arguments> supportedExamples() {
        JSONArray vectors = readVectors();
        List<Arguments> cases = new ArrayList<>();
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject vector = vectors.getJSONObject(i);
            if (vector.getBoolean("supported")) {
                cases.add(Arguments.of(vector.getString("section"), vector));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("supportedExamples")
    public void printedSignatureVerifies(String section, JSONObject vector) {
        assertTrue(
            SignatureVerifier.verify(
                vector.getString("algorithm"),
                readKey(vector),
                base(vector),
                signature(vector)),
            "The " + vector.getString("algorithm") + " signature of the " +
                "RFC 9421 Appendix " + section + " example should check " +
                "out over the signature base the appendix prints.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("supportedExamples")
    public void changedSignatureDoesNotVerify(
        String section,
        JSONObject vector) {
        byte[] signature = signature(vector);
        int last = signature.length - 1;
        signature[last] = (byte) (signature[last] ^ 0x01);
        assertFalse(
            SignatureVerifier.verify(
                vector.getString("algorithm"),
                readKey(vector),
                base(vector),
                signature),
            "The signature of the RFC 9421 Appendix " + section +
                " example should stop checking out once its last byte is " +
                "changed.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("supportedExamples")
    public void changedSignatureBaseDoesNotVerify(
        String section,
        JSONObject vector) {
        byte[] text = base(vector);
        int last = text.length - 1;
        text[last] = text[last] == (byte) 'x' ? (byte) 'y' : (byte) 'x';
        assertFalse(
            SignatureVerifier.verify(
                vector.getString("algorithm"),
                readKey(vector),
                text,
                signature(vector)),
            "The signature of the RFC 9421 Appendix " + section +
                " example should stop checking out once the last " +
                "character of the signature base is changed.");
    }

    @Test
    public void ecKeySettlesOnEcdsaP256Sha256() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            readKey(findVector("B.2.4")), null);
        assertEquals("ecdsa-p256-sha256", resolution.getName());
        assertTrue(resolution.isSupported());
    }

    @Test
    public void ed25519KeySettlesOnEd25519() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            readKey(findVector("B.2.6")), null);
        assertEquals("ed25519", resolution.getName());
        assertTrue(resolution.isSupported());
    }

    @Test
    public void rsaKeyWithAlgorithmSettlesOnRsaPssSha512() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            readKey(findVector("B.2.1")), "rsa-pss-sha512");
        assertEquals("rsa-pss-sha512", resolution.getName());
        assertTrue(resolution.isSupported());
    }

    @Test
    public void rsaKeyWithoutAlgorithmIsNotSupported() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            readKey(findVector("B.2.1")), null);
        assertFalse(
            resolution.isSupported(),
            "An RSA key does not say which RSA algorithm it is for, so " +
                "with a signature naming none it is not supported.");
    }

    @Test
    public void sharedSecretIsNotSupported() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            readKey(findVector("B.2.5")), null);
        assertEquals("hmac-sha256", resolution.getName());
        assertFalse(resolution.isSupported());
    }

    @Test
    public void sharedSecretSignatureIsNotVerified() {
        JSONObject vector = findVector("B.2.5");
        assertFalse(
            SignatureVerifier.verify(
                vector.getString("algorithm"),
                readKey(vector),
                base(vector),
                signature(vector)),
            "The hmac-sha256 signature of B.2.5 should be refused rather " +
                "than checked, because Web Bot Auth forbids shared secrets.");
    }

    @Test
    public void ecKeyFingerprintsToAStableThumbprint() {
        JsonWebKey key = readKey(findVector("B.2.4"));
        assertEquals(EC_CANONICAL_JSON, JwkThumbprint.buildCanonicalJson(key));
        assertEquals(EC_THUMBPRINT, JwkThumbprint.compute(key));
        assertEquals(
            JwkThumbprint.compute(key),
            JwkThumbprint.compute(readKey(findVector("B.2.4"))));
        assertEquals(EC_THUMBPRINT, key.getThumbprint());
    }

    static JSONArray readVectors() {
        return new JSONArray(KeyFixtures.readText(FIXTURE_NAME));
    }

    static JSONObject findVector(String section) {
        JSONArray vectors = readVectors();
        for (int i = 0; i < vectors.length(); i++) {
            if (section.equals(vectors.getJSONObject(i).getString("section"))) {
                return vectors.getJSONObject(i);
            }
        }
        fail("The fixture should hold the RFC 9421 Appendix " + section +
            " example.");
        return null;
    }

    static JsonWebKey readKey(JSONObject vector) {
        return ThumbprintTests.readKey(vector.getJSONObject("key").toString());
    }

    static byte[] base(JSONObject vector) {
        return vector.getString("signature_base")
            .getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * The signature bytes, being the byte sequence between the two colons
     * of the 'Signature' header the appendix prints, which carries one
     * member.
     */
    static byte[] signature(JSONObject vector) {
        String header = vector.getString("signature_header");
        return Base64.getDecoder().decode(header.substring(
            header.indexOf(':') + 1,
            header.lastIndexOf(':')));
    }
}
