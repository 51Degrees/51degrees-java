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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The keys, such as addresses or key ids, that one kind of warning was
 * written for. It holds up to {@link AgentSignatureElement#MAXIMUM_LOGGED_KEYS}
 * of them, and forgets them all
 * {@link AgentSignatureElement#WARNED_RESET_MINUTES} after the first. The time
 * is System.nanoTime, so setting the system clock does not change it. It
 * holds a SHA-256 digest of each key, which has one size where a key can be as
 * long as what was sent.
 */
final class WarnedKeys {

    private final Set<String> keys = new HashSet<>();
    private final LongSupplier nanoTime;
    /** The nanoTime at which the first of the keys was added. */
    private long since;

    /**
     * @param nanoTime gives System.nanoTime, which the tests replace
     */
    WarnedKeys(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    /**
     * Add a key, which is then to have a warning.
     * @param key the key, where null is the same as empty
     * @return true where the key was added, and false where it was there
     * already or there are as many as there may be
     */
    boolean add(String key) {
        String digest = digest(key == null ? "" : key);
        synchronized (this) {
            long now = nanoTime.getAsLong();
            if (keys.isEmpty() || now - since >= TimeUnit.MINUTES.toNanos(
                AgentSignatureElement.WARNED_RESET_MINUTES)) {
                keys.clear();
                since = now;
            }
            return keys.size() < AgentSignatureElement.MAXIMUM_LOGGED_KEYS &&
                keys.add(digest);
        }
    }

    private static String digest(String key) {
        try {
            return Base64Url.encode(MessageDigest.getInstance("SHA-256")
                .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform is required to provide SHA-256.
            throw new IllegalStateException(e);
        }
    }
}
