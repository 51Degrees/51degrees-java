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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.MessageProductNotInResourceKey;
import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.NoCloudResponse;
import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.ProcessCloudEngineNotImplemented;

import fiftyone.pipeline.cloudrequestengine.NotImplementedException;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.data.*;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import fiftyone.pipeline.engines.flowelements.CloudAspectEngine;

import org.json.JSONObject;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Base class for 51Degrees Cloud Aspect Engines
 * @param <TData> the type of element data the engine returns
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/cloud-aspect-engine.md">Specification</a>
 */
public abstract class CloudAspectEngineBase<TData extends AspectData>
    extends AspectEngineBase<TData, AspectPropertyMetaData>
    implements CloudAspectEngine<TData, AspectPropertyMetaData>
{
    /**
     * Internal class that is used to retrieve the CloudRequestEngine
     * that will be making requests of behalf of this engine. 
     */
    protected class RequestEngineAccessor {
        private final List<Pipeline> pipelines;
        private volatile CloudRequestEngine cloudRequestEngine;
        private FlowElement<?, ?> currentElement;

        /**
         * Create a new instance.
         *
         * @param pipelines the Pipelines the engine has been added to
         * @param currentElement the engine that needs the Cloud Request Engine
         */
        public RequestEngineAccessor(List<Pipeline> pipelines, FlowElement<?, ?> currentElement) {
            this.pipelines = pipelines;
            this.currentElement = currentElement;
        }

        /**
         * Get the CloudRequestEngine that will be making requests on
         * behalf of this engine.
         * @return the CloudRequestEngine
         * @throws PipelineConfigurationException Thrown if the 
         * CloudRequestEngine could not be determined for some reason.
         */
        public CloudRequestEngine getInstance() throws PipelineConfigurationException {
            if(cloudRequestEngine == null) {
                synchronized(this) {
                    if(cloudRequestEngine == null){
                        if(pipelines.size() > 1) {
                            throw new PipelineConfigurationException("'" + currentElement.getClass().getName() +
                                    "' does not support being added to multiple pipelines");
                        } else if (pipelines.size() == 0) {
                            throw new PipelineConfigurationException("'" + currentElement.getClass().getName() +
                                    "' has not yet been added to a Pipeline.");
                        }

                        cloudRequestEngine = pipelines.get(0).getElement(CloudRequestEngine.class);

                        if (cloudRequestEngine == null) {
                            throw new PipelineConfigurationException("'" + currentElement.getClass().getName() +
                                    "' requires a 'CloudRequestEngine' before it in the Pipeline." +
                                    "This engine will be unable to produce results until this" +
                                    "is corrected.");
                        }
                    }
                }
            }
            return cloudRequestEngine;
        }
    }

    private volatile List<AspectPropertyMetaData> aspectProperties;
    private String dataSourceTier;
    private volatile RequestEngineAccessor requestEngine;
    private final AtomicBoolean productMissingLogged = new AtomicBoolean(false);
    /** True once the warning that a given cache is ignored is logged. */
    private final AtomicBoolean cacheIgnoredLogged = new AtomicBoolean(false);

    /**
     * Construct a new instance of the {@link CloudAspectEngineBase}.
     * @param logger logger instance to use for logging
     * @param aspectDataFactory the factory to use when creating a TData
     *                          instance
     */
    public CloudAspectEngineBase(
        Logger logger,
        ElementDataFactory<TData> aspectDataFactory) {
        super(logger, aspectDataFactory);
    }

    /**
     * Ignored with a warning, logged once for the engine, because this
     * engine uses no evidence, so a cache would have no key to tell one
     * request from another. The engine never reads from or stores in the
     * cache. The cache goes on the {@link CloudRequestEngine} instead, which
     * caches the cloud service's responses.
     * @param cache the cache, which is not used
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/cloud-aspect-engine.md#configuration-options">Specification</a>
     */
    @Override
    public void setCache(FlowCache cache) {
        if (cacheIgnoredLogged.compareAndSet(false, true)) {
            logger.warn(String.format(
                Constants.CLOUD_ENGINE_CACHE_MESSAGE,
                getClass().getSimpleName()));
        }
    }

    @Override
    public String getDataSourceTier() {
        return dataSourceTier;
    }
    /**
     * Used to access the CloudRequestEngine that will be making HTTP
     * requests on behalf of this engine. Created on first use, unless set
     * with
     * {@link #setRequestEngine(CloudAspectEngineBase.RequestEngineAccessor)}.
     * @return A RequestEngineAccessor.
     */
    protected RequestEngineAccessor getRequestEngine() {
        RequestEngineAccessor localRef = requestEngine;
        if (localRef == null) {
            synchronized (this) {
                localRef = requestEngine;
                if (localRef == null) {
                    localRef = new RequestEngineAccessor(getPipelines(), this);
                    requestEngine = localRef;
                }
            }
        }
        return localRef;
    }

    /**
     * Set the accessor that finds the Cloud Request Engine.
     *
     * @param requestEngine the accessor
     */
    protected void setRequestEngine(RequestEngineAccessor requestEngine) {
        this.requestEngine = requestEngine;
    }

    /**
     * The property metadata of this engine, from the products the Cloud
     * Request Engine reports. After a failure at build that can pass the
     * products are not known yet, and an empty list is returned without
     * being kept, so the metadata is read again on the next call.
     * @return the property metadata
     */
    @Override
    public List<AspectPropertyMetaData> getProperties() {
        List<AspectPropertyMetaData> localRef = aspectProperties;
        if(localRef == null) {
            synchronized (this) {
                localRef = aspectProperties;
                if (localRef == null) {
                    if(loadAspectProperties() == false) {
                        return new ArrayList<>();
                    }
                    localRef = aspectProperties;
                }
            }
        }
        return localRef;
    }

    /**
     * Whether the property metadata is loaded, which reads it if the Cloud
     * Request Engine now knows the accessible properties.
     * @return true once the property metadata is loaded
     */
    @Override
    public boolean hasLoadedProperties() {
        getProperties();
        return aspectProperties != null;
    }

    /**
     * Get property meta data from the CloudRequestEngine
     * for properties relating to this engine instance.
     * This method will populate the aspectProperties field.
     * 
     * There will be one CloudRequestEngine in a
     * Pipeline that makes the actual web requests to the cloud service.
     * One or more cloud aspect engines will take the response from these
     * cloud requests and convert them into strongly typed objects.
     * Given this model, the cloud aspect engines have no knowledge
     * of which properties the CloudRequestEngine can
     * return.
     * This method enables the cloud aspect engine to extract the 
     * properties relevant to them from the meta-data for all properties 
     * that the CloudRequestEngine exposes.
     * @return true if the aspectProperties has been successfully populated
     * with the relevant property meta-data. False if something has gone wrong
     */
    private boolean loadAspectProperties() {
        CloudRequestEngine requestEngine = getRequestEngine().getInstance();
        AccessiblePropertyMetaData.ProductMetaData product =
            findProduct(requestEngine.getPublicProperties());

        if(product != null) {
                List<AspectPropertyMetaData> properties = new ArrayList<>();
                dataSourceTier = product.dataTier;

                for (AccessiblePropertyMetaData.PropertyMetaData item :
                    product.properties) {
                    AspectPropertyMetaData property = new AspectPropertyMetaDataDefault(
                        item.name,
                        this,
                        item.category,
                        item.getPropertyType(),
                        new ArrayList<String>(),
                        true,
                        loadElementProperties(item.itemProperties),
                        item.delayExecution != null ? item.delayExecution : false,
                        item.evidenceProperties != null ? item.evidenceProperties : new ArrayList<String>());
                    properties.add(property);
                }
                aspectProperties = properties;
                return true;
        } else {
            // The Cloud Request Engine has logged why the products are not
            // known yet.
            return false;
        }
    }

    /**
     * Find this engine's product among the products the Cloud Request Engine
     * reports for the resource key. A valid resource key can include no product
     * that holds this engine's properties. That is logged once for this engine,
     * as a warning naming its Data Key, and an empty product is returned, so
     * the engine builds with empty property metadata and logs nothing on each
     * request.
     * @param products the products from
     * {@link CloudRequestEngine#getPublicProperties()}, or null if they have
     * not been loaded
     * @return the product, an empty product if the resource key does not
     * include it, or null if the products have not been loaded
     */
    protected AccessiblePropertyMetaData.ProductMetaData findProduct(
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products) {
        if (products == null) {
            return null;
        }
        AccessiblePropertyMetaData.ProductMetaData product =
            products.get(getElementDataKey());
        if (product != null) {
            return product;
        }
        if (productMissingLogged.compareAndSet(false, true)) {
            logger.warn(String.format(
                MessageProductNotInResourceKey,
                getElementDataKey(),
                getClass().getSimpleName()));
        }
        AccessiblePropertyMetaData.ProductMetaData empty =
            new AccessiblePropertyMetaData.ProductMetaData();
        empty.properties = new ArrayList<>();
        return empty;
    }

    /**
     * This engine's part of the cloud response. Where the response has no
     * part for this engine, as when the resource key does not include its
     * product, an empty object is returned, so the element data holds no
     * values and no error is raised.
     * @param response the whole cloud response
     * @return this engine's part of the response
     */
    protected JSONObject getElementJson(JSONObject response) {
        JSONObject element = response.optJSONObject(getElementDataKey());
        return element == null ? new JSONObject() : element;
    }

    /**
     * The type of value each typed accessor of an Element Data gives, by the
     * accessor's name in lower case without "get", so that a value the
     * metadata does not describe can be given as that type. An accessor that
     * gives a list has the type {@link List}.
     * @param dataType the Element Data
     * @return the types
     */
    protected static Map<String, Class<?>> typesOfAccessors(
        Class<? extends AspectData> dataType) {
        Map<String, Class<?>> types = new HashMap<>();
        for (Method method : dataType.getMethods()) {
            if (method.getParameterCount() == 0 &&
                method.getName().startsWith("get") &&
                AspectPropertyValue.class.equals(method.getReturnType()) &&
                method.getGenericReturnType() instanceof ParameterizedType) {
                Type type = ((ParameterizedType) method.getGenericReturnType())
                    .getActualTypeArguments()[0];
                if (type instanceof ParameterizedType) {
                    type = ((ParameterizedType) type).getRawType();
                }
                if (type instanceof Class) {
                    types.put(
                        method.getName().substring(3).toLowerCase(Locale.ROOT),
                        (Class<?>) type);
                }
            }
        }
        return Collections.unmodifiableMap(types);
    }

    /**
     * Give a value that the metadata does not describe as the type its typed
     * accessor gives, or as it is where it has no accessor.
     * @param name the property the value is for
     * @param value the value from the response, not null
     * @param type the type the accessor gives, or null where there is none
     * @return the value, or no value, with a reason naming the property and
     * both types, where it can't be given as the type
     */
    protected static AspectPropertyValue<?> inferValue(
        String name,
        Object value,
        Class<?> type) {
        Object typed = value;
        if (String.class.equals(type) &&
            (value instanceof Number || value instanceof Boolean)) {
            typed = value.toString();
        } else if (JavaScript.class.equals(type) && value instanceof String) {
            typed = new JavaScript((String) value);
        }
        AspectPropertyValue<Object> stored =
            new AspectPropertyValueDefault<>(typed);
        if (type == null) {
            return stored;
        }
        try {
            return AspectPropertyValues.checkedValue(name, stored, type);
        } catch (ClassCastException e) {
            AspectPropertyValue<Object> noValue =
                new AspectPropertyValueDefault<>();
            noValue.setNoValueMessage(e.getMessage());
            return noValue;
        }
    }

    private List<ElementPropertyMetaData> loadElementProperties(
        List<AccessiblePropertyMetaData.PropertyMetaData> itemProperties) {
        List<ElementPropertyMetaData> result = null;
        if (itemProperties != null) {
            result = new ArrayList<>();
            for (AccessiblePropertyMetaData.PropertyMetaData item : itemProperties) {
                result.add(new ElementPropertyMetaDataDefault(
                    item.name,
                    this,
                    item.category,
                    item.getPropertyType(),
                    true,
                    loadElementProperties(item.itemProperties),
                    item.delayExecution != null ? item.delayExecution : false,
                    item.evidenceProperties != null ? item.evidenceProperties : new ArrayList<String>()));
            }
        }
        return result;
    }

    private Map<String, ElementPropertyMetaData> buildMetaDataMap(
        List<ElementPropertyMetaData> properties) {
        Map<String, ElementPropertyMetaData> result = new HashMap<>();
        for (ElementPropertyMetaData property : properties) {
            result.put(property.getName().toLowerCase(Locale.ROOT), property);
        }
        return result;
    }

    /**
     * Use the supplied cloud data to create a map of {@link AspectPropertyValue}
     * instances.
     * A new instance of {@link AspectPropertyValue} will be created for each
     * value and the value from the cloud data assigned to it.
     * If the value is null, then the code will look for a property in the cloud
     * data with the same name suffixed with 'nullreason'. If it exists, then
     * its value will be used to set the no value message in the new
     * {@link AspectPropertyValue}.
     * @param cloudData the cloud data to be processed. Keys are flat property
     *                  names (i.e. no '.' separators)
     * @param propertyMetaData the meta data for the properties in the data.
     *                         This will usually be the list from
     *                         {@link #getProperties()} but will be different if
     *                         dealing with sub-properties
     * @return a map containing the original values converted to
     * {@link AspectPropertyValue} instances. Any entries in the source map
     * where the key ends with 'nullreason' will not appear in the output
     */
    protected Map<String, Object> createAPVMap(
        Map<String, Object> cloudData,
        List<ElementPropertyMetaData> propertyMetaData) {
        // Convert the meta-data to a map for faster access.
        Map<String, ElementPropertyMetaData> metaDataMap =
            buildMetaDataMap(propertyMetaData);

        Map<String, Object> result = new HashMap<>();
        // Iterate through all entries in the source data where the
        // key is not suffixed with 'nullreason'.
        for (Map.Entry<String, Object> property : cloudData.entrySet()) {
            if (property.getKey().endsWith("nullreason") == false) {
                Object outputValue = property.getValue();
                if (metaDataMap.containsKey(property.getKey().toLowerCase(Locale.ROOT))) {
                    ElementPropertyMetaData metaData =
                        metaDataMap.get(property.getKey().toLowerCase(Locale.ROOT));

                    // If this property has a type of AspectPropertyValue
                    // then create a new instance and populate it.
                    AspectPropertyValue<Object> apv = new AspectPropertyValueDefault<>();
                    if (property.getValue() != null) {
                        Object newValue = property.getValue();
                        if (metaData.getType().equals(JavaScript.class)) {
                            newValue = new JavaScript(newValue.toString());
                        }
                        //noinspection unchecked
                        apv.setValue(newValue);
                    }
                    else {
                        // Value is null so check if we have a
                        // corresponding reason.
                        if (cloudData.containsKey(
                            property.getKey() + "nullreason")) {
                            apv.setNoValueMessage(cloudData.get(
                                property.getKey() + "nullreason").toString());
                        }
                        else {
                            apv.setNoValueMessage("Unknown");
                        }
                    }
                    outputValue = apv;
                }
                else {
                    logger.warn("No meta-data entry for property '" +
                        property.getKey() + "' in '" +
                        getClass().getSimpleName() + "'");
                }
                result.put(property.getKey(), outputValue);
            }
        }
        return result;
    }

    /**
     * Retrieve the raw JSON response from the
     * {@link CloudRequestEngine} in this pipeline, extract
     * the data for this specific engine and populate the TData instance
     * accordingly.
     * @param data to get the raw JSON data from.
     * @param aspectData instance to populate with values.
     */
	protected void processEngine(FlowData data, TData aspectData) {

        CloudRequestData requestData;
        CloudRequestEngine requestEngine;

        // Get requestData from CloudRequestEngine. If requestData does not
        // exist in the element data TypedKeyMap then the CloudRequestEngine either 
        // does not exist in the Pipeline or is not run before this engine.        
        try {
            requestEngine = getRequestEngine().getInstance();
            requestData = data.getFromElement(requestEngine);        	
        } 
        catch(Exception ex) {
            throw new PipelineConfigurationException(
                    "The " + this.getClass().getSimpleName() + " requires a 'CloudRequestEngine'"  +
                    "before it in the Pipeline. This engine will be unable " +
                    "to produce results until this is corrected", ex);
        }

        // Check the requestData ProcessStarted flag which informs whether
        // the cloud request engine process method was called.
        if (requestData.getProcessStarted() == false)
        {
            throw new PipelineConfigurationException(
                "The " + this.getClass().getSimpleName() + " requires a 'CloudRequestEngine' " +
                "before it in the Pipeline. This engine will be unable " +
                "to produce results until this is corrected.");
        }

        String json =
            getJsonResponse(data, aspectData, requestData, requestEngine);

        // If the JSON is empty or null then do not Process the CloudAspectEngine.
        // Empty or null JSON indicates that an error has occurred in the 
        // CloudRequestEngine. The error will have been reported by the 
        // CloudRequestEngine so just log a warning that this 
        // CloudAspectEngine did not process.
        if (json != null && !json.isEmpty()) {
        	 processCloudEngine(data, aspectData, json);
        } else {
            logger.warn(String.format(
                NoCloudResponse, getClass().getSimpleName()));
       }
	}
	
    /**
     * The JSON response of the Cloud Request Engine's request for the Flow
     * Data, waiting for the request to finish. A failed request met here,
     * while the Flow Data is processed, is recorded once in the Flow Data's
     * errors as the Cloud Request Engine's error, not this engine's, and the
     * Element Data is marked so that a property it does not hold is missing
     * with the CloudRequestFailed reason. An engine that overrides
     * {@code processEngine} reads the response through this.
     * @param data the Flow Data being processed
     * @param aspectData the Element Data this engine populates
     * @param requestData the Cloud Request Engine's Element Data
     * @param requestEngine the Cloud Request Engine of the Pipeline
     * @return the JSON response, or null where the request failed
     */
    protected String getJsonResponse(
        FlowData data,
        TData aspectData,
        CloudRequestData requestData,
        CloudRequestEngine requestEngine) {
        String json;
        try {
            json = requestData.getJsonResponse();
        } catch (RuntimeException e) {
            // The request's own methods, which the public type does not show.
            CloudRequestDataInternal request = requestData;
            Throwable failure = request.getRequestFailure();
            if (failure == null) {
                throw e;
            }
            if (request.firstToMeetFailure()) {
                data.addError(failure, requestEngine);
            }
            json = null;
        }
        setCloudRequestFailed(data, aspectData, requestEngine);
        return json;
    }

    /**
     * Where the Cloud Request Engine's request for the Flow Data failed,
     * record it in the Element Data, so that a property the Element Data
     * does not hold is missing with the CloudRequestFailed reason. The
     * request itself says whether it failed, so the answer does not depend
     * on whether another member of a parallel group has recorded the failure
     * in the Flow Data's errors yet. A failure the Cloud Request Engine threw
     * while it processed, before any request started, is in those errors.
     * @param data the Flow Data being processed
     * @param aspectData the Element Data this engine populates
     * @param requestEngine the Cloud Request Engine of the Pipeline
     */
    protected void setCloudRequestFailed(
        FlowData data,
        TData aspectData,
        CloudRequestEngine requestEngine) {
        if (aspectData instanceof AspectDataBase == false) {
            return;
        }
        if (requestFailed(data, requestEngine)) {
            ((AspectDataBase) aspectData).setCloudRequestFailed();
        }
    }

    /**
     * @return true if the Cloud Request Engine's request for the Flow Data
     * failed, or the engine threw while it processed
     */
    private static boolean requestFailed(
        FlowData data,
        CloudRequestEngine requestEngine) {
        CloudRequestDataInternal request = data.getFromElement(requestEngine);
        if (request != null && request.getRequestFailure() != null) {
            return true;
        }
        if (data.getErrors() == null) {
            return false;
        }
        for (FlowError error : data.getErrors()) {
            if (error.getFlowElement() == requestEngine) {
                return true;
            }
        }
        return false;
    }

    /**
     * The request for the property list failed where the Cloud Request
     * Engine still does not know the accessible properties, because it
     * requests them when it is built and again on first use.
     * @return true if the request for the property list failed
     */
    @Override
    public boolean propertyListRequestFailed() {
        CloudRequestEngine requestEngine;
        try {
            requestEngine = getRequestEngine().getInstance();
        } catch (PipelineConfigurationException e) {
            return false;
        }
        return requestEngine.getPublicProperties() == null;
    }

    /**
     * A virtual method to be implemented by the derived class which
     * uses the JsonResponse from the CloudRequestEngine to populate the TData
     * instance accordingly.
     * @param data to get the raw JSON data from.
     * @param aspectData instance to populate with values.
     * @param json The JSON response from the {@link CloudRequestEngine}
     */
	protected void processCloudEngine(FlowData data, TData aspectData, String json) {
		throw new NotImplementedException(ProcessCloudEngineNotImplemented);
		
	}	
}
