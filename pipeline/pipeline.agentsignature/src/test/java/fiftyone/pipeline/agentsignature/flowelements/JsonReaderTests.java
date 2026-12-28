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
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that key directories and agent cards are read as strict JSON, the
 * same way the other implementations of the element read them, so a
 * directory that one language accepts is not refused by another.
 */
public class JsonReaderTests {

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "{",
        "{ \"keys\": [ { \"kty\": ",
        "{\"a\":1,}",
        "[1,]",
        "{a:1}",
        "{'a':1}",
        "{\"a\":1} x",
        "{\"a\":1}/* comment */",
        "{\"a\":01}",
        "{\"a\":+1}",
        "{\"a\":1.}",
        "{\"a\":.5}",
        "{\"a\":1e}",
        "{\"a\":\"\\x\"}",
        "{\"a\":\"\\u12\"}",
        "{\"a\":\"tab\there\"}",
        "{\"a\":tru}",
        "{\"a\":NaN}",
        "{\"a\":1e400}",
        "{\"a\":\"\\ud800\"}",
        "{\"a\":\"\\udc00\\ud800\"}"
    })
    public void textThatIsNotJson_IsRefused(String text) {
        assertFalse(
            JsonReader.tryParse(text, new Object[1]),
            "'" + text + "' is not JSON, so it should not be read.");
    }

    @Test
    public void nullText_IsRefused() {
        assertFalse(JsonReader.tryParse(null, new Object[1]));
        assertNull(JsonReader.tryParseObject(null));
    }

    @Test
    public void valuesAreReadAsTheirJavaTypes() {
        Map<String, Object> root = JsonReader.tryParseObject(
            " {\"s\":\"a\\\"\\\\\\/\\b\\f\\n\\r\\t\\u00e9\\uD83D\\uDE00\"," +
                "\"w\":-12,\"f\":1.5,\"e\":1E2,\"big\":12345678901234567890," +
                "\"t\":true,\"n\":null,\"o\":{},\"l\":[1,\"x\"]}\r\n");
        assertNotNull(root);
        assertEquals(
            "a\"\\/\b\f\n\r\t\u00e9\uD83D\uDE00",
            root.get("s"));
        assertEquals(-12L, root.get("w"));
        assertEquals(1.5, root.get("f"));
        assertEquals(100.0, root.get("e"));
        assertEquals(1.2345678901234567E19, root.get("big"));
        assertEquals(Boolean.TRUE, root.get("t"));
        assertTrue(root.containsKey("n"));
        assertNull(root.get("n"));
        assertTrue(root.get("o") instanceof Map);
        assertEquals(Arrays.asList(1L, "x"), root.get("l"));
    }

    @Test
    public void nameGivenTwice_TakesTheLastValue() {
        Map<String, Object> root =
            JsonReader.tryParseObject("{\"a\":1,\"a\":\"two\"}");
        assertNotNull(root, "A name given twice is still JSON.");
        assertEquals("two", root.get("a"));
    }

    @Test
    public void nestingIsBoundedAt64() {
        assertTrue(JsonReader.tryParse(nested(64), new Object[1]));
        assertFalse(JsonReader.tryParse(nested(65), new Object[1]));
    }

    @Test
    public void documentThatIsNotAnObject_IsNotReadAsOne() {
        assertTrue(JsonReader.tryParse("[1]", new Object[1]));
        assertNull(JsonReader.tryParseObject("[1]"));
        assertNull(JsonReader.tryParseObject("\"text\""));
    }

    @Test
    public void getters_ReadOnlyTheirOwnType() {
        Map<String, Object> root = JsonReader.tryParseObject(
            "{\"s\":\"x\",\"n\":5,\"o\":{\"k\":1},\"l\":[]}");
        assertEquals("x", JsonReader.getString(root, "s"));
        assertNull(JsonReader.getString(root, "n"));
        assertNull(JsonReader.getString(root, "missing"));
        assertNull(JsonReader.getString(null, "s"));
        assertNotNull(JsonReader.getObject(root, "o"));
        assertNull(JsonReader.getObject(root, "l"));
        List<Object> list = JsonReader.getArray(root, "l");
        assertNotNull(list);
        assertNull(JsonReader.getArray(root, "o"));
    }

    @Test
    public void wholeNumbers_AreReadFromNumbersFractionsAndText() {
        Map<String, Object> root = JsonReader.tryParseObject(
            "{\"a\":1735689000,\"b\":1735689000.5,\"c\":\"1735689000\"," +
                "\"d\":\" -42 \",\"e\":\"+7\",\"f\":\"1.5\",\"g\":\"x\"," +
                "\"h\":\"\\u0661\",\"i\":true,\"j\":\"-\"," +
                "\"k\":\"99999999999999999999\"}");
        assertEquals(Long.valueOf(1735689000L), JsonReader.getLong(root, "a"));
        assertEquals(Long.valueOf(1735689000L), JsonReader.getLong(root, "b"));
        assertEquals(Long.valueOf(1735689000L), JsonReader.getLong(root, "c"));
        assertEquals(Long.valueOf(-42L), JsonReader.getLong(root, "d"));
        assertEquals(Long.valueOf(7L), JsonReader.getLong(root, "e"));
        assertNull(JsonReader.getLong(root, "f"));
        assertNull(JsonReader.getLong(root, "g"));
        assertNull(
            JsonReader.getLong(root, "h"),
            "A digit from another script is not read as a number.");
        assertNull(JsonReader.getLong(root, "i"));
        assertNull(JsonReader.getLong(root, "j"));
        assertNull(JsonReader.getLong(root, "k"));
        assertNull(JsonReader.getLong(root, "missing"));
    }

    /**
     * A key id that looks like a date stays the text it was, because the
     * reader never reads a string as anything but a string.
     */
    @Test
    public void textThatLooksLikeADate_StaysText() {
        Map<String, Object> root = JsonReader.tryParseObject(
            "{\"kid\":\"2026-01-01T10:00:00Z\"}");
        assertEquals("2026-01-01T10:00:00Z", JsonReader.getString(root, "kid"));
    }

    private static String nested(int depth) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            builder.append('[');
        }
        for (int i = 0; i < depth; i++) {
            builder.append(']');
        }
        return builder.toString();
    }
}
