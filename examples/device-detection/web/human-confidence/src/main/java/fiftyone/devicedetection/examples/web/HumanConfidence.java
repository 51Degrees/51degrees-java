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

package fiftyone.devicedetection.examples.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidenceElement;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineDefault;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidenceElementBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidencePage;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.json.JSONObject;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Human Confidence demo server. It uses the JDK's own HTTP server, and a
 * 51Degrees Pipeline with the Cloud Request Engine and the Human Confidence
 * element to get the HumanConfidence and HumanConfidenceSource Properties.
 * <p>
 * Human Confidence says how likely it is that a person is looking at the
 * page. The demo shows it in three steps.
 * <ol>
 * <li>Passive. This server processes the visitor's request headers and IP
 * address with the Pipeline, and reads HumanConfidenceSource and
 * HumanConfidence. The Pipeline names both properties, so the answer
 * carries them whatever the Resource Key's saved list of properties holds.
 * The server reads them rather than reading a level from the page, because
 * a level a browser sends can be forged.</li>
 * <li>In the page. The page loads the 51Degrees client script from the
 * address the package gives the page, which carries the page's
 * transaction. Through the browser HumanConfidence is always a sealed
 * value the browser can't read or change.</li>
 * <li>Redeemed by the server. The page always sends the sealed value to
 * this server, and never reads HumanConfidenceSource to decide. It sends it
 * as humanconfidence, with the page id the package gave it as
 * humanconfidencepage. The server adds both to the Evidence as query
 * values and processes the request with the Pipeline. The
 * Pipeline's Cloud Request Engine redeems the sealed value with the
 * License Key, which stays on
 * this server, and the server reads the same two Properties. A sealed
 * value redeems once, within ten seconds. Where it redeems,
 * HumanConfidenceSource is Passive or Active as the sealed value carries
 * it. Where it does not redeem, HumanConfidence is Medium and
 * HumanConfidenceSource has no value, with a message that says why.</li>
 * </ol>
 * Environment variables:
 * <ul>
 * <li>_51DEGREES_RESOURCE_KEY, the Resource Key, required unless it is
 * given as the first argument. With neither, the example says how to get
 * one and ends</li>
 * <li>_51DEGREES_LICENSE_KEY, a License Key of the same account, needed to
 * redeem</li>
 * <li>_51DEGREES_CLOUD_ENDPOINT, the API base including /api/v4/, which
 * defaults to https://cloud.51degrees.com/api/v4/</li>
 * <li>_51DEGREES_EXAMPLE_HTTP_PORTS, the port to listen on, which defaults
 * to 5151. It may hold a comma separated list, and the example listens on
 * the first port in it</li>
 * </ul>
 * See the README beside this example's pom.xml for the steps.
 */
public class HumanConfidence {

    /** The environment variable that names the port to listen on. */
    public static final String HTTP_PORTS_ENV_VAR =
            "_51DEGREES_EXAMPLE_HTTP_PORTS";

    /** The port the example listens on when no port is set. */
    public static final int DEFAULT_PORT = 5151;

    /** The cloud API base used when _51DEGREES_CLOUD_ENDPOINT isn't set. */
    public static final String DEFAULT_ENDPOINT =
            "https://cloud.51degrees.com/api/v4/";

    /**
     * This example's tag in the links of its messages and of its "Find out
     * more" section.
     */
    static final String EXAMPLE_TAG =
            "web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidence.java";

    /** Where to ask for a Resource Key that includes HumanConfidence. */
    public static final String CONTACT_URL =
            FindOutMore.link("contact-us", EXAMPLE_TAG, "contact-us");

    /**
     * Where to create a Resource Key that includes HumanConfidence. The
     * properties of a Resource Key cannot be changed once it is created.
     */
    public static final String CONFIGURE_URL =
            FindOutMore.link("configure", EXAMPLE_TAG, "create-key");

    /**
     * What the console says when the Resource Key in use does not include
     * HumanConfidence, which only a Pro or Bespoke Resource Key has.
     */
    public static final String NOT_IN_KEY = "HumanConfidence is not in the "
            + "Resource Key in use. It needs a Pro or Bespoke Resource Key: "
            + "create one that includes it at " + CONFIGURE_URL + ", or "
            + "contact us about which key you need at " + CONTACT_URL;

    /** The configuration page where a Resource Key is created. */
    static final String CONFIGURATION = "configure";

    /** The properties the passive call reads, named in its request. */
    public static final String PASSIVE_VALUES =
            "derived.humanconfidence,derived.humanconfidencesource";

    /** A short limit, so a slow cloud can't hang the demo. */
    private static final int TIMEOUT_MS = 10000;

    /** The page's parameter that carries the sealed value. */
    public static final String SEALED_PARAMETER = "humanconfidence";

