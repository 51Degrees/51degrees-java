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
import fiftyone.pipeline.core.data.factories.FlowDataFactory;
import fiftyone.pipeline.core.exceptions.CloseException;
import fiftyone.pipeline.core.exceptions.PipelineDataException;
import fiftyone.pipeline.core.services.PipelineService;
import fiftyone.pipeline.exceptions.AggregateException;
import org.slf4j.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

/**
 * A pipeline is used to create {@link FlowData} instances which then
 * use that pipeline when their {@link FlowData#process()} method
 * is called.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#pipeline">Specification</a>
 */
class PipelineDefault implements PipelineInternal {

    /**
     * Used for logging.
     */
    private final Logger logger;

    /**
     * Factory used to create {@link FlowData} instances.
     */
    private final FlowDataFactory flowDataFactory;

    /**
     * Control flag that indicates if the Pipeline will automatically call
     * {@link #close()} on child elements when it is closed or not.
     */
    private final boolean autoDisposeElements;

    /**
     * Control flag that indicates if the Pipeline will throw an
     * {@link AggregateException} during processing or suppress it and ignore
     * the exceptions added to {@link FlowData#getErrors()}.
     */
    private final boolean suppressProcessExceptions;

    /**
     * The properties of the elements, or null until every element has loaded
     * its properties.
     */
    private volatile PipelineProperties loadedProperties;

    /**
     * Held while the properties of the elements are read.
     */
    private final Object availablePropertiesLock = new Object();

    /**
     * Lock used for synchronised blocks.
     */
    private final Object lock = new Object();

    /**
     * The calls to {@link #process(FlowData)}.
     */
    private final RunningCalls runningCalls = new RunningCalls();

    /**
     * True if the instance has been closed. This is used as part of the
     * closable pattern.
     */
    private volatile boolean isClosed = false;

    /**
     * True if multiple {@link FlowElement} instances will run concurrently
     * within this pipeline. False otherwise.
     */
    private boolean isConcurrent;

    /**
     * The {@link FlowElement}s that make up this Pipeline.
     */
    private final List<FlowElement<?, ?>> flowElements;
    
    /**
     * The services that are used by this Pipeline.
     */
    private final List<PipelineService> services;

    /**
     * A filter that will only include the evidence keys that can be used by at
     * least one {@link FlowElement} within this pipeline. Built once in the
     * constructor, because the elements do not change after that, and final
     * so every request can read it with no lock.
     */
    private final EvidenceKeyFilter evidenceKeyFilter;

    /**
     * The pipeline maintains a map of the elements it contains indexed by type.
     * This is used by the {@link #getElement(Class)} method.
     */
    private final Map<Class<?>, List<FlowElement<?, ?>>> elementsByType = new HashMap<>();

    /**
     * The property meta data found by name before every element had loaded its
     * properties. This is used by the {@link #getMetaDataForProperty(String)}
     * method.
     */
    private final ConcurrentMap<String, ElementPropertyMetaData> metaDataByPropertyName =
        new ConcurrentHashMap<>();

    /**
     * Construct a new instance.
     * @param logger used for logging
     * @param flowElements the {@link FlowElement} instances that make up this
     *                     pipeline
     * @param flowDataFactory factory used to create new {@link FlowData}
     *                        instances
     * @param autoDisposeElements if true then pipeline will call
     *                            {@link FlowElement#close()} on its child
     *                            elements when it is closed
     * @param suppressProcessExceptions if true then pipeline will suppress
     *                                  exceptions added to
     *                                  {@link FlowData#getErrors()}
     */
    PipelineDefault(
        Logger logger,
        List<FlowElement<?, ?>> flowElements,
        FlowDataFactory flowDataFactory,
        boolean autoDisposeElements,
        boolean suppressProcessExceptions) {
        this.logger = logger;
        this.flowDataFactory = flowDataFactory;
        // A copy, so that the builder adding to its own list later cannot
        // change this Pipeline, which is immutable. See
        // https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/conceptual-overview.md#L118
        this.flowElements = Collections.unmodifiableList(
            new ArrayList<>(flowElements));
        this.services = new ArrayList<>();
        this.autoDisposeElements = autoDisposeElements;
        this.suppressProcessExceptions = suppressProcessExceptions;

        try {
            addElementsByType(flowElements);
        } catch (RuntimeException e) {
            removeFromElements(flowElements);
            throw e;
        }

        isConcurrent = false;
        for (FlowElement<?, ?> element : this.flowElements) {
            isConcurrent = isConcurrent || element.isConcurrent();
        }

        EvidenceKeyFilterAggregator filter = new EvidenceKeyFilterAggregator();
        for (FlowElement<?, ?> element : this.flowElements) {
            filter.addFilter(element.getEvidenceKeyFilter());
        }
        evidenceKeyFilter = filter;

        getElementAvailableProperties();

        logger.debug("Pipeline '" + hashCode() + "' created.");

    }
    
