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
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.apache.catalina.Context;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.coyote.http2.Http2Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.eclipse.jetty.http2.server.HTTP2CServerConnectionFactory;
import org.eclipse.jetty.server.ForwardedRequestCustomizer;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.session.SessionHandler;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Collections;
import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The Evidence server.request-scheme, collected on real Jetty and Tomcat
 * servers. It is the scheme of the connection, and empty where the server does
 * not tell it. No header, request target, or filter gives it.
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/features/web-integration.md#populating-evidence">Specification</a>
 */
public class ConnectionSchemeEvidenceTests {

    private static final String KEY = "server.request-scheme";

    private static final String PASSWORD = "changeit";

    private static final int SOCKET_TIMEOUT_MS = 60000;

    private static final String[] NO_HEADER = {};
    private static final String[] SAYS_HTTP = {"X-Forwarded-Proto: http"};
    private static final String[] SAYS_HTTPS = {"X-Forwarded-Proto: https"};

    private final WebRequestEvidenceServiceCore evidenceService =
        new WebRequestEvidenceServiceCore.Default();

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Holds the certificate of the servers. */
    private File store;

    /** The scheme in the Evidence of the last request. */
    private volatile Object collected;

    @Before
    public void makeCertificate() throws Exception {
        store = new File(folder.getRoot(), "server.jks");
        // Java has no public way to make a certificate, so its own tool does.
        Process tool = new ProcessBuilder(
            new File(System.getProperty("java.home"), "bin/keytool").getPath(),
            "-genkeypair", "-alias", "server", "-keyalg", "RSA",
            "-keysize", "2048", "-validity", "30", "-dname", "CN=localhost",
            "-storetype", "JKS", "-keystore", store.getPath(),
            "-storepass", PASSWORD, "-keypass", PASSWORD)
            .redirectErrorStream(true)
            .redirectOutput(new File(folder.getRoot(), "keytool.log"))
            .start();
        assertEquals(0, tool.waitFor());
    }

    private void collect(HttpServletRequest request) {
        collected = SignatureHeaderEvidenceTests
            .collect(evidenceService, request).get(KEY);
    }

