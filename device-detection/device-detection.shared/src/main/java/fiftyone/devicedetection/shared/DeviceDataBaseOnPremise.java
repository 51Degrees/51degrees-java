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

package fiftyone.devicedetection.shared;

import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.TryGetResult;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.data.ProvidesValuesAsString;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import fiftyone.pipeline.engines.services.MissingPropertyService;
import org.slf4j.Logger;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static fiftyone.pipeline.util.Types.getPrimitiveTypeMap;

/**
 * Base class used for all 51Degrees on-premise device detection results classes.
 * <p>
 * An instance reads its values from native results, and reading a value
 * writes into them, so an instance is not safe to use from several threads
 * at once. The caller is responsible for thread-safe access, for example by
 * wrapping its calls in a lock of its own. See the
 * <a href="https://github.com/51Degrees/specifications/blob/d79bbe3b2aef86273570742f6b660f29bfe72816/pipeline-specification/features/thread-safety.md#L196-L221">thread safety specification</a>.
 */
public abstract class DeviceDataBaseOnPremise extends DeviceDataBase
    implements ProvidesValuesAsString {

    /**
     * Maps each primitive type to its boxed type.
     * @deprecated no longer used, as native values are converted without
     * it. Use {@link fiftyone.pipeline.util.Types#getPrimitiveTypeMap()}
     * for the same map.
     */
    @Deprecated
    protected final Map<Class<?>, Class<?>> primitiveTypes;
    private final Object dataLock = new Object();
    private final Object getLock = new Object();
    private boolean mapPopulated = false;

    /**
     * The Properties a Flow Element that shares this instance has set, such
     * as IsCrawler, which the Agent Signature Element sets for a request
     * with a Web Bot Auth signature. Every read of one of these gives the
     * value set rather than the value in the results.
     */
    private final Set<String> setKeys =
        new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * Constructs a new instance.
     * @param logger used for logging
     * @param flowData the {@link FlowData} instance this element data will be
     *                 associated with
     * @param engine the engine which created the instance
     * @param missingPropertyService service used to determine the reason for
     *                               a property value being missing
     */
    protected DeviceDataBaseOnPremise(
        Logger logger,
        FlowData flowData,
        AspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine,
        MissingPropertyService missingPropertyService) {
        super(logger, flowData, engine, missingPropertyService);
        primitiveTypes = getPrimitiveTypeMap();
    }

    /**
     * {@inheritDoc}
     * <p>
     * A value put here, by a Flow Element that shares this instance, is the
     * value every later read gives, through the typed getters,
     * {@link #get(String)}, {@link #asKeyMap()},
     * {@link #getStoredValueAsString(String)} and the values of the
     * Property, in place of the value in the results.
     */
    @Override
    public void put(String key, Object value) {
        super.put(key, value);
        // Only a value in the form the results give is read in their
        // place. Anything else is kept as before and read from the results.
        if (value instanceof AspectPropertyValue) {
            setKeys.add(key);
        } else {
            setKeys.remove(key);
        }
    }

    @Override
    protected void onReuse() {
        super.onReuse();
        setKeys.clear();
    }

    /**
     * Whether a Flow Element that shares this instance has set the Property.
     * @param propertyName name of the Property
     * @return true if a value was set
     */
    protected boolean isSet(String propertyName) {
        return setKeys.isEmpty() == false && setKeys.contains(propertyName);
    }

    /**
     * The values of a Property a Flow Element that shares this instance has
     * set, as {@link #getValues(String)} gives them, being the one value in
     * the text form the results use. An implementation of
     * {@link #getValues(String)} returns this where it is not null.
     * @param propertyName name of the Property
     * @return the values, or null when the Property was not set
     */
    protected AspectPropertyValue<List<String>> getSetValues(
        String propertyName) {
        if (isSet(propertyName) == false) {
            return null;
        }
        Object set = super.asKeyMap().get(propertyName);
        if (set instanceof AspectPropertyValue == false) {
            return null;
        }
        AspectPropertyValue<String> text =
            asStoredString((AspectPropertyValue<?>) set);
        AspectPropertyValue<List<String>> result =
            new AspectPropertyValueDefault<>();
        if (text.hasValue()) {
            result.setValue(Collections.singletonList(text.getValue()));
        } else {
            result.setNoValueMessage(text.getNoValueMessage());
        }
        return result;
    }

    /**
     * A set value as the text the results hold for it, where a boolean is
     * True or False, as the data file writes it.
     */
    private static AspectPropertyValue<String> asStoredString(
        AspectPropertyValue<?> value) {
        AspectPropertyValue<String> result = new AspectPropertyValueDefault<>();
        if (value.hasValue()) {
            Object inner = value.getValue();
            if (inner instanceof Boolean) {
                result.setValue((Boolean) inner ? "True" : "False");
            } else {
                result.setValue(String.valueOf(inner));
            }
        } else {
            result.setNoValueMessage(value.getNoValueMessage());
        }
        return result;
    }

    /**
     * Determine whether a property is available to return values from the
     * underlying results.
     * @param propertyName name of the property to check
     * @return true if the property is available
     */
    protected abstract boolean propertyIsAvailable(String propertyName);

    /**
     * Get the values for the specified property as a {@link List}. For
     * on-premise engines, this is the raw form they are stored in the data file
     * as.
     * @param propertyName name of the property to get values for
     * @return values as a list
     */
    public abstract AspectPropertyValue<List<String>> getValues(
        String propertyName);

    /**
     * Get the value for the specified property as a {@link String}.
     * @param propertyName name of the property to the the value for
     * @return value as a string
     */
    protected abstract AspectPropertyValue<String> getValueAsString(
        String propertyName);

    /**
     * {@inheritDoc}
     * <p>
     * The Property is first read through its typed accessor, so a Property
     * that is not in the results throws, and a lazy loaded result is waited
     * for, exactly as for that accessor.
     * <p>
     * The value is read from the results instance with no lock, so this
     * instance is not safe to use from several threads at once. A caller
     * that shares it coordinates its own access.
     */
    @Override
    public AspectPropertyValue<String> getStoredValueAsString(
        String propertyName) {
        if (isSet(propertyName)) {
            Object set = super.asKeyMap().get(propertyName);
            if (set instanceof AspectPropertyValue) {
                return asStoredString((AspectPropertyValue<?>) set);
            }
        }
        getAs(propertyName,
            AspectPropertyValue.class,
            getPropertyType(propertyName));
        return getValueAsString(propertyName);
    }

    /**
     * Get the value for the specified property as an {@link Integer}. If the
     * property cannot be represented as an {@link Integer}, then the result
     * will have no value i.e. {@link AspectPropertyValue#hasValue()} == false.
     * @param propertyName name of the property to get the value for
     * @return value a an integer
     */
    protected abstract AspectPropertyValue<Integer> getValueAsInteger(
        String propertyName);

    /**
     * Get the value for the specified property as a {@link Boolean}. If the
     * property cannot be represented as a {@link Boolean}, then the result
     * will have no value i.e. {@link AspectPropertyValue#hasValue()} == false.
     * @param propertyName name of the property to get the value for
     * @return value a an integer
     */
    protected abstract AspectPropertyValue<Boolean> getValueAsBool(
        String propertyName);

    /**
     * Get the value for the specified property as a {@link Double}. If the
     * property cannot be represented as a {@link Double}, then the result
     * will have no value i.e. {@link AspectPropertyValue#hasValue()} == false.
     * @param propertyName name of the property to get the value for
     * @return value a an integer
     */
    protected abstract AspectPropertyValue<Double> getValueAsDouble(
        String propertyName);

    /**
     * Get the value for the specified property as a {@link JavaScript}.
     * @param propertyName name of the property to the the value for
     * @return value as a JavaScript
     */
    protected abstract AspectPropertyValue<JavaScript> getValueAsJavaScript(
        String propertyName);

    /**
     * Whether the map {@link #asKeyMap()} fills holds the value in the form
     * asked for. The map holds each property as the type in its metadata, so
     * a property asked for as another type is read from the results instead.
     * @param key name of the property
     * @param type the type asked for
     * @param parameterizedTypes the parameterized types asked for
     * @return true if the value in the map is in the form asked for
     */
    private boolean isHeldInMap(
        String key,
        Class<?> type,
        Class<?>[] parameterizedTypes) {
        return type.equals(AspectPropertyValue.class) == false ||
            parameterizedTypes.length == 0 ||
            parameterizedTypes[0].equals(getPropertyType(key));
    }

    /**
     * By default, the base map will not be populated as doing so is a fairly
     * expensive operation. Instead, we override the AsDictionary method to
     * populate the dictionary on-demand.
     * @return the data
     */
    @Override
    public Map<String, Object> asKeyMap() {
        if (mapPopulated == false) {
            synchronized (dataLock) {
                if (mapPopulated == false) {
                    Map<String, Object> map = new TreeMap<>(
                        String.CASE_INSENSITIVE_ORDER);
                    for (ElementPropertyMetaData property : getPipeline()
                        .getElementAvailableProperties()
                        .get(getEngines().get(0).getElementDataKey()).values()) {
                        // A value set in this instance, by a Flow Element
                        // that shares it, is kept rather than replaced by
                        // the value in the results.
                        if (isSet(property.getName())) {
                            continue;
                        }
                        map.put(property.getName().toLowerCase(Locale.ROOT),
                            getAs(property.getName(),
                                AspectPropertyValue.class,
                                property.getType()));
                    }
                    keepValues(map);
                    mapPopulated = true;
                }
            }
        }
        // Now that the base map has been populated,
        // we can return it.
        return super.asKeyMap();
    }

    /**
     * Get the {@link Class} representing the type values a property contains
     * from its name.
     * @param propertyName name of the property
     * @return value type, or {@link Object} if unknown
     */
    protected Class<?> getPropertyType(String propertyName) {
        Class<?> type = Object.class;
        Map<String, ElementPropertyMetaData> properties =
            getPipeline().getElementAvailableProperties()
                .get(getEngines().get(0).getElementDataKey());
        if (properties != null) {
            ElementPropertyMetaData property = properties.get(propertyName);
            if (property != null) {
                type = property.getType();
            }
        }
        return type;
    }

    @Override
    protected <T> TryGetResult<T> tryGetValue(
        String key,
        Class<T> type,
        Class<?>... parameterizedTypes) {
        TryGetResult<T> result = new TryGetResult<>();
        if (isSet(key)) {
            // A value set in this instance, by a Flow Element that shares
            // it such as the Agent Signature Element setting IsCrawler, is
            // read in place of the value in the results, in whatever form
            // it is asked for.
            Object obj = super.asKeyMap().get(key);
            if (type.equals(AspectPropertyValue.class) &&
                parameterizedTypes.length > 0) {
                if (parameterizedTypes[0].equals(String.class)) {
                    obj = asStoredString((AspectPropertyValue<?>) obj);
                } else if (parameterizedTypes[0].equals(List.class)) {
                    obj = getSetValues(key);
                }
            }
            try {
                result.setValue(type.cast(obj));
            } catch (ClassCastException e) {
                throw new ClassCastException(
                    "Expected property '" + key + "' to be of type '" +
                        type.getSimpleName() + "' but it is '" +
                        (obj == null ? "null" : obj.getClass().getSimpleName()) +
                        "'");
            }
            return result;
        }
        if (mapPopulated == true &&
            isHeldInMap(key, type, parameterizedTypes)) {
            // If the complete set of values has been populated, and the
            // value is wanted in the form the map holds it, then we can
            // use the base implementation to get the value from the
            // dictionary.
            return super.tryGetValue(key, type);
        } else {
            // If the complete set of values has not been populated
            // then we don't want to retrieve values for all
            // properties so just get the one we want.
            if (propertyIsAvailable(key)) {
                Class<?> valueType = type;
                if (type.equals(Object.class)) {
                    valueType = AspectPropertyValue.class;
                    parameterizedTypes = new Class<?>[]{ getPropertyType(key) };
                }
                synchronized (getLock) {
                    Object obj = null;
                    if (valueType.equals(AspectPropertyValue.class)){
                        if (parameterizedTypes.length > 0) {
                            Class<?> innerType = parameterizedTypes[0];
                            if (innerType.equals(String.class)) {
                                obj = getValueAsString(key);
                            } else if (innerType.equals(Boolean.class)) {
                                obj = getValueAsBool(key);
                            } else if (innerType.equals(Integer.class)) {
                                obj = getValueAsInteger(key);
                            } else if (innerType.equals(Double.class)) {
                                obj = getValueAsDouble(key);
                            } else if (innerType.equals(List.class)) {
                                obj = getValues(key);
                            } else if (innerType.equals(JavaScript.class)) {
                                obj = getValueAsJavaScript(key);
                            } else {
                                obj = getValueAsString(key);
                            }
                        }
                        else {
                            obj = getValueAsString(key);
                        }
                    }
                    try {
                        // A primitive type's cast accepts only null, as
                        // the value is always an AspectPropertyValue.
                        result.setValue(type.cast(obj));
                    } catch (ClassCastException e) {
                        throw new ClassCastException(
                            "Expected property '" + key + "' to be of " +
                                "type '" + type.getSimpleName() + "' but it is " +
                                "'" +
                                (obj == null ? "null" : obj.getClass().getSimpleName()) +
                                "'");
                    }
                }
            }
        }
        return result;
    }
}