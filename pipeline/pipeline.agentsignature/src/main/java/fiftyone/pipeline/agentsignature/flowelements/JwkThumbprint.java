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

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Computes the thumbprint of a public key, being the short fingerprint that
 * the 'keyid' signature parameter carries. RFC 7638 defines the thumbprint
 * for RSA and EC keys and RFC 8037 Appendix A.3 adds the OKP keys that
 * Ed25519 uses.
 */
final class JwkThumbprint {

    private JwkThumbprint() {
    }

    /**
     * Compute the thumbprint of a key.
     * @param key the key
     * @return the thumbprint as base64url text, or null when the key is not
     * of a type this element knows how to fingerprint
     */
    static String compute(JsonWebKey key) {
        String canonical = buildCanonicalJson(key);
        if (canonical == null) {
            return null;
        }
        return computeFromCanonicalJson(canonical);
    }

    /**
     * Compute the thumbprint of a key given the canonical JSON that
     * RFC 7638 section 3 step 1 describes.
     * @param canonicalJson the required members of the key, in
     *                      lexicographic order of name, with no whitespace
     * @return the thumbprint as base64url text
     */
    static String computeFromCanonicalJson(String canonicalJson) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            return Base64Url.encode(hash.digest(utf8(canonicalJson)));
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException(e);
        }
    }

    /**
     * Build the canonical JSON for a key, being only the members that
     * RFC 7638 and RFC 8037 name as required, in lexicographic order of
     * name and with no whitespace.
     * @param key the key
     * @return the canonical JSON, or null when the key is not of a type
     * this element knows how to fingerprint, or is missing a required
     * member
     */
    static String buildCanonicalJson(JsonWebKey key) {
        if (key == null) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        String type = key.getKeyType();
        if ("OKP".equals(type)) {
            // RFC 8037 Appendix A.3 names crv, kty and x.
            if (isEmpty(key.getCurve()) || isEmpty(key.getX())) {
                return null;
            }
            builder.append('{');
            appendMember(builder, "crv", key.getCurve(), true);
            appendMember(builder, "kty", type, false);
            appendMember(builder, "x", key.getX(), false);
            builder.append('}');
        } else if ("EC".equals(type)) {
            // RFC 7638 section 3.2 names crv, kty, x and y.
            if (isEmpty(key.getCurve()) ||
                isEmpty(key.getX()) ||
                isEmpty(key.getY())) {
                return null;
            }
            builder.append('{');
            appendMember(builder, "crv", key.getCurve(), true);
            appendMember(builder, "kty", type, false);
            appendMember(builder, "x", key.getX(), false);
            appendMember(builder, "y", key.getY(), false);
            builder.append('}');
        } else if ("RSA".equals(type)) {
            // RFC 7638 section 3.2 names e, kty and n.
            if (isEmpty(key.getExponent()) || isEmpty(key.getModulus())) {
                return null;
            }
            builder.append('{');
            appendMember(builder, "e", key.getExponent(), true);
            appendMember(builder, "kty", type, false);
            appendMember(builder, "n", key.getModulus(), false);
            builder.append('}');
        } else {
            return null;
        }
        return builder.toString();
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static void appendMember(
        StringBuilder builder,
        String name,
        String value,
        boolean first) {
        if (first == false) {
            builder.append(',');
        }
        builder.append('"').append(name).append("\":\"");
        appendEscaped(builder, value);
        builder.append('"');
    }

    private static void appendEscaped(StringBuilder builder, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    builder.append("\\\"");
                    break;
                case '\\':
                    builder.append("\\\\");
                    break;
                default:
                    if (c < ' ') {
                        builder.append(
                            String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        builder.append(c);
                    }
                    break;
            }
        }
    }

    /**
     * Encode text as UTF-8, writing the replacement character U+FFFD for
     * half of a surrogate pair on its own. Java's own encoder writes '?'
     * there, which would give a different thumbprint from the other
     * implementations of this element for the same key.
     */
    static byte[] utf8(String value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int codePoint;
            if (Character.isHighSurrogate(c) &&
                i + 1 < value.length() &&
                Character.isLowSurrogate(value.charAt(i + 1))) {
                codePoint = Character.toCodePoint(c, value.charAt(i + 1));
                i++;
            } else if (Character.isSurrogate(c)) {
                codePoint = 0xFFFD;
            } else {
                codePoint = c;
            }
            if (codePoint < 0x80) {
                out.write(codePoint);
            } else if (codePoint < 0x800) {
                out.write(0xC0 | (codePoint >> 6));
                out.write(0x80 | (codePoint & 0x3F));
            } else if (codePoint < 0x10000) {
                out.write(0xE0 | (codePoint >> 12));
                out.write(0x80 | ((codePoint >> 6) & 0x3F));
                out.write(0x80 | (codePoint & 0x3F));
            } else {
                out.write(0xF0 | (codePoint >> 18));
                out.write(0x80 | ((codePoint >> 12) & 0x3F));
                out.write(0x80 | ((codePoint >> 6) & 0x3F));
                out.write(0x80 | (codePoint & 0x3F));
            }
        }
        return out.toByteArray();
    }
}
