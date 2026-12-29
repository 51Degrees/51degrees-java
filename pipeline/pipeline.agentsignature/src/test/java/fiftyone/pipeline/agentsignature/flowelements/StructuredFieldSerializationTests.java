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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that {@link StructuredFieldSerializer} writes the one form
 * RFC 8941 section 4.1 allows, and that the signature base is built from
 * that form rather than from the text as the signer wrote it, which
 * RFC 9421 sections 2.1.2, 2.3 and 2.5 require. The conformance check
 * reuses the HTTP Working Group suite, whose 'canonical' entries state the
 * strict form of every input that is not already written in it.
 */
public class StructuredFieldSerializationTests {

    static Stream<Arguments> cases() {
        return StructuredFieldConformanceTests.cases();
    }

    /**
     * Every case of the suite that the parser accepts must serialize back
     * to the strict form the suite states. A case the parser refuses is not
     * judged here, because the conformance tests already say which
     * refusals are correct.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    public void parsedCasesSerializeToTheStrictForm(
        StructuredFieldConformanceTests.ConformanceCase testCase) {
        String serialized = trySerialize(testCase);
        if (serialized == null) {
            return;
        }
        assertEquals(
            testCase.canonical,
            serialized,
            "The strict serialization of " + testCase.file + " / " +
            testCase.name + ", raw '" + testCase.raw + "', should be '" +
            testCase.canonical + "'.");
    }

    /**
     * The check above only bites if the suite holds plenty of cases the
     * parser accepts, and in particular cases whose strict form differs
     * from how the input was written. The floors are far below the counts
     * the suite holds, so the test fails only when the suite stops being
     * applied.
     */
    @Test
    public void suiteCoverageOfSerialization() {
        int compared = 0;
        int respelled = 0;
        for (StructuredFieldConformanceTests.ConformanceCase testCase :
            StructuredFieldConformanceTests.allCases()) {
            if (testCase.bucket ==
                StructuredFieldConformanceTests.CaseBucket.NOT_RUN_BARE_LIST) {
                continue;
            }
            String serialized = trySerialize(testCase);
            if (serialized == null) {
                continue;
            }
            compared++;
            if (testCase.canonical.equals(testCase.raw) == false) {
                respelled++;
            }
        }
        System.out.println("Serialized " + compared + " parsed conformance " +
            "cases, of which " + respelled + " were written in a legal form " +
            "that differs from the strict one.");
        assertTrue(
            compared >= 200,
            "Only " + compared + " conformance cases were serialized, so the " +
            "suite is not being applied.");
        assertTrue(
            respelled >= 20,
            "Only " + respelled + " serialized cases differ from their " +
            "input, so legal respellings are not being exercised.");
    }

    private static String trySerialize(
        StructuredFieldConformanceTests.ConformanceCase testCase) {
        if ("dictionary".equals(testCase.headerType)) {
            SfDictionary dictionary =
                StructuredFieldParser.tryParseDictionary(testCase.raw);
            return dictionary == null
                ? null
                : StructuredFieldSerializer.serialize(dictionary);
        }
        SfItem item = StructuredFieldParser.tryParseItem(testCase.raw);
        return item == null ? null : StructuredFieldSerializer.serialize(item);
    }

    /**
     * A decimal is rounded to three places, taking the even final digit
     * when the value sits exactly half way, and the fraction is written
     * without trailing zeros but never empty. RFC 8941 section 4.1.5 spells
     * each of these out, and the parser never produces a value that needs
     * the rounding, so only a direct test reaches these rules.
     */
    @ParameterizedTest(name = "{0} serializes as {1}")
    @CsvSource({
        "1.2345, 1.234",
        "1.2355, 1.236",
        "0.0015, 0.002",
        "0.0025, 0.002",
        "-1.2345, -1.234",
        "1.200, 1.2",
        "2.000, 2.0",
        "5, 5.0",
        "-0.5, -0.5",
        "0.0001, 0.0",
    })
    public void decimalRoundsHalfToEvenAndKeepsOneFractionDigit(
        String value,
        String expected) {
        assertEquals(
            expected,
            serializeBare(new BigDecimal(value)),
            "The decimal " + value + " should serialize as '" + expected +
            "'.");
    }

    /**
     * A decimal whose integer part rounds up into a thirteenth digit cannot
     * be carried by a structured field at all. RFC 8941 section 4.1.5 puts
     * the digit check after the rounding for exactly this value.
     */
    @Test
    public void decimalRoundingIntoAThirteenthDigitIsRefused() {
        assertThrows(
            IllegalArgumentException.class,
            () -> serializeBare(new BigDecimal("999999999999.9995")),
            "A decimal that rounds up to thirteen integer digits should be " +
            "refused.");
    }

    /**
     * An integer keeps its plain base 10 form, and a long that a structured
     * field cannot carry, which the parser never reads, is refused rather
     * than written. RFC 8941 section 4.1.4.
     */
    @Test
    public void integerLimitsAreTheStandardsLimits() {
        assertEquals("999999999999999", serializeBare(999999999999999L));
        assertEquals("-999999999999999", serializeBare(-999999999999999L));
        assertEquals("0", serializeBare(0L));
        assertThrows(
            IllegalArgumentException.class,
            () -> serializeBare(1000000000000000L),
            "An integer of sixteen digits should be refused.");
    }

    /**
     * A string escapes only the backslash and the double quote. RFC 8941
     * section 4.1.6.
     */
    @Test
    public void stringEscapesOnlyBackslashAndQuote() {
        assertEquals(
            "\"he said \\\"ok\\\" and left a \\\\ behind\"",
            serializeBare("he said \"ok\" and left a \\ behind"));
        assertEquals("\"\"", serializeBare(""));
        assertThrows(
            IllegalArgumentException.class,
            () -> serializeBare("line one\nline two"),
            "A string holding a control character should be refused.");
    }

