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

package fiftyone.pipeline.engines.services;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import fiftyone.common.wrappers.io.FileWrapper;
import fiftyone.common.wrappers.io.FileWrapperDefault;
import fiftyone.common.wrappers.io.FileWrapperFactory;
import fiftyone.pipeline.engines.configuration.DataFileConfigurationDefault;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectEngineDataFileDefault;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.flowelements.OnPremiseAspectEngine;
import fiftyone.pipeline.engines.services.DataUpdateService.AutoUpdateStatus;
import fiftyone.pipeline.engines.services.update.FutureFactory;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A watched, downloaded, or changed data file is loaded only when the
 * published date in its header is later than the published date of the data
 * the engine has loaded. Otherwise the data is left as it is. The check is
 * reported as not needed, or as failed when the file cannot be opened or its
 * header cannot be read, as the newFileAvailable and reporting each check
 * sections of the data update specification say.
 * <p>
 * The engine here reads a file's published date from the file, which holds
 * nothing but that date, and takes the date of a file it loads, as an
 * engine reads both from its data file's header.
 */
public class DataUpdateServicePublishedDateTests {

    private static final LocalDate LOADED = LocalDate.of(2026, 11, 20);

    /**
     * A time zone 14 hours ahead of UTC.
     */
    private static final String EAST = "Pacific/Kiritimati";

    /**
     * A time zone 11 hours behind UTC.
     */
    private static final String WEST = "Pacific/Pago_Pago";

    /**
     * How long after the start of its day a file is published in the tests
     * where it is published later on the same day.
     */
    private static final int LATER_HOURS = 23;

    private static final long WAIT_FOR_EVENT_MILLIS = 10000;

    private static final long RETRY_MILLIS = 100;

    /**
     * How far ahead of the data file a new file's modification time is set,
     * so it is newer whatever the file system's time resolution.
     */
    private static final long NEWER_BY_MILLIS = TimeUnit.MINUTES.toMillis(1);

    /**
     * The content of a file that holds no published date.
     */
    private static final String UNREADABLE = "Not a data file";

    private static final String UPDATE_URL = "http://localhost/data";

    private static final String MAC_MESSAGE =
        "File watchers are not well implemented in OS X, " +
        "so don't run this unit test as it is unlikely to pass.";

    private final List<AutoUpdateStatus> reported = new ArrayList<>();
    private final AtomicReference<Runnable> watcher = new AtomicReference<>();
    private final AtomicReference<Runnable> timer = new AtomicReference<>();
    private OnPremiseAspectEngine<? extends AspectData,
        ? extends AspectPropertyMetaData> engine;
    private HttpURLConnection connection;
    private FileWrapperFactory fileWrapperFactory;
    private DataUpdateServiceDefault service;
    private AspectEngineDataFileDefault file;
    private Path directory;
    private Path dataFile;

    @Before
    @SuppressWarnings("unchecked")
    public void setUp() throws Exception {
        directory = Files.createTempDirectory("published");
        dataFile = directory.resolve("data.dat");
        write(dataFile, LOADED, 0);

        connection = mock(HttpURLConnection.class);
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.connect(any(URL.class))).thenReturn(connection);
        fileWrapperFactory = mock(FileWrapperFactory.class);
        when(fileWrapperFactory.build(anyString())).then(invocation ->
            new FileWrapperDefault((String) invocation.getArgument(0)));
        when(fileWrapperFactory.getLastModified(anyString())).then(
            invocation -> new File((String) invocation.getArgument(0))
                .lastModified());
        service = new DataUpdateServiceDefault(
            null,
            httpClient,
            fileWrapperFactory,
            futureFactory());
        service.refreshPauseMillis = 1;
        service.onUpdateComplete((sender, args) -> {
            synchronized (reported) {
                reported.add(args.getStatus());
            }
        });

