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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.engines.services.HttpClient;
import org.slf4j.Logger;

import javax.net.ssl.HttpsURLConnection;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Fetches an agent's key directory, agent card or card registry over HTTPS.
 * <p>
 * Every failure the fetcher expects, being a network failure, a time limit
 * reached or a document it cannot read, comes back as a failed
 * {@link DirectoryEntry} rather than as an exception. The
 * {@link DirectoryCache} catches anything else, so nothing an agent sends
 * can throw into the Pipeline.
 */
final class DirectoryFetcher {

    private final HttpClient httpClient;
    private final Logger logger;
    /** Gives the time that the age of an entry is measured from. */
    private final LongSupplier nanoTime;
    private final int maxResponseBytes;
    private final ScheduledExecutorService timer;
    private final ExecutorService resolver;
    private final HostResolver hostResolver;
    private final Predicate<InetAddress> addressRule;
    private final String userAgent;
    /** The document keys that a warning was written for. */
    private final WarnedKeys failuresLogged;
    /** Runs what the client does, or null to run it on the fetch's thread. */
    private final ClientRequests clientRequests;
    /** Looks up the names the resolver does not take, or null. */
    private final DirectLookup directLookup;
    /** Whether the element is closed, which stops the fetches running. */
    private volatile boolean closed = false;

    /**
     * Looks a host name up, giving every address it has. The tests give
     * one of their own.
     */
    interface HostResolver {
        /**
         * @param host the host name
         * @return the addresses, at least one
         * @throws UnknownHostException where the name has no address
         */
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    /**
     * Construct a fetcher.
     * @param httpClient the client to open connections with
     * @param logger the logger, or null
     * @param nanoTime gives System.nanoTime, which the tests replace
     * @param maxResponseBytes the number of bytes read from a response
     *                         before it is abandoned
     * @param timer closes a connection whose time limit has passed, as a
     *              connection's own time limits apply to each read rather
     *              than to the whole fetch
     * @param resolver the threads host names are looked up on, so a lookup
     *                 falls under the fetch's time limit, or null to look
     *                 names up on the fetch's own thread
     */
    DirectoryFetcher(
        HttpClient httpClient,
        Logger logger,
        LongSupplier nanoTime,
        int maxResponseBytes,
        ScheduledExecutorService timer,
        ExecutorService resolver) {
        this(httpClient, logger, nanoTime, maxResponseBytes, timer, resolver,
            InetAddress::getAllByName, AddressRule::isAllowed);
    }

    /**
     * Construct a fetcher that looks names up and checks addresses in the
     * given ways, as the tests do.
     * @param hostResolver looks a host name up
     * @param addressRule whether an address may be connected to
     */
    DirectoryFetcher(
        HttpClient httpClient,
        Logger logger,
        LongSupplier nanoTime,
        int maxResponseBytes,
        ScheduledExecutorService timer,
        ExecutorService resolver,
        HostResolver hostResolver,
        Predicate<InetAddress> addressRule) {
        this(httpClient, logger, nanoTime, maxResponseBytes, timer, resolver,
            hostResolver, addressRule, new WarnedKeys(nanoTime));
    }

    /**
     * Construct a fetcher that remembers the documents it warned of in the
     * given keys.
     * @param failuresLogged the document keys that a warning was written for
     */
    DirectoryFetcher(
        HttpClient httpClient,
        Logger logger,
        LongSupplier nanoTime,
        int maxResponseBytes,
        ScheduledExecutorService timer,
        ExecutorService resolver,
        HostResolver hostResolver,
        Predicate<InetAddress> addressRule,
        WarnedKeys failuresLogged) {
        this(httpClient, logger, nanoTime, maxResponseBytes, timer, resolver,
            hostResolver, addressRule, failuresLogged, null);
    }

    /**
     * Construct a fetcher that waits for the client no longer than a fetch's
     * time limit.
     * @param clientRequests runs what the client does, or null to run it on
     *                       the fetch's own thread
     */
    DirectoryFetcher(
        HttpClient httpClient,
        Logger logger,
        LongSupplier nanoTime,
        int maxResponseBytes,
        ScheduledExecutorService timer,
        ExecutorService resolver,
        HostResolver hostResolver,
        Predicate<InetAddress> addressRule,
        WarnedKeys failuresLogged,
        ClientRequests clientRequests) {
        this(httpClient, logger, nanoTime, maxResponseBytes, timer, resolver,
            hostResolver, addressRule, failuresLogged, clientRequests, null);
    }

    /**
     * Construct a fetcher that looks names up in a second way.
     * @param directLookup looks up the names that the resolver has no thread
     *                     for, or null where those fail
     */
    DirectoryFetcher(
        HttpClient httpClient,
        Logger logger,
        LongSupplier nanoTime,
        int maxResponseBytes,
        ScheduledExecutorService timer,
        ExecutorService resolver,
        HostResolver hostResolver,
        Predicate<InetAddress> addressRule,
        WarnedKeys failuresLogged,
        ClientRequests clientRequests,
        DirectLookup directLookup) {
        this.directLookup = directLookup;
        this.failuresLogged = failuresLogged;
        this.clientRequests = clientRequests;
        this.hostResolver = hostResolver;
        this.addressRule = addressRule;
        this.httpClient = httpClient;
        this.logger = logger;
        this.nanoTime = nanoTime;
        this.maxResponseBytes = maxResponseBytes;
        this.timer = timer;
        this.resolver = resolver;
        String version = DirectoryFetcher.class.getPackage() == null ?
            null :
            DirectoryFetcher.class.getPackage().getImplementationVersion();
        this.userAgent = "51Degrees-Pipeline-AgentSignature/" +
            (version == null ? "0.0.0" : version);
    }

    /** The reason given where a newer fetch took the place of one. */
    static final String PLACE_TAKEN = "another fetch took its place";

    /**
     * The time by which a fetch, and every request it makes, must finish. It
     * can be ended early, which ends what the fetch waits on.
     */
    static final class Deadline {
        private final long endNanos;
        /** What to run where it is ended, and the lock for both fields. */
        private final List<Runnable> whenEnded = new ArrayList<>();
        private boolean ended = false;

        private Deadline(long endNanos) {
            this.endNanos = endNanos;
        }

