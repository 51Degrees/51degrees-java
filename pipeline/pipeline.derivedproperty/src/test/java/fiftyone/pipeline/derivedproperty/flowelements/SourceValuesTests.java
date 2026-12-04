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

package fiftyone.pipeline.derivedproperty.flowelements;

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.IWeightedValue;
import fiftyone.pipeline.core.data.WeightedValue;
import fiftyone.pipeline.core.data.WktString;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.data.ProvidesValuesAsString;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How a source value is converted to the type a script infers, with the
 * Java types elements hold.
 * <p>
 * See <a href="https://github.com/51Degrees/derived-properties/blob/cc30638632050795d9acc80d5118a290ffaba085/docs/format-1.md#conversion">format
 * 1, conversion</a>.
 */
public class SourceValuesTests {

    private static Slot read(Object raw, ValueType type) {
        return SourceValues.readValue(
            raw, new SourceProperty("device.Value", type));
    }

    private static void assertAbsent(Object raw, ValueType type, String why) {
        Slot slot = read(raw, type);
        assertFalse(slot.isAvailable(), raw + " was read as " + type);
        assertEquals(why, slot.getReason());
    }

    @Test
    public void booleans() {
        assertTrue(read(true, ValueType.BOOL).getBool());
        assertTrue(read(" TRUE\t", ValueType.BOOL).getBool());
        assertFalse(read("False", ValueType.BOOL).getBool());
        assertEquals("True", read(true, ValueType.STRING).getString());
        assertEquals("False", read(false, ValueType.STRING).getString());
        for (Object raw : new Object[]{"N/A", "Unknown", "", "1", "yes", 1}) {
            assertFalse(read(raw, ValueType.BOOL).isAvailable(),
                raw + " became a boolean");
        }
        assertAbsent("yes", ValueType.BOOL,
            "held 'yes' which cannot be read as bool");
    }

    @Test
    public void wholeNumbersHaveTheRangeOfInt() {
        assertEquals(5, read(5, ValueType.INT).getInt());
        assertEquals(5, read(5L, ValueType.INT).getInt());
        assertEquals(5, read((short) 5, ValueType.INT).getInt());
        assertEquals(5, read((byte) 5, ValueType.INT).getInt());
        assertEquals(5, read(BigInteger.valueOf(5), ValueType.INT).getInt());
        assertEquals(12, read(" +12 ", ValueType.INT).getInt());
        assertEquals(2, read(2.0, ValueType.INT).getInt());
        assertEquals(Integer.MIN_VALUE,
            read((long) Integer.MIN_VALUE, ValueType.INT).getInt());
        assertAbsent(3000000000L, ValueType.INT,
            "held '3000000000' which cannot be read as int");
        assertAbsent("3000000000", ValueType.INT,
            "held '3000000000' which cannot be read as int");
        assertAbsent("99999999999999999999", ValueType.INT,
            "held '99999999999999999999' which cannot be read as int");
        assertAbsent(2.5, ValueType.INT,
            "held '2.5' which cannot be read as int");
        for (Object raw : new Object[]{"1.0", "Unknown", "", "1e3", "0x10"}) {
            assertFalse(read(raw, ValueType.INT).isAvailable(),
                raw + " became an int");
        }
    }

    @Test
    public void doubles() {
        assertEquals(1.5, read(1.5f, ValueType.DOUBLE).getDouble());
        assertEquals(3000000000.0,
            read(3000000000L, ValueType.DOUBLE).getDouble());
        assertEquals(1000, read("1e3", ValueType.DOUBLE).getDouble());
        assertEquals(0.5, read(".5", ValueType.DOUBLE).getDouble());
        assertEquals(5, read("5.", ValueType.DOUBLE).getDouble());
        assertEquals(-2.5, read(" -2.5E0 ", ValueType.DOUBLE).getDouble());
        for (Object raw : new Object[]{"Unknown", "", "1e400", "NaN",
            "Infinity", "0x10", "1,5", Double.NaN,
            Double.POSITIVE_INFINITY}) {
            assertFalse(read(raw, ValueType.DOUBLE).isAvailable(),
                raw + " became a double");
        }
    }

