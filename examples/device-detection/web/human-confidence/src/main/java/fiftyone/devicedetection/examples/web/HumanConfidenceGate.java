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

// A Human Confidence gate in front of a retailer's product pages and price
// API, using the JDK's own HTTP server and org.json. Run it, then open
// http://localhost:5151/products/1
//
//   _51DEGREES_RESOURCE_KEY=... _51DEGREES_LICENSE_KEY=... \
//     java -cp json-20231013.jar HumanConfidenceGate.java
//
// Environment variables:
//   _51DEGREES_RESOURCE_KEY        goes in the holding page. With none, the
//                                  example says how to get one and ends
//   _51DEGREES_LICENSE_KEY         stays on the server, and redeems
//   _51DEGREES_CLOUD_ENDPOINT      the API base, ending /api/v4/
//   _51DEGREES_EXAMPLE_HTTP_PORTS  the port, 5151 unless set
//   _51DEGREES_GA4_MEASUREMENT_ID  your GA4 measurement ID, G-..., to send
//                                  Human Confidence to Google Analytics
//   _51DEGREES_GA4_API_SECRET      a Measurement Protocol API secret for
//                                  that stream, which stays on the server
//   _51DEGREES_GA4_ENDPOINT        GA4's collect address, unless set
package fiftyone.devicedetection.examples.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HumanConfidenceGate {

    static final String CLOUD = env("_51DEGREES_CLOUD_ENDPOINT",
            "https://cloud.51degrees.com/api/v4/").replaceAll("/+$", "") + "/";
    static final String LICENSE =
            env("_51DEGREES_LICENSE_KEY", ""); // stays on the server
    static final String RESOURCE =
            env("_51DEGREES_RESOURCE_KEY", ""); // goes in the page
    static final int PORT = Integer.parseInt(
            env("_51DEGREES_EXAMPLE_HTTP_PORTS", "5151").split(",")[0].trim());
    static final long KEEP_MS = 30L * 60 * 1000; // check again after 30 minutes
    static final int TIMEOUT_MS = 2000; // a slow cloud can't hold up the website longer
    static final int MAX_SEALED = 16384; // larger than any sealed value, never sent
    static final String GA4_ID = env("_51DEGREES_GA4_MEASUREMENT_ID", "");
    static final String GA4_SECRET =
            env("_51DEGREES_GA4_API_SECRET", ""); // server only
    // Google's validation server, /debug/mp/collect, answers with what is wrong
    // with an event and collects nothing.
    static final String GA4_ENDPOINT = env("_51DEGREES_GA4_ENDPOINT",
            "https://www.google-analytics.com/mp/collect");

    /**
     * Redeems a sealed value with the cloud, for the session's transaction.
     *
     * @param sealed the sealed value the page sent
     * @param transaction the session's transaction value, or null
     * @return High, Medium or Low. Medium when the cloud can't be reached or
     * doesn't answer in 2 seconds
     */
    static String redeem(String sealed, String transaction) {
        // An empty or oversized value is never sent, and counts as Medium. So is
        // a value from a session with no transaction, which can't be tied to it.
        if (sealed == null || sealed.isEmpty()
                || sealed.getBytes(StandardCharsets.UTF_8).length > MAX_SEALED
                || transaction == null) {
            return "Medium";
        }
        String text = null;
        try {
            HttpURLConnection connection = (HttpURLConnection)
                    URI.create(CLOUD + "hc/redeem").toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            // The License Key goes in a header, never the URL or the page.
            connection.setRequestProperty("X-51D-License-Key", LICENSE);
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            // The cloud redeems the value only for the transaction it was made for.
            String body = "sealedResult=" + URLEncoder.encode(sealed, "UTF-8")
                    + "&transaction=" + URLEncoder.encode(transaction, "UTF-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (connection.getResponseCode() / 100 == 2) {
                text = readAll(connection.getInputStream());
            }
        } catch (IOException e) {
            // The cloud couldn't be reached in time, so the value is Medium.
            return "Medium";
        }
        // An error status counts as Medium.
        if (text == null) {
            return "Medium";
        }
        try {
            JSONObject json = new JSONObject(text);
            String level = json.optString("humanConfidence");
            // Any status other than success counts as Medium.
            return "success".equals(json.opt("status"))
                    && level.matches("High|Medium|Low")
                    ? level
                    : "Medium";
        } catch (JSONException e) {
            // An answer that isn't JSON counts as Medium.
            return "Medium";
        }
    }

    /**
     * Sends the level to GA4 as the page's own event, fod, through the
     * Measurement Protocol, so it joins the visitor's visit. It sends only when
     * both GA4 settings are set and the page sent its GA4 client ID.
     *
     * @param answer High, Medium or Low
     * @param clientId the page's GA4 client ID, or null
     * @param sessionId the page's GA4 session ID, or null
     */
    static void sendToGa4(String answer, String clientId, String sessionId) {
        if (GA4_ID.isEmpty() || GA4_SECRET.isEmpty() || clientId == null
                || clientId.matches("[A-Za-z0-9_.-]{1,100}") == false) {
            return;
        }
        String params = "{\"derived_humanconfidence\":" + JSONObject.quote(answer);
        // The session ID joins the event to the visit the page's tag started.
        if (sessionId != null && sessionId.matches("[0-9]{1,15}")) {
            params += ",\"session_id\":" + Long.parseLong(sessionId);
        }
        String body = "{\"client_id\":" + JSONObject.quote(clientId)
                + ",\"events\":[{\"name\":\"fod\",\"params\":" + params + "}}]}";
        try {
            HttpURLConnection connection = (HttpURLConnection) URI.create(
                    GA4_ENDPOINT
                    + "?measurement_id=" + encode(GA4_ID)
                    + "&api_secret=" + encode(GA4_SECRET)).toURL().openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            InputStream in = status / 100 == 2
                    ? connection.getInputStream()
                    : connection.getErrorStream();
            // GA4 answers with no body. Its validation server answers with what is
            // wrong with the event, if anything.
            String text = in == null ? "" : readAll(in);
            if (status / 100 != 2 || text.isEmpty() == false) {
                System.out.println("GA4: " + status + " " + text);
            }
        } catch (IOException | IllegalArgumentException e) {
            // The error's text can hold the URL, and so the API secret, so only
            // its kind is logged.
            System.err.println("GA4: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The page an unchecked session gets. It loads the 51Degrees script with
     * the Resource Key and the session's transaction value, posts the sealed
     * value to /human-check, with the page's GA4 client ID and session ID when
     * GA4 is set up, and reloads.
     *
     * @param transaction the session's transaction value
     * @return the page
     */
    static String holdingPage(String transaction) {
        // Your Google tag, with no page view for this holding page.
        String tag = GA4_ID.isEmpty() ? "" :
                "<script async src=\"https://www.googletagmanager.com/gtag/js?id=" + encode(GA4_ID) + "\"></script>\n"
                + "<script>\n"
                + "window.dataLayer = window.dataLayer || [];\n"
                + "function gtag() { dataLayer.push(arguments); }\n"
                + "gtag('js', new Date());\n"
                + "gtag('config', " + JSONObject.quote(GA4_ID) + ", { send_page_view: false });\n"
                + "</script>\n";
        return "<!doctype html>\n"
                + "<html lang=\"en\"><head><meta charset=\"utf-8\"><title>One moment</title></head>\n"
                + "<body><p>One moment, please.</p>\n"
                + tag + "<script src=\"" + CLOUD + encode(RESOURCE) + ".js?transaction=" + encode(transaction) + "\"></script>\n"
                + "<script>\n"
                + "var GA4 = " + JSONObject.quote(GA4_ID) + ";\n"
                + "var sent = false;\n"
                + "function send(value) {\n"
                + "  if (sent) return;\n"
                + "  sent = true;\n"
                + "  var body = 'humanconfidence=' + encodeURIComponent(value || '');\n"
                + "  var posted = false;\n"
                + "  function post() {\n"
                + "    if (posted) return;\n"
                + "    posted = true;\n"
                + "    fetch('/human-check', {\n"
                + "      method: 'POST',\n"
                + "      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },\n"
                + "      body: body\n"
                + "    }).finally(function () { location.reload(); });\n"
                + "  }\n"
                + "  if (!GA4 || typeof gtag === 'undefined') return post();\n"
                + "  // The GA4 client ID and session ID go with the sealed value, so the\n"
                + "  // server's event joins this visit. A blocked tag never answers, so the\n"
                + "  // page posts without them after a second.\n"
                + "  var asked = 0;\n"
                + "  function got(name) {\n"
                + "    return function (id) {\n"
                + "      if (id) body += '&' + name + '=' + encodeURIComponent(id);\n"
                + "      if (++asked === 2) post();\n"
                + "    };\n"
                + "  }\n"
                + "  gtag('get', GA4, 'client_id', got('ga_client_id'));\n"
                + "  gtag('get', GA4, 'session_id', got('ga_session_id'));\n"
                + "  setTimeout(post, 1000);\n"
                + "}\n"
                + "// If the script hasn't completed after 10 seconds, carry on without it.\n"
                + "setTimeout(function () { send(''); }, 10000);\n"
                + "if (typeof fod !== 'undefined') {\n"
                + "  fod.complete(function (data) {\n"
                + "    send(data.derived && data.derived.humanconfidence);\n"
                + "  });\n"
                + "}\n"
                + "</script></body></html>";
    }

    /** What the server keeps for each session. */
    static final class Session {
        /** The transaction value the holding page was given, until it's used. */
        String transaction;
        /** The answer, once the session has been checked. */
        volatile Human human;
    }

    /** An answer, kept until a time, for the IP address it was given for. */
    static final class Human {
        final String answer;
        final long until;
        final String ip;

        Human(String answer, long until, String ip) {
            this.answer = answer;
            this.until = until;
            this.ip = ip;
        }
    }

    // Each session is kept on the server, under a random id in its cookie. At
    // most this many are kept, and the oldest goes first.
    static final int MAX_SESSIONS = 10000;
    static final Map<String, Session> SESSIONS = Collections.synchronizedMap(
            new LinkedHashMap<String, Session>() {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, Session> eldest) {
                    return size() > MAX_SESSIONS;
                }
            });
    static final Pattern SESSION_ID =
            Pattern.compile("(?:^|;\\s*)sid=([0-9a-f]{64})");
    static final SecureRandom RANDOM = new SecureRandom();

    /**
     * The request's session, or a new one with a cookie set on the response.
     *
     * @param exchange the request and its response
     * @return the session
     */
    static Session sessionOf(HttpExchange exchange) {
        String cookie = exchange.getRequestHeaders().getFirst("Cookie");
        Matcher id = SESSION_ID.matcher(cookie == null ? "" : cookie);
        Session known = id.find() ? SESSIONS.get(id.group(1)) : null;
        if (known != null) {
            return known;
        }
        String fresh = randomHex();
        Session session = new Session();
        SESSIONS.put(fresh, session);
        exchange.getResponseHeaders().add("Set-Cookie",
                "sid=" + fresh + "; Path=/; HttpOnly; SameSite=Lax");
        return session;
    }

    /**
     * 32 random bytes, as hex.
     *
     * @return the value
     */
    static String randomHex() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    /**
     * The visitor's IP address. Behind a load balancer or CDN, take it from the
     * header yours sets instead.
     *
     * @param exchange the request
     * @return the address
     */
    static String ipOf(HttpExchange exchange) {
        return exchange.getRemoteAddress().getAddress().getHostAddress();
    }

    /**
     * The session's answer, if it's still fresh and was given for this IP
     * address. Otherwise null, and the session counts as unchecked.
     *
     * @param session the session
     * @param exchange the request
     * @return the answer
     */
    static Human checked(Session session, HttpExchange exchange) {
        Human human = session.human;
        return human != null && human.until > System.currentTimeMillis()
                && human.ip.equals(ipOf(exchange))
                ? human
                : null;
    }

    /**
     * Sends an answer.
     *
     * @param exchange the request and its response
     * @param status the status code
     * @param body the body
     * @param headers more headers, as name and value pairs
     * @throws IOException when the visitor has gone
     */
    static void send(HttpExchange exchange, int status, String body,
            String... headers) throws IOException {
        exchange.getResponseHeaders().set("Content-Type",
                "text/html; charset=utf-8");
        for (int i = 0; i + 1 < headers.length; i += 2) {
            exchange.getResponseHeaders().set(headers[i], headers[i + 1]);
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        // An empty answer, such as a 204, has no body. The -1 says so
        // and ends the exchange, so its body is never opened.
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    /**
     * Reads a form body of up to 64 KB. Anything else reads as an empty form.
     *
     * @param exchange the request
     * @return the fields by name
     * @throws IOException when the visitor has gone
     */
    static Map<String, String> formOf(HttpExchange exchange) throws IOException {
        Map<String, String> form = new HashMap<>();
        byte[] buffer = new byte[65537];
        int length = 0;
        InputStream in = exchange.getRequestBody();
        for (int count; length < buffer.length
                && (count = in.read(buffer, length, buffer.length - length)) > 0; ) {
            length += count;
        }
        if (length == buffer.length) {
            return form;
        }
        try {
            for (String pair : new String(buffer, 0, length,
                    StandardCharsets.UTF_8).split("&")) {
                int equals = pair.indexOf('=');
                if (equals > 0) {
                    form.put(URLDecoder.decode(pair.substring(0, equals), "UTF-8"),
                            URLDecoder.decode(pair.substring(equals + 1), "UTF-8"));
                }
            }
        } catch (IllegalArgumentException e) {
            form.clear();
        }
        return form;
    }

    /**
     * The text of a stream, read to its end.
     *
     * @param in the stream
     * @return the text
     * @throws IOException when the stream can't be read
     */
    static String readAll(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) > 0; ) {
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Encodes a value for a URL.
     *
     * @param value the value
     * @return the encoded value
     */
    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * An environment variable, or a default when it's not set.
     *
     * @param name the variable's name
     * @param fallback the default
     * @return the value
     */
    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    // Printed when the server starts, with links to follow up.
    static final String FIND_OUT_MORE = String.join("\n",
            "Find out more:",
            "\tThe Pipeline API: https://github.com/51Degrees/51degrees-java/tree/main/pipeline",
            "\tThis gate, explained: https://51degrees.com/documentation/_services__cloud__human_confidence.html?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidencegate.java&utm_term=find-out-more-guide",
            "\tHuman Confidence quick start: https://51degrees.com/documentation/_human_confidence__quickstart.html?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidencegate.java&utm_term=find-out-more-quickstart",
            "\tContact us: https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidencegate.java&utm_term=find-out-more-contact");

    // Printed when there is no Resource Key.
    static final String NO_RESOURCE_KEY = String.join("\n",
            "This example needs a Resource Key, and none is set.",
            "Set the _51DEGREES_RESOURCE_KEY environment variable to a Resource Key, and run the example again.",
            "Create a Resource Key with the HumanConfidence property at https://51degrees.com/configure?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidencegate.java&utm_term=no-resource-key",
            "HumanConfidence needs a Pro or Bespoke Resource Key. Contact us about one at https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidencegate.java&utm_term=no-resource-key",
            "");

    /**
     * Answers one request.
     *
     * @param exchange the request and its response
     * @throws IOException when the visitor has gone
     */
    static void handle(HttpExchange exchange) throws IOException {
        Session session = sessionOf(exchange);
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();

        // The holding page posts the sealed value here.
        if (method.equals("POST") && path.equals("/human-check")) {
            Map<String, String> form = formOf(exchange);
            String sealed = form.getOrDefault("humanconfidence", "");
            // Take the transaction value out of the session, so it's used once.
            String transaction;
            synchronized (session) {
                transaction = session.transaction;
                session.transaction = null;
            }
            String answer = redeem(sealed, transaction);
            if (answer.equals("Low")) {
                System.out.println("Low: " + ipOf(exchange) + " "
                        + exchange.getRequestHeaders().getFirst("User-Agent"));
            }
            session.human = new Human(answer,
                    System.currentTimeMillis() + KEEP_MS, ipOf(exchange));
            sendToGa4(answer, form.get("ga_client_id"), form.get("ga_session_id"));
            send(exchange, 204, "");
            return;
        }

        // Pages for people. Unchecked sessions get the holding page first.
        if (method.equals("GET") && path.matches("/products/[^/]+")) {
            Human human = checked(session, exchange);
            if (human == null) {
                String transaction;
                synchronized (session) {
                    // A random value ties the sealed value the page gets to this session.
                    if (session.transaction == null) {
                        session.transaction = randomHex();
                    }
                    transaction = session.transaction;
                }
                send(exchange, 200, holdingPage(transaction),
                        "Cache-Control", "no-store");
                return;
            }
            if (human.answer.equals("High")) {
                send(exchange, 200, "Product page with prices");
                return;
            }
            send(exchange, 302, "", "Location",
                    human.answer.equals("Low") ? "/automated-access" : "/challenge");
            return;
        }

        // APIs answer only sessions the gate has let in.
        if (method.equals("GET") && path.matches("/api/prices/[^/]+")) {
            Human human = checked(session, exchange);
            if (human == null || human.answer.equals("High") == false) {
                send(exchange, 403, "");
                return;
            }
            send(exchange, 200, new JSONObject().put("price", 19.99).toString(),
                    "Content-Type", "application/json");
            return;
        }
        if (method.equals("GET") && path.equals("/challenge")) {
            send(exchange, 200, "Your CAPTCHA, sign-in, or notice goes here.");
            return;
        }
        if (method.equals("GET") && path.equals("/automated-access")) {
            send(exchange, 200, "This page is for people. To use our prices in "
                    + "software, ask us about a data license.");
            return;
        }
        send(exchange, 404, "Not found");
    }

    /**
     * Starts the server, which runs until the process is stopped. With no
     * Resource Key, it says how to get one and ends.
     *
     * @param args not used
     * @throws IOException when the port can't be used
     */
    public static void main(String[] args) throws IOException {
        if (RESOURCE.trim().isEmpty()) {
            System.out.println(NO_RESOURCE_KEY);
            System.out.println(FIND_OUT_MORE);
            return;
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), PORT), 0);
        server.createContext("/", HumanConfidenceGate::handle);
        // Each request on its own thread, so a slow cloud holds up only its own.
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("Open http://localhost:" + PORT + "/products/1");
        System.out.println(FIND_OUT_MORE);
    }
}
