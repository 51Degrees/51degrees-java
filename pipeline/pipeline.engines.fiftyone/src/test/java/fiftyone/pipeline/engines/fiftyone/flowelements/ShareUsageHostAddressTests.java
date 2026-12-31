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


package fiftyone.pipeline.engines.fiftyone.flowelements;

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.DataUploader;
import fiftyone.pipeline.engines.trackers.Tracker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static fiftyone.pipeline.core.Constants.EVIDENCE_CLIENTIP_KEY;
import static fiftyone.pipeline.core.Constants.EVIDENCE_HEADER_USERAGENT_KEY;
import static fiftyone.pipeline.engines.Constants.DEFAULT_SESSION_COOKIE_NAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The element writes the address of the server it runs on to the first
 * record, with the values that don't change. Finding that address can fail,
 * for example on a server with no route out, where Java 21 throws an
 * UncheckedIOException. The record is then sent with the address left empty.
 */
public class ShareUsageHostAddressTests {

    /** Keeps each message the element sends apart from the others. */
    private static class Uploader implements DataUploader {
        final List<ByteArrayOutputStream> messages = new ArrayList<>();

        @Override
        public OutputStream getOutputStream() {
            ByteArrayOutputStream message = new ByteArrayOutputStream();
            messages.add(message);
            return message;
        }

        @Override
        public int getResponseCode() {
            return 200;
        }
    }

    private final List<Pipeline> pipelines = new ArrayList<>();

    @AfterEach
    public void cleanUp() throws Exception {
        for (Pipeline pipeline : pipelines) {
            pipeline.close();
        }
    }

    /**
     * Processes one request with an element whose address lookup is the one
     * given, and returns the Device element of the one message it sends.
     */
    private Element sendFirstRecord(ShareUsageBase.HostAddressFinder finder)
        throws Exception {
        Tracker tracker = new Tracker() {
            @Override
            public boolean track(FlowData flowData) {
                return true;
            }
        };
        ShareUsageElement element = new ShareUsageElement(
            LoggerFactory.getLogger(ShareUsageElement.class),
            1,
            1,
            2,
            100,
            100,
            1,
            false,
            "http://51Degrees.com/test",
            new ArrayList<String>(),
            new ArrayList<String>(),
            new ArrayList<Map.Entry<String, String>>(),
            DEFAULT_SESSION_COOKIE_NAME,
            tracker);
        Uploader uploader = new Uploader();
        element.dataUploader = uploader;
        element.hostAddressFinder = finder;
        element.packageFinder = classes -> {
            TreeMap<String, String> packages = new TreeMap<>();
            packages.put("com.51degrees:pipeline.engines.fiftyone", "4.5.0");
            return packages;
        };
        Pipeline pipeline = new PipelineBuilder()
            .addFlowElement(new SequenceElement(
                LoggerFactory.getLogger(SequenceElement.class)))
            .addFlowElement(element)
            .build();
        pipelines.add(pipeline);

        Map<String, Object> evidence = new HashMap<>();
        evidence.put(EVIDENCE_HEADER_USERAGENT_KEY, "Mozilla/5.0");
        evidence.put(EVIDENCE_CLIENTIP_KEY, "192.0.2.1");
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence(evidence);
            data.process();
            assertNotNull(element.getSendDataFuture());
            element.getSendDataFuture().get();
        }
        assertEquals(1, uploader.messages.size(),
            "The first request's record is sent");
        Document doc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(
                uploader.messages.get(0).toByteArray()));
        NodeList devices = doc.getElementsByTagName("Device");
        assertEquals(1, devices.getLength(), "One record in the message");
        return (Element) devices.item(0);
    }

    private static String text(Element device, String name) {
        NodeList found = device.getElementsByTagName(name);
        assertEquals(1, found.getLength(), name + " is written once");
        return found.item(0).getTextContent();
    }

    /** The record carries the values written with the address. */
    private static void assertFirstRecord(Element device) {
        for (String name : new String[] {
            "Version", "Product", "Language", "LanguageVersion", "Platform"}) {
            assertEquals(1, device.getElementsByTagName(name).getLength(),
                name + " is written to the first record");
        }
    }

    @Test
    public void TheAddressFound_IsWritten() throws Exception {
        Element device = sendFirstRecord(() -> "192.0.2.10");

        assertFirstRecord(device);
        assertEquals("192.0.2.10", text(device, "ServerIP"));
    }

    /** What Java 21 throws when the server has no route out. */
    @Test
    public void NoRouteOut_UncheckedIOException_StillSendsTheRecord()
        throws Exception {
        Element device = sendFirstRecord(() -> {
            throw new UncheckedIOException(
                new SocketException("Network is unreachable"));
        });

        assertFirstRecord(device);
        assertEquals("", text(device, "ServerIP"));
    }

    /** What Java 8 and 17 throw when the server has no route out. */
    @Test
    public void NoRouteOut_SocketException_StillSendsTheRecord()
        throws Exception {
        Element device = sendFirstRecord(() -> {
            throw new SocketException("Network is unreachable");
        });

        assertFirstRecord(device);
        assertEquals("", text(device, "ServerIP"));
    }

    @Test
    public void AnyOtherFailure_StillSendsTheRecord() throws Exception {
        Element device = sendFirstRecord(() -> {
            throw new SecurityException("Not allowed to open a socket");
        });

        assertFirstRecord(device);
        assertEquals("", text(device, "ServerIP"));
    }
}
