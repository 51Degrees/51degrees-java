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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.pipeline.core.configuration.ElementOptions;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.Constants.MissingPropertyMessages;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValues;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;

/**
 * The Cloud Request Engine and the {@link HumanConfidenceElement} redeem a
 * sealed Human Confidence result through the JSON call, so a consumer only
 * reads the HumanConfidence and HumanConfidenceSource Properties. These
 * are the tests the Human Confidence specification lists under "Required
 * tests", apart from the ones for the transaction the package issues.
 */
public class HumanConfidenceElementTests extends CloudRequestEngineTestsBase {

    // No digits in either, because a log entry names the engine with a
    // number that differs from run to run, and a test looks for every
    // four characters of each in the log.
    private static final String SEALED = "SEALED-RESULT-VALUE";
    private static final String LICENSE = "LICENSE-KEY-VALUE-WXYZ";

    /** The form of each JSON call, in order. */
    private final List<Map<String, String>> calls = new ArrayList<>();

    /** Each name a call gave twice, with the call. */
    private final List<String> repeated = new CopyOnWriteArrayList<>();

    /** The answer to each JSON call, or null to fail the call. */
    private String answer;

    /** Whether each call for the Properties or Evidence keys fails. */
    private volatile boolean discoveryFails = false;

    public HumanConfidenceElementTests() throws MalformedURLException {
        super();
    }

    private void answerJsonCalls() throws IOException {
        configureMockedClient();
        doAnswer(invocation -> {
            HttpURLConnection connection = invocation.getArgument(0);
            String path = connection.getURL().getPath();
            if (discoveryFails &&
                (path.endsWith("properties") || path.endsWith("evidencekeys"))) {
                throw new IOException("The cloud could not be reached.");
            }
            if (path.endsWith("properties")) {
                return accessiblePropertiesResponse;
            }
            if (path.endsWith("evidencekeys")) {
                return evidenceKeysResponse;
            }
            calls.add(form(new String(
                (byte[]) invocation.getArgument(2), StandardCharsets.UTF_8)));
            if (answer == null) {
                throw new IOException("The cloud could not be reached.");
            }
            return answer;
        }).when(httpClient).postData(any(), anyMap(), (byte[]) any());
    }

