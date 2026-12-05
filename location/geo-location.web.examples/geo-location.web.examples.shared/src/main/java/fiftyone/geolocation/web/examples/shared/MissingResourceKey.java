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
import fiftyone.geolocation.examples.ResourceKey;

import java.io.PrintStream;
import java.util.Arrays;
import java.util.List;

/**
 * What a Location web example says when no resource key is set: that it
 * needs one, the variable to set and where to create one. The example
 * writes it to the console and serves it as its page, rather than failing
 * to start.
 */
public final class MissingResourceKey {

    private MissingResourceKey() {
    }

    /**
     * The resource key the example runs with, from its first argument or
     * from {@link ResourceKey#VARIABLE}. A key given as an argument is set
     * as the system property of that name, which the Pipeline options file
     * reads.
     * @param args the example's arguments
     * @return the key, or null when there is none
     */
    public static String find(String[] args) {
        String key = ResourceKey.find(args);
        if (key != null && args.length > 0 && key.equals(args[0].trim())) {
            System.setProperty(ResourceKey.VARIABLE, key);
        }
        return key;
    }

    /**
     * The lines that say the example needs a resource key.
     * @param example the example's tag, a lower case slug
     * @param properties the properties the key needs, such as
     *                   "'Country', 'State', 'County' and 'Town'"
     * @return the lines
     */
    public static List<String> lines(String example, String properties) {
        return Arrays.asList(
            "This example calls the 51Degrees cloud service, which needs a " +
                "resource key, and none is set.",
            "Set the " + ResourceKey.VARIABLE + " environment variable to a " +
                "resource key, or give the key as the first argument, and " +
                "start the example again.",
            "Create a resource key at " + FindOutMore.link("configure",
                example, "resource-key-required"),
            "Make sure to include the " + properties + " properties as " +
                "they are used by this example.");
    }

    /**
     * Writes the lines to the console.
     * @param output where to write
     * @param example the example's tag
     * @param properties the properties the key needs
     */
    public static void write(PrintStream output, String example,
                             String properties) {
        output.println();
        for (String line : lines(example, properties)) {
            output.println(line);
        }
        output.flush();
    }

    /**
     * The page that says the example needs a resource key, ending with the
     * Find out more section.
     * @param example the example's tag
     * @param properties the properties the key needs
     * @param findOutMore the Find out more section, as
     *                    {@link FindOutMore#html} gives it
     * @return the page
     */
    public static String page(String example, String properties,
                              String findOutMore) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n<html>\n<head>\n")
            .append("<meta charset=\"UTF-8\">\n")
            .append("<title>A resource key is needed</title>\n")
            .append("</head>\n<body>\n")
            .append("<h2>A resource key is needed</h2>\n");
        for (String line : lines(example, properties)) {
            html.append("<p>").append(FindOutMore.htmlText(line)).append("</p>\n");
        }
        html.append(findOutMore).append("</body>\n</html>\n");
        return html.toString();
    }

}
