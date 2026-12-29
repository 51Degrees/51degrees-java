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

package fiftyone.pipeline.web;

import fiftyone.pipeline.agentsignature.flowelements.AgentSignatureElementBuilder;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import fiftyone.pipeline.web.services.ClientsidePropertyServiceCore;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The ETag and the Vary header of the JSON endpoint, in a Pipeline whose Agent
 * Signature Element accepts the four keys that settle the scheme of a request.
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#caching-cases">Caching cases</a>
 */
public class SchemeCachingTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String[] FIXED = {null, "http", "https"};

    private static final boolean[] BOTH = {false, true};

    private static Pipeline pipeline(
        String fixed,
        boolean trusted,
        FlowElement<?, ?> other) throws Exception {
        PipelineBuilder builder = new PipelineBuilder(LOGGERS);
        FlowElement<?, ?> signature =
            new AgentSignatureElementBuilder(LOGGERS)
                .setFixedScheme(fixed)
                .setTrustForwardedEvidence(trusted)
                .build();
        return builder.addFlowElement(
                new SequenceElementBuilder(LOGGERS).build())
            .addFlowElement(other)
            .addFlowElement(signature)
            .addFlowElement(new JsonBuilderElementBuilder(LOGGERS).build())
            .setAutoCloseElements(true)
            .build();
    }

    /** The headers of the JSON made for the Evidence. */
    private static Map<String, String> headers(
        Pipeline pipeline,
        String... evidence) throws Exception {
        Map<String, String> headers = new HashMap<>();
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(
            new PrintWriter(new StringWriter()));
        doAnswer(call -> headers.put(call.getArgument(0), call.getArgument(1)))
            .when(response).setHeader(anyString(), anyString());
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("GET");
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.protocol", "https");
            data.addEvidence("query.session-id", "one");
            data.addEvidence("query.sequence", "1");
            for (int i = 0; i < evidence.length; i += 2) {
                data.addEvidence(evidence[i], evidence[i + 1]);
            }
            data.process();
            FlowDataProviderCore provider = mock(FlowDataProviderCore.class);
            when(provider.getFlowData(request)).thenReturn(data);
            new ClientsidePropertyServiceCore.Default(provider, pipeline)
                .serveJson(request, response);
        }
        return headers;
    }

    /** What can change the scheme is in the ETag, unless a fixed one is set. */
    @Test
    public void ETag_CoversWhatSettlesTheScheme() throws Exception {
        String[][] cases = {
            {"server.request-scheme", "http", "https"},
            {"server.request-scheme", "", "https"},
            {"header.forwarded", "proto=http", "proto=https"},
            {"header.x-origin-proto", "http", "https"},
            {"header.x-forwarded-proto", "http", "https"},
        };
        for (String fixed : FIXED) {
            for (boolean trusted : BOTH) {
                try (Pipeline pipeline =
                         pipeline(fixed, trusted, new Accepting())) {
                    for (String[] c : cases) {
                        String first =
                            headers(pipeline, c[0], c[1]).get("ETag");
                        String second =
                            headers(pipeline, c[0], c[2]).get("ETag");

                        assertNotNull(first);
                        assertEquals(
                            "fixed " + fixed + ", trusted " + trusted + ", " +
                                c[0],
                            fixed != null, first.equals(second));
                    }
                }
            }
        }
    }

    /** An empty scheme and a missing one have different ETags. */
    @Test
    public void ETag_AnEmptySchemeIsNotAMissingOne() throws Exception {
        try (Pipeline pipeline = pipeline(null, false, new Accepting())) {
            assertEquals(false, headers(pipeline).get("ETag").equals(
                headers(pipeline, "server.request-scheme", "").get("ETag")));
        }
    }

    /**
     * The Vary header names the headers a gateway gives the scheme in where
     * they count, and one that another element lists in every case. Each is
     * named once, whatever the case the other element lists it in.
     */
    @Test
    public void Vary_NamesTheHeadersOfAGatewayWhereTheyCount()
        throws Exception {
        for (String fixed : FIXED) {
            for (boolean trusted : BOTH) {
                for (String[] listed : new String[][] {
                    {}, {"header.x-forwarded-proto"},
                    {"header.X-Forwarded-Proto"}}) {
                    try (Pipeline pipeline =
                             pipeline(fixed, trusted, new Accepting(listed))) {
                        assertVary(
                            headers(pipeline).get("Vary"),
                            fixed == null && trusted,
                            listed.length > 0,
                            "fixed " + fixed + ", trusted " + trusted + ", " +
                                Arrays.toString(listed));
                    }
                }
            }
        }
    }

    /** The same where the element is in a parallel group. */
    @Test
    public void Vary_ParallelGroup_NamesThem() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
                .addFlowElement(new SequenceElementBuilder(LOGGERS).build())
                .addFlowElementsParallel(new FlowElement<?, ?>[] {
                    new Accepting(),
                    new AgentSignatureElementBuilder(LOGGERS)
                        .setTrustForwardedEvidence(true).build()})
                .addFlowElement(new JsonBuilderElementBuilder(LOGGERS).build())
                .setAutoCloseElements(true)
                .build()) {
            assertEquals(true, pipeline.getFlowElements().stream()
                .anyMatch(ParallelElements.class::isInstance));
            assertVary(headers(pipeline).get("Vary"), true, false, "group");
        }
    }

    private static void assertVary(
        String vary,
        boolean counts,
        boolean listed,
        String message) {
        List<String> names = Arrays.asList(
            vary.toLowerCase(java.util.Locale.ROOT).split(","));
        assertEquals(message, counts ? 1 : 0,
            Collections.frequency(names, "forwarded"));
        assertEquals(message, counts ? 1 : 0,
            Collections.frequency(names, "x-origin-proto"));
        assertEquals(message, counts || listed ? 1 : 0,
            Collections.frequency(names, "x-forwarded-proto"));
        assertEquals(message, 1,
            Collections.frequency(names, "signature-input"));
        assertEquals(message, 0,
            Collections.frequency(names, "request-scheme"));
    }
}
