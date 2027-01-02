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

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Builds the signature base, being the exact text that the agent signed.
 * RFC 9421 section 2.5 defines it as one line per covered component
 * followed by a line holding the signature parameters.
 */
final class SignatureBase {

    /**
     * The name of the line that carries the signature parameters, which is
     * always the last line of the signature base.
     */
    static final String SIGNATURE_PARAMS_NAME = "@signature-params";

    private static final String HTTP_PORT = ":80";

    private static final String HTTPS_PORT = ":443";

    private SignatureBase() {
    }

    /**
     * The longest signature base that is built and checked, in bytes,
     * counting every line, the '@signature-params' line among them. The
     * base of a Web Bot Auth signature is a few hundred bytes.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L511-L519">Specification</a>
     */
    static final int MAXIMUM_BASE_BYTES = 64 * 1024;

    /**
     * Whether a list of covered components names one component identifier
     * more than once, which RFC 9421 section 2.1 does not allow. Two
     * identifiers are the same when their strict serializations are, so
     * two legal spellings of one identifier are the same identifier, and
     * identifiers whose parameters differ are not. A component that is not
     * a string is compared in the same way, so a list that repeats one is
     * found here too.
     * @param components the covered components
     * @return true where an identifier occurs more than once
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L366-L374">Specification</a>
     */
    static boolean repeatsAnIdentifier(List<SfItem> components) {
        Set<String> seen = new HashSet<>();
        for (SfItem component : components) {
            if (seen.add(StructuredFieldSerializer.serialize(component)) ==
                false) {
                return true;
            }
        }
        return false;
    }

    /**
     * Build the signature base.
     * @param components the covered components in the order the signer
     *                   listed them
     * @param signatureParams the signature parameters, being the strict
     *                        serialization of the member value of the
     *                        'Signature-Input' header
     * @param resolver the source of the component values
     * @return the signature base, or null where a component is not a
     * string, is listed twice, can't be rebuilt or has a value holding a
     * character outside ASCII, or where the base would be longer than
     * {@link #MAXIMUM_BASE_BYTES}
     */
    static String tryBuild(
        List<SfItem> components,
        String signatureParams,
        ComponentResolver resolver) {
        return tryBuild(components, signatureParams, resolver, new boolean[1]);
    }

    /**
     * Build the signature base, as {@link #tryBuild(List, String,
     * ComponentResolver)} does, saying where it fails for its length. The
     * components are taken in the order they are listed, in one pass. A
     * component that is not a string, is listed twice, or can't be rebuilt
     * gives no base. The length of its line is then added to a total that
     * starts from the '@signature-params' line, and the first component to
     * take the total past {@link #MAXIMUM_BASE_BYTES} stops the pass, so
     * nothing after it is looked at.
     * @param components the covered components
     * @param signatureParams the signature parameters
     * @param resolver the source of the component values
     * @param tooLong set to true where the base would be longer than
     *                {@link #MAXIMUM_BASE_BYTES}
     * @return the signature base, or null
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L489-L519">Specification</a>
     */
    static String tryBuild(
        List<SfItem> components,
        String signatureParams,
        ComponentResolver resolver,
        boolean[] tooLong) {
        tooLong[0] = false;
        String paramsLine =
            "\"" + SIGNATURE_PARAMS_NAME + "\": " + signatureParams;
        long length = paramsLine.length();
        Set<String> seen = new HashSet<>();
        String[] identifiers = new String[components.size()];
        String[] values = new String[components.size()];
        for (int i = 0; i < components.size(); i++) {
            SfItem component = components.get(i);
            // RFC 9421 section 2.1 requires every component identifier to
            // be a string.
            if ((component.getValue() instanceof String) == false) {
                return null;
            }
            // RFC 9421 section 2.5 writes each component identifier in its
            // strict serialization, so the line starts the way a compliant
            // signer wrote it whatever legal spelling the header used.
            identifiers[i] = StructuredFieldSerializer.serialize(component);
            if (seen.add(identifiers[i]) == false) {
                return null;
            }
            values[i] = resolver.tryResolve(
                (String) component.getValue(), component);
            // The base is ASCII, so a value holding any other character
            // can't be rebuilt.
            if (values[i] == null || isAscii(values[i]) == false) {
                return null;
            }
            // The identifier, the colon and space, the value and the
            // newline.
            length += identifiers[i].length() + 2L + values[i].length() + 1L;
            if (length > MAXIMUM_BASE_BYTES) {
                tooLong[0] = true;
                return null;
            }
        }
        if (length > MAXIMUM_BASE_BYTES) {
            // Only a list with no component reaches here over the limit.
            tooLong[0] = true;
            return null;
        }
        StringBuilder builder = new StringBuilder((int) length);
        for (int i = 0; i < identifiers.length; i++) {
            builder.append(identifiers[i]);
            builder.append(": ");
            builder.append(values[i]);
            builder.append("\n");
        }
        builder.append(paramsLine);
        return builder.toString();
    }

