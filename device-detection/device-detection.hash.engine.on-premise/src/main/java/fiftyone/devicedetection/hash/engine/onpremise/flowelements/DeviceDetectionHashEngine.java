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

package fiftyone.devicedetection.hash.engine.onpremise.flowelements;

import fiftyone.devicedetection.hash.engine.onpremise.data.DeviceDataHash;
import fiftyone.devicedetection.hash.engine.onpremise.data.ProfileMetaDataHash;
import fiftyone.devicedetection.hash.engine.onpremise.data.PropertyMetaDataHash;
import fiftyone.devicedetection.hash.engine.onpremise.data.ValueMetaDataHash;
import fiftyone.devicedetection.hash.engine.onpremise.interop.*;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.*;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.Date;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.data.AspectEngineDataFile;
import fiftyone.pipeline.engines.fiftyone.data.*;
import fiftyone.pipeline.engines.fiftyone.flowelements.FiftyOneOnPremiseAspectEngineBase;
import org.slf4j.Logger;

import java.util.*;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

import static fiftyone.pipeline.util.Check.notFileExists;

/**
 * Hash device detection engine. This engine takes User-Agents and other
 * relevant HTTP headers and returns properties about the device which produced
 * them e.g. DeviceType or ReleaseDate.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/device-detection-specification/pipeline-elements/device-detection-on-premise.md">Specification</a>
 */
