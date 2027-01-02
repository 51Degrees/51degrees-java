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

package fiftyone.pipeline.core.flowelements;

import fiftyone.pipeline.core.data.*;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

/**
 * ParallelElements executes it's child {@link FlowElement} objects in parallel.
 * A {@link Pipeline} lists a parallel group as one of these, so code that
 * needs every Flow Element in use, such as the usage sharing element, reads
 * the group's members with {@link #getFlowElements()}. The constructor is
 * package-private, so only the Pipeline builders create one.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/advanced-features/parallel-processing.md">Specification</a>
 */
public class ParallelElements
    extends FlowElementBase<ElementData, ElementPropertyMetaData> {

    private final ExecutorService threadPool;
    private List<FlowElement<?, ?>> flowElements;

    private EvidenceKeyFilterAggregator evidenceKeyFilter;

    /**
     * Constructor
     * @param logger used for logging
     * @param flowElements the list of {@link FlowElement} instances to execute
     *                    when Process is called
     */
    ParallelElements(Logger logger, List<FlowElement<?, ?>> flowElements) {
        super(logger, null);
        threadPool = Executors.newCachedThreadPool();
        this.flowElements = flowElements;
    }

    /**
     * Get an unmodifiable list of the child {@link FlowElement} instances.
     * @return child {@link FlowElement}s
     */
    public List<FlowElement<?, ?>> getFlowElements() {
        return Collections.unmodifiableList(flowElements);
    }

    @Override
    protected Class<ElementData> getDataType() {
        return ElementData.class;
    }

    @Override
    protected void processInternal(FlowData flowData) throws Exception {
        List<FlowElementCallable> parallelCallers = new ArrayList<>(flowElements.size());
        for (FlowElement<?, ?> element : flowElements) {
            parallelCallers.add(new FlowElementCallable(element, flowData));
        }
        for (FlowError error : runMembers(flowData, parallelCallers)) {
            flowData.addError(error);
        }
    }

    /**
     * Run every member and wait for them all to stop. While they run, the
     * Flow Data adds the errors members record under its errors lock.
     * @return the errors the members threw, in the order of the members
     */
    private List<FlowError> runMembers(
        FlowData flowData,
        List<FlowElementCallable> parallelCallers) {
        FlowDataDefault running = flowData instanceof FlowDataDefault ?
            (FlowDataDefault) flowData :
            null;
        List<Future<FlowError>> started =
            new ArrayList<>(parallelCallers.size());
        List<FlowError> errors = new ArrayList<>();
        if (running != null) {
            running.groupStarted();
        }
        try {
            for (FlowElementCallable caller : parallelCallers) {
                started.add(threadPool.submit(caller));
            }
        } finally {
            try {
                waitForMembers(started, errors);
            } finally {
                if (running != null) {
                    running.groupStopped();
                }
            }
        }
        return errors;
    }

    /**
     * Wait for every member and collect the errors they threw. The interrupt
     * status of this thread is kept.
     */
    private void waitForMembers(
        List<Future<FlowError>> started,
        List<FlowError> errors) {
        boolean interrupted = false;
        try {
            for (Future<FlowError> member : started) {
                boolean stopped = false;
                while (stopped == false) {
                    try {
                        FlowError error = member.get();
                        if (error != null) {
                            errors.add(error);
                        }
                        stopped = true;
                    } catch (InterruptedException e) {
                        interrupted = true;
                    } catch (ExecutionException e) {
                        errors.add(new FlowError.Default(e, this));
                        stopped = true;
                    }
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public String getElementDataKey() {
        // This is because ParallelElements instances cannot translate
        // FlowData to a single ElementData (because they contain
        // multiple elements and each element could have it's own data)
        throw new UnsupportedOperationException();
    }

    /**
     * Get a filter that will only include the evidence keys that can be used by
     * at least one {@link FlowElement} within this pipeline.
     * @return evidence key filter
     */
    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        if (evidenceKeyFilter == null) {
            evidenceKeyFilter = new EvidenceKeyFilterAggregator();
            for (FlowElement<?, ?> element : flowElements) {
                evidenceKeyFilter.addFilter(element.getEvidenceKeyFilter());
            }
        }
        return evidenceKeyFilter;
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean isConcurrent() {
        return true;
    }

    /**
     * @return true if every child element has loaded its properties
     */
    @Override
    public boolean hasLoadedProperties() {
        for (FlowElement<?, ?> element : flowElements) {
            if (element.hasLoadedProperties() == false) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void managedResourcesCleanup() {
        for (FlowElement<?, ?> element : flowElements) {
            try {
                element.close();
            } catch (Exception e) {
                // do nothing, we still want to close the others.
            }
        }
        threadPool.shutdown();
        flowElements = null;

    }

    @Override
    protected void unmanagedResourcesCleanup() {

    }

    /**
     * Callable class to wrap a {@link FlowElement} in when running in parallel.
     */
    private static class FlowElementCallable implements Callable<FlowError> {

        private final FlowData _flowData;
        private final FlowElement<?, ?> _element;

        /**
         * The call the group runs in, which the member runs in too.
         */
        private final RunningCalls.Call _call = RunningCalls.current();

        private FlowElementCallable(FlowElement<?, ?> element, FlowData flowData) {
            _element = element;
            _flowData = flowData;
        }

        /**
         * Call the {@link FlowElement#process} method and return, catching any
         * errors and returning a FlowError on failure.
         * @return null on success, FlowError on failure
         */
        @Override
        public FlowError call() {
            RunningCalls.setCurrent(_call);
            try {
                _element.process(_flowData);
            } catch (Throwable e) {
                return new FlowError.Default(e, _element);
            } finally {
                RunningCalls.setCurrent(null);
            }
            return null;
        }
    }
}