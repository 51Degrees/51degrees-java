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

package fiftyone.pipeline.derivedproperty.flowelements;

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.derivedproperty.BuiltInScript;
import fiftyone.pipeline.derivedproperty.data.IDerivedPropertyData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static fiftyone.pipeline.derivedproperty.flowelements.DerivedPropertyElementTests.builder;
import static fiftyone.pipeline.derivedproperty.flowelements.DerivedPropertyElementTests.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The built-in HumanConfidence script against device Element Data that, as
 * the on-premise device detection engine's does, gives the string each
 * value was stored as, as well as its typed value. Before the 51Degrees
 * JavaScript has run, IsVisible and HasWebDriver are stored as Unknown and
 * their typed values read False.
 */
public class HumanConfidenceStoredStringTests {

    private static final List<String> DEVICE_PROPERTIES = Arrays.asList(
        "IsCrawler", "HasWebDriver", "IsHeadless", "IsVisible",
        "BrowserReleaseYear", "BrowserReleaseAge",
        "BrowserPreviewYear", "BrowserPreviewAge");

    private static final List<String> IP_PROPERTIES = Arrays.asList(
        "HumanProbability", "ConnectionType");

    /**
     * Typed values of a current browser, with nothing pointing at
     * automation.
     */
    private static Map<String, Object> typed(boolean visible) {
        return map(
            "IsCrawler", false,
            "HasWebDriver", false,
            "IsHeadless", false,
            "IsVisible", visible,
            "BrowserReleaseYear", 2026,
            "BrowserReleaseAge", 1,
            "BrowserPreviewYear", 0,
            "BrowserPreviewAge", 0);
    }

    private static Map<String, String> stored(String... pairs) {
        Map<String, String> stored = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            stored.put(pairs[i], pairs[i + 1]);
        }
        return stored;
    }

    private static AspectPropertyValue<String> humanConfidence(
        Map<String, Object> typed,
        Map<String, String> stored) throws Exception {
        StubSourceElement device = new StubSourceElement(
            "device", DEVICE_PROPERTIES, typed, true, stored);
        StubSourceElement ip = new StubSourceElement("ip", IP_PROPERTIES,
            map("HumanProbability", 9, "ConnectionType", "Broadband"));
        DerivedPropertyElement element = builder()
            .addScript(BuiltInScript.HumanConfidence)
            .build();
        try (Pipeline pipeline = new TestPipelineBuilder()
                .addFlowElement(device)
                .addFlowElement(ip)
                .addFlowElement(element)
                .setAutoCloseElements(true)
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.process();
            return data.get(IDerivedPropertyData.class)
                .getAs("HumanConfidence", String.class);
        }
    }

    /**
     * A window the JavaScript has not measured gives no value, rather than
     * the Medium or Low that reading its typed False would give.
     */
    @Test
    public void unmeasuredWindowGivesNoValue() throws Exception {
        AspectPropertyValue<String> value = humanConfidence(typed(false),
            stored("IsCrawler", "False", "HasWebDriver", "Unknown",
                "IsHeadless", "False", "IsVisible", "Unknown"));
        assertFalse(value.hasValue(), "HumanConfidence had a value");
        String message = value.getNoValueMessage();
        assertTrue(message.contains("IsVisible") ||
            message.contains("HasWebDriver"), message);
    }

    /**
     * Once the JavaScript has measured the window in view and found no web
     * driver, the same request is High.
     */
    @Test
    public void measuredWindowInViewIsHigh() throws Exception {
        AspectPropertyValue<String> value = humanConfidence(typed(true),
            stored("IsCrawler", "False", "HasWebDriver", "False",
                "IsHeadless", "False", "IsVisible", "True"));
        assertTrue(value.hasValue(), value.hasValue() ? "" :
            value.getNoValueMessage());
        assertEquals("High", value.getValue());
    }

    /**
     * Element Data with typed values only is read as it was.
     */
    @Test
    public void typedValuesAloneAreRead() throws Exception {
        AspectPropertyValue<String> value =
            humanConfidence(typed(true), null);
        assertTrue(value.hasValue(), value.hasValue() ? "" :
            value.getNoValueMessage());
        assertEquals("High", value.getValue());
    }
}
