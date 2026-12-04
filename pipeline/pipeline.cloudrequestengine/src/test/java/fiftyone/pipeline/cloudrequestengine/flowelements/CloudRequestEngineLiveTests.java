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
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Calls the live 51Degrees cloud service through the cloud request
 * engine, end to end.
 * <p>
 * Every other test in this module answers the engine from a mock, which
 * checks the request the engine builds and the way it reads a reply, and
 * proves nothing about the service on the other end. A field the service
 * stops writing, a header it starts refusing or an endpoint that moves
 * all leave those tests green. This one makes the three calls the engine
 * really makes, which are accessible properties and evidence keys when it
 * is built, and the JSON request when it processes, so a change in the
 * service is seen here.
 * <p>
 * {@code _51DEGREES_CLOUD_ENDPOINT} points the engine at another host,
 * which the builder reads for itself.
 */
public class CloudRequestEngineLiveTests {

    /**
     * A real browser User-Agent, so the service has something to detect
     * rather than a string it will report as unknown.
     */
    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/98.0.4758.102 Safari/537.36";

    /** A property every device data file has. */
    private static final String IS_MOBILE = "device.ismobile";

    /** A name no product has, which the service leaves out of its answer. */
    private static final String NOT_A_PROPERTY = "device.notaproperty51d";

    /** The two Human Confidence properties a server's call requests. */
    private static final List<String> HUMAN_CONFIDENCE_PROPERTIES =
        Arrays.asList(
            "derived.humanconfidence", "derived.humanconfidencesource");

    /** The plain levels HumanConfidence takes through a server. */
    private static final List<String> LEVELS =
        Arrays.asList("High", "Medium", "Low");

    @Test
    public void build_Process_ReadsDeviceDataFromTheLiveService()
            throws Exception {
        String resourceKey =
            LiveCloudKeys.find(LiveCloudKeys.RESOURCE_KEY_NAME);
        assumeTrue(resourceKey != null, LiveCloudKeys.noResourceKey());

        CloudRequestEngineBuilder builder = new CloudRequestEngineBuilder(
            LoggerFactory.getILoggerFactory(), new HttpClientDefault())
            .setResourceKey(resourceKey);
        String licenseKey =
            LiveCloudKeys.find(LiveCloudKeys.LICENSE_KEY_NAME);
        if (licenseKey != null) {
            builder.setLicenseKey(licenseKey);
        }

        // Building asks the service for its accessible properties and its
        // evidence keys, so a service that cannot be reached, or a key it
        // refuses, fails here.
        CloudRequestEngine engine = builder.build();

        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            engine.getPublicProperties();
        assertNotNull(products,
            "The live cloud service returned no accessible properties at "
            + "all, which is the service or the key rather than this "
            + "package.");
        assertFalse(products.isEmpty(),
            "The live cloud service listed no products for this resource "
            + "key. A key carries the products its account holds, so this "
            + "is an entitlement problem and not a fault in the service. "
            + "Create a key at https://51degrees.com/configure.");
        assertTrue(products.containsKey("device"),
            "The live cloud service listed the products "
            + String.join(", ", products.keySet()) + " for this resource "
            + "key, and none of them is the device product this test asks "
            + "for. That is the key not carrying the device product rather "
            + "than a fault in the service.");

        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(engine)
                .build()) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("header.user-agent", USER_AGENT).process();

                CloudRequestData requestData = data.getFromElement(engine);
                assertNotNull(requestData,
                    "The cloud request engine put no data in the flow, so "
                    + "the request to the live cloud service produced "
                    + "nothing to read.");
                String json = requestData.getJsonResponse();
                assertNotNull(json,
                    "The live cloud service returned no JSON body for a "
                    + "request carrying a User-Agent.");

