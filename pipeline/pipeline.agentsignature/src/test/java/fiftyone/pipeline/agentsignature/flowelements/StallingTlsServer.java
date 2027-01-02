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

package fiftyone.pipeline.agentsignature.flowelements;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A TLS server on the loopback address. It answers what the test gave it, and
 * stalls on the paths that say so. Its certificate is for cards.test and
 * agent.test, and is made anew for each run.
 */
final class StallingTlsServer implements AutoCloseable {

    /** Sends the headers late, and no body. */
    static final String NO_BODY = "/no-body";
    /** Sends the headers and half of the body late. */
    static final String HALF_BODY = "/half-body";
    /** Sends a byte of the body every 50 ms, and never the last one. */
    static final String TRICKLE = "/trickle";

    private static final String PASSWORD = "changeit";

    private final SSLContext context;
    private final ServerSocket server;
    /** Accepts connections and stalls late in the TLS handshake. */
    private final ServerSocket handshake;
    /** Passes connections on, as an HTTP proxy does. */
    private final ServerSocket proxy;
    private final long delayMillis;
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final Map<String, String[]> answers = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> requests =
        new ConcurrentHashMap<>();
    /** The last request, up to its empty line. */
    volatile String lastHead;
    final AtomicInteger connections = new AtomicInteger();
    final AtomicInteger handshakes = new AtomicInteger();
    final AtomicInteger tunnels = new AtomicInteger();

    /**
     * @param folder where the certificate is written
     * @param delayMillis how long a stalling answer waits before its first
     *                    byte
     */
    StallingTlsServer(File folder, long delayMillis) throws Exception {
        HostNames.answer();
        this.delayMillis = delayMillis;
        this.context = context(new File(folder, "server.jks"));
        InetAddress loopback = InetAddress.getLoopbackAddress();
        server = context.getServerSocketFactory()
            .createServerSocket(0, 50, loopback);
        handshake = new ServerSocket(0, 50, loopback);
        proxy = new ServerSocket(0, 50, loopback);
        accept(server, connections, this::serve);
        accept(handshake, handshakes, this::stallInHandshake);
        accept(proxy, tunnels, this::tunnel);
    }

    /** What is done with a connection. */
    private interface Work {
        void with(Socket socket) throws Exception;
    }

