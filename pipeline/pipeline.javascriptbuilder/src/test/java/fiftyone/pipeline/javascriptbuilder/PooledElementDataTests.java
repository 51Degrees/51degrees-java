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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The JSON Builder and JavaScript Builder Element Data are pooled. A reference kept
 * after its Flow Data is closed must raise when read, and must never show
 * the values of a later request.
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
    public void json_KeptAfterClose_Raises() throws Exception {
        keptAfterClose_Raises("json-builder", "json",
            d -> ((JsonBuilderData) d).getJson());
    }

    @Test
    public void javaScript_KeptAfterClose_Raises() throws Exception {
        keptAfterClose_Raises("javascript-builder", "javascript",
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
     * another request. Every read through the kept references raises, and
     * the new request reads its own values.
     */
    private void keptAfterClose_Raises(
        String key,
        String property,
        Function<Object, Object> read) throws Exception {
        FlowData first = pipeline.createFlowData();
        try {
            first.process();
            Object kept = first.get(key);
            Object value = read.apply(kept);
            assertNotNull(value);
            Map<String, Object> view = ((ElementData) kept).asKeyMap();
            first.close();

            try (FlowData second = pipeline.createFlowData()) {
                second.process();
                Object own = second.get(key);
                assertThrows(IllegalStateException.class,
                    () -> read.apply(kept));
                assertThrows(IllegalStateException.class,
                    () -> ((ElementData) kept)
                        .asKeyMap().size());
                assertThrows(IllegalStateException.class,
                    () -> ((ElementData) kept)
                        .get(property));
                assertThrows(IllegalStateException.class,
                    () -> read.apply(first.get(key)));
                assertThrows(IllegalStateException.class,
                    () -> view.get(property));
                assertThrows(IllegalStateException.class,
                    () -> view.entrySet().iterator().hasNext());
                assertThrows(IllegalStateException.class, view::toString);
                assertNotNull(read.apply(own));
                assertNotEquals(value, read.apply(own),
                    "The new request has its own session in its values");
            }
        } finally {
            // A second close does nothing.
            first.close();
        }
    }

    /**
     * A thread reads a kept reference while this one closes its Flow Data
     * and processes more requests. Each read gives the kept request's value
     * or raises, never anything else.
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
                    // The read after stop is set comes after the close, so it
                    // must raise.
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
        assertEquals(ROUNDS, raised.get(),
            "Readers that saw the close");
    }
}
