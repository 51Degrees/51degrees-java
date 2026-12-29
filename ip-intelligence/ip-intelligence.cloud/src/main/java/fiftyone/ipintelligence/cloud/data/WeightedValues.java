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

package fiftyone.ipintelligence.cloud.data;

import fiftyone.pipeline.core.data.IWeightedValue;
import fiftyone.pipeline.core.data.WeightedValue;
import fiftyone.pipeline.core.data.WktString;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Gives a value of the cloud engine's data as weighted values.
 */
final class WeightedValues {

    /**
     * The weighting of the only value of a property, which has all of it.
     */
    private static final int FULL_RAW_WEIGHTING = 65535;

    private WeightedValues() {
    }

    /**
     * Give a property as weighted values.
     * @param held the property as the data holds it
     * @param types {@link List}, {@link IWeightedValue}, and the type to give
     * each value as
     * @return the weighted values, or the reason there are none
     */
    static AspectPropertyValue<List<?>> of(Object held, Class<?>[] types) {
        if (types.length < 3 ||
            (types[1].equals(IWeightedValue.class) == false &&
                types[1].equals(WeightedValue.class) == false)) {
            throw new IllegalArgumentException(
                "The types have to be List, IWeightedValue, and the type of " +
                    "each value.");
        }
        AspectPropertyValue<List<?>> result =
            new AspectPropertyValueDefault<>();
        Object value = held;
        if (held instanceof AspectPropertyValue) {
            AspectPropertyValue<?> property = (AspectPropertyValue<?>) held;
            if (property.hasValue() == false) {
                result.setNoValueMessage(property.getNoValueMessage());
                return result;
            }
            value = property.getValue();
        }
        List<IWeightedValue<?>> weighted = new ArrayList<>();
        for (Object item : isWeighted(value)
            ? (List<?>) value
            : Collections.singletonList(
                new WeightedValue<>(FULL_RAW_WEIGHTING, value))) {
            IWeightedValue<?> each = (IWeightedValue<?>) item;
            weighted.add(new WeightedValue<>(
                each.getRawWeighting(), as(types[2], each.getValue())));
        }
        result.setValue(weighted);
        return result;
    }

    private static boolean isWeighted(Object value) {
        return value instanceof List &&
            ((List<?>) value).stream().allMatch(
                item -> item instanceof IWeightedValue);
    }

    /**
     * Give a value as a type, from its text where it is of another type, as
     * the cloud gives each weighted value as text.
     * @param type the type
     * @param value the value
     * @return the value as the type
     */
    private static Object as(Class<?> type, Object value) {
        if (value == null || type.isInstance(value)) {
            return value;
        }
        String text = textOf(value);
        if (type.equals(String.class)) {
            return text;
        } else if (type.equals(Boolean.class)) {
            return Boolean.valueOf(text);
        } else if (type.equals(Double.class)) {
            return Double.valueOf(text);
        } else if (type.equals(Float.class)) {
            return Float.valueOf(text);
        } else if (type.equals(Integer.class)) {
            return Integer.valueOf(text);
        } else if (type.equals(WktString.class)) {
            return new WktString(text);
        } else if (InetAddress.class.isAssignableFrom(type)) {
            return addressOf(text);
        }
        throw new IllegalArgumentException(
            "Unsupported value type: " + type.getName());
    }

    private static String textOf(Object value) {
        if (value instanceof WktString) {
            return ((WktString) value).getValue();
        } else if (value instanceof InetAddress) {
            return ((InetAddress) value).getHostAddress();
        }
        return value.toString();
    }

    private static InetAddress addressOf(String text) {
        // An address is only digits, dots, and colons, so no name is looked up.
        if (text.matches("[0-9a-fA-F:.]*[.:][0-9a-fA-F:.]*") == false) {
            throw new IllegalArgumentException("Not an IP address: " + text);
        }
        try {
            return InetAddress.getByName(text);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not an IP address: " + text, e);
        }
    }
}
