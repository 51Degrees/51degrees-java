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

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A dictionary as RFC 8941 section 3.2 defines it. The order of the members
 * is kept, because the signature base depends on it.
 */
final class SfDictionary {

    private final List<Map.Entry<String, SfMember>> members =
        new ArrayList<>();

    /**
     * Where each key is in the members, so adding and finding a member
     * takes the same time however many members the header has.
     */
    private final Map<String, Integer> positions = new HashMap<>();

    /**
     * @return the members in the order they were written
     */
    List<Map.Entry<String, SfMember>> members() {
        return Collections.unmodifiableList(members);
    }

    /**
     * @return the number of members
     */
    int size() {
        return members.size();
    }

    /**
     * Add a member. RFC 8941 says a repeated key keeps the last value, so
     * an existing member with the same key is replaced where it stands.
     * @param key the member key
     * @param member the member value
     */
    void add(String key, SfMember member) {
        Integer at = positions.get(key);
        if (at != null) {
            members.set(
                at,
                new AbstractMap.SimpleImmutableEntry<>(key, member));
            return;
        }
        positions.put(key, members.size());
        members.add(new AbstractMap.SimpleImmutableEntry<>(key, member));
    }

    /**
     * Find the member with the given key.
     * @param key the member key
     * @return the member, or null when no member has that key
     */
    SfMember get(String key) {
        Integer at = positions.get(key);
        return at == null ? null : members.get(at).getValue();
    }
}
