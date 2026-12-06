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

package fiftyone.geolocation.web.examples.shared;

import fiftyone.geolocation.examples.FindOutMore;
import org.apache.catalina.startup.Tomcat;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tests of what the Location web examples share: finding the webapp
 * folder from wherever they run, and the page they serve when no resource
 * key is set.
 */
public class MissingResourceKeyTests {

    private static final String EXAMPLE =
        "geo-location.web.examples.servlet-example.java";

    private static final String WEBAPP =
        "location/geo-location.web.examples/geo-location.web.examples.servlet/src/main/webapp";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /**
     * The webapp folder is found from the repository root, from location/
     * and from the example's own folder, and not from a folder outside the
     * repository.
     */
    @Test
    public void findRoot_FromAnyFolderInTheRepository() throws Exception {
        File root = folder.getRoot();
        File webapp = new File(root, WEBAPP);
        assertTrue(webapp.mkdirs());
        assertEquals(root.getAbsoluteFile(), EmbedTomcat.findRoot(root, WEBAPP));
        assertEquals(root.getAbsoluteFile(),
            EmbedTomcat.findRoot(new File(root, "location"), WEBAPP));
        assertEquals(root.getAbsoluteFile(), EmbedTomcat.findRoot(
            webapp.getParentFile().getParentFile().getParentFile(), WEBAPP));
        assertNull(EmbedTomcat.findRoot(folder.newFolder("elsewhere"),
            "no/such/folder/anywhere-" + System.nanoTime()));
    }

    /**
     * With no key the example names the variable and links to where a key
     * is created, with the five parameters in order.
     */
    @Test
    public void lines_NameTheVariableAndLinkToConfigure() {
        List<String> lines = MissingResourceKey.lines(EXAMPLE, "'Country'");
        assertTrue(lines.toString(), lines.get(0).contains(
            "needs a resource key, and none is set"));
        assertTrue(lines.toString(), lines.get(1).startsWith(
            "Set the _51DEGREES_RESOURCE_KEY environment variable"));
        assertEquals("Create a resource key at https://51degrees.com/" +
            "configure?utm_source=code&utm_medium=example" +
            "&utm_campaign=51degrees-java&utm_content=" + EXAMPLE +
            "&utm_term=resource-key-required", lines.get(2));
        assertTrue(lines.toString(), lines.get(3).contains("'Country'"));
    }

    /**
     * The page served with no key says the same and ends with the Find out
     * more section.
     */
    @Test
    public void startPage_ServesTheMessageAndFindOutMore() throws Exception {
        String findOutMore = FindOutMore.html(
            FindOutMore.link("location", EXAMPLE, "find-out-more"),
            FindOutMore.link("location", EXAMPLE, "find-out-more"));
        String html = MissingResourceKey.page(EXAMPLE, "'Country'",
            findOutMore);
        Tomcat server = EmbedTomcat.startPage(html,
            folder.newFolder("tomcat").getAbsolutePath(), 0);
        try {
            int port = server.getConnector().getLocalPort();
            HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + port + "/any").openConnection();
            assertEquals(200, connection.getResponseCode());
            String page = read(connection.getInputStream());
            assertTrue(page, page.contains("none is set"));
            assertTrue(page, page.contains("_51DEGREES_RESOURCE_KEY"));
            assertTrue(page, page.contains("<a href=\"https://51degrees.com/" +
                "configure?utm_source=code&amp;utm_medium=example"));
            assertTrue(page, page.indexOf(findOutMore) >
                page.indexOf("none is set"));
        } finally {
            server.stop();
            server.destroy();
        }
    }

    private static String read(InputStream input) throws Exception {
        try (InputStream in = input) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) {
                bytes.write(buffer, 0, count);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
