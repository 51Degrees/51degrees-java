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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import fiftyone.common.wrappers.io.FileWrapperFactoryDefault;
import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.configuration.DataFileConfigurationDefault;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectEngineDataFileDefault;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The messages and levels in the Logging section of the data update
 * specification, and the If-Modified-Since time the update URL is sent.
 * @see <a href="https://github.com/51Degrees/specifications/blob/rc/pipeline-specification/features/data-updates.md#logging">Specification</a>
 */
public class DataUpdateServiceLoggingTests {

    private static final String UPDATE_URL = "http://test.com";
    // 13 September 2020, 12:26:40 UTC.
    private static final long FILE_MODIFIED_MILLIS = 1600000000000L;
    // A license key of the length and characters the Distributor issues.
    private static final String FULL_KEY = "QF8ZR2KD7NMB4XWT9HJC3LPA";
    private static final String MASKED_KEY = "********************3LPA";
    private static final String KEYED_URL = UPDATE_URL + "?LicenseKeys=" +
        FULL_KEY + "&Download=True&Type=HashV41";
    private static final String MASKED_URL = UPDATE_URL + "?LicenseKeys=" +
        MASKED_KEY + "&Download=True&Type=HashV41";
    // The body of a download the tests apply.
    private static final byte[] DOWNLOAD = {1, 2, 3};

    private ch.qos.logback.classic.Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private HttpClient httpClient;
    private HttpURLConnection connection;
    private DataUpdateServiceDefault dataUpdate;
    private OnPremiseAspectEngine<?, ?> engine;
    private String engineType;
    private File dataFile;

    @Before
    public void init() throws IOException {
        logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(
            "DataUpdateServiceLoggingTests");
        logger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        connection = mock(HttpURLConnection.class);
        httpClient = mock(HttpClient.class);
        when(httpClient.connect(any(URL.class))).thenReturn(connection);
        // The futures are real but their first run is a day away.
        dataUpdate = new DataUpdateServiceDefault(
            logger, httpClient, new FileWrapperFactoryDefault(), null);

        engine = mock(OnPremiseAspectEngine.class);
        engineType = engine.getClass().getSimpleName();
        dataFile = File.createTempFile("logging-test", ".tmp");
        assertTrue(dataFile.setLastModified(FILE_MODIFIED_MILLIS));
    }

    @After
    public void cleanup() {
        dataUpdate.close();
        logger.detachAppender(appender);
        dataFile.delete();
    }

    private AspectEngineDataFileDefault newDataFile(
        boolean inMemory,
        boolean autoUpdate,
        boolean updateOnStartup) {
        DataFileConfigurationDefault config = new DataFileConfigurationDefault();
        config.setAutomaticUpdatesEnabled(autoUpdate);
        config.setUpdateOnStartup(updateOnStartup);
        config.setFileSystemWatcherEnabled(false);
        config.setDataUpdateUrl(UPDATE_URL);
        config.setVerifyMd5(false);
        config.setDecompressContent(false);
        config.setPollingIntervalSeconds(86400);
        config.setMaxRandomisationSeconds(0);
        if (inMemory == false) {
            config.setDataFilePath(dataFile.getAbsolutePath());
        }
        AspectEngineDataFileDefault file = new AspectEngineDataFileDefault();
        file.setIdentifier("default");
        file.setEngine(engine);
        file.setConfiguration(config);
        file.setTempDataDirPath(System.getProperty("java.io.tmpdir"));
        when(engine.getDataFileMetaData()).thenReturn(file);
        return file;
    }

