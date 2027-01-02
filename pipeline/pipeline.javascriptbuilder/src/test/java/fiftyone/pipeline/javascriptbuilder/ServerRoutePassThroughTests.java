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

package fiftyone.pipeline.javascriptbuilder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudPassThroughEngineBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineDefault;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidenceElementBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidencePage;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.javascriptbuilder.helpers.AcceptingElement;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The server route: a publisher's server makes the cloud call for a page,
 * passes the cloud's page script on to the browser, and passes the
 * browser's answers back to the cloud on the next iteration, supplying the
 * visitor's address, JA4 and H2 itself. A local stand-in for the cloud
 * service holds the 51Did back until a call carries the answers, as the
 * cloud service does where a call requests HumanConfidence, and records
 * every call it is sent.
 */
public class ServerRoutePassThroughTests {

    /** A JavaScript Property, as the stand-in hands it out. */
    private static final String SCRIPT =
        "window.__tests={token:'t'};"
        + "// 51D replace this comment with callback function.";

    /** A second JavaScript Property, to show any number are run. */
    private static final String SCRIPT2 =
        "window.__more={token:'u'};"
        + "// 51D replace this comment with callback function.";

    /** The name the script's answers come back under. */
    private static final String ANSWER = "51D_x7Qa";

    private static final String JA4 = "t13d1516h2_8daaf6152771_02713d6af862";
    private static final String H2 =
        "1:65536;2:0;4:6291456;6:262144|15663105|0|m,a,s,p";
    private static final String VISITOR = "192.0.2.10";
    private static final String DID = "AzUxZC5lcwCNZzcAQgAAAAOP";

    private TestLoggerFactory loggerFactory;
    private HttpServer cloud;
    /** Fails every request to the stand-in. */
    private volatile boolean down = false;
    private final List<Map<String, String>> calls =
        Collections.synchronizedList(new ArrayList<Map<String, String>>());

    @BeforeEach
    public void start() throws IOException {
        loggerFactory = new TestLoggerFactory(null);
        cloud = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cloud.createContext("/", this::answer);
        cloud.start();
    }

    @AfterEach
    public void stop() {
        cloud.stop(0);
    }

