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

package fiftyone.pipeline.did;

import com.swancommunity.owid.OwidException;
import com.swancommunity.owid.OwidSignatureStatus;
import com.swancommunity.owid.OwidVerificationResult;
import com.swancommunity.owid.Version;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * The client for everything a server does with a 51Did against the
 * 51Degrees cloud, so that server code never hand-writes HTTP or key
 * handling:
 * <ol>
 * <li>{@link #publicKeys()} and {@link #publicKeyFor(FodId)} fetch the
 * cloud's published signing keys, keep them, and pick the key in force when
 * a given 51Did was created.</li>
 * <li>{@link #verifySignature(FodId)} checks a 51Did's signature offline
 * against that key.</li>
 * <li>{@link #verify(FodId)} checks a 51Did's signature through the cloud's
 * verify endpoint, and {@link #verifyDetailed(FodId)} also returns the
 * Human Confidence Value the 51Did carries.</li>
 * <li>{@link #redeem(FodId, String, String)} redeems a sealed creator
 * context result, with the License Key, and returns a typed
 * {@link RedeemResult} with the {@link Outcome} and, on success, the
 * unsealed result and the Human Confidence Value.</li>
 * </ol>
 * Every one of those may reach the cloud, so every one of them returns at
 * once with a {@link CompletableFuture} and never blocks the calling
 * thread. Nothing the client refuses is thrown either, so that a caller has
 * one place to look, and a failure arrives as the cause of a
 * {@link CompletionException} through {@code join()},
 * {@code exceptionally}, {@code handle} or {@code whenComplete}, and as the
 * cause of an {@code ExecutionException} through {@code get()}. The methods
 * that answer from what the client already holds, {@link #getResourceKey()},
 * {@link #getEndpoint()} and {@link #hasLicenseKey()}, answer directly.
 * <p>
 * Creating a 51Did is not part of this client. Creation is the cloud
 * {@code json} endpoint through the cloud request engine and pipeline, and
 * a page creates from the browser because the identifier describes the
 * browser's own connection. The {@code verify-context} and
 * {@code verify-full} endpoints are browser calls for the same reason.
 * <p>
 * Credentials never appear in a query string, because a query string is
 * written to access logs. The resource key travels in the route of the GET
 * calls ({@code id/key/{resource}}, {@code id/verify/{resource}}) and in
 * the form body of the POSTs to {@code id/redeem} and {@code id/verify},
 * whose routes have no resource segment, and the License Key travels only
 * in those form bodies.
 * <p>
 * One instance is safe to share across threads. The key list is kept per
 * instance, so share the instance rather than creating one per request.
 * Callers that arrive while the key list is being fetched wait on that one
 * fetch rather than starting another.
 */
public final class DidClient {

    /** The public cloud's API base, used when no other is given. */
    public static final String DEFAULT_ENDPOINT =
        "https://cloud.51degrees.com/api/v4/";

    /**
     * The environment variable read for the API base when the constructor
     * is given none, the same one the cloud request engine honours.
     */
    public static final String CLOUD_ENDPOINT_VARIABLE =
        "_51DEGREES_CLOUD_ENDPOINT";

    /**
     * The deprecated name of {@link #CLOUD_ENDPOINT_VARIABLE}, read when that
     * variable is unset or blank, with one warning a process.
     * @deprecated set {@value #CLOUD_ENDPOINT_VARIABLE} instead
     */
    @Deprecated
    public static final String ENDPOINT_VARIABLE = "FOD_CLOUD_API_URL";

    /**
     * Whether this process has warned that the endpoint came from
     * {@link #ENDPOINT_VARIABLE}.
     */
    private static final AtomicBoolean OLD_ENDPOINT_VARIABLE_REPORTED =
        new AtomicBoolean(false);

    /**
     * How old the whole held key list may be before a request for a key
     * fetches it again. A key may be replaced before its end if it is
     * compromised, and the client picks up the replacement on the first
     * signature that no held key verifies or, at the latest, at this age.
     */
    public static final Duration KEY_LIST_MAX_AGE = Duration.ofDays(1);

    static final Duration BOUNDARY_TOLERANCE = Duration.ofMinutes(15);

    /**
     * The shortest time between two fetches asked for by a date at the end
     * of the held keys or by a signature no held key verifies, so that a
     * date the cloud has not published yet, or a forged one, cannot make
     * the client call the cloud on every lookup.
     */
    static final Duration REFETCH_INTERVAL = Duration.ofMinutes(1);

    private static final String USER_AGENT = "pipeline.did/" + version();

    /**
     * Longest encoded identifier this client will take from a caller. The
     * figure is arbitrary and deliberately generous, far above anything the
     * cloud issues, because its only job is to turn away obviously
     * malformed input before the client decodes it, fetches a key or calls
     * the cloud. It says nothing about how long a 51Did is, and the cloud
     * remains the judge of that.
     */
    private static final int MAXIMUM_ENCODED_LENGTH = 4096;

    /** The outcome of an offline signature check, in detail. */
    public enum SignatureCheck {
        /** The signature verifies with the key in force at its date. */
        VERIFIED,
        /** No candidate key verifies the signature. */
        INVALID,
        /**
         * No held key covers the identifier's date, which is before the
         * first key or after the end of the newest key published.
         */
        NO_KEY_COVERS_DATE,
        /** The envelope version is not 3. */
        UNSUPPORTED_VERSION,
        /** The payload is shorter than the base length for its type. */
        MALFORMED_PAYLOAD,
    }

    private final String resourceKey;
    private final String licenseKey;
    private final String endpoint;
    private final HttpTransport transport;
    private final Clock clock;

    private final Object lock = new Object();
    private List<SigningKey> keys;
    /** When the whole list was last fetched, which is what sets its age. */
    private Instant keysFetchedAt;
    /** When {@code refetch} last started a fetch, or null. */
    private Instant refetchedAt;
    /** The key list fetch under way, shared by every caller waiting. */
    private CompletableFuture<List<SigningKey>> inFlight;

    /**
     * A client for the public cloud, or the host named by
     * {@value #CLOUD_ENDPOINT_VARIABLE}, with no License Key.
     *
     * @param resourceKey the page's resource key, public by nature
     */
    public DidClient(String resourceKey) {
        this(builder(resourceKey));
    }

    /**
     * A client for the public cloud, or the host named by
     * {@value #CLOUD_ENDPOINT_VARIABLE}, with a License Key.
     *
     * @param resourceKey the page's resource key, public by nature
     * @param licenseKey  a License Key of the same account, server side
     *                    only, needed to redeem where the account holds
     *                    License Keys, or null
     */
    public DidClient(String resourceKey, String licenseKey) {
        this(builder(resourceKey).licenseKey(licenseKey));
    }

    /**
     * A client for the given host.
     *
     * @param resourceKey the page's resource key, public by nature
     * @param licenseKey  a License Key of the same account, or null
     * @param endpoint    the API base including {@code /api/v4/}, or null
     *                    to read {@value #CLOUD_ENDPOINT_VARIABLE} and fall
     *                    back to {@link #DEFAULT_ENDPOINT}. A trailing
     *                    slash is added where missing.
     */
    public DidClient(String resourceKey, String licenseKey, String endpoint) {
        this(builder(resourceKey).licenseKey(licenseKey).endpoint(endpoint));
    }

    private DidClient(Builder builder) {
        this.resourceKey = builder.resourceKey;
        this.licenseKey = blankToNull(builder.licenseKey);
        this.endpoint = resolveEndpoint(builder.endpoint);
        this.transport =
            transportOrDefault(builder.transport, builder.executor);
        this.clock = builder.clock == null ? Clock.systemUTC() : builder.clock;
    }

    /**
     * Starts a builder for the cases the constructors do not cover, being
     * an HTTP transport of the caller's own, the executor the default
     * transport runs on or, in tests, a clock.
     *
     * @param resourceKey the page's resource key, public by nature
     * @return the builder
     */
    public static Builder builder(String resourceKey) {
        return new Builder(resourceKey);
    }

    /** Builds a {@link DidClient}. */
    public static final class Builder {

        private final String resourceKey;
        private String licenseKey;
        private String endpoint;
        private HttpTransport transport;
        private Executor executor;
        private Clock clock;

        private Builder(String resourceKey) {
            if (resourceKey == null || resourceKey.trim().isEmpty()) {
                throw new IllegalArgumentException(
                    "A resource key is required.");
            }
            this.resourceKey = resourceKey.trim();
        }

        /**
         * Set a License Key of the account, or null.
         * @param licenseKey a License Key of the account, or null
         * @return this builder
         */
        public Builder licenseKey(String licenseKey) {
            this.licenseKey = licenseKey;
            return this;
        }

        /**
         * Set a License Key of the account, or null.
         * @param licenceKey a License Key of the account, or null
         * @return this builder
         * @deprecated use {@link #licenseKey(String)}, which this calls.
         */
        @Deprecated
        public Builder licenceKey(String licenceKey) {
            return licenseKey(licenceKey);
        }

        /**
         * Set the API base including {@code /api/v4/}, or null to read {@value
         * #CLOUD_ENDPOINT_VARIABLE} and fall back to {@link #DEFAULT_ENDPOINT}.
         * @param endpoint the API base including {@code /api/v4/}, or null
         *                 to read {@value #CLOUD_ENDPOINT_VARIABLE} and
         *                 fall back to {@link #DEFAULT_ENDPOINT}
         * @return this builder
         */
        public Builder endpoint(String endpoint) {
            this.endpoint = endpoint;
            return this;
        }

        /**
         * Set the HTTP transport to send through, or null for the default
         * {@link java.net.HttpURLConnection} one.
         * @param transport the HTTP transport to send through, or null for
         *                  the default {@link java.net.HttpURLConnection}
         *                  one
         * @return this builder
         */
        public Builder transport(HttpTransport transport) {
            this.transport = transport;
            return this;
        }

        /**
         * The executor the default transport runs its blocking exchanges
         * on. It does nothing when a transport of your own is given,
         * because that transport schedules its own work, so give one or
         * the other and not both.
         *
         * @param executor the executor to run blocking exchanges on, or
         *                 null for a small shared pool of daemon threads
         * @return this builder
         */
        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        /**
         * Set the clock the key list's age is measured by, or null for the
         * system clock.
         * @param clock the clock the key list's age is measured by, or null
         *              for the system clock
         * @return this builder
         */
        public Builder clock(Clock clock) {
            this.clock = clock;
            return this;
        }

        /**
         * Returns the client.
         * @return the client
         */
        public DidClient build() {
            return new DidClient(this);
        }
    }

    /**
     * Returns the resource key the client sends.
     * @return the resource key the client sends
     */
    public String getResourceKey() {
        return resourceKey;
    }

    /**
     * Returns the API base every request is made under, ending in a slash.
     * @return the API base every request is made under, ending in a slash
     */
    public String getEndpoint() {
        return endpoint;
    }

    /**
     * Returns whether the client was given a License Key.
     * @return whether the client was given a License Key
     */
    public boolean hasLicenseKey() {
        return licenseKey != null;
    }

    /**
     * Returns whether the client was given a License Key.
     * @return whether the client was given a License Key
     * @deprecated use {@link #hasLicenseKey()}, which this calls.
     */
    @Deprecated
    public boolean hasLicenceKey() {
        return hasLicenseKey();
    }

    // ----- Public keys -----

    /**
     * The cloud's published signing keys, fetched on first use and then
     * held, in order of start. The cloud publishes each key when its period
     * starts, so the newest entry is normally the key in force now. Later
     * fetches add to the held list and never drop an entry. A fetch already
     * under way is shared rather than repeated.
     *
     * @return the keys, read only, or a future failed with
     *         {@link IOException} where the list is not held and cannot be
     *         fetched
     */
    public CompletableFuture<List<SigningKey>> publicKeys() {
        synchronized (lock) {
            if (keys == null) {
                return fetchKeys(null);
            }
            return CompletableFuture.completedFuture(keys);
        }
    }

    /**
     * The key in force when the identifier was created, being the entry
     * whose start is latest on or before the identifier's date, provided
     * the date is before that entry's end. The held keys stop at the newest
     * entry's end or, where the cloud sent none, at its start. The answer
     * comes from the held list with no request, except that the whole list
     * is fetched again first when it is more than {@link #KEY_LIST_MAX_AGE}
     * old, and the keys from the newest held onwards are fetched first, at
     * most once a minute, when the date is within a short tolerance of
     * where the held keys stop or beyond it. A list fetched for this very
     * call is not fetched again, because it cannot get better.
     *
     * @param fodId the identifier
     * @return the key in force, or null where no held key covers the date,
     *         or a future failed with {@link IOException} where a fetch the
     *         date needs fails
     */
    public CompletableFuture<SigningKey> publicKeyFor(FodId fodId) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            Instant date = fodId.getDate();
            return keysFor(date).thenApply(held -> inForceAt(held, date));
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * Fetches the key list and merges the answer into the held list, handing
     * every caller that arrives while it is under way the same future, so
     * one fetch answers them all. A failure leaves whatever was held in
     * place. Called with the lock held.
     *
     * @param since a start held, sent so that the cloud answers with the
     *              key starting then and every later one only, or null to
     *              fetch the whole list, which also resets its age
     */
    private CompletableFuture<List<SigningKey>> fetchKeys(Instant since) {
        if (inFlight != null) {
            return inFlight;
        }
        CompletableFuture<List<SigningKey>> promise =
            new CompletableFuture<List<SigningKey>>();
        inFlight = promise;
        String url = endpoint + "id/key/" + encode(resourceKey);
        if (since != null) {
            url += "?datetime=" + encode(since.toString());
        }
        send("GET", url, null).whenComplete((response, failure) -> {
            List<SigningKey> answer = null;
            Throwable error = unwrap(failure);
            if (error == null) {
                try {
                    answer = readKeys(response, licenseKey);
                } catch (DidHttpException unreadable) {
                    error = unreadable;
                }
            }
            List<SigningKey> merged = null;
            synchronized (lock) {
                inFlight = null;
                if (error == null) {
                    merged = merge(keys, answer);
                    keys = merged;
                    if (since == null) {
                        keysFetchedAt = clock.instant();
                    }
                }
            }
            // Completed only after the held list is in place, so a caller
            // waiting on this future never sees the client mid-update.
            if (error == null) {
                promise.complete(merged);
            } else {
                promise.completeExceptionally(new CompletionException(error));
            }
        });
        return promise;
    }

    /**
     * The key list a key endpoint answer carries. The License Key, where
     * the client has one, is hidden in any error.
     */
    private static List<SigningKey> readKeys(
            HttpTransport.Response response, String licence)
            throws DidHttpException {
        if (response.getStatusCode() != 200) {
            throw httpError("The public key list", response, licence);
        }
        try {
            return parseKeys(response.getBody());
        } catch (JSONException unreadable) {
            throw new DidHttpException(
                "The public key list could not be read: "
                + hide(unreadable.getMessage(), licence),
                response.getStatusCode(), hide(response.getBody(), licence));
        } catch (DateTimeException unreadable) {
            throw new DidHttpException(
                "The public key list could not be read: "
                + hide(unreadable.getMessage(), licence),
                response.getStatusCode(), hide(response.getBody(), licence));
        }
    }

    /**
     * Reads the key list the cloud answers with. Each entry carries
     * {@code startsAt} and {@code publicKey}, and {@code endsAt} where the
     * cloud sends when the key stops being in force. Where {@code startsAt}
     * is absent, the compatibility field {@code created} is read instead.
     * {@code weekStart} is ignored.
     */
    static List<SigningKey> parseKeys(String body) {
        JSONArray array = new JSONArray(body);
        List<SigningKey> parsed = new ArrayList<SigningKey>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.getJSONObject(i);
            String startsAt = entry.optString("startsAt", null);
            if (startsAt == null) {
                startsAt = entry.optString("created", null);
            }
            String publicKey = entry.optString("publicKey", null);
            if (startsAt == null || publicKey == null) {
                throw new JSONException(
                    "entry " + i + " has no start or no publicKey");
            }
            Instant starts = parseInstant(startsAt);
            String endsAt = entry.optString("endsAt", null);
            Instant ends = endsAt == null ? null : parseInstant(endsAt);
            if (ends != null && ends.isAfter(starts) == false) {
                throw new JSONException(
                    "entry " + i + " does not end after it starts");
            }
            parsed.add(new SigningKey(starts, publicKey, ends));
        }
        Collections.sort(parsed, new Comparator<SigningKey>() {
            @Override
            public int compare(SigningKey a, SigningKey b) {
                return a.getStartsAt().compareTo(b.getStartsAt());
            }
        });
        return Collections.unmodifiableList(parsed);
    }

    /** An ISO 8601 date and time with a zone, {@code Z} or an offset. */
    private static Instant parseInstant(String value) {
        return Instant.from(DateTimeFormatter.ISO_DATE_TIME.parse(value));
    }

    /**
     * The held list with an answer merged in by start, in order of start.
     * An answer's entry replaces a held entry with the same start, because
     * a later answer may carry an end the held copy lacks, or an earlier end
     * where the key was replaced. No held entry is dropped, because
     * identifiers made long ago verify against it.
     *
     * @param held   the list held, or null where nothing is
     * @param answer the list the cloud answered with
     */
    static List<SigningKey> merge(
            List<SigningKey> held, List<SigningKey> answer) {
        TreeMap<Instant, SigningKey> byStart =
            new TreeMap<Instant, SigningKey>();
        if (held != null) {
            for (SigningKey entry : held) {
                byStart.put(entry.getStartsAt(), entry);
            }
        }
        for (SigningKey entry : answer) {
            byStart.put(entry.getStartsAt(), entry);
        }
        return Collections.unmodifiableList(
            new ArrayList<SigningKey>(byStart.values()));
    }

    /**
     * The key list to answer a question about the given date from, fetched
     * first where {@link #fetchFor(Instant)} says so. A failed fetch fails
     * the future, because the held list may not contain the key needed for
     * that date.
     */
    private CompletableFuture<List<SigningKey>> keysFor(Instant date) {
        synchronized (lock) {
            CompletableFuture<List<SigningKey>> fetch = fetchFor(date);
            return fetch == null
                ? CompletableFuture.completedFuture(keys)
                : fetch;
        }
    }

    /**
     * The fetch a question about the given date needs first, or null where
     * the held list answers it. With nothing held, or a whole list more
     * than {@link #KEY_LIST_MAX_AGE} old, that is the whole list. Where the
     * date plus the boundary tolerance reaches where the held keys stop, it
     * is the keys from the newest held onwards, within the limit
     * {@link #refetch(Instant)} applies. Called with the lock held.
     */
    private CompletableFuture<List<SigningKey>> fetchFor(Instant date) {
        if (keys == null
                || Duration.between(keysFetchedAt, clock.instant())
                    .compareTo(KEY_LIST_MAX_AGE) > 0) {
            return fetchKeys(null);
        }
        Instant end = heldUntil(keys);
        if (end == null
                || date.plus(BOUNDARY_TOLERANCE).isBefore(end) == false) {
            return refetch(keys.isEmpty()
                ? null
                : keys.get(keys.size() - 1).getStartsAt());
        }
        return null;
    }

    /**
     * A fetch of the keys starting at or after the given start, because the
     * held list may lack the key a question needs. It joins a fetch under
     * way, and otherwise starts at most once per {@link #REFETCH_INTERVAL},
     * answering null where that limit stops it. Called with the lock held.
     *
     * @param since the start to fetch from, or null for the whole list
     */
    private CompletableFuture<List<SigningKey>> refetch(Instant since) {
        if (inFlight != null) {
            return inFlight;
        }
        Instant now = clock.instant();
        if (refetchedAt != null) {
            Duration elapsed = Duration.between(refetchedAt, now);
            // A clock set back is no reason to stop fetching, so only a
            // recent fetch in the past holds the next one back.
            if (elapsed.isNegative() == false
                    && elapsed.compareTo(REFETCH_INTERVAL) < 0) {
                return null;
            }
        }
        refetchedAt = now;
        return fetchKeys(since);
    }

    /**
     * Where the held keys stop, being the newest entry's end or, where the
     * cloud sent none, its start, or null when the list is empty.
     */
    static Instant heldUntil(List<SigningKey> entries) {
        if (entries.isEmpty()) {
            return null;
        }
        SigningKey newest = entries.get(entries.size() - 1);
        return newest.getEndsAt() == null
            ? newest.getStartsAt()
            : newest.getEndsAt();
    }

    /**
     * Where the fetch after a failed signature starts, being the start of
     * the newest entry starting at or before the identifier's date, whatever
     * its end, or of the first entry where none does. The answer then
     * carries that entry and any replacement starting inside its period,
     * even where later keys are held. Null when the list is empty.
     *
     * @param entries the held list, in order of start
     * @param date    the identifier's date
     */
    static Instant recheckFrom(List<SigningKey> entries, Instant date) {
        if (entries.isEmpty()) {
            return null;
        }
        Instant from = entries.get(0).getStartsAt();
        for (SigningKey entry : entries) {
            if (entry.getStartsAt().isAfter(date)) {
                break;
            }
            from = entry.getStartsAt();
        }
        return from;
    }

    /**
     * The entry in force at the moment, being the newest whose start has
     * passed, or null when the moment precedes every entry or is not before
     * that entry's end. An entry without an end is in force until the next
     * one starts.
     */
    static SigningKey inForceAt(List<SigningKey> entries, Instant at) {
        SigningKey best = null;
        for (SigningKey entry : entries) {
            if (entry.getStartsAt().isAfter(at)) {
                continue;
            }
            if (best == null || entry.getStartsAt().isAfter(best.getStartsAt())) {
                best = entry;
            }
        }
        if (best != null && best.getEndsAt() != null
                && best.getEndsAt().isAfter(at) == false) {
            return null;
        }
        return best;
    }

    /**
     * The entries that may have signed something created at the moment,
     * best first, being the entry in force and then the neighbouring entry
     * either side of a nearby key boundary where those differ.
     * Deliberately not every earlier entry, and not a rule to relax here,
     * because the cloud applies the same one.
     */
    static List<SigningKey> candidatesFor(
            List<SigningKey> entries, Instant at) {
        List<SigningKey> candidates = new ArrayList<SigningKey>(3);
        addIfNew(candidates, inForceAt(entries, at));
        addIfNew(candidates, inForceAt(entries, at.minus(BOUNDARY_TOLERANCE)));
        addIfNew(candidates, inForceAt(entries, at.plus(BOUNDARY_TOLERANCE)));
        return candidates;
    }

    private static void addIfNew(List<SigningKey> candidates, SigningKey entry) {
        if (entry == null) {
            return;
        }
        for (SigningKey held : candidates) {
            if (held == entry) {
                return;
            }
        }
        candidates.add(entry);
    }

    // ----- Offline signature verification -----

    /**
     * Whether the identifier's signature verifies offline against the
     * cloud's published key for its date. See
     * {@link #verifySignatureDetailed(FodId)} for why not.
     *
     * @param fodId the identifier
     * @return true where the signature verifies, or a future failed with
     *         {@link IOException} where the required key list cannot be
     *         fetched
     */
    public CompletableFuture<Boolean> verifySignature(FodId fodId) {
        return verifySignatureDetailed(fodId)
            .thenApply(check -> check == SignatureCheck.VERIFIED);
    }

    /**
     * Checks the identifier's signature offline, mirroring the cloud's own
     * verify endpoint: the envelope version must be 3, the payload must be
     * at least the base length for its type (a longer payload carries a
     * creator context section and is accepted), and the signature must
     * verify with the key in force at the identifier's date or, within a
     * short tolerance either side of a key boundary, the neighbouring key.
     * Keys are fetched as {@link #publicKeyFor(FodId)} describes. Where no
     * held key verifies a signature, the key in force at the identifier's
     * date and every later one are fetched, within the same once a minute
     * limit, and the signature checked once more before it is reported
     * invalid, because that key may have been replaced.
     *
     * @param fodId the identifier
     * @return the outcome, or a future failed with {@link IOException}
     *         where a fetch the check needs fails
     */
    public CompletableFuture<SignatureCheck> verifySignatureDetailed(
            FodId fodId) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            if (fodId.getVersion() != Version.VERSION3) {
                return CompletableFuture.completedFuture(
                    SignatureCheck.UNSUPPORTED_VERSION);
            }
            boolean isRandom = fodId.getType() == IdType.RANDOM;
            int baseLength = FodId.HEADER_LENGTH
                + (isRandom ? FodId.GUID_LENGTH : FodId.MATCH_KEY_LENGTH);
            if (fodId.getPayload().length < baseLength) {
                return CompletableFuture.completedFuture(
                    SignatureCheck.MALFORMED_PAYLOAD);
            }
            Instant date = fodId.getDate();
            CompletableFuture<List<SigningKey>> fetch;
            List<SigningKey> held;
            synchronized (lock) {
                fetch = fetchFor(date);
                held = keys;
            }
            if (fetch != null) {
                return fetch.thenApply(
                    fetched -> checkSignature(fodId, fetched, date));
            }
            SignatureCheck offline = checkSignature(fodId, held, date);
            return offline == SignatureCheck.INVALID
                ? recheck(fodId, held, date)
                : CompletableFuture.completedFuture(offline);
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * Checks a signature no held key verified once more, because the key in
     * force may have been replaced since the list was fetched. The fetch
     * starts from that key, as {@link #recheckFrom(List, Instant)} says. The
     * second check uses the list the fetch leaves or, where the limit on
     * fetching stops one, the list held by then, and only a failure there
     * is reported as invalid.
     */
    private CompletableFuture<SignatureCheck> recheck(
            FodId fodId, List<SigningKey> checked, Instant date) {
        CompletableFuture<List<SigningKey>> fetch;
        List<SigningKey> held;
        synchronized (lock) {
            fetch = refetch(recheckFrom(keys, date));
            held = keys;
        }
        if (fetch != null) {
            return fetch.thenApply(
                fetched -> checkSignature(fodId, fetched, date));
        }
        return CompletableFuture.completedFuture(held == checked
            ? SignatureCheck.INVALID
            : checkSignature(fodId, held, date));
    }

    /** The offline check against the candidate keys for the date. */
    private static SignatureCheck checkSignature(
            FodId fodId, List<SigningKey> held, Instant date) {
        List<SigningKey> candidates = candidatesFor(held, date);
        if (candidates.isEmpty()) {
            return SignatureCheck.NO_KEY_COVERS_DATE;
        }
        for (SigningKey candidate : candidates) {
            OwidVerificationResult check =
                fodId.verifyDetailed(candidate.getPublicKeyPem());
            if (check.getStatus() == OwidSignatureStatus.SIGNATURE_VALID) {
                return SignatureCheck.VERIFIED;
            }
            // Any other answer, whether the signature does not match this
            // key or the key itself cannot be read, leaves the next
            // candidate to try. Only when none verifies is the signature
            // reported invalid.
        }
        return SignatureCheck.INVALID;
    }

    // ----- Cloud signature verification -----

    /**
     * Whether the identifier's signature verifies according to the cloud's
     * verify endpoint, the open endpoint that needs no License Key. One use
     * against the resource key.
     *
     * @param fodId the identifier
     * @return true where the cloud answers valid, or a future failed with
     *         {@link IOException} where the cloud cannot be reached or
     *         answers with a status the client does not map
     */
    public CompletableFuture<Boolean> verify(FodId fodId) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            return verify(base64Url(fodId));
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * Checks the identifier's signature through the cloud's verify
     * endpoint, as {@link #verify(FodId)} does, and also returns the Human
     * Confidence Value the 51Did carries where the cloud returns it. The
     * cloud returns the Value for a 51Did whose signature verifies, to a
     * call that presents a License Key valid for Human Confidence, and the
     * reason it is not there otherwise. One use against the resource key.
     * <p>
     * A client built with a License Key sends this call as a POST to
     * {@code id/verify}, with the resource key, the identifier and the
     * License Key in the form body, so the License Key never reaches a URL.
     * A client without one sends the same GET as {@link #verify(FodId)}.
     * The License Key is replaced in full by {@code [hidden]} in every
     * error.
     *
     * @param fodId the identifier
     * @return the typed answer, or a future failed as
     *         {@link #verify(FodId)} describes
     */
    public CompletableFuture<Verification> verifyDetailed(FodId fodId) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            return verifyDetailed(base64Url(fodId));
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * Whether the identifier's signature verifies according to the cloud's
     * verify endpoint. The identifier may be in either base64 alphabet. It
     * is sent under both parameter names the endpoint accepts, {@code 51did}
     * and {@code owid}, so a cloud that reads only the older name answers.
     * <p>
     * The future fails with {@link IllegalArgumentException} where the
     * value is too long to be an identifier at all, where it does not read
     * as a 51Did, with the {@link FodIdParseStatus} in the message, or
     * where the cloud says it is not a 51Did, with the cloud's message. It
     * fails with {@link IOException} where the cloud cannot be reached or
     * answers with a status the client does not map.
     *
     * @param fodId the identifier as base64
     * @return true where the cloud answers valid, false where it answers
     *         invalid
     */
    public CompletableFuture<Boolean> verify(String fodId) {
        return verifyRequest(fodId, false).thenApply(Verification::isValid);
    }

    /**
     * Checks the identifier's signature through the cloud's verify
     * endpoint, and also returns the Human Confidence Value the 51Did
     * carries where the cloud returns it. The identifier may be in either
     * base64 alphabet. See {@link #verify(String)} for how the request is
     * made and how the future fails, and {@link #verifyDetailed(FodId)} for
     * when the Value is returned and how the License Key is sent.
     *
     * @param fodId the identifier as base64
     * @return the typed answer
     */
    public CompletableFuture<Verification> verifyDetailed(String fodId) {
        return verifyRequest(fodId, licenseKey != null);
    }

    /**
     * Calls the verify endpoint. Without the License Key it is a GET with
     * the resource key in the route. With it, it is a POST with the
     * resource key, the identifier and the License Key in the form body, so
     * the License Key never reaches a URL.
     */
    private CompletableFuture<Verification> verifyRequest(
            String fodId, boolean withLicence) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            ensureEncodedLength(fodId);
            ensureReadsAs51Did(fodId);
            // Under both names so the request works with hosts that read
            // either parameter. Hosts that recognise both prefer 51did and
            // keep owid as a compatibility alias.
            String encoded = encode(fodId);
            final String licence = withLicence ? licenseKey : null;
            final String hidden = licenseKey;
            CompletableFuture<HttpTransport.Response> sent;
            if (licence != null) {
                String form = "resource=" + encode(resourceKey)
                    + "&51did=" + encoded + "&owid=" + encoded
                    + "&license=" + encode(licence);
                sent = send("POST", endpoint + "id/verify",
                    form.getBytes(StandardCharsets.UTF_8));
            } else {
                sent = send("GET", endpoint + "id/verify/"
                    + encode(resourceKey)
                    + "?51did=" + encoded + "&owid=" + encoded, null);
            }
            return sent.thenApply(response -> readVerify(response, hidden));
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * The typed answer a verify endpoint answer carries, with the licence
     * key the client holds, or null, hidden in any error.
     */
    private static Verification readVerify(
            HttpTransport.Response response, String licence) {
        JSONObject json = asObject(response.getBody());
        int status = response.getStatusCode();
        // Only a 200 can say valid. The cloud answers a signature that
        // fails with a 400 holding valid false, so a 400 holding valid is
        // invalid whatever valid says, and nothing else is read from it.
        if (status == 200 && json != null && json.has("valid")) {
            return Verification.parse(json, response.getBody());
        }
        if (status == 400 && json != null) {
            if (json.has("valid")) {
                return Verification.invalid(response.getBody());
            }
            if (json.has("errors")) {
                throw new IllegalArgumentException(
                    hide(errorsText(json), licence));
            }
        }
        throw new CompletionException(
            httpError("Signature verification", response, licence));
    }

    // ----- Redeem -----

    /**
     * Redeems a sealed creator context result against the identifier the
     * caller knows independently, sending the License Key where one was
     * given. One use against the resource key, the second of the two a
     * browser-based context check costs.
     * <p>
     * The sealed result is sent as {@code sealedResult} and the transaction
     * as {@code transaction}. Each is also sent under its obsolete name,
     * {@code result} and {@code challenge}, so that a host from before the
     * new names still reads them. A host that knows both names reads the new
     * ones.
     * <p>
     * {@link RedeemResult#getOutcome()} says what happened. On
     * {@link Outcome#SUCCESS} the answer carries the unsealed result and,
     * for a call that presents a License Key valid for Human Confidence, the
     * Human Confidence Value the 51Did carries. A 503 answer is always
     * {@link Outcome#UNCONFIRMED}, whatever its body says, and the caller
     * may retry. A 200 answer whose body is not a JSON object, or holds
     * neither {@code status} nor {@code context}, is
     * {@link Outcome#UNREADABLE}, with the Signature outcome
     * {@link RedeemResult.Signature#UNKNOWN}.
     * <p>
     * The future fails with {@link IllegalArgumentException} where the
     * cloud says the identifier is not a 51Did, with the cloud's message,
     * with {@link DidNotSupportedException} where the host does not offer
     * the creator context, with {@link DidHttpException} where the cloud
     * answers with any other status, or a 400 that holds no
     * {@code errors}, and with
     * {@link IOException} where the cloud cannot be reached.
     *
     * @param fodId        the identifier the sealed result was made for
     * @param sealedResult the sealed result exactly as the verify endpoint
     *                     returned it, in {@code sealedResult} or, from a
     *                     host before that name, {@code result}
     * @param transaction  the single-use transaction value given to the
     *                     verify endpoint, or null where none was
     * @return the typed result, for a 200 or a 503 answer
     */
    public CompletableFuture<RedeemResult> redeem(
            FodId fodId, String sealedResult, String transaction) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            return redeem(base64(fodId), sealedResult, transaction);
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * Redeems a sealed creator context result. The identifier may be in
     * either base64 alphabet. See {@link #redeem(FodId, String, String)}.
     * The future fails with {@link IllegalArgumentException} where the
     * value is too long to be an identifier at all or does not read as a
     * 51Did, with the {@link FodIdParseStatus} in the message, and
     * otherwise as {@link #redeem(FodId, String, String)}.
     *
     * @param fodId        the identifier as base64
     * @param sealedResult the sealed result
     * @param transaction  the transaction value, or null
     * @return the typed result, for a 200 or a 503 answer
     */
    public CompletableFuture<RedeemResult> redeem(
            String fodId, String sealedResult, String transaction) {
        try {
            Objects.requireNonNull(fodId, "fodId");
            ensureEncodedLength(fodId);
            ensureReadsAs51Did(fodId);
            // The POST route has no {resource} segment, so the resource key
            // goes in the form with everything else. The sealed result and
            // the transaction go under their current names and again under
            // their obsolete ones, so a host from before the current names
            // still reads them. A host that knows both reads the current
            // names.
            String sealed = encode(nullToEmpty(sealedResult));
            String bound = encode(nullToEmpty(transaction));
            StringBuilder form = new StringBuilder()
                .append("resource=").append(encode(resourceKey))
                .append("&51did=").append(encode(fodId))
                .append("&sealedResult=").append(sealed)
                .append("&transaction=").append(bound)
                .append("&result=").append(sealed)
                .append("&challenge=").append(bound);
            if (licenseKey != null) {
                form.append("&license=").append(encode(licenseKey));
            }
            String url = endpoint + "id/redeem";
            return send("POST", url,
                form.toString().getBytes(StandardCharsets.UTF_8))
                .thenApply(response ->
                    readRedeem(response, sealedResult, transaction));
        } catch (RuntimeException refused) {
            return failed(refused);
        }
    }

    /**
     * The typed result a redeem answer carries. The request sent the
     * License Key, the sealed result and the transaction, and the answer
     * can name any of them, so each is hidden in any error.
     */
    private RedeemResult readRedeem(
            HttpTransport.Response response,
            String sealedResult,
            String transaction) {
        return readRedeemAnswer(
            response,
            new String[] { licenseKey, sealedResult, transaction },
            endpoint,
            new RedeemReader<RedeemResult>() {
                @Override
                public RedeemResult read(
                        int statusCode, JSONObject json, String raw) {
                    return RedeemResult.fromResponse(statusCode, json, raw);
                }
            });
    }

    /**
     * Reads the typed result from the 200 or 503 answer to a redeem
     * request, being {@code id/redeem} or {@code hc/redeem}.
     *
     * @param <T> the typed result
     */
    interface RedeemReader<T> {

        /**
         * Reads the typed result.
         * @param statusCode the HTTP status, 200 or 503
         * @param json       the body as a JSON object, or null where it is
         *                   not one
         * @param raw        the body as received
         * @return the typed result
         */
        T read(int statusCode, JSONObject json, String raw);
    }

    /**
     * The typed result a redeem answer carries, for a 200 or a 503, and
     * otherwise the error that answer gives, with each of the values the
     * request sent hidden. A 404 is {@link DidNotSupportedException} where
     * the endpoint is given, and otherwise an error like any other status.
     *
     * @param <T>          the typed result
     * @param response     the answer
     * @param hidden      the License Key, sealed result and transaction
     *                     the request sent
     * @param notSupported the API base a 404 names, or null
     * @param reader       reads the typed result
     * @return the typed result
     */
    static <T> T readRedeemAnswer(
            HttpTransport.Response response,
            String[] hidden,
            String notSupported,
            RedeemReader<T> reader) {
        int status = response.getStatusCode();
        JSONObject json = asObject(response.getBody());
        switch (status) {
            case 200:
            case 503:
                // A reader reads nothing from a 503 body, and reads a 200
                // body that is not a JSON object as unreadable, so neither
                // fails the future.
                return reader.read(status, json, response.getBody());
            case 400:
                if (json != null && json.has("errors")) {
                    throw new IllegalArgumentException(
                        hide(errorsText(json), hidden));
                }
                throw new CompletionException(
                    httpError("Redemption", response, hidden));
            case 404:
                if (notSupported != null) {
                    throw new CompletionException(
                        new DidNotSupportedException(notSupported,
                            hide(response.getBody(), hidden)));
                }
                throw new CompletionException(
                    httpError("Redemption", response, hidden));
            default:
                throw new CompletionException(
                    httpError("Redemption", response, hidden));
        }
    }

    // ----- HTTP -----

    private CompletableFuture<HttpTransport.Response> send(
            String method, String url, byte[] body) {
        return send(transport, method, url, body, resourceKey, licenseKey);
    }

    /**
     * Sends one request through the transport, with the client's headers.
     * Every failure arrives through the future. A redirect is a failure,
     * a {@link DidHttpException} that names the endpoint and the status,
     * and the client never follows it. See the 51Did specification,
     * "Calls to the remote server".
     *
     * @param transport the transport to send through
     * @param method    the HTTP method
     * @param url       the full URL
     * @param body      the form body, or null for none
     * @param hidden    the keys and values the request carries, each
     *                  hidden in full in the error for a redirect
     * @return the answer
     */
    static CompletableFuture<HttpTransport.Response> send(
            HttpTransport transport, String method, String url, byte[] body,
            final String... hidden) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("User-Agent", USER_AGENT);
        headers.put("Accept", "application/json");
        if (body != null) {
            headers.put("Content-Type",
                "application/x-www-form-urlencoded; charset=utf-8");
        }
        try {
            CompletableFuture<HttpTransport.Response> sent = transport.send(
                new HttpTransport.Request(method, url, headers, body));
            if (sent == null) {
                return failed(new IOException(
                    "The transport answered no future for " + url + "."));
            }
            final String route = withoutQuery(url);
            return sent.thenApply(response -> {
                int status = response.getStatusCode();
                if (status >= 300 && status < 400) {
                    throw new CompletionException(new DidHttpException(
                        hide(route + " answered with a redirect, HTTP "
                            + status + ", which is not followed.", hidden),
                        status,
                        hide(response.getBody(), hidden)));
                }
                return response;
            });
        } catch (RuntimeException broken) {
            // A transport that throws where it should have failed its
            // future is still reported through the future, so a caller has
            // one place to look.
            return failed(broken);
        }
    }

    /**
     * A future already failed with the given cause, wrapped so that every
     * failure the client reports arrives the same way, as the cause of a
     * {@link CompletionException}.
     */
    static <T> CompletableFuture<T> failed(Throwable cause) {
        CompletableFuture<T> answer = new CompletableFuture<T>();
        answer.completeExceptionally(cause instanceof CompletionException
            ? cause
            : new CompletionException(cause));
        return answer;
    }

    /** The real failure behind a {@link CompletionException}, or null. */
    private static Throwable unwrap(Throwable failure) {
        if (failure instanceof CompletionException
                && failure.getCause() != null) {
            return failure.getCause();
        }
        return failure;
    }

    /**
     * Refuses input that cannot be an identifier at all, before any work is
     * done on it. See {@link #MAXIMUM_ENCODED_LENGTH}.
     */
    private static void ensureEncodedLength(String fodId) {
        if (fodId.length() > MAXIMUM_ENCODED_LENGTH) {
            throw new IllegalArgumentException(
                "The value is too long to be a 51Did.");
        }
    }

    /**
     * Refuses a value that does not read as a 51Did, before any key is
     * fetched or the cloud is called, so malformed input costs no network
     * round trip and no use. The value is still sent to the cloud exactly
     * as the caller gave it. The signature is not checked here, because the
     * signature is the question the cloud is about to be asked.
     */
    private static void ensureReadsAs51Did(String fodId) {
        FodIdParseResult read = FodId.tryFromBase64(fodId);
        if (read.isSuccess() == false) {
            throw new IllegalArgumentException(
                "The value does not read as a 51Did: " + read.getStatus()
                + ".");
        }
    }

    /**
     * An error whose message summarises the body. Each value given, being
     * the License Key, sealed result or transaction the request sent, is
     * hidden in the body before the summary is cut short, and the error
     * carries the body with the values hidden.
     */
    private static DidHttpException httpError(
            String what, HttpTransport.Response response, String... values) {
        String body = hide(response.getBody(), values);
        String summary = body != null && body.length() > 200 ?
            body.substring(0, 200) :
            body;
        return new DidHttpException(
            what + " answered HTTP " + response.getStatusCode() + ": "
            + summary, response.getStatusCode(), body);
    }

    /** The URL with no query. */
    private static String withoutQuery(String url) {
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }

    /** What replaces a License Key, sealed result or transaction. */
    private static final String HIDDEN = "[hidden]";

    /**
     * The text with each value replaced in full by {@link #HIDDEN}. Each
     * value is replaced as written, URL encoded as a form encodes it,
     * percent encoded with a space as {@code %20}, each with upper and
     * lower case escapes, and JSON escaped as org.json, Newtonsoft and
     * System.Text.Json write it. All the forms of all the values are
     * replaced longest first, so a value that holds another is replaced
     * whole.
     */
    private static String hide(String text, String... values) {
        if (text == null || values == null) {
            return text;
        }
        List<String> forms = new ArrayList<String>();
        for (String value : values) {
            if (value == null || value.isEmpty()) {
                continue;
            }
            for (String form : formsOf(value)) {
                if (form.isEmpty() == false && forms.contains(form) == false) {
                    forms.add(form);
                }
            }
        }
        Collections.sort(forms, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return b.length() - a.length();
            }
        });
        String result = text;
        for (String form : forms) {
            result = result.replace(form, HIDDEN);
        }
        return result;
    }

    /** The forms of one value that {@link #hide} replaces. */
    private static List<String> formsOf(String value) {
        List<String> forms = new ArrayList<String>();
        forms.add(value);
        String encoded = encode(value);
        String percent = encoded.replace("+", "%20");
        for (String form : new String[] { encoded, percent }) {
            forms.add(form);
            forms.add(lowerCaseEscapes(form));
        }
        String quoted = JSONObject.quote(value);
        String json = quoted.substring(1, quoted.length() - 1);
        forms.add(json);
        forms.add(json.replace("/", "\\/"));
        forms.add(jsonEscaped(value, true));
        forms.add(jsonEscaped(value, false));
        return forms;
    }

    /**
     * The URL or percent encoded text with each escape in lower case, as
     * some services write them.
     */
    private static String lowerCaseEscapes(String encoded) {
        StringBuilder result = new StringBuilder(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            result.append(c);
            if (c == '%' && i + 2 < encoded.length()) {
                result.append(Character.toLowerCase(encoded.charAt(i + 1)));
                result.append(Character.toLowerCase(encoded.charAt(i + 2)));
                i += 2;
            }
        }
        return result.toString();
    }

    /** The characters System.Text.Json writes as they are by default. */
    private static final String JSON_PLAIN =
        " !#$%()*,-./:;=?@[]^_{|}~";

    /**
     * The text as System.Text.Json writes it by default. Each character
     * other than an ASCII letter, a digit or one of {@link #JSON_PLAIN} is
     * written as a backslash, the letter u and four hexadecimal digits, in
     * upper or lower case.
     */
    private static String jsonEscaped(String value, boolean upperCase) {
        StringBuilder result = new StringBuilder(value.length() * 6);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || JSON_PLAIN.indexOf(c) >= 0;
            if (plain) {
                result.append(c);
            } else {
                String hex = Integer.toHexString(0x10000 | c).substring(1);
                result.append('\\').append('u').append(
                    upperCase ? hex.toUpperCase(Locale.ROOT) : hex);
            }
        }
        return result.toString();
    }

    /** The body as a JSON object, or null when it is not one. */
    private static JSONObject asObject(String body) {
        try {
            return new JSONObject(body);
        } catch (JSONException notAnObject) {
            return null;
        }
    }

    /** The cloud's {@code errors} array as one message. */
    private static String errorsText(JSONObject json) {
        JSONArray errors = json.optJSONArray("errors");
        if (errors == null) {
            return json.toString();
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < errors.length(); i++) {
            if (i > 0) {
                text.append(' ');
            }
            text.append(errors.optString(i));
        }
        return text.toString();
    }

    private static String base64(FodId fodId) {
        try {
            return fodId.asBase64();
        } catch (OwidException impossible) {
            // A FodId is only ever built from a serialised envelope, so it
            // always serialises again.
            throw new IllegalStateException(impossible);
        }
    }

    private static String base64Url(FodId fodId) {
        try {
            return fodId.asBase64Url();
        } catch (OwidException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * The transport given, or where none is given, the default
     * {@link java.net.HttpURLConnection} one, running on the executor
     * given, or on a small shared pool of daemon threads where none is.
     *
     * @param transport the transport of the caller's own, or null
     * @param executor  the executor for the default transport, or null
     * @return the transport to send through
     */
    static HttpTransport transportOrDefault(
            HttpTransport transport, Executor executor) {
        return transport == null
            ? new UrlConnectionTransport(executor == null
                ? SharedPool.INSTANCE
                : executor)
            : transport;
    }

    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            // UTF-8 is part of every Java runtime. The checked exception
            // is a formality of the Java 8 signature.
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * The API base to use: the argument, else
     * {@value #CLOUD_ENDPOINT_VARIABLE}, else its deprecated name
     * {@value #ENDPOINT_VARIABLE} with one warning a process, else
     * {@link #DEFAULT_ENDPOINT}, ending in exactly one slash so every route
     * can be appended directly.
     */
    static String resolveEndpoint(String endpoint) {
        return resolveEndpoint(endpoint, System::getenv);
    }

    /**
     * As {@link #resolveEndpoint(String)}, reading the environment from the
     * function given.
     */
    static String resolveEndpoint(
        String endpoint,
        Function<String, String> environment) {
        String value = blankToNull(endpoint);
        if (value == null) {
            value = blankToNull(environment.apply(CLOUD_ENDPOINT_VARIABLE));
        }
        if (value == null) {
            value = blankToNull(environment.apply(ENDPOINT_VARIABLE));
            if (value != null &&
                OLD_ENDPOINT_VARIABLE_REPORTED.compareAndSet(false, true)) {
                Logger.getLogger(DidClient.class.getName()).warning(
                    "The " + ENDPOINT_VARIABLE + " environment variable is " +
                    "deprecated and " + CLOUD_ENDPOINT_VARIABLE + " replaces " +
                    "it. The cloud endpoint was read from " +
                    ENDPOINT_VARIABLE + " because " + CLOUD_ENDPOINT_VARIABLE +
                    " is not set. Set " + CLOUD_ENDPOINT_VARIABLE + " to the " +
                    "same value.");
            }
        }
        if (value == null) {
            value = DEFAULT_ENDPOINT;
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value + "/";
    }

    static String blankToNull(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value.trim();
    }

    static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * The package version from the jar manifest, which the build writes,
     * or {@code dev} when running from class files.
     */
    private static String version() {
        Package pkg = DidClient.class.getPackage();
        String version = pkg == null ? null : pkg.getImplementationVersion();
        return version == null ? "dev" : version;
    }

    /**
     * The default transport, over {@link HttpURLConnection}. Java 8 has no
     * non-blocking HTTP client in its standard library, so this is blocking
     * I/O on a background thread, meaning the exchange runs on the executor
     * and completes the future from there. On Java 11 and later supply a
     * transport over {@code java.net.http.HttpClient.sendAsync} instead,
     * which needs no thread per request. Ten seconds to connect and ten to
     * read, which is generous for the cloud and short enough that a pooled
     * thread is not held for long by a host that is down.
     */
    static final class UrlConnectionTransport implements HttpTransport {

        private static final int TIMEOUT_MILLIS = 10_000;

        private final Executor executor;

        UrlConnectionTransport(Executor executor) {
            this.executor = Objects.requireNonNull(executor, "executor");
        }

        @Override
        public CompletableFuture<Response> send(Request request) {
            CompletableFuture<Response> answer =
                new CompletableFuture<Response>();
            try {
                executor.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            answer.complete(exchange(request));
                        } catch (Throwable failure) {
                            // Anything at all, so that a caller waiting on
                            // this future is never left waiting for ever.
                            answer.completeExceptionally(failure);
                        }
                    }
                });
            } catch (RuntimeException refused) {
                // An executor that is shut down or full refuses the work.
                // That is a failure of the request like any other.
                answer.completeExceptionally(refused);
            }
            return answer;
        }

        /** The blocking exchange, run on the executor's thread. */
        private static Response exchange(Request request) throws IOException {
            HttpURLConnection connection = (HttpURLConnection)
                URI.create(request.getUrl()).toURL().openConnection();
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            // A redirect is answered to the caller as it is, and never
            // followed.
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(request.getMethod());
            for (Map.Entry<String, String> header
                    : request.getHeaders().entrySet()) {
                connection.setRequestProperty(
                    header.getKey(), header.getValue());
            }
            byte[] body = request.getBody();
            if (body != null) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                OutputStream out = connection.getOutputStream();
                try {
                    out.write(body);
                } finally {
                    out.close();
                }
            }
            int status = connection.getResponseCode();
            // A refusal is explained in the body, which HttpURLConnection
            // puts on the error stream, so read whichever stream the
            // status selected.
            InputStream stream = status >= 400
                ? connection.getErrorStream()
                : connection.getInputStream();
            return new Response(status, readAll(stream));
        }

        /** Reads a stream to its end as UTF-8 and closes it. */
        private static String readAll(InputStream stream) throws IOException {
            if (stream == null) {
                return "";
            }
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = stream.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                stream.close();
            }
        }
    }

    /**
     * The threads the default transport blocks on where the builder is
     * given no executor, being a small bounded pool of daemon threads,
     * created as they are needed and retired when they have been idle a
     * while, so a program that has finished its work still exits. Held in a
     * class of its own so that no pool exists at all until a client is
     * built without a transport and without an executor.
     */
    private static final class SharedPool {

        private static final int MINIMUM_THREADS = 2;
        private static final int MAXIMUM_THREADS = 8;
        private static final long IDLE_SECONDS = 60L;

        static final Executor INSTANCE = create();

        private static Executor create() {
            int threads = Math.min(MAXIMUM_THREADS, Math.max(MINIMUM_THREADS,
                Runtime.getRuntime().availableProcessors()));
            ThreadPoolExecutor pool = new ThreadPoolExecutor(
                threads, threads, IDLE_SECONDS, TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>(),
                new ThreadFactory() {

                    private final AtomicInteger counter = new AtomicInteger();

                    @Override
                    public Thread newThread(Runnable work) {
                        Thread thread = new Thread(work,
                            "51did-http-" + counter.incrementAndGet());
                        thread.setDaemon(true);
                        return thread;
                    }
                });
            // Without this the pool keeps its threads for the life of the
            // program, which a library has no business doing.
            pool.allowCoreThreadTimeOut(true);
            return pool;
        }
    }
}
