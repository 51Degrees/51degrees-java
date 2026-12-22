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

import java.util.List;

/**
 * An item as RFC 8941 section 3.3 defines it, being a bare value with its
 * parameters.
 */
final class SfItem {

    private final Object value;

    private final List<SfParameter> parameters;

    private final String raw;

    /**
     * Construct an item.
     * @param value the bare value. One of {@link String}, {@link SfToken},
     *              {@link Long}, {@link java.math.BigDecimal}, a byte array
     *              or {@link Boolean}.
     * @param parameters the parameters on the item, in the order they were
     *                   written
     * @param raw the text of the item, including its parameters, exactly as
     *            it appeared in the header. The signature base is built from
     *            the strict serialization instead, as RFC 9421 section 2.5
     *            requires, so this text is kept only as a record of what was
     *            read.
     */
    SfItem(Object value, List<SfParameter> parameters, String raw) {
        this.value = value;
        this.parameters = parameters;
        this.raw = raw;
    }

    /**
     * @return the bare value
     */
    Object getValue() {
        return value;
    }

    /**
     * @return the parameters, in the order they were written
     */
    List<SfParameter> getParameters() {
        return parameters;
    }

    /**
     * @return the text of the item as it appeared in the header
     */
    String getRaw() {
        return raw;
    }

    /**
     * Get the value of the named parameter. A parameter value is never
     * null, so null means the parameter was absent.
     * @param name the parameter name
     * @return the value, or null when the parameter was absent
     */
    Object tryGetParameter(String name) {
        return StructuredFieldParser.tryGetParameter(parameters, name);
    }

    /**
     * Get the value of the named parameter as a string, whether it was
     * written as a quoted string or as a token.
     * @param name the parameter name
     * @return the parameter value, or null when the parameter was absent or
     * held a value that is neither a string nor a token
     */
    String getStringParameter(String name) {
        return StructuredFieldParser.getStringParameter(parameters, name);
    }
}
