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

package fiftyone.devicedetection.examples.console;

import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.DeviceDetectionPipelineBuilder;
import fiftyone.devicedetection.examples.shared.DataFileHelper;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import fiftyone.devicedetection.hash.engine.onpremise.flowelements.DeviceDetectionHashEngine;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.DataUpdateUrlFormatter;
import fiftyone.pipeline.engines.fiftyone.data.FiftyOneUrlFormatter;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import fiftyone.pipeline.engines.services.DataUpdateService;
import fiftyone.pipeline.engines.services.DataUpdateServiceDefault;
import fiftyone.pipeline.engines.services.OnUpdateComplete;
import fiftyone.pipeline.util.FileFinder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.PrintWriter;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Scanner;

import static fiftyone.common.testhelpers.LogbackHelper.configureLogback;
import static fiftyone.devicedetection.examples.shared.DataFileHelper.getDatafileMetaData;
import static fiftyone.devicedetection.examples.shared.DataFileHelper.ENTERPRISE_HASH_DATA_FILE_NAME;
import static fiftyone.devicedetection.examples.shared.DataFileHelper.LITE_HASH_DATA_FILE_PATH;
import static fiftyone.pipeline.util.FileFinder.getFilePath;

/*!
 * @example console/UpdateDataFile.java
 * This example illustrates various parameters that can be adjusted when using the on-premise
 * device detection engine, and controls when a new data file is sought and when it is loaded by
 * the device detection software.
 * <p>
 * Four main aspects are demonstrated:
 * <ol>
 *     <li>Update on Start-Up</li>
 *     <li>Filesystem Watcher</li>
 *     <li>Daily auto-update</li>
 *     <li>Programmatic update</li>
 * </ol>
 * ## License Key
 * Updating the data file needs a 51Degrees license key for the Enterprise data file. Without
 * one, the example shows the free Lite data file and says where to ask for a key. Contact us for
 * a key at https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java&utm_term=updatedatafile
 * ## Product
 * A license key that holds one product needs nothing more, and the example then names no
 * product. A license key can also hold several products, for example a Device Detection data
 * file and an IP Intelligence data file. With such a key, an update asks for the product of
 * the data file the example starts from. Update on start-up runs before the data file is
 * loaded, so it reads the product from the header of the file. To download another product,
 * give its name, for example V4TAC, as the third command line argument. The example then adds
 * it to the URL of each request.
 * ``` {java}
 *      .setDataUpdateUrlFormatter(productFormatter(product))
 * ```
 * ## Update URL
 * The example downloads from the 51Degrees Distributor. To download from another address, such
 * as a server of your own that holds a copy of the data file, give its URL as the fourth
 * command line argument.
 * ``` {java}
 *      .setDataUpdateUrl(dataUpdateUrl)
 * ```
 * # Data Files
 * You can find out more about data files, licenses etc. at our [FAQ page](https://51degrees.com/resources/faqs?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java&utm_term=updatedatafile)
 * ## Enterprise Data File
 * Enterprise (fully-featured) data files are typically released by 51Degrees five days a week
 * (Mon-Fri) and on-premise deployments can fetch and download those files automatically. Equally,
 * customers may choose to download the files themselves and move them into place to be detected
 * by the 51Degrees filesystem watcher.
 * ### Manual Download
 * If you prefer to download files yourself, you may do so here:
 * ```
 * https://distributor.51degrees.com/api/v2/download?LicenseKeys=<your_license_key>&Type=27&Download=True&Product=22
 * ```
 * ## Lite Data File
 * Lite data files (free-to-use, a small number of Properties, no license key required) are created roughly
 * once a month and cannot be updated using auto-update, they may be downloaded with the
 * scripts in the [data repository](https://github.com/51Degrees/data) on GitHub, which is
 * the cxx/data folder of the source.
 * # Update on Start-Up
 * You can configure the pipeline builder to download an Enterprise data file on start-up.
 * ## Pre-Requisites
 * - a license key
 * - a file location for the download
 *      - this may be an existing file - which will be overwritten
 *      - or if it does not exist must end in ".hash" and must be in an existing directory
 * ## Configuration
 * - the pipeline must be configured to use a temp file
 * ``` {java}
 *    .useOnPremise(dataFilename, true)
 * ```
 * - a DataUpdateService must be supplied
 * ``` {java}
 *      UpdateCompletionListener completionListener = new UpdateCompletionListener();
 *      try (DataUpdateService dataUpdateService = new DataUpdateServiceDefault()) {
 *          dataUpdateService.onUpdateComplete(completionListener);
 *  ...
 *      .setDataUpdateService(dataUpdateService)
 * ```
 * - update on start-up must be specified, which will cause pipeline creation to block until a
 * file is downloaded
 * ``` {java}
 *      .setDataUpdateOnStartup(true)
 * ```
 * # File System Watcher
 * You can configure the pipeline builder to watch for changes to the currently loaded device
 * detection data file, and to replace the file currently in use with the new one. This is
 * useful, for example, if you wish to download and update the device detection file "manually" -
 * i.e. you would download it then drop it into place with the same path as the currently loaded
 * file. That location is checked periodically (by default every 30 mins) and this frequency can be
 * configured.
 *
 * ## Pre-Requisites
 * - a license key
 * - the file location of the existing file
 * ## Configuration
 * - the pipeline must be configured to use a temp file
 * ``` {java}
 *    .useOnPremise(dataFilename, true)
 * ```
 * - a DataUpdateService must be supplied
 * ``` {java}
 *      UpdateCompletionListener completionListener = new UpdateCompletionListener();
 *      try (DataUpdateService dataUpdateService = new DataUpdateServiceDefault()) {
 *          dataUpdateService.onUpdateComplete(completionListener);
 *  ...
 *      .setDataUpdateService(dataUpdateService)
 * ```
 * - configure the frequency with which the location is checked, in seconds (10 mins as shown)
 *                     .setUpdatePollingInterval(10*60)
 * ## Daily auto-update
 * Enterprise data files are usually created four times a week. Each data file contains a date
 * for when the next data file is expected. You can configure the pipeline so that it starts
 * looking for a newer data file after that time, by connecting to the 51Degrees distributor to
 * see if an update is available. If one is, then it is downloaded and will replace the existing
 * device detection file, which is currently in use.
 *
 * ## Pre-Requisites
 * - a license key
 * - the file location of the existing file
 * ## Configuration
 * - the pipeline must be configured to use a temp file
 * ``` {java}
 *    .useOnPremise(dataFilename, true)
 * ```
 * - a DataUpdateService must be supplied
 * ``` {java}
 *      UpdateCompletionListener completionListener = new UpdateCompletionListener();
 *      try (DataUpdateService dataUpdateService = new DataUpdateServiceDefault()) {
 *          dataUpdateService.onUpdateComplete(completionListener);
 *  ...
 *      .setDataUpdateService(dataUpdateService)
 * ```
 * - Set the frequency in seconds that the pipeline should check for updates to data files.
 * A recommended polling interval in a production environment is around 30 minutes.
 * ``` {java}
 *                     .setUpdatePollingInterval(30*60)
 * ```
 * - Set the max amount of time in seconds that should be added to the polling interval. This is
 * useful in datacenter applications where multiple instances may be polling for  updates at the
 * same time. A recommended ammount in production  environments is 600 seconds.
 * ``` {java}
            			.setUpdateRandomisationMax(10*60)
 * ```
 * ## Programmatic update
 * Your own code can ask for an update at a time it chooses, for example from a scheduled job
 * with automatic updates turned off. The data update service checks for a newer data file,
 * downloads it and refreshes the engine.
 * ``` {java}
 *      DataUpdateService.AutoUpdateStatus status = dataUpdateService.checkForUpdate(
 *              pipeline.getElement(DeviceDetectionHashEngine.class));
 * ```
 * If the header of the new data file can't be read, `checkForUpdate` throws an
 * `IllegalStateException` and the engine keeps its data. Catch it in a scheduled job, because
 * a Java executor never runs a job again once it has thrown.
 *
 * To load a data file that your own process has put in place, call the engine's
 * `refreshData(null)` instead.
 * # Location
 * This example is available in full on [GitHub](https://github.com/51Degrees/51degrees-java/blob/main/examples/device-detection/console/src/main/java/fiftyone/devicedetection/examples/console/UpdateDataFile.java).
 *
 * @include{doc} example-require-licensekey.txt
 */