    @Override
    public void addService(PipelineService service) {
    	this.services.add(service);
    }
    
    @Override
    public boolean addServices(Collection<PipelineService> services) {
    	return this.services.addAll(services);
    }
    
    @Override
	public List<PipelineService> getServices() {
		return Collections.unmodifiableList(services);
	}

    @Override
    public FlowData createFlowData() throws RuntimeException {
        if (isClosed) {
            throw new RuntimeException("Pipeline is closed.");
        }
        return flowDataFactory.create(this);
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return evidenceKeyFilter;
    }

    @Override
    public boolean isConcurrent() {
        return isConcurrent;
    }

    @Override
    public boolean isSuppressProcessExceptions() {
        return suppressProcessExceptions;
    }

    @Override
    public boolean isClosed() {
        return isClosed;
    }

    /**
     * Add the specified flow elements to the {@link #elementsByType} map, which
     * contains a list of all the elements in the pipeline indexed by type.
     * @param elements the {@link FlowElement}s to add
     */
    private void addElementsByType(List<FlowElement<?, ?>> elements) {
        for (FlowElement<?, ?> element : elements) {
            element.addPipeline(this);
            Class<?> type = element.getClass();
            // If the element is a ParallelElements then add it's child elements.
            if (element instanceof ParallelElements) {
                addElementsByType(((ParallelElements) element).getFlowElements());
            }
            // Otherwise, just add the element directly.
            else {
                if (elementsByType.containsKey(type) == false) {
                    elementsByType.put(type, new ArrayList<FlowElement<?, ?>>());
                }
                elementsByType.get(type).add(element);
            }
        }

    }

