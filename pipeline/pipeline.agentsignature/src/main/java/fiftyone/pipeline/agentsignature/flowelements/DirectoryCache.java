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

import fiftyone.caching.LruPutCache;
import fiftyone.caching.PutCache;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Holds the key directories that have been fetched, bounded so that an
 * agent cannot fill memory by sending a different Signature-Agent value on
 * every request.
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

    private final PutCache<String, DirectorySlot> cache;
    private final DirectoryFetcher fetcher;
    private final Supplier<Instant> clock;
    private final long lifetimeMillis;
    private final long negativeLifetimeMillis;
    private final long fetchTimeoutMillis;
    private final ExecutorService executor;
    private final AtomicInteger fetchCount = new AtomicInteger();
    private volatile boolean closed = false;

    /**
     * Construct a cache.
     * @param fetcher the fetcher to obtain keys with
     * @param clock the source of the current time, which the tests replace
     * @param size the number of directories to hold
     * @param lifetimeMillis how long a fetched directory is reused for
     * @param negativeLifetimeMillis how long a failed fetch is remembered
     * @param fetchTimeoutMillis the time limit on a single fetch, where zero
     *                           fails at once
     * @param concurrency the number of threads the cache is built to serve
     *                    at once
     * @param executor runs the fetches, so that no request thread makes a
     *                 network call
     */
    DirectoryCache(
        DirectoryFetcher fetcher,
        Supplier<Instant> clock,
        int size,
        long lifetimeMillis,
        long negativeLifetimeMillis,
        long fetchTimeoutMillis,
        int concurrency,
        ExecutorService executor) {
        this.fetcher = fetcher;
        this.clock = clock;
        this.lifetimeMillis = lifetimeMillis;
        this.negativeLifetimeMillis = negativeLifetimeMillis;
        this.fetchTimeoutMillis = fetchTimeoutMillis;
        this.executor = executor;
        // The lifetime is not given to the cache, because an entry the
        // cache drops cannot be served while a fresh copy is fetched. This
        // class ages entries itself so that a stale directory keeps working
        // until its replacement arrives.
        //
        // The concurrency is held at or below the size because the cache
        // splits its room evenly across that many lists and never lets a
        // list hold nothing, so a concurrency above the size would hold
        // more directories than the size asks for.
        int bounded = Math.max(1, size);
        this.cache = new LruPutCache.Builder()
            .setUpdateExisting(false)
            .setConcurrency(Math.max(1, Math.min(concurrency, bounded)))
            .build(null, bounded);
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
     * @param stopped true once the request that is waiting has been
     *                abandoned
     * @param waitEnd the System.nanoTime at which the request's wait
     *                budget ends, which every wait of the request shares
     * @return the outcome, with the entry found unless the outcome is
     * PENDING
     */
    Result lookup(
        SignatureAgentEntry agent,
        BooleanSupplier stopped,
        long waitEnd) {
        if (agent.getInlineDirectory() != null) {
            // The agent carried the directory in the header itself, so
            // there is nothing to fetch and nothing to cache.
            return new Result(
                Outcome.RESOLVED,
                fetcher.readInline(agent.getValue(), agent.getInlineDirectory()));
        }
        DirectorySlot slot = getSlot(agent.getKeyUrl(), agent.getType());
        DirectoryEntry entry = slot.resolve(stopped, waitEnd);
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
        // The cache does not replace an entry that is already there, so
        // every thread that races here reads back the same slot and only
        // that slot's fetch is started. The entry put in can also be
        // evicted before the read back when more agents are active than
        // the cache holds, which is why the read back is checked and tried
        // again rather than assumed.
        for (int attempt = 0; attempt < 3; attempt++) {
            DirectorySlot slot = cache.get(key);
            if (slot != null) {
                return slot;
            }
            cache.put(key, new DirectorySlot(() -> start(url, type)));
            slot = cache.get(key);
            if (slot != null) {
                return slot;
            }
        }
        // Under this much pressure the entry cannot be kept at all, so this
        // request gets a slot of its own, whose fetch serves only it.
        return new DirectorySlot(() -> start(url, type));
    }

    /**
     * Count the fetch and run it on the executor, so that the request
     * thread that asked for it only waits.
     */
    private CompletableFuture<DirectoryEntry> start(String url, String type) {
        CompletableFuture<DirectoryEntry> started;
        try {
            started = CompletableFuture.supplyAsync(
                () -> load(url, type), executor);
        } catch (RuntimeException | OutOfMemoryError e) {
            // The executor refuses a fetch once as many are running as it
            // allows, or once the element is closed, and a thread that
            // can't be started throws an error. Either way the request
            // reports Unverified, as one whose fetch fails does, and
            // nothing reaches the Pipeline. The entry is dated at the start
            // of 1970, so it counts as old at once and is not remembered:
            // the next request for this agent tries again.
            String reason = closed ?
                "the element has been closed" :
                "too many key directory fetches are running";
            fetcher.logNotFetched(url, reason);
            CompletableFuture<DirectoryEntry> failed = new CompletableFuture<>();
            failed.complete(DirectoryEntry.failed(Instant.EPOCH, reason));
            return failed;
        }
        fetchCount.incrementAndGet();
        return started;
    }

    private DirectoryEntry load(String url, String type) {
        try {
            return fetcher.fetch(url, type, fetchTimeoutMillis);
        } catch (RuntimeException exception) {
            // The catch is deliberately broad. Whatever goes wrong becomes
            // an entry saying the directory could not be obtained, which
            // reads as Unverified rather than as evidence against the
            // agent, and nothing an agent sends throws into the Pipeline.
            return DirectoryEntry.failed(clock.get(),
                exception.getMessage() == null ?
                    exception.getClass().getSimpleName() :
                    exception.getMessage());
        }
    }

    @Override
    public void close() throws IOException {
        if (closed == false) {
            closed = true;
            cache.close();
        }
    }

    /**
     * The milliseconds from one time to another, held to the range of a
     * long.
     */
    private static long millisBetween(Instant from, Instant to) {
        try {
            return Duration.between(from, to).toMillis();
        } catch (ArithmeticException e) {
            return from.isBefore(to) ? Long.MAX_VALUE : Long.MIN_VALUE;
        }
    }

    /**
     * A fetch that is started the first time it is asked for, and only
     * once, however many threads ask.
     */
    private static final class LazyFetch {
        private final Supplier<CompletableFuture<DirectoryEntry>> loader;
        private volatile CompletableFuture<DirectoryEntry> value;

        LazyFetch(Supplier<CompletableFuture<DirectoryEntry>> loader) {
            this.loader = loader;
        }

        boolean isStarted() {
            return value != null;
        }

        CompletableFuture<DirectoryEntry> get() {
            CompletableFuture<DirectoryEntry> result = value;
            if (result == null) {
                // The loader only hands the fetch to the executor, so the
                // lock is never held across a network call.
                synchronized (this) {
                    result = value;
                    if (result == null) {
                        result = loader.get();
                        value = result;
                    }
                }
            }
            return result;
        }
    }

    /**
     * One agent's key directory, together with whatever fetch of it is
     * running or has finished.
     */
    private final class DirectorySlot {
        private final Supplier<CompletableFuture<DirectoryEntry>> loader;
        private final AtomicReference<LazyFetch> current;
        private volatile DirectoryEntry lastSuccess;

        DirectorySlot(Supplier<CompletableFuture<DirectoryEntry>> loader) {
            this.loader = loader;
            this.current = new AtomicReference<>(new LazyFetch(loader));
        }

        /**
         * Produce the entry to answer a request with, starting or
         * refreshing the fetch when one is needed.
         * @return the entry, or null when the fetch had not finished within
         * the wait budget
         */
        DirectoryEntry resolve(BooleanSupplier stopped, long waitEnd) {
            LazyFetch lazy = current.get();
            if (lazy.isStarted() == false && stopped.getAsBoolean()) {
                // The request has already been abandoned, so starting a
                // fetch for it would be work nobody is waiting for.
                return null;
            }
            CompletableFuture<DirectoryEntry> task = lazy.get();
            if (task.isDone() == false) {
                return waitFor(lazy, stopped, waitEnd);
            }
            DirectoryEntry entry = readResult(task);
            remember(entry);
            long limit = entry.isSuccess() ?
                shorter(lifetimeMillis, entry.getMaxAgeMillis()) :
                negativeLifetimeMillis;
            if (millisBetween(entry.getFetchedAt(), clock.get()) < limit) {
                return answer(entry);
            }
            startRefresh(lazy);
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
            return waitFor(current.get(), stopped, waitEnd);
        }

        private DirectoryEntry waitFor(
            LazyFetch lazy,
            BooleanSupplier stopped,
            long waitEnd) {
            // A set of keys already held answers at once, without waiting.
            // This serves every request that arrives while a refresh of a
            // stale directory is still running.
            DirectoryEntry known = lastSuccess;
            if (stillUsable(known)) {
                return known;
            }
            CompletableFuture<DirectoryEntry> task = lazy.get();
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
            remember(entry);
            return answer(entry);
        }

        /**
         * Read the result of a fetch that has finished. The loader turns
         * every failure it can see into an entry, so a failed task means
         * something threw where nothing was expected to. An entry dated at
         * the start of 1970 counts as old at once, so the next request
         * starts a fresh fetch rather than being held to the negative
         * lifetime.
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
            return DirectoryEntry.failed(
                Instant.EPOCH, "the fetch did not complete");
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
            return millisBetween(known.getFetchedAt(), clock.get()) < twice;
        }

        private void remember(DirectoryEntry entry) {
            if (entry.isSuccess()) {
                lastSuccess = entry;
            }
        }

        private DirectoryEntry answer(DirectoryEntry entry) {
            if (entry.isSuccess()) {
                return entry;
            }
            DirectoryEntry known = lastSuccess;
            return stillUsable(known) ? known : entry;
        }

        private void startRefresh(LazyFetch observed) {
            current.compareAndSet(observed, new LazyFetch(loader));
            // Whichever thread won the exchange, the current fetch is the
            // one to start, and starting one already running does nothing.
            current.get().get();
        }
    }

    private static long shorter(long lifetime, Long maxAge) {
        if (maxAge != null && maxAge < lifetime) {
            return maxAge;
        }
        return lifetime;
    }
}
