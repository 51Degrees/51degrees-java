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

package fiftyone.ipintelligence.examples.console;

import fiftyone.ipintelligence.examples.shared.DataFileHelper;
import fiftyone.ipintelligence.examples.shared.EvidenceHelper;
import fiftyone.ipintelligence.examples.shared.ExampleProcess;
import org.junit.Test;

import java.io.File;
import java.util.Collections;

import static fiftyone.ipintelligence.examples.shared.DataFileHelper.ENTERPRISE_DATA_FILE_REL_PATH;
import static fiftyone.ipintelligence.examples.shared.DataFileHelper.LITE_DATA_FILE_REL_PATH;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

public class SuspiciousOnPremTest {

    /**
     * How the message that stops an example on a free data file ends, up to
     * the tags each example adds.
     */
    private static final String CONTACT_US = "so the example stops here. " +
            "Contact us for a copy of the Enterprise data file at " +
            "https://51degrees.com/contact-us?";

    @Test
    public void suspiciousOnPremTest() throws Exception {
        String dataFile = findDataFile();
        if (stopsOnFreeDataFile(SuspiciousOnPrem.class, dataFile)) {
            return;
        }
        SuspiciousOnPrem.run(dataFile,
                EvidenceHelper.setUpEvidence(), System.out);
    }

    /**
     * Finds the Enterprise data file, or the free Lite one where there is
     * none, which is downloaded where it is missing. Skips the test where
     * there is neither. The file that
     * {@link DataFileHelper#IPI_PATH_VARIABLE} names comes before both.
     * @return the full path of the file
     */
    static String findDataFile() {
        String dataFile = DataFileHelper.findAvailableDataFile(
                ENTERPRISE_DATA_FILE_REL_PATH, LITE_DATA_FILE_REL_PATH);
        assumeTrue("Skipping test, no IP Intelligence data file found",
                dataFile != null);
        return new File(dataFile).getAbsolutePath();
    }

    /**
     * On a free data file, which has none of the location properties, runs
     * the example and checks that it stops and says where to ask for the
     * Enterprise data file.
     * @return true if the data file is a free one
     */
    static boolean stopsOnFreeDataFile(Class<?> example, String dataFile)
            throws Exception {
        if (DataFileHelper.getDatafileMetaData(dataFile).isFree() == false) {
            return false;
        }
        ExampleProcess.Result result = ExampleProcess.runWith(
                example, Collections.emptyMap(), dataFile);
        assertEquals(result.output, 0, result.exitCode);
        assertTrue(result.output, result.output.contains(CONTACT_US));
        return true;
    }
}
