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

package fiftyone.geolocation.flowelements;

import fiftyone.geolocation.core.Enums;
import fiftyone.geolocation.data.CloudGeoData;
import fiftyone.geolocation.data.CloudGeoDataDefault;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData.ProductMetaData;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData.PropertyMetaData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.engines.services.MissingPropertyServiceDefault;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.NoCloudResponse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A property the cloud response gives as null has no value, and its message
 * is the text under the property's name followed by nullreason, as the
 * Processing section of the cloud aspect engine specification says. A
 * property the response leaves out is missing, so reading it throws, as the
 * Missing Properties section of the properties specification says. The tests
 * read each property by name, from the map the JSON Builder reads, and from
 * the typed getter.
 */
public class GeoLocationCloudEngineNullValueTests {

    private static final String SUBURB_NULL_REASON =
        "No suburb was found at this location.";

    private static final String NULL_SUBURB_RESPONSE =
        "{ 'location': { " +
            "'suburb': null, " +
            "'suburbnullreason': '" + SUBURB_NULL_REASON + "', " +
            "'town': 'Reading' }, " +
        "'javascriptProperties': [] }";

    private static final String NULL_SUBURB_WITHOUT_REASON_RESPONSE =
        "{ 'location': { 'suburb': null, 'town': 'Reading' }, " +
        "'javascriptProperties': [] }";

    private static final String NO_SUBURB_RESPONSE =
        "{ 'location': { 'town': 'Reading' }, " +
        "'javascriptProperties': [] }";

    private final ILoggerFactory loggerFactory =
        LoggerFactory.getILoggerFactory();

