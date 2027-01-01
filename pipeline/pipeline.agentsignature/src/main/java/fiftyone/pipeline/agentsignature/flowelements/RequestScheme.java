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

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL;
import static fiftyone.pipeline.core.Constants.EVIDENCE_REQUEST_SCHEME;

/**
 * Settles the scheme of a signed request. RFC 9112 section 3.3 has a server
 * use the scheme that its configuration fixes or the one that a trusted gateway
 * gives, and otherwise the scheme of the connection.
 * @see <a href="https://www.rfc-editor.org/rfc/rfc9112#section-3.3">RFC 9112 section 3.3</a>
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#rebuilding-the-signature-base">Specification</a>
 */
final class RequestScheme {

    static final String HTTP = "http";
    static final String HTTPS = "https";

    private static final String FORWARDED_KEY = "header.forwarded";
    private static final String ORIGIN_PROTO_KEY = "header.x-origin-proto";
    private static final String FORWARDED_PROTO_KEY =
        "header.x-forwarded-proto";

    /** The headers in which a gateway can give the scheme it was called with. */
    static final List<String> GATEWAY_KEYS = Collections.unmodifiableList(
        Arrays.asList(FORWARDED_KEY, ORIGIN_PROTO_KEY, FORWARDED_PROTO_KEY));

    /** What one source of the scheme says. */
    enum Given {
        /** It gives no scheme, so the next source is read. */
        NOTHING(null),
        /** It is there and the scheme is not known, so no other is read. */
        UNKNOWN(null),
        HTTP(RequestScheme.HTTP),
        HTTPS(RequestScheme.HTTPS);

        private final String scheme;

        Given(String scheme) {
            this.scheme = scheme;
        }
    }

    private RequestScheme() {
    }

    /**
     * The scheme of a request that arrived here with its own signature.
     * @param evidence gives the value of an Evidence key, or null where the
     *                 request does not have it
     * @param fixedScheme the fixed scheme, or null for none
     * @param trustForwarded whether what a gateway gives counts
     * @return http or https, or null where the scheme is not known
     */
    static String ofRequest(
        Function<String, String> evidence,
        String fixedScheme,
        boolean trustForwarded) {
        if (fixedScheme != null) {
            return fixedScheme;
        }
        if (trustForwarded) {
            Given gateway = ofGateway(evidence);
            if (gateway != Given.NOTHING) {
                return gateway.scheme;
            }
        }
        String connection = evidence.apply(EVIDENCE_REQUEST_SCHEME);
        if (connection != null) {
            return ofValue(connection);
        }
        // A web integration can take the protocol from one of these headers,
        // so beside one of them it does not say what the connection was.
        for (String key : GATEWAY_KEYS) {
            if (evidence.apply(key) != null) {
                return null;
            }
        }
        return ofValue(evidence.apply(EVIDENCE_PROTOCOL));
    }

    /**
     * The scheme that one value names, in any letter case and without regard
     * to the spaces and tabs around it.
     * @param value the value, or null
     * @return http or https, or null where the value is neither
     */
    static String ofValue(String value) {
        return value == null ? null : trimmed(value).scheme;
    }

    /**
     * What the headers that are there say together. Two different schemes
     * settle nothing, and neither does a header that gives none it should have.
     */
    private static Given ofGateway(Function<String, String> evidence) {
        String forwarded = evidence.apply(FORWARDED_KEY);
        // A list is neither scheme.
        String origin = evidence.apply(ORIGIN_PROTO_KEY);
        // Each gateway adds its value after those there already, so the last
        // is the one the nearest gateway wrote, an empty one included.
        String list = evidence.apply(FORWARDED_PROTO_KEY);
        Given result = Given.NOTHING;
        for (Given given : new Given[] {
            forwarded == null ? Given.NOTHING : ofForwarded(forwarded),
            origin == null ? Given.NOTHING : trimmed(origin),
            list == null ? Given.NOTHING :
                trimmed(list.substring(list.lastIndexOf(',') + 1))}) {
            if (given == Given.NOTHING) {
                continue;
            }
            if (result != Given.NOTHING && result != given) {
                return Given.UNKNOWN;
            }
            result = given;
        }
        return result;
    }

