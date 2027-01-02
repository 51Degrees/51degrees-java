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

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.ExampleProcess;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * Starts each Human Confidence gate example as its own process, as a person
 * starts it, with _51DEGREES_CLOUD_ENDPOINT naming a stand-in for the cloud
 * on this machine. No real cloud service is called.
 */
public class HumanConfidenceGatesTest {

    private static final String LICENSE = "AQTestLicenseKey";
    private static final String RESOURCE = "AQTestResourceKey";
    private static final String SEALED = "sealedResultNotReal_0123456789";
    private static final String GA4_ID = "G-TEST123";
    private static final String GA4_SECRET = "NotARealGa4ApiSecret";
    private static final String JA4 = "t13d1516h2_8daaf6152771_02713d6af862";
    private static final String H2 = "1:65536;2:0;4:6291456;6:262144|15663105|0|m,a,s,p";
    /** A closed port, so the cloud can't be reached. */
    private static final String UNREACHABLE = "http://127.0.0.1:9/api/v4/";
    private static final String EVIDENCE_KEYS = "[\"query.user-agent\","
            + "\"header.User-Agent\",\"header.accept-language\","
            + "\"header.protocol\",\"header.request-method\","
            + "\"header.signature\","
            + "\"header.signature-input\",\"header.signature-agent\","
            + "\"header.id.usage\",\"header.ja4\",\"header.h2\","
            + "\"header.client-ip\",\"header.Referer\",\"header.cookie\","
            + "\"header.authorization\",\"header.proxy-authorization\","
            + "\"cookie.x\"]";

    /** The five UTM parameters, in the order the link check expects. */
    private static final Pattern TAGGED = Pattern.compile(
            "https://51degrees[.]com/[^?#\\s]*[?]"
            + "utm_source=code&utm_medium=example"
            + "&utm_campaign=51degrees-java"
            + "&utm_content=[a-z0-9][a-z0-9._-]*"
            + "&utm_term=find-out-more-[a-z]+");

    /** A call the stand-in cloud was given. */
    private static final class Call {
        final String method;
        final String path;
        final String license;
        final String contentType;
        final String body;
        final List<String[]> form;

        Call(String method, String path, String license, String contentType,
                String body) throws UnsupportedEncodingException {
            this.method = method;
            this.path = path;
            this.license = license;
            this.contentType = contentType;
            this.body = body;
            this.form = parseForm(body);
        }

        String get(String name) {
            for (String[] pair : form) {
                if (pair[0].equals(name)) {
                    return pair[1];
                }
            }
            return null;
        }
    }

    /** What the stand-in sends back. A null body sends nothing in time. */
    private static final class Reply {
        final int status;
        final String body;

        Reply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    /** An answer from the example. */
    private static final class Answer {
        final int status;
        final Map<String, List<String>> headers;
        final String body;

        Answer(int status, Map<String, List<String>> headers, String body) {
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        String header(String name) {
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                if (name.equalsIgnoreCase(header.getKey())) {
                    return header.getValue().get(0);
                }
            }
            return null;
        }
    }

    private HttpServer cloud;
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private Process example;
    private final StringBuffer output = new StringBuffer();
    private final StringBuffer errors = new StringBuffer();
    private String base;
    private String cookie;

    @After
    public void stop() throws InterruptedException {
        if (example != null) {
            example.destroy();
            example.waitFor(10, TimeUnit.SECONDS);
        }
        if (cloud != null) {
            cloud.stop(0);
        }
    }