    /**
     * A byte sequence is standard base64 between colons with the '='
     * padding kept, whatever length the data has. RFC 8941 section 4.1.8
     * requires the padding, and the parser accepts input without it.
     */
    @Test
    public void byteSequenceKeepsItsPadding() {
        assertEquals("::", serializeBare(new byte[0]));
        assertEquals(":AQ==:", serializeBare(new byte[] { 1 }));
        assertEquals(":AQI=:", serializeBare(new byte[] { 1, 2 }));
        assertEquals(":AQID:", serializeBare(new byte[] { 1, 2, 3 }));
        SfItem item = StructuredFieldParser.tryParseItem(":aGVsbG8:");
        assertNotNull(
            item,
            "The parser should accept a byte sequence sent without its " +
            "padding.");
        assertEquals(
            ":aGVsbG8=:",
            StructuredFieldSerializer.serialize(item),
            "The padding the sender left off should come back in the strict " +
            "form.");
    }

    /**
     * A parameter whose value is the boolean true is written as its bare
     * key, and one whose value is false keeps '=?0'. RFC 8941 section
     * 4.1.1.2 step 2.3.
     */
    @Test
    public void booleanTrueParameterIsTheBareKey() {
        SfItem item = new SfItem(
            new SfToken("a"),
            Arrays.asList(
                new SfParameter("b", Boolean.TRUE),
                new SfParameter("c", Boolean.FALSE),
                new SfParameter("d", 5L)),
            "a;b=?1;c=?0;d=5");
        assertEquals(
            "a;b;c=?0;d=5",
            StructuredFieldSerializer.serialize(item),
            "A true parameter should lose its '=?1' and a false one should " +
            "keep its '=?0'.");
    }

    /**
     * A dictionary member whose value is the boolean true is written as its
     * bare key at dictionary level, yet its member value alone is written
     * '?1', because RFC 9421 section 2.1.2 puts the member value form on the
     * signature base line of a component covered with the 'key' parameter.
     */
    @Test
    public void booleanTrueMemberIsTheBareKeyButItsValueIsTrue() {
        SfDictionary dictionary =
            StructuredFieldParser.tryParseDictionary("a, b=?1, c;x=1");
        assertNotNull(dictionary, "The dictionary should parse.");
        assertEquals(
            "a, b, c;x=1",
            StructuredFieldSerializer.serialize(dictionary),
            "Both spellings of a true member should collapse to the bare key " +
            "at dictionary level.");
        SfMember bare = dictionary.get("a");
        assertNotNull(bare, "The member 'a' should be present.");
        assertEquals(
            "?1",
            StructuredFieldSerializer.serialize(bare),
            "The member value of 'a' alone should serialize as '?1'.");
        SfMember withParameter = dictionary.get("c");
        assertNotNull(withParameter, "The member 'c' should be present.");
        assertEquals(
            "?1;x=1",
            StructuredFieldSerializer.serialize(withParameter),
            "The member value of 'c' alone should serialize as '?1' " +
            "followed by its parameter.");
    }

    /**
     * An inner list is written with single spaces between its items and no
     * spaces around its parameters, however the sender spaced it. RFC 8941
     * sections 4.1.1.1 and 4.1.1.2.
     */
    @Test
    public void innerListSpacingIsNormalized() {
        SfDictionary dictionary =
            StructuredFieldParser.tryParseDictionary("a=(1  2   3); x; y=2");
        assertNotNull(dictionary, "The dictionary should parse.");
        assertEquals(
            "a=(1 2 3);x;y=2",
            StructuredFieldSerializer.serialize(dictionary),
            "The inner list should be written with single spaces and its " +
            "parameters without any.");
    }

    /**
     * Two spellings of one covered component identifier are still one
     * component, so a signature listing both is refused the way a literal
     * duplicate is. RFC 9421 section 2.5 step 2.1 makes the duplicate an
     * error, and comparing raw text would let a respelled duplicate through.
     */
    @Test
    public void respelledDuplicateComponentIsRefused() {
        SfDictionary same = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" \"@authority\" );c=1");
        assertNotNull(same, "The header holding a literal duplicate should " +
            "parse.");
        SfMember sameMember = same.get("sig1");
        assertNotNull(sameMember);
        assertNull(
            SignatureBase.tryBuild(
                sameMember.getInnerList(),
                StructuredFieldSerializer.serialize(sameMember),
                new FixedResolver()),
            "A literal duplicate component should be refused.");
        // The same identifier twice, spelled once strictly and once with
        // legal extra spacing on its parameter.
        SfDictionary respelled = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"x\";key=\"a\" \"x\"; key=\"a\");c=1");
        assertNotNull(respelled, "The header holding a respelled duplicate " +
            "should parse.");
        SfMember member = respelled.get("sig1");
        assertNotNull(member);
        assertNull(
            SignatureBase.tryBuild(
                member.getInnerList(),
                StructuredFieldSerializer.serialize(member),
                new FixedResolver()),
            "A component listed twice in two legal spellings should be " +
            "refused the way a literal duplicate is.");
    }

    private static String serializeBare(Object value) {
        return StructuredFieldSerializer.serialize(
            new SfItem(value, new ArrayList<SfParameter>(), null));
    }

    /**
     * Answers every component with a fixed value, so that the tests on the
     * base builder do not depend on any Evidence.
     */
    static final class FixedResolver implements ComponentResolver {
        @Override
        public String tryResolve(String name, SfItem component) {
            return "value";
        }
    }
}
