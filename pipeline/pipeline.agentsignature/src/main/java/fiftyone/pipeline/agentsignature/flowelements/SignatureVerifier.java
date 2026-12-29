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

import fiftyone.pipeline.agentsignature.Constants;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EllipticCurve;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Locale;

/**
 * Settles which algorithm a signature is checked with, and checks it
 * against a public key.
 * <p>
 * Only the Java standard library is used. Ed25519 is in it from Java 15,
 * and on earlier versions {@link Ed25519Verifier} checks it instead.
 * RSA-PSS and ECDSA are named as text, so the code compiles against the
 * Java 8 API, and a Java platform that lacks one reports a signature made
 * with it as not checking out.
 */
final class SignatureVerifier {

    /**
     * The start of the DER encoded SubjectPublicKeyInfo of an Ed25519 key,
     * which RFC 8410 section 4 defines, to which the 32 byte key is added.
     */
    private static final byte[] ED25519_KEY_PREFIX = new byte[]{
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21,
        0x00};

    /** The length of an Ed25519 public key in bytes. */
    private static final int ED25519_KEY_SIZE = 32;

    /** The length of an Ed25519 signature, R then S, in bytes. */
    private static final int ED25519_SIGNATURE_SIZE = 64;

    /** The length of a P-256 coordinate, and of r and s, in bytes. */
    private static final int P256_SIZE = 32;

