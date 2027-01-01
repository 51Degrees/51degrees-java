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

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ProtocolException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A connection that makes one GET request over HTTP/1.1 (RFC 9112) to an
 * address its socket factory holds, which {@link DirectLookup} found. It
 * follows no redirect, and the certificate must
 * be for the host of the URL.
 */
final class DirectConnection extends HttpsURLConnection {

    /**
     * The most bytes read before the body starts, and in the lines that give
     * the lengths of its parts.
     */
    private static final int LONGEST_HEAD = 65536;

    /** Closed from another thread where the fetch ends first. */
    private volatile SSLSocket socket;
    private InputStream body;
    private int headLeft = LONGEST_HEAD;
    private final Map<String, List<String>> fields = new LinkedHashMap<>();

    DirectConnection(URL url) {
        super(url);
    }

    @Override
    public void connect() throws IOException {
        if (connected) {
            return;
        }
        int port = url.getPort() < 0 ? url.getDefaultPort() : url.getPort();
        // The factory connects to the address it holds, and closes the
        // socket where the fetch ends first.
        socket = (SSLSocket) getSSLSocketFactory().createSocket(
            url.getHost(), port);
        connected = true;
        socket.setSoTimeout(getReadTimeout());
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        socket.startHandshake();
    }

    private void send() throws IOException {
        if (body != null) {
            return;
        }
        // Made before the connection is, as the properties can't be read
        // after it, and so that nothing is sent where it can't be made.
        String head = head();
        connect();
        socket.getOutputStream().write(
            head.getBytes(StandardCharsets.US_ASCII));
        InputStream stream = new BufferedInputStream(socket.getInputStream());
        do {
            readHead(stream);
            // One from 100 to 199 comes before the response itself.
        } while (responseCode / 100 == 1);
        body = bodyOf(stream);
    }

    /** The request, which has no body. */
    private String head() throws IOException {
        String file = url.getFile();
        String host = url.getHost();
        if (url.getPort() >= 0 && url.getPort() != url.getDefaultPort()) {
            host += ":" + url.getPort();
        }
        if (file.indexOf(' ') >= 0) {
            throw new ProtocolException("the address holds a space");
        }
        StringBuilder head = new StringBuilder("GET ")
            .append(printable(file.startsWith("/") ? file : "/" + file))
            .append(" HTTP/1.1\r\nHost: ").append(printable(host))
            .append("\r\nConnection: close\r\n");
        for (Map.Entry<String, List<String>> property :
            getRequestProperties().entrySet()) {
            for (String value : property.getValue()) {
                head.append(printable(property.getKey())).append(": ")
                    .append(printable(value)).append("\r\n");
            }
        }
        return head.append("\r\n").toString();
    }

