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

import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Requests that need discovery while an attempt runs wait for that attempt
 * and take its outcome, rather than each making an attempt of its own, so
 * none waits for longer than one attempt, which the time limit bounds. Once
 * FailuresToEnterRecovery requests (10) have failed discovery within
 * FailuresWindowSeconds (100), discovery waits for the recovery period,
 * RecoverySeconds (60), and requests in that time fail at once. The server
 * here accepts each connection and never answers.
 */
public class CloudRequestEngineTimeLimitTests {

    /** How many requests are processed at once. */
    private static final int CONCURRENT_REQUESTS = 50;

    /** How many requests arrive one after another in the steady test. */
    private static final int STEADY_REQUESTS = 120;

    /**
     * The gap between requests in the steady test, so that they arrive
     * over about two and a half attempts of the default time limit.
     */
    private static final long STEADY_GAP_MILLIS = 40;

    /**
     * How long after its time limit a request may finish, to cover the
     * timeout firing, the connection closing and the Pipeline recording the
     * error. Each test prints what it measured, so a CI runner's figures
     * are in its log.
     */
    private static final long MARGIN_MILLIS = 1000;

    /** How long a test waits for every request before it fails. */
    private static final long STUCK_SECONDS = 15;

    /** The engine's time limit when none is set. */
    private static final long DEFAULT_LIMIT_MILLIS = 2000;

    /** The time limit the shorter tests set. */
    private static final int SHORT_LIMIT_SECONDS = 1;

    /**
     * How long a request held back by the recovery period may take, which
     * sends nothing, and half the shorter time limit, so a request that
     * waited for the limit fails the test.
     */
    private static final long HELD_BACK_MILLIS = SHORT_LIMIT_SECONDS * 500;

    /** The recovery period the shorter tests set. */
    private static final double SHORT_RECOVERY_SECONDS = 1.5;

    private TestLoggerFactory loggerFactory;
    private SilentServer server;

    @BeforeEach
    public void init() throws IOException {
        ILoggerFactory internal = mock(ILoggerFactory.class);
        when(internal.getLogger(anyString())).thenReturn(mock(Logger.class));
        loggerFactory = new TestLoggerFactory(internal);
        server = new SilentServer();
    }

    @AfterEach
    public void close() throws IOException {
        server.close();
    }

    /**
     * After the build's discovery attempt has failed, many requests at once
     * share one more attempt and each finishes within the time limit.
     */
    @Test
    public void Process_AfterFailedBuild_EachRequestWithinTheTimeLimit()
        throws Exception {
        CloudRequestEngine engine = builder().build();
        assertEquals(2, server.accepted(), "connections made by the build");

        try (Pipeline pipeline = pipeline(engine)) {
            List<Run> runs = processMany(pipeline, CONCURRENT_REQUESTS);
            long slowest = slowest(runs);
            System.out.println(CONCURRENT_REQUESTS + " requests waiting " +
                "for discovery: slowest " + slowest + " ms, limit " +
                DEFAULT_LIMIT_MILLIS + " ms");
            assertTrue(slowest < DEFAULT_LIMIT_MILLIS + MARGIN_MILLIS,
                "slowest " + slowest + " ms");
            for (Run run : runs) {
                assertTrue(run.failed, "each request records the failure");
            }
            // One attempt, shared by every request, making both requests.
            assertEquals(4, server.accepted(), "connections");
        }
    }

    /**
     * Requests that keep arriving while attempts start and end each wait
     * for one attempt at most.
     */
    @Test
    public void Process_SteadyArrivals_EachWaitsForOneAttemptAtMost()
        throws Exception {
        CloudRequestEngine engine = builder().setRecoverySeconds(0).build();

        try (Pipeline pipeline = pipeline(engine)) {
            List<Run> runs = processSteadily(pipeline);
            long slowest = slowest(runs);
            System.out.println(STEADY_REQUESTS + " requests arriving every " +
                STEADY_GAP_MILLIS + " ms: slowest " + slowest +
                " ms, limit " + DEFAULT_LIMIT_MILLIS + " ms");
            assertTrue(slowest < DEFAULT_LIMIT_MILLIS + MARGIN_MILLIS,
                "slowest " + slowest + " ms");
        }
    }