/**
 * This example illustrates various parameters that can be adjusted when using the on-premise
 * device detection engine, and controls when a new data file is sought and when it is loaded by
 * the device detection software.
 * <p>
 * Four main aspects are demonstrated:
 * <ol>
 *     <li>Update on Start-Up</li>
 *     <li>Filesystem Watcher</li>
 *     <li>Daily auto-update</li>
 *     <li>Programmatic update</li>
 * </ol>
 * <p>
 * To update the data file you need a license key, which you can ask for on our
 * <a href="https://51degrees.com/contact-us?utm_source=code&amp;utm_medium=example&amp;utm_campaign=51degrees-java&amp;utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java&amp;utm_term=updatedatafile-2">contact page</a>.
 * The key must be supplied as a command line argument or by setting
 * an environment variable or system property called {@link UpdateDataFile#UPDATE_EXAMPLE_LICENSE_KEY_NAME}
 */
public class UpdateDataFile {

    /**
     * This example's tag in the links of its "Find out more" section.
     */
    private static final String EXAMPLE_TAG =
            "console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java";

    public static final String UPDATE_EXAMPLE_LICENSE_KEY_NAME = "_51DEGREES_LICENSE_KEY";
    public static final String DEFAULT_DATA_FILENAME =
            System.getProperty("user.dir") + File.separator +  ENTERPRISE_HASH_DATA_FILE_NAME;

