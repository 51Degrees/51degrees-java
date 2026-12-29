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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.ElementDataSharer;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.net.MalformedURLException;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The Cloud Request Engine keeps its results cache in a Pipeline that holds
 * a Flow Element writing into the device Element Data, because no Flow
 * Element writes the Cloud Request Engine's own Element Data.
 */
public class CloudRequestEngineSharedCacheTests
    extends CloudRequestEngineTestsBase {

    private static final int CACHE_SIZE = 10;

    public CloudRequestEngineSharedCacheTests() throws MalformedURLException {
        super();
    }

    /** The Element Data of a {@link DeviceWriter}. */
    private static final class WriterData extends ElementDataBase {
        WriterData(FlowData flowData) {
            super(LoggerFactory.getLogger(WriterData.class), flowData);
        }
    }

    /** A Flow Element that writes into the device Element Data. */
    private static final class DeviceWriter
        extends FlowElementBase<WriterData, ElementPropertyMetaData>
        implements ElementDataSharer {

        DeviceWriter() {
            super(LoggerFactory.getLogger(DeviceWriter.class),
                (flowData, element) -> new WriterData(flowData));
        }

        @Override
        public List<String> getSharedElementDataKeys() {
            return Collections.singletonList("device");
        }

        @Override
        public String getElementDataKey() {
            return "writer";
        }

        @Override
        protected Class<WriterData> getDataType() {
            return WriterData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.<String>emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        protected void processInternal(FlowData data) {
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * Process two requests with the same Evidence, then check that only the
     * first reached the cloud service.
     */
    private void assertSecondServedFromCache(Pipeline pipeline)
        throws Exception {
        for (int i = 0; i < 2; i++) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                data.process();
                data.get(CloudRequestData.class).getJsonResponse();
            }
        }
        verify(httpClient, times(1)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false &&
                c.getURL().getPath().endsWith("evidencekeys") == false),
            any(),
            any());
    }

    @Test
    public void cacheSetBeforeBuild_BuildsAndIsUsed() throws Exception {
        configureMockedClient();
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .setCacheSize(CACHE_SIZE)
                .build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .addFlowElement(new DeviceWriter())
                .build()) {
            assertSecondServedFromCache(pipeline);
        }
    }

    @Test
    public void cacheSetAfterBuild_IsKeptAndUsed() throws Exception {
        configureMockedClient();
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .addFlowElement(new DeviceWriter())
                .build()) {
            engine.setCache(new FlowCacheDefault(
                new CacheConfiguration(CACHE_SIZE)));
            assertSecondServedFromCache(pipeline);
        }
    }
}
