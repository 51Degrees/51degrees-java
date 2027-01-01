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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fetches from a TLS server that stalls, with the client the element makes
 * for itself. Each ends at its time limit, and nothing waits for it after.
 */
public class StalledFetchTests {

    /** The time limit of a fetch. */
    private static final int LIMIT = 4000;

    /**
     * How long the server waits before it sends the part of an answer it
     * sends. A read that starts then and has the whole limit ends well after
     * the second that a client has to return in.
     */
    private static final int DELAY = 3000;

    private static final String KEYS =
        "/.well-known/http-message-signatures-directory";

    @TempDir
    File folder;

    private final List<String> warnings = FetchAndCacheTests.messages();
    private final ScheduledThreadPoolExecutor timer =
        new ScheduledThreadPoolExecutor(1);
    /** Threads for clients, which end soon after they have nothing to do. */
    private final ThreadPoolExecutor threads = new ThreadPoolExecutor(
        0, 1000, 100, TimeUnit.MILLISECONDS, new SynchronousQueue<>());
    private SSLSocketFactory factoryBefore;
    private HostnameVerifier verifierBefore;
    private StallingTlsServer server;
    private Pipeline pipeline;

    @BeforeEach
    public void open() throws Exception {
        server = new StallingTlsServer(folder, DELAY);
        // The factory and the verifier of a site, for every connection.
        factoryBefore = HttpsURLConnection.getDefaultSSLSocketFactory();
        verifierBefore = HttpsURLConnection.getDefaultHostnameVerifier();
        HttpsURLConnection.setDefaultSSLSocketFactory(server.trusting());
        server.add(KEYS, Constants.DIRECTORY_MEDIA_TYPE,
            FetchAndCacheTests.DIRECTORY_JSON);
        server.add("/good", Constants.JSON_MEDIA_TYPE,
            card("cards.test", "/good"));
    }

    @AfterEach
    public void close() throws Exception {
        HttpsURLConnection.setDefaultSSLSocketFactory(factoryBefore);
        HttpsURLConnection.setDefaultHostnameVerifier(verifierBefore);
        server.close();
        if (pipeline != null) {
            pipeline.close();
        }
        timer.shutdownNow();
        threads.shutdownNow();
    }

    /** A card that is for the address it is served at. */
    private String card(String host, String path) {
        return "{\"client_id\":\"" + server.url(host, path) +
            "\",\"client_name\":\"" + path + "\",\"jwks_uri\":\"" +
            server.url("agent.test", KEYS) + "\"}";
    }

    private static InetAddress[] loopback(String host) {
        return new InetAddress[]{InetAddress.getLoopbackAddress()};
    }

    /** An element whose registry lists the cards. */
    private AgentSignatureElementBuilder builder(String... cards) {
        server.add("/list", "text/plain", String.join("\n", cards));
        return new AgentSignatureElementBuilder(FetchAndCacheTests.loggers(
            warnings, FetchAndCacheTests.messages()))
            .setHostResolver(StalledFetchTests::loopback)
            .setAddressRule(address -> true)
            .setClock(() -> Instant.ofEpochSecond(1735689700L))
            .setRegistry(server.url("cards.test", "/list"))
            .setWaitBudget(30000)
            .setFetchTimeout(LIMIT);
    }

    private AgentSignatureElement start(AgentSignatureElementBuilder builder)
        throws Exception {
        AgentSignatureElement element = builder.build();
        pipeline = new PipelineBuilder(LoggerFactory.getILoggerFactory())
            .addFlowElement(element)
            .setAutoCloseElements(true)
            .build();
        return element;
    }

