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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Holds the key directories that have been fetched, bounded by their number
 * and by the memory they take. To keep within both, addresses that have not
 * given keys are dropped first, down to a share of the places that is kept
 * for them, and those being fetched go after the others. Then a site with more
 * than half of the places loses its least recently used one, or where there is
 * none, the least recently used of all goes.
 * <p>
 * A request waits for a fetch only for the wait budget. When the budget
 * runs out the request reports the Timeout status while the fetch keeps
 * running, so that the next request from the same agent finds the result.
 * Every request that arrives while a fetch runs waits on that one fetch,
 * so a burst of first requests from one agent causes one fetch. No network
 * call is made while a lock is held.
 */
final class DirectoryCache implements AutoCloseable {

    /** What a lookup produced. */
    enum Outcome {
        /** An entry was available, whether it holds keys or a failure. */
        RESOLVED,
        /**
         * The fetch had not finished when the wait budget ran out. The
         * fetch keeps running, so a later request finds the result.
         */
        PENDING
    }

    /**
     * The longest a request waits at a time before it checks again whether
     * its Flow Data has been stopped.
     */
    private static final long STOP_CHECK_MILLIS = 20;

    /** Held while the slots or the bytes counted for them are used. */
    private final Object lock = new Object();
    /** The slots by document key. */
    private final Map<String, DirectorySlot> slots = new HashMap<>();
    /** The slots that have not given keys, in the order to drop them. */
    private final SiteQueue<DirectorySlot> withoutKeys;
    /** Those of them whose fetch is running. */
    private final SiteQueue<DirectorySlot> fetching;
    /** The slots that have given keys, in the order to drop them. */
    private final SiteQueue<DirectorySlot> withKeys;
    /** The sum of the bytes counted for each slot in the map. */
    private long heldBytes = 0;
    private final int maxSlots;
    /** How many slots without keys stay while others are dropped. */
    private final int maxWithoutKeys;
    private final long maxBytes;
    private final DirectoryFetcher fetcher;
    /**
     * Gives the time that the age of an entry is measured by, which setting
     * the system clock does not change.
     */
    private final LongSupplier nanoTime;
    private final long lifetimeMillis;
    private final long negativeLifetimeMillis;
    private final long fetchTimeoutMillis;
    private final FetchPlaces places;
    private final ExecutorService executor;
    private final AtomicInteger fetchCount = new AtomicInteger();
    private volatile boolean closed = false;

    /**
     * Construct a cache.
     * @param fetcher the fetcher to obtain keys with
     * @param nanoTime gives System.nanoTime, which the tests replace
     * @param size the number of directories to hold
     * @param maxBytes the most memory the directories held may take, by the
     *                 count of {@link HeldBytes}
     * @param lifetimeMillis how long a fetched directory is reused for
     * @param negativeLifetimeMillis how long a failed fetch is remembered
     * @param fetchTimeoutMillis the time limit on a single fetch, where zero
     *                           fails at once
     * @param places the places the fetches take while they run
     * @param executor runs the fetches, so that no request thread makes a
     *                 network call
     */
    DirectoryCache(
        DirectoryFetcher fetcher,
        LongSupplier nanoTime,
        int size,
        long maxBytes,
        long lifetimeMillis,
        long negativeLifetimeMillis,
        long fetchTimeoutMillis,
        FetchPlaces places,
        ExecutorService executor) {
        this.fetcher = fetcher;
        this.nanoTime = nanoTime;
        this.lifetimeMillis = lifetimeMillis;
        this.negativeLifetimeMillis = negativeLifetimeMillis;
        this.fetchTimeoutMillis = fetchTimeoutMillis;
        this.places = places;
        this.executor = executor;
        // An entry is not dropped for its age, because one that is dropped
        // cannot be served while a fresh copy is fetched. A stale directory
        // keeps working until its replacement arrives.
        this.maxSlots = Math.max(1, size);
        this.maxWithoutKeys = Math.max(1, maxSlots / 10);
        this.withoutKeys = new SiteQueue<>(Math.max(1, maxWithoutKeys / 2));
        this.fetching = new SiteQueue<>(Math.max(1, maxWithoutKeys / 2));
        this.withKeys = new SiteQueue<>(Math.max(1, maxSlots / 2));
        this.maxBytes = maxBytes;
    }

