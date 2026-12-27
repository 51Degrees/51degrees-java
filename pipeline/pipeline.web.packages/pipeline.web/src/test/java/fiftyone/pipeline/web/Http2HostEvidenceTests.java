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

import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.agentsignature.flowelements.AgentSignatureElementBuilder;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.coyote.http2.Http2Protocol;
import org.eclipse.jetty.http2.server.HTTP2CServerConnectionFactory;
import org.eclipse.jetty.server.ForwardedRequestCustomizer;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.session.SessionHandler;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The host Evidence of HTTP/2 requests, collected on real Jetty and Tomcat
 * servers. The host is the :authority field, and the Host header where there
 * is none, as RFC 9113 section 8.3.1 describes.
 */
public class Http2HostEvidenceTests {

    private static final int SOCKET_TIMEOUT_MS = 60000;

    /** Stands for a request the server refuses. */
    private static final String REFUSED = "refused";

    /**
     * The scheme, the :authority field, the Host header, the host expected on
     * Jetty, and the host expected on Tomcat, which gives no Host header and
     * no sign of a default port that was sent.
     */
    private static final String[][] CASES = {
        {"http", "a.example", null, "a.example", "a.example"},
        {"http", "A.example:81", null, "A.example:81", "A.example:81"},
        {"http", "a.example:80", null, "a.example:80", "a.example"},
        {"http", "a.example:", null, REFUSED, REFUSED},
        {"http", "[2001:db8::1]:81", null,
            "[2001:db8::1]:81", "[2001:db8::1]:81"},
        {"https", "a.example", null, "a.example", "a.example"},
        {"https", "a.example:443", null, "a.example:443", "a.example"},
        {"https", "a.example:80", null, "a.example:80", "a.example:80"},
        {"http", "a.example", "a.example", "a.example", "a.example"},
        {"http", "a.example:81", "a.example:81",
            "a.example:81", "a.example:81"},
        {"http", "a.example", "b.example", "a.example", REFUSED},
        {"http", "a.example:81", "a.example:82", "a.example:81", REFUSED},
        {"http", null, "b.example", "b.example", "b.example"},
        {"http", null, "B.example:81", "B.example:81", "B.example:81"},
    };

    /** The cases of the same form where the host is on its default port. */
    private static final String[][] DEFAULT_PORT_CASES = {
        {"http", "a.example", null, "a.example", "a.example"},
        {"http", "a.example:80", null, "a.example:80", "a.example"},
        {"http", "a.example:", null, REFUSED, REFUSED},
        {"https", "a.example", null, "a.example", "a.example"},
        {"https", "a.example:443", null, "a.example:443", "a.example"},
        {"http", "a.example", "a.example", "a.example", "a.example"},
        {"http", "a.example", "b.example", "a.example", REFUSED},
        {"http", null, "b.example", "b.example", "b.example"},
    };

    /**
     * The :authority field, the Host header, the host a signature is made
     * for, the status expected on Jetty, and the status expected on Tomcat.
     */
    private static final String[][] SIGNED = {
        {"a.example", null, "a.example", "Verified", "Verified"},
        {"a.example:81", null, "a.example:81", "Verified", "Verified"},
        {"a.example:80", null, "a.example", "Verified", "Verified"},
        {"a.example:81", "a.example:81", "a.example:81",
            "Verified", "Verified"},
        {"a.example", "b.example", "a.example", "Verified", REFUSED},
        {"a.example", "b.example", "b.example", "Invalid", REFUSED},
        {null, "b.example", "b.example", "Verified", "Verified"},
        {null, "b.example:81", "b.example:81", "Verified", "Verified"},
    };

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private final WebRequestEvidenceServiceCore evidenceService =
        new WebRequestEvidenceServiceCore.Default();

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** The scheme that a proxy in front gives in its header, or none. */
    private static final String[] FORWARDED = {null, "http", "https"};

    /** The Evidence of the last request. */
    private volatile Map<String, Object> collected;

    /**
     * Sends each case with the scheme a proxy gives, or without one where it
     * is null, and gives those with another host than the one expected.
     */
    private List<String> hosts(
        int port,
        int expected,
        String[][] cases,
        String forwarded) throws Exception {
        List<String> differences = new ArrayList<>();
        for (String[] c : cases) {
            collected = null;
            String host = RawHttp2.send(
                port, fields(c[0], c[1], c[2], forwarded)) ?
                String.valueOf(collected.get("header.host")) : REFUSED;
            if (host.equals(c[expected]) == false) {
                differences.add(c[0] + " :authority " + c[1] + " Host " +
                    c[2] + " forwarded " + forwarded + " gave " + host);
            }
        }
        for (String host : new String[] {
            "a.example", "a.example:80", "a.example:81", "a.example:443"}) {
            for (String target : new String[] {
                "/a?b", "http://" + host + "/a"}) {
                String given = sendHttp1(port, target, host, forwarded);
                if (host.equals(given) == false) {
                    differences.add("HTTP/1.1 " + target + " Host " + host +
                        " forwarded " + forwarded + " gave " + given);
                }
            }
        }
        return differences;
    }