    /** The parameter the page sends its page id as. */
    public static final String PAGE_PARAMETER = "humanconfidencepage";

    /** The Evidence that holds all the headers, which is never sent. */
    static final String HTTP_REQUEST_EVIDENCE = "server.http-request";

    private static final String PAGE = "/human-confidence/page.html";
    private static final String CSS = "/human-confidence/examples-main.min.css";

    /** The "Find out more" section at the end of the page. */
    private static final String FIND_OUT_MORE =
            FindOutMore.html(EXAMPLE_TAG, FindOutMore.CLOUD_REPOSITORIES);

    private final String api;
    private final String resource;
    private final String license;
    private boolean hasHumanConfidence = true;
    private HttpServer server;
    private CloudRequestEngine engine;
    private Pipeline pipeline;

    /**
     * @param api the cloud API base ending in /api/v4/
     * @param resource the Resource Key
     * @param license the License Key, or null when there is none
     */
    public HumanConfidence(String api, String resource, String license) {
        this.api = api.trim().replaceAll("/+$", "") + "/";
        this.resource = resource;
        this.license = license;
    }

    /**
     * Runs the demo until the process is stopped. With no Resource Key, it
     * says how to get one and ends.
     * @param args the Resource Key, optional, in place of
     *             _51DEGREES_RESOURCE_KEY
     * @throws IOException when the server can't start
     */
    public static void main(String[] args) throws IOException {
        Map<String, String> env = System.getenv();
        String resource = KeyHelper.findResourceKey(
                args.length > 0 ? args[0] : null,
                KeyHelper.RESOURCE_KEY_VARIABLE);
        if (resource == null) {
            writeNoResourceKey(System.out);
            FindOutMore.write(System.out, EXAMPLE_TAG,
                    FindOutMore.CLOUD_REPOSITORIES);
            return;
        }
        String license = env.get("_51DEGREES_LICENSE_KEY");
        if (isBlank(license)) {
            System.out.println("No _51DEGREES_LICENSE_KEY set. The page still "
                    + "shows the passive step and the sealed value. It redeems "
                    + "only with a License Key, so the third row shows "
                    + "Medium.");
            license = null;
        }
        String endpoint = env.get("_51DEGREES_CLOUD_ENDPOINT");
        HumanConfidence example = new HumanConfidence(
                isBlank(endpoint) ? DEFAULT_ENDPOINT : endpoint,
                resource, license);
        int port = example.start(port(env));
        example.writeStarted(System.out, port);
    }

    /**
     * Writes where the demo is, then the "Find out more" section.
     * @param output where to write
     * @param port the port the server listens on
     */
    void writeStarted(PrintStream output, int port) {
        output.println("Human Confidence demo on http://localhost:"
                + port + "/, using " + api);
        FindOutMore.write(output, EXAMPLE_TAG,
                FindOutMore.CLOUD_REPOSITORIES);
    }

    /**
     * Writes what the example needs when it has no Resource Key, being the
     * variable to set, the page where a key is created, the properties the
     * key needs and, because only a Pro or Bespoke Resource Key has them,
     * where to ask about one.
     * @param output where to write
     */
    static void writeNoResourceKey(PrintStream output) {
        KeyHelper.writeNoResourceKey(output, EXAMPLE_TAG,
                KeyHelper.RESOURCE_KEY_VARIABLE, CONFIGURATION, false);
        output.println("The Resource Key needs the HumanConfidence and "
                + "HumanConfidenceSource properties.");
        output.println("HumanConfidence needs a Pro or Bespoke Resource "
                + "Key. Contact us about one at " + FindOutMore.link(
                        "contact-us", EXAMPLE_TAG, "no-resource-key"));
        output.flush();
    }

    /**
     * Reads the first port {@link #HTTP_PORTS_ENV_VAR} lists, or uses
     * {@link #DEFAULT_PORT}.
     * @param env the environment variables
     * @return the port to listen on
     */
    public static int port(Map<String, String> env) {
        String value = env.get(HTTP_PORTS_ENV_VAR);
        String first = isBlank(value) ? "" : value.split(",", -1)[0].trim();
        return first.isEmpty() ? DEFAULT_PORT : Integer.parseInt(first);
    }

    /**
     * Checks the Resource Key's properties, then starts the server.
     * @param port the port, or 0 for any free port
     * @return the port the server listens on
     * @throws IOException when the server can't start
     */
    public int start(int port) throws IOException {
        buildPipeline();
        checkProperties();
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return server.getAddress().getPort();
    }

    /** Stops the server and closes the Pipeline. */
    public void stop() {
        if (server != null) {
            server.stop(0);
        }
        if (pipeline != null) {
            try {
                pipeline.close();
            } catch (Exception e) {
                System.out.println("Couldn't close the Pipeline. "
                        + e.getMessage());
            }
        }
    }

