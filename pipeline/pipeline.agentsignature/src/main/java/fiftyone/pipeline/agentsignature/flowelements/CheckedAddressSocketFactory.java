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

import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

/**
 * Makes the sockets an HTTPS connection uses for one fetch, so that the
 * connection goes to an address the element has already looked up and
 * checked, and never to whatever the host name gives when the connection
 * is made.
 * <p>
 * {@code HttpsURLConnection} asks for an unconnected socket and connects
 * it to the host and port of the URL. The socket made here connects to the
 * first checked address instead, keeping only the port. TLS then runs over
 * that socket through the factory the connection had before, given the
 * host name, so the server name sent for SNI, the name the certificate is
 * checked against and the Host header all stay the host name of the URL.
 * This works with the direct connection Java 8 and later make for an HTTPS
 * URL, with no change to the client. A connection made through a proxy
 * goes to the proxy instead, so the element's own client opens its
 * connections with no proxy.
 * <p>
 * It also remembers the sockets TLS runs over, a proxy's among them, so that
 * a fetch can be ended at its time limit. Java's own TLS socket waits, when it
 * is closed, for a read that another thread is in. The socket under it does
 * not, and the read ends.
 */
final class CheckedAddressSocketFactory extends SSLSocketFactory {

    private final SSLSocketFactory tls;
    private final List<InetAddress> addresses;
    private final DirectoryFetcher.Deadline deadline;
    /** The sockets under TLS, and the lock for both of these fields. */
    private final List<Socket> sockets = new ArrayList<>();
    private boolean ended = false;

    /**
     * Construct a factory for one fetch.
     * @param tls the factory the connection would otherwise use
     * @param addresses the checked addresses, at least one
     * @param deadline when the fetch must finish
     */
    CheckedAddressSocketFactory(
        SSLSocketFactory tls,
        List<InetAddress> addresses,
        DirectoryFetcher.Deadline deadline) {
        this.tls = tls;
        this.addresses = new ArrayList<>(addresses);
        this.deadline = deadline;
    }

    /** @return the addresses connections are made to */
    List<InetAddress> getAddresses() {
        return addresses;
    }

    /**
     * End the connection by closing the sockets under TLS. It is given no
     * other socket after that.
     */
    void closeSockets() {
        List<Socket> open;
        synchronized (sockets) {
            ended = true;
            open = new ArrayList<>(sockets);
            sockets.clear();
        }
        for (Socket socket : open) {
            close(socket);
        }
    }

    /** Forget the sockets of a connection that has been closed. */
    void forgetSockets() {
        synchronized (sockets) {
            sockets.clear();
        }
    }

    /** @return how many sockets are remembered */
    int getSocketCount() {
        synchronized (sockets) {
            return sockets.size();
        }
    }

    private static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Nothing more can be done with it.
        }
    }

    private Socket remember(Socket socket) throws SocketTimeoutException {
        synchronized (sockets) {
            if (ended == false) {
                sockets.add(socket);
                return socket;
            }
        }
        close(socket);
        throw new SocketTimeoutException(
            "the fetch took longer than the time limit");
    }

    @Override
    public Socket createSocket() throws IOException {
        return remember(new CheckedSocket());
    }

    @Override
    public Socket createSocket(Socket socket, String host, int port,
        boolean autoClose) throws IOException {
        if (socket instanceof CheckedSocket == false) {
            // The socket of a proxy, which was not made here.
            remember(socket);
        }
        return tls.createSocket(socket, host, port, autoClose);
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return layer(host, port);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost,
        int localPort) throws IOException {
        return layer(host, port);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return layer(host.getHostName(), port);
    }

    @Override
    public Socket createSocket(InetAddress address, int port,
        InetAddress localAddress, int localPort) throws IOException {
        return layer(address.getHostName(), port);
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return tls.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return tls.getSupportedCipherSuites();
    }

    private Socket layer(String host, int port) throws IOException {
        Socket socket = createSocket();
        socket.connect(InetSocketAddress.createUnresolved(host, port),
            (int) Math.min(deadline.remainingMillis(), Integer.MAX_VALUE));
        return tls.createSocket(socket, host, port, true);
    }

    /**
     * A socket that connects to the first checked address, whatever
     * address it is asked to connect to, keeping the port it was given.
     * Where that connection fails, the fetch opens a new connection to the
     * next checked address.
     */
    private final class CheckedSocket extends Socket {

        @Override
        public void connect(SocketAddress endpoint) throws IOException {
            connect(endpoint, 0);
        }

        @Override
        public void connect(SocketAddress endpoint, int timeout)
            throws IOException {
            if (endpoint instanceof InetSocketAddress == false) {
                throw new IOException(
                    "the address could not be connected to");
            }
            if (deadline.passed()) {
                throw new SocketTimeoutException(
                    "the fetch took longer than the time limit");
            }
            // Each address still to try gets an equal share of the time
            // left, so an address that never answers leaves time for the
            // next one.
            long share = Math.max(1, deadline.remainingMillis() /
                addresses.size());
            int limit = (int) Math.min(share, Integer.MAX_VALUE);
            if (timeout > 0) {
                limit = Math.min(limit, timeout);
            }
            try {
                super.connect(new InetSocketAddress(
                    addresses.get(0),
                    ((InetSocketAddress) endpoint).getPort()), limit);
            } catch (SocketTimeoutException e) {
                // Reported as a connection that failed, so the fetch moves
                // on to the next checked address.
                ConnectException failed = new ConnectException(
                    "the address took no connection in its share of the " +
                    "time limit");
                failed.initCause(e);
                throw failed;
            }
        }
    }
}