    /**
     * The fields of a form. A name given twice, in any case, is recorded
     * in {@link #repeated}, and {@link #process} fails the test on it, so a
     * second transaction or license cannot hide behind the first.
     */
    private Map<String, String> form(String body) throws Exception {
        Map<String, String> fields =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String pair : body.split("&")) {
            int at = pair.indexOf('=');
            String name = URLDecoder.decode(
                at < 0 ? pair : pair.substring(0, at), "UTF-8");
            String value = at < 0 ? "" :
                URLDecoder.decode(pair.substring(at + 1), "UTF-8");
            if (fields.containsKey(name)) {
                repeated.add(name + " in " + body);
            }
            fields.put(name, value);
        }
        return fields;
    }

    private CloudRequestEngineBuilder builder() {
        return new CloudRequestEngineBuilder(loggerFactory, httpClient)
            .setResourceKey("resourcekey");
    }

    /** What one request gave, read after processing. */
    private static final class Read {
        String humanConfidence;
        String source;
        String humanConfidenceReason;
        String sourceReason;
        final List<FlowError> errors = new ArrayList<>();
    }

    /**
     * Process the Evidence. A request that carries a sealed result is
     * given the id of a page the engine served, as the page sends it.
     */
    private Read process(
        CloudRequestEngine engine,
        Map<String, String> evidence) throws Exception {
        if (evidence.containsKey("query.humanconfidence")) {
            evidence = new LinkedHashMap<>(evidence);
            evidence.put("query.humanconfidencepage",
                ((CloudRequestEngineDefault) engine)
                    .newHumanConfidencePage().getId());
        }
        Read read = new Read();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(evidence);
            data.process();
            read(data, read);
            assertTrue(repeated.isEmpty(),
                "A call holds a name twice: " + repeated);
            data.getErrors().forEach(read.errors::add);
        }
        return read;
    }

    /** The Property of the {@code derived} Element Data, read as text. */
    private static AspectPropertyValue<String> property(
        FlowData data,
        String name) {
        return AspectPropertyValues.checkedValue(name,
            data.get(HumanConfidenceElement.ELEMENT_DATA_KEY).get(name),
            String.class);
    }

    private static void read(FlowData data, Read read) {
        AspectPropertyValue<String> value =
            property(data, HumanConfidenceElement.HUMAN_CONFIDENCE);
        AspectPropertyValue<String> source =
            property(data, HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE);
        read.humanConfidence = value.hasValue() ? value.getValue() : null;
        read.humanConfidenceReason =
            value.hasValue() ? null : value.getNoValueMessage();
        read.source = source.hasValue() ? source.getValue() : null;
        read.sourceReason =
            source.hasValue() ? null : source.getNoValueMessage();
    }

    private static Map<String, String> sealed() {
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("query.User-Agent", "iPhone");
        evidence.put("query.humanconfidence", SEALED);
        return evidence;
    }

    /**
     * A sealed result that redeems gives the Value in the response as
     * HumanConfidence, with HumanConfidenceSource Passive or Active as the
     * response gives it, and the call carries the sealed result exactly as
     * it arrived and the License Key.
     */
    @ParameterizedTest
    @CsvSource({
        "High, Active", "Medium, Active", "Low, Active",
        "High, Passive", "Medium, Passive", "Low, Passive" })
    public void redeemedValueIsGivenWithItsSource(String value, String given)
        throws Exception {
        answer = "{'derived':{'humanconfidence':'" + value
            + "','humanconfidencesource':'" + given + "'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), sealed());

        assertEquals(value, read.humanConfidence);
        assertEquals(given, read.source);
        assertNull(read.sourceReason);
        assertEquals(1, calls.size());
        assertEquals(SEALED, calls.get(0).get("humanconfidence"));
        assertEquals(LICENSE, calls.get(0).get("license"));
        assertNotNull(calls.get(0).get("transaction"));
        assertNull(calls.get(0).get("humanconfidencepage"));
        assertTrue(read.errors.isEmpty(), read.errors.toString());
    }

    /**
     * The page id is for the browser, so Evidence whose key strips to
     * humanconfidencepage is never sent, under any prefix and in any case,
     * whether or not the request carries a sealed result.
     */
    @ParameterizedTest
    @CsvSource({
        "query.humanconfidencepage, true", "cookie.humanconfidencepage, true",
        "header.HumanConfidencePage, true", "humanconfidencepage, true",
        "query.humanconfidencepage, false", "cookie.humanconfidencepage, false",
        "header.HumanConfidencePage, false", "humanconfidencepage, false" })
    public void pageIdIsNeverSent(String key, boolean withSealedResult)
        throws Exception {
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Active'}}";
        answerJsonCalls();
        Map<String, String> evidence = withSealedResult ?
            sealed() : new LinkedHashMap<>();
        evidence.put("query.User-Agent", "iPhone");
        evidence.put(key, "page-id");

        process(builder().setLicenseKey(LICENSE).build(), evidence);

        assertEquals(1, calls.size());
        for (Map.Entry<String, String> field : calls.get(0).entrySet()) {
            assertFalse("humanconfidencepage".equalsIgnoreCase(field.getKey()),
                field.toString());
            assertFalse("page-id".equals(field.getValue()), field.toString());
        }
    }

    /** Each answer that does not redeem, with the message it gives. */
    static Stream<Arguments> answersThatDoNotRedeem() {
        return Stream.of(
            Arguments.of("{'derived':{'humanconfidence':'Unknown',"
                + "'humanconfidencesource':'Active'}}",
                "No value: the remote server returned a HumanConfidence this package does not know. Update the package."),
            Arguments.of("{'derived':{'humanconfidence':null,"
                + "'humanconfidencesource':'Active'}}",
                "No value: the remote server returned a HumanConfidence this package does not know. Update the package."),
            Arguments.of("{'derived':{'humanconfidence':'high',"
                + "'humanconfidencesource':'Active'}}",
                "No value: the remote server returned a HumanConfidence this package does not know. Update the package."),
            Arguments.of("{'derived':{}}",
                "No value: the remote server returned no HumanConfidence. Check that the cloud endpoint supports Human Confidence."),
            Arguments.of("{'device':{'value':'1'}}",
                "No value: the remote server returned no HumanConfidence. Check that the cloud endpoint supports Human Confidence."),
            Arguments.of("{'derived':{'humanconfidence':'High'}}",
                "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package."),
            Arguments.of("{'derived':{'humanconfidence':'High',"
                + "'humanconfidencesource':'active'}}",
                "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package."),
            Arguments.of("{'derived':{'humanconfidence':'High',"
                + "'humanconfidencesource':'Unknown'}}",
                "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package."),
            Arguments.of("{'derived':{'humanconfidence':'High',"
                + "'humanconfidencesource':null}}",
                "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package."));
    }

    /**
     * Each answer that does not hold a redeemed Value and source gives
     * Medium and HumanConfidenceSource no value, with the message for that
     * case, and the read adds no error of its own.
     */
    @ParameterizedTest
    @MethodSource("answersThatDoNotRedeem")
    public void answerWithoutARedeemedValueGivesMediumAndNoSource(
        String body,
        String message) throws Exception {
        answer = body;
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals(message, read.sourceReason);
        for (FlowError error : read.errors) {
            assertFalse(error.getFlowElement()
                instanceof HumanConfidenceElement, error.toString());
        }
    }

    /**
     * Where the response holds humanconfidencesource as null, its null
     * reason, which the remote server words for the redemption's status,
     * reaches HumanConfidenceSource unchanged, and no status Property is
     * added.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "No value: the sealed result expired. Redeem it within 10 seconds of it being made.",
        "No value: the sealed result was replayed. Each one redeems once, so get a new one from the page.",
        "No value: the sealed result was unreadable. Send it exactly as the page received it, with its transaction.",
        "No value: the redemption was unconfirmed. Try again." })
    public void nullSourceGivesTheCloudsReasonUnchanged(String reason)
        throws Exception {
        answer = "{'derived':{'humanconfidence':'Medium',"
            + "'humanconfidencesource':null,"
            + "'humanconfidencesourcenullreason':'" + reason + "'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        Map<String, String> evidence = new LinkedHashMap<>(sealed());
        evidence.put("query.humanconfidencepage",
            ((CloudRequestEngineDefault) engine)
                .newHumanConfidencePage().getId());
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(evidence);
            data.process();
            Read read = new Read();
            read(data, read);
            assertEquals("Medium", read.humanConfidence);
            assertNull(read.source);
            assertEquals(reason, read.sourceReason);
            assertEquals(new java.util.HashSet<>(Arrays.asList(
                    HumanConfidenceElement.HUMAN_CONFIDENCE,
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE)),
                new java.util.HashSet<>(data.get(
                    HumanConfidenceElement.ELEMENT_DATA_KEY)
                    .asKeyMap().keySet()));
            assertTrue(data.getErrors() == null ||
                data.getErrors().isEmpty(), String.valueOf(data.getErrors()));
        }
        assertEquals(
            "device.value,derived.HumanConfidence,derived.HumanConfidenceSource",
            calls.get(0).get("values"));
    }

    /**
     * Where the cloud's errors say the credential does not cover
     * HumanConfidence, the sealed result is not redeemed, and the message
     * says so. The failure is recorded once, as the Cloud Request Engine's
     * error.
     */
    @Test
    public void notCoveredGivesMediumAndItsMessage() throws Exception {
        answer = "{'errors':['The License Key does not cover the "
            + "HumanConfidence property.']}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();

        Read read = process(engine, sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: the License Key does not cover HumanConfidence. Use a License Key valid for Human Confidence.",
            read.sourceReason);
        assertEquals(1, read.errors.size(), read.errors.toString());
        assertTrue(read.errors.get(0).getFlowElement() == engine);
    }

    /**
     * Without a License Key the sealed result is not redeemed, whatever
     * the answer holds.
     */
    @Test
    public void withoutALicenseKeyTheValueIsMedium() throws Exception {
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Active'}}";
        answerJsonCalls();

        Read read = process(builder().build(), sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: the Cloud Request Engine has no License Key. Give it a License Key valid for Human Confidence.",
            read.sourceReason);
    }

    /**
     * A failed request gives Medium and HumanConfidenceSource no value. The
     * failure is recorded once, as the Cloud Request Engine's error, and
     * the element adds none.
     */
    @Test
    public void failedRequestGivesMediumAndOneEngineError() throws Exception {
        answer = null;
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();

        Read read = process(engine, sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: the request to the remote server failed or timed out. Check the connection to the remote server and try again.",
            read.sourceReason);
        assertEquals(1, read.errors.size(), read.errors.toString());
        assertTrue(read.errors.get(0).getFlowElement() == engine);
    }

    /**
     * Without a License Key the sealed result is not redeemed, but a failed
     * request is still recorded once, as the Cloud Request Engine's error,
     * where no other element reads the answer.
     */
    @Test
    public void withoutALicenseKeyAFailedRequestIsOneEngineError()
        throws Exception {
        answer = null;
        answerJsonCalls();
        CloudRequestEngine engine = builder().build();

        Read read = process(engine, sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: the Cloud Request Engine has no License Key. Give it a License Key valid for Human Confidence.",
            read.sourceReason);
        assertEquals(1, calls.size());
        assertEquals(1, read.errors.size(), read.errors.toString());
        assertTrue(read.errors.get(0).getFlowElement() == engine);
    }

    /**
     * Without a transaction kept for the page the sealed result is not
     * redeemed, but a failed request is still recorded once, as the Cloud
     * Request Engine's error, where no other element reads the answer.
     */
    @Test
    public void withoutAKeptTransactionAFailedRequestIsOneEngineError()
        throws Exception {
        answer = null;
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        Read read = new Read();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(sealed());
            data.addEvidence("query.humanconfidencepage", "NOT-A-PAGE-ID");
            data.process();
            read(data, read);
            data.getErrors().forEach(read.errors::add);
        }

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: no transaction is kept for this page. Send the sealed result once, with its page id, to the server that served the page.",
            read.sourceReason);
        assertEquals(1, calls.size());
        assertNull(calls.get(0).get("humanconfidence"));
        assertEquals(1, read.errors.size(), read.errors.toString());
        assertTrue(read.errors.get(0).getFlowElement() == engine);
    }

    /**
     * A Pipeline with no Cloud Request Engine gives Medium and HumanConfidenceSource
     * no value, with the message that says so.
     */
    @Test
    public void withoutACloudRequestEngineTheValueIsMedium() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(null).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(sealed());
            data.process();
            Read read = new Read();
            read(data, read);
            assertEquals("Medium", read.humanConfidence);
            assertNull(read.source);
            assertEquals("No value: nothing in the Pipeline redeems the sealed result. Add a Cloud Request Engine with a License Key valid for Human Confidence, as the package documentation shows.",
                read.sourceReason);
        }
    }

    /**
     * A Pipeline that has a Cloud Request Engine, where this element was
     * not given it, has nothing that redeems, so the message says nothing
     * in the Pipeline redeems the sealed result.
     */
    @Test
    public void withACloudRequestEngineButNothingThatRedeems()
        throws Exception {
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(null).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(sealed());
            data.process();
            Read read = new Read();
            read(data, read);
            assertEquals("Medium", read.humanConfidence);
            assertNull(read.source);
            assertEquals(
                "No value: nothing in the Pipeline redeems the sealed result. Add a Cloud Request Engine with a License Key valid for Human Confidence, as the package documentation shows.",
                read.sourceReason);
        }
    }

    /**
     * A configuration file names the builder in full and asks the element to
     * find the Cloud Request Engine in its Pipeline.
     */
    @Test
    public void builtFromConfigurationReadsThePipelinesEngine()
        throws Exception {
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Passive'}}";
        answerJsonCalls();
        ElementOptions request = new ElementOptions();
        request.builderName = "CloudRequestEngineBuilder";
        request.buildParameters.put("LicenseKey", LICENSE);
        ElementOptions confidence = new ElementOptions();
        confidence.builderName =
            HumanConfidenceElementBuilder.class.getName();
        confidence.buildParameters.put("FindRequestEngine", "true");
        PipelineOptions options = new PipelineOptions();
        options.elements.add(request);
        options.elements.add(confidence);
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addElementBuilder(builder())
                .buildFromConfiguration(options)) {
            CloudRequestEngineDefault engine =
                pipeline.getElement(CloudRequestEngineDefault.class);
            Map<String, String> sealed = sealed();
            sealed.put("query.humanconfidencepage",
                engine.newHumanConfidencePage().getId());
            Map<String, String> plain = new LinkedHashMap<>();
            plain.put("query.User-Agent", "iPhone");
            for (Map<String, String> evidence :
                Arrays.asList(plain, sealed)) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence(evidence);
                    data.process();
                    Read read = new Read();
                    read(data, read);
                    assertEquals("High", read.humanConfidence);
                    assertEquals("Passive", read.source, read.sourceReason);
                }
            }
        }
    }

    /**
     * In a recovery period the engine makes no request, so a sealed result
     * that could otherwise be redeemed gives the recovery period's reason,
     * and the transaction kept for its page stays kept for a later request.
     */
    @Test
    public void inARecoveryPeriodGivesItsReasonAndKeepsTheTransaction()
        throws Exception {
        answerJsonCalls();
        discoveryFails = true;
        CloudRequestEngine engine = builder()
            .setLicenseKey(LICENSE)
            .setFailuresToEnterRecovery(1)
            .setRecoverySeconds(60)
            .build();
        Map<String, String> evidence = new LinkedHashMap<>(sealed());
        evidence.put("query.humanconfidencepage",
            ((CloudRequestEngineDefault) engine)
                .newHumanConfidencePage().getId());
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build()) {
            // Requests whose discovery fails start the recovery period.
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    data.process();
                }
            }
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence(evidence);
                data.process();
                Read read = new Read();
                read(data, read);
                assertEquals("Medium", read.humanConfidence);
                assertNull(read.source);
                assertEquals(HumanConfidenceElement.SEALED_NO_REQUEST,
                    read.sourceReason);
                assertTrue(((CloudRequestEngineDefault) engine)
                    .keepsTransactionFor(data),
                    "The page's transaction stays kept.");
            }
        }
        assertTrue(calls.isEmpty(), "No JSON call is made: " + calls);
    }

    /**
     * Each message is worded exactly as the Human Confidence
     * specification's table gives it, the same in every language.
     */
    @Test
    public void theMessagesAreTheSpecificationsWording() {
        assertEquals(
            "No value: nothing in the Pipeline redeems the sealed result. Add a Cloud Request Engine with a License Key valid for Human Confidence, as the package documentation shows.",
            HumanConfidenceElement.SEALED_NOTHING_REDEEMS);
        assertEquals(
            "No value: the Cloud Request Engine has no License Key. Give it a License Key valid for Human Confidence.",
            HumanConfidenceElement.SEALED_NO_LICENSE_KEY);
        assertEquals(
            "No value: no transaction is kept for this page. Send the sealed result once, with its page id, to the server that served the page.",
            HumanConfidenceElement.SEALED_NO_TRANSACTION);
        assertEquals(
            "No value: the Cloud Request Engine made no request, because it is in a recovery period. Try again later.",
            HumanConfidenceElement.SEALED_NO_REQUEST);
        assertEquals(
            "No value: the request to the remote server failed or timed out. Check the connection to the remote server and try again.",
            HumanConfidenceElement.SEALED_REQUEST_FAILED);
        assertEquals(
            "No value: the License Key does not cover HumanConfidence. Use a License Key valid for Human Confidence.",
            HumanConfidenceElement.SEALED_NOT_COVERED);
        assertEquals(
            "No value: the remote server returned no HumanConfidence. Check that the cloud endpoint supports Human Confidence.",
            HumanConfidenceElement.SEALED_NO_HUMAN_CONFIDENCE);
        assertEquals(
            "No value: the remote server returned a HumanConfidence this package does not know. Update the package.",
            HumanConfidenceElement.SEALED_UNKNOWN_HUMAN_CONFIDENCE);
        assertEquals(
            "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package.",
            HumanConfidenceElement.SEALED_UNKNOWN_SOURCE);
    }

    /**
     * An element built with no Cloud Request Engine at all builds in a
     * Pipeline that has none. A sealed request gives Medium and no source
     * with no error and no request, and any other request gives each
     * Property no value and a message that says the Pipeline has no Cloud
     * Request Engine.
     */
    @Test
    public void withoutAnyCloudRequestEngineThePipelineStillWorks()
        throws Exception {
        answerJsonCalls();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(
                    new HumanConfidenceElementBuilder(loggerFactory).build())
                .build()) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence(sealed());
                data.process();
                Read read = new Read();
                read(data, read);
                assertEquals("Medium", read.humanConfidence);
                assertNull(read.source);
                assertEquals("No value: nothing in the Pipeline redeems the sealed result. Add a Cloud Request Engine with a License Key valid for Human Confidence, as the package documentation shows.",
                    read.sourceReason);
                assertTrue(data.getErrors() == null ||
                    data.getErrors().isEmpty(), String.valueOf(
                    data.getErrors()));
            }
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("query.User-Agent", "iPhone");
                data.process();
                for (String name : Arrays.asList(
                    HumanConfidenceElement.HUMAN_CONFIDENCE,
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE)) {
                    AspectPropertyValue<String> value =
                        property(data, name);
                    assertFalse(value.hasValue(), name);
                    assertEquals(HumanConfidenceElement.NO_REQUEST_ENGINE,
                        value.getNoValueMessage(), name);
                }
                assertTrue(data.getErrors() == null ||
                    data.getErrors().isEmpty(), String.valueOf(
                    data.getErrors()));
            }
        }
        assertTrue(calls.isEmpty(), "A request was made: " + calls);
    }

    /**
     * An element given a Cloud Request Engine that is not in its Pipeline
     * gives each Property no value on a request without a sealed result,
     * and a message that says the Pipeline has no Cloud Request Engine.
     */
    @Test
    public void withTheEngineOutsideThePipelineTheMessageSaysSo()
        throws Exception {
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(plain());
            data.process();
            for (String name : Arrays.asList(
                HumanConfidenceElement.HUMAN_CONFIDENCE,
                HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE)) {
                AspectPropertyValue<String> value =
                    property(data, name);
                assertFalse(value.hasValue(), name);
                assertEquals(HumanConfidenceElement.NO_REQUEST_ENGINE,
                    value.getNoValueMessage(), name);
            }
        }
        assertTrue(calls.isEmpty(), "A request was made: " + calls);
    }

    /**
     * Two reads of HumanConfidence for one request make one request to the
     * remote server.
     */
    @Test
    public void twoReadsMakeOneRequest() throws Exception {
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Active'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(sealed());
            data.addEvidence("query.humanconfidencepage",
                ((CloudRequestEngineDefault) engine)
                    .newHumanConfidencePage().getId());
            data.process();
            Read first = new Read();
            Read second = new Read();
            read(data, first);
            read(data, second);
            assertEquals("High", first.humanConfidence);
            assertEquals("High", second.humanConfidence);
        }
        assertEquals(1, calls.size());
    }

    /**
     * A request that carries a sealed result is neither stored in nor
     * served from the cache, so the same Evidence twice makes two calls.
     * A request without one is cached as before.
     */
    @Test
    public void sealedRequestIsNotCached() throws Exception {
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Active'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder()
            .setLicenseKey(LICENSE)
            .setCacheSize(10)
            .build();

        process(engine, sealed());
        process(engine, sealed());
        assertEquals(2, calls.size());

        Map<String, String> plain = new LinkedHashMap<>();
        plain.put("query.User-Agent", "iPhone");
        process(engine, plain);
        process(engine, plain);
        assertEquals(3, calls.size());
    }

    /**
     * Evidence under any prefix whose key strips to transaction or
     * challenge, in any letter case, is left out of a call that carries a
     * sealed result, which holds the transaction kept for the page. A call
     * without a sealed result sends it as before.
     */
    @Test
    public void sealedCallHoldsNoTransactionFromTheRequest() throws Exception {
        // The cloud service lists query.transaction as Evidence it accepts.
        evidenceKeysResponse = "['query.User-Agent','query.transaction']";
        answer = "{'derived':{'humanconfidence':'High',"
            + "'humanconfidencesource':'Active'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        Map<String, String> evidence = sealed();
        evidence.put("query.transaction", "from-the-page");
        evidence.put("header.Transaction", "from-a-header");
        evidence.put("cookie.CHALLENGE", "from-a-cookie");
        evidence.put("query.51D_x&transaction", "named-in-the-key");

        process(engine, evidence);

        // The only transaction is the one the engine kept for the page.
        for (String name : calls.get(0).keySet()) {
            assertFalse(name.equalsIgnoreCase("challenge"), name);
        }
        assertNotNull(calls.get(0).get("transaction"));
        for (String value : calls.get(0).values()) {
            assertFalse(value.startsWith("from-"), value);
        }

        evidence.remove("query.humanconfidence");
        evidence.remove("query.51D_x&transaction");
        process(engine, evidence);
        assertEquals("from-the-page", calls.get(1).get("transaction"));
    }

    /**
     * A call that carries a sealed result names derived.HumanConfidence
     * and derived.HumanConfidenceSource, each added where the configured list does not hold it, and the
     * report of Properties the answer left out does not name it.
     */
    @Test
    public void sealedCallNamesHumanConfidence() throws Exception {
        answer = "{'device':{'value':'1'},"
            + "'derived':{'humanconfidence':'Low',"
            + "'humanconfidencesource':'Passive'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder()
            .setLicenseKey(LICENSE)
            .setRequestedProperties("device.value")
            .build();

        Read read = process(engine, sealed());

        assertEquals("Low", read.humanConfidence);
        assertEquals("device.value,derived.HumanConfidence,"
            + "derived.HumanConfidenceSource",
            calls.get(0).get("values"));
        for (String warning : warnings()) {
            assertFalse(warning.toLowerCase().contains("humanconfidence"),
                warning);
        }
    }

    /**
     * With no configured Requested Properties, a call that carries a sealed
     * result names every Property the keys give, here device.value, and
     * derived.HumanConfidence and derived.HumanConfidenceSource, so the
     * answer loses none of the others. The report of Properties the answer
     * left out does not name HumanConfidence. A call without a sealed
     * result names no values.
     */
    @Test
    public void sealedCallNamesHumanConfidenceWithNoRequestedProperties()
        throws Exception {
        answer = "{'device':{'value':'1'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();

        process(engine, sealed());

        assertEquals(
            "device.value,derived.HumanConfidence,derived.HumanConfidenceSource",
            calls.get(0).get("values"));
        for (String warning : warnings()) {
            assertFalse(warning.toLowerCase().contains("humanconfidence"),
                warning);
        }

        Map<String, String> evidence = sealed();
        evidence.remove("query.humanconfidence");
        process(engine, evidence);
        assertNull(calls.get(1).get("values"));
    }

    /**
     * No log entry and no error message holds any part of the sealed
     * result, the License Key, or the transaction, here where the cloud
     * quotes the first two in an error and a warning, and other prefixes
     * give the same names.
     */
    @Test
    public void noLogEntryHoldsTheSealedResultOrTransaction() throws Exception {
        answer = "{'errors':['Bad " + SEALED + " for " + LICENSE + "']," +
            "'warnings':['Seen " + SEALED + " with " + LICENSE + "']}";
        answerJsonCalls();
        Map<String, String> evidence = sealed();
        evidence.put("cookie.humanconfidence", SEALED + "-COOKIE");
        evidence.put("header.humanconfidence", SEALED + "-HEADER");
        evidence.put("cookie.transaction", "TRANSACTION-VALUE");
        evidence.put("header.transaction", "TRANSACTION-VALUE");

        Read read = process(builder().setLicenseKey(LICENSE).build(), evidence);

        List<String> logged = warnings();
        for (TestLogger logger : loggerFactory.loggers) {
            logged.addAll(logger.errorsLogged);
        }
        for (FlowError error : read.errors) {
            logged.add(String.valueOf(error.getThrowable().getMessage()));
        }
        for (String entry : logged) {
            for (String secret : Arrays.asList(SEALED, LICENSE)) {
                for (int i = 0; i + 4 <= secret.length(); i++) {
                    assertFalse(entry.contains(secret.substring(i, i + 4)),
                        entry);
                }
            }
            assertFalse(entry.contains("TRANSACTION-VALUE"), entry);
        }
        assertTrue(logged.stream().anyMatch(m -> m.contains("Seen [hidden]")),
            "The cloud's warning was not logged: " + logged);
    }

    /**
     * On a request without a sealed result the two Properties are the ones
     * in the response's derived member, and a Property the response gives
     * as null has no value and the cloud's reason.
     */
    @Test
    public void unsealedRequestReadsTheResponse() throws Exception {
        answer = "{'derived':{'humanconfidence':null,"
            + "'humanconfidencenullreason':'The key does not include it.',"
            + "'humanconfidencesource':'Passive'}}";
        answerJsonCalls();
        Map<String, String> plain = new LinkedHashMap<>();
        plain.put("query.User-Agent", "iPhone");

        Read read = process(builder().setLicenseKey(LICENSE).build(), plain);

        assertNull(read.humanConfidence);
        assertEquals("The key does not include it.",
            read.humanConfidenceReason);
        assertEquals("Passive", read.source);
        assertNull(calls.get(0).get("humanconfidence"));
    }

    /**
     * On a request that carries a sealed result, a HumanConfidence in the
     * response other than exactly High, Medium or Low gives Medium and
     * HumanConfidenceSource no value, with the message for that case. That covers a fresh sealed result, a word in another case,
     * Unknown, an empty value and a value that is not a JSON string.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "'SEALED-RESULT-FROM-THE-CLOUD'",
        "'high'",
        "'Unknown'",
        "''",
        "1",
        "true",
        "{'value':'High'}",
        "['High']",
    })
    public void sealedValueOutsideHighMediumAndLowGivesMediumAndNoSource(
        String value) throws Exception {
        answer = "{'derived':{'humanconfidence':" + value
            + ",'humanconfidencesource':'Passive'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), sealed());

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals("No value: the remote server returned a HumanConfidence this package does not know. Update the package.",
            read.sourceReason);
        for (FlowError error : read.errors) {
            assertFalse(error.getFlowElement()
                instanceof HumanConfidenceElement, error.toString());
        }
    }

    /**
     * On a request without a sealed result, each of the HumanConfidence
     * Property's values in the response is given as it is.
     */
    @ParameterizedTest
    @ValueSource(strings = { "High", "Medium", "Low" })
    public void unsealedPropertyValueIsGiven(String value) throws Exception {
        answer = "{'derived':{'humanconfidence':'" + value
            + "','humanconfidencesource':'Passive'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), plain());

        assertEquals(value, read.humanConfidence);
        assertEquals("Passive", read.source);
    }

    /**
     * On a request without a sealed result, a value in the response that is
     * High, Medium or Low in another letter case is given as High, Medium
     * or Low.
     */
    @ParameterizedTest
    @CsvSource({ "high,High", "MEDIUM,Medium", "lOw,Low" })
    public void unsealedPropertyValueInAnotherCaseIsGivenAsTheValue(
        String sent,
        String given) throws Exception {
        answer = "{'derived':{'humanconfidence':'" + sent
            + "','humanconfidencesource':'Passive'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), plain());

        assertEquals(given, read.humanConfidence);
        assertEquals("Passive", read.source);
    }

    /**
     * On a request without a sealed result, an answer whose HumanConfidence
     * is text other than High, Medium or Low holds a sealed result, which
     * this request cannot redeem. HumanConfidence is Medium and
     * HumanConfidenceSource has no value, with the message for the
     * credential the engine has, and the sealed result is in neither
     * Property.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "SEALED-RESULT-FROM-THE-CLOUD",
        "Unknown",
        "UNKNOWN",
    })
    public void unsealedRequestGivenASealedResultGivesMediumAndNoSource(
        String value) throws Exception {
        answer = "{'derived':{'humanconfidence':'" + value
            + "','humanconfidencesource':'Active'}}";
        answerJsonCalls();

        Read licensed =
            process(builder().setLicenseKey(LICENSE).build(), plain());
        Read resourceKeyOnly = process(builder().build(), plain());

        assertEquals("Medium", licensed.humanConfidence);
        assertNull(licensed.source);
        assertEquals(HumanConfidenceElement.SEALED_NOT_COVERED,
            licensed.sourceReason);
        assertEquals("Medium", resourceKeyOnly.humanConfidence);
        assertNull(resourceKeyOnly.source);
        assertEquals(HumanConfidenceElement.SEALED_NO_LICENSE_KEY,
            resourceKeyOnly.sourceReason);
        for (Read read : Arrays.asList(licensed, resourceKeyOnly)) {
            for (FlowError error : read.errors) {
                assertFalse(error.getFlowElement()
                    instanceof HumanConfidenceElement, error.toString());
            }
        }
    }

    /**
     * A pass-through engine for derived placed before the element writes
     * the cloud's sealed result as HumanConfidence. The element replaces it,
     * so the Pipeline still gives Medium and no source.
     */
    @Test
    public void passThroughBeforeTheElementGivenASealedResultGivesMedium()
        throws Exception {
        accessiblePropertiesResponse = "{'Products': {'derived': {"
            + "'DataTier': 'tier', 'Properties': ["
            + "{'Name': 'HumanConfidence', 'Type': 'String', "
            + "'Category': 'Test'}, "
            + "{'Name': 'HumanConfidenceSource', 'Type': 'String', "
            + "'Category': 'Test'}]}}}";
        answer = "{'derived':{'humanconfidence':'SEALED-RESULT-FROM-THE-"
            + "CLOUD','humanconfidencesource':'Passive'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().build();
        Read read = new Read();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .setSuppressProcessException(true)
                .addFlowElement(engine)
                .addFlowElement(new CloudPassThroughEngineBuilder(
                    loggerFactory, "derived").build())
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(plain());
            data.process();
            read(data, read);
            data.getErrors().forEach(read.errors::add);
        }

        assertEquals("Medium", read.humanConfidence);
        assertNull(read.source);
        assertEquals(HumanConfidenceElement.SEALED_NO_LICENSE_KEY,
            read.sourceReason);
        assertTrue(read.errors.isEmpty(), read.errors.toString());
    }

    /**
     * On a request without a sealed result, a HumanConfidence given as null
     * with no reason has no value, and a read of it says so plainly.
     */
    @Test
    public void unsealedNullWithoutAReasonHasAPlainReason() throws Exception {
        answer = "{'derived':{'humanconfidence':null,"
            + "'humanconfidencesource':'Passive'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), plain());

        assertNull(read.humanConfidence);
        assertEquals(HumanConfidenceElement.NULL_NO_REASON,
            read.humanConfidenceReason);
    }

    /**
     * A humanconfidence of only white space, with the id of a page the
     * engine served, is no sealed result. The call holds neither it nor a
     * transaction, and both Properties are as on a request without one.
     */
    @ParameterizedTest
    @ValueSource(strings = { " ", "\t " })
    public void whiteSpaceHumanConfidenceIsNoSealedResult(String blank)
        throws Exception {
        answer = "{'derived':{'humanconfidence':'Low',"
            + "'humanconfidencesource':'Passive'}}";
        answerJsonCalls();
        Map<String, String> evidence = plain();
        evidence.put("query.humanconfidence", blank);

        Read unsealed =
            process(builder().setLicenseKey(LICENSE).build(), plain());
        Read read = process(builder().setLicenseKey(LICENSE).build(), evidence);

        assertEquals("Low", read.humanConfidence);
        assertEquals("Passive", read.source);
        assertEquals(unsealed.humanConfidence, read.humanConfidence);
        assertEquals(unsealed.source, read.source);
        assertEquals(unsealed.humanConfidenceReason,
            read.humanConfidenceReason);
        assertEquals(2, calls.size());
        assertNull(calls.get(1).get("humanconfidence"));
        assertNull(calls.get(1).get("transaction"));
        assertTrue(read.errors.isEmpty(), read.errors.toString());
    }

    /**
     * On a request without a sealed result, a HumanConfidence in the
     * response that is not text, or is empty, has no value and the Missing
     * Properties reason, as for a Property the response leaves out. The
     * resource key here gives no derived Properties. HumanConfidenceSource
     * is still the one in the response.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "''",
        "1",
        "true",
        "{'value':'High'}",
        "['High']",
    })
    public void unsealedValueOutsideThePropertyValuesHasNoValue(String value)
        throws Exception {
        answer = "{'derived':{'humanconfidence':" + value
            + ",'humanconfidencesource':'Passive'}}";
        answerJsonCalls();

        Read read = process(builder().setLicenseKey(LICENSE).build(), plain());

        assertNull(read.humanConfidence);
        assertEquals(
            String.format(MissingPropertyMessages.PREFIX,
                HumanConfidenceElement.HUMAN_CONFIDENCE, "derived") +
            String.format(MissingPropertyMessages.PRODUCT_NOT_IN_CLOUD_RESOURCE,
                "derived"),
            read.humanConfidenceReason);
        assertEquals("Passive", read.source);
    }

    /**
     * On a request without a sealed result, a Property the response leaves
     * out has no value and the Missing Properties reason. The resource key
     * here gives the derived Properties, so the reason lists them.
     */
    @Test
    public void unsealedPropertyLeftOutHasTheMissingPropertiesReason()
        throws Exception {
        accessiblePropertiesResponse = "{'Products': {'derived': {" +
            "'DataTier': 'tier','Properties': [" +
            "{'Name': 'HumanConfidence','Type': 'String'," +
            "'Category': 'Bot Detection'}," +
            "{'Name': 'HumanConfidenceSource','Type': 'String'," +
            "'Category': 'Bot Detection'}]}}}";
        answer = "{'derived':{'humanconfidence':'High'}}";
        answerJsonCalls();
        CloudRequestEngine engine = builder().setLicenseKey(LICENSE).build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine)
                .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                    .setRequestEngine(engine).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence(plain());
            data.process();
            AspectPropertyValue<String> source =
                property(data, HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE);
            assertFalse(source.hasValue());
            assertEquals(
                String.format(MissingPropertyMessages.PREFIX,
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE,
                    "derived") +
                String.format(
                    MissingPropertyMessages.PROPERTY_NOT_IN_CLOUD_RESOURCE,
                    "derived",
                    "HumanConfidence,HumanConfidenceSource"),
                source.getNoValueMessage());
        }
    }

    private static Map<String, String> plain() {
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("query.User-Agent", "iPhone");
        return evidence;
    }

    private List<String> warnings() {
        List<String> warnings = new ArrayList<>();
        for (TestLogger logger : loggerFactory.loggers) {
            warnings.addAll(logger.warningsLogged);
        }
        return warnings;
    }
}
