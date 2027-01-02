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

package fiftyone.pipeline.did;

import com.swancommunity.owid.OwidException;
import com.swancommunity.owid.Version;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import static fiftyone.pipeline.did.FodIdTestFactory.canonicalPayload;
import static fiftyone.pipeline.did.FodIdTestFactory.canonicalPayloadWithSection;
import static fiftyone.pipeline.did.FodIdTestFactory.canonicalRandomPayload;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link DidClient} with the network stood in for by a recording
 * transport. Three signing keys, one per week, stand in for the cloud's
 * published schedule.
 */
public class DidClientTests {

    private static final String ENDPOINT = "https://example.test/api/v4/";
    private static final String TEST_LICENCE = "TESTKEYNOTREALABCDEFGHIJ1234";
    private static final String TEST_LICENCE_LAST_FOUR = "1234";
    /** What replaces a License Key, sealed result or transaction. */
    private static final String HIDDEN = "[hidden]";
    private static final Instant WEEK1 = Instant.parse("2026-08-03T00:00:00Z");
    private static final Instant WEEK2 = WEEK1.plus(Duration.ofDays(7));
    private static final Instant WEEK3 = WEEK2.plus(Duration.ofDays(7));
    private static final Instant WEEK4 = WEEK3.plus(Duration.ofDays(7));

    // Offsets either side of a key boundary, chosen far apart so that each
    // one is plainly on its own side of the tolerance whatever the
    // tolerance is set to.
    private static final Duration JUST_INSIDE = Duration.ofMinutes(1);
    private static final Duration WELL_OUTSIDE = Duration.ofHours(1);

    private FodIdTestFactory key1;
    private FodIdTestFactory key2;
    private FodIdTestFactory key3;
    private FakeTransport transport;
    private MutableClock clock;
    private DidClient client;
    /** A genuine identifier as a page sends it, signed with key2. */
    private String validDid;

    @Before
    public void init() throws OwidException {
        key1 = new FodIdTestFactory();
        key2 = new FodIdTestFactory();
        key3 = new FodIdTestFactory();
        transport = new FakeTransport();
        validDid = key2.fodIdAt(canonicalPayload(), WEEK2).asBase64Url();
        clock = new MutableClock(WEEK2.plus(Duration.ofDays(1)));
        client = DidClient.builder("resource")
            .licenseKey("licence")
            .endpoint(ENDPOINT)
            .transport(transport)
            .clock(clock)
            .build();
    }

    // ----- Construction -----

    @Test
    public void builder_RejectsBlankResourceKey() {
        assertThrows(IllegalArgumentException.class,
            () -> DidClient.builder(" "));
        assertThrows(IllegalArgumentException.class,
            () -> new DidClient(null));
    }

    @Test
    public void endpoint_IsNormalisedToOneTrailingSlash() {
        assertEquals("https://host/api/v4/",
            DidClient.resolveEndpoint("https://host/api/v4"));
        assertEquals("https://host/api/v4/",
            DidClient.resolveEndpoint("https://host/api/v4///"));
        assertEquals("https://host/api/v4/",
            DidClient.resolveEndpoint(" https://host/api/v4/ "));
        assertEquals(ENDPOINT,
            new DidClient("resource", null, ENDPOINT).getEndpoint());
    }

    @Test
    public void endpoint_DefaultsToTheCloudOrTheEnvironment() {
        String fromEnvironment =
            System.getenv(DidClient.CLOUD_ENDPOINT_VARIABLE);
        String expected = fromEnvironment == null
            || fromEnvironment.trim().isEmpty()
            ? DidClient.DEFAULT_ENDPOINT
            : DidClient.resolveEndpoint(fromEnvironment);
        assertEquals(expected, DidClient.resolveEndpoint(null));
        assertEquals(expected, DidClient.resolveEndpoint(""));
    }

    /**
     * The deprecated name of the endpoint variable is read when the new
     * name is unset or blank, and the new name wins when both are set.
     */
    @Test
    public void endpoint_ReadsTheDeprecatedVariableWhenTheNewOneIsUnset() {
        Map<String, String> environment = new HashMap<>();
        environment.put("FOD_CLOUD_API_URL", "https://old.example/api/v4");
        assertEquals("https://old.example/api/v4/",
            DidClient.resolveEndpoint(null, environment::get));
        environment.put(DidClient.CLOUD_ENDPOINT_VARIABLE, " ");
        assertEquals("https://old.example/api/v4/",
            DidClient.resolveEndpoint(null, environment::get));
        environment.put(DidClient.CLOUD_ENDPOINT_VARIABLE,
            "https://new.example/api/v4/");
        assertEquals("https://new.example/api/v4/",
            DidClient.resolveEndpoint(null, environment::get));
        assertEquals(DidClient.DEFAULT_ENDPOINT,
            DidClient.resolveEndpoint(null, name -> null));
    }

    @Test
    public void licenseKey_BlankCountsAsNone() {
        assertFalse(new DidClient("resource", " ", ENDPOINT).hasLicenseKey());
        assertTrue(client.hasLicenseKey());
    }

    /**
     * The builder's licenseKey sets the License Key a redeem sends, and
     * hasLicenseKey reports it.
     */
    @Test
    public void licenseKey_IsSentAndReported() throws Exception {
        DidClient named = DidClient.builder("resource")
            .licenseKey("newname")
            .endpoint(ENDPOINT).transport(transport).build();
        transport.queue(200, "{\"context\":\"unreadable\"}");

        named.redeem(validDid, "sealed", null).join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertTrue(form, form.contains("&license=newname"));
        assertTrue(named.hasLicenseKey());
        assertFalse(DidClient.builder("resource").endpoint(ENDPOINT)
            .transport(transport).build().hasLicenseKey());
    }

    /**
     * The builder's licenceKey and the client's hasLicenceKey, deprecated
     * aliases of licenseKey and hasLicenseKey, act as those do.
     *
     * @deprecated Calls the deprecated aliases, so it is removed with them.
     */
    @Test
    @Deprecated
    public void licenceKey_DeprecatedAliasesStillWork() throws Exception {
        DidClient old = DidClient.builder("resource")
            .licenceKey("oldname")
            .endpoint(ENDPOINT).transport(transport).build();
        transport.queue(200, "{\"context\":\"unreadable\"}");

        old.redeem(validDid, "sealed", null).join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertTrue(form, form.contains("&license=oldname"));
        assertTrue(old.hasLicenceKey());
        assertTrue(old.hasLicenseKey());
        DidClient none = DidClient.builder("resource")
            .licenceKey(" ")
            .endpoint(ENDPOINT).transport(transport).build();
        assertFalse(none.hasLicenceKey());
    }

    // ----- Public keys -----

    @Test
    public void publicKeys_ReadsStartsAtAndIgnoresWeekStart() throws Exception {
        transport.queue(200, keyList("startsAt", true));

        List<SigningKey> keys = client.publicKeys().join();

        assertEquals(3, keys.size());
        assertEquals(WEEK1, keys.get(0).getStartsAt());
        assertEquals(WEEK2, keys.get(1).getStartsAt());
        assertEquals(WEEK3, keys.get(2).getStartsAt());
        assertEquals(key1.publicPem, keys.get(0).getPublicKeyPem());
        assertEquals(key3.publicPem, keys.get(2).getPublicKeyPem());

        HttpTransport.Request request = transport.last();
        assertEquals("GET", request.getMethod());
        assertEquals(ENDPOINT + "id/key/resource", request.getUrl());
        assertTrue(request.getHeaders().get("User-Agent")
            .startsWith("pipeline.did/"));
    }

    @Test
    public void publicKeys_FallsBackToCreated() throws Exception {
        transport.queue(200, keyList("created", false));

        List<SigningKey> keys = client.publicKeys().join();

        assertEquals(WEEK1, keys.get(0).getStartsAt());
        assertEquals(WEEK3, keys.get(2).getStartsAt());
    }

    @Test
    public void publicKeys_SortsByStart() throws Exception {
        JSONArray reversed = new JSONArray();
        reversed.put(keyEntry("startsAt", WEEK3, key3));
        reversed.put(keyEntry("startsAt", WEEK1, key1));
        reversed.put(keyEntry("startsAt", WEEK2, key2));
        transport.queue(200, reversed.toString());

        List<SigningKey> keys = client.publicKeys().join();

        assertEquals(WEEK1, keys.get(0).getStartsAt());
        assertEquals(WEEK2, keys.get(1).getStartsAt());
        assertEquals(WEEK3, keys.get(2).getStartsAt());
    }

