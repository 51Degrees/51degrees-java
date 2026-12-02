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

package fiftyone.pipeline.javascriptbuilder;

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The JSON Builder and JavaScript Builder Element Data are not pooled, so a reference kept
 * after its Flow Data is closed can still be read, gives its own request's
 * values, and never shows the values of a later request.
 * @see <a href="https://github.com/51Degrees/specifications/blob/52e9b047/pipeline-specification/features/resource-cleanup.md#reusing-element-data">Specification</a>
 */
public class PooledElementDataTests {

    private static final int ROUNDS = 200;

    private final ILoggerFactory loggerFactory =
        LoggerFactory.getILoggerFactory();

    private Pipeline pipeline;

    @BeforeEach
    public void setUp() throws Exception {
        pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(
                new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(
                new JavaScriptBuilderElementBuilder(loggerFactory).build())
            .setAutoCloseElements(true)
            .build();
    }

    @AfterEach
    public void tearDown() throws Exception {
        pipeline.close();
    }

    @Test
    public void json_KeptAfterClose_Readable() throws Exception {
        keptAfterClose_Readable("json-builder", "json",
            d -> ((JsonBuilderData) d).getJson());
    }

    @Test
    public void javaScript_KeptAfterClose_Readable() throws Exception {
        keptAfterClose_Readable("javascript-builder", "javascript",
            d -> ((JavaScriptBuilderData) d).getJavaScript());
    }

    @Test
    public void json_ReadRacingClose_NeverSeesAnotherRequest()
        throws Exception {
        readRacingClose("json-builder", d -> ((JsonBuilderData) d).getJson());
    }

    @Test
    public void javaScript_ReadRacingClose_NeverSeesAnotherRequest()
        throws Exception {
        readRacingClose("javascript-builder",
            d -> ((JavaScriptBuilderData) d).getJavaScript());
    }

    /**
     * Keep the Element Data and its Flow Data, close it, then process
     * another request. Every read through the kept references gives the
     * kept request's values, and the new request reads its own.
     */
    private void keptAfterClose_Readable(
        String key,
        String property,
        Function<Object, Object> read) throws Exception {
        FlowData first = pipeline.createFlowData();
        try {
            first.process();
            Object kept = first.get(key);
            Object value = read.apply(kept);
            assertNotNull(value);
            Object stored = ((ElementData) kept).get(property);
            Map<String, Object> view = ((ElementData) kept).asKeyMap();
            first.close();

            try (FlowData second = pipeline.createFlowData()) {
                second.process();
                Object own = second.get(key);
                assertEquals(value, read.apply(kept));
                assertEquals(stored, ((ElementData) kept).get(property));
                assertEquals(stored, view.get(property));
                assertEquals(value, read.apply(first.get(key)));
                assertNotNull(read.apply(own));
            }
        } finally {
            // A second close does nothing.
            first.close();
        }
    }

    /**
     * A thread reads a kept reference while this one closes its Flow Data
     * and processes more requests. Each read gives the kept request's value,
     * never another request's, and never raises.
     */
    private void readRacingClose(
        String key,
        Function<Object, Object> read) throws Exception {
        AtomicInteger foreign = new AtomicInteger();
        AtomicInteger raised = new AtomicInteger();
        for (int round = 0; round < ROUNDS; round++) {
            FlowData first = pipeline.createFlowData();
            try {
                first.process();
                Object kept = first.get(key);
                Object value = read.apply(kept);
                AtomicBoolean stop = new AtomicBoolean(false);
                Thread reader = new Thread(() -> {
                    // The read after stop is set comes after the close, and
                    // still gives the kept request's value.
                    boolean last = false;
                    while (last == false) {
                        last = stop.get();
                        try {
                            Object now = read.apply(kept);
                            if (Objects.equals(value, now) == false) {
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
                for (int i = 0; i < 3; i++) {
                    try (FlowData next = pipeline.createFlowData()) {
                        next.process();
                    }
                }
                stop.set(true);
                reader.join();
            } finally {
                // A second close does nothing.
                first.close();
            }
        }
        assertEquals(0, foreign.get(),
            "Reads that gave a value of another request");
        assertEquals(0, raised.get(),
            "Reads that raised after the close");
    }
}
