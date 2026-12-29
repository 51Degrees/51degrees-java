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
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.PassedOnEvidence;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NeverPassedOnTests {

    /** Accepts the keys it is given and does nothing. */
    private static final class Acceptor
        extends FlowElementBase<ElementData, ElementPropertyMetaData> {

        private final List<String> keys;

        Acceptor(List<String> keys) {
            super(LoggerFactory.getLogger(Acceptor.class),
                (flowData, element) -> null);
            this.keys = keys;
        }

        @Override
        protected Class<ElementData> getDataType() {
            return ElementData.class;
        }

        @Override
        protected void processInternal(FlowData data) {
        }

        @Override
        public String getElementDataKey() {
            return "acceptor";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(keys);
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
     * The eight query keys are not in the script, whichever Flow Element
     * accepts them. Another parameter that it accepts is.
     */
    @Test
    public void eightQueryKeysAreNotInTheScript() throws Exception {
        ILoggerFactory loggers = LoggerFactory.getILoggerFactory();
        List<String> keys = new ArrayList<>(PassedOnEvidence.NEVER_PASSED_ON);
        keys.add("query.campaign");
        try (Pipeline pipeline = new PipelineBuilder(loggers)
                .addFlowElement(new Acceptor(keys))
                .addFlowElement(new SequenceElementBuilder(loggers).build())
                .addFlowElement(new JsonBuilderElementBuilder(loggers).build())
                .addFlowElement(new JavaScriptBuilderElementBuilder(loggers)
                    .setMinify(false).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            for (String key : keys) {
                data.addEvidence(key, "value-of-" + key.substring(6));
            }
            data.process();
            String script =
                data.get(JavaScriptBuilderData.class).getJavaScript();
            assertTrue(script.contains("value-of-campaign"), script);
            for (String key : PassedOnEvidence.NEVER_PASSED_ON) {
                assertFalse(
                    script.contains("value-of-" + key.substring(6)), key);
            }
        }
    }
}
