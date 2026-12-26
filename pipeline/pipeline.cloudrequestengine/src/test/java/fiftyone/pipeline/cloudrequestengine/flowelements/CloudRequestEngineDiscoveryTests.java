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

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.cloudrequestengine.CloudDiscoveryState;
import fiftyone.pipeline.cloudrequestengine.CloudRequestException;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.MessageDiscoveryDeferred;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The Cloud Request Engine fetches its accessible properties and accepted
 * Evidence keys when it is built. A 4xx answer to either fails the build.
 * Any other failure is logged as one warning, the build completes, and
 * processing fetches what is missing before it sends a data request.
 */
public class CloudRequestEngineDiscoveryTests {

    private static final String PROPERTIES = "accessibleproperties";
    private static final String EVIDENCE_KEYS = "evidencekeys";
    private static final String DATA = "json";

    private static final String PROPERTIES_BODY =
        "{\"Products\": {\"device\": {\"DataTier\": \"tier\", " +
            "\"Properties\": [{\"Name\": \"IsMobile\", \"Type\": \"Boolean\"," +
            " \"Category\": \"Device\"}]}}}";
    private static final String EVIDENCE_KEYS_BODY =
        "[\"query.User-Agent\", \"header.User-Agent\"]";
    private static final String DATA_BODY = "{\"device\": {\"ismobile\": true}}";

    /**
     * A failure that is not an HTTP status, such as a refused connection.
     */
    private static final int UNREACHABLE = -1;

    /**
     * A failure where the request hangs until the timeout.
     */
    private static final int TIMES_OUT = -2;

    /**
     * A 200 answer whose body cannot be read.
     */
    private static final int UNREADABLE = -3;

    private static final int TIMEOUT_SECONDS = 3;

    /**
     * How long a discovery request waits for the other one to start.
     */
    private static final int WAIT_SECONDS = 5;

    /**
     * The timeout the page's Configuration options table and .NET give.
     */
    private static final int DEFAULT_TIMEOUT_SECONDS = 2;

    private TestLoggerFactory loggerFactory;
    private HttpClient httpClient;
    private final Map<String, Integer> requests = new ConcurrentHashMap<>();
    private final Map<String, Integer> answers = new HashMap<>();

    /**
     * The endpoints whose answer has no body, which HttpClientDefault reads
     * as an empty answer.
     */
    private final Set<String> noBody = new HashSet<>();

    /**
     * A body to answer with in place of the usual one, by endpoint.
     */
    private final Map<String, String> bodies = new HashMap<>();
    private final List<HttpURLConnection> connections =
        Collections.synchronizedList(new ArrayList<HttpURLConnection>());

    /**
     * When set, each discovery request waits until the other has started,
     * so the two only complete if they are made at once.
     */
    private volatile CountDownLatch bothDiscoveryRequests = null;

    @BeforeEach
    public void init() throws IOException {
        ILoggerFactory internal = mock(ILoggerFactory.class);
        when(internal.getLogger(anyString())).thenReturn(mock(Logger.class));
        loggerFactory = new TestLoggerFactory(internal);
        answers.put(PROPERTIES, 200);
        answers.put(EVIDENCE_KEYS, 200);
        answers.put(DATA, 200);

        // The default client, which reads an answer with no body as empty.
        httpClient = mock(HttpClientDefault.class);
        when(httpClient.connect(any(URL.class))).thenAnswer(invocation -> {
            URL url = invocation.getArgument(0);
            String name = endpoint(url);
            requests.merge(name, 1, Integer::sum);
            CountDownLatch latch = bothDiscoveryRequests;
            if (latch != null && name.equals(DATA) == false) {
                latch.countDown();
                if (latch.await(WAIT_SECONDS, TimeUnit.SECONDS) == false) {
                    throw new SocketTimeoutException(
                        "The other discovery request was not made");
                }
            }
            int answer = answers.get(name);
            if (answer == UNREACHABLE) {
                throw new ConnectException("Connection refused");
            }
            HttpURLConnection connection = mock(HttpURLConnection.class);
            when(connection.getURL()).thenReturn(url);
            when(connection.getResponseCode())
                .thenReturn(answer < 0 ? 200 : answer);
            when(connection.getHeaderFields())
                .thenReturn(new HashMap<String, List<String>>());
            connections.add(connection);
            return connection;
        });
        when(httpClient.getResponseString(
            any(HttpURLConnection.class), anyMap()))
            .thenAnswer(invocation -> body(invocation.getArgument(0)));
        when(httpClient.getResponseString(any(HttpURLConnection.class)))
            .thenAnswer(invocation -> body(invocation.getArgument(0)));
        when(httpClient.postData(
            any(HttpURLConnection.class), anyMap(), any(byte[].class)))
            .thenAnswer(invocation -> body(invocation.getArgument(0)));
    }

