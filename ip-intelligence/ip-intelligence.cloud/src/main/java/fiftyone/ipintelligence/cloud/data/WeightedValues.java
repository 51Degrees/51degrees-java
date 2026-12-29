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
import java.util.regex.Pattern;

/**
 * Gives a value of the cloud engine's data as weighted values.
 */
final class WeightedValues {

    /**
     * The weighting of the only value of a property, which has all of it.
     */
    private static final int FULL_RAW_WEIGHTING = 65535;

    /** Four numbers from 0 to 255 with dots between them. */
    private static final Pattern IPV4 = Pattern.compile(
        "(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9]?[0-9])(?:\\.(?!$)|$)){4}");

    /** Only what an IPv6 address is written with, and at least one colon. */
    private static final Pattern IPV6 = Pattern.compile(
        "[0-9a-fA-F]*:[0-9a-fA-F:.]*");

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
        if (value == null) {
            return result;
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
     * the cloud gives each weighted value as text. A list with no weightings
     * is one value, so it is only given as a list.
     * @param type the type
     * @param value the value
     * @return the value as the type
     */
    private static Object as(Class<?> type, Object value) {
        if (value == null || type.isInstance(value)) {
            return value;
        }
        if (value instanceof List) {
            throw new IllegalArgumentException(
                "A list can't be given as " + type.getName());
        }
        String text = textOf(value);
        if (type.equals(String.class)) {
            return text;
        } else if (type.equals(Boolean.class) || type.equals(boolean.class)) {
            return booleanOf(text);
        } else if (type.equals(Double.class) || type.equals(double.class)) {
            return Double.valueOf(text);
        } else if (type.equals(Float.class) || type.equals(float.class)) {
            return Float.valueOf(text);
        } else if (type.equals(Integer.class) || type.equals(int.class)) {
            return Integer.valueOf(text);
        } else if (type.equals(WktString.class)) {
            return new WktString(text);
        } else if (InetAddress.class.isAssignableFrom(type)) {
            return addressOf(type, text);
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

    private static Boolean booleanOf(String text) {
        if ("true".equalsIgnoreCase(text)) {
            return Boolean.TRUE;
        } else if ("false".equalsIgnoreCase(text)) {
            return Boolean.FALSE;
        }
        throw new IllegalArgumentException("Not true or false: " + text);
    }

    private static InetAddress addressOf(Class<?> type, String text) {
        // getByName reads both forms as addresses and never as names.
        if (IPV4.matcher(text).matches() == false &&
            IPV6.matcher(text).matches() == false) {
            throw new IllegalArgumentException("Not an IP address: " + text);
        }
        try {
            InetAddress address = InetAddress.getByName(text);
            if (type.isInstance(address) == false) {
                throw new IllegalArgumentException(
                    text + " can't be given as " + type.getName());
            }
            return address;
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not an IP address: " + text, e);
        }
    }
}
