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

package fiftyone.pipeline.did;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static fiftyone.pipeline.did.FodIdTestFactory.canonicalPayload;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Every call {@link DidClient} and {@link HumanConfidenceClient} make to
 * the cloud never follows a redirect. A stand-in for the cloud answers
 * every request with a 302 or a 307 to a second stand-in, through the
 * default transport, and no request reaches the second one. The redirect
 * fails the call with a {@link DidHttpException} that names the endpoint
 * and the status and holds no key, sealed result or transaction.
 */
public class RedirectTests {

    private static final String RESOURCE = "RESOURCEKEYVALUE1234";
    private static final String LICENCE = "LICENCEKEYVALUE5678";
    private static final String SEALED = "SEALEDRESULTVALUE9012";
    private static final String TRANSACTION = "TRANSACTIONVALUE3456";

    private final List<HttpServer> servers = new ArrayList<HttpServer>();

    /** The requests that reached the server the redirect points to. */
    private final AtomicInteger redirected = new AtomicInteger();

    private String validDid;

    @Before
    public void init() throws Exception {
        validDid = new FodIdTestFactory().fodIdAt(canonicalPayload(),
            Instant.parse("2026-08-10T00:00:00Z")).asBase64Url();
    }

    @After
    public void stop() {
        for (HttpServer server : servers) {
            server.stop(0);
        }
    }

    @Test
    public void redirect302_IsAFailureAndIsNotFollowed() throws Exception {
        everyCall(302);
    }

    @Test
    public void redirect307_IsAFailureAndIsNotFollowed() throws Exception {
        everyCall(307);
    }

    private void everyCall(int status) throws Exception {
        String endpoint = redirectingCloud(status);
        DidClient did = new DidClient(RESOURCE, LICENCE, endpoint);
        DidClient noLicence = new DidClient(RESOURCE, null, endpoint);
        HumanConfidenceClient hc = new HumanConfidenceClient(
            LICENCE, endpoint);

        List<CompletableFuture<?>> calls = new ArrayList<CompletableFuture<?>>();
        calls.add(did.publicKeys());
        calls.add(did.verifyDetailed(validDid));
        calls.add(noLicence.verify(validDid));
        calls.add(did.redeem(validDid, SEALED, TRANSACTION));
        calls.add(hc.redeem(SEALED, TRANSACTION));

        for (CompletableFuture<?> call : calls) {
            DidHttpException error = redirect(call);
            assertEquals(status, error.getStatusCode());
            String message = error.getMessage();
            assertTrue(message, message.contains(String.valueOf(status)));
            assertTrue(message, message.contains("redirect"));
            assertTrue(message, message.contains("/api/v4/"));
            for (String secret : new String[] {
                    RESOURCE, LICENCE, SEALED, TRANSACTION }) {
                assertFalse(message, message.contains(secret));
                assertFalse(error.getBody(), error.getBody().contains(secret));
            }
        }
        assertEquals("A request followed the redirect.", 0,
            redirected.get());
    }

    /** The redirect failure the call completes with. */
    private static DidHttpException redirect(CompletableFuture<?> call) {
        CompletionException reported =
            assertThrows(CompletionException.class, call::join);
        Throwable cause = reported.getCause();
        assertNotNull("No cause on " + reported, cause);
        assertTrue(cause.toString(), cause instanceof DidHttpException);
        return (DidHttpException) cause;
    }

    /**
     * A stand-in cloud that answers every request with the status and a
     * Location on a second stand-in, whose answers are counted.
     */
    private String redirectingCloud(final int status) throws IOException {
        HttpServer second = server();
        second.createContext("/", exchange -> {
            redirected.incrementAndGet();
            reply(exchange, 200, "{}");
        });
        final String target = base(second);
        HttpServer first = server();
        first.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            exchange.getResponseHeaders().add("Location",
                target + path.substring("/api/v4/".length()));
            reply(exchange, status, "Moved to " + target);
        });
        return base(first);
    }

    private HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        servers.add(server);
        return server;
    }

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort()
            + "/api/v4/";
    }

    private static void reply(HttpExchange exchange, int status, String body)
            throws IOException {
        InputStream in = exchange.getRequestBody();
        try {
            byte[] buffer = new byte[4096];
            while (in.read(buffer) > 0) {
                // The request body is read so the connection can close.
            }
        } finally {
            in.close();
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        OutputStream out = exchange.getResponseBody();
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
        exchange.close();
    }
}
