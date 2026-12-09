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
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Human Confidence demo server, using the JDK's own HTTP server and no
 * 51Degrees package.
 * <ol>
 * <li>The page. The server makes a random transaction value for the
 * visitor's session, keeps it in the session, and puts it in the address
 * of the 51Degrees script as transaction. The page is never cached.</li>
 * <li>In the browser. The script gives the page Human Confidence as a
 * sealed value the browser can't read. The page posts it once to this
 * server's /human-check.</li>
 * <li>On the server. The server takes the transaction out of the session
 * and posts it with the sealed value, as sealedResult, to the cloud's
 * hc/redeem, with the License Key in the X-51D-License-Key header. Only an
 * answer whose status is success gives High, Medium or Low. Anything else
 * counts as Medium. The server keeps the answer in the session for 30
 * minutes and uses it to decide what /protected sends. The demo then shows
 * the page that answer and the decision.</li>
 * </ol>
 * Human Confidence uses the JA4, HTTP/2 settings and IP address the cloud
 * measures on the browser's own connection when the page runs the
 * 51Degrees script. The redeem sends only the sealed value and the
 * transaction.
 * <p>
 * Environment variables:
 * <ul>
 * <li>_51DEGREES_RESOURCE_KEY, the Resource Key, required unless it is
 * given as the first argument. With neither, the example says how to get
 * one and ends</li>
 * <li>_51DEGREES_LICENSE_KEY, a License Key valid for Human Confidence,
 * needed to redeem. It stays on this server</li>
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

    /** The cloud path that redeems a sealed value. */
    public static final String REDEEM_PATH = "hc/redeem";

    /** The header that carries the License Key to hc/redeem. */
    public static final String LICENSE_HEADER = "X-51D-License-Key";

    /** The limit on each call to the cloud, so a slow cloud can't hang it. */
    static final int TIMEOUT_MS = 2000;

    /** How long a redeemed answer is kept in the session. */
    static final long KEEP_MS = 30L * 60 * 1000;

    /** Larger than any sealed value, so a larger one is never sent. */
    static final int MAX_SEALED_BYTES = 16384;

    /** The random bytes in each session's transaction value. */
    private static final int TRANSACTION_BYTES = 16;

    /** The random bytes in each session id. */
    private static final int SESSION_ID_BYTES = 32;

    /** The cookie that holds the session id. */
    static final String SESSION_COOKIE = "hcsession";

    /** The page's form field that carries the sealed value. */
    public static final String SEALED_PARAMETER = "humanconfidence";

    /** The value that counts when the sealed value wasn't redeemed. */
    static final String MEDIUM = "Medium";

    private static final String PAGE = "/human-confidence/page.html";
    private static final String CSS = "/human-confidence/examples-main.min.css";

    /** The "Find out more" section at the end of the page. */
    private static final String FIND_OUT_MORE =
            FindOutMore.html(EXAMPLE_TAG, FindOutMore.CLOUD_REPOSITORIES);

    private static final SecureRandom RANDOM = new SecureRandom();

    /** What a session holds. */
    static final class Session {
        /** The transaction in the page's script address, until redeemed. */
        volatile String transaction;
        /** High, Medium or Low, once the server has redeemed. */
        volatile String humanConfidence;
        /** When humanConfidence stops counting, in epoch milliseconds. */
        volatile long until;
        /** The visitor's address the answer was given for. */
        volatile String address;
        /** Set when the cloud couldn't be reached, for one page. */
        volatile boolean letThroughOnce;
    }

    /** The sessions, kept in memory for the demo, by session id. */
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final String api;
    private final String resource;
    private final String license;
    private boolean hasHumanConfidence = true;
    private HttpServer server;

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
            System.out.println("No _51DEGREES_LICENSE_KEY set. Only a server "
                    + "with a License Key can redeem the sealed value, so "
                    + "every visitor counts as Medium.");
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
        checkProperties();
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return server.getAddress().getPort();
    }

    /** Stops the server. */
    public void stop() {
        if (server != null) {
            server.stop(0);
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
     * Asks the cloud which properties the Resource Key includes. When
     * HumanConfidence isn't one of them, the console and the page say so.
     */
    private void checkProperties() {
        JSONObject products;
        try {
            String body = call(new URL(api + "accessibleproperties?resource="
                    + encode(resource)), null, null);
            products = body == null ? null
                    : new JSONObject(body).optJSONObject("Products");
        } catch (IOException | JSONException e) {
            products = null;
        }
        if (products == null) {
            System.out.println("Couldn't check the Resource Key's "
                    + "properties. The cloud didn't answer.");
            return;
        }
        hasHumanConfidence = false;
        for (String name : products.keySet()) {
            JSONObject product = products.optJSONObject(name);
            JSONArray properties = product == null ? null
                    : product.optJSONArray("Properties");
            for (int i = 0; properties != null && i < properties.length();
                    i++) {
                JSONObject property = properties.optJSONObject(i);
                if (property != null && "HumanConfidence".equalsIgnoreCase(
                        property.optString("Name"))) {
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
            } else if ("/human-check".equals(path)
                    && "POST".equals(method)) {
                humanCheck(exchange);
            } else if ("/protected".equals(path) && "GET".equals(method)) {
                protectedPage(exchange);
            } else {
                reply(exchange, 404, "text/plain", bytes("Not found"));
            }
        } finally {
            exchange.close();
        }
    }

    /**
     * Serves the page with the session's transaction value in the script
     * address. The session keeps one value until it is redeemed, so a reload
     * or a second tab uses the same one. It is read on each request so an
     * edit shows at once.
     */
    private void page(HttpExchange exchange) throws IOException {
        Session session = session(exchange);
        String transaction;
        synchronized (session) {
            if (session.transaction == null) {
                session.transaction = random(TRANSACTION_BYTES);
            }
            transaction = session.transaction;
        }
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
                .replace("__SCRIPT__", api + encode(resource)
                        + ".js?transaction=" + transaction);
        // The page carries this session's transaction, so no cache may give
        // it to another visitor.
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        reply(exchange, 200, "text/html; charset=utf-8", bytes(html));
    }

    /**
     * Takes the sealed value the page posts, redeems it, keeps the answer
     * in the session and acts on it. The page gets the answer and the
     * decision only after that, and never a License Key.
     */
    private void humanCheck(HttpExchange exchange) throws IOException {
        Session session = session(exchange);
        String sealed = parseForm(readAll(exchange.getRequestBody()))
                .get(SEALED_PARAMETER);
        // The transaction is used once, so take it out of the session in
        // one step.
        String transaction;
        synchronized (session) {
            transaction = session.transaction;
            session.transaction = null;
        }
        JSONObject result = new JSONObject();
        String held = session.humanConfidence;
        if (transaction == null && held != null
                && session.until > System.currentTimeMillis()) {
            // The session is already checked and has no transaction left,
            // so it keeps the answer it holds.
            result.put("humanConfidence", held);
            result.put("decision", decision(held));
            reply(exchange, 200, "application/json",
                    bytes(result.toString()));
            return;
        }
        String humanConfidence;
        try {
            humanConfidence = redeem(sealed, transaction);
        } catch (IOException e) {
            // The cloud couldn't be reached in time. This one page is let
            // through, and the next request checks again.
            System.out.println("Couldn't reach the cloud to redeem. "
                    + e.getClass().getSimpleName());
            session.letThroughOnce = true;
            result.put("decision", decision(null));
            reply(exchange, 200, "application/json",
                    bytes(result.toString()));
            return;
        }
        session.humanConfidence = humanConfidence;
        session.until = System.currentTimeMillis() + KEEP_MS;
        session.address = address(exchange);
        result.put("humanConfidence", humanConfidence);
        result.put("decision", decision(humanConfidence));
        reply(exchange, 200, "application/json", bytes(result.toString()));
    }

    /**
     * Redeems a sealed value with the cloud for the session's transaction.
     * @param sealed the sealed value the page sent
     * @param transaction the session's transaction, or null
     * @return High, Medium or Low. Medium unless the cloud answers success
     * @throws IOException when the cloud can't be reached in time
     */
    String redeem(String sealed, String transaction) throws IOException {
        // Without a License Key or a transaction nothing can redeem, and an
        // empty or oversized value is never sent. Each counts as Medium.
        if (license == null || isBlank(transaction) || isBlank(sealed)
                || sealed.getBytes(StandardCharsets.UTF_8).length
                        > MAX_SEALED_BYTES) {
            return MEDIUM;
        }
        String form = "sealedResult=" + encode(sealed)
                + "&transaction=" + encode(transaction);
        String body = call(new URL(api + REDEEM_PATH), license, form);
        if (body == null) {
            return MEDIUM;
        }
        try {
            JSONObject answer = new JSONObject(body);
            String value = answer.optString("humanConfidence");
            return "success".equals(answer.optString("status"))
                    && ("High".equals(value) || "Medium".equals(value)
                            || "Low".equals(value)) ? value : MEDIUM;
        } catch (JSONException e) {
            return MEDIUM;
        }
    }

    /**
     * What the server does for a protected page with this answer.
     * @param humanConfidence High, Medium, Low, or null when the cloud
     *                        couldn't be reached
     * @return the decision, in words for the demo page
     */
    static String decision(String humanConfidence) {
        if (humanConfidence == null) {
            return "Let through for this one page. The next request checks "
                    + "again.";
        }
        switch (humanConfidence) {
            case "High":
                return "Serve the page.";
            case "Low":
                return "Send the page about licensing the content.";
            default:
                return "Send a challenge.";
        }
    }

    /**
     * A protected page. The server decides from the answer kept in the
     * session, and only for the address it was given for.
     */
    private void protectedPage(HttpExchange exchange) throws IOException {
        Session session = session(exchange);
        String humanConfidence = session.humanConfidence != null
                && session.until > System.currentTimeMillis()
                && address(exchange).equals(session.address)
                ? session.humanConfidence : null;
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        if (humanConfidence == null && session.letThroughOnce) {
            session.letThroughOnce = false;
            reply(exchange, 200, "text/plain",
                    bytes("The protected content."));
        } else if (humanConfidence == null) {
            // Unchecked, so back to the page that checks.
            exchange.getResponseHeaders().set("Location", "/");
            reply(exchange, 303, "text/plain", new byte[0]);
        } else if ("High".equals(humanConfidence)) {
            reply(exchange, 200, "text/plain",
                    bytes("The protected content."));
        } else if ("Low".equals(humanConfidence)) {
            reply(exchange, 403, "text/plain", bytes("Automated access "
                    + "needs a license for this content."));
        } else {
            reply(exchange, 403, "text/plain",
                    bytes("A challenge goes here."));
        }
    }

    /**
     * Posts a form to the cloud, or gets the address when form is null.
     * Never follows a redirect.
     * @param url the address
     * @param licenseKey sent in the License Key header, or null
     * @param form the URL encoded form, or null
     * @return the body of a 200 answer, or null for any other status
     * @throws IOException when the cloud can't be reached in time
     */
    private static String call(URL url, String licenseKey, String form)
            throws IOException {
        HttpURLConnection connection =
                (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            if (licenseKey != null) {
                connection.setRequestProperty(LICENSE_HEADER, licenseKey);
            }
            if (form != null) {
                byte[] content = bytes(form);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type",
                        "application/x-www-form-urlencoded");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(content);
                }
            }
            if (connection.getResponseCode() != 200) {
                return null;
            }
            return readAll(connection.getInputStream());
        } finally {
            connection.disconnect();
        }
    }

    /** The session the request's cookie names, or a new one. */
    private Session session(HttpExchange exchange) {
        String id = cookie(exchange, SESSION_COOKIE);
        Session session = id == null ? null : sessions.get(id);
        if (session == null) {
            id = random(SESSION_ID_BYTES);
            session = new Session();
            sessions.put(id, session);
            exchange.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE
                    + "=" + id + "; Path=/; HttpOnly; SameSite=Lax");
        }
        return session;
    }

    private static String cookie(HttpExchange exchange, String name) {
        List<String> headers = exchange.getRequestHeaders().get("Cookie");
        if (headers == null) {
            return null;
        }
        for (String header : headers) {
            for (String pair : header.split(";")) {
                String[] parts = pair.trim().split("=", 2);
                if (parts.length == 2 && parts[0].equals(name)) {
                    return parts[1];
                }
            }
        }
        return null;
    }

    /**
     * The visitor's IP address as this server sees it. Behind a load
     * balancer or CDN, use the visitor's address it passes on instead.
     */
    private static String address(HttpExchange exchange) {
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    private static String random(int length) {
        byte[] value = new byte[length];
        RANDOM.nextBytes(value);
        StringBuilder text = new StringBuilder();
        for (byte b : value) {
            text.append(String.format("%02x", b));
        }
        return text.toString();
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

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8");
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
