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

package fiftyone.pipeline.engines.fiftyone.flowelements;

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.configuration.ElementOptions;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.DataUploader;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngine;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngineBuilder;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The usage sharing element is the last Flow Element of every Pipeline a
 * builder makes. A Pipeline that puts it anywhere else, or in a parallel
 * group, still builds, with usage sharing moved last and one warning, in
 * code or from a configuration.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/usage-sharing-element.md#position-in-the-pipeline">Specification</a>
 */
public class ShareUsagePositionTests {

    private static final String MOVED = "The usage sharing element must be " +
        "the last Flow Element and outside any parallel group, so it has " +
        "been moved to run after every other Flow Element.";

    private final TestLoggerFactory loggerFactory =
        new TestLoggerFactory(LoggerFactory.getILoggerFactory());

    // Sends nothing anywhere when the element is closed.
    private ShareUsageElement shareUsage() throws Exception {
        return new ShareUsageBuilder(loggerFactory, mock(DataUploader.class))
            .build();
    }

    private EmptyEngine engine() throws Exception {
        return new EmptyEngineBuilder(loggerFactory).build();
    }

    // The warnings that say usage sharing was moved.
    private List<String> moved() {
        List<String> moved = new ArrayList<>();
        for (TestLogger logger : loggerFactory.loggers) {
            for (String warning : logger.warningsLogged) {
                if (warning.contains("must be the last Flow Element")) {
                    moved.add(warning);
                }
            }
        }
        return moved;
    }

    private void assertMovedOnce() {
        List<String> moved = moved();
        assertEquals(1, moved.size(), moved.toString());
        assertEquals(MOVED, moved.get(0));
    }

    private static void assertLast(Pipeline pipeline) {
        List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
        assertTrue(
            elements.get(elements.size() - 1) instanceof ShareUsageElement,
            "Usage sharing is not the last Flow Element.");
    }

    @Test
    public void ShareUsage_BeforeAnotherElement_MovedLast() throws Exception {
        ShareUsageElement shareUsage = shareUsage();
        EmptyEngine engine = engine();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(shareUsage)
            .addFlowElement(engine)
            .setAutoCloseElements(true)
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(2, elements.size());
            assertSame(engine, elements.get(0));
            assertSame(shareUsage, elements.get(1));
        }
        assertMovedOnce();
    }

    @Test
    public void ShareUsage_InAParallelGroup_MovedOutAndLast()
        throws Exception {
        ShareUsageElement shareUsage = shareUsage();
        EmptyEngine engine = engine();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElementsParallel(
                new FlowElement<?, ?>[]{engine, shareUsage})
            .setAutoCloseElements(true)
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(2, elements.size());
            assertSame(engine, elements.get(0));
            assertSame(shareUsage, elements.get(1));
        }
        assertMovedOnce();
    }

    @Test
    public void ShareUsage_Last_BuiltWithoutWarning() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(engine())
            .addFlowElement(shareUsage())
            .setAutoCloseElements(true)
            .build()) {
            assertLast(pipeline);
        }
        assertEquals(new ArrayList<String>(), moved());
    }

    private static ElementOptions element(String builderName) {
        ElementOptions element = new ElementOptions();
        element.builderName = builderName;
        return element;
    }

    @Test
    public void ShareUsage_FirstInAConfiguration_MovedLast() throws Exception {
        PipelineOptions options = new PipelineOptions();
        options.elements.add(element("ShareUsage"));
        options.elements.add(element("SetHeadersElement"));
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            assertEquals(2, pipeline.getFlowElements().size());
            assertLast(pipeline);
        }
        assertMovedOnce();
    }

    @Test
    public void ShareUsage_InAParallelGroupInAConfiguration_MovedLast()
        throws Exception {
        ElementOptions group = new ElementOptions();
        group.subElements.add(element("SetHeadersElement"));
        group.subElements.add(element("ShareUsage"));
        PipelineOptions options = new PipelineOptions();
        options.elements.add(group);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            assertEquals(2, pipeline.getFlowElements().size());
            assertLast(pipeline);
        }
        assertMovedOnce();
    }

    @Test
    public void FiftyOnePipelineBuilder_PutsShareUsageLast() throws Exception {
        try (Pipeline pipeline = new FiftyOnePipelineBuilder(loggerFactory)
            .addFlowElement(engine())
            .setAutoCloseElements(true)
            .build()) {
            assertLast(pipeline);
        }
        assertEquals(new ArrayList<String>(), moved());
    }

    @Test
    public void FiftyOnePipelineBuilder_FromAConfiguration_PutsShareUsageLast()
        throws Exception {
        PipelineOptions options = new PipelineOptions();
        options.elements.add(element("SetHeadersElement"));
        try (Pipeline pipeline = new FiftyOnePipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            assertLast(pipeline);
        }
        assertEquals(new ArrayList<String>(), moved());
    }
}
