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

package fiftyone.devicedetection.examples.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.ExampleProcess;
import fiftyone.devicedetection.examples.shared.FindOutMore;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the Human Confidence example against a fake cloud on this machine,
 * so no keys and no network are needed.
 */
public class HumanConfidenceTest {

    private static final String RESOURCE = "test-resource-key";
    private static final String LICENSE = "test-license-key";

    /** A link to 51degrees.com, up to the character that ends it. */
    private static final Pattern LINK = Pattern.compile(
            "https://51degrees[.]com[^ \"<>)]*");

    /** The five UTM parameters, in the order the link check expects. */
    private static final Pattern TAGGED = Pattern.compile(
            "https://51degrees[.]com/[^?#]*[?]"
            + "utm_source=(github|code)"
            + "&utm_medium=(readme|docs|example|comment|package)"
            + "&utm_campaign=51degrees-java"
            + "&utm_content=[a-z0-9][a-z0-9._-]*"
            + "&utm_term=[a-z0-9][a-z0-9._-]{0,59}");

    private HttpServer cloud;
    private HumanConfidence example;
    /** Each hc/redeem call's form, with its License Key header. */
    private final List<Map<String, String>> redeems =
            new CopyOnWriteArrayList<>();
    /** Every path the fake cloud was asked for, other than hc/redeem. */
    private final List<String> otherCalls = new CopyOnWriteArrayList<>();
    private final AtomicInteger propertiesCalls = new AtomicInteger();
    /** The status and body hc/redeem answers with. */
    private volatile int redeemStatus = 200;
    private volatile String redeemAnswer =
            "{\"status\":\"success\",\"humanConfidence\":\"High\"}";

    @After
    public void stop() {
        if (example != null) {
            example.stop();
        }
        if (cloud != null) {
            cloud.stop(0);
        }
    }

    private String start(boolean hasProperty) throws IOException {
        return start(hasProperty, LICENSE);
    }

    /**
     * Starts the fake cloud and the example that uses it. hc/redeem
     * records each form with the License Key header it came with, and
     * answers with {@link #redeemStatus} and {@link #redeemAnswer}.
     * @param hasProperty whether the key's properties include
     *                    HumanConfidence
     * @param license the License Key the example is given, or null
     * @return the example's base URL
     */
    private String start(boolean hasProperty, String license)
            throws IOException {
        cloud = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final String properties = hasProperty
                ? "{\"Products\":{\"derived\":{\"DataTier\":\"Bespoke\","
                  + "\"Properties\":["
                  + "{\"Name\":\"HumanConfidence\",\"Type\":\"String\","
                  + "\"Category\":\"Bot Detection\"},"
                  + "{\"Name\":\"HumanConfidenceSource\",\"Type\":\"String\","
                  + "\"Category\":\"Bot Detection\"}]}}}"
                : "{\"Products\":{\"device\":{\"DataTier\":\"Free\","
                  + "\"Properties\":["
                  + "{\"Name\":\"IsMobile\",\"Type\":\"Bool\","
                  + "\"Category\":\"Device\"}]}}}";
        cloud.createContext("/api/v4/accessibleproperties", exchange -> {
            propertiesCalls.incrementAndGet();
            reply(exchange, 200, properties);
        });
        cloud.createContext("/api/v4/hc/redeem", exchange -> {
            Map<String, String> form = new HashMap<>(
                    HumanConfidence.parseForm(body(exchange)));
            form.put("header", exchange.getRequestHeaders()
                    .getFirst(HumanConfidence.LICENSE_HEADER));
            redeems.add(form);
            reply(exchange, redeemStatus, redeemAnswer);
        });
        cloud.createContext("/", exchange -> {
            otherCalls.add(exchange.getRequestURI().getPath());
            reply(exchange, 404, "{}");
        });
        cloud.start();
        String api = "http://127.0.0.1:" + cloud.getAddress().getPort()
                + "/api/v4/";
        example = new HumanConfidence(api, RESOURCE, license);
        int port = example.start(0);
        return "http://127.0.0.1:" + port + "/";
    }

    @Test
    public void defaultPortIs5151() {
        assertEquals(5151, HumanConfidence.DEFAULT_PORT);
        assertEquals(5151, HumanConfidence.port(
                Collections.<String, String>emptyMap()));
        Map<String, String> env = new HashMap<>();
        env.put("_51DEGREES_EXAMPLE_HTTP_PORTS", "8100");
        assertEquals(8100, HumanConfidence.port(env));
        env.put("_51DEGREES_EXAMPLE_HTTP_PORTS", " 8101, 8102");
        assertEquals(8101, HumanConfidence.port(env));
        env.put("_51DEGREES_EXAMPLE_HTTP_PORTS", " ");
        assertEquals(5151, HumanConfidence.port(env));
        env.clear();
        env.put("PORT", "8100");
        assertEquals(5151, HumanConfidence.port(env));
    }

