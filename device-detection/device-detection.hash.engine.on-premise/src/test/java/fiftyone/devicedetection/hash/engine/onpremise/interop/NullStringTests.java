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

package fiftyone.devicedetection.hash.engine.onpremise.interop;

import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.ConfigHashSwig;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.EngineHashSwig;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.RequiredPropertiesConfigSwig;
import fiftyone.devicedetection.shared.testhelpers.TestFileUtils;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

/**
 * A null given for a string the native code reads as a C string throws,
 * instead of reaching the native code as a null pointer.
 */
public class NullStringTests {

    @Test
    public void RefreshData_NullFileName_Throws() {
        File file = TestFileUtils.getHashFile();
        assertNotNull("The test needs the free Lite data file, which the " +
            "build fetches into cxx/data.", file);
        ConfigHashSwig config = new ConfigHashSwig();
        RequiredPropertiesConfigSwig required =
            new RequiredPropertiesConfigSwig();
        EngineHashSwig engine =
            new EngineHashSwig(file.getAbsolutePath(), config, required);
        try {
            assertThrows(NullPointerException.class,
                () -> engine.refreshData((String) null));
        } finally {
            engine.delete();
            required.delete();
            config.delete();
        }
    }
}
