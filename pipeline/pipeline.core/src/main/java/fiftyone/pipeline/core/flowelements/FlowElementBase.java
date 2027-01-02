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
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.typed.TypedKey;
import fiftyone.pipeline.core.typed.TypedKeyDefault;
import fiftyone.pipeline.util.Types;
import org.slf4j.Logger;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Provides a base class from which authors may create new FlowElements. The
 * {@link #process(FlowData)} method deals with {@link FlowData#isStopped()} and
 * any errors that may be thrown, and calls the abstract
 * {@link #processInternal(FlowData)} method to do the actual processing.
 *
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#flow-element">Specification</a>
 *
 * @param <TData>     the type of element data that the flow element will write to
 *                    {@link FlowData}
 * @param <TProperty> the type of meta data that the flow element will supply
 *                    about the properties it populates.
 */
public abstract class FlowElementBase<
        TData extends ElementData,
        TProperty extends ElementPropertyMetaData>
        implements FlowElement<TData, TProperty> {

    /** Used for logging. */
    protected final Logger logger;
    /** The key the element's data is stored under in the Flow Data. */
    protected TypedKey<TData> typedKey = null;
    private boolean closed = false;
    private final List<Pipeline> pipelines = new ArrayList<>();
    private final DataFactory<TData> dataFactory;

    /**
     * Construct a new instance of the {@link FlowElement}.
     *
     * @param logger             logger instance to use for logging
     * @param elementDataFactory the factory to use when creating a
     *                           {@link ElementDataBase} instance
     */
    public FlowElementBase(
            Logger logger,
            ElementDataFactory<TData> elementDataFactory) {
        this.logger = logger;
        logger.debug("FlowElement '" + getClass().getSimpleName() +
                "' created.");
        this.dataFactory = new DataFactoryInternal<>(elementDataFactory, this);
    }

    /**
     * Abstract method to be overridden by a FlowElement author. This is the
     * where the main processing happens, and is called by the
     * {@link #process(FlowData)} method of the base class.
     *
     * @param data containing evidence to process
     * @throws Exception to be caught by {@link #process(FlowData)}
     */
    protected abstract void processInternal(FlowData data) throws Exception;

    @Override
    public void addPipeline(Pipeline pipeline) {
        pipelines.add(pipeline);
    }

    /**
     * Undo {@link #addPipeline(Pipeline)} for a Pipeline that failed to
     * build, so the element is not left in a Pipeline that does not exist.
     * @param pipeline the Pipeline that failed to build
     */
    void removePipeline(Pipeline pipeline) {
        pipelines.remove(pipeline);
    }

    /**
     * Get a unmodifiable list of the {@link Pipeline}s that this element has
     * been added to.
     *
     * @return list of {@link Pipeline}s
     */
    public List<Pipeline> getPipelines() {
        return Collections.unmodifiableList(pipelines);
    }

    @Override
    public abstract String getElementDataKey();

    @Override
    public abstract EvidenceKeyFilter getEvidenceKeyFilter();

    @Override
    public abstract List<TProperty> getProperties();

    @Override
    public TProperty getProperty(String name) {
        for (TProperty property : getProperties()) {
            if (property.getName().equalsIgnoreCase(name)) {
                return property;
            }
        }
        return null;
    }

    /**
     * The type of the element data this element adds to the Flow Data,
     * which reads through {@link #getTypedDataKey()} are checked against.
     * Override it to give the interface the element's data implements, for
     * example {@code return MyData.class;}. Otherwise it is the class this
     * element's class hierarchy gives for TData, or {@link ElementData} when
     * the hierarchy leaves TData open.
     * @return the type of the element data
     */
    @SuppressWarnings("unchecked")
    protected Class<TData> getDataType() {
        Class<?> type = Types.resolveTypeArgument(
            getClass(),
            FlowElementBase.class,
            0);
        return (Class<TData>) (type == null ? ElementData.class : type);
    }

    @Override
    public TypedKey<TData> getTypedDataKey() {
        if (typedKey == null) {
            typedKey = new TypedKeyDefault<>(
                    getElementDataKey(),
                    getDataType());
        }
        return typedKey;
    }

    @Override
    public void process(FlowData data) throws Exception {
        // The clock is read and the log arguments made only when debug
        // logging is on, as this runs for every request.
        boolean debug = logger.isDebugEnabled();
        long startTime = 0;
        if (debug && data.isStopped() == false) {
            logger.debug("FlowElement '{}-{}' started processing.", getClass().getSimpleName(), hashCode());
            startTime = System.currentTimeMillis();
        }
        // A Flow Element that shares an instance another has finished with
        // opens it for writing again, and every Flow Element closes its own
        // Element Data to writes once it has finished, even if it threw.
        ElementDataBase own = ownElementData(data);
        if (own != null) {
            own.startWriting();
        }
        try {
            processInternal(data);
        } finally {
            own = ownElementData(data);
            if (own != null) {
                own.finishWriting();
            }
        }

        if (debug) {
            logger.debug("FlowElement '{}}-{}' finished processing. Elapsed time: {}ms",
                    getClass().getSimpleName(), hashCode(), (System.currentTimeMillis() - startTime));
        }

    }


    /**
     * True once getting the typed key has failed, as it does for a Flow
     * Element with no Element Data of its own, so it is not tried again.
     */
    private volatile boolean noOwnElementData = false;

    /**
     * Get the Element Data this Flow Element writes, if the Flow Data holds
     * it yet.
     * @param data the Flow Data being processed
     * @return the Element Data, or null if there is none
     */
    private ElementDataBase ownElementData(FlowData data) {
        if (noOwnElementData || this instanceof ParallelElements) {
            return null;
        }
        TypedKey<TData> key;
        try {
            key = getTypedDataKey();
        } catch (RuntimeException e) {
            noOwnElementData = true;
            return null;
        }
        if (key == null) {
            return null;
        }
        TryGetResult<TData> result = data.tryGetValue(key);
        if (result != null &&
            result.hasValue() &&
            result.getValue() instanceof ElementDataBase) {
            return (ElementDataBase) result.getValue();
        }
        return null;
    }

    @Override
    public DataFactory<TData> getDataFactory() {
        if (dataFactory == null) {
            logger.error("Need to specify an elementDataFactory " +
                    "in constructor for '" + getClass().getSimpleName() + "'.");
        }
        return dataFactory;
    }

    /**
     * The text of a log entry about an error in the Flow Data, which any
     * element of the Pipeline can have recorded, or the message of the error
     * for a page. Each element is given the text in turn, and overrides this
     * to change it. The error itself is not changed. Where no element of the
     * Pipeline gives a text, the error is logged, or its message written, as
     * it is.
     * @param text the text of the error so far
     * @param data the Flow Data the error is recorded in
     * @param error the error
     * @param element the element that recorded the error
     * @return the text to use, or null to leave it to the other elements,
     * which is what an element does unless it overrides this
     */
    protected String errorLogText(
        String text,
        FlowData data,
        Throwable error,
        FlowElement<?, ?> element) {
        return null;
    }

    /**
     * The text of an error in the Flow Data after every element of its
     * Pipeline has been given it, with the members of each parallel group,
     * and the element that recorded the error.
     * @param text the text
     * @param error the error
     * @param data the Flow Data the error is recorded in
     * @return the text, or null where no element gives one
     */
    static String shownBy(String text, FlowError error, FlowData data) {
        List<FlowElement<?, ?>> elements = new ArrayList<>();
        if (data.getPipeline() != null) {
            addElements(data.getPipeline().getFlowElements(), elements);
        }
        if (elements.contains(error.getFlowElement()) == false) {
            elements.add(error.getFlowElement());
        }
        boolean given = false;
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof FlowElementBase) {
                try {
                    String shown = ((FlowElementBase<?, ?>) element)
                        .errorLogText(
                            text,
                            data,
                            error.getThrowable(),
                            error.getFlowElement());
                    if (shown != null) {
                        text = shown;
                        given = true;
                    }
                } catch (Throwable e) {
                    // The text stays as it is.
                    given = true;
                }
            }
        }
        return given ? text : null;
    }

    /** Add the elements, with the members of each parallel group. */
    private static void addElements(
        List<FlowElement<?, ?>> from,
        List<FlowElement<?, ?>> to) {
        if (from == null) {
            return;
        }
        for (FlowElement<?, ?> element : from) {
            if (element instanceof ParallelElements) {
                addElements(((ParallelElements) element).getFlowElements(), to);
            } else {
                to.add(element);
            }
        }
    }

    /**
     * The message of an error in the Flow Data for a page, as every element
     * of the Pipeline leaves it. An error with no message gives its type.
     * @param error the error, which has a throwable
     * @param data the Flow Data the error is recorded in
     * @return the message
     */
    protected static String errorMessage(FlowError error, FlowData data) {
        String message;
        try {
            message = error.getThrowable().getMessage();
            if (message == null) {
                message = error.getThrowable().getClass().getName();
            }
        } catch (Throwable e) {
            message = NOT_PRINTED;
        }
        String shown = shownBy(message, error, data);
        return shown == null ? message : shown;
    }

    /** The text of a log entry about an error that can't be printed. */
    protected static final String NOT_PRINTED =
        "The error could not be printed.";

    /**
     * The text of an error with its stack trace and causes.
     * @param error the error
     * @return the text, or null where the error can't be printed
     */
    static String printed(Throwable error) {
        try {
            StringWriter text = new StringWriter();
            error.printStackTrace(new PrintWriter(text, true));
            return text.toString().trim();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * The text of an error for a log entry, with its stack trace and causes,
     * or a fixed text where the error can't be printed.
     * @param error the error
     * @return the text
     */
    protected static String errorText(Throwable error) {
        String text = printed(error);
        return text == null ? NOT_PRINTED : text;
    }

    @Override
    public boolean isConcurrent() {
        return false;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    /**
     * Cleanup any managed resources that the element is using
     */
    protected abstract void managedResourcesCleanup();

    /**
     * Cleanup any unmanaged resources that the element is using
     */
    protected abstract void unmanagedResourcesCleanup();

    /**
     * Release the element's resources.
     *
     * @param closing true to release managed resources as well as unmanaged
     *    ones
     */
    protected void close(boolean closing) {
        if (closed) {
            logger.debug("FlowElement '{}'-'{}' already closed.", getClass().getSimpleName(), hashCode());
        }
        if (closing) {
            managedResourcesCleanup();
        }
        unmanagedResourcesCleanup();

        closed = true;
        logger.debug("FlowElement '{}-{}' closed.", getClass().getSimpleName(), hashCode());

    }

/*
    @Override
    protected void finalize() throws Throwable {
        if (closed) {
            logger.info("Finalizing '{}'-'{}' but already closed", getClass().getSimpleName(), hashCode());
            super.finalize();
            return;
        }
        logger.warn("FlowElement '" + getClass().getSimpleName() + "'-'" +
            hashCode() + "' finalised. It is recommended that instance " +
            "lifetimes are managed explicitly with a 'try' block or calling " +
            "the close method as part of a 'finally' block.");
        // Do not change this code. Put cleanup code in close(boolean closing) above.
        close(false);

        super.finalize();
    }
*/

    @Override
    public void close() {
        close(true);
    }

/**
 * Default implementation of the {@link FlowElement.DataFactory} interface. Uses the
 * {@link ElementDataFactory} the element was constructed with.
 *
 * @param <T> the type of {@link ElementData}
 */
protected static class DataFactoryInternal<T extends ElementData>
        implements DataFactory<T> {
    private final ElementDataFactory<T> elementDataFactory;
    private final FlowElement<T, ?> element;

    /**
     * Construct a new instance for the calling element.
     *
     * @param elementDataFactory factory used to create {@link ElementData}
     * @param element            the element to create the data for
     */
    DataFactoryInternal(
            ElementDataFactory<T> elementDataFactory,
            FlowElement<T, ?> element) {
        this.elementDataFactory = elementDataFactory;
        this.element = element;
    }

    /**
     * Each request gets a new instance. One that can be pooled is closed
     * when its Flow Data is closed, and is not given out again, because the
     * caller may still hold it.
     */
    @Override
    public T create(FlowData flowData) {
        return elementDataFactory.create(flowData, element);
    }
}

/**
 * {@link FlowElement.DataFactory} implementation which should be used temporarily with
 * a single {@link ElementData} instance. An instance's
 * {@link #create(FlowData)} method will always return the element data it
 * was constructed with.
 * <p>
 * This is used within the caching mechanism where the data is already known.
 *
 * @param <T> the type of (@link ElementData}
 */
protected static class DataFactorySimple<T extends ElementData> implements DataFactory<T> {
    private final T value;

    /**
     * Create a new instance which returns the data provided.
     *
     * @param value the {@link ElementData} which should be returned by the
     *              {@link #create(FlowData)} method
     */
    public DataFactorySimple(T value) {
        this.value = value;
    }

    @Override
    public T create(FlowData flowData) {
        return value;
    }
}
}
