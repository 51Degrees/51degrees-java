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

package fiftyone.pipeline.core.data;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Represents an object that filters evidence key names based on some criteria.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/advertize-accepted-evidence.md">Specification</a>
 */
public interface EvidenceKeyFilter {

    /**
     * Check if the specified evidence key is included by this filter.
     * @param key the key to check
     * @return true if the key is included and false if not
     */
    boolean include(String key);

    /**
     * Get the order of precedence of the specified key.
     * @param key the key to check
     * @return the order, where lower values indicate a higher order of
     * precedence. Null if the key is not in the white list
     */
    Integer order(String key);

    /**
     * The Evidence keys, such as header.forwarded, of the headers that the Vary
     * header names beside those in the list of an
     * {@link EvidenceKeyFilterWhitelist}. A filter gives a header here where it
     * can change the result and is not in such a list, whether or not a request
     * carries it.
     * @return the keys, or an empty list where there are none
     * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/features/advertize-accepted-evidence.md#vary-header">Specification</a>
     */
    default List<String> getUnlistedVaryKeys() {
        return Collections.emptyList();
    }

    /**
     * The value that a {@link DataKey} made with this filter holds for a key
     * it includes. It is the Evidence value itself, unless only a part of the
     * value is used.
     * @param key the Evidence key
     * @param value the Evidence value
     * @return the value for the data key
     */
    default Object getDataKeyValue(String key, Object value) {
        return value;
    }

    /**
     * The filter that a {@link DataKey} for one request's Evidence is made
     * with. It is this filter unless a class that implements it gives
     * another.
     * @param evidence the Evidence values by key, which must not be changed
     * @return the filter for the data key of this Evidence
     */
    default EvidenceKeyFilter forEvidence(Map<String, Object> evidence) {
        return this;
    }
}