    /**
     * Builds the Pipeline: the Cloud Request Engine with the Resource Key,
     * the License Key where there is one, and the two properties named,
     * then the Human Confidence element that gives them.
     */
    private void buildPipeline() throws IOException {
        ILoggerFactory loggers = LoggerFactory.getILoggerFactory();
        try {
            CloudRequestEngineBuilder builder =
                    new CloudRequestEngineBuilder(loggers)
                            .setResourceKey(resource);
            if (license != null) {
                builder.setLicenseKey(license);
            }
            engine = builder
                    .setEndpoint(api)
                    .setRequestedProperties(PASSIVE_VALUES)
                    .setTimeOutSeconds(TIMEOUT_MS / 1000)
                    .build();
            pipeline = new PipelineBuilder(loggers)
                    .setSuppressProcessException(true)
                    .addFlowElement(engine)
                    .addFlowElement(new HumanConfidenceElementBuilder(loggers)
                            .setRequestEngine(engine)
                            .build())
                    .build();
        } catch (Exception e) {
            throw new IOException("Couldn't build the Pipeline. "
                    + e.getMessage(), e);
        }
    }

    /**
     * @return false when the Resource Key's properties don't include
     * HumanConfidence
     */
    public boolean hasHumanConfidence() {
        return hasHumanConfidence;
    }

    /**
     * Looks for HumanConfidence in the properties the Cloud Request Engine
     * found for the keys when it was built, so the example makes no call
     * of its own. When it isn't one of them, the console and the page say
     * so.
     */
    private void checkProperties() {
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
                engine.getPublicProperties();
        if (products == null) {
            System.out.println("Couldn't check the Resource Key's "
                    + "properties. The cloud didn't answer.");
            return;
        }
        hasHumanConfidence = false;
        for (AccessiblePropertyMetaData.ProductMetaData product
                : products.values()) {
            if (product.properties == null) {
                continue;
            }
            for (AccessiblePropertyMetaData.PropertyMetaData property
                    : product.properties) {
                if ("HumanConfidence".equalsIgnoreCase(property.name)) {
                    hasHumanConfidence = true;
                }
            }
        }
        if (hasHumanConfidence == false) {
            System.out.println(NOT_IN_KEY);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("/".equals(path) && "GET".equals(method)) {
                page(exchange);
            } else if ("/examples-main.min.css".equals(path)) {
                reply(exchange, 200, "text/css", resourceBytes(CSS));
            } else if ("/passive".equals(path) && "GET".equals(method)) {
                properties(exchange, null, null);
            } else if ("/active".equals(path) && "POST".equals(method)) {
                Map<String, String> form =
                        parseForm(readAll(exchange.getRequestBody()));
                String sealed = form.get(SEALED_PARAMETER);
                properties(exchange, sealed == null ? "" : sealed,
                        form.get(PAGE_PARAMETER));
            } else {
                reply(exchange, 404, "text/plain", bytes("Not found"));
            }
        } finally {
            exchange.close();
        }
    }

    /**
     * Serves the page, read on each request so an edit shows at once. The
     * package gives each page its id and the client script's address,
     * which carries the transaction it keeps for the page.
     */
    private void page(HttpExchange exchange) throws IOException {
        HumanConfidencePage humanConfidencePage =
                ((CloudRequestEngineDefault) engine).newHumanConfidencePage();
        String notice = hasHumanConfidence ? ""
                : "  <p class=\"c-eg-page__lead\" id=\"notice\">"
                  + "HumanConfidence is not in the Resource Key in use. It "
                  + "needs a Pro or Bespoke Resource Key: <a href=\""
                  + CONFIGURE_URL.replace("&", "&amp;")
                  + "\">create one that includes it</a>, or <a href=\""
                  + CONTACT_URL.replace("&", "&amp;")
                  + "\">contact us</a> about which key you need.</p>";
        String html = new String(resourceBytes(PAGE), StandardCharsets.UTF_8)
                .replace("__NOTICE__", notice)
                .replace("__FIND_OUT_MORE__", FIND_OUT_MORE)
                .replace("__SCRIPT__", humanConfidencePage.scriptAddress(
                        api + resource + ".js"))
                .replace("__PAGE__", humanConfidencePage.getId());
        // Each load runs the browser tests, so never serve it from a cache.
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        reply(exchange, 200, "text/html; charset=utf-8", bytes(html));
    }