    private static String printable(String text) throws IOException {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < ' ' || text.charAt(i) > '~') {
                throw new ProtocolException(
                    "the request holds a character it can't");
            }
        }
        return text;
    }

    private void readHead(InputStream stream) throws IOException {
        fields.clear();
        String status = readLine(stream);
        String[] parts = status.split(" ", 3);
        if (parts.length < 2 || parts[0].startsWith("HTTP/1.") == false ||
            parts[1].matches("[1-9][0-9]{2}") == false) {
            throw new ProtocolException("the response has no status line");
        }
        responseCode = Integer.parseInt(parts[1]);
        responseMessage = parts.length == 3 ? parts[2] : null;
        String line;
        while ((line = readLine(stream)).isEmpty() == false) {
            int colon = line.indexOf(':');
            if (colon <= 0 || line.charAt(0) <= ' ' ||
                line.charAt(colon - 1) <= ' ') {
                throw new ProtocolException("a header can't be read");
            }
            fields.computeIfAbsent(
                line.substring(0, colon).toLowerCase(Locale.ROOT),
                name -> new ArrayList<>()).add(
                    line.substring(colon + 1).trim());
        }
    }

    /** Read a line, without what ends it. */
    private String readLine(InputStream stream) throws IOException {
        StringBuilder line = new StringBuilder();
        while (true) {
            int next = stream.read();
            if (next < 0) {
                throw new EOFException("the response ended early");
            }
            if (--headLeft < 0) {
                throw new ProtocolException("the headers are too long");
            }
            if (next == '\n') {
                int end = line.length() - 1;
                if (end >= 0 && line.charAt(end) == '\r') {
                    line.setLength(end);
                }
                return line.toString();
            }
            line.append((char) next);
        }
    }

    private InputStream bodyOf(InputStream stream) throws IOException {
        List<String> encodings = fields.get("transfer-encoding");
        if (encodings != null) {
            if (encodings.size() != 1 ||
                "chunked".equalsIgnoreCase(encodings.get(0)) == false) {
                throw new ProtocolException(
                    "the transfer encoding isn't supported");
            }
            // The length is that of the parts, whatever else is declared.
            fields.remove("content-length");
            headLeft = LONGEST_HEAD;
            return new Body(stream, 0, true);
        }
        List<String> lengths = fields.get("content-length");
        if (lengths == null) {
            return stream;
        }
        String length = lengths.get(0);
        for (String other : lengths) {
            if (other.equals(length) == false ||
                other.matches("[0-9]{1,18}") == false) {
                throw new ProtocolException("the length can't be read");
            }
        }
        return new Body(stream, Long.parseLong(length), false);
    }

    /** A body whose end is known from a length, or from that of its parts. */
    private final class Body extends InputStream {
        private final InputStream stream;
        private final boolean parts;
        /** What is left of the body, or of the part being read. */
        private long left;
        private boolean first = true;
        private boolean ended = false;

        Body(InputStream stream, long left, boolean parts) {
            this.stream = stream;
            this.left = left;
            this.parts = parts;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] to, int offset, int length)
            throws IOException {
            if (length == 0) {
                return 0;
            }
            if (left == 0 && parts && ended == false) {
                left = nextPart();
            }
            if (left == 0) {
                ended = true;
                return -1;
            }
            int read = stream.read(to, offset, (int) Math.min(length, left));
            if (read < 0) {
                throw new EOFException("the response ended early");
            }
            left -= read;
            return read;
        }

        private long nextPart() throws IOException {
            if (first == false && readLine(stream).isEmpty() == false) {
                throw new ProtocolException("a part of the body is damaged");
            }
            first = false;
            String size = readLine(stream).split(";", 2)[0].trim();
            if (size.matches("[0-9a-fA-F]{1,15}") == false) {
                throw new ProtocolException("a part of the body is damaged");
            }
            return Long.parseLong(size, 16);
        }

        @Override
        public void close() throws IOException {
            stream.close();
        }
    }

    @Override
    public int getResponseCode() throws IOException {
        send();
        return responseCode;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        send();
        return body;
    }

    /** @return the headers with their names in lower case */
    @Override
    public Map<String, List<String>> getHeaderFields() {
        return fields;
    }

    @Override
    public String getHeaderField(String name) {
        List<String> values = name == null ?
            null : fields.get(name.toLowerCase(Locale.ROOT));
        return values == null ? null : values.get(values.size() - 1);
    }

    @Override
    public void disconnect() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException e) {
                // Nothing more can be done with it.
            }
        }
    }

    @Override
    public boolean usingProxy() {
        return false;
    }

    @Override
    public String getCipherSuite() {
        return open().getSession().getCipherSuite();
    }

    @Override
    public Certificate[] getLocalCertificates() {
        return open().getSession().getLocalCertificates();
    }

    @Override
    public Certificate[] getServerCertificates()
        throws SSLPeerUnverifiedException {
        return open().getSession().getPeerCertificates();
    }

    private SSLSocket open() {
        if (socket == null) {
            throw new IllegalStateException("the connection isn't open");
        }
        return socket;
    }
}
