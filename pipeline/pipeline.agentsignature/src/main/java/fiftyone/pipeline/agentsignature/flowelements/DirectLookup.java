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

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.directory.InitialDirContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.IDN;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Looks a host name up by asking the computer's DNS servers for it over UDP
 * (RFC 1035). It runs on the caller's thread, and reads no hosts file and adds
 * no search domain.
 */
final class DirectLookup {

    /** The record types asked for, being A and AAAA. */
    private static final int[] TYPES = {1, 28};
    private static final int CNAME = 5;
    /** The class of every record read, being IN. */
    private static final int INTERNET = 1;
    /** How long one server has before the next one is asked. */
    private static final long SERVER_MILLIS = 1000;
    /** How long the other address family has once one has addresses. */
    private static final long OTHER_MILLIS = 100;
    /** How long the computer's DNS servers are held before a new read. */
    private static final long SERVERS_MILLIS = 60000;
    /** The same where there were none. */
    private static final long NO_SERVERS_MILLIS = 1000;
    /** How many errors one server gives before it isn't asked again. */
    private static final int MOST_ERRORS = 2;
    /** What asking a server gives where it had an error or can't be reached. */
    private static final InetAddress[] ERROR = new InetAddress[0];
    private static final int LONGEST_MESSAGE = 4096;
    private static final int LONGEST_NAME = 253;
    private static final int LONGEST_LABEL = 63;
    /** How many addresses of one type are read. */
    private static final int MOST_ADDRESSES = 8;

    private final SecureRandom random = new SecureRandom();
    private final Supplier<List<InetSocketAddress>> source;
    private List<InetSocketAddress> servers;
    private long serversRead;

    /** @param source gives the DNS servers to ask, in order */
    DirectLookup(Supplier<List<InetSocketAddress>> source) {
        this.source = source;
    }

    /**
     * Look a name up.
     * @param host the host name
     * @param deadline when the lookup must end, which also ends it early
     * @return the addresses, at least one, with IPv4 ones first
     * @throws IOException where no address was given in time
     */
    InetAddress[] resolve(String host, DirectoryFetcher.Deadline deadline)
        throws IOException {
        byte[] name = encode(host);
        List<InetSocketAddress> all = getServers();
        if (name == null || all.isEmpty()) {
            throw notFound();
        }
        // What the lookup waits on now.
        AtomicReference<DatagramSocket> current = new AtomicReference<>();
        deadline.whenEnded(() -> {
            DatagramSocket socket = current.get();
            if (socket != null) {
                socket.close();
            }
        });
        int[] errors = new int[all.size()];
        int left = errors.length;
        for (int i = 0; deadline.passed() == false; i++) {
            // Each has another turn after the last, as a message can be lost.
            int turn = i % errors.length;
            if (errors[turn] == MOST_ERRORS) {
                continue;
            }
            InetAddress[] found = ask(
                all.get(turn), name, host, deadline, current);
            if (found == ERROR) {
                errors[turn]++;
                if (errors[turn] == MOST_ERRORS) {
                    left--;
                }
                if (left == 0 && deadline.passed() == false) {
                    throw new DirectoryFetcher.NotStartedException(
                        "the computer's DNS servers gave an error", false);
                }
                pause(Math.min(OTHER_MILLIS, deadline.remainingMillis()));
            } else if (found != null) {
                if (found.length == 0) {
                    throw notFound();
                }
                return found;
            }
        }
        throw deadline.isEnded() ?
            new DirectoryFetcher.NotStartedException(
                DirectoryFetcher.PLACE_TAKEN, false) :
            new DirectoryFetcher.NotStartedException(
                "the host name lookup took longer than the time limit", true);
    }

