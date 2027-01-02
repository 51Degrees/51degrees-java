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

package fiftyone.geolocation.flowelements;

import fiftyone.geolocation.core.Enums;
import fiftyone.geolocation.data.CloudGeoData;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudAspectEngineBase;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaDataDefault;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;

import org.json.JSONObject;
import org.slf4j.Logger;

import static fiftyone.pipeline.cloudrequestengine.Constants.Messages.NoCloudResponse;

import java.util.*;
import org.json.JSONArray;

/**
 * Engine that reads the location results from the response of the Cloud Request
 * Engine.
 */
public class GeoLocationCloudEngine extends CloudAspectEngineBase<CloudGeoData> {

    @Override
    protected Class<CloudGeoData> getDataType() {
        return CloudGeoData.class;
    }

    private static final Map<String, Class<?>> GETTER_TYPES =
        typesOfAccessors(CloudGeoData.class);

    private CloudRequestEngine cloudRequestEngine = null;
    private volatile List<AspectPropertyMetaData> properties;
    private final Object metadataLock = new Object();
    private String dataSourceTier;
    private String elementDataKey;
    private EvidenceKeyFilter evidenceKeyFilter = new EvidenceKeyFilterWhitelist(Collections.emptyList());
    private String dataProviderPrefix;

    /**
     * The property metadata, from the products the Cloud Request Engine
     * reports. Until they are known, after a failure at build that can
     * pass, this is empty and is read again on the next call.
     * @return the property metadata
     */
    @Override
    public List<AspectPropertyMetaData> getProperties() {
        List<AspectPropertyMetaData> loaded = properties;
        if (loaded == null && cloudRequestEngine != null) {
            synchronized (metadataLock) {
                if (properties == null) {
                    loadAspectProperties(cloudRequestEngine);
                }
                loaded = properties;
            }
        }
        return loaded == null ?
            new ArrayList<AspectPropertyMetaData>() :
            loaded;
    }

    /**
     * Whether the property metadata is loaded, which reads it if the Cloud
     * Request Engine now knows the accessible properties.
     * @return true once the property metadata is loaded
     */
    @Override
    public boolean hasLoadedProperties() {
        getProperties();
        return properties != null;
    }

    @Override
    public String getDataSourceTier() {
        return dataSourceTier;
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        // This engine needs no evidence.
        // It works from the cloud request data.
        return evidenceKeyFilter;
    }

    @Override
    public String getElementDataKey() {
        return elementDataKey;
    }

    /**
     * The prefix the cloud service gives the properties of the chosen provider.
     *
     * @return the provider's property prefix
     */
    public String getDataProviderPrefix() {
        return dataProviderPrefix;
    }

    /**
     * Create a new instance.
     *
     * @param logger used for logging
     * @param aspectDataFactory creates the element data this engine returns
     * @param provider the location data provider whose results the engine reads
     */
    public GeoLocationCloudEngine(
        Logger logger,
        ElementDataFactory<CloudGeoData> aspectDataFactory,
        Enums.GeoLocationProvider provider) {
        super(logger, aspectDataFactory);

        switch (provider) {
            case DigitalElement:
                elementDataKey = "location_digitalelement";
                dataProviderPrefix = "DigitalElement";
                break;
            case FiftyOneDegrees:
                elementDataKey = "location";
                dataProviderPrefix = "OSM";
                break;
            default:
                throw new PipelineConfigurationException("provider ' +" +
                    provider + "' not supported by the geolocation cloud engine");
        }
    }

    @Override
    protected void processEngine(FlowData data, CloudGeoData aspectData) {
        if (cloudRequestEngine != null) {
            CloudRequestData requestData = data.getFromElement(cloudRequestEngine);
            String json = getJsonResponse(
                data,
                aspectData,
                requestData,
                cloudRequestEngine);

            // A failed cloud request leaves no response. The Cloud Request
            // Engine reports why, so this engine adds no error of its own.
            if (json == null || json.isEmpty()) {
                logger.warn(String.format(
                    NoCloudResponse, getClass().getSimpleName()));
                return;
            }

            JSONObject jsonObj = new JSONObject(json);
            JSONObject geoObj = getElementJson(jsonObj);

            Map<String, Object> methodData = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

            for (AspectPropertyMetaData property : getProperties()) {
                String key = property.getName().toLowerCase(Locale.ROOT);
                // A property the response leaves out has no entry, so
                // reading it throws a PropertyMissingException.
                if (geoObj.has(key) == false) {
                    continue;
                }
                Object value;
                switch(property.getType().getSimpleName()) {
                    case ("List"):
                        JSONArray jsonArray = geoObj.optJSONArray(key);
                        value = jsonArray == null ? null : jsonArray.toList();
                        break;
                    case ("JavaScript"):
                        String javascript = geoObj.optString(key, null);
                        value = javascript == null ?
                            null :
                            new JavaScript(javascript);
                        break;
                    default:
                        value = geoObj.opt(key);
                        break;
                }
                methodData.put(
                    property.getName(),
                    toAspectPropertyValue(geoObj, key, value));
            }

            // Any other value in the response takes its type from its getter
            // or from the value itself.
            for (String key : geoObj.keySet()) {
                if (key.endsWith("nullreason") == false &&
                    methodData.containsKey(key) == false) {
                    methodData.put(key, getInferredValue(geoObj, key));
                }
            }

            aspectData.populateFromMap(methodData);
        }
        else {
            throw new PipelineConfigurationException(
                "The '" + getClass().getName() + "' requires a 'CloudRequestEngine' " +
                "before it in the Pipeline. This engine will be unable " +
                "to produce results until this is corrected.");
        }
    }