    private List<String> logged(Level level) {
        List<String> messages = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            if (event.getLevel() == level) {
                messages.add(event.getFormattedMessage());
            }
        }
        return messages;
    }

    private void assertLogged(Level level, String message) {
        List<String> messages = logged(level);
        assertTrue(
            "Expected '" + message + "' at " + level + " but got " + messages,
            messages.contains(message));
    }

    @Test
    public void IfModifiedSince_NoPublishedDate_NotSent()
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setVerifyModifiedSince(true);

        dataUpdate.checkForUpdate(engine);

        // HttpURLConnection sends no header for a time of zero.
        verify(connection).setIfModifiedSince(0);
    }

    @Test
    public void IfModifiedSince_NoEngineYet_UsesTheDateInTheHeader()
        throws Exception {
        java.util.Date published = new java.util.Date(1500000000000L);
        assertStartUpSends(published.getTime(), path -> {
            assertEquals(dataFile.getAbsolutePath(), path);
            return published;
        });
    }

    @Test
    public void IfModifiedSince_NoEngineYetAndHeaderUnreadable_NotSent()
        throws Exception {
        assertStartUpSends(0, path -> {
            throw new IllegalStateException("Not a data file");
        });
    }

    @Test
    public void IfModifiedSince_NoEngineYetAndDateBefore1970_NotSent()
        throws Exception {
        assertStartUpSends(0, path -> new java.util.Date(-1));
    }

    @Test
    public void IfModifiedSince_NoEngineYetAndNoReader_NotSent()
        throws Exception {
        assertStartUpSends(0, null);
    }

    private void assertStartUpSends(
        long expected,
        Function<String, java.util.Date> reader) throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, true);
        file.getConfiguration().setVerifyModifiedSince(true);
        file.setEngine(null);
        file.setPublishedDateReader(reader);

        dataUpdate.registerDataFile(file);

        verify(connection).setIfModifiedSince(expected);
    }

    @Test
    public void IfModifiedSince_PublishedDate_UsedInsteadOfFileLastModified()
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setVerifyModifiedSince(true);
        file.setDataPublishedDateTime(new java.util.Date(1500000000000L));

        dataUpdate.checkForUpdate(engine);

        verify(connection).setIfModifiedSince(1500000000000L);
    }

    @Test
    public void Check_NotModified_LogsTheSpecifiedMessages() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setVerifyModifiedSince(true);
        file.setDataPublishedDateTime(
            new java.util.Date(FILE_MODIFIED_MILLIS));

        dataUpdate.checkForUpdate(engine);

        assertLogged(Level.INFO, "Checking for update");
        assertLogged(Level.INFO, "Checking for update from '" + UPDATE_URL +
            "' for Engine '" + engineType + "'");
        assertLogged(Level.INFO, "No data newer than 2020-09-13T12:26:40Z " +
            "found at '" + UPDATE_URL + "' for Engine '" + engineType + "'");
    }

    @Test
    public void Check_Downloaded_LogsDownloadAndRefresh() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        newDataFile(true, false, false);

        dataUpdate.checkForUpdate(engine);

        assertLogged(Level.INFO, "Downloaded new data from '" + UPDATE_URL +
            "' for Engine '" + engineType + "'");
        assertLogged(Level.INFO, "Attempting to refresh Engine '" +
            engineType + "' with new data");
    }

    @Test
    public void UpdateFromMemory_LogsRefresh() {
        AspectEngineDataFileDefault file = newDataFile(true, false, false);

        dataUpdate.updateFromMemory(file, new byte[]{1, 2, 3});

        assertLogged(Level.INFO, "Attempting to refresh Engine '" +
            engineType + "' with new data");
    }

    @Test
    public void UpdateFromMemory_RefreshFails_LogsTheTableMessage()
        throws Exception {
        AspectEngineDataFileDefault file = newDataFile(true, false, false);
        doThrow(new RuntimeException("no room"))
            .when(engine).refreshData(anyString(), any(byte[].class));

        dataUpdate.updateFromMemory(file, new byte[]{1, 2, 3});

        assertCheckFailed("An error occurred when applying a data update " +
            "to engine '" + engineType + "'.", "no room");
    }

    @Test
    public void RefreshFromFileFails_LogsTheTableRow() throws Exception {
        dataUpdate.refreshPauseMillis = 1;
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setDataUpdateUrl(null);
        doThrow(new RuntimeException("no room"))
            .when(engine).refreshData("default");

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.checkForUpdate(engine);

        assertEquals("AUTO_UPDATE_REFRESH_FAILED", status.name());
        assertCheckFailed("An error occurred when applying a data update " +
            "to engine '" + engineType + "' after 10 tries.", "no room");
    }

    /**
     * The downloaded file cannot be copied to the data file's path, as its
     * folder is not there.
     */
    @Test
    public void CopyFails_LogsTheTableRow() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(DOWNLOAD));
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        String path = new File(new File(
            System.getProperty("java.io.tmpdir"),
            "no-such-directory-" + System.nanoTime()), "data.hash")
            .getAbsolutePath();
        file.getConfiguration().setDataFilePath(path);

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.checkForUpdate(engine);

        assertEquals("AUTO_UPDATE_NEW_FILE_CANT_RENAME", status.name());
        assertCheckFailed("An error occurred when copying a data file to " +
            "replace the existing one at '" + path + "'.", path);
    }

    @Test
    public void UpdateOnStartup_LogsUpdatingOnStartUp() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, true);

        dataUpdate.registerDataFile(file);

        assertLogged(Level.INFO, "Updating on start-up");
    }

    @Test
    public void UpdateOnStartup_EngineNotBuiltYet_LogsTheEngineTypeName()
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, true);
        file.setEngine(null);
        file.setEngineTypeName("ExampleEngine");

        dataUpdate.registerDataFile(file);

        assertLogged(Level.INFO, "Checking for update from '" + UPDATE_URL +
            "' for Engine 'ExampleEngine'");
    }

    @Test
    public void UpdateOnStartup_AutoUpdateOff_StartsNoTimer() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newDataFile(false, false, true);

        dataUpdate.registerDataFile(file);

        assertEquals(null, file.getFuture());
    }

    @Test
    public void FileSystemWatcher_LogsCreatingFileSystemWatcher() {
        // The watcher needs no automatic updates.
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setFileSystemWatcherEnabled(true);

        dataUpdate.registerDataFile(file);

        assertLogged(Level.INFO, "Creating file system watcher");
        assertNotNull(file.getConfiguration().getWatchKey());
    }

    @Test
    public void ConnectFails_Manual_LogsTheAccessError() throws Exception {
        when(httpClient.connect(any(URL.class)))
            .thenThrow(new IOException("refused"));
        newDataFile(false, false, false);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed(accessFailure(UPDATE_URL), "refused");
    }

    @Test
    public void ConnectFails_StartUp_WarnsOnceWithTheAccessError()
        throws Exception {
        when(httpClient.connect(any(URL.class)))
            .thenThrow(new IOException("refused"));
        AspectEngineDataFileDefault file = newDataFile(false, true, true);

        dataUpdate.registerDataFile(file);

        assertTrue("Got " + logged(Level.ERROR), logged(Level.ERROR).isEmpty());
        assertEquals(Collections.singletonList("Update on startup failed for " +
            "default with status AUTO_UPDATE_HTTPS_ERR. The engine uses its " +
            "local data"), logged(Level.WARN));
        for (ILoggingEvent event : appender.list) {
            if (event.getLevel() == Level.WARN) {
                assertEquals(accessFailure(UPDATE_URL),
                    event.getThrowableProxy().getMessage());
            }
        }
    }

    /**
     * With no data file to start with, the failure goes to the caller and is
     * not logged.
     */
    @Test
    public void ConnectFails_StartUpWithNoDataFile_PassedToCaller()
        throws Exception {
        when(httpClient.connect(any(URL.class)))
            .thenThrow(new IOException("refused"));
        AspectEngineDataFileDefault file = newDataFile(false, true, true);
        assertTrue(dataFile.delete());

        IllegalStateException thrown = assertThrows(
            IllegalStateException.class,
            () -> dataUpdate.registerDataFile(file));

        assertEquals(accessFailure(UPDATE_URL), thrown.getCause().getMessage());
        assertTrue("Got " + logged(Level.ERROR), logged(Level.ERROR).isEmpty());
        assertTrue("Got " + logged(Level.WARN), logged(Level.WARN).isEmpty());
    }

    @Test
    public void ConnectFails_AutoUpdateOff_LogsTheAccessError()
        throws Exception {
        when(httpClient.connect(any(URL.class)))
            .thenThrow(new IOException("refused"));
        newDataFile(false, false, false);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed(accessFailure(UPDATE_URL), "refused");
    }

    /**
     * A 200 response whose body ends before all of it has arrived is the
     * first row of the Errors table, as a failure to connect is.
     */
    @Test
    public void DownloadCutShort_LogsTheAccessError() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream()).thenReturn(new InputStream() {
            private int sent = 0;

            @Override
            public int read() throws IOException {
                if (sent < 10) {
                    sent++;
                    return 'x';
                }
                throw new IOException("Premature EOF");
            }
        });
        newDataFile(false, false, false);

        assertEquals(DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR,
            dataUpdate.checkForUpdate(engine));

        assertCheckFailed(accessFailure(UPDATE_URL), "Premature EOF");
    }

    /**
     * As {@link #DownloadCutShort_LogsTheAccessError}, for a compressed
     * download.
     */
    @Test
    public void CompressedDownloadCutShort_LogsTheAccessError()
        throws Exception {
        byte[] body = gzip(new byte[] {1, 2, 3});
        when(connection.getInputStream()).thenReturn(new SequenceInputStream(
            new ByteArrayInputStream(body, 0, body.length - 4),
            new InputStream() {
                @Override
                public int read() throws IOException {
                    throw new IOException("Premature EOF");
                }
            }));

        assertEquals(DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_HTTPS_ERR,
            checkCompressed(null));

        assertCheckFailed(accessFailure(UPDATE_URL), "Premature EOF");
    }

    /**
     * A whole download that does not decompress is an error that no other
     * row of the table covers.
     */
    @Test
    public void DownloadNotCompressed_LogsTheUnhandledError() throws Exception {
        assertNotDecompressed(DOWNLOAD);
    }

    @Test
    public void DownloadEmpty_LogsTheUnhandledError() throws Exception {
        assertNotDecompressed(new byte[0]);
    }

    @Test
    public void DownloadCorrupt_LogsTheUnhandledError() throws Exception {
        byte[] body = gzip(new byte[] {1, 2, 3});
        body[body.length - 5] ^= 1;
        assertNotDecompressed(body);
    }

    /**
     * The hash of the response is checked first, and it is the hash of all of
     * the response, also of what follows the part that does not decompress.
     */
    @Test
    public void DownloadCorrupt_HashChecked() throws Exception {
        byte[] body = new byte[20000];
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(body));
        assertEquals(DataUpdateService.AutoUpdateStatus
            .AUTO_UPDATE_ERR_MD5_VALIDATION_FAILED, checkCompressed("0"));

        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("MD5").digest(body)) {
            hash.append(String.format("%02x", b));
        }
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(body));
        assertEquals(DataUpdateService.AutoUpdateStatus
            .AUTO_UPDATE_UNKNOWN_ERROR, checkCompressed(hash.toString()));
    }

    private void assertNotDecompressed(byte[] body) throws Exception {
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(body));

        assertEquals(DataUpdateService.AutoUpdateStatus
            .AUTO_UPDATE_UNKNOWN_ERROR, checkCompressed(null));

        assertEquals(Collections.singletonList("An unhandled error occurred " +
            "while checking for automatic updates for engine '" + engineType +
            "'"), logged(Level.ERROR));
    }

    /**
     * Check for an update whose response is to be decompressed.
     * @param hash the response's Content-MD5 header, or null to check none
     */
    private DataUpdateService.AutoUpdateStatus checkCompressed(String hash)
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getHeaderField("Content-MD5")).thenReturn(hash);
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.getConfiguration().setDecompressContent(true);
        file.getConfiguration().setVerifyMd5(hash != null);
        return dataUpdate.checkForUpdate(engine);
    }

    private static byte[] gzip(byte[] content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(content);
        }
        return bytes.toByteArray();
    }

    private void assertStatusFailed(int status, String message)
        throws Exception {
        when(connection.getResponseCode()).thenReturn(status);
        newDataFile(true, false, false);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed(message, null);
    }

    @Test
    public void TooManyRequests_LogsTheTableRow() throws Exception {
        assertStatusFailed(429, "Too many requests to '" + UPDATE_URL +
            "' for engine '" + engineType + "'");
    }

    @Test
    public void Forbidden_LogsTheTableRow() throws Exception {
        assertStatusFailed(403, "Access denied to data update service at '" +
            UPDATE_URL + "' for engine '" + engineType + "'");
    }

    @Test
    public void OtherStatus_LogsTheTableRow() throws Exception {
        assertStatusFailed(500, "HTTP status code '500' from data update " +
            "service at '" + UPDATE_URL + "' for engine '" + engineType + "'");
    }

    /**
     * The download is written to a temporary file in a folder that does not
     * exist, so the write fails while the download itself succeeds.
     */
    @Test
    public void TemporaryFileCannotBeWritten_LogsTheWriteError()
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        String missingDirectory = new File(
            System.getProperty("java.io.tmpdir"),
            "no-such-directory-" + System.nanoTime()).getAbsolutePath();
        file.setTempDataDirPath(missingDirectory);
        // The engine's copy is the data file itself, so the file on disk is
        // not newer and the update is downloaded.
        file.setTempDataFilePath(dataFile.getAbsolutePath());

        dataUpdate.checkForUpdate(engine);

        verify(connection).getInputStream();
        boolean found = false;
        for (String message : logged(Level.ERROR)) {
            found |= message.startsWith("An error occurred when writing to " +
                missingDirectory) && message.contains(". Error detail: ");
        }
        assertTrue("No write error in " + logged(Level.ERROR) +
            ", and the warnings are " + logged(Level.WARN), found);
        assertTrue(logged(Level.WARN).isEmpty());
    }

    @Test
    public void Md5DoesNotMatch_LogsTheTableRow() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(DOWNLOAD));
        when(connection.getHeaderField("Content-MD5")).thenReturn("0");
        AspectEngineDataFileDefault file = newDataFile(true, false, false);
        file.getConfiguration().setVerifyMd5(true);

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.checkForUpdate(engine);

        assertEquals(
            DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_ERR_MD5_VALIDATION_FAILED,
            status);
        assertCheckFailed("Integrity check failed. MD5 hash in HTTP " +
            "response '0' for '" + engineType + "'data update does not " +
            "match calculated hash for the downloaded file '" +
            md5Hex(DOWNLOAD) + "'.", null);
        verify(engine, never()).refreshData(anyString(), any(byte[].class));
    }

    /**
     * A response with no Content-MD5 header is warned about, and the check
     * goes on to apply the download.
     */
    @Test
    public void Md5Missing_WarnsAndAppliesTheUpdate() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(DOWNLOAD));
        AspectEngineDataFileDefault file = newDataFile(true, false, false);
        file.getConfiguration().setVerifyMd5(true);

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.checkForUpdate(engine);

        assertLogged(Level.WARN, "No MD5 hash included in data update " +
            "response for '" + UPDATE_URL + "'. Unable to verify data " +
            "integrity");
        assertEquals(
            DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
            status);
        verify(engine).refreshData(anyString(), any(byte[].class));
    }

    @Test
    public void NoTemporaryFilePath_LogsTheTableRow() {
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        file.setTempDataDirPath(null);
        when(engine.getTempDataDirPath()).thenReturn(null);

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.checkForUpdate(engine);

        assertEquals("AUTO_UPDATE_TEMP_PATH_NOT_SET", status.name());
        assertCheckFailed("The data file 'default' is checking for " +
            "updates but does not have a temporary file path configured.",
            null);
    }

    /**
     * Data passed in from memory that cannot be written to the data file is
     * warned about, and the engine is still refreshed with it.
     */
    @Test
    public void UpdateFromMemory_FileCannotBeWritten_WarnsAndRefreshes()
        throws Exception {
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        String unwritable = new File(new File(
            System.getProperty("java.io.tmpdir"),
            "no-such-directory-" + System.nanoTime()), "data.hash")
            .getAbsolutePath();
        file.getConfiguration().setDataFilePath(unwritable);

        DataUpdateService.AutoUpdateStatus status =
            dataUpdate.updateFromMemory(file, DOWNLOAD);

        assertLogged(Level.WARN, "An error occurred when writing to '" +
            unwritable + "'. The engine will be updated to use the new data " +
            "but the file on disk will still contain old data.");
        assertTrue("An error was logged: " + logged(Level.ERROR),
            logged(Level.ERROR).isEmpty());
        assertEquals(
            DataUpdateService.AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
            status);
        verify(engine).refreshData(anyString(), any(byte[].class));
    }

    /**
     * An error of any other kind is logged at Error with the Errors table's
     * last message and the error attached, and gives
     * AUTO_UPDATE_UNKNOWN_ERROR.
     */
    @Test
    public void UnexpectedError_LogsTheLastRow() {
        AspectEngineDataFileDefault file = newDataFile(false, false, false);
        // The engine's copy is the data file itself, so the file on disk is
        // not newer and the URL is checked.
        file.setTempDataFilePath(dataFile.getAbsolutePath());
        final IllegalStateException broke =
            new IllegalStateException("formatter broke");
        file.getConfiguration().setUrlFormatter(d -> {
            throw broke;
        });

        assertEquals("AUTO_UPDATE_UNKNOWN_ERROR",
            dataUpdate.checkForUpdate(engine).name());

        for (ILoggingEvent event : appender.list) {
            if (event.getLevel() == Level.ERROR &&
                event.getFormattedMessage().equals("An unhandled error " +
                    "occurred while checking for automatic updates for " +
                    "engine '" + engineType + "'") &&
                event.getThrowableProxy() != null &&
                "formatter broke".equals(
                    event.getThrowableProxy().getMessage())) {
                return;
            }
        }
        fail("No unhandled error entry in " + logged(Level.ERROR));
    }

    /**
     * The MD5 hash of the bytes as lower case hexadecimal.
     */
    private static String md5Hex(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(bytes);
        return String.format("%032x", new BigInteger(1, digest));
    }

    /**
     * A data file whose formatted URL carries a license key, as the
     * Distributor's URL does, with every level logged.
     */
    private AspectEngineDataFileDefault newKeyedDataFile(boolean inMemory) {
        logger.setLevel(Level.DEBUG);
        AspectEngineDataFileDefault file = newDataFile(inMemory, false, false);
        DataFileConfiguration config = file.getConfiguration();
        config.setDataUpdateLicenseKeys(
            Collections.singletonList(FULL_KEY));
        config.setUrlFormatter(dataFile -> KEYED_URL);
        return file;
    }

    /**
     * An Error row of the specification's Errors table, logged at Error as
     * "Error during check for data update" with an error attached that
     * carries the row's message, and a cause whose message holds the given
     * text when there is one. A cause with a License Key masked out of it
     * is a copy whose message starts with the original's class name.
     */
    private void assertCheckFailed(String message, String causeMessage) {
        List<String> found = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            if (event.getLevel() == Level.ERROR &&
                "Error during check for data update".equals(
                    event.getFormattedMessage()) &&
                event.getThrowableProxy() != null) {
                IThrowableProxy error = event.getThrowableProxy();
                found.add(error.getMessage());
                if (message.equals(error.getMessage())) {
                    IThrowableProxy cause = error.getCause();
                    if (causeMessage == null) {
                        assertNull(cause);
                    } else {
                        assertNotNull(cause);
                        assertTrue("The cause was " + cause.getMessage(),
                            cause.getMessage().endsWith(causeMessage));
                    }
                    assertTrue("A warning was logged as well: " +
                        logged(Level.WARN), logged(Level.WARN).isEmpty());
                    return;
                }
            }
        }
        fail("Expected '" + message + "' attached to an Error entry, but " +
            "the errors attached were " + found);
    }

    private String accessFailure(String url) {
        return "Error accessing data update service at '" + url +
            "' for engine '" + engineType + "'";
    }

    /**
     * Fails if any log entry, or any throwable logged with one, holds the
     * license key in full.
     */
    private void assertKeyOnlyMasked() {
        assertFalse(appender.list.isEmpty());
        for (ILoggingEvent event : appender.list) {
            String text = event.getFormattedMessage();
            if (event.getThrowableProxy() != null) {
                text += "\n" +
                    ThrowableProxyUtil.asString(event.getThrowableProxy());
            }
            assertFalse(
                "The license key is in full in: " + text,
                text.contains(FULL_KEY));
        }
    }

    @Test
    public void LicenseKey_NotModified_LogsTheMaskedUrl() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        AspectEngineDataFileDefault file = newKeyedDataFile(false);
        file.getConfiguration().setVerifyModifiedSince(true);
        file.setDataPublishedDateTime(
            new java.util.Date(FILE_MODIFIED_MILLIS));

        dataUpdate.checkForUpdate(engine);

        assertLogged(Level.INFO, "Checking for update from '" + MASKED_URL +
            "' for Engine '" + engineType + "'");
        assertLogged(Level.INFO, "No data newer than 2020-09-13T12:26:40Z " +
            "found at '" + MASKED_URL + "' for Engine '" + engineType + "'");
        assertKeyOnlyMasked();
    }

    @Test
    public void LicenseKey_Downloaded_LogsTheMaskedUrl() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        newKeyedDataFile(true);

        dataUpdate.checkForUpdate(engine);

        assertLogged(Level.INFO, "Downloaded new data from '" + MASKED_URL +
            "' for Engine '" + engineType + "'");
        assertKeyOnlyMasked();
    }

    /**
     * An HTTP library's exception often names the URL it requested, so the
     * error detail and the logged exception are masked too.
     */
    @Test
    public void LicenseKey_ConnectFails_MasksTheUrlAndTheException()
        throws Exception {
        when(httpClient.connect(any(URL.class)))
            .thenThrow(new IOException("Connection refused: " + KEYED_URL));
        newKeyedDataFile(false);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed(accessFailure(MASKED_URL),
            "Connection refused: " + MASKED_URL);
        assertKeyOnlyMasked();
    }

    @Test
    public void LicenseKey_DownloadFails_MasksTheUrlAndTheException()
        throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream())
            .thenThrow(new IOException("Premature EOF from " + KEYED_URL));
        newKeyedDataFile(true);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed(accessFailure(MASKED_URL),
            "Premature EOF from " + MASKED_URL);
        assertKeyOnlyMasked();
    }

    @Test
    public void LicenseKey_Forbidden_LogsTheMaskedUrl() throws Exception {
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_FORBIDDEN);
        newKeyedDataFile(true);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed("Access denied to data update service at '" +
            MASKED_URL + "' for engine '" + engineType + "'", null);
        assertKeyOnlyMasked();
    }

    @Test
    public void LicenseKey_NoResponse_LogsTheMaskedUrl() throws Exception {
        when(httpClient.connect(any(URL.class))).thenReturn(null);
        newKeyedDataFile(false);

        dataUpdate.checkForUpdate(engine);

        assertCheckFailed("No response from data update service at '" +
            MASKED_URL + "' for engine '" + engineType + "'", null);
        assertKeyOnlyMasked();
    }
}
