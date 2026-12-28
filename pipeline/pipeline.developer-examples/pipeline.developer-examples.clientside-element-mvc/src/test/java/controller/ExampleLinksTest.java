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

package controller;

import fiftyone.pipeline.developerexamples.web.shared.EmbedTomcat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the client-side element MVC example's Find out more section, in
 * the console and on its page, and that its webapp folder is found from
 * wherever the example runs in the repository.
 */
public class ExampleLinksTest {

    private static final String WEBAPP =
        "pipeline/pipeline.developer-examples/pipeline.developer-examples.clientside-element-mvc/src/main/webapp";

    /** The five UTM parameters, in the order the link check expects. */
    private static final Pattern TAGGED = Pattern.compile(
        "https://51degrees[.]com/[^?#\\s\"]*[?]utm_source=code" +
        "&(amp;)?utm_medium=example&(amp;)?utm_campaign=51degrees-java" +
        "&(amp;)?utm_content=[a-z0-9][a-z0-9._-]*" +
        "&(amp;)?utm_term=find-out-more");

    @Test
    public void console_EndsWithFindOutMore() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ExampleLinks.write(new PrintStream(bytes, true, "UTF-8"));
        String output = bytes.toString("UTF-8").trim();
        assertTrue(output.startsWith(ExampleLinks.RULE + System.lineSeparator()
            + ExampleLinks.HEADING), output);
        assertTrue(output.endsWith(ExampleLinks.RULE), output);
        assertTrue(TAGGED.matcher(output).find(), output);
        assertTrue(output.contains("https://github.com/51Degrees/51degrees-java"),
            output);
    }

    @Test
    public void page_EndsWithFindOutMore() throws IOException {
        String html = ExampleLinks.html();
        assertTrue(html.contains("<h2>" + ExampleLinks.HEADING + "</h2>"), html);
        Matcher link = TAGGED.matcher(html);
        assertTrue(link.find(), html);
        assertTrue(link.group().contains("utm_content=" +
            "pipeline.developer-examples.clientside-element-mvc-example.jsp"),
            html);
        String page = new String(Files.readAllBytes(Paths.get(
            System.getProperty("basedir", "."),
            "src/main/webapp/WEB-INF/views/example.jsp")),
            StandardCharsets.UTF_8);
        assertTrue(page.indexOf("${findOutMore}") > page.indexOf("${message}"),
            page);
    }

    @Test
    public void webapp_IsFoundFromAnyFolderInTheRepository(@TempDir Path root) {
        File top = root.toFile();
        File webapp = new File(top, WEBAPP);
        assertTrue(webapp.mkdirs());
        assertEquals(top.getAbsoluteFile(), EmbedTomcat.findRoot(top, WEBAPP));
        assertEquals(top.getAbsoluteFile(),
            EmbedTomcat.findRoot(new File(top, "pipeline"), WEBAPP));
        assertEquals(top.getAbsoluteFile(), EmbedTomcat.findRoot(
            webapp.getParentFile().getParentFile().getParentFile(), WEBAPP));
        assertNull(EmbedTomcat.findRoot(top,
            "no/such/folder-" + System.nanoTime()));
    }
}
