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

package fiftyone.pipeline.engines.services;

import static org.junit.Assert.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * A failure status with no body, such as a 429 or a 503 from a proxy, is
 * read as an empty body, so the caller sees the status rather than a
 * NullPointerException from the missing error stream.
 */
public class HttpClientDefaultEmptyBodyTests {

    private static final int TOO_MANY_REQUESTS = 429;

    /** The response length that sends no body at all. */
    private static final int NO_BODY = -1;

    private HttpServer server;
    private HttpClient client;

    @Before
    public void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(
            InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            InputStream body = exchange.getRequestBody();
            while (body.read() != -1) {
                // Reads the request before answering.
            }
            exchange.sendResponseHeaders(TOO_MANY_REQUESTS, NO_BODY);
            exchange.close();
        });
        server.start();
        client = new HttpClientDefault();
    }

    @After
    public void stop() {
        server.stop(0);
    }

    private HttpURLConnection connect() throws Exception {
        HttpURLConnection connection = client.connect(URI.create(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/")
            .toURL());
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        return connection;
    }

    @Test
    public void GetResponseString_FailureWithNoBody_IsEmpty()
        throws Exception {
        HttpURLConnection connection = connect();
        assertEquals("", client.getResponseString(connection));
        assertEquals(TOO_MANY_REQUESTS, connection.getResponseCode());
    }

    @Test
    public void PostData_FailureWithNoBody_IsEmpty() throws Exception {
        HttpURLConnection connection = connect();
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        assertEquals("", client.postData(connection, headers,
            "resource=key".getBytes("UTF-8")));
        assertEquals(TOO_MANY_REQUESTS, connection.getResponseCode());
    }
}