    private static final Logger logger = LoggerFactory.getLogger(UpdateDataFile.class);

    /**
     * Where to ask for a license key and a copy of the Enterprise data file,
     * tagged with this example.
     */
    private static final String CONTACT_US = "https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java&utm_term=licence-key";

    static final UpdateCompletionListener completionListener = new UpdateCompletionListener();
    static final SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd hh:mm:ss Z");

    public static void main(String[] args) throws Exception {
        configureLogback(getFilePath("logback.xml"));
        String licenseKey = args.length > 0 ? args[0] : null;
        String dataFilename = args.length > 1 ? args[1] : null;
        String product = args.length > 2 ? args[2] : null;
        String dataUpdateUrl = args.length > 3 ? args[3] : null;
        run(dataFilename, licenseKey, product, dataUpdateUrl, true);
        FindOutMore.write(System.out, EXAMPLE_TAG,
                FindOutMore.ON_PREMISE_REPOSITORIES);
    }

    /**
     * Run the UpdateDataFile example. Checks that an existing "Lite" data file won't be
     * overwritten.
     * @param dataFilename the path for a datafile to download, must end in ".hash", directory
     *                     must exist. If null
     *                     {@link UpdateDataFile#DEFAULT_DATA_FILENAME} is used.
     * @param licenseKey a license key for Enterprise "on premise" data. If null environment
     *                   variable or system property name
     *                   {@link UpdateDataFile#UPDATE_EXAMPLE_LICENSE_KEY_NAME} is checked.
     * @throws Exception in the event of file not found, license key not found etc.
     */
    static void run(String dataFilename, String licenseKey, boolean interactive) throws Exception {
        run(dataFilename, licenseKey, null, null, interactive);
    }

    /**
     * Run the UpdateDataFile example for the product given, from the
     * 51Degrees Distributor.
     * @param dataFilename the path for a datafile to download, as above
     * @param licenseKey a license key that holds the product, as above
     * @param product the product to download, or null, as below
     * @throws Exception in the event of file not found, license key not found etc.
     */
    static void run(String dataFilename, String licenseKey, String product,
                    boolean interactive) throws Exception {
        run(dataFilename, licenseKey, product, null, interactive);
    }

