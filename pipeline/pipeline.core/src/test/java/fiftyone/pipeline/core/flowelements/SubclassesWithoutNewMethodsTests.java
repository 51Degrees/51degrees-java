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

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.testclasses.data.TestElementData;
import fiftyone.pipeline.core.typed.TypedKey;
import fiftyone.pipeline.core.typed.TypedKeyDefault;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * Code written against the last release, which extends the base classes
 * without the methods this release added to them, still compiles and gets
 * the same results: a Flow Element that does not give getDataType, a
 * Pipeline builder that does not give self, and a typed key made from a
 * name alone.
 */
public class SubclassesWithoutNewMethodsTests {

    private static final ILoggerFactory LOGGER_FACTORY =
        LoggerFactory.getILoggerFactory();

    private static final Logger LOGGER =
        LoggerFactory.getLogger(SubclassesWithoutNewMethodsTests.class);

    /**
     * A Flow Element that leaves its data type open and does not give
     * getDataType.
     */
    static class Middle<TData extends ElementData>
        extends FlowElementBase<TData, ElementPropertyMetaData> {

        Middle(ElementDataFactory<TData> factory) {
            super(LOGGER, factory);
        }

        @Override
        protected void processInternal(FlowData data) {
            data.getOrAdd(getTypedDataKey(), getDataFactory());
        }

        @Override
        public String getElementDataKey() {
            return "middle";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.<String>emptyList());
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

    /** Gives the data type through the class it extends. */
    static class Leaf extends Middle<TestElementData> {
        Leaf() {
            super((flowData, element) -> new TestElementData(LOGGER, flowData));
        }
    }

    /** Gives the data type to FlowElementBase directly. */
    static class Direct
        extends FlowElementBase<TestElementData, ElementPropertyMetaData> {

        Direct() {
            super(LOGGER,
                (flowData, element) -> new TestElementData(LOGGER, flowData));
        }

        @Override
        protected void processInternal(FlowData data) {
        }

        @Override
        public String getElementDataKey() {
            return "direct";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.<String>emptyList());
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

    /** A Pipeline builder that does not give self. */
    static class Builder extends PipelineBuilderBase<Builder> {
        Builder() {
            super(LOGGER_FACTORY);
        }
    }

    @Test
    public void elementGivingTheTypeDirectly_KeyHasThatType() {
        assertEquals(TestElementData.class,
            new Direct().getTypedDataKey().getType());
    }

    @Test
    public void elementGivingTheTypeThroughItsBase_KeyHasThatType() {
        assertEquals(TestElementData.class,
            new Leaf().getTypedDataKey().getType());
    }

    @Test
    public void elementLeavingTheTypeOpen_KeyHasElementData() {
        Middle<TestElementData> open = new Middle<>(
            (flowData, element) -> new TestElementData(LOGGER, flowData));
        assertEquals(ElementData.class, open.getTypedDataKey().getType());
    }

    @Test
    public void elementWithoutGetDataType_ItsDataIsReadThroughItsKey()
        throws Exception {
        Leaf leaf = new Leaf();
        try (Pipeline pipeline = new PipelineBuilder(LOGGER_FACTORY)
                .addFlowElement(leaf)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            TestElementData read = data.get(leaf.getTypedDataKey());
            assertSame(data.get("middle"), read);
        }
    }

    @Test
    public void builderWithoutSelf_SettersReturnTheBuilder() {
        Builder builder = new Builder();
        assertSame(builder, builder.addFlowElement(new Direct()));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void typedKeyFromANameAlone_ReadsAnyType() {
        TypedKey<String> key = new TypedKeyDefault<>("name");
        assertEquals("name", key.getName());
        assertEquals(Object.class, key.getType());
    }
}
