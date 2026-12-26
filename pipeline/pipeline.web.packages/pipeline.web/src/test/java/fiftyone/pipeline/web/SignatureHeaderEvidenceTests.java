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

import fiftyone.pipeline.core.data.Evidence;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.session.SessionHandler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Evidence that the check of a signed request reads, collected from
 * requests sent as raw lines to a real server, so that the lines and the
 * request target are those the server gives.
 */
public class SignatureHeaderEvidenceTests {

    private static final int SOCKET_TIMEOUT_MS = 60000;

    private final WebRequestEvidenceServiceCore evidenceService =
        new WebRequestEvidenceServiceCore.Default();

    private Server server;
    private int port;

    /** The Evidence of the last request, without the session. */
    private volatile Map<String, Object> collected;

    /**
     * Whether the service is given the request inside a wrapper with a server
     * name of its own, as a filter for requests from a proxy gives it.
     */
    private volatile boolean wrapped = false;

    @Before
    public void init() throws Exception {
        server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setHost(InetAddress.getLoopbackAddress().getHostAddress());
        server.addConnector(connector);
        SessionHandler sessions = new SessionHandler();
        sessions.setHandler(new AbstractHandler() {
            @Override
            public void handle(
                String target,
                Request baseRequest,
                HttpServletRequest request,
                HttpServletResponse response) {
                collected = collect(wrapped ?
                    new HttpServletRequestWrapper(request) {
                        @Override
                        public String getServerName() {
                            return "proxy.example";
                        }
                    } : request);
                baseRequest.setHandled(true);
            }
        });
        server.setHandler(sessions);
        server.start();
        port = connector.getLocalPort();
    }

    @After
    public void cleanup() throws Exception {
        server.stop();
    }

    /** The Evidence for an element that accepts every key. */
    private Map<String, Object> collect(HttpServletRequest request) {
        final Map<String, Object> result =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        FlowData flowData = mock(FlowData.class);
        Evidence evidence = mock(Evidence.class);
        when(evidence.asKeyMap()).thenReturn(new HashMap<String, Object>());
        when(flowData.getEvidence()).thenReturn(evidence);
        when(flowData.getEvidenceKeyFilter()).thenReturn(
            mock(EvidenceKeyFilter.class, invocation -> true));
        doAnswer(invocation -> {
            Object value = invocation.getArgument(1);
            if (value instanceof String) {
                result.put(invocation.getArgument(0), value);
            }
            return flowData;
        }).when(flowData).addEvidence(anyString(), any());
        evidenceService.addEvidenceFromRequest(flowData, request);
        return result;
    }

    /** Sends the lines of a request and gives the Evidence it had. */
    private Map<String, Object> send(String requestLine, String... headers)
        throws IOException {
        collected = null;
        StringBuilder raw = new StringBuilder(requestLine).append("\r\n");
        for (String header : headers) {
            raw.append(header).append("\r\n");
        }
        raw.append("Connection: close\r\n\r\n");
        try (Socket socket = new Socket(
            InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            socket.getOutputStream().write(
                raw.toString().getBytes(StandardCharsets.ISO_8859_1));
            String status = new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine();
            assertTrue(status, status != null && status.contains(" 200 "));
        }
        return collected;
    }

    /**
     * Every line of a signature header is in its Evidence, in the order sent
     * and joined with a comma and a space, as RFC 9110 section 5.2 combines
     * them. An empty line keeps its comma.
     */
    @Test
    public void SignatureHeaders_EveryLineIsJoined() throws Exception {
        String[][] cases = {
            {"a=1, b=2", "a=1", "b=2"},
            {", a=1", "", "a=1"},
            {"a=1, , b=2", "a=1", "", "b=2"},
            {"a=1, ", "a=1", ""},
            {"a=1", "a=1"},
            {"", ""},
        };
        for (String name : new String[] {
            "Signature", "Signature-Input", "Signature-Agent", "signature"}) {
            for (String[] lines : cases) {
                String[] headers = new String[lines.length];
                headers[0] = "Host: example.com";
                for (int i = 1; i < lines.length; i++) {
                    headers[i] = name + ": " + lines[i];
                }

                Map<String, Object> evidence =
                    send("GET / HTTP/1.1", headers);

                assertEquals(
                    name + " in " + (lines.length - 1) + " lines",
                    lines[0],
                    evidence.get("header." + name));
            }
        }
    }

    /**
     * An ordinary request has the Evidence its lines give and no more. The
     * host is the Host header as sent, also where a proxy's filter gives the
     * server another name, and any other repeated header has its first line.
     */
    @Test
    public void OrdinaryRequest_EvidenceIsAsSent() throws Exception {
        for (String host : new String[] {
            "example.com", "example.com:80", "Example.com:8080"}) {
            wrapped = wrapped == false;
            Map<String, Object> evidence = send(
                "GET /a?u=http://target.example/ HTTP/1.1",
                "Host: " + host,
                "X-Forwarded-Host: proxy.example",
                "Accept: text/html",
                "Accept: text/plain",
                "Signature: a=1");

            Map<String, Object> expected =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            expected.put("header.Host", host);
            expected.put("header.X-Forwarded-Host", "proxy.example");
            expected.put("header.Accept", "text/html");
            expected.put("header.Signature", "a=1");
            expected.put("header.Connection", "close");
            expected.put("header.protocol", "http");
            expected.put("query.u", "http://target.example/");
            expected.put("server.client-ip", "127.0.0.1");
            expected.put("server.request-method", "GET");
            expected.put("server.request-path", "/a");
            expected.put("server.request-query", "u=http://target.example/");
            assertEquals(expected, evidence);
        }
    }
}
