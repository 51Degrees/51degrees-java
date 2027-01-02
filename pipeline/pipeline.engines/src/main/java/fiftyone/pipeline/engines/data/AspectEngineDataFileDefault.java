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

package fiftyone.pipeline.engines.data;

import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import fiftyone.pipeline.engines.services.DataUpdateService;

import java.io.File;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Function;

/**
 * Default implementation of the {@link AspectEngineDataFile} interface.
 */
public class AspectEngineDataFileDefault implements AspectEngineDataFile {
    /** Create a new instance. */
    public AspectEngineDataFileDefault() {
    }

    private String identifier;
    private OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine;
    private DataFileConfiguration configuration;
    private DataUpdateService dataUpdateService = null;
    private String tempDataDirPath;
    private String engineTypeName;
    private Function<String, Date> publishedDateReader;
    private String urlNeedingLicenseKey;

    @Override
    public String getIdentifier() {
        return identifier;
    }

    @Override
    public void setIdentifier(String identifier) {
        this.identifier = identifier;
    }

    @Override
    public OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> getEngine() {
        return engine;
    }

    @Override
    public void setEngine(OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine) {
        this.engine = engine;
    }

    @Override
    public String getDataFilePath() {
        return configuration.getDataFilePath();
    }

    private String tempDataFilePath;

    @Override
    public String getTempDataFilePath() {
        if (tempDataFilePath == null &&
            getTempDataDirPath() != null &&
            getDataFilePath() != null) {
            // By default, use the temp path from the engine
            // combined with the name of the data file.
            tempDataFilePath = Paths.get(getTempDataDirPath(),
                new File(getDataFilePath()).getName()).toString();
        }
        return tempDataFilePath;
    }

    @Override
    public void setTempDataFilePath(String path) {
        this.tempDataFilePath = path;
    }

    /**
     * The type name of the engine this data file is for, which the update
     * service logs until the engine is set.
     * @return the engine type name, or null if it is not known
     */
    public String getEngineTypeName() {
        return engineTypeName;
    }

    /**
     * Set the type name of the engine this data file is for.
     * @param engineTypeName the engine type name
     */
    public void setEngineTypeName(String engineTypeName) {
        this.engineTypeName = engineTypeName;
    }

    @Override
    public String getTempDataDirPath() {
        if (tempDataDirPath == null &&
            engine != null &&
            engine.getTempDataDirPath() != null) {
            // By default, use the temp path from the engine.
            tempDataDirPath = engine.getTempDataDirPath();
        }
        return tempDataDirPath;
    }

    @Override
    public void setTempDataDirPath(String path) {
        this.tempDataDirPath = path;
    }

    @Override
    public boolean getAutomaticUpdatesEnabled() {
        return configuration.getAutomaticUpdatesEnabled();
    }

    /**
     * Set the function that reads the published date of a data file from its
     * header without loading it, given the path of the file. The data update
     * service uses it until there is an engine, as at the update on start-up.
     * @param publishedDateReader the function, or null for none
     */
    public void setPublishedDateReader(
        Function<String, Date> publishedDateReader) {
        this.publishedDateReader = publishedDateReader;
    }

    /**
     * Read the published date from the header of a file.
     * @param path the path of the file
     * @return the date, or null if there is no function to read it, or the
     * native library it needs cannot be loaded
     * @throws RuntimeException if the header cannot be read
     */
    public Date readPublishedDateFromFile(String path) {
        Function<String, Date> reader = publishedDateReader;
        if (reader == null) {
            return null;
        }
        try {
            return reader.apply(path);
        } catch (LinkageError e) {
            return null;
        }
    }

    /**
     * Set the data update URL that serves nothing without a license key.
     * @param url the URL, or null for none
     */
    public void setUrlNeedingLicenseKey(String url) {
        this.urlNeedingLicenseKey = url;
    }

    /**
     * Whether there is a data update URL to ask. The one that needs a license
     * key counts only with a key.
     * @return true if there is one
     */
    public boolean hasDataUpdateUrl() {
        String url = configuration.getDataUpdateUrl();
        if (url == null || url.isEmpty()) {
            return false;
        }
        if (url.equals(urlNeedingLicenseKey) == false) {
            return true;
        }
        List<String> keys = configuration.getDataUpdateLicenseKeys();
        return keys != null && keys.stream()
            .anyMatch(key -> key != null && key.isEmpty() == false);
    }

    private Date updateAvailableTime;

    @Override
    public Date getUpdateAvailableTime() {
        return updateAvailableTime;
    }

    @Override
    public void setUpdateAvailableTime(Date updateAvailableTime) {
        this.updateAvailableTime = updateAvailableTime;
    }

    private Date dataPublishedTime;

    @Override
    public Date getDataPublishedDateTime() {
        return dataPublishedTime == null ? new Date(0) : dataPublishedTime;
    }

    @Override
    public void setDataPublishedDateTime(Date dataPublishedTime) {
        this.dataPublishedTime = dataPublishedTime;
    }

    @Override
    public DataFileConfiguration getConfiguration() {
        return configuration;
    }

    @Override
    public void setConfiguration(DataFileConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public boolean getIsRegistered() {
        return this.dataUpdateService != null;
    }

    @Override
    public String getFormattedUrl() {
        if (configuration.getUrlFormatter() == null) {
            return configuration.getDataUpdateUrl();
        }
        else {
            return configuration.getUrlFormatter().getFormattedDataUpdateUrl(this);
        }
    }

    @Override
    public void setDataUpdateService(DataUpdateService dataUpdateService) {
        this.dataUpdateService = dataUpdateService;
    }

    private long lastUpdateFileCreateTime;

    /**
     * The modified time of the file last applied, so one change is applied
     * once.
     *
     * @return the time in milliseconds since the epoch
     */
    public long getLastUpdateFileCreateTime() {
        return lastUpdateFileCreateTime;
    }

    /**
     * Set the modified time of the file last applied.
     *
     * @param createTime the time in milliseconds since the epoch
     */
    public void setLastUpdateFileCreateTime(long createTime) {
        lastUpdateFileCreateTime = createTime;
    }

    private final Object syncLock = new Object();

    /**
     * The lock held while a changed file is applied.
     *
     * @return the lock
     */
    public Object getUpdateSyncLock() {
        return syncLock;
    }

    private ScheduledFuture<?> future;

    /**
     * The scheduled check for a new data file.
     *
     * @return the scheduled task, or null if none
     */
    public ScheduledFuture<?> getFuture() {
        return future;
    }

    /**
     * Set the scheduled check for a new data file.
     *
     * @param future the scheduled task
     */
    public void setFuture(ScheduledFuture<?> future) {
        this.future = future;
    }

    private ScheduledFuture<?> pollFuture;

    /**
     * The scheduled task that polls the file for changes.
     *
     * @return the scheduled task, or null if none
     */
    public ScheduledFuture<?> getPollFuture() {
        return pollFuture;
    }

    /**
     * Set the scheduled task that polls the file for changes.
     *
     * @param future the scheduled task
     */
    public void setPollFuture(ScheduledFuture<?> future) {
        this.pollFuture = future;
    }

    private boolean disposedValue = false;

    @Override
    public void close() throws IOException {
        if (!disposedValue)
        {
            if (dataUpdateService != null)
            {
                dataUpdateService.unregisterDataFile(this);
                dataUpdateService = null;
            }
            if (pollFuture != null)
            {
                pollFuture.cancel(true);
            }
            if (future != null)
            {
                future.cancel(true);
            }

            disposedValue = true;
        }
    }
}