        /**
         * A deadline the given time from now. A time limit of zero has
         * passed already, so a fetch given it fails before any request is
         * made. Every fetch has a deadline.
         * @param millis the time limit, zero or more
         * @return the deadline
         */
        static Deadline in(long millis) {
            return new Deadline(System.nanoTime() +
                TimeUnit.MILLISECONDS.toNanos(Math.max(0, millis)));
        }

        /**
         * The time left, rounded up, so that the deadline has passed once a
         * wait of that length is over.
         * @return the milliseconds left, at least 1
         */
        long remainingMillis() {
            long left = endNanos - System.nanoTime();
            return left <= 0 || isEnded() ? 1 : (left - 1) / 1000000 + 1;
        }

        /** @return true once the time is up or it has been ended */
        boolean passed() {
            return isEnded() || endNanos - System.nanoTime() <= 0;
        }

        /** @return true where it was ended before its time */
        boolean isEnded() {
            synchronized (whenEnded) {
                return ended;
            }
        }

        /** End it now. */
        void end() {
            List<Runnable> toRun;
            synchronized (whenEnded) {
                ended = true;
                toRun = new ArrayList<>(whenEnded);
                whenEnded.clear();
            }
            for (Runnable action : toRun) {
                try {
                    action.run();
                } catch (RuntimeException | OutOfMemoryError e) {
                    // The others are still run, and the fetch then ends at
                    // its time limit at the latest.
                }
            }
        }

        /**
         * @param action run where the deadline is ended early, at once if it
         *               has been. It must not wait for anything
         */
        void whenEnded(Runnable action) {
            synchronized (whenEnded) {
                if (ended == false) {
                    whenEnded.add(action);
                    return;
                }
            }
            action.run();
        }
    }

    /**
     * A response whose status and headers have arrived and whose body has
     * not been read.
     */
    private final class Response implements AutoCloseable {
        private final HttpURLConnection connection;
        private final CheckedAddressSocketFactory sockets;
        private final ScheduledFuture<?> watchdog;
        private final int status;
        /** Whether the client was still reading the body as time ran out. */
        private boolean abandoned = false;

        Response(
            HttpURLConnection connection,
            CheckedAddressSocketFactory sockets,
            ScheduledFuture<?> watchdog) throws IOException {
            this.connection = connection;
            this.sockets = sockets;
            this.watchdog = watchdog;
            this.status = connection.getResponseCode();
        }

        int getStatus() {
            return status;
        }

        URL getFinalUrl() {
            return connection.getURL();
        }

        /**
         * Read one header, joining the values of a header sent more than
         * once with a comma and a space.
         */
        String getHeader(String name) {
            Map<String, List<String>> fields = connection.getHeaderFields();
            if (fields == null) {
                return null;
            }
            List<String> values = null;
            for (Map.Entry<String, List<String>> field : fields.entrySet()) {
                if (field.getKey() != null &&
                    field.getKey().equalsIgnoreCase(name)) {
                    if (values == null) {
                        values = new ArrayList<>();
                    }
                    values.addAll(field.getValue());
                }
            }
            return values == null ? null : join(values);
        }

        /** @return the media type, without parameters, or null */
        String getMediaType() {
            String type = connection.getContentType();
            if (type == null) {
                return null;
            }
            int end = type.indexOf(';');
            return (end < 0 ? type : type.substring(0, end)).trim();
        }

        /**
         * Read the body within the fetch's time limit.
         * @return the bytes, or null when the body is longer than the limit
         */
        byte[] readBody(Deadline deadline) throws IOException {
            if (clientRequests == null) {
                return readBody();
            }
            try {
                return clientRequests.within(
                    this::readBody, late -> disconnect(), deadline);
            } catch (ClientRequests.AbandonedException e) {
                abandoned = true;
                throw e;
            } catch (NotStartedException e) {
                // Ending the deadline closes the connection too.
                abandoned = PLACE_TAKEN.equals(e.getMessage());
                throw e;
            }
        }

        /**
         * Read the body, giving up once more bytes have arrived than the
         * limit allows. The address fetched is chosen by whoever sent the
         * request, so the body cannot be read into memory whole on the
         * promise that a well behaved server sends a small one.
         * @return the bytes, or null when the body is longer than the limit
         */
        private byte[] readBody() throws IOException {
            // A declared length over the limit is refused before anything
            // is read, and the read below still counts the bytes, because a
            // response may declare no length or one it then exceeds.
            long declared = connection.getContentLengthLong();
            if (declared > maxResponseBytes) {
                return null;
            }
            try (InputStream stream = connection.getInputStream()) {
                if (stream == null) {
                    throw new FetchException("the response had no body");
                }
                ByteArrayOutputStream held = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int total = 0;
                while (true) {
                    int read = stream.read(buffer, 0, buffer.length);
                    if (read < 0) {
                        break;
                    }
                    total += read;
                    if (total > maxResponseBytes) {
                        return null;
                    }
                    held.write(buffer, 0, read);
                }
                return held.toByteArray();
            }
        }

        /**
         * Close the connection, unless the client is still reading from it,
         * as closing it can wait for the read. The watchdog closes that one,
         * and so does the thread that reads it.
         */
        @Override
        public void close() {
            if (abandoned == false) {
                disconnect();
            }
        }

        private void disconnect() {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            // The connection is closed rather than kept for another
            // request, because each fetch holds its connection to the
            // addresses it checked, and the body of a response that is not
            // used is not read.
            connection.disconnect();
            sockets.forgetSockets();
        }
    }

    /**
     * Obtain the keys the given address leads to.
     * @param url the key address that the Signature-Agent member resolved to
     * @param type the member type, which decides what the address leads to
     * @param timeoutMillis the time limit on the whole fetch, where zero
     *                      fails at once
     * @return the keys, or an entry describing why they could not be had
     */
    DirectoryEntry fetch(String url, String type, long timeoutMillis) {
        return fetch(url, type, null, timeoutMillis);
    }

