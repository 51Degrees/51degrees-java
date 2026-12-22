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
 * The value of one dictionary member, which RFC 8941 allows to be either a
 * single item or an inner list of items.
 */
final class SfMember {

    private final boolean innerList;

    private final SfItem item;

    private final List<SfItem> items;

    private final List<SfParameter> parameters;

    private final String raw;

    /**
     * Construct a member holding a single item.
     * @param item the item
     * @param raw the text of the member value as it appeared in the header
     */
    SfMember(SfItem item, String raw) {
        this.innerList = false;
        this.item = item;
        this.items = null;
        this.parameters = item.getParameters();
        this.raw = raw;
    }

    /**
     * Construct a member holding an inner list.
     * @param items the items of the inner list
     * @param parameters the parameters on the inner list
     * @param raw the text of the member value as it appeared in the header
     */
    SfMember(List<SfItem> items, List<SfParameter> parameters, String raw) {
        this.innerList = true;
        this.item = null;
        this.items = items;
        this.parameters = parameters;
        this.raw = raw;
    }

    /**
     * @return true when the member holds an inner list rather than a single
     * item
     */
    boolean isInnerList() {
        return innerList;
    }

    /**
     * @return the single item, when {@link #isInnerList()} is false
     */
    SfItem getItem() {
        return item;
    }

    /**
     * @return the items of the inner list, when {@link #isInnerList()} is
     * true
     */
    List<SfItem> getInnerList() {
        return items;
    }

    /**
     * The parameters on the member, in the order they were written. For an
     * inner list these are the parameters written after the closing
     * bracket. For a single item they are the item parameters.
     * @return the parameters
     */
    List<SfParameter> getParameters() {
        return parameters;
    }

    /**
     * The text of the whole member value, including its parameters, exactly
     * as it appeared in the header. The '@signature-params' line of the
     * signature base carries the strict serialization instead, as RFC 9421
     * section 2.3 requires, so this text is kept only as a record of what
     * was read.
     * @return the text of the member value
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

    /**
     * Get the value of the named parameter as a whole number.
     * @param name the parameter name
     * @return the value, or null when the parameter was absent or did not
     * hold a whole number
     */
    Long tryGetLongParameter(String name) {
        Object value = tryGetParameter(name);
        return value instanceof Long ? (Long) value : null;
    }
}
