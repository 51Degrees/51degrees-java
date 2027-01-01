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
import fiftyone.pipeline.agentsignature.data.AgentSignatureData;
import fiftyone.pipeline.annotations.DefaultValue;
import fiftyone.pipeline.annotations.ElementBuilder;
import fiftyone.pipeline.annotations.RepeatableOption;
import fiftyone.pipeline.engines.services.HttpClient;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * Builds an {@link AgentSignatureElement}. Every period is in milliseconds
 * and is checked here, so a negative period or one longer than a year is
 * refused when it is set rather than on the first request.
 * <p>
 * A configuration file names this builder as {@code AgentSignatureElement}
 * and can set every option except the HTTP client, which cannot be written
 * as text.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L797-L823">Specification</a>
 */
@ElementBuilder
public class AgentSignatureElementBuilder {

    private final ILoggerFactory loggerFactory;
    private final AgentSignatureConfiguration configuration =
        new AgentSignatureConfiguration();

    /**
     * Construct a new builder.
     * @param loggerFactory the logger factory for the element and the
     *                      Element Data it creates
     */
    public AgentSignatureElementBuilder(ILoggerFactory loggerFactory) {
        if (loggerFactory == null) {
            throw new IllegalArgumentException("loggerFactory");
        }
        this.loggerFactory = loggerFactory;
    }

    /**
     * Set the client that key directories, agent cards and registries are
     * fetched with. A client the element makes for itself does not follow
     * redirects, and connects directly whatever proxy the JVM's settings
     * name. A client given here is used as it is, so whoever gives one
     * decides those for themselves, and the element never closes it. With
     * either client the element looks the host name up itself, checks each
     * address, and has the connection the client opens go to an address
     * that passed. A connection made through a proxy goes to the proxy, so
     * a client given here that uses one must apply the same address rule
     * when it connects, or the proxy must. The client must open an
     * {@code HttpsURLConnection} for an HTTPS address, as Java's own does,
     * and a fetch fails where it opens anything else.
     * @param httpClient the client
     * @return this builder
     */
    public AgentSignatureElementBuilder setHttpClient(HttpClient httpClient) {
        configuration.httpClient = httpClient;
        return this;
    }

    /**
     * Set the number of key directories held in the cache.
     * @param size the number, at least 1
     * @return this builder
     */
    @DefaultValue(intValue = Constants.DEFAULT_CACHE_SIZE)
    public AgentSignatureElementBuilder setCacheSize(int size) {
        if (size < 1) {
            throw new IllegalArgumentException(
                Messages.EXCEPTION_CACHE_SIZE_TOO_SMALL);
        }
        configuration.cacheSize = size;
        return this;
    }

    /**
     * Set the most memory that the key directories held in the cache may
     * take, in all. The size of each is worked out from the keys and the
     * text it holds once read, which can be several times the length of
     * the document. Directories are dropped to make room for
     * another, and one that is larger than this on its own is used but not
     * kept. The number set by {@link #setCacheSize(int)} applies as well.
     * @param bytes the number of bytes, at least 1
     * @return this builder
     */
    @DefaultValue(intValue = Constants.DEFAULT_MAX_CACHE_BYTES)
    public AgentSignatureElementBuilder setMaxCacheBytes(int bytes) {
        if (bytes < 1) {
            throw new IllegalArgumentException(
                Messages.EXCEPTION_MAX_CACHE_BYTES_TOO_SMALL);
        }
        configuration.maxCacheBytes = bytes;
        return this;
    }

    /**
     * Set how long a fetched key directory is reused for. A response's
     * Cache-Control max-age shortens it, and never lengthens it.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("86400000")
    public AgentSignatureElementBuilder setCacheLifetime(long millis) {
        configuration.cacheLifetimeMillis =
            AgentSignatureConfiguration.checkPeriod(millis, "cacheLifetime");
        return this;
    }

    /**
     * Set how long a failed fetch is remembered for, so that an outage at
     * one agent does not cause a fetch on every request.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("300000")
    public AgentSignatureElementBuilder setNegativeCacheLifetime(long millis) {
        configuration.negativeCacheLifetimeMillis =
            AgentSignatureConfiguration.checkPeriod(
                millis, "negativeCacheLifetime");
        return this;
    }

    /**
     * Set how long a request waits, in all, for the key directories and
     * agent cards its signatures need. A directory still being fetched when
     * the budget runs out gives the Timeout status. The fetch keeps running,
     * so a later request from that agent finds the result.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("350")
    public AgentSignatureElementBuilder setWaitBudget(long millis) {
        configuration.waitBudgetMillis =
            AgentSignatureConfiguration.checkPeriod(millis, "waitBudget");
        return this;
    }

    /**
     * Set the time limit on a single fetch. It covers the element's own
     * lookup of the host, connecting to an address that lookup gave and the
     * element checked, and reading the response. With the element's own
     * client, the connection goes only to a checked address. Zero is no
     * time at all, so every fetch fails
     * and a signed request reports Unverified, as it does in the .NET
     * element. There is no setting for no limit.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("5000")
    public AgentSignatureElementBuilder setFetchTimeout(long millis) {
        configuration.fetchTimeoutMillis =
            AgentSignatureConfiguration.checkPeriod(millis, "fetchTimeout");
        return this;
    }

    /**
     * Set the most key directory and agent card fetches that run at once.
     * Each takes a thread and a connection while it runs. Once this many are
     * running, a new one takes the place of an older one or doesn't start.
     * A request whose fetch doesn't start, or is ended, reports Unverified,
     * and a later request for the same agent tries again. An agent whose key
     * directory is held needs no fetch.
     * @param maximum the number, from 1 to 10,000
     * @return this builder
     */
    @DefaultValue(intValue = Constants.DEFAULT_MAXIMUM_FETCHES)
    public AgentSignatureElementBuilder setMaximumFetches(int maximum) {
        configuration.maximumFetches = checkFetches(maximum);
        return this;
    }

