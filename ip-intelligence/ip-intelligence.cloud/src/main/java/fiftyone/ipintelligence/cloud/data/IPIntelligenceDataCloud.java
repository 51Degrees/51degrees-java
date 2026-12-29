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

import fiftyone.ipintelligence.shared.IPIntelligenceData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;

import java.util.List;

/**
 * Cloud specific interface for {@link IPIntelligenceData}.
 */
public interface IPIntelligenceDataCloud extends IPIntelligenceData {

    /**
     * Get the values for the specified property as weighted values, whether or
     * not its own getter gives it as such. A value the cloud gives a weighting
     * has that weighting. A value it gives none is the property's only one, so
     * it has all of the weighting, 65535.
     * <p>
     * A value another element has set is given, as {@link #get(String)} gives
     * it. The on-premise data's method of this name reads the engine's own
     * values, and gives null where the first two types aren't the ones below.
     * </p>
     * @param propertyName name of the property to get values for, in any case
     * @param parametrizedTypes {@link List},
     * {@link fiftyone.pipeline.core.data.IWeightedValue}, and the type to give
     * each value as
     * @return the weighted values as a list, or the reason there are none
     * @throws fiftyone.pipeline.engines.exceptions.PropertyMissingException
     * where the property is missing
     * @throws IllegalArgumentException where the first two types are others,
     * or the values can't be given as the third
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/ip-intelligence-specification/data-model.md#user-facing-structure">Specification</a>
     */
    default AspectPropertyValue<List<?>> getValues(
        String propertyName,
        Class<?>[] parametrizedTypes) {
        return WeightedValues.of(get(propertyName), parametrizedTypes);
    }
}
