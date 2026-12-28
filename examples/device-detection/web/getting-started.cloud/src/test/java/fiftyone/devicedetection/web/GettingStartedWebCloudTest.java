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

package fiftyone.devicedetection.web;

import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import fiftyone.devicedetection.examples.web.EmbedJetty;
import fiftyone.devicedetection.examples.web.GettingStartedWebCloud;
import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.web.Constants;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.servlet.FilterHolder;
import org.eclipse.jetty.webapp.WebAppContext;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.servlet.DispatcherType;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static fiftyone.devicedetection.examples.web.GettingStartedWebCloud.resourceBase;
import static fiftyone.pipeline.util.FileFinder.getFilePath;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Requests the example's page with a known User-Agent and checks that the
 * page shows what the cloud detected for it. When a check fails, the message
 * also names where the example read its resource key, the cloud endpoint it
 * called, the cloud's answer to the request, cut to
 * {@link #MAX_ANSWER_LENGTH} characters, and the errors the Flow Data holds,
 * with each key masked.
 */
public class GettingStartedWebCloudTest {
    /**
     * Chrome 98 on Windows 10.
     */
    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/98.0.4758.102 Safari/537.36";

    /**
     * What the page shows in place of a value the cloud did not return,
     * followed by the reason.
     */
    private static final String UNKNOWN = "Unknown.";

    /**
     * The variable the example's configuration file reads the cloud endpoint
     * from, and the endpoint it uses when the variable is not set.
     */
    private static final String ENDPOINT_VARIABLE = "_51DEGREES_CLOUD_ENDPOINT";
    private static final String DEFAULT_ENDPOINT =
        "https://cloud.51degrees.com/api/v4";

    /**
     * The most characters of the cloud's answer a failure message holds.
     */
    private static final int MAX_ANSWER_LENGTH = 4096;

    private static Server SERVER = null;

    /**
     * The resource key the test read, which the example is given.
     */
    private static String resourceKey = null;

    /**
     * The cloud's answer to the last request the page was made for, or why
     * there is none, as {@link CloudAnswerFilter} found it.
     */
    private static final AtomicReference<String> CLOUD_ANSWER =
        new AtomicReference<>();

    /**
     * What went wrong with that request where the cloud gave no answer to
     * read, or null where it gave one.
     */
    private static final AtomicReference<String> CLOUD_FAILURE =
        new AtomicReference<>();

    @BeforeClass
    public static void startJetty() throws Exception {
        resourceKey = KeyHelper.requireTestResourceKey(
            "the browser and platform of a known User-Agent", "device");
        // The example's configuration file reads the key from here.
        System.setProperty(KeyHelper.TEST_RESOURCE_KEY, resourceKey);
        // Listen on the example's default port, so the request below to
        // port 5151 checks that the example listens there.
        SERVER = EmbedJetty.startWebApp(getFilePath(resourceBase).getAbsolutePath(),
            GettingStartedWebCloud.DEFAULT_PORT);
        // Added after the example's own filters, so it runs after the
        // Pipeline filter has processed the request.
        ((WebAppContext) SERVER.getHandler()).addFilter(
            new FilterHolder(new CloudAnswerFilter()), "/*",
            EnumSet.of(DispatcherType.REQUEST));
    }

    @Test
    public void testWebCloud() throws Exception {
        CLOUD_ANSWER.set(null);
        CLOUD_FAILURE.set(null);
        HttpURLConnection connection =
                (HttpURLConnection) new URL("http://localhost:5151/").openConnection();
        connection.setRequestProperty("User-Agent", USER_AGENT);

        int code = connection.getResponseCode();
        String body = read(code < 400 ?
            connection.getInputStream() : connection.getErrorStream());
        connection.disconnect();

        try {
            checkPage(code, body);
        } catch (AssertionError e) {
            AssertionError failure = new AssertionError(
                mask(e.getMessage()) + " " + diagnostics());
            failure.setStackTrace(e.getStackTrace());
            throw failure;
        }
    }

    private static void checkPage(int code, String body) {
        assertEquals("The page answered " + code + " with " + body,
            200, code);
        assertTrue("The page does not say the cloud engine detected the " +
                "values it shows. " + body,
            body.contains("<strong>cloud device detection engine</strong>"));
        assertDetected(body, "Browser Name", "BrowserName", "Chrome");
        assertDetected(body, "Platform Name", "PlatformName", "Windows");
        assertTrue("The page should end with the '" + FindOutMore.HEADING +
                "' section. " + body, body.contains(
                        "<h2>" + FindOutMore.HEADING + "</h2>"));
    }

    /**
     * Where the example read its resource key, the endpoint it called, and
     * the cloud's answer, with the key masked. The example's configuration
     * reads each variable from the environment first, and then from the
     * system properties.
     */
    private static String diagnostics() {
        String keySource = System.getenv(KeyHelper.TEST_RESOURCE_KEY) != null ?
            "the environment variable " + KeyHelper.TEST_RESOURCE_KEY +
                ", which the example reads before the system property the " +
                "test set from " + KeyHelper.BESPOKE_RESOURCE_KEY_VARIABLE :
            "the system property " + KeyHelper.TEST_RESOURCE_KEY +
                ", which the test set from " +
                KeyHelper.BESPOKE_RESOURCE_KEY_VARIABLE;
        String endPoint = System.getenv(ENDPOINT_VARIABLE);
        String endPointSource = "the environment variable " + ENDPOINT_VARIABLE;
        if (endPoint == null) {
            endPoint = System.getProperty(ENDPOINT_VARIABLE);
            endPointSource = "the system property " + ENDPOINT_VARIABLE;
        }
        if (endPoint == null) {
            endPoint = DEFAULT_ENDPOINT;
            endPointSource = "the default, as " + ENDPOINT_VARIABLE +
                " is not set";
        }
        String answer = CLOUD_ANSWER.get();
        return mask("The example read its resource key from " + keySource +
            ". It called the cloud endpoint " + endPoint + ", from " +
            endPointSource + ". The cloud's answer, with the key masked: " +
            (answer == null ? "none was recorded" : answer));
    }

    /**
     * The text cut to {@link #MAX_ANSWER_LENGTH} characters, saying so where
     * it was cut.
     */
    private static String cut(String text) {
        if (text.length() <= MAX_ANSWER_LENGTH) {
            return text;
        }
        return text.substring(0, MAX_ANSWER_LENGTH) + "... (cut to the first " +
            MAX_ANSWER_LENGTH + " of " + text.length() + " characters)";
    }

    /**
     * The text with each resource key the example could have used replaced
     * by the name of its variable, as typed, URL encoded and JSON escaped,
     * in any case.
     */
    private static String mask(String text) {
        String masked = mask(text, System.getenv(KeyHelper.TEST_RESOURCE_KEY),
            KeyHelper.TEST_RESOURCE_KEY);
        return mask(masked, resourceKey,
            KeyHelper.BESPOKE_RESOURCE_KEY_VARIABLE);
    }

    private static String mask(String text, String key, String name) {
        if (text == null || key == null || key.trim().isEmpty()) {
            return text;
        }
        String masked = text;
        String replacement = Matcher.quoteReplacement("<" + name + ">");
        try {
            for (String form : new String[]{key.trim(),
                URLEncoder.encode(key.trim(), StandardCharsets.UTF_8.name()),
                key.trim().replace("=", "\\u003d")}) {
                masked = Pattern.compile(Pattern.quote(form),
                        Pattern.CASE_INSENSITIVE)
                    .matcher(masked).replaceAll(replacement);
            }
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return masked;
    }

    /**
     * Keeps the cloud's raw answer to each request in {@link #CLOUD_ANSWER},
     * masked and then cut to {@link #MAX_ANSWER_LENGTH} characters, or why
     * there is none, followed by the errors the Flow Data holds, masked and
     * cut the same way. Masking first leaves no part of a key at the cut. The example's Pipeline
     * suppresses processing errors, so a failed cloud request shows only
     * there. The Pipeline filter has processed the request and left its
     * Flow Data in the request when this filter runs.
     */
    private static final class CloudAnswerFilter implements Filter {
        @Override
        public void init(FilterConfig filterConfig) {
        }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response,
                             FilterChain chain)
            throws IOException, ServletException {
            CLOUD_ANSWER.set(cloudAnswer(request));
            chain.doFilter(request, response);
        }

        private static String cloudAnswer(ServletRequest request) {
            Object flowData = request.getAttribute(
                Constants.HTTPCONTEXT_FLOWDATA);
            if (flowData instanceof FlowData == false) {
                return "none, as the request holds no Flow Data";
            }
            String answer;
            try {
                String json = ((FlowData) flowData).get(CloudRequestData.class)
                    .getJsonResponse();
                answer = json == null ? "none, as the cloud request gave no " +
                    "response" : cut(mask(json));
                if (json == null) {
                    CLOUD_FAILURE.set("no response");
                }
            } catch (RuntimeException e) {
                CLOUD_FAILURE.set(cut(mask(e.toString())));
                answer = "none, as reading it failed with " + e;
            }
            return answer + errors((FlowData) flowData);
        }

        private static String errors(FlowData flowData) {
            StringBuilder text = new StringBuilder();
            if (flowData.getErrors() == null) {
                return "";
            }
            for (FlowError error : flowData.getErrors()) {
                text.append(text.length() == 0 ?
                    ". The Flow Data holds these errors: " : "; ");
                text.append(error.getFlowElement() == null ? "no element" :
                    error.getFlowElement().getClass().getSimpleName());
                text.append(": ").append(error.getThrowable());
            }
            return cut(mask(text.toString()));
        }

        @Override
        public void destroy() {
        }
    }

    /**
     * Checks the value in the page's row for a property, which is the
     * reason when the cloud returned no value. The page gives the same reason
     * when the cloud request failed, so the message says that instead.
     */
    private static void assertDetected(String body, String label,
                                       String property, String expected) {
        Matcher row = Pattern.compile(Pattern.quote(label +
            "</td><td class=\"c-eg-table__cell\">") + "(.*?)</td>")
            .matcher(body);
        assertTrue("The page has no " + label + " row. " + body, row.find());
        String value = row.group(1).trim();
        if (value.startsWith(UNKNOWN)) {
            String failure = CLOUD_FAILURE.get();
            if (failure != null) {
                fail("The cloud request failed with " + failure +
                    ", so the page has no " + label + ".");
            }
            String reason = value.substring(UNKNOWN.length()).trim();
            fail(KeyHelper.answeredWithout(property,
                "null".equals(reason) ? null : reason, "device"));
        }
        assertEquals(label + " on the page", expected, value);
    }

    private static String read(InputStream stream) {
        if (stream == null) {
            return "";
        }
        try (Scanner scanner = new Scanner(stream,
                StandardCharsets.UTF_8.name())) {
            scanner.useDelimiter("\\A");
            return scanner.hasNext() ? scanner.next() : "";
        }
    }

    @AfterClass
    public static void stopJetty() throws Exception {
        if (SERVER != null) {
            SERVER.stop();
        }
    }
}