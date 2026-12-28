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

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectDataBase;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import fiftyone.pipeline.engines.flowelements.CloudAspectEngineBuilderBase;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.engines.services.MissingPropertyServiceDefault;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * A cloud aspect engine takes its results from the Cloud Request Engine,
 * so the cache goes on the Cloud Request Engine. A cache given to the
 * cloud aspect engine, or to its builder, is ignored with a warning, and
 * each request gets the result made for its own evidence. See the configuration options of
 * <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/cloud-aspect-engine.md#configuration-options">cloud-aspect-engine.md</a>.
 */
public class CloudAspectEngineCacheTests extends CloudRequestEngineTestsBase {

    /** The product, and element data key, of the engine under test. */
    private static final String PRODUCT = "echo";

    private static final int CACHE_SIZE = 1000;

    /** The form field the Cloud Request Engine sends the User-Agent in. */
    private static final String USER_AGENT_FIELD = "User-Agent";

    private static final String USER_AGENT_EVIDENCE = "query.User-Agent";

    private static final String FIRST_USER_AGENT = "first";

    private static final String SECOND_USER_AGENT = "second";

    /** The text every warning holds, naming where the cache goes. */
    private static final String CACHE_GOES_ON = "CloudRequestEngineBuilder";

    private final AtomicInteger dataRequests = new AtomicInteger();

    public CloudAspectEngineCacheTests() throws MalformedURLException {
        super();
    }

    /** Element data holding the value the engine read from the response. */
    public static class EchoData extends AspectDataBase {
        private String value;

        public EchoData(
            Logger logger,
            FlowData flowData,
            AspectEngine<? extends AspectData, ? extends AspectPropertyMetaData> engine) {
            super(
                logger,
                flowData,
                engine,
                MissingPropertyServiceDefault.getInstance());
        }

        public String getValue() {
            return value;
        }

        void setValue(String value) {
            this.value = value;
        }
    }

    /**
     * A cloud aspect engine whose result is the value the cloud returned
     * for its product, so a test can tell whose result a request got.
     */
    public static class EchoEngine extends CloudAspectEngineBase<EchoData> {

        EchoEngine(final ILoggerFactory loggerFactory) {
            super(
                loggerFactory.getLogger(EchoEngine.class.getSimpleName()),
                new ElementDataFactory<EchoData>() {
                    @Override
                    public EchoData create(
                        FlowData flowData,
                        FlowElement<EchoData, ?> flowElement) {
                        return new EchoData(
                            loggerFactory.getLogger(
                                EchoData.class.getSimpleName()),
                            flowData,
                            (AspectEngine<EchoData, ?>) flowElement);
                    }
                });
        }

        @Override
        protected Class<EchoData> getDataType() {
            return EchoData.class;
        }

        @Override
        public String getElementDataKey() {
            return PRODUCT;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(new ArrayList<String>());
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }

        @Override
        protected void processCloudEngine(
            FlowData data,
            EchoData aspectData,
            String json) {
            aspectData.setValue(new JSONObject(json)
                .getJSONObject(PRODUCT)
                .getString("value"));
        }
    }

    public static class EchoEngineBuilder
        extends CloudAspectEngineBuilderBase<EchoEngineBuilder, EchoEngine> {

        EchoEngineBuilder(ILoggerFactory loggerFactory) {
            super(loggerFactory);
        }

        @Override
        protected EchoEngineBuilder self() {
            return this;
        }

        @Override
        protected EchoEngine newEngine(List<String> properties) {
            return new EchoEngine(loggerFactory);
        }

        public EchoEngine build() throws Exception {
            return buildEngine();
        }
    }

    /**
     * Stands in for the cloud service. Each response to a data request
     * gives the User-Agent the request carried as the engine's value.
     */
    @BeforeEach
    public void init() throws Exception {
        accessiblePropertiesResponse =
            "{'Products': {'echo': {'DataTier': 'tier', 'Properties': " +
            "[{'Name': 'value', 'Type': 'String', 'Category': 'Test'}]}}}";
        configureMockedClient();
        doAnswer(invocation -> {
            HttpURLConnection connection = invocation.getArgument(0);
            String path = connection.getURL().getPath();
            if (path.endsWith("properties")) {
                return accessiblePropertiesResponse;
            }
            if (path.endsWith("evidencekeys")) {
                return evidenceKeysResponse;
            }
            dataRequests.incrementAndGet();
            byte[] body = invocation.getArgument(2);
            String userAgent = null;
            for (String pair : new String(body, StandardCharsets.UTF_8)
                    .split("&")) {
                String[] parts = pair.split("=", 2);
                if (parts.length == 2 && URLDecoder.decode(
                        parts[0], "UTF-8").equals(USER_AGENT_FIELD)) {
                    userAgent = URLDecoder.decode(parts[1], "UTF-8");
                }
            }
            return new JSONObject().put(
                PRODUCT,
                new JSONObject().put("value", userAgent)).toString();
        }).when(httpClient).postData(any(), anyMap(), (byte[]) any());
    }

