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

import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.exceptions.NoValueException;

/**
 * A value that cannot be changed once made. The element answers a request
 * with no signature from instances of this class made once, so that the
 * ordinary case allocates nothing, and an instance shared by every request
 * must refuse to be changed by any one of them.
 * @param <T> the type of the value
 */
final class FixedValue<T> implements AspectPropertyValue<T> {

    private final T value;
    private final String noValueMessage;

    private FixedValue(T value, String noValueMessage) {
        this.value = value;
        this.noValueMessage = noValueMessage;
    }

    /**
     * A value that has a value.
     * @param value the value, which must not be null
     * @param <T> the type of the value
     * @return the value
     */
    static <T> FixedValue<T> of(T value) {
        return new FixedValue<>(value, null);
    }

    /**
     * A value with no value, carrying the reason why.
     * @param message why there is no value
     * @param <T> the type the value would have had
     * @return the value
     */
    static <T> FixedValue<T> none(String message) {
        return new FixedValue<>(null, message);
    }

    @Override
    public boolean hasValue() {
        return value != null;
    }

    @Override
    public T getValue() throws NoValueException {
        if (value == null) {
            throw new NoValueException(noValueMessage);
        }
        return value;
    }

    @Override
    public void setValue(T value) {
        throw new UnsupportedOperationException(
            "This value is shared and cannot be changed.");
    }

    @Override
    public String getNoValueMessage() {
        return noValueMessage;
    }

    @Override
    public void setNoValueMessage(String message) {
        throw new UnsupportedOperationException(
            "This value is shared and cannot be changed.");
    }

    @Override
    public int hashCode() {
        return value == null ? 0 : value.hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        if (value == null || obj instanceof AspectPropertyValue == false) {
            return false;
        }
        AspectPropertyValue<?> other = (AspectPropertyValue<?>) obj;
        return other.hasValue() && value.equals(other.getValue());
    }

    @Override
    public String toString() {
        return value == null ? "NULL" : value.toString();
    }
}
