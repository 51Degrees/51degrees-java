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

package fiftyone.pipeline.engines.performance;

import fiftyone.caching.LruPutCache;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngine;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngineBuilder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;

import static fiftyone.pipeline.util.StringManipulation.stringJoin;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PipelineOverheadTests {
    static Logger logger = LoggerFactory.getLogger("testLogger");
    private Pipeline pipeline;
    private EmptyEngine engine;
    final private double maxOverheadPerCallMillis = 0.1;

    static class TestCallable implements Callable<Long> {
        final int iterations;
        final Pipeline pipeline;
        final Map<String, Object> evidence;

        TestCallable(Pipeline pipeline, int iterations) {
            this(pipeline, iterations, null);
        }
        TestCallable(Pipeline pipeline, int iterations, Map<String, Object> evidence) {
            this.pipeline = pipeline;
            this.iterations = iterations;
            this.evidence = evidence;
        }

        @Override
        public Long call() throws Exception {
            long start = System.currentTimeMillis();
            for (int j = 0; j < iterations; j++) {
                try (FlowData flowData = pipeline.createFlowData()) {
                    if (Objects.nonNull(this.evidence)) {
                        flowData.addEvidence(this.evidence);
                    }
                    flowData.process();
                }
            }
            return System.currentTimeMillis() - start;
        }
    }


    @Before
    public void Initialise() throws Exception {
        ILoggerFactory loggerFactory = LoggerFactory.getILoggerFactory();
        PipelineBuilder builder = new PipelineBuilder(loggerFactory);
        engine = new EmptyEngineBuilder(loggerFactory)
                .build();

        pipeline = builder.addFlowElement(engine)
            .build();
    }

    @After
    public void tearDown() throws Exception {
        pipeline.close();
        engine.close();
    }

    /**
     * One Process call of a measured round.
     */
    @FunctionalInterface
    interface ProcessCall {
        void run() throws Exception;
    }

    /**
     * Process calls in each round.
     */
    private static final int Iterations = 10_000;

    /**
     * Rounds measured, and the number discarded first so that the JIT has
     * compiled the code. The median of the rounds is checked, so one round
     * slowed by a busy runner or a garbage collection does not fail a test,
     * whilst a cost on every call does.
     */
    private static final int MeasuredRounds = 7;
    private static final int WarmUpRounds = 2;

    /**
     * Returns the milliseconds per Process call of each measured round,
     * lowest first, after the warm up rounds. Logs them on one line that
     * names the test, which ci/run-unit-tests.ps1 copies to the build log,
     * so each runner's figures can be read there whether the test passes
     * or fails.
     */
    private static double[] measureRounds(String test, ProcessCall call)
        throws Exception {
        for (int i = 0; i < WarmUpRounds; i++) {
            measureRound(call);
        }
        double[] rounds = new double[MeasuredRounds];
        for (int i = 0; i < rounds.length; i++) {
            rounds[i] = measureRound(call);
        }
        Arrays.sort(rounds);
        logger.info("PipelineOverheadTests {} rounds in ms per call {}, " +
            "median {}", test, Arrays.toString(rounds), median(rounds));
        return rounds;
    }

    private static double measureRound(ProcessCall call) throws Exception {
        long start = System.nanoTime();
        for (int i = 0; i < Iterations; i++) {
            call.run();
        }
        return (System.nanoTime() - start) / 1_000_000.0 / Iterations;
    }

    /**
     * The median of an odd number of rounds, in any order.
     */
    static double median(double[] rounds) {
        double[] sorted = rounds.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    /**
     * Fails when the median round is not below the limit. The message lists
     * every round, so a failure shows them by itself. They tell a runner
     * slow for the whole test from a slow round or two.
     */
    private void assertBelowLimit(double[] rounds) {
        assertTrue(
            "Pipeline overhead per Process call was " + median(rounds) +
                "ms. Maximum permitted is " + maxOverheadPerCallMillis +
                ". Rounds in ms per call " + Arrays.toString(rounds),
            median(rounds) < maxOverheadPerCallMillis);
    }

    private void processOnce(Map<String, Object> evidence) throws Exception {
        try (FlowData flowData = pipeline.createFlowData()) {
            if (evidence != null) {
                flowData.addEvidence(evidence);
            }
            flowData.process();
        }
    }

    /**
     * Gives the engine a cache, and a process cost so high that every call
     * the cache does not answer costs far more than the overhead permitted.
     * Then fills the cache with the one call that misses it.
     *
     * @return the evidence the cache holds the answer for
     */
    private Map<String, Object> fillCache() throws Exception {
        CacheConfiguration cacheConfig = new CacheConfiguration(
            new LruPutCache.Builder(),100);
        engine.setCache(new FlowCacheDefault(cacheConfig));
        engine.setProcessCost(200);
        Map<String, Object> evidence = new HashMap<>();
        evidence.put("test.value", 10);
        processOnce(evidence);
        return evidence;
    }

    @Test
    public void PipelineOverhead_NoCache() throws Exception {
        double[] rounds = measureRounds("PipelineOverhead_NoCache",
            () -> processOnce(null));

        // The engine ran in every call.
        assertEquals((WarmUpRounds + MeasuredRounds) * Iterations,
            engine.getProcessCount());
        assertBelowLimit(rounds);
    }

    @Test
    public void PipelineOverhead_Cache() throws Exception {
        // The call that misses the cache costs 0.2 sec, so it is made before
        // timing starts. Timed, it would measure the process cost and not the
        // overhead.
        final Map<String, Object> evidence = fillCache();
        double[] rounds = measureRounds("PipelineOverhead_Cache",
            () -> processOnce(evidence));

        // The cache answered every call after the first.
        assertEquals(1, engine.getProcessCount());
        assertBelowLimit(rounds);
    }

    /**
     * The median of seven rounds is the fourth lowest, so up to three slow
     * rounds leave it where it was, and four move it.
     */
    @Test
    public void Median_IgnoresUpToThreeSlowRounds() {
        double usual = 0.001;
        double slow = 0.21;
        assertEquals(usual, median(new double[]{
            usual, slow, usual, usual, usual, usual, usual}), 0);
        assertEquals(usual, median(new double[]{
            slow, usual, slow, usual, slow, usual, usual}), 0);
        assertEquals(slow, median(new double[]{
            slow, usual, slow, usual, slow, slow, usual}), 0);
    }

    @Test
    public void PipelineOverhead_Concurrency() throws InterruptedException, ExecutionException {
        // use half the available processors, we don't know what the rest are doing
        int threads = Math.max(Runtime.getRuntime().availableProcessors() / 2, 1);
        final int iterations = 800_000;
        List<Callable<Long>> callables = new ArrayList<>();

        // Create the threads.
        // Each will create a FlowData instance and process it.
        for (int i = 0; i < threads; i++) {
            callables.add(new TestCallable(pipeline, iterations));
        }
        // Start all tasks together
        ExecutorService service = Executors.newFixedThreadPool(threads);
        List<Future<Long>> results = service.invokeAll(callables);

        // Wait for tasks to complete.
        // Calculate the time per call from the task results.
        List<String> times = new ArrayList<>();
        int overran = 0;
        for (Future<Long> result : results) {
            double time = (double) result.get() / iterations;
            if (time >= maxOverheadPerCallMillis) {
                overran++;
            }
            times.add(Double.toString(time));
        }
        logger.info("Process cost {}", engine.getProcessCost());
        logger.info("Times were {}", stringJoin(times, ","));

        // The engine ran in every call.
        assertEquals(threads * iterations, engine.getProcessCount());
        assertEquals(
            "Pipeline overhead per Process call was too high for " +
                overran + " out of " + threads + "threads. Maximum permitted " +
                "is "+ maxOverheadPerCallMillis +". Actual results: " + stringJoin(times, ","),
            0, overran);
    }
}
