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

import org.slf4j.Logger;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.ToLongFunction;

/**
 * Reads one registry and the cards it lists. It has threads and a count of the
 * requests with the HTTP client of its own, so it takes none from the key
 * directories or from another registry.
 */
final class RegistryReader {

    /**
     * How long after the end of a fetch the read waits for the HTTP client to
     * return from it. A client that stops by itself returns at about the same
     * moment.
     */
    static final long GRACE_MILLIS = 1000;

    /**
     * The most host name lookups that the read leaves running. One can't be
     * stopped, so the read goes on past it.
     */
    static final int MAXIMUM_LOOKUPS = 4;

    /** Why the read ends where a fetch has not ended. */
    private static final String STILL_RUNNING =
        "an earlier fetch was still running";

    /** Why the read ends where host names are looked up. */
    private static final String LOOKUPS_RUNNING =
        "earlier host name lookups were still running";

    final DirectoryFetcher fetcher;
    private final ClientRequests requests;
    private final ThreadPoolExecutor lookups;
    private final ToLongFunction<String> fetchTimeoutOf;
    private final BooleanSupplier closing;
    private final Logger logger;

    /**
     * @param fetcher fetches the registry and its cards
     * @param requests counts what the HTTP client still has from the fetcher
     * @param lookups the threads that the fetcher looks host names up on
     * @param fetchTimeoutOf the time limit of a fetch, by its address
     * @param closing whether the element is closed
     * @param logger used for logging
     */
    RegistryReader(
        DirectoryFetcher fetcher,
        ClientRequests requests,
        ThreadPoolExecutor lookups,
        ToLongFunction<String> fetchTimeoutOf,
        BooleanSupplier closing,
        Logger logger) {
        this.fetcher = fetcher;
        this.requests = requests;
        this.lookups = lookups;
        this.fetchTimeoutOf = fetchTimeoutOf;
        this.closing = closing;
        this.logger = logger;
    }

    /**
     * Read the registry and the cards it lists, one after another, each within
     * a fetch timeout of its own, so a slow one doesn't keep the ones after it
     * from being fetched. The read goes on to the end of the list, however
     * long that takes. It ends early where the element is closed, where the
     * HTTP client has not returned from a fetch, and where as many host name
     * lookups run as it may leave. A message then says why, unless the element
     * was closed, and one gives how many cards could not be read. An address
     * that is listed again is fetched once and counts once.
     * @param registries the registries that are given the cards
     * @param registry the registry to read
     */
    void read(RegistrySet registries, RegistrySet.Registry registry) {
        try {
            String ended = whyTheReadEnds();
            if (ended != null) {
                fetcher.logRegistryFailure(registry.url, ended);
                return;
            }
            Set<String> listed;
            try {
                listed = new LinkedHashSet<>(
                    fetcher.fetchRegistry(registry.url, limit(registry.url)));
            } finally {
                registries.registryFetched(registry);
            }
            int notRead = listed.size();
            for (String cardUrl : listed) {
                ended = whyTheReadEnds();
                if (ended != null) {
                    break;
                }
                AgentCard card = fetcher.fetchCard(cardUrl, limit(cardUrl));
                if (card == null) {
                    continue;
                }
                notRead--;
                if (card.getJwksUri() != null &&
                    card.getJwksUri().isEmpty() == false) {
                    AgentCard first = registries.add(registry, card);
                    if (first != null) {
                        logIgnored(card, first);
                    }
                }
            }
            if (ended == null) {
                // The registry itself, or its last card, may be the fetch
                // that the client does not return from.
                ended = whyTheReadEnds();
            }
            if (ended != null && closing.getAsBoolean() == false) {
                fetcher.logReadEnded(registry.url, ended);
            }
            if (notRead > 0) {
                fetcher.logCardsNotRead(registry.url, notRead, listed.size());
            }
        } catch (RuntimeException exception) {
            // A registry that cannot be read costs a request nothing more
            // than the card Properties.
            fetcher.logRegistryFailure(
                registry.url, exception.getClass().getSimpleName());
        }
    }

    /** Write what is logged from now on at debug level. */
    void close() {
        fetcher.close();
    }

    private DirectoryFetcher.Deadline limit(String url) {
        return DirectoryFetcher.Deadline.in(fetchTimeoutOf.applyAsLong(url));
    }

    private void logIgnored(AgentCard card, AgentCard first) {
        if (logger.isDebugEnabled()) {
            logger.debug(String.format(
                Locale.ROOT,
                Messages.LOG_CARD_IGNORED,
                DirectoryFetcher.loggableAddress(card.getClientId()),
                DirectoryFetcher.loggableAddress(first.getClientId())));
        }
    }

    /** Why nothing more is fetched, or null where the read goes on. */
    private String whyTheReadEnds() {
        try {
            long graceEnd = System.nanoTime() +
                TimeUnit.MILLISECONDS.toNanos(GRACE_MILLIS);
            String ended = closing.getAsBoolean() ||
                requests.awaitReturn(GRACE_MILLIS) ? null : STILL_RUNNING;
            while (closing.getAsBoolean() == false &&
                lookups.getActiveCount() >= MAXIMUM_LOOKUPS) {
                if (graceEnd - System.nanoTime() <= 0) {
                    ended = ended == null ? LOOKUPS_RUNNING : ended;
                    break;
                }
                Thread.sleep(10);
            }
            if (closing.getAsBoolean() == false) {
                return ended;
            }
        } catch (InterruptedException e) {
            // Only closing the element interrupts the read.
            Thread.currentThread().interrupt();
        }
        return "the element was closed before it was read";
    }
}