    /** @return the number of fetches that have been started */
    int getFetchCount() {
        return fetchCount.get();
    }

    /**
     * The result of a lookup: the outcome, and the entry when there is one.
     */
    static final class Result {
        private final Outcome outcome;
        private final DirectoryEntry entry;

        Result(Outcome outcome, DirectoryEntry entry) {
            this.outcome = outcome;
            this.entry = entry;
        }

        Outcome getOutcome() {
            return outcome;
        }

        DirectoryEntry getEntry() {
            return entry;
        }
    }

    /**
     * Obtain the keys the given Signature-Agent member leads to.
     * @param agent the Signature-Agent member
     * @param shown gives the member's address as the log has it, worked out
     *              with the request's Flow Data on the request's own thread.
     *              Only a log entry uses it
     * @param stopped true once the request that is waiting has been
     *                abandoned
     * @param waitEnd the System.nanoTime at which the request's wait
     *                budget ends, which every wait of the request shares
     * @return the outcome, with the entry found unless the outcome is
     * PENDING
     */
    Result lookup(
        SignatureAgentEntry agent,
        Supplier<String> shown,
        BooleanSupplier stopped,
        long waitEnd) {
        if (agent.getInlineDirectory() != null) {
            // The agent carried the directory in the header itself, so
            // there is nothing to fetch and nothing to cache.
            return new Result(
                Outcome.RESOLVED,
                fetcher.readInline(shown, agent.getInlineDirectory()));
        }
        DirectorySlot slot = getSlot(agent.getKeyUrl(), agent.getType());
        DirectoryEntry entry = slot.resolve(shown, stopped, waitEnd);
        return entry == null ?
            new Result(Outcome.PENDING, null) :
            new Result(Outcome.RESOLVED, entry);
    }

    private DirectorySlot getSlot(final String url, final String type) {
        // The key carries the member type as well as the address, because
        // what a fetch does with the address depends on the type, and the
        // sender writes both. Keyed on the address alone, a request naming
        // another agent's key address under the wrong type would cache a
        // failure that then answers the real agent's requests.
        String key = DirectoryFetcher.documentKey(type, url);
        // Every thread that asks for the same key while its slot is held
        // gets the same slot, so only that slot's fetch is started.
        synchronized (lock) {
            DirectorySlot slot = slots.get(key);
            if (slot == null) {
                slot = new DirectorySlot(key, url, type);
                slots.put(key, slot);
                slot.queue().use(slot.site, slot);
                count(slot, slot.emptyBytes);
            } else {
                slot.queue().use(slot.site, slot);
            }
            return slot;
        }
    }

    /**
     * Count what a slot holds now that its fetch has finished. The slot
     * becomes the most recently used. One that was dropped while the fetch
     * ran is not put back.
     * @param hasKeys whether the slot has given keys
     */
    private void recount(DirectorySlot slot, long bytes, boolean hasKeys) {
        synchronized (lock) {
            if (slots.get(slot.key) == slot) {
                slot.queue().remove(slot.site, slot);
                slot.hasKeys = hasKeys;
                slot.running = false;
                slot.queue().use(slot.site, slot);
                count(slot, bytes);
            }
        }
    }

    /**
     * Set the bytes counted for a slot in the map, then drop slots until
     * the rest are within both limits. A slot over the limit on its own is
     * the one dropped. The caller holds the lock.
     */
    private void count(DirectorySlot slot, long bytes) {
        heldBytes += bytes - slot.countedBytes;
        slot.countedBytes = bytes;
        if (bytes > maxBytes) {
            drop(slot);
        }
        while (slots.size() > maxSlots || heldBytes > maxBytes) {
            drop(toDrop(slot));
        }
    }

