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

package fiftyone.pipeline.engines.caching;

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.data.AspectDataBase;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * The key of a cached result has the Evidence of every Flow Element with a
 * part in it.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/caching.md">Specification</a>
 */
public class SharedDataKeysTests {

    private static final String USER_AGENT = "header.user-agent";
    private static final String NOTE = "query.note";

    private static final class Data extends AspectDataBase {
        Data(FlowData flowData, Engine engine) {
            super(LoggerFactory.getLogger(Data.class), flowData, engine);
        }
    }

    /** An engine with a cache, which counts the requests it processes. */
    private static class Engine
        extends AspectEngineBase<Data, AspectPropertyMetaData> {

        int processed;

        Engine() {
            super(LoggerFactory.getLogger(Engine.class),
                (flowData, element) -> new Data(flowData, (Engine) element));
            setCache(new FlowCacheDefault(new CacheConfiguration(10)));
        }

        @Override
        protected void processEngine(FlowData flowData, Data data) {
            processed++;
        }

        @Override
        public String getElementDataKey() {
            return "shared";
        }

        @Override
        protected Class<Data> getDataType() {
            return Data.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.singletonList(USER_AGENT));
        }

        @Override
        public List<AspectPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        public String getDataSourceTier() {
            return "Test";
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * A Flow Element that accepts one Evidence key. With the engine's
     * Element Data key it puts the value into the engine's data.
     */
    private static class Element
        extends FlowElementBase<ElementData, ElementPropertyMetaData> {

        private final String dataKey;
        private final String accepted;

        Element(String dataKey, String accepted) {
            super(LoggerFactory.getLogger(Element.class), null);
            this.dataKey = dataKey;
            this.accepted = accepted;
        }

        @Override
        protected void processInternal(FlowData flowData) {
            if (dataKey.equalsIgnoreCase("shared")) {
                flowData.get("shared").put(
                    "note", flowData.getEvidence().get(accepted));
            }
        }

        @Override
        public String getElementDataKey() {
            return dataKey;
        }

        @Override
        protected Class<ElementData> getDataType() {
            return ElementData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.singletonList(accepted));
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

    private static Pipeline pipeline(FlowElement<?, ?>... elements)
        throws Exception {
        PipelineBuilder builder =
            new PipelineBuilder(LoggerFactory.getILoggerFactory());
        for (FlowElement<?, ?> element : elements) {
            builder.addFlowElement(element);
        }
        return builder.build();
    }

    /** Processes a request, and returns the note in the engine's data. */
    private static Object note(Pipeline pipeline, String key, String value)
        throws Exception {
        try (FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence(USER_AGENT, "agent")
                .addEvidence(key, value)
                .process();
            return flowData.get("shared").get("note");
        }
    }

    @Test
    public void eachRequestHasTheValueForItsOwnEvidence() throws Exception {
        for (String key : Arrays.asList("shared", "SHARED")) {
            Engine engine = new Engine();
            try (Pipeline pipeline =
                pipeline(engine, new Element(key, NOTE));
                FlowData first = pipeline.createFlowData()) {
                first.addEvidence(USER_AGENT, "agent")
                    .addEvidence(NOTE, "first")
                    .process();

                assertEquals("second", note(pipeline, NOTE, "second"));
                assertEquals("first", first.get("shared").get("note"));
                assertEquals(2, engine.processed);
            }
        }
    }

    @Test
    public void aParallelGroupIsLookedInto() throws Exception {
        Engine engine = new Engine();
        try (Pipeline pipeline =
            new PipelineBuilder(LoggerFactory.getILoggerFactory())
                .addFlowElement(engine)
                .addFlowElementsParallel(new FlowElement<?, ?>[] {
                    new Element("other", "query.other"),
                    new Element("shared", NOTE)
                })
                .build()) {
            note(pipeline, NOTE, "first");
            note(pipeline, NOTE, "second");
            note(pipeline, "query.other", "third");
            assertEquals(3, engine.processed);
        }
    }

    @Test
    public void theSameEvidenceIsServedFromTheCache() throws Exception {
        Engine engine = new Engine();
        try (Pipeline pipeline =
            pipeline(engine, new Element("shared", NOTE))) {
            note(pipeline, NOTE, "first");
            assertEquals("first", note(pipeline, "query.NOTE", "first"));
            note(pipeline, "query.unread", "second");
            note(pipeline, "query.unread", "third");
            assertEquals(2, engine.processed);
        }
    }

    @Test
    public void elementsUpToTheLastOneWithTheKeyTakePart() throws Exception {
        Engine engine = new Engine();
        try (Pipeline pipeline = pipeline(
            new Element("before", "query.before"),
            engine,
            new Element("shared", NOTE),
            new Element("after", "query.after"))) {
            note(pipeline, "query.before", "first");
            note(pipeline, "query.before", "second");
            assertEquals(2, engine.processed);
            note(pipeline, "query.after", "first");
            note(pipeline, "query.after", "second");
            assertEquals(3, engine.processed);
        }
    }

    @Test
    public void anEngineWithAKeyOfItsOwnKeepsItsOwnFilter() throws Exception {
        Engine engine = new Engine();
        try (Pipeline one = pipeline(engine, new Element("other", NOTE));
             Pipeline two = pipeline(engine)) {
            note(one, NOTE, "first");
            note(one, NOTE, "second");
            note(two, NOTE, "third");
            assertEquals(1, engine.processed);
        }
    }

    @Test
    public void aSharedResultIsForItsOwnPipelineOnly() throws Exception {
        Engine engine = new Engine();
        try (Pipeline one = pipeline(engine, new Element("shared", NOTE));
             Pipeline two = pipeline(engine);
             Pipeline three = pipeline(engine, new Element("shared", NOTE))) {
            for (int i = 0; i < 2; i++) {
                note(one, "query.unread", "value");
                note(two, "query.unread", "value");
                note(three, "query.unread", "value");
            }
            assertEquals(3, engine.processed);
        }
    }

    @Test
    public void anElementThatCannotSayMayReadAnyKey() throws Exception {
        Engine engine = new Engine();
        boolean[] fails = {false};
        try (Pipeline pipeline = pipeline(
            new Element("unknown", "query.before") {
                @Override
                public EvidenceKeyFilter getEvidenceKeyFilter() {
                    if (fails[0]) {
                        throw new IllegalStateException("Not known yet.");
                    }
                    return super.getEvidenceKeyFilter();
                }
            },
            engine,
            new Element("shared", NOTE));
            FlowData first = pipeline.createFlowData();
            FlowData second = pipeline.createFlowData()) {
            first.addEvidence(USER_AGENT, "agent")
                .addEvidence(NOTE, "note").addEvidence("query.any", "first");
            second.addEvidence(USER_AGENT, "agent")
                .addEvidence(NOTE, "note").addEvidence("query.any", "second");
            fails[0] = true;
            first.process();
            second.process();
            assertEquals(2, engine.processed);
        }
    }

    @Test
    public void theEnginesOwnPartOfAValueCounts() throws Exception {
        for (boolean read : new boolean[] {false, true}) {
            Engine engine = new Engine() {
                @Override
                public EvidenceKeyFilter getCacheKeyFilter() {
                    return new EvidenceKeyFilterWhitelist(
                        Arrays.asList(USER_AGENT, "query.page")) {
                        @Override
                        public Object getDataKeyValue(
                            String key, Object value) {
                            return value.toString().split("#")[0];
                        }
                    };
                }
            };
            try (Pipeline pipeline = pipeline(
                engine,
                new Element("shared", read ? "query.page" : NOTE))) {
                note(pipeline, "query.page", "one#first");
                note(pipeline, "query.page", "one#second");
                assertEquals(read ? 2 : 1, engine.processed);
                note(pipeline, "query.page", "two#second");
                assertEquals(read ? 3 : 2, engine.processed);
            }
        }
    }
}
