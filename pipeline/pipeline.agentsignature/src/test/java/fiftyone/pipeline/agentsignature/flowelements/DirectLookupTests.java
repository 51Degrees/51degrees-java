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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLoggerFactory;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests for the lookup of a host name with the computer's DNS servers.
 */
public class DirectLookupTests {

    private static final int A = 1;
    private static final int AAAA = 28;
    private static final int CNAME = 5;
    private static final byte[] IPV4 = {(byte) 192, 0, 2, 1};
    private static final byte[] IPV6 = {
        0x20, 1, 0x0D, (byte) 0xB8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1};

    private static List<String> resolve(
        String host, long millis, InetSocketAddress... servers)
        throws IOException {
        List<String> found = new ArrayList<>();
        for (InetAddress address : new DirectLookup(
            () -> Arrays.asList(servers)).resolve(
                host, DirectoryFetcher.Deadline.in(millis))) {
            found.add(address.getHostAddress());
        }
        return found;
    }

    private static String failure(
        String host, long millis, InetSocketAddress... servers)
        throws IOException {
        try {
            fail("found " + resolve(host, millis, servers));
            return null;
        } catch (DirectoryFetcher.NotStartedException e) {
            return e.getMessage();
        }
    }

    private static List<String> text(byte[]... addresses) throws IOException {
        List<String> all = new ArrayList<>();
        for (byte[] address : addresses) {
            all.add(InetAddress.getByAddress(address).getHostAddress());
        }
        return all;
    }

    @Test
    public void addressesOfBothFamiliesAreGivenIPv4First() throws Exception {
        try (TestDnsServer dns = new TestDnsServer((name, type, query) -> {
            assertEquals("agent.example.com", name);
            return TestDnsServer.answer(query, 0, TestDnsServer.record(
                type, type == A ? IPV4 : IPV6));
        })) {
            assertEquals(text(IPV4, IPV6),
                resolve("Agent.Example.com.", 60000, dns.getAddress()));
        }
    }

    @Test
    public void nameWithOneFamilyIsFound() throws Exception {
        try (TestDnsServer dns = new TestDnsServer((name, type, query) ->
            type == A ? TestDnsServer.answer(query, 0) :
                TestDnsServer.answer(
                    query, 0, TestDnsServer.record(AAAA, IPV6)))) {
            assertEquals(text(IPV6),
                resolve("agent.example.com", 60000, dns.getAddress()));
        }
    }

    @Test
    public void familyThatGetsNoAnswerIsLeftOut() throws Exception {
        try (TestDnsServer dns = new TestDnsServer((name, type, query) ->
            type == A ? TestDnsServer.answer(
                query, 0, TestDnsServer.record(A, IPV4)) : null)) {
            assertEquals(text(IPV4),
                resolve("agent.example.com", 60000, dns.getAddress()));
        }
    }

    @Test
    public void aliasIsFollowedAndOtherNamesAreNot() throws Exception {
        byte[] alias = DirectLookup.encode("keys.example.net");
        byte[] other = DirectLookup.encode("other.example.net");
        try (TestDnsServer dns = new TestDnsServer((name, type, query) ->
            type == A ? TestDnsServer.answer(query, 0,
                TestDnsServer.record(CNAME, alias),
                TestDnsServer.record(other, A, new byte[]{10, 0, 0, 1}),
                TestDnsServer.record(alias, A, IPV4)) :
                TestDnsServer.answer(query, 0))) {
            assertEquals(text(IPV4),
                resolve("agent.example.com", 60000, dns.getAddress()));
        }
    }

    @Test
    public void missingNameHasNoAddress() throws Exception {
        try (TestDnsServer dns = new TestDnsServer(
            (name, type, query) -> TestDnsServer.answer(query, 3))) {
            assertEquals("the host name has no address in DNS",
                failure("agent.example.com", 60000, dns.getAddress()));
            assertEquals(2, dns.asked.get());
        }
    }