    /**
     * In the normal case the built engine is ready. Both lists are fetched
     * once, at build, and processing sends only the data request.
     */
    @Test
    public void Build_FetchesBothLists() throws Exception {
        CloudRequestEngine engine = build();

        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
        assertEquals(0, requests(DATA), "json");
        assertNotNull(engine.getPublicProperties());
        assertTrue(engine.getPublicProperties().containsKey("device"));
        assertTrue(engine.getEvidenceKeyFilter().include("header.user-agent"));
        assertEquals(0, warnings().size(), warnings().toString());

        process(engine, false);

        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
        assertEquals(1, requests(DATA), "json");
    }

    private static Stream<Arguments> definitiveFailures() {
        List<Arguments> arguments = new ArrayList<>();
        for (int status : new int[] { 400, 401, 403, 404, 408 }) {
            arguments.add(Arguments.of(PROPERTIES, status));
            arguments.add(Arguments.of(EVIDENCE_KEYS, status));
        }
        return arguments.stream();
    }

    /**
     * A 4xx answer to either request, other than a 429, is a definitive
     * configuration error, which fails the build once both requests have
     * been made.
     */
    @ParameterizedTest(name = "{1} from {0}")
    @MethodSource("definitiveFailures")
    public void Build_4xx_FailsTheBuild(String endpoint, int status) {
        answers.put(endpoint, status);

        CloudRequestException error =
            assertThrows(CloudRequestException.class, this::build);

        assertEquals(status, error.getHttpStatusCode());
        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
    }

    /**
     * A 4xx answer fails the build even when its body is not JSON, such as
     * an error page from a proxy, because the status alone makes it
     * definitive.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = { PROPERTIES, EVIDENCE_KEYS })
    public void Build_4xxWithBodyNotJson_FailsTheBuild(String endpoint) {
        answers.put(endpoint, 403);
        bodies.put(endpoint, "<html>Forbidden</html>");

        CloudRequestException error =
            assertThrows(CloudRequestException.class, this::build);

        assertEquals(403, error.getHttpStatusCode());
        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
    }

    /**
     * A 4xx answer fails the build even when the other request failed in a
     * way that can pass.
     */
    @Test
    public void Build_4xxAndTransient_FailsTheBuild() {
        answers.put(PROPERTIES, 503);
        answers.put(EVIDENCE_KEYS, 403);

        CloudRequestException error =
            assertThrows(CloudRequestException.class, this::build);

        assertEquals(403, error.getHttpStatusCode());
    }

    private static Stream<Arguments> transientFailures() {
        return Stream.of(
            Arguments.of("500 from accessibleproperties", 500, 200),
            Arguments.of("503 from evidencekeys", 200, 503),
            Arguments.of("502 from both", 502, 502),
            Arguments.of("unreadable accessibleproperties", UNREADABLE, 200),
            Arguments.of("unreadable evidencekeys", 200, UNREADABLE),
            Arguments.of("connection refused to both", UNREACHABLE, UNREACHABLE),
            Arguments.of("timeout on evidencekeys", 200, TIMES_OUT),
            Arguments.of("429 from accessibleproperties", 429, 200),
            Arguments.of("429 from evidencekeys", 200, 429));
    }

