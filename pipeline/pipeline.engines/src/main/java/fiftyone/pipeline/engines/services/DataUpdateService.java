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

package fiftyone.pipeline.engines.services;

import fiftyone.pipeline.core.services.PipelineService;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectEngineDataFile;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;

import java.io.Closeable;
import java.util.function.Consumer;

/**
 * The data update service keeps {@link AspectEngine}’s data files up to date.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/data-updates.md">Specification</a>
 */
public interface DataUpdateService extends Closeable, PipelineService {

    /**
     * Check for a newer data file now, and update the engine with it if there
     * is one. The data update URL is asked where one is set, whether or not
     * automatic updates are on. The local data file is looked at only where no
     * URL is set, or where the one set is the Distributor's and there is no
     * license key. To load a file that your own code put in place, call the
     * engine's refreshData.
     * The engine does not need to be registered with the service for this
     * method to be used.
     * An error that makes the check fail is logged. To be given it instead, use
     * {@link #checkForUpdate(OnPremiseAspectEngine, String, Consumer)}.
     *
     * @param engine {@link AspectEngine} to try updating
     * @param dataFileIdentifier the identifier of the data file to check for.
     *                           If the engine has only one data file then this
     *                           parameter is ignored
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated, and
     * {@link AutoUpdateStatus#AUTO_UPDATE_NO_CONFIGURATION} if the engine has no
     * such data file
     */
    AutoUpdateStatus checkForUpdate(OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine, String dataFileIdentifier);

    /**
     * Check for a newer data file now, and update the engine with it if there
     * is one. The data update URL is asked where one is set, whether or not
     * automatic updates are on. The local data file is looked at only where no
     * URL is set, or where the one set is the Distributor's and there is no
     * license key. To load a file that your own code put in place, call the
     * engine's refreshData.
     * The engine does not need to be registered with the service for this
     * method to be used.
     * An error that makes the check fail is logged. To be given it instead, use
     * {@link #checkForUpdate(OnPremiseAspectEngine, String, Consumer)}.
     *
     * @param engine {@link AspectEngine} to try updating
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated, and
     * {@link AutoUpdateStatus#AUTO_UPDATE_NO_CONFIGURATION} if the engine has no
     * such data file
     */
    AutoUpdateStatus checkForUpdate(OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine);

    /**
     * As {@link #checkForUpdate(OnPremiseAspectEngine, String)}, with each
     * error that makes the check fail given to the caller. The error is not
     * logged as well. The other two methods log it and return only the
     * status, so prefer this one in new code.
     *
     * @param engine {@link AspectEngine} to try updating
     * @param dataFileIdentifier the identifier of the data file to check for,
     *                           or null for the engine's only data file
     * @param onError called on this thread with an error that made the check
     *                fail, after the check and before the method returns. What
     *                onError throws passes to the caller. If the check itself
     *                throws, onError isn't called, and the errors up to then are
     *                the suppressed ones of what it throws
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated, and
     * {@link AutoUpdateStatus#AUTO_UPDATE_NO_CONFIGURATION} if the engine has no
     * such data file
     * @throws IllegalArgumentException if onError is null
     * @throws UnsupportedOperationException if this service has no such check
     */
    default AutoUpdateStatus checkForUpdate(
            OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine,
            String dataFileIdentifier,
            Consumer<? super Exception> onError) {
        throw new UnsupportedOperationException(
                "This service cannot give the errors of a check");
    }

    /**
     * Update the Engine with the byte array provided. If the Engine is using
     * data on disk, then the file is replaced with the data once the Engine
     * uses it.
     *
     * @param engine {@link AspectEngine} to try updating
     * @param data new data file in memory
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated
     */
    AutoUpdateStatus updateFromMemory(AspectEngineDataFile engine, byte[] data);

    /**
     * Add an event handler fired when a call to
     * {@link #checkForUpdate(OnPremiseAspectEngine)} is completed.
     * @param onUpdateComplete event handler to call
     */
    void onUpdateComplete(OnUpdateComplete onUpdateComplete);

    /**
     * Register an engine to be automatically kept up to data. Tasks will be
     * scheduled for downloading and updating when new data files are expected.
     * A regular task is also run to update an engine if the local data file
     * is newer than the one in use.
     * @param dataFile data file to register
     */
    void registerDataFile(AspectEngineDataFile dataFile);

    /**
     * Un-register a data file which was registered with the
     * {@link #registerDataFile(AspectEngineDataFile)} method.
     * @param dataFile data file to un-register
     */
    void unregisterDataFile(AspectEngineDataFile dataFile);

    /**
     * Status code indicating the result of an update.
     */
    enum AutoUpdateStatus {

        /** Update completed successfully. */
        AUTO_UPDATE_SUCCESS,
        /** HTTPS connection could not be established. */
        AUTO_UPDATE_HTTPS_ERR,
        /** No need to perform update. */
        AUTO_UPDATE_NOT_NEEDED,
        /** Update currently under way. */
        AUTO_UPDATE_IN_PROGRESS,
        /** The data file could not be renamed, as when its path is a folder. */
        AUTO_UPDATE_MASTER_FILE_CANT_RENAME,
        /** The server answered 429, too many requests. */
        AUTO_UPDATE_ERR_429_TOO_MANY_ATTEMPTS,
        /** The server answered 403, so the license key is refused. */
        AUTO_UPDATE_ERR_403_FORBIDDEN,
        /** Used when IO operations with input or output stream failed. */
        AUTO_UPDATE_ERR_READING_STREAM,
        /** The MD5 hash of the downloaded file did not match. */
        AUTO_UPDATE_ERR_MD5_VALIDATION_FAILED,
        /** The new data file can't be renamed to replace the previous one. */
        AUTO_UPDATE_NEW_FILE_CANT_RENAME,
        /** Refreshing the engine with the new data caused an error to occur. */
        AUTO_UPDATE_REFRESH_FAILED,
        /** An operation could not be completed within the expected time. */
        AUTO_UPDATE_TIMEOUT,
        /** The data file checking for updates has no temporary file path. */
        AUTO_UPDATE_TEMP_PATH_NOT_SET,
        /** A check failed with an error that no other status covers. */
        AUTO_UPDATE_UNKNOWN_ERROR,
        /**
         * The engine has no data file with the identifier given, or none at
         * all. It is returned to the caller and not reported to the callbacks.
         */
        AUTO_UPDATE_NO_CONFIGURATION
    }

    /** The result of an update, passed to those told when it completes. */
    class DataUpdateCompleteArgs {
        private AspectEngineDataFile dataFile;
        private AutoUpdateStatus status;

        /**
         * Create a new instance.
         * @param status the result of the update
         * @param dataFile the data file that was updated
         */
        public DataUpdateCompleteArgs(
            AutoUpdateStatus status,
            AspectEngineDataFile dataFile) {
            this.status = status;
            this.dataFile = dataFile;
        }

        /**
         * The result of the update.
         * @return the status
         */
        public AutoUpdateStatus getStatus() {
            return status;
        }

        /**
         * The data file that was updated.
         * @return the data file
         */
        public AspectEngineDataFile getDataFile() {
            return dataFile;
        }
    }

}
