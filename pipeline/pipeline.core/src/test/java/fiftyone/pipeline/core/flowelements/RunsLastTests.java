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

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.configuration.ElementOptions;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.testclasses.flowelements.MultiplyByElement;
import fiftyone.pipeline.core.testclasses.flowelements.RunsLastElement;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A Flow Element that must run last, as the usage sharing element must, is
 * moved after every other Flow Element and out of any parallel group, with
 * one warning naming it, whether the Pipeline is built in code or from a
 * configuration. A Pipeline that puts it anywhere else still builds.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/usage-sharing-element.md#position-in-the-pipeline">Specification</a>
 */
public class RunsLastTests {

    private static final String MOVED = "The test element must be the last " +
        "Flow Element and outside any parallel group, so it has been moved " +
        "to run after every other Flow Element.";

    private final TestLoggerFactory loggerFactory =
        new TestLoggerFactory(null);

    private List<String> warnings() {
        List<String> warnings = new ArrayList<>();
        for (TestLogger logger : loggerFactory.loggers) {
            warnings.addAll(logger.warningsLogged);
        }
        return warnings;
    }

    private void assertMovedOnce() {
        List<String> warnings = warnings();
        assertEquals(warnings.toString(), 1, warnings.size());
        assertEquals(MOVED, warnings.get(0));
    }

    private void assertNoWarning() {
        assertEquals(new ArrayList<String>(), warnings());
    }

    private static FlowElement<?, ?> last(Pipeline pipeline) {
        List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
        return elements.get(elements.size() - 1);
    }

    @Test
    public void RunsLast_First_MovedLast() throws Exception {
        RunsLastElement runsLast = new RunsLastElement();
        MultiplyByElement multiply = new MultiplyByElement(2);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(runsLast)
            .addFlowElement(multiply)
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(2, elements.size());
            assertSame(multiply, elements.get(0));
            assertSame(runsLast, last(pipeline));
        }
        assertMovedOnce();
    }

    @Test
    public void RunsLast_InAParallelGroup_MovedOutAndLast() throws Exception {
        RunsLastElement runsLast = new RunsLastElement();
        MultiplyByElement two = new MultiplyByElement(2);
        MultiplyByElement three = new MultiplyByElement(3);
        MultiplyByElement five = new MultiplyByElement(5);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(two)
            .addFlowElementsParallel(new FlowElement<?, ?>[]{
                three, runsLast, five})
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(3, elements.size());
            assertSame(two, elements.get(0));
            assertTrue(elements.get(1) instanceof ParallelElements);
            List<FlowElement<?, ?>> group =
                ((ParallelElements) elements.get(1)).getFlowElements();
            assertEquals(2, group.size());
            assertSame(three, group.get(0));
            assertSame(five, group.get(1));
            assertSame(runsLast, last(pipeline));
        }
        assertMovedOnce();
    }

    @Test
    public void RunsLast_InAGroupOfTwo_LeavesTheOtherInSeries()
        throws Exception {
        RunsLastElement runsLast = new RunsLastElement();
        MultiplyByElement three = new MultiplyByElement(3);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElementsParallel(new FlowElement<?, ?>[]{
                three, runsLast})
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(2, elements.size());
            assertSame(three, elements.get(0));
            assertSame(runsLast, last(pipeline));
        }
        assertMovedOnce();
    }

    @Test
    public void RunsLast_Several_KeepTheirOrderAtTheEnd() throws Exception {
        RunsLastElement first = new RunsLastElement();
        RunsLastElement second = new RunsLastElement();
        MultiplyByElement multiply = new MultiplyByElement(2);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(first)
            .addFlowElement(multiply)
            .addFlowElement(second)
            .build()) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(3, elements.size());
            assertSame(multiply, elements.get(0));
            assertSame(first, elements.get(1));
            assertSame(second, elements.get(2));
        }
        // Only the first was moved. The second was already last.
        assertMovedOnce();
    }

    @Test
    public void RunsLast_Last_BuiltWithoutWarning() throws Exception {
        RunsLastElement runsLast = new RunsLastElement();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new MultiplyByElement(2))
            .addFlowElement(runsLast)
            .build()) {
            assertSame(runsLast, last(pipeline));
        }
        assertNoWarning();
    }

    @Test
    public void RunsLast_ParallelGroupWithoutIt_Kept() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElementsParallel(new FlowElement<?, ?>[]{
                new MultiplyByElement(2), new MultiplyByElement(3)})
            .addFlowElement(new RunsLastElement())
            .build()) {
            FlowElement<?, ?> group = pipeline.getFlowElements().get(0);
            assertTrue(group instanceof ParallelElements);
            assertEquals(2,
                ((ParallelElements) group).getFlowElements().size());
        }
        assertNoWarning();
    }

    private static ElementOptions element(String builderName) {
        ElementOptions element = new ElementOptions();
        element.builderName = builderName;
        return element;
    }

    private static ElementOptions multiplyBy() {
        ElementOptions element = element("MultiplyByElement");
        element.buildParameters.put("Multiple", "8");
        return element;
    }

    @Test
    public void RunsLast_FirstInAConfiguration_MovedLast() throws Exception {
        PipelineOptions options = new PipelineOptions();
        options.elements.add(element("RunsLastElement"));
        options.elements.add(multiplyBy());
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            assertEquals(2, pipeline.getFlowElements().size());
            assertTrue(last(pipeline) instanceof RunsLastElement);
        }
        assertMovedOnce();
    }

    @Test
    public void RunsLast_InAParallelGroupInAConfiguration_MovedLast()
        throws Exception {
        ElementOptions group = new ElementOptions();
        group.subElements.add(multiplyBy());
        group.subElements.add(element("RunsLastElement"));
        PipelineOptions options = new PipelineOptions();
        options.elements.add(multiplyBy());
        options.elements.add(group);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            List<FlowElement<?, ?>> elements = pipeline.getFlowElements();
            assertEquals(3, elements.size());
            assertTrue(elements.get(1) instanceof MultiplyByElement);
            assertTrue(last(pipeline) instanceof RunsLastElement);
        }
        assertMovedOnce();
    }

    @Test
    public void RunsLast_LastInAConfiguration_Built() throws Exception {
        PipelineOptions options = new PipelineOptions();
        options.elements.add(multiplyBy());
        options.elements.add(element("RunsLastElement"));
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .buildFromConfiguration(options)) {
            assertTrue(last(pipeline) instanceof RunsLastElement);
        }
        assertNoWarning();
    }
}
