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

import java.util.List;

/**
 * Data key holding the name and value of each piece of Evidence a cache key
 * is made from, in the order {@link DataKeyBuilder} puts them in. Two keys
 * are equal when they hold the same names and values in the same order, so
 * requests that differ in any name or value never share a key. Keys sort by
 * the names and text values in them. Instances of
 * this class are created using a {@link DataKeyBuilder}.
 */
public class DataKey implements Comparable<DataKey> {

    private final int hashCode;

    private final List<Object> keyValues;

    /**
     * Construct a new instance of {@link DataKey} using the objects provided.
     * @param keyValues list of objects which define the key, in order
     */
    DataKey(List<Object> keyValues) {
        this.keyValues = keyValues;
        this.hashCode = keyValues.hashCode();
    }

    @Override
    public int hashCode() {
        return hashCode;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj instanceof DataKey == false) {
            return false;
        }
        DataKey other = (DataKey) obj;
        return hashCode == other.hashCode && keyValues.equals(other.keyValues);
    }

    /**
     * Compare the names and text values of this key with those of another, in
     * order. A shorter key comes first, and any other value comes before
     * text. Two values that aren't text count as the same here, so keys that
     * differ only in those give 0 and aren't equal.
     * @param other the key to compare with
     * @return less than 0, 0, or more than 0 where this key comes before, with,
     * or after the other
     */
    @Override
    public int compareTo(DataKey other) {
        int result = Integer.compare(keyValues.size(), other.keyValues.size());
        for (int i = 0; result == 0 && i < keyValues.size(); i++) {
            Object value = keyValues.get(i);
            Object otherValue = other.keyValues.get(i);
            result = value instanceof String && otherValue instanceof String ?
                ((String) value).compareTo((String) otherValue) :
                Boolean.compare(
                    value instanceof String,
                    otherValue instanceof String);
        }
        return result;
    }
}
