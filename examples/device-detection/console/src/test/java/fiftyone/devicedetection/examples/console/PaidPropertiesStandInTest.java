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

package fiftyone.devicedetection.examples.console;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.DataFileHelper;
import fiftyone.devicedetection.examples.shared.ExampleProcess;
import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the cloud examples that ask for paid properties against a stand-in
 * for the cloud service, once with a free resource key and once with a key
 * that has the paid properties. With the free key each example should say
 * which properties need a paid resource key and link to the contact page,
 * tagged with the example, before its Find out more section. With the paid
 * key it should say neither.
 */
public class PaidPropertiesStandInTest {

    /**
     * The variable the cloud request engine reads its endpoint from.
     */
    private static final String CLOUD_ENDPOINT = "_51DEGREES_CLOUD_ENDPOINT";

    /**
     * A value the examples accept as a resource key, which the stand-in
     * does not check.
     */
    private static final String RESOURCE_KEY = "standInResourceKey000000";

    private static final String NOTE =
        " not in the Resource Key in use. ";

    private volatile byte[] properties;

    /**
     * How many more requests for the key's list of properties to answer
     * with 503, as a cloud service that is briefly unavailable does.
     */
    private final AtomicInteger propertiesFailures = new AtomicInteger();

    private volatile byte[] lookup;

    private HttpServer cloud;

