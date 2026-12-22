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

    private SignatureBase() {
    }

    /**
     * Build the signature base.
     * @param components the covered components in the order the signer
     *                   listed them
     * @param signatureParams the signature parameters, being the strict
     *                        serialization of the member value of the
     *                        'Signature-Input' header
     * @param resolver the source of the component values
     * @return the signature base, or null when one of the covered
     * components could not be rebuilt
     */
    static String tryBuild(
        List<SfItem> components,
        String signatureParams,
        ComponentResolver resolver) {
        StringBuilder builder = new StringBuilder();
        Set<String> seen = new HashSet<>();
        for (SfItem component : components) {
            if ((component.getValue() instanceof String) == false) {
                // RFC 9421 section 2.1 requires every component identifier
                // to be a string.
                return null;
            }
            String name = (String) component.getValue();
            // RFC 9421 section 2.5 writes each component identifier in its
            // strict serialization, so the line starts the way a compliant
            // signer wrote it whatever legal spelling the header used.
            String identifier = StructuredFieldSerializer.serialize(component);
            // A component listed twice makes the base ambiguous, which
            // RFC 9421 section 2.5 forbids. Comparing the serialized
            // identifiers catches two spellings of one identifier as well
            // as two identical ones.
            if (seen.add(identifier) == false) {
                return null;
            }
            String value = resolver.tryResolve(name, component);
            if (value == null) {
                return null;
            }
            builder.append(identifier);
            builder.append(": ");
            builder.append(value);
            builder.append("\n");
        }
        builder.append("\"");
        builder.append(SIGNATURE_PARAMS_NAME);
        builder.append("\": ");
        builder.append(signatureParams);
        return builder.toString();
    }

    /**
     * Build the '@authority' derived component from the value of the Host
     * header, as RFC 9421 section 2.2.3 describes. The host is lower cased
     * and a port that is the default for the scheme is removed.
     * @param host the value of the Host header
     * @param scheme the scheme of the request, used only to decide which
     *               port is the default one. May be null.
     * @return the authority, or null when there is no host
     */
    static String buildAuthority(String host, String scheme) {
        if (host == null || host.isEmpty()) {
            return null;
        }
        String authority = host.trim().toLowerCase(Locale.ROOT);
        String defaultPort = "http".equals(scheme) ? ":80" : ":443";
        // An IPv6 host is written in square brackets and may carry a port
        // after the closing bracket, so only look for the port separator
        // after that bracket.
        int searchFrom = authority.lastIndexOf(']');
        int separator = authority.indexOf(':', searchFrom < 0 ? 0 : searchFrom);
        if (separator >= 0 &&
            authority.substring(separator).equals(defaultPort)) {
            authority = authority.substring(0, separator);
        }
        return authority;
    }
}
