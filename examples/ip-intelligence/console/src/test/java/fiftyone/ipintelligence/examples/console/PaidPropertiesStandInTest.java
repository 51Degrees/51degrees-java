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

package fiftyone.ipintelligence.examples.console;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fiftyone.ipintelligence.examples.shared.ExampleProcess;
import fiftyone.ipintelligence.examples.shared.FindOutMore;
import fiftyone.ipintelligence.examples.shared.KeyHelper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the cloud examples against a stand-in for the cloud service, once
 * with a free resource key and once with a key that has the paid
 * properties. With the free key each example should say which properties
 * need a paid Resource Key and link to the contact page, tagged with the
 * example, before its Find out more section. With the paid key it should
 * not.
 */
public class PaidPropertiesStandInTest {

    /**
     * A value the examples accept as a resource key, which the stand-in
     * does not check.
     */
    private static final String RESOURCE_KEY = "standInResourceKey000000";

    private static final String NOTE =
        " not in the Resource Key in use. ";

    private static final String EVIDENCE_KEYS =
        "[\"query.client-ip\",\"server.client-ip\",\"header.user-agent\"]";

    private static final String FREE_PROPERTIES =
        property("Country", "String");

    private static final String PAID_PROPERTIES = FREE_PROPERTIES + "," +
        property("CountryCode", "String") + "," +
        property("Region", "String") + "," +
        property("Town", "String") + "," +
        property("Latitude", "Single") + "," +
        property("Longitude", "Single");

    /**
     * The rest of the paid IP properties the getting started examples ask
     * for.
     */
    private static final String MORE_PAID_PROPERTIES = PAID_PROPERTIES + "," +
        property("CountryCode3", "String") + "," +
        property("State", "String") + "," +
        property("Areas", "String") + "," +
        property("RegisteredName", "String") + "," +
        property("RegisteredOwner", "String") + "," +
        property("RegisteredCountry", "String") + "," +
        property("IpRangeStart", "IPAddress") + "," +
        property("IpRangeEnd", "IPAddress") + "," +
        property("AccuracyRadiusMin", "Int32") + "," +
        property("TimeZoneOffset", "Int32");

    private static final String FREE_DEVICE_PROPERTIES =
        property("IsMobile", "Boolean") + "," +
        property("DeviceType", "String");

    private static final String PAID_DEVICE_PROPERTIES =
        FREE_DEVICE_PROPERTIES + "," +
        property("PlatformName", "String") + "," +
        property("PlatformVersion", "String") + "," +
        property("BrowserName", "String") + "," +
        property("BrowserVersion", "String") + "," +
        property("HardwareVendor", "String") + "," +
        property("HardwareName", "Array") + "," +
        property("ScreenPixelsWidth", "Int32") + "," +
        property("ScreenPixelsHeight", "Int32");

    private static final String FREE_LOOKUP =
        "{\"ip\":{\"country\":\"United States\"}}";

    private static final String FREE_DEVICE =
        "\"device\":{\"ismobile\":false,\"devicetype\":\"Desktop\"}";

    private static final String PAID_LOOKUP =
        "{\"ip\":{\"country\":\"United States\",\"countrycode\":\"US\"," +
        "\"region\":\"North America\",\"town\":\"Mountain View\"," +
        "\"latitude\":37.4,\"longitude\":-122.1}}";

    private volatile String properties;

    private volatile String deviceProperties = FREE_DEVICE_PROPERTIES;

    /**
     * How many more requests for the key's list of properties to answer
     * with 503, as a cloud service that is briefly unavailable does.
     */
    private final AtomicInteger propertiesFailures = new AtomicInteger();

    private volatile String lookup;

    private HttpServer cloud;

    private static String property(String name, String type) {
        return "{\"Name\":\"" + name + "\",\"Type\":\"" + type + "\"," +
            "\"Category\":\"Location\",\"DelayExecution\":false}";
    }

