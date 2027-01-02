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

package fiftyone.pipeline.javascriptbuilder;

import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElement;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.json.JSONObject;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.Logger;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JSON Builder and the JavaScript Builder in a Pipeline that has a
 * parallel group.
 * @see <a href="https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/features/properties.md#property-metadata">Specification</a>
 */
public class ParallelGroupTests {

    private static class SnippetData extends ElementDataBase {
        SnippetData(Logger logger, FlowData flowData) {
            super(logger, flowData);
        }
    }

    /** Populates one JavaScript property for the page to run. */
    private static class Snippet
        extends FlowElementBase<SnippetData, ElementPropertyMetaData> {

        private final String key;

        private final Logger log;

        Snippet(TestLoggerFactory loggers, String key) {
            super(loggers.getLogger(key), null);
            this.key = key;
            this.log = loggers.getLogger(key);
        }

        @Override
        protected Class<SnippetData> getDataType() {
            return SnippetData.class;
        }

        @Override
        protected void processInternal(FlowData data) {
            data.getOrAdd(key, flowData -> new SnippetData(log, flowData))
                .put("snippet", new JavaScript("var " + key + " = 1;"));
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
                    "snippet", this, "", JavaScript.class, true));
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * The page gets its script, and its JSON lists the JavaScript
     * properties, with no group, with the builders after a group, and with
     * the JavaScript Builder in one. No error is recorded, whether or not
     * the Pipeline suppresses exceptions.
     */
    @ParameterizedTest
    @CsvSource({
        "no group, false", "after a group, false", "in a group, false",
        "no group, true", "after a group, true", "in a group, true"})
    public void parallelGroup_ThePageGetsItsScriptAndProperties(
        String place, boolean suppress) throws Exception {
        TestLoggerFactory loggers = new TestLoggerFactory(null);
        JavaScriptBuilderElement script =
            new JavaScriptBuilderElementBuilder(loggers)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false)
                .build();
        PipelineBuilder builder = new PipelineBuilder(loggers);
        builder.addFlowElement(new SequenceElementBuilder(loggers).build());
        FlowElement<?, ?> one = new Snippet(loggers, "one");
        FlowElement<?, ?> two = new Snippet(loggers, "two");
        if (place.equals("after a group")) {
            builder.addFlowElementsParallel(
                new FlowElement<?, ?>[] {one, two});
        } else {
            builder.addFlowElement(one).addFlowElement(two);
        }
        builder.addFlowElement(
            new JsonBuilderElementBuilder(loggers).build());
        if (place.equals("in a group")) {
            builder.addFlowElementsParallel(new FlowElement<?, ?>[] {
                script, new Snippet(loggers, "beside")});
        } else {
            builder.addFlowElement(script);
        }
        try (Pipeline pipeline = builder
                 .setSuppressProcessException(suppress).build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            assertTrue(
                data.getErrors() == null || data.getErrors().isEmpty(),
                "The Flow Data has errors " + data.getErrors());
            List<Object> listed = new JSONObject(
                data.get(JsonBuilderData.class).getJson())
                .getJSONArray("javascriptProperties").toList();
            assertEquals(2, listed.size(), "Listed " + listed);
            assertTrue(listed.contains("one.snippet"), "Listed " + listed);
            assertTrue(listed.contains("two.snippet"), "Listed " + listed);
            String text = data.getFromElement(script).getJavaScript();
            assertTrue(text.contains("two.snippet"), text);
        }
    }
}
