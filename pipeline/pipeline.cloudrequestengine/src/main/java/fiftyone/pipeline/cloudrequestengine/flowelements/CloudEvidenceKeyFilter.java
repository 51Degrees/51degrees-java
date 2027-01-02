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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.core.Constants;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Evidence keys the cloud service accepts, from its evidencekeys
 * request, apart from those that are never sent to it. The web integration
 * lists its headers in the Vary header.
 * <p>
 * It also includes every query and cookie key whose name starts with
 * {@link #BROWSER_ANSWER_PREFIX}, once the keys are known. The cloud
 * service names the answers of the scripts it hands to the browser, such
 * as the browser tests, after that prefix, and each script picks its own
 * name after it, so the service cannot list them. A server that passes the
 * page's script on gets the browser's answers back under those names, and
 * they have to reach the cloud service on the next iteration.
 */
class CloudEvidenceKeyFilter extends EvidenceKeyFilterWhitelist {

    /**
     * The start of the name of every answer the cloud service's scripts
     * send back, compared without regard to case.
     */
    static final String BROWSER_ANSWER_PREFIX = "51D_";

    /**
     * The prefixes the answers of the cloud service's scripts arrive
     * under.
     */
    private static final String[] BROWSER_ANSWER_SOURCES = {
        "query.", "cookie."
    };

    private static final String COOKIE_HEADER_KEY = "header.Cookie";

    private volatile EvidenceKeyFilterWhitelist keys = null;

    /**
     * The keys the cloud service lists.
     */
    private volatile List<String> listed = Collections.emptyList();

    private volatile List<String> unlistedVaryKeys = Collections.emptyList();

    /**
     * The names of the listed keys, without their prefixes and in lower case.
     */
    private volatile Set<String> names = Collections.emptySet();

    CloudEvidenceKeyFilter() {
        super(new ArrayList<String>(), String.CASE_INSENSITIVE_ORDER);
    }

    /**
     * @return true once the keys are known
     */
    boolean isKnown() {
        return keys != null;
    }

    /**
     * Set the keys the cloud service lists.
     * @param evidenceKeys the keys
     */
    void setKeys(List<String> evidenceKeys) {
        EvidenceKeyFilterWhitelist all = new EvidenceKeyFilterWhitelist(
            evidenceKeys,
            String.CASE_INSENSITIVE_ORDER);
        Set<String> found = new HashSet<>();
        List<String> accepted = new ArrayList<>();
        for (String key : all.getWhitelist().keySet()) {
            found.add(nameOf(key));
            if (CloudRequestEngineDefault.isNeverSent(key) == false ||
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE
                    .equalsIgnoreCase(key)) {
                accepted.add(key);
            }
        }
        names = found;
        listed = new ArrayList<>(all.getWhitelist().keySet());
        unlistedVaryKeys = all.include(COOKIE_HEADER_KEY) ?
            Collections.singletonList(COOKIE_HEADER_KEY) :
            Collections.<String>emptyList();
        keys = new EvidenceKeyFilterWhitelist(
            accepted,
            String.CASE_INSENSITIVE_ORDER);
    }

    /**
     * @return the keys the cloud service lists, or null if they are not
     * known
     */
    List<String> getKeys() {
        return isKnown() ? new ArrayList<>(listed) : null;
    }

    /**
     * By its page in the specification.
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/advertize-accepted-evidence.md#vary-header">Specification</a>
     */
    @Override
    public List<String> getUnlistedVaryKeys() {
        return unlistedVaryKeys;
    }

    @Override
    public boolean include(String key) {
        EvidenceKeyFilterWhitelist current = keys;
        return current != null &&
            (current.include(key) || isBrowserAnswer(key));
    }

    @Override
    public Integer order(String key) {
        EvidenceKeyFilterWhitelist current = keys;
        if (current == null) {
            return null;
        }
        Integer order = current.order(key);
        if (order == null && isBrowserAnswer(key)) {
            return 0;
        }
        return order;
    }

    /**
     * Whether a key has the name of one the cloud service accepts, or a name
     * that starts with {@link #BROWSER_ANSWER_PREFIX}, under any prefix and
     * compared without regard to case.
     * @param key the Evidence key
     * @return true if the key has such a name
     */
    boolean hasListedName(String key) {
        String name = nameOf(key);
        return names.contains(name) || name.startsWith(
            BROWSER_ANSWER_PREFIX.toLowerCase(Locale.ROOT));
    }

    private static String nameOf(String key) {
        return key.substring(key.indexOf(Constants.EVIDENCE_SEPERATOR) + 1)
            .toLowerCase(Locale.ROOT);
    }

    /**
     * Whether the key is a query or cookie key whose name starts with
     * {@link #BROWSER_ANSWER_PREFIX}, the prefix alone included, compared
     * without regard to case.
     * @param key the Evidence key
     * @return true if the key can hold the answer of a cloud script
     */
    static boolean isBrowserAnswer(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        String prefix = BROWSER_ANSWER_PREFIX.toLowerCase(Locale.ROOT);
        for (String source : BROWSER_ANSWER_SOURCES) {
            if (lower.startsWith(source) &&
                lower.length() >= source.length() + prefix.length() &&
                lower.startsWith(prefix, source.length())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Map<String, Integer> getWhitelist() {
        EvidenceKeyFilterWhitelist current = keys;
        return current == null ?
            Collections.<String, Integer>emptyMap() :
            current.getWhitelist();
    }
}