    /**
     * Any other failure, the service unreachable, a timeout, a 5xx answer, a
     * 429, which says the service is limiting the rate of requests for now
     * (RFC 6585 section 4), or a body that cannot be read, is logged as one
     * warning and the build completes.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("transientFailures")
    public void Build_TransientFailure_CompletesWithOneWarning(
        String name,
        int propertiesAnswer,
        int evidenceKeysAnswer) throws Exception {
        answers.put(PROPERTIES, propertiesAnswer);
        answers.put(EVIDENCE_KEYS, evidenceKeysAnswer);

        CloudRequestEngine engine = build();

        assertNotNull(engine);
        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
        assertEquals(1, warnings().size(), warnings().toString());
    }

    /**
     * A 429 or 5xx with no body completes the build with one warning, as
     * one with a body does.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = { 429, 503 })
    public void Build_FailureWithNoBody_CompletesWithOneWarning(int status)
        throws Exception {
        answers.put(EVIDENCE_KEYS, status);
        noBody.add(EVIDENCE_KEYS);

        CloudRequestEngine engine = build();

        assertNotNull(engine);
        assertEquals(1, warnings().size(), warnings().toString());
    }

    /**
     * A 4xx other than a 429 with no body fails the build, as one with a
     * body does, because the status alone makes it definitive.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = { 401, 403, 404 })
    public void Build_4xxWithNoBody_FailsTheBuild(int status) {
        answers.put(EVIDENCE_KEYS, status);
        noBody.add(EVIDENCE_KEYS);

        CloudRequestException error =
            assertThrows(CloudRequestException.class, this::build);

        assertEquals(status, error.getHttpStatusCode());
        assertFalse(describe(error).contains("resource_key"),
            describe(error));
    }

    /**
     * The failure logged for a status with no body names the endpoint and
     * not the request's URL, which carries the Resource Key in its query,
     * and carries the status.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = { 429, 503 })
    public void Build_FailureWithNoBody_LogsNoResourceKey(int status)
        throws Exception {
        answers.put(PROPERTIES, status);
        noBody.add(PROPERTIES);
        Logger logger = mock(Logger.class);
        when(logger.isWarnEnabled()).thenReturn(true);
        ILoggerFactory internal = mock(ILoggerFactory.class);
        when(internal.getLogger(anyString())).thenReturn(logger);
        loggerFactory = new TestLoggerFactory(internal);

        assertNotNull(build());

        ArgumentCaptor<Throwable> logged =
            ArgumentCaptor.forClass(Throwable.class);
        verify(logger).warn(eq(MessageDiscoveryDeferred), logged.capture());
        String text = describe(logged.getValue());
        assertTrue(carriesStatus(logged.getValue(), status), text);
        assertFalse(text.contains("resource_key"), text);
    }

    /**
     * While processing, a 429 or 5xx with no body counts towards the
     * recovery period as its status does. With one failure starting the
     * recovery period, the second request after it sends nothing.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({ "429, 2", "503, 2" })
    public void Process_FailureWithNoBody_CountsAsItsStatus(
        int status,
        int evidenceKeysRequests) throws Exception {
        answers.put(EVIDENCE_KEYS, status);
        noBody.add(EVIDENCE_KEYS);
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resource_key")
                .setTimeOutSeconds(TIMEOUT_SECONDS)
                .setFailuresToEnterRecovery(1)
                .build();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("header.user-agent", "iPhone");
                    data.process();
                    assertFalse(data.getErrors().isEmpty());
                }
            }
        }

        assertEquals(evidenceKeysRequests, requests(EVIDENCE_KEYS),
            "evidencekeys");
    }

    /**
     * The request whose own failed discovery starts the recovery period was
     * not held back by it, so a sealed Human Confidence result it carries
     * gives the reason for a failed request. A request the period then
     * holds back gives the recovery period's reason.
     */
    @Test
    public void HumanConfidence_TheRequestThatStartsTheRecoveryPeriodFailed()
        throws Exception {
        answers.put(EVIDENCE_KEYS, 503);
        noBody.add(EVIDENCE_KEYS);
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resource_key")
                .setLicenseKey("license_key")
                .setTimeOutSeconds(TIMEOUT_SECONDS)
                .setFailuresToEnterRecovery(1)
                .setRecoverySeconds(60)
                .build();
        String page = ((CloudRequestEngineDefault) engine)
            .newHumanConfidencePage().getId();
        List<String> reasons = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    data.addEvidence("query.humanconfidence", "SEALED-RESULT");
                    data.addEvidence("query.humanconfidencepage", page);
                    data.process();
                    reasons.add(((fiftyone.pipeline.engines.data.AspectPropertyValue<?>)
                        data.get(HumanConfidenceElement.ELEMENT_DATA_KEY)
                            .get(HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE))
                        .getNoValueMessage());
                }
            }
        }

        assertEquals(HumanConfidenceElement.SEALED_REQUEST_FAILED, reasons.get(0));
        assertEquals(HumanConfidenceElement.SEALED_NO_REQUEST, reasons.get(1));
    }

    /**
     * A list that arrived at build is kept, and the other is empty until it
     * is fetched. Reading them makes no request.
     */
    @Test
    public void Build_PartialFailure_KeepsWhatArrived() throws Exception {
        answers.put(EVIDENCE_KEYS, 503);

        CloudRequestEngine engine = build();

        assertNotNull(engine.getPublicProperties());
        assertTrue(engine.getPublicProperties().containsKey("device"));
        assertFalse(engine.getEvidenceKeyFilter().include("header.user-agent"));
        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(1, requests(EVIDENCE_KEYS), "evidencekeys");
    }

    /**
     * Processing fetches only what the build could not, then sends the data
     * request. The Pipeline's Evidence filter, built before the retry, sees
     * the keys the retry fetched.
     */
    @Test
    public void Process_FetchesOnlyWhatIsMissing() throws Exception {
        answers.put(EVIDENCE_KEYS, 503);
        CloudRequestEngine engine = build();
        answers.put(EVIDENCE_KEYS, 200);

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build()) {
            assertFalse(pipeline.getEvidenceKeyFilter()
                .include("header.user-agent"));
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("header.user-agent", "iPhone");
                data.process();
            }
            assertTrue(pipeline.getEvidenceKeyFilter()
                .include("header.user-agent"));
        }

        assertEquals(1, requests(PROPERTIES), "accessibleproperties");
        assertEquals(2, requests(EVIDENCE_KEYS), "evidencekeys");
        assertEquals(1, requests(DATA), "json");
        assertTrue(engine.getEvidenceKeyFilter().include("header.user-agent"));
    }

    /**
     * The web integration keeps a value of the request only where the
     * Pipeline's filter accepts its key, and the filter accepts none of the
     * engine's keys before discovery has completed. The first request after
     * a failed discovery still sends the cloud service the values it
     * accepts, and no others, once the retry has fetched the keys. The
     * Evidence is left as the web integration collected it.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_SendsWhatIsAccepted()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            addWebRequest(data, "iPhone");
            Map<String, Object> collected = evidence(data);
            data.process();

            assertEquals(collected, evidence(data));
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
        assertFalse(sent.get(0).contains("secret"), sent.get(0));
        assertFalse(sent.get(0).contains("basket"), sent.get(0));
    }

    /**
     * The same holds for an engine that was made without its builder, and
     * so had not asked for the keys when it was added to the Pipeline.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_EngineMadeByConstructor()
        throws Exception {
        CloudRequestEngine engine = engineByConstructor("cloud-response");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            addWebRequest(data, "iPhone");
            data.process();
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
    }

    /**
     * An engine in a parallel group sends the values too, and adds nothing
     * to the Evidence the other members are reading.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_InAParallelGroup()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());
        // A second engine, so that the group has two members. It asks
        // for the same keys, and each sends its own data request.
        CloudRequestEngine other = engineByConstructor("other-response");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElementsParallel(
                    new FlowElement<?, ?>[] { engine, other })
                .build();
             FlowData data = pipeline.createFlowData()) {
            addWebRequest(data, "iPhone");
            Map<String, Object> collected = evidence(data);
            data.process();

            assertEquals(collected, evidence(data));
        }

        List<String> sent = sentData();
        assertEquals(2, sent.size(), sent.toString());
        for (String body : sent) {
            assertTrue(body.contains("User-Agent=iPhone"), body);
        }
    }

    /**
     * A value taken from the web request goes through the same rules as any
     * other Evidence, so one the service lists is left out where Evidence
     * of its name is never sent.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_SendRulesApply()
        throws Exception {
        bodies.put(EVIDENCE_KEYS, "[\"header.User-Agent\", " +
            "\"header.Cookie\", \"cookie.basket\", \"query.values\", " +
            "\"query.humanconfidencepage\", \"server.request-path\", " +
            "\"query.resource\", \"query.license\", \"query.licence\"]");
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());
        Map<String, Object> request = new HashMap<>();
        request.put("header.User-Agent", "iPhone");
        request.put("header.Cookie", "left-out");
        request.put("cookie.basket", "left-out");
        request.put("query.values", "left-out");
        request.put("query.humanconfidencepage", "left-out");
        request.put("server.request-path", "left-out");
        request.put("query.resource", "left-out");
        request.put("query.license", "left-out");
        request.put("query.licence", "left-out");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("server.http-request", request);
            data.process();
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
        assertFalse(sent.get(0).contains("left-out"), sent.get(0));
    }

    /**
     * The view of the request can be any map, or something else, as a caller
     * can add its own. What isn't a value under a String key is left out.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_OddViewIsLeftOut()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());
        Map<Object, Object> request = new HashMap<>();
        request.put("header.User-Agent", null);
        request.put(1, "left-out");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build()) {
            for (Object view : new Object[] { request, "left-out" }) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("server.http-request", view);
                    data.process();
                }
            }
        }

        List<String> sent = sentData();
        assertEquals(2, sent.size(), sent.toString());
        for (String body : sent) {
            assertFalse(body.contains("left-out"), body);
            assertFalse(body.contains("User-Agent"), body);
        }
    }

    /**
     * A sealed Human Confidence result in the web request is held to the
     * same rule as one in the Evidence. With no transaction kept for its
     * page, neither it nor any transaction or challenge is sent.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_SealedResultRulesApply()
        throws Exception {
        bodies.put(EVIDENCE_KEYS, "[\"header.User-Agent\", " +
            "\"query.humanconfidence\", \"query.humanconfidencepage\", " +
            "\"query.transaction\", \"query.challenge\"]");
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());
        Map<String, Object> request = new HashMap<>();
        request.put("header.User-Agent", "iPhone");
        request.put("query.humanconfidence", "left-out");
        request.put("query.humanconfidencepage", "left-out");
        request.put("query.transaction", "left-out");
        request.put("query.challenge", "left-out");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("server.http-request", request);
            data.process();
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
        assertFalse(sent.get(0).contains("left-out"), sent.get(0));
    }

    /**
     * Web requests collected before discovery has completed, and then
     * processed on threads of their own, share one retry, and each sends its
     * own values. The threads start together, but nothing holds them so that
     * they overlap.
     */
    @Test
    public void Process_WebRequestsBeforeDiscovery_AtOnce() throws Exception {
        final int count = 8;
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));
        ExecutorService threads = Executors.newFixedThreadPool(count);

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build()) {
            CyclicBarrier start = new CyclicBarrier(count);
            List<Future<?>> running = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String userAgent = "agent-" + i;
                running.add(threads.submit(() -> {
                    try (FlowData data = pipeline.createFlowData()) {
                        addWebRequest(data, userAgent);
                        start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                        processAndWait(data);
                    }
                    return null;
                }));
            }
            for (Future<?> one : running) {
                one.get();
            }
        } finally {
            threads.shutdownNow();
        }

        assertEquals(2, requests(EVIDENCE_KEYS), "evidencekeys");
        List<String> sent = sentData();
        assertEquals(count, sent.size(), sent.toString());
        for (int i = 0; i < count; i++) {
            String field = "User-Agent=agent-" + i;
            assertEquals(1,
                sent.stream().filter(body -> body.contains(field)).count(),
                field + " in " + sent);
        }
    }

    /**
     * An engine that has its Evidence keys, and lacks only the accessible
     * properties, was given complete Evidence. It takes nothing from the web
     * request, and uses the results cache.
     */
    @Test
    public void Process_WebRequestBeforeAccessibleProperties_EvidenceIsWhole()
        throws Exception {
        answers.put(PROPERTIES, UNREACHABLE);
        CloudRequestEngine engine =
            builder().setCache(new CacheConfiguration(100)).build();
        answers.put(PROPERTIES, 200);
        Map<String, Object> request = new HashMap<>();
        request.put("header.User-Agent", "iPhone");
        request.put("query.User-Agent", "only-in-the-request");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("server.http-request", request);
                    data.addEvidence("header.User-Agent", "iPhone");
                    processAndWait(data);
                }
            }
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
    }

    /**
     * Two web requests whose Evidence was collected before discovery had
     * completed each get their own answer from an engine with a results
     * cache, because the Evidence a cache key is made from does not tell
     * them apart.
     */
    @Test
    public void Process_WebRequestsBeforeDiscovery_ShareNoCachedResult()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData first = pipeline.createFlowData();
             FlowData second = pipeline.createFlowData()) {
            addWebRequest(first, "iPhone");
            addWebRequest(second, "Android");
            processAndWait(first);
            processAndWait(second);
        }

        List<String> sent = sentData();
        assertEquals(2, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("iPhone"), sent.get(0));
        assertTrue(sent.get(1).contains("Android"), sent.get(1));
    }

    /**
     * A web request collected before discovery had completed is not given
     * the result stored for a request with no Evidence, which its own
     * Evidence looks the same as.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_NotGivenAStoredResult()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData web = pipeline.createFlowData();
             FlowData recovers = pipeline.createFlowData();
             FlowData stored = pipeline.createFlowData();
             FlowData served = pipeline.createFlowData()) {
            addWebRequest(web, "iPhone");
            // The first finds the keys, and the second leaves a result under
            // a key that holds no Evidence, as the third being served it
            // shows.
            processAndWait(recovers);
            processAndWait(stored);
            int before = sentData().size();
            processAndWait(served);
            assertEquals(before, sentData().size(), sentData().toString());

            processAndWait(web);

            List<String> sent = sentData();
            assertEquals(before + 1, sent.size(), sent.toString());
            assertTrue(sent.get(before).contains("User-Agent=iPhone"),
                sent.get(before));
        }
    }

    /**
     * The answer to a web request collected before discovery had completed is
     * not stored for a request with no Evidence, which its own Evidence looks
     * the same as.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_ItsResultIsNotStored()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData web = pipeline.createFlowData();
             FlowData empty = pipeline.createFlowData()) {
            addWebRequest(web, "iPhone");
            // The web request is the first processed, so the keys are not
            // known when the engine decides whether to use the cache.
            processAndWait(web);
            processAndWait(empty);
        }

        List<String> sent = sentData();
        assertEquals(2, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("User-Agent=iPhone"), sent.get(0));
        assertFalse(sent.get(1).contains("User-Agent"), sent.get(1));
    }

    /**
     * Requests collected once the keys are known use the results cache, on
     * an engine whose discovery failed when it was built.
     */
    @Test
    public void Process_WebRequestAfterDiscovery_IsCached() throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData recovers = pipeline.createFlowData()) {
            addWebRequest(recovers, "iPhone");
            processAndWait(recovers);
            for (int i = 0; i < 3; i++) {
                try (FlowData later = pipeline.createFlowData()) {
                    addWebRequest(later, "Android");
                    processAndWait(later);
                }
            }
        }

        List<String> sent = sentData();
        assertEquals(2, sent.size(), sent.toString());
        assertTrue(sent.get(1).contains("Android"), sent.get(1));
    }

    /**
     * Nothing says when a request's Evidence was collected, so on an engine
     * whose discovery failed when it was built, a value the service accepts
     * that is in the view and not in the Evidence is sent whenever the
     * request is processed, and the request is not cached. A view can hold
     * one key in two cases, and the first in order is the one sent, whatever
     * order the view gives them in.
     */
    @Test
    public void Process_ViewHoldsMoreThanTheEvidence_AfterDiscovery()
        throws Exception {
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(
            builder().setCache(new CacheConfiguration(100)));
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("header.User-Agent", "second");
        request.put("header.USER-AGENT", "first");
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("header.USER-AGENT", "first");
        reversed.put("header.User-Agent", "second");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData recovers = pipeline.createFlowData()) {
            processAndWait(recovers);
            for (Map<String, Object> view : Arrays.asList(request, reversed)) {
                try (FlowData later = pipeline.createFlowData()) {
                    later.addEvidence("server.http-request", view);
                    processAndWait(later);
                    assertNull(later.getEvidence().get("header.user-agent"));
                }
            }
        }

        List<String> sent = sentData();
        assertEquals(3, sent.size(), sent.toString());
        for (String body : sent.subList(1, 3)) {
            assertTrue(body.contains("USER-AGENT=first"), body);
            assertFalse(body.contains("second"), body);
        }
    }

    /**
     * A value the Evidence already holds is sent as it is there, and only
     * what it lacks is taken from the web request.
     */
    @Test
    public void Process_WebRequestBeforeDiscovery_EvidenceWins()
        throws Exception {
        bodies.put(EVIDENCE_KEYS,
            "[\"header.User-Agent\", \"header.Accept-Language\"]");
        CloudRequestEngine engine = buildBeforeTheKeysAreKnown(builder());
        Map<String, Object> request = new HashMap<>();
        request.put("header.User-Agent", "iPhone");
        request.put("header.Accept-Language", "en-GB");

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("server.http-request", request);
            data.addEvidence("header.user-agent", "Android");
            data.process();
        }

        List<String> sent = sentData();
        assertEquals(1, sent.size(), sent.toString());
        assertTrue(sent.get(0).contains("user-agent=Android"), sent.get(0));
        assertTrue(sent.get(0).contains("Accept-Language=en-GB"), sent.get(0));
        assertFalse(sent.get(0).contains("iPhone"), sent.get(0));
    }

    /**
     * While discovery still fails no data request is sent, and the failure
     * is recorded as SuppressProcessExceptions says.
     */
    @Test
    public void Process_DiscoveryStillFailing_Suppressed() throws Exception {
        answers.put(PROPERTIES, 503);
        CloudRequestEngine engine = build();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", "iPhone");
            data.process();

            assertFalse(data.getErrors().isEmpty());
        }

        assertEquals(2, requests(PROPERTIES), "accessibleproperties");
        assertEquals(0, requests(DATA), "json");
    }

    @Test
    public void Process_DiscoveryStillFailing_Throws() throws Exception {
        answers.put(PROPERTIES, UNREACHABLE);
        answers.put(EVIDENCE_KEYS, UNREACHABLE);
        CloudRequestEngine engine = build();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", "iPhone");
            assertThrows(RuntimeException.class, data::process);
        }

        assertEquals(0, requests(DATA), "json");
    }

    /**
     * The configured timeout applies to the discovery requests, so a
     * service that does not answer delays the build by the timeout alone.
     */
    @Test
    public void Build_AppliesTheTimeoutToDiscovery() throws Exception {
        build();

        assertEquals(2, connections.size());
        for (HttpURLConnection connection : connections) {
            verify(connection).setConnectTimeout(TIMEOUT_SECONDS * 1000);
            verify(connection).setReadTimeout(TIMEOUT_SECONDS * 1000);
        }
    }

    /**
     * A copy of what discovery fetched is read from the builder after a
     * build, kept as JSON, and given to a later build, which makes no
     * discovery request and is ready to process.
     */
    @Test
    public void DiscoveryState_KeptAndUsedWithNoRequest() throws Exception {
        CloudRequestEngineBuilder first = builder();
        first.build();
        CloudDiscoveryState state = first.getDiscoveryState();
        assertNotNull(state);
        String kept = state.toJson();

        answers.put(PROPERTIES, UNREACHABLE);
        answers.put(EVIDENCE_KEYS, UNREACHABLE);
        requests.clear();
        CloudRequestEngine engine = builder()
            .setDiscoveryState(CloudDiscoveryState.fromJson(kept))
            .build();

        assertEquals(0, requests(PROPERTIES), "accessibleproperties");
        assertEquals(0, requests(EVIDENCE_KEYS), "evidencekeys");
        assertTrue(engine.getPublicProperties().containsKey("device"));
        assertTrue(engine.getEvidenceKeyFilter().include("header.user-agent"));
        assertEquals(0, warnings().size(), warnings().toString());

        process(engine, false);

        assertEquals(0, requests(PROPERTIES), "accessibleproperties");
        assertEquals(0, requests(EVIDENCE_KEYS), "evidencekeys");
        assertEquals(1, requests(DATA), "json");
    }

    /**
     * A build that does not know both lists gives no copy.
     */
    @Test
    public void DiscoveryState_NoneWithoutBothLists() throws Exception {
        answers.put(EVIDENCE_KEYS, 503);
        CloudRequestEngineBuilder builder = builder();
        builder.build();

        assertNull(builder.getDiscoveryState());
    }

    /**
     * Build an engine while the evidencekeys request fails, which it no
     * longer does from then on.
     */
    private CloudRequestEngine buildBeforeTheKeysAreKnown(
        CloudRequestEngineBuilder builder) throws Exception {
        answers.put(EVIDENCE_KEYS, UNREACHABLE);
        CloudRequestEngine engine = builder.build();
        answers.put(EVIDENCE_KEYS, 200);
        return engine;
    }

    /** An engine made without its builder, so with no discovery made. */
    private CloudRequestEngine engineByConstructor(final String dataKey) {
        return new CloudRequestEngineDefault(
            mock(Logger.class),
            (flowData, element) -> new CloudRequestData(
                mock(Logger.class), flowData, (CloudRequestEngine) element),
            httpClient,
            "https://localhost/" + DATA,
            "resource_key",
            "https://localhost/" + PROPERTIES,
            "https://localhost/" + EVIDENCE_KEYS,
            TIMEOUT_SECONDS * 1000) {
            @Override
            public String getElementDataKey() {
                return dataKey;
            }
        };
    }

    /** Process, and wait for the answer, which a cache then holds. */
    private static void processAndWait(FlowData data) throws Exception {
        data.process();
        data.get(CloudRequestData.class).getJsonResponse();
    }

    /** A copy of the Evidence as it is now. */
    private static Map<String, Object> evidence(FlowData data) {
        return new HashMap<>(data.getEvidence().asKeyMap());
    }

    /**
     * Offer a request's values as the web integration does. Each is
     * recorded in the view of the request, and added as Evidence only where
     * the Pipeline accepts its key.
     */
    private static void addWebRequest(FlowData data, String userAgent) {
        Map<String, Object> request = new HashMap<>();
        request.put("header.User-Agent", userAgent);
        request.put("header.Authorization", "secret");
        request.put("cookie.basket", "3");
        data.addEvidence("server.http-request", request);
        for (Map.Entry<String, Object> value : request.entrySet()) {
            if (data.getEvidenceKeyFilter().include(value.getKey())) {
                data.addEvidence(value.getKey(), value.getValue());
            }
        }
    }

    /** The body of each data request sent, in the order they were sent. */
    private List<String> sentData() throws IOException {
        ArgumentCaptor<byte[]> sent = ArgumentCaptor.forClass(byte[].class);
        verify(httpClient, atLeast(0)).postData(
            any(HttpURLConnection.class), anyMap(), sent.capture());
        List<String> bodies = new ArrayList<>();
        for (byte[] body : sent.getAllValues()) {
            bodies.add(new String(body, StandardCharsets.UTF_8));
        }
        return bodies;
    }

    private CloudRequestEngineBuilder builder() {
        return new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resource_key")
            .setTimeOutSeconds(TIMEOUT_SECONDS);
    }

    /**
     * The two discovery requests are made at once, as the page allows, so
     * a service that does not answer delays the build by one timeout. Each
     * request here waits for the other to start, so made one after the
     * other they would both fail.
     */
    @Test
    public void Build_MakesBothRequestsAtOnce() throws Exception {
        bothDiscoveryRequests = new CountDownLatch(2);

        CloudRequestEngine engine = build();

        assertEquals(0, warnings().size(), warnings().toString());
        assertNotNull(engine.getPublicProperties());
        assertTrue(engine.getEvidenceKeyFilter().include("header.user-agent"));
    }

    /**
     * With no timeout set, the requests time out after 2 seconds.
     */
    @Test
    public void Build_DefaultTimeoutIsTwoSeconds() throws Exception {
        new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resource_key")
            .build();

        assertEquals(2, connections.size());
        for (HttpURLConnection connection : connections) {
            verify(connection).setConnectTimeout(
                DEFAULT_TIMEOUT_SECONDS * 1000);
            verify(connection).setReadTimeout(DEFAULT_TIMEOUT_SECONDS * 1000);
        }
    }

    private CloudRequestEngine build() throws Exception {
        return new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resource_key")
            .setTimeOutSeconds(TIMEOUT_SECONDS)
            .build();
    }

    private void process(CloudRequestEngine engine, boolean suppress)
        throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(suppress)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", "iPhone");
            data.process();
        }
    }

    /**
     * Whether a failure, its causes or the failures suppressed in it hold a
     * cloud request failure with the status given.
     */
    private static boolean carriesStatus(Throwable failure, int status) {
        Set<Throwable> seen = new HashSet<>();
        List<Throwable> pending = new ArrayList<>();
        pending.add(failure);
        while (pending.isEmpty() == false) {
            Throwable next = pending.remove(0);
            if (next == null || seen.add(next) == false) {
                continue;
            }
            if (next instanceof CloudRequestException &&
                ((CloudRequestException) next).getHttpStatusCode() == status) {
                return true;
            }
            pending.add(next.getCause());
            Collections.addAll(pending, next.getSuppressed());
        }
        return false;
    }

    /**
     * The messages of a failure, its causes and the failures suppressed in
     * it, as a log would show them.
     */
    private static String describe(Throwable failure) {
        StringBuilder text = new StringBuilder();
        Set<Throwable> seen = new HashSet<>();
        List<Throwable> pending = new ArrayList<>();
        pending.add(failure);
        while (pending.isEmpty() == false) {
            Throwable next = pending.remove(0);
            if (next == null || seen.add(next) == false) {
                continue;
            }
            text.append(next).append(System.lineSeparator());
            pending.add(next.getCause());
            Collections.addAll(pending, next.getSuppressed());
        }
        return text.toString();
    }

    private int requests(String endpoint) {
        return requests.getOrDefault(endpoint, 0);
    }

    private List<String> warnings() {
        List<String> warnings = new ArrayList<>();
        for (TestLogger logger : loggerFactory.loggers) {
            warnings.addAll(logger.warningsLogged);
        }
        return warnings;
    }

    private static String endpoint(URL url) {
        String path = url.getPath().toLowerCase();
        if (path.endsWith(PROPERTIES)) {
            return PROPERTIES;
        }
        if (path.endsWith(EVIDENCE_KEYS)) {
            return EVIDENCE_KEYS;
        }
        return DATA;
    }

    private String body(HttpURLConnection connection) throws IOException {
        String name = endpoint(connection.getURL());
        int answer = answers.get(name);
        if (noBody.contains(name)) {
            return "";
        }
        if (answer == TIMES_OUT) {
            throw new SocketTimeoutException("Read timed out");
        }
        if (answer == UNREADABLE) {
            return "<html>proxy error</html>";
        }
        if (bodies.containsKey(name)) {
            return bodies.get(name);
        }
        if (answer != 200) {
            return "{\"errors\": [\"" + name + " answered " + answer + "\"]}";
        }
        switch (name) {
            case PROPERTIES:
                return PROPERTIES_BODY;
            case EVIDENCE_KEYS:
                return EVIDENCE_KEYS_BODY;
            default:
                return DATA_BODY;
        }
    }
}
