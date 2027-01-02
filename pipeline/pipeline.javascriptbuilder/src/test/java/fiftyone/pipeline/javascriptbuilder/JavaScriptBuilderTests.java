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

package fiftyone.pipeline.javascriptbuilder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudPassThroughEngineBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.core.data.*;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.exceptions.PipelineDataException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.engines.fiftyone.data.SequenceData;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElement;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElement;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.javascriptbuilder.helpers.TestServer;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilder;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.stubbing.Answer;
import org.junit.jupiter.api.Assumptions;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.NoSuchDriverException;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL;
import static fiftyone.pipeline.core.Constants.EVIDENCE_QUERY_USERAGENT_KEY;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.EVIDENCE_SEQUENCE;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.EVIDENCE_SESSIONID;
import static fiftyone.pipeline.javascriptbuilder.Constants.EVIDENCE_HOST_KEY;
import static fiftyone.pipeline.javascriptbuilder.Constants.EVIDENCE_OBJECT_NAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class JavaScriptBuilderTests {
    private TestLoggerFactory loggerFactory;
    private JsonBuilder jsonBuilderElement;
    private ElementData elementDataMock;
    private FlowData flowData;
    private JavaScriptBuilderData result;
    private JavaScriptBuilderElement javaScriptBuilderElement;

    private static final Duration PAGE_LOAD_TIMEOUT = Duration.ofSeconds(60);

    private TestServer testServer;
    private static ChromeDriver driver;


    private JSONObject json;
    private Map<String, Object> evidence;
    private String protocol = "https";
    private String host = "localhost";
    private String userAgent = "iPhone";
    private String latitude = "51";
    private String longitude = "-1";
    private int sequence = 2;
    private String sessionId = "abcdefg-hijklmn-opqrst-uvwxyz";

    public JavaScriptBuilderTests() {
        ILoggerFactory internalLogger = mock(ILoggerFactory.class);
        when(internalLogger.getLogger(anyString())).thenReturn(mock(Logger.class));
        loggerFactory = new TestLoggerFactory(internalLogger);
    }

    @BeforeEach
    public void Init() throws IOException {
        flowData = mock(FlowData.class);
        jsonBuilderElement = mock(JsonBuilder.class);
        javaScriptBuilderElement = new JavaScriptBuilderElementBuilder(loggerFactory).build();
        evidence = new HashMap<>();

        List<ElementPropertyMetaData> properties = new ArrayList<>();
        properties.add(new ElementPropertyMetaDataDefault("property", jsonBuilderElement, "", String.class, true));
        doReturn(properties).when(jsonBuilderElement).getProperties();

        elementDataMock = mock(ElementData.class);
        Map<String,Object> data = new HashMap<>();
        data.put("property", "thisIsAValue" );
        doReturn(data).when(elementDataMock).asKeyMap();

        testServer = new TestServer();
        testServer.start();
        int port = testServer.getPort();

        ensureDriverAlive();
        driver.navigate().to("http://localhost:" + port + "/");
    }

    @AfterEach
    public void Cleanup() {
        json = null;
        testServer.stop();
    }

    /**
     * Start one browser for the whole class rather than one per test. Each
     * start is a chance for Chrome to hang on a CI runner, and fifteen of them
     * a run were failing nightly builds. Loading the page in {@link #Init()}
     * gives each test a fresh window, so sharing the browser is safe.
     */
    @BeforeAll
    public static void ClassInit() {
        try {
            createDriver();
        } catch (NoSuchDriverException e) {
            // Selenium Manager has no build for some platforms, Linux on ARM
            // among them, so there is no browser to drive there and these
            // tests are skipped rather than failed.
            Assumptions.assumeTrue(false,
                "No browser driver on this platform: " + e.getMessage());
        }
    }

    @AfterAll
    public static void ClassCleanup() {
        if (driver != null) {
            driver.quit();
            driver = null;
        }
    }

    private static void createDriver() {
        ChromeOptions options = new ChromeOptions();
        options.setAcceptInsecureCerts(true);
        options.addArguments(
            "--headless",
            "--no-sandbox",
            "--disable-dev-shm-usage",
            "--disable-gpu");
        driver = new ChromeDriver(options);
        // Bound a stuck navigation so it fails this test quickly rather than
        // blocking until the runner gives up on the job.
        driver.manage().timeouts().pageLoadTimeout(PAGE_LOAD_TIMEOUT);
    }

    /**
     * The driver is shared across the class, so a test that leaves Chrome
     * crashed would otherwise fail every test after it. Probe the session and
     * recreate the driver if it has died.
     */
    private static void ensureDriverAlive() {
        try {
            if (driver != null) {
                driver.getWindowHandle();
            }
        } catch (WebDriverException e) {
            try {
                driver.quit();
            } catch (WebDriverException ignored) {
                // Already gone.
            }
            driver = null;
        }
        if (driver == null) {
            createDriver();
        }
    }

    @Test
    public void Valid_Js() throws Exception {
        configureMocks();

        javaScriptBuilderElement.process(flowData);

        assertTrue(isValidFodObject(result.getJavaScript(), "device", "ismobile", true));
    }

    @Test
    public void JavaScriptBuilder_NoJson() {
        configureMocks();
        json = null;
        assertThrows(
            PipelineConfigurationException.class,
            () -> javaScriptBuilderElement.process(flowData));
    }

    /**
     * Verify that valid JavaScript is produced when there are delayed execution
     * properties in the payload.
     */
    @Test
    public void JavaScriptBuilderElement_DelayExecution() throws Exception {
        configureMocks();

        JSONObject locationData = new JSONObject();
        locationData.put("postcode", (String)null);
        locationData.put("postcodenullreason",
            "Evidence for this property has not been retrieved. Ensure the 'complete' method is called, passing the name of this property in the second parameter.");
        locationData.put("postcodeevidenceproperties", new String[] { "location.javascript" });
        locationData.put("javascript", "if (navigator.geolocation) { navigator.geolocation.getCurrentPosition(function() { // 51D replace this comment with callback function. }); }");
        locationData.put("javascriptdelayexecution", true);
        json.put("location", locationData);

        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .build();
        javaScriptBuilderElement.process(flowData);

        assertTrue(
                result.getJavaScript().contains("getEvidencePropertiesFromObject"),
            "Expected the generated JavaScript to contain the " +
                "'getEvidencePropertiesFromObject' function but it does not.");
    }

    /**
     * Verify that the JavaScript contains the Session ID and Sequence
     */
    @Test
    public void JavaScriptBuilderElement_VerifySession() throws Exception {
        configureMocks();

        // Not minified, so the declarations read as the template writes them.
        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .setMinify(false)
                        .build();
        javaScriptBuilderElement.process(flowData);

        String javaScript = result.getJavaScript();
        assertTrue(javaScript.contains(sessionId), "JavaScript does not contain expected session id '" + sessionId + "'.");
        assertTrue(javaScript.contains("var sequence = " + sequence + ";"), "JavaScript does not contain expected sequence '1'.");
    }

    /**
     * Check that the callback URL is generated correctly.
     */
    @Test
    public void JavaScriptBuilderElement_VerifyUrl() throws Exception {
        configureMocks();

        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .setEndpoint("/json")
                        .build();
        javaScriptBuilderElement.process(flowData);

        String expectedUrl = "https://localhost/json";
        String javaScript = result.getJavaScript();
        assertTrue(javaScript.contains(expectedUrl), "JavaScript does not contain expected URL '" + expectedUrl + "'.");
    }

    /**
     * Verify that parameters are set in the JavaScript payload and if the
     * query parameters are in the evidence
     */
    @ParameterizedTest
    @CsvSource(
            {"iPhone,51.12345,-1.92173272",
                    "Samsung,1.09199,2.1121121",
                    "Sony,3.123455,44.1123111"}
    )
    public void JavaScriptBuilderElement_VerifyParameters(String userAgent, String lat, String lon) throws Exception {
        this.userAgent = userAgent;
        latitude = lat;
        longitude = lon;
        configureMocks();

        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .build();
        javaScriptBuilderElement.process(flowData);
        String javaScript = result.getJavaScript();
        assertTrue(javaScript.contains(userAgent), "JavaScript does not contain expected user agent query parameter '" + userAgent + "'.");
        assertTrue(javaScript.contains(lat), "JavaScript does not contain expected latitude query parameter '" + lat + "'.");
        assertTrue(javaScript.contains(lon), "JavaScript does not contain expected longitude query parameter '" + lon + "'.");
    }

    /**
     * The script appends the session id and the sequence to its own request,
     * after taking the record of that request's inputs. That record decides
     * whether a later page view in the same tab can be served from the cached
     * response, and a session id is different on every page view, so one
     * named in the parameters would put a value in the record that can never
     * match. The cache would be thrown away and the snippets would run again
     * on every page.
     */
    @Test
    public void JavaScriptBuilderElement_ParametersExcludeSessionAndSequence()
            throws Exception {
        configureMocks();

        // Not minified, so the script is read line by line as written.
        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .setMinify(false)
                        .build();
        javaScriptBuilderElement.process(flowData);
        String javaScript = result.getJavaScript();

        // The session id is rendered on its own as well, because the script
        // appends it to its request, so only the line assigning the
        // parameters is read here.
        // Matched without naming the declaration, because the template has
        // called it both "parameters" and "renderedParameters" and a test
        // that names one of them passes or fails on which revision of the
        // template the module happens to embed rather than on the builder.
        // The line that assigns it is the one mentioning parameters with a
        // brace on it; the line that merely calls it has no brace.
        String parameters = null;
        for (String line : javaScript.split("\\r?\\n")) {
            if (line.toLowerCase().contains("parameters =")
                    && line.contains("{")) {
                assertNull(parameters,
                        "the script should assign its parameters once");
                parameters = line;
            }
        }
        assertNotNull(parameters,
                "the script should assign its parameters");

        assertFalse(parameters.contains("session-id"),
                "the session id must not be in the script's parameters, or "
                + "the record of a request's inputs can never match the next "
                + "page view's and the cached response is thrown away every "
                + "time: " + parameters);
        assertFalse(parameters.contains("sequence"),
                "the sequence must not be in the script's parameters, for "
                + "the same reason as the session id: " + parameters);
        assertTrue(parameters.contains(latitude),
                "every other query parameter is still there, or this test "
                + "would pass with no parameters at all: " + parameters);
    }

    /**
     * A request whose only query evidence is the session id and the sequence
     * leaves the script with no parameters, and the URL is still built.
     */
    @Test
    public void JavaScriptBuilderElement_NoParameters() throws Exception {
        configureMocks();
        evidence.remove(EVIDENCE_QUERY_USERAGENT_KEY);
        evidence.remove("query.latitude");
        evidence.remove("query.longitude");

        // Not minified, so the script is read line by line as written.
        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .setEndpoint("/json")
                        .setMinify(false)
                        .build();
        javaScriptBuilderElement.process(flowData);

        String javaScript = result.getJavaScript();
        assertTrue(javaScript.contains("https://localhost/json"),
                "JavaScript does not contain the expected URL.");

        // The template has named this declaration differently over time, so
        // the line is found by the word rather than the exact name.
        String parameters = null;
        for (String line : javaScript.split("\\r?\\n")) {
            if (line.toLowerCase().contains("parameters =")
                    && line.contains("{")) {
                parameters = line;
            }
        }
        assertNotNull(parameters, "the script should assign its parameters");
        assertTrue(parameters.contains("{}"),
                "JavaScript should assign empty parameters: " + parameters);
    }

    public enum ExceptionCase {

        PROPERTY_MISSING(new PropertyMissingException(), false),
        PIPELINE_DATA_EXCEPTION(new PipelineDataException(), false),
        EXCEPTION(new RuntimeException(), true),
        NONE(null, false);

        public Throwable throwable;
        public boolean expected;

        ExceptionCase(Throwable throwable, boolean expected) {
            this.throwable = throwable;
            this.expected = expected;
        }
    }

    /**
     * Check that accessing the 'Promise' property works as intended in a range of scenarios
     */
    @ParameterizedTest
    @EnumSource(ExceptionCase.class)
    public void JavaScriptBuilderElement_Promise(ExceptionCase exceptionCase) {
        configureMocks();

        switch (exceptionCase) {
            case PROPERTY_MISSING:
            case PIPELINE_DATA_EXCEPTION:
            case EXCEPTION:
                when(flowData.getAs("Promise", AspectPropertyValue.class))
                        .thenThrow(exceptionCase.throwable);
                break;
            case NONE:
                when(flowData.getAs("Promise", AspectPropertyValue.class))
                        .thenReturn(new AspectPropertyValueDefault<>("None"));
                break;
        }

        Exception thrown = null;
        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .build();
        try {
            javaScriptBuilderElement.process(flowData);
        } catch (Exception e) {
            thrown = e;
        }

        if (exceptionCase.expected) {
            assertNotNull(thrown, "Expected an exception to be visible externally but it was not.");
        } else {
            assertNull(thrown, "Did not expect an exception to be visible externally but one was.");
            assertNotNull(result.getJavaScript(), "Expected JavaScript output to be populated but it was not.");
            assertNotEquals("", "Expected JavaScript output to be populated but it was not.");
        }
    }

    /**
     * Check that the JavaScript object name can be overridden successfully.
     */
    @Test
    public void JavaScriptBuilderElement_VerifyObjName() throws Exception {
        configureMocks();
        String jsonObjName = "testObj";
        evidence.put(EVIDENCE_OBJECT_NAME, jsonObjName);

        javaScriptBuilderElement =
                new JavaScriptBuilderElementBuilder(loggerFactory)
                        .build();
        javaScriptBuilderElement.process(flowData);

        driver.executeScript(result.getJavaScript() + "; window.testObj = testObj;");
    }

    /**
     * A browser loads a page whose server makes the cloud call. The cloud
     * service gives two browserderived Properties under names made up here,
     * which only its accessible Properties give the javascript type. Both
     * reach the Flow Data, the client script runs both, and the answers they
     * work out come back together on the page's next request and go on to the
     * cloud service. The cloud service is a stand-in on this machine.
     */
    @Test
    public void ServerRoute_TheScriptRunsBothPropertiesAndSendsTheirAnswers()
            throws Exception {
        List<Map<String, String>> cloudCalls = new CopyOnWriteArrayList<>();
        List<Map<String, Object>> browserDerived = new CopyOnWriteArrayList<>();
        List<Throwable> problems = new CopyOnWriteArrayList<>();
        HttpServer cloud = HttpServer.create(
            new InetSocketAddress("127.0.0.1", 0), 0);
        HttpServer site = HttpServer.create(
            new InetSocketAddress("127.0.0.1", 0), 0);
        cloud.createContext("/", exchange ->
            answerAsCloud(exchange, cloudCalls));
        cloud.start();
        String siteHost = "localhost:" + site.getAddress().getPort();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(
                    new SequenceElementBuilder(loggerFactory).build())
                .addFlowElement(new CloudRequestEngineBuilder(loggerFactory)
                    .setResourceKey("rk")
                    .setEndpoint("http://127.0.0.1:"
                        + cloud.getAddress().getPort() + "/api/v4/")
                    .build())
                .addFlowElement(new CloudPassThroughEngineBuilder(
                    loggerFactory, "browserderived").build())
                .addFlowElement(
                    new JsonBuilderElementBuilder(loggerFactory).build())
                .addFlowElement(
                    new JavaScriptBuilderElementBuilder(loggerFactory)
                        .setEndpoint("/json").build())
                .build()) {
            site.createContext("/", exchange -> respond(exchange, "text/html",
                "<!DOCTYPE html><html><head><title>Loading</title>"
                + "<script src='/script.js'></script><script>"
                + "fod.complete(function () { document.title = 'Complete'; });"
                + "</script></head><body></body></html>"));
            site.createContext("/script.js", exchange -> serve(
                exchange, pipeline, siteHost, browserDerived, problems));
            site.createContext("/json", exchange -> serve(
                exchange, pipeline, siteHost, browserDerived, problems));
            site.start();

            driver.navigate().to("http://" + siteHost + "/");
            long start = System.nanoTime();
            while ("Complete".equals(driver.getTitle()) == false
                    && problems.isEmpty()
                    && System.nanoTime() - start
                        < PAGE_LOAD_TIMEOUT.toNanos()) {
                Thread.sleep(50);
            }

            assertEquals(Collections.emptyList(), problems);
            assertEquals("Complete", driver.getTitle(),
                "The cloud service was sent " + cloudCalls);
            assertEquals(2, browserDerived.size());
            assertEquals(script("51D_first", "40 + 2"),
                value(browserDerived.get(0), FIRST_CHECK));
            assertEquals(script("51D_second", "50 + 7"),
                value(browserDerived.get(0), SECOND_CHECK));
            assertEquals(2, cloudCalls.size(), cloudCalls.toString());
            assertNull(cloudCalls.get(0).get("51D_first"));
            assertNull(cloudCalls.get(0).get("51D_second"));
            assertEquals("42", cloudCalls.get(1).get("51D_first"),
                cloudCalls.toString());
            assertEquals("57", cloudCalls.get(1).get("51D_second"),
                cloudCalls.toString());
            assertEquals(cloudCalls.get(0).get("session-id"),
                cloudCalls.get(1).get("session-id"));
        } finally {
            driver.manage().deleteAllCookies();
            site.stop(0);
            cloud.stop(0);
        }
    }

    /** The names of the two Properties, which no package knows. */
    private static final String FIRST_CHECK = "FirstMadeUpCheck";
    private static final String SECOND_CHECK = "SecondMadeUpCheck";

    /**
     * A JavaScript Property that works out its answer in the browser and
     * stores it under the name given.
     */
    private static String script(String name, String sum) {
        return "var answer = " + sum + "; document.cookie = \"" + name
            + "=\" + answer; "
            + "// 51D replace this comment with callback function.";
    }

    /** The text of a Property's value, which has the javascript type. */
    private static String value(Map<String, Object> values, String name) {
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return assertInstanceOf(JavaScript.class,
                    ((AspectPropertyValue<?>) entry.getValue()).getValue())
                    .toString();
            }
        }
        return null;
    }

    /** The stand-in for the cloud service, which keeps each JSON call. */
    private static void answerAsCloud(
            HttpExchange exchange,
            List<Map<String, String>> cloudCalls) throws IOException {
        String path = exchange.getRequestURI().getPath();
        JSONObject answer = new JSONObject();
        if (path.endsWith("evidencekeys")) {
            respond(exchange, "application/json", "[\"header.User-Agent\"]");
            return;
        }
        if (path.endsWith("accessibleproperties")) {
            List<JSONObject> properties = new ArrayList<>();
            for (String name : new String[] { FIRST_CHECK, SECOND_CHECK }) {
                properties.add(new JSONObject()
                    .put("Name", name)
                    .put("Type", "JavaScript")
                    .put("Category", "Browser"));
            }
            answer.put("Products", new JSONObject().put("browserderived",
                new JSONObject()
                    .put("DataTier", "t")
                    .put("Properties", properties)));
        } else {
            Map<String, String> form = form(exchange);
            cloudCalls.add(form);
            JSONObject element = new JSONObject();
            if (form.containsKey("51D_first") == false) {
                element.put(FIRST_CHECK.toLowerCase(),
                    script("51D_first", "40 + 2"));
                element.put(SECOND_CHECK.toLowerCase(),
                    script("51D_second", "50 + 7"));
            }
            answer.put("browserderived", element);
        }
        respond(exchange, "application/json", answer.toString());
    }

    /**
     * Processes a request to the page's server, whose form is the Evidence
     * as a web integration adds it, and sends the script or the JSON.
     */
    private static void serve(
            HttpExchange exchange,
            Pipeline pipeline,
            String siteHost,
            List<Map<String, Object>> browserDerived,
            List<Throwable> problems) throws IOException {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence(EVIDENCE_HOST_KEY, siteHost);
            data.addEvidence(EVIDENCE_PROTOCOL, "http");
            data.addEvidence("header.user-agent",
                exchange.getRequestHeaders().getFirst("User-Agent"));
            for (Map.Entry<String, String> field
                    : form(exchange).entrySet()) {
                String key = "query." + field.getKey();
                if (pipeline.getEvidenceKeyFilter().include(key)) {
                    data.addEvidence(key, field.getValue());
                }
            }
            data.process();
            browserDerived.add(new HashMap<>(
                data.get("browserderived").asKeyMap()));
            if (exchange.getRequestURI().getPath().equals("/json")) {
                respond(exchange, "application/json",
                    data.get(JsonBuilderData.class).getJson());
            } else {
                respond(exchange, "text/javascript",
                    data.get(JavaScriptBuilderData.class).getJavaScript());
            }
        } catch (Exception e) {
            problems.add(e);
            exchange.close();
        }
    }

    private static void respond(
            HttpExchange exchange,
            String type,
            String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set(
            "Content-Type", type + "; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** The fields of a request's form body. */
    private static Map<String, String> form(HttpExchange exchange)
            throws IOException {
        Map<String, String> fields = new HashMap<>();
        String body = new String(
            exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                fields.put(
                    URLDecoder.decode(pair.substring(0, equals), "UTF-8"),
                    URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
            }
        }
        return fields;
    }

    private boolean isValidFodObject(String javaScript, String key, String property, Object value) {
        driver.executeScript(javaScript + "; window.fod = fod;");
        Object res = driver.executeScript("return fod." + key + "." + property + ";");

        return res.toString().equals(value.toString());
    }

    private void configureMocks() {
        if (json == null) {
            json = new JSONObject();

            JSONObject device = new JSONObject();
            device.put("ismobile", true);
            device.put("browsername", JSONObject.NULL);

            json.put("device", device);
            json.put("nullValueReasons", new JSONObject().put("device.browsername", "property missing"));
        }

        doAnswer((Answer<Object>) invocation -> {
            JsonBuilderData result = mock(JsonBuilderData.class);
            if (json != null) {
                when(result.getJson()).thenReturn(json.toString(0));
            } else {
                when(result.getJson()).thenThrow(new PipelineDataException("nope"));
            }
            return result;
        }).when(flowData).get(JsonBuilderData.class);

        evidence.put(EVIDENCE_HOST_KEY, host);
        evidence.put(EVIDENCE_PROTOCOL, protocol);
        evidence.put(EVIDENCE_SEQUENCE, sequence);
        evidence.put(EVIDENCE_SESSIONID, sessionId);
        evidence.put(EVIDENCE_QUERY_USERAGENT_KEY, userAgent);
        evidence.put("query.latitude", latitude);
        evidence.put("query.longitude", longitude);

        Evidence evidenceObj = mock(Evidence.class);
        when(evidenceObj.asKeyMap()).thenReturn(evidence);
        when(flowData.getEvidence()).thenReturn(evidenceObj);
        when(flowData.getEvidenceKeyFilter()).thenReturn(
            new EvidenceKeyFilterWhitelist(new ArrayList<>(evidence.keySet())));
        when(flowData.tryGetEvidence(anyString(), any())).thenAnswer(
                invocation -> {
                    TryGetResult<Object> getResult = new TryGetResult<>();
                    if (evidence.containsKey((String) invocation.getArgument(0))) {
                        getResult.setValue(evidence.get((String) invocation.getArgument(0)));
                    }
                    return getResult;
                }
        );

        when(flowData.get(anyString())).thenReturn(elementDataMock);

        // The Sequence Element's data, which is where the builder reads the
        // session id and the sequence from, as a web integration's
        // pipeline holds it.
        ElementData sequenceData = mock(ElementData.class);
        when(sequenceData.get(SequenceData.SESSION_ID_PROPERTY_NAME))
            .thenReturn(sessionId);
        when(sequenceData.get(SequenceData.SEQUENCE_PROPERTY_NAME))
            .thenReturn(sequence);
        when(flowData.getDataKeys()).thenReturn(Collections.singletonList(
            SequenceElement.DEFAULT_ELEMENT_DATA_KEY));
        when(flowData.get(SequenceElement.DEFAULT_ELEMENT_DATA_KEY))
            .thenReturn(sequenceData);

        doReturn(new AspectPropertyValueDefault<>("None"))
            .when(flowData).getAs(anyString(), any());

        doAnswer((Answer<Object>) invocation -> {
            FlowElement.DataFactory<JavaScriptBuilderData> factory =
                    invocation.getArgument(1);
            result = factory.create(flowData);
            return result;
        }).when(flowData).getOrAdd(anyString(), any());
    }
}