    /**
     * Check a signature of the agent.
     * @return the name of its card, or null
     */
    private String verified() throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = server.url("agent.test", "");
        RequestSigner.Signed signed = RequestSigner.sign(options);
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
            IAgentSignatureData result = data.get(IAgentSignatureData.class);
            assertEquals(Constants.STATUS_VERIFIED,
                result.getAgentSignature().getValue(),
                String.valueOf(result.getAgentSignatureReason().getValue()));
            return result.getAgentSignatureName().hasValue() ?
                result.getAgentSignatureName().getValue() : null;
        }
    }

    /** The good card behind one that stalls is read and used. */
    private void assertGoodCardIsUsedBehind(
        String stalled,
        AgentSignatureElementBuilder builder) throws Exception {
        start(builder);
        String name = verified();
        for (int i = 0; i < 2000 && name == null &&
            FetchAndCacheTests.containing(
                warnings, "ended early").isEmpty(); i++) {
            Thread.sleep(5);
            name = verified();
        }
        assertEquals("/good", name, String.valueOf(warnings));
        assertEquals(1, FetchAndCacheTests.containing(warnings,
            "The agent card at '" + stalled + "' could not be read because " +
                "the fetch took longer than the time limit").size(),
            String.valueOf(warnings));
    }

    @Test
    public void cardBehindOneWithNoBodyIsUsed() throws Exception {
        String stalled = server.url("cards.test", StallingTlsServer.NO_BODY);
        assertGoodCardIsUsedBehind(stalled,
            builder(stalled, server.url("cards.test", "/good")));
    }

    @Test
    public void cardBehindOneWithHalfABodyIsUsed() throws Exception {
        String stalled = server.url("cards.test", StallingTlsServer.HALF_BODY);
        assertGoodCardIsUsedBehind(stalled,
            builder(stalled, server.url("cards.test", "/good")));
    }

    @Test
    public void cardBehindOneThatStallsInTheHandshakeIsUsed()
        throws Exception {
        String stalled = server.handshakeUrl();
        assertGoodCardIsUsedBehind(stalled,
            builder(stalled, server.url("cards.test", "/good")));
        assertEquals(1, server.handshakes.get());
    }

    /** A client of the application that goes through a proxy. */
    @Test
    public void cardBehindOneThatStallsThroughAProxyIsUsed()
        throws Exception {
        Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress(
            InetAddress.getLoopbackAddress(), server.getProxyPort()));
        String stalled = server.url("cards.test", StallingTlsServer.NO_BODY);
        assertGoodCardIsUsedBehind(stalled,
            builder(stalled, server.url("cards.test", "/good"))
                .setHttpClient(new Client(proxy)));
        assertEquals(server.connections.get(), server.tunnels.get());
    }

    /** The rule the element has where no test replaces it. */
    @Test
    public void loopbackAddressIsRefused() throws Exception {
        AgentSignatureElement element = start(
            builder().setAddressRule(
                new AgentSignatureConfiguration().addressRule));
        FetchAndCacheTests.readRegistries(element);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains(DirectoryFetcher.REFUSED),
            warnings.get(0));
        assertEquals(0, server.connections.get());
    }

    /**
     * A certificate for another host name is refused, unless the verifier of
     * the site takes it.
     */
    @Test
    public void certificateForAnotherHostIsRefused() throws Exception {
        String wrong = server.url("wrong.test", "/wrong");
        server.add("/wrong", Constants.JSON_MEDIA_TYPE,
            card("wrong.test", "/wrong"));
        AgentSignatureElement element = start(builder(wrong));
        FetchAndCacheTests.readRegistries(element);
        assertEquals(2, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains("'" + wrong + "'"),
            warnings.get(0));
        assertEquals(0, server.getRequestCount("/wrong"));
        List<String> asked = new CopyOnWriteArrayList<>();
        HttpsURLConnection.setDefaultHostnameVerifier((host, session) -> {
            asked.add(host);
            return true;
        });
        warnings.clear();
        FetchAndCacheTests.readRegistries(element);
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        assertEquals(1, server.getRequestCount("/wrong"));
        assertTrue(asked.contains("wrong.test"), String.valueOf(asked));
    }

    /** A certificate that the factory of the site does not trust. */
    @Test
    public void untrustedCertificateIsRefused() throws Exception {
        HttpsURLConnection.setDefaultSSLSocketFactory(factoryBefore);
        AgentSignatureElement element = start(builder());
        FetchAndCacheTests.readRegistries(element);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains("could not be read"),
            warnings.get(0));
        assertTrue(server.connections.get() > 0);
        assertEquals(0, server.getRequestCount("/list"));
    }

    /** Java's own client, as the element uses it, keeping its connections. */
    private static final class Client extends HttpClientDefault {
        final List<HttpsURLConnection> opened = new CopyOnWriteArrayList<>();
        private final Proxy proxy;

        Client(Proxy proxy) {
            this.proxy = proxy;
        }

        @Override
        public HttpURLConnection connect(URL url) throws IOException {
            HttpsURLConnection connection = (HttpsURLConnection)
                url.openConnection(proxy);
            opened.add(connection);
            return connection;
        }

        int getSocketCount() {
            int count = 0;
            for (HttpsURLConnection connection : opened) {
                count += ((CheckedAddressSocketFactory)
                    connection.getSSLSocketFactory()).getSocketCount();
            }
            return count;
        }
    }

    private DirectoryFetcher fetcher(
        HttpClient client,
        ClientRequests requests) {
        return new DirectoryFetcher(
            client, null, System::nanoTime, 1000000, timer, null,
            StalledFetchTests::loopback, address -> true,
            new WarnedKeys(System::nanoTime), requests);
    }

    private static void read(String url) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection)
            new URL(url).openConnection(Proxy.NO_PROXY);
        connection.setHostnameVerifier((host, session) -> true);
        try (InputStream in = connection.getInputStream()) {
            while (in.read() >= 0) {
                // Read to the end, so that Java keeps the connection.
            }
        }
    }

    /**
     * A key directory that reaches its limit at the same time as a card that
     * stalls is ended then too, and the timer has nothing to wait for. A
     * connection that the site keeps to the same server stays open.
     */
    @Test
    public void stalledCardDoesNotDelayAKeyDirectory() throws Exception {
        ClientRequests cards = new ClientRequests(threads, 1);
        ClientRequests directories = new ClientRequests(threads, 1);
        String kept = server.url("localhost", "/good");
        read(kept);
        assertEquals(1, server.connections.get());
        Future<AgentCard> card = threads.submit(() ->
            fetcher(new Client(Proxy.NO_PROXY), cards).fetchCard(
                server.url("cards.test", StallingTlsServer.NO_BODY),
                DirectoryFetcher.Deadline.in(LIMIT)));
        server.await(StallingTlsServer.NO_BODY, 1);
        DirectoryEntry entry =
            fetcher(new Client(Proxy.NO_PROXY), directories).fetch(
                server.url("agent.test", StallingTlsServer.TRICKLE),
                Constants.AGENT_TYPE_JWKS_URI, LIMIT);
        assertNull(entry.getDirectory());
        assertNull(card.get());
        timer.submit(() -> { }).get(1, TimeUnit.SECONDS);
        assertTrue(directories.awaitReturn(1000), "the key directory");
        assertTrue(cards.awaitReturn(1000), "the card");
        read(kept);
        assertEquals(3, server.connections.get());
    }

    /**
     * Fetches that end leave no socket remembered and no thread behind,
     * whether they stalled or not.
     */
    @Test
    public void endedFetchesLeaveNothingBehind() throws Exception {
        int count = 20;
        ClientRequests requests = new ClientRequests(threads, count);
        Client client = new Client(Proxy.NO_PROXY);
        DirectoryFetcher fetcher = fetcher(client, requests);
        assertNotNull(fetcher.fetchCard(server.url("cards.test", "/good"),
            DirectoryFetcher.Deadline.in(LIMIT)));
        assertEquals(0, client.getSocketCount());
        List<Future<AgentCard>> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            cards.add(threads.submit(() -> fetcher.fetchCard(
                server.url("cards.test", StallingTlsServer.NO_BODY),
                DirectoryFetcher.Deadline.in(LIMIT))));
        }
        server.await(StallingTlsServer.NO_BODY, count);
        assertEquals(count, client.getSocketCount());
        for (Future<AgentCard> card : cards) {
            assertNull(card.get());
        }
        assertTrue(requests.awaitReturn(1000));
        // One thread for each fetch, for its client, and for its end.
        assertTrue(threads.getLargestPoolSize() <= 3 * count,
            String.valueOf(threads.getLargestPoolSize()));
        for (int i = 0; i < 2000 && threads.getPoolSize() > 0; i++) {
            Thread.sleep(5);
        }
        assertEquals(0, threads.getPoolSize());
        assertEquals(0, client.getSocketCount());
        assertEquals(0, timer.getQueue().size());
    }

    /** Where no thread can be started to end a fetch, it ends all the same. */
    @Test
    public void fetchEndsWhereNoThreadCanBeStarted() throws Exception {
        ThreadPoolExecutor refusing = new ThreadPoolExecutor(
            0, 10, 100, TimeUnit.MILLISECONDS, new SynchronousQueue<>()) {
            @Override
            public Future<?> submit(Runnable task) {
                throw new RejectedExecutionException();
            }
        };
        try {
            ClientRequests requests = new ClientRequests(refusing, 1);
            assertNull(fetcher(new Client(Proxy.NO_PROXY), requests).fetchCard(
                server.url("cards.test", StallingTlsServer.NO_BODY),
                DirectoryFetcher.Deadline.in(LIMIT)));
            timer.submit(() -> { }).get(1, TimeUnit.SECONDS);
            assertTrue(requests.awaitReturn(1000));
        } finally {
            refusing.shutdownNow();
        }
    }
}
