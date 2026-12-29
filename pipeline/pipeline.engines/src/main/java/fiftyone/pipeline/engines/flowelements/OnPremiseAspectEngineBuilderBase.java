/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2026 51 Degrees Mobile Experts Limited, Davidson House,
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

package fiftyone.pipeline.engines.flowelements;

import fiftyone.pipeline.annotations.DefaultValue;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.data.AspectEngineDataFile;
import fiftyone.pipeline.engines.data.AspectEngineDataFileDefault;
import fiftyone.pipeline.engines.services.DataUpdateService;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static org.apache.commons.lang3.BooleanUtils.isFalse;

/**
 * Abstract base class that exposes the common options that all 51Degrees
 * on-premise engine builders should make use of.
 * @param <TBuilder> the specific builder type to use as the return type from
 *                  the fluent builder methods
 * @param <TEngine> the type of the engine that this builder will build
 */
public abstract class OnPremiseAspectEngineBuilderBase<
    TBuilder extends OnPremiseAspectEngineBuilderBase<TBuilder, TEngine>,
    TEngine extends OnPremiseAspectEngine<?, ?>>
    extends AspectEngineBuilderBase<TBuilder, TEngine> {

    private final DataUpdateService dataUpdateService;

    /** The data files configured so far. */
    protected final List<DataFileConfiguration> dataFileConfigs = new ArrayList<>();
    /** The data files created from the configurations. */
    protected final List<AspectEngineDataFile> dataFiles = new ArrayList<>();
    /** Folder for temporary copies of the data file. */
    protected String tempDir = Paths.get(
            System.getProperty("java.io.tmpdir"),"fiftyone.tempfiles").toString();

    /** Used for logging. */
    protected Logger logger = LoggerFactory.getLogger(OnPremiseAspectEngineBuilderBase.class);

    /**
     * Default constructor which uses the {@link ILoggerFactory} implementation
     * returned by {@link LoggerFactory#getILoggerFactory()}.
     */
    public OnPremiseAspectEngineBuilderBase() {
        this(null);
    }

    /**
     * Construct a new instance using the {@link ILoggerFactory} supplied.
     * @param loggerFactory the logger factory to use
     */
    public OnPremiseAspectEngineBuilderBase(ILoggerFactory loggerFactory) {
        this(loggerFactory, null);
    }

    /**
     * Construct a new instance using the {@link ILoggerFactory} and
     * {@link DataUpdateService} supplied.
     * @param loggerFactory the logger factory to use
     * @param dataUpdateService the {@link DataUpdateService} to use when
     *                          automatic updates happen on the data file
     */
    public OnPremiseAspectEngineBuilderBase(
        ILoggerFactory loggerFactory,
        DataUpdateService dataUpdateService) {
        super(loggerFactory);
        this.dataUpdateService = dataUpdateService;

        // create an empty temp directory as a sub-directory of the system temp directory if it
        // does not exist already
        createDefaultTempDir(Paths.get(tempDir));
    }

    /**
     * Create the default folder, or one with the user's name after it where
     * the default can't be read and written, as when another user of the
     * machine made it.
     *
     * @param defaultPath the default folder
     * @throws IllegalStateException if neither folder can be used
     */
    private void createDefaultTempDir(Path defaultPath) {
        try {
            createAndVerifyTempDir(defaultPath);
        } catch (IllegalStateException e) {
            String user = System.getProperty("user.name", "")
                .replaceAll("[^A-Za-z0-9._-]", "_");
            try {
                createAndVerifyTempDir(
                    Paths.get(defaultPath + "-" + user));
            } catch (IllegalStateException second) {
                e.addSuppressed(second);
                throw e;
            }
        }
    }

    /**
     * Create the folder if it does not exist, readable and writable by its
     * owner only, and check it can be read and written.
     *
     * @param pathToCreate the folder
     * @throws IllegalStateException if the path is not a folder or cannot be
     *    read and written
     */
    public final void createAndVerifyTempDir(Path pathToCreate) {
        try {
            File directory = pathToCreate.toFile();
            if (isFalse(directory.exists())) {
                directory = Files.createDirectories(pathToCreate).toFile();
                boolean success;

                try {
                    Set<PosixFilePermission> permissions = EnumSet.of(
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_EXECUTE,
                            PosixFilePermission.GROUP_READ,
                            PosixFilePermission.GROUP_EXECUTE
                    );
                    Files.setPosixFilePermissions(pathToCreate, permissions);
                    success = directory.canRead() && directory.canWrite();
                } catch (UnsupportedOperationException e) {
                    success = directory.setReadable(true, true)
                            && directory.setWritable(true, true);
                }

                logger.debug("Temp dir is {} can write {}", tempDir, directory.canWrite());
                logger.debug("File permission setting reported {}.", success);

            } else {
                if (isFalse(directory.isDirectory())) {
                    throw new IllegalStateException(
                            "Temporary directory path exists and is not a directory: " + pathToCreate);
                }
            }

            tempDir = directory.getAbsolutePath();

            // ensure read/write access - throws an exception if not
            FileSystem fs = Paths.get(directory.getPath()).getFileSystem();
            fs.provider().checkAccess(pathToCreate, AccessMode.WRITE, AccessMode.READ);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot access Temp Directory '" + pathToCreate +
                    "' with correct permissions", e);
        }
    }

    /**
     * Add a data file for this engine to use.
     * @param configuration  the data file configuration to add to this engine
     * @return this engine builder instance
     */
    public TBuilder addDataFile(DataFileConfiguration configuration) {
        dataFileConfigs.add(configuration);
        return self();
    }

    /**
     * Set the temporary path to use when the engine needs to create
     * temporary files. (e.g. when downloading data updates)
     * <p>
     * By default, this is set to System.getProperty(java.io.tmpdir)+"/fiftyone.tempfiles".
     * Where that folder can't be read and written, because another user of the
     * machine made it, the default has a hyphen and the user's name after it.
     * @param dirPath the full path to the temporary directory
     * @return this engine builder instance
     */
    @DefaultValue("System.getProperty(java.io.tmpdir)+\"/fiftyone.tempfiles\"")
    public TBuilder setTempDirPath(String dirPath) {
        tempDir = dirPath;
        return self();
    }

    /**
     * Set the performance profile that the engine should use.
     * @param profile the performance profile for the engine to use
     * @return this engine builder instance
     */
    @DefaultValue("Set by each engine's builder, which gives it on its own " +
        "setPerformanceProfile")
    public abstract TBuilder setPerformanceProfile(Constants.PerformanceProfiles profile);

    @Override
    protected void preCreateEngine() {
        // Register any configured files with the data update service.
        // Any files that have the 'update on startup' flag set
        // will be updated now.
        // Create the auto-update configuration and register it.
        for (DataFileConfiguration dataFileConfig : dataFileConfigs) {
            checkUpdateConfiguration(dataFileConfig);
        }
        for (DataFileConfiguration dataFileConfig : dataFileConfigs) {
            AspectEngineDataFile dataFile = newAspectEngineDataFile();
            dataFile.setIdentifier(dataFileConfig.getIdentifier());
            dataFile.setConfiguration(dataFileConfig);
            dataFile.setTempDataDirPath(tempDir);
            if (dataFile instanceof AspectEngineDataFileDefault) {
                // By convention an engine is named for its builder.
                String builderName = getClass().getSimpleName();
                ((AspectEngineDataFileDefault) dataFile).setEngineTypeName(
                    builderName.endsWith("Builder") ?
                        builderName.substring(
                            0, builderName.length() - "Builder".length()) :
                        builderName);
                ((AspectEngineDataFileDefault) dataFile)
                    .setPublishedDateReader(getPublishedDateReader());
                if (isLicenseKeyRequired(dataFileConfig)) {
                    ((AspectEngineDataFileDefault) dataFile)
                        .setUrlNeedingLicenseKey(
                            dataFileConfig.getDataUpdateUrl());
                }
            }

            if (dataFileConfig.getAutomaticUpdatesEnabled() ||
                dataFileConfig.getUpdateOnStartup() ||
                isWatched(dataFileConfig)) {
                dataUpdateService.registerDataFile(dataFile);
            }
            dataFiles.add(dataFile);
        }
    }

    /**
     * Whether the data file is to be watched for a new file on disk. The
     * file system watcher runs on its own setting and needs neither
     * automatic updates nor a license key, only a data update service to run
     * it and a data file on disk.
     */
    private boolean isWatched(DataFileConfiguration dataFileConfig) {
        return dataUpdateService != null &&
            dataFileConfig.getFileSystemWatcherEnabled() &&
            dataFileConfig.getDataFilePath() != null &&
            dataFileConfig.getDataFilePath().isEmpty() == false;
    }

    /**
     * Check a data file configuration against the data update service and
     * license key it needs. Automatic updates with no data update service
     * are refused. Update on startup alone with no data update service, or
     * either option with no license key where the update URL needs one, is
     * turned off with a warning, so the engine still builds from the data
     * file on disk. Every data file is checked before any is registered.
     */
    private void checkUpdateConfiguration(DataFileConfiguration dataFileConfig) {
        boolean autoUpdate = dataFileConfig.getAutomaticUpdatesEnabled();
        boolean updateOnStartup = dataFileConfig.getUpdateOnStartup();
        if (autoUpdate == false && updateOnStartup == false) {
            return;
        }
        String features = (autoUpdate ? "auto update" : "") +
            (autoUpdate && updateOnStartup ? " and " : "") +
            (updateOnStartup ? "update on startup" : "");
        if (dataUpdateService == null) {
            String message = "The data update service does not exist but " +
                "is needed for " + features + ". " +
                "This can be corrected by passing a DataUpdateService " +
                "instance to the engine builder constructor. " +
                "If building from configuration, this can be corrected " +
                "by adding a DataUpdateService instance to the " +
                "pipeline builder via addService() method.";
            if (autoUpdate) {
                throw new RuntimeException(message);
            }
            updateLogger().warn(message +
                " Update on startup has been turned off.");
            dataFileConfig.setUpdateOnStartup(false);
            return;
        }
        if (isLicenseKeyRequired(dataFileConfig) &&
            hasLicenseKey(dataFileConfig) == false) {
            updateLogger().warn(
                "No license key is set, and the data update URL " +
                    "serves nothing without one, so " + features +
                    " has been turned off. Set a license key with " +
                    "setDataUpdateLicenseKey, or turn off " +
                    (autoUpdate ? "auto update with setAutoUpdate(false)" : "") +
                    (autoUpdate && updateOnStartup ? " and " : "") +
                    (updateOnStartup ?
                        "update on startup with setDataUpdateOnStartup(false)" : "") +
                    " to stop this warning.");
            dataFileConfig.setAutomaticUpdatesEnabled(false);
            dataFileConfig.setUpdateOnStartup(false);
        }
    }

    /**
     * The logger for the data update checks, from the builder's logger
     * factory where it has one.
     */
    private Logger updateLogger() {
        return loggerFactory == null ?
            logger :
            loggerFactory.getLogger(OnPremiseAspectEngineBuilderBase.class.getName());
    }

    /**
     * Whether the data update URL in the configuration serves nothing
     * without a license key. Engines whose update source needs a key
     * override this, and a data update option on with no key set is then
     * turned off with a warning.
     * @param dataFileConfig the data file configuration to check
     * @return true if the update source needs a license key
     */
    protected boolean isLicenseKeyRequired(DataFileConfiguration dataFileConfig) {
        return false;
    }

    /**
     * The function that reads the published date of a data file from its
     * header without loading it, given the path of the file. The update on
     * start-up uses it, as it runs before the engine is created. Engines
     * whose native library can read the header override this.
     * @return the function, or null if the date cannot be read
     */
    protected Function<String, Date> getPublishedDateReader() {
        return null;
    }

    private static boolean hasLicenseKey(DataFileConfiguration dataFileConfig) {
        List<String> keys = dataFileConfig.getDataUpdateLicenseKeys();
        if (keys != null) {
            for (String key : keys) {
                if (key != null && key.isEmpty() == false) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    protected void configureEngine(TEngine engine) throws Exception {
        super.configureEngine(engine);
        // Create the auto-update configuration and register it.
        for (AspectEngineDataFile dataFile : dataFiles) {
            dataFile.setEngine(engine);
            if (engine != null) {
                engine.addDataFile(dataFile);
            }
        }
    }

    /**
     * Create a new empty data file instance to be populated with the details of
     * the data file to be used.
     * @return new {@link AspectEngineDataFile} instance
     */
    protected AspectEngineDataFile newAspectEngineDataFile() {
        return new AspectEngineDataFileDefault();
    }
}