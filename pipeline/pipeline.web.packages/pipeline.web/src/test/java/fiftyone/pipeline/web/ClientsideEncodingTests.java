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
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElement;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElement;
import fiftyone.pipeline.web.services.ClientsidePropertyServiceCore;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The character encoding of the client-side JSON and JavaScript, as real
 * Jetty and Tomcat servers send them.
 */
public class ClientsideEncodingTests {

    private static final int SOCKET_TIMEOUT_MS = 60000;

    private static final String JSON_PATH = "/json";

    private static final String JAVASCRIPT_PATH = "/js";

    /** Names inside and outside Latin-1, and one outside the first plane. */
    private static final String CITIES = "Zürich, Kraków, 東京, 𠮷野";

    private static final String JSON = "{\"city\":\"" + CITIES + "\"}";

    private static final String JAVASCRIPT = "var city = \"" + CITIES + "\";";

    /** What an application can do to its response. */
    private interface Application {
        void accept(HttpServletResponse response) throws IOException;
    }

    /** A response as it was sent. */
    private static class Sent {
        private final Map<String, String> headers =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private String status;
        private byte[] body;

        String contentType() {
            return headers.get("Content-Type")
                .replace(" ", "").toLowerCase(Locale.ROOT);
        }

        String text(Charset charset) {
            return new String(body, charset);
        }
    }

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private ClientsidePropertyServiceCore service;

    /** What the application does once the content is written. */
    private Application after = response -> { };

    /** The response the application gives in place of the server's. */
    private UnaryOperator<HttpServletResponse> wrap = response -> response;

    @Before
    public void init() {
        JsonBuilderElement jsonElement = mock(JsonBuilderElement.class);
        JsonBuilderData jsonData = mock(JsonBuilderData.class);
        when(jsonData.getJson()).thenReturn(JSON);
        JavaScriptBuilderElement jsElement =
            mock(JavaScriptBuilderElement.class);
        JavaScriptBuilderData jsData = mock(JavaScriptBuilderData.class);
        when(jsData.getJavaScript()).thenReturn(JAVASCRIPT);

        Pipeline pipeline = mock(Pipeline.class);
        when(pipeline.getFlowElements()).thenReturn(Collections.emptyList());
        when(pipeline.getEvidenceKeyFilter()).thenReturn(
            new EvidenceKeyFilterWhitelist(Collections.emptyList()));
        when(pipeline.getElement(JsonBuilderElement.class))
            .thenReturn(jsonElement);
        when(pipeline.getElement(JavaScriptBuilderElement.class))
            .thenReturn(jsElement);

        Evidence evidence = mock(Evidence.class);
        when(evidence.asKeyMap()).thenReturn(Collections.emptyMap());
        FlowData flowData = mock(FlowData.class);
        when(flowData.getEvidence()).thenReturn(evidence);
        when(flowData.getPipeline()).thenReturn(pipeline);
        when(flowData.getFromElement(jsonElement)).thenReturn(jsonData);
        when(flowData.getFromElement(jsElement)).thenReturn(jsData);

        FlowDataProviderCore provider = mock(FlowDataProviderCore.class);
        when(provider.getFlowData(any(HttpServletRequest.class)))
            .thenReturn(flowData);
        service = new ClientsidePropertyServiceCore.Default(
            provider, pipeline);
    }

    private void serve(
        Application before,
        HttpServletRequest request,
        HttpServletResponse response) throws IOException {
        before.accept(response);
        HttpServletResponse given = wrap.apply(response);
        if (JSON_PATH.equals(request.getRequestURI())) {
            service.serveJson(request, given);
        } else {
            service.serveJavascript(request, given);
        }
        after.accept(response);
    }

    /** What Jetty and then Tomcat send for the path. */
    private List<Sent> send(Application before, String path)
        throws Exception {
        List<Sent> sent = new ArrayList<>();
        sent.add(fromJetty(before, path));
        sent.add(fromTomcat(before, path));
        for (Sent answer : sent) {
            assertTrue(answer.status, answer.status.contains(" 200"));
            assertEquals(
                answer.headers.get("Content-Length"),
                String.valueOf(answer.body.length));
        }
        return sent;
    }

    private Sent fromJetty(Application before, String path)
        throws Exception {
        Server server = new Server();
        ServerConnector connector = new ServerConnector(server);
        connector.setHost(InetAddress.getLoopbackAddress().getHostAddress());
        server.addConnector(connector);
        server.setHandler(new AbstractHandler() {
            @Override
            public void handle(
                String target,
                Request baseRequest,
                HttpServletRequest request,
                HttpServletResponse response) throws IOException {
                serve(before, request, response);
                baseRequest.setHandled(true);
            }
        });
        server.start();
        try {
            return get(connector.getLocalPort(), path);
        } finally {
            server.stop();
        }
    }

