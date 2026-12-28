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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Writes the structures the parser produces back out in the one form
 * RFC 8941 section 4.1 allows, which the standard calls strict
 * serialization. RFC 9421 has a verifier rebuild the signature base from
 * this form rather than from the text as the signer happened to write it,
 * so that a signer whose spelling differs in some legal detail, such as a
 * space after a parameter semicolon, still verifies.
 * <p>
 * The inputs come from {@link StructuredFieldParser}, which only produces
 * values RFC 8941 can serialize, so the methods here return text rather
 * than reporting failure. A value outside what the standard can carry,
 * which only a caller other than the parser could supply, throws
 * {@link IllegalArgumentException}.
 */
final class StructuredFieldSerializer {

    /**
     * The largest integer part a decimal may have, being twelve digits.
     */
    private static final BigDecimal MAXIMUM_DECIMAL_INTEGER_PART =
        new BigDecimal("999999999999");

    private StructuredFieldSerializer() {
    }

    /**
     * Serialize a whole dictionary, as RFC 8941 section 4.1.2 describes. A
     * member whose value is the boolean true is written as its key alone,
     * followed by any parameters.
     * @param dictionary the dictionary to serialize
     * @return the field value
     */
    static String serialize(SfDictionary dictionary) {
        if (dictionary == null) {
            throw new IllegalArgumentException("dictionary must not be null");
        }
        StringBuilder builder = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, SfMember> entry : dictionary.members()) {
            if (first == false) {
                builder.append(", ");
            }
            first = false;
            builder.append(entry.getKey());
            SfMember member = entry.getValue();
            if (member.isInnerList() == false &&
                Boolean.TRUE.equals(member.getItem().getValue())) {
                // RFC 8941 section 4.1.2 step 2.2 writes a member whose
                // value is true as the bare key, so 'a=?1' becomes 'a'.
                appendParameters(builder, member.getParameters());
            } else {
                builder.append('=');
                append(builder, member);
            }
        }
        return builder.toString();
    }

    /**
     * Serialize the value of one dictionary member with its parameters,
     * leaving the key out. RFC 9421 section 2.1.2 puts this text on the
     * signature base line of a component covered with the 'key' parameter,
     * so a member written without a value serializes as '?1' here even
     * though the dictionary form writes it as the bare key.
     * @param member the member to serialize
     * @return the member value as text
     */
    static String serialize(SfMember member) {
        if (member == null) {
            throw new IllegalArgumentException("member must not be null");
        }
        StringBuilder builder = new StringBuilder();
        append(builder, member);
        return builder.toString();
    }

    /**
     * Serialize one item with its parameters, as RFC 8941 section 4.1.3
     * describes. RFC 9421 section 2.5 writes each covered component
     * identifier in this form.
     * @param item the item to serialize
     * @return the item as text
     */
    static String serialize(SfItem item) {
        if (item == null) {
            throw new IllegalArgumentException("item must not be null");
        }
        StringBuilder builder = new StringBuilder();
        append(builder, item);
        return builder.toString();
    }

    private static void append(StringBuilder builder, SfMember member) {
        if (member.isInnerList()) {
            appendInnerList(
                builder, member.getInnerList(), member.getParameters());
        } else {
            append(builder, member.getItem());
        }
    }

    private static void append(StringBuilder builder, SfItem item) {
        appendBareValue(builder, item.getValue());
        appendParameters(builder, item.getParameters());
    }

    /**
     * Serialize an inner list, as RFC 8941 section 4.1.1.1 describes, being
     * the items separated by single spaces inside parentheses, followed by
     * the parameters of the list itself.
     */
    private static void appendInnerList(
        StringBuilder builder,
        List<SfItem> items,
        List<SfParameter> parameters) {
        builder.append('(');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                builder.append(' ');
            }
            append(builder, items.get(i));
        }
        builder.append(')');
        appendParameters(builder, parameters);
    }

    /**
     * Serialize parameters, as RFC 8941 section 4.1.1.2 describes. There are
     * no spaces, and a parameter whose value is the boolean true is written
     * as its key alone.
     */
    private static void appendParameters(
        StringBuilder builder,
        List<SfParameter> parameters) {
        if (parameters == null) {
            return;
        }
        for (SfParameter parameter : parameters) {
            builder.append(';');
            builder.append(parameter.getName());
            if (Boolean.TRUE.equals(parameter.getValue())) {
                continue;
            }
            builder.append('=');
            appendBareValue(builder, parameter.getValue());
        }
    }

    private static void appendBareValue(StringBuilder builder, Object value) {
        if (value instanceof String) {
            appendString(builder, (String) value);
        } else if (value instanceof SfToken) {
            // The parser only builds a token from characters the token
            // grammar allows, so the characters go out as they came in,
            // which is what RFC 8941 section 4.1.7 asks for.
            builder.append(((SfToken) value).getValue());
        } else if (value instanceof Long) {
            appendInteger(builder, (Long) value);
        } else if (value instanceof BigDecimal) {
            appendDecimal(builder, (BigDecimal) value);
        } else if (value instanceof Boolean) {
            // RFC 8941 section 4.1.9.
            builder.append((Boolean) value ? "?1" : "?0");
        } else if (value instanceof byte[]) {
            // RFC 8941 section 4.1.8 requires standard base64 with the '='
            // padding kept, which the basic encoder writes.
            builder.append(':');
            builder.append(Base64.getEncoder().encodeToString((byte[]) value));
            builder.append(':');
        } else {
            throw new IllegalArgumentException(
                "A structured field cannot carry a value of type '" +
                (value == null ? "null" : value.getClass().getSimpleName()) +
                "'.");
        }
    }

    /**
     * Serialize an integer, as RFC 8941 section 4.1.4 describes. The range
     * check matters because a long can hold four digits more than a
     * structured field can, although the parser never reads a number that
     * large.
     */
    private static void appendInteger(StringBuilder builder, long value) {
        if (value < -999999999999999L || value > 999999999999999L) {
            throw new IllegalArgumentException(
                "A structured field integer holds at most fifteen digits.");
        }
        builder.append(Long.toString(value));
    }

    /**
     * Serialize a decimal, as RFC 8941 section 4.1.5 describes. The value is
     * rounded to three places, taking the even digit when the value sits
     * exactly half way, and the fraction is written without trailing zeros
     * but never empty, so 1.200 becomes '1.2' and 1.000 becomes '1.0'.
     */
    private static void appendDecimal(StringBuilder builder, BigDecimal value) {
        BigDecimal rounded = value.setScale(3, RoundingMode.HALF_EVEN);
        BigDecimal magnitude = rounded.abs();
        BigDecimal integerPart = magnitude.setScale(0, RoundingMode.DOWN);
        if (integerPart.compareTo(MAXIMUM_DECIMAL_INTEGER_PART) > 0) {
            // The rounding is done first on purpose. RFC 8941 puts the digit
            // check after the rounding, because rounding can carry into a
            // thirteenth digit.
            throw new IllegalArgumentException(
                "A structured field decimal holds at most twelve digits " +
                "before the decimal point.");
        }
        String fraction = magnitude.subtract(integerPart)
            .movePointRight(3)
            .setScale(0, RoundingMode.UNNECESSARY)
            .toPlainString();
        while (fraction.length() < 3) {
            fraction = "0" + fraction;
        }
        int end = fraction.length();
        while (end > 1 && fraction.charAt(end - 1) == '0') {
            end--;
        }
        if (rounded.signum() < 0) {
            builder.append('-');
        }
        builder.append(integerPart.toPlainString());
        builder.append('.');
        builder.append(fraction, 0, end);
    }

    /**
     * Serialize a string, as RFC 8941 section 4.1.6 describes. Only the
     * backslash and the double quote are escaped, and a character outside
     * the printable ASCII range cannot be carried at all, although the
     * parser never reads one.
     */
    private static void appendString(StringBuilder builder, String value) {
        builder.append('"');
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character < ' ' || character >= (char) 0x7f) {
                throw new IllegalArgumentException(
                    "A structured field string carries printable ASCII " +
                    "only.");
            }
            if (character == '"' || character == '\\') {
                builder.append('\\');
            }
            builder.append(character);
        }
        builder.append('"');
    }
}
