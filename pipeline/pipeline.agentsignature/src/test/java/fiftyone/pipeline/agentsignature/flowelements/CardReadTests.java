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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The read of the registries and their cards while requests come, with cards
 * that never answer among those that do.
 */
public class CardReadTests {

    private static final String REGISTRY = "https://registry.test/list";
    private static final String AGENT = "https://signature-agent.test";
    private static final String OTHER_AGENT = "https://other-agent.test";

    private final FakeHttpClient http = new FakeHttpClient();
    private final List<String> warnings = FetchAndCacheTests.messages();
    private final List<String> debug = FetchAndCacheTests.messages();
    private AgentSignatureElement element;
    private Pipeline pipeline;

    @AfterEach
    public void close() throws Exception {
        http.release();
        if (pipeline != null) {
            pipeline.close();
        }
    }

    private AgentSignatureElementBuilder builder() {
        return builder(warnings);
    }

    private AgentSignatureElementBuilder builder(List<String> warnings) {
        for (String agent : new String[]{AGENT, OTHER_AGENT}) {
            http.add(keysOf(agent), new FakeHttpClient.Answer(
                200,
                Constants.DIRECTORY_MEDIA_TYPE,
                FetchAndCacheTests.DIRECTORY_JSON));
        }
        return new AgentSignatureElementBuilder(
            FetchAndCacheTests.loggers(warnings, debug))
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(() -> Instant.ofEpochSecond(1735689700L))
            .setRegistry(REGISTRY)
            .setWaitBudget(30000)
            .setFetchTimeout(30000);
    }

    /**
     * The builder where a fetch in the read of the registries is given up
     * after a short time if its address starts with one text. Every other
     * fetch has far longer than its work takes.
     */
    private AgentSignatureElementBuilder shortFor(String address) {
        return builder().setFetchTimeoutOf(
            url -> url.startsWith(address) ? 500 : 30000);
    }

    private void start(AgentSignatureElementBuilder builder)
        throws Exception {
        element = builder.build();
        pipeline = new PipelineBuilder(LoggerFactory.getILoggerFactory())
            .addFlowElement(element)
            .setAutoCloseElements(true)
            .build();
    }

    private static String keysOf(String agent) {
        return agent + "/.well-known/http-message-signatures-directory";
    }

    /** A registry at an address that lists the cards. */
    private void list(String registry, List<String> cards) {
        http.add(registry, new FakeHttpClient.Answer(
            200, "text/plain", String.join("\n", cards)));
    }

    /** The answer of a card whose name is its address. */
    private static FakeHttpClient.Answer card(String url, String keys) {
        return new FakeHttpClient.Answer(
            200,
            Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + url + "\",\"client_name\":\"" + url +
                "\",\"jwks_uri\":\"" + keys + "\"}");
    }

