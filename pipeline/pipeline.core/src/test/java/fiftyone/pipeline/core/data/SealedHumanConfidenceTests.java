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

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link SealedHumanConfidence} takes a value that is null, empty or only
 * white space as no sealed result, with white space being the set .NET's
 * {@code Char.IsWhiteSpace} gives.
 */
public class SealedHumanConfidenceTests {

    /** Every character .NET's Char.IsWhiteSpace gives as white space. */
    private static final String DOT_NET_WHITE_SPACE =
        "\t\n\u000B\f\r\u0020\u0085\u00A0\u1680" +
        "\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A" +
        "\u2028\u2029\u202F\u205F\u3000";

    @Test
    public void nullEmptyAndWhiteSpaceAreNoSealedResult() {
        assertFalse(SealedHumanConfidence.isSealedResult(null));
        for (String value : new String[] {
            "", " ", "\t ", DOT_NET_WHITE_SPACE }) {
            assertTrue(SealedHumanConfidence.isNullOrWhiteSpace(value));
            assertFalse(value, SealedHumanConfidence.isSealedResult(value));
        }
    }

    @Test
    public void eachDotNetWhiteSpaceCharacterIsWhiteSpace() {
        for (char c : DOT_NET_WHITE_SPACE.toCharArray()) {
            assertTrue(Integer.toHexString(c),
                SealedHumanConfidence.isWhiteSpace(c));
        }
    }

    /**
     * Characters Java's Character.isWhitespace gives as white space, or
     * that look like white space, which .NET's Char.IsWhiteSpace does not.
     */
    @Test
    public void otherCharactersAreNotWhiteSpace() {
        for (char c : new char[] {
            '\u001C', '\u001D', '\u001E', '\u001F', '\u180E', '\u200B',
            '\uFEFF', '\u0000', 'a' }) {
            assertFalse(Integer.toHexString(c),
                SealedHumanConfidence.isWhiteSpace(c));
            assertTrue(SealedHumanConfidence.isSealedResult(
                " " + c + " "));
        }
    }

    @Test
    public void aValueWithTextIsASealedResult() {
        assertTrue(SealedHumanConfidence.isSealedResult(
            "SEALEDxRESULTx0123+456/789="));
        assertTrue(SealedHumanConfidence.isSealedResult(" sealed\t"));
    }
}