    /** Sends a request over HTTP/1.1, and gives its host Evidence. */
    private String sendHttp1(
        int port,
        String target,
        String host,
        String forwarded) throws Exception {
        collected = null;
        try (Socket socket = new Socket(
            InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            socket.getOutputStream().write(("GET " + target +
                " HTTP/1.1\r\nHost: " + host + "\r\n" +
                (forwarded == null ? "" :
                    "X-Forwarded-Proto: " + forwarded + "\r\n") +
                "Connection: close\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
            String status = new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine();
            assertTrue(status, status != null && status.contains(" 200"));
        }
        return String.valueOf(collected.get("header.host"));
    }

    /**
     * Sends each signed request, and gives those whose signature has another
     * status than the one expected.
     */
    private List<String> statuses(int port, int expected) throws Exception {
        List<String> differences = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(new AgentSignatureElementBuilder(LOGGERS)
                .setAllowInlineDirectory(true)
                .build())
            .setAutoCloseElements(true)
            .build()) {
            for (String[] c : SIGNED) {
                List<String[]> fields = new ArrayList<>(
                    Arrays.asList(fields("http", c[0], c[1], null)));
                fields.addAll(Arrays.asList(SignedFields.over("http", c[2])));
                collected = null;
                String status = REFUSED;
                if (RawHttp2.send(port, fields.toArray(new String[0][]))) {
                    try (FlowData data = pipeline.createFlowData()) {
                        for (Map.Entry<String, Object> entry :
                            collected.entrySet()) {
                            data.addEvidence(entry.getKey(), entry.getValue());
                        }
                        data.process();
                        status = data.get(IAgentSignatureData.class)
                            .getAgentSignature().getValue();
                    }
                }
                if (status.equals(c[expected]) == false) {
                    differences.add(":authority " + c[0] + " Host " + c[1] +
                        " signed for " + c[2] + " gave " + status);
                }
            }
        }
        return differences;
    }

    private static String[][] fields(
        String scheme,
        String authority,
        String host,
        String forwarded) {
        List<String[]> fields = new ArrayList<>();
        fields.add(new String[] {":method", "GET"});
        fields.add(new String[] {":scheme", scheme});
        fields.add(new String[] {":path", "/"});
        if (authority != null) {
            fields.add(new String[] {":authority", authority});
        }
        if (host != null) {
            fields.add(new String[] {"host", host});
        }
        if (forwarded != null) {
            fields.add(new String[] {"x-forwarded-proto", forwarded});
        }
        return fields.toArray(new String[0][]);
    }

    /**
     * On Jetty, also where it is set to read what a proxy adds and the request
     * has none of it. A request that names no host has none.
     */
    @Test
    public void Jetty_TheAuthorityIsTheHost() throws Exception {
        for (boolean proxied : new boolean[] {false, true}) {
            Server server = new Server();
            HttpConfiguration configuration = new HttpConfiguration();
            if (proxied) {
                configuration.addCustomizer(new ForwardedRequestCustomizer());
            }
            ServerConnector connector = new ServerConnector(
                server,
                new HttpConnectionFactory(configuration),
                new HTTP2CServerConnectionFactory(configuration));
            connector.setHost(
                InetAddress.getLoopbackAddress().getHostAddress());
            server.addConnector(connector);
            SessionHandler sessions = new SessionHandler();
            sessions.setHandler(new AbstractHandler() {
                @Override
                public void handle(
                    String target,
                    Request baseRequest,
                    HttpServletRequest request,
                    HttpServletResponse response) {
                    collected = SignatureHeaderEvidenceTests.collect(
                        evidenceService, request);
                    baseRequest.setHandled(true);
                }
            });
            server.setHandler(sessions);
            server.start();
            try {
                int port = connector.getLocalPort();

                for (String forwarded : FORWARDED) {
                    assertEquals(
                        new ArrayList<>(),
                        hosts(port, 3, CASES, forwarded));
                }
                assertEquals(new ArrayList<>(), statuses(port, 3));

                assertTrue(RawHttp2.send(
                    port, fields("http", null, null, null)));
                assertEquals(null, collected.get("header.host"));
            } finally {
                server.stop();
            }
        }
    }

    /**
     * The same on Tomcat, which gives a request that names no host the name
     * localhost.
     */
    @Test
    public void Tomcat_TheAuthorityIsTheHost() throws Exception {
        for (boolean proxied : new boolean[] {false, true}) {
            String base = folder.newFolder().getPath();
            Tomcat tomcat = new Tomcat();
            tomcat.setBaseDir(base);
            tomcat.setPort(0);
            tomcat.getConnector().setProperty(
                "address", InetAddress.getLoopbackAddress().getHostAddress());
            tomcat.getConnector().addUpgradeProtocol(new Http2Protocol());
            Context context = tomcat.addContext("", base);
            if (proxied) {
                RemoteIpValve valve = new RemoteIpValve();
                valve.setProtocolHeader("X-Forwarded-Proto");
                valve.setHostHeader("X-Forwarded-Host");
                valve.setPortHeader("X-Forwarded-Port");
                context.getPipeline().addValve(valve);
            }
            Tomcat.addServlet(context, "evidence", new HttpServlet() {
                @Override
                protected void doGet(
                    HttpServletRequest request,
                    HttpServletResponse response) {
                    collected = SignatureHeaderEvidenceTests.collect(
                        evidenceService, request);
                }
            });
            context.addServletMappingDecoded("/*", "evidence");
            tomcat.start();
            try {
                int port = tomcat.getConnector().getLocalPort();

                for (String forwarded : FORWARDED) {
                    assertEquals(new ArrayList<>(), hosts(port, 4,
                        proxied && forwarded != null ?
                            DEFAULT_PORT_CASES : CASES,
                        forwarded));
                }
                assertEquals(new ArrayList<>(), statuses(port, 4));
            } finally {
                tomcat.stop();
                tomcat.destroy();
            }
        }
    }
}
