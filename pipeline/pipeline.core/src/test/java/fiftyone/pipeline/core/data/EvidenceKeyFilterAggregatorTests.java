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

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EvidenceKeyFilterAggregatorTests {

    private EvidenceKeyFilterAggregator filter;

    @Test
    public void EvidenceKeyFilterAggregator_Include_Whitelists() {
        EvidenceKeyFilter filter1 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key1", "key2"));
        EvidenceKeyFilter filter2 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key3", "key4"));
        filter = new EvidenceKeyFilterAggregator();
        filter.addFilter(filter1);
        filter.addFilter(filter2);

        assertTrue(filter.include("key1"));
        assertTrue(filter.include("key2"));
        assertTrue(filter.include("key3"));
        assertTrue(filter.include("key4"));
        assertFalse(filter.include("key5"));
    }

    @Test
    public void EvidenceKeyFilterAggregator_Include_Aggregated() {
        EvidenceKeyFilter filter1 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key1", "key2"));
        EvidenceKeyFilter filter2 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key3", "key4"));
        EvidenceKeyFilterAggregator aggFilter = new EvidenceKeyFilterAggregator();
        aggFilter.addFilter(filter1);
        aggFilter.addFilter(filter2);

        EvidenceKeyFilter filter3 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key5", "key6"));
        filter = new EvidenceKeyFilterAggregator();
        filter.addFilter(aggFilter);
        filter.addFilter(filter3);

        assertTrue(filter.include("key1"));
        assertTrue(filter.include("key2"));
        assertTrue(filter.include("key3"));
        assertTrue(filter.include("key4"));
        assertTrue(filter.include("key5"));
        assertTrue(filter.include("key6"));
        assertFalse(filter.include("key7"));
    }
    
    /**
     * Check that an aggregated case-insensitive filter, and one given a
     * comparator that compares with case, still work as expected.
     */
    @Test
    public void EvidenceKeyFilterAggregator_CaseSensitivity() {
        EvidenceKeyFilter filter1 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key1"), String.CASE_INSENSITIVE_ORDER);
        EvidenceKeyFilter filter2 = new EvidenceKeyFilterWhitelist(
            Arrays.asList("key2"), Comparator.naturalOrder());

        EvidenceKeyFilterAggregator filter = new EvidenceKeyFilterAggregator();
        filter.addFilter(filter1);
        filter.addFilter(filter2);

        assertTrue(filter.include("key1"));
        assertTrue(filter.include("KEY1"));
        assertTrue(filter.include("key2"));
        assertFalse(filter.include("KEY2"));
    }


    /**
     * The list of an aggregator holds its children's lists.
     */
    @Test
    public void EvidenceKeyFilterAggregator_Whitelist_IsTheChildrens() {
        List<String> later = new ArrayList<>();
        EvidenceKeyFilterAggregator inner = new EvidenceKeyFilterAggregator();
        inner.addFilter(new EvidenceKeyFilterWhitelist(
            new ArrayList<String>()) {
            @Override
            public Map<String, Integer> getWhitelist() {
                return new EvidenceKeyFilterWhitelist(later).getWhitelist();
            }
        });
        filter = new EvidenceKeyFilterAggregator();
        filter.addFilter(new EvidenceKeyFilterWhitelist(
            Collections.singletonMap("header.first", 3)));
        filter.addFilter(inner);
        assertEquals(
            Collections.singletonMap("header.first", 3),
            filter.getWhitelist());

        later.addAll(Arrays.asList("Header.First", "header.second"));

        Map<String, Integer> expected = new HashMap<>();
        expected.put("header.first", 3);
        expected.put("header.second", 0);
        assertEquals(expected, new HashMap<>(filter.getWhitelist()));
    }

    /** Accepts nothing, and gives the keys it is made with for Vary. */
    private static EvidenceKeyFilter unlisted(String... keys) {
        return new EvidenceKeyFilter() {
            @Override
            public boolean include(String key) {
                return false;
            }

            @Override
            public Integer order(String key) {
                return null;
            }

            @Override
            public List<String> getUnlistedVaryKeys() {
                return Arrays.asList(keys);
            }
        };
    }

    /**
     * The keys that a filter gives for Vary apart from its list are given by
     * an aggregator of it, at any depth, each once in any letter case.
     */
    @Test
    public void EvidenceKeyFilterAggregator_UnlistedVaryKeys() {
        EvidenceKeyFilterAggregator inner = new EvidenceKeyFilterAggregator();
        inner.addFilter(unlisted("header.b", "header.a"));
        filter = new EvidenceKeyFilterAggregator();
        filter.addFilter(new EvidenceKeyFilterWhitelist(
            Arrays.asList("header.listed")));
        assertEquals(
            Collections.<String>emptyList(), filter.getUnlistedVaryKeys());

        filter.addFilter(inner);
        filter.addFilter(unlisted("HEADER.A", "header.c"));

        List<String> keys = new ArrayList<>();
        for (String key : filter.getUnlistedVaryKeys()) {
            keys.add(key.toLowerCase(Locale.ROOT));
        }
        Collections.sort(keys);
        assertEquals(
            Arrays.asList("header.a", "header.b", "header.c"), keys);
        assertFalse(filter.include("header.a"));
    }
}
