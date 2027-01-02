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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL;
import static fiftyone.pipeline.core.Constants.EVIDENCE_QUERY_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_REQUEST_SCHEME;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SEPERATOR;

/**
 * The Evidence the element accepts: the three signature headers, the host
 * and the protocol, which '@authority' and '@scheme' are built from, and
 * the three request line values, which '@method', '@path', '@query' and
 * '@target-uri' are built from. A Pipeline's accepted Evidence decides its
 * cache keys, the ETag and the Vary header, so only Evidence that can change
 * the result is accepted.
 * <p>
 * More keys are accepted and are not in the whitelist. Anything that
 * publishes the whitelist tells callers what to send, and none of these is to
 * be sent.
 * <ul>
 * <li>Under the query. prefix, the same eight names where forwarded Evidence
 * is trusted, and otherwise only the two that say a signature was passed on.
 * No other query. key is accepted.</li>
 * <li>Where no fixed scheme is set, the scheme of the connection and the three
 * headers a gateway gives a scheme in. The Vary header names the three where
 * forwarded Evidence is trusted.</li>
 * </ul>
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#accepted-evidence">Specification</a>
 */
final class AgentSignatureEvidenceKeyFilter extends EvidenceKeyFilterWhitelist {

    private static final int ORDER = 100;

    private final Set<String> unlistedKeys =
        new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final List<String> unlistedVaryKeys;

    AgentSignatureEvidenceKeyFilter(
        boolean trustForwarded,
        boolean hasFixedScheme) {
        super(namedKeys());
        if (trustForwarded) {
            for (String key : getWhitelist().keySet()) {
                unlistedKeys.add(queryKey(
                    key.substring(key.indexOf(EVIDENCE_SEPERATOR) + 1)));
            }
        } else {
            unlistedKeys.add(queryKey(Constants.EVIDENCE_SIGNATURE_NAME));
            unlistedKeys.add(
                queryKey(Constants.EVIDENCE_SIGNATURE_INPUT_NAME));
        }
        if (hasFixedScheme == false) {
            unlistedKeys.add(EVIDENCE_REQUEST_SCHEME);
            unlistedKeys.addAll(RequestScheme.GATEWAY_KEYS);
        }
        unlistedVaryKeys = trustForwarded && hasFixedScheme == false ?
            RequestScheme.GATEWAY_KEYS : Collections.<String>emptyList();
    }

    private static String queryKey(String name) {
        return EVIDENCE_QUERY_PREFIX + EVIDENCE_SEPERATOR + name;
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
        return super.include(key) || unlistedKeys.contains(key);
    }

    @Override
    public Integer order(String key) {
        return include(key) ? ORDER : null;
    }

    @Override
    public List<String> getUnlistedVaryKeys() {
        return unlistedVaryKeys;
    }
}
