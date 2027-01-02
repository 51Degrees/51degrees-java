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

package fiftyone.pipeline.web;

import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.agentsignature.flowelements.AgentSignatureElementBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.ShareUsageBuilder;
import fiftyone.pipeline.engines.services.DataUploader;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * What a Pipeline that holds the Agent Signature Element and passes its
 * Evidence on to a service sends there, shares, and writes into the script,
 * for a request whose parameters have the names a passed on request has.
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#trusting-forwarded-evidence">Specification</a>
 */
public class FrontPipelineEvidenceTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** In every parameter, so that a place that has one is found. */
    private static final String TYPED = "typed-value";

    private static final String[] NO_HEADERS = {};
    private static final String[] SIGNED = {
        "Signature", "own-signature", "Signature-Input", "own-input"};

    private final StringBuilder posted = new StringBuilder();
    private final ByteArrayOutputStream shared = new ByteArrayOutputStream();

    /** One request, and what differs from an ordinary Pipeline. */
    private static final class Case {
        final String name;
        final String method;
        final String[] headers;
        final String[] parameters;
        /** Keys that the service lists. */
        String listed = "header.user-agent";
        /** A key that a Flow Element of the operator's own accepts. */
        String accepted;
        /** A key that the application adds. */
        String added;

        Case(
            String name,
            String method,
            String[] headers,
            String... parameters) {
            this.name = name;
            this.method = method;
            this.headers = headers;
            this.parameters = parameters;
        }
    }

    private static Case[] cases() {
        Case listed = new Case("listed", "GET", NO_HEADERS, "host");
        listed.listed = "query.host";
        Case accepted = new Case("accepted", "GET", NO_HEADERS, "host");
        accepted.accepted = "query.host";
        Case added = new Case("added", "GET", NO_HEADERS);
        added.added = "query.host";
        Case method = new Case("Request-Method header", "POST",
            new String[] {"Request-Method", "GET"});
        method.accepted = "header.request-method";
        return new Case[] {
            new Case("host", "GET", NO_HEADERS, "host"),
            new Case("signature", "GET", NO_HEADERS, "signature"),
            new Case("signature-input", "GET", NO_HEADERS, "signature-input"),
            new Case("all three and headers", "GET", SIGNED,
                "host", "signature", "signature-input"),
            new Case("all three in a form", "POST", NO_HEADERS,
                "host", "signature", "signature-input"),
            listed,
            accepted,
            new Case("HOST", "GET", NO_HEADERS, "HOST"),
            new Case("protocol", "GET", NO_HEADERS, "protocol"),
            new Case("request-method", "POST", NO_HEADERS, "request-method"),
            new Case("signature-agent", "GET", NO_HEADERS, "signature-agent"),
            added,
            method,
        };
    }

    @Test
    public void ParameterNames_AreNotPassedOn() throws Exception {
        Case[] cases = cases();
        assertEquals(13, cases.length);
        for (boolean trusted : new boolean[] {false, true}) {
            for (Case c : cases) {
                check(c, trusted);
            }
        }
    }

    private void check(Case c, boolean trusted) throws Exception {
        String message = c.name + ", trusted " + trusted;
        posted.setLength(0);
        shared.reset();
        String script;
        try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
                .addFlowElement(new SequenceElementBuilder(LOGGERS).build())
                .addFlowElement(c.accepted == null ?
                    new Accepting() : new Accepting(c.accepted))
                .addFlowElement(new AgentSignatureElementBuilder(LOGGERS)
                    .setTrustForwardedEvidence(trusted).build())
                .addFlowElement(new CloudRequestEngineBuilder(
                    LOGGERS, new Service(c.listed))
                    .setEndpoint("https://cloud.example/api/v4/")
                    .setResourceKey("resource_key")
                    .build())
                .addFlowElement(new JsonBuilderElementBuilder(LOGGERS).build())
                .addFlowElement(new JavaScriptBuilderElementBuilder(LOGGERS)
                    .setMinify(false).build())
                .addFlowElement(new ShareUsageBuilder(LOGGERS, new Uploader())
                    .setMinimumEntriesPerMessage(1).build())
                .setAutoCloseElements(true)
                .build();
             FlowData data = pipeline.createFlowData()) {
            new WebRequestEvidenceServiceCore.Default()
                .addEvidenceFromRequest(data, request(c));
            if (c.added != null) {
                data.addEvidence(c.added, TYPED);
            }
            data.process();
            assertTrue(message, data.getErrors() == null ||
                data.getErrors().isEmpty());
            script = data.get(JavaScriptBuilderData.class).getJavaScript();
            if ("query.host".equals(c.accepted)) {
                assertEquals(message,
                    TYPED, data.getEvidence().get("query.host"));
            }
        }

        Map<String, String> expected =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        expected.put("resource", "resource_key");
        expected.put("host", "own.example");
        expected.put("protocol", "https");
        expected.put("request-method", c.method);
        if (c.headers == SIGNED) {
            expected.put("signature", "own-signature");
            expected.put("signature-input", "own-input");
        }
        Map<String, String> sent = sent();
        for (String name : new String[] {
            "resource", "host", "protocol", "request-method", "signature",
            "signature-input", "signature-agent", "request-path",
            "request-query"}) {
            assertEquals(message + ", " + name,
                expected.get(name), sent.get(name));
        }
        assertFalse(message, posted.toString().contains(TYPED));

        String usage =
            new String(shared.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(message + " " + usage, usage.contains("own.example"));
        assertFalse(message + " " + usage, usage.contains(TYPED));
        assertFalse(message, script.contains(TYPED));
    }

    /**
     * A signature in the parameters of a request, from its address or from a
     * form, says that it was passed on where forwarded Evidence is not trusted.
     */
    @Test
    public void PassedOnSignature_FromTheParameters() throws Exception {
        for (String method : new String[] {"GET", "POST"}) {
            try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
                    .addFlowElement(
                        new AgentSignatureElementBuilder(LOGGERS).build())
                    .setAutoCloseElements(true)
                    .build();
                 FlowData data = pipeline.createFlowData()) {
                HttpServletRequest request = request(new Case(
                    "", method, NO_HEADERS, "signature", "signature-input"));
                when(request.getParameter("signature-input"))
                    .thenReturn("a=();tag=\"web-bot-auth\"");
                new WebRequestEvidenceServiceCore.Default()
                    .addEvidenceFromRequest(data, request);
                data.process();

                assertEquals("ForwardedNotTrusted",
                    data.get(IAgentSignatureData.class)
                        .getAgentSignatureReason().getValue());
            }
        }
    }

    private static HttpServletRequest request(Case c) {
        Map<String, String> headers =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        headers.put("Host", "own.example");
        for (int i = 0; i < c.headers.length; i += 2) {
            headers.put(c.headers[i], c.headers[i + 1]);
        }
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(c.method);
        when(request.getRequestURI()).thenReturn("/a");
        when(request.getScheme()).thenReturn("https");
        when(request.getRemoteAddr()).thenReturn("192.0.2.1");
        when(request.getHeaderNames()).thenAnswer(
            call -> Collections.enumeration(headers.keySet()));
        when(request.getHeader(anyString())).thenAnswer(
            call -> headers.get(call.<String>getArgument(0)));
        when(request.getHeaders(anyString())).thenAnswer(
            call -> Collections.enumeration(Collections.singletonList(
                headers.get(call.<String>getArgument(0)))));
        when(request.getParameterNames()).thenAnswer(
            call -> Collections.enumeration(Arrays.asList(c.parameters)));
        when(request.getParameter(anyString())).thenReturn(TYPED);
        return request;
    }

    /** The names and values of the form that was sent to the service. */
    private Map<String, String> sent() throws IOException {
        Map<String, String> sent =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String item : posted.toString().split("&")) {
            String[] pair = item.split("=", 2);
            String before = sent.put(
                URLDecoder.decode(pair[0], "UTF-8"),
                URLDecoder.decode(pair[1], "UTF-8"));
            assertEquals("Sent twice: " + item, null, before);
        }
        return sent;
    }

    private final class Uploader implements DataUploader {
        @Override
        public OutputStream getOutputStream() {
            return shared;
        }

        @Override
        public int getResponseCode() {
            return HttpURLConnection.HTTP_OK;
        }
    }

    /** Stands in for the service. */
    private final class Service implements HttpClient {

        private final String listed;

        Service(String listed) {
            this.listed = listed;
        }

        @Override
        public HttpURLConnection connect(URL url) {
            return new HttpURLConnection(url) {
                @Override
                public void connect() {
                }

                @Override
                public void disconnect() {
                }

                @Override
                public boolean usingProxy() {
                    return false;
                }

                @Override
                public int getResponseCode() {
                    return HTTP_OK;
                }
            };
        }

        @Override
        public String postData(
            HttpURLConnection connection,
            Map<String, String> headers,
            byte[] data) {
            posted.append(new String(data, StandardCharsets.UTF_8));
            return "{\"device\":{\"value\":\"1\"}}";
        }

        @Override
        public String getResponseString(HttpURLConnection connection) {
            return getResponseString(
                connection, Collections.<String, String>emptyMap());
        }

        @Override
        public String getResponseString(
            HttpURLConnection connection,
            Map<String, String> headers) {
            return connection.getURL().getPath().endsWith("evidencekeys") ?
                "[\"" + listed + "\"]" :
                "{\"Products\":{\"device\":{\"DataTier\":\"tier\"," +
                "\"Properties\":[{\"Name\":\"value\",\"Type\":" +
                "\"String\",\"Category\":\"Device\"}]}}}";
        }
    }
}