    private static Given trimmed(String value) {
        return exact(SignatureBase.trim(value));
    }

    /** The scheme that the text is in any ASCII letter case. */
    private static Given exact(String text) {
        String lower = SignatureBase.lower(text);
        if (HTTP.equals(lower)) {
            return Given.HTTP;
        }
        return HTTPS.equals(lower) ? Given.HTTPS : Given.UNKNOWN;
    }

    /**
     * What a Forwarded header says, being the proto of its last element. RFC
     * 7239 section 4 has each proxy add its element after those already there,
     * so the last is the one the nearest gateway wrote. Empty elements are
     * ignored, as RFC 9110 section 5.6.1.2 has it. The header is read once from
     * its start to its end, and one that is empty or does not follow the
     * grammar settles nothing.
     * @see <a href="https://www.rfc-editor.org/rfc/rfc7239#section-4">RFC 7239 section 4</a>
     */
    static Given ofForwarded(String header) {
        return new ForwardedReader(header).read();
    }

    /** Reads one Forwarded header. */
    private static final class ForwardedReader {

        private static final String TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~";

        private final String text;
        private int position = 0;

        ForwardedReader(String text) {
            this.text = text;
        }

        Given read() {
            Given last = Given.UNKNOWN;
            while (true) {
                skipSpaces();
                int start = position;
                Given element = readElement();
                if (element == null) {
                    return Given.UNKNOWN;
                }
                if (position > start) {
                    last = element;
                }
                skipSpaces();
                if (position == text.length()) {
                    return last;
                }
                if (text.charAt(position) != ',') {
                    return Given.UNKNOWN;
                }
                position++;
            }
        }

        /**
         * Read the pairs of one element, any of which can be empty.
         * @return what its proto gives, or null where a pair can't be read or
         * a parameter is there twice
         */
        private Given readElement() {
            Given element = Given.NOTHING;
            Set<String> names = new HashSet<>();
            while (true) {
                String name = readToken();
                if (name.isEmpty() == false) {
                    name = SignatureBase.lower(name);
                    String value = skip('=') ? readValue() : null;
                    if (value == null || names.add(name) == false) {
                        return null;
                    }
                    if ("proto".equals(name)) {
                        // White space inside quotes is part of the value.
                        element = exact(value);
                    }
                }
                if (skip(';') == false) {
                    return element;
                }
            }
        }

        /** A token or a quoted string, or null where there is neither. */
        private String readValue() {
            if (skip('"')) {
                return readQuoted();
            }
            String token = readToken();
            return token.isEmpty() ? null : token;
        }

        /**
         * The rest of a quoted string, without the backslash of each quoted
         * pair.
         * @see <a href="https://www.rfc-editor.org/rfc/rfc9110#section-5.6.4">RFC 9110 section 5.6.4</a>
         */
        private String readQuoted() {
            StringBuilder value = new StringBuilder();
            while (position < text.length()) {
                char c = text.charAt(position++);
                if (c == '"') {
                    return value.toString();
                }
                if (c == '\\') {
                    if (position == text.length()) {
                        return null;
                    }
                    c = text.charAt(position++);
                }
                if ((c < ' ' && c != '\t') || c == 0x7F) {
                    return null;
                }
                value.append(c);
            }
            return null;
        }

        /** The token here, as RFC 9110 section 5.6.2 has it, or no text. */
        private String readToken() {
            int start = position;
            while (position < text.length() &&
                isTokenCharacter(text.charAt(position))) {
                position++;
            }
            return text.substring(start, position);
        }

        private static boolean isTokenCharacter(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                (c >= '0' && c <= '9') || TOKEN_SYMBOLS.indexOf(c) >= 0;
        }

        private boolean skip(char expected) {
            if (position < text.length() &&
                text.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void skipSpaces() {
            while (position < text.length() &&
                (text.charAt(position) == ' ' ||
                    text.charAt(position) == '\t')) {
                position++;
            }
        }
    }
}