    /** Sends a request over HTTP/1.1, and gives the scheme collected. */
    private Object send(int port, boolean tls, String target, String... headers)
        throws Exception {
        collected = "nothing was collected";
        StringBuilder raw =
            new StringBuilder("GET ").append(target).append(" HTTP/1.1\r\n");
        for (String header : headers) {
            raw.append(header).append("\r\n");
        }
        raw.append("Host: a.example\r\nConnection: close\r\n\r\n");
        try (Socket socket = open(port, tls)) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            socket.getOutputStream().write(
                raw.toString().getBytes(StandardCharsets.ISO_8859_1));
            String status = new BufferedReader(new InputStreamReader(
                socket.getInputStream(), StandardCharsets.ISO_8859_1))
                .readLine();
            assertTrue(status, status != null && status.contains(" 200"));
        }
        return collected;
    }

    /** Sends a request over HTTP/2 without TLS, as {@link #send} does. */
    private Object sendHttp2(int port, String scheme) throws Exception {
        collected = "nothing was collected";
        assertTrue(RawHttp2.send(port, new String[][] {
            {":method", "GET"},
            {":scheme", scheme},
            {":path", "/"},
            {":authority", "a.example"}}));
        return collected;
    }

    private Socket open(int port, boolean tls) throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        if (tls == false) {
            return new Socket(loopback, port);
        }
        KeyStore trusted = KeyStore.getInstance("JKS");
        try (InputStream in = new FileInputStream(store)) {
            trusted.load(in, PASSWORD.toCharArray());
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context.getSocketFactory().createSocket(loopback, port);
    }

    /**
     * On Jetty, with and without the customizer that reads what a proxy adds.
     */
    @Test
    public void Jetty_SchemeOfTheConnection() throws Exception {
        for (boolean tls : new boolean[] {false, true}) {
            for (boolean proxied : new boolean[] {false, true}) {
                Server server = new Server();
                HttpConfiguration configuration = new HttpConfiguration();
                configuration.addCustomizer(new SecureRequestCustomizer());
                if (proxied) {
                    configuration.addCustomizer(
                        new ForwardedRequestCustomizer());
                }
                SslContextFactory.Server certificate =
                    new SslContextFactory.Server();
                certificate.setKeyStorePath(store.getPath());
                certificate.setKeyStorePassword(PASSWORD);
                ServerConnector connector = tls ?
                    new ServerConnector(
                        server,
                        new SslConnectionFactory(certificate, "http/1.1"),
                        new HttpConnectionFactory(configuration)) :
                    new ServerConnector(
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
                        collect(request);
                        baseRequest.setHandled(true);
                    }
                });
                server.setHandler(sessions);
                server.start();
                try {
                    int port = connector.getLocalPort();
                    String scheme = tls ? "https" : "http";
                    String message = "tls " + tls + ", proxied " + proxied;

                    assertEquals(message, scheme,
                        send(port, tls, "/a", NO_HEADER));
                    assertEquals(message, scheme,
                        send(port, tls, "/a", SAYS_HTTP));
                    assertEquals(message, scheme,
                        send(port, tls, "/a", SAYS_HTTPS));
                    // The customizer takes this for the cipher suite, so the
                    // server gives one of the two values.
                    assertEquals(message, proxied && tls == false ? "" : scheme,
                        send(port, tls, "/a", "Proxy-auth-cert: any"));
                    assertEquals(message, scheme,
                        send(port, tls, "http://a.example/a", NO_HEADER));
                    assertEquals(message, scheme,
                        send(port, tls, "https://a.example/a", NO_HEADER));
                    if (tls == false) {
                        assertEquals(message, "http", sendHttp2(port, "http"));
                        assertEquals(message, "http", sendHttp2(port, "https"));
                    }
                } finally {
                    server.stop();
                }
            }
        }
    }

    /**
     * On Tomcat, with and without the valve that reads what a proxy adds, and
     * where the connector is set to say that its requests are secure.
     */
    @Test
    public void Tomcat_SchemeOfTheConnection() throws Exception {
        for (boolean tls : new boolean[] {false, true}) {
            for (String kind : new String[] {"plain", "valve", "secure"}) {
                String base = folder.newFolder().getPath();
                Tomcat tomcat = new Tomcat();
                tomcat.setBaseDir(base);
                tomcat.setPort(0);
                Connector connector = tomcat.getConnector();
                connector.setProperty(
                    "address",
                    InetAddress.getLoopbackAddress().getHostAddress());
                if (tls) {
                    SSLHostConfig host = new SSLHostConfig();
                    SSLHostConfigCertificate certificate =
                        new SSLHostConfigCertificate(
                            host, SSLHostConfigCertificate.Type.RSA);
                    certificate.setCertificateKeystoreFile(store.getPath());
                    certificate.setCertificateKeystorePassword(PASSWORD);
                    host.addCertificate(certificate);
                    connector.addSslHostConfig(host);
                    connector.setProperty("SSLEnabled", "true");
                } else {
                    connector.addUpgradeProtocol(new Http2Protocol());
                }
                if ("secure".equals(kind)) {
                    connector.setScheme("https");
                    connector.setSecure(true);
                }
                Context context = tomcat.addContext("", base);
                if ("valve".equals(kind)) {
                    RemoteIpValve valve = new RemoteIpValve();
                    valve.setProtocolHeader("X-Forwarded-Proto");
                    context.getPipeline().addValve(valve);
                }
                Tomcat.addServlet(context, "evidence", new HttpServlet() {
                    @Override
                    protected void doGet(
                        HttpServletRequest request,
                        HttpServletResponse response) {
                        collect(request);
                    }
                });
                context.addServletMappingDecoded("/*", "evidence");
                tomcat.start();
                try {
                    int port = connector.getLocalPort();
                    String scheme = tls ? "https" : "http";
                    String message = "tls " + tls + ", " + kind;

                    assertEquals(message, scheme,
                        send(port, tls, "/a", NO_HEADER));
                    assertEquals(message, scheme,
                        send(port, tls, "/a", SAYS_HTTP));
                    assertEquals(message, scheme,
                        send(port, tls, "/a", SAYS_HTTPS));
                    assertEquals(message, scheme,
                        send(port, tls, "https://a.example/a", NO_HEADER));
                    if (tls == false && "plain".equals(kind)) {
                        assertEquals(message, "http", sendHttp2(port, "http"));
                        assertEquals(message, "http", sendHttp2(port, "https"));
                    }
                } finally {
                    tomcat.stop();
                    tomcat.destroy();
                }
            }
        }
    }

    private static HttpServletRequest request() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeaderNames())
            .thenReturn(Collections.<String>emptyEnumeration());
        return request;
    }

    /**
     * What a filter's wrapper says of the connection is not read, and the
     * server's own request is.
     */
    @Test
    public void Wrapper_ChangesNothing() {
        HttpServletRequest wrapper = new HttpServletRequestWrapper(request()) {
            @Override
            public String getScheme() {
                return "https";
            }

            @Override
            public boolean isSecure() {
                return true;
            }

            @Override
            public Object getAttribute(String name) {
                return "any";
            }
        };

        collect(wrapper);

        assertEquals("http", collected);
    }

    /** One of the two values of a secure connection alone tells nothing. */
    @Test
    public void OneTlsAttribute_IsEmpty() {
        for (String name : new String[] {"cipher_suite", "key_size"}) {
            HttpServletRequest request = request();
            when(request.getAttribute("javax.servlet.request." + name))
                .thenReturn("any");

            collect(request);

            assertEquals(name, "", collected);
        }
    }

    /**
     * Where no element accepts the key, it is neither in the Evidence nor in
     * the web request that usage sharing reads.
     */
    @Test
    public void NotAccepted_NotSupplied() {
        FlowData flowData = mock(FlowData.class);
        Evidence evidence = mock(Evidence.class);
        HashMap<String, Object> values = new HashMap<>();
        when(evidence.asKeyMap()).thenReturn(values);
        when(flowData.getEvidence()).thenReturn(evidence);
        when(flowData.addEvidence(any(), any())).thenAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(1));
            return flowData;
        });
        when(flowData.getEvidenceKeyFilter()).thenReturn(
            new EvidenceKeyFilterWhitelist(
                Collections.singletonList("header.host")));

        evidenceService.addEvidenceFromRequest(flowData, request());

        verify(flowData, never()).addEvidence(eq(KEY), any());
        assertFalse(((java.util.Map<?, ?>) values.get("server.http-request"))
            .containsKey(KEY));
    }
}