        engine = mock(OnPremiseAspectEngine.class);
        file = new AspectEngineDataFileDefault();
        file.setEngine(engine);
        file.setDataPublishedDateTime(date(LOADED));
        when(engine.getDataFileMetaData()).thenReturn(file);
        when(engine.getTempDataDirPath()).thenReturn(directory.toString());
        when(engine.getPublishedDateFromFile(any(), anyString())).then(
            invocation -> date(read(invocation.getArgument(1))));
        doAnswer(invocation -> {
            file.setDataPublishedDateTime(date(read(dataFile.toString())));
            return null;
        }).when(engine).refreshData((String) any());
    }

    @After
    public void tearDown() throws IOException {
        service.unregisterDataFile(file);
        service.close();
        // The service holds no file open once a check ends, so a file that
        // cannot be deleted here fails the test.
        File[] files = directory.toFile().listFiles();
        if (files != null) {
            for (File f : files) {
                Files.deleteIfExists(f.toPath());
            }
        }
        Files.deleteIfExists(directory);
    }

    @Test
    public void WatchedFile_Later_Loaded() throws Exception {
        assertWatched(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    @Test
    public void WatchedFile_Same_NotLoaded() throws Exception {
        assertWatched(LOADED, AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    @Test
    public void WatchedFile_Earlier_NotLoaded() throws Exception {
        assertWatched(LOADED.minusDays(1),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    @Test
    public void DownloadedFile_Later_Loaded() throws Exception {
        assertDownloaded(LOADED.plusDays(1),
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    @Test
    public void DownloadedFile_Same_NotLoaded() throws Exception {
        assertDownloaded(LOADED, AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    @Test
    public void DownloadedFile_Earlier_NotLoaded() throws Exception {
        assertDownloaded(LOADED.minusDays(1),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    @Test
    public void ChangedFile_Later_Loaded() throws Exception {
        assertChanged(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    @Test
    public void ChangedFile_Same_NotLoaded() throws Exception {
        assertChanged(LOADED, AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    @Test
    public void ChangedFile_Earlier_NotLoaded() throws Exception {
        assertChanged(LOADED.minusDays(1),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * An engine that cannot give a file's published date has the file
     * loaded, as it was before engines gave the date.
     */
    @Test
    public void DownloadedFile_EngineGivesNoDate_Loaded() throws Exception {
        doReturn(null).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        assertDownloaded(LOADED, AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * A changed file whose header cannot be read is not loaded, after the
     * same tries as a refresh has. A later file is loaded after it.
     */
    @Test
    public void ChangedFile_HeaderUnreadable_NotLoaded() throws Exception {
        configure(false);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, 0);
        file.setTempDataFilePath(tempFile.toString());
        writeUnreadable(NEWER_BY_MILLIS);

        assertHeaderErrorLogged();

        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);

        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);
        assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
            service.checkForUpdate(engine));
        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * A download whose header cannot be read does not replace the data file.
     */
    @Test
    public void DownloadedFile_HeaderUnreadable_NotLoaded() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream(
            UNREADABLE.getBytes(StandardCharsets.UTF_8)));

        assertHeaderErrorLogged();

        assertNotLoadedAfterTries();
        assertEquals("The data file is left as it was",
            LOADED, read(dataFile.toString()));
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
    }

    /**
     * A watched file whose header cannot be read is not loaded, and stays
     * in place. A later file is loaded after it.
     */
    @Test
    public void WatchedFile_HeaderUnreadable_NotLoaded() throws Exception {
        watch();
        writeUnreadable(NEWER_BY_MILLIS);
        runWatcherUntilReported(1);

        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
        assertEquals(UNREADABLE, new String(
            Files.readAllBytes(dataFile), StandardCharsets.UTF_8));

        write(dataFile, LOADED.plusDays(1), 2 * NEWER_BY_MILLIS);
        runWatcherUntilReported(2);
        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * A watched file that is complete by the last try is loaded.
     */
    @Test
    public void WatchedFile_CompletedDuringTries_Loaded() throws Exception {
        AtomicInteger tries = new AtomicInteger();
        doAnswer(invocation -> {
            if (tries.incrementAndGet() ==
                DataUpdateServiceDefault.REFRESH_TRIES) {
                write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);
            }
            return date(read(invocation.getArgument(1)));
        }).when(engine).getPublishedDateFromFile(any(), anyString());
        watch();
        writeUnreadable(NEWER_BY_MILLIS);
        runWatcherUntilReported(1);

        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
        assertEquals(DataUpdateServiceDefault.REFRESH_TRIES, tries.get());
    }

    /**
     * A copy can end by giving the file an earlier modification time than
     * the one the failed check saw. The file is then checked again.
     */
    @Test
    public void WatchedFile_ChangedDuringFailedCheck_CheckedAgain()
        throws Exception {
        AtomicInteger tries = new AtomicInteger();
        doAnswer(invocation -> {
            if (tries.incrementAndGet() ==
                DataUpdateServiceDefault.REFRESH_TRIES) {
                write(dataFile, LOADED.plusDays(1), -NEWER_BY_MILLIS);
                throw new IllegalStateException("Read before the last write");
            }
            return date(read(invocation.getArgument(1)));
        }).when(engine).getPublishedDateFromFile(any(), anyString());
        watch();
        writeUnreadable(NEWER_BY_MILLIS);
        runWatcherUntilReported(2);

        synchronized (reported) {
            assertEquals(Arrays.asList(
                AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR,
                AutoUpdateStatus.AUTO_UPDATE_SUCCESS), reported);
        }
        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * A copy can also end without a new modification time. The file is
     * checked again at the next event all the same.
     */
    @Test
    public void WatchedFile_SameTimeAfterFailedCheck_CheckedAgain()
        throws Exception {
        watch();
        writeUnreadable(NEWER_BY_MILLIS);
        FileTime time = Files.getLastModifiedTime(dataFile);
        runWatcherUntilReported(1);
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);

        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);
        Files.setLastModifiedTime(dataFile, time);
        runWatcherUntilReportedAs(AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
        assertEquals(date(LOADED.plusDays(1)), file.getDataPublishedDateTime());
    }

    /**
     * A watched file can fail to load after its header is read, as a copy in
     * progress does. The end of the copy, with an earlier modification time,
     * has the file checked again.
     */
    @Test
    public void WatchedFile_ChangedDuringFailedRefresh_CheckedAgain()
        throws Exception {
        AtomicInteger tries = new AtomicInteger();
        doAnswer(invocation -> {
            if (tries.incrementAndGet() <=
                DataUpdateServiceDefault.REFRESH_TRIES) {
                if (tries.get() == DataUpdateServiceDefault.REFRESH_TRIES) {
                    write(dataFile, LOADED.plusDays(1), -NEWER_BY_MILLIS);
                }
                throw new IllegalStateException("Only part of the file");
            }
            file.setDataPublishedDateTime(date(read(dataFile.toString())));
            return null;
        }).when(engine).refreshData((String) any());
        watch();
        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);
        runWatcherUntilReported(2);

        synchronized (reported) {
            assertEquals(Arrays.asList(
                AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED,
                AutoUpdateStatus.AUTO_UPDATE_SUCCESS), reported);
        }
        assertEquals(date(LOADED.plusDays(1)), file.getDataPublishedDateTime());
    }

    /**
     * A file that cannot be opened has no date to compare, so it is not
     * loaded even if it could be by the time of a refresh.
     */
    @Test
    public void ChangedFile_CannotBeOpened_NotLoaded() throws Exception {
        FileWrapper closed = mock(FileWrapper.class);
        doThrow(new IOException("In use")).when(closed).checkReadable();
        doReturn(closed).when(fileWrapperFactory).build(dataFile.toString());
        doThrow(new IllegalStateException("In use")).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        configure(false);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, 0);
        file.setTempDataFilePath(tempFile.toString());
        write(dataFile, LOADED.minusDays(1), NEWER_BY_MILLIS);

        assertEquals(AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED,
            service.checkForUpdate(engine));
        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED);
    }

    /**
     * As {@link #ChangedFile_CannotBeOpened_NotLoaded}, for a watched file
     * that opened once and then could not be opened again.
     */
    @Test
    public void WatchedFile_CannotBeOpenedAgain_TimedOut() throws Exception {
        FileWrapper closing = mock(FileWrapper.class);
        doNothing().doThrow(new IOException("In use"))
            .when(closing).checkReadable();
        doReturn(closing).when(fileWrapperFactory).build(dataFile.toString());
        doThrow(new IllegalStateException("In use")).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        watch();
        write(dataFile, LOADED.minusDays(1), NEWER_BY_MILLIS);
        runWatcherUntilReported(1);

        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_TIMEOUT);

        // The next event has it checked again, though its time is the same.
        FileTime time = Files.getLastModifiedTime(dataFile);
        doNothing().when(closing).checkReadable();
        doReturn(date(LOADED.plusDays(1))).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);
        Files.setLastModifiedTime(dataFile, time);
        runWatcherUntilReported(2);
        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * The watcher has no caller to pass the error to either, so it logs it.
     * The events found at one time are one check.
     */
    @Test
    public void WatchedFile_HeaderUnreadable_LoggedOnce() throws Exception {
        watch();
        WatchEvent<?> event = mock(WatchEvent.class);
        doReturn(StandardWatchEventKinds.ENTRY_MODIFY).when(event).kind();
        doReturn(dataFile.getFileName()).when(event).context();
        WatchKey key = mock(WatchKey.class);
        when(key.pollEvents()).thenReturn(Arrays.asList(event, event, event));
        file.getConfiguration().getWatchKey().cancel();
        file.getConfiguration().setWatchKey(key);
        writeUnreadable(NEWER_BY_MILLIS);

        List<ILoggingEvent> errors = errorsFrom(watcher.get());

        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
        assertEquals(1, errors.size());
        assertHeaderMessage(errors.get(0).getThrowableProxy().getMessage());
    }

    @Test
    public void HeaderUnreadable_GivenToCaller() throws Exception {
        changeFile();
        writeUnreadable(NEWER_BY_MILLIS);

        Exception error = errorGivenToCaller(
            AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
        assertHeaderMessage(error.getMessage());
        assertNotNull("The error has its cause", error.getCause());
    }

    @Test
    public void RefreshFailed_GivenToCaller() throws Exception {
        IllegalStateException cause = new IllegalStateException("Refused");
        doThrow(cause).when(engine).refreshData((String) any());
        changeFile();
        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);

        Exception error = errorGivenToCaller(
            AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED);
        assertTrue(error.getMessage(), error.getMessage().startsWith(
            "An error occurred when applying a data update to engine '"));
        assertSame(cause, error.getCause());
    }

    @Test
    public void DownloadRefused_GivenToCaller() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_FORBIDDEN);

        Exception error = errorGivenToCaller(
            AutoUpdateStatus.AUTO_UPDATE_ERR_403_FORBIDDEN);
        assertTrue(error.getMessage(), error.getMessage().startsWith(
            "Access denied to data update service at '" + UPDATE_URL));
    }

    /**
     * What onError throws isn't a failure of the check. onError is called once,
     * and the check is reported by what the server answered.
     */
    @Test
    public void OnErrorThrows_CalledOnceAndPassedOn() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_FORBIDDEN);
        IllegalStateException thrown = new IllegalStateException("Mine");
        List<Exception> given = new ArrayList<>();

        try {
            service.checkForUpdate(engine, null, error -> {
                given.add(error);
                throw thrown;
            });
            fail("What onError throws should reach the caller");
        } catch (IllegalStateException ex) {
            assertSame(thrown, ex);
        }
        assertEquals(1, given.size());
        assertReported(AutoUpdateStatus.AUTO_UPDATE_ERR_403_FORBIDDEN);
    }

    /**
     * Where an update callback throws, the caller has that and the check's own
     * error with it.
     */
    @Test
    public void CallbackThrows_CheckErrorSuppressed() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_FORBIDDEN);
        IllegalStateException thrown = new IllegalStateException("Mine");
        service.onUpdateComplete((sender, args) -> {
            throw thrown;
        });
        List<Exception> given = new ArrayList<>();

        try {
            service.checkForUpdate(engine, null, given::add);
            fail("What the callback throws should reach the caller");
        } catch (IllegalStateException ex) {
            assertSame(thrown, ex);
        }
        assertTrue(given.isEmpty());
        assertEquals(1, thrown.getSuppressed().length);
        assertTrue(thrown.getSuppressed()[0].getMessage().startsWith(
            "Access denied to data update service at '" + UPDATE_URL));
    }

    @Test
    public void OnErrorNull_Refused() throws Exception {
        configure(false);
        try {
            service.checkForUpdate(engine, null, null);
            fail("There is nowhere to send an error");
        } catch (IllegalArgumentException ex) {
            assertEquals("onError", ex.getMessage());
        }
    }

    @Test
    public void DownloadUnreadable_GivenToCaller() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream(
            UNREADABLE.getBytes(StandardCharsets.UTF_8)));

        assertHeaderMessage(errorGivenToCaller(
            AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR).getMessage());
    }

    /**
     * A check that did not fail gives the caller no error.
     */
    @Test
    public void LaterFile_NothingGivenToCaller() throws Exception {
        changeFile();
        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);

        List<Exception> given = new ArrayList<>();
        assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
            service.checkForUpdate(engine, null, given::add));
        assertTrue(given.isEmpty());
    }

    /**
     * Has the engine use a temporary copy, so a change to the data file is
     * found by a check.
     */
    private void changeFile() throws IOException {
        configure(false);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, 0);
        file.setTempDataFilePath(tempFile.toString());
    }

    /**
     * Update polling has no caller to pass the error to, so it is logged once
     * and the next check is scheduled. The check does not go on to the update
     * URL.
     */
    @Test
    public void PolledFile_HeaderUnreadable_Logged() throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        file.getConfiguration().setAutomaticUpdatesEnabled(true);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, 0);
        file.setTempDataFilePath(tempFile.toString());
        service.registerDataFile(file);
        Runnable poll = timer.getAndSet(null);
        assertNotNull("Registering sets up the timer", poll);
        writeUnreadable(NEWER_BY_MILLIS);

        List<ILoggingEvent> errors = errorsFrom(poll);

        assertNotLoadedAfterTries();
        assertReported(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
        assertEquals(1, errors.size());
        assertEquals("Error during check for data update",
            errors.get(0).getFormattedMessage());
        assertHeaderMessage(errors.get(0).getThrowableProxy().getMessage());
        verify(connection, never()).getResponseCode();
        assertNotNull("The next check is scheduled", timer.get());
    }

    /**
     * A programmatic check asks the update URL where there is one, whether or
     * not automatic updates are on, and does not look at the data file.
     */
    @Test
    public void ProgrammaticCheck_Url_AsksItAndNotTheFile() throws Exception {
        assertAsksTheUrl(UPDATE_URL, null, null);
    }

    /**
     * An application's own URL needs no license key.
     */
    @Test
    public void ProgrammaticCheck_OwnUrlAndNoKey_AsksIt() throws Exception {
        assertAsksTheUrl(UPDATE_URL, "http://localhost/other", null);
    }

    @Test
    public void ProgrammaticCheck_UrlNeedingAKeyAndAKey_AsksIt()
        throws Exception {
        assertAsksTheUrl(UPDATE_URL, UPDATE_URL, "KEY");
    }

    private void assertAsksTheUrl(String url, String needingKey, String key)
        throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(url);
        file.getConfiguration().setDataUpdateLicenseKeys(
            key == null ? null : Collections.singletonList(key));
        file.setUrlNeedingLicenseKey(needingKey);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_NOT_MODIFIED);
        write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);

        assertEquals(AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED,
            service.checkForUpdate(engine));

        verify(connection, times(1)).getResponseCode();
        assertLoaded(LOADED, AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
        assertReported(AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * The URL that needs a license key counts as none without one, so the
     * check looks at the data file.
     */
    @Test
    public void ProgrammaticCheck_UrlNeedingAKeyAndNoKey_ChecksTheFile()
        throws Exception {
        for (List<String> keys : Arrays.asList(
            null, Collections.<String>emptyList(),
            Collections.singletonList(""))) {
            configure(false);
            file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
            file.getConfiguration().setDataUpdateLicenseKeys(keys);
            file.setUrlNeedingLicenseKey(UPDATE_URL);
            file.setDataPublishedDateTime(date(LOADED));
            write(dataFile, LOADED.plusDays(1), NEWER_BY_MILLIS);

            assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
                service.checkForUpdate(engine));

            assertEquals(date(LOADED.plusDays(1)),
                file.getDataPublishedDateTime());
        }
        verify(connection, never()).getResponseCode();
    }

    /**
     * With no temporary copy to compare it with, and whatever its
     * modification time, a later data file is loaded.
     */
    @Test
    public void ProgrammaticCheck_NoUrlAndNoTemporaryCopy_LaterFileLoaded()
        throws Exception {
        when(engine.getTempDataDirPath()).thenReturn(null);
        configure(false);
        write(dataFile, LOADED.plusDays(1), -NEWER_BY_MILLIS);

        assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
            service.checkForUpdate(engine));

        assertLoaded(LOADED.plusDays(1), AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * An engine that gives no date for a file has nothing to compare, so each
     * check loads the data file.
     */
    @Test
    public void ProgrammaticCheck_NoUrlAndEngineGivesNoDate_LoadedEachTime()
        throws Exception {
        doReturn(null).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        configure(false);

        for (int i = 1; i <= 2; i++) {
            assertEquals(AutoUpdateStatus.AUTO_UPDATE_SUCCESS,
                service.checkForUpdate(engine));
            verify(engine, times(i)).refreshData((String) any());
        }
    }

    /**
     * A check for a data file the engine does not have is not reported.
     */
    @Test
    public void ProgrammaticCheck_NoSuchDataFile_NoConfiguration() {
        assertEquals(AutoUpdateStatus.AUTO_UPDATE_NO_CONFIGURATION,
            service.checkForUpdate(engine, "other"));
        assertEquals(0, reportedCount());
    }

    @Test
    public void StartUp_LaterDownload_ReplacesTheDataFile() throws Exception {
        assertStartUp(LOADED.plusDays(1).toString(),
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
        assertEquals(LOADED.plusDays(1), read(dataFile.toString()));
    }

    @Test
    public void StartUp_SameOrEarlierDownload_LeavesTheDataFile()
        throws Exception {
        assertStartUp(LOADED.toString(),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
        assertEquals(LOADED, read(dataFile.toString()));

        file = startUpFile();
        reported.clear();
        assertStartUp(LOADED.minusDays(1).toString(),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
        assertEquals(LOADED, read(dataFile.toString()));
    }

    @Test
    public void StartUp_DownloadUnreadable_LeavesTheDataFile()
        throws Exception {
        assertStartUp(UNREADABLE, AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR);
        assertEquals(LOADED, read(dataFile.toString()));
    }

    /**
     * A data file whose header cannot be read gives nothing to compare with.
     */
    @Test
    public void StartUp_DataFileUnreadable_DownloadReplacesIt()
        throws Exception {
        writeUnreadable(0);
        assertStartUp(LOADED.minusDays(1).toString(),
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
        assertEquals(LOADED.minusDays(1), read(dataFile.toString()));
    }

    /**
     * A data file that cannot be opened is not replaced.
     */
    @Test
    public void StartUp_DataFileCannotBeOpened_NotReplaced() throws Exception {
        FileWrapper locked = mock(FileWrapper.class);
        doThrow(new IOException("In use")).when(locked).checkReadable();
        doReturn(locked).when(fileWrapperFactory).build(dataFile.toString());
        assertStartUp(LOADED.plusDays(1).toString(),
            AutoUpdateStatus.AUTO_UPDATE_REFRESH_FAILED);
        assertEquals(LOADED, read(dataFile.toString()));
    }

    /**
     * The warning that the engine uses its local data is not written where
     * the data file cannot be opened, as the engine then fails to load it.
     */
    @Test
    public void StartUp_DataFileCannotBeOpened_NoWarning() throws Exception {
        file = startUpFile();
        assertEquals(1, warningsOfFailedStartUp().size());

        FileWrapper locked = mock(FileWrapper.class);
        doThrow(new IOException("In use")).when(locked).checkReadable();
        doReturn(locked).when(fileWrapperFactory).build(dataFile.toString());
        file = startUpFile();
        assertEquals(Collections.emptyList(), warningsOfFailedStartUp());
    }

    private List<String> warningsOfFailedStartUp() throws Exception {
        reported.clear();
        return eventsFrom(Level.WARN, () -> {
            try {
                assertStartUp(HttpURLConnection.HTTP_FORBIDDEN, "",
                    AutoUpdateStatus.AUTO_UPDATE_ERR_403_FORBIDDEN);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).stream().map(ILoggingEvent::getFormattedMessage)
            .collect(Collectors.toList());
    }

    /**
     * With no way to read a date before there is an engine, the download
     * replaces the data file.
     */
    @Test
    public void StartUp_NoReader_DownloadReplacesTheDataFile()
        throws Exception {
        file = startUpFile();
        file.setPublishedDateReader(null);
        assertStartUp(LOADED.minusDays(1).toString(),
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
        assertEquals(LOADED.minusDays(1), read(dataFile.toString()));
    }

    /**
     * Run the update on start-up, which comes before there is an engine, with
     * a download that holds the text given.
     */
    private void assertStartUp(String download, AutoUpdateStatus expected)
        throws Exception {
        assertStartUp(HttpURLConnection.HTTP_OK, download, expected);
    }

    private void assertStartUp(
        int response, String download, AutoUpdateStatus expected)
        throws Exception {
        if (file.getEngine() != null) {
            file = startUpFile();
        }
        configure(false);
        file.getConfiguration().setUpdateOnStartup(true);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode()).thenReturn(response);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream(
            download.getBytes(StandardCharsets.UTF_8)));

        service.registerDataFile(file);

        assertReported(expected);
    }

    private AspectEngineDataFileDefault startUpFile() {
        AspectEngineDataFileDefault result = new AspectEngineDataFileDefault();
        result.setIdentifier("default");
        result.setTempDataDirPath(directory.toString());
        result.setPublishedDateReader(path -> {
            try {
                return date(read(path));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        return result;
    }

    /**
     * As {@link #DownloadedFile_EngineGivesNoDate_Loaded}, for a file the
     * watcher finds.
     */
    @Test
    public void WatchedFile_EngineGivesNoDate_Loaded() throws Exception {
        doReturn(null).when(engine)
            .getPublishedDateFromFile(any(), anyString());
        assertWatched(LOADED, AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * With no published date known for the data in use, the file is loaded.
     */
    @Test
    public void ChangedFile_NoDateForDataInUse_Loaded() throws Exception {
        file.setDataPublishedDateTime(null);
        assertChanged(LOADED, AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * Far east of UTC, a file published later on the same day as the data
     * loaded is not loaded, as only the day counts.
     */
    @Test
    public void ChangedFile_SameDayLaterTimeEast_NotLoaded() throws Exception {
        assertChangedInZone(EAST, LOADED, LATER_HOURS,
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * Far west of UTC, a file published later on the same day as the data
     * loaded is not loaded, as only the day counts.
     */
    @Test
    public void ChangedFile_SameDayLaterTimeWest_NotLoaded() throws Exception {
        assertChangedInZone(WEST, LOADED, LATER_HOURS,
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * Far east of UTC, a file whose date is given as the start of the same
     * day in UTC is not loaded, as that is later on the same local day.
     */
    @Test
    public void ChangedFile_SameDayAtUtcMidnightEast_NotLoaded()
        throws Exception {
        assertChangedInZone(EAST, LOADED,
            Date.from(LOADED.atStartOfDay(ZoneOffset.UTC).toInstant()),
            AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * Far east of UTC, a file published on the next day is loaded.
     */
    @Test
    public void ChangedFile_NextDayEast_Loaded() throws Exception {
        assertChangedInZone(EAST, LOADED.plusDays(1), 0,
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * Far west of UTC, a file published on the next day is loaded.
     */
    @Test
    public void ChangedFile_NextDayWest_Loaded() throws Exception {
        assertChangedInZone(WEST, LOADED.plusDays(1), 0,
            AutoUpdateStatus.AUTO_UPDATE_SUCCESS);
    }

    /**
     * A check that finds no changed file and has no update URL is reported
     * as not needed.
     */
    @Test
    public void NoChangedFileNoUrl_NotNeeded() throws Exception {
        configure(false);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, NEWER_BY_MILLIS);
        file.setTempDataFilePath(tempFile.toString());

        assertEquals(AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED,
            service.checkForUpdate(engine));
        verify(engine, never()).refreshData((String) any());
        assertReported(AutoUpdateStatus.AUTO_UPDATE_NOT_NEEDED);
    }

    /**
     * The file watcher finds the data file replaced by one with the
     * published date given and a newer modification time.
     */
    private void assertWatched(LocalDate published, AutoUpdateStatus expected)
        throws Exception {
        assumeFalse(MAC_MESSAGE,
            System.getProperty("os.name").contains("Mac OS X"));
        configure(true);
        service.registerDataFile(file);
        assertNotNull("Registering sets up the file watcher", watcher.get());

        write(dataFile, published, NEWER_BY_MILLIS);
        long end = System.currentTimeMillis() + WAIT_FOR_EVENT_MILLIS;
        while (firstReported() == null && System.currentTimeMillis() < end) {
            watcher.get().run();
            Thread.sleep(RETRY_MILLIS);
        }

        assertLoaded(published, expected);
        assertEquals(expected, firstReported());
    }

    /**
     * A programmatic check downloads a file with the published date given.
     * Polling makes the same check on a timer.
     */
    private void assertDownloaded(
        LocalDate published,
        AutoUpdateStatus expected) throws Exception {
        configure(false);
        file.getConfiguration().setDataUpdateUrl(UPDATE_URL);
        when(connection.getResponseCode())
            .thenReturn(HttpURLConnection.HTTP_OK);
        when(connection.getInputStream()).thenReturn(new ByteArrayInputStream(
            published.toString().getBytes(StandardCharsets.UTF_8)));

        assertEquals(expected, service.checkForUpdate(engine));

        assertLoaded(published, expected);
        assertEquals("The data file is replaced only by a later file",
            expected == AutoUpdateStatus.AUTO_UPDATE_SUCCESS ? published : LOADED,
            read(dataFile.toString()));
        assertReported(expected);
    }

    /**
     * A programmatic check finds the data file newer than the temporary
     * copy the engine uses, and holding the published date given.
     */
    private void assertChanged(
        LocalDate published,
        AutoUpdateStatus expected) throws Exception {
        configure(false);
        Path tempFile = directory.resolve("temp.dat");
        write(tempFile, LOADED, 0);
        file.setTempDataFilePath(tempFile.toString());
        write(dataFile, published, NEWER_BY_MILLIS);

        assertEquals(expected, service.checkForUpdate(engine));

        assertLoaded(published, expected);
        assertReported(expected);
    }

    /**
     * As {@link #assertChanged}, with the time zone given as the default and
     * the engine giving the file's published date the hours given after the
     * start of its day in that zone.
     */
    private void assertChangedInZone(
        String zone,
        LocalDate published,
        int hours,
        AutoUpdateStatus expected) throws Exception {
        assertChangedInZone(zone, published, Date.from(
            published.atStartOfDay(ZoneId.of(zone))
                .plusHours(hours).toInstant()), expected);
    }

    /**
     * As {@link #assertChanged}, with the time zone given as the default and
     * the engine giving the published date given for the file.
     */
    private void assertChangedInZone(
        String zone,
        LocalDate published,
        Date fileDate,
        AutoUpdateStatus expected) throws Exception {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            file.setDataPublishedDateTime(date(LOADED));
            doReturn(fileDate).when(engine)
                .getPublishedDateFromFile(any(), anyString());
            assertChanged(published, expected);
        }
        finally {
            TimeZone.setDefault(original);
        }
    }

    private void watch() throws Exception {
        assumeFalse(MAC_MESSAGE,
            System.getProperty("os.name").contains("Mac OS X"));
        configure(true);
        service.registerDataFile(file);
        assertNotNull("Registering sets up the file watcher", watcher.get());
    }

    private void runWatcherUntilReported(int checks) throws Exception {
        long end = System.currentTimeMillis() + WAIT_FOR_EVENT_MILLIS;
        while (reportedCount() < checks && System.currentTimeMillis() < end) {
            watcher.get().run();
            Thread.sleep(RETRY_MILLIS);
        }
        assertEquals("The number of checks reported", checks, reportedCount());
    }

    private void runWatcherUntilReportedAs(AutoUpdateStatus last)
        throws Exception {
        long end = System.currentTimeMillis() + WAIT_FOR_EVENT_MILLIS;
        while (lastReported() != last && System.currentTimeMillis() < end) {
            watcher.get().run();
            Thread.sleep(RETRY_MILLIS);
        }
        assertEquals(last, lastReported());
    }

    private AutoUpdateStatus lastReported() {
        synchronized (reported) {
            return reported.isEmpty() ? null :
                reported.get(reported.size() - 1);
        }
    }

    /**
     * The method that takes nowhere to send an error logs it, and gives its
     * caller the status.
     */
    private void assertHeaderErrorLogged() {
        List<ILoggingEvent> errors = errorsFrom(() ->
            assertEquals(AutoUpdateStatus.AUTO_UPDATE_UNKNOWN_ERROR,
                service.checkForUpdate(engine)));
        assertEquals(1, errors.size());
        assertEquals("Error during check for data update",
            errors.get(0).getFormattedMessage());
        assertHeaderMessage(errors.get(0).getThrowableProxy().getMessage());
    }

    /**
     * The one error a failed check gives its caller. Nothing is logged at
     * Error, and the check is reported once with the status returned.
     */
    private Exception errorGivenToCaller(AutoUpdateStatus expected) {
        List<Exception> given = new ArrayList<>();
        List<ILoggingEvent> logged = errorsFrom(() ->
            assertEquals(expected,
                service.checkForUpdate(engine, null, given::add)));
        assertTrue("Nothing is logged at Error", logged.isEmpty());
        assertEquals("The caller has one error", 1, given.size());
        assertReported(expected);
        return given.get(0);
    }

    private void assertHeaderMessage(String message) {
        assertTrue(message, message.startsWith("An error occurred when " +
            "reading the header of a new data file for engine '"));
        assertTrue(message, message.endsWith("' after " +
            DataUpdateServiceDefault.REFRESH_TRIES + " tries."));
    }

    /**
     * What the service logs at Error while the task runs.
     */
    private static List<ILoggingEvent> errorsFrom(Runnable task) {
        return eventsFrom(Level.ERROR, task);
    }

    private static List<ILoggingEvent> eventsFrom(Level level, Runnable task) {
        Logger logger = (Logger) LoggerFactory.getLogger(
            DataUpdateServiceDefault.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            task.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream()
            .filter(event -> event.getLevel() == level)
            .collect(Collectors.toList());
    }

    private int reportedCount() {
        synchronized (reported) {
            return reported.size();
        }
    }

    private void writeUnreadable(long laterMillis) throws IOException {
        Files.write(dataFile, UNREADABLE.getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(dataFile, FileTime.fromMillis(
            System.currentTimeMillis() + laterMillis));
    }

    private void assertNotLoadedAfterTries() {
        verify(engine, times(DataUpdateServiceDefault.REFRESH_TRIES))
            .getPublishedDateFromFile(any(), anyString());
        verify(engine, never()).refreshData((String) any());
        assertEquals("The loaded data is left as it is",
            date(LOADED), file.getDataPublishedDateTime());
    }

    private void assertLoaded(LocalDate published, AutoUpdateStatus expected) {
        if (expected == AutoUpdateStatus.AUTO_UPDATE_SUCCESS) {
            verify(engine, times(1)).refreshData((String) any());
            assertEquals(date(published), file.getDataPublishedDateTime());
        } else {
            verify(engine, never()).refreshData((String) any());
            assertEquals("The loaded data is left as it is",
                date(LOADED), file.getDataPublishedDateTime());
        }
    }

    private void assertReported(AutoUpdateStatus expected) {
        synchronized (reported) {
            assertEquals("The check is reported once", 1, reported.size());
            assertEquals(expected, reported.get(0));
        }
    }

    private AutoUpdateStatus firstReported() {
        synchronized (reported) {
            return reported.isEmpty() ? null : reported.get(0);
        }
    }

    private void configure(boolean watching) {
        DataFileConfigurationDefault config = new DataFileConfigurationDefault();
        config.setAutomaticUpdatesEnabled(false);
        config.setFileSystemWatcherEnabled(watching);
        config.setDecompressContent(false);
        config.setVerifyMd5(false);
        config.setDataFilePath(dataFile.toString());
        file.setConfiguration(config);
    }

    /**
     * Keeps the watcher's task and the timer's for the test to run itself.
     */
    private FutureFactory futureFactory() {
        FutureFactory futureFactory = mock(FutureFactory.class);
        when(futureFactory.schedule(any(Runnable.class), anyLong()))
            .then(invocation -> {
                timer.set((Runnable) invocation.getArgument(0));
                return mock(ScheduledFuture.class);
            });
        when(futureFactory.scheduleRepeating(any(Runnable.class), anyLong()))
            .then(invocation -> {
                watcher.set((Runnable) invocation.getArgument(0));
                return mock(ScheduledFuture.class);
            });
        return futureFactory;
    }

    /**
     * Write a file holding the published date, modified the time given
     * after now.
     */
    private static void write(Path path, LocalDate published, long laterMillis)
        throws IOException {
        Files.write(path, published.toString().getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(path, FileTime.fromMillis(
            System.currentTimeMillis() + laterMillis));
    }

    private static LocalDate read(String path) throws IOException {
        return LocalDate.parse(new String(
            Files.readAllBytes(new File(path).toPath()),
            StandardCharsets.UTF_8));
    }

    private static Date date(LocalDate value) {
        return Date.from(value.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }
}