    /**
     * The page carries the session's transaction in the script address,
     * is never cached, and holds no License Key.
     */
    @Test
    public void pageHasTheSessionsTransactionAndIsNotCached()
            throws IOException {
        String base = start(true);
        HttpURLConnection connection = open(base);
        String page = read(connection);
        assertEquals(200, connection.getResponseCode());
        assertEquals("no-store", connection.getHeaderField("Cache-Control"));
        assertFalse(transaction(page).isEmpty());
        assertFalse("Each session gets its own transaction.",
                transaction(page).equals(transaction(read(open(base)))));
        assertFalse(page.contains("__SCRIPT__"));
        assertFalse(page.contains("__FIND_OUT_MORE__"));
        String findOutMore = FindOutMore.html(HumanConfidence.EXAMPLE_TAG,
                FindOutMore.CLOUD_REPOSITORIES);
        assertTrue(page, page.contains(findOutMore));
        assertTrue(page, page.indexOf(findOutMore)
                > page.indexOf("href=\"protected\""));
        assertFalse(page.contains("contact-us"));
        assertFalse(page.contains(LICENSE));
    }

    /**
     * The server sends the sealed value as sealedResult, with the
     * session's transaction and the License Key in its header, to
     * hc/redeem, and nothing else. The page gets the answer and the
     * decision the server made.
     */
    @Test
    public void serverRedeemsAtHcRedeemWithTheSessionsTransaction()
            throws IOException {
        String base = start(true);
        Session visitor = new Session(base);
        String transaction = transaction(visitor.get(""));
        JSONObject answer = new JSONObject(visitor.post("human-check",
                "humanconfidence=sealed%2Bvalue"));
        assertEquals("High", answer.getString("humanConfidence"));
        assertEquals("Serve the page.", answer.getString("decision"));

        assertEquals(1, redeems.size());
        Map<String, String> form = redeems.get(0);
        assertEquals("sealed+value", form.get("sealedResult"));
        assertEquals(transaction, form.get("transaction"));
        assertEquals(LICENSE, form.get("header"));
        assertEquals(3, form.size());
        assertEquals(0, otherCalls.size());
    }

    /** A status other than success counts as Medium. */
    @Test
    public void statusOtherThanSuccessIsMedium() throws IOException {
        String[] answers = {
            "{\"status\":\"expired\",\"humanConfidence\":\"High\"}",
            "{\"status\":\"unreadable\"}",
            "{\"humanConfidence\":\"High\"}",
            "not JSON"
        };
        String base = start(true);
        for (String text : answers) {
            redeemAnswer = text;
            Session visitor = new Session(base);
            visitor.get("");
            JSONObject answer = new JSONObject(visitor.post("human-check",
                    "humanconfidence=sealed"));
            assertEquals(text, "Medium", answer.getString("humanConfidence"));
            assertEquals("Send a challenge.", answer.getString("decision"));
        }
        redeemStatus = 503;
        redeemAnswer = "{\"status\":\"unconfirmed\"}";
        Session visitor = new Session(base);
        visitor.get("");
        assertEquals("Medium", new JSONObject(visitor.post("human-check",
                "humanconfidence=sealed")).getString("humanConfidence"));
    }

    /**
     * A cloud that can't be reached gives Medium with no source, so the
     * visitor gets the challenge and never the protected page.
     */
    @Test
    public void unreachableCloudIsMedium() throws IOException {
        int closed;
        try (java.net.ServerSocket probe = new java.net.ServerSocket(0)) {
            closed = probe.getLocalPort();
        }
        example = new HumanConfidence(
                "http://127.0.0.1:" + closed + "/api/v4/", RESOURCE, LICENSE);
        String base = "http://127.0.0.1:" + example.start(0) + "/";
        Session visitor = new Session(base);
        visitor.get("");
        JSONObject answer = new JSONObject(visitor.post("human-check",
                "humanconfidence=sealed"));
        assertEquals("Medium", answer.getString("humanConfidence"));
        assertEquals("Send a challenge.", answer.getString("decision"));
        assertEquals(403, visitor.status("protected"));
    }