    private Sent fromTomcat(Application before, String path)
        throws Exception {
        String base = folder.newFolder().getPath();
        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(base);
        tomcat.setPort(0);
        tomcat.getConnector().setProperty(
            "address", InetAddress.getLoopbackAddress().getHostAddress());
        Context context = tomcat.addContext("", base);
        Tomcat.addServlet(context, "clientside", new HttpServlet() {
            @Override
            protected void doGet(
                HttpServletRequest request,
                HttpServletResponse response) throws IOException {
                serve(before, request, response);
            }
        });
        context.addServletMappingDecoded("/*", "clientside");
        tomcat.start();
        try {
            return get(tomcat.getConnector().getLocalPort(), path);
        } finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }

    private static Sent get(int port, String path) throws IOException {
        ByteArrayOutputStream read = new ByteArrayOutputStream();
        try (Socket socket = new Socket(
            InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            socket.getOutputStream().write(("GET " + path +
                " HTTP/1.1\r\nHost: a.example\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
            InputStream input = socket.getInputStream();
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) {
                read.write(buffer, 0, length);
            }
        }
        // ISO-8859-1 gives a character for each byte.
        String all = new String(
            read.toByteArray(), StandardCharsets.ISO_8859_1);
        int end = all.indexOf("\r\n\r\n");
        String[] lines = all.substring(0, end).split("\r\n");
        Sent sent = new Sent();
        sent.status = lines[0];
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            sent.headers.put(
                lines[i].substring(0, colon),
                lines[i].substring(colon + 1).trim());
        }
        sent.body = all.substring(end + 4)
            .getBytes(StandardCharsets.ISO_8859_1);
        return sent;
    }

    private static void assertUtf8OrNoCharset(Sent sent) {
        String type = sent.contentType();
        assertTrue(type, type.contains("charset=") == false ||
            type.endsWith("charset=utf-8"));
    }

    @Test
    public void Json_NoEncodingSet_Utf8() throws Exception {
        for (Sent sent : send(response -> { }, JSON_PATH)) {
            assertEquals(JSON, sent.text(StandardCharsets.UTF_8));
            assertUtf8OrNoCharset(sent);
            assertTrue(sent.contentType(),
                sent.contentType().startsWith("application/json"));
        }
    }

    /** A browser reads the script as UTF-8 in a page of any encoding. */
    @Test
    public void JavaScript_NoEncodingSet_Utf8AndNamed() throws Exception {
        for (Sent sent : send(response -> { }, JAVASCRIPT_PATH)) {
            assertEquals(JAVASCRIPT, sent.text(StandardCharsets.UTF_8));
            assertEquals("application/x-javascript;charset=utf-8",
                sent.contentType());
        }
    }

    /**
     * An encoding the application sets is not used, and the header does not
     * name it.
     */
    @Test
    public void EncodingSetByTheApplication_Utf8() throws Exception {
        for (String set : new String[] {"ISO-8859-1", "UTF-16", "UTF-8"}) {
            for (String path : new String[] {JSON_PATH, JAVASCRIPT_PATH}) {
                for (Sent sent : send(
                    response -> response.setCharacterEncoding(set), path)) {
                    assertEquals(
                        JSON_PATH.equals(path) ? JSON : JAVASCRIPT,
                        sent.text(StandardCharsets.UTF_8));
                    assertUtf8OrNoCharset(sent);
                }
            }
        }
    }

    /**
     * Where the application has the response's writer already, the content
     * is written with it, in the encoding it has.
     */
    @Test
    public void WriterTakenByTheApplication_ItsEncoding() throws Exception {
        for (String path : new String[] {JSON_PATH, JAVASCRIPT_PATH}) {
            for (Sent sent : send(response -> {
                response.setCharacterEncoding("UTF-16BE");
                response.getWriter();
            }, path)) {
                assertEquals(
                    JSON_PATH.equals(path) ? JSON : JAVASCRIPT,
                    sent.text(StandardCharsets.UTF_16BE));
                assertTrue(sent.contentType(),
                    sent.contentType().endsWith("charset=utf-16be"));
            }
        }
    }

    /** An application can use the response's writer after this. */
    @Test
    public void WriterUsedByTheApplicationAfter_Sent() throws Exception {
        after = response -> response.getWriter().flush();
        for (String path : new String[] {JSON_PATH, JAVASCRIPT_PATH}) {
            for (Sent sent : send(response -> { }, path)) {
                assertEquals(
                    JSON_PATH.equals(path) ? JSON : JAVASCRIPT,
                    sent.text(StandardCharsets.UTF_8));
            }
        }
    }

    /** A filter can give a response whose writer keeps what is written. */
    @Test
    public void ResponseWithItsOwnWriter_WrittenToIt() throws Exception {
        for (String path : new String[] {JSON_PATH, JAVASCRIPT_PATH}) {
            StringWriter kept = new StringWriter();
            wrap = response -> new HttpServletResponseWrapper(response) {
                private final PrintWriter writer = new PrintWriter(kept);

                @Override
                public PrintWriter getWriter() {
                    return writer;
                }
            };
            String content = JSON_PATH.equals(path) ? JSON : JAVASCRIPT;
            after = response -> {
                response.getWriter().write(kept.toString());
                kept.getBuffer().setLength(0);
            };
            for (Sent sent : send(response -> { }, path)) {
                assertEquals(content, sent.text(StandardCharsets.UTF_8));
            }
        }
    }
}
