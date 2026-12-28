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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.services.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * The credentials a Cloud Request Engine accepts, what it sends for each
 * and that a license key stays out of URLs, logs and messages.
 */
public class CloudRequestEngineLicenseKeyTests {

    private static final String BASE = "https://cloud.example/api/v4/";
    private static final String LICENSE_KEY = "abcdefghijkl1234";
    private static final String RESOURCE_KEY = "resourcekey";
    private static final List<String> PROPERTY_LIST =
        Arrays.asList("device.ismobile", "device.iscrawler");

    /** A request the engine made. */
    private static class Call {
        final String method;
        final URL url;
        final String body;

        Call(String method, URL url, String body) {
            this.method = method;
            this.url = url;
            this.body = body;
        }
    }

    /** Records every request and answers from fixed responses. */
    private static class FakeCloud implements HttpClient {
        // Discovery makes its two requests at once, so connections and
        // calls are recorded from two threads.
        final List<Call> calls =
            Collections.synchronizedList(new ArrayList<>());
        String dataResponse = "{\"device\":{\"ismobile\":true," +
            "\"iscrawler\":false}}";
        int dataStatus = 200;
        String propertiesResponse =
            "{\"Products\":{\"device\":{\"DataTier\":\"t\",\"Properties\":" +
            "[{\"Name\":\"IsMobile\",\"Type\":\"Boolean\"," +
            "\"Category\":\"Device\"}]}}}";
        String evidenceKeysResponse = "[\"query.User-Agent\"]";
        private final Map<HttpURLConnection, URL> urls =
            new ConcurrentHashMap<>();

        @Override
        public HttpURLConnection connect(URL url) {
            HttpURLConnection connection = mock(HttpURLConnection.class);
            try {
                when(connection.getURL()).thenReturn(url);
                when(connection.getResponseCode()).thenReturn(
                    url.getPath().endsWith("json") ? dataStatus : 200);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            when(connection.getHeaderFields()).thenReturn(
                Collections.emptyMap());
            urls.put(connection, url);
            return connection;
        }

        @Override
        public String postData(
            HttpURLConnection connection,
            Map<String, String> headers,
            byte[] data) {
            URL url = urls.get(connection);
            calls.add(new Call(
                "POST",
                url,
                data == null ? "" :
                    new String(data, StandardCharsets.UTF_8)));
            return answer(url);
        }

        @Override
        public String getResponseString(HttpURLConnection connection) {
            return getResponseString(connection, null);
        }

        @Override
        public String getResponseString(
            HttpURLConnection connection,
            Map<String, String> headers) {
            URL url = urls.get(connection);
            calls.add(new Call("GET", url, ""));
            return answer(url);
        }

        private String answer(URL url) {
            if (url.getPath().endsWith("accessibleproperties")) {
                return propertiesResponse;
            }
            if (url.getPath().endsWith("evidencekeys")) {
                return evidenceKeysResponse;
            }
            return dataResponse;
        }

        List<Call> callsTo(String pathEnd) {
            List<Call> found = new ArrayList<>();
            for (Call call : calls) {
                if (call.url.getPath().endsWith(pathEnd)) {
                    found.add(call);
                }
            }
            return found;
        }
    }

    private FakeCloud cloud;
    private Logger logger;
    private ILoggerFactory loggerFactory;

    @BeforeEach
    public void setUp() {
        cloud = new FakeCloud();
        logger = mock(Logger.class);
        loggerFactory = mock(ILoggerFactory.class);
        when(loggerFactory.getLogger(anyString())).thenReturn(logger);
    }

    private CloudRequestEngineBuilder builder() {
        return new CloudRequestEngineBuilder(loggerFactory, cloud);
    }

    /**
     * Build with the test endpoint set last, as the default endpoint is when
     * no endpoint is set, so the data endpoint's route reflects the keys.
     */
    private CloudRequestEngine build(CloudRequestEngineBuilder builder)
        throws Exception {
        return builder.setEndpoint(BASE).build();
    }

