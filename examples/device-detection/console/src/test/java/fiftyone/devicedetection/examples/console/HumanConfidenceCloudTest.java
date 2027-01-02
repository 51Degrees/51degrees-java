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

package fiftyone.devicedetection.examples.console;

import com.sun.net.httpserver.HttpServer;
import fiftyone.devicedetection.examples.shared.ExampleProcess;
import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the Human Confidence example in its own process against a stand-in
 * for the cloud service on this machine.
 */
public class HumanConfidenceCloudTest {

    /**
     * A value the example accepts as a resource key, which the stand-in
     * does not check.
     */
    private static final String RESOURCE_KEY = "standInResourceKey000000";

    private static final String LICENSE_KEY = "standInLicenseKey";

    private static final String LICENSE_KEY_MESSAGE =
        "No " + HumanConfidenceCloud.LICENSE_KEY_VARIABLE + " set.";

    /** What the example sent, each address with its body. */
    private final Queue<String> sent = new ConcurrentLinkedQueue<>();

    private volatile String properties;
    private volatile String json;
    private HttpServer cloud;

    @Before
    public void startCloud() throws Exception {
        cloud = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        cloud.createContext("/", exchange -> {
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            try (InputStream body = exchange.getRequestBody()) {
                byte[] buffer = new byte[4096];
                for (int count; (count = body.read(buffer)) >= 0; ) {
                    read.write(buffer, 0, count);
                }
            }
            sent.add(exchange.getRequestURI() + " " + read.toString("UTF-8"));
            String path = exchange.getRequestURI().getPath();
            String answer = path.endsWith("accessibleproperties") ? properties :
                path.endsWith("evidencekeys") ? "[\"header.user-agent\"]" :
                json;
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type",
                "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        cloud.start();
    }

    @After
    public void stopCloud() {
        cloud.stop(0);
    }

    private static String property(String name, String type) {
        return "{\"Name\":\"" + name + "\",\"Type\":\"" + type +
            "\",\"Category\":\"Test\",\"DelayExecution\":false}";
    }

    private String run(String licenseKey) throws Exception {
        Map<String, String> environment = new HashMap<>();
        environment.put(KeyHelper.RESOURCE_KEY_VARIABLE, RESOURCE_KEY);
        if (licenseKey != null) {
            environment.put(
                HumanConfidenceCloud.LICENSE_KEY_VARIABLE, licenseKey);
        }
        environment.put("_51DEGREES_CLOUD_ENDPOINT", "http://" +
            cloud.getAddress().getHostString() + ":" +
            cloud.getAddress().getPort() + "/api/v4/");
        ExampleProcess.Result result = ExampleProcess.runWith(
            HumanConfidenceCloud.class, environment);
        System.out.println(result.output);
        assertEquals(result.output, 0, result.exitCode);
        assertTrue(result.output, result.output.contains(FindOutMore.HEADING));
        return result.output;
    }

    /**
     * With a key that has both properties, and a License Key, which it
     * sends, the example prints their values.
     */
    @Test
    public void printsTheValues() throws Exception {
        properties = "{\"Products\":{\"derived\":{\"DataTier\":\"CloudV5\"," +
            "\"Properties\":[" +
            property("HumanConfidence", "String") + "," +
            property("HumanConfidenceSource", "String") + "]}}}";
        json = "{\"derived\":{\"humanconfidence\":\"High\"," +
            "\"humanconfidencesource\":\"Passive\"}}";

        String output = run(LICENSE_KEY);

        assertTrue(sent.toString(), sent.stream().anyMatch(
            request -> request.contains(LICENSE_KEY)));
        assertFalse(output, output.contains(LICENSE_KEY));
        assertFalse(output, output.contains(LICENSE_KEY_MESSAGE));
        assertTrue(output, output.contains("\tHumanConfidence: High"));
        assertTrue(output, output.contains(
            "\tHumanConfidenceSource: Passive"));
    }

    /**
     * With a key that has neither property, and no License Key, the example
     * says it has none and prints the message that says why each property has
     * no value.
     */
    @Test
    public void printsWhyThereIsNoValue() throws Exception {
        properties = "{\"Products\":{\"device\":{\"DataTier\":\"CloudV5Basic\"," +
            "\"Properties\":[" + property("IsMobile", "Boolean") + "]}}}";
        json = "{\"device\":{\"ismobile\":false}}";

        String output = run(null);

        assertTrue(output, output.contains(LICENSE_KEY_MESSAGE));
        for (String name : new String[]{
            "HumanConfidence", "HumanConfidenceSource"}) {
            assertTrue(output, Pattern.compile("\t" + name +
                    ": Unknown\\. .*resource key").matcher(output).find());
        }
    }
}
