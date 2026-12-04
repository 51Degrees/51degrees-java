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

package fiftyone.ipintelligence.engine.onpremise.interop;

import fiftyone.ipintelligence.engine.onpremise.interop.swig.ComponentMetaDataCollectionSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.ComponentMetaDataSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.ConfigIpiSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.EngineIpiSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.MetaDataSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.PropertyMetaDataCollectionSwig;
import fiftyone.ipintelligence.engine.onpremise.interop.swig.RequiredPropertiesConfigSwig;
import org.junit.Test;

import java.io.File;

import static fiftyone.ipintelligence.shared.testhelpers.FileUtils.LITE_IPI_DATA_FILE_NAME;
import static fiftyone.pipeline.util.FileFinder.getFilePath;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Reading a native collection past its end throws a Java exception, as the
 * C++ exception that the read throws is turned into one.
 */
public class CollectionIndexTests {

    @Test
    public void PropertiesForComponent_IndexPastTheEnd_Throws() {
        File file;
        try {
            file = getFilePath(LITE_IPI_DATA_FILE_NAME);
        } catch (IllegalArgumentException e) {
            throw new AssertionError("The test needs the free Lite data " +
                "file, which the build fetches into cxx/data.", e);
        }
        ConfigIpiSwig config = new ConfigIpiSwig();
        config.setLowMemory();
        RequiredPropertiesConfigSwig required =
            new RequiredPropertiesConfigSwig();
        EngineIpiSwig engine =
            new EngineIpiSwig(file.getAbsolutePath(), config, required);
        try {
            MetaDataSwig metaData = engine.getMetaData();
            ComponentMetaDataCollectionSwig components =
                metaData.getComponents();
            ComponentMetaDataSwig component = components.getByIndex(0);
            PropertyMetaDataCollectionSwig properties =
                metaData.getPropertiesForComponent(component);
            long size = properties.getSize();
            assertTrue(size > 0);
            assertThrows(RuntimeException.class,
                () -> properties.getByIndex(size));
            properties.delete();
            component.delete();
            components.delete();
        } finally {
            engine.delete();
            required.delete();
            config.delete();
        }
    }
}
