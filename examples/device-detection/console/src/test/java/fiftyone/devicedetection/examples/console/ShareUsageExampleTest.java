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

package fiftyone.devicedetection.examples.console;

import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.ExampleProcess;
import fiftyone.devicedetection.examples.shared.FindOutMore;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the usage sharing example, so that a change that stops it working
 * is seen. The specification asks for a unit test of every example
 * (device-detection-specification/required-examples.md, "There MUST be unit
 * tests for examples"). The example's messages go to an endpoint the test
 * starts on this machine, so the test needs no network and shares nothing
 * with 51Degrees. The evidence is held in the test, so no data file is
 * needed either.
 */
public class ShareUsageExampleTest {

    private HttpServer server;
    private final AtomicInteger messages = new AtomicInteger();

    @Before
    public void startEndpoint() throws Exception {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            try (InputStream body = exchange.getRequestBody()) {
                byte[] buffer = new byte[4096];
                while (body.read(buffer) >= 0) {
                    // Read the whole message before answering.
                }
            }
            messages.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
    }

    @After
    public void stopEndpoint() {
        server.stop(0);
    }

    /**
     * YAML documents in the shape of the 20,000 evidence records file, one
     * set of evidence each, enough for more than one message at the
     * example's batch size.
     */
    private static InputStream evidence(int records) {
        StringBuilder yaml = new StringBuilder();
        for (int i = 0; i < records; i++) {
            yaml.append("---\n")
                .append("header.user-agent: 'Mozilla/5.0 (Windows NT 10.0; ")
                .append("Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ")
                .append("Chrome/").append(100 + i).append(".0.0.0 Safari/537.36'\n")
                .append("header.sec-ch-ua-mobile: '?0'\n")
                .append("query.ignored: 'not a header, so not shared'\n");
        }
        return new ByteArrayInputStream(yaml.toString()
                .getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void runsAndShares() throws Exception {
        String url = "http://" + server.getAddress().getHostString() + ":" +
                server.getAddress().getPort() + "/new.ashx";

        ShareUsageExample.run(evidence(30), url);

        assertTrue("The example should send its evidence to the usage " +
                "sharing endpoint it is given, and it sent nothing",
                messages.get() > 0);
    }

    /**
     * Runs the example's main with no arguments and nothing set, in its own
     * process. Java in that process is told to use a proxy the test starts on
     * this machine, which notes where the example wants to send its messages
     * and refuses, so nothing leaves the machine. The name of the 51Degrees
     * endpoint is also given this machine's address.
     */
    @Test
    public void mainWithNothingSet() throws Exception {
        String endpoint = "devices-v4.51degrees.com";
        List<String> requests = new CopyOnWriteArrayList<>();
        Path hosts = Files.createTempFile("hosts", ".txt");
        try (ServerSocket proxy = new ServerSocket(
                0, 50, InetAddress.getByName("127.0.0.1"))) {
            Files.write(hosts, ("127.0.0.1 localhost " + endpoint + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            Thread refuser = new Thread(() -> refuseAll(proxy, requests));
            refuser.setDaemon(true);
            refuser.start();

            ExampleProcess.Result result = ExampleProcess.runWith(
                    ShareUsageExample.class,
                    Collections.singletonMap("JAVA_TOOL_OPTIONS",
                            "-Dhttps.proxyHost=127.0.0.1" +
                                    " -Dhttps.proxyPort=" + proxy.getLocalPort() +
                                    " -Djdk.net.hosts.file=" + hosts));

            System.out.println(result.output);
            assertEquals(result.output, 0, result.exitCode);
            assertTrue(result.output,
                    result.output.contains(FindOutMore.HEADING));
            assertFalse("The example should try to share usage\n" +
                    result.output, requests.isEmpty());
            for (String request : requests) {
                assertEquals("CONNECT " + endpoint + ":443 HTTP/1.1", request);
            }
        } finally {
            Files.deleteIfExists(hosts);
        }
    }

    /**
     * Answers each request to the proxy with 502, until it is closed.
     * @param proxy the proxy's socket
     * @param requests where to add the first line of each request
     */
    private static void refuseAll(ServerSocket proxy, List<String> requests) {
        while (proxy.isClosed() == false) {
            try (Socket socket = proxy.accept();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(socket.getInputStream(),
                                 StandardCharsets.UTF_8))) {
                String request = reader.readLine();
                if (request != null) {
                    requests.add(request);
                }
                for (String line = request;
                     line != null && line.isEmpty() == false;
                     line = reader.readLine()) {
                    // Read the headers before answering.
                }
                socket.getOutputStream().write(("HTTP/1.1 502 Bad Gateway\r\n" +
                        "Content-Length: 0\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                // The example or the test closed the connection.
            }
        }
    }
}
