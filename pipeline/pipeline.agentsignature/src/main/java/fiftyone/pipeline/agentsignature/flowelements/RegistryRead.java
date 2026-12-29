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

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The one read of the registries and their cards. Requests use each card as
 * soon as it is read.
 */
final class RegistryRead {

    /** How often a request that waits looks whether it was stopped. */
    private static final long STOP_CHECK_MILLIS = 20;

    private final Map<String, AgentCard> cards = new HashMap<>();
    private final long waitsEnd;
    private boolean ended = false;

    /**
     * @param waitMillis how long from now requests may wait for a card
     */
    RegistryRead(long waitMillis) {
        waitsEnd = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(waitMillis);
    }

    /**
     * Make a card usable, under the address of its keys. Where a card read
     * before it names the same keys, that one stands, so the answer for an
     * agent stays the same while the read goes on.
     * @return the card that stands, or null where it is this one
     */
    synchronized AgentCard add(AgentCard card) {
        AgentCard first = cards.putIfAbsent(card.getJwksUri(), card);
        notifyAll();
        return first;
    }

    /** Say that no more cards will be read. */
    synchronized void end() {
        ended = true;
        notifyAll();
    }

    /**
     * Find the card for the keys at an address. Where it has not been read,
     * wait for it until the request's wait budget ends, until requests may
     * wait for this read no more, or until the read ends.
     * @param keyUrl the address of the keys
     * @param waitEnd the end of the wait budget, by System.nanoTime
     * @param stopped whether the request was stopped
     * @return the card, or null where none has been read
     */
    synchronized AgentCard find(
        String keyUrl,
        long waitEnd,
        BooleanSupplier stopped) throws InterruptedException {
        while (true) {
            AgentCard card = cards.get(keyUrl);
            long now = System.nanoTime();
            long left = TimeUnit.NANOSECONDS.toMillis(
                Math.min(waitEnd - now, waitsEnd - now));
            if (card != null || ended || left <= 0 || stopped.getAsBoolean()) {
                return card;
            }
            wait(Math.min(left, STOP_CHECK_MILLIS));
        }
    }
}
