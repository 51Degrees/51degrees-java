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

package fiftyone.pipeline.core.flowelements;

import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Element Data that can be pooled is closed when the Flow Data that holds it
 * is closed. A kept reference then raises on every read, and never shows the
 * values of another request.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/thread-safety.md#element-data">Specification</a>
 */
public class ElementDataPoolTests {

    private static final Logger LOGGER =
        LoggerFactory.getLogger(ElementDataPoolTests.class);

    private static final int REQUESTS = 1000;

    private static final int THREADS = 8;

    private static final long WAIT_SECONDS = 60;

    /**
     * Element Data whose only state is its map, so it can be pooled.
     */
    public static class PooledData extends ElementDataBase {
        public PooledData(Logger logger, FlowData flowData) {
            super(logger, flowData);
        }

        protected boolean isPoolable() {
            return true;
        }
    }

    /**
     * Counts the Element Data it allocates, and writes the request's value
     * into its own, with a mark on the first request only.
     */
    private static class Counter
        extends FlowElementBase<PooledData, ElementPropertyMetaData> {

        @Override
        protected Class<PooledData> getDataType() {
            return PooledData.class;
        }
        private final AtomicInteger allocated;

        Counter(AtomicInteger allocated) {
            super(LOGGER, (flowData, element) -> {
                allocated.incrementAndGet();
                return new PooledData(LOGGER, flowData);
            });
            this.allocated = allocated;
        }

        @Override
        protected void processInternal(FlowData data) {
            PooledData own = data.getOrAdd(getTypedDataKey(), getDataFactory());
            Object request = data.getEvidence().get("query.request");
            assertNull("A pooled instance kept the last request's value",
                own.get("request"));
            own.put("request", request);
            if ("0".equals(request)) {
                own.put("first", "only");
            }
        }

        @Override
        public String getElementDataKey() {
            return "counter";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.singletonList("query.request"));
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * Element Data that can be pooled and that a lazy task writes, until the
     * task the test gives it has finished.
     */
    public static class TaskData extends ElementDataBase {
        private volatile CompletableFuture<Void> task = null;

        public TaskData(Logger logger, FlowData flowData) {
            super(logger, flowData);
        }

        protected boolean isPoolable() {
            return true;
        }

        protected boolean hasLazyTaskRunning() {
            return task != null && task.isDone() == false;
        }
    }

    /**
     * Gives its Element Data the next task the test sets.
     */
    private static class TaskStarter
        extends FlowElementBase<TaskData, ElementPropertyMetaData> {

        @Override
        protected Class<TaskData> getDataType() {
            return TaskData.class;
        }
        private volatile CompletableFuture<Void> next = null;

        TaskStarter() {
            super(LOGGER,
                (flowData, element) -> new TaskData(LOGGER, flowData));
        }

        @Override
        protected void processInternal(FlowData data) {
            data.getOrAdd(getTypedDataKey(), getDataFactory()).task = next;
        }

        @Override
        public String getElementDataKey() {
            return "task";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(Collections.emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    private static TaskData process(Pipeline pipeline) throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.process();
            return (TaskData) data.get("task");
        }
    }

    private static void request(Pipeline pipeline, int i) throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.request", Integer.toString(i));
            data.process();
            ElementDataBase own = (ElementDataBase) data.get("counter");
            assertEquals(Integer.toString(i), own.get("request"));
            if (i != 0) {
                assertNull("A pooled instance kept the first request's mark",
                    own.get("first"));
            }
        }
    }