    /**
     * A session with no transaction, an empty value and a missing License
     * Key are never sent, each counting as Medium.
     */
    @Test
    public void nothingToRedeemIsMediumWithoutACall() throws IOException {
        String base = start(true);
        Session unloaded = new Session(base);
        assertEquals("Medium", new JSONObject(unloaded.post("human-check",
                "humanconfidence=sealed")).getString("humanConfidence"));
        assertEquals(0, redeems.size());
        Session other = new Session(base);
        other.get("");
        assertEquals("Medium", new JSONObject(other.post("human-check",
                "humanconfidence=")).getString("humanConfidence"));
        assertEquals(0, redeems.size());
        example.stop();
        cloud.stop(0);

        String unlicensed = start(true, null);
        Session third = new Session(unlicensed);
        third.get("");
        assertEquals("Medium", new JSONObject(third.post("human-check",
                "humanconfidence=sealed")).getString("humanConfidence"));
        assertEquals(0, redeems.size());
    }

    /**
     * A checked session with no transaction left keeps the answer it holds,
     * with no call to the cloud.
     */
    @Test
    public void checkedSessionKeepsItsAnswer() throws IOException {
        String base = start(true);
        Session visitor = new Session(base);
        visitor.get("");
        visitor.post("human-check", "humanconfidence=sealed");
        assertEquals(1, redeems.size());
        redeemAnswer = "{\"status\":\"success\",\"humanConfidence\":\"Low\"}";
        assertEquals("High", new JSONObject(visitor.post("human-check",
                "humanconfidence=")).getString("humanConfidence"));
        assertEquals(1, redeems.size());
        assertEquals(200, visitor.status("protected"));
    }

    /**
     * The protected page follows the answer the server kept. High gets
     * the page, anything else is refused, and an unchecked session goes
     * back to the page that checks.
     */
    @Test
    public void protectedPageFollowsTheKeptAnswer() throws IOException {
        String base = start(true);
        Session visitor = new Session(base);
        assertEquals(303, visitor.status("protected"));
        visitor.get("");
        visitor.post("human-check", "humanconfidence=sealed");
        assertEquals(200, visitor.status("protected"));

        redeemAnswer = "{\"status\":\"success\",\"humanConfidence\":\"Low\"}";
        Session low = new Session(base);
        low.get("");
        assertEquals("Send the page about licensing the content.",
                new JSONObject(low.post("human-check",
                        "humanconfidence=sealed")).getString("decision"));
        assertEquals(403, low.status("protected"));
    }

    /** The page sends the sealed value to its server and reads no level. */
    @Test
    public void pageSendsTheSealedValueToTheServer() throws IOException {
        String page;
        try (InputStream in = HumanConfidence.class.getResourceAsStream(
                "/human-confidence/page.html")) {
            page = readAll(in);
        }
        assertTrue(page.contains("fetch(\"human-check\""));
        assertTrue(page.contains(
                "new URLSearchParams({ humanconfidence: value })"));
        assertFalse(page.contains("sealedResult"));
        assertFalse(page.contains("humanconfidencesource"));
        assertFalse(page.contains("hc/redeem"));
    }

    @Test
    public void onlyOnePropertiesCall() throws IOException {
        start(true);
        assertTrue(example.hasHumanConfidence());
        assertEquals(1, propertiesCalls.get());
    }

    @Test
    public void missingPropertyLinksToContactUs() throws IOException {
        PrintStream original = System.out;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        String base;
        System.setOut(new PrintStream(console, true, "UTF-8"));
        try {
            base = start(false);
        } finally {
            System.setOut(original);
        }
        String printed = console.toString("UTF-8");
        assertTrue(printed, printed.contains(
                HumanConfidence.NOT_IN_KEY + System.lineSeparator()));
        assertFalse(printed, printed.contains("add it"));
        assertFalse(example.hasHumanConfidence());
        String page = read(open(base));
        assertTrue(HumanConfidence.CONTACT_URL,
                HumanConfidence.CONTACT_URL.startsWith(
                        "https://51degrees.com/contact-us?"));
        assertTrue(HumanConfidence.CONTACT_URL,
                TAGGED.matcher(HumanConfidence.CONTACT_URL).matches());
        assertTrue(page.contains(
                HumanConfidence.CONTACT_URL.replace("&", "&amp;")));
        assertTrue(HumanConfidence.CONFIGURE_URL,
                HumanConfidence.CONFIGURE_URL.startsWith(
                        "https://51degrees.com/configure?"));
        assertTrue(HumanConfidence.CONFIGURE_URL,
                TAGGED.matcher(HumanConfidence.CONFIGURE_URL).matches());
        assertTrue(page, page.contains("HumanConfidence is not in the "
                + "Resource Key in use. It needs a Pro or Bespoke Resource "
                + "Key: <a href=\""
                + HumanConfidence.CONFIGURE_URL.replace("&", "&amp;")
                + "\">create one that includes it</a>, or <a href=\""
                + HumanConfidence.CONTACT_URL.replace("&", "&amp;")
                + "\">contact us</a> about which key you need."));
        assertFalse(page, page.contains("to add it"));
        assertEquals("HumanConfidence is not in the Resource Key in use. It "
                + "needs a Pro or Bespoke Resource Key: create one that "
                + "includes it at " + HumanConfidence.CONFIGURE_URL + ", or "
                + "contact us about which key you need at "
                + HumanConfidence.CONTACT_URL, HumanConfidence.NOT_IN_KEY);
    }