    private String process(CloudRequestEngine engine) throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.User-Agent", "iPhone");
            data.process();
            StringBuilder errors = new StringBuilder();
            for (FlowError error : data.getErrors()) {
                for (Throwable t = error.getThrowable(); t != null;
                     t = t.getCause()) {
                    errors.append(t).append('\n');
                }
            }
            // The response is a lazy property, so once processing has
            // finished its error reaches only the reader.
            try {
                data.getFromElement(engine).getJsonResponse();
            } catch (RuntimeException e) {
                for (Throwable t = e; t != null; t = t.getCause()) {
                    errors.append(t).append('\n');
                }
            }
            return errors.toString();
        }
    }

    private static Map<String, String> form(String body)
        throws UnsupportedEncodingException {
        Map<String, String> fields = new HashMap<>();
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            String[] parts = pair.split("=", 2);
            fields.put(
                URLDecoder.decode(parts[0], "UTF-8"),
                URLDecoder.decode(parts.length > 1 ? parts[1] : "", "UTF-8"));
        }
        return fields;
    }

    private Map<String, String> dataRequest(String pathEnd)
        throws UnsupportedEncodingException {
        List<Call> posts = cloud.callsTo(pathEnd);
        assertEquals(1, posts.size());
        assertEquals("POST", posts.get(0).method);
        return form(posts.get(0).body);
    }

    private void assertRefused(
        CloudRequestEngineBuilder builder,
        String... expectedInMessage) {
        int sent = cloud.calls.size();
        PipelineConfigurationException e = assertThrows(
            PipelineConfigurationException.class,
            () -> build(builder));
        for (String expected : expectedInMessage) {
            assertTrue(
                e.getMessage().contains(expected),
                "Message should contain '" + expected + "' but was: " +
                    e.getMessage());
        }
        assertEquals(sent, cloud.calls.size(), "A refused build sends nothing.");
    }

    // The rows of the specification's table of accepted combinations.

    @Test
    public void Build_ResourceKeyOnly_Accepted() throws Exception {
        assertNotNull(build(builder().setResourceKey(RESOURCE_KEY)));
    }

    @Test
    public void Build_ResourceKeyAndLicenseKey_Accepted() throws Exception {
        assertNotNull(build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(LICENSE_KEY)));
    }

    @Test
    public void Build_AllThree_Accepted() throws Exception {
        assertNotNull(build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(PROPERTY_LIST)));
    }

    @Test
    public void Build_LicenseKeyAndProperties_Accepted() throws Exception {
        assertNotNull(build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(PROPERTY_LIST)));
    }

    @Test
    public void Build_LicenseKeyWithoutProperties_Refused() {
        assertRefused(
            builder().setLicenseKey(LICENSE_KEY),
            "answers 400",
            "setRequestedProperties");
    }

    @Test
    public void Build_ResourceKeyWithProperties_Accepted() throws Exception {
        assertNotNull(build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setRequestedProperties("device.hardwarevendor")));
    }

    @Test
    public void Build_NoCredential_Refused() {
        assertRefused(builder(), "401", "resource key");
        assertRefused(builder().setRequestedProperties(PROPERTY_LIST), "401");
    }

    @Test
    public void Build_BlankValuesCountAsAbsent() throws Exception {
        assertRefused(
            builder().setResourceKey("  ").setLicenseKey("\n"),
            "401");
        assertRefused(
            builder()
                .setLicenseKey(LICENSE_KEY)
                .setRequestedProperties(Arrays.asList(" ", "")),
            "answers 400");
        assertNotNull(build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(" ")
            .setRequestedProperties(" ")));
    }

    @Test
    public void Build_RefusalsDoNotContainTheLicenseKey() {
        PipelineConfigurationException e = assertThrows(
            PipelineConfigurationException.class,
            () -> build(builder().setLicenseKey(LICENSE_KEY)));
        assertFalse(e.getMessage().contains(LICENSE_KEY));
    }

    // Requests.

    @Test
    public void Process_LicenseKeyAlone_SendsLicenseAndValues()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY + "\n")
            .setRequestedProperties(
                Arrays.asList(" Device.IsMobile", "device.iscrawler ")));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest("/api/v4/json");
        assertEquals(LICENSE_KEY, fields.get("license"));
        assertEquals("Device.IsMobile,device.iscrawler", fields.get("values"));
        assertFalse(fields.containsKey("resource"));
        assertFalse(fields.containsKey("licence"));
        assertEquals("iPhone", fields.get("User-Agent"));
    }

    @Test
    public void Process_ResourceKey_SendsResourceOnly() throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest(RESOURCE_KEY + ".json");
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertFalse(fields.containsKey("license"));
        assertFalse(fields.containsKey("values"));
    }

    @Test
    public void Process_ResourceKeyAndLicenseKey_SendsBoth()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(LICENSE_KEY));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest(RESOURCE_KEY + ".json");
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertEquals(LICENSE_KEY, fields.get("license"));
        assertFalse(fields.containsKey("values"));
    }

    @Test
    public void Process_ResourceKeyAndProperties_SendsResourceAndValues()
        throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true," +
            "\"hardwarevendor\":null," +
            "\"hardwarevendornullreason\":\"Paid feature\"}}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setRequestedProperties("Device.HardwareVendor"));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest(RESOURCE_KEY + ".json");
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertEquals("Device.HardwareVendor", fields.get("values"));
        assertFalse(fields.containsKey("license"));
        verify(logger, never()).warn(anyString());
    }

    @Test
    public void Process_AllThree_SendsResourceLicenseAndValues()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties("IP.RegisteredName"));
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}," +
            "\"ip\":{\"registeredname\":\"Example\"}}";

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest(RESOURCE_KEY + ".json");
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertEquals(LICENSE_KEY, fields.get("license"));
        assertEquals("IP.RegisteredName", fields.get("values"));
        for (Call call : cloud.calls) {
            assertFalse(call.url.toString().contains(LICENSE_KEY));
        }
    }

    @Test
    public void Process_RequestedPropertiesAsText_Sent() throws Exception {
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties("Device.IsMobile, device.iscrawler ,"));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest("/api/v4/json");
        assertEquals("Device.IsMobile,device.iscrawler", fields.get("values"));
    }

    /**
     * Properties set with setProperty or setProperties are not sent, as
     * before, so a configuration that lists them keeps the answer it had. A
     * license key with only those properties is refused.
     */
    @Test
    public void Process_SetProperties_NotSent() throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setProperties(Arrays.asList("IsMobile", "DeviceId")));

        assertEquals("", process(engine));

        Map<String, String> fields = dataRequest(RESOURCE_KEY + ".json");
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertFalse(fields.containsKey("values"));
        verify(logger, never()).warn(anyString());

        assertRefused(
            builder()
                .setLicenseKey(LICENSE_KEY)
                .setProperty("device.ismobile"),
            "answers 400");
    }

    // Discovery.

    @Test
    public void Discovery_LicenseKeyAlone_PostsCredentialsInTheBody()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(PROPERTY_LIST));

        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            engine.getPublicProperties();
        assertTrue(products.containsKey("device"));
        assertNotNull(engine.getEvidenceKeyFilter());

        List<Call> properties = cloud.callsTo("accessibleproperties");
        assertEquals(1, properties.size());
        assertEquals("POST", properties.get(0).method);
        assertNull(properties.get(0).url.getQuery());
        assertFalse(properties.get(0).url.toString().contains(LICENSE_KEY));
        Map<String, String> fields = form(properties.get(0).body);
        assertEquals(LICENSE_KEY, fields.get("license"));
        assertFalse(fields.containsKey("resource"));

        List<Call> evidence = cloud.callsTo("evidencekeys");
        assertEquals(1, evidence.size());
        assertEquals("GET", evidence.get(0).method);
        assertNull(evidence.get(0).url.getQuery());
    }

    /**
     * The property metadata is the accessibleproperties answer, never one
     * made from the requested properties. A requested name the answer does
     * not list has none, a product the answer lists but no name requested
     * is kept, and each type is the answer's.
     */
    @Test
    public void Discovery_LicenseKeyAlone_MetadataIsTheAnswerNotTheRequest()
        throws Exception {
        cloud.propertiesResponse =
            "{\"Products\":{" +
            "\"device\":{\"DataTier\":\"t\",\"Properties\":" +
            "[{\"Name\":\"IsMobile\",\"Type\":\"Boolean\"," +
            "\"Category\":\"Device\"}]}," +
            "\"location\":{\"DataTier\":\"t\",\"Properties\":" +
            "[{\"Name\":\"Town\",\"Type\":\"String\"," +
            "\"Category\":\"Location\"}]}}}";
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(Arrays.asList(
                "device.ismobile",
                "device.iscrawler",
                "device.hardwarevendor")));

        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            engine.getPublicProperties();
        assertEquals(
            new TreeSet<>(Arrays.asList("device", "location")),
            new TreeSet<>(products.keySet()));
        List<AccessiblePropertyMetaData.PropertyMetaData> device =
            products.get("device").properties;
        assertEquals(1, device.size());
        assertEquals("IsMobile", device.get(0).name);
        assertEquals(boolean.class, device.get(0).getPropertyType());
        List<AccessiblePropertyMetaData.PropertyMetaData> location =
            products.get("location").properties;
        assertEquals(1, location.size());
        assertEquals("Town", location.get(0).name);
    }

    @Test
    public void Discovery_ResourceKeyAndProperties_GetsWithTheKeyInTheQuery()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setRequestedProperties("device.hardwarevendor"));

        engine.getPublicProperties();

        List<Call> properties = cloud.callsTo("accessibleproperties");
        assertEquals(1, properties.size());
        assertEquals("GET", properties.get(0).method);
        assertEquals(
            "Resource=" + RESOURCE_KEY,
            properties.get(0).url.getQuery());
    }

    @Test
    public void Discovery_BothKeys_PostsBothInTheBody() throws Exception {
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(LICENSE_KEY));

        engine.getPublicProperties();

        Call call = cloud.callsTo("accessibleproperties").get(0);
        assertEquals("POST", call.method);
        assertNull(call.url.getQuery());
        Map<String, String> fields = form(call.body);
        assertEquals(RESOURCE_KEY, fields.get("resource"));
        assertEquals(LICENSE_KEY, fields.get("license"));
    }

    // Keys in URLs, logs and messages.

    @Test
    public void Process_FailedRequest_LicenseKeyInNoUrlLogOrMessage()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(Arrays.asList(
                "device.ismobile", "device.other")));
        assertEquals("", process(engine));

        cloud.dataStatus = 500;
        cloud.dataResponse = "{\"status\":\"failure\"}";
        String errors = process(engine);

        assertTrue(errors.contains("500"), errors);
        assertFalse(errors.contains(LICENSE_KEY), errors);
        for (Call call : cloud.calls) {
            assertFalse(call.url.toString().contains(LICENSE_KEY));
        }
        assertFalse(mockingDetails(logger).getInvocations().isEmpty());
        mockingDetails(logger).getInvocations().forEach(i ->
            assertFalse(
                Arrays.deepToString(i.getArguments()).contains(LICENSE_KEY),
                i.toString()));
    }

    // Properties the service did not return.

    @Test
    public void Process_PropertyDropped_ReportedOnceAndRequestSucceeds()
        throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}}";
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(
                Arrays.asList("Device.IsMobile", "Device.IsCrawler")));

        assertEquals("", process(engine));
        assertEquals("", process(engine));

        verify(logger, times(1)).warn(argThat(
            (String m) -> m.contains("Device.IsCrawler") &&
                m.contains("not covered by the keys") &&
                !m.contains("Device.IsMobile")));
        verify(logger, times(1)).warn(anyString());
    }

    /**
     * With a resource key, requested properties and no license key, a
     * property no licence grants is answered as null, so a name the
     * answer leaves out is not a property. The report says so, and names
     * no license key, because none was given.
     */
    @Test
    public void Process_ResourceKeyNameNotAnswered_ReportedAsNotAProperty()
        throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setRequestedProperties(
                Arrays.asList("Device.IsMobile", "device.notaproperty")));

        assertEquals("", process(engine));
        assertEquals("", process(engine));

        verify(logger, times(1)).warn(argThat(
            (String m) -> m.contains("device.notaproperty") &&
                m.contains("not properties") &&
                !m.contains("license") &&
                !m.contains("not covered")));
        verify(logger, times(1)).warn(anyString());
    }

    /**
     * A name given twice in different letter cases is sent once, as it
     * was first given, because the cloud service reads property names
     * without regard to case.
     */
    @Test
    public void Process_NameGivenTwice_SentOnceAsFirstGiven()
        throws Exception {
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(Arrays.asList(
                "Device.IsMobile", "device.ismobile", "device.iscrawler")));

        assertEquals("", process(engine));

        assertEquals("Device.IsMobile,device.iscrawler",
            dataRequest("/api/v4/json").get("values"));
    }

    /**
     * A null list of requested properties is refused with the name of
     * the parameter, as .NET refuses it, rather than failing inside the
     * list.
     */
    @Test
    public void SetRequestedProperties_Null_Refused() {
        IllegalArgumentException list = assertThrows(
            IllegalArgumentException.class,
            () -> builder().setRequestedProperties((List<String>) null));
        assertTrue(list.getMessage().contains("properties"));
        IllegalArgumentException text = assertThrows(
            IllegalArgumentException.class,
            () -> builder().setRequestedProperties((String) null));
        assertTrue(text.getMessage().contains("properties"));
    }

    @Test
    public void Process_PropertyPresentButNull_CountsAsAnswered()
        throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true," +
            "\"iscrawler\":null,\"iscrawlernullreason\":\"No data\"}}";
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(PROPERTY_LIST));

        assertEquals("", process(engine));

        verify(logger, never()).warn(anyString());
    }

    @Test
    public void Process_ResourceKey_NothingToCompare() throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY));

        assertEquals("", process(engine));

        verify(logger, never()).warn(anyString());
    }

    // The warnings array of the response, which the specification's HTTP
    // requests section says is logged as warnings, as the errors array is
    // thrown.

    @Test
    public void Process_Warnings_EachLoggedAsAWarning() throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}," +
            "\"warnings\":[\"First warning\",\"Second warning\"]}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY));

        assertEquals("", process(engine));

        verify(logger, times(1)).warn("First warning");
        verify(logger, times(1)).warn("Second warning");
    }

    @Test
    public void Process_WarningNamingTheLicenseKey_LoggedMasked()
        throws Exception {
        String warning = "License key " + LICENSE_KEY + " expires soon";
        cloud.dataResponse = "{\"device\":{\"ismobile\":true," +
            "\"iscrawler\":false},\"warnings\":[\"" + warning + "\"]}";
        CloudRequestEngine engine = build(builder()
            .setLicenseKey(LICENSE_KEY)
            .setRequestedProperties(PROPERTY_LIST));

        assertEquals("", process(engine));

        verify(logger, times(1)).warn(argThat((String m) ->
            m.startsWith("License key ") && m.endsWith(" expires soon")));
        verify(logger, never()).warn(argThat((String m) ->
            m.contains(LICENSE_KEY)));
    }

    @Test
    public void Process_NoWarnings_NothingLogged() throws Exception {
        cloud.dataResponse = "{\"device\":{\"ismobile\":true}," +
            "\"warnings\":[]}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY));

        assertEquals("", process(engine));

        verify(logger, never()).warn(anyString());
    }

    // The License Key in an answer.

    /** A made-up key with a symbol that a URL and JSON escape. */
    private static final String SYMBOL_KEY = "SECRET+KEY123";

    private CloudRequestEngine buildWithKey(String licenseKey)
        throws Exception {
        return build(builder()
            .setLicenseKey(licenseKey)
            .setRequestedProperties("device.ismobile"));
    }

    /** The JSON response the engine stores for the answer given. */
    private String stored(String licenseKey, String answer)
        throws Exception {
        cloud.dataResponse = answer;
        CloudRequestEngine engine = buildWithKey(licenseKey);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            return data.getFromElement(engine).getJsonResponse();
        }
    }

    /**
     * A key the answer repeats, in any letter case and however it is
     * escaped, is in no value and no reason another engine reads.
     */
    @Test
    public void Process_AnswerRepeatsTheKey_HiddenInValueAndReason()
        throws Exception {
        for (String sent : new String[] {
                "SECRET+KEY123",
                "secret+key123",
                "SECRET\\u002BKEY123",
                "SECRET\\u002bKEY123",
                "SECRET%2BKEY123",
                "secret%2bkey123" }) {
            cloud.propertiesResponse =
                "{\"Products\":{\"device\":{\"DataTier\":\"t\"," +
                "\"Properties\":[{\"Name\":\"IsMobile\"," +
                "\"Type\":\"Boolean\",\"Category\":\"Device\"}," +
                "{\"Name\":\"Model\",\"Type\":\"String\"," +
                "\"Category\":\"Device\"}]}}}";
            cloud.dataResponse = "{\"device\":{\"ismobile\":null," +
                "\"ismobilenullreason\":\"Not with " + sent + ".\"," +
                "\"model\":\"Is " + sent + "\"}}";
            CloudRequestEngine engine = buildWithKey(SYMBOL_KEY);
            CloudPassThroughEngine device =
                new CloudPassThroughEngineBuilder(loggerFactory, "device")
                    .build();
            try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .addFlowElement(engine)
                    .addFlowElement(device)
                    .build();
                 FlowData data = pipeline.createFlowData()) {
                data.process();

                AspectPropertyValue<?> isMobile = (AspectPropertyValue<?>)
                    data.getFromElement(device).get("ismobile");
                assertFalse(isMobile.hasValue());
                assertEquals(
                    "Not with [hidden].", isMobile.getNoValueMessage(), sent);
                AspectPropertyValue<?> model = (AspectPropertyValue<?>)
                    data.getFromElement(device).get("model");
                assertEquals("Is [hidden]", model.getValue(), sent);
            }
        }
    }

    /** A space in a key is percent encoded in two ways. */
    @Test
    public void Process_AnswerRepeatsAKeyWithASpace_Hidden()
        throws Exception {
        for (String sent : new String[] {
                "SECRET KEY123", "SECRET%20KEY123", "SECRET+KEY123" }) {
            assertEquals(
                "{\"device\":{\"model\":\"[hidden]\"}}",
                stored("SECRET KEY123",
                    "{\"device\":{\"model\":\"" + sent + "\"}}"));
        }
    }

    /**
     * Where the setting holds several keys, each one is hidden, as well as
     * the whole setting.
     */
    @Test
    public void Process_AnswerRepeatsOneOfSeveralKeys_Hidden()
        throws Exception {
        for (String keys : new String[] {
                "FIRSTKEY1|SECONDKEY2",
                "FIRSTKEY1,SECONDKEY2",
                "FIRSTKEY1, SECONDKEY2 ,," }) {
            assertEquals(
                "{\"device\":{\"a\":\"No [hidden].\"," +
                    "\"b\":[\"[hidden]\",\"[hidden]\"]}}",
                stored(keys, "{\"device\":{\"a\":\"No secondkey2.\"," +
                    "\"b\":[\"FIRSTKEY1\",\"" + keys + "\"]}}"));
        }
    }

    /**
     * Everything but the strings that hold the key is kept as it was sent,
     * so no number changes.
     */
    @Test
    public void Process_AnswerRepeatsTheKey_NumbersKept() throws Exception {
        assertEquals(
            "{ \"device\": {\"id\": 9223372036854775807, " +
                "\"big\": 123456789012345678901234567890, " +
                "\"price\": 51.50, \"small\": 1.0E-7, " +
                "\"path\": \"a\\/b \\u0041\", \"model\": \"[hidden]\"} }",
            stored(SYMBOL_KEY,
                "{ \"device\": {\"id\": 9223372036854775807, " +
                    "\"big\": 123456789012345678901234567890, " +
                    "\"price\": 51.50, \"small\": 1.0E-7, " +
                    "\"path\": \"a\\/b \\u0041\", " +
                    "\"model\": \"" + SYMBOL_KEY + "\"} }"));
    }

    /** An answer that does not hold the key is the one that was sent. */
    @Test
    public void Process_AnswerWithoutTheKey_Unchanged() throws Exception {
        for (String model : new String[] { "No match", "Secret", "KEY123" }) {
            String answer = "{ \"device\": {\"price\": 51.50, " +
                "\"path\": \"a\\/b\", \"model\": \"" + model + "\"} }";
            assertSame(answer, stored(SYMBOL_KEY, answer));
        }
    }

    /**
     * A member name can go to the page and to a log entry, so it holds no
     * key either, and no object gets the same name twice.
     */
    @Test
    public void Process_MemberNameIsTheKey_Hidden() throws Exception {
        assertEquals(
            "{\"device\":{\"[hidden]\":1,\"[hidden]2\" :2}}",
            stored(SYMBOL_KEY, "{\"device\":{\"SECRET+KEY123\":1," +
                "\"secret+key123\" :2}}"));
    }

    /** A Resource Key is public, so an answer that repeats it is kept. */
    @Test
    public void Process_AnswerRepeatsTheResourceKey_Unchanged()
        throws Exception {
        cloud.dataResponse =
            "{\"device\":{\"model\":\"" + RESOURCE_KEY + "\"}}";
        CloudRequestEngine engine = build(builder()
            .setResourceKey(RESOURCE_KEY)
            .setLicenseKey(SYMBOL_KEY));
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            assertEquals(
                cloud.dataResponse,
                data.getFromElement(engine).getJsonResponse());
        }
    }

    /** The failure to read the response, with all it carries, as text. */
    private String failure(CloudRequestEngine engine) throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            StringWriter text = new StringWriter();
            // The stack trace prints each cause and suppressed error.
            assertThrows(
                RuntimeException.class,
                () -> data.getFromElement(engine).getJsonResponse())
                .printStackTrace(new PrintWriter(text, true));
            return text.toString();
        }
    }

    /**
     * No error or log entry holds the key, in any letter case and however
     * the answer that fails gives it.
     */
    @Test
    public void Process_FailedAnswerRepeatsTheKey_HiddenInErrorsAndLogs()
        throws Exception {
        for (String sent : new String[] {
                "SECRET+KEY123",
                "secret+key123",
                "SECRET\\u002BKEY123",
                "secret%2bkey123" }) {
            for (String answer : new String[] {
                    "{\"errors\":[\"Refused KEY.\"]," +
                        "\"warnings\":[\"Warned KEY.\"]}",
                    "{\"errors\":[\"Refused KEY.\",\"Again KEY.\"]}",
                    // The errors are not a list.
                    "{\"errors\":\"Refused KEY.\"}",
                    // There is no errors list, so the body is the message.
                    "{\"detail\":\"Refused KEY.\"}",
                    // Not JSON, as a name comes twice.
                    "{\"KEY\":1,\"KEY\":2}" }) {
                cloud.dataStatus = 500;
                cloud.dataResponse = answer.replace("KEY", sent);

                String errors = failure(buildWithKey(SYMBOL_KEY + "|OTHER1"))
                    .toLowerCase(Locale.ROOT);

                assertTrue(errors.contains("[hidden]"), errors);
                assertFalse(errors.contains("key123"), errors);
            }
        }
        mockingDetails(logger).getInvocations().forEach(i ->
            assertFalse(
                Arrays.deepToString(i.getArguments())
                    .toLowerCase(Locale.ROOT).contains("key123"),
                i.toString()));
        verify(logger, atLeastOnce()).warn("Warned [hidden].");
    }

    /**
     * A page can guess the words around the key in an answer, and send them
     * with part of the key as its sealed result. No part of the key is left
     * where the two overlap or touch.
     */
    @Test
    public void Process_SealedResultOverlapsTheKey_NoPartIsLeft() {
        String key = "TESTKEYNOTREALABCDEFGH1234";
        String after = " for this account of yours, sorry";
        String[][] cases = {
            { "4" + after, "The license key [hidden]" },
            { "The license key T", "[hidden]" + after },
            { "NOTREAL", "The license key [hidden]" + after } };
        for (String[] sealedAndShown : cases) {
            assertEquals(sealedAndShown[1], new HiddenText(key)
                .and(Collections.singletonList(sealedAndShown[0]))
                .hide("The license key " + key + after));
        }
        assertEquals("is [hidden].",
            new HiddenText("abcabc").hide("is abcabcabc."));
        assertEquals("a [hidden] b", new HiddenText("KEYONE")
            .and(Collections.singletonList("KEYTWO"))
            .hide("a KEYONEKEYTWO b"));
    }

    /**
     * A sealed result comes from the browser, so it can be of any length.
     * One that is very long is hidden, beside the key, and soon.
     */
    @Test
    public void Process_FailedAnswerRepeatsALongSealedResult_BothHidden()
        throws Exception {
        for (String sealed : new String[] {
                String.join("", Collections.nCopies(250_000, "Ab1.")),
                // Every place in it starts a long part match.
                String.join("", Collections.nCopies(500_000, "a")) + "+" +
                    String.join("", Collections.nCopies(500_000, "a")) }) {
            cloud.dataStatus = 400;
            cloud.dataResponse = "{\"errors\":[\"Refused " + sealed +
                " and " + SYMBOL_KEY + ".\"]}";
            CloudRequestEngine engine = buildWithKey(SYMBOL_KEY);
            try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .setSuppressProcessException(true)
                    .addFlowElement(engine)
                    .build();
                 FlowData data = pipeline.createFlowData()) {
                data.addEvidence(
                    CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                    sealed);

                String message = assertTimeoutPreemptively(
                    Duration.ofSeconds(10),
                    () -> {
                        data.process();
                        return assertThrows(
                            RuntimeException.class,
                            () -> data.getFromElement(engine)
                                .getJsonResponse()).getMessage();
                    });

                assertTrue(
                    message.contains("Refused [hidden] and [hidden]."),
                    () -> message.substring(
                        0, Math.min(200, message.length())));
            }
        }
    }

    /** The properties request sends the key, so its answer holds none. */
    @Test
    public void Discovery_AnswerRepeatsTheKey_Hidden() throws Exception {
        cloud.propertiesResponse =
            "{\"Products\":{\"device\":{\"DataTier\":\"t\",\"Properties\":" +
            "[{\"Name\":\"IsMobile\",\"Type\":\"Boolean\"," +
            "\"Category\":\"For " + SYMBOL_KEY + "\"}]}}}";

        CloudRequestEngine engine = buildWithKey(SYMBOL_KEY);

        assertEquals(
            "For [hidden]",
            engine.getPublicProperties().get("device").properties.get(0)
                .category);
    }
}
