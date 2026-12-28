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

package fiftyone.pipeline.core.data;

import java.util.Map;

/**
 * The one test for whether a request carries a sealed Human Confidence
 * result, shared by every element that reads one. A value that is null,
 * empty or only white space is no sealed result, as the cloud service's
 * {@code String.IsNullOrWhiteSpace} test gives. White space is the set
 * .NET's {@code Char.IsWhiteSpace} gives, which differs from Java's
 * {@link Character#isWhitespace(char)}.
 * <p>
 * See the Human Confidence specification, "When HumanConfidence arrives
 * sealed".
 */
public final class SealedHumanConfidence {

    /**
     * The Evidence that carries a sealed Human Confidence result.
     */
    public static final String EVIDENCE_KEY = "query.humanconfidence";

    private SealedHumanConfidence() {
    }

    /**
     * Whether the Flow Data's Evidence holds a sealed Human Confidence
     * result, being {@link #EVIDENCE_KEY}, matched without regard to case,
     * with a value that {@link #isSealedResult(Object)} accepts.
     * @param data the Flow Data
     * @return true if the request carries a sealed result
     */
    public static boolean carriesSealedResult(FlowData data) {
        for (Map.Entry<String, Object> entry :
            data.getEvidence().asKeyMap().entrySet()) {
            if (EVIDENCE_KEY.equalsIgnoreCase(entry.getKey()) &&
                isSealedResult(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an Evidence value is a sealed result, being one whose text
     * is neither empty nor only white space.
     * @param value the Evidence value, or null
     * @return true if the value is a sealed result
     */
    public static boolean isSealedResult(Object value) {
        return value != null && isNullOrWhiteSpace(value.toString()) == false;
    }

    /**
     * Whether the text is null, empty or only white space, as .NET's
     * {@code String.IsNullOrWhiteSpace} gives.
     * @param value the text, or null
     * @return true if the text is null, empty or only white space
     */
    public static boolean isNullOrWhiteSpace(String value) {
        if (value == null) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            if (isWhiteSpace(value.charAt(i)) == false) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the character is white space as .NET's
     * {@code Char.IsWhiteSpace} gives, being the members of the Unicode
     * space, line and paragraph separator categories, U+0009 to U+000D,
     * and U+0085. The set is listed, so it does not change with the
     * Unicode version of the Java runtime.
     * @param c the character
     * @return true if the character is white space
     */
    public static boolean isWhiteSpace(char c) {
        switch (c) {
            case '\t':
            case '\n':
            case '\u000B':
            case '\f':
            case '\r':
            case '\u0020':
            case '\u0085':
            case '\u00A0':
            case '\u1680':
            case '\u2000':
            case '\u2001':
            case '\u2002':
            case '\u2003':
            case '\u2004':
            case '\u2005':
            case '\u2006':
            case '\u2007':
            case '\u2008':
            case '\u2009':
            case '\u200A':
            case '\u2028':
            case '\u2029':
            case '\u202F':
            case '\u205F':
            case '\u3000':
                return true;
            default:
                return false;
        }
    }
}
