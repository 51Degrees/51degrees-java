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

package fiftyone.pipeline.web;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;

/**
 * Sends one HTTP/2 request without TLS, with the header fields exactly as
 * they are given. An ordinary client would write some of them itself.
 */
final class RawHttp2 {

    private static final int SOCKET_TIMEOUT_MS = 60000;

    private static final int DATA = 0;
    private static final int HEADERS = 1;
    private static final int RESET_STREAM = 3;
    private static final int SETTINGS = 4;
    private static final int GO_AWAY = 7;

    private static final int ACKNOWLEDGED = 1;
    private static final int END_STREAM = 1;
    private static final int END_HEADERS = 4;

    /** The status 200, by its place in RFC 7541 appendix A. */
    private static final int STATUS_200 = 0x88;

    private RawHttp2() {
    }

    /**
     * Sends a request and waits for the end of its response, which has to be
     * a success.
     * @param port the port on the loopback address
     * @param fields the name and value of each field, in order
     * @return false where the server refused the request, or closed the
     * connection without an answer
     */
    static boolean send(int port, String[]... fields) throws IOException {
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        for (String[] field : fields) {
            // A literal field with a new name, which is not indexed.
            block.write(0);
            for (String text : field) {
                byte[] bytes = text.getBytes(StandardCharsets.ISO_8859_1);
                writeLength(block, bytes.length);
                block.write(bytes);
            }
        }
        try (Socket socket = new Socket(
            InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            return isAnswered(socket, block.toByteArray());
        }
    }

    private static boolean isAnswered(Socket socket, byte[] block)
        throws IOException {
        try {
            OutputStream out = socket.getOutputStream();
            out.write("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(
                StandardCharsets.ISO_8859_1));
            write(out, SETTINGS, 0, 0, new byte[0]);
            write(out, HEADERS, END_STREAM | END_HEADERS, 1, block);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            while (true) {
                int start = in.readInt();
                int type = start & 0xff;
                int flags = in.readUnsignedByte();
                in.readInt();
                byte[] payload = new byte[start >>> 8];
                in.readFully(payload);
                if (type == HEADERS && status(payload) != STATUS_200) {
                    throw new IllegalStateException(
                        "The status is not 200, but the field " +
                            Integer.toHexString(status(payload)));
                }
                if (type == SETTINGS && (flags & ACKNOWLEDGED) == 0) {
                    write(out, SETTINGS, ACKNOWLEDGED, 0, new byte[0]);
                } else if (type == RESET_STREAM || type == GO_AWAY) {
                    return false;
                } else if ((type == HEADERS || type == DATA) &&
                    (flags & END_STREAM) != 0) {
                    return true;
                }
            }
        } catch (EOFException | SocketException e) {
            // A server that closes the connection before it has read all that
            // was sent resets it.
            return false;
        }
    }

    /**
     * The first byte of the status, which is the first field. A new size of
     * the table of fields can come before it.
     */
    private static int status(byte[] block) {
        int i = 0;
        while ((block[i] & 0xe0) == 0x20) {
            boolean isLong = (block[i++] & 0x1f) == 0x1f;
            while (isLong && (block[i++] & 0x80) != 0) {
                // The rest of a long size.
            }
        }
        return block[i] & 0xff;
    }

    /** A length as RFC 7541 section 5.1 writes it, with a 7-bit prefix. */
    private static void writeLength(ByteArrayOutputStream block, int length) {
        if (length < 127) {
            block.write(length);
            return;
        }
        block.write(127);
        int rest = length - 127;
        for (; rest >= 128; rest /= 128) {
            block.write(rest % 128 + 128);
        }
        block.write(rest);
    }

    private static void write(
        OutputStream out,
        int type,
        int flags,
        int stream,
        byte[] payload) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(payload.length >>> 16);
        frame.write(payload.length >>> 8);
        frame.write(payload.length);
        frame.write(type);
        frame.write(flags);
        frame.write(new byte[] {0, 0, 0, (byte) stream});
        frame.write(payload);
        out.write(frame.toByteArray());
        out.flush();
    }
}
