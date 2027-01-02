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

import java.util.List;

/**
 * Works out the memory that a held key directory takes, from the keys and
 * the text it was read into.
 * <p>
 * The figures are the sizes of the objects on a 64-bit JVM with compressed
 * references, which is the usual one. Text is counted at two bytes a
 * character, the most it takes on any JVM, so a directory in plain ASCII
 * can take less than is counted.
 */
final class HeldBytes {

    /**
     * The slot, its fetch, the entry, the directory and the card, without
     * their keys and text.
     */
    private static final long SLOT = 512;
    /** A key and the reference to it, without its text and times. */
    private static final long KEY = 64 + 4;
    /** A string and its array, without the characters. */
    private static final long TEXT = 40;
    private static final long REFERENCE = 4;
    private static final long INSTANT = 24;
    /** The characters of a SHA-256 thumbprint as base64url. */
    private static final int THUMBPRINT_LENGTH = 43;

    private HeldBytes() {
    }

    /**
     * @param key the document key of the slot
     * @param url the address the slot fetches
     * @return the bytes a slot takes before its fetch has finished
     */
    static long ofSlot(String key, String url) {
        return SLOT + of(key) + of(url);
    }

    /**
     * @param entry the result of a fetch
     * @return the bytes that the keys and the text of the entry take
     */
    static long of(DirectoryEntry entry) {
        long total = of(entry.getFailureReason());
        KeyDirectory directory = entry.getDirectory();
        if (directory != null) {
            total += of(directory.getPurpose()) +
                of(directory.getSignatureAgent());
            for (JsonWebKey key : directory.getKeys()) {
                total += of(key);
            }
        }
        AgentCard card = entry.getCard();
        return card == null ? total : total + of(card);
    }

    private static long of(JsonWebKey key) {
        long total = KEY +
            of(key.getKeyType()) +
            of(key.getKeyId()) +
            of(key.getUse()) +
            of(key.getAlgorithm()) +
            of(key.getCurve()) +
            of(key.getX()) +
            of(key.getY()) +
            of(key.getModulus()) +
            of(key.getExponent());
        if (key.getNotBefore() != null) {
            total += INSTANT;
        }
        if (key.getExpires() != null) {
            total += INSTANT;
        }
        // The thumbprint is worked out when a request first asks for it and
        // is then kept, so it is counted from the start.
        return total + ofLength(THUMBPRINT_LENGTH);
    }

    /** The keys a card carries are those of the entry, counted there. */
    private static long of(AgentCard card) {
        long total = of(card.getClientId()) +
            of(card.getClientName()) +
            of(card.getClientUri()) +
            of(card.getJwksUri()) +
            of(card.getProductToken()) +
            of(card.getPurpose()) +
            of(card.getTrigger()) +
            of(card.getExpectedUserAgent());
        List<String> contacts = card.getContacts();
        if (contacts != null) {
            for (String contact : contacts) {
                total += REFERENCE + of(contact);
            }
        }
        return total;
    }

    private static long of(String text) {
        return text == null ? 0 : ofLength(text.length());
    }

    private static long ofLength(int length) {
        // An object takes a whole number of eight bytes.
        return (TEXT + 2L * length + 7) / 8 * 8;
    }
}
