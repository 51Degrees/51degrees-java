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

import fiftyone.caching.Cache;
import fiftyone.caching.CacheBuilder;
import fiftyone.caching.LruPutCache;
import fiftyone.caching.PutCache;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.configuration.LazyLoadingConfiguration;
import org.json.JSONArray;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * A Cloud Request Engine with a cache returns from process without waiting
 * for the cloud service, because its request is a lazy task, and serves a
 * result from the cache only once its request has finished with a response
 * that may be served. See
 * <a href="https://github.com/51Degrees/specifications/blob/9d12262654fe8914a5497bdacd85ca733898dd8b/pipeline-specification/pipeline-elements/cloud-request-engine.md#L364-L371">cloud-request-engine.md</a>
 * ("It then starts the HTTP request, adds its Element Data with
 * json-response as a lazy property whose task is that request, and returns
 * without waiting for the response.") and
 * <a href="https://github.com/51Degrees/specifications/blob/9d12262654fe8914a5497bdacd85ca733898dd8b/pipeline-specification/features/caching.md#L151-L157">caching.md</a>
 * ("A cache MUST NOT store a result that holds such a value, and MUST NOT
 * serve one that it finds."). The deprecated lazy loading option is set in
 * these tests and has no effect.
 * <p>
 * No result depends on timing: the cloud service's answer is held back until
 * the test releases it, and the test reads the processing thread's stack to
 * see whether it is waiting for that answer.
 */
public class CloudRequestEngineLazyCacheTests
    extends CloudRequestEngineTestsBase {

    /**
     * The timeout given with the lazy loading option, which has no effect.
     */
    private static final int LAZY_TIMEOUT_MILLIS = 600000;

    public CloudRequestEngineLazyCacheTests() throws MalformedURLException {
        super();
    }

    /**
     * Mock the cloud service so that the nth data request gets the nth
     * response in the list, and waits for the gate first.
     */
    private void mockService(
        final CountDownLatch called,
        final CountDownLatch gate,
        String... responses) throws Exception {
        evidenceKeysResponse =
            new JSONArray(Arrays.asList("query.User-Agent")).toString();
        configureMockedClient();
        final AtomicInteger next = new AtomicInteger();
        doAnswer(invocation -> {
            HttpURLConnection connection = invocation.getArgument(0);
            String path = connection.getURL().getPath();
            if (path.endsWith("properties")) {
                return accessiblePropertiesResponse;
            }
            if (path.endsWith("evidencekeys")) {
                return evidenceKeysResponse;
            }
            String response = responses[next.getAndIncrement()];
            called.countDown();
            gate.await();
            if (response == null) {
                throw new IOException("The cloud service did not answer.");
            }
            return response;
        }).when(httpClient).postData(any(), anyMap(), (byte[]) any());
    }

    private CloudRequestEngine buildLazyCachedEngine() throws Exception {
        return new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resourcekey")
            .setCacheSize(10)
            .setLazyLoading(new LazyLoadingConfiguration(LAZY_TIMEOUT_MILLIS))
            .build();
    }

    /**
     * Whether the thread is waiting for a cloud request or a process task.
     */
    private static boolean waitingForTheRequest(Thread thread) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            String type = frame.getClassName();
            String method = frame.getMethodName();
            if (method.equals("waitOnAllProcessFutures") ||
                type.equals("java.util.concurrent.CompletableFuture") &&
                    (method.equals("join") || method.equals("get") ||
                        method.equals("waitingGet") ||
                        method.equals("timedGet")) ||
                type.endsWith("FutureTask") && method.equals("get")) {
                return true;
            }
        }
        return false;
    }

    /**
     * process returns while the cloud service has not answered, so the
     * check made before the result is stored does not wait for the
     * response.
     */
    @Test
    public void process_CachedEngineDoesNotWaitForTheService()
        throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        mockService(called, gate, jsonResponse);
        CloudRequestEngine engine = buildLazyCachedEngine();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.User-Agent", "iPhone");
            final AtomicBoolean returned = new AtomicBoolean(false);
            final AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread processing = new Thread(() -> {
                try {
                    data.process();
                    returned.set(true);
                } catch (Throwable t) {
                    failure.set(t);
                }
            });
            processing.start();
            called.await();
            // Look until process has returned, or is seen waiting for the
            // answer that is held back.
            boolean waited = false;
            while (returned.get() == false && failure.get() == null &&
                processing.isAlive()) {
                if (waitingForTheRequest(processing)) {
                    waited = true;
                    break;
                }
                Thread.yield();
            }
            gate.countDown();
            processing.join();
            assertNull(failure.get());
            assertFalse(waited,
                "process waited for the cloud service's answer.");
            assertTrue(returned.get());
            assertEquals(jsonResponse,
                data.get(CloudRequestData.class).getJsonResponse());
        }
    }

    /**
     * A failed request is not served from the cache, so the next identical
     * request goes to the cloud service and gets its response.
     */
    @Test
    public void process_FailedRequestIsNotServed() throws Exception {
        String second = "{'device':{'value':'1'}}";
        mockService(new CountDownLatch(2), new CountDownLatch(0),
            null, second);
        CloudRequestEngine engine = buildLazyCachedEngine();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                data.process();
                CloudRequestData result = data.get(CloudRequestData.class);
                assertThrows(RuntimeException.class, result::getJsonResponse);
            }
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                data.process();
                assertEquals(second,
                    data.get(CloudRequestData.class).getJsonResponse(),
                    "The failed request was served from the cache.");
            }
        }
        verify(httpClient, times(2)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false &&
                c.getURL().getPath().endsWith("evidencekeys") == false),
            any(),
            any());
    }

    /**
     * A request still running for one Flow Data is not served from the cache
     * to another, so the second gets its own request and its own response,
     * which matters when the response holds a 51Did.
     */
    @Test
    public void process_RunningRequestIsNotShared() throws Exception {
        String first = "{'device':{'value':'1'},'fodid':'first'}";
        String second = "{'device':{'value':'1'},'fodid':'second'}";
        CountDownLatch firstCalled = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        mockService(firstCalled, gate, first, second);
        CloudRequestEngine engine = buildLazyCachedEngine();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build();
             FlowData one = pipeline.createFlowData();
             FlowData two = pipeline.createFlowData()) {
            one.addEvidence("query.User-Agent", "iPhone");
            one.process();
            // The first request has started and is held back, so its result
            // is in the cache with its request still running.
            firstCalled.await();
            two.addEvidence("query.User-Agent", "iPhone");
            two.process();
            gate.countDown();
            assertEquals(first,
                one.get(CloudRequestData.class).getJsonResponse());
            assertEquals(second,
                two.get(CloudRequestData.class).getJsonResponse(),
                "A request still running was served from the cache.");
        }
    }
    /**
     * With lazy loading, a response without a 51Did is still cached, so the
     * second identical request is served from the cache.
     */
    @Test
    public void process_LazyResponseWithoutFodIdIsCached() throws Exception {
        CountDownLatch gate = new CountDownLatch(0);
        String first = "{'device':{'value':'1'}}";
        mockService(new CountDownLatch(1), gate, first);
        CloudRequestEngine engine = buildLazyCachedEngine();

        List<String> answers = processTwice(engine);

        assertEquals(Arrays.asList(first, first), answers);
        verify(httpClient, times(1)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false &&
                c.getURL().getPath().endsWith("evidencekeys") == false),
            any(),
            any());
    }

    /**
     * With lazy loading, a response with a 51Did is not served from the
     * cache, so the second identical request goes to the cloud service and
     * gets its own.
     */
    @Test
    public void process_LazyFodIdResponseIsNotServed() throws Exception {
        CountDownLatch gate = new CountDownLatch(0);
        String first = "{'device':{'value':'1'},'fodid':'first'}";
        String second = "{'device':{'value':'1'},'fodid':'second'}";
        mockService(new CountDownLatch(2), gate, first, second);
        CloudRequestEngine engine = buildLazyCachedEngine();

        List<String> answers = processTwice(engine);

        assertEquals(Arrays.asList(first, second), answers,
            "A response with a 51Did was served from the cache.");
    }

    /**
     * A cache builder whose caches record each value stored in them. One
     * that reads values reads each value's JSON response as it stores it,
     * as a cache that weighs or serialises its values does.
     */
    private static final class RecordingCacheBuilder implements CacheBuilder {
        final List<Object> stored =
            Collections.synchronizedList(new ArrayList<>());
        final List<Object> read =
            Collections.synchronizedList(new ArrayList<>());
        private final boolean readsValues;

        RecordingCacheBuilder() {
            this(false);
        }

        RecordingCacheBuilder(boolean readsValues) {
            this.readsValues = readsValues;
        }

        @Override
        public <K, V> Cache<K, V> build(Cache<K, V> c, int cacheSize) {
            final PutCache<K, V> inner =
                new LruPutCache.Builder().build(c, cacheSize);
            return new PutCache<K, V>() {
                @Override
                public void put(K key, V value) {
                    if (readsValues) {
                        read.add(((ElementData) value).get("json-response"));
                    }
                    stored.add(value);
                    inner.put(key, value);
                }

                @Override
                public V get(K key) {
                    return inner.get(key);
                }

                @Override
                public void close() throws java.io.IOException {
                    inner.close();
                }
            };
        }
    }

    private CloudRequestEngine buildRecordingEngine(
        RecordingCacheBuilder recording) throws Exception {
        return new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resourcekey")
            .setCache(new CacheConfiguration(recording, 10))
            .setLazyLoading(new LazyLoadingConfiguration(LAZY_TIMEOUT_MILLIS))
            .build();
    }

    /**
     * A result is not stored while its request is running. It is stored once
     * the request has finished with a response that may be served, and the
     * next identical request is served from the cache.
     */
    @Test
    public void process_ResultIsStoredOnlyOnceItsRequestFinishes()
        throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        mockService(called, gate, jsonResponse);
        RecordingCacheBuilder recording = new RecordingCacheBuilder();
        CloudRequestEngine engine = buildRecordingEngine(recording);

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                // The gate opens before the Flow Data closes, which waits
                // for the request, even when an assertion fails.
                try {
                    data.process();
                    called.await();
                    assertEquals(0, recording.stored.size(),
                        "A result was stored while its request was running.");
                } finally {
                    gate.countDown();
                }
                assertEquals(jsonResponse,
                    data.get(CloudRequestData.class).getJsonResponse());
            }
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                data.process();
                assertEquals(jsonResponse,
                    data.get(CloudRequestData.class).getJsonResponse());
            }
        }
        assertEquals(1, recording.stored.size(),
            "The finished result was not stored once.");
        verifyDataRequests(1);
    }

    /**
     * The longest any test here waits before it counts as hung. Each one
     * finishes in well under a second when nothing hangs.
     */
    private static final int HANG_LIMIT_SECONDS = 30;

    /**
     * A cache that reads the JSON response of each value it stores stores
     * a finished result that may be served, and neither the store, the
     * readers, closing the Flow Data nor closing the engine waits forever.
     */
    @Test
    public void process_CacheThatReadsValuesStoresWithoutHanging() {
        assertTimeoutPreemptively(Duration.ofSeconds(HANG_LIMIT_SECONDS), () -> {
            CountDownLatch called = new CountDownLatch(1);
            CountDownLatch gate = new CountDownLatch(1);
            mockService(called, gate, jsonResponse);
            RecordingCacheBuilder recording = new RecordingCacheBuilder(true);
            CloudRequestEngine engine = buildRecordingEngine(recording);

            try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .addFlowElement(engine)
                    .setAutoCloseElements(true)
                    .build()) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    try {
                        data.process();
                        called.await();
                    } finally {
                        gate.countDown();
                    }
                    assertEquals(jsonResponse,
                        data.get(CloudRequestData.class).getJsonResponse());
                }
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    data.process();
                    assertEquals(jsonResponse,
                        data.get(CloudRequestData.class).getJsonResponse());
                }
            }
            assertEquals(1, recording.stored.size(),
                "The finished result was not stored once.");
            assertEquals(Collections.singletonList(jsonResponse),
                recording.read);
            verifyDataRequests(1);
        });
    }

    /**
     * A cache builder whose caches block in their first put until the test
     * releases them, as a slow or stuck remote cache does. Later puts store
     * at once.
     */
    private static final class BlockingCacheBuilder implements CacheBuilder {
        final CountDownLatch putEntered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final AtomicBoolean blocked = new AtomicBoolean(false);

        @Override
        public <K, V> Cache<K, V> build(Cache<K, V> c, int cacheSize) {
            final PutCache<K, V> inner =
                new LruPutCache.Builder().build(c, cacheSize);
            return new PutCache<K, V>() {
                @Override
                public void put(K key, V value) {
                    if (blocked.compareAndSet(false, true)) {
                        putEntered.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    inner.put(key, value);
                }

                @Override
                public V get(K key) {
                    return inner.get(key);
                }

                @Override
                public void close() throws java.io.IOException {
                    inner.close();
                }
            };
        }
    }

    /**
     * Process one Flow Data with the User-Agent and read its response.
     */
    private static String processOne(Pipeline pipeline, String userAgent)
        throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.User-Agent", userAgent);
            data.process();
            return data.get(CloudRequestData.class).getJsonResponse();
        }
    }

    /**
     * A store blocked in the cache's put delays no lookup for another key,
     * delays a lookup for the same key by at most the store wait, after
     * which that request goes to the cloud service, and does not stop the
     * engine closing. The first request is held open until its process has
     * returned, so its result is stored later on the cache's own thread,
     * which is the put that blocks. The other key's lookup takes a few
     * milliseconds, and waiting for the blocked store would take the whole
     * store wait, so half of it separates the two.
     */
    @Test
    public void process_BlockedStoreDelaysNoLookupForAnotherKey() {
        assertTimeoutPreemptively(Duration.ofSeconds(HANG_LIMIT_SECONDS), () -> {
            String other = "{'device':{'value':'2'}}";
            CountDownLatch called = new CountDownLatch(1);
            CountDownLatch gate = new CountDownLatch(1);
            mockService(called, gate, jsonResponse, other, jsonResponse);
            BlockingCacheBuilder blocking = new BlockingCacheBuilder();
            CloudRequestEngine engine =
                new CloudRequestEngineBuilder(loggerFactory, httpClient)
                    .setResourceKey("resourcekey")
                    .setCache(new CacheConfiguration(blocking, 10))
                    .build();
            try {
                Pipeline pipeline = new PipelineBuilder(loggerFactory)
                    .addFlowElement(engine)
                    .setAutoCloseElements(true)
                    .build();
                try {
                    try (FlowData data = pipeline.createFlowData()) {
                        data.addEvidence("query.User-Agent", "iPhone");
                        try {
                            data.process();
                            called.await();
                        } finally {
                            gate.countDown();
                        }
                        assertEquals(jsonResponse,
                            data.get(CloudRequestData.class).getJsonResponse());
                    }
                    assertTrue(blocking.putEntered.await(
                        HANG_LIMIT_SECONDS, TimeUnit.SECONDS),
                        "The finished result's store did not start.");

                    long start = System.nanoTime();
                    assertEquals(other, processOne(pipeline, "desktop"));
                    long tookMillis = TimeUnit.NANOSECONDS.toMillis(
                        System.nanoTime() - start);
                    assertTrue(
                        tookMillis < PageIterationAwareCache.STORE_WAIT_MILLIS / 2,
                        "A lookup for another key waited " + tookMillis +
                            " ms for a blocked store.");

                    assertEquals(jsonResponse, processOne(pipeline, "iPhone"));
                    verifyDataRequests(3);
                } finally {
                    pipeline.close();
                }
            } finally {
                blocking.release.countDown();
            }
        });
    }

    /**
     * A response made for one visitor, being one with a 51Did, the browser
     * tests' script or a sealed Human Confidence result, is never stored,
     * even while its request is still running.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "{'device':{'value':'1'},'fodid':'one'}",
        "{'browserderived':{'browsertestsjavascript':'script'}}",
        "{'derived':{'humanconfidence':'sealed'}}"
    })
    public void process_ResultMadeForOneVisitorIsNeverStored(String response)
        throws Exception {
        assertNeverStored(response);
    }

    /**
     * The result of a failed request is never stored, even while the
     * request is still running.
     */
    @Test
    public void process_FailedResultIsNeverStored() throws Exception {
        assertNeverStored(null);
    }

    /**
     * Process one Flow Data whose request is held back until process has
     * returned, and check nothing was stored. Then process a second with the
     * same Evidence, whose lookup waits for the first result's store, and
     * check the second request went to the cloud service and nothing was
     * stored.
     * @param response the response, or null for a failed request
     */
    private void assertNeverStored(String response) throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CountDownLatch gate = new CountDownLatch(1);
        mockService(called, gate, response, response);
        RecordingCacheBuilder recording = new RecordingCacheBuilder();
        CloudRequestEngine engine = buildRecordingEngine(recording);

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.User-Agent", "iPhone");
            // The gate opens before the Flow Data closes, which waits for
            // the request, even when an assertion fails.
            try {
                data.process();
                called.await();
                assertEquals(0, recording.stored.size(),
                    "A result was stored while its request was running.");
            } finally {
                gate.countDown();
            }
            assertResponse(response, data);
            try (FlowData second = pipeline.createFlowData()) {
                second.addEvidence("query.User-Agent", "iPhone");
                second.process();
                assertResponse(response, second);
            }
            assertEquals(0, recording.stored.size(),
                "A result made for one visitor, or a failed one, was stored.");
        }
        verifyDataRequests(2);
    }

    /**
     * Check the Flow Data's response, or that reading it fails when the
     * request failed.
     * @param response the response, or null for a failed request
     * @param data the processed Flow Data
     */
    private static void assertResponse(String response, FlowData data) {
        CloudRequestData result = data.get(CloudRequestData.class);
        if (response == null) {
            assertThrows(RuntimeException.class, result::getJsonResponse);
        } else {
            assertEquals(response, result.getJsonResponse());
        }
    }

    /**
     * After a failed request, which is not stored, the next result for the
     * same Evidence is stored, so the request after that is served from the
     * cache.
     */
    @Test
    public void process_ResultAfterAFailureIsCached() throws Exception {
        String second = "{'device':{'value':'1'}}";
        CountDownLatch gate = new CountDownLatch(1);
        mockService(new CountDownLatch(2), gate, null, second);
        CloudRequestEngine engine = buildLazyCachedEngine();

        assertEquals(Arrays.asList(FAILED, second, second),
            processThreeTimes(engine, gate));
        verifyDataRequests(2);
    }

    /**
     * After a response with a 51Did, which is not stored, the next result
     * for the same Evidence is stored, so the request after that is served
     * from the cache. The cache is configured as the cloud pipeline builders
     * configure it.
     */
    @Test
    public void process_ResultAfterAFodIdIsCached() throws Exception {
        String first = "{'device':{'value':'1'},'fodid':'first'}";
        String second = "{'device':{'value':'1'}}";
        CountDownLatch gate = new CountDownLatch(1);
        mockService(new CountDownLatch(2), gate, first, second);
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .setCache(new CacheConfiguration(10))
                .build();

        assertEquals(Arrays.asList(first, second, second),
            processThreeTimes(engine, gate));
        verifyDataRequests(2);
    }

    /**
     * After a failed request and the result that is stored in its place,
     * requests with other Evidence fill the cache past its size, and every
     * request still gets its own response.
     */
    @Test
    public void process_ReplacedEntryThenEvictions() throws Exception {
        final int others = 40;
        String[] responses = new String[others + 2];
        responses[0] = null;
        responses[1] = "{'device':{'value':'replacement'}}";
        for (int i = 0; i < others; i++) {
            responses[i + 2] = "{'device':{'value':'" + i + "'}}";
        }
        CountDownLatch gate = new CountDownLatch(1);
        mockService(new CountDownLatch(1), gate, responses);
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .setCacheSize(4)
                .build();

        List<String> answers = processThreeTimes(engine, gate);
        assertEquals(Arrays.asList(FAILED, responses[1], responses[1]),
            answers);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            for (int i = 0; i < others; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "other " + i);
                    data.process();
                    assertEquals(responses[i + 2],
                        data.get(CloudRequestData.class).getJsonResponse());
                }
            }
        }
    }

    /**
     * What processThreeTimes records for a request whose response could not
     * be read.
     */
    private static final String FAILED = "failed";

    /**
     * Process three Flow Data with the same Evidence and read each response.
     * The first request is held back until its process has returned, so its
     * result is offered to the cache while the request is still running.
     */
    private List<String> processThreeTimes(
        CloudRequestEngine engine,
        CountDownLatch firstGate) throws Exception {
        List<String> answers = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            for (int i = 0; i < 3; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    data.process();
                    firstGate.countDown();
                    try {
                        answers.add(data.get(CloudRequestData.class)
                            .getJsonResponse());
                    } catch (RuntimeException e) {
                        answers.add(FAILED);
                    }
                }
            }
        }
        return answers;
    }

    private void verifyDataRequests(int count) throws Exception {
        verify(httpClient, times(count)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false &&
                c.getURL().getPath().endsWith("evidencekeys") == false),
            any(),
            any());
    }

    private List<String> processTwice(CloudRequestEngine engine)
        throws Exception {
        List<String> answers = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    data.process();
                    answers.add(data.get(CloudRequestData.class)
                        .getJsonResponse());
                }
            }
        }
        return answers;
    }
}
