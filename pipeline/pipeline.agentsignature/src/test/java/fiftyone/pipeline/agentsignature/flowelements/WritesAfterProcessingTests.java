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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The check, for the Flow Element in this module, the
 * {@link AgentSignatureElement}, that processes it, then writes to its
 * Element Data and expects the error.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/features/thread-safety.md?plain=1#L143-L173">Specification</a>
 */
public class WritesAfterProcessingTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static void assertWritesFail(ElementData data) {
        assertThrows(
            IllegalStateException.class,
            () -> data.put("after", "value"),
            "put");
        assertThrows(
            IllegalStateException.class,
            () -> data.populateFromMap(
                Collections.<String, Object>singletonMap("after", "value")),
            "populateFromMap");
    }

    /**
     * Process a request with the given headers, then write to the
     * element's Element Data, expecting the outcome given first.
     */
    private static void assertRefusesWrites(
        String status,
        String... headers) throws Exception {
        AgentSignatureElement element =
            new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(new FakeHttpClient())
                .build();
        try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
                .addFlowElement(element)
                .setAutoCloseElements(true)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            for (int i = 0; i < headers.length; i += 2) {
                data.addEvidence(headers[i], headers[i + 1]);
            }
            data.process();
            assertEquals(status,
                data.get(IAgentSignatureData.class)
                    .getAgentSignature().getValue());

            ElementData own = data.getFromElement(element);
            assertWritesFail(own);
        }
    }

    @Test
    public void agentSignatureElement_NoSignature_ElementDataRefusesWrites()
        throws Exception {
        assertRefusesWrites(Constants.STATUS_ABSENT);
    }

    @Test
    public void agentSignatureElement_Invalid_ElementDataRefusesWrites()
        throws Exception {
        assertRefusesWrites(
            Constants.STATUS_INVALID,
            "header.signature", "sig1=:AA==:",
            "header.signature-input", "sig1=(");
    }
}
