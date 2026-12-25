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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectDataBase;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaDataDefault;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The element writes IsCrawler into the device Element Data, so a Pipeline
 * that holds it refuses a results cache on an engine under the device key,
 * set before the Pipeline is built or after, alone or in a parallel group.
 * Each request then keeps its own device Element Data, and a request with
 * no signature reads the engine's own IsCrawler. The element refuses the
 * cache itself, so an engine that makes no check of its own is refused
 * too.
 * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/features/caching.md?plain=1#L132-L146">Caching</a>
 */
public class ResultsCacheTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String DESKTOP_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/143.0.0.0 Safari/537.36";

    private static final int CACHE_SIZE = 100;

    /** The device Element Data of a {@link DeviceEngine}. */
    public static final class DeviceData extends AspectDataBase {
        DeviceData(
            Logger logger,
            FlowData flowData,
            AspectEngine<? extends AspectData,
                ? extends AspectPropertyMetaData> engine) {
            super(logger, flowData, engine);
        }
    }

    /**
     * An engine a user writes under the device key, which gives IsCrawler
     * false for every request and can take a results cache.
     */
    public static class DeviceEngine
        extends AspectEngineBase<DeviceData, AspectPropertyMetaData> {

        private List<AspectPropertyMetaData> properties;

        DeviceEngine() {
            super(LoggerFactory.getLogger(DeviceEngine.class),
                (flowData, element) -> new DeviceData(
                    LoggerFactory.getLogger(DeviceData.class),
                    flowData,
                    (DeviceEngine) element));
        }

        @Override
        protected Class<DeviceData> getDataType() {
            return DeviceData.class;
        }

        @Override
        public synchronized List<AspectPropertyMetaData> getProperties() {
            if (properties == null) {
                properties = Collections.singletonList(
                    new AspectPropertyMetaDataDefault("IsCrawler", this, "",
                        Boolean.class, new ArrayList<String>(), true));
            }
            return properties;
        }

        @Override
        public String getDataSourceTier() {
            return "test";
        }

        @Override
        public String getElementDataKey() {
            return "device";
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.singletonList("header.user-agent"),
                String.CASE_INSENSITIVE_ORDER);
        }

        @Override
        protected void processEngine(FlowData data, DeviceData device) {
            device.put("IsCrawler", new AspectPropertyValueDefault<>(false));
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * A {@link DeviceEngine} whose addPipeline does not call the base, so
     * the engine makes no check of its own when it is added.
     */
    public static final class OwnAddPipeline extends DeviceEngine {
        @Override
        public void addPipeline(Pipeline pipeline) {
        }
    }

    /**
     * A {@link DeviceEngine} that answers hasResultsCache as an engine
     * built with an older pipeline.engines does, where the method does not
     * exist. Declaring the method is also what a subclass written before
     * it existed may have done.
     */
    public static final class OlderEngines extends DeviceEngine {
        @Override
        public boolean hasResultsCache() {
            throw new NoSuchMethodError("hasResultsCache");
        }
    }

    private static FlowCacheDefault cache() {
        return new FlowCacheDefault(new CacheConfiguration(CACHE_SIZE));
    }

    private static Pipeline build(DeviceEngine engine, boolean parallel)
        throws Exception {
        FakeHttpClient http = new FakeHttpClient();
        PipelineBuilder builder = new PipelineBuilder(LOGGERS);
        if (parallel) {
            builder.addFlowElementsParallel(new FlowElement<?, ?>[] {
                engine, new SourceElement("ip", Collections.emptyMap())});
        } else {
            builder.addFlowElement(engine);
        }
        return builder
            .addFlowElement(new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(http)
                .setHostResolver(http::resolve)
                .setClock(() -> Instant.ofEpochSecond(1735689700L))
                .build())
            .setAutoCloseElements(true)
            .build();
    }

    /** IsCrawler and the device Element Data of one request. */
    private static final class Result {
        final Object isCrawler;
        final ElementData device;

        Result(Object isCrawler, ElementData device) {
            this.isCrawler = isCrawler;
            this.device = device;
        }
    }

    /**
     * Process a request with the same User-Agent each time, with or without
     * a Web Bot Auth signature. The signature has expired, so it is Invalid
     * and no key directory is fetched, and it is still a Web Bot Auth
     * signature.
     */
    private static Result process(Pipeline pipeline, boolean signed)
        throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", DESKTOP_CHROME);
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            if (signed) {
                RequestSigner.Options options = new RequestSigner.Options();
                options.expires = options.created + 10;
                RequestSigner.Signed signature = RequestSigner.sign(options);
                data.addEvidence("header.signature", signature.signature);
                data.addEvidence("header.signature-input",
                    signature.signatureInput);
                data.addEvidence("header.signature-agent",
                    signature.signatureAgent);
            }
            data.process();
            ElementData device = data.get("device");
            AspectPropertyValue<?> value =
                (AspectPropertyValue<?>) device.get("IsCrawler");
            return new Result(value.getValue(), device);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void cacheSetBeforeBuild_IsRefusedByBuild(boolean parallel)
        throws Exception {
        DeviceEngine engine = new DeviceEngine();
        engine.setCache(cache());
        PipelineConfigurationException e = assertThrows(
            PipelineConfigurationException.class,
            () -> build(engine, parallel).close());
        assertTrue(e.getMessage().contains("'device'"), e.getMessage());
        assertEquals(0, engine.getPipelines().size(),
            "The engine kept the Pipeline that did not build.");
    }

    @Test
    public void engineFromAnOlderEnginesRelease_IsRefusedByTheElement()
        throws Exception {
        PipelineConfigurationException e = assertThrows(
            PipelineConfigurationException.class,
            () -> build(new OlderEngines(), false).close());
        assertTrue(e.getMessage().contains("'device'"), e.getMessage());
        assertTrue(e.getMessage().contains("older than"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void engineWithNoCheckOfItsOwn_IsRefusedByTheElement(
        boolean parallel) throws Exception {
        DeviceEngine engine = new OwnAddPipeline();
        engine.setCache(cache());
        PipelineConfigurationException e = assertThrows(
            PipelineConfigurationException.class,
            () -> build(engine, parallel).close());
        assertTrue(e.getMessage().contains("'device'"), e.getMessage());
        assertTrue(e.getMessage().contains("agent signature element"),
            e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void cacheSetAfterBuild_IsRefusedAndEachRequestKeepsItsOwnData(
        boolean parallel) throws Exception {
        DeviceEngine engine = new DeviceEngine();
        try (Pipeline pipeline = build(engine, parallel)) {
            PipelineConfigurationException e = assertThrows(
                PipelineConfigurationException.class,
                () -> engine.setCache(cache()));
            assertTrue(e.getMessage().contains("'device'"), e.getMessage());
            Result signed = process(pipeline, true);
            Result unsigned = process(pipeline, false);
            assertEquals(true, signed.isCrawler);
            assertEquals(false, unsigned.isCrawler,
                "The request with no signature did not read the engine's " +
                    "own IsCrawler.");
            assertNotSame(signed.device, unsigned.device);
        }
    }

    @Test
    public void noCache_EachRequestKeepsItsOwnData() throws Exception {
        try (Pipeline pipeline = build(new DeviceEngine(), false)) {
            Result signed = process(pipeline, true);
            Result unsigned = process(pipeline, false);
            assertEquals(true, signed.isCrawler);
            assertEquals(false, unsigned.isCrawler);
            assertNotSame(signed.device, unsigned.device);
        }
    }
}
