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
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The log entries for a key address and a key id, with the text as each
 * element of the Pipeline leaves it. An element of the test's own stands in
 * for the Cloud Request Engine. Every value is made up.
 */
public class LogEntryValueTests {

    private static final String LICENSE_KEY = "madeupkeyq7w8e9r1t2y3";
    private static final String SEALED = "madeupsealedz1x2c3v4b5n6";
    private static final String TRANSACTION = "madeuptransactiona9s8d7f6";
    private static final String[] VALUES = {LICENSE_KEY, SEALED, TRANSACTION};

    private static final String HIDDEN = "[hidden]";

    private static final String SEALED_KEY = "query.sealed";
    private static final String TRANSACTION_KEY = "query.transaction";

    private static final String JWKS = ";type=jwks_uri";
    private static final String CIMD = ";type=cimd";

    private static final String NOT_READ = "' could not be read because ";

    private final FakeHttpClient http = new FakeHttpClient();
    private final AtomicReference<Instant> now =
        new AtomicReference<>(Instant.ofEpochSecond(1735689700L));
    /** Each entry, being its level, a space and its message. */
    private final List<String> entries = new CopyOnWriteArrayList<>();
    /** The thread each entry was written on. */
    private final Map<String, Thread> writtenOn = new ConcurrentHashMap<>();
    private final List<AutoCloseable> closeables = new ArrayList<>();

