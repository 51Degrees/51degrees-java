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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;

import static fiftyone.pipeline.agentsignature.flowelements.KeyFixtures.fromHex;
import static fiftyone.pipeline.agentsignature.flowelements.KeyFixtures.toHex;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Proves the Ed25519 checks, both the Java platform's own, which is used
 * from Java 15, and {@link Ed25519Verifier}, which is used before that,
 * against the test vectors of RFC 8032 section 7.1 and the RFC 9421
 * Appendix B.1.4 key, and proves that the two give the same answers. The
 * tests of the Java platform's own check are skipped on a Java version
 * that does not have it.
 */
public class Ed25519Tests {

    /**
     * The RFC 8032 section 7.1 vectors TEST 1, TEST 2 and TEST 3, being
     * the private key, the public key, the message and the signature.
     * @return the vectors
     */
    static Stream<Arguments> rfc8032Vectors() {
        return Stream.of(
            Arguments.of(
                "TEST 1",
                "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60",
                "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
                "",
                "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                    "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"),
            Arguments.of(
                "TEST 2",
                "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb",
                "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
                "72",
                "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
                    "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"),
            Arguments.of(
                "TEST 3",
                "c5aa8df43f9f837bedb7442f31dcb7b166d38535076f094b85ce3a2e0b4458f7",
                "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025",
                "af82",
                "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac" +
                    "18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rfc8032Vectors")
    public void ed25519Verifier_Rfc8032Vector_Verifies(
        String name,
        String secret,
        String publicKey,
        String message,
        String signature) {
        assertTrue(
            Ed25519Verifier.verify(
                fromHex(publicKey), fromHex(message), fromHex(signature)),
            "The RFC 8032 " + name + " signature should check out.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rfc8032Vectors")
    public void jdk_Rfc8032Vector_Verifies(
        String name,
        String secret,
        String publicKey,
        String message,
        String signature) {
        assumeTrue(
            SignatureVerifier.jdkVerifiesEd25519(),
            "This Java version has no Ed25519 of its own.");
        assertEquals(
            Boolean.TRUE,
            SignatureVerifier.verifyEd25519WithJdk(
                fromHex(publicKey), fromHex(message), fromHex(signature)),
            "The RFC 8032 " + name + " signature should check out with " +
                "the Java platform's Ed25519.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rfc8032Vectors")
    public void ed25519Verifier_ChangedSignature_DoesNotVerify(
        String name,
        String secret,
        String publicKey,
        String message,
        String signature) {
        byte[] changedR = fromHex(signature);
        changedR[0] = (byte) (changedR[0] ^ 0x01);
        byte[] changedS = fromHex(signature);
        changedS[40] = (byte) (changedS[40] ^ 0x01);
        byte[] changedMessage = fromHex(message + "00");
        assertFalse(
            Ed25519Verifier.verify(
                fromHex(publicKey), fromHex(message), changedR),
            "The RFC 8032 " + name + " signature with R changed should " +
                "not check out.");
        assertFalse(
            Ed25519Verifier.verify(
                fromHex(publicKey), fromHex(message), changedS),
            "The RFC 8032 " + name + " signature with S changed should " +
                "not check out.");
        assertFalse(
            Ed25519Verifier.verify(
                fromHex(publicKey), changedMessage, fromHex(signature)),
            "The RFC 8032 " + name + " signature should not check out " +
                "over a longer message.");
        assertSameAnswer(fromHex(publicKey), fromHex(message), changedR);
        assertSameAnswer(fromHex(publicKey), fromHex(message), changedS);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rfc8032Vectors")
    public void ed25519Signer_Rfc8032Vector_GivesThePrintedKeyAndSignature(
        String name,
        String secret,
        String publicKey,
        String message,
        String signature) {
        assertEquals(
            publicKey,
            toHex(Ed25519Signer.publicKey(fromHex(secret))),
            "The RFC 8032 " + name + " private key should give the " +
                "public key the RFC prints.");
        assertEquals(
            signature,
            toHex(Ed25519Signer.sign(fromHex(secret), fromHex(message))),
            "Signing the RFC 8032 " + name + " message should give the " +
                "signature the RFC prints, as Ed25519 is deterministic.");
    }

    /**
     * A signature whose S is the group order L, or L added to a valid S,
     * is refused, as RFC 8032 section 5.1.7 step 1 requires, because
     * otherwise one signature could be rewritten into another that also
     * checks out.
     */
    @Test
    public void sNotBelowTheOrder_DoesNotVerify() {
        Arguments vector = rfc8032Vectors().findFirst().get();
        byte[] publicKey = fromHex((String) vector.get()[2]);
        byte[] message = fromHex((String) vector.get()[3]);
        byte[] signature = fromHex((String) vector.get()[4]);
        byte[] sBytes = new byte[32];
        System.arraycopy(signature, 32, sBytes, 0, 32);
        BigInteger s = Ed25519Verifier.fromLittleEndian(sBytes);

        byte[] plusOrder = signature.clone();
        System.arraycopy(
            Ed25519Verifier.toLittleEndian(s.add(Ed25519Verifier.L), 32),
            0, plusOrder, 32, 32);
        assertFalse(
            Ed25519Verifier.verify(publicKey, message, plusOrder),
            "A signature whose S has had L added should not check out, " +
                "even though it is the same S modulo L.");
        assertSameAnswer(publicKey, message, plusOrder);

        byte[] order = signature.clone();
        System.arraycopy(
            Ed25519Verifier.toLittleEndian(Ed25519Verifier.L, 32),
            0, order, 32, 32);
        assertFalse(
            Ed25519Verifier.verify(publicKey, message, order),
            "A signature whose S is L should not check out.");
        assertSameAnswer(publicKey, message, order);
    }

    /**
     * A public key whose y is not below p, or that names no point, is
     * refused, as RFC 8032 section 5.1.3 requires.
     */
    @Test
    public void keyThatIsNotAPoint_DoesNotVerify() {
        Arguments vector = rfc8032Vectors().findFirst().get();
        byte[] message = fromHex((String) vector.get()[3]);
        byte[] signature = fromHex((String) vector.get()[4]);
        // y = p, which is not below p.
        byte[] notCanonical = Ed25519Verifier.toLittleEndian(
            Ed25519Verifier.P, 32);
        assertFalse(
            Ed25519Verifier.verify(notCanonical, message, signature),
            "A public key whose y is p should not be read as a point.");
        // y = 2 has no x on the curve.
        byte[] noPoint = Ed25519Verifier.toLittleEndian(
            BigInteger.valueOf(2), 32);
        assertFalse(
            Ed25519Verifier.verify(noPoint, message, signature),
            "A public key naming no point should not be read as one.");
        // y = 1 gives x = 0, so the sign bit set there is refused.
        byte[] negativeZero = Ed25519Verifier.toLittleEndian(
            BigInteger.ONE.setBit(255), 32);
        assertFalse(
            Ed25519Verifier.verify(negativeZero, message, signature),
            "A public key with x of zero and the sign bit set should not " +
                "be read as a point.");
    }

    @Test
    public void wrongLengths_DoNotVerify() {
        Arguments vector = rfc8032Vectors().findFirst().get();
        byte[] publicKey = fromHex((String) vector.get()[2]);
        byte[] message = fromHex((String) vector.get()[3]);
        byte[] signature = fromHex((String) vector.get()[4]);
        byte[] shortSignature = new byte[63];
        System.arraycopy(signature, 0, shortSignature, 0, 63);
        byte[] shortKey = new byte[31];
        System.arraycopy(publicKey, 0, shortKey, 0, 31);
        assertFalse(Ed25519Verifier.verify(publicKey, message, shortSignature));
        assertFalse(Ed25519Verifier.verify(shortKey, message, signature));
        assertFalse(Ed25519Verifier.verify(null, message, signature));
        assertSameAnswer(publicKey, message, shortSignature);
    }

    /**
     * The RFC 9421 Appendix B.1.4 key, which the shared fixtures sign
     * with, gives its own public part, and signing the B.2.6 signature
     * base with it gives the signature the RFC prints, which both checks
     * accept.
     */
    @Test
    public void rfc9421Key_SignsAndVerifiesTheAppendixExample() {
        Map<String, Object> key =
            JsonReader.tryParseObject(KeyFixtures.ed25519Key());
        assertNotNull(key);
        byte[] seed = Base64Url.tryDecode((String) key.get("d"));
        byte[] publicKey = Base64Url.tryDecode((String) key.get("x"));
        assertArrayEquals(
            publicKey,
            Ed25519Signer.publicKey(seed),
            "The RFC 9421 Appendix B.1.4 private key should give its " +
                "public part.");

        org.json.JSONObject vector = null;
        org.json.JSONArray vectors = new org.json.JSONArray(
            KeyFixtures.readText("rfc9421_appendix_b.json"));
        for (int i = 0; i < vectors.length(); i++) {
            if ("B.2.6".equals(
                vectors.getJSONObject(i).getString("section"))) {
                vector = vectors.getJSONObject(i);
            }
        }
        assertNotNull(vector, "The fixture should hold B.2.6.");
        byte[] base = vector.getString("signature_base")
            .getBytes(StandardCharsets.US_ASCII);
        String header = vector.getString("signature_header");
        byte[] printed = java.util.Base64.getDecoder().decode(
            header.substring(header.indexOf(':') + 1, header.lastIndexOf(':')));
        assertArrayEquals(
            printed,
            Ed25519Signer.sign(seed, base),
            "Signing the B.2.6 signature base should give the signature " +
                "RFC 9421 prints.");
        assertTrue(Ed25519Verifier.verify(publicKey, base, printed));
        assertSameAnswer(publicKey, base, printed);
    }

    /**
     * Signatures made here over many messages check out with both checks,
     * and fail with both once changed.
     */
    @Test
    public void bothChecks_AgreeOverManyMessages() {
        byte[] seed = fromHex(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60");
        byte[] publicKey = Ed25519Signer.publicKey(seed);
        for (int i = 0; i < 32; i++) {
            byte[] message = ("message " + i).getBytes(StandardCharsets.UTF_8);
            byte[] signature = Ed25519Signer.sign(seed, message);
            assertTrue(Ed25519Verifier.verify(publicKey, message, signature));
            assertSameAnswer(publicKey, message, signature);
            signature[i] = (byte) (signature[i] ^ 0x10);
            assertFalse(Ed25519Verifier.verify(publicKey, message, signature));
            assertSameAnswer(publicKey, message, signature);
        }
    }

    /**
     * Where the Java platform has Ed25519, check that it gives the same
     * answer as {@link Ed25519Verifier}.
     */
    private static void assertSameAnswer(
        byte[] publicKey,
        byte[] message,
        byte[] signature) {
        Boolean jdk = SignatureVerifier.verifyEd25519WithJdk(
            publicKey, message, signature);
        if (jdk != null) {
            assertEquals(
                jdk.booleanValue(),
                Ed25519Verifier.verify(publicKey, message, signature),
                "The Java platform's Ed25519 and the element's own should " +
                    "give the same answer.");
        }
    }
}
