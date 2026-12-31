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
import fiftyone.pipeline.engines.services.HttpClient;
import org.slf4j.Logger;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;

/**
 * The settings the element runs with. The builder fills one in, checking
 * each setting as it is given, and hands it to the element.
 */
final class AgentSignatureConfiguration {

    /** The client to fetch with, or null for one the element owns. */
    HttpClient httpClient;
    int cacheSize = Constants.DEFAULT_CACHE_SIZE;
    int maxCacheBytes = Constants.DEFAULT_MAX_CACHE_BYTES;
    long cacheLifetimeMillis = Constants.DEFAULT_CACHE_LIFETIME_MILLIS;
    long negativeCacheLifetimeMillis =
        Constants.DEFAULT_NEGATIVE_CACHE_LIFETIME_MILLIS;
    long waitBudgetMillis = Constants.DEFAULT_WAIT_BUDGET_MILLIS;
    /** The time limit on one fetch, where zero fails at once. */
    long fetchTimeoutMillis = Constants.DEFAULT_FETCH_TIMEOUT_MILLIS;

    /**
     * The fetch timeout of a registry or a card by its address, for the tests,
     * or null for the one above.
     */
    ToLongFunction<String> fetchTimeoutOf;
    long clockSkewMillis = Constants.DEFAULT_CLOCK_SKEW_MILLIS;
    /** The longest a signature may be valid for, where zero is no limit. */
    long maxLifetimeMillis = Constants.DEFAULT_MAX_LIFETIME_MILLIS;
    boolean allowLegacySignatureAgent =
        Constants.DEFAULT_ALLOW_LEGACY_SIGNATURE_AGENT;
    boolean trustForwardedEvidence =
        Constants.DEFAULT_TRUST_FORWARDED_EVIDENCE;
    /** The scheme of every request, or null for the one its Evidence gives. */
    String fixedScheme;
    boolean allowInlineDirectory = Constants.DEFAULT_ALLOW_INLINE_DIRECTORY;
    int maxResponseBytes = Constants.DEFAULT_MAX_RESPONSE_BYTES;
    /** A key directory to fetch once at start up, or null for none. */
    String reachabilityCheckUrl;
    final List<String> registries = new ArrayList<>();
    /**
     * The most key directory and agent card fetches for requests that run at
     * once, each on a thread of its own. A request that would start one
     * more takes the place of a fetch that is running, as
     * {@link FetchPlaces} describes. Where it can't, it reports Unverified
     * with reason DirectoryUnavailable, as a request whose fetch fails
     * does. The read of the registries is not among
     * them.
     */
    int maximumFetches = Constants.DEFAULT_MAXIMUM_FETCHES;
    /**
     * The most of those fetches that start in a second, once as many as may
     * run at once have started.
     */
    int maximumFetchesPerSecond = Constants.DEFAULT_MAXIMUM_FETCHES_PER_SECOND;
    /**
     * The most host name lookups by Java that run at once for requests. A
     * name past that is looked up as {@link DirectLookup} describes.
     */
    int maximumLookups = MAXIMUM_LOOKUPS;

    /** The default for {@link #maximumLookups}. */
    static final int MAXIMUM_LOOKUPS = 64;
    /**
     * The source of the current time, which created and expires are compared
     * with. The tests replace it so that signatures whose times are fixed
     * can be checked whatever the date.
     */
    Supplier<Instant> clock = Instant::now;
    /**
     * The time that the age of a key directory, a card, a failed fetch,
     * and a key warned of is measured by, which setting the system clock does
     * not change. The tests replace it.
     */
    LongSupplier nanoTime = System::nanoTime;
    /**
     * Looks host names up before a fetch. The tests replace it so that a
     * name can be given any address.
     */
    DirectoryFetcher.HostResolver hostResolver = InetAddress::getAllByName;

    /**
     * Gives the DNS servers that {@link DirectLookup} asks. The tests replace
     * it, and null asks none.
     */
    Supplier<List<InetSocketAddress>> dnsServers =
        DirectLookup::platformServers;

    /**
     * Whether a fetch may connect to an address that a host name has. The
     * tests replace it so that they can run a server.
     */
    Predicate<InetAddress> addressRule = AddressRule::isAllowed;

    /**
     * Refuse a period the element cannot work with, being a negative one
     * or one longer than a year, so that a bad setting fails where it is
     * given and not on the first request that reads it.
     * @param millis the period in milliseconds
     * @param name the setting, for the message
     * @return the period
     */
    static long checkPeriod(long millis, String name) {
        if (millis < 0 || millis > Constants.MAXIMUM_PERIOD_MILLIS) {
            throw new IllegalArgumentException(name + ": " + String.format(
                Locale.ROOT,
                Messages.EXCEPTION_PERIOD_OUT_OF_RANGE,
                Constants.MAXIMUM_PERIOD_MILLIS + " milliseconds"));
        }
        return millis;
    }

    /**
     * The registry addresses the element reads, being every one that is
     * HTTPS, carries no user information and is not written as an IP
     * address the {@link AddressRule} refuses, as every address the element
     * fetches must be. Any other is
     * ignored with one warning, so the element is still built and works as
     * it does with no registry.
     * @param logger the logger to warn through
     * @return the addresses to read, in the order given
     */
    List<String> registriesToRead(Logger logger) {
        List<String> result = new ArrayList<>();
        for (String registry : registries) {
            if (DirectoryFetcher.isSafeUrl(registry)) {
                result.add(registry);
            } else {
                logger.warn(String.format(
                    Locale.ROOT,
                    Messages.LOG_REGISTRY_IGNORED,
                    DirectoryFetcher.loggableAddress(registry)));
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * The address as it is shown in a log, without any user information,
     * query or fragment, which can hold credentials.
     * @param url the address as configured
     * @return the address to show
     */
    static String shownAddress(String url) {
        if (url == null) {
            return "";
        }
        try {
            URI uri = new URI(url);
            if (uri.getHost() != null &&
                ("http".equalsIgnoreCase(uri.getScheme()) ||
                    "https".equalsIgnoreCase(uri.getScheme()))) {
                return uri.getScheme() + "://" + uri.getHost() +
                    (uri.getPort() < 0 ? "" : ":" + uri.getPort()) +
                    (uri.getRawPath() == null ? "" : uri.getRawPath());
            }
        } catch (URISyntaxException e) {
            // Cut as text below.
        }
        // Text that is not an address, and has an '@', gives no more than its
        // scheme. Any other is cut at the first '?' or '#'.
        if (url.indexOf('@') >= 0) {
            int scheme = url.indexOf("://");
            return scheme > 0 && url.substring(0, scheme)
                .matches("[A-Za-z][A-Za-z0-9+.-]*") ?
                url.substring(0, scheme) + "://..." : "...";
        }
        int query = url.indexOf('?');
        int fragment = url.indexOf('#');
        int end = query < 0 ? fragment :
            fragment < 0 ? query : Math.min(query, fragment);
        return end < 0 ? url : url.substring(0, end);
    }
}