    @Test
    public void nextServerIsAskedAfterAnErrorAndAfterNoAnswer()
        throws Exception {
        try (TestDnsServer silent = new TestDnsServer(
                (name, type, query) -> null);
            TestDnsServer error = new TestDnsServer(
                (name, type, query) -> TestDnsServer.answer(query, 2));
            TestDnsServer good = new TestDnsServer((name, type, query) ->
                TestDnsServer.answer(query, 0, TestDnsServer.record(
                    type, type == A ? IPV4 : IPV6)))) {
            assertEquals(text(IPV4, IPV6),
                resolve("agent.example.com", 60000, silent.getAddress(),
                    error.getAddress(), good.getAddress()));
            assertEquals(2, silent.asked.get());
            assertEquals(2, error.asked.get());
        }
    }

    @Test
    public void serverIsAskedAgainOnceAfterAnError() throws Exception {
        for (int flags : new int[]{2, 5}) {
            try (TestDnsServer dns = new TestDnsServer(
                    (name, type, query) -> TestDnsServer.answer(query, flags));
                TestDnsServer cutShort = new TestDnsServer(
                    (name, type, query) -> {
                        byte[] sent = TestDnsServer.answer(query, 0);
                        sent[2] |= 2;
                        return sent;
                    })) {
                assertEquals("the computer's DNS servers gave an error",
                    failure("agent.example.com", 60000,
                        dns.getAddress(), cutShort.getAddress()));
                assertEquals(4, dns.asked.get());
                assertEquals(4, cutShort.asked.get());
            }
        }
    }

    @Test
    public void answerToAnotherQuestionIsNotRead() throws Exception {
        try (TestDnsServer dns = new TestDnsServer((name, type, query) -> {
            byte[] record = TestDnsServer.record(
                type, type == A ? IPV4 : IPV6);
            byte[] sent = TestDnsServer.answer(query, 0, record);
            // Another id, and then another name.
            sent[type == A ? 0 : 13] ^= 1;
            return sent;
        })) {
            assertEquals(
                "the host name lookup took longer than the time limit",
                failure("agent.example.com", 200, dns.getAddress()));
        }
    }

    @Test
    public void damagedAnswersAreNotRead() throws Exception {
        Random random = new Random(51);
        byte[] good = {0};
        try (TestDnsServer dns = new TestDnsServer((name, type, query) -> {
            byte[] sent = TestDnsServer.answer(query, 0,
                TestDnsServer.record(CNAME, new byte[]{(byte) 0xC0, 12}),
                TestDnsServer.record(type, type == A ? IPV4 : IPV6));
            if (good[0] != 0) {
                return sent;
            }
            for (int i = 0; i < 4; i++) {
                int at = query.length + random.nextInt(
                    sent.length - query.length);
                sent[at] = (byte) random.nextInt(256);
            }
            return Arrays.copyOf(sent, query.length + random.nextInt(
                sent.length - query.length + 1));
        })) {
            for (int i = 0; i < 300; i++) {
                try {
                    resolve("agent.example.com", 20, dns.getAddress());
                } catch (DirectoryFetcher.NotStartedException e) {
                    // No address could be read from it.
                }
            }
            good[0] = 1;
            assertEquals(text(IPV4, IPV6),
                resolve("agent.example.com", 60000, dns.getAddress()));
        }
    }