    /**
     * Take the spaces and tabs from both ends of a value, which RFC 9110
     * section 5.6.3 defines as the white space around one. No other
     * character is taken.
     * @param value the value as the request carried it
     * @return the value with no space or tab at either end
     */
    static String trim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isSpaceOrTab(value.charAt(start))) {
            start++;
        }
        while (end > start && isSpaceOrTab(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    /**
     * Lower the case of a value.
     * @param value the value
     * @return the value, or null when it holds a character outside ASCII
     */
    static String lower(String value) {
        return isAscii(value) ? value.toLowerCase(Locale.ROOT) : null;
    }

    /**
     * Trim a value and lower its case. The characters are looked at first,
     * because lowering the case turns the Kelvin sign U+212A into a 'k'.
     * @param value the value as the request carried it
     * @return the value, or null when it holds a character outside ASCII
     */
    static String trimAndLower(String value) {
        return isAscii(value) ? trim(value).toLowerCase(Locale.ROOT) : null;
    }

    private static boolean isAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSpaceOrTab(char value) {
        return value == ' ' || value == '\t';
    }

    /**
     * Build the '@authority' derived component from the host of the request,
     * as RFC 9421 section 2.2.3 describes. The host is lower cased, and a port
     * that is empty or the default for the scheme is removed, as RFC 3986
     * section 6.2.3 and RFC 9110 section 4.2.3 describe.
     * @param host the host and any port, from the request target where it is
     *             in absolute form, and otherwise from the Host header, or
     *             the one the web server gives for an HTTP/2 request
     * @param scheme http or https, used only to decide which port is the
     *               default one, or null where the scheme is not known
     * @return the authority, or null when there is no host, which a value
     * of only spaces or one that starts with a colon is, when it holds a
     * character outside ASCII, or when the scheme is not known and the port
     * is the default one of either
     */
    static String buildAuthority(String host, String scheme) {
        if (host == null || host.isEmpty()) {
            return null;
        }
        String authority = trimAndLower(host);
        if (authority == null || authority.isEmpty() ||
            authority.charAt(0) == ':') {
            return null;
        }
        // An IPv6 host is written in square brackets and may carry a port
        // after the closing bracket, so only look for the port separator
        // after that bracket.
        int searchFrom = authority.lastIndexOf(']');
        int separator = authority.indexOf(':', searchFrom < 0 ? 0 : searchFrom);
        if (separator >= 0) {
            String port = authority.substring(separator);
            if (scheme == null &&
                (port.equals(HTTP_PORT) || port.equals(HTTPS_PORT))) {
                return null;
            }
            String defaultPort = RequestScheme.HTTP.equals(scheme) ?
                HTTP_PORT : HTTPS_PORT;
            if (port.equals(":") || port.equals(defaultPort)) {
                authority = authority.substring(0, separator);
            }
        }
        return authority;
    }
}