    @Before
    public void startCloud() throws Exception {
        byte[] evidenceKeys = fixture("evidencekeys.json");
        cloud = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        cloud.createContext("/", exchange -> {
            try (InputStream body = exchange.getRequestBody()) {
                byte[] buffer = new byte[4096];
                while (body.read(buffer) >= 0) {
                    // Read the whole request before answering.
                }
            }
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("accessibleproperties")) {
                if (propertiesFailures.getAndUpdate(
                        failures -> Math.max(0, failures - 1)) > 0) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                } else {
                    answer(exchange, properties);
                }
            } else if (path.endsWith("evidencekeys")) {
                answer(exchange, evidenceKeys);
            } else if (path.endsWith("json")) {
                answer(exchange, lookup);
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        cloud.start();
    }

    @After
    public void stopCloud() {
        cloud.stop(0);
    }

    private static void answer(HttpExchange exchange, byte[] body)
        throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream input =
                 PaidPropertiesStandInTest.class.getResourceAsStream(name)) {
            if (input == null) {
                throw new IOException(
                    "The fixture " + name + " should be a resource.");
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                bytes.write(buffer, 0, read);
            }
            return bytes.toByteArray();
        }
    }

    /**
     * Runs the example's main method in its own process, with a resource
     * key and the stand-in as its cloud service, and checks it ended
     * normally with its Find out more section.
     */
    private String run(Class<?> example, boolean paid) throws Exception {
        String tier = paid ? "paid" : "free";
        properties = fixture("accessibleproperties-" + tier + ".json");
        lookup = fixture("json-" + tier + ".json");
        Map<String, String> environment = new HashMap<>();
        environment.put(KeyHelper.RESOURCE_KEY_VARIABLE, RESOURCE_KEY);
        environment.put(CLOUD_ENDPOINT, "http://" +
            cloud.getAddress().getHostString() + ":" +
            cloud.getAddress().getPort() + "/api/v4/");
        ExampleProcess.Result result =
            ExampleProcess.runWith(example, environment);
        String output = result.output;
        System.out.println(output);
        assertEquals(example.getSimpleName() +
                " should end with exit code 0.\n" + output,
            0, result.exitCode);
        assertTrue("The output should end with the '" + FindOutMore.HEADING +
                "' section.\n" + output,
            output.contains(FindOutMore.HEADING));
        return output;
    }

    /**
     * The contact page link the example gives with the note.
     */
    private static String contactUs(Class<?> example) {
        return FindOutMore.link("contact-us", "console-src-main-java-" +
            "fiftyone-devicedetection-examples-console-" +
            example.getSimpleName().toLowerCase(Locale.ROOT) +
            ".java", "paid-properties");
    }

    private static String configure(Class<?> example) {
        return FindOutMore.link(KeyHelper.FREE_PROPERTIES_CONFIGURATION,
            "console-src-main-java-fiftyone-devicedetection-examples-" +
            "console-" + example.getSimpleName().toLowerCase(Locale.ROOT) +
            ".java", "create-key");
    }

    /**
     * Checks that the output has the note naming the properties, with the
     * example's configuration and contact links, before the Find out more
     * section, and that it never says to add them to a key.
     */
    private static void requireNote(Class<?> example, String output,
                                    String properties, boolean one) {
        String note = properties + (one ? " is" : " are") + NOTE +
            (one ? "It needs" : "They need") + " a paid Resource Key: " +
            "create one that includes " + (one ? "it" : "them") + " at " +
            configure(example) + ", or contact us about which key you need " +
            "at " + contactUs(example);
        assertFalse(output, output.contains("configuration page"));
        assertTrue("The output should hold the line\n" + note + "\n" +
            output, output.contains(note + System.lineSeparator()));
        assertEquals("The output should link to the contact page once.\n" +
            output, 1, output.split("51degrees.com/contact-us", -1).length - 1);
        assertTrue("The '" + FindOutMore.HEADING + "' section should " +
                "follow the note.\n" + output,
            output.lastIndexOf(FindOutMore.HEADING) > output.indexOf(note));
    }

    private static void requireNoNote(String output) {
        assertFalse("No property should need a paid resource key.\n" +
            output, output.contains(NOTE));
        assertFalse(output, output.contains(DataFileHelper.NEEDS_PAID_KEY));
        assertFalse(output, output.contains("utm_term=paid-properties"));
    }

    @Test
    public void gettingStartedCloud_FreeKey() throws Exception {
        String output = run(GettingStartedCloud.class, false);
        assertTrue(output, output.contains("\tDevice Type: Desktop"));
        assertTrue(output, output.contains("\tBrowser Name: " +
            DataFileHelper.NEEDS_PAID_KEY));
        assertTrue(output, output.contains("\tPlatform Name: " +
            DataFileHelper.NEEDS_PAID_KEY));
        assertTrue(output, output.contains("\tHardware Vendor: " +
            DataFileHelper.NEEDS_PAID_KEY));
        assertTrue(output, output.contains("\tHardware Name: " +
            DataFileHelper.NEEDS_PAID_KEY));
        requireNote(GettingStartedCloud.class, output,
            "PlatformName, PlatformVersion, BrowserName, BrowserVersion, " +
            "HardwareVendor, and HardwareName", false);
    }

    @Test
    public void gettingStartedCloud_PaidKey() throws Exception {
        String output = run(GettingStartedCloud.class, true);
        assertTrue(output, output.contains("\tBrowser Name: Chrome"));
        assertTrue(output, output.contains("\tHardware Name: Desktop"));
        assertTrue(output, output.contains("\tDevice Type: Desktop"));
        requireNoNote(output);
    }

    @Test
    public void metadataCloud_FreeKey() throws Exception {
        String output = run(MetadataCloud.class, false);
        assertTrue(output, output.contains("Property - DeviceType"));
        requireNote(MetadataCloud.class, output,
            "PlatformName, PlatformVersion, BrowserName, BrowserVersion, " +
            "HardwareVendor, and HardwareName", false);
    }

    @Test
    public void metadataCloud_PaidKey() throws Exception {
        String output = run(MetadataCloud.class, true);
        assertTrue(output, output.contains("Property - BrowserName"));
        requireNoNote(output);
    }

    /**
     * The first request for the key's list of properties fails, as when the
     * cloud service is briefly unavailable, and the pipeline is built
     * without it. The key has the paid properties, so the example must not
     * tell its owner that they need a paid key or to contact us.
     */
    private String runWithListFailingOnce(Class<?> example) throws Exception {
        propertiesFailures.set(1);
        String output = run(example, true);
        requireNoNote(output);
        assertFalse(output, output.contains("contact-us"));
        return output;
    }

    @Test
    public void gettingStartedCloud_ListFailsOnce_SaysNothingAboutPaid()
        throws Exception {
        String output = runWithListFailingOnce(GettingStartedCloud.class);
        assertTrue(output, output.contains("\tDevice Type: Desktop"));
    }

    @Test
    public void metadataCloud_ListFailsOnce_SaysNothingAboutPaid()
        throws Exception {
        runWithListFailingOnce(MetadataCloud.class);
    }
}
