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
import fiftyone.pipeline.agentsignature.data.AgentSignatureData;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.data.TryGetResult;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.ElementDataSharer;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.typed.TypedKey;
import fiftyone.pipeline.core.typed.TypedKeyDefault;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

import static fiftyone.pipeline.core.Constants.EVIDENCE_HTTPHEADER_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_QUERY_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SEPERATOR;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SERVER_PREFIX;

/**
 * Reads the three HTTP headers an automated agent sends when it signs its
 * request under the IETF Web Bot Auth protocol, checks the signature against
 * the public key the agent publishes, and reports what the signature proves.
 * <p>
 * A request with no signature reports the Absent status, which is the
 * normal case, because only a handful of agents sign today. An absent
 * signature is never evidence against a request.
 * <p>
 * A request that carries a Web Bot Auth signature, verified or not, also
 * has IsCrawler set to true in Device Detection's Element Data, so the
 * element is meant to be added to the Pipeline after Device Detection and
 * outside any parallel group. Build one with {@link AgentSignatureElementBuilder}.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md">Specification</a>
 */
public final class AgentSignatureElement
    extends FlowElementBase<IAgentSignatureData, ElementPropertyMetaData>
    implements ElementDataSharer {

    /**
     * The number of key ids, and of directories, remembered for the once
     * only warnings, after which no more are remembered or written. The
     * fetcher remembers as many addresses that could not be read.
     */
    static final int MAXIMUM_LOGGED_KEYS = 1000;

    /**
     * How long the key ids and the addresses warned of are remembered, from
     * the first for each kind of warning. They are then forgotten, so each
     * can have a warning again.
     */
    static final int WARNED_RESET_MINUTES = 60;

    /**
     * The number of signatures carrying the Web Bot Auth tag that one
     * request checks. The protocol draft's reverse proxy case sends two, so
     * three leaves room for a longer chain. All of them share the request's
     * one wait budget.
     */
    private static final int MAXIMUM_SIGNATURES_CHECKED = 3;

    private static final TypedKey<IAgentSignatureData> DATA_KEY =
        new TypedKeyDefault<>(
            Constants.DEFAULT_ELEMENT_DATA_KEY, IAgentSignatureData.class);

    private static final TypedKey<ElementData> DEVICE_KEY =
        new TypedKeyDefault<>(
            Constants.DEVICE_ELEMENT_DATA_KEY, ElementData.class);

    private static final List<String> SHARED_KEYS =
        Collections.singletonList(Constants.DEVICE_ELEMENT_DATA_KEY);

    // The keys of the two signature headers under each prefix, built once
    // because they are read whether or not a request carries a signature.
    private static final String HEADER_SIGNATURE_KEY =
        Constants.EVIDENCE_SIGNATURE_KEY;
    private static final String HEADER_SIGNATURE_INPUT_KEY =
        Constants.EVIDENCE_SIGNATURE_INPUT_KEY;
    private static final String QUERY_SIGNATURE_KEY =
        EVIDENCE_QUERY_PREFIX + EVIDENCE_SEPERATOR +
        Constants.EVIDENCE_SIGNATURE_NAME;
    private static final String QUERY_SIGNATURE_INPUT_KEY =
        EVIDENCE_QUERY_PREFIX + EVIDENCE_SEPERATOR +
        Constants.EVIDENCE_SIGNATURE_INPUT_NAME;

    // The values a request with no signature is answered with, made once.
    private static final AspectPropertyValue<String> STATUS_ABSENT =
        FixedValue.of(Constants.STATUS_ABSENT);
    private static final AspectPropertyValue<String> REASON_NO_SIGNATURE =
        FixedValue.of(Constants.REASON_NO_SIGNATURE);
    private static final AspectPropertyValue<String> ABSENT_TEXT =
        FixedValue.none(Messages.NO_VALUE_DETAIL_ABSENT);
    private static final AspectPropertyValue<OffsetDateTime> ABSENT_TIME =
        FixedValue.none(Messages.NO_VALUE_DETAIL_ABSENT);
    private static final AspectPropertyValue<String> PURPOSE_NOT_READ =
        FixedValue.none(Messages.NO_VALUE_PURPOSE_NOT_READ);
    private static final AspectPropertyValue<String> PURPOSE_NOT_STATED =
        FixedValue.none(Messages.NO_VALUE_PURPOSE_NOT_STATED);
    private static final AspectPropertyValue<String> NO_CARD =
        FixedValue.none(Messages.NO_VALUE_NO_CARD);

    /**
     * How long after the end of a fetch the read of the registries waits for
     * the HTTP client to return from it. A client that stops by itself
     * returns at about the same moment.
     */
    private static final long GRACE_MILLIS = 1000;

    /**
     * The most host name lookups that the read of the registries leaves
     * running. One can't be stopped, so the read goes on past it.
     */
    private static final int MAXIMUM_REGISTRY_LOOKUPS = 4;

    /** Why the read of the registries ends where a fetch has not ended. */
    private static final String STILL_RUNNING =
        "an earlier fetch was still running";

    /** Why the read of the registries ends where host names are looked up. */
    private static final String LOOKUPS_RUNNING =
        "earlier host name lookups were still running";

    private final EvidenceKeyFilter evidenceKeyFilter;
    private final List<ElementPropertyMetaData> properties;
    private final boolean trustForwardedEvidence;
    private final boolean allowLegacySignatureAgent;
    private final boolean allowInlineDirectory;
    private final long waitBudgetMillis;
    private final long fetchTimeoutMillis;

    /** The fetch timeout of a registry or of a card it lists. */
    private final ToLongFunction<String> fetchTimeoutOf;
    private final long registryReadLimitMillis;
    private final long clockSkewMillis;
    private final long maxLifetimeMillis;
    private final String reachabilityCheckUrl;
    private final Supplier<Instant> clock;
    private final List<String> registries;
    private final ThreadPoolExecutor executor;
    private final ThreadPoolExecutor resolver;
    private final ThreadPoolExecutor clientThreads;
    /** Reads the registries, so the read takes no thread of a fetch. */
    private final ThreadPoolExecutor registryReader;
    /** Looks up the host names of the registries and their cards. */
    private final ThreadPoolExecutor registryLookups;
    private final ClientRequests registryRequests;
    private final ScheduledThreadPoolExecutor timer;
    private final DirectoryFetcher fetcher;
    /**
     * Reads the registries and their cards, and remembers the cards it
     * warned of apart from the addresses that requests name.
     */
    private final DirectoryFetcher registryFetcher;
    private final DirectoryCache cache;
    private final WarnedKeys sharedSecretKeysLogged;
    private final WarnedKeys pendingDirectoriesLogged;
    private volatile RegistryRead registryRead;
    private volatile boolean closing = false;

    /**
     * Construct the element. Use {@link AgentSignatureElementBuilder}.
     * @param logger used for logging
     * @param dataFactory makes the Element Data
     * @param configuration the settings, already checked by the builder
     */
    AgentSignatureElement(
        Logger logger,
        ElementDataFactory<IAgentSignatureData> dataFactory,
        AgentSignatureConfiguration configuration) {
        super(GuardedLogger.of(logger), dataFactory);
        trustForwardedEvidence = configuration.trustForwardedEvidence;
        allowLegacySignatureAgent = configuration.allowLegacySignatureAgent;
        allowInlineDirectory = configuration.allowInlineDirectory;
        waitBudgetMillis = configuration.waitBudgetMillis;
        fetchTimeoutMillis = configuration.fetchTimeoutMillis;
        fetchTimeoutOf = configuration.fetchTimeoutOf != null ?
            configuration.fetchTimeoutOf :
            url -> configuration.fetchTimeoutMillis;
        registryReadLimitMillis = configuration.registryReadLimitMillis;
        clockSkewMillis = configuration.clockSkewMillis;
        maxLifetimeMillis = configuration.maxLifetimeMillis;
        reachabilityCheckUrl = configuration.reachabilityCheckUrl;
        clock = configuration.clock;
        sharedSecretKeysLogged = new WarnedKeys(configuration.nanoTime);
        pendingDirectoriesLogged = new WarnedKeys(configuration.nanoTime);
        registries = configuration.registriesToRead(this.logger);
        evidenceKeyFilter = new AgentSignatureEvidenceKeyFilter(
            trustForwardedEvidence);

        List<ElementPropertyMetaData> list = new ArrayList<>();
        list.add(text(Constants.PROPERTY_STATUS));
        list.add(text(Constants.PROPERTY_REASON));
        list.add(text(Constants.PROPERTY_AGENT));
        list.add(text(Constants.PROPERTY_KEY_ID));
        list.add(text(Constants.PROPERTY_ALGORITHM));
        list.add(time(Constants.PROPERTY_CREATED));
        list.add(time(Constants.PROPERTY_EXPIRES));
        list.add(text(Constants.PROPERTY_NONCE));
        list.add(text(Constants.PROPERTY_PURPOSE));
        list.add(text(Constants.PROPERTY_NAME));
        list.add(text(Constants.PROPERTY_PRODUCT_TOKEN));
        list.add(text(Constants.PROPERTY_CARD_URL));
        properties = Collections.unmodifiableList(list);

        // A client the element makes for itself does not follow redirects,
        // because the address fetched is chosen by whoever sent the request
        // and a redirect would move the fetch somewhere the checks made
        // before the request never saw. A client given to the builder is
        // used as it was given and never closed here.
        HttpClient httpClient = configuration.httpClient == null ?
            new OwnedHttpClient() :
            configuration.httpClient;
        // Each fetch holds a thread for up to the fetch timeout, and the
        // addresses fetched are chosen by whoever sends the requests, so
        // the threads are bounded. A fetch past the bound isn't queued. It
        // fails at once, and its request reports Unverified.
        executor = bounded(
            configuration.maximumFetches, "agent-signature-fetch");
        // The element looks every host name up itself, checks each address
        // it gets and connects to one that passed, whichever client is
        // used. A lookup can't be stopped once it starts, so names are
        // looked up on threads of their own, bounded too, and a fetch stops
        // waiting at its time limit.
        resolver = bounded(
            configuration.maximumLookups, "agent-signature-lookup");
        // What the client does runs on a thread of its own too, as one given
        // to the builder may not stop at the fetch's time limit. No more of
        // them run at once than fetches may.
        clientThreads = bounded(Integer.MAX_VALUE, "agent-signature-client");
        ClientRequests clientRequests = new ClientRequests(
            clientThreads, configuration.maximumFetches);
        // The read of the registries fetches one address at a time and has
        // threads and a place of its own, so it takes none from the key
        // directories.
        registryReader = bounded(1, "agent-signature-registry");
        registryLookups = bounded(
            MAXIMUM_REGISTRY_LOOKUPS, "agent-signature-registry-lookup");
        // A lookup thread takes a moment to be free again once it has given
        // its answer, so the next lookup waits for one.
        registryLookups.setRejectedExecutionHandler((task, pool) -> {
            try {
                if (pool.isShutdown() == false && pool.getQueue().offer(
                    task, GRACE_MILLIS, TimeUnit.MILLISECONDS)) {
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new RejectedExecutionException();
        });
        registryRequests = new ClientRequests(clientThreads, 1);
        timer = new ScheduledThreadPoolExecutor(
            1, daemonThreads("agent-signature-timer"));
        timer.setRemoveOnCancelPolicy(true);
        fetcher = new DirectoryFetcher(
            httpClient,
            this.logger,
            configuration.nanoTime,
            configuration.maxResponseBytes,
            timer,
            resolver,
            configuration.hostResolver,
            configuration.addressRule,
            new WarnedKeys(configuration.nanoTime),
            clientRequests);
        registryFetcher = new DirectoryFetcher(
            httpClient,
            this.logger,
            configuration.nanoTime,
            configuration.maxResponseBytes,
            timer,
            registryLookups,
            configuration.hostResolver,
            configuration.addressRule,
            new WarnedKeys(configuration.nanoTime),
            registryRequests);
        cache = new DirectoryCache(
            fetcher,
            configuration.nanoTime,
            configuration.cacheSize,
            configuration.cacheLifetimeMillis,
            configuration.negativeCacheLifetimeMillis,
            fetchTimeoutMillis,
            configuration.concurrency,
            executor);
        // The reachability check logs its own outcome, so its fetcher logs
        // nothing, and leaves the address's warning to the first request
        // that names it.
        startReachabilityCheck(new DirectoryFetcher(
            httpClient,
            null,
            configuration.nanoTime,
            configuration.maxResponseBytes,
            timer,
            resolver,
            configuration.hostResolver,
            configuration.addressRule,
            new WarnedKeys(configuration.nanoTime),
            clientRequests));
    }

    /**
     * A pool that starts a thread for each task up to the given number, and
     * refuses a task past it rather than queuing it.
     */
    private static ThreadPoolExecutor bounded(int maximum, String name) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
            0,
            Math.max(1, maximum),
            30,
            TimeUnit.SECONDS,
            new SynchronousQueue<Runnable>(),
            daemonThreads(name),
            new ThreadPoolExecutor.AbortPolicy());
        return pool;
    }

    private static ThreadFactory daemonThreads(final String name) {
        final AtomicInteger count = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(
                runnable, name + "-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * The client the element makes for itself, which does not follow
     * redirects and connects directly, whatever proxy the JVM's settings
     * name, so that the connection goes to the address the element
     * checked.
     */
    private static final class OwnedHttpClient extends HttpClientDefault {
        @Override
        public HttpURLConnection connect(URL url) throws IOException {
            HttpURLConnection connection =
                (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            return connection;
        }
    }

    /**
     * Where an address to check has been configured, fetch it once in the
     * background and say in the log whether this deployment can reach an
     * agent's keys at all. A deployment with no outbound access answers
     * every signed request Unverified, one request at a time, which looks
     * like agents behaving oddly rather than a deployment that cannot do
     * the work. Nothing waits for the check and its outcome changes
     * nothing, because an element that reached the network while being
     * built would stop a site starting when the network was down.
     */
    private void startReachabilityCheck(DirectoryFetcher quiet) {
        if (reachabilityCheckUrl == null || reachabilityCheckUrl.isEmpty()) {
            return;
        }
        final String url = reachabilityCheckUrl;
        try {
            executor.execute(() -> {
                try {
                    DirectoryEntry entry = quiet.fetch(
                        url, Constants.AGENT_TYPE_DIRECTORY, fetchTimeoutMillis);
                    if (entry.isSuccess()) {
                        logger.info(String.format(
                            Locale.ROOT, Messages.LOG_REACHABILITY_GOOD, url));
                    } else if (closing == false) {
                        // A close while the check runs is an ordinary
                        // shutdown, not a deployment that cannot reach keys.
                        logger.error(String.format(
                            Locale.ROOT,
                            Messages.LOG_REACHABILITY_BAD,
                            url,
                            entry.getFailureReason() == null ?
                                "no reason was given" :
                                entry.getFailureReason()));
                    }
                } catch (RuntimeException exception) {
                    // Nothing waits on this thread, so anything escaping it
                    // would be lost rather than read by an operator.
                    if (closing == false) {
                        logger.error(String.format(
                            Locale.ROOT,
                            Messages.LOG_REACHABILITY_BAD,
                            url,
                            exception.getMessage()));
                    }
                }
            });
        } catch (RuntimeException | OutOfMemoryError e) {
            // The pool refused the check or a thread couldn't be started.
            logger.error(String.format(
                Locale.ROOT, Messages.LOG_REACHABILITY_BAD, url, e.getMessage()));
        }
    }

    @Override
    public String getElementDataKey() {
        return Constants.DEFAULT_ELEMENT_DATA_KEY;
    }

    @Override
    public TypedKey<IAgentSignatureData> getTypedDataKey() {
        return DATA_KEY;
    }

    /**
     * Device Detection's key, because the element writes IsCrawler into its
     * Element Data, so a Pipeline refuses a results cache on that engine.
     * @return the device key
     */
    @Override
    public List<String> getSharedElementDataKeys() {
        return SHARED_KEYS;
    }

    @Override
    protected Class<IAgentSignatureData> getDataType() {
        return IAgentSignatureData.class;
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return evidenceKeyFilter;
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        return properties;
    }

    /**
     * The number of key directory fetches started, so the tests can check
     * that a burst of requests from one agent causes one fetch.
     * @return the number of fetches
     */
    int getFetchCount() {
        return cache.getFetchCount();
    }

    /**
     * The most fetch threads that have been running at once, so the tests
     * can check the bound holds.
     * @return the number of threads
     */
    int getLargestFetchThreads() {
        return executor.getLargestPoolSize();
    }

    /**
     * Refuse a Pipeline where an engine under Device Detection's key has a
     * results cache, and write one warning where Device Detection comes
     * after this element, because Device Detection then writes IsCrawler
     * after the element and a signed request keeps the value Device
     * Detection gives it. A Pipeline with that order is still built.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L308-L331">Specification</a>
     * @param pipeline the Pipeline the element is added to
     * @throws PipelineConfigurationException where an engine under Device
     * Detection's key has a results cache
     */
    @Override
    public void addPipeline(Pipeline pipeline) {
        if (pipeline == null || pipeline.getFlowElements() == null) {
            super.addPipeline(pipeline);
            return;
        }
        refuseCachedDeviceDetection(pipeline.getFlowElements());
        super.addPipeline(pipeline);
        // The order check only ever warns. Whatever the order, the Pipeline
        // is still built, as the specification says.
        boolean after;
        boolean beside;
        try {
            after = hasDeviceDetectionAfter(pipeline.getFlowElements());
            beside = hasDeviceDetectionBeside(pipeline.getFlowElements());
        } catch (RuntimeException e) {
            after = false;
            beside = false;
        }
        if (after) {
            logger.warn(Messages.LOG_IS_CRAWLER_POSITION);
        } else if (beside) {
            logger.warn(Messages.LOG_IS_CRAWLER_BESIDE);
        }
    }

    /**
     * Whether the element is in a parallel group that also holds Device
     * Detection, at any depth. The members of a group run together, so the
     * element and Device Detection would write the device Element Data at
     * the same time.
     * @param elements the Pipeline's Flow Elements, in the order they run
     * @return true where a group holds both
     */
    private boolean hasDeviceDetectionBeside(List<FlowElement<?, ?>> elements) {
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof ParallelElements &&
                isOrHolds(element, this) &&
                isOrHoldsDeviceDetection(element)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Throw where an engine under Device Detection's key, a member of a
     * group at any depth included, has a results cache. The element writes
     * IsCrawler into that engine's Element Data, which a cached instance
     * would carry to other requests. The engine refuses such a Pipeline
     * itself, and the element checks too, so that the Pipeline is refused
     * whichever pipeline.engines is in use. The element's own check covers
     * engines derived from AspectEngineBase, which every Device Detection
     * engine in these packages is.
     * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/features/caching.md?plain=1#L132-L146">Caching</a>
     */
    private static void refuseCachedDeviceDetection(
        List<FlowElement<?, ?>> elements) {
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof ParallelElements) {
                refuseCachedDeviceDetection(
                    ((ParallelElements) element).getFlowElements());
            } else if (element instanceof AspectEngineBase &&
                isOrHoldsDeviceDetection(element) &&
                hasResultsCache((AspectEngineBase<?, ?>) element)) {
                throw new PipelineConfigurationException(String.format(
                    Locale.ROOT,
                    Messages.EXCEPTION_DEVICE_CACHE,
                    element.getElementDataKey()));
            }
        }
    }

    /**
     * Whether the engine has a results cache. A pipeline.engines older than
     * the one the element is built with has no way to say, so the Pipeline
     * is refused.
     */
    private static boolean hasResultsCache(AspectEngineBase<?, ?> engine) {
        try {
            return engine.hasResultsCache();
        } catch (NoSuchMethodError e) {
            throw new PipelineConfigurationException(String.format(
                Locale.ROOT,
                Messages.EXCEPTION_ENGINES_RELEASE,
                engine.getElementDataKey()), e);
        }
    }

    /**
     * Whether Device Detection comes after this element. The Pipeline's
     * Flow Elements run in order, and the members of a parallel group run
     * together at the group's place, so Device Detection comes after the
     * element where it, or a group holding it, is later in the order than
     * the element, or than the group holding the element. Device Detection
     * beside the element in one group is not after it.
     * @param elements the Pipeline's Flow Elements, in the order they run
     * @return true where the element can't set IsCrawler
     */
    private boolean hasDeviceDetectionAfter(List<FlowElement<?, ?>> elements) {
        boolean seen = false;
        for (FlowElement<?, ?> element : elements) {
            if (seen && isOrHoldsDeviceDetection(element)) {
                return true;
            }
            if (isOrHolds(element, this)) {
                seen = true;
            }
        }
        return false;
    }

    private static boolean isOrHolds(
        FlowElement<?, ?> element,
        FlowElement<?, ?> wanted) {
        if (element == wanted) {
            return true;
        }
        if (element instanceof ParallelElements) {
            for (FlowElement<?, ?> member :
                ((ParallelElements) element).getFlowElements()) {
                if (isOrHolds(member, wanted)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isOrHoldsDeviceDetection(FlowElement<?, ?> element) {
        if (element instanceof ParallelElements) {
            for (FlowElement<?, ?> member :
                ((ParallelElements) element).getFlowElements()) {
                if (isOrHoldsDeviceDetection(member)) {
                    return true;
                }
            }
            return false;
        }
        // A group's own key can't be read, which the branch above keeps
        // from being asked, and any other element that can't give one is
        // not Device Detection.
        try {
            return Constants.DEVICE_ELEMENT_DATA_KEY.equalsIgnoreCase(
                element.getElementDataKey());
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    protected void processInternal(FlowData data) {
        // Nearly every request has no signature at all, so test for the
        // headers before anything is parsed or allocated, with keys built
        // once. That case is answered from values that never change.
        boolean fromQuery = findSource(data);
        boolean hasSignature = hasSignatureHeaders(data, fromQuery);

        IAgentSignatureData added = data.getOrAdd(DATA_KEY, getDataFactory());
        if (added instanceof AgentSignatureData == false) {
            return;
        }
        AgentSignatureData elementData = (AgentSignatureData) added;
        if (hasSignature == false) {
            applyAbsent(elementData);
            return;
        }

        // Where the signature came from decides where everything else comes
        // from. A caller's own Pipeline forwards its Evidence with the
        // prefix taken off, so a forwarded signature sits under query.
        // while header. holds the call to this server, and mixing the two
        // would check part of one request against part of another.
        String source = fromQuery ?
            EVIDENCE_QUERY_PREFIX : EVIDENCE_HTTPHEADER_PREFIX;
        String signatureValue = getBySource(
            data, source, Constants.EVIDENCE_SIGNATURE_NAME);
        String inputValue = getBySource(
            data, source, Constants.EVIDENCE_SIGNATURE_INPUT_NAME);

        boolean[] webBotAuth = new boolean[1];
        // Every wait this request makes, for agent cards included, ends by
        // this time, so the request waits no longer than the wait budget.
        long waitEnd = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(waitBudgetMillis);
        AgentSignatureOutcome outcome = evaluate(
            data, source, signatureValue, inputValue, webBotAuth, waitEnd);
        apply(outcome, elementData);

        // A request that carries a Web Bot Auth signature says it comes from
        // an agent, whether or not the signature checks out, and an agent
        // that sends an ordinary browser's User-Agent is not found by Device
        // Detection. Setting IsCrawler where Device Detection put it lets
        // every Flow Element after this one, Human Confidence among them,
        // see that.
        if (webBotAuth[0]) {
            setIsCrawler(data);
        }
    }

    /**
     * Set IsCrawler to true in Device Detection's Element Data. Where the
     * Pipeline has no Device Detection there is nothing to set, and that is
     * not an error.
     * <p>
     * Where the element runs after Device Detection and outside any
     * parallel group, as it is meant to, Device Detection has finished with
     * the instance and nothing else writes it now. Device Detection closed it to writes when it
     * finished, so the element opens it again, as a Flow Element that shares
     * an instance does, writes the one Property its specification names,
     * and closes it again.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/features/thread-safety.md?plain=1#L143-L173">Thread safety</a>
     */
    private static void setIsCrawler(FlowData data) {
        TryGetResult<ElementData> result = data.tryGetValue(DEVICE_KEY);
        if (result == null ||
            result.hasValue() == false ||
            result.getValue() == null) {
            return;
        }
        ElementData device = result.getValue();
        ElementDataBase shared = device instanceof ElementDataBase ?
            (ElementDataBase) device : null;
        boolean reopened = shared != null && shared.isFinishedWriting();
        if (reopened) {
            shared.startWriting();
        }
        try {
            device.put(
                Constants.PROPERTY_IS_CRAWLER,
                new AspectPropertyValueDefault<>(true));
        } finally {
            if (reopened) {
                shared.finishWriting();
            }
        }
    }

    /**
     * Whether the two headers carry a Web Bot Auth signature, being a
     * Signature-Input member tagged web-bot-auth whose label is also a
     * member of Signature, as section 5.2 of
     * draft-ietf-webbotauth-httpsig-protocol-01 has it. Whether that
     * signature checks out does not matter.
     * <p>
     * Only a member whose value is an Inner List is a signature's input,
     * because RFC 9421 section 4.1 has each member be the covered
     * components serialized as an Inner List with the signature parameters,
     * tag among them, as its parameters. A bare item carrying the tag, such
     * as sig1=?1;tag="web-bot-auth", is not a signature. Nor is a Signature
     * member that is not a Byte Sequence, as RFC 9421 section 4.2 has it.
     * RFC 9421 section 2.3 makes the tag a String, so a tag written as a
     * Token is not web-bot-auth.
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9421#section-2.3">RFC 9421 section 2.3</a>
     * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L246-L250">The tag as a String</a>
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9421#section-4.1">RFC 9421 section 4.1</a>
     */
    private static boolean carriesWebBotAuth(
        SfDictionary input,
        SfDictionary signature) {
        for (Map.Entry<String, SfMember> entry : input.members()) {
            if (entry.getValue().isInnerList() &&
                Constants.TAG_WEB_BOT_AUTH.equals(
                    entry.getValue().tryGetParameter("tag")) &&
                isByteSequence(signature.get(entry.getKey()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a Signature member is a Byte Sequence, which RFC 9421 section
     * 4.2 makes the value of a signature. Any other value, such as ?1 or a
     * token, is not a signature for its label.
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9421#section-4.2">RFC 9421 section 4.2</a>
     */
    private static boolean isByteSequence(SfMember member) {
        return member != null &&
            member.isInnerList() == false &&
            member.getItem().getValue() instanceof byte[];
    }

    /**
     * Decide which prefix this request's signature arrived under, so that
     * every part of the request is read from the same place. The query.
     * prefix is read only where forwarded Evidence is trusted, and then for
     * every part of the request at once.
     * @return true to read the query prefix, false the header prefix
     */
    private boolean findSource(FlowData data) {
        return trustForwardedEvidence &&
            (hasValue(data, QUERY_SIGNATURE_KEY) ||
                hasValue(data, QUERY_SIGNATURE_INPUT_KEY));
    }

    private static boolean hasSignatureHeaders(FlowData data, boolean fromQuery) {
        return hasValue(data, fromQuery ?
                QUERY_SIGNATURE_KEY : HEADER_SIGNATURE_KEY) ||
            hasValue(data, fromQuery ?
                QUERY_SIGNATURE_INPUT_KEY : HEADER_SIGNATURE_INPUT_KEY);
    }

    private static boolean hasValue(FlowData data, String key) {
        return getSignatureHeader(data, key) != null;
    }

    /**
     * Read a signature header. A value of nothing but spaces and tabs is
     * read as if the header was not sent, because a structured field with
     * no members is not sent at all.
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9651#section-3.2">RFC 9651 section 3.2</a>
     * @return the value, or null where there is none
     */
    private static String getSignatureHeader(FlowData data, String key) {
        String value = getEvidence(data, key);
        return value == null || SignatureBase.trim(value).isEmpty() ?
            null : value;
    }

    /**
     * Read a signature header by name from the prefix the signature came
     * from.
     * @return the value, or null where that prefix did not carry the name
     */
    private static String getBySource(
        FlowData data,
        String source,
        String name) {
        return getSignatureHeader(data, source + EVIDENCE_SEPERATOR + name);
    }

    private static String getEvidence(FlowData data, String key) {
        TryGetResult<Object> result = data.tryGetEvidence(key, Object.class);
        if (result == null ||
            result.hasValue() == false ||
            result.getValue() == null) {
            return null;
        }
        return result.getValue().toString();
    }

    @Override
    protected void managedResourcesCleanup() {
        // Before the fetches are stopped and the read of the registries
        // ends, so none of them writes a warning.
        fetcher.close();
        registryFetcher.close();
        // Read by the start up check, which would otherwise report an
        // ordinary shutdown as a deployment that cannot reach the keys.
        closing = true;
        try {
            cache.close();
        } catch (IOException e) {
            logger.debug("The key directory cache did not close cleanly.", e);
        }
        executor.shutdownNow();
        registryReader.shutdownNow();
        registryLookups.shutdownNow();
        if (resolver != null) {
            resolver.shutdownNow();
        }
        clientThreads.shutdownNow();
        timer.shutdownNow();
    }

    @Override
    protected void unmanagedResourcesCleanup() {
    }

    private AgentSignatureOutcome evaluate(
        FlowData data,
        String source,
        String signatureHeader,
        String inputHeader,
        boolean[] webBotAuth,
        long waitEnd) {
        AgentSignatureOutcome outcome = new AgentSignatureOutcome();
        outcome.missingDetailMessage = Messages.NO_VALUE_DETAIL_NOT_SENT;
        webBotAuth[0] = false;

        SfDictionary input = signatureHeader == null || inputHeader == null ?
            null : StructuredFieldParser.tryParseDictionary(inputHeader);
        SfDictionary signature = input == null ?
            null : StructuredFieldParser.tryParseDictionary(signatureHeader);
        if (signature == null) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_MALFORMED, Messages.NO_VALUE_DETAIL_MALFORMED);
        }
        webBotAuth[0] = carriesWebBotAuth(input, signature);
        List<SignatureCandidate> candidates =
            SignatureCandidate.tryBuild(input, signature);
        if (candidates == null) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_MALFORMED, Messages.NO_VALUE_DETAIL_MALFORMED);
        }

        List<SignatureAgentEntry> agents = null;
        String agentValue = getBySource(
            data, source, Constants.EVIDENCE_SIGNATURE_AGENT_NAME);
        if (agentValue != null) {
            agents = SignatureAgentEntry.tryParse(
                agentValue, allowLegacySignatureAgent);
            if (agents == null) {
                return fail(outcome, Constants.STATUS_INVALID,
                    Constants.REASON_MALFORMED,
                    Messages.NO_VALUE_DETAIL_MALFORMED);
            }
            if (agents.isEmpty() == false) {
                outcome.agent = agents.get(0).getValue();
            }
        }

        // Every signature carrying the Web Bot Auth tag is checked, because
        // the protocol draft has a verifier check each one independently and
        // its reverse proxy case sends two. The first that verifies answers
        // the request, and where none does the first tagged signature's
        // outcome is reported. The number checked is bounded, because each
        // can cost a directory wait and the header is written by the sender.
        AgentSignatureOutcome firstTagged = null;
        int checked = 0;
        for (SignatureCandidate possible : candidates) {
            if (Constants.TAG_WEB_BOT_AUTH.equals(possible.getTag()) == false) {
                continue;
            }
            if (checked >= MAXIMUM_SIGNATURES_CHECKED) {
                break;
            }
            checked++;
            AgentSignatureOutcome attempt = new AgentSignatureOutcome();
            attempt.missingDetailMessage = Messages.NO_VALUE_DETAIL_NOT_SENT;
            attempt.agent = outcome.agent;
            AgentSignatureOutcome result = evaluateCandidate(
                data, source, possible, agents, attempt, waitEnd);
            if (Constants.STATUS_VERIFIED.equals(result.status)) {
                return withRegistryCard(result, data, waitEnd);
            }
            if (firstTagged == null) {
                firstTagged = result;
            }
        }
        if (firstTagged != null) {
            return withRegistryCard(firstTagged, data, waitEnd);
        }
        return fail(outcome, Constants.STATUS_INVALID,
            Constants.REASON_TAG_MISMATCH, Messages.NO_VALUE_DETAIL_WRONG_TAG);
    }

    /**
     * Take one signature through the checks of the specification's
     * process, from its parameters to the check against the key the agent
     * publishes.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L333-L434">Specification</a>
     */
    private AgentSignatureOutcome evaluateCandidate(
        FlowData data,
        String source,
        SignatureCandidate candidate,
        List<SignatureAgentEntry> agents,
        AgentSignatureOutcome outcome,
        long waitEnd) {
        outcome.keyId = candidate.getKeyId();
        outcome.nonce = candidate.getNonce();
        outcome.algorithm = candidate.getAlgorithm();
        // RFC 9421 section 2.1 has each component identifier occur only once
        // in the list. A repeat is found before anything else about the
        // signature is checked, so no base is built for it.
        if (SignatureBase.repeatsAnIdentifier(
            candidate.getCoveredComponents())) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_MALFORMED,
                Messages.NO_VALUE_DETAIL_MALFORMED);
        }
        // A created or expires outside the range of times the element holds
        // is not a time at all. Carrying it forward as the nearest time there
        // is would make a created far in the future read as one long ago,
        // and the signature would then pass the time check.
        if (candidate.getCreated() != null) {
            outcome.created = fromUnixSeconds(candidate.getCreated());
            if (outcome.created == null) {
                return fail(outcome, Constants.STATUS_INVALID,
                    Constants.REASON_MALFORMED,
                    Messages.NO_VALUE_DETAIL_MALFORMED);
            }
        }
        if (candidate.getExpires() != null) {
            outcome.expires = fromUnixSeconds(candidate.getExpires());
            if (outcome.expires == null) {
                return fail(outcome, Constants.STATUS_INVALID,
                    Constants.REASON_MALFORMED,
                    Messages.NO_VALUE_DETAIL_MALFORMED);
            }
        }

        if (candidate.getCreated() == null ||
            candidate.getExpires() == null ||
            candidate.getKeyId() == null ||
            candidate.getKeyId().isEmpty()) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_MISSING_PARAMETER,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        String timeFailure = checkTimes(outcome);
        if (timeFailure != null) {
            return fail(outcome, Constants.STATUS_INVALID, timeFailure,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        SignatureAgentEntry agent = findAgent(candidate, agents);
        if (agent == null) {
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_NO_AGENT, Messages.NO_VALUE_DETAIL_NO_AGENT);
        }
        outcome.agent = agent.getValue();

        // A key set carried in the header is chosen by whoever sent the
        // request, so a signature that checks out against it shows only
        // that the sender holds the matching private key.
        if (agent.getInlineDirectory() != null &&
            allowInlineDirectory == false) {
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_INLINE_DIRECTORY,
                Messages.NO_VALUE_DETAIL_INLINE_DIRECTORY);
        }

        // A signature must cover '@authority' or '@target-uri', so that it
        // is bound to the request it arrived with.
        if (coversTheRequest(candidate) == false) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_UNBOUND_SIGNATURE,
                Messages.NO_VALUE_DETAIL_UNBOUND);
        }

        // A base longer than the limit is not built or checked, so the
        // signature reports Unverified with reason BaseTooLarge. Whether
        // the request carries a Web Bot Auth signature, and so IsCrawler,
        // is decided before this and is not changed by it.
        boolean[] tooLong = new boolean[1];
        String signatureBase = SignatureBase.tryBuild(
            candidate.getCoveredComponents(),
            candidate.getSignatureParams(),
            new FlowDataComponentResolver(data, source),
            tooLong);
        if (signatureBase == null && tooLong[0]) {
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_BASE_TOO_LARGE,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }
        if (signatureBase == null) {
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_COMPONENT_UNAVAILABLE,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        DirectoryCache.Result lookup =
            cache.lookup(
                agent,
                () -> shown(agent.getKeyUrl() == null ?
                    agent.getValue() : agent.getKeyUrl(), data),
                data::isStopped,
                waitEnd);
        if (lookup.getOutcome() == DirectoryCache.Outcome.PENDING) {
            logDirectoryPending(agent.getKeyUrl(), data);
            return fail(outcome, Constants.STATUS_TIMEOUT,
                Constants.REASON_DIRECTORY_PENDING,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }
        DirectoryEntry entry = lookup.getEntry();
        if (entry.isSuccess() == false) {
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_DIRECTORY_UNAVAILABLE,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        outcome.directoryWasRead = true;
        outcome.purpose = entry.getDirectory().getPurpose();
        if (entry.getCard() != null) {
            applyCard(outcome, entry.getCard());
        } else {
            outcome.cardKeyUrl = agent.getKeyUrl();
        }

        JsonWebKey key = entry.getDirectory().findKey(candidate.getKeyId());
        if (key == null) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_UNKNOWN_KEY, Messages.NO_VALUE_DETAIL_NOT_SENT);
        }
        if (key.isValidAt(outcome.created) == false) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_KEY_EXPIRED, Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        AlgorithmResolution algorithm = SignatureVerifier.resolveAlgorithm(
            key, candidate.getAlgorithm());
        outcome.algorithm = algorithm.getName();
        if (algorithm.isSupported() == false) {
            reportUnsupportedAlgorithm(
                algorithm.getName(), candidate.getKeyId(), data);
            return fail(outcome, Constants.STATUS_UNVERIFIED,
                Constants.REASON_UNSUPPORTED_ALGORITHM,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        if (SignatureVerifier.verify(
            algorithm.getName(),
            key,
            signatureBase.getBytes(StandardCharsets.US_ASCII),
            candidate.getSignature()) == false) {
            return fail(outcome, Constants.STATUS_INVALID,
                Constants.REASON_SIGNATURE_MISMATCH,
                Messages.NO_VALUE_DETAIL_NOT_SENT);
        }

        outcome.status = Constants.STATUS_VERIFIED;
        outcome.reason = Constants.REASON_VERIFIED;
        return outcome;
    }

    /**
     * Check created and expires against now, allowing the clock skew, and
     * the signature's lifetime against the configured maximum. The
     * arithmetic is in milliseconds held to the range of a long, because a
     * signature may name a time near either end of what Java holds.
     * @return null where the times pass, or the reason code
     */
    private String checkTimes(AgentSignatureOutcome outcome) {
        long now = clock.get().toEpochMilli();
        long created = toEpochMillis(outcome.created);
        long expires = toEpochMillis(outcome.expires);
        if (saturatedSubtract(created, clockSkewMillis) > now) {
            return Constants.REASON_NOT_YET_VALID;
        }
        if (saturatedAdd(expires, clockSkewMillis) < now) {
            return Constants.REASON_EXPIRED;
        }
        if (maxLifetimeMillis > 0 &&
            saturatedSubtract(expires, created) > maxLifetimeMillis) {
            return Constants.REASON_EXPIRED;
        }
        return null;
    }

    private static long toEpochMillis(Instant instant) {
        try {
            return instant.toEpochMilli();
        } catch (ArithmeticException e) {
            return instant.getEpochSecond() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    private static long saturatedAdd(long a, long b) {
        long result = a + b;
        if (((a ^ result) & (b ^ result)) < 0) {
            return a < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return result;
    }

    private static long saturatedSubtract(long a, long b) {
        long result = a - b;
        if (((a ^ b) & (a ^ result)) < 0) {
            return a < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
        return result;
    }

    /**
     * Read a signature time, given as a count of seconds since the start of
     * 1970.
     * @return the time, or null where the count names a time outside the
     * range Java holds
     */
    private static Instant fromUnixSeconds(long seconds) {
        if (seconds < EARLIEST_SECONDS || seconds > LATEST_SECONDS) {
            return null;
        }
        return Instant.ofEpochSecond(seconds);
    }

    /**
     * The earliest and latest times a signature may name, being the start
     * of the year 1 and the end of the year 9999 in UTC. These are the
     * limits of the .NET element, so both read the same signature the same
     * way, and every time inside them can be written as an ISO 8601 date.
     */
    private static final long EARLIEST_SECONDS = -62135596800L;
    private static final long LATEST_SECONDS = 253402300799L;

    /**
     * Whether the signature covers '@authority' or '@target-uri', which tie
     * it to the request it arrived on.
     */
    private static boolean coversTheRequest(SignatureCandidate candidate) {
        for (SfItem component : candidate.getCoveredComponents()) {
            Object name = component.getValue();
            if ("@authority".equals(name) || "@target-uri".equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Find the Signature-Agent member that the signature covers. A member
     * the signature does not cover says nothing about the agent, because
     * anyone can add a header to a request, so a signature that covers none
     * is treated as naming no agent at all.
     */
    private static SignatureAgentEntry findAgent(
        SignatureCandidate candidate,
        List<SignatureAgentEntry> agents) {
        if (agents == null || agents.isEmpty()) {
            return null;
        }
        for (SfItem component : candidate.getCoveredComponents()) {
            if ("signature-agent".equals(component.getValue()) == false) {
                continue;
            }
            if (component.tryGetParameter("key") != null &&
                component.getStringParameter("key") == null) {
                // A key that isn't a String names no member.
                return null;
            }
            String label = component.getStringParameter("key");
            if (label == null) {
                // The whole header is covered, so it has to name one agent
                // for there to be no doubt which one signed.
                return agents.size() == 1 ? agents.get(0) : null;
            }
            for (SignatureAgentEntry agent : agents) {
                if (label.equals(agent.getLabel())) {
                    return agent;
                }
            }
            return null;
        }
        return null;
    }

    /**
     * Fill the card Properties of the outcome the request reports from the
     * registries, once that outcome is chosen and no signature is left to
     * look up. It waits only for what is left of the wait budget, and where
     * that runs out the card Properties have no value. A card never changes
     * the outcome's status.
     */
    private AgentSignatureOutcome withRegistryCard(
        AgentSignatureOutcome outcome,
        FlowData data,
        long waitEnd) {
        if (outcome.cardKeyUrl != null) {
            AgentCard card =
                findCardInRegistries(outcome.cardKeyUrl, data, waitEnd);
            if (card != null) {
                applyCard(outcome, card);
            }
        }
        return outcome;
    }

    private void applyCard(AgentSignatureOutcome outcome, AgentCard card) {
        outcome.name = card.getClientName();
        outcome.productToken = card.getProductToken();
        outcome.cardUrl = card.getClientId();
        if (outcome.purpose == null || outcome.purpose.isEmpty()) {
            outcome.purpose = card.getPurpose();
        }
    }

    /**
     * Find the agent card indexed under a key address. The registries are
     * read once, in the background, started by the first request that needs
     * them. A card is used as soon as it is read. A request whose card has
     * not been read waits for it until waitEnd, the end of its wait budget,
     * and only in the first fetch timeout of the read. It then gets no card,
     * because a card never changes whether a signature is valid.
     */
    private AgentCard findCardInRegistries(
        String keyUrl,
        FlowData data,
        long waitEnd) {
        if (registries.isEmpty() || keyUrl == null) {
            return null;
        }
        try {
            RegistryRead read = registryRead;
            if (read == null) {
                synchronized (this) {
                    read = registryRead;
                    if (read == null) {
                        RegistryRead started =
                            new RegistryRead(fetchTimeoutMillis);
                        registryReader.execute(() -> {
                            try {
                                loadCards(started);
                            } finally {
                                started.end();
                            }
                        });
                        read = started;
                        registryRead = started;
                    }
                }
            }
            return read.find(keyUrl, waitEnd, data::isStopped);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException | OutOfMemoryError e) {
            // An agent card only adds description to a result that is
            // already decided, so nothing here, a refused or failed thread
            // start among them, is worth failing a request for.
            return null;
        }
    }

    /**
     * Read every registry and the cards it lists into read, one after
     * another. Closing the element ends the read, and so does an HTTP client
     * that has not returned from a fetch, or as many host name lookups still
     * running as the read may leave, or the limit on the whole read. Each
     * registry left unread then has a line that says why. So has the registry
     * being read, unless the element was closed, and its count has the cards
     * left unread. An address that is listed again, there or in a later
     * registry, is fetched once and counts once.
     */
    private void loadCards(RegistryRead read) {
        try {
            // Each registry and each card gets the fetch time limit of its
            // own, so a slow card doesn't keep the cards after it from
            // being fetched.
            DirectoryFetcher.Deadline limit =
                DirectoryFetcher.Deadline.in(registryReadLimitMillis);
            String ended = null;
            Set<String> tried = new HashSet<>();
            for (String registry : registries) {
                ended = ended == null ? whyTheReadEnds(limit) : ended;
                if (ended != null) {
                    registryFetcher.logRegistryFailure(registry, ended);
                    continue;
                }
                List<String> listed = registryFetcher.fetchRegistry(
                    registry,
                    DirectoryFetcher.Deadline.in(Math.min(
                        fetchTimeoutOf.applyAsLong(registry),
                        limit.remainingMillis())));
                listed.removeIf(cardUrl -> tried.add(cardUrl) == false);
                int notRead = listed.size();
                for (String cardUrl : listed) {
                    ended = whyTheReadEnds(limit);
                    if (ended != null) {
                        break;
                    }
                    AgentCard card = registryFetcher.fetchCard(
                        cardUrl,
                        DirectoryFetcher.Deadline.in(Math.min(
                            fetchTimeoutOf.applyAsLong(cardUrl),
                            limit.remainingMillis())));
                    if (card == null) {
                        continue;
                    }
                    notRead--;
                    if (card.getJwksUri() != null &&
                        card.getJwksUri().isEmpty() == false) {
                        AgentCard first = read.add(card);
                        if (first != null && logger.isDebugEnabled()) {
                            logger.debug(String.format(
                                Locale.ROOT,
                                Messages.LOG_CARD_IGNORED,
                                DirectoryFetcher.loggable(card.getClientId()),
                                DirectoryFetcher.loggable(
                                    first.getClientId())));
                        }
                    }
                }
                boolean early = ended != null;
                if (early == false) {
                    // The registry itself, or its last card, may be the fetch
                    // that the client does not return from.
                    ended = whyTheReadEnds(limit);
                    early = STILL_RUNNING.equals(ended) ||
                        LOOKUPS_RUNNING.equals(ended);
                }
                if (early && closing == false) {
                    registryFetcher.logReadEnded(registry, ended);
                }
                if (notRead > 0) {
                    registryFetcher.logCardsNotRead(
                        registry, notRead, listed.size());
                }
            }
        } catch (RuntimeException exception) {
            // A registry that cannot be read costs a request nothing more
            // than the card Properties.
            registryFetcher.logRegistryFailure(
                String.join(", ", registries), exception.getMessage());
        }
    }

    /** Why no more registries and cards are read, or null where they are. */
    private String whyTheReadEnds(DirectoryFetcher.Deadline limit) {
        try {
            long graceEnd = System.nanoTime() +
                TimeUnit.MILLISECONDS.toNanos(GRACE_MILLIS);
            String ended = closing ||
                registryRequests.awaitReturn(GRACE_MILLIS) ?
                null : STILL_RUNNING;
            while (closing == false && registryLookups.getActiveCount() >=
                MAXIMUM_REGISTRY_LOOKUPS) {
                if (graceEnd - System.nanoTime() <= 0) {
                    ended = ended == null ? LOOKUPS_RUNNING : ended;
                    break;
                }
                Thread.sleep(10);
            }
            if (closing == false) {
                return ended == null && limit.passed() ?
                    "the time to read the registries ran out" : ended;
            }
        } catch (InterruptedException e) {
            // Only closing the element interrupts the read.
            Thread.currentThread().interrupt();
        }
        return "the element was closed before it was read";
    }

    private static AgentSignatureOutcome fail(
        AgentSignatureOutcome outcome,
        String status,
        String reason,
        String missingDetailMessage) {
        outcome.status = status;
        outcome.reason = reason;
        outcome.missingDetailMessage = missingDetailMessage;
        return outcome;
    }

    /**
     * Text from the request as a log entry has it. Each element of the
     * Pipeline is given it, and can change it, as with the text of an error.
     * It is then made printable and cut to a length. What the element does
     * uses the text as it was sent.
     */
    private String shown(String text, FlowData data) {
        String shown;
        try {
            shown = errorMessage(
                new FlowError.Default(new Exception(text), this), data);
        } catch (RuntimeException e) {
            shown = NOT_PRINTED;
        }
        return DirectoryFetcher.loggable(shown);
    }

    private void reportUnsupportedAlgorithm(
        String algorithm,
        String keyId,
        FlowData data) {
        if (Constants.ALGORITHM_HMAC_SHA256.equals(algorithm) == false) {
            return;
        }
        // Logging is asked about first, so a key id is not marked as logged
        // when nothing was written. The count is bounded because the key id
        // is chosen by whoever holds the directory, and every one that has no
        // warning is debug.
        if (logger.isWarnEnabled() &&
            sharedSecretKeysLogged.add(keyId)) {
            // A shared secret from an agent points at a misconfigured
            // agent, worth an operator's eye once an hour for each key.
            logger.warn(String.format(
                Locale.ROOT, Messages.LOG_SHARED_SECRET_ALGORITHM,
                algorithm, shown(keyId, data)));
            return;
        }
        if (logger.isDebugEnabled()) {
            logger.debug(String.format(
                Locale.ROOT, Messages.LOG_SHARED_SECRET_ALGORITHM,
                algorithm, shown(keyId, data)));
        }
    }

    private void logDirectoryPending(String keyUrl, FlowData data) {
        // The first Timeout an hour for each directory is a warning, so a slow
        // or unreachable directory shows in production logs. Every one after
        // that is debug, because one line per request would drown the log.
        if (logger.isWarnEnabled() &&
            pendingDirectoriesLogged.add(keyUrl)) {
            logger.warn(String.format(
                Locale.ROOT, Messages.LOG_DIRECTORY_PENDING,
                shown(keyUrl, data), waitBudgetMillis));
            return;
        }
        if (logger.isDebugEnabled()) {
            logger.debug(String.format(
                Locale.ROOT, Messages.LOG_DIRECTORY_PENDING,
                shown(keyUrl, data), waitBudgetMillis));
        }
    }

    private static void applyAbsent(AgentSignatureData elementData) {
        elementData.setAgentSignature(STATUS_ABSENT);
        elementData.setAgentSignatureReason(REASON_NO_SIGNATURE);
        elementData.setAgentSignatureAgent(ABSENT_TEXT);
        elementData.setAgentSignatureKeyId(ABSENT_TEXT);
        elementData.setAgentSignatureAlgorithm(ABSENT_TEXT);
        elementData.setAgentSignatureCreated(ABSENT_TIME);
        elementData.setAgentSignatureExpires(ABSENT_TIME);
        elementData.setAgentSignatureNonce(ABSENT_TEXT);
        elementData.setAgentSignaturePurpose(PURPOSE_NOT_READ);
        elementData.setAgentSignatureName(NO_CARD);
        elementData.setAgentSignatureProductToken(NO_CARD);
        elementData.setAgentSignatureCardUrl(NO_CARD);
    }

    private static void apply(
        AgentSignatureOutcome outcome,
        AgentSignatureData elementData) {
        String missing = outcome.missingDetailMessage;
        elementData.setAgentSignature(
            new AspectPropertyValueDefault<>(outcome.status));
        elementData.setAgentSignatureReason(
            new AspectPropertyValueDefault<>(outcome.reason));
        elementData.setAgentSignatureAgent(text(outcome.agent, missing));
        elementData.setAgentSignatureKeyId(text(outcome.keyId, missing));
        elementData.setAgentSignatureAlgorithm(text(outcome.algorithm, missing));
        elementData.setAgentSignatureCreated(time(outcome.created, missing));
        elementData.setAgentSignatureExpires(time(outcome.expires, missing));
        elementData.setAgentSignatureNonce(text(outcome.nonce, missing));
        elementData.setAgentSignaturePurpose(
            outcome.purpose == null || outcome.purpose.isEmpty() ?
                (outcome.directoryWasRead ?
                    PURPOSE_NOT_STATED : PURPOSE_NOT_READ) :
                new AspectPropertyValueDefault<>(outcome.purpose));
        elementData.setAgentSignatureName(card(outcome.name));
        elementData.setAgentSignatureProductToken(card(outcome.productToken));
        elementData.setAgentSignatureCardUrl(card(outcome.cardUrl));
    }

    private static AspectPropertyValue<String> text(
        String value,
        String missingMessage) {
        if (value == null || value.isEmpty()) {
            AspectPropertyValue<String> none = new AspectPropertyValueDefault<>();
            none.setNoValueMessage(missingMessage);
            return none;
        }
        return new AspectPropertyValueDefault<>(value);
    }

    private static AspectPropertyValue<OffsetDateTime> time(
        Instant value,
        String missingMessage) {
        if (value == null) {
            AspectPropertyValue<OffsetDateTime> none =
                new AspectPropertyValueDefault<>();
            none.setNoValueMessage(missingMessage);
            return none;
        }
        return new AspectPropertyValueDefault<>(
            OffsetDateTime.ofInstant(value, ZoneOffset.UTC));
    }

    private static AspectPropertyValue<String> card(String value) {
        return value == null || value.isEmpty() ?
            NO_CARD :
            new AspectPropertyValueDefault<>(value);
    }

    private ElementPropertyMetaData text(String name) {
        return new ElementPropertyMetaDataDefault(
            name, this, "Agent Signature", String.class, true);
    }

    private ElementPropertyMetaData time(String name) {
        return new ElementPropertyMetaDataDefault(
            name, this, "Agent Signature", OffsetDateTime.class, true);
    }

    /**
     * Rebuilds the covered components of a request signature from the
     * Evidence the Pipeline holds.
     * <p>
     * A header the element accepts is read from the Evidence. A signature
     * covering any other header cannot be rebuilt, and that header is not
     * read from other Evidence or from the web request, because a header
     * outside the accepted Evidence is outside the cache keys, the ETag and
     * the Vary header. The derived components are built from the accepted
     * headers and from the request line. Every value is read from the
     * prefix the signature came from and from no other, because a forwarded
     * signature describes the request that reached the caller and the
     * header. keys the call the caller then made here.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L489-L562">Specification</a>
     */
    private static final class FlowDataComponentResolver
        implements ComponentResolver {

        /** The header names among the eight accepted keys. */
        private static final String[] ACCEPTED_HEADER_NAMES = {
            Constants.EVIDENCE_SIGNATURE_NAME,
            Constants.EVIDENCE_SIGNATURE_INPUT_NAME,
            Constants.EVIDENCE_SIGNATURE_AGENT_NAME,
            Constants.EVIDENCE_HOST_NAME,
            Constants.EVIDENCE_PROTOCOL_NAME,
        };

        private final FlowData data;
        private final String source;
        private final Map<String, SfDictionary> dictionaries = new HashMap<>();

        FlowDataComponentResolver(FlowData data, String source) {
            this.data = data;
            this.source = source;
        }

        @Override
        public String tryResolve(String name, SfItem component) {
            if (name.isEmpty()) {
                return null;
            }
            // The strict, byte sequence and trailer forms would need the
            // value serialized again or a trailer, which this element does
            // not rebuild, with or without a key.
            if ((component.tryGetParameter("sf") != null) ||
                (component.tryGetParameter("bs") != null) ||
                (component.tryGetParameter("tr") != null)) {
                return null;
            }
            if (name.charAt(0) == '@') {
                return resolveDerived(name, component);
            }
            // A component of a related request rather than of this one,
            // which only makes sense when signing a response.
            if (component.tryGetParameter("req") != null) {
                return null;
            }
            String header = isAcceptedHeader(name) ? getHeader(name) : null;
            if (header == null) {
                return null;
            }
            if (component.tryGetParameter("key") != null) {
                String label = component.getStringParameter("key");
                return label == null ?
                    null : resolveDictionaryMember(name, header, label);
            }
            return SignatureBase.trim(header);
        }

        private String resolveDerived(String name, SfItem component) {
            if (component.tryGetParameter("req") != null) {
                return null;
            }
            switch (name) {
                case "@authority": {
                    String host = getHeader(Constants.EVIDENCE_HOST_NAME);
                    if (host == null) {
                        return null;
                    }
                    String scheme = getHeader(Constants.EVIDENCE_PROTOCOL_NAME);
                    return SignatureBase.buildAuthority(
                        host,
                        scheme == null ?
                            null : SignatureBase.trimAndLower(scheme));
                }
                case "@scheme": {
                    String protocol = getHeader(Constants.EVIDENCE_PROTOCOL_NAME);
                    return protocol == null ?
                        null : SignatureBase.trimAndLower(protocol);
                }
                case "@method": {
                    // RFC 9421 section 2.2.1 takes the method as the request
                    // carried it, with no change to its case.
                    String method = getRequestLineValue(
                        Constants.EVIDENCE_REQUEST_METHOD_NAME);
                    return method == null || method.isEmpty() ? null : method;
                }
                case "@path": {
                    // RFC 9421 section 2.2.6. An empty path is a single slash.
                    String path = getRequestLineValue(
                        Constants.EVIDENCE_REQUEST_PATH_NAME);
                    return path == null ? null : path.isEmpty() ? "/" : path;
                }
                case "@query": {
                    // RFC 9421 section 2.2.7. The query carries its leading
                    // question mark, and no query at all is the question
                    // mark on its own.
                    String query = getRequestLineValue(
                        Constants.EVIDENCE_REQUEST_QUERY_NAME);
                    return query == null ? null : "?" + query;
                }
                case "@target-uri":
                    return resolveTargetUri();
                default:
                    return null;
            }
        }

        /**
         * Build '@target-uri' from the scheme, the authority, the path and
         * the query. Every part has to be there, because a target missing
         * its path or its query is a different address. A request with no
         * query and one with an empty query both arrive with an empty
         * query value, and the far more common first case is what is built.
         */
        private String resolveTargetUri() {
            String scheme = getHeader(Constants.EVIDENCE_PROTOCOL_NAME);
            String host = getHeader(Constants.EVIDENCE_HOST_NAME);
            String path = getRequestLineValue(
                Constants.EVIDENCE_REQUEST_PATH_NAME);
            String query = getRequestLineValue(
                Constants.EVIDENCE_REQUEST_QUERY_NAME);
            if (scheme == null || host == null || path == null || query == null) {
                return null;
            }
            String lower = SignatureBase.trimAndLower(scheme);
            String authority = SignatureBase.buildAuthority(host, lower);
            if (lower == null || authority == null) {
                return null;
            }
            return lower + "://" + authority +
                (path.isEmpty() ? "/" : path) +
                (query.isEmpty() ? "" : "?" + query);
        }

        private String resolveDictionaryMember(
            String name,
            String header,
            String label) {
            // Each header is parsed once, however many of its members the
            // signature covers.
            String lower = name.toLowerCase(Locale.ROOT);
            SfDictionary dictionary;
            if (dictionaries.containsKey(lower)) {
                dictionary = dictionaries.get(lower);
            } else {
                dictionary = StructuredFieldParser.tryParseDictionary(header);
                dictionaries.put(lower, dictionary);
            }
            if (dictionary == null) {
                return null;
            }
            SfMember member = dictionary.get(label);
            if (member == null) {
                return null;
            }
            // RFC 9421 section 2.1.2 puts the strict serialization of the
            // member value on the line, not the text as the sender wrote it.
            return StructuredFieldSerializer.serialize(member);
        }

        private static boolean isAcceptedHeader(String name) {
            for (String accepted : ACCEPTED_HEADER_NAMES) {
                if (accepted.equalsIgnoreCase(name)) {
                    return true;
                }
            }
            return false;
        }

        private String getHeader(String name) {
            return getEvidence(data, source + EVIDENCE_SEPERATOR + name);
        }

        /**
         * Read a request line value. A request that arrived here directly
         * carries it under the server. prefix, and a forwarded one under
         * query. with the server. prefix taken off.
         */
        private String getRequestLineValue(String name) {
            String prefix = EVIDENCE_HTTPHEADER_PREFIX.equals(source) ?
                EVIDENCE_SERVER_PREFIX : source;
            return getEvidence(data, prefix + EVIDENCE_SEPERATOR + name);
        }
    }
}
