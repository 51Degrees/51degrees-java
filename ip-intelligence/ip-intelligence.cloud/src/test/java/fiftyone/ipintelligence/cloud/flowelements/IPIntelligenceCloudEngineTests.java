/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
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

package fiftyone.ipintelligence.cloud.flowelements;

import fiftyone.ipintelligence.cloud.data.IPIntelligenceDataCloud;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData.ProductMetaData;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData.PropertyMetaData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.IWeightedValue;
import fiftyone.pipeline.core.data.WeightedValue;
import fiftyone.pipeline.core.data.WktString;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.services.MissingPropertyService;
import org.json.JSONObject;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Offline unit tests for the IP Intelligence specific value handling in
 * {@link IPIntelligenceCloudEngine}: weighted-list parsing, IP address parsing
 * and the {@code "ip"} element data key. The cloud response is mocked so the
 * tests need neither a resource key nor network access.
 */
public class IPIntelligenceCloudEngineTests {

    protected static final ILoggerFactory loggerFactory =
        LoggerFactory.getILoggerFactory();

    @Test
    public void getElementDataKey_isIp() throws Exception {
        try (IPIntelligenceCloudEngine engine =
                 new IPIntelligenceCloudEngineBuilder(loggerFactory).build()) {
            assertEquals("ip", engine.getElementDataKey());
        }
    }

    /**
     * A property the cloud reports with a {@code Weighted...} type is parsed
     * into a list of {@link IWeightedValue}, preserving each value and its
     * raw weighting.
     */
    @Test
    public void weightedProperty_parsedAsWeightedValueList() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData(
                    "countrycodespopulation", "WeightedString", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine,
                "{ 'ip': { 'countrycodespopulation': [" +
                    "{ 'rawweighting': 59439, 'value': 'GB' }," +
                    "{ 'rawweighting': 6097, 'value': 'US' } ] } }");

