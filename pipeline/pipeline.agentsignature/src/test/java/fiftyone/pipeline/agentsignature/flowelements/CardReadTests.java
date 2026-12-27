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
}