    @Test
    public void oneThread_EachRequestReadsItsOwnValues() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            for (int i = 0; i < REQUESTS; i++) {
                request(pipeline, i);
            }
        }
    }

    @Test
    public void manyThreads_EachRequestReadsItsOwnValues() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                final int first = t * REQUESTS + 1;
                done.add(threads.submit(() -> {
                    for (int i = first; i < first + REQUESTS; i++) {
                        request(pipeline, i);
                    }
                    return null;
                }));
            }
            for (Future<?> each : done) {
                each.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void runningLazyTask_InstanceIsClosedAndNotGivenOutAgain()
        throws Exception {
        TaskStarter starter = new TaskStarter();
        CompletableFuture<Void> running = new CompletableFuture<>();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(starter)
                .setAutoCloseElements(true)
                .build()) {
            starter.next = running;
            TaskData first = process(pipeline);
            starter.next = CompletableFuture.completedFuture(null);
            TaskData second = process(pipeline);
            assertNotSame(first, second);
            assertTrue(first.isClosed());
            assertTrue(second.isClosed());
        } finally {
            running.complete(null);
        }
    }

    /**
     * Every way to read a kept reference fails once its Flow Data is closed,
     * and the next request reads only its own values.
     */
    @Test
    public void keptAfterClose_EveryReadRaises() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            FlowData first = pipeline.createFlowData();
            try {
                first.addEvidence("query.request", "first");
                first.process();
                ElementDataBase kept = (ElementDataBase) first.get("counter");
                Map<String, Object> view = kept.asKeyMap();
                assertEquals("first", kept.get("request"));
                first.close();

                try (FlowData second = pipeline.createFlowData()) {
                    second.addEvidence("query.request", "second");
                    second.process();
                    assertNotSame(kept, second.get("counter"));
                    assertRaises(() -> kept.get("request"));
                    assertRaises(kept::asKeyMap);
                    assertRaises(() -> view.get("request"));
                    assertRaises(view::size);
                    assertRaises(() -> view.entrySet().iterator());
                    assertRaises(view::toString);
                    assertRaises(() ->
                        ((ElementDataBase) first.get("counter")).get("request"));
                    assertRaises(() -> ((ElementDataBase) first
                        .elementDataAsMap().get("counter")).get("request"));
                    assertEquals("second",
                        ((ElementDataBase) second.get("counter")).get("request"));
                }
            } finally {
                // A second close does nothing.
                first.close();
            }
        }
    }

    /**
     * An iteration started before the close fails at its next step.
     */
    @Test
    public void iterationAcrossClose_Raises() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            FlowData first = pipeline.createFlowData();
            try {
                first.addEvidence("query.request", "0");
                first.process();
                Iterator<Map.Entry<String, Object>> each =
                    ((ElementDataBase) first.get("counter"))
                        .asKeyMap().entrySet().iterator();
                assertTrue(each.hasNext());
                first.close();
                assertRaises(each::next);
            } finally {
                // A second close does nothing.
                first.close();
            }
        }
    }

    /**
     * A thread reads a kept reference while this one closes its Flow Data
     * and runs more requests. Each read gives the kept request's value or
     * raises, and never another request's value.
     */
    @Test
    public void readRacingClose_NeverSeesAnotherRequest() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        AtomicInteger foreign = new AtomicInteger();
        AtomicInteger raised = new AtomicInteger();
        int rounds = 500;
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            for (int round = 0; round < rounds; round++) {
                final String own = "kept" + round;
                FlowData first = pipeline.createFlowData();
                try {
                    first.addEvidence("query.request", own);
                    first.process();
                    ElementDataBase kept =
                        (ElementDataBase) first.get("counter");
                    AtomicBoolean stop = new AtomicBoolean(false);
                    Thread reader = new Thread(() -> {
                        // The read after stop is set comes after the close,
                        // so it must raise.
                        boolean last = false;
                        while (last == false) {
                            last = stop.get();
                            try {
                                if (own.equals(kept.get("request")) == false) {
                                    foreign.incrementAndGet();
                                }
                            } catch (IllegalStateException e) {
                                raised.incrementAndGet();
                                return;
                            }
                        }
                    });
                    reader.start();
                    first.close();
                    for (int i = 1; i < 4; i++) {
                        request(pipeline, i);
                    }
                    stop.set(true);
                    reader.join();
                } finally {
                    // A second close does nothing.
                    first.close();
                }
            }
        }
        assertEquals("Reads that gave another request's value",
            0, foreign.get());
        assertEquals("Readers that saw the close", rounds, raised.get());
    }

    /**
     * A cache holds the instance after its Flow Data is closed, so it stays
     * open.
     */
    @Test
    public void keptFromPool_StaysOpen() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            ElementDataBase kept;
            FlowData first = pipeline.createFlowData();
            try {
                first.addEvidence("query.request", "cached");
                first.process();
                kept = (ElementDataBase) first.get("counter");
                kept.keepFromPool();
            } finally {
                // A second close does nothing.
                first.close();
            }
            assertEquals("cached", kept.get("request"));
        }
    }

    /**
     * Closing a Flow Data a second time, as happens when the code that used
     * it and a web filter both close it, changes nothing for a later
     * request.
     */
    @Test
    public void closingTwice_LeavesTheNextRequestAlone() throws Exception {
        AtomicInteger allocated = new AtomicInteger();
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new Counter(allocated))
                .setAutoCloseElements(true)
                .build()) {
            FlowData first = pipeline.createFlowData();
            try {
                first.addEvidence("query.request", "first");
                first.process();
                first.close();
                try (FlowData second = pipeline.createFlowData()) {
                    second.addEvidence("query.request", "second");
                    second.process();
                    first.close();
                    assertEquals(
                        "The second request's value was overwritten",
                        "second",
                        ((ElementDataBase) second.get("counter"))
                            .get("request"));
                }
            } finally {
                first.close();
            }
        }
    }

    private static void assertRaises(ThrowingRunnable read) {
        try {
            read.run();
        } catch (IllegalStateException e) {
            return;
        } catch (Exception e) {
            throw new AssertionError("Raised " + e, e);
        }
        throw new AssertionError("A read after close did not raise");
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