    /**
     * Obtain the keys the given address leads to, for a request.
     * @param url the key address that the Signature-Agent member resolved to
     * @param type the member type, which decides what the address leads to
     * @param shown the address as the log has it, worked out with the
     *              request's Flow Data. Null where the address is a
     *              configured one, which is logged as it is
     * @param timeoutMillis the time limit on the whole fetch, where zero
     *                      fails at once
     * @return the keys, or an entry describing why they could not be had
     */
    DirectoryEntry fetch(
        String url,
        String type,
        String shown,
        long timeoutMillis) {
        return fetch(url, type, shown, Deadline.in(timeoutMillis));
    }

    /**
     * Obtain the keys the given address leads to, for a request, by a
     * deadline that can be ended early. A fetch that was ended is not
     * remembered, so the agent's next request tries again.
     */
    DirectoryEntry fetch(
        String url,
        String type,
        String shown,
        Deadline deadline) {
        DirectoryEntry entry = fetch(url, type, shown, null, deadline);
        return entry.isSuccess() || deadline.isEnded() == false ?
            entry : DirectoryEntry.notRemembered(PLACE_TAKEN);
    }

    /**
     * Obtain the keys the given address leads to, for a request or for the
     * agent card that names it, so a failure is logged against the address
     * that failed and what it was fetched as.
     */
    private DirectoryEntry fetch(
        String url,
        String type,
        String shown,
        AgentCard card,
        Deadline deadline) {
        try {
            if (isSafeUrl(url) == false) {
                return notFetched(url, shown, REFUSED);
            }
            if (Constants.AGENT_TYPE_CIMD.equals(type)) {
                return fetchCardAndKeys(url, shown, deadline);
            }
            return fetchDirectory(url, type, shown, card, deadline);
        } catch (RefusedAddressException exception) {
            return notFetched(url, shown, REFUSED);
        } catch (FetchTimeoutException exception) {
            return notFetched(url, shown, exception.getMessage());
        } catch (NotStartedException exception) {
            // The fetch was never made, because a bound on the threads was
            // full or a host name lookup didn't finish in time. It is not
            // remembered, so the agent's next request tries again, as it
            // does after a fetch the cache refused.
            logFailure(Messages.LOG_DIRECTORY_FETCH_FAILED, url, shown,
                exception.timedOut ? type : null, exception.getMessage());
            return DirectoryEntry.notRemembered(exception.getMessage());
        } catch (IOException | RuntimeException exception) {
            if (deadline.isEnded()) {
                logFailure(Messages.LOG_DIRECTORY_FETCH_FAILED, url, shown,
                    null, PLACE_TAKEN);
                return DirectoryEntry.notRemembered(PLACE_TAKEN);
            }
            return failed(
                url, shown, type, describe(exception, shown, deadline));
        }
    }

    /**
     * Read a key directory that was carried inline in a data: URI, so that
     * no request is made at all.
     * @param shown the data: URI as the log has it
     * @param content the bytes the URI carried
     * @return the keys, or a failure entry
     */
    DirectoryEntry readInline(Supplier<String> shown, byte[] content) {
        String json = new String(content, StandardCharsets.UTF_8);
        KeyDirectory directory = KeyDirectory.tryParse(json);
        if (directory == null) {
            return notFetched(
                null, shown.get(), "the directory could not be read");
        }
        if (directory.timesWereInMilliseconds()) {
            reportMillisecondTimes(null, shown.get(), directory);
        }
        return DirectoryEntry.succeeded(
            directory, null, nanoTime.getAsLong(), null);
    }

    /**
     * Fetch one agent card a registry lists.
     * @param url the card address
     * @param deadline when the fetch must finish
     * @return the card, or null when it could not be read
     */
    AgentCard fetchCard(String url, Deadline deadline) {
        String shown = loggableAddress(url);
        try {
            return fetchCardOrNotStarted(url, shown, deadline);
        } catch (RefusedAddressException | FetchTimeoutException exception) {
            logFailure(Messages.LOG_CARD_FETCH_FAILED, url, shown, null,
                exception.getMessage());
            return null;
        } catch (NotStartedException exception) {
            logFailure(Messages.LOG_CARD_FETCH_FAILED, url, shown,
                exception.timedOut ? Constants.AGENT_TYPE_CIMD : null,
                exception.getMessage());
            return null;
        }
    }

    /**
     * Fetch one agent card, as {@link #fetchCard(String, Deadline)} does,
     * except that a fetch never made or refused is thrown rather than read
     * as a card that can't be read.
     */
    private AgentCard fetchCardOrNotStarted(
        String url,
        String shown,
        Deadline deadline)
        throws NotStartedException, RefusedAddressException,
        FetchTimeoutException {
        try (Response response = send(
            url, Constants.JSON_MEDIA_TYPE, deadline)) {
            if (response.getStatus() != HttpURLConnection.HTTP_OK) {
                logCardFailure(url, shown, "the response status was " +
                    response.getStatus());
                return null;
            }
            // The registry draft says a card is returned directly with a
            // 200, so a card reached through a redirect is not the card
            // that was asked for.
            if (wasRedirected(response, url)) {
                logCardFailure(url, shown, "the request was redirected");
                return null;
            }
            byte[] bytes = response.readBody(deadline);
            if (bytes == null) {
                logCardFailure(url, shown, "the card was too long to read");
                return null;
            }
            AgentCard card = AgentCard.tryParse(
                new String(bytes, StandardCharsets.UTF_8), url);
            if (card == null) {
                logCardFailure(url, shown, "the card could not be read");
                return null;
            }
            return card;
        } catch (NotStartedException | RefusedAddressException |
            FetchTimeoutException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            logCardFailure(url, shown, describe(exception, shown, deadline));
            return null;
        }
    }

