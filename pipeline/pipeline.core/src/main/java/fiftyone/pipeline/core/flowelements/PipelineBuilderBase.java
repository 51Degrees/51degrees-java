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

import fiftyone.pipeline.annotations.AlternateName;
import fiftyone.pipeline.annotations.DefaultValue;
import fiftyone.pipeline.core.Constants;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.FlowDataFactory;
import fiftyone.pipeline.core.services.PipelineService;

import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Abstract base class for all Pipeline builders. The default implementation is
 * {@link PipelineBuilder}.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#pipeline-builder">Specification</a>
 * @param <T> the builder type
 */

public abstract class PipelineBuilderBase<T extends PipelineBuilderBase<T>> {

    /**
     * The {@link ILoggerFactory} used to create any loggers required by
     * instances being built by the builder.
     */
    protected final ILoggerFactory loggerFactory;

    /**
     * Logger created from {@link #loggerFactory} to allow logging in this
     * builder.
     */
    protected final Logger logger;

    /**
     * List of flow elements to add to the Pipeline.
     */
    protected final List<FlowElement<?, ?>> flowElements = new ArrayList<>();

    /**
     * List of services to be managed by the Pipeline.
     */
    protected final List<PipelineService> services = new ArrayList<>();
    
    /** Whether the Pipeline closes its elements when it is closed. */
    protected boolean autoCloseElements =
        Constants.DEFAULT_AUTO_CLOSE_ELEMENTS;

    /**
     * Whether the Pipeline records errors from processing instead of throwing
     * them.
     */
    protected boolean suppressProcessExceptions =
        Constants.DEFAULT_SUPPRESS_PROCESS_EXCEPTIONS;

    /**
     * Construct a new instance using the default {@link ILoggerFactory}
     * implementation returned by the {@link LoggerFactory#getILoggerFactory()}
     * method.
     */
    public PipelineBuilderBase() {
        this(LoggerFactory.getILoggerFactory());
    }

    /**
     * Construct a new instance.
     * @param loggerFactory the {@link ILoggerFactory} used to create any
     *                      loggers required by instances being built by the
     *                      builder
     */
    public PipelineBuilderBase(ILoggerFactory loggerFactory) {
        this.loggerFactory = loggerFactory;
        this.logger = loggerFactory.getLogger(getClass().getName());
    }

    /**
     * This builder as its own type, returned by the fluent setters so that a
     * chain of calls keeps the type of the builder in use. A subclass may
     * override it to return this without a cast.
     * @return this builder
     */
    @SuppressWarnings("unchecked")
    protected T self() {
        return (T) this;
    }

    /**
     * The elements added so far.
     *
     * @return the elements
     */
    protected List<FlowElement<?, ?>> getFlowElements() {
        return flowElements;
    }

    /**
     * Build the {@link Pipeline} using the {@link FlowElement}s added.
     * @return new {@link Pipeline} instance
     * @throws Exception if a pipeline could not be constructed
     */
    public Pipeline build() throws Exception {
        onPreBuild();
        Pipeline pipeline = new PipelineDefault(
            loggerFactory.getLogger(Pipeline.class.getName()),
            withRunsLastAtEnd(flowElements),
            getFlowDataFactory(),
            autoCloseElements,
            suppressProcessExceptions);
        addServicesToPipeline(pipeline);
        return pipeline;
    }

    /**
     * After a build has failed, close the Flow Elements this builder made
     * itself and take them out of its list, because no caller holds them to
     * close. A failure to close one is added to the build's error.
     * @param made the Flow Elements this builder made
     * @param error the error the build failed with
     */
    protected void closeMadeElements(
        List<? extends FlowElement<?, ?>> made,
        Exception error) {
        for (FlowElement<?, ?> element : made) {
            getFlowElements().remove(element);
            try {
                element.close();
            } catch (Exception e) {
                error.addSuppressed(e);
            }
        }
    }

    /**
     * The Flow Elements in the order the Pipeline runs them. A Flow Element
     * that must run last, such as the usage sharing element, is moved after
     * every other Flow Element and out of any parallel group, with a
     * warning, so that a Pipeline that puts it elsewhere still builds.
     * Several keep their order among themselves.
     * @param elements the Flow Elements as added, in order
     * @return the Flow Elements to run, in order
     */
    private List<FlowElement<?, ?>> withRunsLastAtEnd(
        List<FlowElement<?, ?>> elements) {
        List<FlowElement<?, ?>> ordered = new ArrayList<>();
        List<FlowElement<?, ?>> last = new ArrayList<>();
        // Run last elements met in series that nothing has followed yet.
        // They are only moved, and warned about, if something follows.
        List<RunsLast> unfollowed = new ArrayList<>();
        for (FlowElement<?, ?> element : elements) {
            FlowElement<?, ?> runs = element;
            if (element instanceof ParallelElements) {
                List<FlowElement<?, ?>> all =
                    ((ParallelElements) element).getFlowElements();
                List<FlowElement<?, ?>> members = new ArrayList<>();
                for (FlowElement<?, ?> member : all) {
                    if (member instanceof RunsLast) {
                        warnMoved((RunsLast) member);
                        last.add(member);
                    } else {
                        members.add(member);
                    }
                }
                // A group that lost members runs what is left of it.
                if (members.size() < all.size()) {
                    if (members.isEmpty()) {
                        runs = null;
                    } else if (members.size() == 1) {
                        runs = members.get(0);
                    } else {
                        runs = new ParallelElements(
                            loggerFactory.getLogger(
                                ParallelElements.class.getName()),
                            members);
                    }
                }
            } else if (element instanceof RunsLast) {
                last.add(element);
                unfollowed.add((RunsLast) element);
                runs = null;
            }
            if (runs != null) {
                for (RunsLast moved : unfollowed) {
                    warnMoved(moved);
                }
                unfollowed.clear();
                ordered.add(runs);
            }
        }
        ordered.addAll(last);
        return ordered;
    }

