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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How places are shared out between fetches, lookups and directories. */
public class FetchPlacesTests {

    private final AtomicLong nanos = new AtomicLong();
    /** So many may start in a second that only the places matter, as it moves. */
    private final FetchPlaces places =
        new FetchPlaces(64, 1000000000, nanos::get);

    private static DirectoryFetcher.Deadline deadline() {
        return DirectoryFetcher.Deadline.in(TimeUnit.HOURS.toMillis(1));
    }

    private List<DirectoryFetcher.Deadline> fill(String site, int count) {
        List<DirectoryFetcher.Deadline> all = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            DirectoryFetcher.Deadline deadline = deadline();
            assertNotNull(places.take(site == null ? "s" + i : site, deadline));
            all.add(deadline);
            nanos.incrementAndGet();
        }
        return all;
    }

    private static long ended(List<DirectoryFetcher.Deadline> all) {
        return all.stream()
            .filter(DirectoryFetcher.Deadline::isEnded).count();
    }

    @Test
    public void siteOverItsShareGivesUpItsOldestFetch() {
        DirectoryFetcher.Deadline other = deadline();
        places.take("other.test", other);
        List<DirectoryFetcher.Deadline> busy = fill("busy.test", 63);
        nanos.incrementAndGet();
        assertNotNull(places.take("new.test", deadline()));
        assertTrue(busy.get(0).isEnded());
        assertEquals(1, ended(busy));
        assertFalse(other.isEnded());
    }

    @Test
    public void oldestFetchKeepsItsPlaceUntilItHasHadAFairTime() {
        List<DirectoryFetcher.Deadline> all = fill(null, 64);
        nanos.set(TimeUnit.MILLISECONDS.toNanos(FetchPlaces.FAIR_MILLIS) - 1);
        assertNull(places.take("new.test", deadline()));
        assertEquals(0, ended(all));
        nanos.incrementAndGet();
        assertNotNull(places.take("new.test", deadline()));
        assertTrue(all.get(0).isEnded());
        assertEquals(1, ended(all));
    }

    @Test
    public void placeGivenBackIsTakenWithoutEndingAFetch() {
        List<DirectoryFetcher.Deadline> all = fill(null, 63);
        FetchPlaces.Place place = places.take("last.test", deadline());
        places.giveBack(place);
        // A second time makes no difference, as an ended fetch gives back a
        // place that another has taken.
        places.giveBack(place);
        nanos.addAndGet(2);
        assertNotNull(places.take("new.test", deadline()));
        assertNull(places.take("newer.test", deadline()));
        assertEquals(0, ended(all));
    }

    /** How many of the fetches start, each of a site of its own or not. */
    private static int started(
        FetchPlaces places, String site, int count) {
        int started = 0;
        for (int i = 0; i < count; i++) {
            FetchPlaces.Place place = places.take(
                site == null ? "s" + i : site, deadline());
            if (place != null) {
                started++;
                places.giveBack(place);
            }
        }
        return started;
    }

    @Test
    public void fetchesThatEndAtOnceStartNoFasterThanTheyMay() {
        FetchPlaces few = new FetchPlaces(64, 32, nanos::get);
        assertEquals(64, started(few, null, 1000));
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(500));
        assertEquals(16, started(few, null, 1000));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertEquals(32, started(few, null, 1000));
        // No more than may run at once are saved up.
        nanos.addAndGet(TimeUnit.HOURS.toNanos(1));
        assertEquals(64, started(few, null, 1000));
    }

    @Test
    public void siteLeavesHalfOfTheStartsToTheOthers() {
        FetchPlaces few = new FetchPlaces(64, 32, nanos::get);
        // It has had its share by the time that half are left.
        assertEquals(33, started(few, "busy.test", 1000));
        assertEquals(31, started(few, null, 1000));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertEquals(1, started(few, "busy.test", 1));
        assertEquals(1, started(few, "other.test", 1));
        assertEquals(3, started(few, "busy.test", 1000));
        assertEquals(27, started(few, null, 1000));
    }

    /** Where few may run at once, a site's share is of those. */
    @Test
    public void siteLeavesStartsToTheOthersWithFewPlaces() {
        FetchPlaces few = new FetchPlaces(16, 128, nanos::get);
        assertEquals(9, started(few, "busy.test", 1000));
        assertEquals(7, started(few, null, 1000));
    }

    /** Where many may run at once, a site's share is of a second's starts. */
    @Test
    public void siteLeavesStartsToTheOthersWithManyPlaces() {
        FetchPlaces many = new FetchPlaces(1024, 32, nanos::get);
        assertEquals(1024, started(many, null, 2000));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(1));
        assertEquals(4, started(many, "busy.test", 1000));
        assertEquals(28, started(many, null, 1000));
    }

    @Test
    public void endedDeadlineRunsEachActionOnce() {
        DirectoryFetcher.Deadline deadline = deadline();
        List<String> run = new ArrayList<>();
        deadline.whenEnded(() -> run.add("before"));
        assertFalse(deadline.passed());
        deadline.end();
        deadline.end();
        deadline.whenEnded(() -> run.add("after"));
        assertEquals("[before, after]", run.toString());
        assertTrue(deadline.passed());
        assertEquals(1, deadline.remainingMillis());
    }

    @Test
    public void siteIsTheEndOfTheHostName() {
        String[][] cases = {
            {"agent.example.com", "example.com"},
            {"A.B.Example.COM.", "example.com"},
            {"example.com", "example.com"},
            {"localhost", "localhost"},
            {"a.b.example.co.uk", "example.co.uk"},
            {"example.co.uk", "example.co.uk"},
            {"a.example.de", "example.de"},
            {"a.abc.de", "abc.de"},
            {"a.xyz.io", "xyz.io"},
            {"a.t.co", "t.co"},
            {"a.example.com.au", "example.com.au"},
            {"192.0.2.1", Site.ADDRESS},
            {"[2001:db8::1]", Site.ADDRESS},
            {"", ""},
            {null, ""}};
        for (String[] each : cases) {
            assertEquals(each[1], Site.of(each[0]), each[0]);
        }
    }

    @Test
    public void siteDoesNotEndItsOwnFetchesBeforeTheirFairTime() {
        List<DirectoryFetcher.Deadline> all = fill("busy.test", 64);
        assertNull(places.take("busy.test", deadline()));
        assertEquals(0, ended(all));
        nanos.set(TimeUnit.MILLISECONDS.toNanos(FetchPlaces.FAIR_MILLIS));
        assertNotNull(places.take("busy.test", deadline()));
        assertTrue(all.get(0).isEnded());
        assertEquals(1, ended(all));
    }

    @Test
    public void itemUsedLongestAgoGoesFirstWhereNoSiteIsOverItsShare() {
        SiteQueue<String> queue = new SiteQueue<>(3);
        queue.use("one", "one-1");
        queue.use("two", "two-1");
        queue.use("two", "two-2");
        queue.use("two", "two-3");
        assertEquals("one-1", queue.first());
        queue.use("one", "one-1");
        assertEquals("two-1", queue.first());
    }

    @Test
    public void largestSiteOverItsShareLosesTheItemUsedLongestAgo() {
        SiteQueue<String> queue = new SiteQueue<>(1);
        queue.use("one", "one-1");
        queue.use("two", "two-1");
        queue.use("two", "two-2");
        queue.use("two", "two-1");
        assertEquals("two-2", queue.first());
        queue.remove("two", "two-2");
        // Neither is over its share now, so the one used longest ago goes.
        assertEquals("one-1", queue.first());
        queue.use("one", "one-1");
        assertEquals("two-1", queue.first());
        queue.remove("two", "missing");
        queue.remove("two", "two-1");
        queue.remove("one", "one-1");
        assertNull(queue.first());
        assertEquals(0, queue.size());
    }
}
