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

package fiftyone.devicedetection.examples.shared;

import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;


public class PropertyHelper {
    /**
     * Try to carry out a 'get' on a property getter, and catch a
     * {@link PropertyMissingException} to avoid the example breaking if the
     * resource key, or data file are not configured correctly by the user.
     *
     * @param supplier to use e.g. DeviceData::getIsMobile()
     * @return value
     */
    public static <T> AspectPropertyValue<T> tryGet(Supplier<AspectPropertyValue<T>> supplier) {
        try {
            return supplier.get();
        } catch (PropertyMissingException e) {
            String message =
                    "The property '" + e.getPropertyName() + "' is not " +
                    "available with the data file or resource key in use. " +
                    "Contact us about one that has it at " +
                    "https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=shared-src-main-java-fiftyone-devicedetection-examples-shared-propertyhelper.java&utm_term=property-not-available";
            AspectPropertyValue<T> result = new AspectPropertyValueDefault<>();
            result.setNoValueMessage(message);
            return result;
        }
    }

    /**
     * The value of a property as text, for when the resource key's list
     * of properties could not be loaded. Which properties the key has is
     * then not known, so a missing property is given as unknown, with no
     * word about paid properties.
     *
     * @param supplier to use e.g. DeviceData::getDeviceType()
     * @param <T> the type
     * @return the value, or why it is unknown
     */
    public static <T> String asStringOrUnknown(Supplier<AspectPropertyValue<T>> supplier) {
        try {
            return asString(supplier.get());
        } catch (PropertyMissingException e) {
            return LIST_NOT_LOADED;
        }
    }

    /**
     * What {@link #asStringOrUnknown} gives for a property when the
     * resource key's list of properties could not be loaded.
     */
    public static final String LIST_NOT_LOADED = "Unknown. The resource " +
            "key's list of properties could not be loaded.";

    /**
     * Helper to get the value of a property as a string
     * @param value the property value
     * @param <T> the type
     * @return a string representation of the value or a "no value" message
     */
    public static <T> String asString(AspectPropertyValue<T> value) {
        if (value.hasValue()) {
            Object object = value.getValue();
            if (object instanceof List) {
                return ((List<?>) object).stream()
                        .map(Object::toString)
                        .collect(Collectors.joining(", "));
            }
            return value.getValue().toString();
        }
        return "Unknown. " + value.getNoValueMessage();
    }

}