    /**
     * The slot to drop, being the one just counted only where it is the only
     * one. The caller holds the lock.
     */
    private DirectorySlot toDrop(DirectorySlot counted) {
        boolean tooManyWithoutKeys =
            withoutKeys.size() + fetching.size() > maxWithoutKeys;
        DirectorySlot known = withKeys.first();
        if (tooManyWithoutKeys == false && known != null &&
            known != counted) {
            return known;
        }
        for (DirectorySlot slot : Arrays.asList(
            withoutKeys.first(), fetching.first(), known)) {
            if (slot != null && slot != counted) {
                return slot;
            }
        }
        return counted;
    }

    /** Note whether the fetch of a slot is running. */
    private void setRunning(DirectorySlot slot, boolean running) {
        synchronized (lock) {
            if (slots.get(slot.key) == slot && slot.running != running) {
                slot.queue().remove(slot.site, slot);
                slot.running = running;
                slot.queue().use(slot.site, slot);
            }
        }
    }

    private void drop(DirectorySlot slot) {
        slots.remove(slot.key);
        slot.queue().remove(slot.site, slot);
        heldBytes -= slot.countedBytes;
    }

    /**
     * Count the fetch and run it on the executor, so that the request
     * thread that asked for it only waits.
     * @param slot the slot the fetch is for
     * @param shown the address as the log has it for the request that
     *              starts the fetch
     */
    private CompletableFuture<DirectoryEntry> start(
        DirectorySlot slot,
        String url,
        String type,
        String shown) {
        CompletableFuture<DirectoryEntry> started = null;
        DirectoryFetcher.Deadline deadline =
            DirectoryFetcher.Deadline.in(fetchTimeoutMillis);
        FetchPlaces.Place place = places.take(slot.site, deadline);
        if (place != null) {
            try {
                setRunning(slot, true);
                started = CompletableFuture.supplyAsync(
                    () -> {
                        // The result is counted, and the place is free,
                        // before any request can read it.
                        try {
                            DirectoryEntry entry =
                                load(url, type, shown, deadline);
                            slot.finished(entry);
                            return entry;
                        } finally {
                            places.giveBack(place);
                            setRunning(slot, false);
                        }
                    }, executor);
            } catch (RuntimeException | OutOfMemoryError e) {
                places.giveBack(place);
                setRunning(slot, false);
            }
        }
        if (started == null) {
            // There was no place for the fetch, or the element is closed, or
            // a thread couldn't be started. Either way the request reports
            // Unverified, as one whose fetch fails does, and nothing reaches
            // the Pipeline. The entry is not remembered, so the next request
            // for this agent tries again.
            String reason = closed ?
                Messages.ELEMENT_CLOSED :
                "too many key directory fetches have started";
            fetcher.logNotFetched(url, shown, reason);
            CompletableFuture<DirectoryEntry> failed = new CompletableFuture<>();
            failed.complete(DirectoryEntry.notRemembered(reason));
            return failed;
        }
        fetchCount.incrementAndGet();
        return started;
    }

    private DirectoryEntry load(
        String url,
        String type,
        String shown,
        DirectoryFetcher.Deadline deadline) {
        try {
            return fetcher.fetch(url, type, shown, deadline);
        } catch (RuntimeException exception) {
            // The catch is deliberately broad. Whatever goes wrong becomes
            // an entry saying the directory could not be obtained, which
            // reads as Unverified rather than as evidence against the
            // agent, and nothing an agent sends throws into the Pipeline.
            return DirectoryEntry.failed(nanoTime.getAsLong(),
                exception.getMessage() == null ?
                    exception.getClass().getSimpleName() :
                    exception.getMessage());
        }
    }

    @Override
    public void close() {
        closed = true;
        synchronized (lock) {
            for (DirectorySlot slot : slots.values()) {
                slot.queue().remove(slot.site, slot);
            }
            slots.clear();
            heldBytes = 0;
        }
    }

