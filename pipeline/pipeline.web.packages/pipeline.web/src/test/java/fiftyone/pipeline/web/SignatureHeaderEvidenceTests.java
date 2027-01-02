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

import fiftyone.pipeline.core.data.Evidence;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.eclipse.jetty.ee8.nested.RebuiltTargetRequest;
import org.eclipse.jetty.http2.server.HTTP2CServerConnectionFactory;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.server.handler.ErrorHandler;
import org.eclipse.jetty.server.session.SessionHandler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.DispatcherType;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

    /** How the last request reached the handler that collected it. */
    private volatile DispatcherType dispatcherType;

    /**
     * Whether the service is given the request inside a wrapper with a server
     * name of its own, as a filter for requests from a proxy gives it.
     */
    private volatile boolean wrapped = false;

    @Before
    public void init() throws Exception {
        server = new Server();
        HttpConfiguration configuration = new HttpConfiguration();
        ServerConnector connector = new ServerConnector(
            server,
            new HttpConnectionFactory(configuration),
            new HTTP2CServerConnectionFactory(configuration));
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

    private Map<String, Object> collect(HttpServletRequest request) {
        return collect(evidenceService, request);
    }

    /** The Evidence for an element that accepts every key. */
    static Map<String, Object> collect(
        WebRequestEvidenceServiceCore evidenceService,
        HttpServletRequest request) {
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
        String status = status(requestLine, headers);
        assertTrue(status, status != null && status.contains(" 200 "));
        return collected;
    }

    /** Sends the lines of a request and gives the first of the response. */
    private String status(String requestLine, String... headers)
        throws IOException {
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
            return new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine();
        }
    }

    /**
     * Every line of a signature header, and of a header a gateway gives the
     * scheme in, is in its Evidence, in the order sent and joined with a comma and a space, as RFC 9110 section 5.2 combines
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
            "Signature", "Signature-Input", "Signature-Agent", "signature",
            "Forwarded", "X-Origin-Proto", "X-Forwarded-Proto"}) {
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
     * The spaces at the ends of a line, which a server keeps over HTTP/2, are
     * not in the Evidence. Those inside a line are.
     */
    @Test
    public void SignatureHeaders_EndsOfALineAreTrimmedOverHttp2()
        throws Exception {
        String[][] cases = {
            {"a=1, b=2, , c=3", "a=1  ", "  b=2 ", " ", "c=3"},
            {"a=\"b  c\"", " a=\"b  c\" "},
            {"", "  "},
        };
        for (String name : new String[] {
            "signature", "signature-input", "signature-agent"}) {
            for (String[] lines : cases) {
                String[][] fields = new String[lines.length + 3][];
                fields[0] = new String[] {":method", "GET"};
                fields[1] = new String[] {":scheme", "http"};
                fields[2] = new String[] {":path", "/"};
                fields[3] = new String[] {":authority", "example.com"};
                for (int i = 1; i < lines.length; i++) {
                    fields[i + 3] = new String[] {name, lines[i]};
                }
                collected = null;

                assertTrue(RawHttp2.send(port, fields));

                assertEquals(name, lines[0], collected.get("header." + name));
            }
        }
    }

    /** The same for tabs, where a server gives them as sent. */
    @Test
    public void SignatureHeaders_TabsAtTheEndsOfALineAreTrimmed() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeaderNames()).thenReturn(
            Collections.enumeration(Collections.singletonList("signature")));
        when(request.getHeaders("signature")).thenReturn(
            Collections.enumeration(Arrays.asList(
                "a=1 \t", "\t b=\"2\t3\"", "\t")));
        when(request.getHeader("signature")).thenReturn("a=1 \t");

        assertEquals("a=1, b=\"2\t3\", ",
            collect(request).get("header.signature"));
    }

    /**
     * Where the request target is in absolute form, its authority is the
     * host Evidence, with the port as sent.
     */
    @Test
    public void AbsoluteTarget_ItsAuthorityIsTheHost() throws Exception {
        String[][] cases = {
            // The target, the Host header, and the host expected.
            {"http://target.example/a?b", "target.example", "target.example"},
            {"http://target.example/a?b", "other.example", "target.example"},
            {"http://target.example:8080/a?b", "other.example", "target.example:8080"},
            {"http://target.example:80/a?b", "other.example", "target.example:80"},
            {"http://target.example:8080/a?b", "target.example:8080", "target.example:8080"},
            {"http://target.example/a?b", "", "target.example"},
            {"http://[2001:db8::1]:8080/a", "other.example", "[2001:db8::1]:8080"},
        };
        for (boolean wrap : new boolean[] {false, true}) {
            wrapped = wrap;
            for (String[] c : cases) {
                Map<String, Object> evidence = send(
                    "GET " + c[0] + " HTTP/1.1", "Host: " + c[1]);

                assertEquals(
                    c[0] + " with Host " + c[1], c[2],
                    evidence.get("header.host"));
            }
        }
    }

    /**
     * A request with no Host header, which HTTP/1.0 allows, has the
     * authority of a target in absolute form as its host Evidence.
     */
    @Test
    public void AbsoluteTarget_NoHostHeader_ItsAuthorityIsTheHost()
        throws Exception {
        Map<String, Object> evidence =
            send("GET http://target.example/a HTTP/1.0");

        assertEquals("target.example", evidence.get("header.host"));
        assertFalse(send("GET /a HTTP/1.0").containsKey("header.host"));
    }

    /**
     * An http target with one slash names no host, so the request has none.
     */
    @Test
    public void AbsoluteTargetWithoutAuthority_ThereIsNoHost()
        throws Exception {
        for (String target : new String[] {"http:/a", "HTTPS:/a?b"}) {
            Map<String, Object> evidence = send(
                "GET " + target + " HTTP/1.1", "Host: other.example");

            assertFalse(target, evidence.containsKey("header.host"));
            assertEquals("/a", evidence.get("server.request-path"));
        }
        assertEquals("other.example", send(
            "GET file:/a HTTP/1.1", "Host: other.example")
            .get("header.host"));
    }

    /**
     * A server that gives the whole target as the request URI has the same
     * host Evidence. Any user information in the target is left out. An http
     * or https target that names no host gives none.
     */
    @Test
    public void AbsoluteTarget_GivenAsTheRequestUri_ItsAuthorityIsTheHost() {
        String[][] cases = {
            {"HTTPS://user@Example.com:8443/a%20b", "Example.com:8443"},
            {"http://user:pass@target.example/a", "target.example"},
            {"http://a@b@target.example:8080/a", "target.example:8080"},
            {"http://@target.example/a@b", "target.example"},
            {"http://target.example?b@c", "target.example"},
            {"http://user@/a", null},
            {"http://user:pass@/a", null},
            {"http://user@:8080/a", null},
            {"http://:8080/a", null},
            {"http:///a", null},
            {"http://?a@b", null},
            {"HTTPS://user@/a", null},
            {"http:", null},
            {"http:a", null},
            {"http:/a", null},
            {"http:?b", null},
            {"HTTPS:/a?b", null},
            {"file:/a", "other.example"},
            {"file:///a", "other.example"},
            {"file://user@/a", "other.example"},
            {"ftp://target.example/a", "target.example"},
            {"/a?u=http://target.example/", "other.example"},
            {"*", "other.example"},
        };
        for (String[] c : cases) {
            HttpServletRequest request = mock(HttpServletRequest.class);
            when(request.getRequestURI()).thenReturn(c[0]);
            when(request.getHeaderNames()).thenReturn(
                Collections.enumeration(Collections.singletonList("Host")));
            when(request.getHeader("Host")).thenReturn("other.example");

            assertEquals(c[0], c[1], collect(request).get("header.host"));
        }

        HttpServletRequest connect = mock(HttpServletRequest.class);
        when(connect.getMethod()).thenReturn("CONNECT");
        when(connect.getRequestURI()).thenReturn("http:443");
        when(connect.getHeaderNames()).thenReturn(
            Collections.enumeration(Collections.singletonList("Host")));
        when(connect.getHeader("Host")).thenReturn("other.example");
        assertEquals(
            "other.example", collect(connect).get("header.host"));
    }

    /**
     * Only Jetty's request class of the expected name is read, so a target
     * that another of its classes gives changes no host.
     */
    @Test
    public void RebuiltTarget_TheHostHeaderStays() {
        RebuiltTargetRequest request = mock(RebuiltTargetRequest.class);
        when(request.getOriginalURI()).thenReturn("http://example.com/a");
        when(request.getRequestURI()).thenReturn("/a");
        when(request.getHeaderNames()).thenReturn(
            Collections.enumeration(Collections.singletonList("Host")));
        when(request.getHeader("Host")).thenReturn("example.com:80");

        assertEquals("example.com:80", collect(request).get("header.host"));
    }

    /**
     * A wrapper that gives itself as the request inside it has the Evidence
     * of its own headers. The search for the request inside it ends.
     */
    @Test
    public void WrapperOfItself_TheHostHeaderStays() {
        HttpServletRequest inner = mock(HttpServletRequest.class);
        when(inner.getRequestURI()).thenReturn("/a");
        when(inner.getHeaderNames()).thenReturn(
            Collections.enumeration(Collections.singletonList("Host")));
        when(inner.getHeader("Host")).thenReturn("example.com");
        HttpServletRequest wrapper = new HttpServletRequestWrapper(inner) {
            private int calls = 0;

            @Override
            public ServletRequest getRequest() {
                if (++calls > 10000) {
                    throw new AssertionError("The search does not end");
                }
                return this;
            }
        };

        assertEquals("example.com", collect(wrapper).get("header.host"));
    }

    /**
     * A request that is forwarded, or whose error page is made by another
     * resource, has the host it was sent with there too.
     */
    @Test
    public void DispatchedRequest_TheHostIsTheSame() throws Exception {
        Server dispatching = new Server();
        HttpConfiguration configuration = new HttpConfiguration();
        ServerConnector connector = new ServerConnector(
            dispatching,
            new HttpConnectionFactory(configuration),
            new HTTP2CServerConnectionFactory(configuration));
        connector.setHost(InetAddress.getLoopbackAddress().getHostAddress());
        dispatching.addConnector(connector);
        SessionHandler sessions = new SessionHandler();
        sessions.setHandler(new AbstractHandler() {
            @Override
            public void handle(
                String target,
                Request baseRequest,
                HttpServletRequest request,
                HttpServletResponse response)
                throws IOException, ServletException {
                if (target.equals("/forward")) {
                    request.getRequestDispatcher("/last")
                        .forward(request, response);
                } else if (target.equals("/error")) {
                    response.sendError(500);
                } else {
                    dispatcherType = request.getDispatcherType();
                    collected = collect(request);
                }
                baseRequest.setHandled(true);
            }
        });
        ContextHandler context = new ContextHandler("/");
        context.setHandler(sessions);
        context.setErrorHandler(new LastPage());
        dispatching.setHandler(context);
        dispatching.start();
        try {
            port = connector.getLocalPort();
            for (String host : new String[] {
                "target.example", "Target.example:8080"}) {
                for (String path : new String[] {"/forward", "/error"}) {
                    collected = null;
                    status("GET http://" + host + path + " HTTP/1.0");

                    assertEquals(path.equals("/error") ?
                        DispatcherType.ERROR : DispatcherType.FORWARD,
                        dispatcherType);
                    assertEquals(
                        path, host, collected.get("header.host"));
                }
                collected = null;
                assertTrue(RawHttp2.send(
                    port,
                    new String[] {":method", "GET"},
                    new String[] {":scheme", "http"},
                    new String[] {":path", "/forward"},
                    new String[] {":authority", host}));

                assertEquals(DispatcherType.FORWARD, dispatcherType);
                assertEquals(host, collected.get("header.host"));
            }
        } finally {
            dispatching.stop();
        }
    }

    /** Has every error page made by the resource /last. */
    private static class LastPage extends ErrorHandler
        implements ErrorHandler.ErrorPageMapper {
        @Override
        public String getErrorPage(HttpServletRequest request) {
            return "/last";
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
            expected.put("server.request-scheme", "http");
            assertEquals(expected, evidence);
        }
    }
}
