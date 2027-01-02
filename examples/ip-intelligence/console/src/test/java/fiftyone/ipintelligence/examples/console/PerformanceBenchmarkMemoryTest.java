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
import fiftyone.pipeline.engines.Constants;
import org.junit.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.regex.Pattern;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * Checks that the performance benchmark reports the memory it uses. The
 * figures differ from one machine to another, so only their form is checked.
 */
public class PerformanceBenchmarkMemoryTest {

    @Test
    public void reportsTheMemoryInUse() throws Exception {
        String dataFile = DataFileHelper.findAvailableDataFile(
                DataFileHelper.ASN_DATA_FILE_REL_PATH);
        assumeTrue("Skipping test, no free Asn IP Intelligence data file found",
                dataFile != null);
        StringWriter output = new StringWriter();

        new PerformanceBenchmark().runBenchmarks(
                new PerformanceBenchmark.PerformanceConfiguration[]{
                        new PerformanceBenchmark.PerformanceConfiguration(
                                Constants.PerformanceProfiles.MaxPerformance,
                                false)},
                dataFile, null, 1, new PrintWriter(output, true), false);

        assertTrue(output.toString(), Pattern.compile(
                "(?m)^Memory: [\\d,]+ MB of Java heap in use, " +
                        "[\\d,]+ MB data file held outside the heap\\R")
                .matcher(output.toString()).find());
    }
}
