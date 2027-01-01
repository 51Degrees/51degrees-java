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
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How key directories are fetched and held: redirects, Cache-Control
 * max-age, the negative lifetime, a stale directory answering while it is
 * fetched again, the limit of one further lifetime, the agent card
 * registries, the signature a directory response carries over itself and
 * its Content-Digest, the bound on fetches running at once, and a fetch
 * timeout of zero. The key directory is served from the test and the clock
 * is the test's own.
 */
public class FetchAndCacheTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String DIRECTORY =
        RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL;

    static final String DIRECTORY_JSON =
        "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}";

    private static final long LIFETIME = Duration.ofHours(1).toMillis();
    private static final long NEGATIVE_LIFETIME =
        Duration.ofMinutes(5).toMillis();

    /** How far the system clock is set back, where none leaves it alone. */
    private static final Duration[] SET_BACK = {
        Duration.ZERO, Duration.ofDays(1)};

    private final FakeHttpClient http = new FakeHttpClient();
    private final AtomicReference<Instant> now =
        new AtomicReference<>(Instant.ofEpochSecond(1735689700L));
    /** What System.nanoTime gives, near its end so that it wraps round. */
    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - 1000);
    private final List<AutoCloseable> closeables =
        new CopyOnWriteArrayList<>();
    private AgentSignatureElement element;

    @AfterEach
    public void close() throws Exception {
        http.release();
        for (AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AgentSignatureElementBuilder builder() {
        return new AgentSignatureElementBuilder(LOGGERS)
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(now::get)
            .setNanoTime(nanos::get)
            .setWaitBudget(5000)
            .setCacheLifetime(LIFETIME)
            .setNegativeCacheLifetime(NEGATIVE_LIFETIME);
    }

    private Pipeline pipeline(AgentSignatureElementBuilder builder)
        throws Exception {
        element = builder.build();
        Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(element)
            .setAutoCloseElements(true)
            .build();
        closeables.add(pipeline);
        return pipeline;
    }

    private IAgentSignatureData process(Pipeline pipeline) throws Exception {
        return process(pipeline, new RequestSigner.Options());
    }

    private IAgentSignatureData process(
        Pipeline pipeline,
        RequestSigner.Options options) throws Exception {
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

    private static void assertOutcome(
        IAgentSignatureData result,
        String status,
        String reason) {
        assertEquals(status, result.getAgentSignature().getValue());
        assertEquals(reason, result.getAgentSignatureReason().getValue());
    }

    private void advance(long millis) {
        now.set(now.get().plusMillis(millis));
        nanos.addAndGet(Duration.ofMillis(millis).toNanos());
    }

    private static FakeHttpClient.Answer directory(String body) {
        return new FakeHttpClient.Answer(
            200, Constants.DIRECTORY_MEDIA_TYPE, body);
    }

    // Redirects.

    @Test
    public void directoryReachedThroughARedirectIsUnverified() throws Exception {
        // A client given to the builder may follow redirects. The response
        // came from another address, so it is not the directory asked for.
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .redirectedTo("https://elsewhere.test" + Constants.DIRECTORY_PATH));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void redirectThatIsNotFollowedIsUnverified() throws Exception {
        // The element's own client does not follow redirects, so a redirect
        // arrives as its status.
        http.add(DIRECTORY, new FakeHttpClient.Answer(302, "text/plain", "")
            .header("Location", "https://elsewhere.test/"));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void ownClientDoesNotFollowRedirects() throws Exception {
        AgentSignatureElement own = new AgentSignatureElementBuilder(LOGGERS)
            .build();
        closeables.add(own);
        java.lang.reflect.Field field =
            AgentSignatureElement.class.getDeclaredField("fetcher");
        field.setAccessible(true);
        DirectoryFetcher fetcher = (DirectoryFetcher) field.get(own);
        java.lang.reflect.Field client =
            DirectoryFetcher.class.getDeclaredField("httpClient");
        client.setAccessible(true);
        java.net.HttpURLConnection connection =
            ((fiftyone.pipeline.engines.services.HttpClient) client.get(fetcher))
                .connect(new java.net.URL(DIRECTORY));
        assertFalse(connection.getInstanceFollowRedirects());
    }

    @Test
    public void connectionIsClosedAfterADirectoryIsRead() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals(1, http.getDisconnectCount(DIRECTORY));
    }

    // The request that starts a fetch.

    /** Runs each task before execute returns. */
    private static final class RunNow extends AbstractExecutorService {
        @Override
        public void execute(Runnable command) {
            command.run();
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return new ArrayList<>();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }

    private void assertOneFetchForEachRequest(boolean read)
        throws Exception {
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            LoggerFactory.getLogger(FetchAndCacheTests.class),
            nanos::get,
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            null,
            http::resolve,
            AddressRule::isAllowed);
        SignatureAgentEntry agent = SignatureAgentEntry.tryParse(
            RequestSigner.sign(new RequestSigner.Options()).signatureAgent, true)
            .get(0);
        try (DirectoryCache cache = new DirectoryCache(
            fetcher, nanos::get, 10, Constants.DEFAULT_MAX_CACHE_BYTES,
            LIFETIME, 0, 5000, new FetchPlaces(64, 128, System::nanoTime),
            new RunNow())) {
            for (int requests = 1; requests <= 2; requests++) {
                DirectoryEntry entry = cache.lookup(
                    agent,
                    () -> DIRECTORY,
                    () -> false,
                    System.nanoTime() + TimeUnit.MINUTES.toNanos(1))
                    .getEntry();
                assertEquals(read, entry.isSuccess());
                assertEquals(requests, cache.getFetchCount());
            }
        }
    }

    @Test
    public void oneRequestStartsOneFetchWhereAFailureIsNotRemembered()
        throws Exception {
        http.addStatus(DIRECTORY, 404);
        assertOneFetchForEachRequest(false);
    }

    @Test
    public void oneRequestStartsOneFetchWhereTheMaxAgeIsZero()
        throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("Cache-Control", "max-age=0"));
        assertOneFetchForEachRequest(true);
    }

    // Lifetimes.

    @Test
    public void maxAgeShorterThanTheLifetimeIsUsed() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("Cache-Control", "public, max-age=60"));
        Pipeline pipeline = pipeline(builder());
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        advance(59_000);
        process(pipeline);
        assertEquals(1, element.getFetchCount());
        advance(2_000);
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        waitForFetches(2);
    }

    @Test
    public void maxAgeLongerThanTheLifetimeIsNotUsed() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("Cache-Control", "max-age=86400"));
        Pipeline pipeline = pipeline(builder());
        process(pipeline);
        advance(LIFETIME + 1);
        process(pipeline);
        waitForFetches(2);
    }

    @Test
    public void failureIsRememberedForTheNegativeLifetime() throws Exception {
        http.addStatus(DIRECTORY, 500);
        Pipeline pipeline = pipeline(builder());
        assertOutcome(process(pipeline),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
        advance(NEGATIVE_LIFETIME - 1);
        assertOutcome(process(pipeline),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(1, http.getRequestCount(DIRECTORY));
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        advance(2);
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals(2, http.getRequestCount(DIRECTORY));
    }

    @Test
    public void staleKeysAnswerWhileTheyAreFetchedAgain() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        Pipeline pipeline = pipeline(builder());
        process(pipeline);
        // The directory now answers late. The keys held answer at once
        // while the fresh copy is fetched.
        http.hold();
        advance(LIFETIME + 1);
        long started = System.nanoTime();
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertTrue(System.nanoTime() - started < 4_000_000_000L,
            "The held keys should answer without waiting for the fetch.");
        assertEquals(2, element.getFetchCount());
    }

    @Test
    public void keysAnswerForOneFurtherLifetimeAndNoLonger() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        Pipeline pipeline = pipeline(builder());
        process(pipeline);
        // The directory goes offline, as it does when an agent withdraws a
        // stolen key.
        http.addStatus(DIRECTORY, 503);
        advance(LIFETIME + 1);
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        waitForFetches(2);
        advance(LIFETIME / 2);
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        // Past two lifetimes from the last success, and past the negative
        // lifetime of the last failure.
        advance(LIFETIME);
        assertOutcome(process(pipeline),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    /**
     * Keys held for more than two lifetimes don't answer the request that
     * starts the refresh either. That request waits for the fresh copy,
     * which fails here.
     */
    @Test
    public void keysPastTwoLifetimesDoNotAnswerTheRefreshingRequest()
        throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        Pipeline pipeline = pipeline(builder());
        assertOutcome(process(pipeline),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        http.addStatus(DIRECTORY, 503);
        advance(2 * LIFETIME + 1);
        assertOutcome(process(pipeline),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(2, http.getRequestCount(DIRECTORY));
    }

    /**
     * How long an address is not tried again for is measured on a clock that
     * setting the system time doesn't move. That holds for a directory and a
     * card that can't be read, a card whose keys are at an address the
     * element refuses, and a fetch that throws.
     */
    @Test
    public void settingTheSystemTimeDoesNotChangeHowLongAFailureIsKept()
        throws Exception {
        String refused = "https://refused.test/card";
        http.add(refused, card(refused,
            "\"jwks_uri\":\"https://127.0.0.1/keys\""));
        Object[][] documents = {
            {DIRECTORY, "", false},
            {"https://absent.test/card", ";type=cimd", false},
            {refused, ";type=cimd", false},
            {DIRECTORY, "", true}};
        for (Object[] document : documents) {
            for (Duration forward : new Duration[]{
                Duration.ofHours(-1), Duration.ofHours(1)}) {
                RequestSigner.Options options = new RequestSigner.Options();
                if (DIRECTORY.equals(document[0]) == false) {
                    options.signatureAgent = (String) document[0];
                }
                options.agentMemberParameters = (String) document[1];
                Pipeline pipeline = pipeline(builder());
                if ((Boolean) document[2]) {
                    makeFetchesThrow();
                }
                String name = document[0] + " " + forward;
                for (long[] step : new long[][]{
                    {0, 1}, {NEGATIVE_LIFETIME - 1, 1}, {1, 2}}) {
                    advance(step[0]);
                    assertOutcome(processNow(pipeline, options),
                        Constants.STATUS_UNVERIFIED,
                        Constants.REASON_DIRECTORY_UNAVAILABLE);
                    assertEquals(step[1], element.getFetchCount(), name);
                    if (step[0] == 0) {
                        now.set(now.get().plus(forward));
                        processNow(pipeline, options);
                        assertEquals(1, element.getFetchCount(), name);
                    }
                }
            }
        }
    }

    /** Have each fetch of the element throw once it is given its time. */
    private void makeFetchesThrow() throws Exception {
        java.lang.reflect.Field fetcher =
            AgentSignatureElement.class.getDeclaredField("fetcher");
        fetcher.setAccessible(true);
        java.lang.reflect.Field nanoTime =
            DirectoryFetcher.class.getDeclaredField("nanoTime");
        nanoTime.setAccessible(true);
        LongSupplier failing = () -> {
            throw new IllegalStateException("the fetch failed");
        };
        nanoTime.set(fetcher.get(element), failing);
    }

    /**
     * How long keys are kept is measured on a clock that setting the system
     * time doesn't move, for a directory, a card that points to one, and a
     * card with keys of its own. They are used for their lifetime with no
     * other fetch, and while refreshes fail for one lifetime more.
     */
    @Test
    public void settingTheSystemTimeDoesNotChangeHowLongKeysAreKept()
        throws Exception {
        String agent = "https://agent.test/card";
        String own = "https://own.test/card";
        Object[][] documents = {
            {DIRECTORY, "", directory(DIRECTORY_JSON)},
            {agent, ";type=cimd",
                card(agent, "\"jwks_uri\":\"" + DIRECTORY + "\"")},
            {own, ";type=cimd", card(own, "\"jwks\":" + DIRECTORY_JSON)}};
        for (Object[] document : documents) {
            String address = (String) document[0];
            for (Duration forward : new Duration[]{
                Duration.ofHours(-1), Duration.ofMillis(3 * LIFETIME)}) {
                http.add(DIRECTORY, directory(DIRECTORY_JSON));
                http.add(address, (FakeHttpClient.Answer) document[2]);
                RequestSigner.Options options = new RequestSigner.Options();
                if (DIRECTORY.equals(address) == false) {
                    options.signatureAgent = address;
                }
                options.agentMemberParameters = (String) document[1];
                Pipeline pipeline = pipeline(builder());
                String name = address + " " + forward;
                assertOutcome(processNow(pipeline, options),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
                http.addStatus(address, 503);
                now.set(now.get().plus(forward));
                assertOutcome(processNow(pipeline, options),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
                advance(LIFETIME - 1);
                assertOutcome(processNow(pipeline, options),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
                assertEquals(1, element.getFetchCount(), name);
                advance(LIFETIME);
                assertOutcome(processNow(pipeline, options),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
                waitForFetches(2);
                advance(NEGATIVE_LIFETIME);
                assertOutcome(processNow(pipeline, options),
                    Constants.STATUS_UNVERIFIED,
                    Constants.REASON_DIRECTORY_UNAVAILABLE);
            }
        }
    }

    /** The element measures ages with System.nanoTime. */
    @Test
    public void agesAreMeasuredWithNanoTime() {
        long before = System.nanoTime();
        long given = new AgentSignatureConfiguration().nanoTime.getAsLong();
        assertTrue(given - before >= 0);
        assertTrue(System.nanoTime() - given >= 0);
    }

    /** An agent card at the address, with the member that gives its keys. */
    private static FakeHttpClient.Answer card(String address, String keys) {
        return new FakeHttpClient.Answer(200, Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + address +
                "\",\"client_name\":\"Agent\"," + keys + "}");
    }

    /** Process a request that is signed at the system time. */
    private IAgentSignatureData processNow(
        Pipeline pipeline,
        RequestSigner.Options options) throws Exception {
        options.created = now.get().getEpochSecond();
        options.expires = options.created + 60;
        return process(pipeline, options);
    }

    private void waitForFetches(int expected) throws InterruptedException {
        for (int i = 0; i < 200 && element.getFetchCount() < expected; i++) {
            Thread.sleep(10);
        }
        assertEquals(expected, element.getFetchCount());
    }

    // The signature over a directory response, and its Content-Digest.

    private static JSONObject responseVector() {
        return new JSONArray(KeyFixtures.readText(
            "web_bot_auth_directory_response_v1.json")).getJSONObject(0)
            .getJSONObject("response");
    }

    private static FakeHttpClient.Answer signedResponse(
        String body,
        String digest) {
        JSONObject response = responseVector();
        JSONObject headers = response.getJSONObject("headers");
        FakeHttpClient.Answer answer = directory(body)
            .header("Signature", headers.getString("Signature"))
            .header("Signature-Input", headers.getString("Signature-Input"));
        if (digest != null) {
            answer.header("Content-Digest", digest);
        }
        return answer;
    }

    @Test
    public void signedDirectoryResponseIsAccepted() throws Exception {
        JSONObject response = responseVector();
        http.add(DIRECTORY, signedResponse(
            response.getString("body"),
            response.getJSONObject("headers").getString("content-digest")));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    @Test
    public void directoryResponseWhoseSignatureFailsIsUnverified()
        throws Exception {
        JSONObject response = responseVector();
        JSONObject headers = response.getJSONObject("headers");
        // The body and its digest are the published ones, and one byte of
        // the signature is changed, so only the signature fails.
        String signature = headers.getString("Signature");
        int at = signature.indexOf(":") + 1;
        char changed = signature.charAt(at) == 'A' ? 'B' : 'A';
        http.add(DIRECTORY, directory(response.getString("body"))
            .header("Signature", signature.substring(0, at) + changed +
                signature.substring(at + 1))
            .header("Signature-Input", headers.getString("Signature-Input"))
            .header("Content-Digest", headers.getString("content-digest")));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void directoryResponseWhoseDigestDoesNotMatchIsUnverified()
        throws Exception {
        JSONObject response = responseVector();
        // The digest and the signature are the published ones, and the
        // body is another, so the digest does not match it.
        String body = response.getString("body").replace("\"use\":\"sig\"",
            "\"use\":\"sig\",\"alg\":\"EdDSA\"");
        http.add(DIRECTORY, signedResponse(body,
            response.getJSONObject("headers").getString("content-digest")));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void directoryResponseSignedForAnotherPurposeIsAccepted()
        throws Exception {
        JSONObject headers = responseVector().getJSONObject("headers");
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("Signature", headers.getString("Signature"))
            .header("Signature-Input", headers.getString("Signature-Input")
                .replace("http-message-signatures-directory", "other")));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    /**
     * A directory response is checked against its Content-Digest whenever
     * it carries one, and against its signature where a readable
     * Signature-Input has a member under the directory tag. A
     * Signature-Input that can't be read is no signature, so the directory
     * is used. Under the directory tag, a Signature header or member that
     * can't be read makes the directory unavailable. A Content-Digest that
     * can't be read is not evidence against the response.
     */
    @Test
    public void directoryResponseSignatureAndDigestFollowTheirRules()
        throws Exception {
        JSONObject headers = responseVector().getJSONObject("headers");
        String signature = headers.getString("Signature");
        String input = headers.getString("Signature-Input");
        String authority = new java.net.URI(DIRECTORY).getHost();
        String params = "(\"@authority\";req);created=1;keyid=\"" +
            RequestSigner.ED25519_THUMBPRINT +
            "\";tag=\"http-message-signatures-directory\"";
        String goodSignature = "sig=:" + RequestSigner.signBase(
            "\"@authority\";req: " + authority + "\n" +
            "\"@signature-params\": " + params) + ":";
        String bodyDigest = "sha-256=:" + java.util.Base64.getEncoder()
            .encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(DIRECTORY_JSON.getBytes(
                    java.nio.charset.StandardCharsets.UTF_8))) + ":";
        String otherDigest = headers.getString("content-digest");
        // A signature value that checks out over nothing here, taken from
        // the published response.
        String badBytes = signature.substring(signature.indexOf('='));
        String badSignature = "sig" + badBytes;
        // Each case is its name, the headers it sends as name and value
        // pairs, and whether the directory is used.
        Object[][] cases = {
            {"an unreadable Signature-Input",
                new String[]{"Signature", signature,
                    "Signature-Input", input + ",("}, true},
            {"Signature alone",
                new String[]{"Signature", signature}, true},
            {"a tagged Signature-Input alone",
                new String[]{"Signature-Input", input}, false},
            {"an unreadable Signature",
                new String[]{"Signature", "(", "Signature-Input", input},
                false},
            {"no Signature member for the tagged label",
                new String[]{"Signature",
                    signature.replace("binding0=", "other="),
                    "Signature-Input", input}, false},
            {"an unreadable Signature under another tag",
                new String[]{"Signature", "(", "Signature-Input",
                    input.replace("http-message-signatures-directory",
                        "other")}, true},
            {"an unreadable Content-Digest under a good signature",
                new String[]{"Content-Digest", "(", "Signature",
                    goodSignature, "Signature-Input", "sig=" + params},
                true},
            {"a digest that differs with no signature",
                new String[]{"Content-Digest", otherDigest}, false},
            {"a digest that matches with no signature",
                new String[]{"Content-Digest", bodyDigest}, true},
            {"a tagged member that isn't an Inner List",
                new String[]{"Signature", goodSignature, "Signature-Input",
                    "sig=?1;tag=\"http-message-signatures-directory\""},
                true},
            {"two tagged members, the first checking out",
                new String[]{"Signature", goodSignature + ", bad" + badBytes,
                    "Signature-Input", "sig=" + params + ", bad=" + params},
                true},
            {"two tagged members, the first not checking out",
                new String[]{"Signature", "bad" + badBytes + ", " +
                    goodSignature,
                    "Signature-Input", "bad=" + params + ", sig=" + params},
                false},
            {"a Signature member that is an Inner List",
                new String[]{"Signature", "sig=(\"a\")",
                    "Signature-Input", "sig=" + params}, false},
            {"a Signature member that is a String",
                new String[]{"Signature", "sig=\"abc\"",
                    "Signature-Input", "sig=" + params}, false},
            {"an unreadable Content-Digest under a bad signature",
                new String[]{"Content-Digest", "(", "Signature", badSignature,
                    "Signature-Input", "sig=" + params}, false},
        };
        // Every case runs, and the ones that don't give what they should
        // are listed together, so a change shows each case it breaks.
        List<String> wrong = new ArrayList<>();
        for (Object[] c : cases) {
            String[] sent = (String[]) c[1];
            FakeHttpClient.Answer answer = directory(DIRECTORY_JSON);
            for (int i = 0; i < sent.length; i += 2) {
                answer.header(sent[i], sent[i + 1]);
            }
            FakeHttpClient client = new FakeHttpClient();
            client.add(DIRECTORY, answer);
            IAgentSignatureData result = process(pipeline(builder()
                .setHttpClient(client)
                .setHostResolver(client::resolve)));
            boolean used = (Boolean) c[2];
            String expected = used ?
                Constants.STATUS_VERIFIED + " " + Constants.REASON_VERIFIED :
                Constants.STATUS_UNVERIFIED + " " +
                    Constants.REASON_DIRECTORY_UNAVAILABLE;
            String actual = result.getAgentSignature().getValue() + " " +
                result.getAgentSignatureReason().getValue();
            if (expected.equals(actual) == false) {
                wrong.add(c[0] + " gave " + actual);
            }
        }
        assertEquals(new ArrayList<String>(), wrong);
    }

    /**
     * A response signature that covers a header with sf, bs, tr or key
     * can't be rebuilt, so the directory is unavailable. Each response is
     * signed with the test key over the header as written, and its
     * directory holds that key.
     */
    @Test
    public void responseSignatureOverAFormParameterIsNotRebuilt()
        throws Exception {
        String authority = new java.net.URI(DIRECTORY).getHost();
        for (String parameter : new String[]{"sf", "bs", "tr", "key=\"a\""}) {
            String params = "(\"@authority\";req \"x-directory\";" + parameter +
                ");created=1;keyid=\"" + RequestSigner.ED25519_THUMBPRINT +
                "\";tag=\"http-message-signatures-directory\"";
            String base = "\"@authority\";req: " + authority + "\n" +
                "\"x-directory\";" + parameter + ": a=1\n" +
                "\"@signature-params\": " + params;
            http.add(DIRECTORY, directory(DIRECTORY_JSON)
                .header("x-directory", "a=1")
                .header("Signature", "sig=:" +
                    RequestSigner.signBase(base) + ":")
                .header("Signature-Input", "sig=" + params));
            assertOutcome(process(pipeline(builder())),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
            element.close();
        }
    }

    /**
     * A response signature that covers a header holding a character outside
     * ASCII can't be rebuilt, so the directory is unavailable. The base is
     * signed as Java writes it in ASCII, with '?' for that character.
     */
    @Test
    public void responseSignatureOverAValueOutsideAsciiIsNotRebuilt()
        throws Exception {
        String params = "(\"@authority\";req \"x-directory\");created=1;" +
            "keyid=\"" + RequestSigner.ED25519_THUMBPRINT +
            "\";tag=\"http-message-signatures-directory\"";
        String base = "\"@authority\";req: " +
            new java.net.URI(DIRECTORY).getHost() +
            "\n\"x-directory\": caf?\n\"@signature-params\": " + params;
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("x-directory", "caf\u00e9")
            .header("Signature", "sig=:" +
                RequestSigner.signBase(base) + ":")
            .header("Signature-Input", "sig=" + params));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void directoryTagWrittenAsATokenIsAnotherTag() throws Exception {
        JSONObject headers = responseVector().getJSONObject("headers");
        // The published signature with the tag written as a Token, over a
        // directory it does not sign, is accepted as an unsigned response
        // is. directoryResponseWhoseSignatureFailsIsUnverified shows the
        // same tag as a String is checked.
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .header("Signature", headers.getString("Signature"))
            .header("Signature-Input", headers.getString("Signature-Input")
                .replace("tag=\"http-message-signatures-directory\"",
                    "tag=http-message-signatures-directory")));
        assertOutcome(process(pipeline(builder())),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    // Registries of agent cards.

    @Test
    public void registryLines() {
        JSONArray vectors = new JSONArray(
            KeyFixtures.readText("web_bot_auth_registry_v1.json"));
        for (int i = 0; i < vectors.length(); i++) {
            JSONObject vector = vectors.getJSONObject(i);
            List<String> expected = new ArrayList<>();
            JSONArray cards = vector.getJSONArray("signature_agent_cards");
            for (int c = 0; c < cards.length(); c++) {
                expected.add(cards.getString(c));
            }
            assertEquals(expected,
                DirectoryFetcher.parseRegistry(vector.getString("registry_txt")),
                vector.getString("name"));
        }
        assertEquals(new ArrayList<String>(), DirectoryFetcher.parseRegistry(
            "https://127.0.0.1/card\nhttp://example.com/card\n"));
    }

    @Test
    public void cardFromARegistryDescribesTheAgent() throws Exception {
        JSONArray vectors = new JSONArray(
            KeyFixtures.readText("web_bot_auth_registry_v1.json"));
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            vectors.getJSONObject(0).getString("registry_txt")));
        JSONObject card = new JSONArray(KeyFixtures.readText(
            "web_bot_auth_signature_agent_card_v1.json")).getJSONObject(0);
        http.add(card.getString("url"), new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            card.getJSONObject("card").toString()));
        String jwksUri = card.getJSONObject("card").getString("jwks_uri");
        http.add(jwksUri, directory(DIRECTORY_JSON));
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://example.com";
        IAgentSignatureData result = process(
            pipeline(builder().setRegistry(registry)), options);
        assertOutcome(result, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals("Example Bot", result.getAgentSignatureName().getValue());
        assertEquals("ExampleBot",
            result.getAgentSignatureProductToken().getValue());
        assertEquals("https://example.com/bot",
            result.getAgentSignatureCardUrl().getValue());
        assertEquals("tdm", result.getAgentSignaturePurpose().getValue());
        assertEquals(1, http.getRequestCount(registry));
    }

    /**
     * A card describes the agent on the outcome the request reports,
     * whatever its status. Here the directory is read but lacks the key the
     * signature names, so the request reports Invalid with reason
     * UnknownKey, and the card from the registry still names the agent.
     */
    @Test
    public void cardDescribesTheAgentOnAnOutcomeThatIsNotVerified()
        throws Exception {
        JSONArray vectors = new JSONArray(
            KeyFixtures.readText("web_bot_auth_registry_v1.json"));
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            vectors.getJSONObject(0).getString("registry_txt")));
        JSONObject card = new JSONArray(KeyFixtures.readText(
            "web_bot_auth_signature_agent_card_v1.json")).getJSONObject(0);
        http.add(card.getString("url"), new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            card.getJSONObject("card").toString()));
        String jwksUri = card.getJSONObject("card").getString("jwks_uri");
        http.add(jwksUri, directory(DIRECTORY_JSON));
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://example.com";
        options.keyId = "a-key-the-directory-lacks";
        IAgentSignatureData result = process(
            pipeline(builder().setRegistry(registry)), options);
        assertOutcome(result,
            Constants.STATUS_INVALID, Constants.REASON_UNKNOWN_KEY);
        assertEquals("Example Bot", result.getAgentSignatureName().getValue());
    }

    /**
     * Each card gets the fetch time limit of its own. Two slow cards come
     * first in the registry, each taking two thirds of the limit, and the
     * card that describes the agent still comes after them. Each slow card
     * leaves 750 ms of its limit to spare, so a loaded machine still meets
     * it, while the two together pass the limit. A request waits only in the
     * first of these limits, so the card describes a later one.
     */
    @Test
    public void slowCardsDoNotKeepLaterCardsFromBeingFetched()
        throws Exception {
        JSONObject card = new JSONArray(KeyFixtures.readText(
            "web_bot_auth_signature_agent_card_v1.json")).getJSONObject(0);
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            "https://slow1.test/bot\nhttps://slow2.test/bot\n" +
                card.getString("url") + "\n"));
        for (String slow : new String[]{"slow1", "slow2"}) {
            http.add("https://" + slow + ".test/bot", new FakeHttpClient.Answer(
                200, Constants.JSON_MEDIA_TYPE,
                "{\"client_id\":\"https://" + slow + ".test/bot\"," +
                    "\"client_name\":\"" + slow + "\"," +
                    "\"jwks_uri\":\"https://" + slow + ".test/keys\"}")
                .delayedBy(1500));
        }
        http.add(card.getString("url"), new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            card.getJSONObject("card").toString()));
        http.add(card.getJSONObject("card").getString("jwks_uri"),
            directory(DIRECTORY_JSON));
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://example.com";
        Pipeline pipeline =
            pipeline(builder().setRegistry(registry).setFetchTimeout(2250));
        IAgentSignatureData result = process(pipeline, options);
        for (int i = 0; i < 2000 &&
            result.getAgentSignatureName().hasValue() == false; i++) {
            Thread.sleep(10);
            result = process(pipeline, options);
        }
        assertOutcome(result, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals("Example Bot", result.getAgentSignatureName().getValue());
    }

    /**
     * The wait for agent cards ends with the request's wait budget, counted
     * from the start of the request, so a directory that took most of the
     * budget leaves only the rest for the cards.
     */
    @Test
    public void cardsAreWaitedForOnlyWithinTheWaitBudget() throws Exception {
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            "https://slow.test/bot\n").delayedBy(8000));
        http.add(DIRECTORY, directory(DIRECTORY_JSON).delayedBy(1000));
        long started = System.nanoTime();
        IAgentSignatureData result = process(
            pipeline(builder().setRegistry(registry).setWaitBudget(2000)));
        long tookMillis = (System.nanoTime() - started) / 1_000_000;
        assertOutcome(result, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertTrue(tookMillis < 2800,
            "the request took " + tookMillis + " ms with a 2000 ms wait budget");
    }

    /**
     * A request waits for one wait budget in all, across its signatures,
     * their directories and the registry cards. The first of three
     * signatures names an agent whose directory is read and whose card
     * waits on a slow registry, and the other two name agents whose
     * directories are slow.
     */
    @Test
    public void aRequestWaitsOneBudgetAcrossItsSignatures() throws Exception {
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            "https://slow.test/bot\n").delayedBy(8000));
        StringBuilder signatures = new StringBuilder();
        StringBuilder inputs = new StringBuilder();
        StringBuilder agents = new StringBuilder();
        for (int i = 1; i <= 3; i++) {
            String origin = "https://agent" + i + ".test";
            String url = origin +
                "/.well-known/http-message-signatures-directory";
            FakeHttpClient.Answer answer = directory(DIRECTORY_JSON);
            http.add(url, i == 1 ? answer : answer.delayedBy(8000));
            RequestSigner.Options options = new RequestSigner.Options();
            options.label = "sig" + i;
            options.signatureAgent = origin;
            options.signatureAgentLabel = "agent" + i;
            if (i == 1) {
                options.keyId = "a-key-the-directory-lacks";
            }
            RequestSigner.Signed signed = RequestSigner.sign(options);
            String separator = i == 1 ? "" : ", ";
            signatures.append(separator).append(signed.signature);
            inputs.append(separator).append(signed.signatureInput);
            agents.append(separator).append(signed.signatureAgent);
        }
        Pipeline pipeline = pipeline(builder()
            .setRegistry(registry)
            .setWaitBudget(2000));
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signatures.toString());
            data.addEvidence("header.signature-input", inputs.toString());
            data.addEvidence("header.signature-agent", agents.toString());
            long started = System.nanoTime();
            data.process();
            long tookMillis = (System.nanoTime() - started) / 1_000_000;
            assertOutcome(data.get(IAgentSignatureData.class),
                Constants.STATUS_INVALID, Constants.REASON_UNKNOWN_KEY);
            assertTrue(tookMillis < 3200,
                "the request took " + tookMillis +
                    " ms with a 2000 ms wait budget");
        }
    }

    /**
     * A registry still being read changes no signature's status. Every
     * signature's directory is waited for first, and the card gets only
     * what is left of the wait budget.
     */
    @Test
    public void aRegistryStillBeingReadChangesNoSignatureStatus()
        throws Exception {
        String registry = "https://registry.test/registry.txt";
        http.add(registry, new FakeHttpClient.Answer(200, "text/plain",
            "https://slow.test/bot\n").delayedBy(8000));
        StringBuilder signatures = new StringBuilder();
        StringBuilder inputs = new StringBuilder();
        StringBuilder agents = new StringBuilder();
        for (int i = 1; i <= 2; i++) {
            String origin = "https://agent" + i + ".test";
            String url = origin +
                "/.well-known/http-message-signatures-directory";
            FakeHttpClient.Answer answer = directory(DIRECTORY_JSON);
            http.add(url, i == 1 ? answer : answer.delayedBy(200));
            RequestSigner.Options options = new RequestSigner.Options();
            options.label = "sig" + i;
            options.signatureAgent = origin;
            options.signatureAgentLabel = "agent" + i;
            if (i == 1) {
                options.keyId = "a-key-the-directory-lacks";
            }
            RequestSigner.Signed signed = RequestSigner.sign(options);
            String separator = i == 1 ? "" : ", ";
            signatures.append(separator).append(signed.signature);
            inputs.append(separator).append(signed.signatureInput);
            agents.append(separator).append(signed.signatureAgent);
        }
        Pipeline pipeline = pipeline(builder()
            .setRegistry(registry)
            .setWaitBudget(2000));
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            data.addEvidence("header.signature", signatures.toString());
            data.addEvidence("header.signature-input", inputs.toString());
            data.addEvidence("header.signature-agent", agents.toString());
            long started = System.nanoTime();
            data.process();
            long tookMillis = (System.nanoTime() - started) / 1_000_000;
            IAgentSignatureData result = data.get(IAgentSignatureData.class);
            assertOutcome(result,
                Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
            assertFalse(result.getAgentSignatureName().hasValue(),
                "the card name has a value though the registry wasn't read");
            assertTrue(tookMillis < 3200,
                "the request took " + tookMillis +
                    " ms with a 2000 ms wait budget");
        }
    }

    /**
     * Closing the element stops the registry load, so no card after the
     * one in flight is fetched.
     */
    @Test
    public void closingStopsTheRegistryLoad() throws Exception {
        String registry = "https://registry.test/registry.txt";
        StringBuilder list = new StringBuilder();
        for (String slow : new String[]{"slow1", "slow2", "slow3"}) {
            String url = "https://" + slow + ".test/bot";
            list.append(url).append('\n');
            http.add(url, new FakeHttpClient.Answer(
                200, Constants.JSON_MEDIA_TYPE,
                "{\"client_id\":\"" + url + "\"," +
                    "\"client_name\":\"" + slow + "\"," +
                    "\"jwks_uri\":\"https://" + slow + ".test/keys\"}")
                .delayedBy(400));
        }
        http.add(registry, new FakeHttpClient.Answer(
            200, "text/plain", list.toString()));
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        // A short wait budget lets each request return at once, so the
        // test can close the element while the load runs. A request starts
        // the load once its signature has been checked, which needs the
        // directory, so requests are made until the first card is asked
        // for.
        Pipeline pipeline = pipeline(builder()
            .setRegistry(registry)
            .setFetchTimeout(2000)
            .setWaitBudget(50));
        for (int i = 0; i < 100 && http.getRequestCount(
            "https://slow1.test/bot") == 0; i++) {
            process(pipeline);
            Thread.sleep(20);
        }
        assertEquals(1, http.getRequestCount("https://slow1.test/bot"),
            "the first card should be asked for before the element closes");
        element.close();
        Thread.sleep(1500);
        assertEquals(1, http.getRequestCount("https://slow1.test/bot"));
        assertEquals(0, http.getRequestCount("https://slow2.test/bot"));
        assertEquals(0, http.getRequestCount("https://slow3.test/bot"));
    }

    @Test
    public void registryThatFailsCostsOnlyTheCard() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        String registry = "https://registry.test/registry.txt";
        http.addStatus(registry, 500);
        IAgentSignatureData result = process(
            pipeline(builder().setRegistry(registry)));
        assertOutcome(result, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertFalse(result.getAgentSignatureName().hasValue());
    }

    /**
     * The first request that finds a directory still being fetched logs a
     * warning that names the directory and says the fetch didn't end
     * within the request's wait budget.
     */
    @Test
    public void aDirectoryStillBeingFetchedLogsTheWaitBudget()
        throws Exception {
        List<String> warnings = messages();
        ILoggerFactory loggers = loggers(warnings, messages());
        http.hold();
        IAgentSignatureData result = process(pipeline(
            new AgentSignatureElementBuilder(loggers)
                .setHttpClient(http)
                .setHostResolver(http::resolve)
                .setClock(now::get)
                .setWaitBudget(300)
                .setCacheLifetime(LIFETIME)
                .setNegativeCacheLifetime(NEGATIVE_LIFETIME)));
        assertOutcome(result,
            Constants.STATUS_TIMEOUT, Constants.REASON_DIRECTORY_PENDING);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains(
            "had not been fetched within this request's wait budget of 300ms"),
            warnings.get(0));
        assertTrue(warnings.get(0).contains(DIRECTORY), warnings.get(0));
    }

    static List<String> messages() {
        return java.util.Collections.synchronizedList(new ArrayList<String>());
    }

    /**
     * Loggers that keep the element's warnings and debug messages and drop
     * everything else.
     */
    static ILoggerFactory loggers(
        List<String> warnings,
        List<String> debug) {
        return loggers(warnings, debug, messages());
    }

    private static ILoggerFactory loggers(
        List<String> warnings,
        List<String> debug,
        List<String> errors) {
        return name -> {
            if (AgentSignatureElement.class.getName().equals(name) == false) {
                return LoggerFactory.getLogger(name);
            }
            return (org.slf4j.Logger) java.lang.reflect.Proxy.newProxyInstance(
                org.slf4j.Logger.class.getClassLoader(),
                new Class<?>[]{org.slf4j.Logger.class},
                (proxy, method, args) -> {
                    if (args != null && args.length > 0) {
                        if ("warn".equals(method.getName())) {
                            warnings.add(String.valueOf(args[0]));
                        } else if ("debug".equals(method.getName())) {
                            debug.add(String.valueOf(args[0]));
                        } else if ("error".equals(method.getName())) {
                            errors.add(String.valueOf(args[0]));
                        }
                    }
                    if (method.getReturnType() == boolean.class) {
                        return "isWarnEnabled".equals(method.getName()) ||
                            "isDebugEnabled".equals(method.getName());
                    }
                    if ("getName".equals(method.getName())) {
                        return name;
                    }
                    return null;
                });
        };
    }

    private AgentSignatureElementBuilder builder(ILoggerFactory loggers) {
        return new AgentSignatureElementBuilder(loggers)
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(now::get)
            .setNanoTime(nanos::get)
            .setWaitBudget(5000)
            .setNegativeCacheLifetime(NEGATIVE_LIFETIME);
    }

    /**
     * Requests that name 1,010 addresses, none of which can be read, write a
     * warning for the first 1,000 and a debug message for the rest. The key
     * directories and the agent cards share the limit.
     */
    @Test
    public void failedFetchesWarnForNoMoreAddressesThanTheLimit()
        throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setMaximumFetches(2000));
        int extra = 10;
        for (int i = 0; i < 1000 + extra; i++) {
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = "https://agent" + i + ".test";
            options.agentMemberParameters = i % 2 == 0 ? "" : ";type=cimd";
            assertOutcome(process(pipeline, options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
        }
        assertEquals(1000, warnings.size());
        assertEquals(1000, new java.util.HashSet<>(warnings).size());
        String last = "https://agent" + (999 + extra) + ".test";
        assertTrue(debug.stream().anyMatch(m -> m.contains(last)));
        assertFalse(warnings.stream().anyMatch(m -> m.contains(last)));
    }

    /**
     * An address that fails again once its negative lifetime is over writes
     * one warning, and a debug message for the second failure. An agent
     * card that can't be read is one warning too, not one for the card and
     * one for its keys.
     */
    @Test
    public void addressThatFailsAgainWarnsOnce() throws Exception {
        for (String type : new String[]{"", ";type=cimd"}) {
            List<String> warnings = messages();
            List<String> debug = messages();
            Pipeline pipeline = pipeline(builder(loggers(warnings, debug)));
            RequestSigner.Options options = new RequestSigner.Options();
            options.agentMemberParameters = type;
            int before = http.getRequestCount();
            process(pipeline, options);
            assertEquals(1, warnings.size(), String.valueOf(warnings));
            int debugBefore = debug.size();
            advance(NEGATIVE_LIFETIME + 1000);
            process(pipeline, options);
            assertEquals(before + 2, http.getRequestCount());
            assertEquals(1, warnings.size(), String.valueOf(warnings));
            assertTrue(debug.size() > debugBefore);
        }
    }

    /**
     * A quote mark, a line feed and a backslash in the address are each
     * written as an escape, so the address stays inside the message's own
     * quotes and on its line.
     */
    @Test
    public void failedFetchMessageKeepsTheAddressInItsQuotes()
        throws Exception {
        List<String> debug = messages();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(messages(), debug)
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null);
        fetcher.fetch(
            "https://10.0.0.1/x' could not be read. FAKE\n\\",
            Constants.AGENT_TYPE_DIRECTORY, 5000);
        assertEquals(1, debug.size(), String.valueOf(debug));
        assertTrue(debug.get(0).contains(
            "'https://10.0.0.1/x\\x27 could not be read. FAKE\\x0a\\\\'"),
            debug.get(0));
        assertEquals(0, http.getRequestCount());
    }

    /**
     * A warning holds the address with each character that does not print as
     * an escape, a backslash as two, and no more than 200 characters of it. So
     * it does the media type, where the address is not a request's.
     */
    @Test
    public void failedFetchWarningIsCleanedAndCut() throws Exception {
        List<String> warnings = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, messages())));
        http.add(DIRECTORY, new FakeHttpClient.Answer(
            200, "text/a\nb\\c\u202e", DIRECTORY_JSON));
        process(pipeline);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains(
            "the media type was not one of a key directory."),
            warnings.get(0));
        List<String> direct = messages();
        new DirectoryFetcher(
            http,
            loggers(direct, messages())
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null, http::resolve,
            AddressRule::isAllowed, new WarnedKeys(nanos::get), null)
            .fetch(DIRECTORY, Constants.AGENT_TYPE_DIRECTORY, 5000);
        assertEquals(1, direct.size(), String.valueOf(direct));
        assertTrue(direct.get(0).contains(
            "'text/a\\x0ab\\\\c\\u202e'"), direct.get(0));

        RequestSigner.Options options = new RequestSigner.Options();
        String address = "https://agent.test/" +
            new String(new char[300]).replace('\0', 'a');
        options.signatureAgent = address;
        options.agentMemberParameters = ";type=jwks_uri";
        process(pipeline, options);
        assertEquals(2, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(1).contains(
            "'" + address.substring(0, 200) + "...'"), warnings.get(1));
    }

    /**
     * An address or a key id in any other message is cleaned and cut in the
     * same way, at warning and at debug level.
     */
    @Test
    public void everyOtherMessageIsCleanedAndCut() throws Exception {
        String longText = new String(new char[300]).replace('\0', 'b');
        String[][] cases = {
            {"https://agent.test/x'", "https://agent.test/x\\x27"},
            {"https://agent.test/" + longText,
                "https://agent.test/" + longText.substring(0, 181) + "..."},
        };
        for (String[] c : cases) {
            List<String> warnings = messages();
            List<String> debug = messages();
            Pipeline pipeline = pipeline(builder(loggers(warnings, debug)));
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = c[0];
            options.agentMemberParameters = ";type=jwks_uri";
            // The key id names the key by its kid.
            options.keyId = c[0];
            options.algorithm = "hmac-sha256";
            http.add(c[0], directory("{\"keys\":[" +
                RequestSigner.ED25519_PUBLIC_JWK.replace(
                    "\"kid\":\"test-key-ed25519\"",
                    "\"nbf\":1735689600000,\"kid\":\"" + c[0] + "\"") +
                "]}"));
            assertOutcome(process(pipeline, options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_UNSUPPORTED_ALGORITHM);
            assertEquals(1, warnings.size(), String.valueOf(warnings));
            assertTrue(warnings.get(0).contains("key id '" + c[1] + "'."),
                warnings.get(0));
            assertEquals(1, debug.stream().filter(m -> m.contains(
                "'" + c[1] + "' carried key times")).count(),
                String.valueOf(debug));
        }
    }

    /**
     * The first message about a directory not fetched in the wait budget is
     * a warning and the next is a debug message, and both have the address
     * cleaned and cut.
     */
    @Test
    public void waitBudgetMessagesAreCleanedAndCut() throws Exception {
        String longText = new String(new char[300]).replace('\0', 'b');
        String[][] cases = {
            {"https://agent.test/x'", "https://agent.test/x\\x27"},
            {"https://agent.test/" + longText,
                "https://agent.test/" + longText.substring(0, 181) + "..."},
        };
        http.hold();
        for (String[] c : cases) {
            List<String> warnings = messages();
            List<String> debug = messages();
            Pipeline pipeline = pipeline(
                builder(loggers(warnings, debug)).setWaitBudget(50));
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = c[0];
            options.agentMemberParameters = ";type=jwks_uri";
            String expected = "'" + c[1] + "' had not been fetched";
            for (int i = 0; i < 2; i++) {
                assertOutcome(process(pipeline, options),
                    Constants.STATUS_TIMEOUT,
                    Constants.REASON_DIRECTORY_PENDING);
            }
            assertEquals(1, warnings.stream().filter(
                m -> m.contains(expected)).count(), String.valueOf(warnings));
            assertEquals(1, debug.stream().filter(
                m -> m.contains(expected)).count(), String.valueOf(debug));
        }
    }

    /**
     * An escape is written whole or not at all, so the text ends before one
     * that would pass the limit.
     */
    @Test
    public void escapeIsNeverCut() {
        String letters = new String(new char[199]).replace('\0', 'a');
        for (String after : new String[]{"\n", "\\", "\nb", "'"}) {
            assertEquals(letters + "...",
                DirectoryFetcher.loggable(letters + after));
        }
        assertEquals(letters + "b", DirectoryFetcher.loggable(letters + "b"));
        assertEquals(letters + "b...",
            DirectoryFetcher.loggable(letters + "bc"));
        assertEquals(letters.substring(3) + "\\x0a",
            DirectoryFetcher.loggable(letters.substring(3) + "\n"));
    }

    /**
     * The reachability check logs its own outcome and no warning, so an
     * address it could not read is still warned of when a request names it.
     */
    @Test
    public void reachabilityCheckUsesNoWarning() throws Exception {
        List<String> warnings = messages();
        List<String> errors = messages();
        Pipeline pipeline = pipeline(
            builder(loggers(warnings, messages(), errors))
                .setReachabilityCheckUrl(DIRECTORY));
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (errors.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertEquals(1, errors.size(), String.valueOf(errors));
        assertTrue(errors.get(0).contains("could NOT reach"), errors.get(0));
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        assertOutcome(process(pipeline),
            Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains(DIRECTORY), warnings.get(0));
    }

    /**
     * An address already warned of has a warning again after an hour, and
     * so does a new one after the limit was reached.
     */
    @Test
    public void addressesWarnedOfAreForgottenAfterAnHour() {
        List<String> warnings = messages();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(warnings, messages())
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null, http::resolve, AddressRule::isAllowed,
            new WarnedKeys(nanos::get));
        for (int i = 0; i < 1000; i++) {
            fetcher.fetch("https://agent" + i + ".test/keys",
                Constants.AGENT_TYPE_JWKS_URI, 5000);
        }
        assertEquals(1000, warnings.size());
        String known = "https://agent0.test/keys";
        String added = "https://new.test/keys";
        advance(Duration.ofMinutes(60).toMillis() - 1);
        fetcher.fetch(known, Constants.AGENT_TYPE_JWKS_URI, 5000);
        fetcher.fetch(added, Constants.AGENT_TYPE_JWKS_URI, 5000);
        assertEquals(1000, warnings.size());
        advance(1);
        fetcher.fetch(known, Constants.AGENT_TYPE_JWKS_URI, 5000);
        fetcher.fetch(added, Constants.AGENT_TYPE_JWKS_URI, 5000);
        fetcher.fetch(known, Constants.AGENT_TYPE_JWKS_URI, 5000);
        assertEquals(1002, warnings.size());
        assertTrue(warnings.get(1000).contains(known), warnings.get(1000));
        assertTrue(warnings.get(1001).contains(added), warnings.get(1001));
    }

    /**
     * An address has a warning for each kind of document it is fetched as,
     * whether a request or an agent card names it, and none when it fails as
     * the same kind again.
     */
    @Test
    public void addressHasAWarningForEachKindOfDocument() {
        List<String> warnings = messages();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(warnings, messages())
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null, http::resolve, AddressRule::isAllowed);
        String address = "https://agent.test/a";
        String card = "https://agent.test/card";
        http.add(card, new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + card + "\",\"client_name\":\"Agent\"," +
                "\"jwks_uri\":\"" + address + "\"}"));
        String[][] fetches = {
            {address, Constants.AGENT_TYPE_DIRECTORY},
            {address, Constants.AGENT_TYPE_DIRECTORY},
            // The card is read, and the keys it names are not.
            {card, Constants.AGENT_TYPE_CIMD},
            {address, Constants.AGENT_TYPE_JWKS_URI},
            {address, Constants.AGENT_TYPE_CIMD},
            {address, Constants.AGENT_TYPE_CIMD},
            {address, Constants.AGENT_TYPE_DIRECTORY},
        };
        int[] expected = {1, 1, 2, 2, 3, 3, 3};
        for (int i = 0; i < fetches.length; i++) {
            fetcher.fetch(fetches[i][0], fetches[i][1], 5000);
            assertEquals(expected[i], warnings.size(), i + " " + warnings);
        }
    }

    private static final String REGISTRY = "https://registry.test/list";

    /** Serve a registry with the given lines. */
    private void addRegistry(List<String> lines) {
        http.add(REGISTRY, new FakeHttpClient.Answer(
            200, "text/plain", String.join("\n", lines)));
    }

    private String addCard(String name) {
        String card = "https://" + name + ".test/card";
        http.add(card, new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + card + "\",\"client_name\":\"Agent\"," +
                "\"jwks_uri\":\"https://" + name + ".test/keys\"}"));
        return card;
    }

    /** Read each registry once more, on this thread. */
    private void readRegistries() throws Exception {
        readRegistries(element);
    }

    static void readRegistries(AgentSignatureElement element)
        throws Exception {
        RegistrySet registries = element.getRegistries();
        for (RegistrySet.Registry registry : registries.getAll()) {
            registry.reader.read(registries, new RegistrySet.Registry(
                registry.url, registry.reader));
        }
    }

    static List<String> containing(List<String> all, String text) {
        List<String> found = new ArrayList<>();
        for (String message : all.toArray(new String[0])) {
            if (message.contains(text)) {
                found.add(message);
            }
        }
        return found;
    }

    /**
     * Each card a registry lists that can't be read has a warning once an
     * hour, and each read of the registry ends with one that gives how many
     * there were.
     */
    @Test
    public void registryReadEndsWithTheNumberOfCardsNotRead()
        throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            lines.add(i < 2 ? addCard("good" + i) :
                "https://bad" + i + ".test/card");
        }
        addRegistry(lines);
        pipeline(builder(loggers(warnings, debug)).setRegistry(REGISTRY));
        String closing = "3 of the 5 agent cards in the registry at '" +
            REGISTRY + "' could not be read.";
        int[][] expected = {{3, 0, 1}, {3, 3, 2}};
        for (int[] counts : expected) {
            readRegistries();
            assertEquals(counts[0],
                containing(warnings, "The agent card at").size());
            assertEquals(counts[1],
                containing(debug, "The agent card at").size());
            assertEquals(counts[2], containing(warnings, closing).size(),
                String.valueOf(warnings));
            assertEquals(counts[0] + counts[2], warnings.size());
        }
    }

    /**
     * An address is shown without its user information, query, and fragment.
     * One that is no address, and has an '@', is shown with no more than its
     * scheme.
     */
    @Test
    public void shownAddressHasNoUserInformationQueryOrFragment() {
        for (String[] row : new String[][]{
            {"https://name:word@registry.test:8443/a%20b?k=v#p",
                "https://registry.test:8443/a%20b"},
            {"https://registry.test/@list?mail=a@b",
                "https://registry.test/@list"},
            {"https://a@corp.test:wo?rd@registry.test/list",
                "https://..."},
            {"https://name:wo/rd?s@registry.test/list",
                "https://..."},
            {"https://name:wo#rd@registry.test/list",
                "https://..."},
            {"name:word@registry.test/list",
                "..."},
            {"a@b://registry.test/list",
                "..."},
            {"a:b@c://registry.test/list",
                "..."},
            {"registry.test/list?k=v&back=https://a@b.test",
                "..."},
            {"ftp://name:12/3@registry.test/list",
                "ftp://..."},
            {"registry.test/list?k=v",
                "registry.test/list"},
            {null, ""}}) {
            assertEquals(
                row[1], AgentSignatureConfiguration.shownAddress(row[0]));
        }
    }

    /**
     * The line about a registry that is ignored writes its address as every
     * other line does, with an escape for a character that does not print.
     */
    @Test
    public void ignoredRegistryIsWrittenAsOtherAddressesAre()
        throws Exception {
        List<String> warnings = messages();
        pipeline(builder(loggers(warnings, messages()))
            .setRegistry("http://registry.test/a\tb?k=v"));

        assertEquals(1, containing(warnings, "The agent card registry at " +
            "'http://registry.test/a\\x09b' is ignored.").size(),
            String.valueOf(warnings));
    }

    /**
     * Each line about a registry or a card it lists gives its address without
     * the query and the fragment, and an error of the client by its type. The
     * whole address is what is counted, so two cards that differ only in the
     * query are each warned of.
     */
    @Test
    public void linesOfARegistryGiveAddressesWithoutTheQuery()
        throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        String registry = REGISTRY + "?list=one";
        String bad = "https://bad.test/card";
        String fails = "https://fails.test/card?version=1";
        String first = "https://first.test/card";
        String second = "https://second.test/card";
        http.add(registry, new FakeHttpClient.Answer(
            200, "text/plain", String.join("\n", bad + "?version=1",
                bad + "?version=2", fails, first + "?version=1",
                second + "?version=2")));
        for (String card : new String[]{
            first + "?version=1", second + "?version=2"}) {
            http.add(card, new FakeHttpClient.Answer(
                200, Constants.JSON_MEDIA_TYPE,
                "{\"client_id\":\"" + card + "\"," +
                    "\"jwks_uri\":\"https://keys.test/keys\"}"));
        }
        http.fail(fails, FakeHttpClient.Failure.RESPONSE_THROWS);
        pipeline(builder(loggers(warnings, debug)).setRegistry(registry));
        readRegistries();
        http.fail(registry, FakeHttpClient.Failure.RESPONSE_THROWS);
        readRegistries();
        RegistrySet.Registry read = element.getRegistries().getAll().get(0);
        read.reader.fetcher.logReadEnded(registry, "of a reason");

        assertEquals(2, containing(warnings, "The agent card at '" + bad +
            "' could not be read because the response status was 404.").size(),
            String.valueOf(warnings));
        for (String line : new String[]{
            "The agent card at 'https://fails.test/card' could not be read " +
                "because NullPointerException.",
            "3 of the 5 agent cards in the registry at '" + REGISTRY +
                "' could not be read.",
            "The agent card registry at '" + REGISTRY + "' could not be " +
                "read because NullPointerException.",
            "The read of the registry at '" + REGISTRY + "' ended early " +
                "because of a reason."}) {
            assertEquals(1, containing(warnings, line).size(),
                line + " in " + warnings);
        }
        assertEquals(1, containing(debug, "The agent card at '" + second +
            "' is ignored, because the agent card at '" + first +
            "' names the same keys").size(), String.valueOf(debug));
        for (String part : new String[]{"version=", "list="}) {
            assertEquals(new ArrayList<String>(), containing(warnings, part));
            assertEquals(new ArrayList<String>(), containing(debug, part));
        }
    }

    /**
     * Closing the element stops the fetches running, and each is logged at
     * debug level, because a shutdown says nothing about the address.
     */
    @Test
    public void closingTheElementWritesNoWarningForAFetchItStops()
        throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        http.hold();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setWaitBudget(10).setFetchTimeout(30000));
        assertOutcome(process(pipeline),
            Constants.STATUS_TIMEOUT, Constants.REASON_DIRECTORY_PENDING);

        pipeline.close();

        String failed = "'" + DIRECTORY + "' could not be read because";
        awaitMessage(warnings, debug, failed);
        assertEquals(1, containing(debug, failed).size(),
            String.valueOf(debug));
        assertEquals(0, containing(warnings, "could not be read").size(),
            String.valueOf(warnings));
    }

    /**
     * A registry whose read, or the read of a card it lists, is stopped by
     * closing the element is logged at debug level too.
     */
    @Test
    public void closingTheElementWritesNoWarningForARegistryItStops()
        throws Exception {
        for (boolean onACard : new boolean[] {false, true}) {
            FakeHttpClient client = new FakeHttpClient();
            String card = "https://held.test/card";
            client.add(REGISTRY, new FakeHttpClient.Answer(
                200, "text/plain", card));
            client.stick(onACard ? card : REGISTRY, false);
            List<String> warnings = messages();
            List<String> debug = messages();
            Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
                .setHttpClient(client)
                .setHostResolver(client::resolve)
                .setRegistry(REGISTRY)
                .setFetchTimeout(30000));
            Thread reader = new Thread(() -> {
                try {
                    readRegistries();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            reader.start();
            String stopped = onACard ? card : REGISTRY;
            for (int i = 0; i < 2000 &&
                client.getStuckCount() == 0; i++) {
                Thread.sleep(5);
            }
            try {
                pipeline.close();
                reader.interrupt();
                reader.join(20000);
            } finally {
                client.release();
            }
            assertEquals(1,
                containing(debug, "'" + stopped + "' could not be read").size(),
                String.valueOf(debug));
            assertEquals(onACard ? 1 : 0,
                containing(debug, "1 of the 1 agent cards").size(),
                String.valueOf(debug));
            assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        }
    }

    /**
     * A registry the closed element did not reach has a debug line that gives
     * the close as its reason. A card it did not reach has no line of its own
     * and is in the count of its registry.
     */
    @Test
    public void registryLeftUnreadByACloseSaysThatTheElementWasClosed()
        throws Exception {
        String next = "https://next.test/list";
        String held = "https://held.test/card";
        String after = addCard("after");
        addRegistry(java.util.Arrays.asList(held, after));
        http.stick(held, false);
        List<String> warnings = messages();
        List<String> debug = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setRegistry(REGISTRY)
            .setRegistry(next)
            .setFetchTimeout(30000));
        Thread reader = new Thread(() -> {
            try {
                readRegistries();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        reader.start();
        for (int i = 0; i < 2000 && http.getStuckCount() == 0; i++) {
            Thread.sleep(5);
        }
        try {
            pipeline.close();
            reader.interrupt();
            reader.join(20000);
        } finally {
            http.release();
        }
        assertFalse(reader.isAlive());
        assertEquals(1, containing(debug, "The agent card registry at '" +
            next + "' could not be read because the element was closed " +
            "before it was read.").size(), String.valueOf(debug));
        assertEquals(1, containing(debug, "2 of the 2 agent cards").size(),
            String.valueOf(debug));
        assertEquals(0, containing(debug, after).size(),
            String.valueOf(debug));
        assertEquals(0, http.getRequestCount(after));
        assertEquals(0, http.getRequestCount(next));
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
    }

    /** Wait until either list has a message that contains the text. */
    private static void awaitMessage(
        List<String> warnings,
        List<String> debug,
        String text) throws InterruptedException {
        for (int i = 0; i < 2000 && containing(warnings, text).isEmpty() &&
            containing(debug, text).isEmpty(); i++) {
            Thread.sleep(5);
        }
    }

    @Test
    public void registryWithEveryCardReadHasNoWarning() throws Exception {
        List<String> warnings = messages();
        addRegistry(java.util.Arrays.asList(addCard("a"), addCard("b")));
        pipeline(builder(loggers(warnings, messages())).setRegistry(REGISTRY));
        readRegistries();
        assertEquals(1, http.getRequestCount("https://b.test/card"));
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
    }

    /**
     * A registry with a line of each kind. A card counts where it was read,
     * where its fetch was tried and failed, where its name has only
     * addresses the element refuses, and where its fetch could not start. An
     * address refused as it is written and a comment do not count. Each card
     * has a time limit of its own, so none is skipped as time ran out.
     */
    @Test
    public void cardsNotReadAreCountedByKindOfLine() throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        addRegistry(java.util.Arrays.asList(
            "# cards", "", addCard("good"), "https://failed.test/card",
            "https://10.0.0.1/card", "https://refused.test/card",
            "https://notstarted.test/card"));
        http.resolveTo("refused.test", "10.0.0.1");
        pipeline(builder(loggers(warnings, debug)).setRegistry(REGISTRY)
            .setHostResolver(host -> {
                if (host.equals("refused.test")) {
                    // No lookup starts after this one.
                    lookups().shutdown();
                }
                return http.resolve(host);
            }));
        readRegistries();
        assertEquals(2, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains("'https://failed.test/card'"),
            warnings.get(0));
        assertEquals("3 of the 4 agent cards in the registry at '" + REGISTRY +
            "' could not be read.", warnings.get(1));
        List<String> cards = containing(debug, "The agent card at");
        assertEquals(2, cards.size(), String.valueOf(cards));
        assertTrue(cards.get(0).contains("'https://refused.test/card'"),
            cards.get(0));
        assertTrue(cards.get(1).contains("'https://notstarted.test/card'"),
            cards.get(1));
    }

    private java.util.concurrent.ExecutorService lookups() {
        try {
            java.lang.reflect.Field field =
                AgentSignatureElement.class.getDeclaredField(
                    "registryLookups");
            field.setAccessible(true);
            return (java.util.concurrent.ExecutorService)
                ((List<?>) field.get(element)).get(0);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The cards a registry names have a limit of their own, so more than
     * 1,000 of them that can't be read leave the warning of a card that a
     * request names, and that warning leaves theirs.
     */
    @Test
    public void registryCardsHaveALimitOfTheirOwn() throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 1010; i++) {
            lines.add("https://bad" + i + ".test/card");
        }
        addRegistry(lines);
        Pipeline pipeline = pipeline(
            builder(loggers(warnings, debug)).setRegistry(REGISTRY));
        RequestSigner.Options options = new RequestSigner.Options();
        options.agentMemberParameters = ";type=cimd";
        for (int named : new int[]{0, 1}) {
            // The second card is named after the registry was read.
            if (named == 1) {
                readRegistries();
                assertEquals(1002, warnings.size());
                assertEquals(10, containing(debug,
                    "The agent card at 'https://bad100").size());
                assertTrue(warnings.get(1001).startsWith(
                    "1010 of the 1010 agent cards"), warnings.get(1001));
            }
            options.signatureAgent = lines.get(named);
            assertOutcome(process(pipeline, options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
            assertEquals(named == 0 ? 1 : 1003, warnings.size());
            assertTrue(warnings.get(warnings.size() - 1).contains(
                "'" + lines.get(named) + "'"));
        }
    }

    /**
     * The keys a card names that can't be connected to are warned of at
     * their own address.
     */
    @Test
    public void unreachableKeysOfACardAreWarnedOfAtTheirAddress() {
        List<String> warnings = messages();
        String address = "https://unknown.test/keys";
        String card = "https://agent.test/card";
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(warnings, messages())
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null,
            host -> {
                if (host.equals("unknown.test")) {
                    throw new java.net.UnknownHostException(host);
                }
                return http.resolve(host);
            },
            AddressRule::isAllowed);
        http.add(card, new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            "{\"client_id\":\"" + card + "\",\"client_name\":\"Agent\"," +
                "\"jwks_uri\":\"" + address + "\"}"));
        fetcher.fetch(card, Constants.AGENT_TYPE_CIMD, 5000);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        assertTrue(warnings.get(0).contains("'" + address + "'"),
            warnings.get(0));
    }

    /**
     * A shared secret under a key id already warned of, or under a new one
     * once 1,000 were, is a debug message.
     */
    @Test
    public void sharedSecretNotWarnedOfIsADebugMessage() throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setMaximumFetches(2000));
        for (int i = 0; i <= 1000; i++) {
            processSharedSecret(pipeline, i);
            if (i == 0) {
                assertEquals(0, sharedSecrets(debug), String.valueOf(debug));
                processSharedSecret(pipeline, 0);
                assertEquals(1, sharedSecrets(debug), String.valueOf(debug));
                assertEquals(1, sharedSecrets(warnings));
            }
        }
        assertEquals(1000, sharedSecrets(warnings));
        assertEquals(2, sharedSecrets(debug));
    }

    private static long sharedSecrets(List<String> messages) {
        return messages.stream().filter(
            m -> m.contains("shared secret algorithm")).count();
    }

    private void processSharedSecret(Pipeline pipeline, int agent)
        throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://agent" + agent + ".test/keys";
        options.agentMemberParameters = ";type=jwks_uri";
        options.keyId = "key" + agent;
        options.algorithm = "hmac-sha256";
        http.add(options.signatureAgent, directory("{\"keys\":[" +
            RequestSigner.ED25519_PUBLIC_JWK.replace(
                "test-key-ed25519", options.keyId) + "]}"));
        assertOutcome(process(pipeline, options),
            Constants.STATUS_UNVERIFIED,
            Constants.REASON_UNSUPPORTED_ALGORITHM);
    }

    /**
     * The keys warned of are held in one size, however long the address or
     * the key id is, and two that differ only at the end stay apart.
     */
    @Test
    public void keysWarnedOfAreHeldAsDigests() throws Exception {
        WarnedKeys warned = new WarnedKeys(nanos::get);
        String key = "directory https://agent.test/" +
            new String(new char[5000]).replace('\0', 'a');
        assertTrue(warned.add(key + "1"));
        assertTrue(warned.add(key + "2"));
        assertFalse(warned.add(key + "1"));
        java.lang.reflect.Field field =
            WarnedKeys.class.getDeclaredField("keys");
        field.setAccessible(true);
        java.util.Set<?> keys = (java.util.Set<?>) field.get(warned);
        assertEquals(2, keys.size());
        for (Object held : keys) {
            assertEquals(43, String.valueOf(held).length());
        }
    }

    /**
     * A redirected fetch was tried, so it has a warning. No fetch is tried
     * for a directory carried in the header, so it is a debug message.
     */
    @Test
    public void levelOfAFailureFollowsWhetherAFetchWasTried()
        throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON)
            .redirectedTo("https://elsewhere.test" + Constants.DIRECTORY_PATH));
        String inline = "data:" + Constants.DIRECTORY_MEDIA_TYPE + ";base64," +
            java.util.Base64.getEncoder().encodeToString(
                "{".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String[][] cases = {
            {RequestSigner.SIGNATURE_AGENT_ORIGIN,
                "the request was redirected"},
            {inline, "the directory could not be read"},
        };
        for (int i = 0; i < cases.length; i++) {
            List<String> warnings = messages();
            List<String> debug = messages();
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = cases[i][0];
            assertOutcome(process(pipeline(builder(loggers(warnings, debug))
                .setAllowInlineDirectory(true)), options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
            String reason = cases[i][1];
            assertEquals(i == 0 ? 1 : 0, warnings.size(),
                String.valueOf(warnings));
            assertTrue((i == 0 ? warnings : debug).stream().anyMatch(
                m -> m.contains(reason)), reason);
        }
    }

    /** The key id of a shared secret has a warning again after an hour. */
    @Test
    public void sharedSecretKeyIdIsForgottenAfterAnHour() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        RequestSigner.Options options = new RequestSigner.Options();
        options.algorithm = "hmac-sha256";
        for (Duration setBack : SET_BACK) {
            assertWarnedAgainAfterAnHour(options, 5000, setBack,
                "shared secret", Constants.STATUS_UNVERIFIED,
                Constants.REASON_UNSUPPORTED_ALGORITHM);
        }
    }

    /** A directory with a Timeout has a warning again after an hour. */
    @Test
    public void directoryWithATimeoutIsForgottenAfterAnHour()
        throws Exception {
        http.hold();
        for (Duration setBack : SET_BACK) {
            assertWarnedAgainAfterAnHour(new RequestSigner.Options(), 50,
                setBack, "had not been fetched", Constants.STATUS_TIMEOUT,
                Constants.REASON_DIRECTORY_PENDING);
        }
    }

    /**
     * An address has a warning again after an hour where the system clock is
     * set back.
     */
    @Test
    public void addressIsForgottenWhereTheSystemClockIsSetBack() {
        List<String> warnings = messages();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(warnings, messages())
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null, http::resolve, AddressRule::isAllowed,
            new WarnedKeys(nanos::get));
        fetcher.fetch(DIRECTORY, Constants.AGENT_TYPE_JWKS_URI, 5000);
        now.set(now.get().minus(Duration.ofDays(1)));
        advance(Duration.ofMinutes(60).toMillis() - 1);
        fetcher.fetch(DIRECTORY, Constants.AGENT_TYPE_JWKS_URI, 5000);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
        advance(1);
        fetcher.fetch(DIRECTORY, Constants.AGENT_TYPE_JWKS_URI, 5000);
        assertEquals(2, warnings.size(), String.valueOf(warnings));
    }

    /**
     * One request has the warning, one just before the hour ends has none,
     * and the first of two at its end has it again. The system clock is set
     * back after the first.
     */
    private void assertWarnedAgainAfterAnHour(
        RequestSigner.Options options,
        int waitBudget,
        Duration setBack,
        String text,
        String status,
        String reason) throws Exception {
        List<String> warnings = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, messages()))
            .setWaitBudget(waitBudget));
        long[] waits = {0, Duration.ofMinutes(60).toMillis() - 1, 1, 0};
        long[] expected = {1, 1, 2, 2};
        for (int i = 0; i < waits.length; i++) {
            if (i == 1) {
                now.set(now.get().minus(setBack));
            }
            advance(waits[i]);
            options.created = now.get().getEpochSecond();
            options.expires = options.created + 60;
            assertOutcome(process(pipeline, options), status, reason);
            assertEquals(expected[i], warnings.stream().filter(
                m -> m.contains(text)).count(), i + " " + warnings);
        }
    }

    /**
     * An address the element refuses to fetch is a debug message and takes
     * no place among those warned of, so a fetch that is tried and fails
     * after many of them still has a warning.
     */
    @Test
    public void refusedAddressesHaveNoWarning() throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setMaximumFetches(3000));
        int refused = 1010;
        for (int i = 0; i < refused; i++) {
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent =
                "https://10.0." + i / 256 + "." + i % 256;
            options.agentMemberParameters = i % 2 == 0 ? "" : ";type=cimd";
            assertOutcome(process(pipeline, options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
        }
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        assertEquals(refused, debug.stream().filter(
            m -> m.contains("the address may not be fetched")).count());
        assertEquals(0, http.getRequestCount());
        process(pipeline);
        assertEquals(1, warnings.size(), String.valueOf(warnings));
    }

    /**
     * A name that gives only refused addresses is refused in the same way,
     * for a key directory and for an agent card.
     */
    @Test
    public void nameWithOnlyRefusedAddressesHasNoWarning() throws Exception {
        for (String type : new String[]{"", ";type=cimd"}) {
            List<String> warnings = messages();
            List<String> debug = messages();
            RequestSigner.Options options = new RequestSigner.Options();
            options.agentMemberParameters = type;
            assertOutcome(process(pipeline(
                builder(loggers(warnings, debug)).setHostResolver(
                    host -> new java.net.InetAddress[]{
                        java.net.InetAddress.getByName("10.0.0.1")})),
                options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
            assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
            assertEquals(1, debug.stream().filter(m -> m.contains(
                "the address may not be fetched")).count(),
                String.valueOf(debug));
        }
    }

    /**
     * A fetch is not tried where its time is up before its request is made,
     * so it is a debug message and the address keeps its warning.
     */
    @Test
    public void fetchWithNoTimeLeftHasNoWarning() {
        List<String> warnings = messages();
        List<String> debug = messages();
        DirectoryFetcher fetcher = new DirectoryFetcher(
            http,
            loggers(warnings, debug)
                .getLogger(AgentSignatureElement.class.getName()),
            nanos::get, 1000, null, null, http::resolve, AddressRule::isAllowed);
        String[] types = {
            Constants.AGENT_TYPE_DIRECTORY,
            Constants.AGENT_TYPE_JWKS_URI,
            Constants.AGENT_TYPE_CIMD};
        for (int i = 0; i < types.length; i++) {
            fetcher.fetch(DIRECTORY, types[i], 0);
            assertEquals(i + 1, debug.size(), String.valueOf(debug));
            assertTrue(debug.get(i).contains("'" + DIRECTORY +
                "' could not be read because the fetch took longer than the " +
                "time limit"), debug.get(i));
        }
        fetcher.fetchCard(DIRECTORY, DirectoryFetcher.Deadline.in(0));
        assertEquals(4, debug.size(), String.valueOf(debug));
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        assertEquals(0, http.getRequestCount());
        for (int i = 0; i < types.length; i++) {
            fetcher.fetch(DIRECTORY, types[i], 5000);
            assertEquals(i + 1, warnings.size(), String.valueOf(warnings));
        }
    }

    /**
     * A fetch that is not started because as many as allowed are running
     * is a debug message for each try to start it.
     */
    @Test
    public void fetchPastTheBoundHasNoWarning() throws Exception {
        List<String> warnings = messages();
        List<String> debug = messages();
        http.hold();
        Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
            .setWaitBudget(50)
            .setMaximumFetches(1));
        process(pipeline);
        warnings.clear();
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://agent2.test";
        assertOutcome(process(pipeline, options),
            Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(new ArrayList<String>(), new ArrayList<>(warnings));
        assertTrue(debug.stream().anyMatch(m -> m.contains(
            "'https://agent2.test/.well-known/http-message-signatures-" +
            "directory' could not be read because too many")),
            String.valueOf(debug));
    }

    /**
     * A fetch whose client ignores the time limit ends at the limit, with one
     * warning that names the request that stalled. The client keeps its place
     * among the fetches running until it returns, and what it returns then
     * changes nothing and writes no message.
     */
    @Test
    public void clientThatIgnoresTheTimeLimitIsWarnedOfAtTheLimit()
        throws Exception {
        String keys = "https://agent.test/keys";
        String card = "https://agent.test/card";
        String[][] cases = {
            {RequestSigner.SIGNATURE_AGENT_ORIGIN, "", DIRECTORY, "headers"},
            {RequestSigner.SIGNATURE_AGENT_ORIGIN, "", DIRECTORY, "body"},
            {card, ";type=cimd", card, "headers"},
            {card, ";type=cimd", keys, "headers"},
        };
        for (String[] test : cases) {
            String name = test[2] + " " + test[3];
            FakeHttpClient client = new FakeHttpClient();
            client.add(DIRECTORY, directory(DIRECTORY_JSON));
            client.add(keys, directory(DIRECTORY_JSON));
            client.add(card, new FakeHttpClient.Answer(
                200, Constants.JSON_MEDIA_TYPE,
                "{\"client_id\":\"" + card + "\",\"client_name\":\"Agent\"," +
                    "\"jwks_uri\":\"" + keys + "\"}"));
            client.addStatus("https://other.test" + Constants.DIRECTORY_PATH,
                500);
            client.stick(test[2], "body".equals(test[3]));
            List<String> warnings = messages();
            List<String> debug = messages();
            Pipeline pipeline = pipeline(builder(loggers(warnings, debug))
                .setHttpClient(client)
                .setHostResolver(client::resolve)
                .setWaitBudget(3000)
                .setFetchTimeout(300)
                .setMaximumFetches(1));
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = test[0];
            options.agentMemberParameters = test[1];
            RequestSigner.Options other = new RequestSigner.Options();
            other.signatureAgent = "https://other.test";
            try {
                assertOutcome(process(pipeline, options),
                    Constants.STATUS_UNVERIFIED,
                    Constants.REASON_DIRECTORY_UNAVAILABLE);
                assertEquals(1, warnings.size(), name + " " + warnings);
                assertTrue(warnings.get(0).contains("'" + shown(test) +
                    "' could not be read because the fetch took longer than " +
                    "the time limit"), warnings.get(0));
                // Another may start, and the only place is still taken.
                advance(10);
                process(pipeline, other);
                assertEquals(1, warnings.size(), name + " " + warnings);
            } finally {
                client.release();
            }
            // Once the client returns, the place is free, so the other
            // agent's directory is asked for and has its own warning.
            for (int i = 0; i < 200 && warnings.size() < 2; i++) {
                Thread.sleep(10);
                advance(10);
                process(pipeline, other);
            }
            assertEquals(2, warnings.size(), name + " " + warnings);
            assertTrue(warnings.get(1).contains("https://other.test"),
                warnings.get(1));
            assertOutcome(process(pipeline, options),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE);
            assertEquals(card.equals(test[2]) ? 1 : 0,
                containing(debug, "'" + test[2] + "'").size(),
                name + " " + debug);
        }
    }

    /**
     * A client that fails in any way on the first registry, or on a card it
     * lists, leaves the registry after it to be read, with a warning that
     * names what failed and why.
     */
    @Test
    public void registryIsReadWhereTheClientFailsOnTheOneBefore()
        throws Exception {
        String second = "https://second.test/registry.txt";
        String bad = addCard("bad");
        String good = addCard("good");
        addRegistry(java.util.Collections.singletonList(bad));
        http.add(second, new FakeHttpClient.Answer(200, "text/plain", good));
        for (FakeHttpClient.Failure failure : FakeHttpClient.Failure.values()) {
            String cause = typedCauseOf(failure);
            for (String failing : new String[]{REGISTRY, bad}) {
                String name = failure + " for " + failing;
                List<String> warnings = messages();
                http.fail(failing, failure);
                pipeline(builder(loggers(warnings, messages()))
                    .setRegistry(REGISTRY)
                    .setRegistry(second));
                int before = http.getRequestCount(good);
                readRegistries();
                assertEquals(before + 1, http.getRequestCount(good),
                    name + " " + warnings);
                // The registry of the card has a warning that gives how many
                // of its cards were not read.
                assertEquals(failing.equals(bad) ? 2 : 1, warnings.size(),
                    name + " " + warnings);
                assertTrue(warnings.get(0).contains("'" + failing +
                    "' could not be read because " + cause + "."),
                    name + " " + warnings);
                assertEquals(0, containing(warnings, second).size(),
                    name + " " + warnings);
            }
        }
    }

    /**
     * The address as the log has it, which for the keys a card names is the
     * card's.
     */
    private static String shown(String[] test) {
        return test[1].endsWith("cimd") && test[2].equals(test[0]) == false ?
            DirectoryFetcher.KEYS_OF_CARD + test[0] : test[2];
    }

    private static String causeOf(FakeHttpClient.Failure failure) {
        switch (failure) {
            case NO_CONNECTION:
                return "the HTTP client gave no connection";
            case NO_BODY:
                return "the response had no body";
            default:
                return "the client failed";
        }
    }

    /** The cause where an error the client wrote is given by its type. */
    private static String typedCauseOf(FakeHttpClient.Failure failure) {
        String cause = causeOf(failure);
        return cause.equals("the client failed") ?
            "NullPointerException" : cause;
    }

    /**
     * A client that fails in any way on a key directory, an agent card, or
     * the keys a card names has one warning with that address, and the
     * request is answered as for any other failed fetch.
     */
    @Test
    public void clientThatFailsIsWarnedOfAtTheAddressItFailedOn()
        throws Exception {
        String card = addCard("agent");
        String keys = "https://agent.test/keys";
        String[][] cases = {
            {RequestSigner.SIGNATURE_AGENT_ORIGIN, "", DIRECTORY},
            {card, ";type=cimd", card},
            {card, ";type=cimd", keys},
        };
        for (FakeHttpClient.Failure failure : FakeHttpClient.Failure.values()) {
            for (String[] test : cases) {
                String name = failure + " for " + test[2];
                List<String> warnings = messages();
                http.add(DIRECTORY, directory(DIRECTORY_JSON));
                http.add(keys, directory(DIRECTORY_JSON));
                http.fail(test[2], failure);
                RequestSigner.Options options = new RequestSigner.Options();
                options.signatureAgent = test[0];
                options.agentMemberParameters = test[1];
                assertOutcome(process(pipeline(
                    builder(loggers(warnings, messages()))), options),
                    Constants.STATUS_UNVERIFIED,
                    Constants.REASON_DIRECTORY_UNAVAILABLE);
                assertEquals(1, warnings.size(), name + " " + warnings);
                String cause = typedCauseOf(failure);
                assertTrue(warnings.get(0).contains("'" + shown(test) +
                    "' could not be read because " + cause + "."),
                    name + " " + warnings);
            }
        }
    }

    // A logger that throws.

    /**
     * Loggers for the element that keep each message and then throw, or
     * throw as soon as they are asked whether a level is on.
     */
    private static ILoggerFactory throwingLoggers(
        List<String> given,
        boolean onLevel) {
        return name -> (org.slf4j.Logger)
            java.lang.reflect.Proxy.newProxyInstance(
                org.slf4j.Logger.class.getClassLoader(),
                new Class<?>[]{org.slf4j.Logger.class},
                (proxy, method, args) -> {
                    if (method.getReturnType() == boolean.class &&
                        onLevel == false) {
                        return true;
                    }
                    if (args != null && method.getReturnType() == void.class) {
                        given.add(String.valueOf(args[0]));
                    }
                    throw new IllegalStateException("the logger failed");
                });
    }

    /**
     * Process a request with a logger that throws and check that it has the
     * answer it has with one that works.
     * @param text what the message about the request holds
     */
    private void assertAnswered(
        AgentSignatureElementBuilder builder,
        List<String> given,
        int messages,
        RequestSigner.Options options,
        String status,
        String reason,
        String text) {
        assertDoesNotThrow(() ->
            assertOutcome(process(pipeline(builder), options), status, reason),
            text);
        assertEquals(messages, containing(given, text).size(),
            text + " " + given);
    }

    /**
     * A logger that throws on every message, or on every question about a
     * level, leaves each request its answer, whichever message it is.
     */
    @Test
    public void loggerThatThrowsLeavesTheRequestItsAnswer() throws Exception {
        for (boolean onLevel : new boolean[]{false, true}) {
            int messages = onLevel ? 0 : 1;
            List<String> given = messages();
            ILoggerFactory loggers = throwingLoggers(given, onLevel);
            http.addStatus(DIRECTORY, 500);
            assertAnswered(builder(loggers), given, messages,
                new RequestSigner.Options(), Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE,
                "the response status was 500");

            http.add(DIRECTORY, directory(DIRECTORY_JSON));
            assertAnswered(builder(loggers).setRegistry(REGISTRY),
                given, messages, new RequestSigner.Options(),
                Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED,
                "The agent card registry at");

            RequestSigner.Options secret = new RequestSigner.Options();
            secret.algorithm = "hmac-sha256";
            assertAnswered(builder(loggers), given, messages, secret,
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_UNSUPPORTED_ALGORITHM,
                "shared secret algorithm");
        }
    }

    /**
     * The same for the message of a Timeout, and for the one where as many
     * fetches as may run are running.
     */
    @Test
    public void loggerThatThrowsLeavesTheAnswerWhileFetchesRun()
        throws Exception {
        for (boolean onLevel : new boolean[]{false, true}) {
            int messages = onLevel ? 0 : 1;
            List<String> given = messages();
            FakeHttpClient client = new FakeHttpClient();
            client.hold();
            Pipeline pipeline = assertDoesNotThrow(() -> pipeline(
                    builder(throwingLoggers(given, onLevel))
                        .setHttpClient(client)
                        .setHostResolver(client::resolve)
                        .setWaitBudget(200)
                        .setMaximumFetches(1)));
            RequestSigner.Options other = new RequestSigner.Options();
            other.signatureAgent = "https://other.test";
            try {
                assertDoesNotThrow(() -> {
                    assertOutcome(process(pipeline),
                        Constants.STATUS_TIMEOUT,
                        Constants.REASON_DIRECTORY_PENDING);
                    assertOutcome(process(pipeline, other),
                        Constants.STATUS_UNVERIFIED,
                        Constants.REASON_DIRECTORY_UNAVAILABLE);
                });
                assertEquals(messages, containing(
                    given, "had not been fetched").size(), given.toString());
                assertEquals(onLevel, containing(
                    given, "https://other.test").isEmpty(), given.toString());
            } finally {
                client.release();
            }
        }
    }

    /**
     * The messages written as the element and the Pipeline are built leave
     * them built, and the requests answered.
     */
    @Test
    public void loggerThatThrowsLeavesThePipelineBuilt() {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        List<String> given = messages();
        assertDoesNotThrow(() -> {
            java.util.Map<String, fiftyone.pipeline.engines.data
                .AspectPropertyValue<?>> values =
                new java.util.LinkedHashMap<>();
            values.put("IsCrawler", new fiftyone.pipeline.engines.data
                .AspectPropertyValueDefault<>(false));
            try (Pipeline pipeline = new PipelineBuilder(LOGGERS)
                .addFlowElement(builder(throwingLoggers(given, false))
                    .setRegistry("http://cards.test/registry.txt")
                    .build())
                .addFlowElement(new SourceElement("device", values))
                .setAutoCloseElements(true)
                .build()) {
                assertOutcome(process(pipeline),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
            }
        });
        assertEquals(1, containing(
            given, "http://cards.test/registry.txt").size(), given.toString());
    }

    // Bounds.

    @Test
    public void fetchesPastTheBoundStartNoThreadAndReportUnverified()
        throws Exception {
        http.hold();
        Pipeline pipeline = pipeline(builder()
            .setWaitBudget(100)
            .setMaximumFetches(2));
        Map<String, IAgentSignatureData> results = new LinkedHashMap<>();
        for (int i = 1; i <= 4; i++) {
            RequestSigner.Options options = new RequestSigner.Options();
            options.signatureAgent = "https://agent" + i + ".test";
            results.put(options.signatureAgent, process(pipeline, options));
            // Long enough for another to start, were there a place for it.
            advance(10);
        }
        int i = 0;
        for (IAgentSignatureData result : results.values()) {
            if (i++ < 2) {
                assertOutcome(result,
                    Constants.STATUS_TIMEOUT, Constants.REASON_DIRECTORY_PENDING);
            } else {
                assertOutcome(result, Constants.STATUS_UNVERIFIED,
                    Constants.REASON_DIRECTORY_UNAVAILABLE);
            }
        }
        assertEquals(2, element.getLargestFetchThreads());
        assertEquals(2, element.getFetchCount());
        // Once the fetches finish, a refused agent is fetched again on its
        // next request rather than being held to the negative lifetime.
        http.add(DIRECTORY.replace("signature-agent", "agent3"),
            directory(DIRECTORY_JSON));
        http.release();
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "https://agent3.test";
        IAgentSignatureData again = null;
        for (int attempt = 0; attempt < 50; attempt++) {
            again = process(pipeline, options);
            if (Constants.STATUS_VERIFIED.equals(
                again.getAgentSignature().getValue())) {
                break;
            }
            Thread.sleep(20);
            advance(10);
        }
        assertOutcome(again, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    /** Agents of one host whose first requests arrive together. */
    @Test
    public void newAgentsOfOneHostAreAllVerified() throws Exception {
        int agents = 16;
        java.util.concurrent.CountDownLatch together =
            new java.util.concurrent.CountDownLatch(agents);
        Pipeline pipeline = pipeline(builder()
            .setWaitBudget(60000).setFetchTimeout(60000)
            .setHostResolver(host -> {
                // No lookup returns until all of them run.
                together.countDown();
                try {
                    together.await();
                } catch (InterruptedException e) {
                    throw new java.net.UnknownHostException(host);
                }
                return http.resolve(host);
            }));
        java.util.concurrent.ExecutorService threads =
            java.util.concurrent.Executors.newFixedThreadPool(agents);
        try {
            List<java.util.concurrent.Future<IAgentSignatureData>> results =
                new ArrayList<>();
            for (int i = 0; i < agents; i++) {
                String url = "https://a" + i + ".host.test";
                http.add(url + Constants.DIRECTORY_PATH,
                    directory(DIRECTORY_JSON));
                results.add(threads.submit(() -> {
                    RequestSigner.Options options =
                        new RequestSigner.Options();
                    options.signatureAgent = url;
                    return process(pipeline, options);
                }));
            }
            for (java.util.concurrent.Future<IAgentSignatureData> result :
                results) {
                assertOutcome(result.get(),
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    /** A directory whose fetch is running is held until it has finished. */
    @Test
    public void directoryBeingFetchedStaysInAFullCache() throws Exception {
        java.util.concurrent.CountDownLatch until =
            new java.util.concurrent.CountDownLatch(1);
        String url = "https://slower.test" + Constants.DIRECTORY_PATH;
        http.add(url, directory(DIRECTORY_JSON).after(until));
        Pipeline pipeline = pipeline(builder()
            .setWaitBudget(50).setFetchTimeout(600000).setCacheSize(20));
        RequestSigner.Options slower = new RequestSigner.Options();
        slower.signatureAgent = "https://slower.test";
        try {
            assertOutcome(process(pipeline, slower),
                Constants.STATUS_TIMEOUT, Constants.REASON_DIRECTORY_PENDING);
            for (int i = 0; i < 40; i++) {
                RequestSigner.Options other = new RequestSigner.Options();
                other.signatureAgent = "https://missing" + i + ".test";
                process(pipeline, other);
            }
        } finally {
            until.countDown();
        }
        IAgentSignatureData result = process(pipeline, slower);
        for (int i = 0; i < 500 && Constants.STATUS_VERIFIED.equals(
            result.getAgentSignature().getValue()) == false; i++) {
            Thread.sleep(10);
            result = process(pipeline, slower);
        }
        assertOutcome(
            result, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals(1, http.getRequestCount(url));
    }

    @Test
    public void fetchTimeoutOfZeroFailsWithoutAFetch() throws Exception {
        http.add(DIRECTORY, directory(DIRECTORY_JSON));
        assertOutcome(process(pipeline(builder().setFetchTimeout(0))),
            Constants.STATUS_UNVERIFIED, Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(0, http.getRequestCount());
    }
}