    /**
     * Starts a stand-in for the cloud that records each call and answers it.
     * @param answer gives the reply to each call
     * @return the API base
     */
    private String standIn(Function<Call, Reply> answer) throws IOException {
        cloud = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cloud.createContext("/", exchange -> {
            Call call = new Call(exchange.getRequestMethod(),
                    exchange.getRequestURI().toString(),
                    exchange.getRequestHeaders().getFirst("X-51D-License-Key"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    readAll(exchange.getRequestBody()));
            calls.add(call);
            Reply reply = answer.apply(call);
            try {
                if (reply.body == null) {
                    Thread.sleep(5000);
                    return;
                }
                byte[] bytes = reply.body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type",
                        "application/json");
                exchange.sendResponseHeaders(reply.status,
                        bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) {
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(bytes);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        cloud.setExecutor(Executors.newCachedThreadPool());
        cloud.start();
        return "http://127.0.0.1:" + cloud.getAddress().getPort() + "/api/v4/";
    }

    /** The redeem answer as the cloud gives it. */
    private static Reply redeemed(String level) {
        return new Reply(200, "{\"status\":\"success\",\"humanConfidence\":\""
                + level + "\"}");
    }

    /** Answers GA4's collect with no body, and anything else with the reply. */
    private static Function<Call, Reply> ga4Cloud(Reply reply) {
        return call -> call.path.startsWith("/mp/collect")
                ? new Reply(204, "")
                : reply;
    }

    /** Answers evidencekeys with the list, and json with the reply. */
    private static Function<Call, Reply> ja4Cloud(Reply json) {
        return call -> call.path.endsWith("/evidencekeys")
                ? new Reply(200, EVIDENCE_KEYS)
                : json;
    }

    /** The json answer as the cloud gives it. */
    private static Reply level(String level) {
        return new Reply(200, "{\"derived\":{\"humanconfidence\":\"" + level
                + "\",\"humanconfidencesource\":\"Passive\"}}");
    }

    /**
     * Starts the example as its own process and waits for it to listen.
     * @param example the example's class
     * @param endpoint the cloud's API base
     * @param more more environment variables, as name and value pairs
     */
    private void start(Class<?> example, String endpoint, String... more)
            throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        Map<String, String> settings = new HashMap<>();
        settings.put("_51DEGREES_CLOUD_ENDPOINT", endpoint);
        settings.put("_51DEGREES_LICENSE_KEY", LICENSE);
        settings.put("_51DEGREES_RESOURCE_KEY", RESOURCE);
        settings.put("_51DEGREES_EXAMPLE_HTTP_PORTS", Integer.toString(port));
        for (int i = 0; i + 1 < more.length; i += 2) {
            settings.put(more[i], more[i + 1]);
        }
        startWith(example, port, settings);
    }

    /**
     * Starts the example as its own process and waits for it to listen.
     * @param example the example's class
     * @param port the port the example listens on
     * @param settings the only 51Degrees environment variables it has
     */
    private void startWith(Class<?> example, int port,
            Map<String, String> settings) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
                new File(new File(System.getProperty("java.home"), "bin"),
                        "java").getPath(),
                "-cp", System.getProperty("java.class.path"),
                example.getName());
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(name -> name.startsWith("_51DEGREES_"));
        env.putAll(settings);
        this.example = builder.start();
        follow(this.example.getInputStream(), output);
        follow(this.example.getErrorStream(), errors);
        waitFor("Open http://localhost:" + port + "/products/1");
        base = "http://127.0.0.1:" + port;
        cookie = null;
    }

    /**
     * Waits for the example to write the text. What it writes comes through a
     * pipe, so it can come after an answer the example gave later.
     */
    private void waitFor(String text) throws InterruptedException {
        long start = System.nanoTime();
        while (output.indexOf(text) < 0) {
            assertTrue("The example " + (example.isAlive() ? "runs" : "ended")
                    + " and didn't write:\n" + text + "\nIt wrote:\n" + output
                    + "\nand as errors:\n" + errors,
                    System.nanoTime() - start < TimeUnit.SECONDS.toNanos(30)
                    && example.isAlive());
            Thread.sleep(50);
        }
    }

    private static void follow(InputStream in, StringBuffer into) {
        Thread reader = new Thread(() -> {
            byte[] buffer = new byte[8192];
            try {
                for (int count; (count = in.read(buffer)) > 0; ) {
                    into.append(new String(buffer, 0, count,
                            StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                // The process ended.
            }
        });
        reader.setDaemon(true);
        reader.start();
    }

    /**
     * Asks the example for a page with this test's cookie, keeping any new
     * cookie.
     */
    private Answer visit(String path, String body, String... headers)
            throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                URI.create(base + path).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setReadTimeout(10000);
        if (cookie != null) {
            connection.setRequestProperty("Cookie", cookie);
        }
        for (int i = 0; i + 1 < headers.length; i += 2) {
            connection.setRequestProperty(headers[i], headers[i + 1]);
        }
        if (body != null) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = connection.getResponseCode();
        InputStream in = status >= 400
                ? connection.getErrorStream()
                : connection.getInputStream();
        Answer answer = new Answer(status, connection.getHeaderFields(),
                in == null ? "" : readAll(in));
        String set = answer.header("Set-Cookie");
        if (set != null) {
            cookie = set.split(";")[0];
        }
        return answer;
    }

    private Answer visit(String path) throws IOException {
        return visit(path, null);
    }

    /** Posts a sealed value as the holding page does. */
    private Answer post(String sealed) throws IOException {
        return visit("/human-check", "humanconfidence="
                + HumanConfidenceGate.encode(sealed));
    }

    /** Fails if the example wrote an error it didn't handle. */
    private void assertNoUnhandledError() {
        String written = output.toString() + errors;
        assertFalse("The example wrote an unhandled error:\n" + written,
                written.contains("Exception") || written.contains("\tat "));
    }

    private void assertRefused(String location) throws IOException {
        Answer page = visit("/products/1");
        assertEquals(302, page.status);
        assertEquals(location, page.header("Location"));
        assertEquals(403, visit("/api/prices/1").status);
        assertNoUnhandledError();
    }

    /** The transaction in the holding page. */
    private static String transactionOf(String page) {
        Matcher transaction =
                Pattern.compile("[.]js[?]transaction=([0-9a-f]{64})").matcher(page);
        assertTrue(page, transaction.find());
        return transaction.group(1);
    }

    private int asked(String path) {
        int count = 0;
        for (Call call : calls) {
            if (call.path.endsWith(path)) {
                count++;
            }
        }
        return count;
    }

    // The step 1 gate.

    @Test
    public void gate_HoldingPage_KeepsTheTransactionAcrossReloads()
            throws Exception {
        start(HumanConfidenceGate.class, standIn(call -> redeemed("High")));
        Answer page = visit("/products/1");
        assertEquals(200, page.status);
        assertEquals("no-store", page.header("Cache-Control"));
        String set = page.header("Set-Cookie");
        assertTrue(set, set.matches("sid=[0-9a-f]{64}; Path=/; HttpOnly; SameSite=Lax"));
        assertTrue(page.body, page.body.contains("/api/v4/" + RESOURCE
                + ".js?transaction="));
        assertTrue(page.body, page.body.contains("10000"));
        String transaction = transactionOf(page.body);
        Answer again = visit("/products/1");
        assertNull(again.header("Set-Cookie"));
        assertEquals(transaction, transactionOf(again.body));
        assertEquals(403, visit("/api/prices/1").status);
        assertEquals(0, calls.size());
        assertNoUnhandledError();
    }

    @Test
    public void gate_Redeem_SendsTheLicenseInAHeaderAndTheTransactionOnce()
            throws Exception {
        start(HumanConfidenceGate.class, standIn(call -> redeemed("High")));
        String transaction = transactionOf(visit("/products/1").body);
        Answer checked = post(SEALED);
        assertEquals(204, checked.status);
        assertEquals("", checked.body);
        assertNull(checked.header("Transfer-Encoding"));
        assertEquals(1, calls.size());
        Call call = calls.get(0);
        assertEquals("POST", call.method);
        assertEquals("/api/v4/hc/redeem", call.path);
        assertEquals(LICENSE, call.license);
        assertEquals(SEALED, call.get("sealedResult"));
        assertEquals(transaction, call.get("transaction"));
        Answer page = visit("/products/1");
        assertEquals(200, page.status);
        assertEquals("Product page with prices", page.body);
        Answer prices = visit("/api/prices/1");
        assertEquals(200, prices.status);
        assertEquals("application/json", prices.header("Content-Type"));
        assertEquals(19.99, new JSONObject(prices.body).getDouble("price"), 0);
        // The transaction was used, so a second value isn't sent.
        assertEquals(204, post(SEALED).status);
        assertEquals(1, calls.size());
        assertNoUnhandledError();
    }

    private void gateGives(Reply reply, String location) throws Exception {
        start(HumanConfidenceGate.class, standIn(call -> reply));
        visit("/products/1");
        assertEquals(204, post(SEALED).status);
        assertEquals(1, calls.size());
        assertRefused(location);
    }

    @Test
    public void gate_Low_GoesToAutomatedAccess() throws Exception {
        gateGives(redeemed("Low"), "/automated-access");
        waitFor("Low: 127.0.0.1");
    }

    @Test
    public void gate_Medium_GoesToChallenge() throws Exception {
        gateGives(redeemed("Medium"), "/challenge");
    }

    @Test
    public void gate_StatusOtherThanSuccess_IsMedium() throws Exception {
        gateGives(new Reply(200,
                "{\"status\":\"failure\",\"humanConfidence\":\"High\"}"),
                "/challenge");
    }

    @Test
    public void gate_ErrorStatus_IsMedium() throws Exception {
        gateGives(new Reply(500,
                "{\"status\":\"success\",\"humanConfidence\":\"High\"}"),
                "/challenge");
    }

    @Test
    public void gate_NotJson_IsMedium() throws Exception {
        gateGives(new Reply(200, "High"), "/challenge");
    }

    @Test
    public void gate_SlowCloud_IsMediumWithin2Seconds() throws Exception {
        start(HumanConfidenceGate.class, standIn(call -> new Reply(200, null)));
        visit("/products/1");
        long started = System.currentTimeMillis();
        assertEquals(204, post(SEALED).status);
        assertTrue(System.currentTimeMillis() - started < 4000);
        assertRefused("/challenge");
    }

    @Test
    public void gate_Unreachable_IsMedium() throws Exception {
        start(HumanConfidenceGate.class, UNREACHABLE);
        visit("/products/1");
        assertEquals(204, post(SEALED).status);
        assertRefused("/challenge");
    }

    private void gateNeverSends(String sealed, boolean loadPage)
            throws Exception {
        start(HumanConfidenceGate.class, standIn(call -> redeemed("High")));
        if (loadPage) {
            visit("/products/1");
        }
        assertEquals(204, post(sealed).status);
        assertEquals(0, calls.size());
        assertRefused("/challenge");
    }

    @Test
    public void gate_EmptyValue_IsNeverSent() throws Exception {
        gateNeverSends("", true);
    }

    @Test
    public void gate_OversizedValue_IsNeverSent() throws Exception {
        char[] large = new char[16385];
        Arrays.fill(large, 'a');
        gateNeverSends(new String(large), true);
    }

    @Test
    public void gate_SessionWithNoTransaction_IsNeverSent() throws Exception {
        gateNeverSends(SEALED, false);
    }

    @Test
    public void gate_PrintsWhereToStartAndTaggedLinks() throws Exception {
        start(HumanConfidenceGate.class, UNREACHABLE);
        waitFor(HumanConfidenceGate.FIND_OUT_MORE);
        assertTagged();
    }

    /**
     * With no Resource Key the gate names the variable to set, links to
     * where a key is created, and ends with exit code 0.
     */
    @Test
    public void gate_WithoutAResourceKey_SaysHowToGetOneAndEnds()
            throws Exception {
        ExampleProcess.Result result =
                ExampleProcess.runWithoutKeys(HumanConfidenceGate.class);
        String text = result.output;
        assertEquals(text, 0, result.exitCode);
        assertTrue(text, text.contains(
                "Set the _51DEGREES_RESOURCE_KEY environment variable"));
        String tags = "?utm_source=code&utm_medium=example"
                + "&utm_campaign=51degrees-java&utm_content="
                + "web-human-confidence-src-main-java-fiftyone-"
                + "devicedetection-examples-web-humanconfidencegate.java"
                + "&utm_term=no-resource-key";
        assertTrue(text, text.contains("https://51degrees.com/configure" + tags));
        assertTrue(text, text.contains("https://51degrees.com/contact-us" + tags));
        assertFalse(text, text.contains("Open http://localhost:"));
        assertTrue(text, text.trim().endsWith(HumanConfidenceGate.FIND_OUT_MORE));
    }

    private void assertTagged() {
        String text = output.toString();
        assertTrue(text, text.contains("Find out more:"));
        Matcher link = Pattern.compile("https://51degrees[.]com\\S*")
                .matcher(text);
        int count = 0;
        while (link.find()) {
            count++;
            assertTrue(link.group(), TAGGED.matcher(link.group()).matches());
        }
        assertEquals(3, count);
    }

    /**
     * Starts the step 1 gate with its GA4 settings pointing it at the
     * stand-in's /mp/collect.
     */
    private void startWithGa4(Function<Call, Reply> answer) throws Exception {
        String endpoint = standIn(answer);
        start(HumanConfidenceGate.class, endpoint,
                "_51DEGREES_GA4_MEASUREMENT_ID", GA4_ID,
                "_51DEGREES_GA4_API_SECRET", GA4_SECRET,
                "_51DEGREES_GA4_ENDPOINT",
                endpoint.replace("/api/v4/", "/mp/collect"));
    }

    /** The calls that reached the stand-in for GA4. */
    private List<Call> ga4Calls() {
        List<Call> sent = new ArrayList<>();
        for (Call call : calls) {
            if (call.path.startsWith("/mp/collect")) {
                sent.add(call);
            }
        }
        return sent;
    }

    /** A value from a call's query string. */
    private static String query(Call call, String name)
            throws UnsupportedEncodingException {
        for (String[] pair : parseForm(
                call.path.substring(call.path.indexOf('?') + 1))) {
            if (pair[0].equals(name)) {
                return pair[1];
            }
        }
        return null;
    }

    private void gateSendsToGa4(Reply redeem, String level) throws Exception {
        startWithGa4(ga4Cloud(redeem));
        Answer page = visit("/products/1");
        assertTrue(page.body, page.body.contains(
                "googletagmanager.com/gtag/js?id=" + GA4_ID));
        assertTrue(page.body, page.body.contains("send_page_view: false"));
        assertFalse(page.body.contains(GA4_SECRET));
        assertEquals(204, visit("/human-check", "humanconfidence=" + SEALED
                + "&ga_client_id=1234567890.1765380000"
                + "&ga_session_id=1765380000").status);
        List<Call> sent = ga4Calls();
        assertEquals(1, sent.size());
        Call call = sent.get(0);
        assertEquals("POST", call.method);
        assertEquals(GA4_ID, query(call, "measurement_id"));
        assertEquals(GA4_SECRET, query(call, "api_secret"));
        assertEquals("application/json", call.contentType);
        assertEquals("{\"client_id\":\"1234567890.1765380000\",\"events\":"
                + "[{\"name\":\"fod\",\"params\":{\"derived_humanconfidence\":\""
                + level + "\",\"session_id\":1765380000}}]}", call.body);
        assertFalse(output.toString() + errors,
                (output.toString() + errors).contains(GA4_SECRET));
        assertNoUnhandledError();
    }

    @Test
    public void gate_Ga4_SendsHighAsThePageEventWithItsClientAndSessionIds()
            throws Exception {
        gateSendsToGa4(redeemed("High"), "High");
    }

    @Test
    public void gate_Ga4_SendsMediumWhenTheCloudDoesNotAnswer()
            throws Exception {
        gateSendsToGa4(new Reply(200, null), "Medium");
    }

    private void gateSendsNothingToGa4(boolean ga4, String extra)
            throws Exception {
        if (ga4) {
            startWithGa4(ga4Cloud(redeemed("High")));
        } else {
            start(HumanConfidenceGate.class, standIn(ga4Cloud(redeemed("High"))));
        }
        Answer page = visit("/products/1");
        if (ga4 == false) {
            assertFalse(page.body, page.body.contains("googletagmanager"));
        }
        assertEquals(204, visit("/human-check",
                "humanconfidence=" + SEALED + extra).status);
        assertEquals(0, ga4Calls().size());
        assertEquals(200, visit("/products/1").status);
        assertNoUnhandledError();
    }

    @Test
    public void gate_Ga4_SendsNothingWithoutTheGa4Settings() throws Exception {
        gateSendsNothingToGa4(false, "&ga_client_id=1.2");
    }

    @Test
    public void gate_Ga4_SendsNothingWithoutAClientId() throws Exception {
        gateSendsNothingToGa4(true, "");
    }

    @Test
    public void gate_Ga4_SendsNothingWithAClientIdThatIsNotOne()
            throws Exception {
        gateSendsNothingToGa4(true, "&ga_client_id="
                + HumanConfidenceGate.encode("x\"><script>"));
    }

    /** A request with a cookie, or none, and the headers of its response. */
    private static final class Exchange extends HttpExchange {
        private final Headers request = new Headers();
        private final Headers response = new Headers();
        /** The length given with the response's headers. */
        private long length;
        /** The response's body, or null when it was never opened. */
        private ByteArrayOutputStream body;

        Exchange(String cookie) {
            if (cookie != null) {
                request.set("Cookie", cookie);
            }
        }

        @Override
        public Headers getRequestHeaders() {
            return request;
        }

        @Override
        public Headers getResponseHeaders() {
            return response;
        }

        @Override
        public URI getRequestURI() {
            return URI.create("/");
        }

        @Override
        public String getRequestMethod() {
            return "GET";
        }

        @Override
        public HttpContext getHttpContext() {
            return null;
        }

        @Override
        public void close() {
            // Nothing is open.
        }

        @Override
        public InputStream getRequestBody() {
            return null;
        }

        @Override
        public OutputStream getResponseBody() {
            body = new ByteArrayOutputStream();
            return body;
        }

        @Override
        public void sendResponseHeaders(int status, long length) {
            this.length = length;
        }

        @Override
        public InetSocketAddress getRemoteAddress() {
            return null;
        }

        @Override
        public int getResponseCode() {
            return -1;
        }

        @Override
        public InetSocketAddress getLocalAddress() {
            return null;
        }

        @Override
        public String getProtocol() {
            return "HTTP/1.1";
        }

        @Override
        public Object getAttribute(String name) {
            return null;
        }

        @Override
        public void setAttribute(String name, Object value) {
            // No attributes are kept.
        }

        @Override
        public void setStreams(InputStream in, OutputStream out) {
            // No streams are used.
        }

        @Override
        public HttpPrincipal getPrincipal() {
            return null;
        }
    }

    /** Sends an answer, as each gate does. */
    private interface Sender {
        void send(HttpExchange exchange, int status, String body)
                throws IOException;
    }

    /**
     * An empty answer has the length -1, which ends the exchange, so its body
     * is never opened. Opening and closing it as well ends the exchange twice,
     * and the server can then answer the connection's next request twice.
     */
    private static void emptyAnswerOpensNoBody(Sender sender)
            throws IOException {
        Exchange empty = new Exchange(null);
        sender.send(empty, 403, "");
        assertEquals(-1, empty.length);
        assertNull(empty.body);
        Exchange page = new Exchange(null);
        sender.send(page, 200, "page");
        assertEquals(4, page.length);
        assertEquals("page", page.body.toString("UTF-8"));
    }

    @Test
    public void gate_AnEmptyAnswerOpensNoBody() throws IOException {
        emptyAnswerOpensNoBody((exchange, status, body) ->
                HumanConfidenceGate.send(exchange, status, body));
    }

    @Test
    public void ja4_AnEmptyAnswerOpensNoBody() throws IOException {
        emptyAnswerOpensNoBody((exchange, status, body) ->
                HumanConfidenceJa4Gate.send(exchange, status, body));
    }

    /**
     * A new session takes the place of the oldest one once 10,000 are kept,
     * and every session is kept until then.
     * @param sessionOf gives the session of a request
     */
    static void keepsSessionsUpToTheLimit(
            Function<HttpExchange, Object> sessionOf) {
        Exchange first = new Exchange(null);
        Object oldest = sessionOf.apply(first);
        String cookie = first.getResponseHeaders().getFirst("Set-Cookie")
                .split(";")[0];
        for (int i = 1; i < 10000; i++) {
            sessionOf.apply(new Exchange(null));
        }
        assertSame("The oldest session is kept until the limit.", oldest,
                sessionOf.apply(new Exchange(cookie)));
        Exchange last = new Exchange(null);
        Object newest = sessionOf.apply(last);
        assertSame("The newest session is kept.", newest,
                sessionOf.apply(new Exchange(last.getResponseHeaders()
                        .getFirst("Set-Cookie").split(";")[0])));
        assertNotSame("The oldest session made room.", oldest,
                sessionOf.apply(new Exchange(cookie)));
    }

    @Test
    public void gate_NewSession_TakesThePlaceOfTheOldest() {
        keepsSessionsUpToTheLimit(HumanConfidenceGate::sessionOf);
    }

    @Test
    public void ja4_NewSession_TakesThePlaceOfTheOldest() {
        keepsSessionsUpToTheLimit(HumanConfidenceJa4Gate::sessionOf);
    }

    @Test
    public void example_NewSession_TakesThePlaceOfTheOldest() {
        keepsSessionsUpToTheLimit(new HumanConfidence(
                "http://127.0.0.1/", RESOURCE, LICENSE)::session);
    }

    // The JA4 gate.

    private void startJa4(String endpoint) throws Exception {
        start(HumanConfidenceJa4Gate.class, endpoint,
                "_51DEGREES_JA4_HEADER", "x-ja4",
                "_51DEGREES_H2_HEADER", "x-h2");
    }

    private Answer visitMeasured(String path, String ja4, String h2)
            throws IOException {
        return visit(path, null, "User-Agent", "A browser",
                "x-ja4", ja4, "x-h2", h2);
    }

    @Test
    public void ja4_SendsOnlyListedHeaders_MeasuredValues_ClientIpLast()
            throws Exception {
        startJa4(standIn(ja4Cloud(level("High"))));
        Answer page = visit("/products/1", null,
                "User-Agent", "A browser",
                "Accept-Language", "en-GB",
                "Protocol", "HTTP/1.1",
                "Request-Method", "PUT",
                "Signature", "sig1",
                "Signature-Input", "sig1=()",
                "Signature-Agent", "agent",
                "id.usage", "visitor",
                "ja4", "from-the-visitor",
                "h2", "from-the-visitor",
                "Client-IP", "203.0.113.9",
                "Authorization", "Bearer secret",
                "Proxy-Authorization", "Basic secret",
                "Cookie", "a=b",
                "Referer", "https://example.com/a?b=c?d",
                "X-Other", "other",
                "x-ja4", JA4,
                "x-h2", H2);
        assertEquals(200, page.status);
        assertEquals(1, asked("/evidencekeys"));
        assertEquals(1, asked("/json"));
        Call call = calls.get(1);
        assertEquals("POST", call.method);
        assertEquals("/api/v4/json", call.path);
        assertEquals("A browser", call.get("user-agent"));
        assertEquals("en-GB", call.get("accept-language"));
        assertEquals("https://example.com/a", call.get("referer"));
        for (String name : new String[]{"protocol", "request-method", "signature",
                "signature-input", "signature-agent", "id.usage",
                "authorization", "proxy-authorization", "cookie", "x-other", "x-ja4", "x-h2"}) {
            assertNull(name, call.get(name));
        }
        List<String> names = new ArrayList<>();
        for (String[] pair : call.form) {
            names.add(pair[0]);
        }
        assertEquals(names.toString(), names.size(),
                new HashSet<>(names).size());
        assertEquals(Arrays.asList("ja4", "h2", "license", "values",
                "client-ip"), names.subList(names.size() - 5, names.size()));
        assertEquals(JA4, call.get("ja4"));
        assertEquals(H2, call.get("h2"));
        assertEquals(LICENSE, call.get("license"));
        assertEquals("derived.humanconfidence,derived.humanconfidencesource",
                call.get("values"));
        assertEquals("127.0.0.1", call.get("client-ip"));
        assertFalse(call.path.contains(LICENSE));
        assertNoUnhandledError();
    }

    @Test
    public void ja4_KeepsTheAnswer_AsksAgainForAnotherJa4OrH2()
            throws Exception {
        startJa4(standIn(ja4Cloud(level("High"))));
        assertEquals(200, visitMeasured("/products/1", JA4, H2).status);
        assertEquals(200, visitMeasured("/products/1", JA4, H2).status);
        assertEquals(200, visitMeasured("/api/prices/1", JA4, H2).status);
        assertEquals(1, asked("/json"));
        assertEquals(403, visitMeasured("/api/prices/1", "another", H2).status);
        visitMeasured("/products/1", "another", H2);
        assertEquals(2, asked("/json"));
        assertEquals(403, visitMeasured("/api/prices/1", "another", "another").status);
        visitMeasured("/products/1", "another", "another");
        assertEquals(3, asked("/json"));
        assertEquals(1, asked("/evidencekeys"));
        assertNoUnhandledError();
    }

    private void ja4Gives(Reply json, String location) throws Exception {
        startJa4(standIn(ja4Cloud(json)));
        Answer page = visitMeasured("/products/1", JA4, H2);
        assertEquals(302, page.status);
        assertEquals(location, page.header("Location"));
        assertEquals(403, visitMeasured("/api/prices/1", JA4, H2).status);
        assertNoUnhandledError();
    }

    @Test
    public void ja4_Low_GoesToAutomatedAccess() throws Exception {
        ja4Gives(level("Low"), "/automated-access");
        waitFor("Low: 127.0.0.1 A browser");
    }

    @Test
    public void ja4_NoValue_IsMedium() throws Exception {
        ja4Gives(new Reply(200, "{\"derived\":{\"humanconfidence\":null}}"),
                "/challenge");
    }

    @Test
    public void ja4_ErrorStatus_IsMedium() throws Exception {
        ja4Gives(new Reply(500, "{\"derived\":{\"humanconfidence\":\"High\"}}"),
                "/challenge");
    }

    @Test
    public void ja4_NotJson_IsMedium() throws Exception {
        ja4Gives(new Reply(200, "High"), "/challenge");
    }

    @Test
    public void ja4_SlowCloud_IsMediumWithin2Seconds() throws Exception {
        startJa4(standIn(ja4Cloud(new Reply(200, null))));
        long started = System.currentTimeMillis();
        Answer page = visitMeasured("/products/1", JA4, H2);
        assertTrue(System.currentTimeMillis() - started < 4000);
        assertEquals("/challenge", page.header("Location"));
        assertEquals(403, visitMeasured("/api/prices/1", JA4, H2).status);
        assertNoUnhandledError();
    }

    @Test
    public void ja4_Unreachable_IsMedium() throws Exception {
        startJa4(UNREACHABLE);
        Answer page = visitMeasured("/products/1", JA4, H2);
        assertEquals("/challenge", page.header("Location"));
        assertEquals(403, visitMeasured("/api/prices/1", JA4, H2).status);
        assertNoUnhandledError();
    }

    @Test
    public void ja4_OversizedEvidence_IsNeverSent() throws Exception {
        startJa4(standIn(ja4Cloud(level("High"))));
        char[] large = new char[16385];
        Arrays.fill(large, 'a');
        Answer page = visit("/products/1", null, "User-Agent",
                new String(large), "x-ja4", JA4, "x-h2", H2);
        assertEquals("/challenge", page.header("Location"));
        assertEquals(0, asked("/json"));
        assertNoUnhandledError();
    }

    @Test
    public void ja4_PrintsWhereToStartAndTaggedLinks() throws Exception {
        startJa4(UNREACHABLE);
        waitFor(HumanConfidenceJa4Gate.FIND_OUT_MORE);
        assertTagged();
    }

    /**
     * With nothing set the gate listens on its default port and serves. No
     * visitor is checked here, so the cloud isn't called. It's skipped where
     * something else has the port.
     */
    @Test
    public void ja4_WithNothingSet_StartsOnItsDefaultPort() throws Exception {
        assumeTrue("Port 5151 is in use.", isFree(5151));
        startWith(HumanConfidenceJa4Gate.class, 5151,
                Collections.<String, String>emptyMap());
        waitFor(HumanConfidenceJa4Gate.FIND_OUT_MORE);
        assertEquals(200, visit("/challenge").status);
        assertEquals(403, visit("/api/prices/1").status);
        assertNoUnhandledError();
    }

    private static boolean isFree(int port) {
        try (ServerSocket socket = new ServerSocket(port)) {
            return socket.isBound();
        } catch (IOException e) {
            return false;
        }
    }

    private static List<String[]> parseForm(String body)
            throws UnsupportedEncodingException {
        List<String[]> form = new ArrayList<>();
        for (String pair : body.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                form.add(new String[]{
                        URLDecoder.decode(pair.substring(0, equals), "UTF-8"),
                        URLDecoder.decode(pair.substring(equals + 1), "UTF-8")});
            }
        }
        return form;
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) > 0; ) {
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