    /**
     * Fetch the text of a registry, being a list of agent card addresses
     * with one address per line.
     * @param url the registry address
     * @param deadline when the fetch must finish
     * @return the card addresses the registry lists, which is empty when
     * the registry could not be read
     */
    List<String> fetchRegistry(String url, Deadline deadline) {
        if (isSafeUrl(url) == false) {
            logRegistryFailure(url, REFUSED);
            return new ArrayList<>();
        }
        try (Response response = send(url, "text/plain", deadline)) {
            if (response.getStatus() != HttpURLConnection.HTTP_OK) {
                logRegistryFailure(url, "the response status was " +
                    response.getStatus());
                return new ArrayList<>();
            }
            byte[] bytes = response.readBody(deadline);
            if (bytes == null) {
                logRegistryFailure(url, "the registry was too long to read");
                return new ArrayList<>();
            }
            return parseRegistry(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException exception) {
            logRegistryFailure(
                url, describe(exception, loggableAddress(url), deadline));
            return new ArrayList<>();
        }
    }

    /**
     * Read the text of a registry into the card addresses it lists. Blank
     * lines are skipped and everything after a '#' on a line is a comment.
     * Each address is checked the same way as an address from a header,
     * because although the registry's own address is configured by the
     * operator, the lines are whatever the registry served, so a registry
     * that has been tampered with must not be able to point this element at
     * an address inside the network.
     * @param text the registry text
     * @return the card addresses
     */
    static List<String> parseRegistry(String text) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        for (String rawLine : text.split("\n", -1)) {
            String line = rawLine;
            int comment = line.indexOf('#');
            if (comment >= 0) {
                line = line.substring(0, comment);
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (isSafeUrl(line)) {
                result.add(line);
            }
        }
        return result;
    }

    private DirectoryEntry fetchCardAndKeys(
        String url,
        String shown,
        Deadline deadline) throws IOException {
        AgentCard card = fetchCardOrNotStarted(url, shown, deadline);
        if (card == null) {
            return failed(url, shown, Constants.AGENT_TYPE_CIMD,
                "the agent card could not be read");
        }
        if (card.getJwks() != null) {
            return DirectoryEntry.succeeded(
                card.getJwks(), card, nanoTime.getAsLong(), null);
        }
        if (card.getJwksUri() == null || card.getJwksUri().isEmpty()) {
            return failed(url, shown, Constants.AGENT_TYPE_CIMD,
                "the agent card names no keys");
        }
        // The card was fetched because of a header the sender wrote, so the
        // address it names is checked in the same way as the header's own.
        if (isSafeUrl(card.getJwksUri()) == false) {
            return notFetched(url, shown, "the agent card names an address " +
                "that may not be fetched");
        }
        // Where the card is a request's, the log has the card's address.
        return fetch(
            card.getJwksUri(),
            Constants.AGENT_TYPE_JWKS_URI,
            shown == null ? null : KEYS_OF_CARD + shown,
            card,
            deadline);
    }

    /** Comes before a card's address in the log, for the keys it names. */
    static final String KEYS_OF_CARD = "the jwks_uri of ";

    private DirectoryEntry fetchDirectory(
        String url,
        String type,
        String shown,
        AgentCard card,
        Deadline deadline) throws IOException {
        try (Response response = send(
            url, Constants.DIRECTORY_MEDIA_TYPE, deadline)) {
            if (response.getStatus() != HttpURLConnection.HTTP_OK) {
                return failed(url, shown, type, "the response status was " +
                    response.getStatus());
            }
            // The well known path is what ties a key set to a domain, so a
            // response that arrived from somewhere else is not the document
            // that was asked for. The protocol draft says a verifier must
            // not follow a redirect here.
            if (wasRedirected(response, url)) {
                return failed(url, shown, type, "the request was redirected");
            }
            String mediaType = response.getMediaType();
            if (isAcceptableMediaType(mediaType, type) == false) {
                return failed(url, shown, type,
                    mediaType == null || shown == null ?
                        "the media type was '" + (mediaType == null ?
                            "absent" : loggable(mediaType)) + "'" :
                        "the media type was not one of a key directory");
            }
            byte[] body = response.readBody(deadline);
            if (body == null) {
                return failed(
                    url, shown, type, "the document was too long to read");
            }
            KeyDirectory directory = KeyDirectory.tryParse(
                new String(body, StandardCharsets.UTF_8));
            if (directory == null) {
                return failed(
                    url, shown, type, "the directory could not be read");
            }
            reportMillisecondTimes(url, shown, directory);
            String failure = verifyResponseSignature(
                url,
                response::getHeader,
                body,
                directory);
            if (failure != null) {
                return failed(url, shown, type, failure);
            }
            return DirectoryEntry.succeeded(
                directory,
                card,
                nanoTime.getAsLong(),
                maxAgeMillis(response.getHeader("cache-control")));
        }
    }

    private static boolean isAcceptableMediaType(
        String mediaType,
        String type) {
        if (Constants.DIRECTORY_MEDIA_TYPE.equalsIgnoreCase(mediaType)) {
            return true;
        }
        // A key set the agent names directly is an ordinary JSON document,
        // so plain JSON is accepted for it.
        return Constants.AGENT_TYPE_JWKS_URI.equals(type) &&
            Constants.JSON_MEDIA_TYPE.equalsIgnoreCase(mediaType);
    }

    /**
     * Make a request and wait for its status and headers. A watchdog
     * closes the connection when the deadline passes, as a connection's
     * own time limits apply to connecting and to each read rather than to
     * the whole exchange.
     */
    private Response send(String url, String accept, Deadline deadline)
        throws IOException {
        if (deadline.isEnded()) {
            throw new NotStartedException(PLACE_TAKEN, false);
        }
        if (deadline.passed()) {
            throw new FetchTimeoutException();
        }
        URL address = new URL(url);
        AtomicBoolean foundDirectly = new AtomicBoolean();
        List<InetAddress> checked = checkedAddresses(
            address.getHost(), deadline, foundDirectly);
        // A client that the application gave makes every connection itself.
        boolean direct = foundDirectly.get() &&
            httpClient instanceof AgentSignatureElement.OwnedHttpClient;
        for (int i = 0; ; i++) {
            try {
                return open(
                    address, accept, checked.subList(i, checked.size()),
                    direct, deadline);
            } catch (SocketException e) {
                // The connection to that address failed, so the next
                // checked address is tried, while there is time left.
                if (i + 1 >= checked.size() || deadline.passed()) {
                    throw e;
                }
            }
        }
    }

    /**
     * Open a connection held to the first of the given checked addresses,
     * and wait within the fetch's time limit for its status and headers.
     * @param direct whether it is a {@link DirectConnection}
     */
    private Response open(
        URL address,
        String accept,
        List<InetAddress> checked,
        boolean direct,
        Deadline deadline) throws IOException {
        if (clientRequests == null) {
            return connect(address, accept, checked, direct, deadline);
        }
        return clientRequests.within(
            () -> connect(address, accept, checked, direct, deadline),
            late -> {
                if (late != null) {
                    late.close();
                }
            },
            deadline);
    }

    private Response connect(
        URL address,
        String accept,
        List<InetAddress> checked,
        boolean direct,
        Deadline deadline) throws IOException {
        HttpURLConnection connection = direct ?
            new DirectConnection(address) : httpClient.connect(address);
        if (connection == null) {
            throw new FetchException("the HTTP client gave no connection");
        }
        if (connection instanceof HttpsURLConnection == false) {
            connection.disconnect();
            throw new FetchException(
                "the connection could not be held to a checked address");
        }
        HttpsURLConnection https = (HttpsURLConnection) connection;
        CheckedAddressSocketFactory sockets = new CheckedAddressSocketFactory(
            https.getSSLSocketFactory(), checked, deadline);
        https.setSSLSocketFactory(sockets);
        long remaining = deadline.remainingMillis();
        int limit = (int) Math.min(remaining, Integer.MAX_VALUE);
        connection.setConnectTimeout(limit);
        connection.setReadTimeout(limit);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", userAgent);
        ScheduledFuture<?> watchdog = remaining > 0 && timer != null ?
            timer.schedule(
                () -> endAtLimit(connection, sockets),
                remaining, TimeUnit.MILLISECONDS) :
            null;
        deadline.whenEnded(() -> endAtLimit(connection, sockets));
        try {
            return new Response(connection, sockets, watchdog);
        } catch (IOException | RuntimeException e) {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            connection.disconnect();
            sockets.forgetSockets();
            throw e;
        }
    }

    /**
     * End a connection whose time limit has passed. Its sockets are closed
     * first, as closing the connection waits for a read that is still going
     * on. The client can be one the application supplied, whose close may
     * wait all the same, so both happen on a thread of their own and the
     * timer goes on to the next fetch.
     */
    private void endAtLimit(
        HttpURLConnection connection,
        CheckedAddressSocketFactory sockets) {
        Runnable end = () -> {
            sockets.closeSockets();
            connection.disconnect();
        };
        if (clientRequests == null) {
            end.run();
        } else if (clientRequests.start(end) == false) {
            sockets.closeSockets();
        }
    }

    /**
     * The addresses a host may be connected to. A host written as an IP
     * address is that address. A host name is looked up once, here, and
     * every address it gives is checked against the address rule. The
     * connection then goes to an address that passed, and the name is
     * never looked up by the element a second time.
     * @param host the host as the URL gives it
     * @param deadline when the fetch must finish
     * @param direct set where the name was looked up directly
     * @return the addresses that passed, in the order they were found
     * @throws RefusedAddressException where no address passes
     * @throws IOException where the lookup fails or doesn't finish in time
     */
    private List<InetAddress> checkedAddresses(
        String host,
        Deadline deadline,
        AtomicBoolean direct) throws IOException {
        if (host == null || host.isEmpty()) {
            throw new RefusedAddressException();
        }
        InetAddress literal = parseLiteral(host);
        InetAddress[] found = literal == null ?
            lookUp(host, deadline, direct) :
            new InetAddress[]{literal};
        List<InetAddress> checked = new ArrayList<>();
        for (InetAddress address : found) {
            if (address != null && addressRule.test(address)) {
                checked.add(address);
            }
        }
        if (checked.isEmpty()) {
            throw new RefusedAddressException();
        }
        return checked;
    }

    /**
     * Look a host name up within the fetch's time limit. Java's lookup can't
     * be stopped or given a time limit, and the connection's own time limits
     * don't cover it, so it runs on a thread of its own and the fetch stops
     * waiting at its deadline. Where the resolver takes no more names,
     * {@link DirectLookup} looks it up on the fetch's own thread.
     * @param host the host name
     * @param deadline when the fetch must finish
     * @param direct set where the name is looked up directly
     * @return the addresses the name has
     * @throws IOException where the lookup fails or doesn't finish in time
     */
    private InetAddress[] lookUp(
        final String host,
        Deadline deadline,
        AtomicBoolean direct) throws IOException {
        if (resolver == null) {
            return hostResolver.resolve(host);
        }
        CompletableFuture<InetAddress[]> lookup = new CompletableFuture<>();
        try {
            resolver.execute(() -> {
                try {
                    lookup.complete(hostResolver.resolve(host));
                } catch (Throwable e) {
                    lookup.completeExceptionally(e);
                }
            });
        } catch (RuntimeException | OutOfMemoryError e) {
            if (directLookup != null && resolver.isShutdown() == false) {
                direct.set(true);
                return directLookup.resolve(host, deadline);
            }
            throw new NotStartedException(
                resolver.isShutdown() ?
                    Messages.ELEMENT_CLOSED :
                    "too many host names are being looked up",
                false);
        }
        deadline.whenEnded(() -> lookup.completeExceptionally(
            new NotStartedException(PLACE_TAKEN, false)));
        try {
            InetAddress[] found = lookup.get(
                deadline.remainingMillis(), TimeUnit.MILLISECONDS);
            if (found == null || found.length == 0) {
                throw new UnknownHostException(host);
            }
            return found;
        } catch (TimeoutException e) {
            throw new NotStartedException(
                "the host name lookup took longer than the time limit",
                true);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof FetchException) {
                throw (FetchException) e.getCause();
            }
            throw new UnknownHostException(host);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FetchException("the fetch was interrupted");
        }
    }

