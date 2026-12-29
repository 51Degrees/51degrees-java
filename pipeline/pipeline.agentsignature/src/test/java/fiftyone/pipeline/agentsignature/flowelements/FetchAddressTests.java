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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.net.ServerSocket;
import java.net.Socket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The addresses a key directory is fetched from. A fetch connects only to
 * an address the IANA IPv4 and IPv6 Special-Purpose Address Registries do
 * not mark as not globally reachable, and never to a multicast or IPv6
 * site-local address. An IPv6 address that carries an IPv4 address must pass for that IPv4
 * address too. The rule applies to an address written in the URI and to
 * each address a name gives. A request whose directory may not be fetched
 * reports Unverified with reason DirectoryUnavailable, no request is made,
 * and the fetch gives the reason 'the address may not be fetched'.
 * @see <a href="https://www.iana.org/assignments/iana-ipv4-special-registry/">IPv4 Special-Purpose Address Registry</a>
 * @see <a href="https://www.iana.org/assignments/iana-ipv6-special-registry/">IPv6 Special-Purpose Address Registry</a>
 */
public class FetchAddressTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final Instant NOW = Instant.ofEpochSecond(1735689700L);

    private static final String DIRECTORY_JSON =
        "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}";

    private static final String REFUSED = "the address may not be fetched";

    private final FakeHttpClient http = new FakeHttpClient();
    private final List<AutoCloseable> closeables = new ArrayList<>();

    @AfterEach
    public void close() throws Exception {
        for (AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private Pipeline pipeline(AgentSignatureElementBuilder builder)
        throws Exception {
        Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(builder.build())
            .setAutoCloseElements(true)
            .build();
        closeables.add(pipeline);
        return pipeline;
    }

    private IAgentSignatureData process(Pipeline pipeline, String agent)
        throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = agent;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        // The test reads the result after this returns, so the Flow Data
        // is closed after the test, or here where processing fails.
        FlowData data = pipeline.createFlowData();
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

    /**
     * Serve a directory at the origin and check that the element neither
     * fetches it nor verifies against it, and that the fetch gives the
     * reason for an address that may not be fetched.
     */
    private void assertRefused(String origin) throws Exception {
        String url = origin + Constants.DIRECTORY_PATH;
        http.add(url, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, DIRECTORY_JSON));
        IAgentSignatureData result = process(pipeline(
            new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(http)
                .setClock(() -> NOW)
                .setWaitBudget(5000)), origin);
        assertEquals(Constants.STATUS_UNVERIFIED,
            result.getAgentSignature().getValue(), origin);
        assertEquals(Constants.REASON_DIRECTORY_UNAVAILABLE,
            result.getAgentSignatureReason().getValue(), origin);
        DirectoryEntry entry = new DirectoryFetcher(
            http,
            LoggerFactory.getLogger(FetchAddressTests.class),
            System::nanoTime,
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            null).fetch(url, Constants.AGENT_TYPE_DIRECTORY, 5000);
        assertEquals(false, entry.isSuccess(), origin);
        assertEquals(REFUSED, entry.getFailureReason(), origin);
        assertEquals(0, http.getRequestCount(), origin);
    }

    private void assertAllowed(String origin) throws Exception {
        http.add(origin + Constants.DIRECTORY_PATH, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, DIRECTORY_JSON));
        IAgentSignatureData result = process(pipeline(
            new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(http)
                .setClock(() -> NOW)
                .setWaitBudget(5000)), origin);
        assertEquals(Constants.STATUS_VERIFIED,
            result.getAgentSignature().getValue(), origin);
        assertEquals(1, http.getRequestCount(), origin);
    }

    // IPv4 addresses written in the URI.

    @Test
    public void thisNetworkIsNotFetched() throws Exception {
        assertRefused("https://0.1.2.3");
    }

    @Test
    public void benchmarkingRangeIsNotFetched() throws Exception {
        assertRefused("https://198.18.0.1");
        assertRefused("https://198.19.255.254");
    }

    @Test
    public void ipv4MulticastIsNotFetched() throws Exception {
        assertRefused("https://224.0.0.1");
        assertRefused("https://239.255.255.250");
    }

    @Test
    public void loopbackIsNotFetched() throws Exception {
        assertRefused("https://127.0.0.1");
    }

    @Test
    public void privateUseIsNotFetched() throws Exception {
        assertRefused("https://10.1.2.3");
        assertRefused("https://172.16.0.1");
        assertRefused("https://192.168.1.1");
    }

    @Test
    public void ipv4LinkLocalIsNotFetched() throws Exception {
        assertRefused("https://169.254.169.254");
    }

    @Test
    public void documentationAndReservedRangesAreNotFetched()
        throws Exception {
        assertRefused("https://192.0.2.1");
        assertRefused("https://198.51.100.1");
        assertRefused("https://203.0.113.1");
        assertRefused("https://192.0.0.1");
        assertRefused("https://240.0.0.1");
        assertRefused("https://255.255.255.255");
    }

    // IPv6 addresses written in the URI.

    @Test
    public void ipv6MulticastIsNotFetched() throws Exception {
        assertRefused("https://[ff02::1]");
        assertRefused("https://[ff0e::1]");
    }

    @Test
    public void ipv6LoopbackIsNotFetched() throws Exception {
        assertRefused("https://[::1]");
    }

    @Test
    public void ipv6LinkLocalIsNotFetched() throws Exception {
        assertRefused("https://[fe80::1]");
    }

    @Test
    public void ipv6SiteLocalIsNotFetched() throws Exception {
        assertRefused("https://[fec0::1]");
    }

    @Test
    public void ipv6SiteLocalAtItsTopIsNotFetched() throws Exception {
        assertRefused("https://[feff::1]");
    }

    @Test
    public void uniqueLocalIsNotFetched() throws Exception {
        assertRefused("https://[fd00::1]");
        assertRefused("https://[fc00::1]");
    }

    @Test
    public void ipv4MappedAddressIsNotFetched() throws Exception {
        assertRefused("https://[::ffff:198.18.0.1]");
        assertRefused("https://[::ffff:10.0.0.1]");
        // The registry marks the whole IPv4-mapped range as not globally
        // reachable, whatever IPv4 address it carries.
        assertRefused("https://[::ffff:8.8.8.8]");
    }

    @Test
    public void ipv4CompatibleAddressIsNotFetched() throws Exception {
        assertRefused("https://[::10.0.0.1]");
        assertRefused("https://[::127.0.0.1]");
    }

    @Test
    public void nat64AddressCarryingAnInternalAddressIsNotFetched()
        throws Exception {
        // 64:ff9b::a00:1 carries 10.0.0.1 and 64:ff9b::7f00:1 carries
        // 127.0.0.1, in the last four bytes.
        assertRefused("https://[64:ff9b::a00:1]");
        assertRefused("https://[64:ff9b::7f00:1]");
        // 64:ff9b:1::/48 is not globally reachable whatever it carries.
        assertRefused("https://[64:ff9b:1:a00:1::]");
    }

    @Test
    public void sixToFourAddressIsNotFetched() throws Exception {
        // 2002:a00:1:: carries 10.0.0.1 in bytes 2 to 5.
        assertRefused("https://[2002:a00:1::1]");
        assertRefused("https://[2002:808:808::1]");
    }

    @Test
    public void ipv6DocumentationAndDiscardRangesAreNotFetched()
        throws Exception {
        assertRefused("https://[2001:db8::1]");
        assertRefused("https://[3fff::1]");
        assertRefused("https://[100::1]");
        assertRefused("https://[2001::1]");
    }

    // Addresses that may be fetched.

    @Test
    public void publicIpv4AddressIsFetched() throws Exception {
        assertAllowed("https://8.8.8.8");
    }

    @Test
    public void nat64AddressCarryingAPublicAddressIsFetched()
        throws Exception {
        assertAllowed("https://[64:ff9b::808:808]");
    }

    @Test
    public void globallyReachableEntryInsideANotReachableBlockIsFetched()
        throws Exception {
        // 192.0.0.0/24 is not globally reachable, and the more specific
        // 192.0.0.9/32 is.
        assertAllowed("https://192.0.0.9");
    }

    // A name that resolves to an internal address.

    @Test
    public void nameThatResolvesToLoopbackIsNotConnectedTo() throws Exception {
        // localhost resolves to a loopback address. The element's own
        // client looks it up with Java's resolver, and the server
        // listening on every local address counts each connection made.
        AtomicInteger accepted = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0)) {
            Thread acceptor = new Thread(() -> {
                while (server.isClosed() == false) {
                    try {
                        Socket socket = server.accept();
                        accepted.incrementAndGet();
                        socket.close();
                    } catch (Exception e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            String origin = "https://localhost:" + server.getLocalPort();
            IAgentSignatureData result = process(pipeline(
                new AgentSignatureElementBuilder(LOGGERS)
                    .setClock(() -> NOW)
                    .setWaitBudget(5000)
                    .setFetchTimeout(3000)), origin);
            assertEquals(Constants.STATUS_UNVERIFIED,
                result.getAgentSignature().getValue());
            assertEquals(Constants.REASON_DIRECTORY_UNAVAILABLE,
                result.getAgentSignatureReason().getValue());
            DirectoryEntry entry = new DirectoryFetcher(
                new fiftyone.pipeline.engines.services.HttpClientDefault(),
                LoggerFactory.getLogger(FetchAddressTests.class),
                System::nanoTime,
                Constants.DEFAULT_MAX_RESPONSE_BYTES,
                null,
                null).fetch(origin + Constants.DIRECTORY_PATH,
                    Constants.AGENT_TYPE_DIRECTORY, 3000);
            assertEquals(REFUSED, entry.getFailureReason());
            assertEquals(0, accepted.get());
        }
    }
}
