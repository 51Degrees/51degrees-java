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
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL;
import static fiftyone.pipeline.core.Constants.EVIDENCE_QUERY_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SEPERATOR;

/**
 * The Evidence the element accepts: the three signature headers, the host
 * and the protocol, which '@authority' and '@scheme' are built from, and
 * the three request line values, which '@method', '@path', '@query' and
 * '@target-uri' are built from. A Pipeline's accepted Evidence decides its
 * cache keys, the ETag and the Vary header, so only Evidence that can change
 * the result is accepted.
 * <p>
 * Where forwarded Evidence is trusted, the same eight names under the query.
 * prefix are accepted as well, and no other query. key. The whitelist itself
 * holds only the named keys, the same whether or not forwarded Evidence is
 * trusted, because anything that publishes the whitelist tells callers what
 * to collect, and a caller that collected the query. forms would forward a
 * signature typed into a visitor's address bar as though its site had
 * received it.
 */
final class AgentSignatureEvidenceKeyFilter extends EvidenceKeyFilterWhitelist {

    private static final int ORDER = 100;

    private final boolean trustForwarded;
    private final Set<String> forwardedKeys =
        new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    AgentSignatureEvidenceKeyFilter(boolean trustForwarded) {
        super(namedKeys());
        this.trustForwarded = trustForwarded;
        for (String key : getWhitelist().keySet()) {
            forwardedKeys.add(EVIDENCE_QUERY_PREFIX + EVIDENCE_SEPERATOR +
                key.substring(key.indexOf(EVIDENCE_SEPERATOR) + 1));
        }
    }

    private static Map<String, Integer> namedKeys() {
        List<String> keys = new ArrayList<>();
        keys.add(Constants.EVIDENCE_SIGNATURE_KEY);
        keys.add(Constants.EVIDENCE_SIGNATURE_INPUT_KEY);
        keys.add(Constants.EVIDENCE_SIGNATURE_AGENT_KEY);
        keys.add(Constants.EVIDENCE_HOST_KEY);
        keys.add(EVIDENCE_PROTOCOL);
        keys.add(Constants.EVIDENCE_REQUEST_METHOD_KEY);
        keys.add(Constants.EVIDENCE_REQUEST_PATH_KEY);
        keys.add(Constants.EVIDENCE_REQUEST_QUERY_KEY);
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String key : keys) {
            result.put(key, ORDER);
        }
        return result;
    }

    @Override
    public boolean include(String key) {
        if (key == null) {
            return false;
        }
        return super.include(key) ||
            (trustForwarded && forwardedKeys.contains(key));
    }

    @Override
    public Integer order(String key) {
        return include(key) ? ORDER : null;
    }
}
