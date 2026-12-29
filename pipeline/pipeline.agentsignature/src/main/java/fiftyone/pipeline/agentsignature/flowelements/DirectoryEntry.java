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

import java.util.concurrent.TimeUnit;

/**
 * The outcome of one attempt to obtain an agent's keys, whether the attempt
 * worked or not.
 * <p>
 * A failed fetch is carried in an entry rather than thrown out of the fetch,
 * so that what a request waits on never fails and a failure can be
 * remembered for the negative cache lifetime.
 */
final class DirectoryEntry {

    private final boolean success;
    private final KeyDirectory directory;
    private final AgentCard card;
    /** When the attempt finished, or null where it isn't remembered. */
    private final Long fetchedAt;
    private final String failureReason;
    private final Long maxAgeMillis;

    private DirectoryEntry(
        boolean success,
        KeyDirectory directory,
        AgentCard card,
        Long fetchedAt,
        String failureReason,
        Long maxAgeMillis) {
        this.success = success;
        this.directory = directory;
        this.card = card;
        this.fetchedAt = fetchedAt;
        this.failureReason = failureReason;
        this.maxAgeMillis = maxAgeMillis;
    }

    /**
     * Create an entry for keys that were obtained.
     * @param directory the keys
     * @param card the agent card the keys came from, or null
     * @param fetchedAt when the attempt finished, by System.nanoTime
     * @param maxAgeMillis the max-age the response asked for, in
     *                     milliseconds, or null
     * @return the entry
     */
    static DirectoryEntry succeeded(
        KeyDirectory directory,
        AgentCard card,
        long fetchedAt,
        Long maxAgeMillis) {
        return new DirectoryEntry(
            true, directory, card, fetchedAt, null, maxAgeMillis);
    }

    /**
     * Create an entry for an attempt that failed.
     * @param fetchedAt when the attempt finished, by System.nanoTime
     * @param failureReason a short description of what went wrong
     * @return the entry
     */
    static DirectoryEntry failed(long fetchedAt, String failureReason) {
        return new DirectoryEntry(
            false, null, null, fetchedAt, failureReason, null);
    }

    /**
     * Create an entry for an attempt that failed and is not remembered, so
     * the next request for the same address tries again.
     * @param failureReason a short description of what went wrong
     * @return the entry
     */
    static DirectoryEntry notRemembered(String failureReason) {
        return new DirectoryEntry(
            false, null, null, null, failureReason, null);
    }

    /** @return true when the keys were obtained */
    boolean isSuccess() {
        return success;
    }

    /** @return the keys, or null when the attempt failed */
    KeyDirectory getDirectory() {
        return directory;
    }

    /** @return the agent card, when the keys came from one, or null */
    AgentCard getCard() {
        return card;
    }

    /**
     * Whether less than the given time has passed since the attempt
     * finished. An entry that isn't remembered is never this young.
     * @param millis the time in milliseconds
     * @param now the time now, by System.nanoTime
     * @return true if the entry is younger than that
     */
    boolean isYoungerThan(long millis, long now) {
        return fetchedAt != null &&
            TimeUnit.NANOSECONDS.toMillis(now - fetchedAt) < millis;
    }

    /**
     * A short description of what went wrong, or null when the attempt
     * worked. The fetcher writes the same description to the log, so this
     * carries it for the tests to read. It is never put into a Property,
     * because it is built partly from what a remote server sent.
     * @return the description or null
     */
    String getFailureReason() {
        return failureReason;
    }

    /**
     * The max-age the response asked for, in milliseconds, or null. The
     * cache takes the shorter of this and the configured lifetime.
     * @return the max-age or null
     */
    Long getMaxAgeMillis() {
        return maxAgeMillis;
    }
}
