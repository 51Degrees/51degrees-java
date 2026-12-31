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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A key directory, being the JWKS an agent publishes together with the two
 * fields the drafts add to it.
 */
final class KeyDirectory {

    private final List<JsonWebKey> keys;
    private final String purpose;
    private final String signatureAgent;
    private final boolean timesWereInMilliseconds;

    private KeyDirectory(
        List<JsonWebKey> keys,
        String purpose,
        String signatureAgent,
        boolean timesWereInMilliseconds) {
        this.keys = Collections.unmodifiableList(keys);
        this.purpose = purpose;
        this.signatureAgent = signatureAgent;
        this.timesWereInMilliseconds = timesWereInMilliseconds;
    }

    /**
     * Read a key directory from its JSON.
     * @param json the directory document
     * @return the directory, or null unless the document is an object with
     * a 'keys' array holding at least one key
     */
    static KeyDirectory tryParse(String json) {
        Map<String, Object> root = JsonReader.tryParseObject(json);
        if (root == null) {
            return null;
        }
        return tryParse(root);
    }

    /**
     * Read a key directory from an already parsed JSON object. An agent
     * card carries its keys this way in its 'jwks' field.
     * @param root the directory object
     * @return the directory, or null unless the object has a 'keys' array
     * holding at least one key
     */
    @SuppressWarnings("unchecked")
    static KeyDirectory tryParse(Map<String, Object> root) {
        List<Object> keysValue = JsonReader.getArray(root, "keys");
        if (keysValue == null) {
            return null;
        }
        ArrayList<JsonWebKey> keys = new ArrayList<>(keysValue.size());
        boolean milliseconds = false;
        for (Object item : keysValue) {
            if (item instanceof Map) {
                JsonWebKey key = JsonWebKey.parse((Map<String, Object>) item);
                if (key != null) {
                    keys.add(key);
                    milliseconds |= key.timesWereInMilliseconds();
                }
            }
        }
        if (keys.isEmpty()) {
            return null;
        }
        // Items that are not keys leave room in the list that is not used.
        keys.trimToSize();
        return new KeyDirectory(
            keys,
            JsonReader.getString(root, "purpose"),
            JsonReader.getString(root, "signature_agent"),
            milliseconds);
    }

    /**
     * @return the keys the directory publishes
     */
    List<JsonWebKey> getKeys() {
        return keys;
    }

    /**
     * @return what the agent says it uses the keys for, for example 'ai',
     * 'rag' or 'tdm', or null when the directory did not say
     */
    String getPurpose() {
        return purpose;
    }

    /**
     * @return the signature agent the directory names, or null
     */
    String getSignatureAgent() {
        return signatureAgent;
    }

    /**
     * @return true when any key carried its times in milliseconds rather
     * than the seconds the drafts specify
     */
    boolean timesWereInMilliseconds() {
        return timesWereInMilliseconds;
    }

    /**
     * Find the key the given key id names. The key id is matched first
     * against the thumbprint computed from each key and then against the
     * 'kid' the directory gives it, because the protocol draft says
     * 'keyid' carries the thumbprint while some directories also use the
     * thumbprint as the 'kid'.
     * @param keyId the key id from the signature
     * @return the key, or null when the directory has no such key
     */
    JsonWebKey findKey(String keyId) {
        if (keyId == null || keyId.isEmpty()) {
            return null;
        }
        for (JsonWebKey key : keys) {
            if (keyId.equals(key.getThumbprint())) {
                return key;
            }
        }
        for (JsonWebKey key : keys) {
            if (keyId.equals(key.getKeyId())) {
                return key;
            }
        }
        return null;
    }
}