    /**
     * Set the most key directory and agent card fetches that start in a
     * second. As many as {@link #setMaximumFetches(int)} allows may start
     * together before this applies. A request whose fetch doesn't start
     * reports Unverified, and a later request for the same agent tries
     * again.
     * @param maximum the number, from 1 to 10,000
     * @return this builder
     */
    @DefaultValue(intValue = Constants.DEFAULT_MAXIMUM_FETCHES_PER_SECOND)
    public AgentSignatureElementBuilder setMaximumFetchesPerSecond(
        int maximum) {
        configuration.maximumFetchesPerSecond = checkFetches(maximum);
        return this;
    }

    private static int checkFetches(int maximum) {
        if (maximum < 1 || maximum > Constants.MOST_FETCHES) {
            throw new IllegalArgumentException(String.format(
                Locale.ROOT,
                Messages.EXCEPTION_FETCHES_OUT_OF_RANGE,
                Constants.MOST_FETCHES));
        }
        return maximum;
    }

    /**
     * Set the tolerance on the created and expires signature parameters,
     * which allows for clocks that differ a little.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("60000")
    public AgentSignatureElementBuilder setClockSkew(long millis) {
        configuration.clockSkewMillis =
            AgentSignatureConfiguration.checkPeriod(millis, "clockSkew");
        return this;
    }

    /**
     * Set the longest a signature may be valid for. A signature valid for
     * longer reports Invalid with reason Expired. Zero, the default, sets
     * no limit, because the protocol draft only recommends one.
     * @param millis the period in milliseconds
     * @return this builder
     */
    @DefaultValue("0")
    public AgentSignatureElementBuilder setMaxLifetime(long millis) {
        configuration.maxLifetimeMillis =
            AgentSignatureConfiguration.checkPeriod(millis, "maxLifetime");
        return this;
    }

    /**
     * Add the address of a registry of agent cards. Each call adds one, and
     * so does each Registry entry in a configuration file.
     * <p>
     * A registry and each card it lists are kept for one hour from the end of
     * their own fetch. The registry and its cards are then read again, once a
     * signature arrives that names a key address, and one that could not be
     * fetched is not tried again before that. Each registry and each card has
     * a fetch timeout of its own, so one that is slow leaves the ones after it
     * to be read. A card is used as soon as it is read. Until then the one
     * that the read before gave is used, and requests with neither wait only
     * in the first fetch timeout of the read. Of two cards that name the same
     * keys, the first one listed is used, and the first registry added comes
     * first. A later registry's card is used until an earlier registry has
     * given its own. A read ends early where a client given to setHttpClient
     * does not stop at the time limit of a fetch, and where four host name
     * lookups are still running. Only the agent card Properties are affected.
     * An address that was added before is not added again.
     * @param url the address, which must be HTTPS
     * @return this builder
     */
    @RepeatableOption
    public AgentSignatureElementBuilder setRegistry(String url) {
        if (url != null && url.isEmpty() == false &&
            configuration.registries.contains(url) == false) {
            configuration.registries.add(url);
        }
        return this;
    }

    /**
     * Set whether a signature forwarded under the query. prefix is checked,
     * and whether the scheme that a gateway gives in Forwarded,
     * X-Origin-Proto, or X-Forwarded-Proto counts. Off by default. Turn it on
     * only in a service of your own that only your own servers can call. A
     * public site behind a gateway uses {@link #setFixedScheme(String)}
     * instead.
     * @param trust true to check forwarded signatures
     * @return this builder
     */
    @DefaultValue(booleanValue = Constants.DEFAULT_TRUST_FORWARDED_EVIDENCE)
    public AgentSignatureElementBuilder setTrustForwardedEvidence(
        boolean trust) {
        configuration.trustForwardedEvidence = trust;
        return this;
    }

    /**
     * Set the scheme that every request to the site is taken to have when its
     * signature is checked, exactly http or https. With none set, which is
     * the default, the scheme comes from the Evidence of each request. Set it
     * to https for a site whose gateway takes HTTPS and calls it over HTTP.
     * @param scheme http or https, or null for none
     * @return this builder
     */
    public AgentSignatureElementBuilder setFixedScheme(String scheme) {
        if (scheme != null &&
            RequestScheme.HTTP.equals(scheme) == false &&
            RequestScheme.HTTPS.equals(scheme) == false) {
            throw new IllegalArgumentException(
                Messages.EXCEPTION_FIXED_SCHEME);
        }
        configuration.fixedScheme = scheme;
        return this;
    }

