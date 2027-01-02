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

package fiftyone.pipeline.agentsignature.flowelements;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLHandshakeException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for the connection to a host that was looked up directly. */
public class DirectConnectionTests {

    private static final String OK = "HTTP/1.1 200 OK\r\n";

    @TempDir
    File folder;
    private StallingTlsServer server;

    @BeforeEach
    public void open() throws Exception {
        server = new StallingTlsServer(folder, 0);
    }

    @AfterEach
    public void close() throws Exception {
        server.close();
    }

    private DirectConnection connection(String url) throws IOException {
        DirectConnection connection = new DirectConnection(new URL(url));
        connection.setSSLSocketFactory(new CheckedAddressSocketFactory(
            server.trusting(),
            Collections.singletonList(InetAddress.getLoopbackAddress()),
            DirectoryFetcher.Deadline.in(60000)));
        connection.setReadTimeout(60000);
        return connection;
    }

    private static String read(InputStream stream) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buffer = new byte[3];
        int read;
        while ((read = stream.read(buffer)) >= 0) {
            all.write(buffer, 0, read);
        }
        assertEquals(-1, stream.read());
        return all.toString("US-ASCII");
    }

    /** What is read from a whole response, or null where it can't be. */
    private String body(String response) throws IOException {
        server.addResponse("/keys", response);
        DirectConnection connection = connection(
            server.url("agent.test", "/keys"));
        try {
            assertEquals(200, connection.getResponseCode());
            return read(connection.getInputStream());
        } catch (IOException e) {
            return null;
        } finally {
            connection.disconnect();
        }
    }

    @Test
    public void requestIsForTheHostAndPathOfTheUrl() throws Exception {
        server.addResponse("/keys?a=1", OK +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "cache-control: max-age=5\r\nCache-Control: public\r\n" +
            "Content-Length: 2\r\n\r\n{}");
        String url = server.url("agent.test", "/keys?a=1");
        DirectConnection connection = connection(url);
        connection.setRequestProperty("Accept", "application/json");
        assertEquals(200, connection.getResponseCode());
        assertEquals("GET /keys?a=1 HTTP/1.1\r\nHost: " +
            new URL(url).getAuthority() + "\r\nConnection: close\r\n" +
            "Accept: application/json\r\n\r\n", server.lastHead);
        assertEquals("application/json; charset=utf-8",
            connection.getContentType());
        assertEquals(2, connection.getContentLengthLong());
        assertEquals(Arrays.asList("max-age=5", "public"),
            connection.getHeaderFields().get("cache-control"));
        assertNull(connection.getHeaderField("Location"));
        assertEquals("{}", read(connection.getInputStream()));
        assertEquals(url, connection.getURL().toString());
        assertTrue(connection.getServerCertificates().length > 0);
        assertFalse(connection.usingProxy());
        connection.disconnect();
    }

    @Test
    public void bodyIsReadHoweverItsEndIsGiven() throws Exception {
        assertEquals("abcdef", body(OK + "Content-Length: 6\r\n\r\nabcdefgh"));
        assertEquals("abcdef", body(OK + "\r\nabcdef"));
        assertEquals("", body(OK + "Content-Length: 0\r\n\r\n"));
        assertEquals("abcdefghijklmnop", body(OK +
            "Transfer-Encoding: chunked\r\nContent-Length: 3\r\n\r\n" +
            "4;name=value\r\nabcd\r\nC\r\nefghijklmnop\r\n0\r\n\r\n"));
        assertEquals("a", body("HTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\n" +
            OK + "Content-Length: 1\r\nContent-Length: 1\r\n\r\na"));
    }

    @Test
    public void damagedResponsesAreNotRead() throws Exception {
        StringBuilder longest = new StringBuilder(OK);
        for (int i = 0; i < 7000; i++) {
            longest.append("Name: value\r\n");
        }
        for (String response : new String[]{
            "",
            "hello\r\n\r\n",
            "HTTP/2 200\r\n\r\n",
            "HTTP/1.1 20 OK\r\n\r\n",
            OK + "Content-Length: 6\r\n",
            OK + "Content-Length: 6\r\n\r\nabc",
            OK + "Content-Length: -1\r\n\r\nabc",
            OK + "Content-Length: 1\r\nContent-Length: 2\r\n\r\nabc",
            OK + "Transfer-Encoding: gzip, chunked\r\n\r\n0\r\n\r\n",
            OK + "Transfer-Encoding: chunked\r\n\r\n3\r\nabc",
            OK + "Transfer-Encoding: chunked\r\n\r\n3\r\nabcd\r\n0\r\n\r\n",
            OK + "Transfer-Encoding: chunked\r\n\r\n-3\r\nabc\r\n0\r\n\r\n",
            OK + "Transfer-Encoding: chunked\r\n\r\n\r\nabc",
            OK + "Name : value\r\n\r\n",
            OK + "Name: a\r\n b\r\n\r\n",
            OK + "no colon\r\n\r\n",
            longest + "\r\n",
        }) {
            assertNull(body(response), response);
        }
    }

    @Test
    public void redirectIsNotFollowed() throws Exception {
        server.addResponse("/keys", "HTTP/1.1 302 Found\r\nLocation: " +
            server.url("agent.test", "/other") + "\r\n\r\n");
        DirectConnection connection = connection(
            server.url("agent.test", "/keys"));
        assertEquals(302, connection.getResponseCode());
        assertEquals(0, server.getRequestCount("/other"));
        connection.disconnect();
    }

    @Test
    public void certificateForAnotherHostIsRefused() throws Exception {
        DirectConnection connection = connection(
            server.url("other.test", "/keys"));
        assertThrows(SSLHandshakeException.class, connection::getResponseCode);
        assertNull(server.lastHead);
        connection.disconnect();
    }

    @Test
    public void lineEndInAnAddressIsNotSent() throws Exception {
        for (String path : new String[]{"/keys\r\nName:value", "/a\nb",
            "/a b", "/k\u00e9ys"}) {
            DirectConnection connection = connection(
                server.url("agent.test", path));
            assertThrows(
                IOException.class, connection::getResponseCode, path);
        }
        assertEquals(0, server.connections.get());
    }
}
