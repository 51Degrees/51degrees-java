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

package fiftyone.pipeline.engines.caching;

import fiftyone.pipeline.core.data.DataKey;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.flowelements.AspectEngine;

/**
 * Default implementation of {@link FlowCache} using the
 * {@link DataKeyedCacheBase}.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/caching.md">Specification</a>
 */
public class FlowCacheDefault
    extends DataKeyedCacheBase<ElementData>
    implements FlowCache {

    private FlowElement<?, ?> flowElement;

    /** The Pipeline of the last request, and what makes its keys. */
    private volatile Known known = null;

    /**
     * Create a new instance.
     *
     * @param configuration the cache size and other settings
     */
    public FlowCacheDefault(CacheConfiguration configuration) {
        super(configuration);
    }

    @Override
    public FlowElement<?, ?> getFlowElement() {
        return flowElement;
    }

    @Override
    public void setFlowElement(FlowElement<?, ?> flowElement) {
        this.flowElement = flowElement;
        known = null;
    }

    @Override
    protected EvidenceKeyFilter getFilter() {
        return keyFilterOf(flowElement);
    }

    /**
     * The filter for the Evidence that makes the cache key of an element.
     * @param element the element whose results are cached
     * @return what {@link AspectEngine#getCacheKeyFilter()} gives for an
     * engine, and otherwise the Evidence the element accepts
     */
    public static EvidenceKeyFilter keyFilterOf(FlowElement<?, ?> element) {
        return element instanceof AspectEngine ?
            ((AspectEngine<?, ?>) element).getCacheKeyFilter() :
            element.getEvidenceKeyFilter();
    }

    /**
     * {@inheritDoc}
     * <p>
     * Where another Flow Element in the Pipeline has the engine's Element
     * Data key, the key has the Evidence of every Flow Element up to that
     * one, and is good for this Pipeline only.
     */
    @Override
    protected DataKey generateKey(FlowData flowData) {
        Pipeline pipeline = flowData.getPipeline();
        if (pipeline == null || flowElement == null) {
            return super.generateKey(flowData);
        }
        Known current = known;
        if (current == null || current.pipeline.isOf(pipeline) == false) {
            current = new Known(flowElement, pipeline);
            known = current;
        }
        return current.keys == null ?
            super.generateKey(flowData) :
            current.keys.generate(flowData, getFilter());
    }

    private static final class Known {

        private final SharedDataKeys.PipelineMark pipeline;

        /** Null where the engine shares its Element Data key with nobody. */
        private final SharedDataKeys keys;

        private Known(FlowElement<?, ?> engine, Pipeline pipeline) {
            this.pipeline = new SharedDataKeys.PipelineMark(pipeline);
            this.keys = SharedDataKeys.of(engine, pipeline);
        }
    }
}
