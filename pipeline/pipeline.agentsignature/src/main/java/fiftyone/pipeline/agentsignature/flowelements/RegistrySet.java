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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The registries of agent cards, in the order they were configured. Each is
 * read on its own.
 */
final class RegistrySet {

    /**
     * How long a registry and a card are kept for, each from the end of its
     * own fetch.
     */
    static final long LIFETIME_NANOS = TimeUnit.HOURS.toNanos(1);

    /** How often a request that waits looks whether it was stopped. */
    private static final long STOP_CHECK_MILLIS = 20;

    private final LongSupplier nanoTime;
    private final long waitNanos;
    private final List<Registry> all = new ArrayList<>();

    /**
     * @param nanoTime gives System.nanoTime, which the tests replace
     * @param waitMillis how long from the start of a read requests may wait
     *                   for a card
     */
    RegistrySet(LongSupplier nanoTime, long waitMillis) {
        this.nanoTime = nanoTime;
        this.waitNanos = TimeUnit.MILLISECONDS.toNanos(waitMillis);
    }

    /**
     * One registry and the cards it gave, by the address of their keys. The
     * lock of the set guards what can change.
     */
    static final class Registry {
        final String url;
        final RegistryReader reader;

        private boolean read = false;
        private boolean reading = false;
        /** When requests stop waiting for the newest read. */
        private long waitsEnd;
        /** When the last fetch of the registry ended. */
        private long fetched;
        private Map<String, KeptCard> cards = new HashMap<>();
        /** The cards of the read before, while the newest runs. */
        private Map<String, KeptCard> before = new HashMap<>();

        Registry(String url, RegistryReader reader) {
            this.url = url;
            this.reader = reader;
        }
    }

    /** A card and when its fetch ended. */
    private static final class KeptCard {
        private final AgentCard card;
        private final long fetched;

        KeptCard(AgentCard card, long fetched) {
            this.card = card;
            this.fetched = fetched;
        }
    }

    /**
     * Add a registry after those there are. Only the constructor of the
     * element does.
     */
    synchronized void add(Registry registry) {
        all.add(registry);
    }

    synchronized List<Registry> getAll() {
        return new ArrayList<>(all);
    }

    /**
     * Start a read of every registry that was never read, or whose last fetch
     * ended an hour ago, unless one runs already. Where a read cannot be
     * started, the registry stays as it was.
     * @param start starts the read of a registry on another thread, which
     *              calls {@link #end(Registry)} at its end
     */
    synchronized void startDue(Consumer<Registry> start) {
        long now = nanoTime.getAsLong();
        for (Registry registry : all) {
            if (registry.reading ||
                (registry.read && inItsHour(registry.fetched, now))) {
                continue;
            }
            start.accept(registry);
            registry.read = true;
            registry.reading = true;
            registry.waitsEnd = System.nanoTime() + waitNanos;
            // Where the read makes no fetch, the hour is from its start.
            registry.fetched = now;
            registry.before = registry.cards;
            registry.cards = new HashMap<>();
        }
    }

    /** Say that the fetch of a registry has ended. */
    synchronized void registryFetched(Registry registry) {
        registry.fetched = nanoTime.getAsLong();
    }

    /**
     * Make a card usable whose fetch has ended, under the address of its
     * keys. Where a card listed before it in the registry names the same
     * keys, that one stands.
     * @return the card that stands, or null where it is this one
     */
    synchronized AgentCard add(Registry registry, AgentCard card) {
        KeptCard first = registry.cards.putIfAbsent(
            card.getJwksUri(), new KeptCard(card, nanoTime.getAsLong()));
        notifyAll();
        return first == null ? null : first.card;
    }

    /** End the read of a registry, so only the cards it gave are used. */
    synchronized void end(Registry registry) {
        registry.reading = false;
        registry.before = new HashMap<>();
        notifyAll();
    }

    /**
     * Find the card for the keys at an address, from the first registry that
     * has one in its hour. Where none has and a registry is being read, wait
     * for it until the request's wait budget ends, until requests may wait
     * no more for the read that started last, or until every read ends.
     * @param keyUrl the address of the keys
     * @param waitEnd the end of the wait budget, by System.nanoTime
     * @param stopped whether the request was stopped
     * @return the card, or null where there is none
     */
    synchronized AgentCard find(
        String keyUrl,
        long waitEnd,
        BooleanSupplier stopped) throws InterruptedException {
        AgentCard card = kept(keyUrl);
        long start = System.nanoTime();
        // How long from start the request waits, set by the reads that run
        // as it starts to wait.
        long wait = Math.min(waitEnd - start, longestWait(start));
        while (card == null && isReading() && stopped.getAsBoolean() == false) {
            long left = TimeUnit.NANOSECONDS.toMillis(
                wait - (System.nanoTime() - start));
            if (left <= 0) {
                break;
            }
            wait(Math.min(left, STOP_CHECK_MILLIS));
            card = kept(keyUrl);
        }
        return card;
    }

    private AgentCard kept(String keyUrl) {
        long now = nanoTime.getAsLong();
        for (Registry registry : all) {
            KeptCard kept = registry.cards.get(keyUrl);
            if (kept == null) {
                kept = registry.before.get(keyUrl);
            }
            if (kept != null && inItsHour(kept.fetched, now)) {
                return kept.card;
            }
        }
        return null;
    }

    /**
     * How long from now requests may wait for a card, by the read that started
     * last.
     */
    synchronized long longestWait(long now) {
        long longest = 0;
        for (Registry registry : all) {
            if (registry.reading) {
                longest = Math.max(longest, registry.waitsEnd - now);
            }
        }
        return longest;
    }

    synchronized boolean isReading() {
        for (Registry registry : all) {
            if (registry.reading) {
                return true;
            }
        }
        return false;
    }

    private static boolean inItsHour(long fetched, long now) {
        return now - fetched < LIFETIME_NANOS;
    }
}
