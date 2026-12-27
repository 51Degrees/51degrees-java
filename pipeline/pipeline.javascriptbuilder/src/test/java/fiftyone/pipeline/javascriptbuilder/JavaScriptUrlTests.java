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

package fiftyone.pipeline.javascriptbuilder;

import fiftyone.common.testhelpers.TestLogger;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.data.Evidence;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElement;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.javascriptbuilder.helpers.AcceptingElement;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElement;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks the callback URL the rendered script is given. These tests render
 * the script only and need no browser. The script is not minified, so it is
 * read as the template writes it. {@link JavaScriptMinifyTests} checks that
 * the minified script carries the same values.
 */
public class JavaScriptUrlTests {
    private final TestLoggerFactory loggerFactory;

    public JavaScriptUrlTests() {
        ILoggerFactory internalLogger = mock(ILoggerFactory.class);
        when(internalLogger.getLogger(anyString()))
            .thenReturn(mock(Logger.class));
        loggerFactory = new TestLoggerFactory(internalLogger);
    }

    private String render(String contextRoot) throws Exception {
        JavaScriptBuilderElementBuilder builder =
            new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false);
        if (contextRoot != null) {
            builder.setContextRoot(contextRoot);
        }
        JavaScriptBuilderElement jsElement = builder.build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(new AcceptingElement(
                "query.user-agent", "query.id.usage"))
            .addFlowElement(jsElement)
            .build();
             FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("query.user-agent", "iPhone");
            flowData.addEvidence("query.id.usage", "non-marketing");
            flowData.process();
            return flowData.getFromElement(jsElement).getJavaScript();
        }
    }

    /**
     * Every URL the script requests, taken from the fetch and the
     * XMLHttpRequest calls in the rendered script.
     */
    private static List<String> requestUrls(String javaScript) {
        List<String> urls = new ArrayList<>();
        Matcher matcher = Pattern
            .compile("(?:fetch\\(|createCORSRequest\\('POST', )'([^']*)'")
            .matcher(javaScript);
        while (matcher.find()) {
            urls.add(matcher.group(1));
        }
        return urls;
    }

    /**
     * The script is given protocol, host and endpoint only, as the .NET
     * builder renders it. Query evidence reaches the script through the
     * parameters object and nowhere else, so every builder renders the same
     * script for the same request.
     */
    @Test
    public void Url_CarriesNoQueryEvidence() throws Exception {
        String javaScript = render(null);

        List<String> urls = requestUrls(javaScript);
        assertFalse(urls.isEmpty(), "No request URL found in the script.");
        for (String url : urls) {
            assertEquals("https://example.com/json", url,
                "The script's URL must carry no query string.");
        }
        // The line assigning the parameters is found without naming the
        // declaration, as JavaScriptBuilderTests does, because the template
        // has named it both "parameters" and "renderedParameters".
        String parameters = null;
        for (String line : javaScript.split("\\r?\\n")) {
            if (line.toLowerCase().contains("parameters =")
                    && line.contains("{")) {
                parameters = line;
                break;
            }
        }
        assertNotNull(parameters, "No parameters object in the script.");
        assertTrue(parameters.contains("\"user-agent\":\"iPhone\""),
            "The parameters object lost the query evidence: " + parameters);
        assertTrue(parameters.contains("\"id.usage\":\"non-marketing\""),
            "The parameters object lost the query evidence: " + parameters);
    }

    /**
     * Evidence keys ignore case, so query Evidence whose prefix is not in
     * lower case reaches the parameters object, and the session id and
     * sequence stay out of it whatever their case.
     */
    @Test
    public void Parameters_QueryPrefixInAnyCase() throws Exception {
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false)
                .build();
        String javaScript;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(new AcceptingElement(
                "query.extra", "query.other"))
            .addFlowElement(jsElement)
            .build();
             FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("Query.Extra", "one");
            flowData.addEvidence("QUERY.Other", "two");
            flowData.addEvidence("Query.Session-Id", "a-session");
            flowData.process();
            javaScript = flowData.getFromElement(jsElement).getJavaScript();
        }
        String parameters = null;
        for (String line : javaScript.split("\\r?\\n")) {
            if (line.toLowerCase().contains("parameters =")
                    && line.contains("{")) {
                parameters = line;
                break;
            }
        }
        assertNotNull(parameters, "No parameters object in the script.");
        assertTrue(parameters.contains("\"Extra\":\"one\""),
            "Query.Extra is not in the parameters: " + parameters);
        assertTrue(parameters.contains("\"Other\":\"two\""),
            "QUERY.Other is not in the parameters: " + parameters);
        assertFalse(parameters.toLowerCase().contains("session-id"),
            "The session id is in the parameters: " + parameters);
    }

    /**
     * A sealed Human Confidence result is never in the JavaScript Builder's
     * output, nor in the JSON it carries, and nor is the page id sent with
     * it, in any case.
     */
    @Test
    public void Parameters_LeaveOutHumanConfidence() throws Exception {
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false)
                .build();
        JsonBuilderElement jsonElement =
            new JsonBuilderElementBuilder(loggerFactory).build();
        String javaScript;
        String json;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(jsonElement)
            .addFlowElement(new AcceptingElement("query.humanconfidence",
                "query.humanconfidencepage", "query.mark"))
            .addFlowElement(jsElement)
            .build();
             FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("query.humanconfidence", "a-sealed-result");
            flowData.addEvidence("Query.HumanConfidencePage", "a-page-id");
            flowData.addEvidence("query.mark", "kept");
            flowData.process();
            javaScript = flowData.getFromElement(jsElement).getJavaScript();
            json = flowData.getFromElement(jsonElement).getJson();
        }
        assertTrue(javaScript.contains("\"mark\":\"kept\""), javaScript);
        for (String output : new String[] { javaScript, json }) {
            assertFalse(output.contains("a-sealed-result"), output);
            assertFalse(output.contains("a-page-id"), output);
        }
    }

    /**
     * The parameters are the query values an element in the Pipeline
     * accepts, the JavaScript Builder's own included, without the session
     * id and the sequence. See
     * <a href="https://github.com/51Degrees/specifications/blob/3e83bc71b118402bc37299dd5de10366f23b1d05/pipeline-specification/pipeline-elements/javascript-builder.md#process">javascript-builder.md</a>.
     */
    @Test
    public void Parameters_AreTheQueryValuesThePipelineAccepts()
        throws Exception {
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false)
                .build();
        String javaScript;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(new AcceptingElement(
                "query.accepted", "header.x-field"))
            .addFlowElement(jsElement)
            .build();
             FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("header.x-field", "a-header");
            flowData.addEvidence("Query.Accepted", "kept");
            flowData.addEvidence("query.field", "left-out");
            flowData.addEvidence("query.51D_field", "left-out");
            flowData.addEvidence("query.fod-js-object-name", "named");
            flowData.addEvidence("query.session-id",
                "12345678-1234-4234-8234-1234567890ab");
            flowData.addEvidence("query.sequence", "1");
            flowData.process();
            javaScript = flowData.getFromElement(jsElement).getJavaScript();
        }
        Matcher parameters = Pattern
            .compile("arameters = .*?(\\{\"[^}]*\\})").matcher(javaScript);
        assertTrue(parameters.find(), "No parameters object in the script.");
        JSONObject expected = new JSONObject()
            .put("Accepted", "kept")
            .put("fod-js-object-name", "named");
        assertTrue(expected.similar(new JSONObject(parameters.group(1))),
            "The parameters are " + parameters.group(1));
        assertFalse(javaScript.contains("left-out"),
            "The script holds a value no element accepts.");
    }

    private JavaScriptBuilderElement builderElement() throws Exception {
        return new JavaScriptBuilderElementBuilder(loggerFactory)
            .setEndpoint("/json")
            .setHost("example.com")
            .setProtocol("https")
            .setMinify(false)
            .build();
    }

    /**
     * The parameters in the script made for a request with query.field.
     */
    private static JSONObject fieldParameters(
        Pipeline pipeline,
        JavaScriptBuilderElement jsElement) throws Exception {
        try (FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("query.field", "a-value");
            flowData.process();
            Matcher parameters = Pattern
                .compile("arameters = .*?(\\{(?:\"[^}]*)?\\})").matcher(
                    flowData.getFromElement(jsElement).getJavaScript());
            assertTrue(parameters.find(),
                "No parameters object in the script.");
            return new JSONObject(parameters.group(1));
        }
    }

    /**
     * A value is a parameter wherever the element that accepts it is in the
     * Pipeline.
     */
    @ParameterizedTest
    @ValueSource(strings = {"before", "after", "nowhere"})
    public void Parameters_AreAcceptedByAnElementAnywhere(String place)
        throws Exception {
        JavaScriptBuilderElement jsElement = builderElement();
        PipelineBuilder builder = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build());
        if (place.equals("before")) {
            builder.addFlowElement(new AcceptingElement("query.field"));
        }
        builder.addFlowElement(jsElement);
        if (place.equals("after")) {
            builder.addFlowElement(new AcceptingElement("query.field"));
        }
        JSONObject expected = new JSONObject();
        if (place.equals("nowhere") == false) {
            expected.put("field", "a-value");
        }
        try (Pipeline pipeline = builder.build()) {
            JSONObject actual = fieldParameters(pipeline, jsElement);
            assertTrue(expected.similar(actual),
                "The parameters are " + actual);
        }
    }

    /**
     * An engine's keys can change when it refreshes, and each script follows
     * the keys accepted at that time.
     */
    @Test
    public void Parameters_FollowTheKeysAcceptedAfterARefresh()
        throws Exception {
        AtomicReference<String> accepted = new AtomicReference<>("query.other");
        EvidenceKeyFilter filter = new EvidenceKeyFilter() {
            @Override
            public boolean include(String key) {
                return accepted.get().equalsIgnoreCase(key);
            }

            @Override
            public Integer order(String key) {
                return include(key) ? 0 : null;
            }
        };
        JavaScriptBuilderElement jsElement = builderElement();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new AcceptingElement(filter))
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(jsElement)
            .build()) {
            for (String key : new String[] {
                "query.other", "query.field", "query.other"}) {
                accepted.set(key);
                JSONObject expected = new JSONObject();
                if (key.equals("query.field")) {
                    expected.put("field", "a-value");
                }
                JSONObject actual = fieldParameters(pipeline, jsElement);
                assertTrue(expected.similar(actual), "With " + key +
                    " accepted the parameters are " + actual);
            }
        }
    }

    /**
     * Flow Data that gives no filter accepts nothing.
     */
    @Test
    public void Parameters_AreNoneWithoutAFilter() throws Exception {
        Evidence evidence = mock(Evidence.class);
        when(evidence.asKeyMap()).thenReturn(
            Collections.<String, Object>singletonMap("query.field", "a-value"));
        FlowData flowData = mock(FlowData.class);
        when(flowData.getEvidence()).thenReturn(evidence);
        Method getParameters = JavaScriptBuilderElement.class
            .getDeclaredMethod("getParameters", FlowData.class);
        getParameters.setAccessible(true);
        assertEquals(Collections.emptyMap(),
            getParameters.invoke(builderElement(), flowData));
    }

    /**
     * Only a key whose prefix is "query" followed by the separator is a
     * query parameter, so a key such as "queryx.field" is left out.
     */
    @Test
    public void Parameters_PrefixWithoutSeparator_IsLeftOut()
        throws Exception {
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json")
                .setHost("example.com")
                .setProtocol("https")
                .setMinify(false)
                .build();
        String javaScript;
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory).build())
            .addFlowElement(new AcceptingElement(
                "query.kept", "queryx.field"))
            .addFlowElement(jsElement)
            .build();
             FlowData flowData = pipeline.createFlowData()) {
            flowData.addEvidence("query.kept", "yes");
            flowData.addEvidence("queryx.field", "not-a-query");
            flowData.process();
            javaScript = flowData.getFromElement(jsElement).getJavaScript();
        }
        String parameters = null;
        for (String line : javaScript.split("\\r?\\n")) {
            if (line.toLowerCase().contains("parameters =")
                    && line.contains("{")) {
                parameters = line;
                break;
            }
        }
        assertNotNull(parameters, "No parameters object in the script.");
        assertTrue(parameters.contains("\"kept\":\"yes\""),
            "query.kept is not in the parameters: " + parameters);
        assertFalse(parameters.contains("not-a-query"),
            "queryx.field is in the parameters: " + parameters);
    }

    /**
     * A context root still sits between the host and the endpoint, and the
     * URL still carries no query string.
     */
    @Test
    public void Url_KeepsContextRoot() throws Exception {
        List<String> urls = requestUrls(render("/app/"));
        assertFalse(urls.isEmpty(), "No request URL found in the script.");
        for (String url : urls) {
            assertEquals("https://example.com/app/json", url);
        }
    }

    /**
     * Loggers for the tests that read what the element logged. No logger is
     * behind them, so each one keeps the name it was created with.
     */
    private final TestLoggerFactory hostLoggerFactory =
        new TestLoggerFactory(null);

    /**
     * Renders one script for each host given, all through the same element,
     * with the host taken from the request's evidence.
     */
    private List<String> renderWithHosts(String... hosts) throws Exception {
        TestLoggerFactory factory = hostLoggerFactory;
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(factory)
                .setEndpoint("/json")
                .setMinify(false)
                .build();
        List<String> scripts = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(factory)
            .addFlowElement(new SequenceElementBuilder(factory).build())
            .addFlowElement(new JsonBuilderElementBuilder(factory).build())
            .addFlowElement(jsElement)
            .build()) {
            for (String host : hosts) {
                try (FlowData flowData = pipeline.createFlowData()) {
                    flowData.addEvidence(Constants.EVIDENCE_HOST_KEY, host);
                    flowData.process();
                    scripts.add(
                        flowData.getFromElement(jsElement).getJavaScript());
                }
            }
        }
        return scripts;
    }

    /**
     * The errors the JavaScript builder element logged.
     */
    private List<String> builderErrors() {
        List<String> errors = new ArrayList<>();
        for (TestLogger logger : hostLoggerFactory.loggers) {
            if (JavaScriptBuilderElement.class.getName().equals(
                    logger.getName())) {
                errors.addAll(logger.errorsLogged);
            }
        }
        return errors;
    }

    /**
     * A host the check refuses gives a script with no callback, and the
     * refusal is logged as an error the first time only, whatever the
     * requests in between.
     */
    @Test
    public void Url_RefusedHost_NoCallbackAndLoggedOnce() throws Exception {
        List<String> scripts = renderWithHosts(
            "exa mple.com", "exa mple.com", "example.com", "exa mple.com");

        for (int i = 0; i < scripts.size(); i++) {
            String script = scripts.get(i);
            assertTrue(script.contains("new fiftyoneDegreesManager()"),
                "The script was not rendered.");
            if (i == 2) {
                assertFalse(requestUrls(script).isEmpty(),
                    "The valid host lost its callback.");
            } else {
                assertTrue(requestUrls(script).isEmpty(),
                    "A refused URL reached the script.");
                assertFalse(script.contains("exa mple.com"),
                    "The refused host reached the script.");
            }
        }
        List<String> errors = builderErrors();
        assertEquals(1, errors.size(), String.join("\n", errors));
        assertTrue(errors.get(0).contains("\"https://exa mple.com/json\""),
            errors.get(0));
    }

    /**
     * A refused host is logged with *** in place of everything in the host
     * value before its last '@', so a password is never written to the log.
     * Each case has its own element, because a refusal is logged once per
     * element.
     */
    @ParameterizedTest(name = "[{index}]")
    @CsvSource(delimiter = '|', value = {
        "user:secret@example.com|\"https://***@example.com/json\"",
        "a@b@example.com|\"https://***@example.com/json\"",
        "u@[::1]:80x|\"https://***@[::1]:80x/json\"",
        "user:pa/ss@example.com|\"https://***@example.com/json\"",
        "user:pa?ss@example.com|\"https://***@example.com/json\"",
        "exa mple.com/a@b|\"https://***@b/json\"",
        "example.123|\"https://example.123/json\"",
        "https://example.com|\"https://https://example.com/json\""})
    public void Url_RefusedHost_LoggedWithoutUserInformation(
        String host, String logged) throws Exception {
        renderWithHosts(host);

        List<String> errors = builderErrors();
        assertEquals(1, errors.size(), String.join("\n", errors));
        assertTrue(errors.get(0).contains(logged), errors.get(0));
        for (String secret : new String[] {"secret", "pa/", "pa?", "ss@"}) {
            assertFalse(errors.get(0).contains(secret), errors.get(0));
        }
    }

    /**
     * A protocol from the request that is neither http nor https gives a
     * script with no callback, and is logged once like any other URL that
     * is not valid.
     */
    @Test
    public void Url_RefusedProtocol_NoCallbackAndLoggedOnce() throws Exception {
        TestLoggerFactory factory = hostLoggerFactory;
        JavaScriptBuilderElement jsElement =
            new JavaScriptBuilderElementBuilder(factory)
                .setEndpoint("/json")
                .setMinify(false)
                .build();
        try (Pipeline pipeline = new PipelineBuilder(factory)
            .addFlowElement(new SequenceElementBuilder(factory).build())
            .addFlowElement(new JsonBuilderElementBuilder(factory).build())
            .addFlowElement(jsElement)
            .build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData flowData = pipeline.createFlowData()) {
                    flowData.addEvidence(
                        Constants.EVIDENCE_HOST_KEY, "example.com");
                    flowData.addEvidence(
                        fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL,
                        "ftp");
                    flowData.process();
                    assertTrue(requestUrls(flowData.getFromElement(jsElement)
                            .getJavaScript()).isEmpty(),
                        "A refused protocol reached the script.");
                }
            }
        }
        List<String> errors = builderErrors();
        assertEquals(1, errors.size(), String.join("\n", errors));
        assertTrue(errors.get(0).contains("\"ftp://example.com/json\""),
            errors.get(0));
    }

    /**
     * A protocol configured on the builder is used for every request, so one
     * the script cannot send its request with is refused. The long s is
     * refused too, which String.equalsIgnoreCase would match to 's'.
     */
    @ParameterizedTest
    @ValueSource(strings = {"ftp", "ws", "javascript", "https ", "http\u017f",
        " ", "\t", "\u00a0"})
    public void Protocol_ConfiguredOtherThanHttpOrHttps_IsRefused(
        String protocol) {
        JavaScriptBuilderElementBuilder builder =
            new JavaScriptBuilderElementBuilder(loggerFactory);
        assertThrows(PipelineConfigurationException.class,
            () -> builder.setProtocol(protocol));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "https", "HTTPS"})
    public void Protocol_ConfiguredHttpOrHttps_IsAccepted(String protocol) {
        assertNotNull(new JavaScriptBuilderElementBuilder(loggerFactory)
            .setProtocol(protocol));
    }

    /**
     * The URL is quoted and escaped in the log, so a line break in it cannot
     * start a new log line.
     */
    @Test
    public void Url_RefusedHost_LoggedOnOneLine() throws Exception {
        renderWithHosts("a\nb.com\r\u2028");

        List<String> errors = builderErrors();
        assertEquals(1, errors.size(), String.join("\n", errors));
        String error = errors.get(0);
        for (char c : new char[] {'\n', '\r', '\u2028'}) {
            assertTrue(error.indexOf(c) < 0, error);
        }
        assertTrue(error.contains("a\\nb.com\\r\\u2028"), error);
    }

    /**
     * A host made only of whitespace is not set, so the script has no
     * callback and nothing is logged.
     */
    @Test
    public void Url_BlankHost_NoCallbackAndNothingLogged() throws Exception {
        String script = renderWithHosts("  ").get(0);

        assertTrue(requestUrls(script).isEmpty(),
            "A blank host gave a callback.");
        assertTrue(builderErrors().isEmpty(),
            String.join("\n", builderErrors()));
    }

    /**
     * A host from the request reaches the script as the check writes it,
     * in lower case and with anything that could end the string the script
     * holds it in percent-encoded.
     */
    @Test
    public void Url_HostFromEvidence_WrittenAsChecked() throws Exception {
        String script =
            renderWithHosts("EXAMPLE.com/');alert(1);//").get(0);

        List<String> urls = requestUrls(script);
        assertFalse(urls.isEmpty(), "No request URL found in the script.");
        for (String url : urls) {
            assertEquals("https://example.com/%27);alert(1);//json", url);
        }
        assertFalse(script.contains("');alert(1)"),
            "The host ended the string.");
    }
}
