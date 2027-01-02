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
import fiftyone.pipeline.core.exceptions.PipelineDataException;
import fiftyone.pipeline.core.testclasses.data.TestElementData;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The properties of the members of a parallel group are found as those of
 * any other element are, as the specification has property metadata
 * available at the Pipeline for the properties of all its elements.
 * @see <a href="https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/features/properties.md#property-metadata">Specification</a>
 */
public class ParallelGroupPropertyTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** Populates one property, whose value is the element's data key. */
    private static class OneProperty
        extends FlowElementBase<TestElementData, ElementPropertyMetaData> {

        private final String key;

        private final String property;

        OneProperty(String key, String property) {
            super(LOGGERS.getLogger(key), null);
            this.key = key;
            this.property = property;
        }

        @Override
        protected Class<TestElementData> getDataType() {
            return TestElementData.class;
        }

        @Override
        protected void processInternal(FlowData data) {
            data.getOrAdd(
                key,
                flowData -> new TestElementData(
                    LOGGERS.getLogger(key), flowData))
                .put(property, "from " + key);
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
            return Collections.<ElementPropertyMetaData>singletonList(
                new ElementPropertyMetaDataDefault(
                    property, this, "category", String.class, true));
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /** One element, then a group of an element and another group. */
    private static Pipeline pipeline(String lastProperty) throws Exception {
        return new PipelineBuilder(LOGGERS)
            .addFlowElement(new OneProperty("alone", "first"))
            .addFlowElementsParallel(new FlowElement<?, ?>[] {
                new OneProperty("member", "second"),
                new ParallelElements(
                    LOGGERS.getLogger("inner"),
                    Collections.<FlowElement<?, ?>>singletonList(
                        new OneProperty("inner", lastProperty)))})
            .build();
    }

    /** Get where returns the values of a group's members, at any depth. */
    @Test
    public void ParallelGroup_GetWhere_HasTheMembersValues()
        throws Exception {
        Map<String, String> expected = new HashMap<>();
        expected.put("alone.first", "from alone");
        expected.put("member.second", "from member");
        expected.put("inner.third", "from inner");
        try (Pipeline pipeline = pipeline("third");
             FlowData data = pipeline.createFlowData()) {
            data.process();
            assertEquals(expected, data.getWhere(property -> true));
            assertEquals(
                Collections.singletonMap("member.second", "from member"),
                data.getWhere(
                    property -> property.getName().equals("second")));
        }
    }

    /** A property of a member is found by its name, in any letter case. */
    @Test
    public void ParallelGroup_GetAs_FindsAMembersProperty() throws Exception {
        try (Pipeline pipeline = pipeline("third");
             FlowData data = pipeline.createFlowData()) {
            data.process();
            assertEquals("from alone", data.getAs("first", String.class));
            assertEquals("from member", data.getAs("Second", String.class));
            assertEquals("from inner", data.getAs("third", String.class));
        }
    }

    /** A name that no element has is refused as it is with no group. */
    @Test
    public void ParallelGroup_GetAs_NoSuchProperty() throws Exception {
        try (Pipeline pipeline = pipeline("third");
             FlowData data = pipeline.createFlowData()) {
            data.process();
            PipelineDataException refused = assertThrows(
                PipelineDataException.class,
                () -> data.getAs("fourth", String.class));
            assertTrue(refused.getMessage(),
                refused.getMessage().contains("Could not find property"));
        }
    }

    /**
     * A name that a member and another element both have is refused as it is
     * with no group.
     */
    @Test
    public void ParallelGroup_GetAs_TwoWithTheName() throws Exception {
        try (Pipeline pipeline = pipeline("first");
             FlowData data = pipeline.createFlowData()) {
            data.process();
            PipelineDataException refused = assertThrows(
                PipelineDataException.class,
                () -> data.getAs("first", String.class));
            assertTrue(refused.getMessage(),
                refused.getMessage().contains("Multiple matches"));
        }
    }
}
