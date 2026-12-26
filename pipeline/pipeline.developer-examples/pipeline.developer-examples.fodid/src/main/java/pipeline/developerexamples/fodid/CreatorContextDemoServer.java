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

package pipeline.developerexamples.fodid;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.swancommunity.owid.OwidException;
import fiftyone.pipeline.did.DidClient;
import fiftyone.pipeline.did.DidHttpException;
import fiftyone.pipeline.did.DidNotSupportedException;
import fiftyone.pipeline.did.FodId;
import fiftyone.pipeline.did.HumanConfidence;
import fiftyone.pipeline.did.Outcome;
import fiftyone.pipeline.did.RedeemResult;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 51Did creator context demo server. Serves a page that runs the 51Did
 * flow the way production does, and redeems the encrypted result server
 * side with {@link DidClient}, adding the licence key the browser never
 * sees.
 * <p>
 * Every 51Did the 51Degrees cloud issues carries a creator context, which
 * binds the identifier to the browser and connection it was created on.
 * The flow has three steps:
 * <ol>
 * <li><b>Create</b> a 51Did by loading the 51Degrees client script,
 * which runs the snippets the service asks for, sends what they
 * collected, and hands the page the answer with the identifier in it,
 * created for the browser's own connection. The service issues an
 * identifier only once those values are in, so a page asking for one by
 * itself is told the page has not finished and is given nothing.</li>
 * <li><b>Verify</b> it with {@code verify-full}, which returns both the
 * signature outcome and the creator context verdict only as an encrypted
 * {@code sealedResult} that the caller cannot read or forge. (A deployment
 * holding no context secret answers in the open instead.) The page sends
 * what the snippets collected with this call as well, because the
 * service compares this browser against the creator from those values
 * and gives no verdict without them.</li>
 * <li><b>Redeem</b> the encrypted result with {@code redeem}, presenting
 * the 51Did, the encrypted result and the account's licence key, and
 * receive the {@code status} of the redemption, the true creator context
 * verdict, when the verification happened ({@code verifiedAt}) and how
 * long ago that was ({@code secondsSinceVerified}).</li>
 * </ol>
 * The browser creates the 51Did and calls {@code verify-full}, so the
 * cloud observes the browser's live connection, then the page hands the
 * encrypted result to this server, which redeems it with the licence key.
 * This server makes a random transaction value for each session, keeps
 * it, and puts it in the page, which sends it in the client script request
 * and in {@code verify-full}. The cloud binds the sealed result to it. The
 * server redeems with its own value, and never with one the page sends.
 * The value stays the same for the whole session, as the 51Degrees client
 * script keeps what it learned for the browser's session too. Once the
 * 51Did has validated, the page offers a link
 * carrying the same identifier. Opened in a different browser, the
 * signature still verifies but the creator context does not validate,
 * which is a copied or stolen identifier caught at presentation with
 * nothing stored server side.
 * <p>
 * <b>What a run costs.</b> Every call made to the cloud is one use against
 * the subscription behind the resource key. A browser check of a 51Did
 * makes two, verify-full from the page and redeem from this server, so
 * each browser-based context check is two uses. The offline signature
 * check this server also makes costs little, because the client holds the
 * cloud's public keys and fetches them only on first use, once a day, and
 * when the keys it holds run out or a signature fails.
 * <p>
 * The web server is the one that ships with the JDK. The page and the
 * stylesheet are read from the classpath, under
 * {@code fodid/creator-context/} in this module's resources. Environment
 * variables:
 * <ul>
 * <li>{@code _51DEGREES_RESOURCE_KEY}, required. The resource key of the
 * page, public by nature.</li>
 * <li>{@code _51DEGREES_LICENSE_KEY}, optional. A licence key of the same
 * account, server side only.</li>
 * <li>{@code _51DEGREES_CLOUD_ENDPOINT}, optional. The cloud API base including
 * the {@code /api/v4/} segment, defaulting to
 * {@code https://cloud.51degrees.com/api/v4/}. This is the same variable
 * the cloud request engine of this package honours.</li>
 * <li>{@code _51DEGREES_EXAMPLE_HTTP_PORTS}, optional, defaulting to
 * {@code 5151}. If it lists several ports, separated by commas, the server
 * listens on the first.</li>
 * </ul>
 * Then open {@code http://localhost:5151/}.
 */
public class CreatorContextDemoServer {
    /** Create a new instance. */
    public CreatorContextDemoServer() {
    }

    /** Where the page and stylesheet live on the classpath. */
    static final String RESOURCES = "/fodid/creator-context/";

    /**
     * The port the server listens on when the
     * _51DEGREES_EXAMPLE_HTTP_PORTS environment variable
     * does not choose another.
     */
    public static final int DEFAULT_PORT = 5151;

    /** The environment variable that names the port to listen on. */
    static final String HTTP_PORTS_ENV_VAR = "_51DEGREES_EXAMPLE_HTTP_PORTS";

    static final String RESOURCE = env("_51DEGREES_RESOURCE_KEY");
    static final String LICENCE = env("_51DEGREES_LICENSE_KEY");

    /** The cookie that names the session the transaction value is kept in. */
    static final String SESSION_COOKIE = "fodid_session";

    /** The most sessions kept at once. The oldest goes first. */
    static final int MAX_SESSIONS = 10000;

    /**
     * The transaction value of each session, keyed by session id. Kept on the server, so the value used to redeem
     * is always one this server made. This map stands in for a real site's
     * own session store, which would also expire its sessions.
     */
    static final Map<String, String> SESSIONS = Collections.synchronizedMap(
        new LinkedHashMap<String, String>() {
            @Override
            protected boolean removeEldestEntry(
                    Map.Entry<String, String> eldest) {
                return size() > MAX_SESSIONS;
            }
        });

    /**
     * The one client, built at start-up and shared by every request,
     * because it holds the cloud's public keys.
     */
    static DidClient client;

    /**
     * Start the demo server, or say how to set a resource key when none is set.
     *
     * @param args not used
     * @throws Exception if the server fails
     */
    public static void main(String[] args) throws Exception {
        if (RESOURCE == null) {
            System.out.println("This demo calls the 51Degrees cloud " +
                "service, which needs a resource key, and none is set.");
            System.out.println("Set the _51DEGREES_RESOURCE_KEY environment " +
                "variable to the resource key of the page, and run the demo " +
                "again.");
            System.out.println("Create a resource key at " +
                "https://51degrees.com/configure?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=pipeline.developer-examples.fodid-creatorcontextdemoserver.java&utm_term=no-resource-key");
            Main.writeFindOutMore(System.out);
            return;
        }
        if (LICENCE == null) {
            // Only an account that holds licence keys needs one to
            // redeem, because the licence key is what keeps redemption to
            // the acting party's own servers. An account holding none has
            // nothing to check against, so the demo runs without it.
            // Saying so here means an account that DOES hold licence
            // keys, run without one, is diagnosed at start-up rather than
            // by an unreadable verdict three steps later that looks like
            // a cryptographic failure.
            System.out.println("No _51DEGREES_LICENSE_KEY set. Redemption "
                + "will work where the account holds no licence keys, and "
                + "will report the context unreadable where it holds "
                + "some.");
        }
        // The client reads _51DEGREES_CLOUD_ENDPOINT itself when no endpoint is
        // given, and falls back to the public cloud. A host other than
        // cloud.51degrees.com would be used to (a) use an on premise web
        // server, or (b) use a privately hosted version of the 51Degrees
        // cloud for performance reasons, which is the private hosting
        // option of the cloud service. Both run the same service, so the
        // example works unchanged.
        client = new DidClient(RESOURCE, LICENCE);
        // Read once here only to fail fast when either resource is
        // missing from the classpath. The stylesheet is the design system
        // build, vendored beside the page exactly as the other 51Degrees
        // web examples vendor it.
        resource("page.html");
        resource("examples-main.min.css");
        int port = port(env(HTTP_PORTS_ENV_VAR));
        HttpServer server = HttpServer.create(
            new InetSocketAddress(port), 0);
        server.createContext("/", CreatorContextDemoServer::servePage);
        server.createContext("/examples-main.min.css", exchange -> {
            byte[] css = resource("examples-main.min.css");
            exchange.getResponseHeaders().set("Content-Type", "text/css");
            exchange.sendResponseHeaders(200, css.length);
            exchange.getResponseBody().write(css);
            exchange.close();
        });
        server.createContext("/redeem", CreatorContextDemoServer::redeem);
        server.start();
        System.out.println("51Did demo on http://localhost:" + port + "/");
    }

    static void servePage(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestURI().getPath().equals("/")) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        // The session's transaction value, made here and kept here.
        String[] session = session(
            cookie(exchange.getRequestHeaders().getFirst("Cookie")));
        String page = new String(
            resource("page.html"), StandardCharsets.UTF_8);
        byte[] body = page
            .replace("__RESOURCE__", RESOURCE)
            .replace("__TRANSACTION__", session[1])
            .replace("__API__", client.getEndpoint())
            .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set(
            "Content-Type", "text/html; charset=utf-8");
        // The page carries this session's transaction value, so no cache
        // may give it to another visitor.
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Set-Cookie", SESSION_COOKIE + "="
            + session[0] + "; Path=/; HttpOnly; SameSite=Strict");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    static void redeem(HttpExchange exchange) {
        Map<String, String> query = parse(
            exchange.getRequestURI().getRawQuery());
        // The session's own value. The page sends none.
        String transaction = transaction(
            cookie(exchange.getRequestHeaders().getFirst("Cookie")));
        if (transaction == null) {
            // Nothing this server made to redeem with, so the cloud is
            // not asked, and the visitor counts as Medium.
            act(HumanConfidence.MEDIUM);
            write(exchange, Answer.json(400, errors("This session has no "
                + "transaction value to redeem with. Load the page again.")));
            return;
        }
        // The route hands the exchange to the client's future and returns,
        // so the web server's own thread is free while the cloud is asked.
        redeem(
            client,
            decode(valueOr(query, "51did")),
            decode(named(query, "sealedResult", "result")),
            transaction)
            .thenAccept(answer -> write(exchange, answer));
    }

    /**
     * The session named by the cookie, where this server still holds it, or
     * a new session with a new random transaction value.
     * @param id the session id from the cookie, or null
     * @return the session id and its transaction value
     */
    static String[] session(String id) {
        if (id != null) {
            String transaction = SESSIONS.get(id);
            if (transaction != null) {
                return new String[] {id, transaction};
            }
        }
        SecureRandom random = new SecureRandom();
        byte[] idBytes = new byte[16];
        byte[] transactionBytes = new byte[32];
        random.nextBytes(idBytes);
        random.nextBytes(transactionBytes);
        String[] session = {hex(idBytes), hex(transactionBytes)};
        SESSIONS.put(session[0], session[1]);
        return session;
    }

    /**
     * The session's transaction value, which stays the same for the whole
     * session.
     * @param id the session id from the cookie, or null
     * @return the value, or null where this server holds no such session
     */
    static String transaction(String id) {
        return id == null ? null : SESSIONS.get(id);
    }

    /** The session id in a Cookie header, or null where there is none. */
    static String cookie(String header) {
        if (header == null) {
            return null;
        }
        for (String pair : header.split(";")) {
            String text = pair.trim();
            if (text.startsWith(SESSION_COOKIE + "=")) {
                return text.substring(SESSION_COOKIE.length() + 1);
            }
        }
        return null;
    }

    /**
     * The value under the current name wherever the request holds that
     * name, even empty. The obsolete name is read only where the current
     * name is not there at all, so a page that sends only {@code result}
     * and {@code challenge} still redeems.
     */
    static String named(
            Map<String, String> query, String current, String obsolete) {
        return query.containsKey(current)
            ? valueOr(query, current)
            : valueOr(query, obsolete);
    }

    /** Writes one answer to the page and closes the exchange. */
    static void write(HttpExchange exchange, Answer answer) {
        try {
            exchange.getResponseHeaders().set("Content-Type", answer.type);
            exchange.sendResponseHeaders(answer.status, answer.body.length);
            exchange.getResponseBody().write(answer.body);
        } catch (IOException gone) {
            // The browser went away between asking and being answered,
            // which is nothing this demo can do anything about.
            System.err.println("The page could not be answered: "
                + gone.getMessage());
        } finally {
            exchange.close();
        }
    }

    /**
     * The server-side step, and the lines a developer copies into their
     * own server. The 51Did arrives from the page in the URL-safe base64
     * alphabet, which {@link FodId#fromBase64(String)} accepts. The
     * signature is checked offline first, against the cloud's published
     * key for the identifier's date, then the encrypted result is redeemed
     * with the licence key, which is added by the client here and only
     * here, so the browser never sees it.
     * <p>
     * Both client calls answer through a {@link CompletableFuture}, so the
     * calling thread is released at once and the answer is built when the
     * cloud has replied. A failure the client reports arrives at
     * {@link #failed(Throwable)} as the cause of a
     * {@link CompletionException} and is mapped to a status there.
     * <p>
     * The page is answered in the cloud's own shape ({@code status},
     * {@code signature}, {@code context}, {@code factors} when present,
     * {@code verifiedAt}, {@code secondsSinceVerified}) with one field
     * added, {@code serverSignature}, being this server's own offline
     * check. The page ignores fields it does not know. The Human Confidence
     * Value the redemption returns is for this server to act on, so it is
     * never sent to the page. See {@link #humanConfidence(RedeemResult)}.
     */
    static CompletableFuture<Answer> redeem(
            DidClient client, String did, String sealedResult,
            String transaction) {
        FodId fodId;
        try {
            fodId = FodId.fromBase64(did);
        } catch (OwidException notA51Did) {
            act(HumanConfidence.MEDIUM);
            return CompletableFuture.completedFuture(Answer.json(400, errors(
                "'" + did + "' is not a valid Base64-encoded 51Did.")));
        } catch (IllegalArgumentException notA51Did) {
            act(HumanConfidence.MEDIUM);
            return CompletableFuture.completedFuture(Answer.json(400, errors(
                "'" + did + "' is not a valid Base64-encoded 51Did.")));
        }
        return client.verifySignature(fodId)
            .thenCompose(genuine -> client
                .redeem(fodId, sealedResult, transaction)
                .thenApply(redeemed -> {
                    act(humanConfidence(redeemed));
                    return toAnswer(redeemed, genuine);
                }))
            .exceptionally(failure -> {
                // No redemption to read, so the visitor counts as Medium.
                act(HumanConfidence.MEDIUM);
                return failed(failure);
            });
    }

    /**
     * This server acts on Human Confidence here, before the page is
     * answered. The demo writes it to the server's own console. Your server
     * would decide what the visitor gets.
     */
    static void act(HumanConfidence value) {
        System.out.println("Human Confidence for this redemption: "
            + value.getValue());
    }

    /**
     * The Human Confidence this server acts on. A status other than
     * {@code success}, or a success with no High, Medium or Low, counts as
     * Medium.
     */
    static HumanConfidence humanConfidence(RedeemResult redeemed) {
        HumanConfidence value = redeemed.getHumanConfidence();
        if (redeemed.getOutcome() == Outcome.SUCCESS
                && value != null && value != HumanConfidence.ABSENT) {
            return value;
        }
        return HumanConfidence.MEDIUM;
    }

    /** The cloud's answer and this server's own check, as one answer. */
    static Answer toAnswer(RedeemResult redeemed, boolean genuine) {
        return Answer.json(redeemed.getStatusCode(),
            toJson(redeemed, genuine ? "verified" : "invalid"));
    }

    /**
     * What the page is told when the client reports a failure. The failure
     * arrives wrapped, so the cause is the part that carries the meaning.
     */
    static Answer failed(Throwable reported) {
        Throwable failure = reported instanceof CompletionException
            && reported.getCause() != null
            ? reported.getCause()
            : reported;
        if (failure instanceof DidNotSupportedException) {
            // The host does not offer the creator context. The same status
            // and a text body, which the page reports as not supported by
            // this host.
            return Answer.text(404,
                ((DidNotSupportedException) failure).getBody());
        }
        if (failure instanceof IllegalArgumentException) {
            return Answer.json(400, errors(failure.getMessage()));
        }
        if (failure instanceof DidHttpException) {
            // Relayed as received, so the page sees what the cloud said.
            DidHttpException other = (DidHttpException) failure;
            return Answer.text(other.getStatusCode(), other.getBody());
        }
        if (failure instanceof IOException) {
            return Answer.json(502, new JSONObject()
                .put("error", String.valueOf(failure.getMessage())));
        }
        // Nothing the client is documented to report, so the page is told
        // as much rather than being left waiting for an answer.
        return Answer.json(500, new JSONObject()
            .put("error", String.valueOf(failure)));
    }

    /**
     * The cloud's own shape, plus {@code serverSignature}, without the
     * Human Confidence Value or the reason it is missing.
     */
    static JSONObject toJson(RedeemResult redeemed, String serverSignature) {
        JSONObject json = new JSONObject();
        json.put("status", redeemed.getOutcome().getValue());
        if (redeemed.getSignature() != RedeemResult.Signature.UNKNOWN) {
            json.put("signature",
                redeemed.getSignature() == RedeemResult.Signature.VERIFIED
                    ? "verified" : "invalid");
        }
        json.put("context", redeemed.getContextValue());
        if (redeemed.hasFactors()) {
            JSONObject factors = new JSONObject();
            for (Map.Entry<String, RedeemResult.Factor> factor
                    : redeemed.getFactors().entrySet()) {
                // Each outcome keeps the cloud's own word, because
                // misconfigured and notrecorded are not mismatches and
                // must never be shown as one.
                factors.put(factor.getKey(), factor.getValue().getValue());
            }
            json.put("factors", factors);
        }
        // The Human Confidence Value, redeemed.getHumanConfidence(), and
        // the reason it is missing are left out on purpose. They are for
        // this server to act on, and the browser must never see them.
        if (redeemed.getVerifiedAt() != null) {
            json.put("verifiedAt", DateTimeFormatter.ISO_INSTANT
                .format(redeemed.getVerifiedAt()));
        }
        if (redeemed.getSecondsSinceVerified() != null) {
            json.put("secondsSinceVerified",
                redeemed.getSecondsSinceVerified().intValue());
        }
        json.put("serverSignature", serverSignature);
        return json;
    }

    static JSONObject errors(String message) {
        return new JSONObject().put("errors", new JSONArray().put(message));
    }

    /** What the route answers the page with. */
    static final class Answer {

        final int status;
        final String type;
        final byte[] body;

        private Answer(int status, String type, byte[] body) {
            this.status = status;
            this.type = type;
            this.body = body;
        }

        static Answer json(int status, JSONObject body) {
            return new Answer(status, "application/json",
                body.toString().getBytes(StandardCharsets.UTF_8));
        }

        static Answer text(int status, String body) {
            return new Answer(status, "text/plain; charset=utf-8",
                body.getBytes(StandardCharsets.UTF_8));
        }

        String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    /**
     * A page or stylesheet from the classpath. Read per request rather
     * than once at start-up, so a demo left running while its page is
     * rebuilt serves the new copy rather than the version it started
     * with, which would look exactly like an edit that did not work.
     * The cost is one small read per request, which is nothing at demo
     * scale.
     */
    static byte[] resource(String name) throws IOException {
        InputStream stream = CreatorContextDemoServer.class
            .getResourceAsStream(RESOURCES + name);
        if (stream == null) {
            throw new IOException("Resource " + RESOURCES + name
                + " is missing from the classpath.");
        }
        return readAll(stream);
    }

    /** Reads a stream to its end and closes it. Null reads as empty. */
    static byte[] readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return new byte[0];
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            stream.close();
        }
    }

    /** Splits a raw query string, keeping values percent-encoded. */
    static Map<String, String> parse(String rawQuery) {
        Map<String, String> query = new HashMap<>();
        if (rawQuery == null) {
            return query;
        }
        for (String pair : rawQuery.split("&")) {
            int at = pair.indexOf('=');
            if (at > 0) {
                query.put(pair.substring(0, at), pair.substring(at + 1));
            }
        }
        return query;
    }

    static String valueOr(Map<String, String> query, String name) {
        String value = query.get(name);
        return value == null ? "" : value;
    }

    /** Lower case hex of the bytes, two characters each. */
    static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            builder.append(String.format("%02x", b & 0xFF));
        }
        return builder.toString();
    }

    static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            // UTF-8 is part of every Java runtime. The checked exception
            // is a formality of the Java 8 signature.
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * The value of the named environment variable when it is set to a
     * non-blank value, or null when it is not.
     */
    static String env(String name) {
        String value = System.getenv(name);
        return value != null && value.trim().isEmpty() == false
            ? value : null;
    }

    /**
     * Reads the port to listen on.
     * @param value the value of {@link #HTTP_PORTS_ENV_VAR}, or null
     * @return the first port the value lists, or {@link #DEFAULT_PORT}
     */
    static int port(String value) {
        String first = value == null ? "" : value.split(",", -1)[0].trim();
        return first.isEmpty() ? DEFAULT_PORT : Integer.parseInt(first);
    }
}
