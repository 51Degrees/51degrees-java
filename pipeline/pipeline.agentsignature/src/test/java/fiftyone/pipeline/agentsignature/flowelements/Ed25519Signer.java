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

import java.math.BigInteger;

/**
 * Signs with Ed25519 as RFC 8032 sections 5.1.5 and 5.1.6 describe, so the
 * tests can sign requests on every Java version they run on, including
 * Java 8 and 11, whose standard library cannot sign with Ed25519. It uses
 * the point arithmetic of {@link Ed25519Verifier}.
 */
final class Ed25519Signer {

    private Ed25519Signer() {
    }

    /**
     * Work out the public key of a private key.
     * @param seed the 32 byte private key
     * @return the 32 byte public key
     */
    static byte[] publicKey(byte[] seed) {
        return Ed25519Verifier.compress(
            Ed25519Verifier.multiplyBase(secretScalar(seed)));
    }

    /**
     * Sign a message.
     * @param seed the 32 byte private key
     * @param message the bytes to sign
     * @return the 64 byte signature
     */
    static byte[] sign(byte[] seed, byte[] message) {
        byte[] hash = Ed25519Verifier.sha512(seed);
        BigInteger a = secretScalar(seed);
        byte[] prefix = new byte[32];
        System.arraycopy(hash, 32, prefix, 0, 32);
        byte[] publicKey = Ed25519Verifier.compress(
            Ed25519Verifier.multiplyBase(a));
        BigInteger r = Ed25519Verifier.sha512ModL(prefix, message);
        byte[] rBytes = Ed25519Verifier.compress(
            Ed25519Verifier.multiplyBase(r));
        BigInteger k = Ed25519Verifier.sha512ModL(rBytes, publicKey, message);
        BigInteger s = r.add(k.multiply(a)).mod(Ed25519Verifier.L);
        byte[] signature = new byte[64];
        System.arraycopy(rBytes, 0, signature, 0, 32);
        System.arraycopy(
            Ed25519Verifier.toLittleEndian(s, 32), 0, signature, 32, 32);
        return signature;
    }

    /**
     * The secret scalar of RFC 8032 section 5.1.5 steps 1 and 2.
     */
    private static BigInteger secretScalar(byte[] seed) {
        if (seed == null || seed.length != 32) {
            throw new IllegalArgumentException(
                "An Ed25519 private key is 32 bytes.");
        }
        byte[] hash = Ed25519Verifier.sha512(seed);
        byte[] low = new byte[32];
        System.arraycopy(hash, 0, low, 0, 32);
        low[0] = (byte) (low[0] & 0xF8);
        low[31] = (byte) (low[31] & 0x7F);
        low[31] = (byte) (low[31] | 0x40);
        return Ed25519Verifier.fromLittleEndian(low);
    }
}
