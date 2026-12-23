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
     * The longest signature base that is built and checked, in bytes. A
     * base holds one line for each covered component. A Web Bot Auth
     * signature covers a handful of components, and its base is far
     * shorter than this.
     */
    static final int MAXIMUM_BASE_BYTES = 64 * 1024;

    /** Why a list of covered components can't be built into a base. */
    enum Refusal {
        /** A component identifier is not a string. */
        NOT_A_STRING,
        /** A component identifier occurs more than once. */
        REPEATED,
        /** The base would be longer than {@link #MAXIMUM_BASE_BYTES}. */
        TOO_LONG
    }

    /**
     * Whether a list of covered components names one component identifier
     * more than once, which RFC 9421 section 2.1 does not allow. Two
     * identifiers are the same when their strict serializations are, so
     * two legal spellings of one identifier are the same identifier, and
     * identifiers whose parameters differ are not. A component that is not
     * a string is not an identifier, and is left for
     * {@link #check(List, String)} to refuse.
     * @param components the covered components
     * @return true where an identifier occurs more than once
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L366-L374">Specification</a>
     */
    static boolean repeatsAnIdentifier(List<SfItem> components) {
        Set<String> seen = new HashSet<>();
        for (SfItem component : components) {
            if (component.getValue() instanceof String &&
                seen.add(StructuredFieldSerializer.serialize(component)) ==
                    false) {
                return true;
            }
        }
        return false;
    }

    /**
     * Check a list of covered components before anything is built or any
     * value read. RFC 9421 section 2.1 has every identifier be a string and
     * occur only once in the list, where two identifiers are the same when
     * their names and parameters are, so their strict serializations are
     * compared. The identifiers and the parameters alone are counted
     * against {@link #MAXIMUM_BASE_BYTES}.
     * @param components the covered components in the order the signer
     *                   listed them
     * @param signatureParams the signature parameters
     * @return why the list can't be built, or null where it can be
     */
    static Refusal check(List<SfItem> components, String signatureParams) {
        Set<String> seen = new HashSet<>();
        long length = SIGNATURE_PARAMS_NAME.length() + 4L +
            signatureParams.length();
        for (SfItem component : components) {
            if ((component.getValue() instanceof String) == false) {
                return Refusal.NOT_A_STRING;
            }
            String identifier = StructuredFieldSerializer.serialize(component);
            if (seen.add(identifier) == false) {
                return Refusal.REPEATED;
            }
            // The identifier, the colon and space, and the newline, with
            // the value still to come.
            length += identifier.length() + 3L;
            if (length > MAXIMUM_BASE_BYTES) {
                return Refusal.TOO_LONG;
            }
        }
        return null;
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
     * components could not be rebuilt, or the list fails
     * {@link #check(List, String)}, or the base grows longer than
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
     * ComponentResolver)} does, saying where it fails for its length.
     * @param components the covered components
     * @param signatureParams the signature parameters
     * @param resolver the source of the component values
     * @param tooLong set to true where the base would be longer than
     *                {@link #MAXIMUM_BASE_BYTES}
     * @return the signature base, or null
     */
    static String tryBuild(
        List<SfItem> components,
        String signatureParams,
        ComponentResolver resolver,
        boolean[] tooLong) {
        tooLong[0] = false;
        Refusal refusal = check(components, signatureParams);
        if (refusal != null) {
            tooLong[0] = refusal == Refusal.TOO_LONG;
            return null;
        }
        StringBuilder builder = new StringBuilder();
        for (SfItem component : components) {
            String name = (String) component.getValue();
            // RFC 9421 section 2.5 writes each component identifier in its
            // strict serialization, so the line starts the way a compliant
            // signer wrote it whatever legal spelling the header used.
            String identifier = StructuredFieldSerializer.serialize(component);
            String value = resolver.tryResolve(name, component);
            if (value == null) {
                return null;
            }
            builder.append(identifier);
            builder.append(": ");
            builder.append(value);
            builder.append("\n");
            if (builder.length() > MAXIMUM_BASE_BYTES) {
                tooLong[0] = true;
                return null;
            }
        }
        builder.append("\"");
        builder.append(SIGNATURE_PARAMS_NAME);
        builder.append("\": ");
        builder.append(signatureParams);
        if (builder.length() > MAXIMUM_BASE_BYTES) {
            tooLong[0] = true;
            return null;
        }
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
