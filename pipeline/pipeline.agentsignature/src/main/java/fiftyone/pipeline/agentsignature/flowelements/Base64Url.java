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

import java.util.Base64;

/**
 * The base64url encoding without padding that RFC 7515 Appendix C defines.
 * JSON Web Keys and key thumbprints use it.
 */
final class Base64Url {

    private Base64Url() {
    }

    /**
     * Decode base64url text into bytes. Padding is added where the text
     * leaves it off, and the standard alphabet's '+' and '/' are accepted
     * as well, as the .NET element accepts them. Spaces, tabs and line
     * breaks inside the text are ignored, as .NET's decoder ignores them.
     * @param value the text to decode
     * @return the bytes decoded, or null when the text could not be decoded
     */
    static byte[] tryDecode(String value) {
        if (value == null) {
            return null;
        }
        String padded = value.replace('-', '+').replace('_', '/');
        switch (padded.length() % 4) {
            case 2:
                padded += "==";
                break;
            case 3:
                padded += "=";
                break;
            case 1:
                return null;
            default:
                break;
        }
        StringBuilder text = new StringBuilder(padded.length());
        for (int i = 0; i < padded.length(); i++) {
            char c = padded.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                text.append(c);
            }
        }
        try {
            return Base64.getDecoder().decode(text.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Encode bytes as base64url text without padding.
     * @param bytes the bytes to encode
     * @return the encoded text
     */
    static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
