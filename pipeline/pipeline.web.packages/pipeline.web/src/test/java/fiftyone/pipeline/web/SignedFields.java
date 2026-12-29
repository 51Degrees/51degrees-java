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

package fiftyone.pipeline.web;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Makes the three signature headers of a request, with a P-256 key made for
 * it. The Signature-Agent header carries the public key, so nothing is
 * fetched to check the signature.
 */
final class SignedFields {

    /** The bytes of one coordinate of the key, or of half the signature. */
    private static final int SIZE = 32;

    private static final long YEAR_SECONDS = 365L * 24 * 60 * 60;

    private SignedFields() {
    }

    /**
     * Signs the authority and the address of a request for the path /.
     * @param scheme the scheme of the request
     * @param authority the host and any port that is not the default one
     * @return the name and value of each header
     */
    static String[][] over(String scheme, String authority)
        throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        ECPublicKey key = (ECPublicKey) pair.getPublic();
        // The members in the order RFC 7638 takes the thumbprint of.
        String jwk = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" +
            coordinate(key.getW().getAffineX()) + "\",\"y\":\"" +
            coordinate(key.getW().getAffineY()) + "\"}";
        String thumbprint = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(
                jwk.getBytes(StandardCharsets.US_ASCII)));
        String agent = "\"data:application/" +
            "http-message-signatures-directory+json;base64," +
            Base64.getEncoder().encodeToString(("{\"keys\":[" + jwk + "]}")
                .getBytes(StandardCharsets.US_ASCII)) + "\"";

        long now = System.currentTimeMillis() / 1000;
        String parameters = "(\"@authority\" \"@target-uri\" " +
            "\"signature-agent\";key=\"agent1\");created=" + now +
            ";expires=" + (now + YEAR_SECONDS) + ";keyid=\"" + thumbprint +
            "\";alg=\"ecdsa-p256-sha256\";tag=\"web-bot-auth\"";
        String base = "\"@authority\": " + authority + "\n" +
            "\"@target-uri\": " + scheme + "://" + authority + "/\n" +
            "\"signature-agent\";key=\"agent1\": " + agent + "\n" +
            "\"@signature-params\": " + parameters;
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(base.getBytes(StandardCharsets.US_ASCII));
        return new String[][] {
            {"signature", "sig1=:" + Base64.getEncoder().encodeToString(
                joined(signer.sign())) + ":"},
            {"signature-input", "sig1=" + parameters},
            {"signature-agent", "agent1=" + agent},
        };
    }

    private static String coordinate(BigInteger value) {
        byte[] bytes = new byte[SIZE];
        copy(value, bytes, 0);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * The two numbers of a signature one after the other, as RFC 9421 section
     * 3.3.4 has them. Java gives each as a DER integer in a sequence.
     */
    private static byte[] joined(byte[] der) {
        byte[] joined = new byte[2 * SIZE];
        int length = der[3];
        copy(integer(der, 4, length), joined, 0);
        copy(integer(der, 6 + length, der[5 + length]), joined, SIZE);
        return joined;
    }

    private static BigInteger integer(byte[] der, int start, int length) {
        return new BigInteger(1, Arrays.copyOfRange(
            der, start, start + length));
    }

    /** Writes a number in 32 bytes, with any zeros in front. */
    private static void copy(BigInteger value, byte[] to, int start) {
        byte[] bytes = value.toByteArray();
        int length = Math.min(bytes.length, SIZE);
        System.arraycopy(
            bytes, bytes.length - length, to, start + SIZE - length, length);
    }
}