    /**
     * Get the reason the response gives for a property having no value.
     *
     * @param jsonObj the JSON object holding the property
     * @param key the property name
     * @return the reason, or null if the response gives none
     */
    public static Object tryToGet(JSONObject jsonObj, String key) {
        return jsonObj.opt(key + "nullreason");
    }

    /**
     * The message for a property with no value when the response gives no
     * reason.
     */
    private static final String UNKNOWN_NULL_REASON = "Unknown";

    /**
     * Wrap a value read from the response. A JSON null is no value, with the
     * reason the response gives under the property's name followed by
     * nullreason.
     * @param geoObj the response's part for this engine
     * @param key the lower case property name
     * @param value the value read, null or JSONObject.NULL where the
     *              response has none
     * @return the property value
     */
    private static AspectPropertyValue<Object> toAspectPropertyValue(
        JSONObject geoObj,
        String key,
        Object value) {
        AspectPropertyValue<Object> result =
            new AspectPropertyValueDefault<>();
        if (value == null || value == JSONObject.NULL) {
            Object reason = tryToGet(geoObj, key);
            result.setNoValueMessage(
                reason == null || reason == JSONObject.NULL ?
                    UNKNOWN_NULL_REASON :
                    reason.toString());
        }
        else {
            result.setValue(value);
        }
        return result;
    }

    /**
     * Get a value that the metadata does not describe, as the type its typed
     * getter gives, or as it is in the response where it has none.
     * @param geoObj the response's part for this engine
     * @param key the property name
     * @return the property value
     */
    private static AspectPropertyValue<?> getInferredValue(
        JSONObject geoObj,
        String key) {
        Object value = geoObj.get(key);
        if (value == JSONObject.NULL) {
            return toAspectPropertyValue(geoObj, key, value);
        }
        if (value instanceof JSONArray) {
            value = ((JSONArray) value).toList();
        } else if (value instanceof JSONObject) {
            value = ((JSONObject) value).toMap();
        }
        return inferValue(
            key, value, GETTER_TYPES.get(key.toLowerCase(Locale.ROOT)));
    }

    @Override
    protected void unmanagedResourcesCleanup() {
    }
    
    @Override
    public void addPipeline(Pipeline pipeline) {
        if (cloudRequestEngine == null) {
            cloudRequestEngine = pipeline.getElement(CloudRequestEngine.class);
            if (cloudRequestEngine != null) {
                // The products are not known after a failure at build that
                // can pass, which the Cloud Request Engine has logged.
                // getProperties reads them once they are.
                loadAspectProperties(cloudRequestEngine);
            }

        }
        super.addPipeline(pipeline);
    }

    private boolean loadAspectProperties(CloudRequestEngine engine) {
        AccessiblePropertyMetaData.ProductMetaData product =
            findProduct(engine.getPublicProperties());

        if (product != null) {
            List<AspectPropertyMetaData> loaded = new ArrayList<>();
            dataSourceTier = product.dataTier;

            for (AccessiblePropertyMetaData.PropertyMetaData item : product.properties)
            {
                AspectPropertyMetaData property = new AspectPropertyMetaDataDefault(
                    item.name,
                    this,
                    item.category,
                    item.getPropertyType(),
                    new ArrayList<String>(),
                    true,
                    null,
                    item.delayExecution != null ?
                        item.delayExecution : false,
                    item.evidenceProperties != null ?
                        item.evidenceProperties : new ArrayList<String>());
                
                loaded.add(property);
            }
            properties = loaded;
            return true;
        }
        else {
            return false;
        }
    }
}
