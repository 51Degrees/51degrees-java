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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** A DNS server on this computer that answers as a test tells it to. */
final class TestDnsServer implements AutoCloseable {

    /** What to answer a question with. */
    interface Answer {
        /**
         * @param name the name asked for
         * @param type the record type asked for
         * @param query the message that asked
         * @return the message to send back, or null for none
         */
        byte[] to(String name, int type, byte[] query) throws IOException;
    }

    final AtomicInteger asked = new AtomicInteger();
    private final DatagramSocket socket;

    TestDnsServer(Answer answer) throws IOException {
        socket = new DatagramSocket(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        Thread thread = new Thread(() -> {
            byte[] buffer = new byte[4096];
            while (socket.isClosed() == false) {
                try {
                    DatagramPacket packet = new DatagramPacket(
                        buffer, buffer.length);
                    socket.receive(packet);
                    byte[] query = Arrays.copyOf(buffer, packet.getLength());
                    asked.incrementAndGet();
                    byte[] sent = answer.to(
                        name(query), query[query.length - 3], query);
                    if (sent != null) {
                        socket.send(new DatagramPacket(
                            sent, sent.length, packet.getSocketAddress()));
                    }
                } catch (IOException e) {
                    // Closed, or the client has gone.
                }
            }
        }, "test-dns");
        thread.setDaemon(true);
        thread.start();
    }

    InetSocketAddress getAddress() {
        return (InetSocketAddress) socket.getLocalSocketAddress();
    }

    @Override
    public void close() {
        socket.close();
    }

    private static String name(byte[] query) {
        StringBuilder name = new StringBuilder();
        for (int i = 12; query[i] != 0; i += query[i] + 1) {
            name.append(name.length() == 0 ? "" : ".").append(new String(
                query, i + 1, query[i], StandardCharsets.US_ASCII));
        }
        return name.toString();
    }

    /** An answer with the given code and records. */
    static byte[] answer(byte[] query, int code, byte[]... records)
        throws IOException {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        sent.write(query);
        for (byte[] record : records) {
            sent.write(record);
        }
        byte[] all = sent.toByteArray();
        all[2] |= (byte) 0x80;
        all[3] = (byte) code;
        all[7] = (byte) records.length;
        return all;
    }

    /** A record of the name asked for. */
    static byte[] record(int type, byte[] data) throws IOException {
        return record(new byte[]{(byte) 0xC0, 12}, type, data);
    }

    static byte[] record(byte[] owner, int type, byte[] data)
        throws IOException {
        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(owner);
        record.write(new byte[]{
            0, (byte) type, 0, 1, 0, 0, 0, 60, 0, (byte) data.length});
        record.write(data);
        return record.toByteArray();
    }
}