    /**
     * A cache given to a cloud engine builder is ignored with a warning, and
     * the engine built gives each request its own result.
     */
    @Test
    public void setCache_OnCloudEngineBuilder_IsIgnoredWithAWarning()
        throws Exception {
        EchoEngineBuilder builder = new EchoEngineBuilder(loggerFactory);

        assertSame(
            builder,
            builder.setCache(new CacheConfiguration(CACHE_SIZE)));

        assertOneCacheWarning(EchoEngineBuilder.class);
        try (Pipeline pipeline = buildPipeline(builder.build())) {
            assertEquals(FIRST_USER_AGENT, process(pipeline, FIRST_USER_AGENT));
            assertEquals(
                SECOND_USER_AGENT,
                process(pipeline, SECOND_USER_AGENT),
                "The second request gets the result for its own evidence.");
        }
    }

    /**
     * A cache given to a cloud engine is ignored with one warning however
     * often it is given, the engine never reads from or stores in it, and
     * each request gets its own result.
     */
    @Test
    public void setCache_OnCloudEngine_IsIgnoredWithOneWarning()
        throws Exception {
        EchoEngine engine = new EchoEngineBuilder(loggerFactory).build();
        FlowCache cache = mock(FlowCache.class);

        engine.setCache(cache);
        engine.setCache(cache);

        assertOneCacheWarning(EchoEngine.class);
        try (Pipeline pipeline = buildPipeline(engine)) {
            assertEquals(FIRST_USER_AGENT, process(pipeline, FIRST_USER_AGENT));
            assertEquals(
                SECOND_USER_AGENT,
                process(pipeline, SECOND_USER_AGENT),
                "The second request gets the result for its own evidence.");
        }
        verifyNoInteractions(cache);
    }

    /**
     * The cache on the Cloud Request Engine serves a repeated request
     * without asking the cloud service again, and a request with different
     * evidence still gets its own result.
     */
    @Test
    public void repeatedRequest_CacheOnCloudRequestEngine_IsServedFromIt()
        throws Exception {
        try (Pipeline pipeline = buildPipeline(
                new EchoEngineBuilder(loggerFactory).build())) {
            assertEquals(FIRST_USER_AGENT, process(pipeline, FIRST_USER_AGENT));
            assertEquals(SECOND_USER_AGENT, process(pipeline, SECOND_USER_AGENT));
            assertEquals(FIRST_USER_AGENT, process(pipeline, FIRST_USER_AGENT));
        }
        assertEquals(2, dataRequests.get(),
            "The repeated request is served from the cache.");
    }

    private Pipeline buildPipeline(EchoEngine engine) throws Exception {
        CloudRequestEngine requestEngine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .setCacheSize(CACHE_SIZE)
                .build();
        return new PipelineBuilder(loggerFactory)
            .addFlowElement(requestEngine)
            .addFlowElement(engine)
            .build();
    }

    /**
     * Exactly one warning says where the cache goes, and it names the class
     * the cache was given to.
     */
    private void assertOneCacheWarning(Class<?> given) {
        List<String> warnings = new ArrayList<>();
        for (TestLogger logger : loggerFactory.loggers) {
            for (String warning : logger.warningsLogged) {
                if (warning.contains(CACHE_GOES_ON)) {
                    warnings.add(warning);
                }
            }
        }
        assertEquals(1, warnings.size(), String.join(" | ", warnings));
        assertTrue(warnings.get(0).contains(given.getSimpleName()),
            "The warning names the class the cache was given to.");
    }

    private static String process(Pipeline pipeline, String userAgent)
        throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence(USER_AGENT_EVIDENCE, userAgent);
            data.process();
            return data.get(EchoData.class).getValue();
        }
    }
}
