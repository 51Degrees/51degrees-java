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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The element looks a host name up once, checks every address the name
 * gives against the address rule, and connects to an address that passed.
 * The lookups here are the test's own, so a name can be given any address.
 */
public class FetchAddressNameTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final Instant NOW = Instant.ofEpochSecond(1735689700L);

    private static final String HOST = "signature-agent.test";

    private static final String DIRECTORY =
        RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL;

    private static final String DIRECTORY_JSON =
        "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}";

    private final FakeHttpClient http = new FakeHttpClient();
    private final List<AutoCloseable> closeables = new ArrayList<>();

    @AfterEach
    public void close() throws Exception {
        for (AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private Pipeline pipeline() throws Exception {
        Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(http)
                .setHostResolver(http::resolve)
                .setClock(() -> NOW)
                .setWaitBudget(5000)
                .build())
            .setAutoCloseElements(true)
            .build();
        closeables.add(pipeline);
        return pipeline;
    }

    private IAgentSignatureData process() throws Exception {
        RequestSigner.Signed signed = RequestSigner.sign(
            new RequestSigner.Options());
        // The test reads the result after this returns, so the Flow Data
        // is closed after the test, or here where processing fails.
        FlowData data = pipeline().createFlowData();
        boolean kept = false;
        try {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
            closeables.add(0, data);
            kept = true;
            return data.get(IAgentSignatureData.class);
        } finally {
            if (kept == false) {
                data.close();
            }
        }
    }

    private void assertNameRefused() throws Exception {
        http.add(DIRECTORY, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, DIRECTORY_JSON));
        IAgentSignatureData result = process();
        assertEquals(Constants.STATUS_UNVERIFIED,
            result.getAgentSignature().getValue());
        assertEquals(Constants.REASON_DIRECTORY_UNAVAILABLE,
            result.getAgentSignatureReason().getValue());
        assertEquals(0, http.getRequestCount());
        assertEquals(1, http.getLookupCount(HOST));
        DirectoryEntry entry = fetcher(http).fetch(
            DIRECTORY, Constants.AGENT_TYPE_DIRECTORY, 5000);
        assertEquals(DirectoryFetcher.REFUSED, entry.getFailureReason());
        assertEquals(0, http.getRequestCount());
    }

    private static DirectoryFetcher fetcher(FakeHttpClient http) {
        return new DirectoryFetcher(
            http,
            LoggerFactory.getLogger(FetchAddressNameTests.class),
            System::nanoTime,
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            null,
            http::resolve,
            AddressRule::isAllowed);
    }

    /** Once the lookup threads are stopped, a fetch gives the close. */
    @Test
    public void lookupAfterTheThreadsStopSaysThatTheElementWasClosed() {
        java.util.concurrent.ExecutorService resolver =
            java.util.concurrent.Executors.newCachedThreadPool();
        resolver.shutdownNow();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            LoggerFactory.getLogger(FetchAddressNameTests.class),
            System::nanoTime,
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            resolver,
            http::resolve,
            AddressRule::isAllowed);
        DirectoryEntry entry = fetcher.fetch(
            "https://" + HOST + "/keys",
            Constants.AGENT_TYPE_DIRECTORY,
            30000);
        assertEquals("the element has been closed", entry.getFailureReason());
    }

    @Test
    public void nameThatResolvesToAPrivateAddressIsNotFetched()
        throws Exception {
        http.resolveTo(HOST, "10.0.0.5");
        assertNameRefused();
    }

    @Test
    public void nameThatResolvesToLinkLocalIsNotFetched() throws Exception {
        http.resolveTo(HOST, "169.254.169.254");
        assertNameRefused();
    }

    @Test
    public void nameThatResolvesToThisNetworkIsNotFetched() throws Exception {
        http.resolveTo(HOST, "0.0.0.0");
        assertNameRefused();
    }

    @Test
    public void nameThatResolvesToANat64AddressCarryingLoopbackIsNotFetched()
        throws Exception {
        http.resolveTo(HOST, "64:ff9b::7f00:1");
        assertNameRefused();
    }

    @Test
    public void nameThatResolvesToSiteLocalAddressesIsNotFetched()
        throws Exception {
        http.resolveTo(HOST, "fec0::1", "feff::1");
        assertNameRefused();
    }

    @Test
    public void nameWhoseAddressesAllFailIsNotFetched() throws Exception {
        http.resolveTo(HOST, "fd00::1", "198.18.0.1", "ff02::1");
        assertNameRefused();
    }

    @Test
    public void nameThatResolvesToAPublicAddressIsFetchedFromThatAddress()
        throws Exception {
        http.resolveTo(HOST, "8.8.8.8");
        http.add(DIRECTORY, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, DIRECTORY_JSON));
        IAgentSignatureData result = process();
        assertEquals(Constants.STATUS_VERIFIED,
            result.getAgentSignature().getValue());
        assertEquals(1, http.getRequestCount());
        assertEquals(1, http.getLookupCount(HOST));
        assertEquals(
            Collections.singletonList(InetAddress.getByName("8.8.8.8")),
            ((CheckedAddressSocketFactory) http.getSocketFactory(DIRECTORY))
                .getAddresses());
    }

    @Test
    public void onlyTheAddressesThatPassAreConnectedTo() throws Exception {
        http.resolveTo(HOST, "10.0.0.5", "8.8.4.4", "fe80::1", "8.8.8.8");
        http.add(DIRECTORY, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, DIRECTORY_JSON));
        IAgentSignatureData result = process();
        assertEquals(Constants.STATUS_VERIFIED,
            result.getAgentSignature().getValue());
        assertEquals(1, http.getLookupCount(HOST));
        assertEquals(
            Arrays.asList(
                InetAddress.getByName("8.8.4.4"),
                InetAddress.getByName("8.8.8.8")),
            ((CheckedAddressSocketFactory) http.getSocketFactory(DIRECTORY))
                .getAddresses());
    }

    /**
     * Java's own HTTPS connection, made through the element's fetch, goes
     * to the address the test's lookup gave and carries the host name in
     * the TLS server name. The name ends in '.invalid', which RFC 6761
     * section 6.4 keeps from ever resolving, so Java could not have found
     * the address itself. The address rule is replaced here so that a
     * server on the loopback address can stand in for a public one.
     */
    @Test
    public void connectionGoesToTheCheckedAddressWithTheNameForSni()
        throws Exception {
        String host = "keys.agent.invalid";
        AtomicInteger lookups = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(
            0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<String> serverName =
                CompletableFuture.supplyAsync(() -> {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(10000);
                        return readServerName(socket);
                    } catch (IOException e) {
                        return "failed: " + e;
                    }
                });
            DirectoryFetcher fetcher = new DirectoryFetcher(
                new HttpClientDefault(),
                LoggerFactory.getLogger(FetchAddressNameTests.class),
                System::nanoTime,
                Constants.DEFAULT_MAX_RESPONSE_BYTES,
                null,
                null,
                name -> {
                    lookups.incrementAndGet();
                    assertEquals(host, name);
                    return new InetAddress[]{
                        InetAddress.getByName("127.0.0.1")};
                },
                address -> true);
            DirectoryEntry entry = fetcher.fetch(
                "https://" + host + ":" + server.getLocalPort() +
                    Constants.DIRECTORY_PATH,
                Constants.AGENT_TYPE_DIRECTORY,
                10000);
            assertEquals(false, entry.isSuccess());
            assertEquals(host, serverName.get(10, TimeUnit.SECONDS));
            assertEquals(1, lookups.get());
        }
    }

    /**
     * Where the first checked address takes no connection, the next one is
     * tried. The first here is the IPv6 loopback, where nothing listens on
     * the server's port, and the second is the server's own address.
     */
    @Test
    public void nextCheckedAddressIsTriedWhereOneTakesNoConnection()
        throws Exception {
        String host = "keys.agent.invalid";
        try (ServerSocket server = new ServerSocket(
            0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<String> serverName =
                CompletableFuture.supplyAsync(() -> {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        return readServerName(socket);
                    } catch (IOException e) {
                        return "failed: " + e;
                    }
                });
            DirectoryFetcher fetcher = new DirectoryFetcher(
                new HttpClientDefault(),
                LoggerFactory.getLogger(FetchAddressNameTests.class),
                System::nanoTime,
                Constants.DEFAULT_MAX_RESPONSE_BYTES,
                null,
                null,
                name -> new InetAddress[]{
                    InetAddress.getByName("::1"),
                    InetAddress.getByName("127.0.0.1")},
                address -> true);
            DirectoryEntry entry = fetcher.fetch(
                "https://" + host + ":" + server.getLocalPort() +
                    Constants.DIRECTORY_PATH,
                Constants.AGENT_TYPE_DIRECTORY,
                3000);
            assertEquals(false, entry.isSuccess());
            assertEquals(host, serverName.get(5, TimeUnit.SECONDS));
        }
    }

    /**
     * An address that takes no connection within its share of the time
     * limit leaves time for the next checked address. The first address is
     * in a documentation range, which no host answers, and the second is a
     * local server, which gets the TLS ClientHello with the name as the
     * server name.
     */
    @Test
    public void nextCheckedAddressIsTriedWhereOneNeverAnswers()
        throws Exception {
        String host = "keys.agent.invalid";
        try (ServerSocket server = new ServerSocket(
            0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<String> serverName =
                CompletableFuture.supplyAsync(() -> {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        return readServerName(socket);
                    } catch (IOException e) {
                        return "failed: " + e;
                    }
                });
            DirectoryFetcher fetcher = new DirectoryFetcher(
                new HttpClientDefault(),
                LoggerFactory.getLogger(FetchAddressNameTests.class),
                System::nanoTime,
                Constants.DEFAULT_MAX_RESPONSE_BYTES,
                null,
                null,
                name -> new InetAddress[]{
                    InetAddress.getByName("192.0.2.1"),
                    InetAddress.getByName("127.0.0.1")},
                address -> true);
            DirectoryEntry entry = fetcher.fetch(
                "https://" + host + ":" + server.getLocalPort() +
                    Constants.DIRECTORY_PATH,
                Constants.AGENT_TYPE_DIRECTORY,
                3000);
            assertEquals(false, entry.isSuccess());
            assertEquals(host, serverName.get(5, TimeUnit.SECONDS));
        }
    }

    /**
     * Where every checked address takes no connection, the fetch fails
     * within its time limit, with the refusal as its reason. Windows tries
     * a refused connection again for about 2 seconds before it fails, so the
     * limit leaves room for both addresses to be refused well within it. A
     * fetch that ran out of time, or that kept trying until a connection
     * reached itself, gives another reason.
     */
    @Test
    public void everyCheckedAddressRefusingFailsTheFetch() throws Exception {
        long limit = 10000;
        int port;
        try (ServerSocket closed = new ServerSocket(
            0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = closed.getLocalPort();
        }
        // The reason a connection to the closed port gives here, which is
        // the one the fetch gives where every checked address refuses.
        String refused;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(
                InetAddress.getByName("127.0.0.1"), port), (int) limit);
            throw new AssertionError("the closed port took a connection");
        } catch (ConnectException e) {
            refused = e.getMessage();
        }
        DirectoryFetcher fetcher = new DirectoryFetcher(
            new HttpClientDefault(),
            LoggerFactory.getLogger(FetchAddressNameTests.class),
            System::nanoTime,
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            null,
            name -> new InetAddress[]{
                InetAddress.getByName("::1"),
                InetAddress.getByName("127.0.0.1")},
            address -> true);
        long start = System.nanoTime();
        DirectoryEntry entry = fetcher.fetch(
            "https://keys.agent.invalid:" + port + Constants.DIRECTORY_PATH,
            Constants.AGENT_TYPE_DIRECTORY,
            limit);
        long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(false, entry.isSuccess());
        assertEquals(refused, entry.getFailureReason());
        assertTrue(took < limit,
            "the fetch took " + took + " ms with a " + limit + " ms limit");
    }

    /**
     * The element's own client connects directly to the checked address,
     * with the name in the TLS server name, while the JVM's settings name
     * an HTTPS proxy. The proxy here is a socket on the loopback address
     * that counts the connections made to it, and it gets none.
     */
    @Test
    public void ownClientConnectsToTheCheckedAddressWhateverTheJvmProxy()
        throws Exception {
        String host = "keys.agent.invalid";
        String proxyHost = System.getProperty("https.proxyHost");
        String proxyPort = System.getProperty("https.proxyPort");
        AgentSignatureElement own = new AgentSignatureElementBuilder(LOGGERS)
            .build();
        closeables.add(own);
        java.lang.reflect.Field fetcherField =
            AgentSignatureElement.class.getDeclaredField("fetcher");
        fetcherField.setAccessible(true);
        java.lang.reflect.Field clientField =
            DirectoryFetcher.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        fiftyone.pipeline.engines.services.HttpClient client =
            (fiftyone.pipeline.engines.services.HttpClient)
                clientField.get(fetcherField.get(own));
        try (ServerSocket server = new ServerSocket(
                0, 1, InetAddress.getByName("127.0.0.1"));
             ServerSocket proxy = new ServerSocket(
                0, 1, InetAddress.getByName("127.0.0.1"))) {
            proxy.setSoTimeout(100);
            AtomicInteger proxied = new AtomicInteger();
            AtomicBoolean stopped = new AtomicBoolean();
            CompletableFuture<Void> proxyAccepts =
                CompletableFuture.runAsync(() -> {
                    while (stopped.get() == false) {
                        try {
                            Socket socket = proxy.accept();
                            try {
                                proxied.incrementAndGet();
                            } finally {
                                socket.close();
                            }
                        } catch (IOException e) {
                            // Nothing connected in the last 100 ms.
                        }
                    }
                });
            CompletableFuture<String> serverName =
                CompletableFuture.supplyAsync(() -> {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        return readServerName(socket);
                    } catch (IOException e) {
                        return "failed: " + e;
                    }
                });
            System.setProperty("https.proxyHost", "127.0.0.1");
            System.setProperty(
                "https.proxyPort", Integer.toString(proxy.getLocalPort()));
            try {
                DirectoryFetcher fetcher = new DirectoryFetcher(
                    client,
                    LoggerFactory.getLogger(FetchAddressNameTests.class),
                    System::nanoTime,
                    Constants.DEFAULT_MAX_RESPONSE_BYTES,
                    null,
                    null,
                    name -> new InetAddress[]{
                        InetAddress.getByName("127.0.0.1")},
                    address -> true);
                DirectoryEntry entry = fetcher.fetch(
                    "https://" + host + ":" + server.getLocalPort() +
                        Constants.DIRECTORY_PATH,
                    Constants.AGENT_TYPE_DIRECTORY,
                    3000);
                assertEquals(false, entry.isSuccess());
            } finally {
                restore("https.proxyHost", proxyHost);
                restore("https.proxyPort", proxyPort);
            }
            assertEquals(host, serverName.get(5, TimeUnit.SECONDS));
            stopped.set(true);
            proxyAccepts.get(5, TimeUnit.SECONDS);
            assertEquals(0, proxied.get());
        }
    }

    private static void restore(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    /**
     * Read the TLS ClientHello that opens the connection, and give the
     * host name in its server_name extension (RFC 6066 section 3).
     */
    private static String readServerName(Socket socket) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        byte[] header = new byte[5];
        in.readFully(header);
        assertEquals(22, header[0], "a TLS handshake record");
        int length = ((header[3] & 0xFF) << 8) | (header[4] & 0xFF);
        byte[] record = new byte[length];
        in.readFully(record);
        // Handshake type and length, client version, random.
        int at = 4 + 2 + 32;
        at += 1 + (record[at] & 0xFF);
        at += 2 + (((record[at] & 0xFF) << 8) | (record[at + 1] & 0xFF));
        at += 1 + (record[at] & 0xFF);
        int end = at + 2 +
            (((record[at] & 0xFF) << 8) | (record[at + 1] & 0xFF));
        at += 2;
        while (at + 4 <= end) {
            int type = ((record[at] & 0xFF) << 8) | (record[at + 1] & 0xFF);
            int size = ((record[at + 2] & 0xFF) << 8) |
                (record[at + 3] & 0xFF);
            at += 4;
            if (type == 0) {
                // The list length, the name type and the name length.
                int nameLength = ((record[at + 3] & 0xFF) << 8) |
                    (record[at + 4] & 0xFF);
                return new String(
                    record, at + 5, nameLength, StandardCharsets.US_ASCII);
            }
            at += size;
        }
        assertTrue(false, "the ClientHello carried no server name");
        return null;
    }
}