    @Test
    public void serverRoute_PassesTheScriptOnAndTheAnswersBack()
            throws Exception {
        String endpoint = "http://127.0.0.1:"
            + cloud.getAddress().getPort() + "/api/v4/";
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(new SequenceElementBuilder(loggerFactory)
                    .build())
                .addFlowElement(new CloudRequestEngineBuilder(loggerFactory)
                    .setResourceKey("rk")
                    .setEndpoint(endpoint)
                    .build())
                .addFlowElement(new CloudPassThroughEngineBuilder(
                    loggerFactory, "browserderived").build())
                .addFlowElement(new CloudPassThroughEngineBuilder(
                    loggerFactory, "derived").build())
                .addFlowElement(new CloudPassThroughEngineBuilder(
                    loggerFactory, "fodid").build())
                .addFlowElement(new JsonBuilderElementBuilder(loggerFactory)
                    .build())
                .addFlowElement(new JavaScriptBuilderElementBuilder(
                    loggerFactory).setEndpoint("/json").build())
                .setSuppressProcessException(true)
                .build()) {

            // Iteration 1, the page's own request. The server supplies the
            // visitor's address, JA4 and H2 as query evidence.
            String sessionId;
            try (FlowData page = pipeline.createFlowData()) {
                page.addEvidence("header.user-agent", "Mozilla/5.0");
                supply(page);
                page.process();
                assertNoErrors(page);

                Map<String, String> first = calls.get(calls.size() - 1);
                assertSupplied(first);
                assertEquals("1", first.get("sequence"), first.toString());
                sessionId = first.get("session-id");
                assertNotNull(sessionId, first.toString());
                assertFalse(first.containsKey(ANSWER), first.toString());

                JSONObject json = new JSONObject(
                    page.get(JsonBuilderData.class).getJson());
                assertTrue(json.getJSONArray("javascriptProperties")
                    .toList().contains(
                        "browserderived.somecheckjavascript"),
                    json.toString());
                assertTrue(json.getJSONArray("javascriptProperties")
                    .toList().contains(
                        "browserderived.anothercheckjavascript"),
                    json.toString());
                assertEquals(SCRIPT, json.getJSONObject("browserderived")
                    .getString("somecheckjavascript"));
                assertEquals(SCRIPT2, json.getJSONObject("browserderived")
                    .getString("anothercheckjavascript"));
                assertTrue(json.getJSONObject("fodid")
                    .isNull("idprobglobal"), json.toString());
                assertTrue(json.getJSONObject("fodid")
                    .getString("idprobglobalnullreason")
                    .contains("browser test answers"), json.toString());

                String script =
                    page.get(JavaScriptBuilderData.class).getJavaScript();
                assertTrue(script.contains(sessionId),
                    "The page's script carries the session id.");
                assertTrue(script.contains("window.__tests"),
                    "The page's script carries the first JavaScript Property.");
                assertTrue(script.contains("window.__more"),
                    "The page's script carries the second, so any number "
                    + "run with no Property named.");
            }

            // Iteration 2, the page's call back to the server. It posts
            // the answers, the session id and its sequence, and the server
            // takes from it what the Pipeline's filter accepts, as the web
            // integration does.
            Map<String, String> posted = new LinkedHashMap<>();
            posted.put(ANSWER, "3z|answers");
            posted.put("session-id", sessionId);
            posted.put("sequence", "1");
            try (FlowData callback = pipeline.createFlowData()) {
                for (Map.Entry<String, String> field : posted.entrySet()) {
                    String key = "query." + field.getKey();
                    assertTrue(pipeline.getEvidenceKeyFilter().include(key),
                        "The web integration would drop " + key);
                    callback.addEvidence(key, field.getValue());
                }
                callback.addEvidence("header.user-agent", "Mozilla/5.0");
                supply(callback);
                callback.process();
                assertNoErrors(callback);

                Map<String, String> second = calls.get(calls.size() - 1);
                assertSupplied(second);
                assertEquals("3z|answers", second.get(ANSWER),
                    second.toString());
                assertEquals(sessionId, second.get("session-id"));
                assertEquals("2", second.get("sequence"), second.toString());

                JSONObject json = new JSONObject(
                    callback.get(JsonBuilderData.class).getJson());
                assertEquals(DID, json.getJSONObject("fodid")
                    .getString("idprobglobal"), json.toString());
            }
        }
    }

    /**
     * No value the page needs is lost. The script holds the values the
     * server supplied and the 51D_ value, and each of three rounds brings
     * the cloud service those values, the browser test answers, and the
     * Human Confidence values the page posts. Each round's form is built
     * from the parameters the script holds. See
     * <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/javascript-builder.md#process">javascript-builder.md</a>.
     */
    @Test
    public void serverRoute_ThePageKeepsItsValuesOnEveryRound()
            throws Exception {
        CloudRequestEngineDefault engine = engine();
        try (Pipeline pipeline = scriptPipeline(engine)) {
            HumanConfidencePage page = engine.newHumanConfidencePage();
            String address = page.scriptAddress("https://cloud.example.test/");
            String transaction = parse(
                address.substring(address.indexOf('?') + 1)).get("transaction");
            assertNotNull(transaction, address);

            Map<String, String> query = supplied();
            query.put("51D_field", "a-51d-value");
            String script;
            try (FlowData data = pipeline.createFlowData()) {
                send(pipeline, data, query);
                assertNoErrors(data);
                script = data.get(JavaScriptBuilderData.class).getJavaScript();
            }
            Map<String, String> expected = supplied();
            expected.put("51D_field", "a-51d-value");
            assertEquals(expected, scriptParameters(script));
            String sessionId = calls.get(0).get("session-id");

            // The script posts its parameters, the values the page gives it,
            // and the session id and sequence. The page gives the sealed
            // result once.
            for (int round = 1; round <= 3; round++) {
                Map<String, String> form = scriptParameters(script);
                form.put(ANSWER, "3z|answers");
                form.put("session-id", sessionId);
                form.put("sequence", Integer.toString(round));
                if (round == 2) {
                    form.put("humanconfidence", "a-made-up-sealed-value");
                    form.put("humanconfidencepage", page.getId());
                }
                try (FlowData data = pipeline.createFlowData()) {
                    send(pipeline, data, form);
                    assertNoErrors(data);
                }
                assertEquals(round + 1, calls.size());
                Map<String, String> sent = calls.get(round);
                for (Map.Entry<String, String> value : expected.entrySet()) {
                    assertEquals(value.getValue(), sent.get(value.getKey()),
                        value.getKey() + " in round " + round);
                }
                assertEquals("3z|answers", sent.get(ANSWER));
                assertEquals(sessionId, sent.get("session-id"));
                assertEquals(
                    Integer.toString(round + 1), sent.get("sequence"));
                assertEquals(round == 2 ? "a-made-up-sealed-value" : null,
                    sent.get("humanconfidence"));
                assertEquals(round == 2 ? transaction : null,
                    sent.get("transaction"));
                assertFalse(sent.containsKey("humanconfidencepage"));
            }
        }
    }

    /**
     * Until the keys the cloud service lists are known, no element accepts
     * the values that only that list names, so a script made then holds
     * none of them. It still holds the values the JavaScript Builder and the
     * other elements accept. The values are added straight to the Flow Data,
     * as a site can add its own, so the JavaScript Builder is what leaves
     * them out. Its request has an error, so the web integration doesn't let
     * it be cached, and a script made for a request that comes once the list
     * is known holds them.
     */
    @Test
    public void serverRoute_AScriptMadeBeforeTheListIsKnownHoldsNoListedValue()
            throws Exception {
        down = true;
        Map<String, String> others = new LinkedHashMap<>();
        others.put("fod-js-object-name", "named");
        others.put("mark", "kept");
        Map<String, String> fields = new LinkedHashMap<>(supplied());
        fields.putAll(others);
        fields.put("field", "left-out");
        try (Pipeline pipeline = scriptPipeline(engine())) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("header.user-agent", "Mozilla/5.0");
                for (Map.Entry<String, String> field : fields.entrySet()) {
                    data.addEvidence(
                        "query." + field.getKey(), field.getValue());
                }
                data.process();
                assertFalse(data.getErrors().isEmpty(),
                    "The request has no error.");
                assertEquals(others,
                    scriptParameters(data.get(JavaScriptBuilderData.class)
                        .getJavaScript()));
            }
            // The next request fetches the list, after its Evidence was
            // collected without the listed values, so its script has none.
            // The one after it finds the list known.
            down = false;
            assertFalse(
                pipeline.getEvidenceKeyFilter().include("query.client-ip"));
            try (FlowData data = pipeline.createFlowData()) {
                send(pipeline, data, supplied());
                assertNoErrors(data);
                assertTrue(pipeline.getEvidenceKeyFilter()
                    .include("query.client-ip"), "The list is not known.");
                assertEquals(Collections.<String, String>emptyMap(),
                    scriptParameters(data.get(JavaScriptBuilderData.class)
                        .getJavaScript()));
            }
            try (FlowData data = pipeline.createFlowData()) {
                send(pipeline, data, supplied());
                assertNoErrors(data);
                assertEquals(supplied(),
                    scriptParameters(data.get(JavaScriptBuilderData.class)
                        .getJavaScript()));
            }
        }
    }

    /** A Cloud Request Engine that asks the stand-in, with no recovery. */
    private CloudRequestEngineDefault engine() throws Exception {
        return (CloudRequestEngineDefault)
            new CloudRequestEngineBuilder(loggerFactory)
                .setResourceKey("rk")
                .setLicenseKey("a-license-key")
                .setRecoverySeconds(0)
                .setEndpoint("http://127.0.0.1:"
                    + cloud.getAddress().getPort() + "/api/v4/")
                .build();
    }

    /** A Pipeline that serves the script over the engine given. */
    private Pipeline scriptPipeline(CloudRequestEngineDefault engine)
            throws Exception {
        return new PipelineBuilder(loggerFactory)
            .addFlowElement(new SequenceElementBuilder(loggerFactory).build())
            .addFlowElement(engine)
            .addFlowElement(new HumanConfidenceElementBuilder(loggerFactory)
                .setRequestEngine(engine).build())
            .addFlowElement(new AcceptingElement("query.mark"))
            .addFlowElement(new JsonBuilderElementBuilder(loggerFactory)
                .build())
            .addFlowElement(new JavaScriptBuilderElementBuilder(loggerFactory)
                .setEndpoint("/json").setMinify(false).build())
            .setSuppressProcessException(true)
            .build();
    }

    /**
     * Processes a request that sends the fields given. The server takes the
     * ones the Pipeline's filter accepts, as the web integration does, and
     * adds none of its own.
     */
    private static void send(
            Pipeline pipeline, FlowData data, Map<String, String> fields)
            throws Exception {
        data.addEvidence("header.user-agent", "Mozilla/5.0");
        for (Map.Entry<String, String> field : fields.entrySet()) {
            String key = "query." + field.getKey();
            if (pipeline.getEvidenceKeyFilter().include(key)) {
                data.addEvidence(key, field.getValue());
            }
        }
        data.process();
    }

    /** What a server knows of the visitor, given in the script's address. */
    private static Map<String, String> supplied() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("client-ip", VISITOR);
        values.put("ja4", JA4);
        values.put("h2", H2);
        return values;
    }

    /**
     * The parameters a script holds, as the values of the form body it
     * posts. The script encodes nothing again.
     */
    private static Map<String, String> scriptParameters(String script)
            throws IOException {
        Matcher found = Pattern
            .compile("renderedParameters = .*?(\\{(\"[^}]*)?\\})")
            .matcher(script);
        assertTrue(found.find(), "No parameters object in the script.");
        JSONObject encoded = new JSONObject(found.group(1));
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String name : encoded.keySet()) {
            parameters.put(URLDecoder.decode(name, "UTF-8"),
                URLDecoder.decode(encoded.getString(name), "UTF-8"));
        }
        return parameters;
    }

    /** Fails with every error the Flow Data recorded, if there are any. */
    private static void assertNoErrors(FlowData data) {
        StringBuilder errors = new StringBuilder();
        for (FlowError error : data.getErrors()) {
            java.io.StringWriter trace = new java.io.StringWriter();
            error.getThrowable().printStackTrace(
                new java.io.PrintWriter(trace));
            errors.append(error.getFlowElement() == null
                ? "" : error.getFlowElement().getClass().getSimpleName())
                .append(": ").append(trace).append(System.lineSeparator());
        }
        assertEquals("", errors.toString());
    }

    /** The values a server supplies for its visitor. */
    private static void supply(FlowData data) {
        data.addEvidence("query.client-ip", VISITOR);
        data.addEvidence("query.ja4", JA4);
        data.addEvidence("query.h2", H2);
    }

    private static void assertSupplied(Map<String, String> call) {
        assertEquals(VISITOR, call.get("client-ip"), call.toString());
        assertEquals(JA4, call.get("ja4"), call.toString());
        assertEquals(H2, call.get("h2"), call.toString());
    }

    /**
     * The stand-in for the cloud service: the discovery answers, and a
     * data answer that holds the 51Did back until a call carries answers.
     */
    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body;
        if (down) {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
            return;
        }
        if (path.endsWith("evidencekeys")) {
            body = new JSONArray(Arrays.asList(
                "header.User-Agent", "query.client-ip", "query.ja4",
                "query.h2", "query.transaction")).toString();
        } else if (path.endsWith("accessibleproperties")) {
            body = "{\"Products\":{"
                + "\"browserderived\":{\"DataTier\":\"t\",\"Properties\":["
                + "{\"Name\":\"SomeCheckJavaScript\","
                + "\"Type\":\"JavaScript\",\"Category\":\"Browser\"},"
                + "{\"Name\":\"AnotherCheckJavaScript\","
                + "\"Type\":\"JavaScript\",\"Category\":\"Browser\"}]},"
                + "\"derived\":{\"DataTier\":\"t\",\"Properties\":["
                + "{\"Name\":\"HumanConfidence\",\"Type\":\"String\","
                + "\"Category\":\"Derived\"}]},"
                + "\"FODid\":{\"DataTier\":\"t\",\"Properties\":["
                + "{\"Name\":\"IdProbGlobal\",\"Type\":\"String\","
                + "\"Category\":\"Id\"}]}}}";
        } else {
            Map<String, String> form = parse(readAll(
                exchange.getRequestBody()));
            calls.add(form);
            JSONObject json = new JSONObject();
            JSONObject fodid = new JSONObject();
            if (form.containsKey(ANSWER)) {
                fodid.put("idprobglobal", DID);
                json.put("derived", new JSONObject()
                    .put("humanconfidence", "sealed"));
                json.put("javascriptProperties", new JSONArray());
            } else {
                fodid.put("idprobglobal", JSONObject.NULL);
                fodid.put("idprobglobalnullreason", "Can not form "
                    + "IdProbGlobal. The browser test answers have not come "
                    + "back yet.");
                json.put("browserderived", new JSONObject()
                    .put("somecheckjavascript", SCRIPT)
                    .put("anothercheckjavascript", SCRIPT2));
                json.put("derived", new JSONObject()
                    .put("humanconfidence", "Low"));
                json.put("javascriptProperties", new JSONArray()
                    .put("browserderived.somecheckjavascript")
                    .put("browserderived.anothercheckjavascript"));
            }
            json.put("fodid", fodid);
            body = json.toString();
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> parse(String form) throws IOException {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : form.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            fields.put(URLDecoder.decode(name, "UTF-8"),
                URLDecoder.decode(value, "UTF-8"));
        }
        return fields;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
