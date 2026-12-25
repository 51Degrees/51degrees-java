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
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A host name lookup that can't start, because its bound is full, or that
 * doesn't finish within the fetch's time limit, fails the fetch the same
 * way a fetch the bound refuses does: with no request made, and dated at
 * the start of 1970, so the failure is not remembered and the agent's next
 * request tries again.
 */
public class LookupBoundTests {

    private static final String DIRECTORY =
        RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL;

    private static DirectoryFetcher fetcher(
        FakeHttpClient http,
        ExecutorService resolver) {
        return new DirectoryFetcher(
            http,
            LoggerFactory.getLogger(LookupBoundTests.class),
            () -> Instant.ofEpochSecond(1735689700L),
            Constants.DEFAULT_MAX_RESPONSE_BYTES,
            null,
            resolver);
    }

    @Test
    public void lookupThatTheBoundRefusesIsNotRemembered() {
        FakeHttpClient http = new FakeHttpClient();
        ExecutorService resolver = Executors.newSingleThreadExecutor();
        resolver.shutdown();
        DirectoryEntry entry = fetcher(http, resolver).fetch(
            DIRECTORY, Constants.AGENT_TYPE_DIRECTORY, 5000);
        assertFalse(entry.isSuccess());
        assertEquals(Instant.EPOCH, entry.getFetchedAt());
        assertEquals(0, http.getRequestCount());
    }

    @Test
    public void lookupThatTakesTooLongIsNotRemembered() throws Exception {
        FakeHttpClient http = new FakeHttpClient();
        ExecutorService resolver = Executors.newSingleThreadExecutor();
        CountDownLatch busy = new CountDownLatch(1);
        try {
            // The one lookup thread is busy, so the lookup waits behind it
            // past the fetch's time limit.
            resolver.submit(() -> {
                busy.await();
                return null;
            });
            DirectoryEntry entry = fetcher(http, resolver).fetch(
                DIRECTORY, Constants.AGENT_TYPE_DIRECTORY, 100);
            assertFalse(entry.isSuccess());
            assertEquals(Instant.EPOCH, entry.getFetchedAt());
            assertEquals(0, http.getRequestCount());
        } finally {
            busy.countDown();
            resolver.shutdownNow();
            resolver.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