    @Test
    public void strings() {
        assertEquals(" as written ",
            read(" as written ", ValueType.STRING).getString());
        assertEquals("8", read(8, ValueType.STRING).getString());
        assertEquals("8", read(8.0, ValueType.STRING).getString());
        assertEquals("8.5", read(8.5, ValueType.STRING).getString());
        assertEquals("1e+21", read(1e21, ValueType.STRING).getString());
        assertEquals("POINT (1 2)",
            read(new WktString("POINT (1 2)"), ValueType.STRING).getString());
    }

    @Test
    public void aValueWithNoValueCarriesItsMessage() {
        AspectPropertyValueDefault<Boolean> noValue =
            new AspectPropertyValueDefault<>();
        noValue.setNoValueMessage("The JavaScript has not run yet.");
        assertAbsent(noValue, ValueType.BOOL, "element 'device' has no " +
            "value for 'Value': The JavaScript has not run yet.");
        noValue.setNoValueMessage("");
        assertAbsent(noValue, ValueType.BOOL, "element 'device' has no " +
            "value for 'Value': property not present on this request");
        assertTrue(read(new AspectPropertyValueDefault<>("True"),
            ValueType.BOOL).getBool());
    }

    @Test
    public void aWeightedListGivesTheHeaviestValue() {
        List<IWeightedValue<Integer>> weighted =
            Arrays.<IWeightedValue<Integer>>asList(
                new WeightedValue<>(100, 2),
                new WeightedValue<>(900, 9),
                new WeightedValue<>(900, 7));
        assertEquals(9, read(weighted, ValueType.INT).getInt());
        assertEquals(9, read(new AspectPropertyValueDefault<>(weighted),
            ValueType.INT).getInt());
        assertEquals(4, read(new WeightedValue<>(1, 4), ValueType.INT)
            .getInt());
        assertAbsent(Arrays.asList("a", "b"), ValueType.STRING,
            "held a list where a single value is needed");
        assertAbsent(Collections.emptyList(), ValueType.STRING,
            "held a list where a single value is needed");
    }

    @Test
    public void aMissingPropertyIsNotPresent() {
        Slot slot = SourceValues.read(null,
            new SourceProperty("Device.Value", ValueType.BOOL));
        assertFalse(slot.isAvailable());
        assertEquals("element 'Device' has no value for 'Value': property " +
            "not present on this request", slot.getReason());
    }

    @Test
    public void numbersPrintAsJavaScriptPrintsThem() {
        assertEquals("0", JsText.number(-0.0));
        assertEquals("1", JsText.number(1.0));
        assertEquals("0.1", JsText.number(0.1));
        assertEquals("123456789012345680000",
            JsText.number(1.2345678901234568E20));
        assertEquals("1e+21", JsText.number(1e21));
        assertEquals("1.5e-7", JsText.number(1.5e-7));
        assertEquals("0.000001", JsText.number(1e-6));
        assertEquals("-2.5", JsText.number(-2.5));
        assertEquals("NaN", JsText.number(Double.NaN));
        assertEquals("-Infinity", JsText.number(Double.NEGATIVE_INFINITY));
    }

    @Test
    public void stringsQuoteAsJsonStringifyQuotesThem() {
        assertEquals("\"a\\\"b\\\\c\\n\\u0001\u00e9\"",
            JsText.quote("a\"b\\c\n\u0001\u00e9"));
        assertEquals("\"\\ud800\"", JsText.quote("\ud800"));
        assertEquals("\"\ud83d\ude00\"", JsText.quote("\ud83d\ude00"));
    }

    /** Element Data holding typed values only. */
    private static class Typed implements ElementData {
        private final Map<String, Object> typed = new HashMap<>();

        @Override
        public Object get(String key) {
            return typed.get(key);
        }

        @Override
        public void put(String key, Object value) {
            typed.put(key, value);
        }

