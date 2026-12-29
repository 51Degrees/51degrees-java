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

package fiftyone.pipeline.engines.flowelements;

import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.configuration.LazyLoadingConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.services.DataUpdateService;

import java.util.concurrent.ExecutorService;

/**
 * AspectEngines are a subset of {@link FlowElement}s 
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#aspect-engine">Specification</a>
 * @param <TData> the type of aspect data that the flow element will write to
 * @param <TProperty> the type of meta data that the flow element will supply
 *                    about the properties it populates.
 */
public interface AspectEngine<
    TData extends AspectData,
    TProperty extends AspectPropertyMetaData>
    extends FlowElement<TData, TProperty> {

    /**
     * Set the results cache.
     * This is used to store the results of queries against the evidence that
     * was provided.
     * If the same evidence is provided again then the cached response is
     * returned without needing to call the engine itself.
     * @param cache the cache to use
     */
    void setCache(FlowCache cache);

    /**
     * The filter for the Evidence that makes the key of the results cache. It
     * is the Evidence the engine accepts, unless the engine overrides this
     * because some of that Evidence changes none of its results.
     * @return the filter
     */
    default EvidenceKeyFilter getCacheKeyFilter() {
        return getEvidenceKeyFilter();
    }

    /**
     * Get the tier to which the current data source belongs.
     * For 51Degrees this will usually be one of:
     * Lite
     * Premium
     * Enterprise
     * @return data tier
     */
    String getDataSourceTier();

    /**
     * Deprecated, and has no effect. Every Engine processes on the thread
     * that processes the Flow Data, whether this is set or not. Long-running
     * work is a lazy property of the Engine's own Element Data instead.
     * @param configuration kept, but not used
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/advanced-features/lazy-loading.md">Specification</a>
     */
    void setLazyLoading(LazyLoadingConfiguration configuration);

    /**
     * Deprecated. Get the lazy loading configuration that was set, which has
     * no effect.
     * @return lazy loading configuration, or null if none was set
     */
    LazyLoadingConfiguration getLazyLoadingConfiguration();

    /**
     * Deprecated. Lazy loading has no effect, so an Engine starts no
     * processing threads.
     * @return null, as no executor is used
     */
    ExecutorService getExecutor();
}