    @Test
    public void lookupEndsWithItsFetch() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        try (TestDnsServer dns = new TestDnsServer((name, type, query) -> {
            asked.countDown();
            return null;
        })) {
            DirectoryFetcher.Deadline deadline =
                DirectoryFetcher.Deadline.in(600000);
            Thread end = new Thread(() -> {
                try {
                    asked.await();
                } catch (InterruptedException e) {
                    // It ends now.
                }
                deadline.end();
            });
            end.start();
            try {
                new DirectLookup(() -> Collections.singletonList(
                    dns.getAddress())).resolve("agent.example.com", deadline);
                fail();
            } catch (DirectoryFetcher.NotStartedException e) {
                assertEquals(DirectoryFetcher.PLACE_TAKEN, e.getMessage());
            }
            end.join();
        }
    }

    @Test
    public void nameThatDnsCannotHoldIsNotAskedFor() throws Exception {
        String label = String.join("", Collections.nCopies(64, "a"));
        for (String name : new String[]{
            "localhost", "", ".", "a..example.com", label + ".com"}) {
            assertNull(DirectLookup.encode(name), name);
        }
        assertArrayEquals(new byte[]{1, 'a', 2, 'd', 'e', 0},
            DirectLookup.encode("A.de."));
        assertEquals("the host name has no address in DNS",
            failure("localhost", 60000));
        assertEquals("the host name has no address in DNS",
            failure("agent.example.com", 60000));
    }

    @Test
    public void serverIsReadFromItsAddress() {
        assertEquals(new InetSocketAddress("192.0.2.1", 53),
            DirectLookup.server("dns://192.0.2.1"));
        assertEquals(new InetSocketAddress("2001:db8::1", 5353),
            DirectLookup.server("dns://[2001:db8::1]:5353"));
        assertNull(DirectLookup.server("dns:"));
        assertNull(DirectLookup.server("dns://0.0.0.0"));
        assertNull(DirectLookup.server("dns://name.example.com"));
        for (InetSocketAddress server : DirectLookup.platformServers()) {
            assertFalse(server.isUnresolved());
            assertTrue(server.getPort() > 0);
        }
    }

    /**
     * An agent is verified with its name asked for from the DNS servers, and
     * looked up once.
     */
    @Test
    public void agentIsVerifiedByADirectLookup(@TempDir File folder)
        throws Exception {
        CountDownLatch until = new CountDownLatch(1);
        CountDownLatch taken = new CountDownLatch(1);
        SSLSocketFactory before =
            HttpsURLConnection.getDefaultSSLSocketFactory();
        try (TestDnsServer dns = new TestDnsServer((name, type, query) ->
                type == A && name.equals("agent.test") ?
                    TestDnsServer.answer(query, 0, TestDnsServer.record(
                        A, new byte[]{127, 0, 0, 1})) :
                    TestDnsServer.answer(query, 3));
            StallingTlsServer server = new StallingTlsServer(folder, 0);
            Pipeline pipeline = new PipelineBuilder(new NOPLoggerFactory())
                .addFlowElement(new AgentSignatureElementBuilder(
                    new NOPLoggerFactory())
                    .setWaitBudget(60000).setFetchTimeout(60000)
                    .setMaximumLookups(1)
                    .setAddressRule(address -> true)
                    .setHostResolver(host -> {
                        taken.countDown();
                        try {
                            until.await();
                        } catch (InterruptedException e) {
                            // It ends now.
                        }
                        throw new java.net.UnknownHostException(host);
                    })
                    .setDnsServers(Collections.singletonList(
                        dns.getAddress()))
                    .build())
                .setAutoCloseElements(true).build()) {
            HttpsURLConnection.setDefaultSSLSocketFactory(server.trusting());
            server.add("/keys", Constants.JSON_MEDIA_TYPE,
                FetchAndCacheTests.DIRECTORY_JSON);
            Thread first = new Thread(() -> {
                try {
                    status(pipeline, "https://first.test/keys");
                } catch (Exception e) {
                    // Only its lookup matters.
                }
            });
            first.start();
            taken.await();
            assertEquals(Constants.STATUS_VERIFIED,
                status(pipeline, server.url("agent.test", "/keys")));
            assertEquals(2, dns.asked.get());
            // Java's own connection doesn't ask for this.
            assertTrue(server.lastHead.contains(
                "\r\nConnection: close\r\n"), server.lastHead);
            // DNS has no address for this name.
            assertEquals(Constants.STATUS_UNVERIFIED,
                status(pipeline, server.url("other.test", "/keys")));
            assertEquals(1, server.getRequestCount("/keys"));
            until.countDown();
            first.join();
        } finally {
            until.countDown();
            HttpsURLConnection.setDefaultSSLSocketFactory(before);
        }
    }

    private static String status(Pipeline pipeline, String url)
        throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = url;
        options.agentMemberParameters =
            ";type=" + Constants.AGENT_TYPE_JWKS_URI;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
            return data.get(IAgentSignatureData.class)
                .getAgentSignature().getValue();
        }
    }
}
