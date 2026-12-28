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

import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.ElementDataSharer;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.configuration.LazyLoadingConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectDataBase;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.services.MissingPropertyService;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Base class for {@link AspectEngine}s to extend. This implements the data
 * update service and missing property service along with everything
 * already implemented by {@link FlowElementBase}.
 * @param <TData> the type of element data the engine returns
 * @param <TProperty> the type of the property metadata
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#aspect-engine">Specification</a>
 */
public abstract class AspectEngineBase<
    TData extends AspectData,
    TProperty extends AspectPropertyMetaData>
    extends FlowElementBase<TData, TProperty>
    implements AspectEngine<TData, TProperty> {

    private LazyLoadingConfiguration lazyLoadingConfiguration = null;

    /** Explains why a property has no value. */
    protected MissingPropertyService missingPropertyService;

    /**
     * Caches results, or null when there is no cache. The cache is checked
     * against the Pipeline each time it is used, so one a subclass sets
     * here directly is checked too.
     */
    protected FlowCache cache = null;

    /**
     * Construct a new instance of the {@link AspectEngine}.
     * @param logger logger instance to use for logging
     * @param aspectDataFactory the factory to use when creating a TData
     *                          instance
     */
    public AspectEngineBase(
        Logger logger,
        ElementDataFactory<TData> aspectDataFactory) {
        super(logger, aspectDataFactory);
    }

    @Override
    public abstract List<TProperty> getProperties();

    @Override
    public abstract String getDataSourceTier();

    /**
     * Set the results cache. A cache is refused while the engine is in a
     * Pipeline where another Flow Element writes the engine's Element Data,
     * because that Flow Element would write into a cached instance that
     * other requests are reading. Building such a Pipeline with the cache
     * already set fails in the same way, and so does processing a request
     * where the cache would be used. Each such request throws, and the
     * engine doesn't process it without the cache, so the refusal holds
     * until the cache or that Flow Element is taken out.
     * @param cache the cache
     * @throws PipelineConfigurationException if a Pipeline the engine is in
     * has another Flow Element that writes its Element Data
     * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/features/caching.md?plain=1#L132-L146">Caching</a>
     */
    @Override
    public void setCache(FlowCache cache) {
        if (cache != null) {
            for (Pipeline pipeline : getPipelines()) {
                refuseSharedCache(pipeline);
            }
        }
        this.cache = cache;
        cache.setFlowElement(this);
    }

    /**
     * Whether the engine has a results cache, for a Flow Element that writes
     * the engine's Element Data and refuses a Pipeline where it has one. The
     * engine's own checks read the cache itself rather than this method.
     * @return true where the engine has a results cache
     */
    public boolean hasResultsCache() {
        return cache != null;
    }

    /**
     * Refuse a Pipeline in which another Flow Element writes the engine's
     * Element Data while the engine has a cache.
     * @param pipeline the Pipeline the engine is being added to
     * @throws PipelineConfigurationException if the engine has a cache and
     * another Flow Element of the Pipeline writes its Element Data
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/features/thread-safety.md?plain=1#L243-L246">Thread safety</a>
     */
    @Override
    public void addPipeline(Pipeline pipeline) {
        if (cache != null) {
            refuseSharedCache(pipeline);
        }
        super.addPipeline(pipeline);
    }

    /**
     * Throw where another Flow Element of the Pipeline, a member of a group
     * at any depth included, has the engine's Element Data key or writes the
     * engine's Element Data as an {@link ElementDataSharer}.
     */
    private void refuseSharedCache(Pipeline pipeline) {
        if (pipeline != null &&
            writtenByAnother(pipeline.getFlowElements())) {
            throw new PipelineConfigurationException(String.format(
                "The engine '%s' has a results cache, so another Flow " +
                    "Element must not write its Element Data, and one in " +
                    "the Pipeline does.",
                getElementDataKey()));
        }
    }

    private boolean writtenByAnother(List<FlowElement<?, ?>> elements) {
        if (elements == null) {
            return false;
        }
        String key = getElementDataKey();
        for (FlowElement<?, ?> element : elements) {
            if (element == this) {
                continue;
            }
            if (element instanceof ParallelElements) {
                if (writtenByAnother(
                    ((ParallelElements) element).getFlowElements())) {
                    return true;
                }
                continue;
            }
            if (key.equalsIgnoreCase(element.getElementDataKey())) {
                return true;
            }
            if (element instanceof ElementDataSharer) {
                for (String shared :
                    ((ElementDataSharer) element).getSharedElementDataKeys()) {
                    if (key.equalsIgnoreCase(shared)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Deprecated, and has no effect. The configuration is kept so that it can
     * be read back, but the Engine always processes on the thread that
     * processes the Flow Data, and no executor is created. Long-running work
     * is a lazy property of the Engine's own Element Data instead.
     * @param configuration ignored apart from being kept
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/advanced-features/lazy-loading.md">Specification</a>
     */
    @Override
    public void setLazyLoading(LazyLoadingConfiguration configuration) {
        this.lazyLoadingConfiguration = configuration;
    }

    @Override
    public LazyLoadingConfiguration getLazyLoadingConfiguration() {
        return lazyLoadingConfiguration;
    }

    /**
     * Deprecated. Lazy loading has no effect, so no executor is created.
     * @return always null
     */
    @Override
    public ExecutorService getExecutor() {
        return null;
    }

    /**
     * Extending classes must implement this method. It should perform the
     * required processing and update the specified aspect data instance.
     * @param flowData the {@link FlowData} instance that provides the evidence
     * @param aspectData the {@link AspectData} instance to populate with the
     *                   results of processing
     * @throws Exception if there was an exception during processing
     */
    protected abstract void processEngine(FlowData flowData, TData aspectData) throws Exception;

    /**
     * Implementation of method from the base class {@link FlowElementBase}.
     * This exists to centralise the results caching logic.
     * @param flowData the {@link FlowData} instance that provides the evidence
     *                 and holds the result.
     * @throws Exception if there was an exception during processing
     */
    @Override
    protected final void processInternal(FlowData flowData) throws Exception {
        processWithCache(flowData);
    }

    /**
     * Whether a processed result may be stored in the cache. A result that
     * holds a value created for the one request that asked for it, such as a
     * 51Did, must be neither stored nor served. See the
     * <a href="https://github.com/51Degrees/specifications/blob/d79bbe3b2aef86273570742f6b660f29bfe72816/pipeline-specification/features/caching.md#L151-L156">caching specification</a>:
     * "A cache MUST NOT store a result that holds such a value, and MUST NOT
     * serve one that it finds."
     * <p>
     * It is asked about a processed result before it is stored.
     * {@link #isServable} is asked about a result found in the cache before
     * it is served.
     * @param data the result to check
     * @return true, unless an engine overrides this to keep a result out of
     * the cache
     */
    protected boolean isCacheable(TData data) {
        return true;
    }

    /**
     * Whether a result found in the cache may be served. By default the
     * answer is {@link #isCacheable}'s. An engine whose result is still being
     * worked out by a lazy task when it is stored overrides this, so that a
     * result is served only once its task has finished and the finished
     * result may be served.
     * @param data the result found in the cache
     * @return true if the result may be served
     */
    protected boolean isServable(TData data) {
        return isCacheable(data);
    }

    /**
     * Whether the cache is used for this Flow Data at all. Where it is not,
     * no result is served from the cache and the processed result is not
     * stored in it. An engine overrides this for a request whose result is
     * created for that one request, as its Evidence shows before processing,
     * and for one whose Evidence lacks a value the result depends on, because
     * the cache key is made from the Evidence.
     * @param flowData the {@link FlowData} being processed
     * @return true, unless an engine overrides this to keep the request away
     * from the cache
     */
    protected boolean isCacheUsed(FlowData flowData) {
        return true;
    }

    /**
     * Private method that checks if the result is already in the cache or not.
     * If it is then the result is added to 'data', if not then
     * {@link #processEngine(FlowData, AspectData)}is called to do so.
     * @param flowData the {@link FlowData} instance that provides the evidence
     *                 and holds the result.
     * @throws Exception if there was an exception during processing
     */
    private void processWithCache(final FlowData flowData) throws Exception {
        TData cacheResult = null;
        boolean cacheUsed = cache != null && isCacheUsed(flowData);

        if (cacheUsed) {
            // Checked here as well as when the cache is set and when the
            // engine is added to a Pipeline, because the cache and the keys
            // other Flow Elements write can change after those checks.
            refuseSharedCache(flowData.getPipeline());
            Object cacheResultsObject = cache.get(flowData);
            Class<TData> type = getTypedDataKey().getType();
            if (type.isInstance(cacheResultsObject)) {
                TData cached = type.cast(cacheResultsObject);
                if (isServable(cached)) {
                    cacheResult = cached;
                }
            }
        }
        // If we don't have a result from the cache then
        // run through the normal processing.
        if (cacheResult == null) {
            // If the flow data already contains an entry for this
            // element's key then use it. Otherwise, create a new
            // aspect data instance and add it to the flow data.
            final TData aspectData =
                flowData.getOrAdd(getTypedDataKey(), getDataFactory());
            if (aspectData.getEngines().contains(this) == false) {
                ((AspectDataBase) aspectData).addEngine(this);
            }

            // Process on this thread, whether or not the deprecated lazy
            // loading option is set, then cache the result if it may be.
            processEngine(flowData, aspectData);
            if (cacheUsed) {
                putInCache(flowData, aspectData);
            }
        } else {
            // We have a result from the cache so add it
            // into the flow data.
            flowData.getOrAdd(getTypedDataKey(), new DataFactorySimple<>(cacheResult));
        }
    }

    /**
     * Add a processed result to the cache, if there is one and the result
     * may be cached. A result that is stored is kept out of its pool,
     * because the cache holds it after this Flow Data is closed.
     * @param flowData the {@link FlowData} whose Evidence makes the key
     * @param aspectData the processed result
     */
    private void putInCache(FlowData flowData, TData aspectData) {
        if (cache != null && isCacheable(aspectData)) {
            if (aspectData instanceof ElementDataBase) {
                ((ElementDataBase) aspectData).keepFromPool();
            }
            cache.put(flowData, aspectData);
        }
    }

    @Override
    protected void managedResourcesCleanup() {
        if (cache != null) {
            try {
                cache.close();
            } catch (IOException e) {
                logger.warn("Exception closing the cache", e);
            }
        }
    }
}