    /**
     * Run the UpdateDataFile example for the product given, from the address
     * given.
     * @param dataFilename the path for a datafile to download, as above
     * @param licenseKey a license key that holds the product, as above
     * @param product the product of the data update service to download, for
     *                example V4TAC. If null, the example names no product,
     *                and the data update service asks for the product of the
     *                data file
     * @param dataUpdateUrl the URL to download from, or null for the
     *                      51Degrees Distributor
     * @throws Exception in the event of file not found, license key not found etc.
     */
    static void run(String dataFilename, String licenseKey, String product,
                    String dataUpdateUrl, boolean interactive) throws Exception {
        logger.info("Starting example");

        // try to find a license key
        if (Objects.isNull(licenseKey)) {
            licenseKey = KeyHelper.getNamedKey(UPDATE_EXAMPLE_LICENSE_KEY_NAME);
        }
        if (Objects.isNull(licenseKey) || KeyHelper.isInvalidKey(licenseKey)) {
            explainLicenseKey(dataFilename, new PrintWriter(System.out, true));
            return;
        }

        // work out where the downloaded file will be put, directory must exist
        if (Objects.nonNull(dataFilename)) {
            try {
                dataFilename = FileFinder.getFilePath(dataFilename).getAbsolutePath();
            } catch (Exception e) {
                if (Objects.isNull(Paths.get(dataFilename).getParent())){
                    logger.error("The directory must exist when specifying a location for a new " +
                            "file to be downloaded. Path specified was '{}'", dataFilename);
                    throw new IllegalArgumentException("Directory for new file must exist");
                }
                logger.warn("File {} not found, a file will be downloaded to that location on " +
                        "start-up", dataFilename);
            }
        }
        // no filename specified use the default
        if (Objects.isNull(dataFilename)) {
            dataFilename = Paths.get(DEFAULT_DATA_FILENAME).toFile().getCanonicalPath();
            logger.warn("No filename specified. Using default '{}' which will be downloaded to " +
                    "that location on start-up, if it does not exist already", dataFilename);
        }

        String copyDataFilename = dataFilename + ".bak";
        if (new File(dataFilename).exists()) {
            //let's check this file out
            DataFileHelper.DatafileInfo metadata = getDatafileMetaData(dataFilename);
            // and output the results
            logFileInfo(metadata);
            if (metadata.getTier().equals("Lite")) {
                logger.error("Will not download an 'Enterprise' data file over the top of " +
                        "a 'Lite' data file, please supply another location.");
                throw new IllegalArgumentException("File supplied has wrong data tier");
            }
            logger.info("Existing data file will be replaced with downloaded data file");
            logger.info("Existing data file will be copied to {}", copyDataFilename);
        }

        // do we really want to do this
        if (interactive) {
            Scanner scanner = new Scanner(System.in);
            System.out.println("Please note - this example will use available downloads " +
                    "in your licensed allocation.");
            System.out.print("Do you wish to continue with this example (y)? ");
            String input = scanner.nextLine();
            if ((input.isEmpty() || input.toLowerCase(Locale.ROOT).startsWith("y")) == false) {
                logger.info("Stopping example without download");
                return;
            }
        }
        logger.info("Checking file exists");
        if (Files.exists(Paths.get(dataFilename))) {
            logger.info("Existing data file copied to {}", copyDataFilename);
            Files.copy(Paths.get(dataFilename), Paths.get(copyDataFilename),
                    StandardCopyOption.REPLACE_EXISTING);
        }

        logger.info("Creating pipeline and initiating update on start-up - please wait for that " +
                "to complete");

        // create update service and add listener
        try (DataUpdateService dataUpdateService = new DataUpdateServiceDefault()) {
            dataUpdateService.onUpdateComplete(completionListener);

            // Build the device detection pipeline  and pass in the desired settings to configure
            // automatic updates.
            Pipeline pipeline = new DeviceDetectionPipelineBuilder()
                    // specify the filename for the data file. When using update on start-up
                    // the file need not exist, but the directory it is in must exist.
                    // Any file that is present is overwritten. Because the file will be
                    // overwritten the pipeline must be configured to copy the supplied
                    // file to a temporary file (createTempDataCopy parameter == true.
                    .useOnPremise(dataFilename, true)
                    // pass in the update listener which has been configured
                    // to notify when update complete
                    .setDataUpdateService(dataUpdateService)
                    // For automatic updates to work you will need to provide a license key.
                    // Contact us for a license key at https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-updatedatafile.java&utm_term=run
                    .setDataUpdateLicenseKey(licenseKey)
                    // The address to download from, when one is given. With
                    // none, the engine downloads from the 51Degrees
                    // Distributor.
                    .setDataUpdateUrl(dataUpdateUrl)
                    // Name the product to download, when one is given. With
                    // none, a license key that holds several products gets
                    // the product of the data file, which update on start-up
                    // reads from the header of the file.
                    .setDataUpdateUrlFormatter(productFormatter(product))
                    // Enable update on startup, the auto update system
                    // will be used to check for an update before the
                    // device detection engine is created. This will block
                    // creation of the pipeline.
                    .setDataUpdateOnStartup(true)
                    // Enable automatic updates once the pipeline has started
                    .setAutoUpdate(true)
                    // Watch the data file on disk and refresh the engine
                    // as soon as that file is updated.
                    .setDataFileSystemWatcher(true)
                    // for the purposes of this example we are setting the time
                    // between checks to see if the file has changed to 1 second
                    // by default this is 30 mins
                    .setUpdatePollingInterval(1)
                    // build the pipeline
                    .build();
            try {

                // thread blocks till update checking is complete - or if there is an
                // exception we don't get this far
                DataUpdateService.AutoUpdateStatus status =
                        completionListener.args.getStatus();
                logger.info("Update on start-up complete - status - {}", status);

                if (status.equals(
                        DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED)) {
                    // The data file in use is already the newest, so nothing
                    // was downloaded and there is nothing to reload.
                    logger.info("The data file is already the newest available");
                } else if (status.equals(
                        DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_SUCCESS)) {

                    logger.info("Modifying downloaded file to trigger a check ... please wait for that" +
                            " to complete");
                    File file = new File(dataFilename).getAbsoluteFile();
                     // wait for the dataUpdateService to notify us that it has updated
                    completionListener.setComplete(false);
                    synchronized (completionListener) {
                        // Changing the time of the file makes the watcher check it, as
                        // replacing it with a new one does. It is loaded only when it was
                        // published later than the data in use. This is the same file, so
                        // the status is AUTO_UPDATE_NOT_NEEDED.
                        if (file.setLastModified(System.currentTimeMillis() + 1_000_000) == false) {
                            throw new IllegalStateException("Could not modify file time, abandoning " +
                                    "example");
                        }

                        completionListener.wait(20_000);
                    }
                    logger.info("Update on file modification complete, status: {}, complete: {}",
                            completionListener.args.getStatus(), completionListener.isComplete());
                } else {
                    logger.error("Auto update was not successful, abandoning example");
                    throw new IllegalStateException("Auto update failed: " + status);
                }

                // Programmatic (non-automatic) update: ask for an update now,
                // rather than wait for the next scheduled check. The file
                // just loaded is the newest, so the status is normally
                // AUTO_UPDATE_NOT_NEEDED.
                DeviceDetectionHashEngine engine =
                        pipeline.getElement(DeviceDetectionHashEngine.class);
                logger.info("Programmatic update complete, status: {}",
                        updateNow(dataUpdateService, engine));

                logger.info("Finished Example");
            } finally {
                pipeline.close();
            }
        }
    }