            AspectPropertyValue<List<IWeightedValue<String>>> value =
                data.getCountryCodesPopulation();
            assertTrue(value.hasValue());
            List<IWeightedValue<String>> weighted = value.getValue();
            assertEquals(2, weighted.size());
            assertEquals("GB", weighted.get(0).getValue());
            assertEquals(59439, weighted.get(0).getRawWeighting());
            assertEquals("US", weighted.get(1).getValue());
            assertEquals(6097, weighted.get(1).getRawWeighting());
        }
    }

    /**
     * A weighted property reported as null carries through the cloud's
     * null reason rather than producing an empty list.
     */
    @Test
    public void weightedProperty_nullValue_usesNullReason() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData(
                    "countrycodespopulation", "WeightedString", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine,
                "{ 'ip': { 'countrycodespopulation': null," +
                    " 'countrycodespopulationnullreason': 'no value available' } }");

            AspectPropertyValue<List<IWeightedValue<String>>> value =
                data.getCountryCodesPopulation();
            assertFalse(value.hasValue());
            assertEquals("no value available", value.getNoValueMessage());
        }
    }

    /**
     * A property the cloud reports with the {@code IPAddress} type is parsed
     * into an {@link InetAddress}, so the typed getter returns the declared
     * type rather than a raw string.
     */
    @Test
    public void ipAddressProperty_parsedAsInetAddress() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("ip", "IPAddress", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine,
                "{ 'ip': { 'ip': '1.2.3.4' } }");

            AspectPropertyValue<InetAddress> value = data.getIp();
            assertTrue(value.hasValue());
            assertEquals(InetAddress.getByName("1.2.3.4"), value.getValue());
        }
    }

    /**
     * Text that isn't an IP address is no value, with a reason, whether or not
     * the metadata describes the property.
     */
    @Test
    public void ipAddressProperty_otherText_noValue() throws Exception {
        for (PropertyMetaData property : Arrays.asList(
                new PropertyMetaData("ip", "IPAddress", "cat", null),
                new PropertyMetaData("town", "String", "cat", null))) {
            try (IPIntelligenceCloudEngine engine = buildEngine(property)) {
                for (String text : new String[] {
                        "", "bad.example", "1.2.3.400" }) {
                    AspectPropertyValue<InetAddress> value = process(engine,
                        "{ 'ip': { 'ip': '" + text + "' } }").getIp();
                    assertFalse(text, value.hasValue());
                    assertEquals(
                        "Not an IP address: " + text,
                        value.getNoValueMessage());
                }
            }
        }
    }

    /**
     * A property the cloud reports with the {@code WktString} type (e.g.
     * {@code Areas}) is wrapped in a {@link WktString}. The cloud serializes it
     * as an object that holds the text under a {@code "value"} key, so this also
     * exercises that the text is extracted rather than the object stringified.
     */
    @Test
    public void wktStringProperty_parsedAsWktString() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("areas", "WktString", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine,
                "{ 'ip': { 'areas': { 'value': 'POLYGON((1 2,3 4,5 6,1 2))' } } }");

            AspectPropertyValue<WktString> value = data.getAreas();
            assertTrue(value.hasValue());
            assertEquals("POLYGON((1 2,3 4,5 6,1 2))", value.getValue().getValue());
        }
    }

    /**
     * A property the cloud reports with the {@code Single} type (the .NET
     * 32-bit float used for e.g. Latitude/Longitude) is parsed into a
     * {@link Float}, so the typed getter returns the declared type rather than
     * throwing on an unknown type.
     */
    @Test
    public void singleProperty_parsedAsFloat() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("latitude", "Single", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine,
                "{ 'ip': { 'latitude': 42.447 } }");

            AspectPropertyValue<Float> value = data.getLatitude();
            assertTrue(value.hasValue());
            assertEquals(42.447f, value.getValue(), 0.0001f);
        }
    }

    /**
     * Each value in the response is read, as the type its typed accessor
     * gives where there is one, and otherwise as the type of the value itself.
     */
    @Test
    public void values_areReadFromTheResponse() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine()) {
            assertTrue(engine.getProperties().isEmpty());

            IPIntelligenceDataCloud data = process(engine, "{ 'ip': { " +
                "'registeredname': 'Example', 'latitude': 42.5, " +
                "'longitude': 7.5, 'accuracyradiusmax': 12, 'asn': 64496, " +
                "'areas': { 'value': 'POINT(2 4)' }, 'ip': '1.2.3.4', " +
                "'mcc': [{ 'rawweighting': 65535, 'value': '310' }], " +
                "'town': null, 'townnullreason': 'no town', " +
                "'anothernumber': 1.5, 'anotherlist': ['a', 'b'] } }");

            assertEquals("Example", data.getRegisteredName().getValue());
            assertEquals(42.5f, data.getLatitude().getValue(), 0);
            assertEquals(7.5f, data.getLongitude().getValue(), 0);
            assertEquals(
                Integer.valueOf(12), data.getAccuracyRadiusMax().getValue());
            assertEquals("64496", data.getAsn().getValue());
            assertEquals("POINT(2 4)", data.getAreas().getValue().getValue());
            assertEquals(
                InetAddress.getByName("1.2.3.4"), data.getIp().getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, "310")),
                data.getMcc().getValue());
            assertFalse(data.getTown().hasValue());
            assertEquals("no town", data.getTown().getNoValueMessage());
            assertEquals(1.5, valueOf(data, "anothernumber"));
            assertEquals(Arrays.asList("a", "b"), valueOf(data, "anotherlist"));
        }
    }

    /**
     * A value that is not of its accessor's type is no value, with a reason
     * that names the property.
     */
    @Test
    public void valueOfAnotherType_hasNoValue()
        throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine()) {
            List<Method> accessors = new ArrayList<>();
            JSONObject ip = new JSONObject();
            for (Method method : IPIntelligenceDataCloud.class.getMethods()) {
                if (method.getParameterCount() == 0 &&
                    AspectPropertyValue.class.equals(method.getReturnType())) {
                    accessors.add(method);
                    ip.put(
                        method.getName().substring(3).toLowerCase(Locale.ROOT),
                        new JSONObject().put("a", 1));
                }
            }
            assertFalse(accessors.isEmpty());

            IPIntelligenceDataCloud data = process(
                engine, new JSONObject().put("ip", ip).toString());

            for (Method accessor : accessors) {
                AspectPropertyValue<?> value =
                    (AspectPropertyValue<?>) accessor.invoke(data);
                assertFalse(accessor.getName(), value.hasValue());
                assertTrue(
                    value.getNoValueMessage(),
                    value.getNoValueMessage().contains(
                        accessor.getName().substring(3)
                            .toLowerCase(Locale.ROOT)));
            }
        }
    }

    private static Object valueOf(IPIntelligenceDataCloud data, String name)
        throws Exception {
        return ((AspectPropertyValue<?>) data.get(name)).getValue();
    }

    private static Class<?>[] weighted(Class<?> valueType) {
        return new Class<?>[] {List.class, IWeightedValue.class, valueType};
    }

    /**
     * Each property is also exposed as a weighted value, one the cloud gives
     * no weighting as the only value, with all of it.
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/ip-intelligence-specification/data-model.md#user-facing-structure">Specification</a>
     */
    @Test
    public void anyProperty_givenAsWeightedValues() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("registeredname", "String", "cat", null),
                new PropertyMetaData("latitude", "Single", "cat", null),
                new PropertyMetaData("areas", "WktString", "cat", null),
                new PropertyMetaData("ip", "IPAddress", "cat", null),
                new PropertyMetaData("mcc", "WeightedInt32", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine, "{ 'ip': { " +
                "'registeredname': 'A', 'latitude': 42.5, " +
                "'areas': { 'value': 'POINT(2 4)' }, 'ip': '1.2.3.4', " +
                "'mcc': [{ 'rawweighting': 59439, 'value': '310' }," +
                "{ 'rawweighting': 6096, 'value': '311' }] } }");

            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, "A")),
                data.getValues(
                    "RegisteredName", weighted(String.class)).getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, 42.5f)),
                data.getValues("latitude", weighted(Float.class)).getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, 42.5)),
                data.getValues("latitude", weighted(Double.class)).getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, "POINT(2 4)")),
                data.getValues("areas", weighted(String.class)).getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, "1.2.3.4")),
                data.getValues("ip", weighted(String.class)).getValue());
            assertEquals(
                Arrays.asList(new WeightedValue<>(
                    65535, InetAddress.getByName("1.2.3.4"))),
                data.getValues("ip", weighted(InetAddress.class)).getValue());
            assertEquals(
                Arrays.asList(
                    new WeightedValue<>(59439, 310),
                    new WeightedValue<>(6096, 311)),
                data.getValues("mcc", weighted(Integer.class)).getValue());
        }
    }

    /**
     * A weighted read gives the reason, or the error, that a read gives, and
     * an error for a type the values can't be given as.
     */
    @Test
    public void weightedRead_withNoValueOrAnotherType() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("registeredname", "String", "cat", null),
                new PropertyMetaData("town", "String", "cat", null))) {

            IPIntelligenceDataCloud data = process(engine, "{ 'ip': { " +
                "'registeredname': 'example.com', 'town': null, " +
                "'townnullreason': 'no town' } }");

            AspectPropertyValue<List<?>> town =
                data.getValues("town", weighted(String.class));
            assertFalse(town.hasValue());
            assertEquals("no town", town.getNoValueMessage());
            for (Class<?> type : Arrays.asList(
                    Integer.class, Boolean.class, InetAddress.class,
                    Map.class)) {
                assertThrows(
                    type.getName(),
                    IllegalArgumentException.class,
                    () -> data.getValues("registeredname", weighted(type)));
            }
            assertThrows(
                IllegalArgumentException.class,
                () -> data.getValues(
                    "registeredname",
                    new Class<?>[] {List.class, String.class}));
        }
    }

    /**
     * A value is given as a type only where its text is one of that type, and
     * a list with no weightings only as a list.
     */
    @Test
    public void weightedRead_readsTheTextAsTheType() throws Exception {
        Map<String, Object> held = new HashMap<>();
        IPIntelligenceDataCloud data = new IPIntelligenceDataCloudInternal(
            loggerFactory.getLogger(
                IPIntelligenceDataCloud.class.getSimpleName()),
            mock(FlowData.class),
            mock(IPIntelligenceCloudEngine.class),
            mock(MissingPropertyService.class)) {
            @Override
            public Object get(String key) {
                return held.get(key);
            }
        };

        for (Object[] row : new Object[][] {
            {"TRUE", boolean.class, true},
            {"false", Boolean.class, false},
            {7, int.class, 7},
            {"7", double.class, 7.0},
            {"7.5", float.class, 7.5f},
            {new JavaScript("js"), String.class, "js"},
            {Arrays.asList("a", "b"), List.class, Arrays.asList("a", "b")},
            {"192.0.2.1", Inet4Address.class,
                InetAddress.getByName("192.0.2.1")},
            {"2001:db8::1", Inet6Address.class,
                InetAddress.getByName("2001:db8::1")},
        }) {
            held.put("p", row[0]);
            assertEquals(
                Arrays.asList(new WeightedValue<>(65535, row[2])),
                data.getValues("p", weighted((Class<?>) row[1])).getValue());
        }
        for (Object[] row : new Object[][] {
            {"1", Boolean.class},
            {7, Boolean.class},
            {Arrays.asList("a", "b"), String.class},
            {"bad.example", InetAddress.class},
            {"bad.de", InetAddress.class},
            {"1.2.3.400", InetAddress.class},
            {"1.2.3", InetAddress.class},
            {"1.2.3.4.", InetAddress.class},
            {"12345", InetAddress.class},
            {".:1", InetAddress.class},
            {"1:2", InetAddress.class},
            {"2001:db8::1", Inet4Address.class},
            {"192.0.2.1", Inet6Address.class},
        }) {
            held.put("p", row[0]);
            assertThrows(
                row[0] + " as " + row[1],
                IllegalArgumentException.class,
                () -> data.getValues("p", weighted((Class<?>) row[1])));
        }
        held.put("p", null);
        assertFalse(data.getValues("p", weighted(String.class)).hasValue());
    }

    /**
     * An IPv6 address is read from its text.
     */
    @Test
    public void weightedRead_givesAnIpv6Address() throws Exception {
        try (IPIntelligenceCloudEngine engine = buildEngine(
                new PropertyMetaData("range", "String", "cat", null))) {
            IPIntelligenceDataCloud data = process(
                engine, "{ 'ip': { 'range': '2001:db8::1' } }");
            assertEquals(
                Arrays.asList(new WeightedValue<>(
                    65535, InetAddress.getByName("2001:db8:0:0:0:0:0:1"))),
                data.getValues(
                    "range", weighted(InetAddress.class)).getValue());
        }
    }

    /**
     * Build an engine whose properties are loaded from a mocked cloud
     * {@code getPublicProperties()} response under the {@code "ip"} product,
     * exercising the real {@code loadAspectProperties}/{@code resolvePropertyType}
     * path.
     */
    private IPIntelligenceCloudEngine buildEngine(PropertyMetaData... properties)
        throws Exception {
        IPIntelligenceCloudEngine engine =
            new IPIntelligenceCloudEngineBuilder(loggerFactory).build();

        ProductMetaData product = new ProductMetaData();
        product.dataTier = "test";
        product.properties = Arrays.asList(properties);
        Map<String, ProductMetaData> publicProperties = new HashMap<>();
        publicProperties.put("ip", product);

        CloudRequestEngine requestEngine = mock(CloudRequestEngine.class);
        when(requestEngine.getPublicProperties()).thenReturn(publicProperties);

        Pipeline pipeline = mock(Pipeline.class);
        when(pipeline.getElement(CloudRequestEngine.class)).thenReturn(requestEngine);

        engine.addPipeline(pipeline);
        return engine;
    }

    /**
     * Run {@code processCloudEngine} against a cloud JSON response and return
     * the populated data instance.
     */
    private IPIntelligenceDataCloud process(
        IPIntelligenceCloudEngine engine,
        String json) {
        FlowData flowData = mock(FlowData.class);
        IPIntelligenceDataCloud data = new IPIntelligenceDataCloudInternal(
            loggerFactory.getLogger(
                IPIntelligenceDataCloud.class.getSimpleName()),
            flowData,
            engine,
            mock(MissingPropertyService.class));

        engine.processCloudEngine(flowData, data, json);
        return data;
    }
}