    /**
     * A fetch that is started the first time it is asked for, and only
     * once, however many threads ask.
     */
    private static final class LazyFetch {
        private final Function<String, CompletableFuture<DirectoryEntry>> loader;
        private volatile CompletableFuture<DirectoryEntry> value;

        LazyFetch(Function<String, CompletableFuture<DirectoryEntry>> loader) {
            this.loader = loader;
        }

        boolean isStarted() {
            return value != null;
        }

        /**
         * Start the fetch where none has.
         * @param shown gives the address as the log has it, asked for only
         *              where the fetch hasn't started
         * @return true where this call started it
         */
        boolean start(Supplier<String> shown) {
            if (value != null) {
                return false;
            }
            String address = shown.get();
            // The loader only hands the fetch to the executor, so the lock
            // is never held across a network call.
            synchronized (this) {
                if (value != null) {
                    return false;
                }
                value = loader.apply(address);
                return true;
            }
        }

        /**
         * @param shown as for start
         * @return the fetch, started where it hadn't been
         */
        CompletableFuture<DirectoryEntry> get(Supplier<String> shown) {
            start(shown);
            return value;
        }
    }

    /**
     * One agent's key directory, together with whatever fetch of it is
     * running or has finished.
     */
    private final class DirectorySlot {
        private final Function<String, CompletableFuture<DirectoryEntry>> loader;
        private final AtomicReference<LazyFetch> current;
        private volatile DirectoryEntry lastSuccess;
        private final String key;
        private final String site;
        /** Whether it has given keys, used only under the lock. */
        private boolean hasKeys = false;
        /** Whether its fetch is running, used only under the lock. */
        private boolean running = false;
        /** The bytes counted for the slot with no fetch finished. */
        private final long emptyBytes;
        /** The bytes counted for the slot, used only under the lock. */
        private long countedBytes = 0;

        DirectorySlot(String key, String url, String type) {
            this.key = key;
            this.site = Site.of(hostOf(url));
            this.emptyBytes = HeldBytes.ofSlot(key, url);
            this.loader = shown -> start(this, url, type, shown);
            this.current = new AtomicReference<>(new LazyFetch(loader));
        }

        /** The queue the slot is in. The caller holds the lock. */
        private SiteQueue<DirectorySlot> queue() {
            return hasKeys ? withKeys : running ? fetching : withoutKeys;
        }

        /**
         * Take the result of a fetch and count what the slot now holds. A
         * slot has one fetch running at a time.
         */
        void finished(DirectoryEntry entry) {
            if (entry.isSuccess()) {
                lastSuccess = entry;
            }
            DirectoryEntry known = lastSuccess;
            recount(this, emptyBytes + HeldBytes.of(entry) +
                (known == null || known == entry ? 0 : HeldBytes.of(known)),
                known != null);
        }

        /**
         * Produce the entry to answer a request with, starting or
         * refreshing the fetch when one is needed.
         * @return the entry, or null when the fetch had not finished within
         * the wait budget
         */
        DirectoryEntry resolve(
            Supplier<String> shown,
            BooleanSupplier stopped,
            long waitEnd) {
            LazyFetch lazy = current.get();
            if (lazy.isStarted() == false && stopped.getAsBoolean()) {
                // The request has already been abandoned, so starting a
                // fetch for it would be work nobody is waiting for.
                return null;
            }
            boolean started = lazy.start(shown);
            CompletableFuture<DirectoryEntry> task = lazy.get(shown);
            if (started || task.isDone() == false) {
                // The request that starts a fetch answers from it, whatever
                // its age.
                return waitFor(lazy, shown, stopped, waitEnd);
            }
            DirectoryEntry entry = readResult(task);
            long limit = entry.isSuccess() ?
                shorter(lifetimeMillis, entry.getMaxAgeMillis()) :
                negativeLifetimeMillis;
            if (entry.isYoungerThan(limit, nanoTime.getAsLong())) {
                return answer(entry);
            }
            startRefresh(lazy, shown);
            if (entry.isSuccess() && stillUsable(entry)) {
                // Answer from what is already known while the fresh copy
                // is fetched, for up to two lifetimes from that fetch. The
                // protocol draft is explicit that a directory that fails to
                // resolve must not throw away a key that is already held.
                return entry;
            }
            DirectoryEntry known = lastSuccess;
            if (stillUsable(known)) {
                return known;
            }
            return waitFor(current.get(), shown, stopped, waitEnd);
        }

