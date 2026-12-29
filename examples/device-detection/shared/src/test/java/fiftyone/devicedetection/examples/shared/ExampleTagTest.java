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

package fiftyone.devicedetection.examples.shared;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Reads the source of every console and web example, and of the helpers they
 * share, and checks the file each link is tagged with.
 */
public class ExampleTagTest {

    /**
     * A tag in a link, or the constant an example gives its links.
     */
    private static final Pattern TAG = Pattern.compile(
        "(?:utm_content=|EXAMPLE_TAG =\\s*\")([a-z0-9._-]+)");

    /**
     * The folder that holds the shared, console, and web folders.
     */
    private static final Path EXAMPLES =
        Paths.get(System.getProperty("basedir", "."))
            .toAbsolutePath().normalize().getParent();

    private static List<Path> sources() throws IOException {
        Path main = Paths.get("src", "main", "java");
        try (Stream<Path> walk = Files.walk(EXAMPLES)) {
            List<Path> files = walk
                .filter(f -> f.toString().endsWith(".java"))
                .filter(f -> f.toString().contains(main.toString()))
                .sorted()
                .collect(Collectors.toList());
            assertFalse("There are no examples in " + EXAMPLES,
                files.isEmpty());
            return files;
        }
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    /**
     * The path of a file below the examples, as its links are tagged.
     */
    private static String tagOf(Path file) {
        return EXAMPLES.relativize(file).toString()
            .replace('\\', '-').replace('/', '-').toLowerCase(Locale.ROOT);
    }

    @Test
    public void EveryLink_IsTaggedWithItsOwnFile() throws IOException {
        List<String> wrong = new ArrayList<>();
        for (Path file : sources()) {
            Matcher tags = TAG.matcher(read(file));
            while (tags.find()) {
                if (tags.group(1).equals(tagOf(file)) == false) {
                    wrong.add(tagOf(file) + " has " + tags.group(1));
                }
            }
        }
        assertEquals(new ArrayList<String>(), wrong);
    }

    /**
     * The tag is in the example's constant, or in the links of an example
     * that is one file on its own.
     */
    @Test
    public void EveryExample_HasATag() throws IOException {
        List<String> untagged = new ArrayList<>();
        for (Path file : sources()) {
            String text = read(file);
            if (text.contains("static void main(") &&
                text.contains("String EXAMPLE_TAG =") == false &&
                text.contains("utm_content=" + tagOf(file) + "&") == false) {
                untagged.add(tagOf(file));
            }
        }
        assertEquals(new ArrayList<String>(), untagged);
    }

    /**
     * An example gives a shared helper its own tag or link, so no helper
     * holds a link to the contact page.
     */
    @Test
    public void SharedHelpers_HoldNoContactLink() throws IOException {
        List<String> holds = new ArrayList<>();
        for (Path file : sources()) {
            if (tagOf(file).matches("(web-)?shared-.*") &&
                read(file).contains("51degrees.com/contact-us")) {
                holds.add(tagOf(file));
            }
        }
        assertEquals(new ArrayList<String>(), holds);
    }
}
