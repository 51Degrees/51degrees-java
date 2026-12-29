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

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Runs the HTTP Working Group's own structured field test suite through
 * {@link StructuredFieldParser}, one test result per case. The suite is
 * held under the test resources folder 'structured-field-tests', and its
 * provenance and licence are recorded in SOURCE.txt and LICENSE.md beside
 * the data.
 * <p>
 * The parser implements only the part of RFC 8941 that the three Web Bot
 * Auth headers use, so a conformance suite that now targets RFC 9651
 * cannot simply be asserted wholesale. Each case is put into one of five
 * buckets and judged by the rule for that bucket.
 * <ul>
 * <li>A case whose header_type is 'list' is not run, because the element
 * never parses a bare list. Every other case is run, through
 * tryParseDictionary for a 'dictionary' and tryParseItem for an 'item'.</li>
 * <li>A must_fail case requires the parser to refuse the input.</li>
 * <li>A can_fail case allows either outcome, but an accepted value must
 * still match the value the suite gives.</li>
 * <li>A valid case needing a Date or a Display String, which the parser
 * deliberately does not implement, must be refused.</li>
 * <li>Every other case must be accepted and read as the suite says.</li>
 * </ul>
 * The suite writes a Token as an object with '__type' of 'token' and a Byte
 * Sequence as an object with '__type' of 'binary' whose value is base32, so
 * both are decoded here before the comparison.
 */
public class StructuredFieldConformanceTests {

    /**
     * The files of the suite that bear on what the element parses.
     */
    private static final String[] SUITE_FILES = {
        "binary.json",
        "boolean.json",
        "dictionary.json",
        "examples.json",
        "item.json",
        "key-generated.json",
        "number.json",
        "param-dict.json",
        "string-generated.json",
        "string.json",
        "token-generated.json",
        "token.json",
    };

    private static final String SUITE_FOLDER =
        "/fiftyone/pipeline/agentsignature/structured-field-tests/";

    /**
     * Which rule a case is judged by.
     */
    enum CaseBucket {
        NOT_RUN_BARE_LIST,
        MUST_FAIL,
        CAN_FAIL,
        UNSUPPORTED_TYPE,
        SUPPORTED_MUST_PARSE,
    }

    /**
     * One case of the suite, read from JSON and classified.
     */
    static final class ConformanceCase {
        String file;
        String name;
        String headerType;
        /** The lines of 'raw' joined with a comma and a space. */
        String raw;
        /** The expected value, or null when the suite gives none. */
        Object expected;
        /** The strict form the suite expects, being 'raw' when it gives none. */
        String canonical;
        CaseBucket bucket;

        @Override
        public String toString() {
            return file + " / " + name;
        }
    }

    private static final class ExpectedToken {
        final String value;

        ExpectedToken(String value) {
            this.value = value;
        }
    }

    private static final class ExpectedOther {
        final String type;

        ExpectedOther(String type) {
            this.type = type;
        }
    }

    /**
     * An item as the suite writes it. The value is a list of ExpectedItem
     * when the item is an inner list.
     */
    private static final class ExpectedItem {
        Object value;
        List<Map.Entry<String, Object>> parameters;
    }

    private static List<ConformanceCase> allCases;

    /**
     * Every case of every file, read once.
     * @return the cases, in file then file order
     */
    static synchronized List<ConformanceCase> allCases() {
        if (allCases == null) {
            allCases = loadAllCases();
        }
        return allCases;
    }