    @Test
    public void publicKeys_SecondCallUsesTheCache() throws Exception {
        transport.queue(200, keyList("startsAt", false));

        List<SigningKey> first = client.publicKeys().join();
        List<SigningKey> second = client.publicKeys().join();

        assertSame(first, second);
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void publicKeys_FirstFetchFailureFailsTheFuture() {
        transport.queue(500, "down");

        DidHttpException error =
            failure(DidHttpException.class, client.publicKeys());

        assertEquals(500, error.getStatusCode());
        assertEquals("down", error.getBody());
    }

    @Test
    public void publicKeys_UnreadableListFailsTheFuture() {
        transport.queue(200, "[{\"publicKey\":\"x\"}]");

        failure(DidHttpException.class, client.publicKeys());
    }

    @Test
    public void publicKeyFor_ReturnsTheKeyInForce() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(3)));

        SigningKey key = client.publicKeyFor(fodId).join();

        assertEquals(WEEK2, key.getStartsAt());
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void publicKeyFor_RefetchesWhenDateIsBeyondTheNewestStart()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        transport.queue(200, keyList("startsAt", false));
        client.publicKeys().join();
        FodId fodId = key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(Duration.ofDays(8)));

        SigningKey key = client.publicKeyFor(fodId).join();

        assertEquals(WEEK3, key.getStartsAt());
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void publicKeyFor_DoesNotRefetchStraightAfterTheFirstFetch()
            throws Exception {
        // A list fetched for this very call cannot get better by fetching
        // again, so a date the fresh list does not reach costs one use,
        // not two.
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(Duration.ofDays(8)));

        SigningKey key = client.publicKeyFor(fodId).join();

        assertEquals(WEEK3, key.getStartsAt());
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void publicKeyFor_DoesNotRefetchForADateBeforeTheSchedule()
            throws Exception {
        // Only a date at or near the end of the held keys causes a fetch,
        // so an early date, forged or not, costs no request.
        transport.queue(200, keyList("startsAt", false));
        client.publicKeys().join();
        FodId fodId = key1.fodIdAt(
            canonicalPayload(), WEEK1.minus(Duration.ofDays(1)));

        SigningKey key = client.publicKeyFor(fodId).join();

        assertNull(key);
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void publicKeyFor_RefetchesWhenTheListIsADayOld()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));

        client.publicKeyFor(fodId).join();
        clock.advance(Duration.ofHours(25));
        client.publicKeyFor(fodId).join();

        assertEquals(2, transport.requests.size());
    }

    @Test
    public void publicKeyFor_DoesNotRefetchWithinADay() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));

        client.publicKeyFor(fodId).join();
        clock.advance(Duration.ofHours(23));
        client.publicKeyFor(fodId).join();

        assertEquals(1, transport.requests.size());
    }

    @Test
    public void publicKeyFor_RefetchFailureFailsTheFuture()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));
        client.publicKeyFor(fodId).join();
        clock.advance(Duration.ofHours(25));

        // Nothing queued, so the refetch fails with an I/O error.
        IOException error =
            failure(IOException.class, client.publicKeyFor(fodId));

        assertTrue(error.getMessage().contains("Nothing queued"));
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void publicKeys_ConcurrentCallersShareOneFetch() {
        // The transport answers only when this test says so, so both
        // calls are certainly in flight at the same time. Nothing joins
        // a future before the answer is given, so nothing waits here.
        HeldTransport held = new HeldTransport();
        DidClient shared = DidClient.builder("resource")
            .endpoint(ENDPOINT).transport(held).clock(clock).build();

        CompletableFuture<List<SigningKey>> first = shared.publicKeys();
        CompletableFuture<List<SigningKey>> second = shared.publicKeys();

        assertEquals(1, held.requests.size());
        assertFalse(first.isDone());
        assertFalse(second.isDone());

        held.answer(200, keyList("startsAt", false));

        assertSame(first.join(), second.join());
        // The fetch is over, so the next caller is answered from the
        // held list rather than from a fetch that is no longer running.
        assertSame(first.join(), shared.publicKeys().join());
        assertEquals(1, held.requests.size());
    }

    @Test
    public void publicKeys_AFailedSharedFetchFailsEveryCallerWaiting() {
        HeldTransport held = new HeldTransport();
        DidClient shared = DidClient.builder("resource")
            .endpoint(ENDPOINT).transport(held).clock(clock).build();

        CompletableFuture<List<SigningKey>> first = shared.publicKeys();
        CompletableFuture<List<SigningKey>> second = shared.publicKeys();
        held.fail(new IOException("the cloud could not be reached"));

        failure(IOException.class, first);
        failure(IOException.class, second);

        // Nothing is held, so the next caller starts a fetch of its own
        // rather than being given the failed one.
        CompletableFuture<List<SigningKey>> third = shared.publicKeys();
        assertEquals(2, held.requests.size());
        held.answer(200, keyList("startsAt", false));
        assertEquals(3, third.join().size());
    }

    // ----- Where the held keys stop -----

    @Test
    public void publicKeys_ReadsEndsAtWhereTheCloudSendsIt() throws Exception {
        JSONObject nullEnd = keyEntry("startsAt", WEEK2, key2);
        nullEnd.put("endsAt", JSONObject.NULL);
        transport.queue(200, list(
            keyEntry("startsAt", WEEK1, key1),
            nullEnd,
            keyEntry(WEEK3, WEEK4, key3)));

        List<SigningKey> keys = client.publicKeys().join();

        assertNull(keys.get(0).getEndsAt());
        assertNull(keys.get(1).getEndsAt());
        assertEquals(WEEK4, keys.get(2).getEndsAt());
    }

    @Test
    public void publicKeys_AnEndNotAfterTheStartIsUnreadable()
            throws Exception {
        transport.queue(200, list(keyEntry(WEEK2, WEEK2, key2)));

        failure(DidHttpException.class, client.publicKeys());
        assertThrows(IllegalArgumentException.class,
            () -> new SigningKey(WEEK2, key2.publicPem, WEEK1));

        // A later answer holding one such entry is refused whole, so its
        // good entry is not merged either.
        transport.queue(200, startedList());
        transport.queue(200, list(
            keyEntry(WEEK3, WEEK4, key3), keyEntry(WEEK4, WEEK4, key3)));
        client.publicKeys().join();
        failure(DidHttpException.class, client.verifySignatureDetailed(
            key3.fodIdAt(canonicalPayload(), WEEK3.plus(WELL_OUTSIDE))));
        assertEquals(2, client.publicKeys().join().size());
    }

    @Test
    public void verifySignature_InsideTheHeldPeriodMakesNoRequest()
            throws Exception {
        // The newest key held ends days away, so every identifier dated
        // before that end, less the tolerance, is checked with no request.
        transport.queue(200, startedList());
        Instant[] dates = {
            WEEK2.plus(Duration.ofHours(1)),
            WEEK2.plus(Duration.ofDays(1)),
            WEEK2.plus(Duration.ofDays(3)),
            WEEK2.plus(Duration.ofDays(5)),
            WEEK3.minus(DidClient.BOUNDARY_TOLERANCE)
                .minus(Duration.ofMinutes(1)),
        };

        for (Instant date : dates) {
            assertEquals(DidClient.SignatureCheck.VERIFIED,
                client.verifySignatureDetailed(
                    key2.fodIdAt(canonicalPayload(), date)).join());
        }

        assertEquals(1, transport.requests.size());
    }

    @Test
    public void verifySignature_AtTheEndLessTheToleranceFetchesNewerKeys()
            throws Exception {
        // One fetch, asking for the newest key held and newer ones only.
        // Its answer brings the next key, which signed the identifier.
        transport.queue(200, startedList());
        transport.queue(200, list(
            keyEntry(WEEK2, WEEK3, key2), keyEntry(WEEK3, WEEK4, key3)));
        client.publicKeys().join();
        FodId fodId = key3.fodIdAt(
            canonicalPayload(), WEEK3.minus(DidClient.BOUNDARY_TOLERANCE));

        assertEquals(DidClient.SignatureCheck.VERIFIED,
            client.verifySignatureDetailed(fodId).join());

        assertEquals(2, transport.requests.size());
        assertEquals(
            ENDPOINT + "id/key/resource?datetime=2026-08-10T00%3A00%3A00Z",
            transport.last().getUrl());
        List<SigningKey> keys = client.publicKeys().join();
        assertEquals(3, keys.size());
        assertEquals(WEEK4, keys.get(2).getEndsAt());
    }

    @Test
    public void verifySignature_ListWithoutEndsAndWithFutureKeysMakesNoRequest()
            throws Exception {
        // The shape of a cloud that sends no end and publishes keys before
        // they start. The held keys stop at the newest start, which is
        // days ahead, so a current identifier needs no request.
        transport.queue(200, keyList("startsAt", false));
        client.publicKeys().join();

        assertTrue(client.verifySignature(key2.fodIdAt(
            canonicalPayload(), clock.instant().minus(Duration.ofHours(1))))
            .join());
        assertTrue(client.verifySignature(key2.fodIdAt(
            canonicalPayload(), clock.instant())).join());

        assertEquals(1, transport.requests.size());
    }

    @Test
    public void verifySignature_AfterTheEndWithNothingNewerFetchesOnceAMinute()
            throws Exception {
        // No newer key is published, so both dates stay uncovered. Only the
        // first lookup inside the minute fetches, and each answer is the one
        // for a date no held key covers, never a signature failure.
        transport.queue(200, startedList());
        transport.queue(200, list(keyEntry(WEEK2, WEEK3, key2)));
        transport.queue(200, list(keyEntry(WEEK2, WEEK3, key2)));
        client.publicKeys().join();
        FodId first = key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(WELL_OUTSIDE));
        FodId second = key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(Duration.ofDays(1)));

        assertEquals(DidClient.SignatureCheck.NO_KEY_COVERS_DATE,
            client.verifySignatureDetailed(first).join());
        assertEquals(DidClient.SignatureCheck.NO_KEY_COVERS_DATE,
            client.verifySignatureDetailed(second).join());
        assertNull(client.publicKeyFor(second).join());
        assertEquals(2, transport.requests.size());

        // Once the minute has passed, the next lookup asks again.
        clock.advance(DidClient.REFETCH_INTERVAL);
        assertEquals(DidClient.SignatureCheck.NO_KEY_COVERS_DATE,
            client.verifySignatureDetailed(second).join());
        assertEquals(3, transport.requests.size());
    }

    @Test
    public void verifySignature_CallersAtTheEndShareOneFetch()
            throws Exception {
        // The second caller waits on the fetch the first started, rather
        // than being held back by the once a minute limit and answered from
        // the list that lacks the key.
        HeldTransport held = new HeldTransport();
        DidClient shared = DidClient.builder("resource")
            .endpoint(ENDPOINT).transport(held).clock(clock).build();
        CompletableFuture<List<SigningKey>> keys = shared.publicKeys();
        held.answer(200, startedList());
        keys.join();
        FodId fodId = key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(WELL_OUTSIDE));

        CompletableFuture<DidClient.SignatureCheck> first =
            shared.verifySignatureDetailed(fodId);
        CompletableFuture<DidClient.SignatureCheck> second =
            shared.verifySignatureDetailed(fodId);

        assertEquals(2, held.requests.size());
        assertFalse(first.isDone());
        assertFalse(second.isDone());
        held.answer(200, list(
            keyEntry(WEEK2, WEEK3, key2), keyEntry(WEEK3, WEEK4, key3)));
        assertEquals(DidClient.SignatureCheck.VERIFIED, first.join());
        assertEquals(DidClient.SignatureCheck.VERIFIED, second.join());
        assertEquals(2, held.requests.size());
    }

    @Test
    public void publicKeys_ALaterAnswerWithAnEndReplacesTheEntryWithout()
            throws Exception {
        // The held list came from a cloud that sends no end. The newest
        // entry comes back with one, which replaces the held copy, keeps
        // every older entry, and moves where the held keys stop.
        transport.queue(200, keyList("startsAt", false));
        transport.queue(200, list(keyEntry(WEEK3, WEEK4, key3)));
        client.publicKeys().join();

        assertTrue(client.verifySignature(key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(WELL_OUTSIDE))).join());

        List<SigningKey> keys = client.publicKeys().join();
        assertEquals(3, keys.size());
        assertEquals(WEEK1, keys.get(0).getStartsAt());
        assertEquals(key1.publicPem, keys.get(0).getPublicKeyPem());
        assertNull(keys.get(1).getEndsAt());
        assertEquals(WEEK3, keys.get(2).getStartsAt());
        assertEquals(WEEK4, keys.get(2).getEndsAt());
        assertEquals(2, transport.requests.size());
        assertEquals(
            ENDPOINT + "id/key/resource?datetime=2026-08-17T00%3A00%3A00Z",
            transport.last().getUrl());

        // The held keys now stop at that end, so a later date in the same
        // period is checked with no request.
        assertTrue(client.verifySignature(key3.fodIdAt(
            canonicalPayload(), WEEK3.plus(Duration.ofDays(3)))).join());
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void verifySignature_AKeyReplacedEarlyIsPickedUpOnTheFirstFailure()
            throws Exception {
        // The key in force is replaced part way through its period. The old
        // entry comes back ending where the replacement starts.
        FodIdTestFactory replacement = new FodIdTestFactory();
        Instant replaced = clock.instant().plus(Duration.ofHours(2));
        transport.queue(200, startedList());
        transport.queue(200, list(
            keyEntry(WEEK2, replaced, key2),
            keyEntry(replaced, WEEK3, replacement)));
        client.publicKeys().join();
        clock.advance(Duration.ofHours(3));
        Instant after = replaced.plus(WELL_OUTSIDE);

        // Signed with the replacement, which no held key verifies, so the
        // client fetches once and then verifies it.
        assertEquals(DidClient.SignatureCheck.VERIFIED,
            client.verifySignatureDetailed(
                replacement.fodIdAt(canonicalPayload(), after)).join());
        assertEquals(2, transport.requests.size());
        assertEquals(
            ENDPOINT + "id/key/resource?datetime=2026-08-10T00%3A00%3A00Z",
            transport.last().getUrl());

        // Signed with the old key after the replacement took over, which
        // the merged list refuses.
        assertEquals(DidClient.SignatureCheck.INVALID,
            client.verifySignatureDetailed(
                key2.fodIdAt(canonicalPayload(), after)).join());
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void verifySignature_AFailureFetchesFromTheKeyInForceNotTheNewest()
            throws Exception {
        // Keys held from a cloud that publishes ahead, so the key in force,
        // key2, is not the newest held. The cloud answers with the keys
        // starting at or after the start asked for, so only a fetch from
        // key2's start brings back its replacement.
        FodIdTestFactory later = new FodIdTestFactory();
        FodIdTestFactory replacement = new FodIdTestFactory();
        Instant replaced = clock.instant().plus(Duration.ofHours(2));
        transport.queue(200, list(
            keyEntry("startsAt", WEEK2, key2),
            keyEntry("startsAt", WEEK3, key3),
            keyEntry("startsAt", WEEK4, later)));
        transport.queue(200, list(
            keyEntry(WEEK2, replaced, key2),
            keyEntry(replaced, WEEK3, replacement)));
        client.publicKeys().join();
        clock.advance(Duration.ofHours(3));

        assertEquals(DidClient.SignatureCheck.VERIFIED,
            client.verifySignatureDetailed(replacement.fodIdAt(
                canonicalPayload(), replaced.plus(WELL_OUTSIDE))).join());

        assertEquals(2, transport.requests.size());
        assertEquals(
            ENDPOINT + "id/key/resource?datetime=2026-08-10T00%3A00%3A00Z",
            transport.last().getUrl());
    }

    // ----- Selection -----

    @Test
    public void candidates_KeyInForceOnly_AwayFromBoundaries() throws Exception {
        List<SigningKey> keys = DidClient.parseKeys(keyList("startsAt", false));

        List<SigningKey> candidates = DidClient.candidatesFor(
            keys, WEEK2.plus(Duration.ofDays(3)));

        assertEquals(1, candidates.size());
        assertEquals(WEEK2, candidates.get(0).getStartsAt());
    }

    @Test
    public void candidates_EarlierNeighbourJustAfterABoundary() throws Exception {
        List<SigningKey> keys = DidClient.parseKeys(keyList("startsAt", false));

        List<SigningKey> candidates = DidClient.candidatesFor(
            keys, WEEK2.plus(JUST_INSIDE));

        assertEquals(2, candidates.size());
        assertEquals(WEEK2, candidates.get(0).getStartsAt());
        assertEquals(WEEK1, candidates.get(1).getStartsAt());
    }

    @Test
    public void candidates_LaterNeighbourJustBeforeABoundary() throws Exception {
        List<SigningKey> keys = DidClient.parseKeys(keyList("startsAt", false));

        List<SigningKey> candidates = DidClient.candidatesFor(
            keys, WEEK2.minus(JUST_INSIDE));

        assertEquals(2, candidates.size());
        assertEquals(WEEK1, candidates.get(0).getStartsAt());
        assertEquals(WEEK2, candidates.get(1).getStartsAt());
    }

    @Test
    public void candidates_NoneBeforeTheSchedule() throws Exception {
        List<SigningKey> keys = DidClient.parseKeys(keyList("startsAt", false));

        assertTrue(DidClient.candidatesFor(
            keys, WEEK1.minus(Duration.ofDays(1))).isEmpty());
        // Within the tolerance of the first start, the first key applies.
        assertEquals(1, DidClient.candidatesFor(
            keys, WEEK1.minus(JUST_INSIDE)).size());
    }

    // ----- Offline signature verification -----

    @Test
    public void verifySignature_TrueWithTheKeyInForce() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));

        assertTrue(client.verifySignature(fodId).join());
        assertEquals(DidClient.SignatureCheck.VERIFIED,
            client.verifySignatureDetailed(fodId).join());
    }

    @Test
    public void verifySignature_FalseWithTheWrongKey() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        // The second check fails with the held keys, so it fetches once
        // more before answering, in case the key has been replaced.
        transport.queue(200, keyList("startsAt", false));
        FodIdTestFactory unpublished = new FodIdTestFactory();
        FodId fodId = unpublished.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));

        assertFalse(client.verifySignature(fodId).join());
        assertEquals(DidClient.SignatureCheck.INVALID,
            client.verifySignatureDetailed(fodId).join());
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void verifySignature_FalseWithAPublishedKeyFromAnotherPeriod()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        // Signed with week 1's key but dated well inside week 2, which is
        // what a leaked key from an earlier period would produce.
        FodId fodId = key1.fodIdAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)));

        assertFalse(client.verifySignature(fodId).join());
    }

    @Test
    public void verifySignature_RefetchFailureFailsRatherThanAnsweringFalse()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        client.publicKeys().join();
        FodIdTestFactory missingKey = new FodIdTestFactory();
        FodId fodId = missingKey.fodIdAt(
            canonicalPayload(), WEEK3.plus(Duration.ofDays(8)));

        // The held schedule cannot contain the correct key, and the
        // required refetch has no queued answer.
        failure(IOException.class, client.verifySignature(fodId));
        assertEquals(2, transport.requests.size());
    }

    @Test
    public void verifySignature_EarlierNeighbourWithinToleranceAfterBoundary()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        // Answers the fetch made when the second fails with the held keys.
        transport.queue(200, keyList("startsAt", false));
        FodId inside = key1.fodIdAt(
            canonicalPayload(), WEEK2.plus(JUST_INSIDE));
        FodId outside = key1.fodIdAt(
            canonicalPayload(), WEEK2.plus(WELL_OUTSIDE));

        assertTrue(client.verifySignature(inside).join());
        assertFalse(client.verifySignature(outside).join());
    }

    @Test
    public void verifySignature_LaterNeighbourWithinToleranceBeforeBoundary()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        // Answers the fetch made when the second fails with the held keys.
        transport.queue(200, keyList("startsAt", false));
        FodId inside = key2.fodIdAt(
            canonicalPayload(), WEEK2.minus(JUST_INSIDE));
        FodId outside = key2.fodIdAt(
            canonicalPayload(), WEEK2.minus(WELL_OUTSIDE));

        assertTrue(client.verifySignature(inside).join());
        assertFalse(client.verifySignature(outside).join());
    }

    @Test
    public void verifySignature_NoKeyCoversADateBeforeTheSchedule()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key1.fodIdAt(
            canonicalPayload(), WEEK1.minus(Duration.ofDays(1)));

        assertEquals(DidClient.SignatureCheck.NO_KEY_COVERS_DATE,
            client.verifySignatureDetailed(fodId).join());
        assertFalse(client.verifySignature(fodId).join());
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void verifySignature_FalseForVersion2() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = FodId.fromOwid(key2.signedOwidAt(
            canonicalPayload(), WEEK2.plus(Duration.ofDays(1)),
            Version.VERSION2));

        assertEquals(Version.VERSION2, fodId.getVersion());
        assertEquals(DidClient.SignatureCheck.UNSUPPORTED_VERSION,
            client.verifySignatureDetailed(fodId).join());
        assertFalse(client.verifySignature(fodId).join());
    }

    @Test
    public void verifySignature_FalseForPayloadShorterThanBase()
            throws Exception {
        // Only the Reserved type parses with a payload below the 37-byte
        // base, which is exactly the shape the cloud refuses on length.
        byte[] payload = new byte[FodId.HEADER_LENGTH + 4];
        payload[FodId.FLAGS_OFFSET] = (byte) 0b1100_0001;
        FodId fodId = key2.fodIdAt(payload, WEEK2.plus(Duration.ofDays(1)));

        assertEquals(DidClient.SignatureCheck.MALFORMED_PAYLOAD,
            client.verifySignatureDetailed(fodId).join());
        assertFalse(client.verifySignature(fodId).join());
        // Refused on shape before any key is needed.
        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verifySignature_TrueForPayloadLongerThanBase() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayloadWithSection(25), WEEK2.plus(Duration.ofDays(1)));

        assertTrue(client.verifySignature(fodId).join());
    }

    @Test
    public void verifySignature_TrueForALongContextSectionAndLongDomain()
            throws Exception {
        // A self-hosted container signs with its own creator domain, which
        // may be longer than the cloud's, and a context section of a
        // version this package does not read may be any length. Neither is
        // this client's business, so both must verify.
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalPayloadWithSection(512),
            WEEK2.plus(Duration.ofDays(1)),
            "a-rather-long-self-hosted-creator.example.internal.51degrees.com");

        assertTrue(client.verifySignature(fodId).join());
    }

    @Test
    public void verifySignature_TrueForRandomBaseLength() throws Exception {
        transport.queue(200, keyList("startsAt", false));
        FodId fodId = key2.fodIdAt(
            canonicalRandomPayload(), WEEK2.plus(Duration.ofDays(1)));

        assertEquals(IdType.RANDOM, fodId.getType());
        assertTrue(client.verifySignature(fodId).join());
    }

    // ----- Cloud signature verification -----

    @Test
    public void verify_ValidAnswers200True() throws Exception {
        transport.queue(200, "{\"valid\":true}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        assertTrue(client.verify(fodId).join());

        HttpTransport.Request request = transport.last();
        assertEquals("GET", request.getMethod());
        assertEquals(ENDPOINT + "id/verify/resource?51did="
            + fodId.asBase64Url() + "&owid=" + fodId.asBase64Url(),
            request.getUrl());
        assertFalse(request.getUrl().contains("licence"));
        assertNull(request.getBody());
    }

    @Test
    public void verify_OverLongStringIsRefusedBeforeTransport() {
        // Nothing this long can be an identifier, so it is turned away
        // before the client decodes it, fetches a key or calls the cloud.
        failure(IllegalArgumentException.class,
            client.verify(repeat('A', 8192)));

        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verify_OverLongObjectIsRefusedBeforeTransport()
            throws Exception {
        FodId fodId = overLongFodId(key2, WEEK2);

        failure(IllegalArgumentException.class, client.verify(fodId));

        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verify_InvalidAnswers400False() throws Exception {
        transport.queue(400, "{\"valid\":false}");

        assertFalse(client.verify(validDid).join());
    }

    @Test
    public void verify_ErrorsAnswer400FailsWithArgumentError() {
        // The cloud's own rejection of an identifier that read locally still
        // maps to the argument failure, with the cloud's message.
        transport.queue(400, "{\"errors\":[\"Value for 51did is not a valid "
            + "Base64-encoded 51Did.\"]}");

        IllegalArgumentException error = failure(
            IllegalArgumentException.class, client.verify(validDid));

        assertTrue(error.getMessage().contains("not a valid"));
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void verify_OtherStatusFailsWithStatusAndBody() {
        transport.queue(401, "{\"errors\":[\"bad key\"]}");

        DidHttpException error =
            failure(DidHttpException.class, client.verify(validDid));

        assertEquals(401, error.getStatusCode());
        assertTrue(error.getBody().contains("bad key"));
    }

    @Test
    public void verify_TransportFailureFailsWithIoException() {
        failure(IOException.class, client.verify(validDid));
    }

    // ----- Redeem -----

    @Test
    public void redeem_RedeemedWithFactors() throws Exception {
        String body = "{\"signature\":\"verified\",\"context\":\"mismatch\","
            + "\"factors\":{\"transport\":\"verified\",\"device\":\"mismatch\","
            + "\"browserip\":\"verified\",\"connectionip\":\"verified\","
            + "\"asn\":\"verified\",\"platformname\":\"verified\","
            + "\"platformversion\":\"mismatch\","
            + "\"browsername\":\"verified\","
            + "\"browserversion\":\"misconfigured\"},"
            + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
            + "\"secondsSinceVerified\":2}";
        transport.queue(200, body);
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        RedeemResult result =
            client.redeem(fodId, "sealed", "abc").join();

        assertEquals(RedeemResult.Context.MISMATCH, result.getContext());
        assertEquals("mismatch", result.getContextValue());
        assertEquals(RedeemResult.Signature.VERIFIED, result.getSignature());
        assertTrue(result.hasFactors());
        assertEquals(RedeemResult.Factor.VERIFIED,
            result.getFactors().get("transport"));
        assertEquals(RedeemResult.Factor.MISMATCH,
            result.getFactors().get("device"));
        assertEquals(RedeemResult.Factor.VERIFIED,
            result.getFactors().get("platformname"));
        assertEquals(RedeemResult.Factor.MISMATCH,
            result.getFactors().get("platformversion"));
        assertEquals(RedeemResult.Factor.VERIFIED,
            result.getFactors().get("browsername"));
        assertEquals(RedeemResult.Factor.MISCONFIGURED,
            result.getFactors().get("browserversion"));
        assertEquals(Instant.parse("2026-08-07T09:15:32Z"),
            result.getVerifiedAt());
        assertEquals(Integer.valueOf(2), result.getSecondsSinceVerified());
        assertEquals(200, result.getStatusCode());
        assertEquals(body, result.getRaw());

        HttpTransport.Request request = transport.last();
        assertEquals("POST", request.getMethod());
        assertEquals(ENDPOINT + "id/redeem", request.getUrl());
        assertFalse(request.getUrl().contains("licence"));
        assertFalse(request.getUrl().contains("resource"));
        assertTrue(request.getHeaders().get("Content-Type")
            .startsWith("application/x-www-form-urlencoded"));
        String form = new String(request.getBody(), StandardCharsets.UTF_8);
        assertTrue(form.startsWith("resource=resource&51did="
            + DidClient.encode(fodId.asBase64()) + "&"));
        assertTrue(form.contains("&result=sealed"));
        assertTrue(form.contains("&challenge=abc"));
        assertTrue(form.contains("&license=licence"));
    }

    /**
     * A factor the creating service recorded no value for reads as
     * {@link RedeemResult.Factor#NOT_RECORDED}, which is its own outcome and
     * neither a mismatch nor misconfigured, so the three sit side by side in
     * one answer without being confused for each other.
     */
    @Test
    public void redeem_NotRecordedFactors_AreTheirOwnOutcome()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"mismatch\","
            + "\"factors\":{\"transport\":\"notrecorded\","
            + "\"device\":\"verified\",\"browserip\":\"mismatch\","
            + "\"connectionip\":\"verified\",\"asn\":\"misconfigured\","
            + "\"platformname\":\"verified\","
            + "\"platformversion\":\"notrecorded\","
            + "\"browsername\":\"verified\","
            + "\"browserversion\":\"verified\"}}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        RedeemResult result =
            client.redeem(fodId, "sealed", "abc").join();

        assertTrue(result.hasFactors());
        assertEquals(RedeemResult.Factor.NOT_RECORDED,
            result.getFactors().get("transport"));
        assertEquals(RedeemResult.Factor.NOT_RECORDED,
            result.getFactors().get("platformversion"));
        assertEquals(RedeemResult.Factor.MISMATCH,
            result.getFactors().get("browserip"));
        assertEquals(RedeemResult.Factor.MISCONFIGURED,
            result.getFactors().get("asn"));
        assertEquals(RedeemResult.Factor.VERIFIED,
            result.getFactors().get("device"));
        assertNotEquals("a factor with no recorded value is not a mismatch",
            RedeemResult.Factor.MISMATCH,
            result.getFactors().get("transport"));
        assertNotEquals("a factor with no recorded value is not misconfigured",
            RedeemResult.Factor.MISCONFIGURED,
            result.getFactors().get("transport"));
    }

    /**
     * A factor value this client does not know still reads as a mismatch, so
     * adding notrecorded has not turned an unexpected word into a pass or
     * into an outcome that says nothing was checked.
     */
    @Test
    public void redeem_UnknownFactorValue_IsStillAMismatch()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"mismatch\","
            + "\"factors\":{\"transport\":\"somethingnewer\"}}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        RedeemResult result =
            client.redeem(fodId, "sealed", "abc").join();

        assertEquals(RedeemResult.Factor.MISMATCH,
            result.getFactors().get("transport"));
    }

    /**
     * The comparison of a factor word ignores case, so each word in other
     * letters reads as its own outcome rather than as a mismatch. The
     * default locale is Turkish, where lower-casing an I in the default
     * locale gives a dotless i.
     */
    @Test
    public void redeem_FactorWordsInOtherLetters_ReadAsTheirOutcome()
            throws Exception {
        Locale saved = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            transport.queue(200, "{\"signature\":\"verified\","
                + "\"context\":\"mismatch\","
                + "\"factors\":{\"transport\":\"Verified\","
                + "\"device\":\"NotRecorded\","
                + "\"browserip\":\"MISCONFIGURED\","
                + "\"connectionip\":\"VERIFIED\","
                + "\"asn\":\"Mismatch\"}}");
            FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

            RedeemResult result =
                client.redeem(fodId, "sealed", "abc").join();

            assertEquals(RedeemResult.Factor.VERIFIED,
                result.getFactors().get("transport"));
            assertEquals(RedeemResult.Factor.NOT_RECORDED,
                result.getFactors().get("device"));
            assertEquals(RedeemResult.Factor.MISCONFIGURED,
                result.getFactors().get("browserip"));
            assertEquals(RedeemResult.Factor.VERIFIED,
                result.getFactors().get("connectionip"));
            assertEquals(RedeemResult.Factor.MISMATCH,
                result.getFactors().get("asn"));
        } finally {
            Locale.setDefault(saved);
        }
    }

    /** Every outcome reports the cloud's own word for itself. */
    @Test
    public void factor_GetValue_IsTheCloudsWord() {
        assertEquals("verified", RedeemResult.Factor.VERIFIED.getValue());
        assertEquals("mismatch", RedeemResult.Factor.MISMATCH.getValue());
        assertEquals("misconfigured",
            RedeemResult.Factor.MISCONFIGURED.getValue());
        assertEquals("notrecorded",
            RedeemResult.Factor.NOT_RECORDED.getValue());
    }

    /**
     * The nine factors come back in the order the cloud documents them,
     * whatever order they arrive in and whatever order the JSON parser
     * keeps them in, with the four operating system and browser factors
     * after asn.
     */
    @Test
    public void redeem_FactorsIterateInTheDocumentedOrder()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"mismatch\","
            + "\"factors\":{\"browserversion\":\"mismatch\","
            + "\"browsername\":\"verified\","
            + "\"platformversion\":\"verified\","
            + "\"platformname\":\"verified\",\"asn\":\"verified\","
            + "\"connectionip\":\"verified\",\"browserip\":\"verified\","
            + "\"device\":\"verified\",\"transport\":\"verified\"}}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        RedeemResult result =
            client.redeem(fodId, "sealed", "abc").join();

        assertEquals(Arrays.asList("transport", "device", "browserip",
            "connectionip", "asn", "platformname", "platformversion",
            "browsername", "browserversion"),
            new ArrayList<String>(result.getFactors().keySet()));
    }

    /**
     * A response carrying only the single browser factor that cloud
     * releases before 4.4.38 sent fills none of the four factors that
     * replaced it. The old name is kept under its own name, as any name
     * this client does not know is, and after the documented ones.
     */
    @Test
    public void redeem_OldBrowserFactor_FillsNoneOfTheFour()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"mismatch\","
            + "\"factors\":{\"transport\":\"verified\","
            + "\"device\":\"verified\",\"browserip\":\"verified\","
            + "\"connectionip\":\"verified\",\"asn\":\"verified\","
            + "\"browser\":\"mismatch\"}}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        RedeemResult result =
            client.redeem(fodId, "sealed", "abc").join();

        assertTrue(result.hasFactors());
        for (String name : new String[] {
                "platformname", "platformversion",
                "browsername", "browserversion" }) {
            assertFalse(name, result.getFactors().containsKey(name));
        }
        assertEquals(Arrays.asList("transport", "device", "browserip",
            "connectionip", "asn", "browser"),
            new ArrayList<String>(result.getFactors().keySet()));
        assertEquals(RedeemResult.Factor.MISMATCH,
            result.getFactors().get("browser"));
    }

    @Test
    public void redeem_RedeemedWithoutFactors() throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"verified\","
            + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
            + "\"secondsSinceVerified\":0}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(RedeemResult.Context.VERIFIED, result.getContext());
        assertEquals(RedeemResult.Signature.VERIFIED, result.getSignature());
        assertFalse(result.hasFactors());
        assertTrue(result.getFactors().isEmpty());
        assertEquals(Integer.valueOf(0), result.getSecondsSinceVerified());
        assertNotNull(result.getVerifiedAt());
    }

    @Test
    public void redeem_InvalidSignatureIsReported() throws Exception {
        transport.queue(200, "{\"signature\":\"invalid\","
            + "\"context\":\"verified\","
            + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
            + "\"secondsSinceVerified\":1}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(RedeemResult.Signature.INVALID, result.getSignature());
    }

    @Test
    public void redeem_Expired() throws Exception {
        transport.queue(200, "{\"context\":\"expired\","
            + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
            + "\"secondsSinceVerified\":14}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("expired", result.getContext().getValue());
        assertEquals(RedeemResult.Signature.UNKNOWN, result.getSignature());
        assertEquals(Integer.valueOf(14), result.getSecondsSinceVerified());
        assertEquals(Instant.parse("2026-08-07T09:15:32Z"),
            result.getVerifiedAt());
        assertFalse(result.hasFactors());
    }

    @Test
    public void redeem_Replayed() throws Exception {
        transport.queue(200, "{\"context\":\"replayed\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("replayed", result.getContext().getValue());
        assertNull(result.getVerifiedAt());
        assertNull(result.getSecondsSinceVerified());
    }

    @Test
    public void redeem_Unreadable() throws Exception {
        transport.queue(200, "{\"context\":\"unreadable\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("unreadable", result.getContext().getValue());
        assertEquals(RedeemResult.Signature.UNKNOWN, result.getSignature());
    }

    @Test
    public void redeem_503Unconfirmed() throws Exception {
        transport.queue(503, "{\"context\":\"unconfirmed\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("unconfirmed", result.getContext().getValue());
        assertEquals(503, result.getStatusCode());
    }

    /**
     * HTTP 503 means first use could not be confirmed, whatever the body
     * says: an empty body, a body that is not JSON, and a body that names
     * success all read as unconfirmed, with no unsealed result.
     */
    @Test
    public void redeem_503IsUnconfirmedWhateverTheBodySays()
            throws Exception {
        String[] bodies = {
            "",
            "Service Unavailable",
            "{\"signature\":\"verified\",\"context\":\"verified\","
                + "\"humanConfidence\":\"High\",\"status\":\"success\","
                + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
                + "\"secondsSinceVerified\":3}",
            "{\"signature\":\"verified\",\"context\":\"mismatch\","
                + "\"status\":\"success\",\"factors\":{\"transport\":"
                + "\"verified\",\"device\":\"mismatch\"},"
                + "\"humanConfidence\":\"Medium\","
                + "\"humanConfidenceNullReason\":\"" + NULL_REASON + "\","
                + "\"verifiedAt\":\"2026-08-07T09:15:32Z\","
                + "\"secondsSinceVerified\":3}",
        };
        for (String body : bodies) {
            transport.queue(503, body);

            RedeemResult result =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(body, Outcome.UNCONFIRMED, result.getOutcome());
            assertEquals(body, "unconfirmed", result.getStatusValue());
            assertEquals(body, "unconfirmed",
                result.getContext().getValue());
            assertEquals(body, "unconfirmed", result.getContextValue());
            assertEquals(body, RedeemResult.Signature.UNKNOWN,
                result.getSignature());
            assertNull(body, result.getHumanConfidence());
            assertNull(body, result.getHumanConfidenceValue());
            assertNull(body, result.getHumanConfidenceNullReason());
            assertNull(body, result.getVerifiedAt());
            assertNull(body, result.getSecondsSinceVerified());
            assertFalse(body, result.hasFactors());
            assertTrue(body, result.getFactors().isEmpty());
            assertEquals(body, 503, result.getStatusCode());
            assertEquals(body, body, result.getRaw());
        }
    }

    @Test
    public void redeem_UnknownContextFailsClosedAndKeepsTheRawValue()
            throws Exception {
        transport.queue(200, "{\"context\":\"something-new\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("unreadable", result.getContext().getValue());
        assertEquals("something-new", result.getContextValue());
    }

    @Test
    public void redeem_MissingContextFailsClosed() throws Exception {
        transport.queue(200, "{}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals("unreadable", result.getContext().getValue());
        assertEquals("unreadable", result.getContextValue());
    }

    @Test
    public void redeem_400ErrorsFailsWithArgumentError() {
        transport.queue(400, "{\"errors\":[\"'x' is not a valid "
            + "Base64-encoded 51Did.\"]}");

        IllegalArgumentException error = failure(
            IllegalArgumentException.class,
            client.redeem(validDid, "sealed", "abc"));

        assertTrue(error.getMessage().contains("not a valid"));
        assertEquals(1, transport.requests.size());
    }

    @Test
    public void redeem_OverLongInputsAreRefusedBeforeTransport()
            throws Exception {
        FodId fodId = overLongFodId(key2, WEEK2);

        failure(IllegalArgumentException.class,
            client.redeem(repeat('A', 8192), "sealed", "abc"));
        failure(IllegalArgumentException.class,
            client.redeem(fodId, "sealed", "abc"));

        assertEquals(0, transport.requests.size());
    }

    @Test
    public void redeem_404FailsWithNotSupported() {
        transport.queue(404, "Not Found");

        DidNotSupportedException error = failure(
            DidNotSupportedException.class,
            client.redeem(validDid, "sealed", "abc"));

        assertEquals(404, error.getStatusCode());
        assertEquals("Not Found", error.getBody());
        assertTrue(error.getMessage().contains(ENDPOINT));
    }

    @Test
    public void redeem_OtherStatusFailsWithStatusAndBody() {
        transport.queue(500, "boom");

        DidHttpException error = failure(DidHttpException.class,
            client.redeem(validDid, "sealed", "abc"));

        assertEquals(500, error.getStatusCode());
        assertEquals("boom", error.getBody());
    }

    /**
     * A 200 whose body is not a JSON object, or holds neither
     * {@code status} nor {@code context}, completes with the Redemption and
     * Context outcomes Unreadable and the Signature outcome Unknown. No
     * other member of such a body is read.
     */
    @Test
    public void redeem_200WithoutStatusOrContextIsUnreadable()
            throws Exception {
        String[] bodies = {
            "<html>proxy</html>",
            "",
            "[\"verified\"]",
            "{\"signature\":\"verified\",\"humanConfidence\":\"High\"}",
            "{\"signature\":\"invalid\"}",
        };
        for (String body : bodies) {
            transport.queue(200, body);

            RedeemResult result =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(body, Outcome.UNREADABLE, result.getOutcome());
            assertEquals(body, "unreadable",
                result.getContext().getValue());
            assertEquals(body, RedeemResult.Signature.UNKNOWN,
                result.getSignature());
            assertNull(body, result.getStatusValue());
            assertNull(body, result.getHumanConfidence());
            assertTrue(body, result.getFactors().isEmpty());
            assertEquals(body, 200, result.getStatusCode());
            assertEquals(body, body, result.getRaw());
        }
    }

    @Test
    public void redeem_TransportFailureFailsWithIoException() {
        failure(IOException.class,
            client.redeem(validDid, "sealed", "abc"));
    }

    /**
     * The service answers a refused License Key with a body that names it.
     * The error message replaces the whole key, its last 4 characters
     * included.
     */
    @Test
    public void redeem_RefusedLicenceIsHiddenInTheMessage() {
        transport.queue(401,
            "Invalid license key(s) supplied: " + TEST_LICENCE);

        DidHttpException error = failure(DidHttpException.class,
            licensedClient().redeem(validDid, "sealed", "abc"));

        assertEquals(401, error.getStatusCode());
        assertFalse(error.getMessage(),
            error.getMessage().contains(TEST_LICENCE_LAST_FOUR));
        assertTrue(error.getMessage(),
            error.getMessage().contains(HIDDEN));
    }

    @Test
    public void redeem_LicenceInErrorsIsHiddenInTheMessage() {
        transport.queue(400, "{\"errors\":[\"The license key "
            + TEST_LICENCE + " does not include this product.\"]}");

        IllegalArgumentException error = failure(
            IllegalArgumentException.class,
            licensedClient().redeem(validDid, "sealed", "abc"));

        assertFalse(error.getMessage(),
            error.getMessage().contains(TEST_LICENCE_LAST_FOUR));
        assertTrue(error.getMessage(),
            error.getMessage().contains(HIDDEN));
    }

    /** A key of 4 characters or fewer is replaced in full too. */
    @Test
    public void redeem_ShortLicenceIsHiddenInFull() {
        DidClient shortLicence = DidClient.builder("resource")
            .licenseKey("1234")
            .endpoint(ENDPOINT)
            .transport(transport)
            .build();
        transport.queue(401, "Invalid license key(s) supplied: 1234");

        DidHttpException error = failure(DidHttpException.class,
            shortLicence.redeem(validDid, "sealed", "abc"));

        assertFalse(error.getMessage(), error.getMessage().contains("1234"));
        assertTrue(error.getMessage(), error.getMessage().endsWith(HIDDEN));
    }

    // ----- No License Key, sealed result or transaction in an error -----

    /** A License Key, long and unlike any word in a message. */
    private static final String LONG_LICENCE =
        "LkQ7zX2wP9vR4jT6mN8bY3cH5gF1dS0aEu";
    /**
     * A sealed result, long, distinct from the other two, and with
     * characters a form and JSON escape.
     */
    private static final String LONG_SEALED =
        "Sv+Kq3/Wz8Jx1=Rn5Hb7Mc0Tf4Gy6Pd2Lk9Ue+Qa/";
    /** A transaction, long and distinct from the other two. */
    private static final String LONG_TRANSACTION =
        "Tx8Gm3Vb6Nq1Zr4Wk7Yp2Hs5Jc0Fd9Xe";

    /**
     * A stand-in cloud's answer, a JSON object, that repeats the licence
     * key, the sealed result and the transaction in its errors list and in
     * members of its own. In the errors list each is written as it is, URL
     * encoded, URL encoded with lower case escapes, and with {@code +}
     * escaped as System.Text.Json writes it.
     */
    private static String echoingBody() throws Exception {
        String[] names = { "license", "sealedResult", "transaction" };
        String[] values = { LONG_LICENCE, LONG_SEALED, LONG_TRANSACTION };
        StringBuilder errors = new StringBuilder();
        StringBuilder members = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            String encoded = URLEncoder.encode(values[i], "UTF-8");
            for (String form : new String[] {
                    values[i],
                    encoded,
                    lowerCaseEscapes(encoded),
                    values[i].replace("+", "\\u002B") }) {
                errors.append(errors.length() == 0 ? "" : ",")
                    .append("\"Not valid: ").append(form).append(".\"");
            }
            members.append(",\"").append(names[i]).append("\":\"")
                .append(values[i]).append('"');
        }
        return "{\"errors\":[" + errors + "]" + members + "}";
    }

    /** The URL encoded text with each escape in lower case. */
    private static String lowerCaseEscapes(String encoded) {
        StringBuilder result = new StringBuilder(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            result.append(c);
            if (c == '%' && i + 2 < encoded.length()) {
                result.append(encoded.substring(i + 1, i + 3)
                    .toLowerCase(Locale.ROOT));
                i += 2;
            }
        }
        return result.toString();
    }

    private DidClient longLicenceClient() {
        return DidClient.builder("resource")
            .licenseKey(LONG_LICENCE)
            .endpoint(ENDPOINT)
            .transport(transport)
            .clock(clock)
            .build();
    }

    /**
     * Redeem answered 400, 401, 404 and 500 by a cloud that repeats all
     * three values gives an error with no 4 characters in a row of any of
     * them, in its message, its body or anything it carries.
     */
    @Test
    public void redeem_ErrorsHoldNoPartOfTheKeySealedResultOrTransaction()
            throws Exception {
        for (int status : new int[] { 400, 401, 404, 500 }) {
            transport.queue(status, echoingBody());

            Throwable error = failure(Throwable.class,
                longLicenceClient().redeem(
                    validDid, LONG_SEALED, LONG_TRANSACTION));

            assertHoldsNoPart(status, error);
        }
        // A 400 without an errors list, and a body that is not JSON, are
        // reported with the body.
        transport.queue(400, "{\"detail\":\"" + LONG_LICENCE + " "
            + LONG_SEALED + " " + LONG_TRANSACTION + "\"}");
        assertHoldsNoPart(400, failure(DidHttpException.class,
            longLicenceClient().redeem(
                validDid, LONG_SEALED, LONG_TRANSACTION)));
        transport.queue(500, "Refused " + LONG_LICENCE + " "
            + URLEncoder.encode(LONG_SEALED, "UTF-8") + " "
            + LONG_TRANSACTION);
        assertHoldsNoPart(500, failure(DidHttpException.class,
            longLicenceClient().redeem(
                validDid, LONG_SEALED, LONG_TRANSACTION)));
    }

    /**
     * Verify and the detailed verify, answered 400, 401, 404 and 500 by a
     * cloud that repeats all three values, give an error with no 4
     * characters in a row of the License Key, the only one of the three a
     * verify sends.
     */
    @Test
    public void verify_ErrorsHoldNoPartOfTheKey() throws Exception {
        DidClient licensed = longLicenceClient();
        for (int status : new int[] { 400, 401, 404, 500 }) {
            transport.queue(status, echoingBody());
            assertHoldsNoPart(status, failure(Throwable.class,
                licensed.verifyDetailed(validDid)), LONG_LICENCE);

            transport.queue(status, echoingBody());
            assertHoldsNoPart(status, failure(Throwable.class,
                licensed.verify(validDid)), LONG_LICENCE);
        }
    }

    /**
     * The public key list answered 400, 401, 404 and 500, or with a body
     * that cannot be read, by a cloud that repeats all three values gives
     * an error with no 4 characters in a row of the License Key.
     */
    @Test
    public void publicKeys_ErrorsHoldNoPartOfTheKey() throws Exception {
        for (int status : new int[] { 400, 401, 404, 500, 200 }) {
            transport.queue(status, echoingBody());
            assertHoldsNoPart(status, failure(Throwable.class,
                longLicenceClient().publicKeys()), LONG_LICENCE);
        }
    }

    /**
     * Fails where the error, its causes, the body it carries or the text
     * of the error and its stack trace hold 4 characters in a row of any
     * of the License Key, the sealed result and the transaction, in any
     * of the forms {@link #echoingBody()} writes them.
     */
    private static void assertHoldsNoPart(int status, Throwable error) {
        assertHoldsNoPart(status, error,
            LONG_LICENCE, LONG_SEALED, LONG_TRANSACTION);
    }

    private static void assertHoldsNoPart(
            int status, Throwable error, String... values) {
        List<String> texts = new ArrayList<String>();
        for (Throwable t = error; t != null; t = t.getCause()) {
            texts.add(t.toString());
            texts.add(String.valueOf(t.getMessage()));
            texts.add(String.valueOf(t.getLocalizedMessage()));
            if (t instanceof DidHttpException) {
                texts.add(((DidHttpException) t).getBody());
            }
        }
        for (String text : texts) {
            for (String value : values) {
                for (int i = 0; i + 4 <= value.length(); i++) {
                    String part = value.substring(i, i + 4);
                    assertFalse("HTTP " + status + ": " + text,
                        text.contains(part));
                }
            }
        }
    }

    /** A made-up key setting that holds two keys, one with a symbol. */
    private static final String TWO_KEYS = "SECRET+KEY123|OTHER KEY456";

    /** The ways to write either of {@link #TWO_KEYS}. */
    private static final String[] WRITTEN = {
        "SECRET+KEY123",
        "secret+key123",
        "SECRET\\u002BKEY123",
        "secret\\u002bkey123",
        "SECRET%2BKEY123",
        "secret%2bkey123",
        "other key456",
        "OTHER+KEY456",
        "OTHER%20KEY456",
        "secret+key123|other key456",
        "SECRET%2BKEY123%7COTHER+KEY456" };

    /**
     * Each error leaves out each key of a setting that holds several, in
     * any letter case, as written or escaped.
     */
    @Test
    public void errors_HideEachKeyInAnyLetterCase() {
        DidClient twoKeys = DidClient.builder("resource")
            .licenseKey(TWO_KEYS)
            .endpoint(ENDPOINT)
            .transport(transport)
            .clock(clock)
            .build();
        for (String sent : WRITTEN) {
            String errors = "{\"errors\":[\"Refused " + sent + ".\"]}";
            String detail = "{\"detail\":\"Refused " + sent + ".\"}";
            for (int status : new int[] { 302, 400, 404, 500 }) {
                for (String body : new String[] { errors, detail }) {
                    transport.queue(status, body);
                    assertKeysHidden(failure(Throwable.class,
                        twoKeys.redeem(validDid, "sealed", "abc")));
                    transport.queue(status, body);
                    assertKeysHidden(failure(Throwable.class,
                        twoKeys.verifyDetailed(validDid)));
                    transport.queue(status, body);
                    assertKeysHidden(failure(Throwable.class,
                        twoKeys.publicKeys()));
                }
            }
            // An answer whose valid is neither true nor false.
            transport.queue(200, "{\"valid\":\"" + sent + "\"}");
            assertKeysHidden(failure(Throwable.class,
                twoKeys.verifyDetailed(validDid)));
        }
    }

    /** A sealed result is hidden, and so is the key beside it. */
    @Test
    public void redeem_SealedResultAndKeyAreHidden() {
        String almost = repeat("a", 4000);
        for (String sealed : new String[] {
                repeat("Ab1.", 500),
                // One that matches in part.
                repeat("a", 1000) + "+" + repeat("a", 1000) }) {
            transport.queue(400, "{\"errors\":[\"Refused " + sealed
                + " and " + TEST_LICENCE + " " + almost + "\"]}");

            IllegalArgumentException error = failure(
                IllegalArgumentException.class,
                licensedClient().redeem(validDid, sealed, "abc"));

            assertEquals(
                "Refused [hidden] and [hidden] " + almost,
                error.getMessage());
        }
    }

    /**
     * Sealed results that match in part, each with a text that comes after it.
     */
    static String[][] partMatches() {
        return new String[][] {
            { repeat("a", 100) + "b" + repeat("a", 100), repeat("a", 800) },
            { "ab" + repeat("a", 200), repeat("a", 800) },
            { repeat("a", 200) + "b", repeat("a", 800) },
            { repeat("ab", 100) + "a", repeat("ab", 100) } };
    }

    static String repeat(String text, int times) {
        return String.join("", Collections.nCopies(times, text));
    }

    /** Values are hidden in a text with escapes and in one without. */
    @Test
    public void hide_ValuesAndEscapesAreHidden() {
        String[] letters = { "a" };
        String[] overlapping = {
            "abc", "bcd", "cde", "def", "efg", "fgh", "ghi", "hij", "ija" };
        String run = repeat("a", 2000);
        // The text, the text expected, and the values to hide.
        String[][][] rows = {
            { { run + "\\%+", "[hidden]\\%+" }, letters },
            { { "\\%+" + run, "\\%+[hidden]" }, letters },
            { { repeat("\\n", 1000), repeat("\\n", 1000) }, letters },
            { { repeat("\\\\", 1000), repeat("\\\\", 1000) }, letters },
            { { repeat("%61", 1000), "[hidden]" }, letters },
            { { repeat("%2561", 1000), "[hidden]" }, letters },
            { { repeat("abcdefghij", 200), "[hidden]" }, overlapping } };
        for (String[][] row : rows) {
            HiddenText hidden = new HiddenText("SECRET KEY123", row[1]);
            assertEquals(row[0][1], hidden.hide(row[0][0]));
        }
    }

    /** A key of quotes is hidden in a JSON string and in one cut short. */
    @Test
    public void hide_KeyOfQuotes() {
        assertEquals("[hidden]", new HiddenText("\"\"").hide("\"\\\""));
        assertEquals(
            "[hidden]\\9[hidden]",
            new HiddenText("\"").hideInJson("\"\\9\""));
    }

    /** A key is left out beside a value that is hidden already. */
    @Test
    public void hide_KeyBesideOneHiddenAlready() {
        HiddenText hidden = new HiddenText("FIRSTKEY1|SECONDKEY2");
        for (String before : new String[] {
                "license=(hidden)", "license=[hidden]" }) {
            for (String between : new String[] { ",", ".", "|", "" }) {
                assertEquals(before + between, before + between + "[hidden]",
                    hidden.hide(before + between + "SECONDKEY2"));
            }
        }
    }

    /** A match that starts or ends inside an escaped character is no match. */
    @Test
    public void hide_MatchInsideACharacter_Kept() {
        HiddenText hidden = new HiddenText(null, "x\uD83D", "\uDE00y");
        for (String text : new String[] {
                "a x%F0%9F%98%80 b", "a %F0%9F%98%80y b",
                "a%20x%25F0%259F%2598%2580 b" }) {
            assertEquals(text, hidden.hide(text));
        }
        // Each half with an escape of its own can be matched.
        assertEquals(
            "a [hidden]\\uDE00 b", hidden.hide("a x\\uD83D\\uDE00 b"));
    }

    /**
     * Matches that overlap each other, and end where a value is hidden
     * already, are hidden.
     */
    @Test
    public void hide_OverlappingMatchesAreHidden() {
        String[] brackets = new String[8];
        for (int i = 0; i < brackets.length; i++) {
            brackets[i] = repeat("[", i + 1);
        }
        String[][] values = {
            brackets, { repeat("a", 1000) }, brackets };
        String[] texts = {
            repeat("[", 2000) + "hidden]",
            repeat("a", 2000),
            // The value that is hidden already comes after the matches.
            repeat("[", 2000) + repeat(" ", 2000) + "[hidden]" };
        String[] shown = {
            "[hidden][hidden]",
            "[hidden]",
            "[hidden]" + repeat(" ", 2000) + "[hidden]" };
        for (int row = 0; row < texts.length; row++) {
            HiddenText hidden = new HiddenText(null, values[row]);
            assertEquals(shown[row], hidden.hide(texts[row]));
        }
    }

    /** A value given more than once is hidden as one given once is. */
    @Test
    public void hide_SameValueGivenAgainIsHidden() {
        String text = repeat("a", 2000);
        String[] letters = new String[9];
        Arrays.fill(letters, "a");
        letters[8] = "A";
        assertEquals(
            "[hidden]",
            new HiddenText(TEST_LICENCE, "a").hide(text));
        assertEquals(
            "[hidden]",
            new HiddenText(TEST_LICENCE, letters).hide(text));
    }

    /** The key and a sealed result are hidden beside a match in part. */
    @Test
    public void hide_MatchesInPartAreKept() {
        for (String[] row : partMatches()) {
            String sealed = row[0];
            String text = TEST_LICENCE + " " + sealed + " " + row[1];
            assertEquals(
                "[hidden] [hidden] " + row[1],
                new HiddenText(TEST_LICENCE, sealed).hide(text));
        }
    }

    /** A text without the value is unchanged, and the value is hidden. */
    @Test
    public void hide_OnlyTheValueIsHidden() {
        String sealed = repeat("b", 2000);
        HiddenText hidden = new HiddenText(TEST_LICENCE, sealed);
        for (int i = 0; i < 100; i++) {
            String text = "entry " + i;
            assertEquals(text, hidden.hide(text));
        }
        assertEquals("[hidden]", hidden.hide(sealed));
    }

    /**
     * What replaced the key isn't searched again, for a sealed result that
     * is a word of it or a piece of it.
     */
    @Test
    public void redeem_WhatReplacedTheKeyIsNotSearchedAgain() {
        for (String sealed : new String[] { "hidden", "idde", "[hidden]" }) {
            for (int status : new int[] { 302, 400, 500 }) {
                transport.queue(status,
                    "{\"errors\":[\"Refused " + TEST_LICENCE + ".\"]}");

                String text = shown(failure(Throwable.class,
                    licensedClient().redeem(validDid, sealed, null)));

                assertEquals(sealed, status == 400
                    ? "Refused [hidden]."
                    : "{\"errors\":[\"Refused [hidden].\"]}", text);
            }
        }
    }

    /**
     * The key and the sealed result are hidden in an errors list that has
     * other entries, which are kept.
     */
    @Test
    public void redeem_ErrorsListWithOtherEntries() {
        String entries = otherEntries("\",\"");
        String sealed = repeat("b", 2000);
        transport.queue(400, "{\"errors\":[\"" + entries + "\",\""
            + TEST_LICENCE + "\",\"" + sealed + "\"]}");

        String text = shown(failure(IllegalArgumentException.class,
            licensedClient().redeem(validDid, sealed, "abc")));

        assertEquals(otherEntries(" ") + " [hidden] [hidden]", text);
    }

    /** The other entries of an errors list. */
    private static String otherEntries(String between) {
        List<String> entries = new ArrayList<String>();
        for (int i = 0; i < 100; i++) {
            entries.add("entry " + i);
        }
        return String.join(between, entries);
    }

    /** Fails where 4 characters of the key in a row are in the text. */
    static void assertNoPartOf(String key, String text) {
        String searched = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i + 4 <= key.length(); i++) {
            String part = key.substring(i, i + 4).toLowerCase(Locale.ROOT);
            assertFalse(part + " is in " + text, searched.contains(part));
        }
    }

    /**
     * Values that overlap the key in {@code before + key + after} by one
     * character and more, from either end, each with a value of the same
     * length that doesn't, and as JSON and a URL escape them.
     */
    static List<String> overlappingValues(
            String before, String key, String after) {
        List<String> plain = new ArrayList<String>();
        for (int n = 1; n <= key.length(); n++) {
            String start = key.substring(0, n);
            plain.add(before + start);
            plain.add(before + start.substring(0, n - 1) + "_");
            String end = key.substring(key.length() - n);
            plain.add(end + after);
            plain.add("_" + end.substring(1) + after);
        }
        plain.add(before + key + after);
        List<String> all = new ArrayList<String>();
        for (String value : plain) {
            all.add(value);
            all.add(value.toLowerCase(Locale.ROOT));
            all.add(value.replace("e", "\\u0065").replace("+", "\\u002b"));
            all.add(value.replace(" ", "%20").replace("+", "%2B"));
        }
        return all;
    }

    /**
     * The key alone is replaced where another value overlaps it, so the text
     * is the same for every such value.
     */
    @Test
    public void redeem_ValuesOverlapTheKey_TextIsTheSame() {
        String before = "Sorry, but this call was refused. The key is ";
        String after = " for this account of yours, sorry";
        for (String sent : new String[] {
                ESCAPED_KEY, ESCAPED[3], ESCAPED[5] }) {
            for (String value : overlappingValues(before, ESCAPED_KEY, after)) {
                for (int status : new int[] { 302, 400, 500 }) {
                    DidClient licensed = clientWith(ESCAPED_KEY, transport);
                    transport.queue(status, "{\"errors\":[\"" + before + sent
                        + after + "\"]}");
                    String asSealed = shown(failure(Throwable.class,
                        licensed.redeem(validDid, value, null)));
                    transport.queue(status, "{\"errors\":[\"" + before + sent
                        + after + "\"]}");
                    String asTransaction = shown(failure(Throwable.class,
                        licensed.redeem(validDid, "sealed", value)));

                    assertNoPartOf(ESCAPED_KEY, asSealed);
                    assertNoPartOf(ESCAPED_KEY, asTransaction);
                    String expected = before + "[hidden]" + after;
                    if (status != 400) {
                        expected = "{\"errors\":[\"" + expected + "\"]}";
                    }
                    assertEquals(value, expected, asSealed);
                    assertEquals(value, expected, asTransaction);
                }
            }
        }
    }

    /** The body of an HTTP error, or the message of any other. */
    private static String shown(Throwable error) {
        return error instanceof DidHttpException
            ? ((DidHttpException) error).getBody()
            : error.getMessage();
    }

    /**
     * A value that overlaps itself is dropped match by match, and one that
     * only touches the key is hidden on its own.
     */
    @Test
    public void redeem_ValuesBesideTheKey_KeptApart() {
        // The key starts and ends with the repeated character.
        for (String repeated : new String[] { "aaa", "aaaa" }) {
            assertRefusal("[hidden][hidden][hidden] b",
                "aaXYZaa", repeated, null, "aaaaaaXYZaaaaaa b");
        }
        assertRefusal("ab[hidden]cd", "aXYZa", "aba", "aca", "abaXYZacd");
        // Nothing overlaps the key in these.
        assertRefusal("a [hidden][hidden] b",
            "KEYONE", "KEYTWO", null, "a KEYONEKEYTWO b");
        assertRefusal("a [hidden] b",
            "ONEKEY", "abcd", "cdef", "a abcdef b");
        assertRefusal("is [hidden].",
            "abcabc", "sealed", null, "is abcabcabc.");
    }

    /**
     * Checks the message for a cloud that refuses a redeem with the text
     * given, with the key hidden whole.
     */
    private void assertRefusal(
            String expected,
            String licenseKey,
            String sealed,
            String transaction,
            String text) {
        transport.queue(400, "{\"errors\":[\"" + text + "\"]}");
        String message = failure(IllegalArgumentException.class,
            clientWith(licenseKey, transport)
                .redeem(validDid, sealed, transaction)).getMessage();
        assertNoPartOf(licenseKey, message);
        assertEquals(expected, message);
    }

    /** A made-up key with three symbols. */
    static final String ESCAPED_KEY = "SECRET/KEY+12=3";

    /** Ways to write {@link #ESCAPED_KEY} in a JSON string. */
    static final String[] ESCAPED = {
        "SECRET/KEY\\u002B12=3",
        "\\u0053ECRET/KEY+12=3",
        "\\u0073ecret/k\\u0065y+12=3",
        "SECRET\\/KEY\\u002B12=3",
        "SECRET%2fKEY+12\\u003d3",
        "SECRET%2FKEY%2B12%3D3",
        "%53ecret/k%65y+12=3",
        "SECRET\\u002f\\u004bEY%2b12\\u003D3",
        "\\\\u0053ECRET\\\\/KEY\\\\u002B12=3",
        "SECRET%252FKEY%252b12%253D3" };

    private DidClient clientWith(String licenseKey, HttpTransport sender) {
        return DidClient.builder("resource")
            .licenseKey(licenseKey)
            .endpoint(ENDPOINT)
            .transport(sender)
            .clock(clock)
            .build();
    }

    /**
     * The key is hidden in the message and the body of an error, whichever of
     * its characters are escaped.
     */
    @Test
    public void errors_HideTheKeyHoweverItIsEscaped() {
        DidClient licensed = clientWith(ESCAPED_KEY, transport);
        for (String sent : ESCAPED) {
            for (String body : new String[] {
                    "{\"errors\":[\"Refused " + sent + ".\"]}",
                    "{\"errors\":{\"" + sent + "\":1}}",
                    "{\"" + sent + "\":1}",
                    "Refused " + sent + "." }) {
                for (int status : new int[] { 302, 400, 404, 500 }) {
                    transport.queue(status, body);
                    assertHidden(failure(Throwable.class,
                        licensed.redeem(validDid, "sealed", "abc")), "12");
                    transport.queue(status, body);
                    assertHidden(failure(Throwable.class,
                        licensed.verifyDetailed(validDid)), "12");
                    transport.queue(status, body);
                    assertHidden(failure(Throwable.class,
                        licensed.publicKeys()), "12");
                }
            }
        }
    }

    /** Checks that an error and its body hide a value whole. */
    static void assertHidden(Throwable error, String part) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = error; t != null; t = t.getCause()) {
            text.append(t).append('\n');
            if (t instanceof DidHttpException) {
                String body = ((DidHttpException) t).getBody();
                assertTrue(body, body.contains("[hidden]"));
                text.append(body).append('\n');
            }
            for (Throwable other : t.getSuppressed()) {
                text.append(other).append('\n');
            }
        }
        assertTrue(text.toString(), text.indexOf("[hidden]") >= 0);
        assertFalse(text.toString(), text.indexOf(part) >= 0);
    }

    /**
     * The null reason has the sealed result and the transaction the call sent
     * hidden, as well as the License Key. Every other value is as it came.
     */
    @Test
    public void redeem_NullReasonHidesWhatWasSent() {
        String quoted = "Sealed-0001 with Trans-0002";
        String start = "{\"status\":\"" + quoted + "\",\"context\":\""
            + quoted + "\",\"factors\":{\"" + quoted + "\":\"" + quoted
            + "\"},\"humanConfidenceNullReason\":\"No ";
        transport.queue(
            200, start + quoted + " for " + TEST_LICENCE + "\"}");

        RedeemResult redeemed = licensedClient()
            .redeem(validDid, "Sealed-0001", "Trans-0002").join();

        String shown = "No [hidden] with [hidden] for [hidden]";
        assertEquals(shown, redeemed.getHumanConfidenceNullReason());
        assertEquals(start + shown.substring(3) + "\"}", redeemed.getRaw());
        assertEquals(quoted, redeemed.getStatusValue());
        assertEquals(quoted, redeemed.getContextValue());
        assertEquals(Collections.singleton(quoted),
            redeemed.getFactors().keySet());

        transport.queue(
            503, start + quoted + " for " + TEST_LICENCE + "\"}");
        assertEquals(start + shown.substring(3) + "\"}", licensedClient()
            .redeem(validDid, "Sealed-0001", "Trans-0002").join().getRaw());
    }

    /** A reason that isn't text is not given. */
    @Test
    public void redeem_NullReasonThatIsNotText_NotGiven() {
        for (String reason : new String[] {
            "[\"Sealed-0001\"]", "{\"a\":\"Sealed-0001\"}", "7"}) {
            transport.queue(200, "{\"status\":\"success\","
                + "\"humanConfidenceNullReason\":" + reason + "}");

            assertEquals(reason,
                HumanConfidence.NOT_RETURNED,
                licensedClient().redeem(validDid, "Sealed-0001", "Trans-0002")
                    .join().getHumanConfidenceNullReason());
        }
    }

    /**
     * The key is hidden in the raw body, the values, the names, and the text
     * of a result.
     */
    @Test
    public void results_HideTheKeyHoweverItIsEscaped() {
        DidClient licensed = clientWith(ESCAPED_KEY, transport);
        for (String sent : ESCAPED) {
            transport.queue(200, "{\"status\":\"" + sent + "\",\"context\":\""
                + sent + "\",\"factors\":{\"" + sent + "\":\"verified\"},"
                + "\"humanConfidence\":\"" + sent + "\","
                + "\"humanConfidenceNullReason\":\"No " + sent + "\"}");

            RedeemResult redeemed =
                licensed.redeem(validDid, "sealed", "abc").join();

            assertEquals("{\"status\":\"[hidden]\",\"context\":\"[hidden]\","
                + "\"factors\":{\"[hidden]\":\"verified\"},"
                + "\"humanConfidence\":\"[hidden]\","
                + "\"humanConfidenceNullReason\":\"No [hidden]\"}",
                redeemed.getRaw());
            assertEquals("[hidden]", redeemed.getStatusValue());
            assertEquals("[hidden]", redeemed.getContextValue());
            assertEquals(Collections.singleton("[hidden]"),
                redeemed.getFactors().keySet());
            assertEquals("[hidden]", redeemed.getHumanConfidenceValue());
            assertFalse(redeemed.toString(),
                redeemed.toString().contains("12"));

            transport.queue(200, "{\"valid\":true,\"humanConfidence\":\""
                + sent + "\"}");
            Verification verified = licensed.verifyDetailed(validDid).join();
            assertEquals(
                "{\"valid\":true,\"humanConfidence\":\"[hidden]\"}",
                verified.getRaw());
            assertEquals("[hidden]", verified.getHumanConfidenceValue());
            assertFalse(verified.toString(),
                verified.toString().contains("12"));

            // A 503 body that isn't JSON, and a 400 that says invalid.
            transport.queue(503, "Busy, " + sent + ".");
            assertEquals("Busy, [hidden].",
                licensed.redeem(validDid, "sealed", "abc").join().getRaw());
            transport.queue(400, "{\"valid\":false,\"x\":\"" + sent + "\"}");
            assertEquals("{\"valid\":false,\"x\":\"[hidden]\"}",
                licensed.verifyDetailed(validDid).join().getRaw());
        }
    }

    /**
     * A key of digits is hidden where it is a number. An errors list shows a
     * number as it was sent, not rounded or with another exponent.
     */
    @Test
    public void numbers_HideAKeyOfDigits() {
        for (String key : new String[] {
                "123456789012345678901234567890", "1234567890", "12345678e9",
                "0.00000001234567", "12345678901234567890.1234567890" }) {
            DidClient licensed = clientWith(key, transport);
            transport.queue(200,
                "{\"context\":\"verified\",\"a\" : " + key + " ,\"b\":1.50}");
            assertEquals("{\"context\":\"verified\",\"a\" : \"[hidden]\" ,"
                + "\"b\":1.50}",
                licensed.redeem(validDid, "sealed", "abc").join().getRaw());

            transport.queue(400, "{\"errors\":[\"No\"," + key + ",1.50]}");
            assertEquals("No [hidden] 1.50",
                failure(IllegalArgumentException.class,
                    licensed.redeem(validDid, "sealed", "abc")).getMessage());
            transport.queue(400, "{\"errors\":[\"No\"," + key + ",1.50]}");
            assertEquals("No [hidden] 1.50",
                failure(IllegalArgumentException.class,
                    licensed.verifyDetailed(validDid)).getMessage());
        }
    }

    /** An answer without the key keeps every byte. */
    @Test
    public void results_WithoutTheKeyAreUnchanged() {
        DidClient licensed = clientWith("1234567890|SECRET/KEY+12=3",
            transport);
        for (String body : new String[] {
                "{ \"context\" : \"verified\", \"a\":\"\\u0053ECRET\\/KEY\","
                    + " \"n\":12345678901, \"m\":1.50E+3, \"%\":\"%2f+\" }",
                "not json \\u00 \\ %2 %zz 100%",
                "" }) {
            transport.queue(200, body);
            assertSame(body,
                licensed.redeem(validDid, "sealed", "abc").join().getRaw());
        }
    }

    /**
     * The key list goes through the same search. A date that can't be read
     * is in the message cut short, with the key hidden.
     */
    @Test
    public void publicKeys_KeyInAnUnreadableDateIsHidden() {
        String before = String.join("", Collections.nCopies(56, "x"));
        for (String sent : ESCAPED) {
            transport.queue(200, "[{\"startsAt\":\"" + before + sent
                + "\",\"publicKey\":\"x\"}]");

            DidHttpException error = failure(DidHttpException.class,
                clientWith(ESCAPED_KEY, transport).publicKeys());

            assertFalse(error.getMessage(),
                error.getMessage().toLowerCase(Locale.ROOT)
                    .contains("secret"));
            assertFalse(error.getBody(), error.getBody().contains("12"));
        }
    }

    /**
     * The error for a valid that can't be read has the key hidden, and keeps
     * where it came from.
     */
    @Test
    public void verify_UnreadableValidKeepsWhereItCameFrom() {
        for (String valid : new String[] { "\"maybe\"", "51234567890" }) {
            transport.queue(200, "{\"valid\":" + valid + "}");
            Throwable error = failure(org.json.JSONException.class,
                clientWith("1234567890", transport)
                    .verifyDetailed(validDid));
            assertTrue(error.getStackTrace()[0].getClassName()
                .startsWith("org.json."));
            assertFalse(error.getMessage(),
                error.getMessage().contains("1234567890"));
        }
    }

    /**
     * A refusal that names a member twice is given with its body, and the
     * key hidden, whether or not the name is the key.
     */
    @Test
    public void verify_RefusalWithANameTwiceIsGivenWithItsBody() {
        List<String> names = new ArrayList<String>(Arrays.asList(ESCAPED));
        names.add(ESCAPED_KEY);
        names.add("other");
        for (String name : names) {
            for (int status : new int[] { 200, 400 }) {
                String body = "{\"errors\":[\"x\"],\"" + name
                    + "\":1,\"" + name + "\":2}";
                transport.queue(status, body);
                DidHttpException detailed = failure(DidHttpException.class,
                    clientWith(ESCAPED_KEY, transport)
                        .verifyDetailed(validDid));
                transport.queue(status, body);
                DidHttpException plain = failure(DidHttpException.class,
                    clientWith(ESCAPED_KEY, transport).verify(validDid));
                for (DidHttpException error : new DidHttpException[] {
                        detailed, plain }) {
                    assertEquals(status, error.getStatusCode());
                    assertNoPartOf(ESCAPED_KEY, error.getMessage());
                    assertNoPartOf(ESCAPED_KEY, error.getBody());
                    assertTrue(error.getBody(), error.getBody().startsWith(
                        "{\"errors\":[\"x\"],\""
                        + (name.equals("other") ? name : "[hidden]")));
                }
            }
        }
    }

    /** A key with a quote mark is hidden in text that isn't JSON. */
    @Test
    public void errors_AKeyWithAQuoteMarkIsHidden() {
        String key = "SECRET\"KEY\"12";
        for (String body : new String[] {
                "Refused " + key, key, "{\"a\":" + key + "}",
                "{\"errors\":[\"" + key + "\"]}", key + "\"" }) {
            transport.queue(500, body);
            DidHttpException error = failure(DidHttpException.class,
                clientWith(key, transport).verifyDetailed(validDid));
            assertEquals(body.replace(key, "[hidden]"), error.getBody());
            transport.queue(503, body);
            assertEquals(body.replace(key, "[hidden]"),
                clientWith(key, transport)
                    .redeem(validDid, "sealed", "abc").join().getRaw());
        }
    }

    /** The License Key alone is hidden in a value that isn't a reason. */
    @Test
    public void results_OtherMembersAreUnchanged() {
        transport.queue(200, "{\"context\":\"sealed\",\"a\":\"abc\"}");
        assertEquals("{\"context\":\"sealed\",\"a\":\"abc\"}",
            clientWith(ESCAPED_KEY, transport)
                .redeem(validDid, "sealed", "abc").join().getRaw());
    }

    /**
     * Half of a character that is percent encoded is never replaced, whatever
     * comes after it.
     */
    @Test
    public void hide_HalfACharacterIsKept() {
        for (String key : new String[] { "80KEY", "99KEY", "XXKEY" }) {
            assertEquals("x%F0%9F%98%[hidden]",
                new HiddenText(key, "x\ud83d")
                    .hide("x%F0%9F%98%" + key));
        }
        assertEquals("[hidden]b", new HiddenText("KEY", "x\ud83d\ude00")
            .hide("x%F0%9F%98%80b"));
    }

    /** A value of one letter is replaced as one where it runs on. */
    @Test
    public void hide_ARunOfOneLetterIsReplacedAsOne() {
        assertEquals("[hidden]b", new HiddenText(null, repeat("a", 1000))
            .hide(repeat("a", 3000) + "b"));
    }

    /** The key is hidden as the name of each member of an object. */
    @Test
    public void results_NamesThatAreTheKeyAreHidden() {
        String names = String.join(",",
            Collections.nCopies(100, "\"SECRET/KEY+12=3\":1"));
        transport.queue(200, "{" + names + "}");

        String raw = clientWith(ESCAPED_KEY, transport)
            .redeem(validDid, "sealed", "abc").join().getRaw();

        assertTrue(raw.startsWith("{\"[hidden]\":1,\"[hidden]2\":1,"));
        assertTrue(raw.endsWith(",\"[hidden]100\":1}"));
    }

    /** The error for a redirect hides all that a redeem sends. */
    @Test
    public void redeem_RedirectHidesTheSealedResultAndTransaction() {
        transport.queue(302, LONG_SEALED + " " + LONG_TRANSACTION);

        assertHoldsNoPart(302, failure(DidHttpException.class,
            longLicenceClient().redeem(
                validDid, LONG_SEALED, LONG_TRANSACTION)));
    }

    /** An error of a transport with a status and a body of its own. */
    static final class LibraryError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        final int status = 503;
        final String body;

        LibraryError(String message, String body) {
            super(message);
            this.body = body;
        }
    }

    /** Errors of a transport made with the text given. */
    static List<Throwable> transportErrors(String sent) {
        IOException inner = new IOException("Sent " + sent);
        IOException other = new IOException("Failed");
        other.addSuppressed(inner);
        return Arrays.<Throwable>asList(
            inner,
            other,
            new IOException("Failed", inner),
            new java.net.ConnectException(sent),
            new IllegalStateException("Failed", inner),
            new java.util.concurrent.CancellationException(sent),
            new java.util.concurrent.TimeoutException(sent),
            new LibraryError(sent, sent),
            new DidHttpException(sent, 502, sent));
    }

    /** All that an error says and where it came from, as text. */
    static String printed(Throwable error) {
        java.io.StringWriter text = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(text, true));
        return text.toString();
    }

    /** A transport that throws rather than failing its future. */
    static HttpTransport throwing(final RuntimeException failure) {
        return new HttpTransport() {
            @Override
            public CompletableFuture<Response> send(Request request) {
                throw failure;
            }
        };
    }

    /**
     * An error of the caller's own transport is the same object, with all it
     * says as it was, whether its future fails or it throws.
     */
    @Test
    public void transportError_IsTheSameObject() {
        for (Throwable error : transportErrors(ESCAPED_KEY + " sealed abc")) {
            String before = printed(error);
            for (Throwable sent : new Throwable[] {
                    error, new CompletionException(error) }) {
                HeldTransport held = new HeldTransport();
                DidClient licensed = clientWith(ESCAPED_KEY, held);
                CompletableFuture<?> redeemed =
                    licensed.redeem(validDid, "sealed", "abc");
                held.fail(sent);
                assertSame(error, failure(Throwable.class, redeemed));
                CompletableFuture<?> verified =
                    licensed.verifyDetailed(validDid);
                held.fail(sent);
                assertSame(error, failure(Throwable.class, verified));
                CompletableFuture<?> keys = licensed.publicKeys();
                held.fail(sent);
                assertSame(error, failure(Throwable.class, keys));
            }
            if (error instanceof RuntimeException) {
                assertSame(error, failure(Throwable.class,
                    clientWith(ESCAPED_KEY,
                        throwing((RuntimeException) error))
                        .redeem(validDid, "sealed", "abc")));
            }
            assertEquals(before, printed(error));
        }
    }

    /**
     * The exception that holds an error of the caller's own transport has a
     * message without the License Key, the sealed result and the transaction.
     */
    static void assertHolderHides(
            CompletableFuture<?> answer, Throwable error, String... values) {
        try {
            answer.join();
            org.junit.Assert.fail("The call did not fail.");
        } catch (CompletionException holder) {
            assertSame(error, holder.getCause());
            for (String value : values) {
                assertFalse(holder.getMessage(),
                    holder.getMessage().contains(value));
            }
            assertTrue(holder.getMessage(), holder.getMessage()
                .startsWith(error.getClass().getName()));
        }
    }

    /** Every call's error for a transport that fails hides the values. */
    @Test
    public void transportError_TheMessageOfItsHolderHidesTheValues()
            throws Exception {
        String sealed = "Sealed+Result/0001=";
        FodId signed = key2.fodIdAt(canonicalPayload(), WEEK2);
        List<java.util.function.Function<DidClient, CompletableFuture<?>>>
            keyCalls = Arrays.asList(
                licensed -> licensed.publicKeys(),
                licensed -> licensed.publicKeyFor(signed),
                licensed -> licensed.verifySignatureDetailed(signed),
                licensed -> licensed.verifyDetailed(validDid));
        for (Throwable error : transportErrors(ESCAPED_KEY)) {
            for (java.util.function.Function<DidClient, CompletableFuture<?>>
                    call : keyCalls) {
                HeldTransport held = new HeldTransport();
                CompletableFuture<?> answer =
                    call.apply(clientWith(ESCAPED_KEY, held));
                held.fail(error);
                assertHolderHides(answer, error, ESCAPED_KEY);
                if (error instanceof RuntimeException) {
                    assertHolderHides(
                        call.apply(clientWith(ESCAPED_KEY,
                            throwing((RuntimeException) error))),
                        error, ESCAPED_KEY);
                }
            }
        }
        for (Throwable error : transportErrors(
                ESCAPED_KEY + " " + sealed + " trans-0001")) {
            HeldTransport held = new HeldTransport();
            CompletableFuture<?> answer = clientWith(ESCAPED_KEY, held)
                .redeem(validDid, sealed, "trans-0001");
            held.fail(error);
            assertHolderHides(answer, error,
                ESCAPED_KEY, sealed, "trans-0001");
            if (error instanceof RuntimeException) {
                assertHolderHides(
                    clientWith(ESCAPED_KEY,
                        throwing((RuntimeException) error))
                        .redeem(validDid, sealed, "trans-0001"),
                    error, ESCAPED_KEY, sealed, "trans-0001");
            }
        }
    }

    /** A {@link CompletionException} of a transport's own type. */
    private static final class OwnCompletionError extends CompletionException {

        private static final long serialVersionUID = 1L;

        OwnCompletionError(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * A transport that fails with a {@link CompletionException}, as a stage
     * after another future does, has its error held in the client's own, on
     * every call. One of a type of its own is the error itself.
     */
    @Test
    public void transportCompletionException_IsHeldInTheClients()
            throws Exception {
        String sealed = "Sealed+Result/0001=";
        String sent = ESCAPED_KEY + " " + sealed + " trans-0001";
        FodId signed = key2.fodIdAt(canonicalPayload(), WEEK2);
        IOException error = new IOException("Sent " + ESCAPED_KEY);
        List<java.util.function.Function<DidClient, CompletableFuture<?>>>
            calls = Arrays.asList(
                licensed -> licensed.publicKeys(),
                licensed -> licensed.publicKeyFor(signed),
                licensed -> licensed.verifySignatureDetailed(signed),
                licensed -> licensed.verifyDetailed(validDid),
                licensed -> licensed.redeem(validDid, sealed, "trans-0001"));
        CompletionException own =
            new OwnCompletionError("Own " + ESCAPED_KEY, error);
        CompletionException alone =
            new CompletionException("Alone " + ESCAPED_KEY, null);
        for (java.util.function.Function<DidClient, CompletableFuture<?>>
                call : calls) {
            for (CompletionException failure : Arrays.asList(
                    new CompletionException(error),
                    new CompletionException(sent, error),
                    own,
                    alone)) {
                Throwable expected =
                    failure == own || failure == alone ? failure : error;
                HeldTransport held = new HeldTransport();
                // As a transport over sendAsync(...).thenApply(...) fails.
                HttpTransport staged =
                    request -> held.send(request).thenApply(r -> r);
                for (HttpTransport used : new HttpTransport[] {
                        held, staged }) {
                    CompletableFuture<?> answer =
                        call.apply(clientWith(ESCAPED_KEY, used));
                    held.fail(failure);
                    assertHolderHides(answer, expected,
                        ESCAPED_KEY, sealed, "trans-0001");
                }
                assertHolderHides(
                    call.apply(clientWith(ESCAPED_KEY, throwing(failure))),
                    expected, ESCAPED_KEY, sealed, "trans-0001");
            }
        }
    }

    /**
     * The error for a transport that answers no future names the endpoint
     * with the key in its URL hidden.
     */
    @Test
    public void transportAnswersNoFuture_TheKeyInTheUrlIsHidden() {
        DidClient unanswered = DidClient.builder(ESCAPED_KEY)
            .endpoint(ENDPOINT).transport(request -> null).build();
        String message = failure(
            IOException.class, unanswered.publicKeys()).getMessage();
        assertTrue(message, message.contains("id/key/[hidden]"));
    }

    /**
     * The key is hidden in a raw body with each kind of escape, and a raw body
     * without the key is unchanged.
     */
    @Test
    public void results_KeyInARawBodyWithEscapesIsHidden() {
        DidClient licensed = clientWith(ESCAPED_KEY, transport);
        for (String part : new String[] {
                "a", "\\n", "\\u0053", "%53", "%", "\\\\", "SECRET/KEY+12=" }) {
            StringBuilder body = new StringBuilder("{\"a\":\"");
            while (body.length() < 3000) {
                body.append(part);
            }
            String without = body + " \"}";
            transport.queue(200, without);
            assertSame(without,
                licensed.redeem(validDid, "sealed", "abc").join().getRaw());
            transport.queue(200, body + " " + ESCAPED[3] + "\"}");
            assertTrue(licensed.redeem(validDid, "sealed", "abc").join()
                .getRaw().endsWith(" [hidden]\"}"));
        }
    }

    private static void assertKeysHidden(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String text = t.toString();
            if (t instanceof DidHttpException) {
                text += " " + ((DidHttpException) t).getBody();
            }
            text = text.toLowerCase(Locale.ROOT);
            assertFalse(text, text.contains("key123"));
            assertFalse(text, text.contains("key456"));
        }
    }

    private DidClient licensedClient() {
        return DidClient.builder("resource")
            .licenseKey(TEST_LICENCE)
            .endpoint(ENDPOINT)
            .transport(transport)
            .clock(clock)
            .build();
    }

    @Test
    public void redeem_WithoutLicenceKeyOmitsTheField() throws Exception {
        DidClient noLicence = DidClient.builder("resource")
            .endpoint(ENDPOINT).transport(transport).build();
        transport.queue(200, "{\"context\":\"unreadable\"}");

        noLicence.redeem(validDid, "sealed", null).join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertFalse(form.contains("license"));
        assertTrue(form.endsWith("&challenge="));
    }

    @Test
    public void redeem_FormEncodesTheValues() throws Exception {
        transport.queue(200, "{\"context\":\"unreadable\"}");
        // The standard alphabet with padding, as the cloud issues it, so
        // the form has characters that need encoding.
        String standard = key2.fodIdAt(canonicalPayload(), WEEK2).asBase64();
        assertTrue(standard.endsWith("="));

        client.redeem(standard, "a b&c", "x=y").join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertTrue(form.startsWith(
            "resource=resource&51did=" + DidClient.encode(standard) + "&"));
        assertTrue(form.contains("%3D&sealedResult="));
        assertTrue(form.contains("&sealedResult=a+b%26c&"));
        assertTrue(form.contains("&transaction=x%3Dy&"));
        assertTrue(form.contains("&result=a+b%26c&"));
        assertTrue(form.contains("&challenge=x%3Dy&"));
    }

    // ----- Sealed result, transaction, status and Human Confidence -----

    /**
     * The words the cloud gives in {@code humanConfidenceNullReason} to a
     * call that presents no License Key valid for Human Confidence.
     */
    private static final String NULL_REASON = "humanConfidence is a paid "
        + "feature. You need a License Key valid for Human Confidence, "
        + "presented on this call, to retrieve it. Visit "
        + "https://51degrees.com/pricing for details";

    /** The message the cloud adds for a call that sends {@code result}. */
    private static final String OBSOLETE = "[\"result is obsolete. "
        + "Use sealedResult.\",\"challenge is obsolete. Use transaction.\"]";

    private static final String FACTORS = "{\"transport\":\"verified\","
        + "\"device\":\"mismatch\",\"browserip\":\"verified\","
        + "\"connectionip\":\"verified\",\"asn\":\"verified\","
        + "\"platformname\":\"verified\",\"platformversion\":\"mismatch\","
        + "\"browsername\":\"verified\",\"browserversion\":\"notrecorded\"}";

    private static final String TIMES =
        "\"verifiedAt\":\"2026-08-07T09:15:32Z\",\"secondsSinceVerified\":3";

    /**
     * Each redeem answer today's cloud gives, beside the same answer from a
     * cloud that adds {@code status}, {@code humanConfidence} or
     * {@code humanConfidenceNullReason}, and {@code obsolete}, with the
     * HTTP status of both. The new fields are in the order the cloud writes
     * them.
     */
    private static final Object[][] REDEEM_ANSWERS = {
        {200,
            "{\"signature\":\"verified\",\"context\":\"verified\","
                + TIMES + "}",
            "{\"signature\":\"verified\",\"context\":\"verified\","
                + "\"humanConfidence\":\"High\",\"status\":\"success\","
                + TIMES + ",\"obsolete\":" + OBSOLETE + "}"},
        {200,
            "{\"signature\":\"verified\",\"context\":\"mismatch\","
                + "\"factors\":" + FACTORS + "," + TIMES + "}",
            "{\"signature\":\"verified\",\"context\":\"mismatch\","
                + "\"factors\":" + FACTORS + ","
                + "\"humanConfidenceNullReason\":\"" + NULL_REASON + "\","
                + "\"status\":\"success\"," + TIMES + "}"},
        {200,
            "{\"signature\":\"invalid\",\"context\":\"nocontext\","
                + TIMES + "}",
            "{\"signature\":\"invalid\",\"context\":\"nocontext\","
                + "\"humanConfidence\":\"Absent\",\"status\":\"success\","
                + TIMES + ",\"obsolete\":" + OBSOLETE + "}"},
        {200,
            "{\"context\":\"expired\"," + TIMES + "}",
            "{\"context\":\"expired\",\"status\":\"expired\"," + TIMES
                + ",\"obsolete\":" + OBSOLETE + "}"},
        {200,
            "{\"context\":\"replayed\"}",
            "{\"context\":\"replayed\",\"status\":\"replayed\"}"},
        {200,
            "{\"context\":\"unreadable\"}",
            "{\"context\":\"unreadable\",\"status\":\"unreadable\","
                + "\"obsolete\":" + OBSOLETE + "}"},
        {503,
            "{\"context\":\"unconfirmed\"}",
            "{\"context\":\"unconfirmed\",\"status\":\"unconfirmed\"}"},
    };

    /**
     * Every answer from a cloud that adds the new fields reads, through
     * every member that existed before them, exactly as today's answer
     * does. A caller that has not changed its code sees no difference.
     */
    @Test
    public void redeem_NewAnswersReadExactlyAsTodays() throws Exception {
        for (Object[] answer : REDEEM_ANSWERS) {
            int status = (Integer) answer[0];
            transport.queue(status, (String) answer[1]);
            RedeemResult today =
                client.redeem(validDid, "sealed", "abc").join();
            transport.queue(status, (String) answer[2]);
            RedeemResult now =
                client.redeem(validDid, "sealed", "abc").join();

            String which = (String) answer[2];
            assertEquals(which, today.getContext(), now.getContext());
            assertEquals(which, today.getContextValue(),
                now.getContextValue());
            assertEquals(which, today.getSignature(), now.getSignature());
            assertEquals(which, today.hasFactors(), now.hasFactors());
            assertEquals(which, new ArrayList<String>(
                today.getFactors().keySet()),
                new ArrayList<String>(now.getFactors().keySet()));
            assertEquals(which, today.getFactors(), now.getFactors());
            assertEquals(which, today.getVerifiedAt(), now.getVerifiedAt());
            assertEquals(which, today.getSecondsSinceVerified(),
                now.getSecondsSinceVerified());
            assertEquals(which, today.getStatusCode(), now.getStatusCode());
            // And the outcome reads the same from either answer, from
            // status where the cloud sent it and from context otherwise.
            assertEquals(which, today.getOutcome(), now.getOutcome());
        }
    }

    /**
     * The sealed result and the transaction go under their current names,
     * which a cloud that knows them reads, and again under the obsolete
     * names, which a cloud from before them reads.
     */
    @Test
    public void redeem_SendsSealedResultAndTransaction_AndTheObsoleteNames()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"verified\",\"status\":\"success\"}");

        client.redeem(validDid, "sealed+value", "abc").join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertTrue(form, form.contains(
            "&sealedResult=sealed%2Bvalue&transaction=abc"
            + "&result=sealed%2Bvalue&challenge=abc"));
        assertTrue(form, form.endsWith("&license=licence"));
    }

    @Test
    public void redeem_NoTransactionSendsBothNamesEmpty() throws Exception {
        transport.queue(200, "{\"context\":\"unreadable\","
            + "\"status\":\"unreadable\"}");

        client.redeem(validDid, "sealed", null).join();

        String form = new String(
            transport.last().getBody(), StandardCharsets.UTF_8);
        assertTrue(form, form.contains("&transaction=&"));
        assertTrue(form, form.contains("&challenge=&")
            || form.endsWith("&challenge="));
    }

    @Test
    public void redeem_SuccessReadsEveryHumanConfidenceValue()
            throws Exception {
        String[] words = {"High", "Medium", "Low", "Absent"};
        HumanConfidence[] values = {
            HumanConfidence.HIGH, HumanConfidence.MEDIUM,
            HumanConfidence.LOW, HumanConfidence.ABSENT,
        };
        for (int i = 0; i < words.length; i++) {
            transport.queue(200, "{\"signature\":\"verified\","
                + "\"context\":\"verified\",\"humanConfidence\":\""
                + words[i] + "\",\"status\":\"success\"," + TIMES + "}");

            RedeemResult result =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(Outcome.SUCCESS, result.getOutcome());
            assertEquals("success", result.getStatusValue());
            assertEquals(values[i], result.getHumanConfidence());
            assertEquals(words[i], result.getHumanConfidenceValue());
            assertNull(result.getHumanConfidenceNullReason());
            assertEquals(RedeemResult.Context.VERIFIED, result.getContext());
        }
    }

    @Test
    public void redeem_SuccessWithoutAHumanConfidenceKeyReadsTheReason()
            throws Exception {
        transport.queue(200, (String) REDEEM_ANSWERS[1][2]);

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(Outcome.SUCCESS, result.getOutcome());
        assertNull(result.getHumanConfidence());
        assertNull(result.getHumanConfidenceValue());
        assertEquals(NULL_REASON, result.getHumanConfidenceNullReason());
        assertEquals(RedeemResult.Context.MISMATCH, result.getContext());
        assertEquals(RedeemResult.Factor.NOT_RECORDED,
            result.getFactors().get("browserversion"));
    }

    /**
     * A successful redeem in today's shape, with no {@code status} and
     * neither Human Confidence field, reads as success with no Value and
     * a reason saying the cloud did not return one.
     */
    @Test
    public void redeem_TodaysSuccessSaysNoValueWasReturned()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"verified\"," + TIMES + "}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(Outcome.SUCCESS, result.getOutcome());
        assertNull(result.getStatusValue());
        assertEquals(RedeemResult.Context.VERIFIED, result.getContext());
        assertNull(result.getHumanConfidence());
        assertNull(result.getHumanConfidenceValue());
        assertEquals("No value: the remote server returned no Human Confidence Value. Check that the cloud endpoint supports Human Confidence.",
            result.getHumanConfidenceNullReason());
    }

    @Test
    public void redeem_FailuresReadTheirOutcomeAndNoHumanConfidence()
            throws Exception {
        Outcome[] outcomes = {
            Outcome.EXPIRED, Outcome.REPLAYED, Outcome.UNREADABLE,
            Outcome.UNCONFIRMED,
        };
        for (int i = 0; i < outcomes.length; i++) {
            Object[] answer = REDEEM_ANSWERS[3 + i];
            transport.queue((Integer) answer[0], (String) answer[2]);

            RedeemResult result =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(outcomes[i], result.getOutcome());
            assertEquals(outcomes[i].getValue(), result.getStatusValue());
            assertEquals(outcomes[i].getValue(), result.getContextValue());
            assertEquals(RedeemResult.Signature.UNKNOWN,
                result.getSignature());
            assertNull(result.getHumanConfidence());
            assertNull(result.getHumanConfidenceNullReason());
        }
    }

    @Test
    public void redeem_UnknownStatusFailsClosedAndKeepsTheRawValue()
            throws Exception {
        transport.queue(200, "{\"context\":\"something-new\","
            + "\"status\":\"something-new\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(Outcome.UNREADABLE, result.getOutcome());
        assertEquals("something-new", result.getStatusValue());
    }

    @Test
    public void redeem_StatusInOtherLettersReadsAsItsOutcome()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"verified\",\"status\":\"Success\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(Outcome.SUCCESS, result.getOutcome());
        assertEquals("Success", result.getStatusValue());
    }

    /**
     * A cloud from before {@code status} gave the outcome in
     * {@code context}, so the outcome is read from there. Each of the four
     * failure words is that failure. Only a verdict the check reached is
     * success, and {@code notcheckable} is not one of them. Anything else
     * fails closed.
     */
    @Test
    public void redeem_WithoutStatusReadsTheOutcomeFromContext()
            throws Exception {
        String[] contexts = {
            "verified", "mismatch", "nocontext", "misconfigured",
            "invaliddate", "notcheckable", "expired", "replayed",
            "unreadable", "unconfirmed", "something-new",
        };
        Outcome[] outcomes = {
            Outcome.SUCCESS, Outcome.SUCCESS, Outcome.SUCCESS,
            Outcome.SUCCESS, Outcome.SUCCESS, Outcome.UNREADABLE,
            Outcome.EXPIRED, Outcome.REPLAYED, Outcome.UNREADABLE,
            Outcome.UNCONFIRMED, Outcome.UNREADABLE,
        };
        for (int i = 0; i < contexts.length; i++) {
            transport.queue(200, "{\"context\":\"" + contexts[i] + "\"}");

            RedeemResult result =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(contexts[i], outcomes[i], result.getOutcome());
            assertNull(result.getStatusValue());
            assertNull(result.getHumanConfidence());
        }

        transport.queue(200, "{}");
        assertEquals(Outcome.UNREADABLE,
            client.redeem(validDid, "sealed", "abc").join().getOutcome());
    }

    @Test
    public void humanConfidence_UnknownWordIsAbsentAndKeepsTheRawValue()
            throws Exception {
        transport.queue(200, "{\"signature\":\"verified\","
            + "\"context\":\"verified\",\"humanConfidence\":\"Certain\","
            + "\"status\":\"success\"}");

        RedeemResult result =
            client.redeem(validDid, "sealed", "abc").join();

        assertEquals(HumanConfidence.ABSENT, result.getHumanConfidence());
        assertEquals("Certain", result.getHumanConfidenceValue());
        assertEquals(HumanConfidence.LOW, HumanConfidence.fromValue("low"));
        assertNull(HumanConfidence.fromValue(null));
    }

    @Test
    public void outcomeAndHumanConfidence_GetValue_AreTheCloudsWords() {
        assertEquals("success", Outcome.SUCCESS.getValue());
        assertEquals("expired", Outcome.EXPIRED.getValue());
        assertEquals("replayed", Outcome.REPLAYED.getValue());
        assertEquals("unconfirmed", Outcome.UNCONFIRMED.getValue());
        assertEquals("unreadable", Outcome.UNREADABLE.getValue());
        assertEquals(Outcome.UNREADABLE, Outcome.fromValue(null));
        assertEquals("High", HumanConfidence.HIGH.getValue());
        assertEquals("Medium", HumanConfidence.MEDIUM.getValue());
        assertEquals("Low", HumanConfidence.LOW.getValue());
        assertEquals("Absent", HumanConfidence.ABSENT.getValue());
    }

    /**
     * The verify answers a cloud that adds {@code humanConfidence} or
     * {@code humanConfidenceNullReason} gives read exactly as today's
     * through {@link DidClient#verify(String)}.
     */
    @Test
    public void verify_NewAnswersReadExactlyAsTodays() throws Exception {
        String[] answers = {
            "{\"valid\":true}",
            "{\"valid\":true,\"humanConfidence\":\"High\"}",
            "{\"valid\":true,\"humanConfidence\":\"Absent\"}",
            "{\"valid\":true,\"humanConfidenceNullReason\":\""
                + NULL_REASON + "\"}",
        };
        for (String answer : answers) {
            transport.queue(200, answer);
            assertTrue(answer, client.verify(validDid).join());
        }
        transport.queue(400, "{\"valid\":false}");
        assertFalse(client.verify(validDid).join());
    }

    @Test
    public void verifyDetailed_ReadsTheHumanConfidenceValue()
            throws Exception {
        transport.queue(200, "{\"valid\":true,\"humanConfidence\":\"Low\"}");
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        Verification verification = client.verifyDetailed(fodId).join();

        assertTrue(verification.isValid());
        assertEquals(HumanConfidence.LOW, verification.getHumanConfidence());
        assertEquals("Low", verification.getHumanConfidenceValue());
        assertNull(verification.getHumanConfidenceNullReason());
        assertEquals(200, verification.getStatusCode());
    }

    /**
     * A client with a License Key sends it on the detailed call, in the
     * form body of a POST so it never reaches a URL. The boolean verify
     * call stays the open GET with no License Key.
     */
    @Test
    public void verifyDetailed_SendsTheLicenceKeyInTheFormBody()
            throws Exception {
        DidClient licensed = licensedClient();
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);
        String id = fodId.asBase64Url();

        transport.queue(200, "{\"valid\":true,\"humanConfidence\":\"High\"}");
        Verification verification = licensed.verifyDetailed(fodId).join();
        assertEquals(HumanConfidence.HIGH, verification.getHumanConfidence());

        HttpTransport.Request detailed = transport.last();
        assertEquals("POST", detailed.getMethod());
        assertEquals(ENDPOINT + "id/verify", detailed.getUrl());
        assertTrue(detailed.getHeaders().get("Content-Type")
            .startsWith("application/x-www-form-urlencoded"));
        assertEquals("resource=resource&51did=" + id + "&owid=" + id
            + "&license=" + TEST_LICENCE,
            new String(detailed.getBody(), StandardCharsets.UTF_8));

        transport.queue(200, "{\"valid\":true}");
        assertTrue(licensed.verify(fodId).join());

        HttpTransport.Request plain = transport.last();
        assertEquals("GET", plain.getMethod());
        assertEquals(ENDPOINT + "id/verify/resource?51did=" + id
            + "&owid=" + id, plain.getUrl());
        assertNull(plain.getBody());
        assertFalse(plain.getUrl().contains(TEST_LICENCE));
    }

    /** A client without a License Key makes the same GET verify makes. */
    @Test
    public void verifyDetailed_WithoutLicenceKeySendsTheOpenGet()
            throws Exception {
        DidClient noLicence = DidClient.builder("resource")
            .endpoint(ENDPOINT).transport(transport).build();
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);
        transport.queue(200, "{\"valid\":true,\"humanConfidenceNullReason\":\""
            + NULL_REASON + "\"}");

        Verification verification = noLicence.verifyDetailed(fodId).join();

        assertEquals(NULL_REASON,
            verification.getHumanConfidenceNullReason());
        HttpTransport.Request request = transport.last();
        assertEquals("GET", request.getMethod());
        assertEquals(ENDPOINT + "id/verify/resource?51did="
            + fodId.asBase64Url() + "&owid=" + fodId.asBase64Url(),
            request.getUrl());
        assertNull(request.getBody());
    }

    /** The License Key the detailed call sent is hidden in its errors. */
    @Test
    public void verifyDetailed_HidesTheLicenceKeyInErrors() {
        DidClient licensed = licensedClient();

        transport.queue(401, "{\"errors\":[\"Key " + TEST_LICENCE
            + " is not valid.\"]}");
        DidHttpException error = failure(DidHttpException.class,
            licensed.verifyDetailed(validDid));
        assertFalse(error.getMessage().contains(TEST_LICENCE_LAST_FOUR));
        assertTrue(error.getMessage().contains(HIDDEN));

        transport.queue(400, "{\"errors\":[\"Key " + TEST_LICENCE
            + " is not valid.\"]}");
        IllegalArgumentException refused = failure(
            IllegalArgumentException.class,
            licensed.verifyDetailed(validDid));
        assertFalse(refused.getMessage().contains(TEST_LICENCE_LAST_FOUR));
        assertTrue(refused.getMessage().contains(HIDDEN));
    }

    @Test
    public void verifyDetailed_ReadsTheReasonWhereThereIsNoValue()
            throws Exception {
        transport.queue(200, "{\"valid\":true,\"humanConfidenceNullReason\":\""
            + NULL_REASON + "\"}");

        Verification verification = client.verifyDetailed(validDid).join();

        assertTrue(verification.isValid());
        assertNull(verification.getHumanConfidence());
        assertEquals(NULL_REASON,
            verification.getHumanConfidenceNullReason());
    }

    @Test
    public void verifyDetailed_TodaysAnswersCarryNoValue() throws Exception {
        transport.queue(200, "{\"valid\":true}");
        Verification valid = client.verifyDetailed(validDid).join();
        assertTrue(valid.isValid());
        assertNull(valid.getHumanConfidence());
        assertEquals("No value: the remote server returned no Human Confidence Value. Check that the cloud endpoint supports Human Confidence.",
            valid.getHumanConfidenceNullReason());

        transport.queue(400, "{\"valid\":false}");
        Verification invalid = client.verifyDetailed(validDid).join();
        assertFalse(invalid.isValid());
        assertNull(invalid.getHumanConfidence());
        assertEquals(400, invalid.getStatusCode());
    }

    /**
     * Only a 200 can say valid. A 400 holding valid true, with a Value and
     * a reason, is still invalid, and nothing else is read from it.
     */
    @Test
    public void verifyDetailed_400IsInvalidWhateverValidSays()
            throws Exception {
        String body = "{\"valid\":true,\"humanConfidence\":\"High\","
            + "\"humanConfidenceNullReason\":\"" + NULL_REASON + "\"}";
        transport.queue(400, body);

        Verification verification = client.verifyDetailed(validDid).join();

        assertFalse(verification.isValid());
        assertNull(verification.getHumanConfidence());
        assertNull(verification.getHumanConfidenceValue());
        assertNull(verification.getHumanConfidenceNullReason());
        assertEquals(400, verification.getStatusCode());
        assertEquals(body, verification.getRaw());

        transport.queue(400, body);
        assertFalse(client.verify(validDid).join());
    }

    /**
     * The verify and redeem answers read the Human Confidence fields the
     * same way.
     */
    @Test
    public void verifyAndRedeem_ReadTheHumanConfidenceFieldsAlike()
            throws Exception {
        String[] fields = {
            "\"humanConfidence\":\"High\"",
            "\"humanConfidence\":\"something-new\"",
            "\"humanConfidenceNullReason\":\"" + NULL_REASON + "\"",
            "\"humanConfidence\":null",
        };
        for (String field : fields) {
            transport.queue(200, "{\"valid\":true," + field + "}");
            Verification verification =
                client.verifyDetailed(validDid).join();
            transport.queue(200, "{\"signature\":\"verified\","
                + "\"context\":\"verified\",\"status\":\"success\","
                + field + "}");
            RedeemResult redeemed =
                client.redeem(validDid, "sealed", "abc").join();

            assertEquals(field, verification.getHumanConfidence(),
                redeemed.getHumanConfidence());
            assertEquals(field, verification.getHumanConfidenceValue(),
                redeemed.getHumanConfidenceValue());
            assertEquals(field, verification.getHumanConfidenceNullReason(),
                redeemed.getHumanConfidenceNullReason());
        }
    }

    @Test
    public void verifyDetailed_FailsAsVerifyDoes() {
        transport.queue(401, "{\"errors\":[\"bad key\"]}");
        DidHttpException error = failure(DidHttpException.class,
            client.verifyDetailed(validDid));
        assertEquals(401, error.getStatusCode());

        failure(IllegalArgumentException.class,
            client.verifyDetailed(repeat('A', 8192)));
    }

    // ----- Malformed input never reaches the network -----

    @Test
    public void verify_MalformedStringIsRefusedBeforeTransport() {
        // Not base64 at all, so the OWID reader's own status is the reason,
        // and neither a key fetch nor the verify call happens.
        IllegalArgumentException error = failure(
            IllegalArgumentException.class,
            client.verify("This is not a 51Did!"));

        assertTrue(error.getMessage(),
            error.getMessage().contains("INVALID_BASE64"));
        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verify_ShortPayloadStringIsRefusedBeforeTransport()
            throws Exception {
        // A genuine envelope whose payload cannot carry the 51Did header.
        String tooShort = key2.signedOwidAt(new byte[3], WEEK2).asBase64();

        IllegalArgumentException error = failure(
            IllegalArgumentException.class, client.verify(tooShort));

        assertTrue(error.getMessage(),
            error.getMessage().contains("PAYLOAD_TOO_SHORT"));
        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verifyAndRedeem_UnknownPayloadVersionIsNamed()
            throws Exception {
        byte[] payload = canonicalPayload();
        payload[FodId.FLAGS_OFFSET] |= 2 << 4;
        String versionTwo = key2.signedOwidAt(payload, WEEK2).asBase64();

        for (IllegalArgumentException error : Arrays.asList(
                failure(IllegalArgumentException.class,
                    client.verify(versionTwo)),
                failure(IllegalArgumentException.class,
                    client.redeem(versionTwo, "sealed", "abc")))) {
            assertEquals(
                "The value does not read as a 51Did: "
                    + "UNSUPPORTED_PAYLOAD_VERSION, payload version 2.",
                error.getMessage());
        }
        assertEquals(0, transport.requests.size());
    }

    @Test
    public void redeem_MalformedStringIsRefusedBeforeTransport()
            throws Exception {
        String tooShort = key2.signedOwidAt(
            Arrays.copyOf(canonicalRandomPayload(),
                FodId.RANDOM_PAYLOAD_LENGTH - 1), WEEK2).asBase64();

        failure(IllegalArgumentException.class,
            client.redeem("This is not a 51Did!", "sealed", "abc"));
        IllegalArgumentException error = failure(
            IllegalArgumentException.class,
            client.redeem(tooShort, "sealed", "abc"));

        assertTrue(error.getMessage(),
            error.getMessage().contains("INVALID_TYPE_PAYLOAD_LENGTH"));
        assertEquals(0, transport.requests.size());
    }

    @Test
    public void verify_LongerContextSectionStringReachesTheCloud()
            throws Exception {
        // Longer than any shape this package knows is still a 51Did, so it
        // is not turned away here and the cloud is asked as usual.
        transport.queue(200, "{\"valid\":true}");
        String longer = key2.fodIdAt(
            canonicalPayloadWithSection(600), WEEK2).asBase64Url();

        assertTrue(client.verify(longer).join());

        assertEquals(1, transport.requests.size());
    }

    // ----- Invalid is not the same as could not check -----

    @Test
    public void verifySignature_TamperedSignatureIsInvalidNotAnError()
            throws Exception {
        transport.queue(200, keyList("startsAt", false));
        // Answers the fetch made when the second fails with the held keys.
        transport.queue(200, keyList("startsAt", false));
        byte[] bytes = key2.fodIdAt(canonicalPayload(), WEEK2).asByteArray();
        bytes[bytes.length - 1] ^= (byte) 0xFF;
        FodIdParseResult read = FodId.tryFromByteArray(bytes);
        // Reading succeeds, because reading never checks the signature.
        assertTrue(read.isSuccess());
        assertEquals(FodIdParseStatus.PARSED, read.getStatus());

        assertEquals(DidClient.SignatureCheck.INVALID,
            client.verifySignatureDetailed(read.getValue()).join());
        assertFalse(client.verifySignature(read.getValue()).join());
    }

    @Test
    public void verifySignature_FirstKeyFetchFailureFailsRatherThanAnsweringFalse()
            throws Exception {
        // Nothing queued, so the key list cannot be fetched. That is an
        // error, never a verdict on the signature.
        FodId fodId = key2.fodIdAt(canonicalPayload(), WEEK2);

        failure(IOException.class, client.verifySignature(fodId));
        failure(IOException.class, client.verifySignatureDetailed(fodId));
    }

    // ----- The default transport -----

    @Test
    public void defaultTransport_RunsTheExchangeOnTheBuildersExecutor() {
        // The executor keeps the work rather than running it, so the
        // exchange never happens and the test needs no network. What it
        // shows is that the work was handed over at all, because the
        // calling thread must not do the blocking.
        Held work = new Held();
        DidClient onHold = DidClient.builder("resource")
            .endpoint(ENDPOINT).executor(work).build();

        CompletableFuture<List<SigningKey>> keys = onHold.publicKeys();

        assertEquals(1, work.tasks.size());
        assertFalse(keys.isDone());
    }

    @Test
    public void defaultTransport_ReportsAFailedExchangeThroughTheFuture() {
        Held work = new Held();
        HttpTransport blocking =
            new DidClient.UrlConnectionTransport(work);

        CompletableFuture<HttpTransport.Response> answer = blocking.send(
            new HttpTransport.Request("GET", "no-such-scheme://host/",
                Collections.<String, String>emptyMap(), null));

        assertFalse(answer.isDone());
        work.tasks.get(0).run();

        // An unknown scheme is a MalformedURLException, which is an
        // IOException, and it arrives through the future rather than
        // being thrown at whoever called send.
        failure(IOException.class, answer);
    }

    @Test
    public void defaultTransport_ReportsARefusedExecutorThroughTheFuture() {
        HttpTransport blocking = new DidClient.UrlConnectionTransport(
            work -> {
                throw new RejectedExecutionException("the pool is closed");
            });

        CompletableFuture<HttpTransport.Response> answer = blocking.send(
            new HttpTransport.Request("GET", ENDPOINT,
                Collections.<String, String>emptyMap(), null));

        failure(RejectedExecutionException.class, answer);
    }

    // ----- Helpers -----

    /**
     * The failure a future reports, taken from the cause of the
     * {@link CompletionException} that {@code join} reports it as, which
     * is how every failure of this client reaches a caller.
     */
    private static <T extends Throwable> T failure(
            Class<T> type, CompletableFuture<?> answer) {
        CompletionException reported =
            assertThrows(CompletionException.class, answer::join);
        Throwable cause = reported.getCause();
        assertNotNull("No cause on " + reported, cause);
        assertTrue(cause.toString(), type.isInstance(cause));
        return type.cast(cause);
    }

    /**
     * An identifier whose encoded form is longer than the client will take
     * from a caller. The identifier itself is perfectly good, so this only
     * shows that the object overloads pass through the same guard as the
     * string ones.
     */
    private static FodId overLongFodId(FodIdTestFactory factory, Instant date)
            throws OwidException {
        FodId fodId = factory.fodIdAt(canonicalPayloadWithSection(3200), date);
        assertTrue(fodId.asBase64Url().length() > 4096);
        return fodId;
    }

    private static String repeat(char value, int count) {
        char[] characters = new char[count];
        Arrays.fill(characters, value);
        return new String(characters);
    }

    private String keyList(String dateField, boolean withWeekStart) {
        JSONArray array = new JSONArray();
        array.put(keyEntry(dateField, WEEK1, key1, withWeekStart));
        array.put(keyEntry(dateField, WEEK2, key2, withWeekStart));
        array.put(keyEntry(dateField, WEEK3, key3, withWeekStart));
        return array.toString();
    }

    /**
     * The list a cloud that sends ends answers with during week 2, being
     * the two keys whose periods have started.
     */
    private String startedList() {
        return list(
            keyEntry(WEEK1, WEEK2, key1), keyEntry(WEEK2, WEEK3, key2));
    }

    private static String list(JSONObject... entries) {
        JSONArray array = new JSONArray();
        for (JSONObject entry : entries) {
            array.put(entry);
        }
        return array.toString();
    }

    /** An entry carrying the moment the key stops being in force. */
    private static JSONObject keyEntry(
            Instant startsAt, Instant endsAt, FodIdTestFactory key) {
        JSONObject entry = keyEntry("startsAt", startsAt, key);
        entry.put("endsAt", endsAt.toString().replace("Z", ".0000000Z"));
        return entry;
    }

    private static JSONObject keyEntry(
            String dateField, Instant startsAt, FodIdTestFactory key) {
        return keyEntry(dateField, startsAt, key, false);
    }

    private static JSONObject keyEntry(
            String dateField,
            Instant startsAt,
            FodIdTestFactory key,
            boolean withWeekStart) {
        JSONObject entry = new JSONObject();
        // The cloud writes the C# round-trip form, with seven fractional
        // digits, so that is what the parser is given.
        entry.put(dateField, startsAt.toString()
            .replace("Z", ".0000000Z"));
        if (withWeekStart) {
            // A wrong value on purpose, so a parser that read it would
            // select the wrong key and fail the selection tests.
            entry.put("weekStart", "2001-01-01T00:00:00.0000000Z");
        }
        entry.put("publicKey", key.publicPem);
        return entry;
    }

    /** Records every request and answers from a queue. */
    static final class FakeTransport implements HttpTransport {

        final List<Request> requests = new ArrayList<Request>();
        private final Deque<Response> responses = new ArrayDeque<Response>();

        void queue(int status, String body) {
            responses.add(new Response(status, body));
        }

        Request last() {
            return requests.get(requests.size() - 1);
        }

        @Override
        public CompletableFuture<Response> send(Request request) {
            requests.add(request);
            CompletableFuture<Response> answer =
                new CompletableFuture<Response>();
            if (responses.isEmpty()) {
                answer.completeExceptionally(
                    new IOException("Nothing queued for " + request.getUrl()));
            } else {
                answer.complete(responses.removeFirst());
            }
            return answer;
        }
    }

    /** A transport whose answers the test gives by hand. */
    static final class HeldTransport implements HttpTransport {

        final List<Request> requests = new ArrayList<Request>();
        private final Deque<CompletableFuture<Response>> pending =
            new ArrayDeque<CompletableFuture<Response>>();

        @Override
        public CompletableFuture<Response> send(Request request) {
            requests.add(request);
            CompletableFuture<Response> answer =
                new CompletableFuture<Response>();
            pending.add(answer);
            return answer;
        }

        void answer(int status, String body) {
            pending.removeFirst().complete(new Response(status, body));
        }

        void fail(Throwable failure) {
            pending.removeFirst().completeExceptionally(failure);
        }
    }

    /** An executor that keeps the work rather than running it. */
    static final class Held implements Executor {

        final List<Runnable> tasks = new ArrayList<Runnable>();

        @Override
        public void execute(Runnable work) {
            tasks.add(work);
        }
    }

    /** A clock the test moves by hand. */
    static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
