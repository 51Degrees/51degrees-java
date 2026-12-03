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
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.Constants;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import static org.junit.Assert.assertThrows;

/**
 * A call that needs the native engine, made once the engine has been
 * closed, throws instead of reaching the native code, whose engine has been
 * freed.
 */
public class ClosedEngineTests extends TestsBase {

    private static final String ADDRESS = "116.154.188.222";

    @Before
    public void init() throws Exception {
        testInitialize(Constants.PerformanceProfiles.LowMemory);
    }

    @After
    public void cleanup() {
        testCleanup();
    }

    private static void assertRefused(String what, ThrowingRunnable call) {
        assertThrows(what, IllegalStateException.class, call);
    }

    /**
     * Every metadata method that reads the native engine throws once the
     * engine is closed.
     */
    @Test
    public void MetaData_AfterClose_Throws() throws Exception {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        engine.close();
        assertRefused("getMetaData", engine::getMetaData);
        assertRefused("getProperty",
            () -> engine.getProperty("RegisteredName"));
        assertRefused("getProfiles", engine::getProfiles);
        assertRefused("getProfile", () -> engine.getProfile(1));
        assertRefused("getComponents", engine::getComponents);
        assertRefused("getValues", engine::getValues);
        assertRefused("getValue",
            () -> engine.getValue("RegisteredName", "Unknown"));
        assertRefused("getDataFilePublishedDate",
            () -> engine.getDataFilePublishedDate(null));
        assertRefused("getDataFileUpdateAvailableTime",
            () -> engine.getDataFileUpdateAvailableTime(null));
        assertRefused("getDataSourceTier", engine::getDataSourceTier);
    }

    /**
     * Processing throws once the engine is closed.
     */
    @Test
    public void Process_AfterClose_Throws() throws Exception {
        IPIntelligenceOnPremiseEngine engine = getWrapper().getEngine();
        try (FlowData flowData = getWrapper().getPipeline().createFlowData()) {
            flowData.addEvidence("query.client-ip", ADDRESS);
            engine.close();
            assertRefused("process", () -> engine.process(flowData));
        }
    }
}
