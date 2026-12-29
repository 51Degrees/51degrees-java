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
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * One member of the 'Signature-Agent' header, being a URI that says where
 * the agent publishes the key it signed with.
 */
final class SignatureAgentEntry {

    private static final String DATA_SCHEME = "data";

    private static final String HTTPS_SCHEME = "https";

    private static final String BASE64_SUFFIX = ";base64";

    private static final int HTTPS_DEFAULT_PORT = 443;

    private static final int MAXIMUM_PORT = 65535;

    /** The most characters in one label of a host name. */
    private static final int MAXIMUM_LABEL = 63;

    private final String label;

    private final String value;

    private final String type;

    private final String keyUrl;

    private final byte[] inlineDirectory;

    private SignatureAgentEntry(
        String label,
        String value,
        String type,
        String keyUrl,
        byte[] inlineDirectory) {
        this.label = label;
        this.value = value;
        this.type = type;
        this.keyUrl = keyUrl;
        this.inlineDirectory = inlineDirectory;
    }

    /**
     * The label of the member, which the covered component
     * '"signature-agent";key="&lt;label&gt;"' names. The bare quoted string
     * form has no label, so this is empty for it.
     * @return the label
     */
    String getLabel() {
        return label;
    }

    /**
     * @return the URI exactly as the agent sent it, which is the value the
     * AgentSignatureAgent property returns
     */
    String getValue() {
        return value;
    }

    /**
     * @return the member type, one of 'directory', 'jwks_uri' and 'cimd'
     */
    String getType() {
        return type;
    }

    /**
     * The URL the keys are fetched from, which is also the key the
     * directory cache uses.
     * @return the URL, or null when the member carried the directory inline
     * in a 'data:' URI
     */
    String getKeyUrl() {
        return keyUrl;
    }

    /**
     * @return the bytes of a directory carried inline in a 'data:' URI, or
     * null when the keys are fetched
     */
    byte[] getInlineDirectory() {
        return inlineDirectory;
    }

    /**
     * Parse the 'Signature-Agent' header.
     * @param header the header value
     * @param allowLegacyForm true when the bare quoted string form, which
     *                        carries no label, is accepted
     * @return the members parsed, or null when the header could not be read
     */
    static List<SignatureAgentEntry> tryParse(
        String header,
        boolean allowLegacyForm) {
        return tryParse(
            header,
            () -> StructuredFieldParser.tryParseDictionary(header),
            allowLegacyForm);
    }

    /**
     * Parse the 'Signature-Agent' header, where the caller may hold it parsed
     * as a Dictionary already.
     * @param header the header value
     * @param parsed gives the header parsed as a Dictionary, or null where it
     *               is not one
     * @param allowLegacyForm true when the bare quoted string form, which
     *                        carries no label, is accepted
     * @return the members parsed, or null when the header could not be
     * read, which the element reports as Malformed
     */
    static List<SignatureAgentEntry> tryParse(
        String header,
        Supplier<SfDictionary> parsed,
        boolean allowLegacyForm) {
        if (header == null) {
            return null;
        }

        List<SignatureAgentEntry> result = new ArrayList<>();
        String trimmed = header.trim();
        if (trimmed.length() > 0 && trimmed.charAt(0) == '"') {
            // The bare quoted string form that the earlier drafts used.
            if (allowLegacyForm == false) {
                return null;
            }
            SfItem item = StructuredFieldParser.tryParseItem(trimmed);
            if (item == null) {
                return null;
            }
            SignatureAgentEntry legacyEntry = tryCreate("", item);
            if (legacyEntry == null) {
                return null;
            }
            result.add(legacyEntry);
            return result;
        }

        SfDictionary dictionary = parsed.get();
        if (dictionary == null) {
            return null;
        }
        for (Map.Entry<String, SfMember> member : dictionary.members()) {
            if (member.getValue().isInnerList()) {
                return null;
            }
            SignatureAgentEntry entry = tryCreate(
                member.getKey(), member.getValue().getItem());
            if (entry == null) {
                return null;
            }
            result.add(entry);
        }
        return result;
    }