    private void warnMoved(RunsLast element) {
        logger.warn(element.getRunsLastName() + " must be the last Flow " +
            "Element and outside any parallel group, so it has been moved " +
            "to run after every other Flow Element.");
    }

    /**
     * Add a {@link FlowElement} to the {@link Pipeline} to be run in series.
     * @param element to add
     * @return this builder
     */
    public T addFlowElement(FlowElement<?, ?> element) {
        if (element.isClosed()) {
            throw new IllegalStateException("The element '" +
                element.getClass().getSimpleName() + "' was closed.");
        }
        flowElements.add(element);
        return self();
    }

    /**
     * Add an array of {@link FlowElement}s to the {@link Pipeline} to be run in
     * parallel. Must contain more than 1 element.
     * <p>
     * Do not put two elements that read the same on-premise Engine's data in
     * one group, as that data is not safe to use from several threads at once.
     * The JSON Builder, the JavaScript Builder, the Set Headers Element, the
     * Derived Property Element, and the translation engines can all read it.
     * @param elements to add
     * @return this builder
     */
    public T addFlowElementsParallel(FlowElement<?, ?>[] elements) {
        for (FlowElement<?, ?> element : elements) {
            if (element.isClosed()) {
                throw new IllegalStateException("The element '" +
                    element.getClass().getSimpleName() + "' was closed.");
            }
        }
        ParallelElements parallelElements = new ParallelElements(
            loggerFactory.getLogger(ParallelElements.class.getName()),
            // The group holds a list of its own.
            new ArrayList<>(Arrays.asList(elements)));
        flowElements.add(parallelElements);
        return self();
    }
    
    /**
     * Add a service to the builder which will be needed by any of the
     * elements being added to the pipeline. This should be used when
     * calling {@link PipelineBuilderFromConfiguration#buildFromConfiguration(PipelineOptions)}.
     *
     * See {@link PipelineService} for more details.
     * @param service the service instance to add
     * @return this builder
     */
	public T addService(PipelineService service) {
        services.add(service);
        return self();
    }
    
    /**
     * Add all known services to a Pipeline to be managed.
     * @param pipeline pipeline to add service to
     */
    protected void addServicesToPipeline(Pipeline pipeline) {
    	if (!pipeline.addServices(services)) {
    		for (PipelineService service : services) {
    			pipeline.addService(service);
    		}
    	}
    }

    /**
     * Configure the {@link Pipeline} to either call dispose on it's child
     * {@link FlowElement}s when it is disposed or not.
     * <p>
     * A configuration file may also give this option as 'AutoDisposeElements'
     * or 'SetAutoDisposeElements', the name other languages use.
     * @param autoClose true if the Pipeline should call dispose on it's child
     *                  elements when it is disposed
     * @return this builder
     */
    @DefaultValue(booleanValue = Constants.DEFAULT_AUTO_CLOSE_ELEMENTS)
    @AlternateName("SetAutoDisposeElements")
    public T setAutoCloseElements(boolean autoClose) {
        this.autoCloseElements = autoClose;
        return self();
    }

    /**
     * Configure the Pipeline to either suppress exceptions added to
     * {@link FlowData#getErrors()} during processing or to throw them as an
     * aggregate exception once processing is complete.
     * .
     * @param suppress if true then Pipeline will suppress exceptions added to
     *                 {@link FlowData#getErrors()}
     * @return this builder
     */
    @DefaultValue(booleanValue = Constants.DEFAULT_SUPPRESS_PROCESS_EXCEPTIONS)
    public T setSuppressProcessException(boolean suppress) {
        this.suppressProcessExceptions = suppress;
        return self();
    }

    /**
     * Called just before a pipeline is built.
     */
    protected void onPreBuild() {

    }

    /**
     * Get the factory  that will be used by the created {@link Pipeline} to
     * create new {@link FlowData} instances.
     * @return {@link FlowDataFactory}
     */
    FlowDataFactory getFlowDataFactory() {
        return new FlowDataFactoryDefault(loggerFactory);
    }
}