    /**
     * Processes the visitor's request with the Pipeline, and returns source
     * and humanConfidence from the HumanConfidenceSource and
     * HumanConfidence Properties. The Evidence is the visitor's headers
     * that the cloud reads, all the headers as one value that is never sent,
     * the visitor's IP address, and the sealed value where the page sent
     * one. The Pipeline's Cloud Request Engine redeems a sealed value, so
     * this server only reads the two Properties. A Property with no value is
     * left out, and its reason is given instead.
     * @param sealed the sealed value the page sent, or null for the
     *               passive step
     * @param pageId the page id the page sent, or null
     */
    private void properties(HttpExchange exchange, String sealed,
            String pageId) throws IOException {
        JSONObject result = new JSONObject();
        try (FlowData data = pipeline.createFlowData()) {
            addHeaders(data, engine.getEvidenceKeyFilter(),
                    exchange.getRequestHeaders());
            // Behind a load balancer or CDN, use the visitor's address it
            // passes on.
            data.addEvidence("server.client-ip",
                    exchange.getRemoteAddress().getAddress().getHostAddress());
            if (sealed != null) {
                data.addEvidence("query." + SEALED_PARAMETER, sealed);
            }
            if (pageId != null) {
                data.addEvidence("query." + PAGE_PARAMETER, pageId);
            }
            data.process();
            ElementData derived = data.get(
                    HumanConfidenceElement.ELEMENT_DATA_KEY);
            put(result, "source", derived.get(
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE));
            put(result, "humanConfidence", derived.get(
                    HumanConfidenceElement.HUMAN_CONFIDENCE));
        } catch (Exception e) {
            result = failed(e);
        }
        reply(exchange, 200, "application/json", bytes(result.toString()));
    }

    /**
     * Adds the visitor's headers that the cloud reads to the Evidence. All
     * of them are also added as one value under
     * {@link #HTTP_REQUEST_EVIDENCE}, as the 51Degrees web integration adds
     * them. The Cloud Request Engine never sends that value. Where the cloud
     * didn't answer when the engine was built, so what it reads isn't known
     * yet, the engine takes the headers the cloud reads from there once it
     * has asked again. An engine of version 4.6.2 or earlier doesn't.
     * @param data the Flow Data to add to
     * @param accepted the keys the cloud reads, as far as they are known
     * @param headers the request's headers
     */
    static void addHeaders(FlowData data, EvidenceKeyFilter accepted,
            Map<String, List<String>> headers) {
        Map<String, Object> request = new RequestHeaders();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            String key = "header."
                    + header.getKey().toLowerCase(Locale.ROOT);
            String value = String.join(",", header.getValue());
            request.put(key, value);
            // Only the headers the cloud reads, so headers such as
            // Authorization stay on this server.
            if (accepted.include(key)) {
                data.addEvidence(key, value);
            }
        }
        data.addEvidence(HTTP_REQUEST_EVIDENCE,
                Collections.unmodifiableMap(request));
    }

    /**
     * All the visitor's headers. As text it says how many there are, so code
     * that prints the Evidence doesn't print them.
     */
    private static final class RequestHeaders extends HashMap<String, Object> {
        private static final long serialVersionUID = 1L;

        @Override
        public String toString() {
            return "web request (" + size() + " values)";
        }
    }

    /** What the page is told when the properties can't be read. */
    static final String READ_FAILED =
            "The properties could not be read. See the server's console.";

    /**
     * The answer the page gets when reading the properties fails. It holds
     * a fixed text and never the exception's, which can quote what the
     * cloud sent back. The details go to the console instead.
     */
    JSONObject failed(Exception e) {
        System.out.println("Couldn't read the properties. "
                + withoutLicenseKey(String.valueOf(e)));
        return new JSONObject().put("error", READ_FAILED);
    }

    /** The text with the License Key taken out, for the console. */
    private String withoutLicenseKey(String text) {
        return license == null ? text : text.replace(license, "[hidden]");
    }

    /**
     * Puts a Property's value in the answer under the name, or its reason
     * under the name followed by Reason where it has no value.
     */
    private static void put(JSONObject result, String name, Object property) {
        if (property instanceof AspectPropertyValue) {
            AspectPropertyValue<?> value = (AspectPropertyValue<?>) property;
            if (value.hasValue()) {
                result.put(name, String.valueOf(value.getValue()));
            } else {
                result.put(name + "Reason", value.getNoValueMessage());
            }
        }
    }

    /**
     * Reads a URL encoded form.
     * @param body the form
     * @return the fields by name
     */
    public static Map<String, String> parseForm(String body) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            fields.put(decode(name), decode(value));
        }
        return fields;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] resourceBytes(String name) throws IOException {
        InputStream in = HumanConfidence.class.getResourceAsStream(name);
        if (in == null) {
            throw new IOException("Missing resource " + name);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(in, out);
        return out.toByteArray();
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(in, out);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void copy(InputStream in, OutputStream out)
            throws IOException {
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) > 0) {
                out.write(buffer, 0, count);
            }
        } finally {
            in.close();
        }
    }

    private static void reply(HttpExchange exchange, int status,
            String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }
}