    /** The addresses of cards that never answer. */
    private List<String> deadCards(int count) {
        List<String> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String url = "https://dead" + i + ".test/card";
            http.add(url, new FakeHttpClient.Answer(200, "text/plain", "")
                .delayedBy(TimeUnit.HOURS.toMillis(1)));
            cards.add(url);
        }
        return cards;
    }

    /**
     * Check a signature of an agent.
     * @return the name of its card, or null
     */
    private String verified(String agent) throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = agent;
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

    private void await(String url) throws InterruptedException {
        for (int i = 0; i < 4000 && http.getRequestCount(url) == 0; i++) {
            Thread.sleep(5);
        }
        assertEquals(1, http.getRequestCount(url), url);
    }

    /**
     * A card is used as soon as it is read, by the request that waits for it
     * and by the ones after, while ten cards that never answer are still to be
     * read.
     */
    @Test
    public void cardIsUsedWhileTheReadGoesOn() throws Exception {
        String slow = "https://slow.test/card";
        String good = "https://good.test/card";
        List<String> cards = new ArrayList<>();
        cards.add(slow);
        cards.add(good);
        List<String> dead = deadCards(10);
        cards.addAll(dead);
        list(REGISTRY, cards);
        // The request waits while this one is read.
        http.add(slow, card(slow, "https://slow.test/keys").delayedBy(200));
        http.add(good, card(good, keysOf(AGENT)));
        start(builder().setWaitBudget(10000));
        for (int i = 0; i < 2; i++) {
            assertEquals(good, verified(AGENT));
        }
        assertEquals(0, http.getRequestCount(dead.get(1)),
            "the read should still go on");
    }

    /**
     * A request waits for a card only in the first fetch timeout of the read,
     * and then takes what has been read.
     */
    @Test
    public void requestAfterTheFirstFetchTimeoutTakesWhatWasRead()
        throws Exception {
        RegistryRead read = new RegistryRead(0);
        read.add(AgentCard.tryParse(
            "{\"client_id\":\"https://good.test/card\"," +
                "\"jwks_uri\":\"https://good.test/keys\"}",
            "https://good.test/card"));
        long started = System.nanoTime();
        long waitEnd = started + TimeUnit.SECONDS.toNanos(10);
        assertNull(read.find("https://other.test/keys", waitEnd, () -> false));
        assertTrue(System.nanoTime() - waitEnd < 0, "the request waited");
        assertNotNull(
            read.find("https://good.test/keys", waitEnd, () -> false));
    }

    /**
     * Of two cards that name the same keys, the first stands, by the order of
     * the registries and their lines, so an agent has the same card while the
     * read goes on and after it. The other has a debug message.
     */
    @Test
    public void firstOfTwoCardsForTheSameKeysStands() throws Exception {
        String second = "https://second.test/list";
        String first = "https://first.test/card";
        String same = "https://same.test/card";
        String later = "https://later.test/card";
        String last = "https://last.test/card";
        list(REGISTRY, java.util.Arrays.asList(first, same));
        list(second, java.util.Arrays.asList(later, last));
        for (String url : new String[]{first, same, later}) {
            http.add(url, card(url, keysOf(AGENT)));
        }
        http.add(last, card(last, keysOf(OTHER_AGENT)));
        start(builder().setRegistry(second));
        assertEquals(first, verified(AGENT));
        // The last card is read after both of the others.
        assertEquals(last, verified(OTHER_AGENT));
        assertEquals(first, verified(AGENT));
        for (String url : new String[]{same, later}) {
            assertEquals(1, FetchAndCacheTests.containing(debug,
                "The agent card at '" + url + "' is ignored, because the " +
                    "agent card at '" + first + "' names the same keys and " +
                    "was read first.").size(), String.valueOf(debug));
        }
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
    }

    /**
     * A card that is listed again, in the same registry or in a later one, is
     * fetched once and counts once, whether or not it could be read.
     */
    @Test
    public void cardThatIsListedTwiceIsFetchedOnce() throws Exception {
        String second = "https://second.test/list";
        String good = "https://good.test/card";
        String bad = "https://bad.test/card";
        String gone = "https://gone.test/card";
        String last = "https://last.test/card";
        list(REGISTRY, java.util.Arrays.asList(good, bad, good, bad));
        list(second, java.util.Arrays.asList(bad, good, gone, last));
        http.add(good, card(good, keysOf(AGENT)));
        http.add(last, card(last, keysOf(OTHER_AGENT)));
        http.addStatus(bad, 404);
        http.addStatus(gone, 404);
        start(builder().setRegistry(second));
        assertEquals(good, verified(AGENT));
        assertEquals(last, verified(OTHER_AGENT));
        awaitWarnings(4);
        for (String url : new String[]{good, bad, gone, last}) {
            assertEquals(1, http.getRequestCount(url), url);
        }
        String[] wanted = {
            "The agent card at '" + bad + "'",
            "1 of the 2 agent cards in the registry at '" + REGISTRY + "'",
            "The agent card at '" + gone + "'",
            "1 of the 2 agent cards in the registry at '" + second + "'",
        };
        for (int i = 0; i < wanted.length; i++) {
            assertTrue(warnings.get(i).contains(wanted[i]),
                String.valueOf(warnings));
        }
        assertEquals(new ArrayList<String>(),
            FetchAndCacheTests.containing(debug, "The agent card at"));
    }

    /**
     * The read ends where the client does not return from a fetch, so a
     * registry with more cards like that than there are places for fetches
     * leaves every place to the key directories. What was left has one
     * message for each registry.
     */
    @Test
    public void readEndsWhereTheClientDoesNotReturn() throws Exception {
        String second = "https://second.test/list";
        List<String> cards = new ArrayList<>();
        for (int i = 0;
            i < AgentSignatureConfiguration.MAXIMUM_FETCHES + 16; i++) {
            String url = "https://stuck" + i + ".test/card";
            cards.add(url);
            http.stick(url, false);
        }
        list(REGISTRY, cards);
        list(second, java.util.Collections.singletonList(
            "https://good.test/card"));
        start(shortFor(cards.get(0)).setRegistry(second));
        assertNull(verified(AGENT));
        awaitWarnings(4);
        assertEquals(1, http.getStuckCount());
        assertNull(verified(OTHER_AGENT));
        assertTrue(warnings.get(0).contains("'" + cards.get(0) +
            "' could not be read because the fetch took longer than the " +
            "time limit"), warnings.get(0));
        assertEquals("The read of the registry at '" + REGISTRY +
            "' ended early because an earlier fetch was still running.",
            warnings.get(1));
        assertTrue(warnings.get(2).startsWith(cards.size() + " of the " +
            cards.size() + " agent cards"), warnings.get(2));
        assertTrue(warnings.get(3).contains("'" + second + "' could not be " +
            "read because an earlier fetch was still running."),
            warnings.get(3));
        assertEquals(0, http.getRequestCount(second));
    }

    private void awaitWarnings(int count) throws InterruptedException {
        for (int i = 0; i < 4000 && warnings.size() < count; i++) {
            Thread.sleep(5);
        }
        assertEquals(count, warnings.size(), String.valueOf(warnings));
    }

    /**
     * A client that returns a little after the limit of a fetch leaves the
     * read going, and what it returned is left out.
     */
    @Test
    public void readGoesOnWhereTheClientReturnsLate() throws Exception {
        String late = "https://late.test/card";
        String next = "https://next.test/card";
        list(REGISTRY, java.util.Arrays.asList(late, next));
        http.add(late, card(late, keysOf(AGENT)));
        http.add(next, card(next, keysOf(OTHER_AGENT)));
        http.stick(late, false);
        // The warning is written at the limit, and the client returns then.
        List<String> releasing = new ArrayList<String>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(String message) {
                http.release();
                return warnings.add(message);
            }
        };
        start(builder(releasing).setFetchTimeout(2000));
        assertNull(verified(AGENT));
        // The late card's own, and the registry's count at its end.
        awaitWarnings(2);
        assertTrue(warnings.get(0).contains("'" + late + "'"),
            warnings.get(0));
        assertTrue(warnings.get(1).startsWith("1 of the 2 agent cards"),
            warnings.get(1));
        await(next);
        for (int i = 0; i < 4000 && verified(OTHER_AGENT) == null; i++) {
            Thread.sleep(5);
        }
        assertEquals(next, verified(OTHER_AGENT));
        assertNull(verified(AGENT));
    }

    /**
     * The registries are read also where key directories hold every place for
     * fetches, as the read has a place of its own.
     */
    @Test
    public void registriesAreReadWhereKeyDirectoriesHoldEveryPlace()
        throws Exception {
        String good = "https://good.test/card";
        list(REGISTRY, java.util.Collections.singletonList(good));
        http.add(good, card(good, keysOf(AGENT)));
        // One directory whose client does not return holds the only place.
        String stuck = "https://stuck.test";
        http.stick(keysOf(stuck), false);
        start(builder().setMaximumFetches(1)
            .setWaitBudget(10).setFetchTimeout(1000)
            .setFetchTimeoutOf(url -> 30000));
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = stuck;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
        }
        for (int i = 0; i < 4000 && http.getStuckCount() == 0; i++) {
            Thread.sleep(5);
        }
        assertEquals(1, http.getStuckCount());
        assertEquals(0, http.getRequestCount(REGISTRY));
        FetchAndCacheTests.readRegistries(element);
        assertEquals(1, http.getRequestCount(good), String.valueOf(warnings));
    }

    /**
     * A host name lookup can't be stopped, so the read goes on past one that
     * does not end, and past three. Where a fourth does not end either, the
     * read ends, and a registry left unread has a message that says why. The
     * signatures of agents are checked all the while.
     */
    @Test
    public void readEndsWhereFourLookupsDoNotReturn() throws Exception {
        for (int stuck : new int[]{1, 3, 4}) {
            String second = "https://second.test/list";
            String good = "https://good.test/card";
            CountDownLatch end = new CountDownLatch(1);
            List<String> cards = new ArrayList<>();
            for (int i = 0; i < stuck; i++) {
                cards.add("https://lost" + i + ".test/card");
            }
            cards.add(good);
            list(REGISTRY, cards);
            list(second, java.util.Collections.singletonList(good));
            http.add(good, card(good, keysOf(AGENT)));
            warnings.clear();
            int before = http.getRequestCount(good);
            int readBefore = http.getRequestCount(second);
            start(shortFor("https://lost").setRegistry(second)
                .setHostResolver(host -> {
                while (host.startsWith("lost") && end.getCount() > 0) {
                    try {
                        end.await();
                    } catch (InterruptedException e) {
                        // A lookup pays no heed to it.
                    }
                }
                return http.resolve(host);
            }));
            try {
                // The first registry's cards and then the second registry.
                int count = stuck == 4 ? 7 : stuck + 1;
                for (int i = 0; i < 2000 && (warnings.size() < count ||
                    (stuck < 4 &&
                        http.getRequestCount(second) == readBefore));
                    i++) {
                    verified(i % 2 == 0 ? AGENT : OTHER_AGENT);
                    Thread.sleep(5);
                }
                assertEquals(count, warnings.size(), String.valueOf(warnings));
                assertTrue(warnings.get(count - (stuck == 4 ? 2 : 1))
                    .startsWith(
                    (stuck == 4 ? 5 : stuck) + " of the " + (stuck + 1) +
                        " agent cards"), String.valueOf(warnings));
                if (stuck == 4) {
                    assertEquals("The read of the registry at '" + REGISTRY +
                        "' ended early because earlier host name lookups " +
                        "were still running.", warnings.get(4));
                    assertTrue(warnings.get(6).contains("'" + second +
                        "' could not be read because earlier host name " +
                        "lookups were still running."), warnings.get(6));
                }
                assertEquals(stuck == 4 ? 0 : 1,
                    http.getRequestCount(good) - before);
                assertEquals(stuck == 4 ? 0 : 1,
                    http.getRequestCount(second) - readBefore);
                assertEquals(stuck == 4 ? null : good, verified(AGENT));
            } finally {
                end.countDown();
                pipeline.close();
            }
        }
    }

    /**
     * The whole read has one hour. Where that runs out, the read ends, each
     * registry left unread says why, and the cards already read stay.
     */
    @Test
    public void wholeReadHasALimit() throws Exception {
        assertEquals(TimeUnit.HOURS.toMillis(1),
            new AgentSignatureConfiguration().registryReadLimitMillis);
        String second = "https://second.test/list";
        String good = "https://good.test/card";
        List<String> dead = deadCards(2);
        List<String> cards = new ArrayList<>();
        cards.add(good);
        cards.addAll(dead);
        list(REGISTRY, cards);
        list(second, dead);
        http.add(good, card(good, keysOf(AGENT)));
        start(builder().setRegistry(second).setRegistryReadLimit(5000)
            .setFetchTimeout(60000));
        assertEquals(good, verified(AGENT));
        awaitWarnings(4);
        assertEquals("The read of the registry at '" + REGISTRY +
            "' ended early because the time to read the registries " +
            "ran out.",
            warnings.get(1));
        assertTrue(warnings.get(2).startsWith("2 of the 3 agent cards"),
            warnings.get(2));
        assertTrue(warnings.get(3).contains("'" + second + "' could not be " +
            "read because the time to read the registries ran out."),
            warnings.get(3));
        assertEquals(0, http.getRequestCount(dead.get(1)));
        assertEquals(0, http.getRequestCount(second));
        assertEquals(good, verified(AGENT));
    }

    /**
     * A wait for the time left ends no earlier than the deadline, so no fetch
     * starts after one that took all of it.
     */
    @Test
    public void deadlineHasPassedAfterTheTimeLeft() {
        for (int i = 0; i < 20; i++) {
            DirectoryFetcher.Deadline deadline =
                DirectoryFetcher.Deadline.in(5);
            long left = TimeUnit.MILLISECONDS.toNanos(
                deadline.remainingMillis());
            long start = System.nanoTime();
            while (System.nanoTime() - start < left) {
                Thread.yield();
            }
            assertTrue(deadline.passed());
        }
        assertEquals(1, DirectoryFetcher.Deadline.in(0).remainingMillis());
    }

    /**
     * Where the read ends early in the only registry, one warning says why,
     * before the one that counts the cards. A registry that did not arrive has
     * none to count.
     */
    @Test
    public void readThatEndsEarlySaysWhy() throws Exception {
        // The number of cards, and whether the client returns.
        for (int[] round : new int[][]{{3, 1}, {3, 0}, {1, 0}, {0, 0}}) {
            int count = round[0];
            boolean returns = round[1] == 1;
            warnings.clear();
            List<String> cards = deadCards(count);
            if (returns == false && count > 0) {
                cards.set(0, "https://stuck.test/card");
            }
            if (returns == false) {
                http.stick(count > 0 ? cards.get(0) : REGISTRY, false);
            }
            list(REGISTRY, cards);
            start(returns ?
                builder().setRegistryReadLimit(2000).setFetchTimeout(60000) :
                shortFor(count > 0 ? cards.get(0) : REGISTRY));
            FetchAndCacheTests.readRegistries(element);
            assertEquals(count > 0 ? 3 : 2, warnings.size(),
                String.valueOf(warnings));
            assertTrue(warnings.get(0).startsWith((count > 0 ?
                "The agent card at '" + cards.get(0) :
                "The agent card registry at '" + REGISTRY) +
                "' could not be read"), warnings.get(0));
            assertEquals("The read of the registry at '" + REGISTRY +
                "' ended early because " + (returns ?
                "the time to read the registries ran out." :
                "an earlier fetch was still running."), warnings.get(1));
            if (count > 0) {
                assertEquals(count + " of the " + count + " agent cards in " +
                    "the registry at '" + REGISTRY + "' could not be read.",
                    warnings.get(2));
            }
            pipeline.close();
        }
    }

    /**
     * A close before the first registry, or between two cards, ends the read.
     * No fetch starts after it, and what was left has no warning.
     */
    @Test
    public void closeBetweenTwoFetchesEndsTheRead() throws Exception {
        String second = "https://second.test/list";
        String missing = "https://missing.test/card";
        String next = "https://next.test/card";
        String closed =
            "' could not be read because the element was closed before";
        list(REGISTRY, java.util.Arrays.asList(missing, next));
        list(second, java.util.Collections.singletonList(next));
        for (boolean before : new boolean[]{true, false}) {
            warnings.clear();
            debug.clear();
            // The first warning is that of the missing card, and the element
            // is closed as it is written.
            List<String> closing = new ArrayList<String>() {
                private static final long serialVersionUID = 1L;

                @Override
                public boolean add(String message) {
                    warnings.add(message);
                    element.close();
                    return true;
                }
            };
            start(builder(closing).setRegistry(second));
            if (before) {
                element.close();
            }
            FetchAndCacheTests.readRegistries(element);
            assertEquals(before ? 0 : 1, http.getRequestCount(missing));
            assertEquals(before ? 0 : 1, warnings.size(),
                String.valueOf(warnings));
            assertEquals(before ? 1 : 0, FetchAndCacheTests.containing(
                debug, REGISTRY + closed).size(), String.valueOf(debug));
            assertEquals(before ? 0 : 1, FetchAndCacheTests.containing(
                debug, "2 of the 2 agent cards").size(),
                String.valueOf(debug));
            assertEquals(1, FetchAndCacheTests.containing(
                debug, second + closed).size(), String.valueOf(debug));
            assertEquals(0, http.getRequestCount(next));
            assertEquals(0, http.getRequestCount(second));
        }
    }
}