    /**
     * A programmatic (non-automatic) update. The data update service checks
     * now for a newer data file for the engine, downloads it if there is
     * one, and refreshes the engine with it, as an automatic update does.
     * Call this when your own code decides it is time to update, for
     * example from a scheduled job, with automatic updates turned off.
     * To load a file that your own process has put in place, call the
     * engine's {@code refreshData(null)} instead.
     * @param dataUpdateService the service the pipeline was built with
     * @param engine the on-premise engine to update
     * @return the status of the update, such as AUTO_UPDATE_SUCCESS, or
     * AUTO_UPDATE_NOT_NEEDED when the file in use is the newest, or
     * AUTO_UPDATE_UNKNOWN_ERROR when the new file's header can't be read
     */
    static DataUpdateService.AutoUpdateStatus updateNow(
            DataUpdateService dataUpdateService,
            OnPremiseAspectEngine<? extends AspectData,
                    ? extends AspectPropertyMetaData> engine) {
        try {
            return dataUpdateService.checkForUpdate(engine);
        } catch (IllegalStateException ex) {
            // The engine still has its data. A scheduled job that throws is
            // never run again, so log it and try again next time.
            logger.error("The data file was not updated", ex);
            return DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR;
        }
    }

    /**
     * Without a license key the example cannot download a data file, so it
     * shows the data file it would start from, the free Lite file unless
     * another is given, and says what an update needs.
     * @param dataFilename the data file given, or null
     * @param output where to write
     * @throws Exception if the data file cannot be read
     */
    static void explainLicenseKey(String dataFilename, PrintWriter output) throws Exception {
        File dataFile = null;
        try {
            dataFile = Objects.isNull(dataFilename) ?
                    DataFileHelper.findDataFile(LITE_HASH_DATA_FILE_PATH) :
                    new File(dataFilename);
        } catch (IllegalArgumentException e) {
            logger.warn(e.getMessage());
        }
        if (Objects.nonNull(dataFile) && dataFile.exists()) {
            DataFileHelper.DatafileInfo metadata =
                    getDatafileMetaData(dataFile.getAbsolutePath());
            output.println("The data file in use is the '" + metadata.getTier() +
                    "' file published on " + simpleDateFormat.format(
                            metadata.getFileInfo().getDataPublishedDateTime()) +
                    ", at '" + metadata.getFileInfo().getDataFilePath() + "'.");
        }
        output.println();
        output.println("Updating the data file downloads the Enterprise data " +
                "file, which needs a license key. Give the key as the first " +
                "command line argument, or in the environment variable or " +
                "system property '" + UPDATE_EXAMPLE_LICENSE_KEY_NAME + "'. " +
                "Contact us for a key and a copy at " + CONTACT_US);
        output.flush();
    }