        private DirectoryEntry waitFor(
            LazyFetch lazy,
            Supplier<String> shown,
            BooleanSupplier stopped,
            long waitEnd) {
            // A set of keys already held answers at once, without waiting.
            // This serves every request that arrives while a refresh of a
            // stale directory is still running.
            DirectoryEntry known = lastSuccess;
            if (stillUsable(known)) {
                return known;
            }
            CompletableFuture<DirectoryEntry> task = lazy.get(shown);
            boolean completed = false;
            try {
                while (true) {
                    long left = TimeUnit.NANOSECONDS.toMillis(
                        waitEnd - System.nanoTime());
                    if (left <= 0) {
                        completed = task.isDone();
                        break;
                    }
                    if (stopped.getAsBoolean()) {
                        break;
                    }
                    try {
                        task.get(Math.min(left, STOP_CHECK_MILLIS),
                            TimeUnit.MILLISECONDS);
                        completed = true;
                        break;
                    } catch (TimeoutException e) {
                        // Not finished yet, so check the stop and wait on.
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                completed = false;
            } catch (ExecutionException e) {
                // The task has finished, so let readResult turn the failure
                // into an entry.
                completed = true;
            }
            if (completed == false) {
                // The fetch is left running so that the next request from
                // this agent finds the result.
                return null;
            }
            DirectoryEntry entry = readResult(task);
            return answer(entry);
        }

        /**
         * Read the result of a fetch that has finished. The loader turns
         * every failure it can see into an entry, so a failed task means
         * something threw where nothing was expected to. That failure is
         * not remembered, so the next request starts a fresh fetch rather
         * than being held to the negative lifetime.
         */
        private DirectoryEntry readResult(CompletableFuture<DirectoryEntry> task) {
            try {
                DirectoryEntry entry = task.getNow(null);
                if (entry != null) {
                    return entry;
                }
            } catch (RuntimeException e) {
                // Fall through to the failure below.
            }
            return DirectoryEntry.notRemembered(
                "the fetch did not complete");
        }

        /**
         * Whether a set of keys obtained earlier may still answer. Keys held
         * on to while a refresh keeps failing are given one further
         * lifetime and no more, because taking a directory offline is how
         * an agent withdraws a key that has been stolen.
         */
        private boolean stillUsable(DirectoryEntry known) {
            if (known == null) {
                return false;
            }
            long twice = lifetimeMillis > Long.MAX_VALUE / 2 ?
                Long.MAX_VALUE : lifetimeMillis * 2;
            return known.isYoungerThan(twice, nanoTime.getAsLong());
        }

        private DirectoryEntry answer(DirectoryEntry entry) {
            if (entry.isSuccess()) {
                return entry;
            }
            DirectoryEntry known = lastSuccess;
            return stillUsable(known) ? known : entry;
        }

        private void startRefresh(
            LazyFetch observed,
            Supplier<String> shown) {
            current.compareAndSet(observed, new LazyFetch(loader));
            // Whichever thread won the exchange, the current fetch is the
            // one to start, and starting one already running does nothing.
            current.get().get(shown);
        }
    }

    private static String hostOf(String url) {
        try {
            return new URI(url).getHost();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static long shorter(long lifetime, Long maxAge) {
        if (maxAge != null && maxAge < lifetime) {
            return maxAge;
        }
        return lifetime;
    }
}
