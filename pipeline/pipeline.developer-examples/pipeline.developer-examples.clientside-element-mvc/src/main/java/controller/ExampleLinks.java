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

import java.io.PrintStream;

/**
 * The "Find out more" section this example ends with, in the console and
 * on its page, with the same links as the other custom element examples.
 */
public final class ExampleLinks {

    /**
     * The heading the section starts with.
     */
    public static final String HEADING = "Find out more";

    /**
     * The rule above and below the section in the console.
     */
    public static final String RULE =
        "----------------------------------------------------------------";

    /**
     * The custom elements page, without its campaign tags.
     */
    private static final String CUSTOM_ELEMENTS =
        "https://51degrees.com/documentation/_pipeline_api__features__custom_elements.html";

    /**
     * The repositories behind the example.
     */
    private static final String[] REPOSITORIES = {
        "https://github.com/51Degrees/51degrees-java",
        "https://github.com/51Degrees/specifications"
    };

    private ExampleLinks() {
    }

    /**
     * The custom elements page, tagged with the file that gives it.
     * @param content the file's tag, a lower case slug
     * @return the address
     */
    static String customElements(String content) {
        return CUSTOM_ELEMENTS + "?utm_source=code&utm_medium=example" +
            "&utm_campaign=51degrees-java&utm_content=" + content +
            "&utm_term=find-out-more";
    }

    /**
     * Writes the section to the console.
     * @param output where to write
     */
    public static void write(PrintStream output) {
        output.println();
        output.println(RULE);
        output.println(HEADING);
        output.println("\tCustom flow elements: " + customElements(
            "pipeline.developer-examples.clientside-element-mvc-examplelauncher.java"));
        for (String repository : REPOSITORIES) {
            output.println("\t" + repository);
        }
        output.println(RULE);
        output.flush();
    }

    /**
     * The section as HTML, for the end of the page.
     * @return the markup
     */
    public static String html() {
        StringBuilder html = new StringBuilder();
        html.append("<div class=\"find-out-more\">\n")
            .append("  <h2>").append(HEADING).append("</h2>\n")
            .append("  <ul>\n")
            .append("    <li><a href=\"")
            .append(customElements(
                "pipeline.developer-examples.clientside-element-mvc-example.jsp")
                .replace("&", "&amp;"))
            .append("\">Custom flow elements</a></li>\n");
        for (String repository : REPOSITORIES) {
            html.append("    <li><a href=\"").append(repository).append("\">")
                .append(repository).append("</a></li>\n");
        }
        html.append("  </ul>\n</div>\n");
        return html.toString();
    }
}
