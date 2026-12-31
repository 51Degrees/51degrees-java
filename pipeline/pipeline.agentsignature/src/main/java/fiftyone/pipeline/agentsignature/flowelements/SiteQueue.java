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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Items in the order they are to be dropped. A site with more than its share
 * loses the item it used longest ago, the site with the most items first.
 * Where no site has more, the item used longest ago of all goes first.
 * <p>
 * It is not safe for use by several threads at once, so the caller holds a
 * lock.
 * @param <T> the items, which are told apart by equals
 */
final class SiteQueue<T> {

    /** The items of one site, with when each was last used. */
    private final class Items {
        private final LinkedHashMap<T, Long> used =
            new LinkedHashMap<>(4, 0.75f, true);

        long oldest() {
            return used.values().iterator().next();
        }
    }

    private final int share;
    private final Map<String, Items> sites = new HashMap<>();
    /** Every item, the one used longest ago first. */
    private final LinkedHashMap<T, Boolean> all =
        new LinkedHashMap<>(16, 0.75f, true);
    /** The sites with items, the one with the most first. */
    private final TreeSet<Items> order = new TreeSet<>((a, b) -> {
        int bySize = Integer.compare(b.used.size(), a.used.size());
        // No two items were used at the same count, so no two sites tie.
        return bySize != 0 ? bySize : Long.compare(a.oldest(), b.oldest());
    });
    private long uses = 0;

    /** @param share how many items a site has before it loses one first */
    SiteQueue(int share) {
        this.share = share;
    }

    /** @return the number of items */
    int size() {
        return all.size();
    }

    /** Add an item, or note that one already here has been used. */
    void use(String site, T item) {
        Items items = sites.computeIfAbsent(site, key -> new Items());
        // The order is worked out from the items, so a site leaves it while
        // its items change.
        if (items.used.isEmpty() == false) {
            order.remove(items);
        }
        items.used.put(item, ++uses);
        order.add(items);
        all.put(item, true);
    }

    /** Remove an item, where it is here. */
    void remove(String site, T item) {
        Items items = sites.get(site);
        if (items == null || items.used.containsKey(item) == false) {
            return;
        }
        order.remove(items);
        items.used.remove(item);
        all.remove(item);
        if (items.used.isEmpty()) {
            sites.remove(site);
        } else {
            order.add(items);
        }
    }

    /** @return the item to drop first, or null where there is none */
    T first() {
        if (order.isEmpty()) {
            return null;
        }
        Items most = order.first();
        return (most.used.size() > share ? most.used : all)
            .keySet().iterator().next();
    }
}
