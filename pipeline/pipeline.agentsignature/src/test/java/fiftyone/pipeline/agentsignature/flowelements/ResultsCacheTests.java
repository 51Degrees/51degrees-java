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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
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
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * An engine under the device key can have a results cache in a Pipeline that
 * holds the element. Requests that differ only in their signature are given
 * the same device Element Data, with the values the engine gave.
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
        /** How many requests the engine processed itself. */
        int processed;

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
            processed++;
            device.put("IsCrawler", new AspectPropertyValueDefault<>(false));
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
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

    /** What one request read. */
    private static final class Result {
        final String status;
        final String keyId;
        final ElementData device;
        final Object isCrawler;

        Result(FlowData data) {
            IAgentSignatureData signature = data.get(IAgentSignatureData.class);
            status = signature.getAgentSignature().getValue();
            keyId = signature.getAgentSignatureKeyId().hasValue() ?
                signature.getAgentSignatureKeyId().getValue() : null;
            device = data.get("device");
            isCrawler = ((AspectPropertyValue<?>)
                device.get("IsCrawler")).getValue();
        }
    }

    /**
     * Process the request of a desktop Chrome browser, with a signature
     * under the key id, or none where it is null. The signature has expired,
     * so no key directory is fetched.
     */
    private static Result process(Pipeline pipeline, String keyId)
        throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("header.user-agent", DESKTOP_CHROME);
            data.addEvidence("header.host", "example.com");
            data.addEvidence("header.protocol", "https");
            if (keyId != null) {
                RequestSigner.Options options = new RequestSigner.Options();
                options.expires = options.created + 10;
                RequestSigner.Signed signature = RequestSigner.sign(options);
                data.addEvidence("header.signature", signature.signature);
                data.addEvidence("header.signature-input",
                    signature.signatureInput.replace(
                        RequestSigner.ED25519_THUMBPRINT, keyId));
                data.addEvidence("header.signature-agent",
                    signature.signatureAgent);
            }
            data.process();
            return new Result(data);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "signed first", "unsigned first", "in a parallel group"})
    public void requestsShareTheCachedDeviceData(String name)
        throws Exception {
        DeviceEngine engine = new DeviceEngine();
        engine.setCache(cache());
        String[] keyIds = "unsigned first".equals(name) ?
            new String[] {null, "one", "two"} :
            new String[] {"one", "two", null};
        try (Pipeline pipeline =
            build(engine, "in a parallel group".equals(name))) {
            ElementData first = null;
            for (String keyId : keyIds) {
                Result result = process(pipeline, keyId);
                first = first == null ? result.device : first;
                assertEquals(keyId == null ? Constants.STATUS_ABSENT :
                    Constants.STATUS_INVALID, result.status);
                assertEquals(keyId, result.keyId);
                assertSame(first, result.device);
                assertEquals(false, result.isCrawler);
            }
            assertEquals(1, engine.processed);
        }
    }
}
