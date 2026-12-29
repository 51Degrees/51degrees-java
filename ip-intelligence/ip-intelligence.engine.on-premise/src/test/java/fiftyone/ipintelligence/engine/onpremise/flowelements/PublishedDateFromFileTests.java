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

package fiftyone.ipintelligence.engine.onpremise.flowelements;

import fiftyone.ipintelligence.engine.onpremise.TestsBase;
import fiftyone.pipeline.engines.Constants;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Date;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * The engine reads the published date from the header of a data file it has
 * not loaded, so the data update service can tell whether the file is later
 * than the data loaded.
 */
public class PublishedDateFromFileTests extends TestsBase {

    private static final int HEADER_BYTES = 4096;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Before
    public void init() throws Exception {
        testInitialize(Constants.PerformanceProfiles.LowMemory);
    }

    @After
    public void cleanup() {
        testCleanup();
    }

    /**
     * The date in the header of the file is the one the engine gives once
     * it has loaded the file.
     */
    @Test
    public void SameFile_SameDateAsLoaded() {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        String path = engine.getDataFileMetaData().getDataFilePath();
        assertEquals(engine.getDataFilePublishedDate(),
            engine.getPublishedDateFromFile(null, path));
        assertEquals(
            engine.getDataFileMetaData().getDataPublishedDateTime(),
            engine.getPublishedDateFromFile(null, path));
    }

    /**
     * The builder's reader, which the update on start-up uses before there is
     * an engine, gives the same date.
     */
    @Test
    public void BuildersReader_SameDateAsLoaded() {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        assertEquals(engine.getDataFilePublishedDate(),
            new IPIntelligenceOnPremiseEngineBuilder().getPublishedDateReader().apply(
                engine.getDataFileMetaData().getDataFilePath()));
    }

    /**
     * A file that is not a data file has no date to give. The data update
     * service then does not load it.
     */
    @Test
    public void NotADataFile_Throws() throws Exception {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        File file = folder.newFile("text.dat");
        Files.write(file.toPath(),
            "Not a data file".getBytes(StandardCharsets.UTF_8));
        assertThrows(RuntimeException.class,
            () -> engine.getPublishedDateFromFile(null, file.getPath()));
    }

    /**
     * A header that is cut short, or holds no date or one that is not a day
     * of the calendar, has no date to give.
     */
    @Test
    public void BrokenHeader_Throws() throws Exception {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        byte[] start = new byte[HEADER_BYTES];
        try (DataInputStream input = new DataInputStream(new FileInputStream(
            engine.getDataFileMetaData().getDataFilePath()))) {
            input.readFully(start);
        }
        int at = dateOffset(start, engine.getDataFilePublishedDate());
        File file = folder.newFile("broken.dat");

        // The part of the file kept here is enough to read the date from.
        Files.write(file.toPath(), start);
        assertEquals(engine.getDataFilePublishedDate(),
            engine.getPublishedDateFromFile(null, file.getPath()));

        byte[] noDate = start.clone();
        Arrays.fill(noDate, at, at + 4, (byte) 0);
        byte[] noSuchDay = start.clone();
        noSuchDay[at + 2] = 2;
        noSuchDay[at + 3] = 30;
        for (byte[] broken : new byte[][] {
            new byte[0], Arrays.copyOf(start, 20), noDate, noSuchDay}) {
            Files.write(file.toPath(), broken);
            assertThrows(RuntimeException.class,
                () -> engine.getPublishedDateFromFile(null, file.getPath()));
        }
    }

    /**
     * Where the header holds the published date, as two bytes for the year,
     * the lowest first, then the month and the day.
     */
    private static int dateOffset(byte[] header, Date published) {
        LocalDate day = published.toInstant()
            .atZone(ZoneId.systemDefault()).toLocalDate();
        for (int i = 0; i < 200; i++) {
            if ((header[i] & 0xFF) == (day.getYear() & 0xFF) &&
                header[i + 1] == day.getYear() >> 8 &&
                header[i + 2] == day.getMonthValue() &&
                header[i + 3] == day.getDayOfMonth()) {
                return i;
            }
        }
        throw new AssertionError("The header does not hold the date");
    }

    @Test
    public void MissingFile_Throws() {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        String path = new File(folder.getRoot(), "none.dat").getPath();
        assertThrows(RuntimeException.class,
            () -> engine.getPublishedDateFromFile(null, path));
    }
}
