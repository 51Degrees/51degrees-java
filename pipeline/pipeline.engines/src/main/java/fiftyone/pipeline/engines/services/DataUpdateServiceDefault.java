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

import fiftyone.common.wrappers.data.BinaryReader;
import fiftyone.common.wrappers.io.FileWrapper;
import fiftyone.common.wrappers.io.FileWrapperFactory;
import fiftyone.common.wrappers.io.FileWrapperFactoryDefault;
import fiftyone.common.wrappers.io.FileWrapperMemory;
import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectEngineDataFile;
import fiftyone.pipeline.engines.data.AspectEngineDataFileDefault;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.DataUpdateUrlFormatter;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import fiftyone.pipeline.engines.services.update.FutureFactory;
import fiftyone.pipeline.engines.services.update.FutureFactoryDefault;
import fiftyone.pipeline.util.Check;
import fiftyone.pipeline.util.LicenseKeyMask;
import jakarta.xml.bind.DatatypeConverter;
import org.apache.commons.lang3.ObjectUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

import static fiftyone.pipeline.engines.services.DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED;
import static fiftyone.pipeline.engines.services.DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_SUCCESS;
import static java.util.UUID.randomUUID;
import static org.apache.commons.lang3.BooleanUtils.isFalse;

/**
 * Default singleton implementation of the {@link DataUpdateService}.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/data-updates.md">Specification</a>
 */
public class DataUpdateServiceDefault implements DataUpdateService {

    /**
     * The log message of a failed check for a data update, with the error
     * that says why attached.
     */
    private static final String CHECK_FAILED =
        "Error during check for data update";

    /**
     * The query parameter of a data update URL that holds the license keys,
     * as the 51Degrees URL formatter writes it.
     */
    private static final String LICENSE_KEYS_PARAMETER = "LicenseKeys";

    /**
     * The query parameter of a data update URL that names the product.
     */
    private static final String PRODUCT_PARAMETER = "Product";

    /**
     * The status of a response that lists one URI for each product the
     * license key holds.
     */
    private static final int HTTP_MULTIPLE_CHOICES = 300;

    /**
     * The field of that response's JSON body that holds the URIs.
     */
    private static final String AVAILABLE_URIS = "AvailableUris";

    /**
     * The most that is read of the body of that response.
     */
    private static final int MAX_CHOICES_BODY_BYTES = 64 * 1024;

    /**
     * The most redirects that one check follows.
     */
    private static final int MAX_REDIRECTS = 20;

    /**
     * How long a watched data file is tried before the update gives up with
     * {@link AutoUpdateStatus#AUTO_UPDATE_TIMEOUT}, as a copy over it may
     * still be in progress.
     */
    static final long WATCHED_FILE_OPEN_TIMEOUT_MILLIS =
            TimeUnit.MINUTES.toMillis(10);

    /**
     * The pause between tries to open a watched data file.
     */
    static final long WATCHED_FILE_OPEN_PAUSE_MILLIS = 500;

    /**
     * The wait for a watched data file, which tests shorten.
     */
    long watchedFileOpenTimeoutMillis = WATCHED_FILE_OPEN_TIMEOUT_MILLIS;

    /**
     * How many times a refresh from a new data file is tried, and the
     * reading of its header before that.
     */
    static final int REFRESH_TRIES = 10;

    /**
     * The pause between those tries, which tests shorten.
     */
    long refreshPauseMillis = 200;

    final List<AspectEngineDataFile> configurations = new ArrayList<>();
    /**
     * The watch service of each watched data file, held under the
     * configuration lock. A watch service runs a thread of its own, so it is
     * closed when its data file is unregistered.
     */
    private final Map<AspectEngineDataFile, WatchService> watchServices =
            new IdentityHashMap<>();
    private final Logger logger;

    /**
     * Logs each failure at Error, for a check nobody asked for errors from.
     */
    private final Failures logFailures = new Failures() {
        @Override
        public void add(String message, Throwable error) {
            logger.error(message, error);
        }
    };
    private final boolean closeFutureFactory;
    private final List<OnUpdateComplete> onUpdateCompleteList = new ArrayList<>();
    private final Object configLock = new Object();
    /**
     * Held for every read and write this service makes of a data file's
     * future, so a check cannot read or clear its future before
     * {@link #registerDataFile} has stored it. Only the future is scheduled,
     * cancelled and stored while holding it, so it is never held while
     * waiting for the configuration lock or a data file's update lock.
     */
    private final Object futureLock = new Object();
    /**
     * HTTP client used to download new data files.
     */
    private final HttpClient httpClient;
    /**
     * Random number generator used to vary the scheduled times.
     */
    private final Random random = new Random(new Date().getTime());
    /**
     * Data file factory used to access data files.
     */
    private final FileWrapperFactory fileWrapperFactory;
    private final FutureFactory futureFactory;

    /**
     * Constructor with default for everything
     */
    public DataUpdateServiceDefault() {
        this(null, null, null, null);
    }

    /**
     * Construct a new instance of {@link DataUpdateService}.
     *
     * @param logger     the logger to use for logging
     * @param httpClient the HTTP client used to download new data files
     */
    public DataUpdateServiceDefault(
            Logger logger,
            HttpClient httpClient) {
        this(logger, httpClient, null, null);
    }

    /**
     * Construct a new instance of {@link DataUpdateService}.
     *
     * @param logger             the logger to use for logging
     * @param httpClient         the HTTP client used to download new data files
     * @param fileWrapperFactory the factory to create the file wrappers used to
     *                           access files
     * @param futureFactory      the future factory used to create update threads.
     *                           NOTE: This factory will be closed when the Data Update Service gets
     *                           closed so it is recommended to not share this factory, as
     *                           scheduled tasks from other objects might be shutdown unexpectedly.
     */
    public DataUpdateServiceDefault(
            Logger logger,
            HttpClient httpClient,
            FileWrapperFactory fileWrapperFactory,
            FutureFactory futureFactory) {
        if (Objects.nonNull(logger)) {
            this.logger = logger;
        } else {
            this.logger = LoggerFactory.getLogger(this.getClass());
        }
        if (fileWrapperFactory != null) {
            this.fileWrapperFactory = fileWrapperFactory;
        } else {
            this.fileWrapperFactory = new FileWrapperFactoryDefault();
        }
        if (httpClient != null) {
            this.httpClient = httpClient;
        } else {
            this.httpClient = new HttpClientDefault();
        }
        if (futureFactory != null) {
            closeFutureFactory = false;
            this.futureFactory = futureFactory;
        } else {
            closeFutureFactory = true;
            this.futureFactory = new FutureFactoryDefault();
        }
    }

    @Override
    public void onUpdateComplete(OnUpdateComplete onUpdateComplete) {
        onUpdateCompleteList.add(onUpdateComplete);
    }

    @Override
    public AutoUpdateStatus checkForUpdate(OnPremiseAspectEngine<? extends AspectData, ?
            extends AspectPropertyMetaData> engine) {
        return checkForUpdate(engine.getDataFileMetaData(), true);
    }

    @Override
    public AutoUpdateStatus checkForUpdate(OnPremiseAspectEngine<? extends AspectData, ?
            extends AspectPropertyMetaData> engine, String identifier) {
        return checkForUpdate(engine.getDataFileMetaData(identifier), true);
    }

    @Override
    public AutoUpdateStatus checkForUpdate(
            OnPremiseAspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine,
            String identifier,
            Consumer<? super Exception> onError) {
        if (onError == null) {
            throw new IllegalArgumentException("onError");
        }
        AspectEngineDataFile dataFile = identifier == null ?
                engine.getDataFileMetaData() :
                engine.getDataFileMetaData(identifier);
        // Kept until the check has ended, so that nothing onError throws can be
        // taken for a failure of the check itself.
        List<Exception> failures = new ArrayList<>();
        AutoUpdateStatus result = checkForUpdate(dataFile, true, failures);
        failures.forEach(onError);
        return result;
    }

    /**
     * Run a check whose failures are kept for its caller and are not logged.
     *
     * @param failures given each failure. They are the suppressed ones of
     *                 what the check throws, if it throws
     */
    private AutoUpdateStatus checkForUpdate(
            Object state,
            boolean manualUpdate,
            List<Exception> failures) {
        try {
            return checkForUpdate(state, manualUpdate, (message, error) ->
                    failures.add(CHECK_FAILED.equals(message) &&
                            error instanceof Exception ?
                            (Exception) error :
                            new IOException(message, error)));
        } catch (RuntimeException | Error ex) {
            failures.forEach(ex::addSuppressed);
            throw ex;
        }
    }

    /**
     * Where the failures of a check go, being the log or the caller of a
     * programmatic check.
     */
    private interface Failures {

        /**
         * @param message what the log entry reads
         * @param error   the error to attach to it
         */
        void add(String message, Throwable error);
    }

