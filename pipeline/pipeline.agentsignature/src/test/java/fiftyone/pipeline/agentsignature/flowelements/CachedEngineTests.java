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

import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.data.AspectDataBase;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.flowelements.AspectEngineBase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An engine with a results cache works beside the element, before or after
 * it in the Pipeline. The engine serves its cached result, and the element
 * gives each request its own answer.
 */
public class CachedEngineTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** The Element Data of a {@link DeviceEngine}. */
    private static final class DeviceData extends AspectDataBase {
        DeviceData(FlowData flowData, DeviceEngine engine) {
            super(LoggerFactory.getLogger(DeviceData.class), flowData, engine);
        }
    }

    /**
     * Stands in for Device Detection. Its result depends on the User-Agent,
     * and it counts the requests it processes itself.
     */
    private static final class DeviceEngine
        extends AspectEngineBase<DeviceData, AspectPropertyMetaData> {

        final AspectPropertyValue<Boolean> isCrawler =
            new AspectPropertyValueDefault<>(false);
        int processed;

        DeviceEngine() {
            super(LoggerFactory.getLogger(DeviceEngine.class),
                (flowData, element) ->
                    new DeviceData(flowData, (DeviceEngine) element));
        }

        @Override
        protected void processEngine(FlowData flowData, DeviceData data) {
            processed++;
            data.put("IsCrawler", isCrawler);
        }

        @Override
        public String getElementDataKey() {
            return "device";
        }

        @Override
        protected Class<DeviceData> getDataType() {
            return DeviceData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.singletonList("header.user-agent"));
        }

        @Override
        public List<AspectPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        public String getDataSourceTier() {
            return "Test";
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void cachedResultIsServedBesideTheElement(boolean engineFirst)
        throws Exception {
        FakeHttpClient http = new FakeHttpClient();
        http.addDirectory(
            RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            RequestSigner.ED25519_PUBLIC_JWK);
        DeviceEngine engine = new DeviceEngine();
        engine.setCache(new FlowCacheDefault(new CacheConfiguration(10)));
        AgentSignatureElement element =
            new AgentSignatureElementBuilder(LOGGERS)
                .setHttpClient(http)
                .setHostResolver(http::resolve)
                .setClock(() -> Instant.ofEpochSecond(1735689700L))
                .setWaitBudget(5000)
                .build();
        PipelineBuilder builder = new PipelineBuilder(LOGGERS);
        if (engineFirst) {
            builder.addFlowElement(engine).addFlowElement(element);
        } else {
            builder.addFlowElement(element).addFlowElement(engine);
        }
        RequestSigner.Signed signed =
            RequestSigner.sign(new RequestSigner.Options());
        try (Pipeline pipeline = builder.setAutoCloseElements(true).build()) {
            for (boolean sign : new boolean[] {true, false, true}) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("header.user-agent", "Agent A")
                        .addEvidence("header.host", "example.com")
                        .addEvidence("header.protocol", "https");
                    if (sign) {
                        data.addEvidence("header.signature", signed.signature)
                            .addEvidence("header.signature-input",
                                signed.signatureInput)
                            .addEvidence("header.signature-agent",
                                signed.signatureAgent);
                    }
                    data.process();
                    assertTrue(data.getErrors() == null ||
                        data.getErrors().isEmpty());
                    assertEquals(
                        sign ? Constants.STATUS_VERIFIED :
                            Constants.STATUS_ABSENT,
                        data.get(IAgentSignatureData.class)
                            .getAgentSignature().getValue());
                    assertSame(engine.isCrawler,
                        data.get("device").get("IsCrawler"));
                    assertEquals(1, data.get("device").asKeyMap().size());
                }
            }
        }
        assertEquals(1, engine.processed);
    }
}
