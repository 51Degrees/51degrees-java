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
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Each registry of agent cards, and each card, is kept for an hour. The time is
 * one that the test moves. A test holds back an answer with a latch, so what a
 * request gets meanwhile doesn't depend on how fast the machine is.
 */
public class RegistryHourTests {

    private static final String REGISTRY = "https://registry.test/list";
    private static final String SECOND = "https://second.test/list";
    private static final String CARD = "https://card.test/card";
    private static final String OTHER_CARD = "https://other.test/card";
    private static final String OTHER_KEYS = "https://other.test/keys";
    private static final String AGENT = "https://agent.test";
    private static final String KEYS =
        AGENT + "/.well-known/http-message-signatures-directory";

    private final FakeHttpClient http = new FakeHttpClient();
    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - 1000);
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private final List<String> debug = new CopyOnWriteArrayList<>();
    private final List<CountDownLatch> holds = new ArrayList<>();
    private final ExecutorService requests = Executors.newCachedThreadPool();
    /** The address whose read throws an Error, or null. */
    private String failing;
    private AgentSignatureElement element;
    private Pipeline pipeline;

    @AfterEach
    public void close() throws Exception {
        for (CountDownLatch hold : holds) {
            hold.countDown();
        }
        http.release();
        requests.shutdownNow();
        if (pipeline != null) {
            pipeline.close();
        }
    }

    /** Start an element that reads the registries. */
    private void start(String... registries) throws Exception {
        start(30000, registries);
    }

    private void start(long cardTimeout, String... registries)
        throws Exception {
        http.add(KEYS, new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE,
            FetchAndCacheTests.DIRECTORY_JSON));
        AgentSignatureElementBuilder builder =
            new AgentSignatureElementBuilder(
                FetchAndCacheTests.loggers(warnings, debug))
                .setHttpClient(http)
                .setHostResolver(http::resolve)
                .setClock(() -> Instant.ofEpochSecond(1735689700L))
                .setNanoTime(nanos::get)
                .setAllowInlineDirectory(true)
                .setWaitBudget(30000)
                .setFetchTimeout(30000)
                .setFetchTimeoutOf(
                    url -> {
                        if (url.equals(failing)) {
                            throw new AssertionError("no timeout");
                        }
                        return url.equals(CARD) ? cardTimeout : 30000;
                    });
        for (String registry : registries) {
            builder.setRegistry(registry);
        }
        element = builder.build();
        pipeline = new PipelineBuilder(LoggerFactory.getILoggerFactory())
            .addFlowElement(element)
            .setAutoCloseElements(true)
            .build();
    }

    private static FakeHttpClient.Answer list(String... cards) {
        return new FakeHttpClient.Answer(
            200, "text/plain", String.join("\n", cards));
    }

    private static FakeHttpClient.Answer card(String url, String keys) {
        return card(url, keys, url);
    }

    private static FakeHttpClient.Answer card(
        String url, String keys, String name) {
        return new FakeHttpClient.Answer(
            200,
            Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + url + "\",\"client_name\":\"" + name +
                "\",\"jwks_uri\":\"" + keys + "\"}");
    }

    private static FakeHttpClient.Answer missing() {
        return new FakeHttpClient.Answer(404, "text/plain", "");
    }

    /** Serve an answer that comes once the latch given back is released. */
    private CountDownLatch hold(String url, FakeHttpClient.Answer answer) {
        CountDownLatch hold = new CountDownLatch(1);
        holds.add(hold);
        http.add(url, answer.after(hold));
        return hold;
    }

    private void advance(long minutes) {
        nanos.addAndGet(TimeUnit.MINUTES.toNanos(minutes));
    }

    private void assertFetched(String url, int times) {
        assertEquals(times, http.getRequestCount(url), url);
    }

    private void awaitFetch(String url, int times) throws Exception {
        for (int i = 0; i < 6000 && http.getRequestCount(url) < times; i++) {
            Thread.sleep(5);
        }
        assertFetched(url, times);
    }

    private void awaitRead() throws Exception {
        for (int i = 0; i < 6000 && element.getRegistries().isReading(); i++) {
            Thread.sleep(5);
        }
        assertFalse(element.getRegistries().isReading());
    }

    /** Check a signature of the agent, and give the name of its card. */
    private String sign() throws Exception {
        return sign(AGENT, null, Constants.STATUS_VERIFIED);
    }

    private String sign(String agent, String type, String status)
        throws Exception {
        return sign(new RequestSigner.Options(), agent, type, status);
    }

    private String sign(
        RequestSigner.Options options, String agent, String type, String status)
        throws Exception {
        options.signatureAgent = agent;
        options.agentMemberParameters = type == null ? "" : ";type=" + type;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
            IAgentSignatureData result = data.get(IAgentSignatureData.class);
            assertEquals(status, result.getAgentSignature().getValue(),
                String.valueOf(result.getAgentSignatureReason().getValue()));
            return result.getAgentSignatureName().hasValue() ?
                result.getAgentSignatureName().getValue() : null;
        }
    }

    /** Wait until as many requests as given wait for a card. */
    private static void awaitWaiting(int count) throws Exception {
        for (int i = 0; i < 6000 && waiting() < count; i++) {
            Thread.sleep(5);
        }
        assertEquals(count, waiting());
    }

    private static int waiting() {
        int waiting = 0;
        for (StackTraceElement[] stack :
            Thread.getAllStackTraces().values()) {
            boolean waits = false;
            for (StackTraceElement frame : stack) {
                waits = waits || (frame.getMethodName().equals("find") &&
                    frame.getClassName().equals(RegistrySet.class.getName()));
            }
            waiting += waits ? 1 : 0;
        }
        return waiting;
    }

    /**
     * The first read, where the fetch of the card ends one minute after that
     * of the registry. The card is so in its hour as the registry is read
     * again.
     */
    private void firstReadWithALaterCard() throws Exception {
        CountDownLatch hold = hold(CARD, card(CARD, KEYS));
        element.readRegistries();
        awaitFetch(CARD, 1);
        advance(1);
        hold.countDown();
        awaitRead();
        http.add(CARD, card(CARD, KEYS));
        assertEquals(CARD, sign());
    }

    /**
     * A registry and its cards are read again after an hour, and only as a
     * signature arrives.
     */
    @Test
    public void registryIsReadAgainAfterAnHour() throws Exception {
        http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
        start(REGISTRY);
        advance(180);
        assertFetched(REGISTRY, 0);
        assertEquals(CARD, sign());
        awaitRead();
        assertFetched(REGISTRY, 1);

        advance(59);
        assertEquals(CARD, sign());
        assertFetched(REGISTRY, 1);

        advance(1);
        assertEquals(CARD, sign());
        awaitRead();
        assertFetched(REGISTRY, 2);
        assertFetched(CARD, 2);

        advance(180);
        assertFetched(REGISTRY, 2);
    }

    /**
     * A signature asks for the read where it names a key address that a card
     * could match, whatever is then found out about it. No other does.
     */
    @Test
    public void onlyASignatureACardCouldMatchStartsTheRead() throws Exception {
        String cimdCard = AGENT + "/card.json";
        String cimdKeys = AGENT + "/keys.json";
        http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
        http.add(cimdCard, card(cimdCard, cimdKeys));
        http.add(cimdKeys, new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE, FetchAndCacheTests.DIRECTORY_JSON));
        String inline = "data:" + Constants.DIRECTORY_MEDIA_TYPE + ";base64," +
            java.util.Base64.getEncoder().encodeToString(
                FetchAndCacheTests.DIRECTORY_JSON.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
        String verified = Constants.STATUS_VERIFIED;
        // The agent, its type, its status, and whether the registry is read.
        Object[][] cases = {
            {AGENT, null, verified, true},
            {cimdKeys, "jwks_uri", verified, true},
            {"https://gone.test", null, Constants.STATUS_UNVERIFIED, true},
            {cimdCard, "cimd", verified, false},
            {inline, null, verified, false},
        };
        for (Object[] row : cases) {
            start(REGISTRY);
            int before = http.getRequestCount(REGISTRY);
            sign((String) row[0], (String) row[1], (String) row[2]);
            awaitRead();
            assertEquals((Boolean) row[3] ? 1 : 0,
                http.getRequestCount(REGISTRY) - before,
                String.valueOf(row[0]));
            pipeline.close();
        }

        start(REGISTRY);
        int before = http.getRequestCount(REGISTRY);
        RequestSigner.Options expired = new RequestSigner.Options();
        expired.expires = expired.created + 1;
        sign(expired, AGENT, null, Constants.STATUS_INVALID);
        assertFalse(element.getRegistries().isReading());
        assertFetched(REGISTRY, before);
    }

    /**
     * The card of a cimd member is kept with its keys for the cache lifetime,
     * although a registry lists it too.
     */
    @Test
    public void cardOfACimdMemberIsNotReadAgainAfterAnHour() throws Exception {
        String card = AGENT + "/card.json";
        String keys = AGENT + "/keys.json";
        http.add(REGISTRY, list(card)).add(card, card(card, keys));
        http.add(keys, new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE, FetchAndCacheTests.DIRECTORY_JSON));
        start(REGISTRY);
        for (int i = 0; i < 2; i++) {
            assertEquals(card, sign(card, "cimd", Constants.STATUS_VERIFIED));
            assertFetched(card, 1);
            assertFetched(REGISTRY, 0);
            advance(60);
        }
    }

    /** However many signatures arrive at once, a registry has one read. */
    @Test
    public void tenSignaturesAtOnceStartOneRead() throws Exception {
        http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
        start(REGISTRY);
        sign();
        awaitRead();
        advance(60);
        CountDownLatch hold = hold(REGISTRY, list(CARD));
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            results.add(requests.submit(() -> sign()));
        }
        awaitWaiting(10);
        hold.countDown();
        for (Future<String> result : results) {
            assertEquals(CARD, result.get(30, TimeUnit.SECONDS));
        }
        awaitRead();
        assertFetched(REGISTRY, 2);
        assertFetched(CARD, 2);
    }

    /** Each registry has an hour of its own. */
    @Test
    public void onlyTheRegistryWhoseHourIsOverIsReadAgain() throws Exception {
        http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
        http.add(OTHER_CARD, card(OTHER_CARD, OTHER_KEYS));
        CountDownLatch hold = hold(SECOND, list(OTHER_CARD));
        start(REGISTRY, SECOND);
        sign();
        awaitFetch(SECOND, 1);
        advance(30);
        hold.countDown();
        awaitRead();
        advance(30);
        sign();
        awaitRead();
        assertFetched(REGISTRY, 2);
        assertFetched(SECOND, 1);
    }

    /**
     * While a registry is read again, the card of the read before is used in
     * its hour, and then the new one as soon as it is there.
     */
    @Test
    public void cardOfTheReadBeforeIsUsedUntilTheNewOneIsThere()
        throws Exception {
        http.add(REGISTRY, list(CARD));
        start(REGISTRY);
        firstReadWithALaterCard();
        advance(59);
        http.add(REGISTRY, list(CARD, OTHER_CARD));
        CountDownLatch first = hold(CARD, card(CARD, KEYS, "New name"));
        hold(OTHER_CARD, card(OTHER_CARD, OTHER_KEYS));
        assertEquals(CARD, sign());
        awaitFetch(CARD, 2);
        assertEquals(CARD, sign());
        first.countDown();
        awaitFetch(OTHER_CARD, 1);
        assertEquals("New name", sign());
        assertTrue(element.getRegistries().isReading());
        assertFetched(REGISTRY, 2);
    }

    /**
     * A card whose hour is over is not used while the registry is read again.
     * The request waits for the new one.
     */
    @Test
    public void requestWaitsWhereTheHourOfTheCardIsOver() throws Exception {
        http.add(REGISTRY, list(CARD));
        start(REGISTRY);
        firstReadWithALaterCard();
        for (int i = 0; i < 3; i++) {
            advance(120);
            CountDownLatch hold = hold(CARD, card(CARD, KEYS, "Name " + i));
            Future<String> result = requests.submit(() -> sign());
            awaitWaiting(1);
            hold.countDown();
            assertEquals("Name " + i, result.get(30, TimeUnit.SECONDS));
            awaitRead();
        }
        assertFetched(REGISTRY, 4);
    }

    /**
     * Of two cards of one registry with the same keys, the later one is used
     * while it is the only one there, and the first one listed once that was
     * read.
     */
    @Test
    public void firstListedCardStandsOnceItWasRead() throws Exception {
        http.add(REGISTRY, list(OTHER_CARD, CARD));
        start(REGISTRY);
        firstReadWithALaterCard();
        advance(59);
        CountDownLatch hold = hold(OTHER_CARD, card(OTHER_CARD, KEYS));
        assertEquals(CARD, sign());
        hold.countDown();
        awaitRead();
        assertEquals(OTHER_CARD, sign());
    }

    /**
     * Where more than one registry has a card for the keys, the first
     * registry's is used, unless only a later one has it in its hour.
     */
    @Test
    public void cardOfTheFirstRegistryThatHasOneIsUsed() throws Exception {
        http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
        http.add(OTHER_CARD, card(OTHER_CARD, KEYS));
        CountDownLatch second = hold(SECOND, list(OTHER_CARD));
        start(REGISTRY, SECOND);
        sign();
        awaitFetch(SECOND, 1);
        advance(30);
        second.countDown();
        awaitRead();
        assertEquals(CARD, sign());

        advance(30);
        CountDownLatch first = hold(REGISTRY, list(CARD));
        assertEquals(OTHER_CARD, sign());
        awaitFetch(REGISTRY, 2);
        first.countDown();
        awaitRead();
        assertEquals(CARD, sign());
    }

    /**
     * Two registries are read at once, so in the first read the card of the
     * second is used until the first has one.
     */
    @Test
    public void cardOfALaterRegistryIsUsedUntilAnEarlierHasOne()
        throws Exception {
        CountDownLatch first = hold(REGISTRY, list(CARD));
        http.add(CARD, card(CARD, KEYS));
        http.add(SECOND, list(OTHER_CARD));
        http.add(OTHER_CARD, card(OTHER_CARD, KEYS));
        start(REGISTRY, SECOND);
        assertEquals(OTHER_CARD, sign());
        first.countDown();
        awaitRead();
        assertEquals(CARD, sign());
    }

    /**
     * A read that takes more than an hour goes on to the last card, and no
     * second one starts beside it. Each card has a value only in its own hour.
     */
    @Test
    public void readOfMoreThanAnHourGoesOn() throws Exception {
        http.add(REGISTRY, list(CARD, OTHER_CARD));
        http.add(CARD, card(CARD, KEYS));
        CountDownLatch slow = hold(OTHER_CARD, card(OTHER_CARD, OTHER_KEYS));
        start(REGISTRY);
        assertEquals(CARD, sign());
        awaitFetch(OTHER_CARD, 1);
        advance(59);
        assertEquals(CARD, sign());
        advance(1);
        assertNull(element.getRegistries().find(
            KEYS, System.nanoTime(), () -> false));
        element.readRegistries();
        assertFetched(REGISTRY, 1);
        slow.countDown();
        awaitRead();
        assertEquals(OTHER_CARD, element.getRegistries().find(
            OTHER_KEYS, System.nanoTime(), () -> false).getClientId());
        assertFetched(REGISTRY, 1);
        assertEquals(CARD, sign());
        awaitRead();
        assertFetched(REGISTRY, 2);
    }

    /**
     * What the second read does not give is used until that read ends, and
     * then no more. It is tried again only as the registry is read again.
     */
    @Test
    public void cardTheSecondReadDoesNotGiveIsUsedUntilItEnds()
        throws Exception {
        // No longer listed, the card not there, and the registry not there.
        for (int round = 0; round < 3; round++) {
            http.add(REGISTRY, list(CARD));
            http.add(OTHER_CARD, card(OTHER_CARD, OTHER_KEYS));
            int registryBefore = http.getRequestCount(REGISTRY);
            int otherBefore = http.getRequestCount(OTHER_CARD);
            start(REGISTRY);
            CountDownLatch card = hold(CARD, card(CARD, KEYS));
            int cardBefore = http.getRequestCount(CARD);
            element.readRegistries();
            awaitFetch(CARD, cardBefore + 1);
            advance(1);
            card.countDown();
            awaitRead();
            http.add(CARD, round == 1 ? missing() : card(CARD, KEYS));
            advance(59);
            CountDownLatch again = hold(REGISTRY, round == 0 ?
                list(OTHER_CARD) : round == 1 ?
                list(CARD, OTHER_CARD) : missing());
            CountDownLatch last =
                hold(OTHER_CARD, card(OTHER_CARD, OTHER_KEYS));
            assertEquals(CARD, sign());
            awaitFetch(REGISTRY, registryBefore + 2);
            again.countDown();
            if (round < 2) {
                awaitFetch(OTHER_CARD, otherBefore + 1);
                assertEquals(CARD, sign());
            }
            last.countDown();
            awaitRead();
            assertNull(sign(), String.valueOf(round));
            int cards = http.getRequestCount(CARD);
            advance(59);
            assertNull(sign(), String.valueOf(round));
            assertFetched(REGISTRY, registryBefore + 2);
            assertFetched(CARD, cards);
            http.add(REGISTRY, list(CARD)).add(CARD, card(CARD, KEYS));
            advance(1);
            assertEquals(CARD, sign());
            pipeline.close();
        }
    }

    /**
     * Where the client has not returned from the fetch that ended a read, the
     * next read makes no fetch and says why, so the client never has more than
     * one from a registry. The registry is then tried again after another
     * hour.
     */
    @Test
    public void nextReadMakesNoFetchWhereTheClientHasNotReturned()
        throws Exception {
        http.add(REGISTRY, list(CARD, OTHER_CARD));
        http.stick(CARD, false);
        start(500, REGISTRY);
        for (int i = 0; i < 3; i++) {
            element.readRegistries();
            awaitRead();
            assertFetched(REGISTRY, 1);
            assertEquals(i, FetchAndCacheTests.containing(warnings,
                "The agent card registry at '" + REGISTRY + "' could not be " +
                    "read because an earlier fetch was still running.").size(),
                String.valueOf(warnings));
            advance(59);
            element.readRegistries();
            assertFalse(element.getRegistries().isReading());
            advance(1);
        }
    }

    /**
     * Where two registries are being read, a request waits in the first fetch
     * timeout of the read that started last, whichever of the two that is.
     */
    @Test
    public void requestWaitsInTheFirstFetchTimeoutOfTheNewestRead() {
        RegistrySet set = new RegistrySet(nanos::get, 60000);
        RegistrySet.Registry first = new RegistrySet.Registry(REGISTRY, null);
        set.add(first);
        assertEndsAfterStart(set);
        set.add(new RegistrySet.Registry(SECOND, null));
        assertEndsAfterStart(set);
        set.end(first);
        advance(60);
        assertEndsAfterStart(set);
    }

    private static void assertEndsAfterStart(RegistrySet set) {
        long limit = TimeUnit.MINUTES.toNanos(1);
        long before = System.nanoTime();
        set.startDue(registry -> { });
        long after = System.nanoTime();
        long end = after + set.longestWait(after);
        assertTrue(end - (before + limit) >= 0, "it ended too early");
        assertTrue(end - (after + limit) <= 0, "it ended too late");
    }

    /** A read that could not start is tried again by the next signature. */
    @Test
    public void readThatCouldNotStartIsTriedAgain() {
        RegistrySet set = new RegistrySet(nanos::get, 60000);
        set.add(new RegistrySet.Registry(REGISTRY, null));
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalStateException.class, () -> set.startDue(registry -> {
                throw new IllegalStateException("no thread");
            }));
        assertFalse(set.isReading());
        List<String> started = new ArrayList<>();
        set.startDue(registry -> started.add(registry.url));
        assertEquals(java.util.Collections.singletonList(REGISTRY), started);
    }

    /** A read whose reader throws ends as any other does. */
    @Test
    public void readWhoseReaderThrowsEnds() throws Exception {
        http.add(REGISTRY, list(CARD));
        failing = SECOND;
        start(REGISTRY, SECOND);
        element.readRegistries();
        awaitRead();
        assertFetched(REGISTRY, 1);
        assertFetched(SECOND, 0);
    }
}