    /**
     * Wrap a task that runs in the background so that an error the task's
     * own handling does not catch is logged and kept inside the task.
     * Nothing else would see it: the executor keeps it in a future that
     * nobody reads, and a repeating task that fails never runs again. See
     * <a href="https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/features/exception-handling.md#L83">exception-handling.md line 83</a>:
     * "When errors do occur, they will be logged and MUST NOT cause the
     * process to crash."
     * <p>
     * The update check and the applying of a watched file log and report
     * their own failures, so those do not reach here. What does is an error
     * from the rest of a task: the file system watch's reading and resetting
     * of its watch key and its search for the data file, and an error
     * raised while a failed update check is being handled. An error of the
     * virtual machine itself, such as running out of memory, is logged and
     * then thrown on.
     * @param what what the task does, for the log
     * @param task the task
     * @return the wrapped task
     */
    private Runnable logErrors(final String what, final Runnable task) {
        return new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } catch (Throwable t) {
                    logger.error("Unexpected error in the background " +
                        what + ".", t);
                    if (t instanceof VirtualMachineError) {
                        throw (VirtualMachineError) t;
                    }
                }
            }
        };
    }

    /**
     * Private method that performs the following actions:
     * 1. Checks for an update to the data file on disk. A programmatic check
     *    does that only where there is no update URL.
     * 2. Checks for an update using the update URL, if there is one.
     * 3. Refresh engine with new data if available.
     * 4. Schedule the next update check if needed.
     * 5. Report the check to the update callbacks, a check that failed with
     *    an error as {@link AutoUpdateStatus#AUTO_UPDATE_UNKNOWN_ERROR}. The
     *    error then passes to the caller unlogged, as does one a callback
     *    raises.
     *
     * @param state        the data file meta data
     * @param manualUpdate true if the checkForUpdate was manually called, false
     *                     if it was called as the result of an automated update
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated
     */
    private AutoUpdateStatus checkForUpdate(Object state, boolean manualUpdate) {
        return checkForUpdate(state, manualUpdate, logFailures);
    }

    private AutoUpdateStatus checkForUpdate(
            Object state,
            boolean manualUpdate,
            Failures failures) {
        if (state == null && manualUpdate) {
            // The engine has no such data file, so there is nothing to
            // check and nothing to report.
            return AutoUpdateStatus.AUTO_UPDATE_NO_CONFIGURATION;
        }
        AspectEngineDataFile dataFile =
                state instanceof AspectEngineDataFileDefault ?
                        (AspectEngineDataFileDefault) state :
                        null;
        AutoUpdateStatus result;
        try {
            result = runCheck(state, manualUpdate, failures);
        } catch (RuntimeException | Error ex) {
            report(state, AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR, dataFile);
            throw ex;
        }
        report(state, result, dataFile);
        return result;
    }

    /**
     * Run a check started by update polling. A failure of the check is
     * logged, reported as {@link AutoUpdateStatus#AUTO_UPDATE_UNKNOWN_ERROR},
     * and the next check is scheduled, so a later data file is still
     * applied. A failure in an update callback is logged. The timer's task
     * would otherwise lose either one.
     *
     * @param dataFile the data file to check
     */
    private void checkForUpdateOnTimer(AspectEngineDataFileDefault dataFile) {
        AutoUpdateStatus result;
        try {
            result = runCheck(dataFile, false, logFailures);
        } catch (RuntimeException | Error ex) {
            logUnhandledError(dataFile, ex);
            result = AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
            scheduleNextCheck(dataFile);
        }
        reportOnTimer(dataFile, result, dataFile);
    }

    /**
     * The steps of {@link #checkForUpdate(Object, boolean)}, without the
     * report to the update callbacks.
     *
     * @param state        the data file meta data
     * @param manualUpdate true if the check was called programmatically
     * @param failures     where a failure goes
     * @return the status of the check
     */
    private AutoUpdateStatus runCheck(
            Object state,
            boolean manualUpdate,
            Failures failures) {

        AutoUpdateStatus result = AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS;
        final AspectEngineDataFileDefault dataFile =
                state instanceof AspectEngineDataFileDefault ?
                        (AspectEngineDataFileDefault) state :
                        null;
        boolean newDataAvailable = false;
        if (dataFile != null) {
            logger.info("Checking for update");
            logger.debug("CheckForUpdate {}", dataFile.getDataFilePath());
            boolean hasUrl = dataFile.hasDataUpdateUrl();
            // A programmatic update looks at the data file only where there is
            // no data update URL to ask. The timer looks at it first, where
            // no file system watcher exists to notice a new file. Before an
            // engine exists, as at the update on start-up, no data is loaded,
            // so the check goes on to the data update URL.
            if (dataFile.getEngine() != null &&
                    dataFile.getDataFilePath() != null &&
                    dataFile.getDataFilePath().isEmpty() == false) {
                // A data file is loaded when its data is later than the data
                // loaded.
                if (manualUpdate ?
                        hasUrl == false :
                        changedSinceTempFile(dataFile)) {
                    AutoUpdateStatus compared = compareWithLoaded(
                            dataFile, dataFile.getDataFilePath(), false, failures);
                    newDataAvailable = compared ==
                            AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS;
                    if (compared == AUTO_UPDATE_REFRESH_FAILED ||
                            compared == AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR) {
                        // The check has failed, so it ends here.
                        result = compared;
                    }
                }
            }
            if (newDataAvailable == false &&
                    result == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS &&
                    hasUrl) {
                result = checkForUpdateFromUrl(dataFile, failures);
                newDataAvailable =
                        result == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS ||
                                result == AutoUpdateStatus.AUTO_UPDATE_SUCCESS;
            }
            if (newDataAvailable == false &&
                    result == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                // No later file and no update URL to check.
                result = AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED;
            }
            if (newDataAvailable &&
                    result == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                // Data update was available but engine has not
                // yet been refreshed.
                logger.debug("Calling updatedFileAvailable");
                result = updatedFileAvailable(dataFile, failures);
            } else if (result == AUTO_UPDATE_SUCCESS) {
                // The update was applied in memory. Clear the timer, as
                // updatedFileAvailable does, so a new one is registered.
                synchronized (futureLock) {
                    if (dataFile.getFuture() != null) {
                        dataFile.getFuture().cancel(true);
                        dataFile.setFuture(null);
                    }
                }
            } else {
                // No update available.
                // If this was a manual call to update then do nothing.
                // If it was triggered by the timer expiring then modify
                // the timer to check again after the configured interval.
                // This will repeat until the update is acquired.
                if (manualUpdate == false) {
                    logger.debug("Cancelling and resetting update timer");
                    synchronized (futureLock) {
                        if (dataFile.getFuture() != null) {
                            dataFile.getFuture().cancel(true);
                            dataFile.setFuture(futureFactory.schedule(
                                    logErrors("update check", new Runnable() {
                                        @Override
                                        public void run() {
                                            checkForUpdateOnTimer(dataFile);
                                        }
                                    }),
                                    getIntervalMillis(dataFile.getConfiguration())));
                        }
                    }
                }
            }
            if (manualUpdate == false ||
                    ((result == AUTO_UPDATE_SUCCESS ||
                            result == AUTO_UPDATE_REFRESH_FAILED) &&
                            dataFile.getIsRegistered())) {
                // Re-register the engine with the data update service
                // so it knows when next set of data should be available.
                // A manual update of a registered data file does this too,
                // whether or not the refresh worked, as a refresh from the
                // data file clears the timer, so polling resumes after it.
                registerDataFile(dataFile);
            }

        }
        return result;
    }

    /**
     * Whether the timer is to look at the data file, being one that no file
     * system watcher watches and that changed since the temporary file the
     * engine uses.
     */
    private boolean changedSinceTempFile(AspectEngineDataFileDefault dataFile) {
        if (dataFile.getConfiguration().getWatchKey() != null ||
                dataFile.getTempDataFilePath() == null ||
                dataFile.getTempDataFilePath().isEmpty()) {
            return false;
        }
        return fileWrapperFactory.getLastModified(dataFile.getDataFilePath()) >
                fileWrapperFactory.getLastModified(dataFile.getTempDataFilePath());
    }

    /**
     * Called when a data update is available and the file at
     * engine.DataFilePath contains this new data.
     * 1. Dispose of the existing update timer if there is one.
     * 2. Refresh the engine.
     * Where the data file is registered, the caller then registers it again,
     * which sets a new update timer.
     *
     * @param dataFile the data file to update
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_SUCCESS} if the data file was
     * successfully updated
     */
    private AutoUpdateStatus updatedFileAvailable(
            AspectEngineDataFile dataFile,
            Failures failures) {
        AspectEngineDataFileDefault aspectDataFile = (AspectEngineDataFileDefault) dataFile;

        synchronized (futureLock) {
            if (aspectDataFile.getFuture() != null) {
                // Dispose of the old timer object
                aspectDataFile.getFuture().cancel(true);
                aspectDataFile.setFuture(null);
            }
        }

        if (dataFile.getEngine() == null) {
            // Engine not yet set so no need to refresh it.
            // We can consider the update a success.
            logger.debug("No engine to update so we are done");
            return AutoUpdateStatus.AUTO_UPDATE_SUCCESS;
        }

        logger.info("Attempting to refresh Engine '{}' with new data",
                getEngineType(dataFile));
        // Try to update the file multiple times to ensure the file is not locked.
        int tries = 0;
        Exception lastFailure = null;
        while (tries < REFRESH_TRIES) {
            try {
                dataFile.getEngine().refreshData(dataFile.getIdentifier());
                return AUTO_UPDATE_SUCCESS;
            } catch (Exception ex) {
                lastFailure = ex;
                logger.debug("Refresh attempt {} failed", tries + 1, ex);
                try {
                    Thread.sleep(refreshPauseMillis);
                } catch (InterruptedException ignored) {
                }
            }
            tries++;
        }
        addRefreshFailure(failures, dataFile, lastFailure, tries);
        return AUTO_UPDATE_REFRESH_FAILED;
    }

    /**
     * Event handler that is called when the data file is updated. The
     * {@link WatchKey} will raise multiple events in many cases, for example,
     * if a file is copied over an existing file then 3 'changed' events will be
     * raised. The events found at one time are given as one call, and a later
     * event for a file already loaded does nothing.
     *
     * @param sender the {@link AspectEngineDataFile}
     */
    private void dataFileUpdated(Object sender) {
        // Get the associated update configuration
        AspectEngineDataFile dataFile = null;
        for (AspectEngineDataFile current : configurations) {
            if (current.equals(sender)) {
                dataFile = current;
                break;
            }
        }

        AutoUpdateStatus status;
        try {
            status = applyWatchedFile(dataFile);
        } catch (RuntimeException | Error ex) {
            logUnhandledError(dataFile, ex);
            status = AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
        }
        reportOnTimer(sender, status, dataFile);
    }

    /**
     * Apply the data file the file watcher found changed. A file that is
     * loaded, or is not later, is not checked again until its modification
     * time is later. One whose check failed is checked again at its next event.
     *
     * @param dataFile the registered data file, or null if there is none
     * @return the status of the check
     */
    private AutoUpdateStatus applyWatchedFile(AspectEngineDataFile dataFile) {
        AutoUpdateStatus status = AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS;
        if (dataFile != null) {
            AspectEngineDataFileDefault aspectDataFile = (AspectEngineDataFileDefault) dataFile;
            // Get the creation time of the new data file
            long modifiedTime = fileWrapperFactory.getLastModified(dataFile.getDataFilePath());
            // Use a lock with a double check on file creation time to make
            // sure we only run the update once even if multiple events fire
            // for a single file.
            if (aspectDataFile.getLastUpdateFileCreateTime() < modifiedTime) {
                synchronized (aspectDataFile.getUpdateSyncLock()) {
                    if (aspectDataFile.getLastUpdateFileCreateTime() < modifiedTime) {
                        aspectDataFile.setLastUpdateFileCreateTime(modifiedTime);

                        // Make sure we can actually open the file for reading
                        // before notifying the engine, otherwise the copy
                        // may still be in progress.
                        boolean fileLockable = false;
                        boolean interrupted = false;
                        boolean failed = true;
                        long deadline = System.nanoTime() +
                                TimeUnit.MILLISECONDS.toNanos(
                                        watchedFileOpenTimeoutMillis);
                        while (fileLockable == false &&
                                System.nanoTime() - deadline < 0) {
                            try {
                                fileWrapperFactory.build(
                                        aspectDataFile.getDataFilePath())
                                        .checkReadable();
                                fileLockable = true;
                            } catch (IOException ignored) {
                                try {
                                    Thread.sleep(WATCHED_FILE_OPEN_PAUSE_MILLIS);
                                } catch (InterruptedException ex) {
                                    // Interrupted, as unregistering the data
                                    // file does, so stop trying.
                                    Thread.currentThread().interrupt();
                                    interrupted = true;
                                    break;
                                }
                            }
                        }
                        try {
                            if (fileLockable) {
                                status = compareWithLoaded(dataFile,
                                        dataFile.getDataFilePath(), true, logFailures);
                                if (status == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                                    // Complete the update. The refresh cancels
                                    // the polling timer first, so the file is
                                    // registered again to set a new one however
                                    // the refresh ends, an Error included.
                                    try {
                                        status = updatedFileAvailable(
                                                dataFile, logFailures);
                                    } finally {
                                        if (dataFile.getIsRegistered()) {
                                            registerDataFile(dataFile);
                                        }
                                    }
                                }
                            } else if (interrupted == false) {
                                status = AutoUpdateStatus.AUTO_UPDATE_TIMEOUT;
                            }
                            failed = status == AUTO_UPDATE_REFRESH_FAILED ||
                                    status == AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR ||
                                    status == AutoUpdateStatus.AUTO_UPDATE_TIMEOUT;
                        } finally {
                            if (failed) {
                                // An event during a check that failed, such as
                                // the last one of a copy, still has something to
                                // do, whatever modification time the file has.
                                aspectDataFile.setLastUpdateFileCreateTime(0);
                            }
                        }
                        // An interrupted wait leaves the update unfinished,
                        // so the status stays AUTO_UPDATE_IN_PROGRESS.
                    }
                }
            }
        }
        return status;
    }

    @Override
    public AutoUpdateStatus updateFromMemory(AspectEngineDataFile dataFile, byte[] data) {
        AutoUpdateStatus result = AUTO_UPDATE_SUCCESS;
        if (dataFile.getEngine() != null) {
            try {
                // Refresh the engine using the new data.
                logger.info("Attempting to refresh Engine '{}' with new data",
                        getEngineType(dataFile));
                dataFile.getEngine().refreshData(dataFile.getIdentifier(), data);
            } catch (Exception ex) {
                addRefreshFailure(logFailures, dataFile, ex, null);
                result = AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED;
            }
        }

        // The data file holds the data the engine uses. With no engine yet,
        // it is written for the engine to load, or kept in the configuration
        // where there is no data file.
        if (result == AUTO_UPDATE_SUCCESS &&
                (dataFile.getDataFilePath() == null ||
                dataFile.getDataFilePath().isEmpty())) {
            if (dataFile.getEngine() == null) {
                dataFile.getConfiguration().setData(data);
            }
        } else if (result == AUTO_UPDATE_SUCCESS) {
            try {
                fileWrapperFactory.build(dataFile.getDataFilePath()).getWriter()
                        .writeBytes(data);
            } catch (Exception ex) {
                if (dataFile.getEngine() == null) {
                    addCheckFailure(logFailures, "An error occurred when " +
                            "copying a data file to replace the existing " +
                            "one at '" + dataFile.getDataFilePath() + "'.", ex);
                    return AutoUpdateStatus.AUTO_UPDATE_NEW_FILE_CANT_RENAME;
                }
                logger.warn("An error occurred when writing to '" +
                        dataFile.getDataFilePath() + "'. The engine will be " +
                        "updated to use the new data but the file on disk " +
                        "will still contain old data.", ex);
            }
        }

        return result;
    }

    @Override
    public void registerDataFile(final AspectEngineDataFile dataFile) {
        logger.debug("Entering registerDataFile");
        if (dataFile == null) {
            throw new IllegalArgumentException("updateConfig");
        }
        boolean alreadyRegistered = dataFile.getIsRegistered();
        dataFile.setDataUpdateService(this);

        // If the data file is configured to refresh the data
        // file on startup then download an update immediately.
        // We also want to do this synchronously so that execution
        // will block until the engine is ready.
        if (dataFile.getConfiguration().getUpdateOnStartup() && isFalse(alreadyRegistered)) {
            logger.info("Updating on start-up");
            logger.debug("Checking for Update on Startup {}", dataFile.getDataFilePath());
            List<Exception> failures = new ArrayList<>();
            AutoUpdateStatus status = checkForUpdate(dataFile, false, failures);
            Exception failure = failures.isEmpty() ?
                    null : failures.get(failures.size() - 1);
            if (ObjectUtils.notEqual(status, AUTO_UPDATE_SUCCESS)) {
                if (Check.notFileExists(dataFile.getDataFilePath())) {
                    // There is no data to start with, so the failure goes to
                    // the caller and is not logged.
                    throw new IllegalStateException("Update on start up failed and there is no " +
                            "existing data file. Status was " + status, failure);
                }
                if (status != AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED) {
                    IOException unopened =
                            openFailure(dataFile.getDataFilePath());
                    if (unopened == null) {
                        logger.warn("Update on startup failed for " +
                                dataFile.getIdentifier() + " with status " + status +
                                ". The engine uses its local data", failure);
                    } else {
                        // Loading the file gives the caller its own error.
                        logger.debug("'{}' cannot be opened",
                                dataFile.getDataFilePath(), unopened);
                    }
                }
            }
        } else {
            final AspectEngineDataFileDefault aspectDataFile =
                    (AspectEngineDataFileDefault) dataFile;

            // Only create an automatic update timer if auto updates are
            // enabled for this engine and there is not already an associated
            // timer. The lock is held from scheduling to storing, because
            // the check can start as soon as it is scheduled and must find
            // its own future.
            synchronized (futureLock) {
                if (aspectDataFile.getAutomaticUpdatesEnabled() &&
                        aspectDataFile.getFuture() == null) {
                    long delayMillis =
                            getIntervalMillis(aspectDataFile.getConfiguration());
                    if (aspectDataFile.getUpdateAvailableTime() != null) {
                        if (aspectDataFile.getUpdateAvailableTime().getTime()
                                > System.currentTimeMillis()) {
                            delayMillis = applyIntervalRandomisationMillis(
                                    aspectDataFile.getUpdateAvailableTime().getTime()
                                            - System.currentTimeMillis(),
                                    aspectDataFile.getConfiguration());
                        }
                    }
                    // Create a timer that will go off when the engine expects
                    // updated data to be available.
                    logger.debug("Scheduling update check with delay {} millis",
                            delayMillis);
                    try {
                        ScheduledFuture<?> future = futureFactory.schedule(
                                logErrors("update check", new Runnable() {
                                    @Override
                                    public void run() {
                                        logger.debug("running checkForUpdate {}",
                                                aspectDataFile.getDataFilePath());
                                        checkForUpdateOnTimer(aspectDataFile);
                                        logger.debug("Returning from checkForUpdate");
                                    }
                                }),
                                delayMillis);
                        logger.debug("Update check scheduled for {} millis",
                                future.getDelay(TimeUnit.MILLISECONDS));
                        aspectDataFile.setFuture(future);
                    } catch (Throwable t) {
                        logger.error("Exception when scheduling update check", t);
                    }
                }
            }

            // If file system watcher is enabled then set it up. The watcher
            // runs on its own setting. Watching a file downloads nothing, so
            // it needs neither automatic updates nor a license key.
            if (aspectDataFile.getConfiguration().getFileSystemWatcherEnabled() &&
                    aspectDataFile.getConfiguration().getWatchKey() == null &&
                    aspectDataFile.getDataFilePath() != null &&
                    aspectDataFile.getDataFilePath().isEmpty() == false) {
                logger.info("Creating file system watcher");
                logger.debug("Initialising watch service");
                final Path aspectDataFilePath =
                        Paths.get(aspectDataFile.getDataFilePath()).toAbsolutePath();

                try {
                    if (Check.notFileExists(aspectDataFilePath.getParent().toString())) {
                        logger.error("Parent directory {} for {} does not exist",
                                aspectDataFilePath.getParent(), aspectDataFile.getDataFilePath());
                        throw new IllegalStateException("Cannot find directory to watch");
                    }
                    logger.debug("Getting a watcher using {}", aspectDataFilePath);
                    WatchService watcher =
                            watchService(aspectDataFile, aspectDataFilePath);
                    logger.debug("Setting a watcher for {}", aspectDataFilePath.getParent());
                    aspectDataFile.getConfiguration().setWatchKey(aspectDataFilePath.getParent().register(
                            watcher,
                            StandardWatchEventKinds.ENTRY_MODIFY));
                } catch (Exception e) {
                    logger.error("File watcher for '{}' could not be initialised. " + e.getMessage(),
                            aspectDataFile.getDataFilePath(), e);
                }
                // The watcher's task polls the watch key, so it is scheduled
                // only when there is one, and replaces any task scheduled
                // before rather than run beside it.
                if (aspectDataFile.getConfiguration().getWatchKey() != null) {
                    try {
                        if (aspectDataFile.getPollFuture() != null) {
                            aspectDataFile.getPollFuture().cancel(false);
                        }
                        long pollingInterval =
                                aspectDataFile.getConfiguration().getPollingIntervalSeconds() * 1000L;
                        logger.debug("Setting poll future {} millis", pollingInterval);
                        aspectDataFile.setPollFuture(futureFactory.scheduleRepeating(
                                logErrors("file system watch", new Runnable() {
                                    @Override
                                    public void run() {
                                        logger.debug("Watcher is running");
                                        // The watch is paused while a downloaded
                                        // file is copied into place. A repeating
                                        // task that fails never runs again, so
                                        // this run does nothing.
                                        WatchKey watchKey =
                                                aspectDataFile.getConfiguration().getWatchKey();
                                        if (watchKey == null) {
                                            return;
                                        }
                                        boolean changed = false;
                                        for (WatchEvent<?> event : watchKey.pollEvents()) {
                                            if (event.kind() == StandardWatchEventKinds.ENTRY_MODIFY) {
                                                if (((Path) event.context()).endsWith(aspectDataFilePath.getFileName())) {
                                                    changed = true;
                                                }
                                            }
                                        }
                                        if (changed) {
                                            // Once for all of the events, as each
                                            // was raised before this check.
                                            dataFileUpdated(aspectDataFile);
                                        }
                                        // make sure to reset the watch key or we are not called again
                                        watchKey.reset();
                                    }
                                }),
                                pollingInterval));
                        logger.debug("Poll check scheduled for {} mins",
                                aspectDataFile.getPollFuture().getDelay(TimeUnit.MINUTES));
                    } catch (Exception e) {
                        logger.error("Could not schedule watcher for {}.",
                                aspectDataFile.getDataFilePath(), e);
                    }
                }
            }

            synchronized (configLock) {
                // Add the configuration to the list of configurations.
                if (configurations.contains(aspectDataFile) == false) {
                    configurations.add(aspectDataFile);
                }
            }
        }
        logger.debug("Returning from registerDataFile");
    }

    @Override
    public void unregisterDataFile(AspectEngineDataFile dataFile) {
        synchronized (configLock) {
            for (Iterator<AspectEngineDataFile> iterator = configurations.iterator();
                 iterator.hasNext(); ) {
                AspectEngineDataFile config = iterator.next();
                if (config == dataFile) {
                    iterator.remove();
                }
                AspectEngineDataFileDefault aspectDataFile =
                        (AspectEngineDataFileDefault) dataFile;
                // The watcher's task is stopped even while the watch is
                // paused for a download.
                if (aspectDataFile.getPollFuture() != null) {
                    aspectDataFile.getPollFuture().cancel(true);
                    aspectDataFile.setPollFuture(null);
                }
                if (aspectDataFile.getConfiguration().getWatchKey() != null) {
                    aspectDataFile.getConfiguration().getWatchKey().cancel();
                    aspectDataFile.getConfiguration().setWatchKey(null);
                }
                synchronized (futureLock) {
                    if (aspectDataFile.getFuture() != null) {
                        aspectDataFile.getFuture().cancel(true);
                        aspectDataFile.setFuture(null);
                    }
                }
            }
            closeWatchService(dataFile);
        }
        if (dataFile != null) {
            dataFile.setDataUpdateService(null);
        }
    }

    /**
     * Get the data file's watch service, creating it the first time. The
     * data file keeps the one watch service until it is unregistered, so the
     * watch resumes on it after a download.
     *
     * @param dataFile the data file to watch
     * @param path the absolute path of the data file
     * @return the data file's watch service
     * @throws IOException if a watch service cannot be created
     */
    private WatchService watchService(
            AspectEngineDataFile dataFile,
            Path path) throws IOException {
        synchronized (configLock) {
            WatchService watcher = watchServices.get(dataFile);
            if (watcher == null) {
                watcher = path.getFileSystem().newWatchService();
                watchServices.put(dataFile, watcher);
            }
            return watcher;
        }
    }

    /**
     * Close the data file's watch service, if it has one, which ends the
     * watch service's thread.
     *
     * @param dataFile the data file no longer watched
     */
    private void closeWatchService(AspectEngineDataFile dataFile) {
        WatchService watcher;
        synchronized (configLock) {
            watcher = watchServices.remove(dataFile);
        }
        if (watcher != null) {
            try {
                watcher.close();
            } catch (IOException e) {
                logger.warn("Could not close the file watcher for '{}'",
                        dataFile.getDataFilePath(), e);
            }
        }
    }

    /**
     * Get the polling interval for a data file plus a random number of
     * seconds, no greater than the configured maximum randomisation.
     *
     * @param config to get the interval for
     * @return the interval in milliseconds.
     */
    private long getIntervalMillis(DataFileConfiguration config) {
        long intervalMillis = 0;
        if (config.getPollingIntervalSeconds() > 0) {
            intervalMillis = config.getPollingIntervalSeconds() * 1000L;
        }
        return applyIntervalRandomisationMillis(intervalMillis, config);
    }

    /**
     * Add a random number of whole seconds, up to the maximum in the
     * configuration, to the specified interval.
     *
     * @param intervalMillis the interval in milliseconds to add to
     * @param config         the {@link DataFileConfiguration} object that
     *                       specifies the maximum number of seconds to add
     * @return the new interval in milliseconds
     */
    private long applyIntervalRandomisationMillis(
            long intervalMillis,
            DataFileConfiguration config) {
        long randomSeconds = 0;
        if (config.getMaxRandomisationSeconds() > 0) {
            randomSeconds = random.nextInt(config.getMaxRandomisationSeconds());
        }
        return intervalMillis + randomSeconds * 1000;
    }

    /**
     * The license keys to mask in messages that name the data update URL,
     * being the data update license keys and any key in the URL's
     * LicenseKeys parameter, such as one typed straight into the data
     * update URL.
     * @param dataFile the data file being updated
     * @param url the formatted data update URL
     * @return the keys to mask
     */
    private static List<String> licenseKeysToMask(
            AspectEngineDataFile dataFile,
            String url) {
        List<String> configured =
                dataFile.getConfiguration().getDataUpdateLicenseKeys();
        List<String> keys = new ArrayList<>();
        if (configured != null) {
            for (String key : configured) {
                if (key != null) {
                    keys.addAll(Arrays.asList(key.split("\\|")));
                }
            }
        }
        return withKeysOf(url, keys);
    }

    /**
     * The keys given, with any in the URL's LicenseKeys parameter, as
     * written and decoded.
     * @param url the URL
     * @param given the keys to start with
     * @return the keys in a new list
     */
    private static List<String> withKeysOf(String url, List<String> given) {
        List<String> keys = new ArrayList<>(given);
        int query = url == null ? -1 : url.indexOf('?');
        if (query < 0) {
            return keys;
        }
        for (String parameter : url.substring(query + 1).split("&")) {
            int equals = parameter.indexOf('=');
            if (equals > 0 && parameter.substring(0, equals)
                    .equalsIgnoreCase(LICENSE_KEYS_PARAMETER)) {
                String value = parameter.substring(equals + 1);
                keys.addAll(Arrays.asList(value.split("(?i)\\||%7C")));
                try {
                    value = URLDecoder.decode(value, "UTF-8");
                } catch (UnsupportedEncodingException |
                         IllegalArgumentException e) {
                    // Masked as it is written.
                }
                keys.addAll(Arrays.asList(value.split("\\|")));
            }
        }
        return keys;
    }

    /**
     * Get the most recent data file available from the configured update URL.
     * If the data currently used by the engine is the newest available then
     * nothing will be downloaded.
     *
     * @param dataFile  the data file to use
     * @param tempFile  the temp file to write the data to
     * @return the {@link AutoUpdateStatus} value indicating the result
     */
    private AutoUpdateStatus downloadFile(
            AspectEngineDataFile dataFile,
            FileWrapper tempFile,
            Failures failures) {

        // A product is configured when the data update URL names one.
        String url = dataFile.getFormattedUrl();
        return downloadFile(dataFile, tempFile, url,
                url == null ? null : productOf(url), true,
                licenseKeysToMask(dataFile, url), MAX_REDIRECTS, true,
                failures);
    }

    /**
     * Request the URL and download the data file it answers with.
     *
     * @param dataFile       the data file to use
     * @param tempFile       the temp file to write the data to
     * @param url            the URL to request
     * @param product        the product that is configured or has been
     *                       chosen, or null to choose the one the data file
     *                       needs when the response lists one URI for each
     *                       product the license key holds
     * @param chooseProduct  true to ask again for the product the data
     *                       file needs
     * @param setKeys        the license keys configured and those in the
     *                       data update URL
     * @param redirects      the number of redirects that may still be
     *                       followed to the location a response names
     * @param firstRequest   true for a request to the data update URL or
     *                       one that names the product chosen, false for a
     *                       request to the location of a redirect
     * @return the {@link AutoUpdateStatus} value indicating the result
     */
    private AutoUpdateStatus downloadFile(
            AspectEngineDataFile dataFile,
            FileWrapper tempFile,
            String url,
            String product,
            boolean chooseProduct,
            List<String> setKeys,
            int redirects,
            boolean firstRequest,
            Failures failures) {

        String engineType = getEngineType(dataFile);
        // The URL carries the license keys, so every message names it with
        // each key masked.
        List<String> licenseKeys = withKeysOf(url, setKeys);
        String loggedUrl = LicenseKeyMask.maskIn(url, licenseKeys);
        logger.debug("downloadFile from {}", loggedUrl);

        try {
            if (firstRequest) {
                logger.info("Checking for update from '{}' for Engine '{}'",
                        loggedUrl, engineType);
            }
            HttpURLConnection connection = httpClient.connect(new URI(url.trim()).toURL());
            if (connection == null) {
                addCheckFailure(failures, "No response from data update service at '" +
                        loggedUrl + "' for engine '" + engineType + "'", null);
                return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
            }
            try {
                // Set last-modified header to ensure that a file will only
                // be downloaded if it is newer than the data we already have.
                long ifModifiedSince = 0;
                if (dataFile.getConfiguration().getVerifyModifiedSince() == true) {
                    ifModifiedSince = getIfModifiedSince(dataFile);
                    connection.setIfModifiedSince(ifModifiedSince);
                }

                // The connection follows no redirect by itself, because it
                // would follow the Location header of a 300 response, which
                // names a product without regard to the one the data file
                // needs. A redirect to one location is followed here.
                connection.setInstanceFollowRedirects(false);

                int status = connection.getResponseCode();
                if (isRedirect(status) && redirects > 0) {
                    String location = redirectLocation(connection, url);
                    if (location != null) {
                        logger.debug("Redirected from '{}' to '{}'",
                                loggedUrl, LicenseKeyMask.maskIn(location,
                                        withKeysOf(location, setKeys)));
                        connection.disconnect();
                        return downloadFile(dataFile, tempFile, location,
                                product, chooseProduct, setKeys,
                                redirects - 1, false, failures);
                    }
                }
                switch (status) {
                    case HTTP_MULTIPLE_CHOICES:
                        // A URL that names a product already is not asked
                        // for another one.
                        List<String> offered = new ArrayList<>();
                        if (chooseProduct && productOf(url) == null) {
                            for (String uri : availableUris(connection)) {
                                String name = productOf(uri);
                                if (name != null) {
                                    offered.add(name);
                                }
                            }
                        }
                        if (offered.isEmpty()) {
                            addCheckFailure(failures, "HTTP status code '" + status +
                                    "' from data update service at '" +
                                    loggedUrl + "' for engine '" +
                                    engineType + "'", null);
                            return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
                        }
                        String needed = product == null ?
                                productNeeded(dataFile) : product;
                        for (String name : offered) {
                            if (name.equalsIgnoreCase(needed)) {
                                // Only the product name is taken from the
                                // response. The request is the first one
                                // with the product added.
                                logger.info("Requesting product '{}' from " +
                                        "'{}' for Engine '{}'",
                                        name, loggedUrl, engineType);
                                connection.disconnect();
                                return downloadFile(dataFile, tempFile,
                                        withProduct(url.trim(), name), name,
                                        false, setKeys, redirects, true,
                                        failures);
                            }
                        }
                        addCheckFailure(failures, productNotOffered(
                                needed, offered, loggedUrl, engineType), null);
                        return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
                    case (HttpURLConnection.HTTP_OK):
                        AutoUpdateStatus downloaded;
                        try {
                            downloaded = downloadOkResponse(
                                    connection, dataFile, tempFile, loggedUrl, failures);
                        } catch (Exception e) {
                            // A download cut short is the access error, as
                            // a failure to connect is. An HTTP library's
                            // exception often names the URL it requested.
                            addCheckFailure(failures, accessFailure(loggedUrl, engineType),
                                    LicenseKeyMask.maskIn(e, licenseKeys));
                            return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
                        }
                        if (downloaded == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                            logger.info("Downloaded new data from '{}' for Engine '{}'",
                                    loggedUrl, engineType);
                            // A downloaded file that is not later than the
                            // data loaded, or whose header cannot be read,
                            // does not replace the data file.
                            if (tempFile.getPath() != null) {
                                return compareWithLoaded(
                                        dataFile, tempFile.getPath(), false, failures);
                            }
                        }
                        return downloaded;

                    // Note: needed because TooManyRequests is not available
                    // in some versions of the HttpStatusCode enum.
                    case (429):
                        addCheckFailure(failures, "Too many requests to '" + loggedUrl +
                                "' for engine '" + engineType + "'", null);
                        return AutoUpdateStatus.AUTO_UPDATE_ERR_429_TOO_MANY_ATTEMPTS;
                    case HttpURLConnection.HTTP_NOT_MODIFIED:
                        logger.info("No data newer than {} found at '{}' for Engine '{}'",
                                Instant.ofEpochMilli(ifModifiedSince), loggedUrl,
                                engineType);
                        return AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED;
                    case HttpURLConnection.HTTP_FORBIDDEN:
                        addCheckFailure(failures, "Access denied to data update service " +
                                "at '" + loggedUrl + "' for engine '" +
                                engineType + "'", null);
                        return AutoUpdateStatus.AUTO_UPDATE_ERR_403_FORBIDDEN;
                    default:
                        addCheckFailure(failures, "HTTP status code '" +
                                connection.getResponseCode() + "' from data " +
                                "update service at '" + loggedUrl +
                                "' for engine '" + engineType + "'", null);
                        return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
                }
            } finally {
                connection.disconnect();
            }
        } catch (Exception e) {
            // An HTTP library's exception often names the URL it requested.
            addCheckFailure(failures, accessFailure(loggedUrl, engineType),
                    LicenseKeyMask.maskIn(e, licenseKeys));
            return AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR;
        }
    }

    /**
     * True if the status is a redirect to the one location that the
     * response names in its Location header.
     */
    private static boolean isRedirect(int status) {
        return status == HttpURLConnection.HTTP_MOVED_PERM ||
                status == HttpURLConnection.HTTP_MOVED_TEMP ||
                status == HttpURLConnection.HTTP_SEE_OTHER ||
                status == 307 ||
                status == 308;
    }

    /**
     * The location a redirect names, made absolute against the URL that was
     * requested. It is null if there is none to follow.
     */
    private static String redirectLocation(
            HttpURLConnection connection,
            String url) {
        String location = connection.getHeaderField("Location");
        if (location == null || location.trim().isEmpty()) {
            return null;
        }
        try {
            URI from = new URI(url.trim());
            URI to = from.resolve(location.trim());
            boolean followed = to.getScheme() != null &&
                    (to.getScheme().equalsIgnoreCase(from.getScheme()) ||
                            ("http".equalsIgnoreCase(from.getScheme()) &&
                                    "https".equalsIgnoreCase(to.getScheme())));
            return followed ? to.toString() : null;
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The product the data file needs, as its URL formatter gives it, or
     * as the data file gives it where there is no formatter or the
     * formatter gives none. It is null if neither can say.
     */
    private String productNeeded(AspectEngineDataFile dataFile) {
        DataUpdateUrlFormatter formatter =
                dataFile.getConfiguration().getUrlFormatter();
        try {
            String product = formatter == null ? null :
                    formatter.getDataUpdateProduct(dataFile);
            return product == null || product.isEmpty() ?
                    dataFile.getDataUpdateProduct() : product;
        } catch (RuntimeException e) {
            logger.debug("The product of the data file is not known", e);
            return null;
        }
    }

    /**
     * The URIs listed in the JSON body of a 300 response, one for each
     * product the license key holds, in the order given. The list is empty
     * if the response has no such body.
     */
    private static List<String> availableUris(HttpURLConnection connection) {
        List<String> uris = new ArrayList<>();
        try {
            InputStream body = connection.getInputStream();
            if (body == null) {
                return uris;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = body) {
                byte[] buffer = new byte[4096];
                int n;
                while (bytes.size() < MAX_CHOICES_BODY_BYTES &&
                        (n = in.read(buffer)) != -1) {
                    bytes.write(buffer, 0, n);
                }
            }
            JSONArray array = new JSONObject(new String(
                    bytes.toByteArray(), StandardCharsets.UTF_8))
                    .optJSONArray(AVAILABLE_URIS);
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    String uri = array.optString(i, null);
                    if (uri != null && uri.isEmpty() == false) {
                        uris.add(uri);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // No list of URIs, which the caller reports by the status.
            uris.clear();
        }
        return uris;
    }

    /**
     * The value of the first Product parameter in the query of the URI that
     * has a value, or null if none does.
     */
    private static String productOf(String uri) {
        int query = uri.indexOf('?');
        if (query < 0) {
            return null;
        }
        for (String parameter : uri.substring(query + 1).split("&")) {
            int equals = parameter.indexOf('=');
            if (equals > 0 && parameter.substring(0, equals)
                    .equalsIgnoreCase(PRODUCT_PARAMETER)) {
                String value = parameter.substring(equals + 1);
                try {
                    value = URLDecoder.decode(value, "UTF-8");
                } catch (UnsupportedEncodingException |
                         IllegalArgumentException e) {
                    // Used as it is written.
                }
                if (value.isEmpty() == false) {
                    return value;
                }
            }
        }
        return null;
    }

    /**
     * The URL with the product as the last parameter of its query, in place
     * of any Product parameter with an empty value.
     */
    private static String withProduct(String url, String product) {
        String value = product;
        try {
            value = URLEncoder.encode(product, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            // Used as it is written.
        }
        int query = url.indexOf('?');
        StringBuilder result = new StringBuilder(
                query < 0 ? url : url.substring(0, query)).append('?');
        if (query >= 0) {
            for (String parameter : url.substring(query + 1).split("&")) {
                if (parameter.isEmpty() == false &&
                        parameter.equalsIgnoreCase(
                                PRODUCT_PARAMETER + "=") == false) {
                    result.append(parameter).append('&');
                }
            }
        }
        return result.append(PRODUCT_PARAMETER).append('=').append(value)
                .toString();
    }

    /**
     * The message of the Errors table's row for a 300 response that does
     * not offer the product the data file needs, which is empty when it is
     * not known. It names the products and not their URIs, which carry the
     * license key. The URL is given with each license key already masked.
     */
    private static String productNotOffered(
            String needed,
            List<String> offered,
            String loggedUrl,
            String engineType) {
        return "Product '" + (needed == null ? "" : needed) +
                "' is not offered by data update service at '" + loggedUrl +
                "' for engine '" + engineType + "'. Products offered: '" +
                String.join(",", offered) + "'";
    }

    /**
     * Get the time to send as If-Modified-Since, being the published date of
     * the data the engine has loaded, or zero where that is not known, so the
     * header is not sent. Before there is an engine, as at the update on
     * start-up, it is the published date in the header of the data file on
     * disk, so a restart does not download the same file again.
     */
    private long getIfModifiedSince(AspectEngineDataFile dataFile) {
        Date published = dataFile.getDataPublishedDateTime();
        if (published != null && published.getTime() > 0) {
            return published.getTime();
        }
        if (dataFile.getEngine() == null) {
            published = localPublishedDate(dataFile);
            if (published != null && published.getTime() > 0) {
                return published.getTime();
            }
        }
        return 0;
    }

    /**
     * The published date in the header of the data file on disk, for use
     * before there is an engine. It is null where there is no such file, or
     * its date cannot be read.
     */
    private Date localPublishedDate(AspectEngineDataFile dataFile) {
        String path = dataFile.getDataFilePath();
        if (path == null || path.isEmpty() || new File(path).isFile() == false) {
            return null;
        }
        try {
            return publishedDateFromFile(dataFile, path);
        } catch (RuntimeException ex) {
            logger.debug("The header of '{}' cannot be read", path, ex);
            return null;
        }
    }

    /**
     * The published date in the header of a file, read by the engine, or
     * before there is one by the reader its builder gave the data file. It is
     * null where there is no way to read one.
     */
    private static Date publishedDateFromFile(
            AspectEngineDataFile dataFile,
            String path) {
        if (dataFile.getEngine() != null) {
            return dataFile.getEngine().getPublishedDateFromFile(
                    dataFile.getIdentifier(), path);
        }
        return dataFile instanceof AspectEngineDataFileDefault ?
                ((AspectEngineDataFileDefault) dataFile)
                        .readPublishedDateFromFile(path) :
                null;
    }

    /**
     * Compare the published day in the header of a new data file with that
     * of the data the engine has loaded, or before there is an engine with
     * that of the data file on disk. Only the day counts, taken in the
     * default time zone, in which the engines give the start of the
     * published day. A header that cannot be read is tried again as a
     * refresh is, so a file that is still being written can be completed.
     * <p>
     * There is nothing to compare, so the file is to be loaded, when there is
     * no date for the file, or none for the data to compare it with. A file
     * that cannot be opened is not loaded, as its date is not known.
     *
     * @param dataFile the data file the file is for
     * @param path     the path of the file to read
     * @param watched  true if the file watcher found the file
     * @param failures where a failure goes
     * @return {@link AutoUpdateStatus#AUTO_UPDATE_IN_PROGRESS} if the file is
     * to be loaded, {@link AutoUpdateStatus#AUTO_UPDATE_NOT_NEEDED} if it is
     * not later, {@link AutoUpdateStatus#AUTO_UPDATE_UNKNOWN_ERROR} if its
     * header cannot be read, or if it cannot be opened,
     * {@link AutoUpdateStatus#AUTO_UPDATE_TIMEOUT} for a watched file and
     * {@link AutoUpdateStatus#AUTO_UPDATE_REFRESH_FAILED} for any other
     */
    private AutoUpdateStatus compareWithLoaded(
            AspectEngineDataFile dataFile,
            String path,
            boolean watched,
            Failures failures) {
        if (dataFile.getEngine() == null &&
                Check.notFileExists(dataFile.getDataFilePath()) == false) {
            // A download does not replace a data file that cannot be opened.
            IOException unopened = openFailure(dataFile.getDataFilePath());
            if (unopened != null) {
                addRefreshFailure(failures, dataFile, unopened, 1);
                return AUTO_UPDATE_REFRESH_FAILED;
            }
        }
        Date published = null;
        RuntimeException unreadable = null;
        int tries = 0;
        do {
            if (tries > 0) {
                try {
                    Thread.sleep(refreshPauseMillis);
                } catch (InterruptedException ex) {
                    // Interrupted, as unregistering the data file does, so
                    // stop trying.
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            tries++;
            try {
                published = publishedDateFromFile(dataFile, path);
                unreadable = null;
            } catch (RuntimeException ex) {
                unreadable = ex;
                logger.debug("Attempt {} to read the header of '{}' failed",
                        tries, path, ex);
            }
        } while (unreadable != null && tries < REFRESH_TRIES);
        if (unreadable != null) {
            IOException unopened = openFailure(path);
            if (unopened != null) {
                logger.debug("'{}' cannot be opened", path, unopened);
                if (watched) {
                    return AutoUpdateStatus.AUTO_UPDATE_TIMEOUT;
                }
                addRefreshFailure(failures, dataFile, unopened, tries);
                return AUTO_UPDATE_REFRESH_FAILED;
            }
            addCheckFailure(failures, "An error occurred when " +
                    "reading the header of a new data file for engine '" +
                    getEngineType(dataFile) + "' after " + tries + " tries.",
                    unreadable);
            return AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
        }
        Date loaded = dataFile.getEngine() == null ?
                localPublishedDate(dataFile) :
                dataFile.getDataPublishedDateTime();
        if (published != null && loaded != null) {
            ZoneId zone = ZoneId.systemDefault();
            LocalDate publishedDay =
                    published.toInstant().atZone(zone).toLocalDate();
            LocalDate loadedDay =
                    loaded.toInstant().atZone(zone).toLocalDate();
            if (publishedDay.isAfter(loadedDay) == false) {
                logger.info("'{}' was not loaded. It was published on {}, " +
                        "which is not later than the data in use, " +
                        "published on {}. To load it anyway, refresh the " +
                        "engine with it.",
                        path, publishedDay, loadedDay);
                return AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED;
            }
        }
        return AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS;
    }

    /**
     * Why the file cannot be opened, or null where it can.
     */
    private IOException openFailure(String path) {
        try {
            fileWrapperFactory.build(path).checkReadable();
            return null;
        } catch (IOException ex) {
            return ex;
        }
    }

    /**
     * The message of the Errors table's row for a failure to connect to the
     * data update service, or to download all of its response. The URL is
     * given with each license key already masked.
     */
    private static String accessFailure(String loggedUrl, String engineType) {
        return "Error accessing data update service at '" + loggedUrl +
                "' for engine '" + engineType + "'";
    }

    /**
     * Give an Error row of the Errors table as the specification asks. Its log
     * entry is at Error, reading "Error during check for data update", with an error
     * attached that carries the row's message and the cause when there is
     * one. The message and the cause are given with each license key
     * already masked.
     */
    private static void addCheckFailure(
        Failures failures,
        String message,
        Throwable cause) {
        failures.add(CHECK_FAILED, new IOException(message, cause));
    }

    /**
     * Give the Errors table's message for a refresh that failed, with the
     * number of tries for a refresh from the file and without it for one
     * from data held in memory. The exception is the cause of the error
     * that carries the message.
     */
    private void addRefreshFailure(
        Failures failures,
        AspectEngineDataFile dataFile,
        Exception ex,
        Integer tries) {
        addCheckFailure(failures, "An error occurred when applying a data update to " +
                "engine '" + getEngineType(dataFile) + "'" +
                (tries == null ? "." : " after " + tries + " tries."), ex);
    }

    /**
     * Log the Errors table's message for an error in a check started by
     * update polling or the file watcher that no other row covers, or one
     * raised by an update callback, with the error attached. A Java Error,
     * such as one from the native code during a refresh, is a failure of
     * the check like any other.
     */
    private void logUnhandledError(
        AspectEngineDataFile dataFile,
        Throwable ex) {
        addUnhandledError(logFailures, dataFile, ex);
    }

    private void addUnhandledError(
        Failures failures,
        AspectEngineDataFile dataFile,
        Throwable ex) {
        failures.add("An unhandled error occurred while checking for " +
                "automatic updates for engine '" +
                (dataFile == null ? "No Engine" : getEngineType(dataFile)) +
                "'", ex);
    }

    /**
     * Report a check to each update callback in turn. An error a callback
     * raises passes to the caller, and the callbacks after it are not
     * called.
     */
    private void report(
        Object sender,
        AutoUpdateStatus status,
        AspectEngineDataFile dataFile) {
        for (OnUpdateComplete onUpdateComplete : onUpdateCompleteList) {
            onUpdateComplete.call(sender,
                    new DataUpdateCompleteArgs(status, dataFile));
        }
    }

    /**
     * Report a check started by update polling or the file watcher, and log
     * an error a callback raises, as the scheduled task would lose it.
     */
    private void reportOnTimer(
        Object sender,
        AutoUpdateStatus status,
        AspectEngineDataFile dataFile) {
        try {
            report(sender, status, dataFile);
        } catch (RuntimeException | Error ex) {
            logUnhandledError(dataFile, ex);
        }
    }

    /**
     * Clear the timer of a registered data file and register it again,
     * which sets a new one, so polling goes on after a failed check. The
     * timer is not interrupted, as the check may be running in it.
     */
    private void scheduleNextCheck(AspectEngineDataFileDefault dataFile) {
        synchronized (futureLock) {
            if (dataFile.getFuture() != null) {
                dataFile.getFuture().cancel(false);
                dataFile.setFuture(null);
            }
        }
        if (dataFile.getIsRegistered()) {
            registerDataFile(dataFile);
        }
    }

    private String getEngineType(AspectEngineDataFile dataFile) {
        if (dataFile.getEngine() != null) {
            return dataFile.getEngine().getClass().getSimpleName();
        }
        // The engine is built after update on start-up has run.
        if (dataFile instanceof AspectEngineDataFileDefault &&
                ((AspectEngineDataFileDefault) dataFile).getEngineTypeName() != null) {
            return ((AspectEngineDataFileDefault) dataFile).getEngineTypeName();
        }
        return "No Engine";
    }

    /**
     * Persist the body of a 200 OK download to {@code tempFile}.
     * <p>
     * The response stream is wrapped via {@link #openResponseStream}
     * before being chained through the MD5 digest and (optionally) a
     * {@link GZIPInputStream}, so the JDK's concatenated-gzip-member
     * decoder behaves correctly on top of {@link HttpURLConnection} on
     * every JDK from 7 upwards. See that method for the gory details.
     * <p>
     * A failure reading the download is thrown, for the caller to report.
     * A whole download that does not decompress is given to {@code failures}
     * as an error no other row covers, once its MD5 hash is checked. A
     * failure writing {@code tempFile} is given to {@code failures} as the
     * specification's write error. With MD5 verification on, a response
     * with no Content-MD5 header is warned about and applied, and one whose
     * hash does not match is the Errors table's integrity row.
     */
    private AutoUpdateStatus downloadOkResponse(
            HttpURLConnection connection,
            AspectEngineDataFile dataFile,
            FileWrapper tempFile,
            String loggedUrl,
            Failures failures) throws IOException {
        logger.debug("HTTP Status is OK");
        boolean verifyMd5 = dataFile.getConfiguration().getVerifyMd5();
        boolean decompress = dataFile.getConfiguration().getDecompressContent();

        ReadFailureRecorder response =
                new ReadFailureRecorder(openResponseStream(connection));
        InputStream src = response;

        MessageDigest md = null;
        if (verifyMd5) {
            try {
                md = MessageDigest.getInstance("MD5");
            } catch (NoSuchAlgorithmException e) {
                failures.add("MD5 Algorithm not found", e);
                return AutoUpdateStatus.AUTO_UPDATE_ERR_MD5_VALIDATION_FAILED;
            }
            src = new DigestInputStream(src, md);
        }

        IOException notDecompressed = null;
        ReadFailureRecorder body = null;
        InputStream unzipped = null;
        try {
            if (decompress) {
                unzipped = new GZIPInputStream(src);
            }
            body = new ReadFailureRecorder(decompress ? unzipped : src);
            writeBodyTo(tempFile, body);
        } catch (IOException e) {
            if (response.readFailed) {
                // The download failed, which the caller reports.
                throw e;
            }
            if (body != null && body.readFailed == false) {
                failures.add("An error occurred when writing to " +
                        tempFile.getPath() + ". Error detail: " + e.getMessage(), e);
                return AutoUpdateStatus.AUTO_UPDATE_ERR_READING_STREAM;
            }
            notDecompressed = e;
            if (verifyMd5) {
                // The hash is of the whole response, so read the rest of it.
                byte[] rest = new byte[8192];
                while (src.read(rest) != -1) {
                    continue;
                }
            }
        } finally {
            closeUnzipped(unzipped);
        }

        if (verifyMd5) {
            String header = connection.getHeaderField("Content-MD5");
            String computed = DatatypeConverter.printHexBinary(md.digest())
                    .toLowerCase(Locale.ROOT);
            if (header == null) {
                logger.warn("No MD5 hash included in data update response " +
                        "for '{}'. Unable to verify data integrity", loggedUrl);
            } else if (header.equalsIgnoreCase(computed) == false) {
                addCheckFailure(failures, "Integrity check failed. MD5 hash in HTTP " +
                        "response '" + header + "' for '" +
                        getEngineType(dataFile) + "'data update does not " +
                        "match calculated hash for the downloaded file '" +
                        computed + "'.", null);
                return AutoUpdateStatus.AUTO_UPDATE_ERR_MD5_VALIDATION_FAILED;
            }
        }
        if (notDecompressed != null) {
            addUnhandledError(failures, dataFile, notDecompressed);
            return AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
        }
        return AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS;
    }

    /**
     * Wrap the HTTP response in a buffered stream whose
     * {@link InputStream#available()} never reports 0 before genuine
     * end-of-stream.
     * <p>
     * The Distributor serves the Enterprise hash and IPI payloads as
     * concatenated gzip members. On JDKs prior to 23,
     * {@code GZIPInputStream.readTrailer()} consults
     * {@code this.in.available()} to decide whether to look for the
     * next member; {@code HttpURLConnection}'s input stream reports 0
     * momentarily between TCP frames at a member boundary, causing
     * {@code GZIPInputStream} to declare end-of-stream and silently
     * drop the rest of the payload. Forcing a positive value here
     * makes the JDK attempt to read the next gzip header; when the
     * stream really is exhausted the underlying {@code read()} returns
     * {@code -1}, {@code readHeader()} throws {@code EOFException},
     * and {@code readTrailer()} catches it and reports end-of-stream
     * cleanly. JDK 23+ removed the gated check entirely, so this
     * wrapper is harmless there.
     */
    private static InputStream openResponseStream(HttpURLConnection connection)
            throws IOException {
        InputStream lying = new FilterInputStream(connection.getInputStream()) {
            @Override
            public int available() throws IOException {
                int a = super.available();
                return a > 0 ? a : 1;
            }
        };
        return new BufferedInputStream(lying);
    }

    /**
     * Records whether a read of the download failed, so that a failure to
     * write the temporary file can be told from a failure to download.
     */
    private static final class ReadFailureRecorder extends FilterInputStream {
        private boolean readFailed;

        ReadFailureRecorder(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (IOException e) {
                readFailed = true;
                throw e;
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                return super.read(b, off, len);
            } catch (IOException e) {
                readFailed = true;
                throw e;
            }
        }
    }

    /** Release what the decompression holds, once the response was read. */
    private void closeUnzipped(InputStream unzipped) {
        if (unzipped != null) {
            try {
                unzipped.close();
            } catch (IOException e) {
                logger.debug("The downloaded stream did not close", e);
            }
        }
    }

    private void writeBodyTo(FileWrapper tempFile, InputStream body) throws IOException {
        if (tempFile.getPath() != null) {
            logger.debug("Copying download stream");
            Files.copy(body, Paths.get(tempFile.getPath()),
                    StandardCopyOption.REPLACE_EXISTING);
            logger.debug("Copied downloaded stream");
            return;
        }
        // Writer-backed destination (in-process test path).
        byte[] buffer = new byte[8192];
        int n;
        while ((n = body.read(buffer)) != -1) {
            tempFile.getWriter().writeBytes(buffer, n);
        }
    }

    @Override
    public void close() {
        if (closeFutureFactory) {
            try {
                futureFactory.close();
            } catch (IOException e) {
                logger.error("Error closing future factory.", e);
            }
        }
    }

    private AutoUpdateStatus checkForUpdateFromUrl(
            AspectEngineDataFile dataFile,
            Failures failures) {
        if (dataFile.getDataFilePath() == null || dataFile.getDataFilePath().isEmpty()) {
            // There is no data file path specified so perform the
            // update entirely in memory.
            try {
                FileWrapper uncompressedData = new FileWrapperMemory();

                AutoUpdateStatus memoryDownloadResult =
                        downloadFile(dataFile, uncompressedData, failures);
                if (memoryDownloadResult != AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                    return memoryDownloadResult;
                }
                try (BinaryReader reader = uncompressedData.getReader()) {
                    if (dataFile.getEngine() != null) {
                        // Tell the engine to refresh itself with
                        // the new data.
                        logger.info("Attempting to refresh Engine '{}' with new data",
                                getEngineType(dataFile));
                        dataFile.getEngine().refreshData(dataFile.getIdentifier(),
                                reader.toByteArray());
                    } else {
                        // No associated engine at the moment so just set
                        // the value of the data array.
                        dataFile.getConfiguration().setData(reader.toByteArray());
                    }
                }
                // The engine, or the configuration, now holds the new data.
                return AUTO_UPDATE_SUCCESS;
            } catch (Exception ex) {
                addRefreshFailure(failures, dataFile, ex, null);
                return AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED;
            }
        }

        if (dataFile.getTempDataDirPath() == null ||
                dataFile.getTempDataDirPath().isEmpty()) {
            addCheckFailure(failures, "The data file '" + dataFile.getIdentifier() +
                    "' is checking for updates but does not have a temporary " +
                    "file path configured.", null);
            return AutoUpdateStatus.AUTO_UPDATE_TEMP_PATH_NOT_SET;
        }
        Path uncompressedTempFile = Paths.get(
                dataFile.getTempDataDirPath(),
                dataFile.getIdentifier() + "-" + randomUUID() + ".tmp");
        FileWrapper uncompressedData = fileWrapperFactory.build(uncompressedTempFile.toString());
        try {
            // Check if there is an update and download it if there is
            AutoUpdateStatus result =
                    downloadFile(dataFile, uncompressedData, failures);

            if (result == AutoUpdateStatus.AUTO_UPDATE_IN_PROGRESS) {
                WatchKey watchKey = dataFile.getConfiguration().getWatchKey();
                // If this engine has a data file watcher then we need to
                // disable it while the update is occurring.
                if (dataFile.getConfiguration().getWatchKey() != null) {
                    watchKey.cancel();
                    dataFile.getConfiguration().setWatchKey(null);
                }

                try {
                    // Move the uncompressed file to the engine's data file location
                    logger.debug("Moving {} to {}",
                            uncompressedTempFile.toFile().getAbsolutePath(),
                            dataFile.getDataFilePath());
                    Files.copy(Paths.get(uncompressedTempFile.toFile().getAbsolutePath()),
                            Paths.get(dataFile.getDataFilePath()),
                            StandardCopyOption.REPLACE_EXISTING);
                    // check the file is readable
                    File f = Paths.get(dataFile.getDataFilePath()).toFile();
                    try (DataInputStream d =
                            new DataInputStream(new BufferedInputStream(new FileInputStream(f)))){
                        logger.debug("Reading file {}", d.read());
                    }
                } catch (Exception ex) {
                    addCheckFailure(failures, "An error occurred when copying a data file to " +
                            "replace the existing one at '" +
                            dataFile.getDataFilePath() + "'.", ex);
                    result = AutoUpdateStatus.AUTO_UPDATE_NEW_FILE_CANT_RENAME;
                }
                // Make sure to enable the file watcher again if needed. The
                // watch resumes on the data file's own watch service, unless
                // the data file was unregistered during the download.
                if (watchKey != null) {
                    final Path filePath =
                            Paths.get(dataFile.getDataFilePath()).toAbsolutePath();
                    synchronized (configLock) {
                        if (configurations.contains(dataFile)) {
                            watchKey = filePath.getParent().register(
                                    watchService(dataFile, filePath),
                                    StandardWatchEventKinds.ENTRY_MODIFY);
                            dataFile.getConfiguration().setWatchKey(watchKey);
                        }
                    }
                }
            }
            return result;
        } catch (Throwable e) {
            addUnhandledError(failures, dataFile, e);
            return AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
        } finally {
            // Make sure the temp files are cleaned up
            try {
                logger.debug("Deleting temp file {}", uncompressedTempFile);
                if (Files.exists(uncompressedTempFile)) {
                    Files.delete(uncompressedTempFile);
                }
            } catch (IOException e) {
                logger.warn("Could not delete temporary download file file");
            }
        }
    }
}
