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

package fiftyone.geolocation.examples;

import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;

import java.io.PrintStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes the "Find out more" section that ends each Location example's
 * output, set apart by a rule above and below. It gives the example's page
 * and the Location page on 51degrees.com, each tagged with the example, then
 * the repository.
 */
public final class FindOutMore {

    /**
     * The heading the section starts with.
     */
    public static final String HEADING = "Find out more";

    /**
     * The rule above and below the section.
     */
    public static final String RULE =
        "----------------------------------------------------------------";

    /**
     * The repository the examples come from.
     */
    public static final String REPOSITORY =
        "https://github.com/51Degrees/51degrees-java";

    /**
     * What a campaign tag value may hold.
     */
    private static final Pattern SLUG =
        Pattern.compile("[a-z0-9][a-z0-9._-]*");

    /**
     * A link in a message, which ends at a space or a comma.
     */
    private static final Pattern LINK = Pattern.compile("https://[^\\s,]+");

    /**
     * The location properties the examples show that only a Pro or Bespoke
     * Resource Key has. The other paid ones, such as Town, a paid Resource
     * Key has from Essentials up.
     */
    public static final Set<String> PRO_OR_BESPOKE_PROPERTIES =
        Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "CountryCode", "Region", "State", "County", "Road")));

    private FindOutMore() {
    }

    /**
     * The address of a page on 51degrees.com, tagged with the example and
     * the part of its output that gives the link.
     * @param page the path of the page, such as "contact-us"
     * @param example the example's tag, a lower case slug such as
     *                "geo-location.shell.examples-gettingstarted.java"
     * @param term the part of the output, a lower case slug of at most 60
     *             characters
     * @return the address
     * @throws IllegalArgumentException if a tag is not a lower case slug
     */
    public static String link(String page, String example, String term) {
        for (String tag : new String[]{example, term}) {
            if (tag == null || SLUG.matcher(tag).matches() == false) {
                throw new IllegalArgumentException(
                    "'" + tag + "' is not a lower case slug.");
            }
        }
        if (term.length() > 60) {
            throw new IllegalArgumentException(
                "'" + term + "' is longer than 60 characters.");
        }
        return "https://51degrees.com/" +
            page + "?utm_source=code&utm_medium=example" +
            "&utm_campaign=51degrees-java&utm_content=" + example +
            "&utm_term=" + term;
    }

    /**
     * The contact page, tagged with the example, for a property the
     * resource key in use cannot answer.
     * @param example the example's tag
     * @return the address
     */
    public static String contactUs(String example) {
        return link("contact-us", example, "paid-properties");
    }

    /**
     * Says that a property is not in the Resource Key in use and needs a
     * paid one, or a Pro or Bespoke one for a property in
     * {@link #PRO_OR_BESPOKE_PROPERTIES}. The properties of a Resource Key
     * are chosen when it is created and cannot be changed, so it says to
     * create one that includes the property, or to contact us about which
     * key is needed.
     * @param property the property's name, such as Town
     * @param example the example's tag
     * @return the message
     */
    public static String needsPaidKey(String property, String example) {
        return "not in the Resource Key in use. It needs a " +
            (PRO_OR_BESPOKE_PROPERTIES.contains(property) ?
                "Pro or Bespoke" : "paid") +
            " Resource Key: create one that includes it at " +
            configure(example) + ", or contact us about which key you need " +
            "at " + contactUs(example);
    }

    /**
     * The value of a property that only a paid Resource Key has, such as
     * Region or Town, as text, or {@link #needsPaidKey} when the Resource
     * Key's list of properties does not include it. A property the key
     * includes may still have no value, for example for a place the service
     * cannot find or a request with no location evidence, and that is given
     * as unknown.
     * @param value gets the value, such as geo::getRegion
     * @param property the property's name, such as Region
     * @param example the example's tag
     * @param <T> the type of the value
     * @return the text
     */
    public static <T> String valueOrPaid(
        Supplier<AspectPropertyValue<T>> value,
        String property,
        String example) {
        try {
            return valueOrUnknown(value.get());
        } catch (PropertyMissingException e) {
            return needsPaidKey(property, example);
        }
    }

    /**
     * The configuration page, tagged with the example, where a Resource Key
     * with the properties needed can be created.
     * @param example the example's tag
     * @return the address
     */
    public static String configure(String example) {
        return link("configure", example, "create-key");
    }

    /**
     * Says that a property is not in the Resource Key in use and where to
     * create one that includes it. It is for a property a free Resource Key
     * has, such as Country or IsMobile, so it says nothing about paid keys.
     * @param example the example's tag
     * @return the message
     */
    public static String notInKey(String example) {
        return "not in the Resource Key in use. Create a Resource Key that " +
            "includes it at " + configure(example);
    }

    /**
     * The value of a property that a free resource key has, such as
     * Country or IsMobile, as text, or {@link #notInKey} when the resource
     * key's list of properties does not include it. A property with no
     * value is given as unknown, with the reason.
     * @param value gets the value, such as geo::getCountry
     * @param example the example's tag
     * @param <T> the type of the value
     * @return the text
     */
    public static <T> String valueOrNotInKey(
        Supplier<AspectPropertyValue<T>> value,
        String example) {
        try {
            return valueOrUnknown(value.get());
        } catch (PropertyMissingException e) {
            return notInKey(example);
        }
    }

    private static <T> String valueOrUnknown(AspectPropertyValue<T> property) {
        return property.hasValue() ? String.valueOf(property.getValue()) :
            "Unknown: " + property.getNoValueMessage();
    }

    /**
     * Writes the section.
     * @param output where to write, flushed afterwards
     * @param examplePage the address of the example's page, with its
     *                    campaign tags
     * @param locationPage the address of the Location page, with its
     *                     campaign tags
     */
    public static void write(
        PrintStream output,
        String examplePage,
        String locationPage) {
        output.println();
        output.println(RULE);
        output.println(HEADING);
        output.println("\tThis example: " + examplePage);
        output.println("\tLocation: " + locationPage);
        output.println("\t" + REPOSITORY);
        output.println(RULE);
        output.flush();
    }

    /**
     * The section as HTML, for the end of a web example's page, with the
     * same links as {@link #write}.
     * @param examplePage the address of the example's page, with its
     *                    campaign tags
     * @param locationPage the address of the Location page, with its
     *                     campaign tags
     * @return the markup
     */
    public static String html(String examplePage, String locationPage) {
        return "<div class=\"find-out-more\">\n" +
            "  <h2>" + HEADING + "</h2>\n" +
            "  <ul>\n" +
            "    <li><a href=\"" + escape(examplePage) +
            "\">This example</a></li>\n" +
            "    <li><a href=\"" + escape(locationPage) +
            "\">Location</a></li>\n" +
            "    <li><a href=\"" + REPOSITORY + "\">" + REPOSITORY +
            "</a></li>\n" +
            "  </ul>\n" +
            "</div>\n";
    }

    /**
     * Text as HTML, with each link in it, such as those in
     * {@link #needsPaidKey} and {@link #notInKey}, made one that can be
     * followed. A link ends at a space or a comma.
     * @param text the text
     * @return the markup
     */
    public static String htmlText(String text) {
        StringBuilder html = new StringBuilder();
        Matcher matcher = LINK.matcher(text);
        int end = 0;
        while (matcher.find()) {
            String address = escape(matcher.group());
            html.append(escape(text.substring(end, matcher.start())))
                .append("<a href=\"").append(address).append("\">")
                .append(address).append("</a>");
            end = matcher.end();
        }
        return html.append(escape(text.substring(end))).toString();
    }

    /**
     * Text made safe to put in an HTML page.
     * @param text the text
     * @return the text with the characters HTML gives a meaning escaped
     */
    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;");
    }
}
