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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.cloudrequestengine.CloudDiscoveryState;
import fiftyone.pipeline.cloudrequestengine.CloudRequestException;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.exceptions.AggregateException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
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
        Map<String, List<String>> headers = Collections.emptyMap();
        /** What each step throws, or null for none. */
        Exception connectFailure;
        Exception dataFailure;
        Exception propertiesFailure;
        Exception evidenceKeysFailure;
        /** Whether the data request fails with an error of its own. */
        boolean failDataRequest;
        /** Runs before the accepted Evidence keys are answered, or null. */
        volatile Runnable beforeEvidenceKeys;
        private final Map<HttpURLConnection, URL> urls =
            new ConcurrentHashMap<>();

        @Override
        public HttpURLConnection connect(URL url) throws IOException {
            throwIfSet(connectFailure);
            HttpURLConnection connection = mock(HttpURLConnection.class);
            try {
                when(connection.getURL()).thenReturn(url);
                when(connection.getResponseCode()).thenReturn(
                    url.getPath().endsWith("json") ? dataStatus : 200);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            when(connection.getHeaderFields()).thenReturn(headers);
            urls.put(connection, url);
            return connection;
        }

        @Override
        public String postData(
            HttpURLConnection connection,
            Map<String, String> headers,
            byte[] data) throws IOException {
            URL url = urls.get(connection);
            calls.add(new Call(
                "POST",
                url,
                data == null ? "" :
                    new String(data, StandardCharsets.UTF_8)));
            if (failDataRequest && url.getPath().endsWith("json")) {
                throw new IOException(
                    "Sent " + new String(data, StandardCharsets.UTF_8));
            }
            return answer(url);
        }

        @Override
        public String getResponseString(HttpURLConnection connection)
            throws IOException {
            return getResponseString(connection, null);
        }

        @Override
        public String getResponseString(
            HttpURLConnection connection,
            Map<String, String> headers) throws IOException {
            URL url = urls.get(connection);
            calls.add(new Call("GET", url, ""));
            return answer(url);
        }

        private static void throwIfSet(Exception failure)
            throws IOException {
            if (failure instanceof IOException) {
                throw (IOException) failure;
            }
            if (failure != null) {
                throw (RuntimeException) failure;
            }
        }

        private String answer(URL url) throws IOException {
            if (url.getPath().endsWith("accessibleproperties")) {
                throwIfSet(propertiesFailure);
                return propertiesResponse;
            }
            if (url.getPath().endsWith("evidencekeys")) {
                if (beforeEvidenceKeys != null) {
                    beforeEvidenceKeys.run();
                }
                throwIfSet(evidenceKeysFailure);
                return evidenceKeysResponse;
            }
            throwIfSet(dataFailure);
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

    // Hiding the License Key.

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
     * The key is hidden in the value and the reason another engine reads, in
     * any letter case and however it is escaped.
     */
    @Test
    public void Process_Key_HiddenInValueAndReason()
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
    public void Process_KeyHasASpace_Hidden()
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
    public void Process_SeveralKeys_EachIsHidden()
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

    /** Only the key is replaced, and each number is kept as it was sent. */
    @Test
    public void Process_KeyIsHidden_NumbersKept() throws Exception {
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

    /** An answer without the key is the one that was sent. */
    @Test
    public void Process_AnswerWithoutTheKey_Unchanged() throws Exception {
        for (String model : new String[] { "No match", "Secret", "KEY123" }) {
            String answer = "{ \"device\": {\"price\": 51.50, " +
                "\"path\": \"a\\/b\", \"model\": \"" + model + "\"} }";
            assertSame(answer, stored(SYMBOL_KEY, answer));
        }
    }

    /**
     * A member name that is the key is hidden, and each name in an object is
     * different.
     */
    @Test
    public void Process_MemberNameIsTheKey_Hidden() throws Exception {
        assertEquals(
            "{\"device\":{\"[hidden]\":1,\"[hidden]2\" :2}}",
            stored(SYMBOL_KEY, "{\"device\":{\"SECRET+KEY123\":1," +
                "\"secret+key123\" :2}}"));
    }

    /** A Resource Key is kept as it was sent. */
    @Test
    public void Process_ResourceKey_Unchanged()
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

    /** The failure to read the response, with its causes, as text. */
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
     * The key is hidden in errors and log entries, in any letter case, for
     * each form of answer that fails.
     */
    @Test
    public void Process_FailedAnswer_KeyHiddenInErrorsAndLogs()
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
     * Values that overlap the key in {@code before + key + after} by one
     * character and more, from either end, each with a value of the same
     * length that doesn't, and as JSON and a URL escape them.
     */
    private static List<String> overlappingValues(
        String before,
        String key,
        String after) {
        List<String> plain = new ArrayList<String>();
        for (int n = 1; n <= key.length(); n++) {
            String start = key.substring(0, n);
            plain.add(before + start);
            plain.add(before + start.substring(0, n - 1) + "_");
            String end = key.substring(key.length() - n);
            plain.add(end + after);
            plain.add("_" + end.substring(1) + after);
        }
        plain.add(before + key + after);
        List<String> all = new ArrayList<String>();
        for (String value : plain) {
            all.add(value);
            all.add(value.toLowerCase(Locale.ROOT));
            all.add(value.replace("e", "\\u0065").replace("+", "\\u002b"));
            all.add(value.replace(" ", "%20").replace("+", "%2B"));
        }
        return all;
    }

    /**
     * The key alone is replaced where another value overlaps it, so the text
     * is the same for every such value.
     */
    @Test
    public void Process_ValuesOverlapTheKey_TextIsTheSame()
        throws Exception {
        String before = "Sorry, but this call was refused. The key is ";
        String after = " for this account of yours, sorry";
        for (String sent : new String[] {
                ESCAPED_KEY, ESCAPED[3], ESCAPED[5] }) {
            for (String value : overlappingValues(before, ESCAPED_KEY, after)) {
                assertEquals(
                    before + "[hidden]" + after,
                    new HiddenText(ESCAPED_KEY)
                        .and(Collections.singletonList(value))
                        .hide(before + sent + after),
                    value);
            }
        }
        // The whole way through the engine, in an error, in a body that is
        // the message and in a number.
        for (String value : new String[] {
                before + "S", before + "X", "3" + after, "4" + after }) {
            for (String member : new String[] { "errors", "detail" }) {
                cloud.dataStatus = 400;
                cloud.dataResponse = "{\"" + member + "\":[\"" + before +
                    ESCAPED_KEY + after + "\"]}";
                String message = messageWith(ESCAPED_KEY, value);
                assertNoPartOf(ESCAPED_KEY, message);
                assertTrue(
                    message.contains(before + "[hidden]" + after), message);
            }
        }
        for (String value : new String[] { "51234567890", "61234567890" }) {
            cloud.dataResponse = "{\"detail\":51234567890}";
            String message = messageWith("1234567890", value);
            assertNoPartOf("1234567890", message);
            assertTrue(message.contains("5[hidden]"), message);
        }
    }

    /** Fails where 4 characters of the key in a row are in the text. */
    private static void assertNoPartOf(String key, String text) {
        String searched = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i + 4 <= key.length(); i++) {
            String part = key.substring(i, i + 4).toLowerCase(Locale.ROOT);
            assertFalse(searched.contains(part), part + " is in " + text);
        }
    }

    /** The message of a failure with the sealed result given. */
    private String messageWith(String licenseKey, String sealed)
        throws Exception {
        return failureWith(licenseKey, sealed).getMessage();
    }

    /** The failure with the sealed result given. */
    private RuntimeException failureWith(String licenseKey, String sealed)
        throws Exception {
        CloudRequestEngine engine = buildWithKey(licenseKey);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                sealed);
            data.process();
            return assertThrows(
                RuntimeException.class,
                () -> data.getFromElement(engine).getJsonResponse());
        }
    }

    /**
     * A value that overlaps itself is dropped match by match, and one that
     * only touches the key is hidden on its own.
     */
    @Test
    public void Process_ValuesBesideTheKey_KeptApart() throws Exception {
        // The key starts and ends with the repeated character.
        for (String repeated : new String[] { "aaa", "aaaa" }) {
            assertRefusal(
                "x [hidden][hidden][hidden] b",
                "aaXYZaa", repeated, "x aaaaaaXYZaaaaaa b");
        }
        assertRefusal("x ab[hidden]cd", "aXYZa", "aba", "x abaXYZacd", "aca");
        // Nothing overlaps the key in these.
        assertRefusal(
            "a [hidden][hidden] b", "KEYONE", "KEYTWO", "a KEYONEKEYTWO b");
        assertRefusal("is [hidden].", "abcabc", "sealed", "is abcabcabc.");
    }

    /**
     * Checks what the search gives and the message for a cloud that answers
     * with the text given, with the key hidden whole.
     */
    private void assertRefusal(
        String expected,
        String licenseKey,
        String sealed,
        String text,
        String... others) throws Exception {
        if (others.length == 0) {
            cloud.dataStatus = 400;
            cloud.dataResponse = "{\"errors\":[\"" + text + "\"]}";
            String message = messageWith(licenseKey, sealed);
            assertNoPartOf(licenseKey, message);
            assertTrue(message.endsWith(": " + expected), message);
        }
        // The engine is sent one of these values, so others go here.
        List<String> values = new ArrayList<String>(Arrays.asList(others));
        values.add(sealed);
        String shown = new HiddenText(licenseKey).and(values).hide(text);
        assertNoPartOf(licenseKey, shown);
        assertEquals(expected, shown);
    }

    /**
     * What replaced the key isn't searched again, for a sealed result that
     * is a word of it or a piece of it.
     */
    @Test
    public void Process_WhatReplacedTheKey_NotSearchedAgain()
        throws Exception {
        for (String sealed : new String[] { "hidden", "idde", "[hidden]" }) {
            for (String member : new String[] { "errors", "detail" }) {
                cloud.dataStatus = 400;
                cloud.dataResponse = "{\"" + member + "\":[\"Refused " +
                    SYMBOL_KEY + ".\"]}";
                String message = messageWith(SYMBOL_KEY, sealed);
                assertTrue(message.contains("Refused [hidden]."), message);
            }
        }
    }

    /**
     * Sealed results that match in part, each with a text that comes after it.
     */
    private static String[][] partMatches() {
        return new String[][] {
            { repeat("a", 100) + "b" + repeat("a", 100), repeat("a", 800) },
            { "ab" + repeat("a", 200), repeat("a", 800) },
            { repeat("a", 200) + "b", repeat("a", 800) },
            { repeat("ab", 100) + "a", repeat("ab", 100) } };
    }

    private static String repeat(String text, int times) {
        return String.join("", Collections.nCopies(times, text));
    }

    /** Values are hidden in a text with escapes and in one without. */
    @Test
    public void Hide_ValuesAndEscapes_Hidden() {
        String[] letters = { "a" };
        String[] overlapping = {
            "abc", "bcd", "cde", "def", "efg", "fgh", "ghi", "hij", "ija" };
        String run = repeat("a", 2000);
        // The text, the text expected, and the values to hide.
        String[][][] rows = {
            { { run + "\\%+", "[hidden]\\%+" }, letters },
            { { "\\%+" + run, "\\%+[hidden]" }, letters },
            { { repeat("\\n", 1000), repeat("\\n", 1000) }, letters },
            { { repeat("\\\\", 1000), repeat("\\\\", 1000) }, letters },
            { { repeat("%61", 1000), "[hidden]" }, letters },
            { { repeat("%2561", 1000), "[hidden]" }, letters },
            { { repeat("abcdefghij", 200), "[hidden]" }, overlapping } };
        for (String[][] row : rows) {
            HiddenText hidden = new HiddenText("SECRET KEY123")
                .and(Arrays.asList(row[1]));
            assertEquals(row[0][1], hidden.hide(row[0][0]));
        }
    }

    /** The other text's keys are hidden as well as this one's. */
    @Test
    public void Hide_WithValuesOfAnother_KeysOfBothHidden() {
        HiddenText other = new HiddenText("OTHERKEY2")
            .and(Collections.singletonList("a result"));
        assertEquals(
            "[hidden], [hidden], and [hidden].",
            new HiddenText("TESTKEY1").withValuesOf(other)
                .hide("TESTKEY1, otherkey2, and a result."));
    }

    /** A key of quotes is hidden in a JSON string and in one cut short. */
    @Test
    public void Hide_KeyOfQuotes_Hidden() {
        assertEquals("[hidden]", new HiddenText("\"\"").hide("\"\\\""));
        assertEquals(
            "[hidden]\\9[hidden]",
            new HiddenText("\"").hideInJson("\"\\9\""));
    }

    /** A key is left out beside a value that is hidden already. */
    @Test
    public void Hide_KeyBesideOneHiddenAlready_Hidden() {
        HiddenText hidden = new HiddenText("FIRSTKEY1|SECONDKEY2");
        for (String before : new String[] {
                "license=(hidden)", "license=[hidden]" }) {
            for (String between : new String[] { ",", ".", "|", "" }) {
                assertEquals(
                    before + between + "[hidden]",
                    hidden.hide(before + between + "SECONDKEY2"));
            }
        }
    }

    /** A match that starts or ends inside an escaped character is no match. */
    @Test
    public void Hide_MatchInsideACharacter_Kept() {
        HiddenText hidden = new HiddenText(null).and(
            Arrays.asList("x\uD83D", "\uDE00y"));
        for (String text : new String[] {
                "a x%F0%9F%98%80 b", "a %F0%9F%98%80y b",
                "a%20x%25F0%259F%2598%2580 b" }) {
            assertEquals(text, hidden.hide(text));
        }
        // Each half with an escape of its own can be matched.
        assertEquals(
            "a [hidden]\\uDE00 b", hidden.hide("a x\\uD83D\\uDE00 b"));
    }

    /**
     * Matches that overlap each other, and end where a value is hidden
     * already, are hidden.
     */
    @Test
    public void Hide_OverlappingMatches_Hidden() {
        String[] brackets = new String[8];
        for (int i = 0; i < brackets.length; i++) {
            brackets[i] = repeat("[", i + 1);
        }
        String[][] values = {
            brackets, { repeat("a", 1000) }, brackets };
        String[] texts = {
            repeat("[", 2000) + "hidden]",
            repeat("a", 2000),
            // The value that is hidden already comes after the matches.
            repeat("[", 2000) + repeat(" ", 2000) + "[hidden]" };
        String[] shown = {
            "[hidden][hidden]",
            "[hidden]",
            "[hidden]" + repeat(" ", 2000) + "[hidden]" };
        for (int row = 0; row < texts.length; row++) {
            HiddenText hidden = new HiddenText(null)
                .and(Arrays.asList(values[row]));
            assertEquals(shown[row], hidden.hide(texts[row]));
        }
    }

    /** A value given more than once is hidden as one given once is. */
    @Test
    public void Hide_SameValueGivenAgain_Hidden() {
        String text = repeat("a", 2000);
        String[] letters = new String[9];
        Arrays.fill(letters, "a");
        letters[8] = "A";
        assertEquals(
            "[hidden]",
            new HiddenText(SYMBOL_KEY)
                .and(Collections.singletonList("a"))
                .hide(text));
        assertEquals(
            "[hidden]",
            new HiddenText(SYMBOL_KEY)
                .and(Arrays.asList(letters))
                .hide(text));
    }

    /** The key and a sealed result are hidden beside a match in part. */
    @Test
    public void Hide_MatchesInPart_Kept() {
        for (String[] row : partMatches()) {
            String sealed = row[0];
            String text = SYMBOL_KEY + " " + sealed + " " + row[1];
            assertEquals(
                "[hidden] [hidden] " + row[1],
                new HiddenText(SYMBOL_KEY)
                    .and(Collections.singletonList(sealed))
                    .hide(text));
        }
    }

    /** A text without the value is unchanged, and the value is hidden. */
    @Test
    public void Hide_SeveralTexts_OnlyTheValueIsHidden() {
        String sealed = repeat("b", 2000);
        HiddenText hidden = new HiddenText(SYMBOL_KEY)
            .and(Collections.singletonList(sealed));
        for (int i = 0; i < 100; i++) {
            String text = "entry " + i;
            assertEquals(text, hidden.hide(text));
        }
        assertEquals("[hidden]", hidden.hide(sealed));
    }

    /**
     * The key and the sealed result are hidden in an errors list that has
     * other entries, which are kept.
     */
    @Test
    public void Process_ErrorsListWithOtherEntries_ValuesHidden()
        throws Exception {
        String sealed = repeat("b", 2000);
        StringBuilder entries = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            entries.append("\"entry ").append(i).append("\",");
        }
        cloud.dataStatus = 400;
        cloud.dataResponse = "{\"errors\":[" + entries + "\"" + SYMBOL_KEY +
            "\",\"" + sealed + "\"]}";

        Throwable[] errors = failureWith(SYMBOL_KEY, sealed).getSuppressed();

        assertEquals(102, errors.length);
        assertEquals("entry 99", errors[99].getMessage());
        assertEquals("[hidden]", errors[100].getMessage());
        assertEquals("[hidden]", errors[101].getMessage());
    }

    /** A sealed result is hidden, and so is the key beside it. */
    @Test
    public void Process_KeyAndSealedResult_BothReplaced()
        throws Exception {
        String almost = repeat("a", 4000);
        for (String sealed : new String[] {
                repeat("Ab1.", 500),
                // One that matches in part.
                repeat("a", 1000) + "+" + repeat("a", 1000) }) {
            cloud.dataStatus = 400;
            cloud.dataResponse = "{\"errors\":[\"Refused " + sealed +
                " and " + SYMBOL_KEY + ". " + almost + "\"]}";

            String message = messageWith(SYMBOL_KEY, sealed);

            assertTrue(
                message.contains("Refused [hidden] and [hidden]."), message);
        }
    }

    /** The key is hidden in the accessible properties. */
    @Test
    public void Discovery_Key_Hidden() throws Exception {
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

    /** A made-up key with three symbols. */
    private static final String ESCAPED_KEY = "SECRET/KEY+12=3";

    /** Ways to write {@link #ESCAPED_KEY} in a JSON string. */
    private static final String[] ESCAPED = {
        "SECRET/KEY\\u002B12=3",
        "\\u0053ECRET/KEY+12=3",
        "\\u0073ecret/k\\u0065y+12=3",
        "SECRET\\/KEY\\u002B12=3",
        "SECRET%2fKEY+12\\u003d3",
        "SECRET%2FKEY%2B12%3D3",
        "%53ecret/k%65y+12=3",
        "SECRET\\u002f\\u004bEY%2b12\\u003D3",
        "\\\\u0053ECRET\\\\/KEY\\\\u002B12=3",
        "SECRET%252FKEY%252b12%253D3" };

    /**
     * The key is hidden in the stored answer, errors, and log entries,
     * whichever of its characters are escaped, in a value or a member name.
     */
    @Test
    public void Process_KeyIsEscapedAnyWay_Hidden() throws Exception {
        for (String sent : ESCAPED) {
            cloud.dataStatus = 200;
            assertEquals(
                "{\"device\":{\"[hidden]\":\"Is [hidden]\"}}",
                stored(ESCAPED_KEY, "{\"device\":{\"" + sent +
                    "\":\"Is " + sent + "\"}}"),
                sent);
            for (String answer : new String[] {
                    "{\"errors\":[\"Refused KEY.\"]," +
                        "\"warnings\":[\"Warned KEY.\"]}",
                    "{\"errors\":\"Refused KEY.\"}",
                    "{\"KEY\":\"KEY\"}",
                    "{\"KEY\":1,\"KEY\":2}" }) {
                cloud.dataStatus = 500;
                cloud.dataResponse = answer.replace("KEY", sent);
                String errors = failure(buildWithKey(ESCAPED_KEY));
                assertTrue(errors.contains("[hidden]"), errors);
                assertFalse(errors.contains("12=3"), errors);
                assertFalse(errors.contains("12%3D3"), errors);
                assertFalse(errors.contains("12\\u003"), errors);
            }
        }
        mockingDetails(logger).getInvocations().forEach(i ->
            assertFalse(
                Arrays.deepToString(i.getArguments())
                    .toLowerCase(Locale.ROOT).contains("ecret"),
                i.toString()));
    }

    /**
     * A key of digits is hidden where it comes as a number, and a message
     * shows a number as it was sent.
     */
    @Test
    public void Process_KeyIsANumber_Hidden() throws Exception {
        for (String key : new String[] {
                "123456789012345678901234567890", "1234567890",
                "12345678e9", "0.00000001234567" }) {
            cloud.dataStatus = 200;
            assertEquals(
                "{\"device\":{\"model\" : \"[hidden]\" ,\"b\":1.50}}",
                stored(key, "{\"device\":{\"model\" : " + key +
                    " ,\"b\":1.50}}"));
            cloud.dataStatus = 400;
            cloud.dataResponse = "{\"errors\":[" + key + ",1.50]," +
                "\"warnings\":[" + key + "]}";
            String errors = failure(buildWithKey(key));
            assertTrue(errors.contains("Exception: [hidden]"), errors);
            assertTrue(errors.contains("Exception: 1.50"), errors);
            assertFalse(errors.contains("1234567"), errors);
        }
        verify(logger, times(4)).warn("[hidden]");
    }

    /** The key is hidden in the names and values of an error's headers. */
    @Test
    public void Process_FailedAnswerHeaders_KeyIsHidden()
        throws Exception {
        cloud.headers = new HashMap<>();
        cloud.headers.put(null, Arrays.asList("HTTP/1.1 400 " + ESCAPED_KEY));
        cloud.headers.put("X-" + ESCAPED_KEY, Arrays.asList("a", "b"));
        cloud.headers.put("Location", Arrays.asList(
            "https://cloud.example/?license=SECRET%2FKEY%2B12%3D3&a=1"));
        for (int status : new int[] { 302, 400, 500 }) {
            for (String answer : new String[] {
                    "{\"errors\":[\"No\"]}",
                    "{\"errors\":[\"No\",\"And no\"]}",
                    "not json" }) {
                cloud.dataStatus = status;
                cloud.dataResponse = answer;
                RuntimeException e = thrown(buildWithKey(ESCAPED_KEY));
                CloudRequestException error = (CloudRequestException)
                    (e instanceof CloudRequestException ?
                        e :
                        e.getSuppressed()[0]);

                Map<String, List<String>> expected = new HashMap<>();
                expected.put(null, Arrays.asList("HTTP/1.1 400 [hidden]"));
                expected.put("X-[hidden]", Arrays.asList("a", "b"));
                expected.put("Location", Arrays.asList(
                    "https://cloud.example/?license=[hidden]&a=1"));
                assertEquals(expected, error.getResponseHeaders());
                assertEquals(status, error.getHttpStatusCode());
            }
        }
        // Headers without the key are the ones the connection gave.
        cloud.headers = Collections.singletonMap("A", Arrays.asList("b"));
        assertSame(cloud.headers, ((CloudRequestException)
            thrown(buildWithKey(ESCAPED_KEY))).getResponseHeaders());
    }

    /**
     * The License Key alone is hidden in a header. The rest of it is as it
     * came.
     */
    @Test
    public void Process_Headers_KeyAloneIsHidden()
        throws Exception {
        for (int status : new int[] { 302, 429, 500 }) {
            for (String answer : new String[] {
                    "{\"errors\":[\"Wait 60\"]}", "not json 60" }) {
                cloud.dataStatus = status;
                cloud.dataResponse = answer;
                cloud.headers = Collections.singletonMap(
                    "Retry-After", Arrays.asList("60"));
                CloudRequestException error = (CloudRequestException)
                    failureWith(ESCAPED_KEY, "60");
                assertSame(cloud.headers, error.getResponseHeaders());
                assertFalse(error.getMessage().contains("60"));

                cloud.headers = new HashMap<>();
                cloud.headers.put("Retry-After", Arrays.asList("60"));
                cloud.headers.put("X", Arrays.asList(ESCAPED_KEY + " 60"));
                error = (CloudRequestException)
                    failureWith(ESCAPED_KEY, "60");
                assertEquals(Arrays.asList("60"),
                    error.getResponseHeaders().get("Retry-After"));
                assertEquals(Arrays.asList("[hidden] 60"),
                    error.getResponseHeaders().get("X"));
            }
        }
    }

    /**
     * The message of a 429 has the value of its Retry-After header, in any
     * letter case, and ends as the other messages do where there is none.
     */
    @Test
    public void Process_TooManyRequests_MessageHasRetryAfter()
        throws Exception {
        String date = "Fri, 31 Dec 1999 23:59:59 GMT";
        cloud.dataStatus = 429;
        for (String answer : new String[] {
                "{\"errors\":[\"Too many\"]}", "not json", "" }) {
            cloud.dataResponse = answer;
            cloud.headers = new HashMap<>();
            cloud.headers.put(null, Arrays.asList("HTTP/1.1 429"));
            String without = messageWith(ESCAPED_KEY, "sealed");
            assertFalse(without.contains("Retry-After"), without);

            for (String name : new String[] { "Retry-After", "retry-after" }) {
                cloud.headers.put(name, Arrays.asList(date));
                assertEquals(
                    without + " (Retry-After: " + date + ")",
                    messageWith(ESCAPED_KEY, "sealed"));
                cloud.headers.remove(name);
            }

            StringBuilder longer = new StringBuilder();
            for (int i = 0; i < 65; i++) {
                longer.append('1');
            }
            for (String value : new String[] {
                    "", longer.toString(), "1\u001b[31m" }) {
                cloud.headers.put("Retry-After", Arrays.asList(value));
                assertEquals(without, messageWith(ESCAPED_KEY, "sealed"));
            }
        }
        cloud.dataResponse = "{\"errors\":[\"One\",\"Two\"]}";
        cloud.headers = Collections.singletonMap(
            "Retry-After", Arrays.asList("120"));
        Throwable[] errors =
            failureWith(ESCAPED_KEY, "sealed").getSuppressed();
        assertEquals(2, errors.length);
        for (Throwable error : errors) {
            assertTrue(error.getMessage().endsWith(" (Retry-After: 120)"),
                error.getMessage());
        }
    }

    /** A key with a quote mark is hidden in text that isn't JSON. */
    @Test
    public void Process_KeyHasAQuoteMark_Hidden() throws Exception {
        String key = "SECRET\"KEY\"12";
        for (String body : new String[] {
                "Refused " + key, key, "{\"a\":" + key + "}", key + "\"" }) {
            assertEquals(
                body.replace(key, "[hidden]"),
                new HiddenText(key).hideInJson(body));
        }
    }

    /**
     * The 51Did client has a copy of the search, as neither package needs the
     * other. The parts they share are the same.
     */
    @Test
    public void Hide_CopyIn51DidClient_IsTheSame() throws Exception {
        Path other = Paths.get("../pipeline.did/src/main/java/" +
            "fiftyone/pipeline/did/HiddenText.java");
        assumeTrue(Files.exists(other));
        String own = source(Paths.get("src/main/java/fiftyone/pipeline/" +
            "cloudrequestengine/flowelements/HiddenText.java"));
        String copy = source(other);
        for (String[] part : new String[][] {
                { "    String hide(String text) {",
                    "    private static String unescaped(" },
                { "    private List<Sought> soughtKeys() {", null } }) {
            assertEquals(between(own, part), between(copy, part));
        }
    }

    private static String source(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }

    private static String between(String source, String[] part) {
        int start = source.indexOf(part[0]);
        int end = part[1] == null ? source.length() : source.indexOf(part[1]);
        assertTrue(start >= 0 && end > start, part[0]);
        return source.substring(start, end);
    }

    /** What reading the response throws. */
    private RuntimeException thrown(CloudRequestEngine engine)
        throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            return assertThrows(
                RuntimeException.class,
                () -> data.getFromElement(engine).getJsonResponse());
        }
    }

    /** An error of an HTTP client with a status and a body of its own. */
    private static final class LibraryError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        final int status = 503;
        final String body;

        LibraryError(String message, String body) {
            super(message);
            this.body = body;
        }
    }

    /** Errors of an HTTP client made with the text given. */
    private static List<Exception> clientErrors(String sent) {
        IOException inner = new IOException("Sent " + sent);
        IOException other = new SocketTimeoutException("Slow");
        other.addSuppressed(inner);
        return Arrays.asList(
            inner,
            other,
            new IOException("Failed", inner),
            new IllegalStateException("Failed", inner),
            new UncheckedIOException(inner),
            new CancellationException(sent),
            new CompletionException(inner),
            new CompletionException(sent, null),
            new LibraryError(sent, sent),
            new CloudRequestException(sent, 503, Collections.emptyMap()));
    }

    /** All that an error says and where it came from, as text. */
    private static String printed(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text, true));
        return text.toString();
    }

    /**
     * Every log entry so far. Checks that each is text without the values
     * given, in any letter case.
     */
    private String logEntries(String... values) {
        StringBuilder all = new StringBuilder();
        mockingDetails(logger).getInvocations().forEach(i -> {
            for (Object argument : i.getArguments()) {
                assertFalse(argument instanceof Throwable, i.toString());
                all.append(argument).append('\n');
            }
        });
        String searched = all.toString().toLowerCase(Locale.ROOT);
        for (String value : values) {
            assertFalse(
                searched.contains(value.toLowerCase(Locale.ROOT)), searched);
        }
        return all.toString();
    }

    /** The error a request with a sealed result is given, once recorded. */
    private Throwable recorded(CloudRequestEngine engine, String sealed)
        throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(
                    new HumanConfidenceElementBuilder(loggerFactory)
                        .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                sealed);
            data.addEvidence(
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
                ((CloudRequestEngineDefault) engine)
                    .newHumanConfidencePage().getId());
            data.process();
            List<FlowError> errors = new ArrayList<>(data.getErrors());
            assertEquals(1, errors.size());
            assertSame(engine, errors.get(0).getFlowElement());
            return errors.get(0).getThrowable();
        }
    }

    /**
     * An error of the caller's own HTTP client is the same object, with all
     * it says as it was. The log entry for it is text without the License
     * Key and the sealed result, whatever type the error has.
     */
    @Test
    public void Process_HttpClientError_IsTheSameObject() throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        String sealed = "Sealed+Result/0001=";
        for (boolean connecting : new boolean[] { false, true }) {
            for (Exception error :
                    clientErrors(ESCAPED_KEY + " and " + sealed)) {
                clearInvocations(logger);
                String before = printed(error);
                CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);
                cloud.connectFailure = connecting ? error : null;
                cloud.dataFailure = connecting ? null : error;

                Throwable given = recorded(engine, sealed);
                cloud.connectFailure = null;

                assertSame(error, given);
                assertEquals(before, printed(given));
                String entries = logEntries("SECRET", "Sealed+Result");
                assertTrue(
                    entries.contains("[hidden] and [hidden]"), entries);
                assertTrue(
                    entries.contains(error.getClass().getName()), entries);
            }
        }
    }

    /**
     * The log entry for an HTTP client's error leaves out the transaction
     * sent, as well as the other values.
     */
    @Test
    public void Process_HttpClientError_LoggedWithoutTheTransaction()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        String sealed = "Sealed+Result/0001=";
        cloud.failDataRequest = true;

        Throwable given = recorded(buildWithKey(ESCAPED_KEY), sealed);

        Map<String, String> sent = dataRequest("json");
        String transaction = sent.get("transaction");
        assertNotNull(transaction);
        assertEquals(sealed, sent.get("humanconfidence"));
        assertTrue(given.getMessage().contains(transaction));
        String entries =
            logEntries("SECRET", "Sealed%2BResult", transaction);
        assertTrue(entries.contains("transaction=[hidden]"), entries);
    }

    /**
     * Text the engine has hidden values in is not searched again for the
     * log entry.
     */
    @Test
    public void Process_ErrorOfTheEngine_LoggedAsItIsGiven()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        cloud.dataStatus = 400;
        cloud.dataResponse =
            "{\"errors\":[\"Refused " + ESCAPED_KEY + ".\"]}";

        Throwable given = recorded(buildWithKey(ESCAPED_KEY), "hidden");

        String entries = logEntries("SECRET", "[[hidden");
        assertTrue(entries.contains(given.getMessage()), entries);
        assertTrue(entries.contains("Refused [hidden]."), entries);
    }

    /**
     * A discovery error of the caller's own HTTP client is logged at build as
     * text without the key. At processing it is the same object, or the cause
     * of the engine's own error, whose message has no key.
     */
    @Test
    public void Discovery_HttpClientError_IsTheSameObject()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        for (Exception error : clientErrors(ESCAPED_KEY)) {
            // The last answers both requests with the same error.
            for (int which = 1; which <= 3; which++) {
                clearInvocations(logger);
                String message = error.getMessage();
                Throwable cause = error.getCause();
                cloud.propertiesFailure = (which & 1) != 0 ? error : null;
                cloud.evidenceKeysFailure = (which & 2) != 0 ? error : null;

                CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);

                assertTrue(logEntries("SECRET").contains("[hidden]"));
                int heldBack = 0;
                // Enough failures to start the recovery period.
                for (int i = 0; i < 12; i++) {
                    try (Pipeline pipeline =
                            new PipelineBuilder(loggerFactory)
                                .setSuppressProcessException(true)
                                .addFlowElement(engine)
                                .build();
                         FlowData data = pipeline.createFlowData()) {
                        data.process();
                        Throwable given = new ArrayList<>(data.getErrors())
                            .get(0).getThrowable();
                        // In the recovery period the engine's own errors
                        // hold it.
                        while (i > 0 && given != error) {
                            assertNotNull(given);
                            assertNoPartOf(ESCAPED_KEY, given.getMessage());
                            given = given.getCause();
                            heldBack++;
                        }
                        assertSame(error, given);
                    }
                }
                assertTrue(heldBack > 0);
                assertEquals(message, error.getMessage());
                assertSame(cause, error.getCause());
                logEntries("SECRET");
            }
        }
    }

    /**
     * Two errors of the caller's own HTTP client, one for each request, have
     * nothing added to them. The one for the evidence keys is given.
     */
    @Test
    public void Discovery_TwoHttpClientErrors_NothingIsAddedToThem()
        throws Exception {
        List<Exception> first = clientErrors(ESCAPED_KEY);
        List<Exception> second = clientErrors(ESCAPED_KEY);
        for (int i = 0; i < first.size(); i++) {
            cloud.evidenceKeysFailure = first.get(i);
            cloud.propertiesFailure = second.get(i);
            String firstBefore = printed(first.get(i));
            String secondBefore = printed(second.get(i));
            CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);
            try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .setSuppressProcessException(true)
                    .addFlowElement(engine)
                    .build();
                 FlowData data = pipeline.createFlowData()) {
                data.process();

                assertSame(
                    first.get(i),
                    new ArrayList<>(data.getErrors()).get(0).getThrowable());
            }
            assertEquals(firstBefore, printed(first.get(i)));
            assertEquals(secondBefore, printed(second.get(i)));
        }
    }

    /**
     * An error of the caller's own HTTP client that is checked reaches the
     * reader as the cause of the engine's own error, whose message has none
     * of the values.
     */
    @Test
    public void Process_ReaderOfACheckedError_IsGivenItAsTheCause()
        throws Exception {
        IOException error = new IOException("Sent " + ESCAPED_KEY + " sealed");
        cloud.dataFailure = error;

        RuntimeException given = failureWith(ESCAPED_KEY, "sealed");

        assertEquals("Sent [hidden] [hidden]", given.getMessage());
        assertSame(error, given.getCause());
        assertEquals("Sent " + ESCAPED_KEY + " sealed", error.getMessage());
    }

    /** An error of an HTTP client that throws when it is read. */
    private static final class UnreadableError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        @Override
        public String getMessage() {
            throw new IllegalStateException("No message " + ESCAPED_KEY);
        }

        @Override
        public String toString() {
            throw new IllegalStateException("No text " + ESCAPED_KEY);
        }
    }

    /**
     * An error that throws when it is read is still the same object, from
     * each request, and its log entry has a fixed text.
     */
    @Test
    public void Process_HttpClientErrorThatThrows_IsTheSameObject()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        for (Exception error : new Exception[] {
                new UnreadableError(),
                new IOException("Failed", new UnreadableError()) }) {
            for (int step = 0; step < 4; step++) {
                clearInvocations(logger);
                cloud.propertiesFailure = step == 1 ? error : null;
                cloud.evidenceKeysFailure = step == 2 ? error : null;
                CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);
                cloud.connectFailure = step == 3 ? error : null;
                cloud.dataFailure = step == 0 ? error : null;

                assertSame(error, recorded(engine, "sealed"));

                cloud.connectFailure = null;
                assertTrue(logEntries("SECRET").contains(
                    "The error could not be printed."));
            }
        }
    }

    /** An element that reads the response itself and gives on its error. */
    private static class SecondEngine
        extends CloudAspectEngineBase<CloudRequestData> {

        private final CloudRequestEngine engine;
        private final Exception failure;

        SecondEngine(
            Logger logger,
            CloudRequestEngine engine,
            Exception failure) {
            super(logger, (data, element) -> {
                throw new IllegalStateException("No data is made.");
            });
            this.engine = engine;
            this.failure = failure;
        }

        @Override
        public void process(FlowData data) throws Exception {
            try {
                data.getFromElement(engine).getJsonResponse();
            } catch (RuntimeException e) {
                if (failure == null) {
                    throw e;
                }
            }
            throw failure;
        }

        @Override
        public String getElementDataKey() {
            return "second";
        }

        @Override
        public List<AspectPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(Collections.emptyList());
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * A second engine of the Pipeline that fails later with the same error is
     * logged without the values too. The transaction is not kept once the Flow
     * Data is closed.
     */
    @Test
    public void Process_SecondEngineFailsWithTheSameError_ValuesAreLeftOut()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        String sealed = "Sealed+Result/0001=";
        IOException error = new IOException("Sent " + ESCAPED_KEY + " " +
            sealed + " " + page.getTransaction());
        cloud.dataFailure = error;
        SecondEngine second = new SecondEngine(logger, engine, error);
        CloudRequestDataInternal request;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(second)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                sealed);
            data.addEvidence(
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
                page.getId());
            data.process();

            List<FlowError> errors = new ArrayList<>(data.getErrors());
            assertEquals(1, errors.size());
            assertSame(second, errors.get(0).getFlowElement());
            assertSame(error, errors.get(0).getThrowable());
            String entries =
                logEntries("SECRET", sealed, page.getTransaction());
            assertTrue(
                entries.contains("Sent [hidden] [hidden] [hidden]"), entries);
            request = data.getFromElement(engine);
            assertEquals(page.getTransaction(), request.getTransaction());
        }
        assertNull(request.getTransaction());
    }

    /** The log entries where a second element fails with the error given. */
    private String entriesWith(
        CloudRequestEngine engine,
        Exception error,
        String sealed) throws Exception {
        clearInvocations(logger);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new SecondEngine(logger, engine, error))
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                sealed);
            data.process();
            assertEquals(1, data.getErrors().size());
        }
        return logEntries("SECRET");
    }

    /**
     * The error of an element of the caller's own has the License Key, the
     * sealed result, and the transaction left out of its log entry, whether or
     * not the engine's own request fails too. The error is as it was.
     */
    @Test
    public void Process_ErrorOfAnotherElement_ValuesAreLeftOut()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        String sealed = "Sealed+Result/0001=";
        for (Exception failure : new Exception[] {
                null, new IOException("Down") }) {
            cloud.dataFailure = failure;
            CloudRequestEngineDefault engine =
                (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
            HumanConfidencePage page = engine.newHumanConfidencePage();
            for (Exception error : clientErrors(ESCAPED_KEY + " and " +
                    sealed + " and " + page.getTransaction())) {
                String before = printed(error);
                clearInvocations(logger);
                try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                        .setSuppressProcessException(true)
                        .addFlowElement(engine)
                        .addFlowElement(
                            new SecondEngine(logger, engine, error))
                        .build();
                     FlowData data = pipeline.createFlowData()) {
                    // The page sends the transaction itself, so it is Evidence.
                    data.addEvidence(
                        CloudRequestEngineDefault
                            .SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                        sealed);
                    data.addEvidence(
                        "query.transaction", page.getTransaction());
                    data.process();

                    assertSame(
                        error,
                        new ArrayList<>(data.getErrors()).get(0)
                            .getThrowable());
                }
                String entries =
                    logEntries("SECRET", sealed, page.getTransaction());
                assertTrue(
                    entries.contains("[hidden] and [hidden] and [hidden]"),
                    entries);
                assertEquals(before, printed(error));
            }
        }
    }

    /**
     * The transaction the engine sends is left out of the log entry for the
     * error of another element.
     */
    @Test
    public void Process_ErrorOfAnotherElement_TransactionSentIsLeftOut()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        Exception error =
            new IllegalStateException("Quoted " + page.getTransaction());
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new SecondEngine(logger, engine, error))
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                "Sealed+Result/0001=");
            data.addEvidence(
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
                page.getId());
            data.process();
        }
        String entries = logEntries(page.getTransaction());
        assertTrue(entries.contains("Quoted [hidden]"), entries);
    }

    /**
     * The License Key's places are found first, so a sealed result that is
     * part of the key, or of what replaced it, doesn't change how the key is
     * left out.
     */
    @Test
    public void Process_ErrorOfAnotherElement_TheKeyIsFoundFirst()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        for (String sealed : new String[] { "KEY", "hidden" }) {
            String entries = entriesWith(
                buildWithKey(ESCAPED_KEY),
                new IllegalStateException("no route: " + ESCAPED_KEY + "."),
                sealed);
            assertTrue(entries.contains("no route: [hidden]."), entries);
        }
    }

    /** Runs when the element processes, with the Flow Data. */
    private interface Step {
        void run(FlowData data) throws Exception;
    }

    /** An element of the caller's own that needs no engine. */
    private static final class OwnElement
        extends FlowElementBase<ElementData, ElementPropertyMetaData> {

        private final Step step;

        OwnElement(Logger logger, Step step) {
            super(logger, (data, element) -> {
                throw new IllegalStateException("No data is made.");
            });
            this.step = step;
        }

        /** An element that fails with the error. */
        static OwnElement failing(Logger logger, Exception error) {
            return new OwnElement(logger, data -> {
                throw error;
            });
        }

        /** The messages of the errors as a page is given them. */
        static String pageMessages(FlowData data) {
            StringBuilder all = new StringBuilder();
            for (FlowError error : data.getErrors()) {
                all.append(errorMessage(error, data)).append('\n');
            }
            return all.toString();
        }

        @Override
        protected void processInternal(FlowData data) throws Exception {
            step.run(data);
        }

        @Override
        public String getElementDataKey() {
            return "own";
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(Collections.emptyList());
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    private static final String SEALED = "Sealed+Result/0001=";

    /** The Evidence of a request from the page, with a sealed result. */
    private static Map<String, Object> pageEvidence(HumanConfidencePage page) {
        Map<String, Object> evidence = new HashMap<>();
        evidence.put(
            CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
            SEALED);
        evidence.put(
            CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
            page.getId());
        return evidence;
    }

    /**
     * The log entries and the page's messages where the elements process the
     * Evidence, each checked to have the values left out. An array of
     * elements is a parallel group.
     */
    private String shownFor(
        Map<String, Object> evidence,
        List<?> elements,
        String... values) throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        clearInvocations(logger);
        PipelineBuilder builder = new PipelineBuilder(loggerFactory)
            .setSuppressProcessException(true);
        boolean grouped = false;
        for (Object element : elements) {
            if (element instanceof FlowElement[]) {
                builder.addFlowElementsParallel((FlowElement<?, ?>[]) element);
                grouped = true;
            } else {
                builder.addFlowElement((FlowElement<?, ?>) element);
            }
        }
        // A group is closed for its threads. Other elements are used again.
        builder.setAutoCloseElements(grouped);
        String messages;
        try (Pipeline pipeline = builder.build();
             FlowData data = pipeline.createFlowData()) {
            for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                data.addEvidence(entry.getKey(), entry.getValue());
            }
            data.process();
            messages = OwnElement.pageMessages(data);
        }
        for (String value : values) {
            assertFalse(messages.contains(value), messages);
        }
        return logEntries(values) + messages;
    }

    /** That the entry and the page's message have the transaction hidden. */
    private void assertTransactionHidden(
        CloudRequestEngineDefault engine,
        HumanConfidencePage page,
        Map<String, Object> evidence,
        boolean first) throws Exception {
        FlowElement<?, ?> own = OwnElement.failing(
            logger,
            new IllegalStateException("Quoted " + page.getTransaction()));
        String shown = shownFor(
            evidence,
            first ? Arrays.asList(own, engine) : Arrays.asList(engine, own),
            page.getTransaction());
        assertEquals(
            3, shown.split("Quoted \\[hidden\\]", -1).length, shown);
    }

    /**
     * An element before the engine fails, so the transaction isn't taken yet.
     */
    @Test
    public void Process_ErrorBeforeTheEngine_TransactionKeptIsLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        assertTransactionHidden(engine, page, pageEvidence(page), true);
        // It was only read, so the engine still sent it.
        assertEquals(
            page.getTransaction(), dataRequest("json").get("transaction"));
    }

    /** A page id that only the view of the web request holds. */
    @Test
    public void Process_PageIdInTheWebRequestOnly_TransactionIsLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        assertTransactionHidden(
            engine,
            page,
            Collections.singletonMap(
                "server.http-request", pageEvidence(page)),
            false);
    }

    /** An engine with no License Key keeps the transaction and sends none. */
    @Test
    public void Process_NoLicenseKey_TransactionKeptIsLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine = (CloudRequestEngineDefault)
            build(builder().setResourceKey(RESOURCE_KEY));
        HumanConfidencePage page = engine.newHumanConfidencePage();
        assertTransactionHidden(engine, page, pageEvidence(page), false);
        assertFalse(
            dataRequest(RESOURCE_KEY + ".json").containsKey("transaction"));
    }

    /**
     * The engine's own error for a reader has a message without the
     * transaction kept, though the request didn't send it.
     */
    @Test
    public void Process_ReaderWhereNoneIsSent_TransactionKeptIsLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine = (CloudRequestEngineDefault)
            build(builder().setResourceKey(RESOURCE_KEY));
        HumanConfidencePage page = engine.newHumanConfidencePage();
        IOException error =
            new IOException("Quoted " + page.getTransaction());
        cloud.dataFailure = error;
        String[] read = new String[1];
        FlowElement<?, ?> reader = new OwnElement(logger, data -> {
            RuntimeException given = assertThrows(
                RuntimeException.class,
                () -> data.getFromElement(engine).getJsonResponse());
            assertSame(error, given.getCause());
            read[0] = given.getMessage();
        });
        shownFor(pageEvidence(page), Arrays.asList(engine, reader));
        assertEquals("Quoted [hidden]", read[0]);
    }

    /** A request with no sealed result leaves the transaction kept. */
    @Test
    public void Process_NoSealedResult_TransactionKeptIsLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        assertTransactionHidden(
            engine,
            page,
            Collections.singletonMap(
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
                page.getId()),
            false);
    }

    /**
     * The transaction stays kept where discovery fails, and where it is held
     * back for the recovery period.
     */
    @Test
    public void Process_DiscoveryFails_TransactionKeptIsLeftOut()
        throws Exception {
        cloud.evidenceKeysFailure = new IOException("Down");
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        int sent = 0;
        boolean heldBack = false;
        for (int i = 0; i < 12; i++) {
            assertTransactionHidden(engine, page, pageEvidence(page), false);
            heldBack = cloud.calls.size() == sent;
            sent = cloud.calls.size();
        }
        assertTrue(heldBack);
        assertTrue(cloud.callsTo("json").isEmpty());
    }

    /**
     * A member of the engine's parallel group records its error while the
     * engine is still fetching the accepted Evidence keys.
     */
    @Test
    public void Process_ErrorInAParallelGroup_TransactionKeptIsLeftOut()
        throws Exception {
        cloud.evidenceKeysFailure = new IOException("Down");
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        cloud.evidenceKeysFailure = null;
        CountDownLatch recorded = new CountDownLatch(1);
        cloud.beforeEvidenceKeys = () -> {
            try {
                assertTrue(recorded.await(1, TimeUnit.MINUTES));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        HumanConfidencePage page = engine.newHumanConfidencePage();
        Exception error =
            new IllegalStateException("Quoted " + page.getTransaction());
        OwnElement[] own = new OwnElement[1];
        own[0] = new OwnElement(logger, data -> {
            try {
                data.addError(error, own[0]);
            } finally {
                recorded.countDown();
            }
            throw error;
        });
        String shown = shownFor(
            pageEvidence(page),
            Collections.singletonList(
                new FlowElement<?, ?>[] { engine, own[0] }),
            page.getTransaction());
        assertEquals(
            5, shown.split("Quoted \\[hidden\\]", -1).length, shown);
        assertEquals(
            page.getTransaction(), dataRequest("json").get("transaction"));
    }

    /**
     * A transaction or a challenge the request came with is left out, under
     * any prefix and in any letter case, and so is one that only the view of
     * the web request holds.
     */
    @Test
    public void Process_TransactionInTheEvidence_IsLeftOut()
        throws Exception {
        for (String key : new String[] {
                "query.transaction", "query.challenge", "header.Transaction",
                "cookie.CHALLENGE", "other.tRansaction", "transaction" }) {
            for (boolean viewed : new boolean[] { false, true }) {
                Map<String, Object> evidence =
                    Collections.singletonMap(key, "Came-With-01");
                String shown = shownFor(
                    viewed ?
                        Collections.singletonMap(
                            "server.http-request", evidence) :
                        evidence,
                    Arrays.asList(
                        buildWithKey(ESCAPED_KEY),
                        OwnElement.failing(
                            logger, new IOException("Quoted came-with-01"))),
                    "came-with-01");
                assertTrue(shown.contains("Quoted [hidden]"), key + shown);
            }
        }
    }

    /** An Evidence value that can't be read as text. */
    private static final class UnreadableValue {
        @Override
        public String toString() {
            throw new IllegalStateException("No text.");
        }
    }

    /** The other values are left out where one can't be read as text. */
    @Test
    public void Process_EvidenceValueThatThrows_TheOthersAreLeftOut()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        Map<String, Object> evidence = pageEvidence(page);
        evidence.put("a.transaction", new UnreadableValue());
        evidence.put("z.transaction", new UnreadableValue());
        String shown = shownFor(
            evidence,
            Arrays.asList(
                OwnElement.failing(logger, new IOException("Quoted " +
                    ESCAPED_KEY + " " + SEALED + " " +
                    page.getTransaction())),
                engine),
            "SECRET", SEALED, page.getTransaction());
        assertTrue(
            shown.contains("Quoted [hidden] [hidden] [hidden]"), shown);

        // The page id is a value too.
        evidence.put(
            CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE,
            new UnreadableValue());
        shown = shownFor(
            evidence,
            Arrays.asList(
                OwnElement.failing(logger, new IOException(
                    "Quoted " + ESCAPED_KEY + " " + SEALED)),
                engine),
            "SECRET", SEALED);
        assertTrue(shown.contains("Quoted [hidden] [hidden]"), shown);
    }

    /**
     * An element of the caller's own whose errorLogText throws leaves the
     * text as it was, and the engine still leaves the values out of it.
     */
    @Test
    public void Process_ErrorLogTextOfAnotherElementThrows_ValuesAreLeftOut()
        throws Exception {
        for (boolean first : new boolean[] { true, false }) {
            CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);
            FlowElement<?, ?> own = new SecondEngine(
                logger, engine, new IOException("Quoted " + ESCAPED_KEY)) {
                @Override
                protected String errorLogText(
                    String text,
                    FlowData data,
                    Throwable error,
                    FlowElement<?, ?> element) {
                    throw new IllegalStateException("No text.");
                }
            };
            String shown = shownFor(
                Collections.emptyMap(),
                first ? Arrays.asList(own, engine) :
                    Arrays.asList(engine, own),
                "SECRET");
            assertTrue(shown.contains("Quoted [hidden]"), shown);
        }
    }

    /**
     * The error the Pipeline throws for the errors of its elements has a
     * message with none of the values, and holds each error as it was.
     */
    @Test
    public void Process_ErrorsNotSuppressed_TheMessageHasNoValues()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        String quoted = "Quoted " + ESCAPED_KEY + " " + SEALED + " " +
            page.getTransaction();
        Exception error = new IOException(quoted);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(OwnElement.failing(logger, error))
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            for (Map.Entry<String, Object> entry :
                    pageEvidence(page).entrySet()) {
                data.addEvidence(entry.getKey(), entry.getValue());
            }
            AggregateException thrown =
                assertThrows(AggregateException.class, data::process);
            for (String value : new String[] {
                    "SECRET", SEALED, page.getTransaction() }) {
                assertFalse(thrown.toString().contains(value));
            }
            assertEquals(1, thrown.getSuppressed().length);
            assertSame(error, thrown.getSuppressed()[0]);
            assertEquals(quoted, error.getMessage());
        }
    }

    /**
     * With two engines in one Pipeline, each leaves out its own License Key
     * and the transaction it keeps, whichever of them the page is from.
     */
    @Test
    public void Process_TwoEngines_TheValuesOfBothAreLeftOut()
        throws Exception {
        for (int from = 0; from < 2; from++) {
            CloudRequestEngineDefault[] engines = {
                (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY),
                (CloudRequestEngineDefault) buildWithKey("OTHERKEY98765") };
            HumanConfidencePage page = engines[from].newHumanConfidencePage();
            Exception error = new IOException("Quoted " + ESCAPED_KEY +
                " OTHERKEY98765 " + SEALED + " " + page.getTransaction());
            for (int place = 0; place <= 2; place++) {
                List<Object> elements =
                    new ArrayList<>(Arrays.asList(engines));
                elements.add(place, OwnElement.failing(logger, error));
                String shown = shownFor(
                    pageEvidence(page),
                    elements,
                    "SECRET", "OTHERKEY", SEALED, page.getTransaction());
                assertTrue(
                    shown.contains(
                        "Quoted [hidden] [hidden] [hidden] [hidden]"),
                    shown);
                page = engines[from].newHumanConfidencePage();
                error = new IOException("Quoted " + ESCAPED_KEY +
                    " OTHERKEY98765 " + SEALED + " " + page.getTransaction());
            }
        }
    }

    /**
     * The License Keys of both engines are found before any other value, so
     * a transaction that is one character of a key leaves the key whole to be
     * left out, whichever engine is first and in a parallel group too.
     */
    @Test
    public void Process_TwoEngines_BothKeysAreFoundFirst() throws Exception {
        CloudRequestEngine one = buildWithKey(ESCAPED_KEY);
        CloudRequestEngine two = buildWithKey("OTHERKEY98765");
        Map<String, Object> evidence = new HashMap<>();
        for (String[] key : new String[][] {
                { "OTHERKEY98765", "9" }, { ESCAPED_KEY, "Y" } }) {
            evidence.put("query.transaction", key[1]);
            FlowElement<?, ?> own = OwnElement.failing(
                logger, new IOException("Quoted " + key[0] + "."));
            for (List<?> elements : Arrays.asList(
                    Arrays.asList(one, two, own),
                    Arrays.asList(two, one, own),
                    Arrays.asList(own, one, two),
                    Arrays.asList(
                        one, new FlowElement<?, ?>[] { two, own }))) {
                String shown = shownFor(evidence, elements);
                // The log entry and the page's message.
                assertEquals(
                    3,
                    shown.split("Quoted \\[hidden\\]\\.", -1).length,
                    shown);
            }
            one = buildWithKey(ESCAPED_KEY);
            two = buildWithKey("OTHERKEY98765");
        }
    }

    /**
     * The transaction either engine keeps is left out whole where the
     * request has parts of it as values, in both orders, wherever the element
     * that fails is, and with a sealed result or without one. An error the
     * engine makes for a reader has it left out whole too.
     */
    @Test
    public void Process_TwoEngines_TransactionKeptIsLeftOutWhole()
        throws Exception {
        for (int from = 0; from < 2; from++) {
            CloudRequestEngineDefault[] engines = {
                (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY),
                (CloudRequestEngineDefault) buildWithKey("OTHERKEY98765") };
            for (int run = 0; run < 12; run++) {
                boolean sealed = run < 6;
                HumanConfidencePage page =
                    engines[from].newHumanConfidencePage();
                String kept = page.getTransaction();
                Map<String, Object> evidence = pageEvidence(page);
                if (sealed == false) {
                    evidence.remove(CloudRequestEngineDefault
                        .SEALED_HUMAN_CONFIDENCE_EVIDENCE);
                }
                evidence.put("query.transaction", kept.substring(4, 6));
                evidence.put("cookie.challenge", kept.substring(11, 13));
                IOException error = new IOException("= " + kept + " =");
                List<Object> elements = new ArrayList<>(
                    run % 2 == 0 ?
                        Arrays.asList(engines[0], engines[1]) :
                        Arrays.asList(engines[1], engines[0]));
                elements.add(
                    run % 6 / 2, OwnElement.failing(logger, error));
                // Reading it leaves it kept, so it's found the second time
                // where no request took it.
                for (int i = 0; i < (sealed ? 1 : 2); i++) {
                    String shown = shownFor(evidence, elements);
                    assertEquals(
                        3, shown.split("= \\[hidden\\] =", -1).length, shown);
                }
            }

            HumanConfidencePage page = engines[from].newHumanConfidencePage();
            String kept = page.getTransaction();
            Map<String, Object> evidence = pageEvidence(page);
            evidence.put("query.transaction", kept.substring(4, 6));
            cloud.dataFailure = new IOException("= " + kept + " =");
            String[] read = new String[1];
            FlowElement<?, ?> reader = new OwnElement(logger, data ->
                read[0] = assertThrows(
                    RuntimeException.class,
                    () -> data.getFromElement(engines[0]).getJsonResponse())
                    .getMessage());
            shownFor(
                evidence, Arrays.asList(engines[0], reader, engines[1]));
            assertEquals("= [hidden] =", read[0]);
            cloud.dataFailure = null;
        }
    }

    /**
     * The engine's own error for a reader has the key of another engine left
     * out whole, where a transaction is one character of it.
     */
    @Test
    public void Process_TwoEngines_OtherKeyIsLeftOutWhole()
        throws Exception {
        CloudRequestEngine one = buildWithKey(ESCAPED_KEY);
        CloudRequestEngine two = buildWithKey("OTHERKEY98765");
        cloud.dataFailure = new IOException("Quoted OTHERKEY98765.");
        String[] read = new String[1];
        FlowElement<?, ?> reader = new OwnElement(logger, data ->
            read[0] = assertThrows(
                RuntimeException.class,
                () -> data.getFromElement(one).getJsonResponse())
                .getMessage());
        shownFor(
            Collections.singletonMap("query.transaction", "9"),
            Arrays.asList(one, reader, two));
        assertEquals("Quoted [hidden].", read[0]);
    }

    /**
     * Where the values can't be read from the Evidence, the log entry and the
     * page's message are a fixed text, with an engine and without one.
     */
    @Test
    public void Process_ValuesCannotBeRead_FixedTextIsGiven()
        throws Exception {
        Map<String, Object> unreadable = new HashMap<String, Object>() {
            private static final long serialVersionUID = 1L;

            @Override
            public java.util.Set<Map.Entry<String, Object>> entrySet() {
                throw new IllegalStateException("No entries.");
            }
        };
        for (FlowElement<?, ?> element : new FlowElement<?, ?>[] {
                buildWithKey(ESCAPED_KEY),
                new HumanConfidenceElementBuilder(loggerFactory).build() }) {
            Map<String, Object> evidence = new HashMap<>();
            evidence.put("server.http-request", unreadable);
            evidence.put("query.transaction", "Trans-0001");
            String shown = shownFor(
                evidence,
                Arrays.asList(
                    element,
                    OwnElement.failing(logger, new IOException(
                        "Quoted " + ESCAPED_KEY + " Trans-0001"))),
                "SECRET", "Trans-0001", "Quoted");
            // The engine's own request fails for the same reason.
            assertEquals(
                element instanceof CloudRequestEngine ? 5 : 3,
                shown.split("The error could not be printed\\.", -1).length,
                shown);
        }
    }

    /**
     * The sealed result and the transaction are hidden in the warning for
     * Evidence that conflicts, whichever key they are under, whether or not
     * the request sends them, and where only the web request's view has them.
     * So is the transaction kept for the page.
     */
    @Test
    public void Process_ConflictWarning_ValuesAreHidden()
        throws Exception {
        when(logger.isWarnEnabled()).thenReturn(true);
        for (String key : new String[] {
                "query.humanconfidence", "header.humanconfidence",
                "query.transaction", "query.challenge", null }) {
            for (boolean viewed : new boolean[] { false, true }) {
                // With no License Key, nothing is redeemed.
                CloudRequestEngineDefault engine = (CloudRequestEngineDefault)
                    build(builder().setResourceKey(RESOURCE_KEY));
                HumanConfidencePage page = engine.newHumanConfidencePage();
                String value =
                    key == null ? page.getTransaction() : "Value-0001";
                Map<String, Object> named = Collections.singletonMap(
                    key == null ?
                        CloudRequestEngineDefault
                            .HUMAN_CONFIDENCE_PAGE_EVIDENCE :
                        key,
                    key == null ? page.getId() : value);
                Map<String, Object> evidence = new HashMap<>(
                    viewed && key != null ?
                        Collections.singletonMap(
                            "server.http-request", named) :
                        named);
                evidence.put("cookie.51D_x", value);
                evidence.put("header.51D_x", "a " + value);
                cloud.calls.clear();

                String shown = shownFor(
                    evidence, Collections.singletonList(engine), value);

                assertTrue(shown.contains(
                    "'header.51D_x' evidence conflicts with 'cookie.51D_x'"),
                    key + shown);
                Map<String, String> sent =
                    dataRequest(RESOURCE_KEY + ".json");
                assertEquals("a " + value, sent.get("51D_x"));
                assertFalse(sent.containsKey("transaction"));
                assertFalse(sent.containsKey("challenge"));
            }
        }
    }

    /**
     * An error of another element with an engine that has no License Key, and
     * nothing in the Evidence to leave out, is logged with all it says.
     */
    @Test
    public void Process_NothingToLeaveOut_LoggedWithAllItSays()
        throws Exception {
        Exception error = new IllegalStateException("no route");
        String shown = shownFor(
            Collections.emptyMap(),
            Arrays.asList(
                build(builder().setResourceKey(RESOURCE_KEY)),
                OwnElement.failing(logger, error)));
        assertTrue(shown.contains(printed(error).trim()), shown);
    }

    /**
     * With no Cloud Request Engine, the Human Confidence element leaves out
     * every sealed result, transaction, and challenge in the Evidence.
     */
    @Test
    public void Process_NoRequestEngine_ValuesInTheEvidenceAreLeftOut()
        throws Exception {
        Map<String, Object> evidence = new HashMap<>();
        evidence.put("query.humanconfidence", SEALED);
        evidence.put("header.HumanConfidence", "Other-Sealed");
        evidence.put("query.transaction", "Trans-0001");
        evidence.put("cookie.Challenge", "Chall-0002");
        FlowElement<?, ?> own = OwnElement.failing(
            logger,
            new IOException("Quoted " + SEALED +
                " Other-Sealed Trans-0001 Chall-0002"));
        FlowElement<?, ?> derived =
            new HumanConfidenceElementBuilder(loggerFactory).build();
        for (boolean first : new boolean[] { true, false }) {
            String shown = shownFor(
                evidence,
                first ? Arrays.asList(own, derived) :
                    Arrays.asList(derived, own),
                SEALED, "Other-Sealed", "Trans-0001", "Chall-0002");
            assertTrue(
                shown.contains("Quoted [hidden] [hidden] [hidden] [hidden]"),
                shown);
        }
    }

    /**
     * With a Cloud Request Engine, the Human Confidence element leaves the
     * text to it, so the License Key's places are still found first.
     */
    @Test
    public void Process_ElementBeforeTheRequestEngine_KeyIsFoundFirst()
        throws Exception {
        CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);
        FlowElement<?, ?> derived =
            new HumanConfidenceElementBuilder(loggerFactory)
                .setRequestEngine(engine).build();
        FlowElement<?, ?> own = OwnElement.failing(
            logger, new IOException("Quoted " + ESCAPED_KEY + "."));
        Map<String, Object> evidence =
            Collections.singletonMap("query.transaction", "KEY");
        for (Object holder : new Object[] {
                engine, new FlowElement<?, ?>[] { engine } }) {
            String shown = shownFor(
                evidence, Arrays.asList(derived, holder, own), "SECRET");
            assertTrue(shown.contains("Quoted [hidden]."), shown);
        }
    }

    /**
     * The engine's own error has the sealed result left out of its log entry
     * where another element gives it on, as it is, as the engine gives it to
     * a reader, or as the cause of an error of its own.
     */
    @Test
    public void Process_ErrorOfTheEngineGivenOn_SealedResultIsLeftOut()
        throws Exception {
        when(logger.isErrorEnabled()).thenReturn(true);
        String sealed = "Sealed+Result/0001=";
        for (Exception own : clientErrors(ESCAPED_KEY + " and " + sealed)) {
            cloud.dataFailure = own;
            for (Exception given : new Exception[] {
                    own, null, new IllegalStateException("Again", own) }) {
                String entries = entriesWith(
                    buildWithKey(ESCAPED_KEY), given, sealed);
                assertFalse(entries.contains(sealed), entries);
                assertTrue(
                    entries.contains("[hidden] and [hidden]"), entries);
            }
        }
    }

    /**
     * The key is hidden in the products, the discovery state, and the evidence
     * keys, whichever characters are escaped.
     */
    @Test
    public void Discovery_KeyIsEscapedAnyWay_Hidden() throws Exception {
        for (String sent : ESCAPED) {
            cloud.propertiesResponse =
                "{\"Products\":{\"device\":{\"DataTier\":\"t\"," +
                "\"Properties\":[{\"Name\":\"IsMobile\"," +
                "\"Type\":\"Boolean\"," +
                "\"Category\":\"For " + sent + "\"}]}}}";
            cloud.evidenceKeysResponse = "[\"query." + sent + "\"]";

            CloudRequestEngine engine = buildWithKey(ESCAPED_KEY);

            assertEquals(
                "For [hidden]",
                engine.getPublicProperties().get("device").properties.get(0)
                    .category);
            CloudDiscoveryState state =
                ((CloudRequestEngineDefault) engine).getDiscoveryState();
            assertFalse(state.getAccessibleProperties().contains("12"));
            assertEquals(
                Arrays.asList("query.[hidden]"), state.getEvidenceKeys());
        }
        // A key of digits as a number.
        cloud.propertiesResponse = cloud.propertiesResponse.replaceAll(
            "\"For .*\"", "1234567890");
        assertEquals(
            "[hidden]",
            buildWithKey("1234567890").getPublicProperties().get("device")
                .properties.get(0).category);
    }

    /**
     * Text that isn't JSON, and characters outside ASCII, are searched too.
     */
    @Test
    public void Hide_OtherText_Hidden() {
        HiddenText hidden = new HiddenText("caf\u00e9 \ud83d\ude00/1");
        for (String sent : new String[] {
                "caf\u00e9 \ud83d\ude00/1",
                "CAF%C3%A9+%F0%9F%98%80%2F1",
                "caf\\u00E9\\u0020\\uD83D\\uDE00\\/1",
                "caf%c3%a9\\u0020\ud83d\ude00\\u002F1" }) {
            assertEquals("a [hidden] b", hidden.hide("a " + sent + " b"));
            assertEquals(
                "<p>[hidden]</p>", hidden.hideInJson("<p>" + sent + "</p>"));
            assertEquals(
                "{\"a\":\"[hidden]", hidden.hideInJson("{\"a\":\"" + sent));
        }
    }

    /**
     * Strings with quotes in them, and strings org.json reads with single
     * quotes or none.
     */
    @Test
    public void Process_UnusualStrings_Hidden() throws Exception {
        assertEquals(
            "{\"device\":{\"js\":\"a = \\\"[hidden]\\\";\"," +
                "\"b\":\"\\\"x\\\"\",\"c\":\"[hidden]\"}}",
            stored(ESCAPED_KEY,
                "{\"device\":{\"js\":\"a = \\\"SECRET/KEY+12=3\\\";\"," +
                "\"b\":\"\\\"x\\\"\",\"c\":\"SECRET/KEY+12=3\"}}"));
        for (String sent : ESCAPED) {
            assertEquals(
                "{'device':{'model':'[hidden]'}}",
                stored(ESCAPED_KEY,
                    "{'device':{'model':'" + sent + "'}}"),
                sent);
        }
        assertEquals(
            "{device:{model:[hidden]}}",
            stored("TESTKEY1", "{device:{model:TESTKEY1}}"));
    }

    /**
     * Only A to Z are compared without regard to case, in the same way
     * whatever the locale, and other letters keep their places.
     */
    @Test
    public void Hide_TurkishLocale_Hidden() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertEquals(
                "\u0130\u0130 [hidden] \u0130",
                new HiddenText("KEYISI1").hide("\u0130\u0130 keyisi1 \u0130"));
        } finally {
            Locale.setDefault(before);
        }
    }

    /** An errors list can hold a null. */
    @Test
    public void Process_ErrorIsNull_Reported() throws Exception {
        cloud.dataStatus = 400;
        cloud.dataResponse = "{\"errors\":[null]}";
        RuntimeException e = thrown(buildWithKey(ESCAPED_KEY));
        assertEquals(
            400,
            assertInstanceOf(CloudRequestException.class, e)
                .getHttpStatusCode());
    }

    /** The key is hidden in the warning for Evidence that conflicts. */
    @Test
    public void Process_ConflictWarning_KeyIsHidden()
        throws Exception {
        cloud.evidenceKeysResponse = "[\"header.51D_x\",\"cookie.51D_x\"]";
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(ESCAPED_KEY);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.51D_x", ESCAPED_KEY);
            data.addEvidence("cookie.51D_x", "SECRET%2FKEY%2B12%3D3");
            engine.getFormData(data);
            data.process();
        }
        verify(logger, times(2)).warn(
            "'header.51D_x' evidence conflicts with 'cookie.51D_x'");
        verify(logger, never()).warn(contains("12"));
    }

    /**
     * The key is hidden in an answer with each kind of escape, and an answer
     * without the key is unchanged.
     */
    @Test
    public void Process_AnswerWithEscapes_KeyIsHidden() throws Exception {
        for (String part : new String[] {
                "a", "\\n", "\\u0053", "%53", "%", "\\\\", "SECRET/KEY+12=" }) {
            StringBuilder body = new StringBuilder("{\"device\":{\"a\":\"");
            while (body.length() < 3000) {
                body.append(part);
            }
            String without = body + " \"}}";
            assertSame(without, stored(ESCAPED_KEY, without));
            assertTrue(stored(
                ESCAPED_KEY, body + " " + ESCAPED[3] + "\"}}")
                .endsWith(" [hidden]\"}}"));
        }
        // The key as the name of each member.
        String names = String.join(
            ",", Collections.nCopies(100, "\"SECRET/KEY+12=3\":1"));
        String shown =
            new HiddenText(ESCAPED_KEY).hideInJson("{" + names + "}");
        assertTrue(shown.endsWith(",\"[hidden]100\":1}"));
    }

    /**
     * The sealed result and the transaction are left out of the reason a
     * Property has no value. The License Key alone is left out of a Property's
     * own value and of a member of any other name.
     */
    @Test
    public void Process_Reason_ValuesSentAreLeftOutOfItAlone()
        throws Exception {
        CloudRequestEngineDefault engine =
            (CloudRequestEngineDefault) buildWithKey(SYMBOL_KEY);
        HumanConfidencePage page = engine.newHumanConfidencePage();
        String quoted = "= " + SEALED + " = " + page.getTransaction() + " =";
        String others = "\"model\":\"" + quoted + "\"," +
            "\"nullreasons\":\"" + quoted + "\"," +
            "\"urls\":[\"https://a.test/?license=abc\",\"" + quoted + "\"]";
        cloud.dataResponse = "{\"device\":{\"ismobile\":null," +
            "\"ismobilenullreason\":\"" + quoted + " " + SYMBOL_KEY + "\"," +
            others + ",\"id\" : null , \"IdNullReason\" : \"" + quoted +
            "\",\"list\":\"" + quoted + "\"}}";
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(pageEvidence(page));
            data.process();
            String hidden = "= [hidden] = [hidden] =";
            assertEquals(
                "{\"device\":{\"ismobile\":null," +
                    "\"ismobilenullreason\":\"" + hidden + " [hidden]\"," +
                    others + ",\"id\" : null , \"IdNullReason\" : \"" +
                    hidden + "\",\"list\":\"" + quoted + "\"}}",
                data.getFromElement(engine).getJsonResponse());
        }
        assertEquals(
            page.getTransaction(), dataRequest("json").get("transaction"));
    }

    /**
     * A transaction, a challenge, and a sealed result in the Evidence are left
     * out of a reason where nothing is redeemed, as there is no page. All else
     * is as it came.
     */
    @Test
    public void Process_ReasonWhereNothingIsRedeemed_ValuesAreLeftOut()
        throws Exception {
        for (String name : new String[] {
                "query.transaction", "cookie.challenge",
                "query.humanconfidence" }) {
            String value = name.endsWith("confidence") ? SEALED : "Value-0001";
            String others = "\"model\":\"= " + value + " =\"," +
                "\"id\":null,\"idnullreason\":\"= Other-0002 =\"}}";
            String answer = "{\"device\":{\"ismobile\":null," +
                "\"ismobilenullreason\":\"= " + value + " =\"," + others;
            cloud.dataResponse = answer;
            CloudRequestEngine engine = buildWithKey(SYMBOL_KEY);
            try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .addFlowElement(engine)
                    .build();
                 FlowData data = pipeline.createFlowData()) {
                data.addEvidence(name, value);
                data.process();
                assertEquals(
                    "{\"device\":{\"ismobile\":null," +
                        "\"ismobilenullreason\":\"= [hidden] =\"," + others,
                    data.getFromElement(engine).getJsonResponse());
            }
        }
    }

    /**
     * A request with a value that its log entries leave out is neither served
     * from the results cache nor stored in it, whether it comes before or
     * after one that has none, which is cached.
     */
    @Test
    public void Process_ValueMadeForOneRequest_NotCached() throws Exception {
        for (String name : new String[] {
                "query.transaction", "cookie.challenge",
                "query.humanconfidence",
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE }) {
            for (boolean first : new boolean[] { true, false }) {
                CloudRequestEngineDefault engine = (CloudRequestEngineDefault)
                    build(builder()
                        .setLicenseKey(SYMBOL_KEY)
                        .setCacheSize(100)
                        .setRequestedProperties("device.ismobile"));
                HumanConfidencePage page = engine.newHumanConfidencePage();
                boolean isPage = name.equals(CloudRequestEngineDefault
                    .HUMAN_CONFIDENCE_PAGE_EVIDENCE);
                String value = isPage ? page.getTransaction() : "Value-0001";
                String start = "{\"device\":{\"ismobile\":null," +
                    "\"ismobilenullreason\":\"= ";
                cloud.dataResponse = start + value + " =\"}}";
                cloud.calls.clear();
                try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                        .addFlowElement(engine)
                        .build()) {
                    boolean[] carries = first ?
                        new boolean[] { true, false, false, true } :
                        new boolean[] { false, true, false, true };
                    for (boolean carry : carries) {
                        try (FlowData data = pipeline.createFlowData()) {
                            if (carry) {
                                data.addEvidence(
                                    name, isPage ? page.getId() : value);
                            }
                            data.process();
                            assertEquals(
                                start + (carry ? "[hidden]" : value) +
                                    " =\"}}",
                                data.getFromElement(engine)
                                    .getJsonResponse(),
                                name);
                        }
                    }
                }
                // The second request with no value has the first one's.
                assertEquals(3, cloud.callsTo("json").size(), name);
            }
        }
    }

    /** A Property with a URL parameter in it is as the cloud sent it. */
    @Test
    public void Process_PropertyWithAUrlParameter_Unchanged()
        throws Exception {
        String answer = "{\"device\":{\"model\":\"?license=abc\"," +
            "\"url\":\"https://a.test/?license=abc&resource=def\"," +
            "\"modelnullreason\":\"?license=abc\"}}";
        for (String key : new String[] {
                SYMBOL_KEY, ESCAPED_KEY, "FIRSTKEY1|SECONDKEY2" }) {
            assertEquals(answer, stored(key, answer));
        }
    }
}
