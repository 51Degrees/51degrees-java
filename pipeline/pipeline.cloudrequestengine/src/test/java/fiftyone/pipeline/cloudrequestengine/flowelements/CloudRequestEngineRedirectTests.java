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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.common.testhelpers.TestLogger;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.cloudrequestengine.CloudRequestException;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Cloud Request Engine's calls to the cloud service never follow a
 * redirect. A stand-in for the cloud answers one endpoint with a redirect
 * to a second stand-in, and no request reaches the second one. The
 * redirect is a failure whose message names the endpoint and the status,
 * and holds no key. The engine uses {@link HttpClientDefault}, so the
 * requests are real.
 */
public class CloudRequestEngineRedirectTests {

    private static final String RESOURCE = "RESOURCEKEYVALUE1234";
    private static final String LICENSE = "LICENSEKEYVALUE5678";

    private final List<HttpServer> servers = new ArrayList<>();

    /** The requests that reached the server a redirect points to. */
    private final AtomicInteger redirected = new AtomicInteger();

    private TestLoggerFactory loggerFactory;

    @AfterEach
    public void stop() {
        for (HttpServer server : servers) {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "302, json", "307, json", "301, json", "308, json", "303, json",
        "302, accessibleproperties", "307, accessibleproperties",
        "302, evidencekeys", "307, evidencekeys" })
    public void redirectIsAFailureAndIsNotFollowed(int status, String target)
        throws Exception {
        HttpServer second = server();
        second.createContext("/", exchange -> {
            redirected.incrementAndGet();
            reply(exchange, 200, "{}");
        });
        String secondBase = base(second);
        HttpServer first = server();
        first.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            boolean isTarget = target.equals("json") ?
                path.endsWith(".json") : path.endsWith(target);
            if (isTarget) {
                exchange.getResponseHeaders().add("Location",
                    secondBase + path.substring(1));
                reply(exchange, status, "");
            } else if (path.endsWith("evidencekeys")) {
                reply(exchange, 200, "[\"query.user-agent\"]");
            } else if (path.endsWith("accessibleproperties")) {
                reply(exchange, 200, "{\"Products\":{\"device\":{" +
                    "\"DataTier\":\"tier\",\"Properties\":[{\"Name\":" +
                    "\"value\",\"Type\":\"String\",\"Category\":" +
                    "\"Device\"}]}}}");
            } else {
                reply(exchange, 200, "{\"device\":{\"value\":\"1\"}}");
            }
        });

        List<String> messages = new ArrayList<>();
        Throwable redirect = null;
        CloudRequestEngine engine = new CloudRequestEngineBuilder(
                loggerFactory(), new HttpClientDefault())
            .setResourceKey(RESOURCE)
            .setLicenseKey(LICENSE)
            .setEndpoint(base(first))
            .setTimeOutSeconds(5)
            .build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory())
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("query.user-agent", "test");
            data.process();
            try {
                data.getFromElement(engine).getJsonResponse();
            } catch (RuntimeException failed) {
                collect(failed, messages);
                redirect = find(failed, status);
            }
            if (data.getErrors() != null) {
                for (FlowError error : data.getErrors()) {
                    collect(error.getThrowable(), messages);
                    if (redirect == null) {
                        redirect = find(error.getThrowable(), status);
                    }
                }
            }
        }
        for (TestLogger logger : loggerFactory.loggers) {
            messages.addAll(logger.warningsLogged);
            messages.addAll(logger.errorsLogged);
        }

        assertEquals(0, redirected.get(),
            "A request followed the redirect.");
        assertNotNull(redirect, "No redirect failure was reported: " +
            messages);
        String message = redirect.getMessage();
        assertTrue(message.contains(String.valueOf(status)), message);
        assertTrue(message.contains("/api/v4/"), message);
        assertTrue(message.contains("redirect"), message);
        assertFalse(message.contains(RESOURCE), message);
        for (String entry : messages) {
            assertFalse(entry.contains(LICENSE), entry);
        }
    }

    /** The first throwable in the chain that is a redirect failure. */
    private static Throwable find(Throwable failure, int status) {
        List<Throwable> pending = new ArrayList<>();
        pending.add(failure);
        for (int i = 0; i < pending.size() && i < 64; i++) {
            Throwable current = pending.get(i);
            if (current instanceof CloudRequestException &&
                ((CloudRequestException) current).getHttpStatusCode() ==
                    status) {
                return current;
            }
            if (current.getCause() != null) {
                pending.add(current.getCause());
            }
            for (Throwable suppressed : current.getSuppressed()) {
                pending.add(suppressed);
            }
        }
        return null;
    }

    /** Every message in the chain. */
    private static void collect(Throwable failure, List<String> messages) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.add(String.valueOf(t.getMessage()));
            for (Throwable suppressed : t.getSuppressed()) {
                messages.add(String.valueOf(suppressed.getMessage()));
            }
            if (t.getCause() == t) {
                break;
            }
        }
    }

    private TestLoggerFactory loggerFactory() {
        if (loggerFactory == null) {
            ILoggerFactory internal = mock(ILoggerFactory.class);
            when(internal.getLogger(anyString()))
                .thenReturn(mock(Logger.class));
            loggerFactory = new TestLoggerFactory(internal);
        }
        return loggerFactory;
    }

    private HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        servers.add(server);
        return server;
    }

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() +
            "/api/v4/";
    }

    private static void reply(HttpExchange exchange, int status, String body)
        throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] buffer = new byte[4096];
            while (in.read(buffer) > 0) {
                // The request body is read so the connection can close.
            }
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 :
            bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }
}
