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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.engines.services.HttpClient;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.cert.Certificate;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for the network, serving key directories from the test. Each
 * address answers with what the test set for it, and every other address
 * answers 404. A held client answers nothing until it is released, as a
 * directory that is too slow would. It also stands in for host name
 * lookups, giving every name the public address 8.8.8.8 unless the test
 * gives the name other addresses.
 */
final class FakeHttpClient implements HttpClient {

    /** One canned response. */
    static final class Answer {
        final int status;
        final String contentType;
        final byte[] body;
        final Map<String, List<String>> headers = new LinkedHashMap<>();
        /** Where a client that followed a redirect ended up, or null. */
        String finalUrl;
        /** How long the server takes to answer, in milliseconds. */
        long delayMillis;
        /** What the server waits for before it answers. */
        CountDownLatch until = new CountDownLatch(0);

        Answer(int status, String contentType, String body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body == null ?
                new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        }

        Answer header(String name, String value) {
            headers.put(name, Collections.singletonList(value));
            return this;
        }

        Answer delayedBy(long millis) {
            delayMillis = millis;
            return this;
        }

        Answer after(CountDownLatch latch) {
            until = latch;
            return this;
        }

        Answer redirectedTo(String url) {
            finalUrl = url;
            return this;
        }
    }

    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final Map<String, AtomicInteger> requestsTo =
        new ConcurrentHashMap<>();
    private volatile CountDownLatch held = new CountDownLatch(0);
    private final CountDownLatch stuck = new CountDownLatch(1);
    /** The addresses held by stick, and whether it is their body. */
    private final Map<String, Boolean> stuckUrls = new ConcurrentHashMap<>();
    private final AtomicInteger stuckRequests = new AtomicInteger();
    private volatile String failingUrl;
    private volatile Failure failure;
    private final Map<String, InetAddress[]> names = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> lookups =
        new ConcurrentHashMap<>();
    private final Map<String, SSLSocketFactory> factories =
        new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> disconnects =
        new ConcurrentHashMap<>();

    /**
     * Give a host name the addresses written.
     * @param host the host name
     * @param addresses the addresses, each written as an IP address
     */
    FakeHttpClient resolveTo(String host, String... addresses) {
        InetAddress[] found = new InetAddress[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
            try {
                found[i] = InetAddress.getByName(addresses[i]);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(addresses[i], e);
            }
        }
        names.put(host, found);
        return this;
    }

    /**
     * Look a host name up, as the element's resolver does.
     * @param host the host name
     * @return the addresses the test gave it, or 8.8.8.8
     */
    InetAddress[] resolve(String host) throws UnknownHostException {
        lookups.computeIfAbsent(host, k -> new AtomicInteger())
            .incrementAndGet();
        InetAddress[] found = names.get(host);
        return found == null ?
            new InetAddress[]{InetAddress.getByName("8.8.8.8")} :
            found.clone();
    }

    /** @return the number of times the host name was looked up */
    int getLookupCount(String host) {
        AtomicInteger count = lookups.get(host);
        return count == null ? 0 : count.get();
    }

    /**
     * @return the socket factory the element set on the last connection to
     * the address, or null
     */
    SSLSocketFactory getSocketFactory(String url) {
        return factories.get(url);
    }

    /**
     * Serve a key directory holding the given public keys.
     * @param url the address
     * @param keysJson the keys, each a JSON object
     */
    FakeHttpClient addDirectory(String url, String... keysJson) {
        StringBuilder body = new StringBuilder("{\"keys\":[");
        for (int i = 0; i < keysJson.length; i++) {
            if (i > 0) {
                body.append(',');
            }
            body.append(keysJson[i]);
        }
        body.append("]}");
        return add(url, new Answer(
            200,
            "application/http-message-signatures-directory+json",
            body.toString()));
    }

    /** Answer the address with a status and no body. */
    FakeHttpClient addStatus(String url, int status) {
        return add(url, new Answer(status, "text/plain", ""));
    }

    FakeHttpClient add(String url, Answer answer) {
        answers.put(url, answer);
        return this;
    }

    /** Hold every response until {@link #release()}. */
    void hold() {
        held = new CountDownLatch(1);
    }

    void release() {
        held.countDown();
        stuck.countDown();
    }

    /**
     * Hold the response of an address, or its body, until
     * {@link #release()}, whether or not the connection is closed or the
     * thread interrupted, as a client that ignores its time limit does.
     */
    void stick(String url, boolean body) {
        stuckUrls.put(url, body);
    }

    /** A way in which a client an application supplied can fail. */
    enum Failure { NO_CONNECTION, CONNECT_THROWS, RESPONSE_THROWS, NO_BODY }

    /** Fail every request to one address. */
    void fail(String url, Failure how) {
        failingUrl = url;
        failure = how;
    }

