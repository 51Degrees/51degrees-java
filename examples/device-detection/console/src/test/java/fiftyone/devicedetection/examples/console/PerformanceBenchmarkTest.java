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

import fiftyone.common.testhelpers.LogbackHelper;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.util.FileFinder;
import org.junit.Test;

import java.io.PrintWriter;

import static fiftyone.devicedetection.examples.console.PerformanceBenchmark.*;
import static java.util.Arrays.stream;
import static org.junit.Assume.assumeTrue;

public class PerformanceBenchmarkTest {

   /**
    * The environment variable, or the system property where that is not set,
    * that the performance step sets to true. The benchmark is measured and
    * published only there, so without it the test is skipped.
    */
   private static final String PERFORMANCE_RUN = "_51DEGREES_PERFORMANCE_RUN";

   private static boolean isPerformanceRun() {
       String value = System.getenv(PERFORMANCE_RUN);
       if (value == null || value.isEmpty()) {
           value = System.getProperty(PERFORMANCE_RUN);
       }
       return "true".equalsIgnoreCase(value);
   }

   @Test
   public void benchmarkTest() throws Exception {
       assumeTrue("Skipping test, " + PERFORMANCE_RUN + " is not true",
               isPerformanceRun());
       LogbackHelper.configureLogback(FileFinder.getFilePath("logback.xml"));
       new PerformanceBenchmark().runBenchmarks(
               // get only max performance for testing
               stream(DEFAULT_PERFORMANCE_CONFIGURATIONS)
                       .filter(c -> c.profile.equals(Constants.PerformanceProfiles.MaxPerformance))
                       .toArray(PerformanceConfiguration[]::new),
               null,
               null,
               DEFAULT_NUMBER_OF_THREADS,
               new PrintWriter(System.out,true),
               // measure only the TAC or Enterprise data file
               true);
   }
}