    /**
     * Set the address of a key directory to fetch once at start up, so the
     * log says whether this deployment can reach the keys agents publish
     * at all. The check runs in the background and changes nothing about
     * how requests are answered.
     * @param url the address, or null for no check
     * @return this builder
     */
    public AgentSignatureElementBuilder setReachabilityCheckUrl(String url) {
        configuration.reachabilityCheckUrl = url;
        return this;
    }

    /**
     * Set whether the bare quoted string form of the Signature-Agent
     * header, which the earlier drafts used, is accepted.
     * @param allow true to accept it
     * @return this builder
     */
    @DefaultValue(booleanValue = Constants.DEFAULT_ALLOW_LEGACY_SIGNATURE_AGENT)
    public AgentSignatureElementBuilder setAllowLegacySignatureAgent(
        boolean allow) {
        configuration.allowLegacySignatureAgent = allow;
        return this;
    }

    /**
     * Set whether a key set carried inline in a data: URI is accepted. Off
     * by default, because such a key set is chosen by whoever sent the
     * request. Turn it on only where every caller is already trusted, such
     * as a test harness.
     * @param allow true to accept it
     * @return this builder
     */
    @DefaultValue(booleanValue = Constants.DEFAULT_ALLOW_INLINE_DIRECTORY)
    public AgentSignatureElementBuilder setAllowInlineDirectory(boolean allow) {
        configuration.allowInlineDirectory = allow;
        return this;
    }

    /**
     * Set the most that is read from a key directory, agent card or
     * registry response before the fetch is abandoned.
     * @param bytes the number of bytes, at least 1
     * @return this builder
     */
    @DefaultValue(intValue = Constants.DEFAULT_MAX_RESPONSE_BYTES)
    public AgentSignatureElementBuilder setMaxResponseBytes(int bytes) {
        if (bytes < 1) {
            throw new IllegalArgumentException(
                Messages.EXCEPTION_MAX_RESPONSE_BYTES_TOO_SMALL);
        }
        configuration.maxResponseBytes = bytes;
        return this;
    }

    /**
     * Lower the number of lookups by Java that run at once, for the tests.
     * @param maximum the number
     * @return this builder
     */
    AgentSignatureElementBuilder setMaximumLookups(int maximum) {
        configuration.maximumLookups = maximum;
        return this;
    }

    /**
     * Give a registry or a card a fetch timeout by its address, for the tests,
     * so the one that is to run out can be short and the others long.
     * @param millis gives the time limit in milliseconds for an address
     * @return this builder
     */
    AgentSignatureElementBuilder setFetchTimeoutOf(
        ToLongFunction<String> millis) {
        configuration.fetchTimeoutOf = millis;
        return this;
    }

    /**
     * Replace the source of the current time, for the tests.
     * @param clock the clock
     * @return this builder
     */
    AgentSignatureElementBuilder setClock(Supplier<Instant> clock) {
        configuration.clock = clock;
        return this;
    }

    /**
     * Replace System.nanoTime for the age of a key directory, a card, a
     * failed fetch, and a key warned of, for the tests.
     * @param nanoTime gives a time in nanoseconds
     * @return this builder
     */
    AgentSignatureElementBuilder setNanoTime(LongSupplier nanoTime) {
        configuration.nanoTime = nanoTime;
        return this;
    }

    /**
     * Replace the way host names are looked up, for the tests, so that no
     * DNS server is asked either.
     * @param resolver gives the addresses of a host name
     * @return this builder
     */
    AgentSignatureElementBuilder setHostResolver(
        DirectoryFetcher.HostResolver resolver) {
        configuration.hostResolver = resolver;
        configuration.dnsServers = null;
        return this;
    }

    /**
     * Replace the DNS servers that {@link DirectLookup} asks,
     * for the tests. Called after {@link #setHostResolver}.
     * @param servers the servers to ask
     * @return this builder
     */
    AgentSignatureElementBuilder setDnsServers(
        List<InetSocketAddress> servers) {
        configuration.dnsServers = () -> servers;
        return this;
    }

    /**
     * Replace the rule for the addresses a host name may have, for the tests.
     * @param rule whether an address may be connected to
     * @return this builder
     */
    AgentSignatureElementBuilder setAddressRule(Predicate<InetAddress> rule) {
        configuration.addressRule = rule;
        return this;
    }

    /**
     * Build the element.
     * @return a new element
     */
    public AgentSignatureElement build() {
        final Logger dataLogger = GuardedLogger.of(
            loggerFactory.getLogger(AgentSignatureData.class.getName()));
        return new AgentSignatureElement(
            loggerFactory.getLogger(AgentSignatureElement.class.getName()),
            (flowData, flowElement) ->
                new AgentSignatureData(dataLogger, flowData),
            configuration);
    }
}
