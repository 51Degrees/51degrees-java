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

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wait for what the HTTP client does, where the thread that waits is
 * interrupted or the client's threads are stopped, as closing the element
 * does.
 */
public class ClientRequestsTests {

    /**
     * A call that returns just as the wait for it is interrupted has its
     * result given to late, which closes the connection it holds.
     */
    @Test
    public void resultOfACallThatReturnsAsTheWaitIsInterruptedGoesToLate()
        throws Exception {
        ExecutorService threads = Executors.newCachedThreadPool();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        List<String> late = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<IOException> thrown = new AtomicReference<>();
        ClientRequests requests = new ClientRequests(threads, 1);
        Thread waiting = new Thread(() -> {
            try {
                requests.within(
                    () -> {
                        started.countDown();
                        released.await();
                        return "response";
                    },
                    late::add,
                    DirectoryFetcher.Deadline.in(30000));
            } catch (IOException e) {
                thrown.set(e);
            }
        }) {
            // The wait marks its thread as interrupted before it ends, so
            // the call returns, and its thread finishes, between the two.
            @Override
            public void interrupt() {
                if (Thread.currentThread() == this) {
                    released.countDown();
                    threads.shutdown();
                    try {
                        threads.awaitTermination(20, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
                super.interrupt();
            }
        };
        waiting.start();
        assertTrue(started.await(20, TimeUnit.SECONDS));
        waiting.interrupt();
        waiting.join(30000);
        assertFalse(waiting.isAlive());
        assertEquals("the fetch was interrupted",
            thrown.get().getMessage());
        assertEquals(Collections.singletonList("response"),
            new ArrayList<>(late));
    }

    /** Once its threads are stopped, a call gives the close as its reason. */
    @Test
    public void callAfterTheThreadsStopSaysThatTheElementWasClosed() {
        ExecutorService threads = Executors.newCachedThreadPool();
        threads.shutdownNow();
        IOException thrown = assertThrows(IOException.class, () ->
            new ClientRequests(threads, 1).within(
                () -> "response",
                late -> { },
                DirectoryFetcher.Deadline.in(30000)));
        assertEquals("the element has been closed", thrown.getMessage());
    }

    /**
     * A call that returns after the wait was interrupted has its result
     * given to late once.
     */
    @Test
    public void resultOfACallThatReturnsAfterAnInterruptGoesToLateOnce()
        throws Exception {
        ExecutorService threads = Executors.newCachedThreadPool();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        List<String> late = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<IOException> thrown = new AtomicReference<>();
        ClientRequests requests = new ClientRequests(threads, 1);
        Thread waiting = new Thread(() -> {
            try {
                requests.within(
                    () -> {
                        started.countDown();
                        released.await();
                        return "response";
                    },
                    late::add,
                    DirectoryFetcher.Deadline.in(30000));
            } catch (IOException e) {
                thrown.set(e);
            }
        });
        waiting.start();
        assertTrue(started.await(20, TimeUnit.SECONDS));
        waiting.interrupt();
        waiting.join(20000);
        assertFalse(waiting.isAlive());
        assertEquals("the fetch was interrupted", thrown.get().getMessage());
        released.countDown();
        threads.shutdown();
        assertTrue(threads.awaitTermination(20, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList("response"),
            new ArrayList<>(late));
    }
}