    private boolean fails(URL url, Failure how) {
        return how == failure && url.toString().equals(failingUrl);
    }

    private void waitWhileStuck(String url, boolean body) {
        boolean isStuck = Boolean.valueOf(body).equals(stuckUrls.get(url));
        if (isStuck) {
            stuckRequests.incrementAndGet();
        }
        while (isStuck) {
            try {
                stuck.await();
                return;
            } catch (InterruptedException e) {
                // The client pays no heed to it.
            }
        }
    }

    /** @return the number of requests that were held by stick */
    int getStuckCount() {
        return stuckRequests.get();
    }

    /** @return the number of connections to the address closed */
    int getDisconnectCount(String url) {
        AtomicInteger count = disconnects.get(url);
        return count == null ? 0 : count.get();
    }

    /** @return the number of requests made */
    int getRequestCount() {
        return requests.get();
    }

    /** @return the number of requests made to the address */
    int getRequestCount(String url) {
        AtomicInteger count = requestsTo.get(url);
        return count == null ? 0 : count.get();
    }

    @Override
    public HttpURLConnection connect(URL url) {
        if (fails(url, Failure.CONNECT_THROWS)) {
            throw new NullPointerException(
                    "the client failed at " + url);
        }
        return fails(url, Failure.NO_CONNECTION) ? null : new Connection(url);
    }

    @Override
    public String postData(
        HttpURLConnection connection,
        Map<String, String> headers,
        byte[] data) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getResponseString(HttpURLConnection connection) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String getResponseString(
        HttpURLConnection connection,
        Map<String, String> headers) {
        throw new UnsupportedOperationException();
    }

    private final class Connection extends HttpsURLConnection {
        private Answer answer;
        private volatile boolean disconnected = false;

        Connection(URL url) {
            super(url);
        }

        private Answer answer() throws IOException {
            if (answer == null) {
                requests.incrementAndGet();
                requestsTo.computeIfAbsent(
                    url.toString(), k -> new AtomicInteger()).incrementAndGet();
                try {
                    // Wait as a slow server would, until released or until
                    // the fetcher gives up and disconnects.
                    while (stuckUrls.containsKey(url.toString()) == false &&
                        held.await(10, TimeUnit.MILLISECONDS) == false) {
                        if (disconnected) {
                            throw new SocketException("Socket closed");
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SocketException("interrupted");
                }
                Answer found = answers.get(url.toString());
                answer = found == null ?
                    new Answer(404, "text/plain", "") : found;
                long end = System.nanoTime() +
                    TimeUnit.MILLISECONDS.toNanos(answer.delayMillis);
                while (System.nanoTime() < end ||
                    answer.until.getCount() > 0) {
                    if (disconnected) {
                        throw new SocketException("Socket closed");
                    }
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new SocketException("interrupted");
                    }
                }
            }
            return answer;
        }

        @Override
        public URL getURL() {
            if (answer != null && answer.finalUrl != null) {
                try {
                    return new URL(answer.finalUrl);
                } catch (java.net.MalformedURLException e) {
                    throw new IllegalStateException(e);
                }
            }
            return super.getURL();
        }

        @Override
        public void connect() {
            connected = true;
        }

        @Override
        public void disconnect() {
            disconnected = true;
            disconnects.computeIfAbsent(
                url.toString(), k -> new AtomicInteger()).incrementAndGet();
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void setSSLSocketFactory(SSLSocketFactory factory) {
            super.setSSLSocketFactory(factory);
            factories.put(url.toString(), factory);
        }

        @Override
        public String getCipherSuite() {
            return null;
        }

        @Override
        public Certificate[] getLocalCertificates() {
            return null;
        }

        @Override
        public Certificate[] getServerCertificates() {
            return null;
        }

        @Override
        public int getResponseCode() throws IOException {
            waitWhileStuck(url.toString(), false);
            if (fails(url, Failure.RESPONSE_THROWS)) {
                throw new NullPointerException(
                    "the client failed at " + url);
            }
            return answer().status;
        }

        @Override
        public String getContentType() {
            return answer == null ? null : answer.contentType;
        }

        @Override
        public long getContentLengthLong() {
            return answer == null ? -1 : answer.body.length;
        }

        @Override
        public Map<String, List<String>> getHeaderFields() {
            Map<String, List<String>> fields = new LinkedHashMap<>();
            if (answer != null) {
                fields.put("Content-Type", new ArrayList<>(
                    Collections.singletonList(answer.contentType)));
                fields.putAll(answer.headers);
            }
            return fields;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            waitWhileStuck(url.toString(), true);
            if (fails(url, Failure.NO_BODY)) {
                return null;
            }
            return new ByteArrayInputStream(answer().body);
        }
    }
}
