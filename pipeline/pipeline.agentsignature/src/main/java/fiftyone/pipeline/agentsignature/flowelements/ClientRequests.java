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

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Runs what the HTTP client does for a fetch on a thread of its own, and
 * waits for it no longer than the fetch's time limit. The client can be one
 * the application supplied, and one that doesn't stop at the limit then holds
 * up neither the fetch nor the message that logs it. It keeps its place among
 * the requests that may run at once until it returns.
 */
final class ClientRequests {

    /** How long a call waits for a place where every one is taken. */
    private static final long RETURN_MILLIS = 250;

    private final ExecutorService threads;
    private final int maximum;
    private final Semaphore places;

    /**
     * @param threads starts a thread for each request
     * @param maximum how many requests may run at once
     */
    ClientRequests(ExecutorService threads, int maximum) {
        this.threads = threads;
        this.maximum = Math.max(1, maximum);
        this.places = new Semaphore(this.maximum);
    }

    /**
     * Wait for the client to return from every call.
     * @param millis how long to wait at most
     * @return false where it had not returned from one by then
     */
    boolean awaitReturn(long millis) throws InterruptedException {
        if (places.tryAcquire(
            maximum, millis, TimeUnit.MILLISECONDS) == false) {
            return false;
        }
        places.release(maximum);
        return true;
    }

    /**
     * Run a call and give what it returns or throws.
     * @param call what the client does
     * @param late given what the call returned, or null where it threw, when
     *             the wait for it had already ended or was interrupted
     * @param deadline when the wait ends
     * @return what the call returned
     * @throws AbandonedException where the call hadn't returned in time
     * @throws DirectoryFetcher.NotStartedException where as many requests as
     * may run at once are running, the element has been closed, or another
     * fetch took the place of this one
     * @throws IOException where the call threw it
     */
    <T> T within(
        Callable<T> call,
        Consumer<T> late,
        DirectoryFetcher.Deadline deadline) throws IOException {
        CompletableFuture<T> result = new CompletableFuture<>();
        // Set by whichever comes first, the call's return or the wait's end.
        AtomicBoolean ended = new AtomicBoolean();
        IOException placeTaken = new DirectoryFetcher.NotStartedException(
            DirectoryFetcher.PLACE_TAKEN, false);
        deadline.whenEnded(() -> {
            if (ended.compareAndSet(false, true)) {
                result.completeExceptionally(placeTaken);
            }
        });
        if (takePlace(deadline) == false) {
            throw notStarted();
        }
        if (ended.get()) {
            places.release();
            throw placeTaken;
        }
        try {
            threads.execute(() -> run(call, late, result, ended));
        } catch (RuntimeException | OutOfMemoryError e) {
            places.release();
            throw notStarted();
        }
        try {
            try {
                return result.get(
                    deadline.remainingMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (ended.compareAndSet(false, true)) {
                    throw new AbandonedException(
                        "the fetch took longer than the time limit");
                }
                // It returned as the time ran out, so its result is there.
                return result.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (ended.compareAndSet(false, true) == false) {
                // The call returned first, so its result goes to late from
                // here, at once or as soon as the call's thread gives it.
                result.whenComplete((value, thrown) -> late.accept(value));
            }
            throw new AbandonedException("the fetch was interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new IllegalStateException(cause);
        }
    }

    /**
     * Take a place, waiting a moment for one where there is none, as the
     * client of a fetch that was ended returns soon after.
     */
    private boolean takePlace(DirectoryFetcher.Deadline deadline) {
        try {
            return places.tryAcquire(
                Math.min(deadline.remainingMillis(), RETURN_MILLIS),
                TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Run a task on a thread of its own, with no place among the requests,
     * and don't wait for it.
     * @return false where no thread could be started
     */
    boolean start(Runnable task) {
        try {
            threads.submit(task);
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            return false;
        }
    }

    private <T> void run(
        Callable<T> call,
        Consumer<T> late,
        CompletableFuture<T> result,
        AtomicBoolean ended) {
        T value = null;
        Throwable thrown = null;
        try {
            value = call.call();
        } catch (Throwable e) {
            // Given to the fetch, or dropped where the fetch has ended.
            thrown = e;
        }
        if (ended.compareAndSet(false, true) == false) {
            try {
                late.accept(value);
            } finally {
                places.release();
            }
            return;
        }
        // The place is free before the fetch goes on, so its next request
        // finds it.
        places.release();
        if (thrown == null) {
            result.complete(value);
        } else {
            result.completeExceptionally(thrown);
        }
    }

    private IOException notStarted() {
        return new DirectoryFetcher.NotStartedException(
            threads.isShutdown() ?
                Messages.ELEMENT_CLOSED :
                "too many key directory fetches are running",
            false);
    }

    /** Thrown where the wait for the client ended before it returned. */
    static final class AbandonedException
        extends DirectoryFetcher.FetchException {
        private static final long serialVersionUID = 1L;

        AbandonedException(String message) {
            super(message);
        }
    }
}