public class DeviceDetectionHashEngine
    extends FiftyOneOnPremiseAspectEngineBase<DeviceDataHash,
    FiftyOneAspectPropertyMetaData> {

    @Override
    protected Class<DeviceDataHash> getDataType() {
        return DeviceDataHash.class;
    }

    // Volatile, so a thread that processes sees the native engine a
    // refresh on another thread made.
    private volatile EngineHashSwig engine = null;
    // Set, while this engine's monitor is held, once closing has freed the
    // native objects, so a refresh that gets the monitor afterwards fails
    // instead of using them. It has no initializer, so an engine built by
    // a mock that skips field initializers still has it, as false.
    private boolean freed;
    // Held to read while a call uses the native engine, and to write while
    // closing frees it, so the native objects are freed only once the calls
    // using them have finished.
    private final ReadWriteLock nativeObjects = new ReentrantReadWriteLock();
    private final Object propertyListLock = new Object();
    // The properties of the data set last asked for them, or null where they
    // haven't been asked for. A list is never changed once it is here.
    private volatile PropertyList propertyList;
    // Set, with the lock above held, once the engine is closing. It has no
    // properties from then on, whatever data it loads.
    private volatile boolean propertiesClosed;
    // Counts the data sets the engine has loaded. Written only with this
    // engine's monitor held.
    private volatile int dataSetCount;
    private final ConfigHashSwig config;
    private final RequiredPropertiesConfigSwig propertiesConfigSwig;
    private List<String> evidenceKeys;
    private EvidenceKeyFilter evidenceKeyFilter;
    private final Random rand = new Random();

    /**
     * Case insensitive map from each property name the engine was built with
     * to its required property index, which is the place of the name in that
     * list, the first where a name is given more than once, as the native
     * engine gives it. Made from the names given at build and never from the
     * data set, so an index keeps naming the same property after a reload
     * from a data file whose property order differs. When the engine was
     * built with no names it is made instead from the names the native engine
     * reports after the first data file loads, which are the properties of
     * that file sorted by name and which a reload does not change.
     */
    private volatile Map<String, Integer> propertyIndexes;

    /**
     * True once {@link #propertyIndexes} holds the names the indexes are
     * fixed on, which is at construction when the engine was built with
     * names and after the first data file loads when it was not. A reload
     * never makes the map again.
     */
    private volatile boolean propertyIndexesFixed;

    /**
     * The Metrics component, made the first time it is needed.
     */
    private volatile MetricsComponentMetaData metricsComponent;

    /**
     * Construct a new instance of the {@link DeviceDetectionHashEngine}.
     * @param logger logger instance to use for logging
     * @param dataFile data file to read the data set from
     * @param config native configuration which was configured by the builder
     * @param properties native required properties configuration which define
     *                   the properties which the engine should be initialized
     *                   with
     * @param propertyNames the property names {@code properties} was made
     *                      from, in the same order
     * @param deviceDataFactory the factory to use when creating a
     *                          {@link DeviceDataHash} instance
     * @param tempDataFileDir the file where a temporary data file copy
     *                        will be stored if one is created
     */
    DeviceDetectionHashEngine(
        Logger logger,
        AspectEngineDataFile dataFile,
        ConfigHashSwig config,
        RequiredPropertiesConfigSwig properties,
        List<String> propertyNames,
        ElementDataFactory<DeviceDataHash> deviceDataFactory,
        String tempDataFileDir) {
        super(logger, deviceDataFactory, tempDataFileDir);
        this.config = config;
        this.propertiesConfigSwig = properties;
        this.propertyIndexes = indexesOf(propertyNames);
        this.propertyIndexesFixed = this.propertyIndexes.isEmpty() == false;
        addDataFile(dataFile);
    }

    /**
     * Get the evidence keys from the native engine and add to a {@link List}.
     * @param engine to get the keys from
     * @return evidence keys list
     */
    private static List<String> getKeysFromEngine(EngineDeviceDetectionSwig engine) {
        // Called only by a refresh, which holds this engine's monitor.
        // Closing takes the monitor before it frees the native objects, so this
        // uses the native engine directly rather than through callEngine.
        // In this case, the vector does not need to be closed.
        // The vector is a pointer to memory owned by the native engine, so the
        // delete method actually doesn't call down to the native layer.
        return new ArrayList<>(engine.getKeys());
    }

    @Override
    public String getElementDataKey() {
        return "device";
    }

    /**
     * Get the native meta data instance for this engine. The native meta
     * data belongs to the native engine, which frees it when this engine is
     * closed, so each method of the instance returned throws
     * IllegalStateException once this engine is closed, and closing waits
     * for a call on it that is running.
     * @return native meta data
     * @throws IllegalStateException if the engine has been closed
     */
    public MetaDataSwig getMetaData() {
        return callEngine(e -> new EngineMetaData());
    }

    /**
     * Get the required property index for a property name, or null when the
     * index list has no such name and the read has to go by name. That covers
     * a name the engine was not built with, and a property only a data file
     * loaded after the first has.
     * @param propertyName name of the property
     * @return required property index, or null
     */
    Integer getPropertyIndex(String propertyName) {
        return propertyIndexes.get(propertyName);
    }

    /**
     * Fix the indexes on the names the native engine reports, which it does
     * only for an engine built with no names, and only after its first data
     * file has loaded. Those names are the properties of that file sorted by
     * name, and the native engine keeps them and their order through every
     * later reload, so the map is made once and a reload never changes it.
     */
    private void fixPropertyIndexes() {
        // Called only by a refresh, which holds this engine's monitor.
        // Closing takes the monitor before it frees the native objects, so this
        // uses the native engine directly rather than through callEngine.
        if (propertyIndexesFixed == false) {
            try (VectorStringSwig names = engine.getRequiredProperties()) {
                propertyIndexes = indexesOf(new ArrayList<>(names));
            }
            propertyIndexesFixed = true;
        }
    }

    /**
     * Map each name to its place in the list, keeping the first place of a
     * name given more than once in any letter case.
     * @param names the property names in the order the engine is built with,
     *              or null
     * @return unmodifiable case insensitive map from name to index
     */
    private static Map<String, Integer> indexesOf(List<String> names) {
        Map<String, Integer> indexes =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (names != null) {
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                if (name != null && name.isEmpty() == false) {
                    indexes.putIfAbsent(name, i);
                }
            }
        }
        return Collections.unmodifiableMap(indexes);
    }

    @Override
    public List<FiftyOneAspectPropertyMetaData> getProperties() {
        if (propertiesClosed) {
            return new ArrayList<>();
        }
        PropertyList list = propertyList;
        if (list == null || list.dataSet != dataSetCount) {
            synchronized (propertyListLock) {
                if (propertiesClosed) {
                    return new ArrayList<>();
                }
                list = propertyList;
                if (list == null || list.dataSet != dataSetCount) {
                    // Read before the properties are, so a list made while
                    // the data is refreshed is made again at the next call.
                    int dataSet = dataSetCount;
                    List<FiftyOneAspectPropertyMetaData> properties =
                        new ArrayList<>();
                    List<FiftyOneAspectPropertyMetaData> newProperties =
                        new ArrayList<>();

                    try (PropertyIterable iterable = new PropertyIterable(
                            this,
                            newProperties,
                            callEngine(e -> e.getMetaData().getProperties()))) {
                        for (FiftyOneAspectPropertyMetaData property :
                            iterable) {
                            properties.add(property);
                        }
                    } catch (Exception e) {
                        logger.error(
                            "Exception occurred while constructing properties.",
                            e);
                    }

                    properties.addAll(getMetricProperties());

                    list = new PropertyList(dataSet, properties);
                    propertyList = list;
                }
            }
        }
        return list.properties;
    }

    /**
     * The properties of one of the data sets the engine has loaded.
     */
    private static class PropertyList {
        private final int dataSet;
        private final List<FiftyOneAspectPropertyMetaData> properties;

        private PropertyList(
            int dataSet,
            List<FiftyOneAspectPropertyMetaData> properties) {
            this.dataSet = dataSet;
            this.properties = properties;
        }
    }

    @Override
    public FiftyOneAspectPropertyMetaData getProperty(String name) {
        FiftyOneAspectPropertyMetaData result = null;
        PropertyMetaDataCollectionSwig properties =
            callEngine(e -> e.getMetaData().getProperties());
        PropertyMetaDataSwig swigProperty = properties.getByKey(name);
        if (swigProperty != null) {
            result = new PropertyMetaDataHash(this, swigProperty);
        }
        properties.delete();

        if (result == null) {
            for (FiftyOneAspectPropertyMetaData property : getMetricProperties()) {
                if (property.getName().equalsIgnoreCase(name)) {
                    return property;
                }
            }
        }

        return result;
    }

    @Override
    public CloseableIterable<ProfileMetaData> getProfiles() {
        return new ProfileIterable(
            this,
            callEngine(e -> e.getMetaData().getProfiles()));
    }

    @Override
    public ProfileMetaData getProfile(int profileId) {
        ProfileMetaDataCollectionSwig profiles =
            callEngine(e -> e.getMetaData().getProfiles());
        ProfileMetaDataSwig profile = profiles.getByKey(profileId);
        profiles.delete();
        return profile == null ?
            null : new ProfileMetaDataHash(this, profile);
    }

    /**
     * Get the ids of the profiles that hold a value of a property, such as a
     * TAC or a native model name, from the native engine. The property name
     * and the value are both matched exactly, as the data file holds them,
     * so a value in another case does not match. The ids are in ascending
     * order and each appears once. A property named with
     * {@link DeviceDetectionHashEngineBuilder#setIndexedProperties(List)} is
     * found through the native index, and any other by reading every
     * profile, which gives the same ids more slowly.
     * @see <a href="https://github.com/51Degrees/specifications/blob/main/device-detection-specification/pipeline-elements/device-detection-on-premise.md#profiles-for-a-property-value">Specification</a>
     * @param propertyName name of the property, such as TAC or NativeModel
     * @param valueName the value of the property
     * @return ids of the profiles holding the value, empty when none do
     */
    public List<Long> getProfileIdsForPropertyValue(
        String propertyName,
        String valueName) {
        List<Long> result = new ArrayList<>();
        try (VectorUInt32Swig ids =
                 callEngine(e -> e.getProfileIdsForPropertyValue(
                     propertyName,
                     valueName))) {
            int size = ids.size();
            for (int i = 0; i < size; i++) {
                result.add(ids.get(i));
            }
        }
        return result;
    }

    @Override
    public CloseableIterable<ComponentMetaData> getComponents() {
        // The Metrics component holds the match metrics, which the data file
        // does not have, so it is given after the data file's components.
        return new ComponentIterable(
            this,
            callEngine(e -> e.getMetaData().getComponents()),
            getMetricsComponent());
    }

    @Override
    public CloseableIterable<ValueMetaData> getValues() {
        return new ValueIterable(
            this,
            callEngine(e -> e.getMetaData().getValues()));
    }

    @Override
    public ValueMetaData getValue(String propertyName, String valueName) {
        ValueMetaDataKeySwig key = new ValueMetaDataKeySwig(propertyName, valueName);
        ValueMetaDataCollectionSwig values =
            callEngine(e -> e.getMetaData().getValues());
        ValueMetaDataHash result = new ValueMetaDataHash(this, values.getByKey(key));
        values.delete();
        key.delete();
        return result;
    }

    @Override
    public java.util.Date getDataFilePublishedDate(String dataFileIdentifier) {
        return publishedDate(callEngine(EngineBaseSwig::getPublishedTime));
    }

    /**
     * {@inheritDoc}
     * The date is read by the native code from the header of the file. No
     * data is loaded, and the data this engine has loaded is not used.
     * @throws RuntimeException if the file cannot be opened, is not a data
     * file this engine reads, or has a published date that is empty or is not
     * a day of the calendar
     */
    @Override
    public java.util.Date getPublishedDateFromFile(
        String dataFileIdentifier,
        String filePath) {
        return publishedDate(EngineHashSwig.getPublishedTimeFromFile(filePath));
    }

    /**
     * The published date as the start of that day in the local time zone,
     * whatever the time of day it is read, so two dates read from the same
     * data file are equal.
     * @param value the published date from the native engine
     * @return the published date
     */
    static java.util.Date publishedDate(Date value) {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        // java.util.Calendar month is 0 based where January = 0
        calendar.set(
            value.getYear(),
            value.getMonth() - 1,
            value.getDay());
        return calendar.getTime();
    }

    @Override
    public java.util.Date getDataFileUpdateAvailableTime(String dataFileIdentifier) {
        Calendar calendar = Calendar.getInstance();
        Date value = callEngine(EngineBaseSwig::getUpdateAvailableTime);
        // java.util.Calendar month is 0 based where January = 0
        calendar.set(
            value.getYear(),
            value.getMonth() - 1,
            value.getDay());
        calendar.set(Calendar.MILLISECOND, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MINUTE, rand.nextInt(60));
        calendar.set(Calendar.HOUR_OF_DAY, 12);
        return calendar.getTime();
    }

    @Override
    public String getDataSourceTier() {
        return callEngine(EngineBaseSwig::getProduct);
    }

    /**
     * Used internally to populate the meta data returned by
     * {@link #getDataFileMetaData()}.
     * @return temp path
     */
    private String getDataFileTempPath() {
        // Called only by a refresh, which holds this engine's monitor.
        // Closing takes the monitor before it frees the native objects, so this
        // uses the native engine directly rather than through callEngine.
        return engine == null ? null : engine.getDataFileTempPath();
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return evidenceKeyFilter;
    }

    /**
     * {@inheritDoc}
     * Only one refresh of this engine runs at a time, from either overload,
     * whichever route calls it. A second refresh waits for the first to
     * finish. Processing takes no part in this and never waits for a
     * refresh.
     * <p>
     * The lock is this engine's own monitor, held for the whole refresh.
     * Closing the engine takes it too, so the native objects are freed
     * only once a refresh that is running has finished. Nothing else in
     * the engine or the Pipeline takes it, and no other lock is taken
     * while it is held, so it cannot deadlock. It is not a
     * field, so an engine built by a mock that skips field initializers
     * still has it.
     */
    @Override
    public void refreshData(String dataFileIdentifier) {
        synchronized (this) {
            refuseIfFreed();
            refreshFromFile();
        }
    }

    /**
     * Called with this engine's monitor held, before a refresh uses the
     * native objects.
     * @throws IllegalStateException if the engine has been closed
     */
    private void refuseIfFreed() {
        if (freed) {
            throw new IllegalStateException(
                "The engine has been closed, so its data cannot be refreshed.");
        }
    }

    private void refreshFromFile() {
        // Called with this engine's monitor held, which closing takes before
        // it frees the native objects, so the native engine is used directly
        // here, and in setEngineMetaData, rather than through callEngine.
        AspectEngineDataFile dataFile = getDataFiles().get(0);

        if (Objects.isNull(engine)) {
            if (notFileExists(dataFile.getDataFilePath())) {
                throw new IllegalStateException("Data file must exist for refresh data " + dataFile.getDataFilePath());
            }
            // sometimes the engine can't read data file, but succeeds on retry
            int tries = 0;
            String lastMessage = "";
            while (tries < 10) {
                try {
                engine = new EngineHashSwig(dataFile.getDataFilePath(), config, propertiesConfigSwig);
                } catch (Throwable t) {
                    lastMessage = t.getMessage();
                    logger.warn("Creation of Swig Engine failed: " + lastMessage);
                    tries++;
                }
                if (Objects.nonNull(engine)){
                    break;
                }
            }
            if (tries >= 10) {
                throw new IllegalStateException("Failed to create SwigEngine after " + tries +
                        " retries, last exception was " + lastMessage);
            }
        } else {
            engine.refreshData();
        }
        setEngineMetaData();
    }

    /**
     * {@inheritDoc}
     * Only one refresh of this engine runs at a time, as
     * {@link #refreshData(String)} describes.
     */
    @Override
    public void refreshData(String dataFileIdentifier, byte[] data) {
        synchronized (this) {
            refuseIfFreed();
            // The monitor is held, so the native engine is used directly, as
            // refreshFromFile describes.
            if (engine == null) {
                engine = new EngineHashSwig(data, config, propertiesConfigSwig);
            } else {
                engine.refreshData(data);
            }
            setEngineMetaData();
        }
    }

    @Override
    protected void processEngine(FlowData flowData, DeviceDataHash deviceData) {
        try (EvidenceDeviceDetectionSwig relevantEvidence =
            new EvidenceDeviceDetectionSwig()) {
            List<String> keys = evidenceKeys;
            for (Map.Entry<String, Object> evidenceItem :
                flowData.getEvidence().asKeyMap().entrySet()) {
                String matchedKey = null;
                for (String key : keys) {
                    if (key.equalsIgnoreCase(evidenceItem.getKey())) {
                        matchedKey = key;
                        break;
                    }
                }
                if (matchedKey != null) {
                    // The native code matches the prefix with case, so it
                    // is given the key as the native code spells it.
                    relevantEvidence
                        .addFromBytes(
                        Swig.asBytes(matchedKey),
                        Swig.asBytes(evidenceItem.getValue().toString()));
                }
            }
            ((DeviceDataHashDefault) deviceData).setResults(
                callEngine(e -> e.process(relevantEvidence)));
        }
    }

    /**
     * Makes a call on the native engine. Closing the engine waits for a call
     * that is running to finish before it frees the native objects, and a
     * call made once they have been freed throws instead of reaching them.
     * @param call the call to make on the native engine
     * @param <T> the type the call returns
     * @return what the call returns
     * @throws IllegalStateException if the engine has been closed
     */
    private <T> T callEngine(Function<EngineHashSwig, T> call) {
        Lock lock = nativeObjects.readLock();
        lock.lock();
        try {
            if (freed) {
                throw new IllegalStateException(
                    "The engine has been closed, so it cannot be used.");
            }
            return call.apply(engine);
        } finally {
            lock.unlock();
        }
    }

    /**
     * The native meta data as {@link #getMetaData()} gives it. It holds no
     * native address of its own, as the native meta data can be freed while
     * this is kept. Each method instead makes the whole call, getting the
     * native meta data and using it, through {@link #callEngine}. Every
     * method of {@link MetaDataSwig} that reaches the native code is
     * overridden here, which ClosedEngineTests checks.
     */
    private class EngineMetaData extends MetaDataSwig {

        private EngineMetaData() {
            super(0, false);
        }

        private <T> T call(Function<MetaDataSwig, T> use) {
            return callEngine(e -> use.apply(e.getMetaData()));
        }

        @Override
        public ComponentMetaDataCollectionSwig getComponents() {
            return call(MetaDataSwig::getComponents);
        }

        @Override
        public PropertyMetaDataCollectionSwig getProperties() {
            return call(MetaDataSwig::getProperties);
        }

        @Override
        public ProfileMetaDataCollectionSwig getProfiles() {
            return call(MetaDataSwig::getProfiles);
        }

        @Override
        public ValueMetaDataCollectionSwig getValues() {
            return call(MetaDataSwig::getValues);
        }

        @Override
        public ValueMetaDataCollectionSwig getValuesForProperty(
            PropertyMetaDataSwig property) {
            return call(m -> m.getValuesForProperty(property));
        }

        @Override
        public ValueMetaDataCollectionSwig getValuesForProfile(
            ProfileMetaDataSwig profile) {
            return call(m -> m.getValuesForProfile(profile));
        }

        @Override
        public ComponentMetaDataSwig getComponentForProfile(
            ProfileMetaDataSwig profile) {
            return call(m -> m.getComponentForProfile(profile));
        }

        @Override
        public ComponentMetaDataSwig getComponentForProperty(
            PropertyMetaDataSwig property) {
            return call(m -> m.getComponentForProperty(property));
        }

        @Override
        public ProfileMetaDataSwig getDefaultProfileForComponent(
            ComponentMetaDataSwig component) {
            return call(m -> m.getDefaultProfileForComponent(component));
        }

        @Override
        public ValueMetaDataSwig getDefaultValueForProperty(
            PropertyMetaDataSwig property) {
            return call(m -> m.getDefaultValueForProperty(property));
        }

        @Override
        public PropertyMetaDataCollectionSwig getPropertiesForComponent(
            ComponentMetaDataSwig component) {
            return call(m -> m.getPropertiesForComponent(component));
        }

        @Override
        public PropertyMetaDataSwig getPropertyForValue(
            ValueMetaDataSwig value) {
            return call(m -> m.getPropertyForValue(value));
        }
    }

    @Override
    protected void unmanagedResourcesCleanup() {
        synchronized (propertyListLock) {
            propertiesClosed = true;
            propertyList = null;
        }
        // A refresh holds this engine's monitor while it uses the native
        // objects, so taking it here waits for a refresh that is running
        // before they are freed. The write lock waits for every other call
        // that is using them.
        synchronized (this) {
            Lock lock = nativeObjects.writeLock();
            lock.lock();
            try {
                if (freed) {
                    return;
                }
                freed = true;
                if (config != null) {
                    config.delete();
                }
                if (propertiesConfigSwig != null) {
                    propertiesConfigSwig.delete();
                }
                if (engine != null) {
                    engine.delete();
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private void setEngineMetaData() {
        fixPropertyIndexes();
        evidenceKeys = getKeysFromEngine(engine);
        evidenceKeyFilter = new EvidenceKeyFilterWhitelist(
            evidenceKeys,
            String.CASE_INSENSITIVE_ORDER);
        dataSetCount++;
        // Populate these data file properties from the native engine.
        FiftyOneDataFile dataFileMetaData =
            (FiftyOneDataFile)getDataFileMetaData();
        if (dataFileMetaData != null) {
            dataFileMetaData.setDataPublishedDateTime(
                getDataFilePublishedDate());
            dataFileMetaData.setUpdateAvailableTime(
                getDataFileUpdateAvailableTime());
            dataFileMetaData.setTempDataFilePath(getDataFileTempPath());
        }
    }

    /**
     * Get the match metric properties which are not defined in the data file.
     * @return meta data for metric properties
     */
    private List<FiftyOneAspectPropertyMetaData> getMetricProperties() {
        return getMetricsComponent().getPropertyList();
    }

    /**
     * Get the Metrics component, which holds the match metric properties. It
     * does not depend on the data file, so it is made once. Two threads that
     * both find it missing each make one the same as the other.
     * @return the Metrics component
     */
    private MetricsComponentMetaData getMetricsComponent() {
        MetricsComponentMetaData component = metricsComponent;
        if (component == null) {
            component = newMetricsComponent();
            metricsComponent = component;
        }
        return component;
    }

    /**
     * Make the Metrics component and the match metric properties in it, which
     * the native code does not include in its metadata, as the table of match
     * metric properties gives them.
     * @return new Metrics component
     */
    private MetricsComponentMetaData newMetricsComponent() {
        MetricsComponentMetaData component = new MetricsComponentMetaData();
        List<String> dataFileList = Arrays.asList(
            "Lite", "Premium", "Enterprise", "TAC");
        FiftyOneAspectPropertyMetaData[] metricProperties =
            new FiftyOneAspectPropertyMetaData[]{

            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.MATCHED_NODES,
                this,
                Constants.MatchMetrics.CATEGORY,
                Integer.class,
                dataFileList,
                true,
                null,
                (byte)0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.MATCHED_NODES_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("0")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.DIFFERENCE,
                this,
                Constants.MatchMetrics.CATEGORY,
                Integer.class,
                dataFileList,
                true,
                null,
                (byte)0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.DIFFERENCE_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("0")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.DRIFT,
                this,
                Constants.MatchMetrics.CATEGORY,
                Integer.class,
                dataFileList,
                true,
                null,
                (byte)0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.DRIFT_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("0")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.DEVICE_ID,
                this,
                Constants.MatchMetrics.CATEGORY,
                String.class,
                dataFileList,
                true,
                null,
                (byte)0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.DEVICE_ID_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("0-0-0-0")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.USER_AGENTS,
                this,
                Constants.MatchMetrics.CATEGORY,
                List.class,
                dataFileList,
                true,
                null,
                (byte)0,
                true,
                true,
                false,
                false,
                false,
                Constants.MatchMetrics.USER_AGENTS_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("n/a")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.ITERATIONS,
                this,
                Constants.MatchMetrics.CATEGORY,
                Integer.class,
                dataFileList,
                true,
                null,
                (byte) 0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.ITERATIONS_DESCRIPTION,
                component,
                Arrays.asList(),
                new ValueMetaDataDefault("0")),
            new FiftyOneAspectPropertyMetaDataDefault(
            	Constants.MatchMetrics.METHOD,
                this,
                Constants.MatchMetrics.CATEGORY,
                String.class,
                dataFileList,
                true,
                null,
                (byte) 0,
                true,
                false,
                false,
                false,
                false,
                Constants.MatchMetrics.METHOD_DESCRIPTION,
                component,
                Arrays.asList(
                    new ValueMetaDataDefault("NONE"),
                    new ValueMetaDataDefault("PERFORMANCE"),
                    new ValueMetaDataDefault("COMBINED"),
                    new ValueMetaDataDefault( "PREDICTIVE")),
                new ValueMetaDataDefault("NONE"))
        };
        for (FiftyOneAspectPropertyMetaData property : metricProperties) {
            component.addProperty(property);
        }
        return component;
    }

    @Override
    public void addDataFile(AspectEngineDataFile dataFile) {
        if (getDataFiles().size() >  0) {
            throw new IllegalArgumentException(
                "DeviceDetectionHashEngine already has a configured data " +
                "source.");
        }
        super.addDataFile(dataFile);
        if (dataFile instanceof  FiftyOneDataFile) {
            FiftyOneDataFile fiftyOneDataFile = (FiftyOneDataFile)dataFile;
            fiftyOneDataFile.setDataUpdateDownloadType("HashV41");
        }
    }

    @Override
    public void setCache(FlowCache cache) {
        throw new UnsupportedOperationException(
            "A results cache cannot be configured in the on-premise Hash engine. " +
                "The overhead of having to manage native object lifetimes when " +
                "a cache is enabled outweighs the benefit of the cache.");
    }
}