    /**
     * Once enough requests have failed discovery, requests fail at once and
     * send nothing until the recovery period has passed, when one attempt
     * is made.
     */
    @Test
    public void Process_AfterFailedRequests_HeldBackForTheRecoveryPeriod()
        throws Exception {
        CloudRequestEngine engine = builder()
            .setTimeOutSeconds(SHORT_LIMIT_SECONDS)
            .setRecoverySeconds(SHORT_RECOVERY_SECONDS)
            .build();

        try (Pipeline pipeline = pipeline(engine)) {
            // 50 requests fail one attempt, more than the 10 that start the
            // recovery period.
            processMany(pipeline, CONCURRENT_REQUESTS);
            long failedAt = System.nanoTime();
            assertEquals(4, server.accepted(), "connections");

            List<Run> heldBack = processMany(pipeline, CONCURRENT_REQUESTS);
            long slowest = slowest(heldBack);
            System.out.println(CONCURRENT_REQUESTS + " requests in the " +
                "recovery period: slowest " + slowest + " ms");
            assertTrue(slowest < HELD_BACK_MILLIS, "slowest " + slowest + " ms");
            for (Run run : heldBack) {
                assertTrue(run.message.contains("tries them again in"),
                    run.message);
            }
            assertEquals(4, server.accepted(), "connections");

            long waited = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - failedAt);
            Thread.sleep(Math.max(0,
                (long) (SHORT_RECOVERY_SECONDS * 1000) + 100 - waited));
            List<Run> after = processMany(pipeline, CONCURRENT_REQUESTS);
            slowest = slowest(after);
            System.out.println(CONCURRENT_REQUESTS + " requests after the " +
                "recovery period: slowest " + slowest + " ms, limit " +
                SHORT_LIMIT_SECONDS * 1000 + " ms");
            assertTrue(slowest < SHORT_LIMIT_SECONDS * 1000 + MARGIN_MILLIS,
                "slowest " + slowest + " ms");
            assertEquals(6, server.accepted(), "connections");
        }
    }

    /**
     * A quiet engine tries discovery again after a failure, until the
     * number of requests set by setFailuresToEnterRecovery have failed.
     */
    @Test
    public void Process_QuietEngine_TriesAgainUntilEnoughFailures()
        throws Exception {
        CloudRequestEngine engine = builder()
            .setTimeOutSeconds(SHORT_LIMIT_SECONDS)
            .setFailuresToEnterRecovery(2)
            .build();

        try (Pipeline pipeline = pipeline(engine)) {
            processMany(pipeline, 1);
            assertEquals(4, server.accepted(), "connections");
            processMany(pipeline, 1);
            assertEquals(6, server.accepted(), "connections");
            List<Run> heldBack = processMany(pipeline, 1);
            assertTrue(heldBack.get(0).message.contains("tries them again in"),
                heldBack.get(0).message);
            assertEquals(6, server.accepted(), "connections");
        }
    }

    /**
     * With a recovery period of zero, each request after a failure tries
     * discovery again.
     */
    @Test
    public void Process_NoRecoveryPeriod_EachRequestTriesAgain()
        throws Exception {
        CloudRequestEngine engine = builder()
            .setTimeOutSeconds(SHORT_LIMIT_SECONDS)
            .setRecoverySeconds(0)
            .build();

        try (Pipeline pipeline = pipeline(engine)) {
            for (int i = 0; i < 3; i++) {
                processMany(pipeline, 1);
            }
            assertEquals(8, server.accepted(), "connections");
        }
    }

    /**
     * The builder gives the engine the recovery period, failures and window
     * of the specification when none are set.
     */
    @Test
    public void Build_DefaultRecoveryPeriodIsSixtySeconds() throws Exception {
        CloudRequestEngineDefault engine = (CloudRequestEngineDefault)
            builder().setTimeOutSeconds(SHORT_LIMIT_SECONDS).build();
        assertEquals(60.0, engine.getRecoverySeconds());
        assertEquals(10, engine.getFailuresToEnterRecovery());
        assertEquals(100, engine.getFailuresWindowSeconds());
    }

    private CloudRequestEngineBuilder builder() {
        return new CloudRequestEngineBuilder(loggerFactory)
            .setResourceKey("resource_key")
            .setEndpoint(server.endpoint());
    }

    private Pipeline pipeline(CloudRequestEngine engine) throws Exception {
        return new PipelineBuilder(loggerFactory)
            .setSuppressProcessException(true)
            .addFlowElement(engine)
            .build();
    }

    /** One request's time and outcome. */
    private static final class Run {
        private long millis;
        private boolean failed;
        private String message = "";
    }

    /**
     * Processes requests on threads of their own, started together, and
     * fails if they have not all finished in {@link #STUCK_SECONDS}.
     */
    private static List<Run> processMany(Pipeline pipeline, int count)
        throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Run>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            futures.add(threads.submit(() -> {
                start.await();
                return process(pipeline);
            }));
        }
        start.countDown();
        threads.shutdown();
        boolean finished = threads.awaitTermination(
            STUCK_SECONDS, TimeUnit.SECONDS);
        threads.shutdownNow();
        assertTrue(finished, count + " requests still running after " +
            STUCK_SECONDS + " seconds");
        List<Run> runs = new ArrayList<>();
        for (Future<Run> future : futures) {
            runs.add(future.get());
        }
        return runs;
    }

    /**
     * Processes {@link #STEADY_REQUESTS} requests, starting one every
     * {@link #STEADY_GAP_MILLIS}, each on a thread of its own, and fails if
     * they have not all finished in {@link #STUCK_SECONDS} after the last
     * one started.
     */
    private static List<Run> processSteadily(Pipeline pipeline)
        throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(STEADY_REQUESTS);
        List<Future<Run>> futures = new ArrayList<>();
        for (int i = 0; i < STEADY_REQUESTS; i++) {
            futures.add(threads.submit(() -> process(pipeline)));
            Thread.sleep(STEADY_GAP_MILLIS);
        }
        threads.shutdown();
        boolean finished = threads.awaitTermination(
            STUCK_SECONDS, TimeUnit.SECONDS);
        threads.shutdownNow();
        assertTrue(finished, STEADY_REQUESTS + " requests still running " +
            "after " + STUCK_SECONDS + " seconds");
        List<Run> runs = new ArrayList<>();
        for (Future<Run> future : futures) {
            runs.add(future.get());
        }
        return runs;
    }

    /** Processes one request, timing it and keeping its errors' text. */
    private static Run process(Pipeline pipeline) throws Exception {
        Run run = new Run();
        long started = System.nanoTime();
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", "iPhone");
            data.process();
            run.millis = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - started);
            run.failed = data.getErrors() != null &&
                data.getErrors().isEmpty() == false;
            if (run.failed) {
                for (FlowError error : data.getErrors()) {
                    run.message += String.valueOf(
                        error.getThrowable().getMessage());
                }
            }
        }
        return run;
    }

    private static long slowest(List<Run> runs) {
        long slowest = 0;
        for (Run run : runs) {
            slowest = Math.max(slowest, run.millis);
        }
        return slowest;
    }

    /** A server that accepts every connection and never answers. */
    private static final class SilentServer implements AutoCloseable {
        private final ServerSocket socket;
        private final AtomicInteger accepted = new AtomicInteger();
        private final List<Socket> open =
            Collections.synchronizedList(new ArrayList<Socket>());

        SilentServer() throws IOException {
            socket = new ServerSocket(0, CONCURRENT_REQUESTS * 2,
                InetAddress.getByName("127.0.0.1"));
            Thread thread = new Thread(this::accept, "silent-server");
            thread.setDaemon(true);
            thread.start();
        }

        private void accept() {
            while (socket.isClosed() == false) {
                try {
                    Socket client = socket.accept();
                    accepted.incrementAndGet();
                    open.add(client);
                } catch (IOException e) {
                    return;
                }
            }
        }

        String endpoint() {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/api/v4/";
        }

        int accepted() {
            return accepted.get();
        }

        @Override
        public void close() throws IOException {
            socket.close();
            synchronized (open) {
                for (Socket client : open) {
                    client.close();
                }
            }
        }
    }
}