    /**
     * Ask one server.
     * @return the addresses, none where the name has none, {@link #ERROR}, or
     * null where the server gave no answer in its time
     */
    private InetAddress[] ask(
        InetSocketAddress server,
        byte[] name,
        String host,
        DirectoryFetcher.Deadline deadline,
        AtomicReference<DatagramSocket> current) {
        long start = System.nanoTime();
        long limit = Math.min(SERVER_MILLIS, deadline.remainingMillis());
        int[] ids = {random.nextInt(65536), 0};
        ids[1] = ids[0] ^ (1 + random.nextInt(65535));
        List<List<InetAddress>> found = new ArrayList<>(
            Arrays.asList(null, null));
        // The port is chosen by the operating system for each lookup, and
        // the socket takes messages only from the server it is connected to.
        try (DatagramSocket socket = new DatagramSocket()) {
            current.set(socket);
            if (deadline.isEnded()) {
                return null;
            }
            socket.connect(server);
            for (int i = 0; i < TYPES.length; i++) {
                byte[] query = query(ids[i], name, TYPES[i]);
                socket.send(new DatagramPacket(query, query.length));
            }
            byte[] buffer = new byte[LONGEST_MESSAGE];
            boolean refused = false;
            for (int answers = 0; answers < TYPES.length;) {
                long left = limit - TimeUnit.NANOSECONDS.toMillis(
                    System.nanoTime() - start);
                if (left <= 0) {
                    break;
                }
                socket.setSoTimeout((int) left);
                DatagramPacket packet = new DatagramPacket(
                    buffer, buffer.length);
                socket.receive(packet);
                Message message = new Message(buffer, packet.getLength());
                for (int i = 0; i < TYPES.length; i++) {
                    if (found.get(i) == null &&
                        message.answers(ids[i], name, TYPES[i])) {
                        List<InetAddress> addresses =
                            message.addresses(host, TYPES[i]);
                        refused |= addresses == null;
                        found.set(i, addresses == null ?
                            new ArrayList<>() : addresses);
                        answers++;
                        if (found.get(i).isEmpty() == false) {
                            limit = Math.min(limit, OTHER_MILLIS +
                                TimeUnit.NANOSECONDS.toMillis(
                                    System.nanoTime() - start));
                        }
                    }
                }
            }
            InetAddress[] both = both(found);
            return both.length > 0 ||
                (refused == false && found.contains(null) == false) ?
                both : refused ? ERROR : null;
        } catch (SocketTimeoutException e) {
            InetAddress[] both = both(found);
            return both.length > 0 ? both : null;
        } catch (IOException | RuntimeException e) {
            return ERROR;
        }
    }