    @Test
    public void stylesheetHasTheStatusColors() throws IOException {
        String base = start(true);
        String page = read(open(base));
        // The example's own stylesheet is linked after the shared one.
        int shared = page.indexOf(
                "<link rel=\"stylesheet\" href=\"examples-main.min.css\">");
        int own = page.indexOf(
                "<link rel=\"stylesheet\" href=\"human-confidence.css\">");
        assertTrue(page, shared >= 0 && own > shared);
        readStylesheet(base + "examples-main.min.css");
        String css = readStylesheet(base + "human-confidence.css");
        // The page sets these classes on each result, so the example's own
        // stylesheet must color them.
        String[] rules = {
            ".c-eg-status{",
            ".c-eg-status--pass{color:#9ba90d}",
            ".c-eg-status--fail{color:#cc2b27}",
            ".c-eg-status--part{color:#f5841f}",
            ".c-eg-status--none{color:#646060;"
        };
        for (String rule : rules) {
            assertTrue(rule, css.contains(rule));
        }
    }

    /** Reads a stylesheet, which must be served with the type of one. */
    private static String readStylesheet(String url) throws IOException {
        HttpURLConnection connection = open(url);
        assertEquals(url, 200, connection.getResponseCode());
        assertEquals(url, "text/css", connection.getContentType());
        return read(connection);
    }

    @Test
    public void readmeLinksFollowTheUtmConvention() throws IOException {
        // Maven runs the tests from the folder that holds the README.
        String readme = new String(
                Files.readAllBytes(Paths.get("README.md")),
                StandardCharsets.UTF_8);
        Matcher links = LINK.matcher(readme);
        int count = 0;
        while (links.find()) {
            count++;
            assertTrue(links.group(), TAGGED.matcher(links.group()).matches());
        }
        assertTrue("README links found: " + count, count >= 4);
    }

    /**
     * The README says that naming HumanConfidence delays the complete
     * handlers, that change handlers read the first answer sooner, and
     * which Content Security Policy directives the browser tests need.
     */
    @Test
    public void readmeDocumentsTheDelayAndThePolicy() throws IOException {
        String readme = new String(
                Files.readAllBytes(Paths.get("README.md")),
                StandardCharsets.UTF_8);
        String[] wanted = {
            "delays the client script's complete handlers",
            "fod.onChange",
            "| `script-src` | The cloud's host, and `'unsafe-eval'` |",
            "| `connect-src` | The cloud's host |",
            "| `worker-src` | `blob:` |"
        };
        for (String text : wanted) {
            assertTrue(text, readme.contains(text));
        }
    }

    @Test
    public void readmeNamesOnlyTheProductionCloud() throws IOException {
        assertEquals("https://cloud.51degrees.com/api/v4/",
                HumanConfidence.DEFAULT_ENDPOINT);
        String readme = new String(
                Files.readAllBytes(Paths.get("README.md")),
                StandardCharsets.UTF_8);
        Matcher hosts = Pattern.compile("[a-z0-9-]+[.]51degrees[.]com")
                .matcher(readme);
        int count = 0;
        while (hosts.find()) {
            count++;
            assertEquals("cloud.51degrees.com", hosts.group());
        }
        assertTrue("README cloud addresses found: " + count, count >= 1);
    }

    /** The transaction the example put in a page's script address. */
    private static String transaction(String page) {
        Matcher value = Pattern.compile("[.]js[?]transaction=([0-9a-f]+)\"")
                .matcher(page);
        assertTrue(page, value.find());
        return value.group(1);
    }

    /** A visitor that keeps the example's session cookie. */
    private static final class Session {
        private final String base;
        private String cookie;

