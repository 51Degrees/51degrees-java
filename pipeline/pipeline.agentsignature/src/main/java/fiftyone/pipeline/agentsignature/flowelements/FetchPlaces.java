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

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The places that key directory fetches take while they run.
 * <p>
 * Once every place is taken, a new fetch takes the place of one that is
 * running, which is ended. Where another site has more than its share of the
 * places, that is the oldest fetch of the site with the most. Otherwise it is
 * the oldest fetch of all, once that has had a fair time to finish.
 * <p>
 * As many fetches as there are places may start together, and after that a
 * set number start in each second. Once fewer than half of them are left, a
 * site that has had more than its share of a second's starts waits for the
 * next second.
 */
final class FetchPlaces {

    /** How long a fetch runs before one from any site may take its place. */
    static final long FAIR_MILLIS = 250;
    /** A site's share is this part of the places, and at least this many. */
    private static final int SHARE_PART = 8;
    private static final int SHARE_LEAST = 4;

    /** The place of one fetch. */
    static final class Place {
        private final String site;
        private final DirectoryFetcher.Deadline deadline;
        private final long since;

        private Place(
            String site,
            DirectoryFetcher.Deadline deadline,
            long since) {
            this.site = site;
            this.deadline = deadline;
            this.since = since;
        }
    }

    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final int maximum;
    private final int share;
    private final int perSecond;
    /**
     * How many fetches one site starts in a second before others go first, of a
     * second's starts or of half of the places, whichever is fewer.
     */
    private final int startsShare;
    private final LongSupplier nanoTime;
    /** The places taken, the oldest first, which is also the lock. */
    private final ArrayDeque<Place> taken = new ArrayDeque<>();
    /** How many fetches may start now, when that was worked out. */
    private double starts;
    private long startsAt;
    /** The fetches each site has started in the second that began then. */
    private final Map<String, Integer> startsBySite = new HashMap<>();
    private long secondAt;

    /**
     * @param maximum how many fetches may run at once
     * @param perSecond how many may start in a second, once as many as may
     *                  run at once have started
     * @param nanoTime gives System.nanoTime, which the tests replace
     */
    FetchPlaces(int maximum, int perSecond, LongSupplier nanoTime) {
        this.maximum = Math.max(1, maximum);
        this.share = Math.max(SHARE_LEAST, this.maximum / SHARE_PART);
        this.perSecond = Math.max(1, perSecond);
        this.startsShare = Math.max(
            1, Math.min(this.perSecond, this.maximum / 2) / SHARE_PART);
        this.nanoTime = nanoTime;
        starts = this.maximum;
        startsAt = nanoTime.getAsLong();
        secondAt = startsAt;
    }

    /**
     * Take a place for a fetch, ending another where that is needed.
     * @param site the site the fetch is for
     * @param deadline the deadline of the fetch, which is ended where
     *                 another fetch takes its place
     * @return the place, or null where there is none, or where too many
     *         fetches have started
     */
    Place take(String site, DirectoryFetcher.Deadline deadline) {
        Place place;
        Place ended = null;
        synchronized (taken) {
            long now = nanoTime.getAsLong();
            if (mayStart(site, now) == false) {
                return null;
            }
            place = new Place(site, deadline, now);
            if (taken.size() >= maximum) {
                ended = toEnd(site, now);
                if (ended == null) {
                    return null;
                }
                taken.remove(ended);
            }
            taken.add(place);
            starts--;
            startsBySite.merge(site, 1, Integer::sum);
        }
        if (ended != null) {
            ended.deadline.end();
        }
        return place;
    }

    /** Give a place back. One that another fetch took is already gone. */
    void giveBack(Place place) {
        synchronized (taken) {
            taken.remove(place);
        }
    }

    private boolean mayStart(String site, long now) {
        starts = Math.min(
            maximum, starts + (double) (now - startsAt) / SECOND * perSecond);
        startsAt = now;
        if (now - secondAt >= SECOND) {
            secondAt = now;
            startsBySite.clear();
        }
        return starts >= 1 && (starts >= maximum / 2.0 ||
            startsBySite.getOrDefault(site, 0) < startsShare);
    }

    private Place toEnd(String site, long now) {
        Map<String, Integer> counts = new HashMap<>();
        String largest = null;
        for (Place place : taken) {
            int count = counts.merge(place.site, 1, Integer::sum);
            if (largest == null || count > counts.get(largest)) {
                largest = place.site;
            }
        }
        // A site's own fetches don't end each other before their fair time.
        if (counts.get(largest) > share && largest.equals(site) == false) {
            Iterator<Place> places = taken.iterator();
            while (true) {
                Place place = places.next();
                if (place.site.equals(largest)) {
                    return place;
                }
            }
        }
        Place oldest = taken.peekFirst();
        return now - oldest.since >=
            TimeUnit.MILLISECONDS.toNanos(FAIR_MILLIS) ? oldest : null;
    }
}