                JSONObject answer = new JSONObject(json);
                assertTrue(answer.has("device"),
                    "The live cloud service answered with " + json
                    + ", which carries no device element. The resource key "
                    + "lists the device product, so this is the service "
                    + "rather than entitlement.");
                JSONObject device = answer.getJSONObject("device");
                assertTrue(device.length() > 0,
                    "The live cloud service returned an empty device "
                    + "element for a real browser User-Agent.");
            }
        }
    }

    /**
     * Authenticates on a license key alone, with no resource key, and
     * names the properties wanted. The service then answers only those
     * properties. One the license does not grant comes back as null with a
     * reason, and a name that is not a property is left out without the
     * service saying so, which the engine has to report itself, once.
     * <p>
     * Skipped when no license key is set, or the one set grants no cloud
     * product, because a resource key cannot stand in for one. No message
     * here holds the service's answer, only the names of its fields, so
     * that nothing the service says about the key reaches a build log.
     */
    @Test
    public void build_Process_LicenseKeyAlone_AnswersOnlyWhatWasAsked()
            throws Exception {
        String licenseKey =
            LiveCloudKeys.find(LiveCloudKeys.LICENSE_KEY_NAME);
        assumeTrue(licenseKey != null,
            LiveCloudKeys.LICENSE_KEY_NAME
            + " is not set, so there is no license key to authenticate with.");

        // The service answers a request that names no property the license
        // grants with an error, so one granted property is asked for too.
        // Discovery under the license key lists what the license grants.
        String granted;
        try (CloudRequestEngine discovery = new CloudRequestEngineBuilder(
                LoggerFactory.getILoggerFactory(), new HttpClientDefault())
                .setLicenseKey(licenseKey)
                .setRequestedProperties(Collections.singletonList(IS_MOBILE))
                .build()) {
            granted = firstProperty(discovery.getPublicProperties());
        }
        assumeTrue(granted != null,
            "The live cloud service lists no product for this license "
            + "key, so it is not a key for the cloud service.");

        Logger logger = mock(Logger.class);
        ILoggerFactory loggerFactory = mock(ILoggerFactory.class);
        when(loggerFactory.getLogger(anyString())).thenReturn(logger);
        List<String> asked =
            Arrays.asList(granted, IS_MOBILE, NOT_A_PROPERTY);
        CloudRequestEngine engine = new CloudRequestEngineBuilder(
            loggerFactory, new HttpClientDefault())
            .setLicenseKey(licenseKey)
            .setRequestedProperties(asked)
            .build();

        JSONObject answer = null;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .build()) {
            // Twice, because the engine reports a name left out once and
            // not on every request.
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("header.user-agent", USER_AGENT)
                        .process();
                    answer = new JSONObject(
                        data.getFromElement(engine).getJsonResponse());
                }
            }
        }

        assertFalse(answer.has("errors"),
            "The live cloud service answered a license key and a list of "
            + "properties with errors. Its answer has the fields "
            + answer.keySet() + ".");
        JSONObject device = answer.optJSONObject("device");
        assertTrue(device != null && device.has("ismobile"),
            "The live cloud service left " + IS_MOBILE + " out of its "
            + "answer to a license key that asked for it. Its answer has "
            + "the fields " + answer.keySet() + ".");
        assertTrue(
            device.isNull("ismobile") == false
                || device.has("ismobilenullreason"),
            "The live cloud service answered " + IS_MOBILE + " as null "
            + "with no reason beside it.");
        for (String element : answer.keySet()) {
            JSONObject values = answer.optJSONObject(element);
            if (values == null) {
                continue;
            }
            for (String property : values.keySet()) {
                assertTrue(
                    wasAsked(asked, element, property),
                    "The live cloud service answered a license key alone "
                    + "with " + element + "." + property + ", which was "
                    + "not asked for.");
            }
        }

        // The name that is not a property is reported once, and the
        // property answered as null is not reported.
        verify(logger, times(1)).warn(argThat(
            (String m) -> m.contains(NOT_A_PROPERTY)
                && m.contains(IS_MOBILE) == false));
    }

    /**
     * A server's call that presents a License Key valid for Human
     * Confidence and requests HumanConfidence gets an answer the Human
     * Confidence element reads as its own mapping says, whichever form the
     * cloud answers in. A sealed result is given as Medium with no source
     * and a reason. Otherwise a level in any letter case is given in the
     * Property's case, a null as no value with the cloud's reason, or the
     * element's own where the cloud gives none, and anything else as no
     * value with a reason, and HumanConfidenceSource is given as the cloud
     * answers it. HumanConfidence is never Unknown. No failure message shows
     * a sealed result, whether the cloud's answer or the element's
     * HumanConfidence holds it.
     * <p>
     * Skipped when no license key is set, or the license grants no Human
     * Confidence.
     */
    @Test
    public void build_Process_LicenseKey_ElementReadsTheCloudsAnswer()
            throws Exception {
        String licenseKey = humanConfidenceLicenseKey();
        HumanConfidenceAnswer answer = humanConfidence(licenseKey);
        String shown = " The cloud's derived member was "
            + withoutSealedResult(answer.derived) + ".";

        if (answer.humanConfidence.hasValue()) {
            Object given = answer.humanConfidence.getValue();
            assertTrue(LEVELS.contains(given),
                "The Human Confidence element gave HumanConfidence "
                + (isSealedResult(given) ? "(a sealed result)" : given)
                + ", where it gives only High, Medium or Low." + shown);
        }
        String key = keyIgnoringCase(answer.derived, "humanconfidence");
        Object raw = key == null || answer.derived.isNull(key)
            ? null : answer.derived.get(key);
        if (isSealedResult(raw)) {
            assertTrue(answer.humanConfidence.hasValue(),
                "The Human Confidence element gave no HumanConfidence for a "
                + "sealed result." + shown);
            assertEquals(HumanConfidenceElement.NOT_REDEEMED_VALUE,
                answer.humanConfidence.getValue(),
                "The Human Confidence element did not give a sealed result "
                + "as " + HumanConfidenceElement.NOT_REDEEMED_VALUE + "."
                + shown);
            assertFalse(answer.source.hasValue(),
                "The Human Confidence element gave a source for a sealed "
                + "result." + shown);
            assertReason(answer.source, "HumanConfidenceSource", shown);
            return;
        }
        String level = raw instanceof String ? level((String) raw) : null;
        if (level != null) {
            assertTrue(answer.humanConfidence.hasValue(),
                "The Human Confidence element gave no HumanConfidence for the "
                + "cloud's level." + shown);
            assertEquals(level, answer.humanConfidence.getValue(),
                "The Human Confidence element did not give the cloud's "
                + "level in the Property's case." + shown);
        } else if (key != null && answer.derived.isNull(key)) {
            assertFollowsTheAnswer(answer.derived, "humanconfidence",
                answer.humanConfidence, shown);
        } else {
            assertFalse(answer.humanConfidence.hasValue(),
                "The Human Confidence element gave a value for an answer "
                + "with no HumanConfidence it can read." + shown);
            assertReason(answer.humanConfidence, "HumanConfidence", shown);
        }
        assertFollowsTheAnswer(answer.derived, "humanconfidencesource",
            answer.source, shown);
    }

    /**
     * Whether the cloud's HumanConfidence is a sealed result: text that is
     * not blank and is none of High, Medium or Low in any letter case.
     */
    private static boolean isSealedResult(Object raw) {
        return raw instanceof String
            && ((String) raw).trim().isEmpty() == false
            && level((String) raw) == null;
    }

    /**
     * The derived member as text for a failure message, with a sealed
     * result replaced, so that a log never holds one.
     */
    private static String withoutSealedResult(JSONObject derived) {
        if (derived == null) {
            return "absent";
        }
        JSONObject shown = new JSONObject();
        for (String name : derived.keySet()) {
            Object value = derived.get(name);
            shown.put(name, name.equalsIgnoreCase("humanconfidence")
                && isSealedResult(value) ? "(a sealed result)" : value);
        }
        return shown.toString();
    }

    /**
     * Checks the element's Property against the cloud's answer for it: no
     * value and a reason where the answer leaves it out, no value and the
     * cloud's reason where it is null, or the element's own reason where
     * the cloud gives none, and otherwise the value as the cloud gives it.
     */
    private static void assertFollowsTheAnswer(
        JSONObject derived,
        String name,
        AspectPropertyValue<?> given,
        String shown) {
        String key = keyIgnoringCase(derived, name);
        if (key == null) {
            assertFalse(given.hasValue(), "The Human Confidence element "
                + "gave a value for " + name + ", which the cloud left "
                + "out." + shown);
            assertReason(given, name, shown);
        } else if (derived.isNull(key)) {
            String reasonKey = keyIgnoringCase(derived, name + "nullreason");
            String reason = reasonKey == null || derived.isNull(reasonKey)
                ? HumanConfidenceElement.NULL_NO_REASON
                : derived.get(reasonKey).toString();
            assertFalse(given.hasValue(), "The Human Confidence element "
                + "gave a value for " + name + ", which the cloud answered "
                + "as null." + shown);
            assertEquals(reason, given.getNoValueMessage(),
                "The Human Confidence element did not give the reason for "
                + "the null " + name + "." + shown);
        } else {
            assertTrue(given.hasValue(), "The Human Confidence element gave "
                + "no " + name + ", which the cloud answered." + shown);
            assertEquals(derived.get(key).toString(), given.getValue(),
                "The Human Confidence element did not give " + name
                + " as the cloud answered it." + shown);
        }
    }

    /** Checks the Property has no value and a reason that is not blank. */
    private static void assertReason(
        AspectPropertyValue<?> given,
        String name,
        String shown) {
        String reason = given.getNoValueMessage();
        assertTrue(reason != null && reason.trim().isEmpty() == false,
            "The Human Confidence element gave no reason for having no "
            + name + "." + shown);
    }

    /** High, Medium or Low for the same word in any letter case, or null. */
    private static String level(String word) {
        for (String level : LEVELS) {
            if (level.equalsIgnoreCase(word)) {
                return level;
            }
        }
        return null;
    }

    /** The member's name as the object spells it, ignoring case, or null. */
    private static String keyIgnoringCase(JSONObject object, String name) {
        if (object == null) {
            return null;
        }
        for (String key : object.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return key;
            }
        }
        return null;
    }

    /**
     * The license key, or a skip when none is set or the license grants
     * no Human Confidence.
     */
    private static String humanConfidenceLicenseKey() throws Exception {
        String licenseKey =
            LiveCloudKeys.find(LiveCloudKeys.LICENSE_KEY_NAME);
        assumeTrue(licenseKey != null,
            LiveCloudKeys.LICENSE_KEY_NAME
            + " is not set, so there is no license key to authenticate with.");
        boolean granted;
        try (CloudRequestEngine discovery = new CloudRequestEngineBuilder(
                LoggerFactory.getILoggerFactory(), new HttpClientDefault())
                .setLicenseKey(licenseKey)
                .setRequestedProperties(HUMAN_CONFIDENCE_PROPERTIES)
                .build()) {
            granted = grants(discovery.getPublicProperties(),
                "derived", "humanconfidence");
        }
        assumeTrue(granted,
            "The live cloud service lists no HumanConfidence for the "
            + "license key in " + LiveCloudKeys.LICENSE_KEY_NAME + ", so it "
            + "is not valid for Human Confidence.");
        return licenseKey;
    }

    /**
     * What one server's call gives, being the element's two Properties and
     * the derived member of the cloud's answer, or null where it has none.
     */
    private static final class HumanConfidenceAnswer {
        AspectPropertyValue<?> humanConfidence;
        AspectPropertyValue<?> source;
        JSONObject derived;
    }

    /**
     * Makes a server's call with the license key alone, requesting the two
     * Human Confidence properties with the same request Evidence as the
     * device data test, and reads the answer through the Human Confidence
     * element.
     */
    private static HumanConfidenceAnswer humanConfidence(
            String licenseKey) throws Exception {
        ILoggerFactory loggers = LoggerFactory.getILoggerFactory();
        CloudRequestEngine engine = new CloudRequestEngineBuilder(
            loggers, new HttpClientDefault())
            .setLicenseKey(licenseKey)
            .setRequestedProperties(HUMAN_CONFIDENCE_PROPERTIES)
            .build();
        HumanConfidenceAnswer answer = new HumanConfidenceAnswer();
        try (Pipeline pipeline = new PipelineBuilder(loggers)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggers)
                    .setRequestEngine(engine)
                    .build())
                .build()) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("header.user-agent", USER_AGENT);
                data.process();
                JSONObject json = new JSONObject(
                    data.getFromElement(engine).getJsonResponse());
                String derivedKey = keyIgnoringCase(json,
                    HumanConfidenceElement.ELEMENT_DATA_KEY);
                answer.derived = derivedKey == null
                    ? null : json.optJSONObject(derivedKey);
                ElementData properties =
                    data.get(HumanConfidenceElement.ELEMENT_DATA_KEY);
                answer.humanConfidence = property(properties,
                    HumanConfidenceElement.HUMAN_CONFIDENCE);
                answer.source = property(properties,
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE);
            }
        }
        return answer;
    }

    /** The Property of the Element Data, which the element always writes. */
    private static AspectPropertyValue<?> property(
            ElementData properties, String name) {
        Object value = properties.get(name);
        assertTrue(value instanceof AspectPropertyValue,
            "The Human Confidence element wrote no " + name + ".");
        return (AspectPropertyValue<?>) value;
    }

    /**
     * True if the service lists the property under the product, in any
     * letter case.
     */
    private static boolean grants(
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products,
        String product,
        String property) {
        if (products == null) {
            return false;
        }
        for (Map.Entry<String, AccessiblePropertyMetaData.ProductMetaData>
                entry : products.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(product) == false
                || entry.getValue().properties == null) {
                continue;
            }
            for (AccessiblePropertyMetaData.PropertyMetaData listed
                    : entry.getValue().properties) {
                if (property.equalsIgnoreCase(listed.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The fully qualified name of the first property of the first product
     * the service lists, in name order, or null when it lists none.
     */
    private static String firstProperty(
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products) {
        if (products == null) {
            return null;
        }
        for (Map.Entry<String, AccessiblePropertyMetaData.ProductMetaData>
                product : new TreeMap<>(products).entrySet()) {
            if (product.getValue().properties != null
                && product.getValue().properties.isEmpty() == false) {
                return product.getKey() + "."
                    + product.getValue().properties.get(0).name;
            }
        }
        return null;
    }

    /**
     * True if the property of the element, or the property its null reason
     * belongs to, is one of the names asked for, in any letter case.
     */
    private static boolean wasAsked(
        List<String> asked, String element, String property) {
        String suffix = "nullreason";
        for (String name : asked) {
            if (name.equalsIgnoreCase(element + "." + property)) {
                return true;
            }
            if (property.endsWith(suffix) && name.equalsIgnoreCase(
                    element + "." + property.substring(
                        0, property.length() - suffix.length()))) {
                return true;
            }
        }
        return false;
    }
}
