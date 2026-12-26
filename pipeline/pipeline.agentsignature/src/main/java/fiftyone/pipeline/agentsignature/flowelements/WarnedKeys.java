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

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * The keys, such as addresses or key ids, that one kind of warning was
 * written for. It holds up to {@link AgentSignatureElement#MAXIMUM_LOGGED_KEYS}
 * of them, and forgets them all
 * {@link AgentSignatureElement#WARNED_RESET_MINUTES} after the first.
 */
final class WarnedKeys {

    private final Set<String> keys = new HashSet<>();
    /** When the first of the keys was added, or null for none. */
    private Instant since;

    /**
     * Add a key, which is then to have a warning.
     * @param key the key, where null is the same as empty
     * @param now the time now
     * @return true where the key was added, and false where it was there
     * already or there are as many as there may be
     */
    synchronized boolean add(String key, Instant now) {
        if (since == null || Duration.between(since, now).toMinutes() >=
            AgentSignatureElement.WARNED_RESET_MINUTES) {
            keys.clear();
            since = now;
        }
        return keys.size() < AgentSignatureElement.MAXIMUM_LOGGED_KEYS &&
            keys.add(key == null ? "" : key);
    }
}