    @AfterEach
    public void close() throws Exception {
        http.release();
        for (AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    /**
     * Leaves its License Key, and the sealed result and transaction in the
     * request's Evidence, out of the text it is given.
     */
    private static final class StandInEngine extends
        FlowElementBase<SourceElement.SourceData, ElementPropertyMetaData> {

        /** The threads the text was given on. */
        final List<Thread> givenOn = new CopyOnWriteArrayList<>();

        StandInEngine() {
            super(LoggerFactory.getLogger(StandInEngine.class),
                (data, element) -> new SourceElement.SourceData(data));
        }

        @Override
        protected String errorLogText(
            String text,
            FlowData data,
            Throwable error,
            FlowElement<?, ?> element) {
            givenOn.add(Thread.currentThread());
            String shown = text.replace(LICENSE_KEY, HIDDEN);
            for (String key : new String[]{SEALED_KEY, TRANSACTION_KEY}) {
                Object value = data.getEvidence().get(key);
                if (value != null) {
                    shown = shown.replace(value.toString(), HIDDEN);
                }
            }
            return shown;
        }

        @Override
        public String getElementDataKey() {
            return "standin";
        }

        @Override
        protected Class<SourceElement.SourceData> getDataType() {
            return SourceElement.SourceData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                java.util.Arrays.asList(SEALED_KEY, TRANSACTION_KEY));
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        protected void processInternal(FlowData data) {
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /** Where the stand-in is, for the agent signature element. */
    private enum Placing {
        BEFORE, AFTER, GROUP_BEFORE, GROUP_AFTER, SAME_GROUP
    }

    private final StandInEngine engine = new StandInEngine();

    private ILoggerFactory loggers() {
        return name -> {
            if (AgentSignatureElement.class.getName().equals(name) == false) {
                return LoggerFactory.getLogger(name);
            }
            return (Logger) java.lang.reflect.Proxy.newProxyInstance(
                Logger.class.getClassLoader(),
                new Class<?>[]{Logger.class},
                (proxy, method, args) -> {
                    if (method.getReturnType() == boolean.class) {
                        return true;
                    }
                    if (method.getReturnType() == void.class) {
                        String entry = method.getName() + " " + args[0];
                        writtenOn.put(entry, Thread.currentThread());
                        entries.add(entry);
                    }
                    return "getName".equals(method.getName()) ? name : null;
                });
        };
    }

    private AgentSignatureElementBuilder builder() {
        return new AgentSignatureElementBuilder(loggers())
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(now::get)
            .setWaitBudget(5000);
    }

    private Pipeline pipeline(
        AgentSignatureElementBuilder builder,
        Placing placing) throws Exception {
        AgentSignatureElement element = builder.build();
        entries.clear();
        PipelineBuilder pipelineBuilder =
            new PipelineBuilder(LoggerFactory.getILoggerFactory());
        FlowElement<?, ?> other =
            new SourceElement("other", Collections.emptyMap());
        switch (placing) {
            case BEFORE:
                pipelineBuilder.addFlowElement(engine).addFlowElement(element);
                break;
            case AFTER:
                pipelineBuilder.addFlowElement(element).addFlowElement(engine);
                break;
            case GROUP_BEFORE:
                pipelineBuilder.addFlowElementsParallel(
                        new FlowElement<?, ?>[]{other, engine})
                    .addFlowElement(element);
                break;
            case GROUP_AFTER:
                pipelineBuilder.addFlowElement(element)
                    .addFlowElementsParallel(
                        new FlowElement<?, ?>[]{other, engine});
                break;
            default:
                pipelineBuilder.addFlowElementsParallel(
                    new FlowElement<?, ?>[]{element, engine});
                break;
        }
        Pipeline pipeline = pipelineBuilder.build();
        closeables.add(pipeline);
        closeables.add(element);
        return pipeline;
    }

    /** Process a request that has the sealed result and the transaction. */
    private static void process(
        Pipeline pipeline,
        RequestSigner.Options options) throws Exception {
        process(pipeline, options, true);
    }

    private static void process(
        Pipeline pipeline,
        RequestSigner.Options options,
        boolean withValues) throws Exception {
        RequestSigner.Signed signed = RequestSigner.sign(options);
        try (FlowData data = pipeline.createFlowData()) {
            if (withValues) {
                data.addEvidence(SEALED_KEY, SEALED);
                data.addEvidence(TRANSACTION_KEY, TRANSACTION);
            }
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signed.signature);
            data.addEvidence("header.signature-input", signed.signatureInput);
            data.addEvidence("header.signature-agent", signed.signatureAgent);
            data.process();
        }
    }

    private static RequestSigner.Options agent(String address, String type) {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = address;
        options.agentMemberParameters = type;
        return options;
    }

    private static FakeHttpClient.Answer json(String body) {
        return new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE, body);
    }

    /** The one entry that contains the text, waited for. */
    private String entry(String text) throws InterruptedException {
        List<String> found = new ArrayList<>();
        for (int i = 0; i < 2000 && found.isEmpty(); i++) {
            for (String entry : entries) {
                if (entry.contains(text)) {
                    found.add(entry);
                }
            }
            if (found.isEmpty()) {
                Thread.sleep(5);
            }
        }
        assertEquals(1, found.size(), text + " in " + entries);
        return found.get(0);
    }

    /** Checks that each value is left out whole from every entry. */
    private void assertValuesLeftOut() {
        assertFalse(entries.isEmpty());
        for (String entry : entries) {
            for (String value : VALUES) {
                for (int i = 0; i + 8 <= value.length(); i++) {
                    assertFalse(entry.contains(value.substring(i, i + 8)),
                        entry);
                }
            }
        }
    }

    /** What to check for a value, with the engine in each place. */
    private interface Check {
        void run(String value, Placing placing) throws Exception;
    }

    private void forEachValue(Check check) throws Exception {
        for (Placing placing : Placing.values()) {
            for (String value : VALUES) {
                check.run(value, placing);
                assertValuesLeftOut();
            }
        }
    }

    @Test
    public void directoryNotRead() throws Exception {
        forEachValue((value, placing) -> {
            Pipeline pipeline = pipeline(
                builder().setNegativeCacheLifetime(0), placing);
            String address = "https://agent.test/" + value + "/keys";
            int before = http.getRequestCount(address);
            process(pipeline, agent(address, JWKS));
            process(pipeline, agent(address, JWKS));
            // The address fetched is the one that was sent.
            assertEquals(before + 2, http.getRequestCount(address));
            String text = " The key directory at 'https://agent.test/" +
                HIDDEN + "/keys" + NOT_READ + "the response status was 404.";
            entry("warn" + text);
            entry("debug" + text);
        });
    }

    @Test
    public void directoryOfAHostNotRead() throws Exception {
        forEachValue((value, placing) -> {
            process(pipeline(builder(), placing),
                agent("https://" + value + ".test", ""));
            entry("warn The key directory at 'https://" + HIDDEN + ".test" +
                Constants.DIRECTORY_PATH + NOT_READ);
        });
    }

    @Test
    public void addressRefused() throws Exception {
        forEachValue((value, placing) -> {
            process(pipeline(builder(), placing),
                agent("https://10.0.0.1/" + value, JWKS));
            entry("debug The key directory at 'https://10.0.0.1/" + HIDDEN +
                NOT_READ + DirectoryFetcher.REFUSED);
        });
    }

    @Test
    public void cardNotRead() throws Exception {
        forEachValue((value, placing) -> {
            process(pipeline(builder(), placing),
                agent("https://agent.test/" + value, CIMD));
            String shown = " at 'https://agent.test/" + HIDDEN + NOT_READ;
            entry("The agent card" + shown);
            entry("The key directory" + shown);
        });
    }

    /** The entry has the card's address for the keys it names. */
    @Test
    public void keysOfACardNotRead() throws Exception {
        forEachValue((value, placing) -> {
            String card = "https://agent.test/card/" + value;
            String keys = "https://keys.test/" + value;
            http.add(card, json("{\"client_id\":\"" + card +
                "\",\"client_name\":\"Agent\",\"jwks_uri\":\"" + keys +
                "\"}"));
            int before = http.getRequestCount(keys);
            process(pipeline(builder(), placing), agent(card, CIMD));
            assertEquals(before + 1, http.getRequestCount(keys));
            entry("warn The key directory at '" +
                DirectoryFetcher.KEYS_OF_CARD + "https://agent.test/card/" +
                HIDDEN + NOT_READ + "the response status was 404.");
        });
    }

    @Test
    public void mediaTypeOfAnotherKind() throws Exception {
        forEachValue((value, placing) -> {
            String address = "https://agent.test/type";
            http.add(address,
                new FakeHttpClient.Answer(200, "text/" + value, "{}"));
            process(pipeline(builder(), placing), agent(address, JWKS));
            entry("warn The key directory at '" + address + NOT_READ +
                "the media type was not one of a key directory.");
        });
    }

    /** The entry gives the type of the lookup's error. */
    @Test
    public void hostNotFound() throws Exception {
        forEachValue((value, placing) -> {
            process(pipeline(builder().setHostResolver(host -> {
                throw new UnknownHostException(host);
            }), placing), agent("https://" + value + ".test/keys", JWKS));
            entry("warn The key directory at 'https://" + HIDDEN +
                ".test/keys" + NOT_READ + "UnknownHostException.");
        });
    }

    @Test
    public void directoryPending() throws Exception {
        http.hold();
        forEachValue((value, placing) -> {
            Pipeline pipeline = pipeline(
                builder().setWaitBudget(50), placing);
            String address = "https://agent.test/" + value;
            process(pipeline, agent(address, JWKS));
            process(pipeline, agent(address, JWKS));
            String text = " The key directory at 'https://agent.test/" +
                HIDDEN + "' had not been fetched";
            entry("warn" + text);
            entry("debug" + text);
        });
    }

    @Test
    public void tooManyFetches() throws Exception {
        http.hold();
        forEachValue((value, placing) -> {
            Pipeline pipeline = pipeline(
                builder().setWaitBudget(50).setMaximumFetches(1)
                    .setNanoTime(() -> 0L),
                placing);
            process(pipeline, agent("https://agent.test/first", JWKS));
            process(pipeline, agent("https://agent.test/" + value, JWKS));
            // There is an entry for each try to start the fetch.
            String text = "debug The key directory at 'https://agent.test/" +
                HIDDEN + NOT_READ + "too many key directory fetches have " +
                "started.";
            assertTrue(entries.stream().anyMatch(e -> e.startsWith(text)),
                entries.toString());
        });
    }

    @Test
    public void timesInMilliseconds() throws Exception {
        forEachValue((value, placing) -> {
            String address = "https://agent.test/times/" + value;
            http.add(address, json(directoryInMilliseconds("a")));
            process(pipeline(builder(), placing), agent(address, JWKS));
            entry("debug The key directory at 'https://agent.test/times/" +
                HIDDEN + "' carried key times");
        });
    }

    @Test
    public void inlineDirectory() throws Exception {
        for (String body : new String[]{"{}", directoryInMilliseconds("a")}) {
            forEachValue((value, placing) -> {
                String before = "data:application/" +
                    "http-message-signatures-directory+json;x=";
                String after = ";base64," + Base64.getEncoder()
                    .encodeToString(body.getBytes(StandardCharsets.UTF_8));
                process(pipeline(
                    builder().setAllowInlineDirectory(true), placing),
                    agent(before + value + after, ""));
                entry("debug The key directory at '" + before + HIDDEN +
                    ";base64,");
            });
        }
    }

    @Test
    public void keyIdOfASharedSecret() throws Exception {
        forEachValue((value, placing) -> {
            String id = "id-" + value + "-end";
            String address = "https://agent.test/secret";
            http.add(address, json(directoryInMilliseconds(id)));
            RequestSigner.Options options = agent(address, JWKS);
            // The key is still found by the id that was sent.
            options.keyId = id;
            options.algorithm = "hmac-sha256";
            Pipeline pipeline = pipeline(builder(), placing);
            process(pipeline, options);
            process(pipeline, options);
            String text = " A request was signed with the shared secret " +
                "algorithm 'hmac-sha256' using key id 'id-" + HIDDEN +
                "-end'.";
            entry("warn" + text);
            entry("debug" + text);
        });
    }

    private static String directoryInMilliseconds(String id) {
        return "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK.replace(
            "\"kid\":\"test-key-ed25519\"",
            "\"nbf\":1735689600000,\"kid\":\"" + id + "\"") + "]}";
    }

    /**
     * A value that starts before the place where the text is cut and ends
     * after it is left out whole, in the address and in the key id.
     */
    @Test
    public void valueAcrossTheCut() throws Exception {
        String start = "https://agent.test/";
        start += new String(new char[
            DirectoryFetcher.MAXIMUM_LOGGED_CHARACTERS - 10 -
                start.length()]).replace('\0', 'b');
        String cut = start;
        forEachValue((value, placing) -> {
            String address = cut + value + "/keys";
            process(pipeline(builder(), placing), agent(address, JWKS));
            entry("warn The key directory at '" + cut + HIDDEN + "/k...'");
        });
        forEachValue((value, placing) -> {
            String id = cut + value + "/keys";
            String address = "https://agent.test/secret";
            http.add(address, json(directoryInMilliseconds(id)));
            RequestSigner.Options options = agent(address, JWKS);
            options.keyId = id;
            options.algorithm = "hmac-sha256";
            process(pipeline(builder(), placing), options);
            entry("key id '" + cut + HIDDEN + "/k...'");
        });
    }

    /**
     * A fetch that ends after its request has is logged on the fetch's own
     * thread, with the text worked out on the request's.
     */
    @Test
    public void fetchThatEndsAfterItsRequest() throws Exception {
        for (String value : VALUES) {
            FakeHttpClient client = new FakeHttpClient();
            client.hold();
            Pipeline pipeline = pipeline(builder()
                .setHttpClient(client)
                .setHostResolver(client::resolve)
                .setWaitBudget(50)
                .setFetchTimeout(30000), Placing.BEFORE);
            process(pipeline, agent("https://agent.test/" + value, JWKS));
            client.release();
            String entry = entry("warn The key directory at " +
                "'https://agent.test/" + HIDDEN + NOT_READ);
            assertTrue(
                writtenOn.get(entry) != Thread.currentThread(), entry);
            assertValuesLeftOut();
        }
        assertFalse(engine.givenOn.isEmpty());
        for (Thread thread : engine.givenOn) {
            assertEquals(Thread.currentThread(), thread);
        }
    }

    /**
     * The entry for a fetch that ends after its request gives the address, for
     * a media type, an error of the client, and the keys a card names.
     */
    @Test
    public void entryAfterItsRequestGivesTheAddress()
        throws Exception {
        String kept = "madeupkeptp0o9i8u7y6";
        String type = "https://agent.test/type";
        String card = "https://agent.test/card";
        String error = "https://agent.test/error";
        for (Placing placing : Placing.values()) {
            for (String address : new String[]{type, card, error}) {
                FakeHttpClient client = new FakeHttpClient();
                client.add(type,
                    new FakeHttpClient.Answer(200, "text/" + kept, "{}"));
                client.add(card, json("{\"client_id\":\"" + card +
                    "\",\"client_name\":\"Agent\",\"jwks_uri\":" +
                    "\"https://keys.test/" + kept + "\"}"));
                client.hold();
                CountDownLatch ended = new CountDownLatch(1);
                Pipeline pipeline = pipeline(builder()
                    .setHttpClient(client)
                    .setHostResolver(host -> {
                        if (address.equals(error)) {
                            try {
                                ended.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            throw new IllegalStateException(kept);
                        }
                        return client.resolve(host);
                    })
                    .setWaitBudget(50)
                    .setFetchTimeout(30000), placing);
                process(pipeline,
                    agent(address, address.equals(card) ? CIMD : JWKS));
                ended.countDown();
                client.release();
                entry("warn The key directory at '" +
                    (address.equals(card) ?
                        DirectoryFetcher.KEYS_OF_CARD : "") +
                    address + NOT_READ);
                for (String entry : entries) {
                    assertFalse(entry.contains(kept), entry);
                }
            }
        }
    }

    /**
     * The entry for a fetch has the values of the request that started it
     * left out, where an earlier request named the same address.
     */
    @Test
    public void laterRequestStartsTheFetchAgain() throws Exception {
        Pipeline pipeline = pipeline(
            builder().setNegativeCacheLifetime(0), Placing.BEFORE);
        String address = "https://agent.test/" + TRANSACTION;
        process(pipeline, agent(address, JWKS), false);
        entries.clear();
        process(pipeline, agent(address, JWKS));
        entry("debug The key directory at 'https://agent.test/" + HIDDEN +
            NOT_READ);
        assertValuesLeftOut();
    }

    /**
     * Addresses, and key ids, that differ only in what is left out each have
     * a warning of their own, as they do with nothing left out.
     */
    @Test
    public void eachAddressAndKeyIdHasItsOwnWarning() throws Exception {
        Pipeline pipeline = pipeline(builder(), Placing.BEFORE);
        String secret = "https://agent.test/secret";
        for (String value : VALUES) {
            process(pipeline, agent("https://agent.test/" + value, JWKS));
            http.add(secret + value.length(),
                json(directoryInMilliseconds(value)));
            RequestSigner.Options options =
                agent(secret + value.length(), JWKS);
            options.keyId = value;
            options.algorithm = "hmac-sha256";
            process(pipeline, options);
        }
        assertEquals(VALUES.length, entries.stream().filter(e ->
            e.startsWith("warn The key directory at 'https://agent.test/" +
                HIDDEN + "'")).count(), entries.toString());
        assertEquals(VALUES.length, entries.stream().filter(e ->
            e.startsWith("warn A request was signed") &&
                e.contains("key id '" + HIDDEN + "'")).count(),
            entries.toString());
        assertValuesLeftOut();
        http.hold();
        pipeline = pipeline(builder().setWaitBudget(50), Placing.BEFORE);
        for (String value : VALUES) {
            process(pipeline, agent("https://agent.test/" + value, JWKS));
        }
        assertEquals(VALUES.length, entries.stream().filter(e ->
            e.startsWith("warn The key directory at 'https://agent.test/" +
                HIDDEN + "' had not been fetched")).count(),
            entries.toString());
        assertValuesLeftOut();
    }
}