        Session(String base) {
            this.base = base;
        }

        private HttpURLConnection connect(String path, String... headers)
                throws IOException {
            HttpURLConnection connection = open(base + path);
            connection.setInstanceFollowRedirects(false);
            if (cookie != null) {
                connection.setRequestProperty("Cookie", cookie);
            }
            for (String header : headers) {
                String[] parts = header.split(": ", 2);
                connection.setRequestProperty(parts[0], parts[1]);
            }
            return connection;
        }

        private void keep(HttpURLConnection connection) {
            String set = connection.getHeaderField("Set-Cookie");
            if (set != null) {
                cookie = set.split(";", 2)[0];
            }
        }

        String get(String path) throws IOException {
            HttpURLConnection connection = connect(path);
            String text = read(connection);
            keep(connection);
            return text;
        }

        int status(String path) throws IOException {
            HttpURLConnection connection = connect(path);
            int status = connection.getResponseCode();
            keep(connection);
            return status;
        }

        String post(String path, String form, String... headers)
                throws IOException {
            HttpURLConnection connection = connect(path, headers);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(form.getBytes(StandardCharsets.UTF_8));
            }
            String text = read(connection);
            keep(connection);
            return text;
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        return (HttpURLConnection) new URL(url).openConnection();
    }

    private static String read(HttpURLConnection connection)
            throws IOException {
        InputStream in = connection.getResponseCode() >= 400
                ? connection.getErrorStream() : connection.getInputStream();
        return readAll(in);
    }

    private static String body(HttpExchange exchange) throws IOException {
        return readAll(exchange.getRequestBody());
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = in.read(buffer)) > 0) {
            bytes.write(buffer, 0, count);
        }
        in.close();
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void reply(HttpExchange exchange, int status, String text)
            throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /**
     * With no Resource Key the example says it needs one, names the
     * variable, links to where a key is created and, because
     * HumanConfidence needs a Pro or Bespoke Resource Key, to the contact
     * page, never saying that any paid license will do. It then
     * writes its Find out more section and ends with exit code 0, as the
     * other cloud examples do.
     */
    @Test
    public void withoutAResourceKeySaysHowToGetOne() throws Exception {
        ExampleProcess.Result result =
                ExampleProcess.runWithoutKeys(HumanConfidence.class);
        String output = result.output;
        assertEquals(output, 0, result.exitCode);
        assertTrue(output, output.contains("This example calls the "
                + "51Degrees cloud service, which needs a resource key, and "
                + "none is set."));
        assertTrue(output, output.contains(
                "Set the _51DEGREES_RESOURCE_KEY environment variable"));
        String tags = "?utm_source=code&utm_medium=example"
                + "&utm_campaign=51degrees-java&utm_content="
                + "web-human-confidence-src-main-java-fiftyone-"
                + "devicedetection-examples-web-humanconfidence.java"
                + "&utm_term=no-resource-key";
        String configure = "https://51degrees.com/configure" + tags;
        String contact = "https://51degrees.com/contact-us" + tags;
        assertTrue(output, output.contains("Create a resource key with the "
                + "properties this example uses at " + configure));
        assertTrue(output, output.contains("HumanConfidence needs a Pro or "
                + "Bespoke Resource Key. Contact us about one at " + contact));
        assertFalse(output, output.contains("need a paid license"));
        assertTrue(output, TAGGED.matcher(configure).matches());
        assertTrue(output, TAGGED.matcher(contact).matches());
        assertTrue(output, output.contains("The Resource Key needs the "
                + "HumanConfidence and HumanConfidenceSource properties."));
        assertTrue(output, output.lastIndexOf(FindOutMore.HEADING)
                > output.indexOf(contact));
        assertTrue(output, output.trim().endsWith(FindOutMore.RULE));
    }

    /**
     * Once started, the console says where the demo is, then gives the
     * Find out more section.
     */
    @Test
    public void startedConsoleEndsWithFindOutMore() throws Exception {
        start(true);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        example.writeStarted(new PrintStream(bytes, true, "UTF-8"), 5151);
        String output = bytes.toString("UTF-8");
        assertTrue(output, output.startsWith(
                "Human Confidence demo on http://localhost:5151/"));
        int heading = output.indexOf(FindOutMore.HEADING);
        assertTrue(output, heading > 0);
        assertTrue(output, output.contains(FindOutMore.link("pricing",
                HumanConfidence.EXAMPLE_TAG)));
        assertTrue(output, output.trim().endsWith(FindOutMore.RULE));
    }
}
