/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.security.spec.RSAPrivateKeySpec;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Proves how the algorithm is settled from the key and the signature, and
 * that RSA-PSS, ECDSA and Ed25519 signatures made here check out and fail
 * once changed, without anything being thrown for a key or signature that
 * cannot be read.
 */
public class SignatureVerifierTests {

    private static final byte[] DATA =
        "\"@authority\": example.com".getBytes(StandardCharsets.US_ASCII);

    @Test
    public void keyAndSignatureThatDisagree_AreUnsupported() {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            key("{\"kty\":\"OKP\",\"crv\":\"Ed25519\",\"x\":\"AA\"}"),
            "RSA-PSS-SHA512");
        assertEquals(
            "rsa-pss-sha512",
            resolution.getName(),
            "The name the signature asked for is reported, lower cased.");
        assertFalse(resolution.isSupported());
    }

    @Test
    public void joseNames_MapToTheRegistryNames() {
        assertResolves("{\"kty\":\"OKP\",\"alg\":\"EdDSA\"}", null,
            "ed25519", true);
        assertResolves("{\"kty\":\"RSA\",\"alg\":\"ps512\"}", null,
            "rsa-pss-sha512", true);
        assertResolves("{\"kty\":\"EC\",\"alg\":\"ES256\"}", null,
            "ecdsa-p256-sha256", true);
        assertResolves("{\"kty\":\"oct\",\"alg\":\"HS256\"}", null,
            "hmac-sha256", false);
        assertResolves("{\"kty\":\"RSA\",\"alg\":\"RS256\"}", null,
            "rs256", false);
    }

    @Test
    public void keyTypeAndCurve_DecideWhereTheKeyNamesNoAlgorithm() {
        assertResolves("{\"kty\":\"OKP\",\"crv\":\"Ed25519\"}", null,
            "ed25519", true);
        assertResolves("{\"kty\":\"OKP\",\"crv\":\"X25519\"}", null,
            "x25519", false);
        assertResolves("{\"kty\":\"EC\",\"crv\":\"P-256\"}", null,
            "ecdsa-p256-sha256", true);
        assertResolves("{\"kty\":\"EC\",\"crv\":\"P-384\"}", null,
            "p-384", false);
        assertResolves("{\"kty\":\"oct\"}", null, "hmac-sha256", false);
        assertResolves("{\"kty\":\"RSA\"}", "rsa-pss-sha512",
            "rsa-pss-sha512", true);
    }

    @Test
    public void neitherNamingAnAlgorithm_ReportsWhatTheKeySaid() {
        assertResolves("{\"kty\":\"RSA\"}", null, "RSA", false);
        assertResolves("{\"kty\":\"RSA\",\"alg\":\"\"}", null, "", false);
        assertResolves("{\"kty\":\"OKP\"}", "", "OKP", false);
        AlgorithmResolution none = SignatureVerifier.resolveAlgorithm(
            null, null);
        assertEquals("", none.getName());
        assertFalse(none.isSupported());
    }

    @Test
    public void unknownAlgorithmOrMissingInput_IsNotVerified() {
        JsonWebKey key = key(KeyFixtures.ed25519Key());
        assertFalse(SignatureVerifier.verify("hmac-sha256", key, DATA,
            new byte[32]));
        assertFalse(SignatureVerifier.verify(null, key, DATA, new byte[64]));
        assertFalse(SignatureVerifier.verify("ed25519", null, DATA,
            new byte[64]));
        assertFalse(SignatureVerifier.verify("ed25519", key, null,
            new byte[64]));
        assertFalse(SignatureVerifier.verify("ed25519", key, DATA, null));
    }

    @Test
    public void ed25519_SignedHere_Verifies() {
        Map<String, Object> source =
            JsonReader.tryParseObject(KeyFixtures.ed25519Key());
        assertNotNull(source);
        byte[] seed = Base64Url.tryDecode((String) source.get("d"));
        byte[] signature = Ed25519Signer.sign(seed, DATA);
        JsonWebKey key = JsonWebKey.parse(source);
        assertTrue(SignatureVerifier.verify("ed25519", key, DATA, signature));
        signature[63] = (byte) (signature[63] ^ 0x01);
        assertFalse(SignatureVerifier.verify("ed25519", key, DATA, signature));
    }

    /**
     * RFC 8032 section 5.1.7 has an Ed25519 signature be 64 bytes, so the
     * same signature with a byte added or taken away does not check out.
     */
    @Test
    public void ed25519_SignatureOfAnotherLength_IsNotVerified() {
        Map<String, Object> source =
            JsonReader.tryParseObject(KeyFixtures.ed25519Key());
        assertNotNull(source);
        byte[] seed = Base64Url.tryDecode((String) source.get("d"));
        byte[] signature = Ed25519Signer.sign(seed, DATA);
        JsonWebKey key = JsonWebKey.parse(source);
        assertTrue(SignatureVerifier.verify("ed25519", key, DATA, signature));
        for (int length : new int[]{0, 63, 65, 128}) {
            assertFalse(SignatureVerifier.verify("ed25519", key, DATA,
                Arrays.copyOf(signature, length)),
                "A signature of " + length + " bytes.");
        }
    }

    @Test
    public void ed25519_KeyThatCannotBeRead_IsNotVerified() {
        byte[] signature = new byte[64];
        assertFalse(SignatureVerifier.verify("ed25519",
            key("{\"kty\":\"OKP\",\"crv\":\"Ed25519\"}"), DATA, signature));
        assertFalse(SignatureVerifier.verify("ed25519",
            key("{\"kty\":\"OKP\",\"x\":\"AAAA\"}"), DATA, signature));
        assertFalse(SignatureVerifier.verify("ed25519",
            key("{\"kty\":\"OKP\",\"x\":\"A\"}"), DATA, signature));
    }

    @Test
    public void rsaPss_SignedHere_Verifies() throws Exception {
        byte[] signature = signRsaPss(DATA);
        JsonWebKey key = key(KeyFixtures.rsaKey());
        assertTrue(SignatureVerifier.verify(
            "rsa-pss-sha512", key, DATA, signature));
    }

    @Test
    public void rsaPss_SignatureOfOtherContent_IsNotVerified()
        throws Exception {
        byte[] other = Arrays.copyOf(DATA, DATA.length + 1);
        other[DATA.length] = ' ';
        byte[] signature = signRsaPss(other);
        assertFalse(SignatureVerifier.verify(
            "rsa-pss-sha512", key(KeyFixtures.rsaKey()), DATA, signature));
    }

    @Test
    public void rsaPss_KeyUnder2048Bits_IsNotUsed() throws Exception {
        assertFalse(signsAndVerifiesWithANewKey(1536));
        assertFalse(signsAndVerifiesWithANewKey(2047));
        assertTrue(signsAndVerifiesWithANewKey(2048));
    }

    @Test
    public void rsaPss_SignatureLongerThanTheKey_IsNotVerified() {
        byte[] tooLong = new byte[300];
        Arrays.fill(tooLong, (byte) 0xFF);
        assertFalse(SignatureVerifier.verify(
            "rsa-pss-sha512", key(KeyFixtures.rsaKey()), DATA, tooLong));
    }

    @Test
    public void rsaPss_KeyThatCannotBeRead_IsNotVerified() {
        assertFalse(SignatureVerifier.verify(
            "rsa-pss-sha512",
            key("{\"kty\":\"RSA\",\"e\":\"AQAB\"}"),
            DATA,
            new byte[256]));
        assertFalse(SignatureVerifier.verify(
            "rsa-pss-sha512",
            key("{\"kty\":\"RSA\",\"e\":\"AQAB\",\"n\":\"A\"}"),
            DATA,
            new byte[256]));
    }

    @Test
    public void ecdsa_SignedHere_Verifies() throws Exception {
        // Many key pairs, so that r and s with their top bit set, which
        // need a leading zero in DER, are covered.
        for (int i = 0; i < 16; i++) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = generator.generateKeyPair();
            JsonWebKey key = ecKey((ECPublicKey) pair.getPublic());
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(pair.getPrivate());
            signer.update(DATA);
            byte[] der = signer.sign();
            byte[] raw = derToRaw(der);
            assertTrue(SignatureVerifier.verify(
                "ecdsa-p256-sha256", key, DATA, raw));
            assertFalse(
                SignatureVerifier.verify(
                    "ecdsa-p256-sha256", key, DATA, der),
                "A DER signature is not the pairing RFC 9421 section " +
                    "3.3.4 specifies, so it should not check out.");
            raw[10] = (byte) (raw[10] ^ 0x01);
            assertFalse(SignatureVerifier.verify(
                "ecdsa-p256-sha256", key, DATA, raw));
        }
    }

    @Test
    public void ecdsa_PointOffTheCurveOrWrongSizes_AreNotVerified()
        throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(DATA);
        byte[] raw = derToRaw(signer.sign());

        BigInteger x = publicKey.getW().getAffineX();
        BigInteger y = publicKey.getW().getAffineY().add(BigInteger.ONE);
        JsonWebKey offCurve = key("{\"kty\":\"EC\",\"crv\":\"P-256\"," +
            "\"x\":\"" + Base64Url.encode(fixed(x)) + "\"," +
            "\"y\":\"" + Base64Url.encode(fixed(y)) + "\"}");
        assertFalse(SignatureVerifier.verify(
            "ecdsa-p256-sha256", offCurve, DATA, raw));

        JsonWebKey shortX = key("{\"kty\":\"EC\",\"crv\":\"P-256\"," +
            "\"x\":\"" + Base64Url.encode(Arrays.copyOf(fixed(x), 31)) +
            "\",\"y\":\"" + Base64Url.encode(
                fixed(publicKey.getW().getAffineY())) + "\"}");
        assertFalse(SignatureVerifier.verify(
            "ecdsa-p256-sha256", shortX, DATA, raw));

        JsonWebKey good = ecKey(publicKey);
        assertFalse(SignatureVerifier.verify(
            "ecdsa-p256-sha256", good, DATA, Arrays.copyOf(raw, 63)));
        assertFalse(SignatureVerifier.verify(
            "ecdsa-p256-sha256", good, DATA, new byte[64]));
    }

    /**
     * A key is used only where its type and curve are written as RFC 7518
     * and RFC 8037 register them, and an OKP or EC key has to name its
     * curve.
     */
    @Test
    public void keyWithAnotherTypeOrCurve_IsNotVerified() throws Exception {
        Map<String, Object> source =
            JsonReader.tryParseObject(KeyFixtures.ed25519Key());
        assertNotNull(source);
        byte[] ed25519 = Ed25519Signer.sign(
            Base64Url.tryDecode((String) source.get("d")), DATA);
        String x = "\"x\":\"" + source.get("x") + "\"}";
        assertTrue(SignatureVerifier.verify("ed25519",
            key("{\"kty\":\"OKP\",\"crv\":\"Ed25519\"," + x), DATA, ed25519));
        for (String start : new String[]{
            "{\"kty\":\"OKP\",",
            "{\"kty\":\"OKP\",\"crv\":\"ed25519\",",
            "{\"kty\":\"okp\",\"crv\":\"Ed25519\","}) {
            assertFalse(SignatureVerifier.verify(
                "ed25519", key(start + x), DATA, ed25519), start);
        }

        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(DATA);
        byte[] ecdsa = derToRaw(signer.sign());
        String point = "\"x\":\"" + Base64Url.encode(
            fixed(publicKey.getW().getAffineX())) + "\",\"y\":\"" +
            Base64Url.encode(fixed(publicKey.getW().getAffineY())) + "\"}";
        assertTrue(SignatureVerifier.verify("ecdsa-p256-sha256",
            key("{\"kty\":\"EC\",\"crv\":\"P-256\"," + point), DATA, ecdsa));
        for (String start : new String[]{
            "{\"kty\":\"EC\",",
            "{\"kty\":\"EC\",\"crv\":\"p-256\",",
            "{\"kty\":\"ec\",\"crv\":\"P-256\","}) {
            assertFalse(SignatureVerifier.verify("ecdsa-p256-sha256",
                key(start + point), DATA, ecdsa), start);
        }
    }

    /**
     * RFC 7518 section 6.3.1.1 has the modulus use the fewest bytes, so the
     * same modulus with a zero byte before it is not a key, and nor is a
     * key whose type is in another case.
     */
    @Test
    public void rsaPss_KeyWrittenAnotherWay_IsNotVerified() throws Exception {
        byte[] signature = signRsaPss(DATA);
        Map<String, Object> source =
            JsonReader.tryParseObject(KeyFixtures.rsaKey());
        assertNotNull(source);
        byte[] n = Base64Url.tryDecode((String) source.get("n"));
        byte[] padded = new byte[n.length + 1];
        System.arraycopy(n, 0, padded, 1, n.length);
        String e = "\"e\":\"" + source.get("e") + "\",\"n\":\"";
        assertTrue(SignatureVerifier.verify("rsa-pss-sha512",
            key("{\"kty\":\"RSA\"," + e + Base64Url.encode(n) + "\"}"),
            DATA, signature));
        assertFalse(SignatureVerifier.verify("rsa-pss-sha512",
            key("{\"kty\":\"RSA\"," + e + Base64Url.encode(padded) + "\"}"),
            DATA, signature));
        assertFalse(SignatureVerifier.verify("rsa-pss-sha512",
            key("{\"kty\":\"rsa\"," + e + Base64Url.encode(n) + "\"}"),
            DATA, signature));
    }

    private static void assertResolves(
        String keyJson,
        String signatureAlgorithm,
        String name,
        boolean supported) {
        AlgorithmResolution resolution = SignatureVerifier.resolveAlgorithm(
            key(keyJson), signatureAlgorithm);
        assertEquals(
            name,
            resolution.getName(),
            "The key '" + keyJson + "' with the signature naming '" +
                signatureAlgorithm + "' should settle on '" + name + "'.");
        assertEquals(supported, resolution.isSupported());
    }

    private static JsonWebKey key(String json) {
        Map<String, Object> source = JsonReader.tryParseObject(json);
        assertNotNull(source);
        JsonWebKey key = JsonWebKey.parse(source);
        assertNotNull(key);
        return key;
    }

    private static JsonWebKey ecKey(ECPublicKey publicKey) {
        return key("{\"kty\":\"EC\",\"crv\":\"P-256\"," +
            "\"x\":\"" + Base64Url.encode(
                fixed(publicKey.getW().getAffineX())) + "\"," +
            "\"y\":\"" + Base64Url.encode(
                fixed(publicKey.getW().getAffineY())) + "\"}");
    }

    /**
     * Sign with the RSA-PSS test key, skipping the test on a Java version
     * that has no RSA-PSS.
     */
    @Test
    public void rsaPss_KeyLongerThan8192Bits_IsRefused() throws Exception {
        // A genuine signature by a key of about 8200 bits, made here from
        // two primes, so only the key's length can refuse it.
        java.util.Random random = new java.util.Random(8200);
        BigInteger p = BigInteger.probablePrime(4100, random);
        BigInteger q = BigInteger.probablePrime(4100, random);
        assertRsaRefused(p, q, BigInteger.valueOf(65537));
    }

    @Test
    public void rsaPss_ExponentLongerThan33Bits_IsRefused() throws Exception {
        java.util.Random random = new java.util.Random(34);
        BigInteger p = BigInteger.probablePrime(1024, random);
        BigInteger q = BigInteger.probablePrime(1024, random);
        // A prime of 34 bits, so it shares no factor with (p-1)(q-1)
        // unless it divides it, which the loop rules out.
        BigInteger e = BigInteger.ONE.shiftLeft(33).nextProbablePrime();
        BigInteger phi = p.subtract(BigInteger.ONE)
            .multiply(q.subtract(BigInteger.ONE));
        while (phi.mod(e).signum() == 0) {
            e = e.nextProbablePrime();
        }
        assertRsaRefused(p, q, e);
    }

    /**
     * Sign with the key the primes and exponent make, and check that the
     * signature checks out by the JDK yet is refused here.
     */
    private static void assertRsaRefused(BigInteger p, BigInteger q, BigInteger e)
        throws GeneralSecurityException {
        Signature signer;
        try {
            signer = Signature.getInstance("RSASSA-PSS");
        } catch (NoSuchAlgorithmException noPss) {
            assumeTrue(false, "This Java version has no RSA-PSS.");
            return;
        }
        BigInteger n = p.multiply(q);
        BigInteger d = e.modInverse(p.subtract(BigInteger.ONE)
            .multiply(q.subtract(BigInteger.ONE)));
        PSSParameterSpec pss = new PSSParameterSpec(
            "SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1);
        signer.setParameter(pss);
        signer.initSign(KeyFactory.getInstance("RSA").generatePrivate(
            new RSAPrivateKeySpec(n, d)));
        signer.update(DATA);
        byte[] signature = signer.sign();
        Signature check = Signature.getInstance("RSASSA-PSS");
        check.setParameter(pss);
        check.initVerify(KeyFactory.getInstance("RSA").generatePublic(
            new java.security.spec.RSAPublicKeySpec(n, e)));
        check.update(DATA);
        assertTrue(check.verify(signature),
            "The signature should be genuine, so only the key's length " +
                "refuses it.");
        JsonWebKey key = key("{\"kty\":\"RSA\",\"alg\":\"PS512\"," +
            "\"n\":\"" + Base64Url.encode(unsigned(n)) + "\"," +
            "\"e\":\"" + Base64Url.encode(unsigned(e)) + "\"}");
        assertFalse(SignatureVerifier.verify(
            "rsa-pss-sha512", key, DATA, signature));
    }

    /** A positive number's bytes with no leading zero byte. */
    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        return bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }

    /**
     * Signs DATA with a new RSA key of the given size, and checks the
     * signature with that key's public half.
     */
    private static boolean signsAndVerifiesWithANewKey(int bits)
        throws GeneralSecurityException {
        Signature signer;
        try {
            signer = Signature.getInstance("RSASSA-PSS");
        } catch (NoSuchAlgorithmException e) {
            assumeTrue(false, "This Java version has no RSA-PSS.");
            return false;
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        KeyPair pair = generator.generateKeyPair();
        signer.setParameter(new PSSParameterSpec(
            "SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1));
        signer.initSign(pair.getPrivate());
        signer.update(DATA);
        byte[] signature = signer.sign();
        java.security.interfaces.RSAPublicKey publicKey =
            (java.security.interfaces.RSAPublicKey) pair.getPublic();
        String json = "{\"kty\":\"RSA\",\"n\":\"" +
            unsignedBase64Url(publicKey.getModulus()) + "\",\"e\":\"" +
            unsignedBase64Url(publicKey.getPublicExponent()) + "\"}";
        return SignatureVerifier.verify("rsa-pss-sha512", key(json), DATA,
            signature);
    }

    private static String unsignedBase64Url(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(bytes);
    }

    private static byte[] signRsaPss(byte[] data)
        throws GeneralSecurityException {
        Signature signer;
        try {
            signer = Signature.getInstance("RSASSA-PSS");
        } catch (NoSuchAlgorithmException e) {
            assumeTrue(false, "This Java version has no RSA-PSS.");
            return null;
        }
        Map<String, Object> source =
            JsonReader.tryParseObject(KeyFixtures.rsaKey());
        assertNotNull(source);
        PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(
            new RSAPrivateKeySpec(
                new BigInteger(1, Base64Url.tryDecode((String) source.get("n"))),
                new BigInteger(1, Base64Url.tryDecode((String) source.get("d")))));
        signer.setParameter(new PSSParameterSpec(
            "SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1));
        signer.initSign(privateKey);
        signer.update(data);
        return signer.sign();
    }

    /** A P-256 coordinate as exactly 32 bytes. */
    private static byte[] fixed(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] result = new byte[32];
        int copy = Math.min(32, bytes.length);
        System.arraycopy(bytes, bytes.length - copy, result, 32 - copy, copy);
        return result;
    }

    /** Read a DER ECDSA signature into the 64 byte pairing of r and s. */
    private static byte[] derToRaw(byte[] der) {
        int offset = 2;
        int rLength = der[offset + 1];
        byte[] r = Arrays.copyOfRange(der, offset + 2, offset + 2 + rLength);
        offset = offset + 2 + rLength;
        int sLength = der[offset + 1];
        byte[] s = Arrays.copyOfRange(der, offset + 2, offset + 2 + sLength);
        byte[] raw = new byte[64];
        byte[] rFixed = fixed(new BigInteger(1, r));
        byte[] sFixed = fixed(new BigInteger(1, s));
        System.arraycopy(rFixed, 0, raw, 0, 32);
        System.arraycopy(sFixed, 0, raw, 32, 32);
        return raw;
    }
}
