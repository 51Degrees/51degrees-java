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

package fiftyone.devicedetection;

import fiftyone.devicedetection.hash.engine.onpremise.flowelements.DeviceDetectionHashEngine;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.ConfigHashSwig;
import fiftyone.devicedetection.shared.testhelpers.TestFileUtils;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.configuration.DataFileConfiguration;
import fiftyone.pipeline.engines.data.AspectEngineDataFile;
import fiftyone.pipeline.engines.data.DataUpdateUrlFormatter;
import fiftyone.pipeline.engines.fiftyone.data.FiftyOneDataFileDefault;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.ShareUsageElement;
import fiftyone.pipeline.engines.services.DataUpdateServiceDefault;
import fiftyone.pipeline.util.FileFinder;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class DeviceDetectionOnPremisePipelineBuilderTest {

    private static final String HASH_DATA_FILE_NAME = TestFileUtils.getHashFileName();
    private DeviceDetectionOnPremisePipelineBuilder builder;
    private File datafile = FileFinder.getFilePath(HASH_DATA_FILE_NAME);
    private ILoggerFactory loggerFactory;
    private Logger logger;

    @Before
    public void setup() throws Exception {
        loggerFactory = mock(ILoggerFactory.class);
        logger = mock(Logger.class);
        when(loggerFactory.getLogger(anyString())).thenReturn(logger);
        builder = new DeviceDetectionPipelineBuilder(loggerFactory)
                .useOnPremise(datafile.getAbsolutePath(), false)
                .setAutoUpdate(false)
                .setShareUsage(false);
    }

    private DeviceDetectionHashEngine getEngine(Pipeline pipeline) {
        return (DeviceDetectionHashEngine) pipeline.getFlowElements().get(0);
    }

    private DataFileConfiguration getDataFileConfiguration(Pipeline pipeline) {
        DeviceDetectionHashEngine engine = getEngine(pipeline);
        List<AspectEngineDataFile> engineDataFiles = engine.getDataFiles();
        FiftyOneDataFileDefault fiftyOneDataFileDefault = (FiftyOneDataFileDefault) engineDataFiles.get(0);
        return fiftyOneDataFileDefault.getConfiguration();
    }

    private ConfigHashSwig getConfigHashSwig(Pipeline pipeline) throws NoSuchFieldException, IllegalAccessException {
        DeviceDetectionHashEngine engine = getEngine(pipeline);
        Field configSwigField = engine.getClass().getDeclaredField("config");
        configSwigField.setAccessible(true);
        return (ConfigHashSwig) configSwigField.get(engine);
    }

    @Test
    public void setFilename_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setFilename(HASH_DATA_FILE_NAME, true)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(HASH_DATA_FILE_NAME, dataFileConfiguration.getDataFilePath());
            assertTrue(dataFileConfiguration.getCreateTempDataCopy());
        }
    }

    @Test
    public void setFilename_DatExtension_ExceptionThrown() {
        try {
            builder.setFilename(HASH_DATA_FILE_NAME.replace(".hash", ".dat"), true);
            fail();
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("The Pattern data format data"));
        }
    }

    @Test
    public void setFilename_OtherExtension_ExceptionThrown() {
        try {
            builder.setFilename(HASH_DATA_FILE_NAME.replace(".hash", ".any"), true);
            fail();
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("Unrecognized filename."));
        }
    }

    @Test
    public void setEngineData_PropertyPropagatedToDataFileConfiguration() throws Exception {
        byte[] data = Files.readAllBytes(datafile.toPath());
        try (Pipeline pipeline = new DeviceDetectionPipelineBuilder(loggerFactory)
                .useOnPremise(new byte[]{})
                .setEngineData(data)
                .setAutoUpdate(false)
                .setShareUsage(false)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(data, dataFileConfiguration.getData());
        }
    }

    @Test
    public void setEngineData_FilenameIsSet_PropertyNotPropagated() throws Exception {
        byte[] data = Files.readAllBytes(datafile.toPath());
        try (Pipeline pipeline = builder
                .setEngineData(data)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertNull(dataFileConfiguration.getData());
        }
    }

    @Test
    public void setShareUsage_False_SharedFlowElementNotAdded() throws Exception {
        try (Pipeline pipeline = new DeviceDetectionPipelineBuilder(loggerFactory)
                .useOnPremise(datafile.getAbsolutePath(), false)
                .setAutoUpdate(false)
                .setShareUsage(false)
                .build()) {
            List<FlowElement<?, ?>> flowElements = pipeline.getFlowElements();
            assertEquals(1, flowElements.size());
            assertFalse(flowElements.get(0) instanceof ShareUsageElement);
        }
    }

    @Test
    public void setShareUsage_True_SharedFlowElementAdded() throws Exception {
        try (Pipeline pipeline = new DeviceDetectionPipelineBuilder(loggerFactory)
                .useOnPremise(datafile.getAbsolutePath(), false)
                .setAutoUpdate(false)
                .setShareUsage(true)
                .build()) {
            List<FlowElement<?, ?>> flowElements = pipeline.getFlowElements();
            assertEquals(2, flowElements.size());
            // Usage sharing is the last Flow Element.
            assertTrue(flowElements.get(flowElements.size() - 1)
                instanceof ShareUsageElement);
        }
    }

    /**
     * An element the caller adds after turning usage sharing on still goes
     * before usage sharing, which the builder adds when it builds.
     */
    @Test
    public void setShareUsage_True_ElementAddedAfter_ShareUsageLast()
        throws Exception {
        try (Pipeline pipeline = new DeviceDetectionPipelineBuilder(loggerFactory)
                .useOnPremise(datafile.getAbsolutePath(), false)
                .setAutoUpdate(false)
                .setShareUsage(true)
                .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
                .build()) {
            List<FlowElement<?, ?>> flowElements = pipeline.getFlowElements();
            assertEquals(3, flowElements.size());
            assertTrue(flowElements.toString(),
                flowElements.get(flowElements.size() - 1)
                    instanceof ShareUsageElement);
        }
    }

    @Test
    public void setAutoUpdate_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setAutoUpdate(true)
                .setDataUpdateLicenseKey("licence_key")
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertTrue(dataFileConfiguration.getAutomaticUpdatesEnabled());
        }
    }

    @Test
    public void setDataFileSystemWatcher_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setDataFileSystemWatcher(true)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertTrue(dataFileConfiguration.getFileSystemWatcherEnabled());
        }
    }

    @Test
    public void setDataUpdateService_RegisterDataFileTriggered() throws Exception {
        DataUpdateServiceDefault dataUpdateServiceDefault = mock(DataUpdateServiceDefault.class);
        builder
            .setAutoUpdate(true)
            .setDataUpdateLicenseKey("licence_key")
            .setDataUpdateService(dataUpdateServiceDefault)
            .build()
            .close();
        verify(dataUpdateServiceDefault).registerDataFile(any());
    }

    @Test
    public void setDataUpdateOnStartup_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setDataUpdateOnStartup(true)
                .setDataUpdateLicenseKey("licence_key")
                .setDataUpdateService(mock(DataUpdateServiceDefault.class))
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertTrue(dataFileConfiguration.getUpdateOnStartup());
        }
    }

    @Test
    public void setUpdatePollingInterval_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUpdatePollingInterval(10)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(10, dataFileConfiguration.getPollingIntervalSeconds());
        }
    }

    @Test
    public void setUpdatePollingIntervalMillis_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUpdatePollingIntervalMillis(10000)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(10, dataFileConfiguration.getPollingIntervalSeconds());
        }
    }

    @Test
    public void setUpdateRandomisationMax_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUpdateRandomisationMax(123)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(123, dataFileConfiguration.getMaxRandomisationSeconds());
        }
    }

    @Test
    public void setUpdateRandomisationMaxMillis_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUpdateRandomisationMaxMillis(123000)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(123, dataFileConfiguration.getMaxRandomisationSeconds());
        }
    }

    @Test
    public void setDataUpdateLicenseKey_PropertyPropagatedToDataFileConfiguration() throws Exception {
        String key = "licence_key";
        try (Pipeline pipeline = builder
                .setDataUpdateLicenseKey(key)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertTrue(dataFileConfiguration.getDataUpdateLicenseKeys().contains(key));
        }
    }

    @Test
    public void setConcurrency_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setConcurrency(4)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertEquals(4, swig.getConcurrency());
        }
    }

    /** A concurrency of 1 reaches the engine like any other. */
    @Test
    public void setConcurrency_One_PropagatedToSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setConcurrency(1)
                .build()) {
            assertEquals(1, getConfigHashSwig(pipeline).getConcurrency());
        }
    }

    @Test
    public void setDifference_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setDifference(123)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertEquals(123, swig.getDifference());
        }
    }

    @Test
    public void setAllowUnmatched_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setAllowUnmatched(true)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertTrue(swig.getAllowUnmatched());
        }
    }

    @Test
    public void setDrift_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setDrift(123)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertEquals(123, swig.getDrift());
        }
    }

    @Test
    public void setUsePerformanceGraph_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUsePerformanceGraph(true)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertTrue(swig.getUsePerformanceGraph());
        }
    }

    @Test
    public void setUsePredictiveGraph_PropertyPropagatedSwigConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setUsePredictiveGraph(true)
                .build()) {
            ConfigHashSwig swig = getConfigHashSwig(pipeline);
            assertTrue(swig.getUsePredictiveGraph());
        }
    }

    @Test
    public void setDataUpdateUrl_PropertyPropagatedToDataFileConfiguration() throws Exception {
        String url = "https://update.me.com";
        try (Pipeline pipeline = builder
                .setDataUpdateUrl(url)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(url, dataFileConfiguration.getDataUpdateUrl());
        }
    }

    @Test
    public void setDataUpdateVerifyMd5_PropertyPropagatedToDataFileConfiguration() throws Exception {
        try (Pipeline pipeline = builder
                .setDataUpdateVerifyMd5(true)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertTrue(dataFileConfiguration.getVerifyMd5());
        }
    }

    @Test
    public void setDataUpdateUrlFormatter_PropertyPropagatedToDataFileConfiguration() throws Exception {
        DataUpdateUrlFormatter urlFormatter = mock(DataUpdateUrlFormatter.class);
        try (Pipeline pipeline = builder
                .setDataUpdateUrlFormatter(urlFormatter)
                .build()) {
            DataFileConfiguration dataFileConfiguration = getDataFileConfiguration(pipeline);
            assertEquals(urlFormatter, dataFileConfiguration.getUrlFormatter());
        }
    }
}