    /**
     * Whether the response came from somewhere other than the address that
     * was asked for. The two are compared after the scheme and host are
     * lower cased and a default port is removed, because those are the
     * differences making the request takes out.
     */
    private static boolean wasRedirected(Response response, String url) {
        URL finalUrl = response.getFinalUrl();
        if (finalUrl == null) {
            return false;
        }
        String asked = normalize(url);
        String reached = normalize(finalUrl.toString());
        return asked == null || asked.equals(reached) == false;
    }

    private static String normalize(String url) {
        try {
            URI uri = new URI(url);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (("https".equals(scheme) && port == 443) ||
                ("http".equals(scheme) && port == 80)) {
                port = -1;
            }
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ?
                "/" : uri.getRawPath();
            return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) +
                (port < 0 ? "" : ":" + port) + path +
                (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /**
     * Whether an address is one this element is willing to fetch, judged
     * from the URI alone before any lookup. The address comes from a
     * header, or from a document fetched because of one, so it is checked
     * before a request is made.
     * <p>
     * The check refuses anything that is not HTTPS or that carries user
     * information, and refuses an address written as an IP address that
     * the {@link AddressRule} refuses. A host name is looked up and each
     * address it gives is checked when the fetch is made.
     * @param url the address
     * @return true when the address may be fetched
     */
    static boolean isSafeUrl(String url) {
        if (url == null) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return false;
        }
        if (uri.isAbsolute() == false ||
            "https".equalsIgnoreCase(uri.getScheme()) == false ||
            uri.getHost() == null) {
            return false;
        }
        // Anything before an '@' in the authority names a user rather than
        // a host, and is a well worn way of writing an address that reads
        // as one host and connects to another.
        if (uri.getRawUserInfo() != null) {
            return false;
        }
        InetAddress address = parseLiteral(uri.getHost());
        return address == null || AddressRule.isAllowed(address);
    }

    /**
     * Read a host written as an IP address, without ever looking a name
     * up. Java reads the shortened IPv4 forms, such as 127.1 or a single
     * decimal number, as addresses when it connects, so they are read as
     * addresses here too.
     * @param host the host as the address gives it
     * @return the address, or null when the host is a name
     */
    static InetAddress parseLiteral(String host) {
        try {
            if (host.startsWith("[") && host.endsWith("]")) {
                // Java reads a bracketed literal itself and never looks it
                // up, throwing where it is not a valid address. It gives an
                // IPv4-mapped address back as the IPv4 address it carries,
                // so that is turned back into the IPv6 address written,
                // which the address rule checks as written.
                InetAddress address = InetAddress.getByName(host);
                if (address instanceof Inet4Address) {
                    byte[] mapped = new byte[16];
                    mapped[10] = (byte) 0xFF;
                    mapped[11] = (byte) 0xFF;
                    System.arraycopy(address.getAddress(), 0, mapped, 12, 4);
                    return Inet6Address.getByAddress(null, mapped, -1);
                }
                return address;
            }
            if (host.isEmpty() || host.endsWith(".")) {
                return null;
            }
            String[] parts = host.split("\\.", -1);
            if (parts.length > 4) {
                return null;
            }
            long[] values = new long[parts.length];
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                if (part.isEmpty() || part.length() > 10) {
                    return null;
                }
                for (int c = 0; c < part.length(); c++) {
                    if (part.charAt(c) < '0' || part.charAt(c) > '9') {
                        return null;
                    }
                }
                values[i] = Long.parseLong(part);
            }
            // The last part fills the bytes the earlier parts leave.
            long last = values[values.length - 1];
            int lastBytes = 4 - (values.length - 1);
            if (last >= (1L << (8 * lastBytes))) {
                return null;
            }
            byte[] bytes = new byte[4];
            for (int i = 0; i < values.length - 1; i++) {
                if (values[i] > 255) {
                    return null;
                }
                bytes[i] = (byte) values[i];
            }
            for (int i = 3; i >= values.length - 1; i--) {
                bytes[i] = (byte) (last & 0xFF);
                last >>= 8;
            }
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            // A bracketed host that is not an address cannot be connected
            // to, and is refused as though it were a private one.
            return unspecified();
        }
    }