    @Test
    public void NullValue_NoValueWithNullReason() throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine()) {
            CloudGeoData data = process(engine, NULL_SUBURB_RESPONSE);

            assertNoValue(SUBURB_NULL_REASON, data.get("Suburb"));
            assertNoValue(SUBURB_NULL_REASON, data.asKeyMap().get("Suburb"));
            assertNoValue(SUBURB_NULL_REASON, data.getSuburb());
        }
    }

    @Test
    public void Value_HasValue() throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine()) {
            CloudGeoData data = process(engine, NULL_SUBURB_RESPONSE);

            assertValue("Reading", data.get("Town"));
            assertValue("Reading", data.asKeyMap().get("Town"));
            assertValue("Reading", data.getTown());
        }
    }

    @Test
    public void NullValueWithoutReason_NoValueUnknown() throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine()) {
            CloudGeoData data = process(
                engine,
                NULL_SUBURB_WITHOUT_REASON_RESPONSE);

            assertNoValue("Unknown", data.get("Suburb"));
            assertNoValue("Unknown", data.asKeyMap().get("Suburb"));
            assertNoValue("Unknown", data.getSuburb());
        }
    }

    @Test
    public void NoEntry_PropertyIsMissing() throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine()) {
            CloudGeoData data = process(engine, NO_SUBURB_RESPONSE);

            assertFalse(data.asKeyMap().containsKey("Suburb"));
            assertMissing(() -> data.get("Suburb"));
            assertMissing(() -> data.getSuburb());
        }
    }

    /**
     * Each value in the response is read, as the type its typed getter gives
     * where there is one. A value that can't be given as that type is no
     * value, with a reason.
     */
    @Test
    public void Values_AreReadFromTheResponse()
        throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine(
            loggerFactory, Collections.emptyList())) {
            CloudGeoData data = process(
                engine,
                "{ 'location': { 'town': 'Reading', 'streetnumber': 12, " +
                    "'timezoneoffset': 60, 'javascript': 'run();', " +
                    "'suburb': null, " +
                    "'suburbnullreason': '" + SUBURB_NULL_REASON + "', " +
                    "'road': { 'a': 1 }, 'another': ['a', 'b'] } }");

            assertValue("Reading", data.getTown());
            assertValue("12", data.getStreetNumber());
            assertValue(60, data.getTimeZoneOffset());
            assertValue(new JavaScript("run();"), data.getJavaScript());
            assertNoValue(SUBURB_NULL_REASON, data.getSuburb());
            assertFalse(data.getRoad().hasValue());
            assertTrue(data.getRoad().getNoValueMessage().contains("road"));
            assertValue(Arrays.asList("a", "b"), data.get("another"));
        }
    }

    @Test
    public void SetNoValueReasons_ChangesNothing() throws Exception {
        try (GeoLocationCloudEngine engine = buildEngine()) {
            CloudGeoData data = process(engine, NULL_SUBURB_RESPONSE);
            Map<String, String> reasons = new HashMap<>();
            reasons.put("suburb", "Another reason");
            // Called by name, as the build treats the use of a deprecated
            // method as an error.
            CloudGeoData.class.getMethod("setNoValueReasons", Map.class)
                .invoke(data, reasons);

            assertNoValue(SUBURB_NULL_REASON, data.get("Suburb"));
            assertNoValue(SUBURB_NULL_REASON, data.getSuburb());
        }
    }

    /**
     * A failed cloud request leaves no response. The engine processes
     * nothing, throws nothing and logs one warning each time, as the Cloud
     * Request Engine's error says why.
     */
    @Test
    public void NoResponse_ProcessesNothing() throws Exception {
        Logger logger = mock(Logger.class);
        ILoggerFactory warnings = mock(ILoggerFactory.class);
        when(warnings.getLogger(anyString())).thenReturn(logger);
        try (GeoLocationCloudEngine engine = buildEngine(warnings)) {
            for (String response : new String[] { null, "" }) {
                CloudGeoData data = process(engine, response);

                assertFalse(data.asKeyMap().containsKey("Town"));
            }
        }
        verify(logger, times(2)).warn(String.format(
            NoCloudResponse, GeoLocationCloudEngine.class.getSimpleName()));
    }

    private static void assertMissing(Runnable read) {
        try {
            read.run();
            fail("Expected a PropertyMissingException");
        }
        catch (PropertyMissingException e) {
            // The property is not in the result, as expected.
        }
    }

    private static AspectPropertyValue<?> asAspectPropertyValue(Object value) {
        assertTrue(
            "Expected an AspectPropertyValue but found " +
                (value == null ? "null" : value.getClass().getName()),
            value instanceof AspectPropertyValue);
        return (AspectPropertyValue<?>) value;
    }

    private static void assertNoValue(String reason, Object value) {
        AspectPropertyValue<?> propertyValue = asAspectPropertyValue(value);
        assertFalse(
            "Expected no value but found " + propertyValue,
            propertyValue.hasValue());
        assertEquals(reason, propertyValue.getNoValueMessage());
    }

    private static void assertValue(Object expected, Object value)
        throws Exception {
        AspectPropertyValue<?> propertyValue = asAspectPropertyValue(value);
        assertTrue(
            "Expected a value but found none, because " +
                propertyValue.getNoValueMessage(),
            propertyValue.hasValue());
        assertEquals(expected, propertyValue.getValue());
    }

    /**
     * An engine whose Cloud Request Engine reports the Location product with
     * the Suburb and Town properties.
     */
    private GeoLocationCloudEngine buildEngine() throws Exception {
        return buildEngine(loggerFactory);
    }

    /**
     * The same engine, logging through the given factory.
     */
    private GeoLocationCloudEngine buildEngine(ILoggerFactory engineLoggers)
        throws Exception {
        return buildEngine(engineLoggers, Arrays.asList(
            new PropertyMetaData("Suburb", "String", "Location", null),
            new PropertyMetaData("Town", "String", "Location", null)));
    }

    private GeoLocationCloudEngine buildEngine(
        ILoggerFactory engineLoggers,
        List<PropertyMetaData> properties) throws Exception {
        GeoLocationCloudEngine engine =
            new GeoLocationCloudEngineBuilder(engineLoggers)
                .build(Enums.GeoLocationProvider.FiftyOneDegrees);

        ProductMetaData product = new ProductMetaData();
        product.dataTier = "test";
        product.properties = properties;
        Map<String, ProductMetaData> publicProperties = new HashMap<>();
        publicProperties.put("location", product);

        CloudRequestEngine requestEngine = mock(CloudRequestEngine.class);
        when(requestEngine.getPublicProperties()).thenReturn(publicProperties);

        Pipeline pipeline = mock(Pipeline.class);
        when(pipeline.getElement(CloudRequestEngine.class))
            .thenReturn(requestEngine);

        engine.addPipeline(pipeline);
        return engine;
    }

    /**
     * Process the given cloud response.
     */
    private CloudGeoData process(
        GeoLocationCloudEngine engine,
        String response) {
        CloudRequestData cloudData = mock(CloudRequestData.class);
        when(cloudData.getJsonResponse()).thenReturn(response);

        FlowData flowData = mock(FlowData.class);
        when(flowData.getFromElement(any(CloudRequestEngine.class)))
            .thenReturn(cloudData);

        CloudGeoData data = new CloudGeoDataDefault(
            loggerFactory.getLogger(CloudGeoData.class.getSimpleName()),
            flowData,
            engine,
            MissingPropertyServiceDefault.getInstance());
        engine.processEngine(flowData, data);
        return data;
    }
}
