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

package fiftyone.pipeline.core.flowelements;

import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.testclasses.data.TestElementData;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * The properties a Pipeline and a Flow Data give for the elements of the
 * Pipeline.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/properties.md#property-metadata">Property metadata</a>
 */
public class PipelinePropertiesTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /**
     * Gives one list of properties. Each property's value is its own name.
     */
    private static class NamedElement
        extends FlowElementBase<TestElementData, ElementPropertyMetaData> {

        private final String key;

        private final List<ElementPropertyMetaData> properties =
            new ArrayList<>();

        NamedElement(String key, String... names) {
            super(LOGGERS.getLogger(key), null);
            this.key = key;
            for (String name : names) {
                properties.add(new ElementPropertyMetaDataDefault(
                    name, this, "category", String.class, true));
            }
        }

        @Override
        protected Class<TestElementData> getDataType() {
            return TestElementData.class;
        }

        @Override
        protected void processInternal(FlowData data) {
            TestElementData values = data.getOrAdd(
                key,
                flowData -> new TestElementData(
                    LOGGERS.getLogger(key), flowData));
            for (ElementPropertyMetaData property : properties) {
                values.put(property.getName(), property.getName());
            }
        }

        @Override
        public String getElementDataKey() {
            return key;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.<String>emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return properties;
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /** Makes an equal list of properties at each call. */
    private static class NewListElement extends NamedElement {
        NewListElement(String key, String... names) {
            super(key, names);
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return new ArrayList<>(super.getProperties());
        }
    }

    private static Pipeline build(FlowElement<?, ?>... elements)
        throws Exception {
        PipelineBuilder builder = new PipelineBuilder(LOGGERS)
            .setAutoCloseElements(true);
        for (FlowElement<?, ?> element : elements) {
            builder.addFlowElement(element);
        }
        return builder.build();
    }

    private static void assertAvailable(Pipeline pipeline, String... names) {
        assertEquals(
            new TreeSet<>(Arrays.asList(names)),
            new TreeSet<>(pipeline.getElementAvailableProperties()
                .get("named").keySet()));
    }

    @Test
    public void availableProperties_AreThoseOfTheElement() throws Exception {
        try (Pipeline pipeline =
                 build(new NamedElement("named", "first", "second"))) {
            assertAvailable(pipeline, "first", "second");
        }
    }

    @Test
    public void availableProperties_OfAGroupMember() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .setAutoCloseElements(true)
            .addFlowElementsParallel(new FlowElement<?, ?>[] {
                new NamedElement("named", "first"),
                new NamedElement("other", "second") })
            .build()) {
            assertAvailable(pipeline, "first");
        }
    }

    /** One map serves an element that makes a list at each call. */
    @Test
    public void availableProperties_ListMadeAtEachCall_OneMap()
        throws Exception {
        try (Pipeline pipeline =
                 build(new NewListElement("named", "first"))) {
            Map<String, ElementPropertyMetaData> properties =
                pipeline.getElementAvailableProperties().get("named");
            assertSame(
                properties,
                pipeline.getElementAvailableProperties().get("named"));
        }
    }

    @Test
    public void flowData_GivesThePropertiesOfTheElement() throws Exception {
        try (Pipeline pipeline =
                 build(new NamedElement("named", "first", "second"));
             FlowData data = pipeline.createFlowData()) {
            data.process();

            assertEquals(
                new TreeSet<>(Arrays.asList("named.first", "named.second")),
                new TreeSet<>(data.getWhere(property -> true).keySet()));
            assertEquals("first", data.getAs("first", String.class));
        }
    }
}
