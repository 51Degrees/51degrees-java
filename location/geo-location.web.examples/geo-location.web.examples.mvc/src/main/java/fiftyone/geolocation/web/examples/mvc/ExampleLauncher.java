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

package fiftyone.geolocation.web.examples.mvc;

import fiftyone.geolocation.examples.FindOutMore;
import fiftyone.geolocation.web.examples.shared.EmbedTomcat;
import fiftyone.geolocation.web.examples.shared.MissingResourceKey;
import org.apache.catalina.LifecycleException;

import java.io.File;
import java.io.PrintStream;

/** Starts the Spring MVC example in an embedded Tomcat. */
public class ExampleLauncher {
    /** Create a new instance. */
    public ExampleLauncher() {
    }

    /**
     * This example's tag in the links it gives.
     */
    public static final String EXAMPLE_TAG =
        "geo-location.web.examples.mvc-examplelauncher.java";

    /** The properties the resource key needs. */
    static final String PROPERTIES =
        "'Country', 'State', 'County' and 'Town'";

    /** The example's page, tagged with the example. */
    static final String EXAMPLE_PAGE = FindOutMore.link(
        "documentation/_reverse_geocoding__quickstart.html",
        EXAMPLE_TAG, "find-out-more");

    /** The Location page, tagged with the example. */
    static final String LOCATION_PAGE =
        FindOutMore.link("location", EXAMPLE_TAG, "find-out-more");

    /** The webapp folder, from the repository root. */
    static final String WEBAPP =
        "location/geo-location.web.examples/geo-location.web.examples.mvc/src/main/webapp";

    /** Where Tomcat puts its files, from the repository root. */
    static final String WORKING_DIR =
        "location/geo-location.web.examples/geo-location.web.examples.mvc/target";

    /**
     * Writes the Find out more section to the console.
     * @param output where to write
     */
    static void writeFindOutMore(PrintStream output) {
        FindOutMore.write(output, EXAMPLE_PAGE, LOCATION_PAGE);
    }

    /**
     * The Find out more section for the end of the page.
     * @return the markup
     */
    public static String findOutMoreHtml() {
        return FindOutMore.html(EXAMPLE_PAGE, LOCATION_PAGE);
    }

    /**
     * Start the example. With no resource key, it says how to get one, in
     * the console and on its page, which it still serves.
     *
     * @param args the resource key, optional, in place of
     *             _51DEGREES_RESOURCE_KEY
     * @throws LifecycleException if Tomcat could not start
     */
    public static void main(String[] args) throws LifecycleException {
        if (MissingResourceKey.find(args) == null) {
            MissingResourceKey.write(System.out, EXAMPLE_TAG, PROPERTIES);
            File root = EmbedTomcat.findRoot(new File("."), WEBAPP);
            EmbedTomcat.runPage(
                MissingResourceKey.page(EXAMPLE_TAG, PROPERTIES,
                    findOutMoreHtml()),
                new File(root == null ? new File(".") : root, WORKING_DIR)
                    .getAbsolutePath(),
                5151,
                ExampleLauncher::writeFindOutMore);
            return;
        }
        EmbedTomcat.runWebApp(WEBAPP, WORKING_DIR, 5151,
            ExampleLauncher::writeFindOutMore);
    }
}
