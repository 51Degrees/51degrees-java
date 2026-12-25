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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads the key and signature fixtures that the .NET and Rust packages'
 * tests share, which are test resources under
 * fiftyone/pipeline/agentsignature/fixtures. See SOURCE.txt there for where
 * each came from.
 */
final class KeyFixtures {

    /** The thumbprint of the RFC 9421 test Ed25519 key. */
    static final String ED25519_THUMBPRINT =
        "poqkLGiymh_W0uP6PZFw-dvez3QJT5SolqXBCW38r0U";

    /** The thumbprint of the RFC 9421 test RSA key. */
    static final String RSA_THUMBPRINT =
        "oD0HwocPBSfpNy5W3bpJeyFGY_IQ_YpqxSjQ3Yd-CLA";

    private static final String FOLDER =
        "/fiftyone/pipeline/agentsignature/fixtures/";

    private KeyFixtures() {
    }

    /**
     * Read the text of a fixture file.
     * @param name the file name
     * @return the text
     */
    static String readText(String name) {
        try (InputStream stream =
                 KeyFixtures.class.getResourceAsStream(FOLDER + name)) {
            if (stream == null) {
                throw new IllegalStateException(
                    "The fixture '" + name + "' is not on the class path.");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return the Ed25519 key RFC 9421 Appendix B.1.4 gives, with its
     * private part, as JSON
     */
    static String ed25519Key() {
        return readText("ed25519.json");
    }

    /**
     * @return the RSA-PSS key RFC 9421 Appendix B.1.2 gives, with its
     * private part, as JSON
     */
    static String rsaKey() {
        return readText("rsapss.json");
    }

    /**
     * Read hexadecimal text as bytes.
     * @param hex the text
     * @return the bytes
     */
    static byte[] fromHex(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(
                hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    /**
     * Write bytes as lower case hexadecimal text.
     * @param bytes the bytes
     * @return the text
     */
    static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            builder.append(Character.forDigit((b >> 4) & 0xF, 16));
            builder.append(Character.forDigit(b & 0xF, 16));
        }
        return builder.toString();
    }
}