    /**
     * A URL formatter that adds the product given to the URL the 51Degrees
     * URL formatter builds, so every request names that product.
     * @param product the product name, for example V4TAC, or null
     * @return the formatter, or null to keep the default formatter, which
     * names no product
     */
    static DataUpdateUrlFormatter productFormatter(final String product) {
        if (Objects.isNull(product) || product.isEmpty()) {
            return null;
        }
        final DataUpdateUrlFormatter formatter = new FiftyOneUrlFormatter();
        return dataFile ->
                formatter.getFormattedDataUpdateUrl(dataFile) + "&Product=" + product;
    }

    private static void logFileInfo(DataFileHelper.DatafileInfo metadata) {
        logger.info("Current data file is a {} tier data file, last updated at {}, at " +
                        "location {}. Next update expected {}.", metadata.getTier(),
                simpleDateFormat.format(metadata.getFileInfo().getDataPublishedDateTime()),
                metadata.getFileInfo().getDataFilePath(),
                simpleDateFormat.format(metadata.getFileInfo().getUpdateAvailableTime()));
     }

    static class UpdateCompletionListener implements OnUpdateComplete {

        private volatile boolean complete;
        DataUpdateService.DataUpdateCompleteArgs args;

        public boolean isComplete() {
            return complete;
        }

        public void setComplete(boolean complete) {
            this.complete = complete;
        }

        @Override
        public void call(Object sender, DataUpdateService.DataUpdateCompleteArgs args) {
            this.args = args;
            this.complete = true;
            logger.info("notifying {} ...", args.getStatus());
            synchronized (completionListener) {
                completionListener.notify();
            }
            logger.info("... done notifying");
        }
    }
}