    private static InetAddress unspecified() {
        try {
            return InetAddress.getByAddress(new byte[4]);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    /**
     * A source of response header values by name.
     */
    interface HeaderSource {
        /**
         * @param name the header name
         * @return the value, with values sent more than once joined, or
         * null when the header was not sent
         */
        String get(String name);
    }

    /**
     * Check a key directory response's Content-Digest, and the signature it
     * carries over itself, which the directory draft says a server SHOULD
     * send. A readable sha-256 digest is checked whenever the header is
     * there. The signature is checked where a Signature-Input that can be
     * read has an inner list member under the directory tag. A response
     * with no such member is accepted, because the agents signing today do
     * not all send one. Under the directory tag, a Signature header or
     * member that is missing or can't be read is a signature that can't be
     * checked, so the response may not be used.
     * @return null where the response may be used, or why it may not
     * @see <a href="https://github.com/51Degrees/specifications/blob/ad0cb6a/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L681-L709">The response signature and digest</a>
     */
    String verifyResponseSignature(
        String url,
        HeaderSource headers,
        byte[] body,
        KeyDirectory directory) {
        String digestHeader = headers.get("content-digest");
        if (digestHeader != null && digestDiffers(digestHeader, body)) {
            return "the content digest did not match the body";
        }
        String inputHeader = headers.get("signature-input");
        SfDictionary input = inputHeader == null ? null :
            StructuredFieldParser.tryParseDictionary(inputHeader);
        if (input == null) {
            // No Signature-Input, or one that can't be read, carries no
            // signature under the directory tag.
            return null;
        }
        Map.Entry<String, SfMember> tagged = null;
        for (Map.Entry<String, SfMember> entry : input.members()) {
            // The directory tag is a String, so a tag written as a Token
            // is another tag.
            if (entry.getValue().isInnerList() &&
                Constants.TAG_DIRECTORY.equals(
                    entry.getValue().tryGetParameter("tag"))) {
                tagged = entry;
                break;
            }
        }
        if (tagged == null) {
            // The response is signed for some other purpose, which says
            // nothing about this directory either way.
            return null;
        }
        String signatureHeader = headers.get("signature");
        SfDictionary signature = signatureHeader == null ? null :
            StructuredFieldParser.tryParseDictionary(signatureHeader);
        SfMember signatureMember = signature == null ? null :
            signature.get(tagged.getKey());
        if (signatureMember == null ||
            signatureMember.isInnerList() ||
            signatureMember.getItem().getValue() instanceof byte[] == false) {
            return "the response signature could not be read";
        }
        SignatureCandidate candidate = new SignatureCandidate(
            tagged.getKey(),
            tagged.getValue(),
            (byte[]) signatureMember.getItem().getValue());
        String signatureBase = SignatureBase.tryBuild(
            candidate.getCoveredComponents(),
            candidate.getSignatureParams(),
            new ResponseComponentResolver(url, headers));
        if (signatureBase == null) {
            return "a covered component of the response signature could " +
                "not be rebuilt";
        }
        JsonWebKey key = directory.findKey(candidate.getKeyId());
        if (key == null) {
            return "the response signature named a key the directory does " +
                "not hold";
        }
        AlgorithmResolution algorithm = SignatureVerifier.resolveAlgorithm(
            key, candidate.getAlgorithm());
        if (algorithm.isSupported() == false ||
            SignatureVerifier.verify(
                algorithm.getName(),
                key,
                signatureBase.getBytes(StandardCharsets.US_ASCII),
                candidate.getSignature()) == false) {
            return "the response signature did not check out";
        }
        return null;
    }

    private static boolean digestDiffers(String header, byte[] body) {
        SfDictionary dictionary =
            StructuredFieldParser.tryParseDictionary(header);
        SfMember member = dictionary == null ? null :
            dictionary.get("sha-256");
        if (member == null ||
            member.isInnerList() ||
            member.getItem().getValue() instanceof byte[] == false) {
            // Only SHA-256 is checked, because that is what the directory
            // draft uses. A header or a digest this element cannot read is
            // not evidence against the response.
            return false;
        }
        byte[] expected = (byte[]) member.getItem().getValue();
        try {
            byte[] actual = MessageDigest.getInstance("SHA-256").digest(body);
            return MessageDigest.isEqual(actual, expected) == false;
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform has SHA-256, so this is not reached.
            return true;
        }
    }

    /**
     * Read the max-age directive of a Cache-Control header.
     * @param header the header, or null
     * @return the max-age in milliseconds, or null when there is none
     */
    static Long maxAgeMillis(String header) {
        if (header == null) {
            return null;
        }
        for (String directive : header.split(",")) {
            String trimmed = directive.trim();
            int equals = trimmed.indexOf('=');
            if (equals < 0 ||
                trimmed.substring(0, equals).trim()
                    .equalsIgnoreCase("max-age") == false) {
                continue;
            }
            String value = trimmed.substring(equals + 1).trim();
            if (value.length() >= 2 &&
                value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            if (value.isEmpty() || value.length() > 12) {
                return null;
            }
            for (int i = 0; i < value.length(); i++) {
                if (value.charAt(i) < '0' || value.charAt(i) > '9') {
                    return null;
                }
            }
            return Long.parseLong(value) * 1000L;
        }
        return null;
    }

    /**
     * Log every failure from now on at debug level. Closing the element stops
     * the fetches running, which is an ordinary shutdown rather than an
     * address that can't be read.
     */
    void close() {
        closed = true;
    }

    private DirectoryEntry failed(
        String url,
        String shown,
        String type,
        String reason) {
        logFailure(
            Messages.LOG_DIRECTORY_FETCH_FAILED, url, shown, type, reason);
        return DirectoryEntry.failed(nanoTime.getAsLong(), reason);
    }

    /**
     * A failed entry for an address no fetch was tried for, because the
     * element refuses it, the keys came in the header itself or no time was
     * left for it, or for an agent card whose keys are at an address the
     * element refuses.
     */
    private DirectoryEntry notFetched(
        String url,
        String shown,
        String reason) {
        logNotFetched(url, shown, reason);
        return DirectoryEntry.failed(nanoTime.getAsLong(), reason);
    }

    /**
     * Log at debug level that no fetch was tried for an address.
     */
    void logNotFetched(String url, String shown, String reason) {
        logFailure(
            Messages.LOG_DIRECTORY_FETCH_FAILED, url, shown, null, reason);
    }

    private void logCardFailure(String url, String shown, String reason) {
        logFailure(Messages.LOG_CARD_FETCH_FAILED, url, shown,
            Constants.AGENT_TYPE_CIMD, reason);
    }

    /**
     * The key of a document in the cache, and among those warned of, which
     * is the type its address is fetched as and then the address.
     */
    static String documentKey(String type, String url) {
        return type + " " + url;
    }

    /**
     * Log a directory or card that could not be read. The first failure of
     * each address and type is a warning, for as many of them as
     * {@link AgentSignatureElement#MAXIMUM_LOGGED_KEYS}, and every other is
     * debug, because the address comes from the request. So is one no fetch
     * was tried for, and one after the element is closed, neither of which
     * counts towards the limit. They are forgotten every
     * {@link AgentSignatureElement#WARNED_RESET_MINUTES}.
     * @param url the address, which is what the first failure is told by
     * @param shown the address as the log has it, or null to log the address
     * @param type what the address was fetched as, or null where no fetch
     *             was tried
     */
    private void logFailure(
        String message,
        String url,
        String shown,
        String type,
        String reason) {
        if (logger == null) {
            return;
        }
        String address = shown == null ? loggable(url) : shown;
        if (type != null && closed == false && logger.isWarnEnabled() &&
            failuresLogged.add(documentKey(type, url))) {
            logger.warn(String.format(
                Locale.ROOT, message, address, reason));
        } else if (logger.isDebugEnabled()) {
            logger.debug(String.format(
                Locale.ROOT, message, address, reason));
        }
    }

    /** The most characters of a text from outside that are logged. */
    static final int MAXIMUM_LOGGED_CHARACTERS = 200;

    /**
     * Write text that a request or a response chose as the log carries it.
     * Each character that does not print is written as an escape, so the
     * entry stays on one line, and so is a quote mark, because the message
     * puts the text in quotes. A backslash is written as two, so an escape
     * and the same characters sent as text read apart. The text ends in
     * '...' before the first character whose written form would pass
     * {@link #MAXIMUM_LOGGED_CHARACTERS}, so an escape is never cut.
     * @param text the text
     * @return the text to log
     */
    static String loggable(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        int length = 0;
        for (int i = 0; i < text.length();) {
            int character = text.codePointAt(i);
            i += Character.charCount(character);
            String written;
            if (character == '\\') {
                written = "\\\\";
            } else if (character != '\'' && isPrintable(character)) {
                written = new String(Character.toChars(character));
            } else {
                written = String.format(Locale.ROOT,
                    character < 0x100 ? "\\x%02x" :
                        character < 0x10000 ? "\\u%04x" : "\\U%08x",
                    character);
            }
            int count = written.codePointCount(0, written.length());
            if (length + count > MAXIMUM_LOGGED_CHARACTERS) {
                return result.append("...").toString();
            }
            result.append(written);
            length += count;
        }
        return result.toString();
    }

    /**
     * The address of a registry, or of an agent card it lists, as the log
     * carries it, which is without its query and fragment.
     */
    static String loggableAddress(String url) {
        return loggable(AgentSignatureConfiguration.shownAddress(url));
    }

    private static boolean isPrintable(int character) {
        switch (Character.getType(character)) {
            case Character.CONTROL:
            case Character.FORMAT:
            case Character.SURROGATE:
            case Character.PRIVATE_USE:
            case Character.UNASSIGNED:
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
                return false;
            case Character.SPACE_SEPARATOR:
                return character == ' ';
            default:
                return true;
        }
    }

    /**
     * Log that a registry could not be read.
     * @param url the registry address
     * @param reason why it could not be read
     */
    void logRegistryFailure(String url, String reason) {
        logRegistry(String.format(
            Locale.ROOT, Messages.LOG_REGISTRY_FETCH_FAILED,
            loggableAddress(url), reason));
    }

    /**
     * Log why the read of a registry ended before every card it lists was
     * fetched.
     * @param url the registry address
     * @param reason why it ended
     */
    void logReadEnded(String url, String reason) {
        logRegistry(String.format(
            Locale.ROOT, Messages.LOG_REGISTRY_READ_ENDED,
            loggableAddress(url), reason));
    }

    /**
     * Log how many of the agent cards a registry lists could not be read,
     * once its read has ended.
     * @param url the registry address
     * @param notRead how many could not be read
     * @param listed how many it lists
     */
    void logCardsNotRead(String url, int notRead, int listed) {
        logRegistry(String.format(
            Locale.ROOT, Messages.LOG_REGISTRY_CARDS_NOT_READ,
            notRead, listed, loggableAddress(url)));
    }

    /**
     * Log a message about a registry, which the operator configured, so it is
     * a warning every time until the element is closed.
     */
    private void logRegistry(String message) {
        if (logger == null) {
            return;
        }
        if (closed == false && logger.isWarnEnabled()) {
            logger.warn(message);
        } else if (closed && logger.isDebugEnabled()) {
            logger.debug(message);
        }
    }

    private void reportMillisecondTimes(
        String url,
        String shown,
        KeyDirectory directory) {
        if (directory.timesWereInMilliseconds() &&
            logger != null &&
            logger.isDebugEnabled()) {
            logger.debug(String.format(
                Locale.ROOT, Messages.LOG_MILLISECOND_KEY_TIMES,
                shown == null ? loggable(url) : shown));
        }
    }

    /**
     * Thrown where a fetch fails for a reason the element gives in words of
     * its own.
     */
    static class FetchException extends IOException {
        private static final long serialVersionUID = 1L;

        FetchException(String message) {
            super(message);
        }
    }

    /**
     * Thrown where a fetch is never made, because a bound on the threads it
     * needs is full or its host name lookup didn't finish in time, or where
     * another fetch took its place.
     */
    static final class NotStartedException extends FetchException {
        private static final long serialVersionUID = 1L;

        /** Whether the lookup was tried and ran out of time. */
        private final boolean timedOut;

        NotStartedException(String message, boolean timedOut) {
            super(message);
            this.timedOut = timedOut;
        }
    }

    /** The reason given for an address the element may not fetch. */
    static final String REFUSED = "the address may not be fetched";

    /**
     * Thrown where no address the host gives may be connected to.
     */
    static final class RefusedAddressException extends FetchException {
        private static final long serialVersionUID = 1L;

        RefusedAddressException() {
            super(REFUSED);
        }
    }

    /**
     * Thrown where a fetch has run out of time before a request is made.
     */
    static final class FetchTimeoutException extends FetchException {
        private static final long serialVersionUID = 1L;

        FetchTimeoutException() {
            super("the fetch took longer than the time limit");
        }
    }

    /**
     * Why a fetch failed. Where the log shows the address in a form of its
     * own, an error the element didn't write the message of is given by its
     * type.
     */
    private static String describe(
        Exception exception,
        String shown,
        Deadline deadline) {
        if (deadline.isEnded()) {
            return PLACE_TAKEN;
        }
        if (deadline.passed()) {
            return "the fetch took longer than the time limit";
        }
        return exception.getMessage() == null ||
            (shown != null && exception instanceof FetchException == false) ?
            exception.getClass().getSimpleName() :
            loggable(exception.getMessage());
    }

    private static String join(List<String> values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(value);
        }
        return builder.toString();
    }

    /**
     * Resolves the covered components of the signature a key directory
     * response carries over itself. The '@authority;req' component refers
     * to the request this element sent, and the other components are
     * response headers.
     */
    private static final class ResponseComponentResolver
        implements ComponentResolver {
        private final String authority;
        private final HeaderSource headers;

        ResponseComponentResolver(String url, HeaderSource headers) {
            String value = null;
            try {
                URI uri = new URI(url);
                if (uri.getHost() != null) {
                    value = SignatureBase.buildAuthority(
                        uri.getHost() + (uri.getPort() < 0 ? "" :
                            ":" + uri.getPort()),
                        uri.getScheme());
                }
            } catch (URISyntaxException e) {
                value = null;
            }
            this.authority = value;
            this.headers = headers;
        }

        @Override
        public String tryResolve(String name, SfItem component) {
            // The strict, byte sequence and trailer forms, and a named
            // member of a dictionary header, would need the value read or
            // serialized again, which this resolver does not do.
            if ((component.tryGetParameter("sf") != null) ||
                (component.tryGetParameter("bs") != null) ||
                (component.tryGetParameter("tr") != null) ||
                (component.tryGetParameter("key") != null)) {
                return null;
            }
            if ("@authority".equals(name)) {
                // The directory draft has the response signature cover the
                // authority of the request, written ';req'.
                if (component.tryGetParameter("req") == null) {
                    return null;
                }
                return authority;
            }
            if (name.length() > 0 && name.charAt(0) == '@') {
                return null;
            }
            if (component.tryGetParameter("req") != null) {
                // A request header, which this element does not carry back
                // from the request it sent.
                return null;
            }
            String value = headers.get(name);
            return value == null ? null : SignatureBase.trim(value);
        }
    }
}