    /**
     * Take this Pipeline out of the elements, and the members of their
     * groups, after a Flow Element refused to be added to it.
     * @param elements the {@link FlowElement}s to take it out of
     */
    private void removeFromElements(List<FlowElement<?, ?>> elements) {
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof FlowElementBase) {
                ((FlowElementBase<?, ?>) element).removePipeline(this);
            }
            if (element instanceof ParallelElements) {
                removeFromElements(
                    ((ParallelElements) element).getFlowElements());
            }
        }
    }

    /**
     * Return true if any of the {@link FlowElement}s provided, can be assigned
     * to the specified class.
     * @param elements element to check
     * @param type the class to compare the elements to
     * @param <T> the type of the class
     * @return true if any elements are the requested type
     */
    private <T extends FlowElement<?, ?>> boolean anyAssignableFrom(
        Map<Class<?>, List<FlowElement<?, ?>>> elements,
        Class<T> type) {
        for (Class<?> element : elements.keySet()) {
            if (type.isAssignableFrom(element)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get a list of all {@link FlowElement}s which can be assigned the
     * requested type.
     * @param elements map of types to elements
     * @param type the type of elements to get
     * @param <T> the type of elements to get
     * @return list of elements
     */
    private <T extends FlowElement<?, ?>> List<List<FlowElement<?, ?>>>
    getElementsWhereAssignableFrom(
        Map<Class<?>, List<FlowElement<?, ?>>> elements,
        Class<T> type) {
        List<List<FlowElement<?, ?>>> result = new ArrayList<>();
        for (Map.Entry<Class<?>, List<FlowElement<?, ?>>> element : elements.entrySet()) {
            if (type.isAssignableFrom(element.getKey())) {
                result.add(element.getValue());
            }
        }
        return result;
    }

    @Override
    public <T extends FlowElement<?, ?>> T getElement(Class<T> type) {
        T result = null;
        if (elementsByType.containsKey(type)) {
            try {
                result = type.cast(elementsByType.get(type).get(0));
            } catch (ClassCastException e) {
                result = null;
            }
        }
        else if (anyAssignableFrom(elementsByType, type)) {
            List<List<FlowElement<?, ?>>> matches = getElementsWhereAssignableFrom(
                elementsByType,
                type);
            if (matches.size() == 1 &&
                matches.get(0).size() == 1) {
                result = type.cast(matches.get(0).get(0));
            }
        }

        return result;
    }

    @Override
    public List<FlowElement<?, ?>> getFlowElements() {
        return Collections.unmodifiableList(flowElements);
    }

    /**
     * The available properties of each element. The map is kept once every
     * element has loaded its properties, and follows the lists the elements
     * give. Until every element has loaded them, as after a cloud
     * element could not reach its service when it was built, it is built
     * again on each call, so it gains the properties once they are known.
     * @return the available properties, keyed on element data key then
     * property name
     */
    @Override
    public Map<String, Map<String, ElementPropertyMetaData>>
    getElementAvailableProperties() {
        PipelineProperties properties = getLoadedProperties();
        if (properties == null) {
            synchronized (availablePropertiesLock) {
                properties = loadedProperties;
                if (properties == null) {
                    if (allPropertiesLoaded() == false) {
                        return PipelineProperties.readAvailable(flowElements);
                    }
                    properties = PipelineProperties.read(flowElements);
                    loadedProperties = properties;
                }
            }
        }
        return properties.getAvailable();
    }

    @Override
    public Map<String, Map<String, ElementPropertyMetaData>>
    getLoadedElementAvailableProperties() {
        PipelineProperties properties = getLoadedProperties();
        return properties == null ? null : properties.getAvailable();
    }

    /**
     * The properties the Pipeline holds for its elements. An element is never
     * made to load its properties.
     * @return the properties, or null where the Pipeline holds none
     */
    PipelineProperties getLoadedProperties() {
        PipelineProperties properties = loadedProperties;
        if (properties == null || isClosed) {
            return properties;
        }
        try {
            if (properties.isCurrent() == false) {
                synchronized (availablePropertiesLock) {
                    properties = loadedProperties;
                    if (properties.isCurrent() == false) {
                        properties = properties.refreshed();
                        loadedProperties = properties;
                    }
                }
            }
        } catch (RuntimeException e) {
            // The properties already read are used.
            logger.debug("The properties could not be read.", e);
        }
        return properties;
    }

    private boolean allPropertiesLoaded() {
        for (FlowElement<?, ?> element : flowElements) {
            if (element.hasLoadedProperties() == false) {
                return false;
            }
        }
        return true;
    }

    /**
     * Close the Pipeline once, with its elements and services where it is set
     * to close them.
     * @param closing true to close the elements and services, where the
     *                Pipeline is set to
     */
    public void close(boolean closing) {
        // The lock covers the flag alone.
        synchronized (lock) {
            if (isClosed) {
                return;
            }
            isClosed = true;
        }
        if (closing == false || autoDisposeElements == false) {
            return;
        }
        runningCalls.awaitOthers();

        // Dispose all elements
        List<Exception> exceptions = new ArrayList<>();
        for (FlowElement<?, ?> element : flowElements) {
            try {
                element.close();
            } catch (Exception e) {
                exceptions.add(e);
            }
        }

        // Dispose the services after all elements have been disposed.
        for (PipelineService service : services) {
            if (service instanceof AutoCloseable) {
                try {
                    ((AutoCloseable) service).close();
                } catch (Exception e) {
                    exceptions.add(e);
                }
            }
        }

        // Once everything is closed, throw with the first failure as the
        // cause and the others suppressed.
        if (exceptions.size() > 0) {
            CloseException failure = new CloseException(
                "One or more exceptions occurred while " +
                "closing the pipeline",
                exceptions.get(0));
            for (Exception e : exceptions) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                if (e != exceptions.get(0)) {
                    failure.addSuppressed(e);
                }
            }
            throw failure;
        }
    }

    @Override
    public void close() {
        logger.debug("Pipeline '" + hashCode() + "' closed.");
        close(true);
    }

    @Override
    public void process(FlowData data) {
        // Log strings are built only when they will be written, as this
        // runs for every request.
        if (logger.isDebugEnabled()) {
            logger.debug("Pipeline '" + hashCode() + "' started processing.");
        }

        RunningCalls.Call call = runningCalls.start();
        try {
            if (isClosed) {
                throw new RuntimeException("Pipeline is closed");
            }
            processElements(data);
        } finally {
            runningCalls.finish(call);
        }

        if (logger.isDebugEnabled()) {
            logger.debug("Pipeline '" + hashCode() + "' finished processing.");
        }
    }

    private void processElements(FlowData data) {
        for (FlowElement<?, ?> element : flowElements) {
            try {
                element.process(data);
                if (data.isStopped()) break;
            } catch (Exception ex) {
                // If an error occurs then store it in the
                // FlowData object.
                data.addError(ex, element);
            }
        }
        // If any errors have occurred and exceptions are not
        // suppressed, then throw an aggregate exception.
        if (data.getErrors() != null &&
            data.getErrors().size() > 0 &&
            suppressProcessExceptions == false) {
            throw new AggregateException(
                "Exception(s) occurred processing evidence.",
                data.getErrors()
                .stream()
                .map(FlowError::getThrowable)
                .collect(Collectors.toList()));
        }
    }

    @Override
    public ElementPropertyMetaData getMetaDataForProperty(String propertyName)
        throws PipelineDataException {
        PipelineProperties properties = getLoadedProperties();
        if (properties != null) {
            return getMetaDataForProperty(propertyName, properties);
        }
        ElementPropertyMetaData result =
            metaDataByPropertyName.get(propertyName);
        if (result == null) {
            List<ElementPropertyMetaData> matches = new ArrayList<>();
            addPropertiesByName(flowElements, propertyName, matches);
            result = onlyMatch(propertyName, matches);
            metaDataByPropertyName.putIfAbsent(propertyName, result);
        }
        return result;
    }

    /**
     * Get the meta data for the property name from the properties given, such
     * as those a Flow Data was processed with.
     * @param propertyName the name of the property, in any letter case
     * @param properties the properties to look in
     * @return the meta data for the property
     * @throws PipelineDataException if no element, or more than one, has a
     * property with the name
     */
    ElementPropertyMetaData getMetaDataForProperty(
        String propertyName,
        PipelineProperties properties) throws PipelineDataException {
        ElementPropertyMetaData result =
            properties.getByName().get(propertyName);
        if (result == null) {
            List<ElementPropertyMetaData> matches = new ArrayList<>();
            for (int i = 0; i < properties.getElements().size(); i++) {
                addMatches(
                    properties.getList(i),
                    propertyName,
                    matches);
            }
            result = onlyMatch(propertyName, matches);
            properties.getByName().putIfAbsent(propertyName, result);
        }
        return result;
    }

    /**
     * The one property in the list, which fails where there is not exactly
     * one.
     */
    private ElementPropertyMetaData onlyMatch(
        String propertyName,
        List<ElementPropertyMetaData> properties)
        throws PipelineDataException {
        if (properties.size() > 1) {
            String message = "Multiple matches for property '" +
                propertyName + "'. Flow elements that populate this " +
                "property are: '" +
                Arrays.toString(properties.toArray()) + "'";
            logger.debug(message);
            throw new PipelineDataException(message);
        }
        if (properties.size() == 0) {
            String message = "Could not find property '" + propertyName +
                "'.";
            logger.debug(message);
            throw new PipelineDataException(message);
        }
        return properties.get(0);
    }

    /**
     * Add the properties with the name given that the elements given
     * populate. A parallel group has no properties of its own, so its
     * members are looked at instead.
     * @param elements the elements to look at
     * @param propertyName the name of the property, in any letter case
     * @param properties the list to add the properties to
     */
    private static void addPropertiesByName(
        List<FlowElement<?, ?>> elements,
        String propertyName,
        List<ElementPropertyMetaData> properties) {
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof ParallelElements) {
                addPropertiesByName(
                    ((ParallelElements) element).getFlowElements(),
                    propertyName,
                    properties);
            } else {
                addMatches(
                    element.getProperties(),
                    propertyName,
                    properties);
            }
        }
    }

    private static void addMatches(
        List<? extends ElementPropertyMetaData> from,
        String propertyName,
        List<ElementPropertyMetaData> properties) {
        for (ElementPropertyMetaData property : from) {
            if (property.getName().equalsIgnoreCase(propertyName)) {
                properties.add(property);
            }
        }
    }
}
