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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Verifies Ed25519 signatures as RFC 8032 section 5.1.7 describes, for the
 * Java versions whose standard library has no Ed25519.
 * <p>
 * The packages target Java 8, and Ed25519 came into the Java standard
 * library with Java 15, so on Java 8 to 14 there is nothing else to check
 * an Ed25519 signature with. Web Bot Auth agents sign with Ed25519, so
 * without this the element could verify no agent on those versions. Where
 * the Java platform has Ed25519, {@link SignatureVerifier} uses that
 * instead, and the tests check that both give the same answers.
 * <p>
 * This follows the reference code of RFC 8032 section 6, over
 * {@link BigInteger} and extended coordinates. It only verifies, and every
 * input to a verification is public, so it need not run in constant time.
 * The check is the cofactorless one, [S]B = R + [k]A, which is what the
 * Java platform's own Ed25519 checks. A public key or an R that does not
 * decode to a point, including a y that is not below p and an x of zero
 * with the sign bit set (section 5.1.3), and an S that is not below the
 * group order L, make the signature fail.
 */
final class Ed25519Verifier {

    /** The field prime, 2^255 - 19. */
    static final BigInteger P =
        BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));

    /** The order of the base point, L. */
    static final BigInteger L = BigInteger.ONE.shiftLeft(252).add(
        new BigInteger("27742317777372353535851937790883648493"));

    private static final BigInteger TWO = BigInteger.valueOf(2);

    /** The curve constant d, -121665 / 121666. */
    private static final BigInteger D = BigInteger.valueOf(-121665)
        .multiply(inverse(BigInteger.valueOf(121666))).mod(P);

    /** The square root of -1 modulo p. */
    private static final BigInteger SQRT_M1 =
        TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);

    /** The base point B, in extended coordinates. */
    private static final BigInteger[] BASE;

    static {
        BigInteger y = BigInteger.valueOf(4)
            .multiply(inverse(BigInteger.valueOf(5))).mod(P);
        BigInteger x = recoverX(y, 0);
        BASE = new BigInteger[]{x, y, BigInteger.ONE, x.multiply(y).mod(P)};
    }

    private static final BigInteger[] NEUTRAL = new BigInteger[]{
        BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO};

    private Ed25519Verifier() {
    }

    /**
     * Check an Ed25519 signature.
     * @param publicKey the 32 byte public key
     * @param message the bytes that were signed
     * @param signature the 64 byte signature
     * @return true when the signature checks out
     */
    static boolean verify(
        byte[] publicKey,
        byte[] message,
        byte[] signature) {
        if (publicKey == null || message == null || signature == null ||
            publicKey.length != 32 || signature.length != 64) {
            return false;
        }
        BigInteger[] a = decompress(publicKey);
        if (a == null) {
            return false;
        }
        byte[] rBytes = new byte[32];
        System.arraycopy(signature, 0, rBytes, 0, 32);
        BigInteger[] r = decompress(rBytes);
        if (r == null) {
            return false;
        }
        byte[] sBytes = new byte[32];
        System.arraycopy(signature, 32, sBytes, 0, 32);
        BigInteger s = fromLittleEndian(sBytes);
        if (s.compareTo(L) >= 0) {
            return false;
        }
        BigInteger k = sha512ModL(rBytes, publicKey, message);
        BigInteger[] sb = multiply(s, BASE);
        BigInteger[] ka = multiply(k, a);
        return equal(sb, add(r, ka));
    }

    /**
     * Multiply the base point by a scalar.
     * @param scalar the scalar
     * @return the point, in extended coordinates
     */
    static BigInteger[] multiplyBase(BigInteger scalar) {
        return multiply(scalar, BASE);
    }

    /**
     * Encode a point as RFC 8032 section 5.1.2 describes.
     * @param point the point, in extended coordinates
     * @return the 32 byte encoding
     */
    static byte[] compress(BigInteger[] point) {
        BigInteger zInverse = inverse(point[2]);
        BigInteger x = point[0].multiply(zInverse).mod(P);
        BigInteger y = point[1].multiply(zInverse).mod(P);
        BigInteger value = y;
        if (x.testBit(0)) {
            value = value.setBit(255);
        }
        return toLittleEndian(value, 32);
    }

    /**
     * Hash the parts given, one after another, with SHA-512 and read the
     * hash as a little endian number reduced modulo L.
     * @param parts the bytes to hash
     * @return the number
     */
    static BigInteger sha512ModL(byte[]... parts) {
        return fromLittleEndian(sha512(parts)).mod(L);
    }

    /**
     * Hash the parts given, one after another, with SHA-512.
     * @param parts the bytes to hash
     * @return the 64 byte hash
     */
    static byte[] sha512(byte[]... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            for (byte[] part : parts) {
                digest.update(part);
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform is required to provide SHA-512.
            throw new IllegalStateException(e);
        }
    }

    /**
     * Read bytes as a little endian unsigned number.
     * @param bytes the bytes
     * @return the number
     */
    static BigInteger fromLittleEndian(byte[] bytes) {
        byte[] bigEndian = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            bigEndian[i] = bytes[bytes.length - 1 - i];
        }
        return new BigInteger(1, bigEndian);
    }

    /**
     * Write a non-negative number as little endian bytes.
     * @param value the number, which must fit in the length given
     * @param length the number of bytes
     * @return the bytes
     */
    static byte[] toLittleEndian(BigInteger value, int length) {
        byte[] bigEndian = value.toByteArray();
        byte[] result = new byte[length];
        for (int i = 0; i < length && i < bigEndian.length; i++) {
            result[i] = bigEndian[bigEndian.length - 1 - i];
        }
        return result;
    }

    private static BigInteger inverse(BigInteger value) {
        return value.modPow(P.subtract(TWO), P);
    }

    /**
     * Find x from y and the sign of x, as RFC 8032 section 5.1.3 steps 2
     * to 4 describe.
     * @return x, or null when there is no such point
     */
    private static BigInteger recoverX(BigInteger y, int sign) {
        if (y.compareTo(P) >= 0) {
            return null;
        }
        BigInteger y2 = y.multiply(y);
        BigInteger x2 = y2.subtract(BigInteger.ONE)
            .multiply(inverse(D.multiply(y2).add(BigInteger.ONE).mod(P)))
            .mod(P);
        if (x2.signum() == 0) {
            return sign == 1 ? null : BigInteger.ZERO;
        }
        BigInteger x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
            x = x.multiply(SQRT_M1).mod(P);
        }
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
            return null;
        }
        if ((x.testBit(0) ? 1 : 0) != sign) {
            x = P.subtract(x);
        }
        return x;
    }

    /**
     * Decode a point as RFC 8032 section 5.1.3 describes.
     * @return the point in extended coordinates, or null when the bytes do
     * not name one
     */
    private static BigInteger[] decompress(byte[] bytes) {
        if (bytes.length != 32) {
            return null;
        }
        BigInteger y = fromLittleEndian(bytes);
        int sign = y.testBit(255) ? 1 : 0;
        y = y.clearBit(255);
        BigInteger x = recoverX(y, sign);
        if (x == null) {
            return null;
        }
        return new BigInteger[]{x, y, BigInteger.ONE, x.multiply(y).mod(P)};
    }

    private static BigInteger[] add(BigInteger[] p, BigInteger[] q) {
        BigInteger a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0]))
            .mod(P);
        BigInteger b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P);
        BigInteger c = p[3].multiply(TWO).multiply(D).multiply(q[3]).mod(P);
        BigInteger d = p[2].multiply(TWO).multiply(q[2]).mod(P);
        BigInteger e = b.subtract(a);
        BigInteger f = d.subtract(c);
        BigInteger g = d.add(c);
        BigInteger h = b.add(a);
        return new BigInteger[]{
            e.multiply(f).mod(P),
            g.multiply(h).mod(P),
            f.multiply(g).mod(P),
            e.multiply(h).mod(P)};
    }

    private static BigInteger[] multiply(BigInteger scalar, BigInteger[] point) {
        BigInteger[] result = NEUTRAL;
        BigInteger[] addend = point;
        for (int i = 0; i < scalar.bitLength(); i++) {
            if (scalar.testBit(i)) {
                result = add(result, addend);
            }
            addend = add(addend, addend);
        }
        return result;
    }

    private static boolean equal(BigInteger[] p, BigInteger[] q) {
        return p[0].multiply(q[2]).subtract(q[0].multiply(p[2])).mod(P)
                .signum() == 0 &&
            p[1].multiply(q[2]).subtract(q[1].multiply(p[2])).mod(P)
                .signum() == 0;
    }
}
