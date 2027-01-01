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

// A Human Confidence gate for a host whose TLS terminator or load balancer
// reports the visitor's JA4 and HTTP/2 settings, using the JDK's own HTTP
// server and org.json. There is no holding page. The server sends what it
// measures to the cloud, and Human Confidence comes straight back. Run it,
// then open http://localhost:5151/products/1
//
//   _51DEGREES_LICENSE_KEY=... _51DEGREES_JA4_HEADER=x-ja4 \
//     _51DEGREES_H2_HEADER=x-h2 \
//     java -cp json-20231013.jar HumanConfidenceJa4Gate.java
//
// Environment variables:
//   _51DEGREES_LICENSE_KEY         stays on the server
//   _51DEGREES_JA4_HEADER          the request header holding the JA4
//   _51DEGREES_H2_HEADER           the request header holding the HTTP/2
//                                  settings
//   _51DEGREES_CLOUD_ENDPOINT      the API base, ending /api/v4/
//   _51DEGREES_EXAMPLE_HTTP_PORTS  the port, 5151 unless set
package fiftyone.devicedetection.examples.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class HumanConfidenceJa4Gate {

    static final String CLOUD = env("_51DEGREES_CLOUD_ENDPOINT",
            "https://cloud.51degrees.com/api/v4/").replaceAll("/+$", "") + "/";
    static final String LICENSE =
            env("_51DEGREES_LICENSE_KEY", ""); // stays on the server
    // The request headers your TLS terminator or load balancer puts the
    // visitor's JA4 and HTTP/2 settings in. Without them the answer has no
    // value.
    static final String JA4_HEADER = env("_51DEGREES_JA4_HEADER", "");
    static final String H2_HEADER = env("_51DEGREES_H2_HEADER", "");
    static final int PORT = Integer.parseInt(
            env("_51DEGREES_EXAMPLE_HTTP_PORTS", "5151").split(",")[0].trim());
    static final String VALUES =
            "derived.humanconfidence,derived.humanconfidencesource";
    static final long KEEP_MS = 30L * 60 * 1000; // ask the cloud again after 30 minutes
    static final int TIMEOUT_MS = 2000; // a slow cloud can't hold up the website longer
    static final int MAX_BODY = 16384; // larger than any browser sends, never forwarded
    // Headers on the cloud's list that a visitor can set to anything. They are
    // never sent. protocol describes the connection, which only the server
    // knows. Send the signature headers only if your server verifies Web Bot
    // Auth. The last three are for your own server.
    static final List<String> DROPPED = Arrays.asList("protocol",
            "request-method", "id.usage", "id.email", "id.salt", "signature",
            "signature-input", "signature-agent", "cookie", "authorization",
            "proxy-authorization");

    /**
     * Calls the cloud, with a GET, or a POST of the form body when there is
     * one.
     *
     * @param path the path after the API base
     * @param body the form body, or null
     * @return the JSON answer, or null for an error status or an answer that
     * isn't JSON
     * @throws IOException only when the cloud can't be reached or doesn't
     * answer in 2 seconds
     */
    static Object cloud(String path, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                URI.create(CLOUD + path).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        if (body != null) {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        if (connection.getResponseCode() / 100 != 2) {
            connection.disconnect();
            return null;
        }
        String text = readAll(connection.getInputStream());
        try {
            return new JSONTokener(text).nextValue();
        } catch (JSONException e) {
            return null;
        }
    }

    // The request headers the cloud uses, read on the first check and kept.
    static volatile Set<String> headerNames;

    /**
     * The names of the request headers the cloud uses. Only these are sent.
     *
     * @return the names, or null when the cloud gave no list
     * @throws IOException when the cloud can't be reached in time
     */
    static Set<String> cloudHeaders() throws IOException {
        if (headerNames == null) {
            Object keys = cloud("evidencekeys", null);
            if (keys instanceof JSONArray == false) {
                return null;
            }
            Set<String> names = new HashSet<>();
            for (Object key : (JSONArray) keys) {
                if (key instanceof String && ((String) key).startsWith("header.")) {
                    names.add(((String) key).substring(7).toLowerCase(Locale.ROOT));
                }
            }
            headerNames = names;
        }
        return headerNames;
    }

    /** What the server saw of the visitor. */
    static final class Visitor {
        final String ip;
        final String ja4;
        final String h2;

        Visitor(String ip, String ja4, String h2) {
            this.ip = ip;
            this.ja4 = ja4;
            this.h2 = h2;
        }
    }

    /**
     * The visitor's IP address, JA4 and HTTP/2 settings, as your server sees
     * them. Behind a load balancer or CDN, take the address from the header
     * yours sets instead.
     *
     * @param exchange the request
     * @return what was seen
     */
    static Visitor visitor(HttpExchange exchange) {
        return new Visitor(
                exchange.getRemoteAddress().getAddress().getHostAddress(),
                header(exchange, JA4_HEADER),
                header(exchange, H2_HEADER));
    }

    /**
     * A request header's value.
     *
     * @param exchange the request
     * @param name the header's name, or empty for none
     * @return the value, or null when there is none
     */
    static String header(HttpExchange exchange, String name) {
        String value = name.isEmpty() ? null
                : exchange.getRequestHeaders().getFirst(name);
        return value == null || value.isEmpty() ? null : value;
    }

    /**
     * Asks the cloud for the visitor's Human Confidence.
     *
     * @param exchange the request
     * @return the answer to keep in the session. Medium when the cloud can't
     * be reached or doesn't answer in time
     */
    static Human humanCheck(HttpExchange exchange) {
        Visitor visitor = visitor(exchange);
        String answer = "Medium"; // for an error status or an answer that isn't JSON
        try {
            Set<String> headers = cloudHeaders();
            if (headers != null) {
                Map<String, String> evidence = new LinkedHashMap<>();
                for (Map.Entry<String, List<String>> header
                        : exchange.getRequestHeaders().entrySet()) {
                    String name = header.getKey().toLowerCase(Locale.ROOT);
                    if (headers.contains(name)) {
                        evidence.put(name, String.join(", ", header.getValue()));
                    }
                }
                evidence.keySet().removeAll(DROPPED);
                // The Referer goes without its query string.
                evidence.computeIfPresent("referer",
                        (name, value) -> value.split("\\?", 2)[0]);
                // Only your TLS terminator's values count, never ones the visitor
                // sends.
                evidence.remove("ja4");
                evidence.remove("h2");
                if (visitor.ja4 != null) {
                    evidence.put("ja4", visitor.ja4);
                }
                if (visitor.h2 != null) {
                    evidence.put("h2", visitor.h2);
                }
                // The License Key goes in the body, never the URL.
                evidence.put("license", LICENSE);
                evidence.put("values", VALUES);
                // Set last, so no header can replace it.
                evidence.remove("client-ip");
                evidence.put("client-ip", visitor.ip);
                StringBuilder body = new StringBuilder();
                for (Map.Entry<String, String> pair : evidence.entrySet()) {
                    body.append(body.length() == 0 ? "" : "&")
                            .append(encode(pair.getKey())).append('=')
                            .append(encode(pair.getValue()));
                }
                // Larger than any browser sends. Never forwarded, treated as
                // Medium.
                Object json = body.length() <= MAX_BODY
                        ? cloud("json", body.toString())
                        : null;
                JSONObject derived = json instanceof JSONObject
                        ? ((JSONObject) json).optJSONObject("derived")
                        : null;
                answer = derived != null
                        && derived.opt("humanconfidence") instanceof String
                        ? derived.getString("humanconfidence")
                        : "Medium";
            }
        } catch (IOException e) {
            // The cloud couldn't be reached in time, so the value is Medium.
            System.err.println("51Degrees: " + e.getMessage());
            answer = "Medium";
        }
        if (answer.equals("Low")) {
            System.out.println("Low: " + visitor.ip + " "
                    + exchange.getRequestHeaders().getFirst("User-Agent"));
        }
        return new Human(answer, System.currentTimeMillis() + KEEP_MS, visitor);
    }

    /** What the server keeps for each session. */
    static final class Session {
        /** The answer, once the session has been checked. */
        volatile Human human;
    }

    /**
     * An answer, kept until a time, for the IP address, JA4 and HTTP/2
     * settings it was given for.
     */
    static final class Human {
        final String answer;
        final long until;
        final Visitor visitor;

        Human(String answer, long until, Visitor visitor) {
            this.answer = answer;
            this.until = until;
            this.visitor = visitor;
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
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        StringBuilder fresh = new StringBuilder();
        for (byte b : bytes) {
            fresh.append(String.format("%02x", b));
        }
        Session session = new Session();
        SESSIONS.put(fresh.toString(), session);
        exchange.getResponseHeaders().add("Set-Cookie",
                "sid=" + fresh + "; Path=/; HttpOnly; SameSite=Lax");
        return session;
    }

    /**
     * The session's answer, if it's still fresh and was given for this IP
     * address, JA4 and HTTP/2 settings. Otherwise null, and the session counts
     * as unchecked.
     *
     * @param session the session
     * @param exchange the request
     * @return the answer
     */
    static Human checked(Session session, HttpExchange exchange) {
        Human human = session.human;
        Visitor visitor = visitor(exchange);
        return human != null && human.until > System.currentTimeMillis()
                && human.visitor.ip.equals(visitor.ip)
                && Objects.equals(human.visitor.ja4, visitor.ja4)
                && Objects.equals(human.visitor.h2, visitor.h2)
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
        // An empty answer has no body. The -1 says so
        // and ends the exchange, so its body is never opened.
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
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
     * Encodes a value for a form body.
     *
     * @param value the value
     * @return the encoded value
     */
    static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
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
            "\tThis gate, explained: https://51degrees.com/documentation/_services__cloud__human_confidence.html?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidenceja4gate.java&utm_term=find-out-more-guide",
            "\tHuman Confidence quick start: https://51degrees.com/documentation/_human_confidence__quickstart.html?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidenceja4gate.java&utm_term=find-out-more-quickstart",
            "\tContact us: https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=web-human-confidence-src-main-java-fiftyone-devicedetection-examples-web-humanconfidenceja4gate.java&utm_term=find-out-more-contact");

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

        // Pages for people. Unchecked sessions are checked first.
        if (method.equals("GET") && path.matches("/products/[^/]+")) {
            Human human = checked(session, exchange);
            if (human == null) {
                human = humanCheck(exchange);
                session.human = human;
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
     * Starts the server, which runs until the process is stopped.
     *
     * @param args not used
     * @throws IOException when the port can't be used
     */
    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), PORT), 0);
        server.createContext("/", HumanConfidenceJa4Gate::handle);
        // Each request on its own thread, so a slow cloud holds up only its own.
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("Open http://localhost:" + PORT + "/products/1");
        System.out.println(FIND_OUT_MORE);
    }
}
