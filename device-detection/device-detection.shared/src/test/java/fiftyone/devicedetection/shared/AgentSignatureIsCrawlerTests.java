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

package fiftyone.devicedetection.shared;

import fiftyone.pipeline.agentsignature.flowelements.AgentSignatureElementBuilder;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.derivedproperty.BuiltInScript;
import fiftyone.pipeline.derivedproperty.flowelements.DerivedPropertyElementBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * A desktop Chrome request that carries a Web Bot Auth signature, with on-
 * premise device data whose results say IsCrawler is false. The Agent
 * Signature Element sets IsCrawler to true, and every reader after it gets
 * true: Human Confidence, which reads the stored string of a boolean, gives
 * Low, and the JSON output says "iscrawler": true. A request without a
 * signature keeps the results' false and Human Confidence High.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L220-L331">Setting IsCrawler</a>
 */
public class AgentSignatureIsCrawlerTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String DESKTOP_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/143.0.0.0 Safari/537.36";

    /**
     * A Web Bot Auth signature made with the Ed25519 test key of RFC 9421
     * Appendix B.1.4 that expired ten seconds after it was made, in 2025.
     * Its outcome is Invalid, with no key directory fetched, and it still
     * says the request came from an agent.
     */
    private static final String SIGNATURE =
        "sig1=:lBMda5/Ul7rS0FShapFPMa/1jXFukSXVAkxGytHCgWfyw1NLExnsU2HKKh+" +
        "lWv3YyA8PSSFp1ZBPDQUdw6cECg==:";
    private static final String SIGNATURE_INPUT =
        "sig1=(\"@authority\" \"signature-agent\";key=\"agent1\");" +
        "created=1735689600;expires=1735689610;" +
        "keyid=\"poqkLGiymh_W0uP6PZFw-dvez3QJT5SolqXBCW38r0U\";" +
        "alg=\"ed25519\";tag=\"web-bot-auth\"";
    private static final String SIGNATURE_AGENT =
        "agent1=\"https://agent.parity.test\"";

    private Pipeline pipeline;
    private final List<FlowData> data = new ArrayList<>();

    @Before
    public void build() throws Exception {
        Map<String, AspectPropertyValue<?>> ip = new LinkedHashMap<>();
        ip.put("HumanProbability", new AspectPropertyValueDefault<>(9));
        ip.put("ConnectionType", new AspectPropertyValueDefault<>("Broadband"));
        pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(new SequenceElementBuilder(LOGGERS).build())
            .addFlowElement(new OnPremiseDevice())
            .addFlowElement(new Source("ip", ip))
            .addFlowElement(new AgentSignatureElementBuilder(LOGGERS).build())
            .addFlowElement(new DerivedPropertyElementBuilder(LOGGERS)
                .addScript(BuiltInScript.HumanConfidence)
                .build())
            .addFlowElement(new JsonBuilderElementBuilder(LOGGERS).build())
            .setAutoCloseElements(true)
            .build();
    }

    @After
    public void close() throws Exception {
        for (FlowData flowData : data) {
            flowData.close();
        }
        pipeline.close();
    }

    @Test
    public void SignedRequest_IsCrawlerTrueEverywhere() throws Exception {
        FlowData result = process(true);
        assertEquals("Invalid", text(result.get("agent-signature")
            .get("AgentSignature")));
        DeviceDataBaseOnPremise device =
            (DeviceDataBaseOnPremise) result.get("device");
        assertEquals(true, device.getIsCrawler().getValue());
        assertEquals("True",
            device.getStoredValueAsString("IsCrawler").getValue());
        assertEquals("Low", text(result.get("derived")
            .get("HumanConfidence")));
        JSONObject json = json(result);
        assertEquals(true,
            json.getJSONObject("device").get("iscrawler"));
        assertEquals("Low",
            json.getJSONObject("derived").get("humanconfidence"));
    }

    @Test
    public void UnsignedRequest_KeepsTheResults() throws Exception {
        FlowData result = process(false);
        DeviceDataBaseOnPremise device =
            (DeviceDataBaseOnPremise) result.get("device");
        assertEquals(false, device.getIsCrawler().getValue());
        assertEquals("False",
            device.getStoredValueAsString("IsCrawler").getValue());
        assertEquals("High", text(result.get("derived")
            .get("HumanConfidence")));
        JSONObject json = json(result);
        assertEquals(false,
            json.getJSONObject("device").get("iscrawler"));
    }

    private FlowData process(boolean signed) throws Exception {
        // The test reads the result after this returns, so the Flow Data
        // is closed after the test, or here where processing fails.
        FlowData flowData = pipeline.createFlowData();
        boolean kept = false;
        try {
            flowData.addEvidence("header.user-agent", DESKTOP_CHROME);
            flowData.addEvidence("header.host", "example.com");
            flowData.addEvidence("header.protocol", "https");
            if (signed) {
                flowData.addEvidence("header.signature", SIGNATURE);
                flowData.addEvidence("header.signature-input", SIGNATURE_INPUT);
                flowData.addEvidence("header.signature-agent", SIGNATURE_AGENT);
            }
            flowData.process();
            data.add(flowData);
            kept = true;
            return flowData;
        } finally {
            if (kept == false) {
                flowData.close();
            }
        }
    }

    private static Object text(Object value) {
        return ((AspectPropertyValue<?>) value).getValue();
    }

    private static JSONObject json(FlowData flowData) {
        return new JSONObject((String) flowData.get("json-builder").get("json"));
    }

    /**
     * On-premise device data whose results are those of a desktop Chrome
     * browser that has run the 51Degrees JavaScript, as text, the way the
     * data file holds them.
     */
    private static final class Results extends DeviceDataBaseOnPremise {
        private static final Map<String, String> VALUES = new LinkedHashMap<>();

        static {
            VALUES.put("IsCrawler", "False");
            VALUES.put("HasWebDriver", "False");
            VALUES.put("IsHeadless", "False");
            VALUES.put("IsVisible", "True");
            VALUES.put("BrowserReleaseYear", "2026");
            VALUES.put("BrowserReleaseAge", "1");
            VALUES.put("BrowserPreviewYear", "2026");
            VALUES.put("BrowserPreviewAge", "2");
        }

        Results(FlowData flowData) {
            super(LoggerFactory.getLogger(Results.class), flowData,
                engine(), null);
        }

        private String find(String name) {
            for (Map.Entry<String, String> entry : VALUES.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name)) {
                    return entry.getValue();
                }
            }
            return null;
        }

        @Override
        protected boolean propertyIsAvailable(String propertyName) {
            return find(propertyName) != null;
        }

        @Override
        public AspectPropertyValue<List<String>> getValues(String propertyName) {
            return new AspectPropertyValueDefault<>(
                Collections.singletonList(find(propertyName)));
        }

        @Override
        protected AspectPropertyValue<String> getValueAsString(String propertyName) {
            return new AspectPropertyValueDefault<>(find(propertyName));
        }

        @Override
        protected AspectPropertyValue<Integer> getValueAsInteger(String propertyName) {
            return new AspectPropertyValueDefault<>(
                Integer.parseInt(find(propertyName)));
        }

        @Override
        protected AspectPropertyValue<Boolean> getValueAsBool(String propertyName) {
            return new AspectPropertyValueDefault<>(
                Boolean.parseBoolean(find(propertyName)));
        }

        @Override
        protected AspectPropertyValue<Double> getValueAsDouble(String propertyName) {
            return new AspectPropertyValueDefault<>(
                Double.parseDouble(find(propertyName)));
        }

        @Override
        protected AspectPropertyValue<JavaScript> getValueAsJavaScript(
            String propertyName) {
            return new AspectPropertyValueDefault<>();
        }
    }

    private static AspectEngine<?, ?> engine() {
        return (AspectEngine<?, ?>) Proxy.newProxyInstance(
            AspectEngine.class.getClassLoader(),
            new Class<?>[]{AspectEngine.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getElementDataKey":
                        return "device";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        return null;
                }
            });
    }

    /** Adds the on-premise device data under the key 'device'. */
    private static final class OnPremiseDevice
        extends FlowElementBase<Results, ElementPropertyMetaData> {
        private final List<ElementPropertyMetaData> properties = new ArrayList<>();

        OnPremiseDevice() {
            super(LoggerFactory.getLogger(OnPremiseDevice.class),
                (flowData, element) -> new Results(flowData));
            for (Map.Entry<String, String> value : Results.VALUES.entrySet()) {
                Class<?> type = value.getValue().matches("[0-9]+") ?
                    Integer.class : Boolean.class;
                properties.add(new ElementPropertyMetaDataDefault(
                    value.getKey(), this, "Test", type, true));
            }
        }

        @Override
        public String getElementDataKey() {
            return "device";
        }

        @Override
        protected Class<Results> getDataType() {
            return Results.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(Collections.<String>emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return properties;
        }

        @Override
        protected void processInternal(FlowData flowData) {
            flowData.getOrAdd(getTypedDataKey(), getDataFactory());
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /** The Element Data of a {@link Source}. */
    private static final class SourceData extends ElementDataBase {
        SourceData(FlowData flowData) {
            super(LoggerFactory.getLogger(SourceData.class), flowData);
        }
    }

    /** Adds fixed values under a key, as IP Intelligence would. */
    private static final class Source
        extends FlowElementBase<SourceData, ElementPropertyMetaData> {
        private final String key;
        private final Map<String, AspectPropertyValue<?>> values;
        private final List<ElementPropertyMetaData> properties = new ArrayList<>();

        Source(String key, Map<String, AspectPropertyValue<?>> values) {
            super(LoggerFactory.getLogger(Source.class),
                (flowData, element) -> new SourceData(flowData));
            this.key = key;
            this.values = values;
            for (Map.Entry<String, AspectPropertyValue<?>> value : values.entrySet()) {
                properties.add(new ElementPropertyMetaDataDefault(
                    value.getKey(), this, "Test",
                    value.getValue().getValue().getClass(), true));
            }
        }

        @Override
        public String getElementDataKey() {
            return key;
        }

        @Override
        protected Class<SourceData> getDataType() {
            return SourceData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(Collections.<String>emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return properties;
        }

        @Override
        protected void processInternal(FlowData flowData) {
            SourceData sourceData = flowData.getOrAdd(
                getTypedDataKey(), getDataFactory());
            for (Map.Entry<String, AspectPropertyValue<?>> value : values.entrySet()) {
                sourceData.put(value.getKey(), value.getValue());
            }
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }
}
