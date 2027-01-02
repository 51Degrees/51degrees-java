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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.cloudrequestengine.CloudDiscoveryState;
import fiftyone.pipeline.cloudrequestengine.CloudRequestException;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.Constants;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.PassedOnEvidence;
import fiftyone.pipeline.core.data.SealedHumanConfidence;
import fiftyone.pipeline.core.data.TryGetResult;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PropertyNotLoadedException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaDataDefault;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.exceptions.AggregateException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.*;
import static fiftyone.pipeline.util.StringManipulation.stringJoin;

/**
 * Engine that makes requests to the 51Degrees cloud service.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/cloud-request-engine.md">Specification</a>
 */
public class CloudRequestEngineDefault
    extends AspectEngineBase<CloudRequestData, AspectPropertyMetaData>
    implements CloudRequestEngine {

    @Override
    protected Class<CloudRequestData> getDataType() {
        return CloudRequestData.class;
    }

    /**
     * The Evidence key of the whole web request, which the web integration
     * adds for usage sharing to read. It holds every header and cookie of
     * the request, so it is never sent to the cloud service itself. This
     * engine reads it for {@link #missingWebRequestEvidence(FlowData)}. The
     * usage sharing package defines the same key, and this package does not
     * depend on that one.
     */
    private static final String HTTP_REQUEST_KEY = "server.http-request";

    /**
     * Form fields the request reserves for the credentials and the list of
     * Properties, with licence, which the cloud service reads as the
     * license key where license is absent. Evidence whose key strips to one
     * of them is never sent, as the Processing section of the
     * specification requires.
     */
    private static final Set<String> ENGINE_FIELDS =
        Collections.unmodifiableSet(new HashSet<>(
            Arrays.asList("resource", "license", "licence", "values")));

    /**
     * Evidence keys that usage sharing never shares, whatever its
     * configuration, matched without regard to case as the whole key or
     * after a '.'. See the Shared Evidence section of the usage sharing
     * element specification.
     */
    private static final String[] NEVER_SHARED_KEYS = {
        "header.cookie",
        "request-query",
        "request-path"
    };

    /**
     * A header that is not sent, matched as the whole key, because the
     * request-method that is sent is server.request-method.
     */
    private static final String REQUEST_METHOD_HEADER =
        "header.request-method";

    /**
     * Evidence keys that say how the request reached this server. They are
     * sent only where the cloud service lists them.
     */
    private static final Set<String> CONNECTION_KEYS =
        Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "server.request-scheme",
            "header.forwarded",
            "header.x-origin-proto",
            "header.x-forwarded-proto")));

    /**
     * Evidence keys sent only where a Flow Element in the Pipeline accepts
     * the key, matched without regard to case as the whole key or after a
     * '.'. The cloud service needs them to create a 51Did from a hashed
     * email. See the Processing section of the cloud request engine
     * specification.
     */
    private static final String[] ACCEPTED_ONLY_KEYS = {
        "id.email",
        "id.salt"
    };

    /**
     * The Evidence that carries a sealed Human Confidence result. See the
     * Human Confidence specification, "When HumanConfidence arrives
     * sealed".
     */
    public static final String SEALED_HUMAN_CONFIDENCE_EVIDENCE =
        SealedHumanConfidence.EVIDENCE_KEY;

    /**
     * The Evidence that carries the id of a {@link HumanConfidencePage},
     * being the {@code humanconfidencepage} parameter the page sends. Its
     * name, {@link #HUMAN_CONFIDENCE_PAGE_FIELD}, is never sent to the
     * cloud service under any prefix.
     */
    public static final String HUMAN_CONFIDENCE_PAGE_EVIDENCE =
        "query.humanconfidencepage";

    /**
     * The name of the page id, compared without regard to case. Evidence
     * whose key strips to it is never sent, whatever its prefix, as the
     * page id is for the browser.
     */
    private static final String HUMAN_CONFIDENCE_PAGE_FIELD =
        "humanconfidencepage";

    /** The form field the kept transaction is sent as. */
    private static final String TRANSACTION_FIELD = "transaction";

    /** The transactions given to pages and not yet used. */
    private final HumanConfidencePages humanConfidencePages =
        new HumanConfidencePages();

    /**
     * The Properties a request that carries a sealed result names, so the
     * answer holds the redeemed Value and its source. See the Human
     * Confidence specification, "Redeeming through the JSON call".
     */
    static final List<String> HUMAN_CONFIDENCE_PROPERTIES =
        Collections.unmodifiableList(Arrays.asList(
            "derived.HumanConfidence",
            "derived.HumanConfidenceSource"));

    /**
     * Names whose Evidence is left out of a request that carries a sealed
     * result, because the only transaction in that call is the one the
     * package kept. See the Human Confidence specification, "Redeeming
     * through the JSON call".
     */
    private static final Set<String> TRANSACTION_FIELDS =
        Collections.unmodifiableSet(new HashSet<>(
            Arrays.asList("transaction", "challenge")));

    /**
     * Names whose values are never written to a log entry, being the
     * sealed result and the transaction.
     */
    private static final Set<String> HIDDEN_FIELDS =
        Collections.unmodifiableSet(new HashSet<>(
            Arrays.asList("humanconfidence", "transaction", "challenge")));

    /** Gives the keys that {@link #getCacheKeyFilter()} describes. */
    private final EvidenceKeyFilter cacheKeyFilter = new EvidenceKeyFilter() {
        @Override
        public boolean include(String key) {
            EvidenceKeyFilter accepted = getEvidenceKeyFilter();
            return accepted.include(key) && isSent(key, accepted);
        }

        @Override
        public Integer order(String key) {
            return include(key) ? getEvidenceKeyFilter().order(key) : null;
        }

        @Override
        public Object getDataKeyValue(String key, Object value) {
            return PassedOnEvidence.valueOf(key, value);
        }

        @Override
        public EvidenceKeyFilter forEvidence(Map<String, Object> evidence) {
            return new SentKeysFilter(this, evidence);
        }
    };

    /**
     * The keys of one request's Evidence for the cache key.
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/caching.md#generation-of-keys">Specification</a>
     */
    private static final class SentKeysFilter implements EvidenceKeyFilter {

        private final EvidenceKeyFilter filter;

        private final Map<String, String> sent =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        private SentKeysFilter(
            EvidenceKeyFilter filter,
            Map<String, Object> evidence) {
            this.filter = filter;
            for (String key : evidence.keySet()) {
                if (filter.include(key)) {
                    sent.merge(keySuffix(key), key, (one, other) ->
                        KEY_PRECEDENCE.compare(one, other) <= 0 ? one : other);
                }
            }
        }

        @Override
        public boolean include(String key) {
            return key.equalsIgnoreCase(sent.get(keySuffix(key)));
        }

        @Override
        public Integer order(String key) {
            return include(key) ? filter.order(key) : null;
        }

        @Override
        public Object getDataKeyValue(String key, Object value) {
            return filter.getDataKeyValue(key, value);
        }
    }

    private HttpClient httpClient;

    private String endPoint;
    private String resourceKey;
    private String licenseKey;
    /** Hides the License Key, in a message and in an answer. */
    private final HiddenText licenseKeyHidden;
    private String propertiesEndpoint;
    private String evidenceKeysEndpoint;
    private String cloudRequestOrigin;
    private Integer timeoutMillis;
    private final List<String> requestedProperties;
    private final AtomicBoolean requestedPropertiesChecked =
        new AtomicBoolean(false);

    /**
     * The lowest HTTP status of a client error. A discovery request answered
     * with a status from this up to {@link #HTTP_SERVER_ERROR_MIN} is a
     * definitive configuration error, apart from
     * {@link #HTTP_TOO_MANY_REQUESTS}.
     */
    private static final int HTTP_CLIENT_ERROR_MIN = 400;

    /**
     * The lowest HTTP status of a server error.
     */
    private static final int HTTP_SERVER_ERROR_MIN = 500;

    /**
     * The status a service limiting the rate of requests answers with,
     * which RFC 6585 section 4 makes temporary, so a later request can
     * succeed.
     */
    private static final int HTTP_TOO_MANY_REQUESTS = 429;

    /** The header that says when to send a request again. */
    private static final String RETRY_AFTER = "Retry-After";

    /** The lowest HTTP status of a success. */
    private static final int HTTP_SUCCESS_MIN = 200;

    /** The lowest HTTP status of a redirect. */
    private static final int HTTP_REDIRECT_MIN = 300;

    private static final double NANOS_PER_SECOND = 1_000_000_000d;

    /**
     * The longest recovery period the engine holds, 100 years, so that the
     * end of the period stays within the range of {@link System#nanoTime()}.
     */
    private static final double LONGEST_RECOVERY_SECONDS =
        100d * 365 * 24 * 60 * 60;

    /**
     * The recovery period, being how long discovery is held back once
     * {@link #failuresToEnterRecovery} requests have failed discovery within
     * {@link #failuresWindowSeconds}, in seconds. Zero or less means there
     * is no recovery period.
     */
    private final double recoverySeconds;

    /**
     * How many requests must fail discovery within
     * {@link #failuresWindowSeconds} to start the recovery period.
     */
    private final int failuresToEnterRecovery;

    /**
     * The time within which {@link #failuresToEnterRecovery} requests must
     * fail discovery to start the recovery period, in seconds.
     */
    private final int failuresWindowSeconds;

    /**
     * The {@link System#nanoTime()} times of the requests whose discovery
     * failed, within the failures window. Read and written holding
     * {@link #discoveryLock}.
     */
    private final Deque<Long> failureTimes = new ArrayDeque<>();

    /**
     * While discovery is held back for the recovery period, the end of the
     * period and the failure that started it, or null.
     */
    private volatile HeldBack heldBack = null;

    /**
     * The discovery attempt in progress while processing, which every
     * request that needs discovery while it runs waits for, or null. Read
     * and written holding {@link #discoveryLock}.
     */
    private CompletableFuture<Void> attempt = null;

    /** The end of a recovery period, and the failure that started it. */
    private static final class HeldBack {
        private final long untilNanos;
        private final Throwable failure;

        private HeldBack(long untilNanos, Throwable failure) {
            this.untilNanos = untilNanos;
            this.failure = failure;
        }
    }

    private volatile List<AspectPropertyMetaData> propertyMetaData;

    /**
     * The products the resource key gives access to, from the
     * accessibleproperties request, or null until that request succeeds.
     */
    private volatile Map<String, AccessiblePropertyMetaData.ProductMetaData> publicProperties;

    /**
     * The answer to the accessibleproperties request that gave
     * {@link #publicProperties}, kept for {@link #getDiscoveryState()}.
     */
    private volatile String accessibleProperties;

    /**
     * The accepted Evidence, from the evidencekeys request. It is the same
     * instance before and after the request succeeds.
     */
    private final CloudEvidenceKeyFilter evidenceKeyFilter =
        new CloudEvidenceKeyFilter();

    /**
     * The prefixes, highest precedence first, as evidence.md lists them.
     */
    private static final String[] PREFIX_PRECEDENCE =
        { "query", "header", "cookie", "server", "fiftyone", "location" };

    /**
     * Orders Evidence keys by precedence, as evidence.md describes.
     */
    private static final Comparator<String> KEY_PRECEDENCE = Comparator
        .comparingInt((String key) -> prefixRank(keyPrefix(key)))
        .thenComparing((String key) ->
            keyPrefix(key).toLowerCase(Locale.ROOT))
        .thenComparing((String key) -> key.toLowerCase(Locale.ROOT));

    /**
     * True where the accepted Evidence keys were not known when the engine
     * was added to a Pipeline, so a request's Evidence can have been
     * collected before they were. It stays true once they are known, because
     * such a request can be processed after another one fetched them.
     */
    private volatile boolean evidenceKeysDeferred = false;

    /**
     * Held while the discovery requests are made, so that concurrent first
     * uses make them once.
     */
    private final Object discoveryLock = new Object();

    /**
     * Runs the cloud requests started while processing, on daemon threads
     * so an engine not closed does not keep the process alive.
     */
    private final ExecutorService requests =
        Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "cloud-request");
            thread.setDaemon(true);
            return thread;
        });

    /**
     * Create a new instance with a resource key.
     *
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param httpClient used to make requests to the cloud service
     * @param endPoint the cloud service endpoint
     * @param resourceKey the resource key, or null
     * @param propertiesEndpoint the properties endpoint
     * @param evidenceKeysEndpoint the evidence keys endpoint
     * @param timeoutMillis the request timeout in milliseconds
     */
    public CloudRequestEngineDefault(
        Logger logger,
        ElementDataFactory<CloudRequestData> aspectDataFactory,
        HttpClient httpClient,
        String endPoint,
        String resourceKey,
        String propertiesEndpoint,
        String evidenceKeysEndpoint,
        int timeoutMillis) {
        this(
            logger,
            aspectDataFactory,
            httpClient,
            endPoint,
            resourceKey,
            null,
            propertiesEndpoint,
            evidenceKeysEndpoint,
            timeoutMillis,
            null);
    }
    /**
     * Create a new instance with a resource key and Origin header.
     *
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param httpClient used to make requests to the cloud service
     * @param endPoint the cloud service endpoint
     * @param resourceKey the resource key, or null
     * @param propertiesEndpoint the properties endpoint
     * @param evidenceKeysEndpoint the evidence keys endpoint
     * @param timeoutMillis the request timeout in milliseconds
     * @param cloudRequestOrigin the value of the Origin header, or null for
     *    none
     */
    public CloudRequestEngineDefault(
        Logger logger,
        ElementDataFactory<CloudRequestData> aspectDataFactory,
        HttpClient httpClient,
        String endPoint,
        String resourceKey,
        String propertiesEndpoint,
        String evidenceKeysEndpoint,
        int timeoutMillis,
        String cloudRequestOrigin) {
        this(
            logger,
            aspectDataFactory,
            httpClient,
            endPoint,
            resourceKey,
            null,
            propertiesEndpoint,
            evidenceKeysEndpoint,
            timeoutMillis,
            cloudRequestOrigin);
    }

    /**
     * Create a new instance with a resource key or license key.
     *
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param httpClient used to make requests to the cloud service
     * @param endPoint the cloud service endpoint
     * @param resourceKey the resource key, or null
     * @param licenseKey the license key, or null
     * @param propertiesEndpoint the properties endpoint
     * @param evidenceKeysEndpoint the evidence keys endpoint
     * @param timeoutMillis the request timeout in milliseconds
     * @param cloudRequestOrigin the value of the Origin header, or null for
     *    none
     */
    public CloudRequestEngineDefault(
        Logger logger,
        ElementDataFactory<CloudRequestData> aspectDataFactory,
        HttpClient httpClient,
        String endPoint,
        String resourceKey,
        String licenseKey,
        String propertiesEndpoint,
        String evidenceKeysEndpoint,
        int timeoutMillis,
        String cloudRequestOrigin) {
        this(
            logger,
            aspectDataFactory,
            httpClient,
            endPoint,
            resourceKey,
            licenseKey,
            propertiesEndpoint,
            evidenceKeysEndpoint,
            timeoutMillis,
            cloudRequestOrigin,
            Collections.<String>emptyList());
    }

    /**
     * Constructor.
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param httpClient used to make requests to the cloud service
     * @param endPoint the cloud service endpoint
     * @param resourceKey the resource key, or null
     * @param licenseKey the license key, or null
     * @param propertiesEndpoint the properties endpoint
     * @param evidenceKeysEndpoint the evidence keys endpoint
     * @param timeoutMillis the request timeout in milliseconds
     * @param cloudRequestOrigin the value of the Origin header, or null for
     *                           none
     * @param requestedProperties the fully qualified names of the
     *                            properties to ask for, sent as {@code values}
     *                            when the list is not empty
     */
    public CloudRequestEngineDefault(
        Logger logger,
        ElementDataFactory<CloudRequestData> aspectDataFactory,
        HttpClient httpClient,
        String endPoint,
        String resourceKey,
        String licenseKey,
        String propertiesEndpoint,
        String evidenceKeysEndpoint,
        int timeoutMillis,
        String cloudRequestOrigin,
        List<String> requestedProperties) {
        this(
            logger,
            aspectDataFactory,
            httpClient,
            endPoint,
            resourceKey,
            licenseKey,
            propertiesEndpoint,
            evidenceKeysEndpoint,
            timeoutMillis,
            cloudRequestOrigin,
            requestedProperties,
            fiftyone.pipeline.cloudrequestengine.flowelements.Constants
                .DEFAULT_RECOVERY_SECONDS,
            fiftyone.pipeline.cloudrequestengine.flowelements.Constants
                .DEFAULT_FAILURES_TO_ENTER_RECOVERY,
            fiftyone.pipeline.cloudrequestengine.flowelements.Constants
                .DEFAULT_FAILURES_WINDOW_SECONDS);
    }

    /**
     * Constructor.
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param httpClient used to make requests to the cloud service
     * @param endPoint the cloud service endpoint
     * @param resourceKey the resource key, or null
     * @param licenseKey the license key, or null
     * @param propertiesEndpoint the properties endpoint
     * @param evidenceKeysEndpoint the evidence keys endpoint
     * @param timeoutMillis the request timeout in milliseconds
     * @param cloudRequestOrigin the value of the Origin header, or null for
     *                           none
     * @param requestedProperties the fully qualified names of the
     *                            properties to ask for, sent as {@code values}
     *                            when the list is not empty
     * @param recoverySeconds the recovery period, being how long discovery
     *                        is held back once failuresToEnterRecovery
     *                        requests have failed discovery within
     *                        failuresWindowSeconds, in seconds. Zero or less
     *                        means there is no recovery period
     * @param failuresToEnterRecovery how many requests must fail discovery
     *                                within failuresWindowSeconds to start
     *                                the recovery period
     * @param failuresWindowSeconds the time within which
     *                              failuresToEnterRecovery requests must fail
     *                              discovery, in seconds
     */
    public CloudRequestEngineDefault(
        Logger logger,
        ElementDataFactory<CloudRequestData> aspectDataFactory,
        HttpClient httpClient,
        String endPoint,
        String resourceKey,
        String licenseKey,
        String propertiesEndpoint,
        String evidenceKeysEndpoint,
        int timeoutMillis,
        String cloudRequestOrigin,
        List<String> requestedProperties,
        double recoverySeconds,
        int failuresToEnterRecovery,
        int failuresWindowSeconds) {
        super(logger, aspectDataFactory);
        this.requestedProperties = Collections.unmodifiableList(
            new ArrayList<>(requestedProperties));
        this.recoverySeconds = recoverySeconds;
        this.failuresToEnterRecovery = failuresToEnterRecovery;
        this.failuresWindowSeconds = failuresWindowSeconds;

        this.endPoint = endPoint;
        this.resourceKey = resourceKey;
        this.licenseKey = licenseKey;
        this.licenseKeyHidden = new HiddenText(licenseKey);
        this.propertiesEndpoint = propertiesEndpoint;
        this.evidenceKeysEndpoint = evidenceKeysEndpoint;
        this.httpClient = httpClient;
        this.cloudRequestOrigin = cloudRequestOrigin;

        if (timeoutMillis > 0) {
            this.timeoutMillis = timeoutMillis;
        } else {
            this.timeoutMillis = null;
        }
    }

    /**
     * The property metadata of this engine, created on first use as it
     * refers to the engine.
     * @return the property metadata
     */
    @Override
    public List<AspectPropertyMetaData> getProperties() {
        List<AspectPropertyMetaData> localRef = propertyMetaData;
        if (localRef == null) {
            synchronized (this) {
                localRef = propertyMetaData;
                if (localRef == null) {
                    localRef = new ArrayList<>();
                    localRef.add(new AspectPropertyMetaDataDefault(
                        "json-response",
                        this,
                        "",
                        String.class,
                        new ArrayList<String>(),
                        true));
                    localRef.add(new AspectPropertyMetaDataDefault(
                        "process-started",
                        this,
                        "",
                        Boolean.class,
                        new ArrayList<String>(),
                        true));
                    propertyMetaData = localRef;
                }
            }
        }
        return localRef;
    }

    @Override
    public String getDataSourceTier() {
        return "cloud";
    }

    /**
     * The recovery period, being how long discovery is held back once
     * {@link #getFailuresToEnterRecovery()} requests have failed discovery
     * within {@link #getFailuresWindowSeconds()}. Zero or less means there
     * is no recovery period.
     * @return the recovery period in seconds
     */
    public double getRecoverySeconds() {
        return recoverySeconds;
    }

    /**
     * How many requests must fail discovery within
     * {@link #getFailuresWindowSeconds()} to start the recovery period.
     * @return the number of failed requests
     */
    public int getFailuresToEnterRecovery() {
        return failuresToEnterRecovery;
    }

    /**
     * The time within which {@link #getFailuresToEnterRecovery()} requests
     * must fail discovery to start the recovery period.
     * @return the time in seconds
     */
    public int getFailuresWindowSeconds() {
        return failuresWindowSeconds;
    }

    @Override
    public String getElementDataKey() {
        return "cloud-response";
    }

    /**
     * The accepted Evidence keys from the evidencekeys request. Until that
     * request succeeds the filter includes nothing, and it makes no request
     * itself. A filter that holds this one, such as the Pipeline's, sees
     * the keys as soon as a retry fetches them.
     * @return the accepted Evidence
     */
    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return evidenceKeyFilter;
    }

    /**
     * The accepted Evidence that the request carries, as
     * {@link #isSent(String, EvidenceKeyFilter)} says, so that requests which
     * send the same values have the same cache key.
     * @return the Evidence that makes the cache key
     */
    @Override
    public EvidenceKeyFilter getCacheKeyFilter() {
        return cacheKeyFilter;
    }

    /**
     * The products the resource key gives access to, from the
     * accessibleproperties request, which the builder makes when it builds
     * the engine. After a failure at build that can pass this is null until
     * processing fetches them. It makes no request itself.
     * @return the products, or null if they are not known yet
     */
    @Override
    public Map<String, AccessiblePropertyMetaData.ProductMetaData>
    getPublicProperties() {
        return publicProperties;
    }

    /**
     * Note whether the accepted Evidence keys are known yet. A Flow Data
     * comes from a Pipeline, so where they are known here no request's
     * Evidence is ever collected without them.
     * @param pipeline the Pipeline the engine is being added to
     */
    @Override
    public void addPipeline(Pipeline pipeline) {
        if (evidenceKeyFilter.isKnown() == false) {
            evidenceKeysDeferred = true;
        }
        super.addPipeline(pipeline);
    }

    /**
     * Fetch the accepted Evidence keys and the accessible properties that
     * are not known yet. The builder calls this when it builds the engine,
     * so in the normal case a built engine is ready to process. Both
     * requests are made. A 4xx answer to either, other than a 429, is a
     * definitive configuration error, and its {@link CloudRequestException}
     * is thrown, because retrying with the same configuration can never
     * succeed. Any other failure, such as the service being unreachable, a
     * timeout, a 5xx or 429 answer or a body that cannot be read, is logged
     * as one warning and the list that did arrive is kept. Processing
     * fetches what is still missing.
     * @throws CloudRequestException for a 4xx answer to either request,
     * other than a 429
     */
    public void discover() {
        List<RuntimeException> failures;
        Set<Throwable> fromClient = newClientErrors();
        synchronized (discoveryLock) {
            failures = fetchMissing(fromClient);
        }
        if (failures.isEmpty()) {
            return;
        }
        for (RuntimeException failure : failures) {
            CloudRequestException definitive = definitiveError(failure);
            if (definitive != null) {
                throw definitive;
            }
        }
        if (failures.stream().allMatch(failure ->
                fromClient.contains(failure) == false &&
                isAnswerError(failure))) {
            RuntimeException first = failures.get(0);
            addSuppressed(first, failures);
            logger.warn(MessageDiscoveryDeferred, first);
        } else {
            logger.warn(MessageDiscoveryDeferred + "\n" +
                licenseKeyHidden.hide(failures.stream()
                    .map(failure -> errorText(failure))
                    .collect(Collectors.joining("\n"))));
        }
    }

    /**
     * Add the failures after the first to it as suppressed ones, leaving out
     * any that is the first again, as where an HTTP client throws the same
     * object for both requests.
     */
    private static void addSuppressed(
        Throwable first,
        List<RuntimeException> failures) {
        for (int i = 1; i < failures.size(); i++) {
            if (failures.get(i) != first) {
                first.addSuppressed(failures.get(i));
            }
        }
    }

    /**
     * Whether a failure is an error this engine made from an answer of the
     * cloud service, with the values already left out. The failure of an HTTP
     * client, or one that holds it, is not.
     */
    private boolean isAnswerError(Throwable failure) {
        if (failure.getClass() == AggregateException.class) {
            return failure.getCause() == null &&
                Arrays.stream(failure.getSuppressed())
                    .allMatch(this::isAnswerError);
        }
        if (failure.getClass() != CloudRequestException.class ||
            failure.getSuppressed().length > 0 ||
            (failure.getCause() != null &&
                failure.getCause().getClass() != JSONException.class)) {
            return false;
        }
        String text = errorText(failure);
        return text.equals(licenseKeyHidden.hide(text));
    }

    /**
     * What a failure says, for a message of the engine's own error, with the
     * License Key hidden.
     * @param failure the failure
     * @param hidden hides the values
     * @return the text, or null where it says nothing or can't be read
     */
    private static String message(Throwable failure, HiddenText hidden) {
        try {
            return hidden.hide(failure.getMessage());
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * As {@link #message(Throwable, HiddenText)}, with the type of the
     * failure.
     */
    private String described(Throwable failure) {
        try {
            return licenseKeyHidden.hide(failure.toString());
        } catch (Throwable e) {
            return failure.getClass().getName();
        }
    }

    /**
     * The text of a log entry about an error in the Flow Data, with the
     * License Key, the sealed result, and the transaction left out, whichever
     * element recorded the error. The transaction is the one kept for the
     * request's page, whether or not it is sent, and any in the Evidence.
     * The places of the License Key of every Cloud Request Engine in the
     * Pipeline are found first.
     * @param text the text of the error
     * @param data the Flow Data the error is recorded in
     * @param error the error
     * @param element the element that recorded the error
     * @return the text, or a fixed one where the values can't be left out
     */
    @Override
    protected String errorLogText(
        String text,
        FlowData data,
        Throwable error,
        FlowElement<?, ?> element) {
        try {
            return hiddenFor(data).hide(text);
        } catch (Throwable e) {
            return NOT_PRINTED;
        }
    }

    /**
     * What hides the License Key of every Cloud Request Engine in the
     * Pipeline, whose places are found first, then every sealed result,
     * transaction, and challenge in the Evidence, and the transaction any of
     * those engines keeps for the request's page. No transaction is taken.
     */
    private HiddenText hiddenFor(FlowData data) {
        List<CloudRequestEngineDefault> engines = requestEngines(data);
        if (engines.contains(this) == false) {
            engines.add(this);
        }
        HiddenText hidden = licenseKeyHidden;
        List<String> values = valuesToHide(data);
        String page = pageId(data);
        for (CloudRequestEngineDefault engine : engines) {
            hidden = hidden.withKeysOf(engine.licenseKeyHidden);
            // The kept one is read first, as the request has it before it is
            // taken.
            values.add(engine.humanConfidencePages.peek(page));
            TryGetResult<CloudRequestData> result =
                data.tryGetValue(engine.getTypedDataKey());
            if (result.hasValue()) {
                CloudRequestDataInternal request = result.getValue();
                values.add(request.getTransaction());
            }
        }
        return hidden.and(values);
    }

    /**
     * Every Cloud Request Engine in the Pipeline, the members of parallel
     * groups included.
     */
    static List<CloudRequestEngineDefault> requestEngines(FlowData data) {
        List<CloudRequestEngineDefault> engines = new ArrayList<>();
        if (data.getPipeline() != null) {
            addRequestEngines(data.getPipeline().getFlowElements(), engines);
        }
        return engines;
    }

    private static void addRequestEngines(
        List<FlowElement<?, ?>> elements,
        List<CloudRequestEngineDefault> engines) {
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof CloudRequestEngineDefault) {
                engines.add((CloudRequestEngineDefault) element);
            } else if (element instanceof ParallelElements) {
                addRequestEngines(
                    ((ParallelElements) element).getFlowElements(), engines);
            }
        }
    }

    /**
     * The page id in the Evidence, or in the view of the web request in it.
     */
    private static String pageId(FlowData data) {
        Map<String, Object> evidence = data.getEvidence().asKeyMap();
        String id = evidenceValue(evidence, HUMAN_CONFIDENCE_PAGE_EVIDENCE);
        return id == null ?
            evidenceValue(
                webRequest(evidence), HUMAN_CONFIDENCE_PAGE_EVIDENCE) :
            id;
    }

    /**
     * The view of the web request the web integration adds to the Evidence,
     * or an empty map.
     */
    private static Map<?, ?> webRequest(Map<String, Object> evidence) {
        Object request = evidence.get(HTTP_REQUEST_KEY);
        return request instanceof Map ?
            (Map<?, ?>) request :
            Collections.emptyMap();
    }

    /**
     * Every sealed result, transaction, and challenge in the Evidence, and in
     * the view of the web request in it.
     * @param data the Flow Data
     * @return the values, in a list the caller can add to
     */
    static List<String> valuesToHide(FlowData data) {
        Map<String, Object> evidence = data.getEvidence().asKeyMap();
        List<String> values = valuesToHideIn(evidence);
        values.addAll(valuesToHideIn(webRequest(evidence)));
        return values;
    }

    /**
     * Whether discovery has fetched both the accepted evidence keys and the
     * accessible properties, so that what reads them, such as the
     * Pipeline's map of available properties, can keep what it reads.
     * @return true once both are known
     */
    @Override
    public boolean hasLoadedProperties() {
        return evidenceKeyFilter.isKnown() && publicProperties != null;
    }

    /**
     * A copy of what discovery fetched, which a later builder can use in
     * place of the discovery requests.
     * @return the copy, or null unless both the accepted evidence keys and
     * the accessible properties are known
     */
    public CloudDiscoveryState getDiscoveryState() {
        synchronized (discoveryLock) {
            List<String> keys = evidenceKeyFilter.getKeys();
            return keys == null || accessibleProperties == null ?
                null :
                new CloudDiscoveryState(keys, accessibleProperties);
        }
    }

    /**
     * Use a copy of what an earlier discovery fetched, in place of the
     * discovery requests.
     * @param state the copy
     */
    public void useDiscoveryState(CloudDiscoveryState state) {
        synchronized (discoveryLock) {
            evidenceKeyFilter.setKeys(state.getEvidenceKeys());
            setPublicProperties(state.getAccessibleProperties());
        }
    }

    /**
     * Fetch the accepted Evidence keys and the accessible properties that
     * are not known yet. The two requests are made at once, so a service
     * that does not answer costs one timeout rather than two. Called
     * holding {@link #discoveryLock}.
     * @return the failures, the evidence keys' first, or an empty list
     */
    /**
     * @param fromClient is given each error that the caller's own HTTP client
     * threw, which goes to the caller as it is
     */
    private List<RuntimeException> fetchMissing(Set<Throwable> fromClient) {
        List<RuntimeException> failures = new ArrayList<>();
        CompletableFuture<Void> evidenceKeys =
            evidenceKeyFilter.isKnown() ?
                CompletableFuture.<Void>completedFuture(null) :
                CompletableFuture.runAsync(() -> {
                    try {
                        fetchEvidenceKeys(fromClient);
                    } catch (RuntimeException e) {
                        throw new RequestFailure(null, e);
                    }
                }, requests);
        RuntimeException properties = null;
        if (publicProperties == null) {
            try {
                fetchPublicProperties(fromClient);
            } catch (RuntimeException e) {
                properties = e;
            }
        }
        try {
            evidenceKeys.join();
        } catch (CompletionException e) {
            failures.add(e.getCause() instanceof RuntimeException ?
                (RuntimeException) e.getCause() :
                e);
        }
        if (properties != null) {
            failures.add(properties);
        }
        return failures;
    }

    /**
     * The failure of a discovery request that the cloud service received
     * and rejected with a 4xx status other than a 429, so that retrying with
     * the same configuration can never succeed.
     * @param failure the failure of a discovery request
     * @return the exception with the 4xx status, or null if there is none
     */
    private static CloudRequestException definitiveError(Throwable failure) {
        if (failure instanceof CloudRequestException) {
            int status = ((CloudRequestException) failure).getHttpStatusCode();
            return status >= HTTP_CLIENT_ERROR_MIN &&
                status < HTTP_SERVER_ERROR_MIN &&
                status != HTTP_TOO_MANY_REQUESTS ?
                (CloudRequestException) failure :
                null;
        }
        if (failure instanceof AggregateException) {
            for (Throwable inner : failure.getSuppressed()) {
                CloudRequestException definitive = definitiveError(inner);
                if (definitive != null) {
                    return definitive;
                }
            }
        }
        return null;
    }

    /**
     * Fetch what discovery could not when the engine was built, as a
     * process-time failure. No data request is sent until both are known.
     * <p>
     * One attempt is made at a time, and every request that needs discovery
     * while it runs waits for it and takes its outcome, so no request waits
     * for longer than one attempt. {@link #discoveryLock} is held only to
     * find or start the attempt, never while it runs. Each request that
     * fails counts towards the recovery period (see
     * {@link #countFailure(Throwable)}), during which requests fail at once
     * (see {@link #throwIfHeldBack()}). The first request after the build
     * tries again, as the specification's start-up activity requires.
     * @throws IOException if a discovery request could not be made
     */
    private void completeDiscovery() throws IOException {
        if (hasLoadedProperties()) {
            return;
        }
        throwIfHeldBack();
        CompletableFuture<Void> current;
        boolean making = false;
        synchronized (discoveryLock) {
            if (hasLoadedProperties()) {
                return;
            }
            throwIfHeldBack();
            if (attempt == null) {
                attempt = new CompletableFuture<>();
                making = true;
            }
            current = attempt;
        }
        if (making) {
            makeAttempt(current);
        }
        try {
            current.join();
        } catch (CompletionException e) {
            Throwable failure = e.getCause();
            if (making == false) {
                countFailure(e);
            }
            if (failure instanceof Error) {
                throw (Error) failure;
            }
            if (failure instanceof IOException) {
                throw (IOException) failure;
            }
            if (failure instanceof RuntimeException) {
                throwFailure((RuntimeException) failure);
            }
            throw new CloudRequestException(described(failure), failure);
        }
    }

    /**
     * Make the discovery attempt that {@code current} stands for, count its
     * failure for the request making it, and complete {@code current} with
     * the outcome so that the requests waiting for it go on.
     * @param current the attempt
     */
    private void makeAttempt(CompletableFuture<Void> current) {
        RequestFailure failed = null;
        try {
            Set<Throwable> fromClient = newClientErrors();
            List<RuntimeException> failures = fetchMissing(fromClient);
            if (failures.isEmpty() == false) {
                RuntimeException first = failures.get(0);
                failed = new RequestFailure(null, first);
                // Nothing is added to an error of the caller's own.
                addSuppressed(
                    fromClient.contains(first) ? failed : first, failures);
            }
        } catch (Throwable e) {
            // Anything thrown, including a checked exception that an HTTP
            // client throws without declaring it, is the attempt's failure,
            // so that no waiting request takes it for success.
            failed = new RequestFailure(null, e);
        }
        try {
            if (failed != null) {
                countFailure(failed);
            }
        } finally {
            synchronized (discoveryLock) {
                attempt = null;
            }
            if (failed == null) {
                current.complete(null);
            } else {
                current.completeExceptionally(failed);
            }
        }
    }

    /**
     * Count a request whose discovery failed. Only a failure that says the
     * cloud service is in trouble counts, as "Failures that count" in the
     * specification lists them. Once {@link #failuresToEnterRecovery}
     * requests have failed within {@link #failuresWindowSeconds}, discovery
     * is held back for the recovery period. Each request waiting for a
     * failed attempt counts, so a busy engine starts the recovery period
     * after one failed attempt, and a quiet one once
     * {@link #failuresToEnterRecovery} requests have failed.
     * @param failed carries the failure as its cause, with the attempt's
     *               other failures suppressed in one of the two
     */
    private void countFailure(CompletionException failed) {
        Throwable failure = failed.getCause();
        if (recoverySeconds <= 0 || signalsTrouble(failure) == false ||
            Arrays.stream(failed.getSuppressed()).allMatch(
                CloudRequestEngineDefault::statusSignalsTrouble) == false) {
            return;
        }
        synchronized (discoveryLock) {
            long now = System.nanoTime();
            HeldBack held = heldBack;
            if (held != null && held.untilNanos - now > 0) {
                return;
            }
            long window = (long) (failuresWindowSeconds * NANOS_PER_SECOND);
            while (failureTimes.isEmpty() == false &&
                now - failureTimes.peekFirst() >= window) {
                failureTimes.removeFirst();
            }
            failureTimes.addLast(now);
            if (failureTimes.size() >= failuresToEnterRecovery) {
                failureTimes.clear();
                long nanos = (long) (Math.min(recoverySeconds,
                    LONGEST_RECOVERY_SECONDS) * NANOS_PER_SECOND);
                heldBack = new HeldBack(now + nanos, failure);
            }
        }
    }

    /**
     * Whether a discovery failure, and every failure suppressed in it, says
     * the cloud service is in trouble, being a request that did not
     * complete, a status of 500 or more, a 429, or a success status whose
     * body could not be used.
     * @param failure the failure
     * @return true if the failure counts towards the recovery period
     */
    private static boolean signalsTrouble(Throwable failure) {
        if (failure instanceof Error) {
            // An Error, such as running out of memory, says nothing about
            // the cloud service.
            return false;
        }
        if (statusSignalsTrouble(failure) == false) {
            return false;
        }
        for (Throwable other : failure.getSuppressed()) {
            if (statusSignalsTrouble(other) == false) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether one failure says the cloud service is in trouble. A failure
     * that carries no status, such as a timeout, did not complete.
     * @param failure the failure
     * @return true if the failure counts towards the recovery period
     */
    private static boolean statusSignalsTrouble(Throwable failure) {
        if (failure instanceof CloudRequestException) {
            int status = ((CloudRequestException) failure).getHttpStatusCode();
            return status == 0 ||
                status >= HTTP_SERVER_ERROR_MIN ||
                status == HTTP_TOO_MANY_REQUESTS ||
                (status >= HTTP_SUCCESS_MIN && status < HTTP_REDIRECT_MIN);
        }
        if (failure instanceof AggregateException) {
            for (Throwable inner : failure.getSuppressed()) {
                if (statusSignalsTrouble(inner) == false) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The failure given to a request refused because discovery is held
     * back for the recovery period, so the request is known to have been
     * refused for that reason, and not for a failure of its own.
     */
    private static final class HeldBackException extends CloudRequestException {
        private static final long serialVersionUID = 1L;

        HeldBackException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Fail at once while discovery is held back for the recovery period,
     * saying when it is tried again and why it failed, without making a
     * request.
     * @throws CloudRequestException while discovery is held back
     */
    private void throwIfHeldBack() {
        HeldBack held = heldBack;
        if (held == null) {
            return;
        }
        long left = held.untilNanos - System.nanoTime();
        if (left > 0) {
            String text = message(held.failure, licenseKeyHidden);
            throw new HeldBackException(
                String.format(
                    Locale.ROOT,
                    MessageDiscoveryHeldBack,
                    left / NANOS_PER_SECOND,
                    text == null ? described(held.failure) : text),
                held.failure);
        }
    }

    /**
     * Throw a discovery failure. A request that could not be made is
     * reported as the IOException it was, as for the data request.
     * @param failure the failure
     * @throws IOException if a discovery request could not be made
     */
    private static void throwFailure(RuntimeException failure)
        throws IOException {
        if (failure instanceof PropertyNotLoadedException &&
            failure.getCause() instanceof IOException) {
            throw (IOException) failure.getCause();
        }
        throw failure;
    }

    /**
     * Make what a new page needs so that its sealed Human Confidence result
     * can be redeemed. Call it once for each page served, and never share
     * the result between pages. The engine keeps the page's transaction for
     * a limited time and uses it once.
     * @return the page's id and script address
     */
    public HumanConfidencePage newHumanConfidencePage() {
        return humanConfidencePages.issue();
    }

    /**
     * Whether the Flow Data's Evidence holds a sealed Human Confidence
     * result, being {@link #SEALED_HUMAN_CONFIDENCE_EVIDENCE} with a value
     * that is neither empty nor only white space. The test is
     * {@link SealedHumanConfidence#carriesSealedResult(FlowData)}.
     * @param data the Flow Data
     * @return true if the request carries a sealed result
     */
    public static boolean carriesSealedResult(FlowData data) {
        return SealedHumanConfidence.carriesSealedResult(data);
    }

    /**
     * Whether any Evidence named humanconfidence, under any prefix or
     * none, has a value that is neither empty nor only white space. Only
     * {@link #SEALED_HUMAN_CONFIDENCE_EVIDENCE} is ever sent. One under any
     * other key is left out, and so are transaction and challenge.
     */
    private static boolean holdsHumanConfidence(Map<String, Object> evidence) {
        for (Map.Entry<String, Object> entry : evidence.entrySet()) {
            if (isHumanConfidence(entry.getKey()) &&
                SealedHumanConfidence.isSealedResult(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHumanConfidence(String key) {
        String name = keySuffix(SEALED_HUMAN_CONFIDENCE_EVIDENCE);
        int start = key.length() - name.length();
        return start >= 0 &&
            key.regionMatches(true, start, name, 0, name.length()) &&
            (start == 0 || key.charAt(start - 1) == '.');
    }

    /**
     * A request with Evidence named humanconfidence, under any key, whose
     * value is neither empty nor only white space, is neither served from
     * nor stored in the cache, because a sealed result redeems once. See
     * the caching specification, "Values created for one request". Nor is one
     * with any other value that its log entries leave out, being a
     * transaction, a challenge, or the page id of a transaction that is kept.
     * Nor is a request whose Evidence lacks a value this engine sends all the same,
     * being one {@link #missingWebRequestEvidence(FlowData)} gives, because
     * the cache key is made from the Evidence alone. Nor is one processed
     * before the accepted keys are known, because its key would hold none of
     * its Evidence.
     * @param flowData the Flow Data being processed
     * @return false where the Evidence holds a value made for one request or
     * lacks an accepted value of the web request
     */
    @Override
    protected boolean isCacheUsed(FlowData flowData) {
        return holdsHumanConfidence(
                flowData.getEvidence().asKeyMap()) == false &&
            hiddenFor(flowData).hidesOtherValues() == false &&
            (evidenceKeysDeferred == false || (evidenceKeyFilter.isKnown() &&
                missingWebRequestEvidence(flowData).isEmpty()));
    }

    /**
     * The values the web integration left out of the Evidence because this
     * engine's accepted keys were not known when it collected them. It adds
     * a value to the Evidence only where the Pipeline accepts the key, and
     * records every value in the view of the request it adds as
     * {@link #HTTP_REQUEST_KEY}, which this reads. Any map under that key is
     * read, whoever added it.
     * <p>
     * There are none for an engine whose accepted keys were known when it
     * was added to its Pipeline. For any other engine every request is
     * looked at, as nothing in a Flow Data says when its Evidence was
     * collected. A value the Evidence holds costs one lookup, and nothing is
     * copied unless one is missing.
     * @param flowData the Flow Data being processed
     * @return the values in the view whose keys this engine accepts and the
     * Evidence does not hold, by Evidence key
     */
    private Map<String, Object> missingWebRequestEvidence(FlowData flowData) {
        if (evidenceKeysDeferred == false) {
            return Collections.emptyMap();
        }
        Map<String, Object> evidence = flowData.getEvidence().asKeyMap();
        Object request = evidence.get(HTTP_REQUEST_KEY);
        if (request instanceof Map == false) {
            return Collections.emptyMap();
        }
        // In key order, so where a view holds one key in two cases the same
        // one is sent each time.
        Map<String, Object> missing = null;
        for (Map.Entry<?, ?> value : ((Map<?, ?>) request).entrySet()) {
            if (value.getKey() instanceof String &&
                value.getValue() != null) {
                String key = (String) value.getKey();
                if (evidence.containsKey(key) == false &&
                    evidenceKeyFilter.include(key)) {
                    if (missing == null) {
                        missing = new TreeMap<>();
                    }
                    missing.put(key, value.getValue());
                }
            }
        }
        return missing == null ?
            Collections.<String, Object>emptyMap() :
            missing;
    }

    /**
     * The Evidence a request is built from, being the Flow Data's own with
     * the values {@link #missingWebRequestEvidence(FlowData)} gives. The
     * Flow Data's Evidence is left as it is, because a Flow Element in a
     * parallel group must not add to it. See the Evidence specification,
     * "Adding Evidence values". Call it once discovery has completed.
     * @param flowData the Flow Data being processed
     * @return the values by Evidence key, compared without regard to case,
     * which the caller must not change
     */
    private Map<String, Object> requestEvidence(FlowData flowData) {
        Map<String, Object> evidence = flowData.getEvidence().asKeyMap();
        Map<String, Object> missing = missingWebRequestEvidence(flowData);
        if (missing.isEmpty()) {
            return evidence;
        }
        Map<String, Object> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all.putAll(evidence);
        for (Map.Entry<String, Object> value : missing.entrySet()) {
            all.putIfAbsent(value.getKey(), value.getValue());
        }
        return all;
    }

    /**
     * Sets the results cache, which never serves or stores the answer to a
     * request carrying a session id, a sequence, a JA4 or HTTP/2 settings,
     * because that answer is made for one visitor, or a value whose name the
     * cloud service lists, or starts 51D_, under a key the engine does not
     * accept. See {@link PageIterationAwareCache}.
     * @param cache the cache
     */
    @Override
    public void setCache(FlowCache cache) {
        super.setCache(new PageIterationAwareCache(
            cache,
            this::servableResponse,
            this::skipsCacheFor));
    }

    /**
     * @param key the Evidence key
     * @return true if the cache leaves a request with the key alone
     */
    private boolean skipsCacheFor(String key) {
        return evidenceKeyFilter.hasListedName(key) &&
            getEvidenceKeyFilter().include(key) == false &&
            isNeverSent(key) == false;
    }

    /**
     * A response made for one visitor, as
     * {@link #madeForOneVisitor(JSONObject, Map)} describes, is never stored in
     * the cache or served from it, and the request goes to the cloud service
     * instead. See the
     * <a href="https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/features/caching.md#L144">caching specification</a>:
     * "A cache MUST NOT store a result that holds such a value, and MUST NOT
     * serve one that it finds." A response that cannot be read as a JSON
     * object is not cached either, as it cannot be checked.
     * <p>
     * The response is a lazy task that is usually still running when the
     * result is offered to the cache, and this check never waits for it. A
     * result whose request is still running is offered, and the cache
     * stores it once the request finishes, only if the finished response
     * may be served. A result whose request has finished is offered only if
     * that response may be served.
     * @param data the result to check
     * @return false if the request has finished and its response may not be
     * cached
     */
    @Override
    protected boolean isCacheable(CloudRequestData data) {
        if (((CloudRequestDataInternal)data).isRequestRunning()) {
            return true;
        }
        return isServable(data);
    }

    /**
     * A result found in the cache is served only once its cloud request has
     * finished, without failing, with a response that holds nothing made for
     * one visitor, as {@link #madeForOneVisitor(JSONObject, Map)} describes.
     * Otherwise the request goes to the cloud service, so a request still
     * running for another Flow Data, and one that failed, are never shared
     * through the cache.
     * @param data the result found in the cache
     * @return true if the result may be served
     */
    @Override
    protected boolean isServable(CloudRequestData data) {
        return isServableResponse(
            ((CloudRequestDataInternal)data).getJsonResponseWithoutWaiting(),
            browserDerivedPropertyTypes());
    }

    /**
     * Whether a finished request's JSON response may be served from the
     * cache, and so stored in it, with no browserderived accessible Property
     * types, so any non-empty browserderived Property counts.
     * @param response the JSON response, or null if there is none or the
     *                 request failed
     * @return true if the response is a JSON object that holds nothing made
     * for one visitor
     */
    static boolean isServableResponse(String response) {
        return isServableResponse(response,
            Collections.<String, String>emptyMap());
    }

    /**
     * Whether a finished request's JSON response may be served from the
     * cache, and so stored in it.
     * @param response the JSON response, or null if there is none or the
     *                 request failed
     * @param browserDerivedTypes the type of each browserderived Property
     *                 the accessible Properties give, by lower case name,
     *                 empty where they are not known
     * @return true if the response is a JSON object that holds nothing made
     * for one visitor
     */
    static boolean isServableResponse(String response,
            Map<String, String> browserDerivedTypes) {
        if (response == null) {
            return false;
        }
        try {
            return madeForOneVisitor(new JSONObject(response),
                browserDerivedTypes) == false;
        } catch (JSONException e) {
            return false;
        }
    }

    /**
     * The store predicate for {@link PageIterationAwareCache}, which carries
     * the browserderived accessible Property types this engine knows.
     * @param response the JSON response
     * @return true if the response may be stored and served
     */
    private boolean servableResponse(String response) {
        return isServableResponse(response, browserDerivedPropertyTypes());
    }

    /**
     * The top-level member of a cloud response that holds a 51Did.
     */
    private static final String FODID = "fodid";

    /**
     * The element whose JavaScript Properties the browser runs, such as the
     * browser tests. The specification names no Property of it: the
     * response's javascriptProperties list, or the accessible Properties'
     * metadata type, says which are JavaScript. See the caching
     * specification, "Values created for one request".
     */
    private static final String BROWSER_DERIVED = "browserderived";

    /**
     * The top-level member of a cloud response that lists its JavaScript
     * Properties, each as {@code <element>.<property>}.
     */
    private static final String JAVASCRIPT_PROPERTIES =
        "javascriptProperties";

    /**
     * The member, in any element, that holds the HumanConfidence value.
     */
    private static final String HUMAN_CONFIDENCE = "humanconfidence";

    /**
     * The HumanConfidence values that are not sealed. Any other text in the
     * HumanConfidence member is a sealed result.
     */
    private static final List<String> UNSEALED_HUMAN_CONFIDENCE =
        Collections.unmodifiableList(Arrays.asList("High", "Medium", "Low"));

    /**
     * Whether a response carries something made for one visitor, being a
     * top-level fodid member, which holds a 51Did, a JavaScript Property of
     * the browserderived element that holds a value, such as the browser
     * tests' script, or a sealed Human Confidence result. A sealed result is
     * HumanConfidence text other than High, Medium or Low, whatever
     * HumanConfidenceSource says, because a sealed result can be Passive or
     * Active. Names are compared without regard to case.
     * @param json the response
     * @return true if the response may not be shared through the cache
     */
    private static boolean madeForOneVisitor(JSONObject json,
            Map<String, String> browserDerivedTypes) {
        for (String key : json.keySet()) {
            if (FODID.equalsIgnoreCase(key)) {
                return true;
            }
            Object element = json.opt(key);
            if (element instanceof JSONObject) {
                JSONObject properties = (JSONObject) element;
                if (BROWSER_DERIVED.equalsIgnoreCase(key) &&
                        holdsJavaScriptValue(properties, json,
                            browserDerivedTypes)) {
                    return true;
                }
                for (String name : properties.keySet()) {
                    if (HUMAN_CONFIDENCE.equalsIgnoreCase(name) &&
                            isSealed(properties.opt(name))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether the browserderived element holds a value under a JavaScript
     * Property. A Property is JavaScript where the response's
     * javascriptProperties list names it as {@code browserderived.<name>},
     * in any letter case, or the Cloud Request Engine's accessible
     * Properties give it the JavaScript type, its name matched in any letter
     * case. Where neither names it, any non-empty Property of browserderived
     * counts, which can only refuse to cache. A Property the accessible
     * Properties give another type, and which the list does not name, is not
     * JavaScript, so it does not stop caching.
     * @param browserDerived the browserderived element of the response
     * @param json the whole response, for its javascriptProperties list
     * @return true where a JavaScript Property holds a value
     */
    private static boolean holdsJavaScriptValue(JSONObject browserDerived,
            JSONObject json, Map<String, String> accessible) {
        Set<String> listed = javaScriptPropertyNames(json);
        for (String name : browserDerived.keySet()) {
            if (hasValue(browserDerived.opt(name)) == false) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            String type = accessible.get(lower);
            boolean knownOtherType = type != null &&
                "JavaScript".equalsIgnoreCase(type) == false;
            if (listed.contains(lower) || knownOtherType == false) {
                return true;
            }
        }
        return false;
    }

    /**
     * The browserderived Property names the response's javascriptProperties
     * list names, each lower case. An entry is {@code browserderived.<name>},
     * the element matched in any letter case.
     * @param json the response
     * @return the names, lower case
     */
    private static Set<String> javaScriptPropertyNames(JSONObject json) {
        Set<String> names = new HashSet<String>();
        Object list = json.opt(JAVASCRIPT_PROPERTIES);
        if (list instanceof JSONArray) {
            JSONArray array = (JSONArray) list;
            for (int i = 0; i < array.length(); i++) {
                Object entry = array.opt(i);
                if (entry instanceof String) {
                    String text = (String) entry;
                    int dot = text.indexOf('.');
                    if (dot > 0 && text.substring(0, dot)
                            .equalsIgnoreCase(BROWSER_DERIVED)) {
                        names.add(text.substring(dot + 1)
                            .toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return names;
    }

    /**
     * The type of each browserderived Property the accessible Properties
     * give, by the Property's lower case name. Empty where the accessible
     * Properties are not known yet or name no browserderived element.
     * @return the types by lower case name
     */
    private Map<String, String> browserDerivedPropertyTypes() {
        Map<String, String> types = new HashMap<String, String>();
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            getPublicProperties();
        if (products != null) {
            for (Map.Entry<String,
                    AccessiblePropertyMetaData.ProductMetaData> product
                    : products.entrySet()) {
                if (product.getKey().equalsIgnoreCase(BROWSER_DERIVED) &&
                        product.getValue() != null &&
                        product.getValue().properties != null) {
                    for (AccessiblePropertyMetaData.PropertyMetaData property
                            : product.getValue().properties) {
                        if (property.name != null && property.type != null) {
                            types.put(property.name.toLowerCase(Locale.ROOT),
                                property.type);
                        }
                    }
                }
            }
        }
        return types;
    }

    /**
     * Whether a response value is present and not an empty or blank string.
     * @param value the value
     * @return true where it holds something
     */
    private static boolean hasValue(Object value) {
        if (value == null || JSONObject.NULL.equals(value)) {
            return false;
        }
        if (value instanceof String) {
            return ((String) value).trim().isEmpty() == false;
        }
        return true;
    }

    /** Whether the value is a string that is not blank. */
    private static boolean isText(Object value) {
        return value instanceof String &&
            ((String) value).trim().isEmpty() == false;
    }

    /**
     * Whether the value is HumanConfidence text other than High, Medium or
     * Low, compared as it is, so text with spaces around a level is sealed.
     */
    private static boolean isSealed(Object value) {
        if (isText(value) == false) {
            return false;
        }
        String text = (String) value;
        for (String unsealed : UNSEALED_HUMAN_CONFIDENCE) {
            if (unsealed.equalsIgnoreCase(text)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void processEngine(FlowData data, CloudRequestData aspectData) throws IOException {
        CloudRequestDataInternal request = aspectData;
        request.setProcessStarted(true);
        try {
            completeDiscovery();
        } catch (HeldBackException e) {
            request.setHeldBack();
            throw e;
        }

        Map<String, Object> evidence = requestEvidence(data);

        // A sealed Human Confidence result is redeemed only with the License
        // Key and the transaction kept for the page it came from. Otherwise
        // neither the sealed result nor any transaction is sent, and the
        // Human Confidence element gives Medium.
        String transaction = null;
        String page = evidenceValue(evidence, HUMAN_CONFIDENCE_PAGE_EVIDENCE);
        String kept = humanConfidencePages.peek(page);
        // From all the Evidence, and before the transaction is taken.
        final HiddenText hidden = hiddenFor(data);
        if (holdsSealedResult(evidence) && hasLicenseKey() && kept != null) {
            // Set before it is taken, for the text of a log entry.
            request.setTransaction(kept);
            transaction = humanConfidencePages.take(page);
            if (transaction != null) {
                request.setRedeeming();
            }
        }

        // The answer keeps its Properties as they came. The reason one has no
        // value has the same values left out as a log entry of this request.
        final HiddenText hiddenInAnswer =
            licenseKeyHidden.withValuesOf(hidden);

        byte[] content = getContent(
            evidence, data.getEvidenceKeyFilter(), transaction, hidden);
        HttpURLConnection connection = open(endPoint.trim());

        Map<String, String> headers = new HashMap<>();
        setCommonHeaders(headers);
        headers.put("Content-Type", "application/x-www-form-urlencoded");
        headers.put("Content-Length", Integer.toString(content.length));

        // The request is built from the Flow Data above. The task holds only
        // the request, and readers of the JSON response wait for it.
        request.setJsonResponseTask(
            CompletableFuture.supplyAsync(
                () -> send(
                    connection, headers, content, hidden, hiddenInAnswer),
                requests));
    }

    /**
     * The values to hide on this request, as well as the License Key, being
     * the value of each Evidence named humanconfidence, transaction, or
     * challenge, under any prefix and in any letter case. A value that can't
     * be read as text is skipped.
     */
    private static List<String> valuesToHideIn(Map<?, ?> evidence) {
        List<String> values = new ArrayList<>();
        for (Map.Entry<?, ?> entry : evidence.entrySet()) {
            if (entry.getKey() instanceof String &&
                HIDDEN_FIELDS.contains(keySuffix((String) entry.getKey())
                    .toLowerCase(Locale.ROOT))) {
                values.add(textOf(entry.getValue()));
            }
        }
        return values;
    }

    /** An Evidence value as text, or null where it can't be read as text. */
    private static String textOf(Object value) {
        try {
            return value == null ? null : value.toString();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * The value of an Evidence key, found without regard to case.
     * @return the value, or null where there is none, it is empty, or it
     * can't be read as text
     */
    private static String evidenceValue(
        Map<?, ?> evidence,
        String key) {
        for (Map.Entry<?, ?> entry : evidence.entrySet()) {
            if (entry.getKey() instanceof String &&
                key.equalsIgnoreCase((String) entry.getKey()) &&
                entry.getValue() != null) {
                String value = textOf(entry.getValue());
                return value == null || value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    /**
     * As {@link #carriesSealedResult(FlowData)}, for the Evidence a request
     * is built from.
     */
    private static boolean holdsSealedResult(Map<String, Object> evidence) {
        return SealedHumanConfidence.isSealedResult(
            evidenceValue(evidence, SEALED_HUMAN_CONFIDENCE_EVIDENCE));
    }

    /**
     * Send a built request and check its response, as the task behind the
     * JSON response. Never reads the Flow Data. An error of the caller's
     * own HTTP client is passed on as it is.
     */
    private String send(
        HttpURLConnection connection,
        Map<String, String> headers,
        byte[] content,
        HiddenText hidden,
        HiddenText hiddenInAnswer) {
        try {
            String response = httpClient.postData(connection, headers, content);
            validateResponse(response, connection, true, hidden);
            reportPropertiesNotCovered(response);
            // The response is kept with the License Key hidden, and with the
            // request's other values hidden in its reasons.
            return hiddenInAnswer.hideInJson(response);
        } catch (Throwable e) {
            throw new RequestFailure(message(e, hidden), e);
        }
    }

    /**
     * Compare the properties asked for with the ones the answer carries, and
     * warn once about any left out. The service leaves out a requested
     * property it does not answer without naming it, and lower-cases the
     * names it answers with. A property that is present but null counts as
     * answered, as it carries a null reason beside it. The request is never
     * failed, because the properties that did come back are usable. With no
     * license key, a property the resource key does not carry is answered
     * as null, so a name left out is not a property, and the message says
     * so.
     */
    private void reportPropertiesNotCovered(String response) {
        if (requestedProperties.isEmpty() ||
            requestedPropertiesChecked.compareAndSet(false, true) == false) {
            return;
        }
        JSONObject answer;
        try {
            answer = new JSONObject(response);
        } catch (JSONException e) {
            return;
        }
        List<String> notCovered = new ArrayList<>();
        for (String name : requestedProperties) {
            String[] parts = name.split(
                Pattern.quote(Constants.EVIDENCE_SEPERATOR), 2);
            if (parts.length < 2 || hasKeyIgnoringCase(
                    answer.optJSONObject(keyIgnoringCase(answer, parts[0])),
                    parts[1]) == false) {
                notCovered.add(name);
            }
        }
        if (notCovered.isEmpty() == false) {
            logger.warn(String.format(
                hasLicenseKey() ? PropertiesNotCovered :
                    RequestedNamesNotProperties,
                stringJoin(notCovered, ", ")));
        }
    }

    private static String keyIgnoringCase(JSONObject object, String name) {
        for (String key : object.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return key;
            }
        }
        return name;
    }

    private static boolean hasKeyIgnoringCase(JSONObject object, String name) {
        return object != null &&
            object.has(keyIgnoringCase(object, name));
    }

    /**
     * Generate the Content to send in the POST request. The evidence keys
     * e.g. 'query.' and 'header.' have an order of precedence. These are
     * added to the evidence in reverse order, if there is conflict then
     * the queryData value is overwritten.
     * 'query.' evidence should take precedence over all other evidence.
     * If there are evidence keys other than 'query.' that conflict then
     * this is unexpected so a warning will be logged.
     * <p>
     * A request that carries a sealed Human Confidence result sends it only
     * with the transaction kept for its page. Otherwise it sends neither.
     * @param evidence the Evidence the request is built from
     * @param accepted the Evidence key filter of the Pipeline
     * @param transaction the transaction kept for the page, or null
     * @param hidden hides the values
     * @return form content for a POST request
     * @throws UnsupportedEncodingException
     */
    private byte[] getContent(
        Map<String, Object> evidence,
        EvidenceKeyFilter accepted,
        String transaction,
        HiddenText hidden) throws UnsupportedEncodingException {

        boolean sealed = holdsSealedResult(evidence);
        Map<String, Object> formData = getFormData(evidence, accepted, hidden);
        if (sealed) {
            if (transaction == null) {
                formData.remove(keySuffix(SEALED_HUMAN_CONFIDENCE_EVIDENCE));
            } else {
                formData.put(TRANSACTION_FIELD, transaction);
            }
        }
        List<String> formItems = new ArrayList<>();

        formItems.addAll(credentialItems());
        // A request that carries a sealed result always names values, even
        // with no configured Requested Properties.
        List<String> values = valuesFor(sealed);
        if (values.isEmpty() == false) {
            formItems.add("values=" + URLEncoder.encode(
                stringJoin(values, ","), "UTF-8"));
        }

        // The name is encoded as well as the value, so a name holding '&'
        // or '=' cannot add a field of its own, such as a second license.
        List<String> formKeys = Arrays.asList(formData.keySet().toArray(new String[0]));
        Collections.sort(formKeys, Collections.reverseOrder());
        for (String key : formKeys) {
            formItems.add(URLEncoder.encode(key, "UTF-8") + "=" +
                URLEncoder.encode(formData.get(key).toString(), "UTF-8"));
        }

        String string = stringJoin(formItems, "&");

        return string.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The Properties the request names. On a request that carries a sealed
     * result, each of {@link #HUMAN_CONFIDENCE_PROPERTIES} is added where
     * the configured list does not hold it. With no configured Requested
     * Properties, every Property the keys give is named as well, so the
     * answer holds what it holds on any other request. The report of
     * Properties the answer left out reads the configured list alone.
     */
    private List<String> valuesFor(boolean sealed) {
        if (sealed == false) {
            return requestedProperties;
        }
        List<String> values = new ArrayList<>(
            requestedProperties.isEmpty() ?
                everyPublicProperty() : requestedProperties);
        for (String added : HUMAN_CONFIDENCE_PROPERTIES) {
            boolean named = false;
            for (String name : values) {
                named |= added.equalsIgnoreCase(name);
            }
            if (named == false) {
                values.add(added);
            }
        }
        return values;
    }

    /**
     * Every Property the keys give, each as its product's name, a dot and
     * the Property's name, or none where the Properties are not known.
     */
    private List<String> everyPublicProperty() {
        List<String> names = new ArrayList<>();
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            publicProperties;
        if (products == null) {
            return names;
        }
        for (Map.Entry<String, AccessiblePropertyMetaData.ProductMetaData>
            product : products.entrySet()) {
            if (product.getValue() == null ||
                product.getValue().properties == null) {
                continue;
            }
            for (AccessiblePropertyMetaData.PropertyMetaData property :
                product.getValue().properties) {
                names.add(product.getKey() + "." + property.name);
            }
        }
        return names;
    }

    private boolean hasResourceKey() {
        return resourceKey != null && resourceKey.isEmpty() == false;
    }

    /**
     * @return true where the engine was given a License Key
     */
    boolean hasLicenseKey() {
        return licenseKey != null && licenseKey.isEmpty() == false;
    }

    /**
     * Whether a transaction is kept, and not yet used, for the page the
     * request came from. The transaction stays kept.
     * @param data the Flow Data of the request
     * @return true where a transaction is kept for the request's page id
     */
    boolean keepsTransactionFor(FlowData data) {
        return humanConfidencePages.holds(evidenceValue(
            data.getEvidence().asKeyMap(), HUMAN_CONFIDENCE_PAGE_EVIDENCE));
    }

    /** The resource and license keys that are set, as form items. */
    private List<String> credentialItems() throws UnsupportedEncodingException {
        List<String> items = new ArrayList<>();
        if (hasResourceKey()) {
            items.add("resource=" + URLEncoder.encode(resourceKey, "UTF-8"));
        }
        if (hasLicenseKey()) {
            items.add("license=" + URLEncoder.encode(licenseKey, "UTF-8"));
        }
        return items;
    }

    /**
     * The Evidence to send, keyed by the name the cloud service expects.
     * Only Evidence that {@link #isSent(String, EvidenceKeyFilter)} allows
     * is included. Keys ignore letter case, so one name under two
     * prefixes is one field, sent with the name and value of the key that
     * wins by the precedence in evidence.md, being query, header, cookie,
     * server, fiftyone and location, then any other prefix alphabetically.
     * Evidence with no prefix ranks with the other prefixes, unless the
     * whole key is query, header or cookie, as {@link #keyPrefix(String)}
     * gives the whole key as its prefix.
     * @param flowData the FlowData
     * @return the form fields to send
     */
    Map<String, Object> getFormData(FlowData flowData) {
        return getFormData(
            requestEvidence(flowData),
            flowData.getEvidenceKeyFilter(),
            licenseKeyHidden);
    }

    /**
     * As {@link #getFormData(FlowData)}, with a conflict warning that holds
     * none of the values given.
     * @param requestEvidence the Evidence the request is built from
     * @param accepted the Evidence key filter of the Pipeline
     * @param hidden hides the values
     * @return the form fields to send
     */
    private Map<String, Object> getFormData(
        Map<String, Object> requestEvidence,
        EvidenceKeyFilter accepted,
        HiddenText hidden) {
        // Where any Evidence is named humanconfidence, Evidence named
        // transaction or challenge is left out, so the call holds no
        // transaction taken from the request. Only a sealed result in
        // query.humanconfidence is sent. One under a header, a cookie or
        // any other key is not.
        boolean sealed = holdsHumanConfidence(requestEvidence);
        boolean sealedInQuery = holdsSealedResult(requestEvidence);
        Map<String, Object> evidence = new HashMap<>();
        for (Map.Entry<String, Object> entry : requestEvidence.entrySet()) {
            String key = entry.getKey();
            if (isSent(key, accepted) &&
                (sealed == false || TRANSACTION_FIELDS.contains(
                    keySuffix(key).toLowerCase(Locale.ROOT)) == false) &&
                (isHumanConfidence(key) == false || (sealedInQuery &&
                    SEALED_HUMAN_CONFIDENCE_EVIDENCE.equalsIgnoreCase(key)))) {
                evidence.put(
                    key,
                    PassedOnEvidence.valueOf(key, entry.getValue()));
            }
        }
        Map<String, Object> formData =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        // Add the other evidence lowest precedence first, being other
        // prefixes in reverse alphabetical order, then location, fiftyone
        // and server.
        addFormData(formData, evidence,
            getSelectedEvidence(evidence, "other"), hidden);
        // Add cookie evidence.
        addFormData(formData, evidence,
            getSelectedEvidence(evidence, "cookie"), hidden);
        // Add header evidence.
        addFormData(formData, evidence,
            getSelectedEvidence(evidence, "header"), hidden);
        // Add query evidence.
        addFormData(formData, evidence,
            getSelectedEvidence(evidence, "query"), hidden);

        return formData;
    }

    /**
     * Whether Evidence is sent to the cloud service. Keys the service does
     * not list as accepted and keys with no prefix are sent, apart from the
     * web request, a key whose {@link #keySuffix(String)} is
     * {@link #HUMAN_CONFIDENCE_PAGE_FIELD} or in {@link #ENGINE_FIELDS},
     * {@link #REQUEST_METHOD_HEADER}, a key in {@link #CONNECTION_KEYS} that
     * the service does not list, and a key that usage sharing never shares, as
     * {@link #isShareable(String, EvidenceKeyFilter)} decides, compared
     * without regard to case.
     * @param key the Evidence key
     * @param accepted the Evidence key filter of the Pipeline
     * @return true if the Evidence is sent
     */
    private boolean isSent(String key, EvidenceKeyFilter accepted) {
        return isNeverSent(key) == false &&
            (CONNECTION_KEYS.contains(key.toLowerCase(Locale.ROOT)) == false ||
                evidenceKeyFilter.include(key)) &&
            isShareable(key, accepted);
    }

    /**
     * Whether Evidence under the key is never sent to the cloud service.
     * @param key the Evidence key
     * @return true if the Evidence is never sent
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/cloud-request-engine.md#processing">Specification</a>
     */
    static boolean isNeverSent(String key) {
        if (HTTP_REQUEST_KEY.equalsIgnoreCase(key) ||
            REQUEST_METHOD_HEADER.equalsIgnoreCase(key) ||
            PassedOnEvidence.isNeverPassedOn(key) ||
            PassedOnEvidence.isCredentials(key)) {
            return true;
        }
        String name = keySuffix(key).toLowerCase(Locale.ROOT);
        if (HUMAN_CONFIDENCE_PAGE_FIELD.equals(name) ||
            ENGINE_FIELDS.contains(name) ||
            (isHumanConfidence(key) &&
                SEALED_HUMAN_CONFIDENCE_EVIDENCE.equalsIgnoreCase(key) ==
                    false)) {
            return true;
        }
        String lowerKey = key.toLowerCase(Locale.ROOT);
        for (String neverShared : NEVER_SHARED_KEYS) {
            if (matchesKey(lowerKey, neverShared)) {
                return true;
            }
        }
        return lowerKey.startsWith(Constants.EVIDENCE_COOKIE_PREFIX +
                Constants.EVIDENCE_SEPERATOR) &&
            CloudEvidenceKeyFilter.isBrowserAnswer(key) == false;
    }

    /**
     * Whether usage sharing can share the Evidence, by the rules that hold
     * whatever its configuration. See the Shared Evidence section of the
     * usage sharing element specification.
     * @param key the Evidence key
     * @param accepted the Evidence key filter of the Pipeline
     * @return true if usage sharing can share the Evidence
     */
    private static boolean isShareable(
        String key,
        EvidenceKeyFilter accepted) {
        String lowerKey = key.toLowerCase(Locale.ROOT);
        for (String acceptedOnly : ACCEPTED_ONLY_KEYS) {
            if (matchesKey(lowerKey, acceptedOnly) &&
                accepted.include(key) == false) {
                return false;
            }
        }
        return lowerKey.startsWith(Constants.EVIDENCE_QUERY_PREFIX +
                Constants.EVIDENCE_SEPERATOR) == false ||
            CloudEvidenceKeyFilter.isBrowserAnswer(key) ||
            accepted.include(key);
    }

    /**
     * Whether a lower case Evidence key is the name given, as the whole key
     * or after a '.'.
     * @param lowerKey the Evidence key in lower case
     * @param name the name in lower case
     * @return true if the key is the name
     */
    private static boolean matchesKey(String lowerKey, String name) {
        return lowerKey.equals(name) ||
            lowerKey.endsWith(Constants.EVIDENCE_SEPERATOR + name);
    }

    /**
     * The prefix of an Evidence key, being the part before its first
     * separator, or the whole key where it has none.
     * @param key the Evidence key
     * @return the prefix
     */
    private static String keyPrefix(String key) {
        int separator = key.indexOf(Constants.EVIDENCE_SEPERATOR);
        return separator >= 0 ? key.substring(0, separator) : key;
    }

    /**
     * The name an Evidence key is sent under, being the part after its
     * first separator, or the whole key where it has none. The name can
     * hold a dot itself, as id.usage does in query.id.usage.
     * @param key the Evidence key
     * @return the name to send
     */
    private static String keySuffix(String key) {
        int separator = key.indexOf(Constants.EVIDENCE_SEPERATOR);
        return separator >= 0 ?
            key.substring(separator + Constants.EVIDENCE_SEPERATOR.length()) :
            key;
    }

    /**
     * Add form data to the evidence.
     * @param formData the destination map to add the data to
     * @param allEvidence all the Evidence being sent. This is used to
     *                    report which evidence keys are conflicting
     * @param evidence evidence to add to the form data
     * @param hidden hides the values in the conflict warning, which has the
     *               keys and no value of its own
     */
    private void addFormData(
        Map<String, Object> formData,
        Map<String, Object> allEvidence,
        Map<String, Object> evidence,
        HiddenText hidden) {

        // Lowest precedence first, so a later key replaces an earlier one.
        List<String> evidenceKeys = new ArrayList<>(evidence.keySet());
        evidenceKeys.sort(KEY_PRECEDENCE.reversed());

        for (String evidenceKey : evidenceKeys) {
            String prefix = keyPrefix(evidenceKey);
            String suffix = keySuffix(evidenceKey);

            // Check and add the evidence to the query parameters.
            if (formData.containsKey(suffix) == false) {
                formData.put(suffix, evidence.get(evidenceKey));
            }
            else {
                // If the queryParameter exists already.
                // Get the conflicting evidence keys and then log a warning
                // that names them, if the evidence prefix is not query. Otherwise a
                // warning is not needed as query evidence is expected
                // to overwrite any existing evidence with the same suffix.
                if (prefix.equalsIgnoreCase("query") == false) {
                    List<String> conflicts = new ArrayList<>();
                    for (String key : allEvidence.keySet()) {
                        if (key.equals(evidenceKey) == false &&
                            key.toLowerCase(Locale.ROOT).contains(
                                suffix.toLowerCase(Locale.ROOT))) {
                            conflicts.add(key);
                        }
                    }
                    Collections.sort(conflicts);

                    String warningMessage = String.format(
                            fiftyone.pipeline.cloudrequestengine.Constants.Messages.EvidenceConflict,
                            evidenceKey,
                            stringJoin(conflicts, "', '"));
                    logger.warn(hidden.hide(warningMessage));
                }
                // Replace the existing field, name and value, so the name
                // sent is the winning key's.
                formData.remove(suffix);
                formData.put(suffix, evidence.get(evidenceKey));
            }
        }
    }

    /**
     * The precedence of a prefix, being its place in
     * {@link #PREFIX_PRECEDENCE}, or after them all for any other prefix.
     * @param prefix the prefix
     * @return the rank, where a lower rank wins
     */
    private static int prefixRank(String prefix) {
        for (int i = 0; i < PREFIX_PRECEDENCE.length; i++) {
            if (PREFIX_PRECEDENCE[i].equalsIgnoreCase(prefix)) {
                return i;
            }
        }
        return PREFIX_PRECEDENCE.length;
    }

    /**
     * Get evidence with specified prefix.
     * @param evidence the Evidence being sent
     * @param type required evidence key prefix
     * @return evidence with the required key prefix
     */
    Map<String, Object> getSelectedEvidence(Map<String, Object> evidence, String type) {
        Map<String, Object> selectedEvidence = new HashMap<>();

        if (type.equals("other")) {
            for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                if (hasKeyPrefix(entry.getKey(), "query") == false &&
                    hasKeyPrefix(entry.getKey(), "header") == false &&
                    hasKeyPrefix(entry.getKey(), "cookie") == false ) {
                    selectedEvidence.put(entry.getKey(), entry.getValue());
                }
            }
        }
        else {
            for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                if (hasKeyPrefix(entry.getKey(), type)) {
                    selectedEvidence.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return selectedEvidence;
    }

    /**
     * Check that an Evidence key has the given prefix, being the part
     * before its first separator, or the whole key where it has none,
     * compared without regard to case.
     * @param itemKey key to check
     * @param prefix the prefix to check for
     * @return true if the key has the prefix
     */
    private boolean hasKeyPrefix(String itemKey, String prefix) {
        return keyPrefix(itemKey).equalsIgnoreCase(prefix);
    }

    @Override
    protected void unmanagedResourcesCleanup() {
        // Wait for the requests already started, which the connection
        // timeouts bound, so none outlives the engine and every reader
        // still gets its response.
        requests.shutdown();
        try {
            requests.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void setCommonHeaders(Map<String, String> headers) {
        if(cloudRequestOrigin != null &&
            cloudRequestOrigin.length() > 0) {
            headers.put(fiftyone.pipeline.cloudrequestengine.Constants.OriginHeaderName, cloudRequestOrigin);
        }
    }

    /**
     * Convert a string into a {@link URL} instance.
     * <p>
     * Replaces the deprecated {@code new URL(String)} constructor with
     * {@link URI#toURL()}, translating the checked {@link URISyntaxException}
     * into a {@link MalformedURLException} so that callers continue to see the
     * same {@link java.io.IOException} as they did previously.
     * @param spec the string to parse as a URL
     * @return the parsed {@link URL}
     * @throws MalformedURLException if the string is not a valid URL
     */
    private static URL toUrl(String spec) throws MalformedURLException {
        try {
            return new URI(spec).toURL();
        } catch (URISyntaxException e) {
            MalformedURLException ex = new MalformedURLException(e.getMessage());
            ex.initCause(e);
            throw ex;
        }
    }

    /**
     * Open a connection to the cloud service with the configured timeout.
     * The connection never follows a redirect, and
     * {@link #validateResponse} treats a redirect as a failure. See the
     * Cloud Request Engine specification, "HTTP requests".
     * @param url the endpoint
     * @return the connection
     */
    private HttpURLConnection open(String url) throws IOException {
        HttpURLConnection connection = httpClient.connect(toUrl(url));
        connection.setInstanceFollowRedirects(false);
        setTimeouts(connection);
        return connection;
    }

    /**
     * Apply the configured timeout to a request.
     */
    private void setTimeouts(HttpURLConnection connection) {
        if (timeoutMillis != null) {
            connection.setConnectTimeout(timeoutMillis);
            connection.setReadTimeout(timeoutMillis);
        }
    }

    /** The URL with no query and no fragment. */
    private static String withoutQuery(URL url) {
        String path = url.getPath();
        return url.getProtocol() + "://" + url.getAuthority() +
            (path == null ? "" : path);
    }

    /** A call of the caller's own HTTP client. */
    private interface ClientCall<T> {
        T make() throws IOException;
    }

    /** A set that finds an error by being the same object. */
    private static Set<Throwable> newClientErrors() {
        return Collections.synchronizedSet(
            Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /**
     * Make a call of the caller's own HTTP client.
     * @param errors is given an unchecked error the client threw
     * @param call the call
     * @return what the client answered
     */
    private static <T> T fromClient(
        Set<Throwable> errors,
        ClientCall<T> call) throws IOException {
        try {
            return call.make();
        } catch (RuntimeException e) {
            errors.add(e);
            throw e;
        }
    }

    private void fetchPublicProperties(Set<Throwable> fromClient) throws CloudRequestException, AggregateException, PropertyNotLoadedException {
        try {
            String jsonResult;

            Map<String, String> headers = new HashMap<>();
            setCommonHeaders(headers);

            if (hasLicenseKey()) {
                // The credentials go in the body, not the URL, so a license
                // key stays out of request logs.
                byte[] content = stringJoin(credentialItems(), "&")
                    .getBytes(StandardCharsets.UTF_8);
                headers.put(
                    "Content-Type", "application/x-www-form-urlencoded");
                headers.put("Content-Length", Integer.toString(content.length));
                HttpURLConnection connection = fromClient(
                    fromClient, () -> open(propertiesEndpoint.trim()));
                jsonResult = fromClient(
                    fromClient,
                    () -> httpClient.postData(connection, headers, content));
                validateResponse(jsonResult, connection);
            } else {
                HttpURLConnection connection = fromClient(
                    fromClient,
                    () -> open(propertiesEndpoint.trim() +
                        "?Resource=" + resourceKey));
                jsonResult = fromClient(
                    fromClient,
                    () -> httpClient.getResponseString(connection, headers));
                validateResponse(jsonResult, connection);
            }

            if (jsonResult.isEmpty() == false) {
                setPublicProperties(
                    licenseKeyHidden.hideInJson(jsonResult));
            } else {
                throw new RuntimeException("Failed to retrieve available properties " +
                        "from cloud service at " + propertiesEndpoint + ".");
            }
        } catch (IOException e) {
            throw notLoaded(e);
        }
    }

    /**
     * The error for a discovery request that could not be made. It holds the
     * failure as it is, and its own message has the License Key hidden.
     * @param failure the failure
     * @return the error
     */
    private PropertyNotLoadedException notLoaded(IOException failure) {
        return new PropertyNotLoadedException(described(failure), failure);
    }

    /**
     * Read the answer to the accessibleproperties request.
     * @param json the answer
     */
    private void setPublicProperties(String json) {
        AccessiblePropertyMetaData.LicencedProducts accessiblePropertyData =
                new AccessiblePropertyMetaData.LicencedProducts(
                        new JSONObject(json).getJSONObject("Products"));
        accessibleProperties = json;
        publicProperties = accessiblePropertyData.products;
    }

    private void fetchEvidenceKeys(Set<Throwable> fromClient) throws CloudRequestException, AggregateException, PropertyNotLoadedException {
        try {
            String jsonResult;

            Map<String, String> headers = new HashMap<>();
            setCommonHeaders(headers);

            HttpURLConnection connection = fromClient(
                fromClient, () -> open(evidenceKeysEndpoint.trim()));
            jsonResult = fromClient(
                fromClient,
                () -> httpClient.getResponseString(connection, headers));
            validateResponse(jsonResult, connection, false);
            jsonResult = licenseKeyHidden.hideInJson(jsonResult);

            if (jsonResult != null && jsonResult.isEmpty() == false) {
                JSONArray jsonArray = new JSONArray(jsonResult);
                List<String> keys = new ArrayList<>();
                for (int i = 0; i < jsonArray.length(); i++) {
                    keys.add(jsonArray.get(i).toString());
                }
                evidenceKeyFilter.setKeys(keys);
            }
        } catch (IOException e) {
            throw notLoaded(e);
        }
    }

    /**
     * Validate the JSON response from the cloud service.
     * @param jsonResult the JSON content that is returned from the cloud
     * @param connection a HttpURLConnection
     */
    private void validateResponse(String jsonResult, HttpURLConnection connection)
        throws IOException, CloudRequestException, AggregateException {
        validateResponse(jsonResult, connection, true);
    }
    
    /**
     * Validate the JSON response from the cloud service.
     * @param jsonResult the JSON content that is returned from the cloud
     * @param connection connection used when making the request
     * @param checkForErrorMessages Set to false if the response will 
     * never contain error message text.
     */
    private void validateResponse(String jsonResult, 
        HttpURLConnection connection,
        boolean checkForErrorMessages) 
        throws IOException, CloudRequestException, AggregateException {
        validateResponse(
            jsonResult, connection, checkForErrorMessages, licenseKeyHidden);
    }

    /**
     * Validate the JSON response from the cloud service.
     * @param jsonResult the JSON content that is returned from the cloud
     * @param connection connection used when making the request
     * @param checkForErrorMessages Set to false if the response will
     * never contain error message text.
     * @param hidden hides the values
     */
    private void validateResponse(String jsonResult,
        HttpURLConnection connection,
        boolean checkForErrorMessages,
        HiddenText hidden)
        throws IOException, CloudRequestException, AggregateException {

        int code = connection.getResponseCode();
        boolean hasData = jsonResult != null && jsonResult.isEmpty() == false;
        List<String> messages = new ArrayList<>();

        // A redirect is a failure, whatever the answer holds. The message
        // names the endpoint without its query, and no key.
        if (code / 100 == 3) {
            throw new CloudRequestException(
                hidden.and(Collections.singleton(resourceKey)).hide(
                    String.format(MessageRedirectReturned,
                        withoutQuery(connection.getURL()), code)),
                code,
                hidden.hide(connection.getHeaderFields()));
        }

        if (hasData && checkForErrorMessages) {
            JSONObject jObj;
            try {
                jObj = new JSONObject(jsonResult);
            } catch (JSONException e) {
                // The status says whether the failure is definitive, so it
                // is kept when the body cannot be read.
                Map<String, List<String>> shown =
                    hidden.hide(connection.getHeaderFields());
                CloudRequestException error = new CloudRequestException(
                    String.format(ExceptionResponseNotJson, code) +
                        retryAfterText(code, shown, hidden),
                    code,
                    shown);
                error.initCause(withHidden(e, hidden));
                throw error;
            }
            boolean hasErrors = jObj.keySet().contains("errors");
            hasData = hasErrors ?
                jObj.keySet().size() > 1 :
                jObj.keySet().size() > 0;
            if (hasErrors || jObj.has("warnings")) {
                // A message shows a number as the cloud wrote it.
                jObj = new JSONObject(
                    HiddenText.withNumbersAsText(jsonResult));
            }

            if (hasErrors) {
                JSONArray errors;
                try {
                    errors = jObj.getJSONArray("errors");
                } catch (JSONException e) {
                    throw withHidden(e, hidden);
                }
                messages.addAll(
                    errors.toList()
                        .stream()
                        .map(String::valueOf)
                        .collect(Collectors.toList()));
            }

            // Each warning is logged, whether or not the response also
            // holds errors.
            JSONArray warnings = jObj.optJSONArray("warnings");
            if (warnings != null) {
                for (Object warning : warnings.toList()) {
                    logger.warn(hidden.hide(String.valueOf(warning)));
                }
            }
        }

        // If there were no errors but there was also no other data
        // in the response then add an explanation to the list of
        // messages.
        // Messages name the endpoint requested, without its query, which
        // can carry the Resource Key.
        if (messages.size() == 0 && hasData == false) {
            String message = String.format(
                MessageNoDataInResponse,
                withoutQuery(connection.getURL()));
            messages.add(message);
        }
        // If there is no detailed error message, but we got a
        // non-success status code, then add a message to the list
        else if (messages.size() == 0 && code != 200)
        {
            String message = String.format(
                MessageErrorCodeReturned,
                withoutQuery(connection.getURL()),
                code,
                jsonResult);
            messages.add(message);
        }

        // The License Key and the other values are looked for together, in
        // the text as it came.
        messages.replaceAll(hidden::hide);

        Map<String, List<String>> headers = null;
        if (messages.size() > 0){
            headers = hidden.hide(connection.getHeaderFields());
        }
        final Map<String, List<String>> finalHeaders = headers;
        final String retryAfter =
            retryAfterText(code, headers, hidden);

        // If there are any errors returned from the cloud service
        // then throw an exception
        if (messages.size() > 1) {
            throw new AggregateException(
                ExceptionCloudErrorsMultiple,
                messages.stream()
                    .map(m -> new CloudRequestException(
                        m + retryAfter, code, finalHeaders))
                    .collect(Collectors.toList()));
        }
        else if (messages.size() == 1) {
            String message = String.format(
                ExceptionCloudError,
                messages.get(0)) + retryAfter;
            throw new CloudRequestException(message, code, finalHeaders);
        }
    }

    /**
     * The text that gives the Retry-After header of a 429 at the end of its
     * message.
     * @param code the status code of the answer
     * @param headers the headers of the answer, or null
     * @param hidden hides the same values as in the rest of the message
     * @return the text, or an empty string for another status or where there
     * is no such header, or its value is not up to 64 printable characters
     */
    private static String retryAfterText(
        int code,
        Map<String, List<String>> headers,
        HiddenText hidden) {
        if (code == HTTP_TOO_MANY_REQUESTS && headers != null) {
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                if (RETRY_AFTER.equalsIgnoreCase(header.getKey()) &&
                    header.getValue() != null &&
                    header.getValue().isEmpty() == false) {
                    String value = String.valueOf(header.getValue().get(0));
                    return value.matches("[ -~]{1,64}") ?
                        " (" + RETRY_AFTER + ": " + hidden.hide(value) + ")" :
                        "";
                }
            }
        }
        return "";
    }

    /**
     * The failure to read an answer, with the values hidden in its message.
     */
    private static JSONException withHidden(
        JSONException failure,
        HiddenText hidden) {
        String message = hidden.hide(failure.getMessage());
        if (Objects.equals(message, failure.getMessage())) {
            return failure;
        }
        JSONException shown = new JSONException(message);
        shown.setStackTrace(failure.getStackTrace());
        return shown;
    }
}