    /**
     * The cases that are run, being everything except the bare lists.
     * @return the arguments, one case each
     */
    static Stream<Arguments> cases() {
        List<Arguments> result = new ArrayList<>();
        for (ConformanceCase testCase : allCases()) {
            if (testCase.bucket != CaseBucket.NOT_RUN_BARE_LIST) {
                result.add(Arguments.of(testCase));
            }
        }
        return result.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    public void conformance(ConformanceCase testCase) {
        String where = testCase.file + " / " + testCase.name +
            ", raw '" + describe(testCase.raw) + "'";
        SfDictionary dictionary = null;
        SfItem item = null;
        boolean parsed;
        if ("dictionary".equals(testCase.headerType)) {
            dictionary = StructuredFieldParser.tryParseDictionary(testCase.raw);
            parsed = dictionary != null;
        } else {
            item = StructuredFieldParser.tryParseItem(testCase.raw);
            parsed = item != null;
        }
        switch (testCase.bucket) {
            case MUST_FAIL:
                assertFalse(
                    parsed,
                    "The suite requires this input to be rejected but the " +
                    "parser accepted it. " + where);
                break;
            case UNSUPPORTED_TYPE:
                assertFalse(
                    parsed,
                    "This case needs a Date or a Display String, which the " +
                    "parser does not implement, so it was expected to be " +
                    "rejected. " + where);
                break;
            case CAN_FAIL:
                if (parsed) {
                    compareOutcome(testCase, dictionary, item, where);
                }
                break;
            default:
                assertTrue(
                    parsed,
                    "The suite requires this input to be accepted but the " +
                    "parser rejected it. " + where);
                compareOutcome(testCase, dictionary, item, where);
                break;
        }
    }

    /**
     * Fail when the suite stops being applied, for example because the
     * files were not found or no case reached a bucket that bites.
     */
    @Test
    public void suiteCoverage() {
        Map<CaseBucket, Integer> counts = new EnumMap<>(CaseBucket.class);
        for (CaseBucket bucket : CaseBucket.values()) {
            counts.put(bucket, 0);
        }
        for (ConformanceCase testCase : allCases()) {
            counts.put(testCase.bucket, counts.get(testCase.bucket) + 1);
        }
        System.out.println("Structured field conformance suite, " +
            allCases().size() + " cases read from " + SUITE_FILES.length +
            " files: " + counts);
        assertTrue(
            counts.get(CaseBucket.MUST_FAIL) > 0,
            "No must fail cases were read, so the suite is not being applied.");
        assertTrue(
            counts.get(CaseBucket.SUPPORTED_MUST_PARSE) > 0,
            "No supported cases were read, so the suite is not being " +
            "applied.");
    }

    @SuppressWarnings("unchecked")
    private static void compareOutcome(
        ConformanceCase testCase,
        SfDictionary dictionary,
        SfItem item,
        String where) {
        if (testCase.expected == null) {
            fail("The case gives no expected value to compare. " + where);
        }
        if (dictionary != null) {
            compareDictionary(
                (List<Map.Entry<String, ExpectedItem>>) testCase.expected,
                dictionary,
                where);
        } else {
            compareItem((ExpectedItem) testCase.expected, item, where, "item");
        }
    }

    private static void compareDictionary(
        List<Map.Entry<String, ExpectedItem>> expected,
        SfDictionary actual,
        String where) {
        List<Map.Entry<String, SfMember>> members = actual.members();
        assertEquals(
            expected.size(),
            members.size(),
            "The dictionary has the wrong number of members. " + where);
        for (int i = 0; i < expected.size(); i++) {
            String context = "member " + i;
            assertEquals(
                expected.get(i).getKey(),
                members.get(i).getKey(),
                "The key of " + context + " is wrong. " + where);
            compareMember(
                expected.get(i).getValue(),
                members.get(i).getValue(),
                where,
                context + " '" + expected.get(i).getKey() + "'");
        }
    }

    @SuppressWarnings("unchecked")
    private static void compareMember(
        ExpectedItem expected,
        SfMember actual,
        String where,
        String context) {
        if ((expected.value instanceof List) == false) {
            assertFalse(
                actual.isInnerList(),
                "The " + context + " was read as an inner list but a single " +
                "item was expected. " + where);
            compareItem(expected, actual.getItem(), where, context);
            return;
        }
        List<ExpectedItem> innerList = (List<ExpectedItem>) expected.value;
        assertTrue(
            actual.isInnerList(),
            "The " + context + " was read as a single item but an inner " +
            "list was expected. " + where);
        assertEquals(
            innerList.size(),
            actual.getInnerList().size(),
            "The inner list of " + context + " has the wrong number of " +
            "items. " + where);
        for (int i = 0; i < innerList.size(); i++) {
            compareItem(
                innerList.get(i),
                actual.getInnerList().get(i),
                where,
                context + ", inner item " + i);
        }
        compareParameters(
            expected.parameters, actual.getParameters(), where, context);
    }

    private static void compareItem(
        ExpectedItem expected,
        SfItem actual,
        String where,
        String context) {
        compareValue(expected.value, actual.getValue(), where, context);
        compareParameters(
            expected.parameters, actual.getParameters(), where, context);
    }

    private static void compareParameters(
        List<Map.Entry<String, Object>> expected,
        List<SfParameter> actual,
        String where,
        String context) {
        assertEquals(
            expected.size(),
            actual.size(),
            "The " + context + " has the wrong number of parameters. " + where);
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(
                expected.get(i).getKey(),
                actual.get(i).getName(),
                "The name of parameter " + i + " of " + context +
                " is wrong. " + where);
            compareValue(
                expected.get(i).getValue(),
                actual.get(i).getValue(),
                where,
                context + ", parameter '" + expected.get(i).getKey() + "'");
        }
    }