    @Before
    public void startCloud() throws Exception {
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
                    return;
                }
                answer(exchange, "{\"Products\":{\"ip\":{\"DataTier\":" +
                    "\"CloudV5\",\"Properties\":[" + properties + "]}," +
                    "\"device\":{\"DataTier\":\"CloudV4\"," +
                    "\"Properties\":[" + deviceProperties + "]}}}");
            } else if (path.endsWith("evidencekeys")) {
                answer(exchange, EVIDENCE_KEYS);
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

    private static void answer(HttpExchange exchange, String text)
        throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /**
     * Runs the example's main method in its own process, with a resource
     * key and the stand-in as its cloud service, and checks it ended
     * normally with its Find out more section.
     */
    private String run(Class<?> example, boolean paid) throws Exception {
        return run(example, paid ? PAID_PROPERTIES : FREE_PROPERTIES,
            paid ? PAID_LOOKUP : FREE_LOOKUP);
    }

    private String run(Class<?> example, String keyProperties, String answer)
        throws Exception {
        properties = keyProperties;
        lookup = answer;
        Map<String, String> environment = new HashMap<>();
        environment.put(KeyHelper.RESOURCE_KEY_VARIABLE, RESOURCE_KEY);
        environment.put(GettingStartedCloud.CLOUD_END_POINT_NAME, "http://" +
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
     * Checks that the output has the note naming the paid properties, and
     * those of them that need a Pro or Bespoke Resource Key, with the
     * example's configuration and contact links last, before the Find out
     * more section, and that it never says to add them to a key.
     */
    private static void requireNote(Class<?> example, String output) {
        requireNote(example, output,
            "CountryCode, Region, Town, Latitude, and Longitude",
            "CountryCode and Region");
    }

    private static void requireNote(Class<?> example, String output,
                                    String names, String proNames) {
        String tag =
            "console-src-main-java-fiftyone-ipintelligence-examples-console-" +
                example.getSimpleName().toLowerCase(Locale.ROOT) + ".java";
        String note = names +
            " are" + NOTE + "They need a Pro or Bespoke Resource Key, " +
            "because only those have " + proNames + ": create one " +
            "that includes them at " + FindOutMore.link("configure", tag, "create-key") +
            ", or contact us about which key you need at " +
            FindOutMore.link("contact-us", tag, "paid-properties");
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
        assertFalse("No property should need a paid Resource Key.\n" +
            output, output.contains(NOTE));
        assertFalse(output, output.contains("utm_term=paid-properties"));
    }

    @Test
    public void gettingStartedCloud_FreeKey() throws Exception {
        String output = run(GettingStartedCloud.class, false);
        assertTrue(output, output.contains("\tCountry: United States"));
        assertTrue(output, output.contains("\tTown: Unknown. The property"));
        requireNote(GettingStartedCloud.class, output,
            "RegisteredName, RegisteredOwner, RegisteredCountry, " +
            "IpRangeStart, IpRangeEnd, CountryCode, CountryCode3, Region, " +
            "State, Town, Latitude, Longitude, Areas, AccuracyRadiusMin, " +
            "and TimeZoneOffset",
            "RegisteredName, RegisteredOwner, RegisteredCountry, " +
            "IpRangeStart, IpRangeEnd, CountryCode, Region, and State");
    }

    @Test
    public void gettingStartedCloud_PaidKey() throws Exception {
        String output = run(GettingStartedCloud.class,
            MORE_PAID_PROPERTIES, PAID_LOOKUP);
        assertTrue(output, output.contains("\tTown: Mountain View"));
        requireNoNote(output);
        assertFalse(output, output.contains("contact-us"));
    }

    @Test
    public void gettingStartedCloudMixed_FreeKey() throws Exception {
        String output = run(GettingStartedCloudMixed.class, FREE_PROPERTIES,
            FREE_LOOKUP.replaceFirst("\\{", "{" + FREE_DEVICE + ","));
        assertTrue(output, output.contains("\tDevice Type: Desktop"));
        assertTrue(output, output.contains("\tCountry: United States"));
        requireNote(GettingStartedCloudMixed.class, output,
            "PlatformName, PlatformVersion, BrowserName, BrowserVersion, " +
            "HardwareVendor, HardwareName, ScreenPixelsWidth, " +
            "ScreenPixelsHeight, CountryCode, Region, State, Town, " +
            "Latitude, Longitude, RegisteredName, RegisteredOwner, " +
            "RegisteredCountry, IpRangeStart, IpRangeEnd, " +
            "AccuracyRadiusMin, and TimeZoneOffset",
            "CountryCode, Region, State, RegisteredName, RegisteredOwner, " +
            "RegisteredCountry, IpRangeStart, and IpRangeEnd");
    }

    @Test
    public void gettingStartedCloudMixed_PaidKey() throws Exception {
        deviceProperties = PAID_DEVICE_PROPERTIES;
        String output = run(GettingStartedCloudMixed.class,
            MORE_PAID_PROPERTIES,
            PAID_LOOKUP.replaceFirst("\\{", "{" + FREE_DEVICE + ","));
        assertTrue(output, output.contains("\tTown: Mountain View"));
        requireNoNote(output);
        assertFalse(output, output.contains("contact-us"));
    }

    @Test
    public void getAllPropertiesCloud_FreeKey() throws Exception {
        String output = run(GetAllPropertiesCloud.class, false);
        assertTrue(output, output.contains("United States"));
        requireNote(GetAllPropertiesCloud.class, output);
    }

    @Test
    public void getAllPropertiesCloud_PaidKey() throws Exception {
        String output = run(GetAllPropertiesCloud.class, true);
        assertTrue(output, output.contains("Mountain View"));
        requireNoNote(output);
    }

    @Test
    public void metadataCloud_FreeKey() throws Exception {
        String output = run(MetadataCloud.class, false);
        assertTrue(output, output.contains("Property - Country "));
        requireNote(MetadataCloud.class, output);
    }

    /**
     * The first request for the key's list of properties fails, and the
     * pipeline is built without it. The key has the paid properties, so the
     * example must not tell its owner they need a paid key.
     */
    private void runWithListFailingOnce(Class<?> example) throws Exception {
        propertiesFailures.set(1);
        String output = run(example, true);
        requireNoNote(output);
        assertFalse(output, output.contains("contact-us"));
    }

    @Test
    public void getAllPropertiesCloud_ListFailsOnce_SaysNothingAboutPaid()
        throws Exception {
        runWithListFailingOnce(GetAllPropertiesCloud.class);
    }

    @Test
    public void metadataCloud_ListFailsOnce_SaysNothingAboutPaid()
        throws Exception {
        runWithListFailingOnce(MetadataCloud.class);
    }

    @Test
    public void metadataCloud_PaidKey() throws Exception {
        String output = run(MetadataCloud.class, true);
        assertTrue(output, output.contains("Property - Town "));
        requireNoNote(output);
    }
}