    /**
     * RFC 9421 section 3.3.1 specifies SHA-512 for both the hash and MGF1,
     * and a salt of 64 bytes, the length of the hash.
     */
    private static final PSSParameterSpec PSS_SHA512 = new PSSParameterSpec(
        "SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1);

    /** True when the Java platform has Ed25519 itself. */
    private static final boolean JDK_HAS_ED25519 = jdkHasEd25519();

    /** The P-256 curve, or null when the platform does not have it. */
    private static final ECParameterSpec P256 = p256();

    private SignatureVerifier() {
    }

    /**
     * Settle which algorithm a signature is to be checked with.
     * @param key the key from the agent's directory
     * @param signatureAlgorithm the 'alg' signature parameter, which is
     *                           optional and holds an RFC 9421 registry name
     * @return the algorithm settled on, or an unsupported resolution when
     * the key and the signature disagree, when neither says which algorithm
     * to use, or when the algorithm is one this element does not verify
     */
    static AlgorithmResolution resolveAlgorithm(
        JsonWebKey key,
        String signatureAlgorithm) {
        String fromKey = fromKey(key);
        String fromSignature =
            signatureAlgorithm == null || signatureAlgorithm.isEmpty()
                ? null
                : signatureAlgorithm.toLowerCase(Locale.ROOT);

        if (fromKey != null &&
            fromSignature != null &&
            fromKey.equals(fromSignature) == false) {
            // The key says one thing and the signature says another, so
            // there is nothing safe to check with.
            return new AlgorithmResolution(fromSignature, false);
        }

        String chosen = fromSignature != null ? fromSignature : fromKey;
        if (chosen == null) {
            String name = "";
            if (key != null) {
                if (key.getAlgorithm() != null) {
                    name = key.getAlgorithm();
                } else if (key.getKeyType() != null) {
                    name = key.getKeyType();
                }
            }
            return new AlgorithmResolution(name, false);
        }
        return new AlgorithmResolution(chosen, isSupported(chosen));
    }

    /**
     * Answer whether this element verifies signatures made with the named
     * algorithm.
     * @param algorithm the RFC 9421 registry name
     * @return true when the algorithm is one of the three
     */
    static boolean isSupported(String algorithm) {
        return Constants.ALGORITHM_ED25519.equals(algorithm) ||
            Constants.ALGORITHM_RSA_PSS_SHA512.equals(algorithm) ||
            Constants.ALGORITHM_ECDSA_P256_SHA256.equals(algorithm);
    }

    /**
     * Check a signature against a key. Nothing is thrown for any key or
     * signature content.
     * @param algorithm the RFC 9421 registry name of the algorithm
     * @param key the public key
     * @param signatureBase the bytes that were signed, being the ASCII of
     *                      the signature base
     * @param signature the signature bytes
     * @return true when the signature checks out, and false for any
     * failure, including a key this element cannot read, because a
     * signature that cannot be checked has not been checked
     */
    static boolean verify(
        String algorithm,
        JsonWebKey key,
        byte[] signatureBase,
        byte[] signature) {
        if (algorithm == null ||
            key == null ||
            signatureBase == null ||
            signature == null) {
            return false;
        }
        try {
            switch (algorithm) {
                case Constants.ALGORITHM_ED25519:
                    return verifyEd25519(key, signatureBase, signature);
                case Constants.ALGORITHM_RSA_PSS_SHA512:
                    return verifyRsaPss(key, signatureBase, signature);
                case Constants.ALGORITHM_ECDSA_P256_SHA256:
                    return verifyEcdsa(key, signatureBase, signature);
                default:
                    return false;
            }
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Whether Ed25519 signatures are checked by the Java platform itself,
     * rather than by {@link Ed25519Verifier}.
     * @return true on Java 15 and later
     */
    static boolean jdkVerifiesEd25519() {
        return JDK_HAS_ED25519;
    }

    /**
     * Check an Ed25519 signature with the Java platform's own Ed25519.
     * @param publicKey the 32 byte public key
     * @param data the bytes that were signed
     * @param signature the signature
     * @return the answer, or null when the platform has no Ed25519
     */
    static Boolean verifyEd25519WithJdk(
        byte[] publicKey,
        byte[] data,
        byte[] signature) {
        if (JDK_HAS_ED25519 == false) {
            return null;
        }
        try {
            byte[] encoded =
                new byte[ED25519_KEY_PREFIX.length + publicKey.length];
            System.arraycopy(
                ED25519_KEY_PREFIX, 0, encoded, 0, ED25519_KEY_PREFIX.length);
            System.arraycopy(
                publicKey,
                0,
                encoded,
                ED25519_KEY_PREFIX.length,
                publicKey.length);
            PublicKey key = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(encoded));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(data);
            return verifier.verify(signature);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    private static String fromKey(JsonWebKey key) {
        if (key == null) {
            return null;
        }
        // A key that names its own algorithm does so in the JOSE names that
        // RFC 7518 and RFC 8037 register, which are not the RFC 9421
        // registry names the signature uses.
        String algorithm = key.getAlgorithm();
        if (algorithm != null && algorithm.isEmpty() == false) {
            switch (algorithm.toUpperCase(Locale.ROOT)) {
                case "EDDSA":
                    return Constants.ALGORITHM_ED25519;
                case "PS512":
                    return Constants.ALGORITHM_RSA_PSS_SHA512;
                case "ES256":
                    return Constants.ALGORITHM_ECDSA_P256_SHA256;
                case "HS256":
                    return Constants.ALGORITHM_HMAC_SHA256;
                default:
                    // A JOSE algorithm with no RFC 9421 equivalent this
                    // element verifies. Report it as it was written.
                    return algorithm.toLowerCase(Locale.ROOT);
            }
        }
        String type = key.getKeyType();
        String curve = key.getCurve();
        if ("OKP".equals(type)) {
            return "Ed25519".equals(curve)
                ? Constants.ALGORITHM_ED25519
                : curve == null ? null : curve.toLowerCase(Locale.ROOT);
        }
        if ("EC".equals(type)) {
            // The name in another case still says which algorithm the key is
            // for, and verifyEcdsa does not read a key written that way.
            return "P-256".equalsIgnoreCase(curve)
                ? Constants.ALGORITHM_ECDSA_P256_SHA256
                : curve == null ? null : curve.toLowerCase(Locale.ROOT);
        }
        if ("oct".equals(type)) {
            // A shared secret, which the Web Bot Auth protocol forbids for
            // signing requests.
            return Constants.ALGORITHM_HMAC_SHA256;
        }
        // An RSA key on its own does not say which of the RSA algorithms
        // it is for, so the signature has to.
        return null;
    }

    private static boolean verifyEd25519(
        JsonWebKey key,
        byte[] signatureBase,
        byte[] signature) {
        // RFC 7518 and RFC 8037 compare the names of the key type and the
        // curve with regard to case, and require the curve.
        if ("OKP".equals(key.getKeyType()) == false ||
            "Ed25519".equals(key.getCurve()) == false) {
            return false;
        }
        byte[] publicKey = Base64Url.tryDecode(key.getX());
        if (publicKey == null || publicKey.length != ED25519_KEY_SIZE) {
            return false;
        }
        // RFC 8032 section 5.1.7 splits the signature into two halves of 32
        // bytes each, so it is 64 bytes on every Java version.
        if (signature.length != ED25519_SIGNATURE_SIZE) {
            return false;
        }
        Boolean result = verifyEd25519WithJdk(
            publicKey, signatureBase, signature);
        if (result != null) {
            return result;
        }
        return Ed25519Verifier.verify(publicKey, signatureBase, signature);
    }

    /** The shortest RSA modulus checked, in bits. */
    static final int MINIMUM_RSA_MODULUS_BITS = 2048;

    /** The longest RSA modulus checked, in bits. */
    static final int MAXIMUM_RSA_MODULUS_BITS = 8192;

    /** The longest RSA public exponent checked, in bits. */
    static final int MAXIMUM_RSA_EXPONENT_BITS = 33;

    private static boolean verifyRsaPss(
        JsonWebKey key,
        byte[] signatureBase,
        byte[] signature) throws GeneralSecurityException {
        if ("RSA".equals(key.getKeyType()) == false) {
            return false;
        }
        byte[] modulus = Base64Url.tryDecode(key.getModulus());
        byte[] exponent = Base64Url.tryDecode(key.getExponent());
        if (modulus == null || exponent == null) {
            return false;
        }
        // RFC 7518 section 6.3.1.1 has the modulus use the fewest bytes, so
        // one with a leading zero byte is not a key.
        if (modulus.length > 0 && modulus[0] == 0) {
            return false;
        }
        BigInteger n = new BigInteger(1, modulus);
        BigInteger e = new BigInteger(1, exponent);
        // A key is read where its modulus is from 2048 to 8192 bits and its
        // public exponent at most 33 bits, which covers the RSA keys Web Bot
        // Auth agents use. Any other key is refused before any check, and
        // counts as a signature that did not check out.
        if (n.bitLength() < MINIMUM_RSA_MODULUS_BITS ||
            n.bitLength() > MAXIMUM_RSA_MODULUS_BITS ||
            e.bitLength() > MAXIMUM_RSA_EXPONENT_BITS) {
            return false;
        }
        PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(
            new RSAPublicKeySpec(n, e));
        Signature verifier = Signature.getInstance("RSASSA-PSS");
        verifier.setParameter(PSS_SHA512);
        verifier.initVerify(publicKey);
        verifier.update(signatureBase);
        return verifier.verify(signature);
    }

    private static boolean verifyEcdsa(
        JsonWebKey key,
        byte[] signatureBase,
        byte[] signature) throws GeneralSecurityException {
        if ("EC".equals(key.getKeyType()) == false ||
            "P-256".equals(key.getCurve()) == false) {
            return false;
        }
        byte[] x = Base64Url.tryDecode(key.getX());
        byte[] y = Base64Url.tryDecode(key.getY());
        if (x == null || y == null || P256 == null ||
            x.length != P256_SIZE || y.length != P256_SIZE) {
            return false;
        }
        // RFC 9421 section 3.3.4 puts r and s side by side, each 32 bytes.
        if (signature.length != P256_SIZE * 2) {
            return false;
        }
        // ECDSA defines r and s only from 1 to one less than the order of
        // the curve, so a signature with either outside that range does not
        // check out, whatever the platform's own check makes of it.
        BigInteger order = P256.getOrder();
        BigInteger r = new BigInteger(1, Arrays.copyOfRange(
            signature, 0, P256_SIZE));
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(
            signature, P256_SIZE, P256_SIZE * 2));
        if (r.signum() == 0 || s.signum() == 0 ||
            r.compareTo(order) >= 0 || s.compareTo(order) >= 0) {
            return false;
        }
        ECPoint point = new ECPoint(
            new BigInteger(1, x),
            new BigInteger(1, y));
        // Java 8 does not check that a key's point is on the curve, so it
        // is checked here. A point off the curve is not a P-256 key.
        if (isOnCurve(point, P256.getCurve()) == false) {
            return false;
        }
        PublicKey publicKey = KeyFactory.getInstance("EC").generatePublic(
            new ECPublicKeySpec(point, P256));
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(signatureBase);
        return verifier.verify(toDer(signature));
    }

    /**
     * Whether a point satisfies y^2 = x^3 + ax + b over the curve's field,
     * with both coordinates inside the field.
     */
    private static boolean isOnCurve(ECPoint point, EllipticCurve curve) {
        BigInteger p = ((ECFieldFp) curve.getField()).getP();
        BigInteger x = point.getAffineX();
        BigInteger y = point.getAffineY();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
            return false;
        }
        BigInteger left = y.multiply(y).mod(p);
        BigInteger right = x.pow(3)
            .add(curve.getA().multiply(x))
            .add(curve.getB())
            .mod(p);
        return left.equals(right);
    }

    /**
     * Rewrite the 64 byte pairing of r and s as the DER sequence of two
     * integers that Java's SHA256withECDSA reads, since the format that
     * reads the pairing directly is not in Java 8.
     */
    private static byte[] toDer(byte[] signature) {
        byte[] r = new byte[P256_SIZE];
        byte[] s = new byte[P256_SIZE];
        System.arraycopy(signature, 0, r, 0, P256_SIZE);
        System.arraycopy(signature, P256_SIZE, s, 0, P256_SIZE);
        byte[] rDer = new BigInteger(1, r).toByteArray();
        byte[] sDer = new BigInteger(1, s).toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x30);
        out.write(2 + rDer.length + 2 + sDer.length);
        out.write(0x02);
        out.write(rDer.length);
        out.write(rDer, 0, rDer.length);
        out.write(0x02);
        out.write(sDer.length);
        out.write(sDer, 0, sDer.length);
        return out.toByteArray();
    }

    private static boolean jdkHasEd25519() {
        try {
            KeyFactory.getInstance("Ed25519");
            Signature.getInstance("Ed25519");
            return true;
        } catch (NoSuchAlgorithmException e) {
            return false;
        }
    }

    private static ECParameterSpec p256() {
        try {
            AlgorithmParameters parameters =
                AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }
}