        @Override
        public void populateFromMap(Map<String, Object> values) {
            typed.putAll(values);
        }

        @Override
        public Map<String, Object> asKeyMap() {
            return typed;
        }

        @Override
        public Pipeline getPipeline() {
            return null;
        }

        @Override
        public void setPipeline(Pipeline pipeline) {
        }
    }

    /**
     * Element Data that can also give the string each value was stored
     * as, as the on-premise engines can.
     */
    private static final class StoredStrings extends Typed
        implements ProvidesValuesAsString {
        private final Map<String, String> stored = new HashMap<>();
        private boolean typedFails = false;

        @Override
        public Object get(String key) {
            if (typedFails) {
                throw new IllegalStateException("the typed accessor failed");
            }
            return super.get(key);
        }

        @Override
        public AspectPropertyValue<String> getStoredValueAsString(
            String propertyName) {
            String value = stored.get(propertyName);
            if (value == null) {
                AspectPropertyValue<String> none =
                    new AspectPropertyValueDefault<>();
                none.setNoValueMessage("nothing was stored");
                return none;
            }
            return new AspectPropertyValueDefault<>(value);
        }
    }

    /**
     * A property the 51Degrees JavaScript has not yet measured is stored
     * as Unknown, and its typed value reads False. A script comparing the
     * property with text reads the stored string, so it can see Unknown,
     * and a script comparing it with a boolean reads the stored string
     * too, which cannot be read as a boolean, so the property has no
     * value.
     */
    @Test
    public void storedStringIsReadWhereTheScriptComparesText() {
        StoredStrings data = new StoredStrings();
        data.put("IsVisible", new AspectPropertyValueDefault<>(false));
        data.stored.put("IsVisible", "Unknown");
        assertEquals("Unknown", SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.STRING))
            .getString());
        Slot asBoolean = SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.BOOL));
        assertFalse(asBoolean.isAvailable());
        assertEquals("held 'Unknown' which cannot be read as bool",
            asBoolean.getReason());
    }

    /**
     * A stored True or False is the value a boolean comparison reads,
     * whatever the typed value says.
     */
    @Test
    public void storedStringIsReadWhereTheScriptComparesABoolean() {
        StoredStrings data = new StoredStrings();
        data.put("IsVisible", new AspectPropertyValueDefault<>(false));
        data.stored.put("IsVisible", "True");
        assertTrue(SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.BOOL))
            .getBool());
        data.put("IsVisible", new AspectPropertyValueDefault<>(true));
        data.stored.put("IsVisible", "False");
        assertFalse(SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.BOOL))
            .getBool());
    }

    /**
     * A number is read through the typed accessor, so a release date
     * stored as N/A reaches the script as the 0 the accessor gives.
     */
    @Test
    public void typedValueIsReadWhereTheScriptComparesANumber() {
        StoredStrings data = new StoredStrings();
        data.put("BrowserReleaseYear", new AspectPropertyValueDefault<>(0));
        data.stored.put("BrowserReleaseYear", "N/A");
        assertEquals(0L, SourceValues.read(data,
            new SourceProperty("device.BrowserReleaseYear", ValueType.INT))
            .getInt());
    }

    /**
     * The on-premise IP Intelligence engine stores a value with weights as
     * value:weight pairs separated by |. That text is read through the
     * typed accessor, which gives the weighted list, so the value with the
     * highest weight is read, for a boolean and for text alike.
     */
    @Test
    public void storedWeightedListIsReadAsTheHeaviestValue() {
        StoredStrings data = new StoredStrings();
        data.put("IsEu", Arrays.<IWeightedValue<Boolean>>asList(
            new WeightedValue<>(4, false),
            new WeightedValue<>(6, true)));
        data.stored.put("IsEu", "True:0.6|False:0.4");
        assertTrue(SourceValues.read(data,
            new SourceProperty("ip.IsEu", ValueType.BOOL)).getBool());
        data.put("CountryCode", Arrays.<IWeightedValue<String>>asList(
            new WeightedValue<>(7, "gb"),
            new WeightedValue<>(3, "ie")));
        data.stored.put("CountryCode", "gb:0.7|ie:0.3");
        assertEquals("gb", SourceValues.read(data,
            new SourceProperty("ip.CountryCode", ValueType.STRING))
            .getString());
        data.stored.put("CountryCode", "gb");
        assertEquals("gb", SourceValues.read(data,
            new SourceProperty("ip.CountryCode", ValueType.STRING))
            .getString());
    }

    /**
     * Text that looks like a weighted list, such as an IPv6 address, is
     * read as the stored text where the typed accessor gives something
     * other than weighted values. A weight written with an exponent is
     * still read as a weight.
     */
    @Test
    public void storedTextLikeAWeightedListIsReadAsText() throws Exception {
        StoredStrings data = new StoredStrings();
        data.put("IpRangeStart", new AspectPropertyValueDefault<>(
            InetAddress.getByName("2001:db8::1")));
        data.stored.put("IpRangeStart", "2001:db8::1");
        assertEquals("2001:db8::1", SourceValues.read(data,
            new SourceProperty("ip.IpRangeStart", ValueType.STRING))
            .getString());
        data.put("CountryCode", Arrays.<IWeightedValue<String>>asList(
            new WeightedValue<>(65532, "gb"),
            new WeightedValue<>(3, "ie")));
        data.stored.put("CountryCode", "gb:0.99995|ie:4.6e-05");
        assertEquals("gb", SourceValues.read(data,
            new SourceProperty("ip.CountryCode", ValueType.STRING))
            .getString());
    }

    /**
     * Stored weighted text whose typed accessor gives no value, nothing, null
     * or an empty list, or fails, has no value rather than giving the whole
     * list as text.
     */
    @Test
    public void storedWeightedTextWithNoTypedValueHasNoValue() {
        StoredStrings data = new StoredStrings();
        AspectPropertyValue<List<IWeightedValue<String>>> none =
            new AspectPropertyValueDefault<>();
        none.setNoValueMessage("no weights");
        data.put("CountryCode", none);
        data.stored.put("CountryCode", "gb:0.99995|ie:4.6e-05");
        data.stored.put("CountryName", "United Kingdom:1");
        Slot noValue = SourceValues.read(data,
            new SourceProperty("ip.CountryCode", ValueType.STRING));
        assertFalse(noValue.isAvailable());
        assertTrue(noValue.getReason().endsWith("no weights"),
            noValue.getReason());
        assertFalse(SourceValues.read(data,
            new SourceProperty("ip.CountryName", ValueType.STRING))
            .isAvailable());
        data.put("Region", new AspectPropertyValueDefault<>(
            Collections.<IWeightedValue<String>>emptyList()));
        data.stored.put("Region", "Reading:1");
        assertFalse(SourceValues.read(data,
            new SourceProperty("ip.Region", ValueType.STRING))
            .isAvailable());
        data.put("Town", new AspectPropertyValueDefault<>(null));
        data.stored.put("Town", "Reading:1");
        assertFalse(SourceValues.read(data,
            new SourceProperty("ip.Town", ValueType.STRING))
            .isAvailable());
        data.typedFails = true;
        assertFalse(SourceValues.read(data,
            new SourceProperty("ip.CountryCode", ValueType.STRING))
            .isAvailable());
    }

    @Test
    public void storedStringWithNoValueGivesItsMessage() {
        StoredStrings data = new StoredStrings();
        data.put("IsVisible", new AspectPropertyValueDefault<>(true));
        Slot slot = SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.STRING));
        assertFalse(slot.isAvailable());
        assertEquals("element 'device' has no value for 'IsVisible': " +
            "nothing was stored", slot.getReason());
    }

    @Test
    public void typedValueIsReadWhereNoStringIsStored() {
        ElementData data = new Typed();
        data.put("IsVisible", new AspectPropertyValueDefault<>(true));
        assertEquals("True", SourceValues.read(data,
            new SourceProperty("device.IsVisible", ValueType.STRING))
            .getString());
    }
}