    private static void compareValue(
        Object expected,
        Object actual,
        String where,
        String context) {
        String prefix = "The value of " + context + " is wrong. ";
        if (expected instanceof String) {
            assertTrue(actual instanceof String, prefix + where);
            assertEquals(expected, actual, prefix + where);
        } else if (expected instanceof Boolean) {
            assertTrue(actual instanceof Boolean, prefix + where);
            assertEquals(expected, actual, prefix + where);
        } else if (expected instanceof Long) {
            assertTrue(actual instanceof Long, prefix + where);
            assertEquals(expected, actual, prefix + where);
        } else if (expected instanceof BigDecimal) {
            assertTrue(actual instanceof BigDecimal, prefix + where);
            // The comparison ignores trailing zeros, because the suite
            // treats 1.20 and 1.2 as the same value.
            assertEquals(
                0,
                ((BigDecimal) expected).compareTo((BigDecimal) actual),
                prefix + "Expected " + expected + " but read " + actual +
                ". " + where);
        } else if (expected instanceof byte[]) {
            assertTrue(actual instanceof byte[], prefix + where);
            assertArrayEquals(
                (byte[]) expected,
                (byte[]) actual,
                prefix + "Expected " +
                Base64.getEncoder().encodeToString((byte[]) expected) +
                ". " + where);
        } else if (expected instanceof ExpectedToken) {
            assertTrue(actual instanceof SfToken, prefix + where);
            assertEquals(
                ((ExpectedToken) expected).value,
                ((SfToken) actual).getValue(),
                prefix + where);
        } else {
            fail("The case expects a value of a type the parser does not " +
                "implement, so it should not have been compared. " + where);
        }
    }

    private static List<ConformanceCase> loadAllCases() {
        List<ConformanceCase> cases = new ArrayList<>();
        for (String file : SUITE_FILES) {
            JSONArray document = new JSONArray(readResource(SUITE_FOLDER + file));
            for (int i = 0; i < document.length(); i++) {
                cases.add(readCase(file, document.getJSONObject(i)));
            }
        }
        return cases;
    }

