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

package fiftyone.devicedetection.hash.engine.onpremise.flowelements;

import fiftyone.devicedetection.hash.engine.onpremise.TestsBase;
import fiftyone.devicedetection.shared.testhelpers.TestFileUtils;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.fiftyone.data.FiftyOneAspectPropertyMetaData;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.util.Iterator;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The list of properties the engine gives belongs to the data set it was
 * read from.
 */
public class PropertyListTests extends TestsBase {

    @Before
    public void init() throws Exception {
        testInitialize(Constants.PerformanceProfiles.HighPerformance);
    }

    @After
    public void cleanup() {
        testCleanup();
    }

    /**
     * The engine gives one list for a data set, and another once the data is
     * refreshed. The first keeps its properties.
     */
    @Test
    public void Properties_AfterRefresh_NewList() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        List<FiftyOneAspectPropertyMetaData> first = engine.getProperties();
        assertSame(first, engine.getProperties());
        int count = first.size();
        Iterator<FiftyOneAspectPropertyMetaData> reader = first.iterator();
        String name = reader.next().getName();

        engine.refreshData(engine.getDataFileMetaData().getIdentifier());
        List<FiftyOneAspectPropertyMetaData> second = engine.getProperties();

        assertNotSame(first, second);
        assertEquals(name, second.get(0).getName());
        assertEquals(count, second.size());
        int read = 1;
        while (reader.hasNext()) {
            reader.next();
            read++;
        }
        assertEquals(count, read);
    }

    /**
     * A closed engine gives an empty list. One it gave before keeps its
     * properties.
     */
    @Test
    public void Properties_AfterClose_Empty() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        List<FiftyOneAspectPropertyMetaData> first = engine.getProperties();
        int count = first.size();

        engine.close();

        assertTrue(count > 0);
        assertEquals(count, first.size());
        assertTrue(engine.getProperties().isEmpty());
    }

    /**
     * An engine closed before anything asked it for its properties gives an
     * empty list too.
     */
    @Test
    public void Properties_FirstAskedAfterClose_Empty() throws Exception {
        // Building a pipeline asks for them, so this one is in no pipeline.
        DeviceDetectionHashEngine engine =
            new DeviceDetectionHashEngineBuilder(
                LoggerFactory.getILoggerFactory(), null)
                .setAutoUpdate(false)
                .build(TestFileUtils.getHashFile().toString(), false);

        engine.close();

        assertTrue(engine.getProperties().isEmpty());
    }
}
