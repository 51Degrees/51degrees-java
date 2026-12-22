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

import java.time.Instant;
import java.util.Map;

/**
 * One public key from a key directory, as RFC 7517 defines a JSON Web Key.
 */
final class JsonWebKey {

    /**
     * The point above which a 'nbf' or 'exp' value is read as milliseconds
     * rather than the seconds the drafts specify. At least one published
     * directory serves milliseconds, and a seconds value this large is a
     * date more than a thousand years away.
     */
    static final long MILLISECOND_THRESHOLD = 100000000000L;

    /**
     * The earliest and latest Unix seconds read as a key time. They are the
     * first second of the year 1 and the last second of the year 9999, the
     * range the other implementations of this element can hold, so that a
     * time outside it is read as no limit in every language alike.
     */
    private static final long EARLIEST_SECONDS = -62135596800L;
    private static final long LATEST_SECONDS = 253402300799L;

    private String keyType;
    private String keyId;
    private String use;
    private String algorithm;
    private String curve;
    private String x;
    private String y;
    private String modulus;
    private String exponent;
    private Instant notBefore;
    private Instant expires;
    private boolean timesWereInMilliseconds;
    private volatile String thumbprint;

    private JsonWebKey() {
    }

    /**
     * Read a key from the parsed directory JSON.
     * @param source the key object
     * @return the key, or null when the object carries no key type
     */
    static JsonWebKey parse(Map<String, Object> source) {
        String keyType = JsonReader.getString(source, "kty");
        if (keyType == null || keyType.isEmpty()) {
            return null;
        }
        JsonWebKey key = new JsonWebKey();
        key.keyType = keyType;
        key.keyId = JsonReader.getString(source, "kid");
        key.use = JsonReader.getString(source, "use");
        key.algorithm = JsonReader.getString(source, "alg");
        key.curve = JsonReader.getString(source, "crv");
        key.x = JsonReader.getString(source, "x");
        key.y = JsonReader.getString(source, "y");
        key.modulus = JsonReader.getString(source, "n");
        key.exponent = JsonReader.getString(source, "e");
        key.notBefore = key.readTime(JsonReader.getLong(source, "nbf"));
        key.expires = key.readTime(JsonReader.getLong(source, "exp"));
        return key;
    }

    /**
     * @return the key type, for example 'OKP' for Ed25519, 'RSA' or 'EC'
     */
    String getKeyType() {
        return keyType;
    }

    /**
     * @return the key identifier the directory gives the key
     */
    String getKeyId() {
        return keyId;
    }

    /**
     * @return what the key is for, normally 'sig'
     */
    String getUse() {
        return use;
    }

    /**
     * @return the algorithm the key is for, in the JOSE names RFC 7518
     * registers, for example 'PS512'
     */
    String getAlgorithm() {
        return algorithm;
    }

    /**
     * @return the curve, for example 'Ed25519' or 'P-256'
     */
    String getCurve() {
        return curve;
    }

    /**
     * @return the 'x' parameter, base64url encoded
     */
    String getX() {
        return x;
    }

    /**
     * @return the 'y' parameter, base64url encoded
     */
    String getY() {
        return y;
    }

    /**
     * @return the RSA modulus, base64url encoded
     */
    String getModulus() {
        return modulus;
    }

    /**
     * @return the RSA public exponent, base64url encoded
     */
    String getExponent() {
        return exponent;
    }

    /**
     * @return the time from which the key is valid, or null
     */
    Instant getNotBefore() {
        return notBefore;
    }

    /**
     * @return the time at which the key stops being valid, or null
     */
    Instant getExpires() {
        return expires;
    }

    /**
     * @return true when a 'nbf' or 'exp' value had to be read as
     * milliseconds
     */
    boolean timesWereInMilliseconds() {
        return timesWereInMilliseconds;
    }

    /**
     * The thumbprint of the key, being the short fingerprint that the
     * 'keyid' signature parameter carries, worked out the first time it is
     * asked for.
     * @return the thumbprint, or an empty string when the key cannot be
     * fingerprinted
     */
    String getThumbprint() {
        String result = thumbprint;
        if (result == null) {
            result = JwkThumbprint.compute(this);
            if (result == null) {
                result = "";
            }
            thumbprint = result;
        }
        return result;
    }

    /**
     * Answer whether the key was valid at the given time.
     * @param when the time to test
     * @return true when the directory placed no limits on the key, or when
     * the limits include the time given
     */
    boolean isValidAt(Instant when) {
        if (notBefore != null && when.isBefore(notBefore)) {
            return false;
        }
        if (expires != null && when.isAfter(expires)) {
            return false;
        }
        return true;
    }

    private Instant readTime(Long value) {
        if (value == null) {
            return null;
        }
        long seconds = value;
        if (seconds > MILLISECOND_THRESHOLD) {
            seconds /= 1000;
            timesWereInMilliseconds = true;
        }
        if (seconds < EARLIEST_SECONDS || seconds > LATEST_SECONDS) {
            return null;
        }
        return Instant.ofEpochSecond(seconds);
    }
}