    private static SignatureAgentEntry tryCreate(String label, SfItem item) {
        if ((item.getValue() instanceof String) == false) {
            return null;
        }
        String value = (String) item.getValue();

        // The type is read as a String or a Token, as the Web Bot Auth
        // examples write it as a Token.
        Object typeValue = item.tryGetParameter("type");
        String type;
        if (typeValue == null) {
            type = Constants.AGENT_TYPE_DIRECTORY;
        } else if (typeValue instanceof String) {
            type = (String) typeValue;
        } else if (typeValue instanceof SfToken) {
            type = ((SfToken) typeValue).getValue();
        } else {
            return null;
        }
        if (type.equals(Constants.AGENT_TYPE_DIRECTORY) == false &&
            type.equals(Constants.AGENT_TYPE_JWKS_URI) == false &&
            type.equals(Constants.AGENT_TYPE_CIMD) == false) {
            return null;
        }

        // An absolute URI starts with its scheme, and RFC 3986 allows no
        // space in it, before it or after it.
        String scheme = readScheme(value);
        if (scheme == null) {
            return null;
        }

        // A directory may be carried inline in a 'data:' URI, which needs
        // no fetch at all.
        if (scheme.equalsIgnoreCase(DATA_SCHEME)) {
            if (type.equals(Constants.AGENT_TYPE_DIRECTORY) == false) {
                return null;
            }
            byte[] inline = tryDecodeDataUri(value);
            if (inline == null) {
                return null;
            }
            return new SignatureAgentEntry(label, value, type, null, inline);
        }

        // A key fetched over plain HTTP proves nothing about the agent, so
        // this element requires HTTPS even though the draft allows HTTP.
        if (scheme.equalsIgnoreCase(HTTPS_SCHEME) == false) {
            return null;
        }

        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return null;
        }
        Authority authority = Authority.read(uri);
        if (authority == null || hasBracket(uri.getRawQuery()) ||
            hasBracket(uri.getRawFragment())) {
            return null;
        }

        String keyUrl;
        if (type.equals(Constants.AGENT_TYPE_DIRECTORY)) {
            // The draft has this member carry an origin and nothing else,
            // because the well known path is what ties a key set to a
            // domain. The check matters because the path is added by
            // joining text, so a member ending in '#' or '?' would turn the
            // well known path into a fragment or a query and let the sender
            // choose the whole address fetched. The path is compared as it
            // was sent, so '//', '/.' and '/a/..' are not the path '/'.
            String path = uri.getRawPath();
            if ((path != null && path.isEmpty() == false &&
                    path.equals("/") == false) ||
                uri.getRawQuery() != null ||
                uri.getRawFragment() != null ||
                authority.hasUserInfo) {
                return null;
            }
            keyUrl = HTTPS_SCHEME + "://" + authority.host +
                (authority.port < 0 || authority.port == HTTPS_DEFAULT_PORT
                    ? ""
                    : ":" + authority.port) +
                Constants.DIRECTORY_PATH;
        } else {
            keyUrl = value;
        }

