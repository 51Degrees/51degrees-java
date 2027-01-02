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

package fiftyone.common.testhelpers;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;

/**
 * Tests that the test loggers keep everything that many threads give them
 * at once.
 */
public class TestLoggerThreadsTests {

    private static final int THREADS = 8;
    private static final int CALLS = 500;

    /**
     * Every logger that the factory makes is in its list.
     */
    @Test
    public void Factory_ManyThreads_KeepsEveryLogger() throws Exception {
        TestLoggerFactory factory = new TestLoggerFactory(null);

        onManyThreads(() -> factory.getLogger("name"));

        assertEquals(THREADS * CALLS, factory.loggers.size());
    }

    /**
     * Every warning and every error given to one logger is in its lists.
     */
    @Test
    public void Logger_ManyThreads_KeepsEveryMessage() throws Exception {
        TestLogger logger = new TestLogger("name", null);

        onManyThreads(() -> {
            logger.warn("warning");
            logger.error("error");
        });

        assertEquals(THREADS * CALLS, logger.warningsLogged.size());
        assertEquals(THREADS * CALLS, logger.errorsLogged.size());
    }

    /**
     * Makes the call many times on each of many threads, started together,
     * and throws what any of them threw.
     */
    private static void onManyThreads(Runnable call) throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                futures.add(threads.submit(() -> {
                    start.await();
                    for (int j = 0; j < CALLS; j++) {
                        call.run();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }
    }
}
