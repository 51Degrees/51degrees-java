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

package fiftyone.pipeline.engines.caching;

import fiftyone.pipeline.core.data.DataKey;
import fiftyone.pipeline.core.data.DataKeyBuilder;
import fiftyone.pipeline.core.data.DataKeyBuilderDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Makes the cache keys of an engine in a Pipeline where another Flow Element
 * has the engine's Element Data key. "The cache key MUST include the Evidence
 * keys of all the Flow Elements whose output is in the cache."
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/caching.md">Specification</a>
 */
final class SharedDataKeys {

    private final PipelineMark mark;
    private final List<FlowElement<?, ?>> others;

    private SharedDataKeys(
        Pipeline pipeline,
        List<FlowElement<?, ?>> others) {
        this.mark = new PipelineMark(pipeline);
        this.others = others;
    }

    /**
     * What makes the keys of an engine in a Pipeline.
     * @param engine the engine
     * @param pipeline the Pipeline
     * @return what makes the keys, or null where no other Flow Element has
     * the engine's Element Data key, so that the engine's own filter is
     * enough
     */
    static SharedDataKeys of(FlowElement<?, ?> engine, Pipeline pipeline) {
        List<FlowElement<?, ?>> others = new ArrayList<>();
        int shared = 0;
        // An element doesn't say which others it works from, so all those up
        // to the last one with the key are taken in. Those after it have no
        // part in the results.
        for (FlowElement<?, ?> step : pipeline.getFlowElements()) {
            if (add(engine, step, others)) {
                shared = others.size();
            }
        }
        return shared == 0 ?
            null :
            new SharedDataKeys(
                pipeline, new ArrayList<>(others.subList(0, shared)));
    }

    /**
     * Adds an element, or each member of a parallel group, but not the
     * engine.
     * @return true if one of those added has the engine's key
     */
    private static boolean add(
        FlowElement<?, ?> engine,
        FlowElement<?, ?> element,
        List<FlowElement<?, ?>> to) {
        if (element == engine) {
            return false;
        }
        if (element instanceof ParallelElements) {
            boolean shares = false;
            for (FlowElement<?, ?> member :
                ((ParallelElements) element).getFlowElements()) {
                shares |= add(engine, member, to);
            }
            return shares;
        }
        to.add(element);
        String key = engine.getElementDataKey();
        return key != null && key.equalsIgnoreCase(element.getElementDataKey());
    }

    /**
     * The key of a request, good for this Pipeline alone.
     * @param flowData the request
     * @param own the filter for the engine's own part of the key
     * @return the key
     */
    DataKey generate(FlowData flowData, EvidenceKeyFilter own) {
        DataKeyBuilder builder = new DataKeyBuilderDefault();
        builder.add(-1, null, mark);
        Map<String, Object> values = flowData.getEvidence().asKeyMap();
        EvidenceKeyFilter engine = own.forEvidence(values);
        for (Map.Entry<String, Object> evidence : values.entrySet()) {
            String name = evidence.getKey();
            // Another element can use the whole value, where the engine may
            // only use a part of it.
            if (includedByAnother(name)) {
                builder.add(0, name, evidence.getValue());
            } else if (engine.include(name)) {
                builder.add(0, name,
                    engine.getDataKeyValue(name, evidence.getValue()));
            }
        }
        return builder.build();
    }

    private boolean includedByAnother(String name) {
        for (FlowElement<?, ?> element : others) {
            // The filter is asked for each time, because an element can have
            // a new one once its data has been refreshed. An element that
            // can't say what it accepts, such as a Cloud Request Engine that
            // hasn't reached the cloud service, may use any key.
            try {
                if (element.getEvidenceKeyFilter().include(name)) {
                    return true;
                }
            } catch (RuntimeException e) {
                return true;
            }
        }
        return false;
    }

    /**
     * Marks a key as a Pipeline's, without keeping a Pipeline that's no
     * longer used in memory.
     */
    static final class PipelineMark {

        private final WeakReference<Pipeline> pipeline;
        private final int hashCode;

        PipelineMark(Pipeline pipeline) {
            this.pipeline = new WeakReference<>(pipeline);
            this.hashCode = System.identityHashCode(pipeline);
        }

        boolean isOf(Pipeline other) {
            return other != null && pipeline.get() == other;
        }

        @Override
        public int hashCode() {
            return hashCode;
        }

        @Override
        public boolean equals(Object other) {
            return this == other ||
                (other instanceof PipelineMark &&
                    isOf(((PipelineMark) other).pipeline.get()));
        }
    }
}