    /**
     * Read a text resource from the class path.
     * @param path the absolute resource path
     * @return the text
     */
    static String readResource(String path) {
        try (InputStream stream =
                 StructuredFieldConformanceTests.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException(
                    "The test resource '" + path + "' is missing.");
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String joinLines(JSONArray lines) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < lines.length(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(lines.getString(i));
        }
        return builder.toString();
    }

    private static ConformanceCase readCase(String file, JSONObject element) {
        ConformanceCase testCase = new ConformanceCase();
        testCase.file = file;
        testCase.name = element.getString("name");
        testCase.headerType = element.getString("header_type");
        testCase.raw = joinLines(element.getJSONArray("raw"));
        testCase.canonical = element.has("canonical")
            ? joinLines(element.getJSONArray("canonical"))
            : testCase.raw;
        boolean mustFail = element.optBoolean("must_fail", false);
        boolean canFail = element.optBoolean("can_fail", false);
        boolean isList = "list".equals(testCase.headerType);
        if (isList == false && element.has("expected")) {
            testCase.expected = "dictionary".equals(testCase.headerType)
                ? readExpectedDictionary(element.getJSONArray("expected"))
                : readExpectedItem(element.getJSONArray("expected"));
        }
        if (isList) {
            testCase.bucket = CaseBucket.NOT_RUN_BARE_LIST;
        } else if (mustFail) {
            testCase.bucket = CaseBucket.MUST_FAIL;
        } else if (canFail) {
            testCase.bucket = CaseBucket.CAN_FAIL;
        } else if (usesUnsupportedType(testCase.raw)) {
            testCase.bucket = CaseBucket.UNSUPPORTED_TYPE;
        } else {
            testCase.bucket = CaseBucket.SUPPORTED_MUST_PARSE;
        }
        return testCase;
    }

    /**
     * Whether a valid field value needs a Date or a Display String. Quoted
     * strings are stepped over so that an '@' or a '%' inside one is not
     * taken for the start of one of those types.
     */
    private static boolean usesUnsupportedType(String raw) {
        for (int i = 0; i < raw.length(); i++) {
            char current = raw.charAt(i);
            if (current == '"') {
                i++;
                while (i < raw.length() && raw.charAt(i) != '"') {
                    if (raw.charAt(i) == '\\') {
                        i++;
                    }
                    i++;
                }
                continue;
            }
            if (current == '@') {
                return true;
            }
            if (current == '%' &&
                i + 1 < raw.length() &&
                raw.charAt(i + 1) == '"') {
                return true;
            }
        }
        return false;
    }

    private static List<Map.Entry<String, ExpectedItem>> readExpectedDictionary(
        JSONArray element) {
        List<Map.Entry<String, ExpectedItem>> members = new ArrayList<>();
        for (int i = 0; i < element.length(); i++) {
            JSONArray entry = element.getJSONArray(i);
            members.add(new AbstractMap.SimpleImmutableEntry<>(
                entry.getString(0),
                readExpectedItem(entry.getJSONArray(1))));
        }
        return members;
    }

    private static ExpectedItem readExpectedItem(JSONArray element) {
        ExpectedItem item = new ExpectedItem();
        item.value = readExpectedValue(element.get(0));
        item.parameters = readExpectedParameters(element.getJSONArray(1));
        return item;
    }

    private static List<Map.Entry<String, Object>> readExpectedParameters(
        JSONArray element) {
        List<Map.Entry<String, Object>> parameters = new ArrayList<>();
        for (int i = 0; i < element.length(); i++) {
            JSONArray entry = element.getJSONArray(i);
            parameters.add(new AbstractMap.SimpleImmutableEntry<>(
                entry.getString(0),
                readExpectedValue(entry.get(1))));
        }
        return parameters;
    }

    private static Object readExpectedValue(Object element) {
        if (element instanceof String || element instanceof Boolean) {
            return element;
        }
        if (element instanceof Integer || element instanceof Long ||
            element instanceof BigInteger) {
            return ((Number) element).longValue();
        }
        if (element instanceof BigDecimal) {
            return element;
        }
        if (element instanceof Double || element instanceof Float) {
            return new BigDecimal(element.toString());
        }
        if (element instanceof JSONArray) {
            JSONArray array = (JSONArray) element;
            List<ExpectedItem> items = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                items.add(readExpectedItem(array.getJSONArray(i)));
            }
            return items;
        }
        if (element instanceof JSONObject) {
            JSONObject typed = (JSONObject) element;
            String name = typed.getString("__type");
            switch (name) {
                case "token":
                    return new ExpectedToken(typed.getString("value"));
                case "binary":
                    // The suite writes byte sequences in base32 even though
                    // a field carries them in base64.
                    return fromBase32(typed.getString("value"));
                default:
                    return new ExpectedOther(name);
            }
        }
        throw new IllegalStateException(
            "The suite holds an expected value of a kind this test does not " +
            "read, being " + element.getClass().getSimpleName() + ".");
    }

    /**
     * Decode the base32 the suite uses for byte sequences, as RFC 4648
     * section 6 defines it.
     */
    private static byte[] fromBase32(String encoded) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < encoded.length(); i++) {
            char character = encoded.charAt(i);
            if (character == '=') {
                break;
            }
            int index = alphabet.indexOf(character);
            if (index < 0) {
                throw new IllegalStateException(
                    "The suite holds a byte sequence that is not base32, " +
                    "being '" + encoded + "'.");
            }
            buffer = (buffer << 5) | index;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                bytes.write((buffer >> bits) & 0xFF);
            }
        }
        return bytes.toByteArray();
    }

    /**
     * Make a field value safe to print.
     */
    static String describe(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character < ' ' || character > '~') {
                builder.append(String.format("\\u%04x", (int) character));
            } else {
                builder.append(character);
            }
        }
        return builder.toString();
    }
}