        return new SignatureAgentEntry(label, value, type, keyUrl, null);
    }

    /**
     * Whether a query or a fragment holds a square bracket, which RFC 3986
     * section 3.4 does not allow there and Java's URI class reads.
     */
    private static boolean hasBracket(String part) {
        return part != null &&
            (part.indexOf('[') >= 0 || part.indexOf(']') >= 0);
    }

    /**
     * Read the scheme an absolute URI starts with, as RFC 3986 section 3.1
     * defines it.
     * @param address the URI
     * @return the scheme, or null when the text does not start with one
     */
    private static String readScheme(String address) {
        int colon = address.indexOf(':');
        if (colon < 1) {
            return null;
        }
        for (int i = 0; i < colon; i++) {
            char current = address.charAt(i);
            boolean letter = (current >= 'a' && current <= 'z') ||
                (current >= 'A' && current <= 'Z');
            if (i == 0 ? letter == false : (letter == false &&
                (current < '0' || current > '9') &&
                current != '+' && current != '-' && current != '.')) {
                return null;
            }
        }
        return address.substring(0, colon);
    }

    private static byte[] tryDecodeDataUri(String value) {
        int comma = value.indexOf(',');
        if (comma < DATA_SCHEME.length() + 1) {
            return null;
        }
        String metadata = value.substring(DATA_SCHEME.length() + 1, comma);
        String payload = value.substring(comma + 1);
        boolean isBase64 = metadata.toLowerCase(Locale.ROOT)
            .endsWith(BASE64_SUFFIX);
        if (isBase64) {
            metadata = metadata.substring(
                0, metadata.length() - BASE64_SUFFIX.length());
        }
        // An empty media type means 'text/plain', which is not a key
        // directory, so the media type has to be stated and has to be the
        // directory one. RFC 2397 writes each parameter after a semicolon
        // with no space, so the type ends there or at the comma.
        int end = metadata.indexOf(';');
        String mediaType = end < 0 ? metadata : metadata.substring(0, end);
        if (mediaType.equalsIgnoreCase(
            Constants.DIRECTORY_MEDIA_TYPE) == false) {
            return null;
        }
        return isBase64
            ? decodeBase64(payload)
            : percentDecode(payload);
    }

    /**
     * Decode standard base64, where the characters must make whole groups
     * of four and any character outside the alphabet, white space among
     * them, makes the text unreadable, as RFC 4648 section 3.3 has it.
     * @param payload the base64 text
     * @return the bytes, or null when the text is not base64
     */
    private static byte[] decodeBase64(String payload) {
        if (payload.length() % 4 != 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Turn each percent escape into the byte it names, and every other
     * character into its UTF-8 bytes. An escape that is not followed by two
     * hexadecimal digits is kept as it was written.
     * @param payload the escaped text
     * @return the bytes
     */
    private static byte[] percentDecode(String payload) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < payload.length()) {
            char current = payload.charAt(i);
            if (current == '%' && i + 2 < payload.length() &&
                hexValue(payload.charAt(i + 1)) >= 0 &&
                hexValue(payload.charAt(i + 2)) >= 0) {
                bytes.write(hexValue(payload.charAt(i + 1)) * 16 +
                    hexValue(payload.charAt(i + 2)));
                i += 3;
                continue;
            }
            int end = i + 1;
            if (Character.isHighSurrogate(current) &&
                end < payload.length() &&
                Character.isLowSurrogate(payload.charAt(end))) {
                end++;
            }
            byte[] encoded = payload.substring(i, end)
                .getBytes(StandardCharsets.UTF_8);
            bytes.write(encoded, 0, encoded.length);
            i = end;
        }
        return bytes.toByteArray();
    }

    private static int hexValue(char value) {
        if (value >= '0' && value <= '9') {
            return value - '0';
        }
        if (value >= 'a' && value <= 'f') {
            return value - 'a' + 10;
        }
        if (value >= 'A' && value <= 'F') {
            return value - 'A' + 10;
        }
        return -1;
    }

    /**
     * The host, port and presence of user information of an HTTPS address.
     */
    private static final class Authority {

        private final String host;

        private final int port;

        private final boolean hasUserInfo;

        private Authority(String host, int port, boolean hasUserInfo) {
            this.host = host;
            this.port = port;
            this.hasUserInfo = hasUserInfo;
        }

        /**
         * Read the authority of an address from its text. The host is a
         * name, as {@link #isName(String)} has it, or an IPv6 address in
         * square brackets with no zone id. The port is digits that make a
         * number from 0 to 65535, and an empty port is read as none.
         * @param uri the address
         * @return the authority, or null when the address names no host or
         * an impossible port
         */
        static Authority read(URI uri) {
            String raw = uri.getRawAuthority();
            if (raw == null) {
                return null;
            }
            int at = raw.lastIndexOf('@');
            String server = raw.substring(at + 1);
            int colon = server.indexOf(':', server.lastIndexOf(']') + 1);
            String host = colon < 0 ? server : server.substring(0, colon);
            int port = colon < 0 ? -1 : readPort(server.substring(colon + 1));
            // The URI class has checked the address inside any brackets,
            // and a zone id is written after a percent sign.
            boolean isHost = host.startsWith("[") ?
                uri.getHost() != null && host.indexOf('%') < 0 :
                isName(host);
            if (isHost == false || port > MAXIMUM_PORT) {
                return null;
            }
            return new Authority(host.toLowerCase(Locale.ROOT), port, at >= 0);
        }

        /**
         * Whether a host is one or more labels of ASCII letters, digits,
         * hyphens and underscores, each starting with a letter or a digit
         * and of 63 characters at most, separated by single dots, with at
         * most one dot at the end. An IPv4 address is read as a name here.
         */
        private static boolean isName(String host) {
            int labelLength = 0;
            for (int i = 0; i < host.length(); i++) {
                char current = host.charAt(i);
                if (current == '.') {
                    if (labelLength == 0) {
                        return false;
                    }
                    labelLength = 0;
                } else if ((current >= 'a' && current <= 'z') ||
                    (current >= 'A' && current <= 'Z') ||
                    (current >= '0' && current <= '9') ||
                    (labelLength > 0 &&
                        (current == '-' || current == '_'))) {
                    labelLength++;
                    if (labelLength > MAXIMUM_LABEL) {
                        return false;
                    }
                } else {
                    return false;
                }
            }
            return host.isEmpty() == false;
        }

        /**
         * @return the port, -1 where the text is empty, or a number over
         * the highest port where the text is no port
         */
        private static int readPort(String digits) {
            if (digits.isEmpty()) {
                return -1;
            }
            int port = 0;
            for (int i = 0; i < digits.length(); i++) {
                char current = digits.charAt(i);
                if (current < '0' || current > '9') {
                    return MAXIMUM_PORT + 1;
                }
                port = Math.min(
                    port * 10 + (current - '0'), MAXIMUM_PORT + 1);
            }
            return port;
        }
    }
}