    private static void pause(long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DirectoryFetcher.FetchException(
                "the fetch was interrupted");
        }
    }

    private static InetAddress[] both(List<List<InetAddress>> found) {
        List<InetAddress> both = new ArrayList<>();
        for (List<InetAddress> addresses : found) {
            if (addresses != null) {
                both.addAll(addresses);
            }
        }
        return both.toArray(new InetAddress[0]);
    }

    /** Not remembered, as Java's lookup may know a name that DNS doesn't. */
    private static IOException notFound() {
        return new DirectoryFetcher.NotStartedException(
            "the host name has no address in DNS", false);
    }

    private synchronized List<InetSocketAddress> getServers() {
        long now = System.nanoTime();
        if (servers == null || now - serversRead >
            TimeUnit.MILLISECONDS.toNanos(
                servers.isEmpty() ? NO_SERVERS_MILLIS : SERVERS_MILLIS)) {
            servers = source.get();
            serversRead = now;
        }
        return servers;
    }

    /**
     * The DNS servers the computer is set to use, which Java's DNS provider
     * gives as the address of a context made with none.
     * @return the servers, or none where they can't be had
     */
    static List<InetSocketAddress> platformServers() {
        try {
            return Naming.servers();
        } catch (Exception | LinkageError e) {
            // There are none to ask, so the lookup gives no address.
            return new ArrayList<>();
        }
    }

    /**
     * Reads the DNS servers. A class of its own, as a Java runtime can be made
     * without the module it needs.
     */
    private static final class Naming {

        static List<InetSocketAddress> servers() throws NamingException {
            Hashtable<String, String> settings = new Hashtable<>();
            settings.put(Context.INITIAL_CONTEXT_FACTORY,
                "com.sun.jndi.dns.DnsContextFactory");
            settings.put(Context.PROVIDER_URL, "dns:");
            List<InetSocketAddress> servers = new ArrayList<>();
            InitialDirContext context = new InitialDirContext(settings);
            try {
                Object urls = context.getEnvironment().get(
                    Context.PROVIDER_URL);
                for (String url : String.valueOf(urls).trim().split("\\s+")) {
                    InetSocketAddress server = DirectLookup.server(url);
                    if (server != null) {
                        servers.add(server);
                    }
                }
            } finally {
                context.close();
            }
            return servers;
        }
    }

    /** @return the server a dns: address names, or null */
    static InetSocketAddress server(String url) {
        try {
            URI uri = new URI(url);
            InetAddress address = uri.getHost() == null ? null :
                DirectoryFetcher.parseLiteral(uri.getHost());
            return address == null || address.isAnyLocalAddress() ?
                null : new InetSocketAddress(
                address, uri.getPort() < 0 ? 53 : uri.getPort());
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    /**
     * @return the name as a DNS message has it, or null where it isn't a
     * full name that DNS can hold
     */
    static byte[] encode(String host) {
        String name;
        try {
            name = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED)
                .toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        String[] labels = name.split("\\.", -1);
        if (name.length() > LONGEST_NAME || labels.length < 2) {
            return null;
        }
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        for (String label : labels) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            if (bytes.length == 0 || bytes.length > LONGEST_LABEL) {
                return null;
            }
            encoded.write(bytes.length);
            encoded.write(bytes, 0, bytes.length);
        }
        encoded.write(0);
        return encoded.toByteArray();
    }

    /** One question, with recursion asked for. */
    private static byte[] query(int id, byte[] name, int type) {
        byte[] query = new byte[12 + name.length + 4];
        query[0] = (byte) (id >> 8);
        query[1] = (byte) id;
        query[2] = 1;
        query[5] = 1;
        System.arraycopy(name, 0, query, 12, name.length);
        query[12 + name.length + 1] = (byte) type;
        query[12 + name.length + 3] = INTERNET;
        return query;
    }

    /** A message a server sent, which can hold anything. */
    private static final class Message {
        private final byte[] bytes;
        private final int length;
        /** Where the next read starts. */
        private int at;

        Message(byte[] bytes, int length) {
            this.bytes = bytes;
            this.length = length;
        }

        /** Whether it answers the question that was asked. */
        boolean answers(int id, byte[] name, int type) {
            int end = 12 + name.length;
            if (length < end + 4 || number(0) != id ||
                (bytes[2] & 0x80) == 0 || number(4) != 1 ||
                number(end) != type || number(end + 2) != INTERNET) {
                return false;
            }
            for (int i = 0; i < name.length; i++) {
                if (lower(bytes[12 + i]) != name[i]) {
                    return false;
                }
            }
            at = end + 4;
            return true;
        }

        /**
         * Read the addresses of the name asked for, or of the name it is an
         * alias of. Called once {@link #answers} has given true.
         * @return the addresses, or null where the server gave an error
         * other than that there is no such name
         */
        List<InetAddress> addresses(String host, int type)
            throws IOException {
            int code = bytes[3] & 0x0F;
            if (code != 0) {
                return code == 3 ? new ArrayList<>() : null;
            }
            List<InetAddress> found = new ArrayList<>();
            Set<String> names = new HashSet<>();
            names.add(nameAt(12));
            int size = type == TYPES[0] ? 4 : 16;
            for (int i = number(6); i > 0 && at < length; i--) {
                String owner = nameAt(at);
                skipName();
                if (at + 10 > length) {
                    break;
                }
                int recordType = number(at);
                int recordClass = number(at + 2);
                int recordLength = number(at + 8);
                at += 10;
                if (owner == null || at + recordLength > length) {
                    break;
                }
                if (recordClass == INTERNET && names.contains(owner)) {
                    if (recordType == CNAME) {
                        names.add(nameAt(at));
                    } else if (recordType == type &&
                        recordLength == size &&
                        found.size() < MOST_ADDRESSES) {
                        found.add(InetAddress.getByAddress(host,
                            Arrays.copyOfRange(bytes, at, at + size)));
                    }
                }
                at += recordLength;
            }
            // One cut short gives no answer unless it holds an address.
            return found.isEmpty() && (bytes[2] & 2) != 0 ? null : found;
        }

        private int number(int index) {
            return (bytes[index] & 0xFF) << 8 | bytes[index + 1] & 0xFF;
        }

        private static byte lower(byte value) {
            return value >= 'A' && value <= 'Z' ? (byte) (value + 32) : value;
        }

        /** @return the name at the index, or null where it can't be read */
        private String nameAt(int index) {
            StringBuilder name = new StringBuilder();
            // A name is at most 255 bytes, so more steps than that go round
            // in a circle.
            for (int steps = 0; steps < 256 && index < length; steps++) {
                int size = bytes[index] & 0xFF;
                if (size == 0) {
                    return name.toString();
                }
                if (size >= 0xC0) {
                    if (index + 1 >= length) {
                        return null;
                    }
                    index = number(index) & 0x3FFF;
                } else if (size > LONGEST_LABEL ||
                    index + size >= length || name.length() > LONGEST_NAME) {
                    return null;
                } else {
                    for (int i = 1; i <= size; i++) {
                        name.append((char) (lower(bytes[index + i]) & 0xFF));
                    }
                    name.append('.');
                    index += size + 1;
                }
            }
            return null;
        }

        private void skipName() {
            while (at < length) {
                int size = bytes[at] & 0xFF;
                if (size >= 0xC0) {
                    at += 2;
                    return;
                }
                at += size + 1;
                if (size == 0) {
                    return;
                }
            }
        }
    }
}