    private static SSLContext context(File file) throws Exception {
        // Java has no public way to make a certificate, so its own tool does.
        Process tool = new ProcessBuilder(
            new File(System.getProperty("java.home"), "bin/keytool").getPath(),
            "-genkeypair", "-alias", "server", "-keyalg", "RSA",
            "-keysize", "2048", "-validity", "30", "-dname", "CN=cards.test",
            "-ext", "san=dns:cards.test,dns:agent.test",
            "-storetype", "JKS", "-keystore", file.getPath(),
            "-storepass", PASSWORD, "-keypass", PASSWORD)
            .redirectErrorStream(true)
            .redirectOutput(new File(file.getPath() + ".log"))
            .start();
        if (tool.waitFor() != 0) {
            throw new IOException("keytool made no certificate");
        }
        KeyStore store = KeyStore.getInstance("JKS");
        try (InputStream in = new FileInputStream(file)) {
            store.load(in, PASSWORD.toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, PASSWORD.toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }

    /** @return a factory that trusts the certificate of this server */
    SSLSocketFactory trusting() {
        return context.getSocketFactory();
    }

    /** Answer a path with a body. */
    void add(String path, String type, String body) {
        answers.put(path, new String[]{type, body});
    }

    /** Answer a path with a whole response, then close the connection. */
    void addResponse(String path, String response) {
        answers.put(path, new String[]{response});
    }

    String url(String host, String path) {
        return "https://" + host + ":" + server.getLocalPort() + path;
    }

    /** @return an address whose TLS handshake stalls */
    String handshakeUrl() {
        return "https://cards.test:" + handshake.getLocalPort() + "/card";
    }

    int getProxyPort() {
        return proxy.getLocalPort();
    }

    int getRequestCount(String path) {
        AtomicInteger count = requests.get(path);
        return count == null ? 0 : count.get();
    }

    private void accept(ServerSocket from, AtomicInteger count, Work work) {
        run(() -> {
            while (true) {
                Socket socket = from.accept();
                open.add(socket);
                count.incrementAndGet();
                run(() -> {
                    try {
                        work.with(socket);
                    } finally {
                        socket.close();
                    }
                });
            }
        });
    }

    /** What a thread of the server does until its sockets are closed. */
    private interface Task {
        void run() throws Exception;
    }

    private static void run(Task task) {
        Thread thread = new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                // The other side, or the test, closed the socket.
            }
        }, "stalling-tls-server");
        thread.setDaemon(true);
        thread.start();
    }

    /** Read up to the empty line, and give the second word, or null. */
    private String target(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (head.toString("ISO-8859-1").endsWith("\r\n\r\n") == false) {
            int next = in.read();
            if (next < 0) {
                return null;
            }
            head.write(next);
        }
        lastHead = head.toString("ISO-8859-1");
        return lastHead.split(" ")[1];
    }

    private void serve(Socket socket) throws Exception {
        InputStream in = socket.getInputStream();
        OutputStream out = socket.getOutputStream();
        String path = target(in);
        while (path != null) {
            requests.computeIfAbsent(path, k -> new AtomicInteger())
                .incrementAndGet();
            String[] answer = answers.get(path);
            if (answer != null && answer.length == 1) {
                write(out, answer[0]);
                socket.close();
                return;
            } else if (answer != null) {
                write(out, answer[0], answer[1].length(), answer[1]);
            } else if (TRICKLE.equals(path)) {
                write(out, "application/json", 1000000, "");
                while (true) {
                    write(out, " ");
                    Thread.sleep(50);
                }
            } else {
                Thread.sleep(delayMillis);
                write(out, "application/json", 100,
                    HALF_BODY.equals(path) ? "{\"client_id\":" : "");
                hold(in);
            }
            path = target(in);
        }
    }

    private static void write(
        OutputStream out,
        String type,
        int length,
        String body) throws IOException {
        write(out, "HTTP/1.1 200 OK\r\nContent-Type: " + type +
            "\r\nKeep-Alive: timeout=60\r\nContent-Length: " + length +
            "\r\n\r\n" + body);
    }

    private static void write(OutputStream out, String text)
        throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void hold(InputStream in) throws IOException {
        while (in.read() >= 0) {
            // Nothing more is sent until the other side closes.
        }
    }

    private void stallInHandshake(Socket socket) throws Exception {
        InputStream in = socket.getInputStream();
        in.read();
        Thread.sleep(delayMillis);
        // The start of a handshake record of 80 bytes.
        socket.getOutputStream().write(new byte[]{22, 3, 3, 0, 80, 2});
        hold(in);
    }

    private void tunnel(Socket socket) throws Exception {
        target(socket.getInputStream());
        try (Socket to = new Socket(
            server.getInetAddress(), server.getLocalPort())) {
            write(socket.getOutputStream(), "HTTP/1.1 200 OK\r\n\r\n");
            run(() -> copy(to, socket));
            copy(socket, to);
        }
    }

    private static void copy(Socket from, Socket to) throws IOException {
        byte[] buffer = new byte[8192];
        InputStream in = from.getInputStream();
        try {
            for (int read = in.read(buffer); read >= 0;
                read = in.read(buffer)) {
                to.getOutputStream().write(buffer, 0, read);
            }
        } finally {
            to.close();
        }
    }

    /** Wait until a path has been asked for the given number of times. */
    void await(String path, int count) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (getRequestCount(path) < count && System.nanoTime() - end < 0) {
            Thread.sleep(5);
        }
        if (getRequestCount(path) < count) {
            throw new AssertionError(path + " was not asked for");
        }
    }

    @Override
    public void close() throws IOException {
        for (ServerSocket socket :
            new ServerSocket[]{server, handshake, proxy}) {
            socket.close();
        }
        for (Socket socket : open) {
            socket.close();
        }
    }
}
