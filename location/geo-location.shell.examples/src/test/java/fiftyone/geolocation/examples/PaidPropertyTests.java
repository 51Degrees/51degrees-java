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
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests of the tagged links, the messages for a property that needs a paid
 * Resource Key and for a free property the key does not include, and the
 * HTML Find out more section that the Location examples share.
 */
public class PaidPropertyTests {

    private static final String EXAMPLE =
        "geo-location.shell.examples-gettingstarted.java";

    /** The five UTM parameters, in the order the link check expects. */
    private static final Pattern TAGGED = Pattern.compile(
        "https://51degrees[.]com/[^?#]*[?]utm_source=code" +
        "&utm_medium=example&utm_campaign=51degrees-java" +
        "&utm_content=[a-z0-9][a-z0-9._-]*" +
        "&utm_term=[a-z0-9][a-z0-9._-]{0,59}");

    private static final String CONTACT_US =
        "https://51degrees.com/contact-us?utm_source=code" +
        "&utm_medium=example&utm_campaign=51degrees-java" +
        "&utm_content=" + EXAMPLE + "&utm_term=paid-properties";

    private static final String NEEDS_PAID_KEY =
        "needs a paid Resource Key. If yours is paid, add it on the " +
        "configuration page. If it is free, contact us about a paid one at " +
        CONTACT_US;

    @Test
    public void link_HasTheFiveParametersInOrder() {
        assertEquals(CONTACT_US, FindOutMore.contactUs(EXAMPLE));
        assertTrue(TAGGED.matcher(FindOutMore.contactUs(EXAMPLE)).matches());
        assertThrows(IllegalArgumentException.class,
            () -> FindOutMore.link("contact-us", "Not A Slug", "term"));
        assertThrows(IllegalArgumentException.class,
            () -> FindOutMore.link("contact-us", EXAMPLE,
                "a-term-that-is-much-longer-than-sixty-characters-is-refused-here"));
    }

    @Test
    public void needsPaidKey_EndsWithTheContactLink() {
        assertEquals(NEEDS_PAID_KEY, FindOutMore.needsPaidKey(EXAMPLE));
        assertTrue(NEEDS_PAID_KEY.endsWith(CONTACT_US));
    }

    @Test
    public void valueOrPaid_PropertyTheKeyLacks_NeedsAPaidKey() {
        assertEquals(NEEDS_PAID_KEY, FindOutMore.<String>valueOrPaid(() -> {
            throw new PropertyMissingException(null, "Town", "Not in the key");
        }, EXAMPLE));
    }

    /**
     * A property the key includes but which has no value, such as for a
     * place the service cannot find, is unknown and says nothing about a
     * paid key.
     */
    @Test
    public void valueOrPaid_NoValue_IsUnknownNotPaid() {
        AspectPropertyValue<String> none = new AspectPropertyValueDefault<>();
        none.setNoValueMessage("No location evidence.");
        assertEquals("Unknown: No location evidence.",
            FindOutMore.valueOrPaid(() -> none, EXAMPLE));
    }

    @Test
    public void valueOrPaid_Value_IsTheValue() {
        assertEquals("United Kingdom", FindOutMore.valueOrPaid(
            () -> new AspectPropertyValueDefault<>("United Kingdom"),
            EXAMPLE));
    }

    private static final String CONFIGURE =
        "https://51degrees.com/configure?utm_source=code" +
        "&utm_medium=example&utm_campaign=51degrees-java" +
        "&utm_content=" + EXAMPLE + "&utm_term=add-property";

    @Test
    public void notInKey_EndsWithTheConfigurationLink() {
        assertEquals("not in the Resource Key in use. Add it on the " +
            "configuration page at " + CONFIGURE,
            FindOutMore.notInKey(EXAMPLE));
        assertTrue(TAGGED.matcher(FindOutMore.configure(EXAMPLE)).matches());
    }

    /**
     * A property a free key has, such as Country or IsMobile, never gives
     * the paid message, with no value or when the key lacks it.
     */
    @Test
    public void valueOrNotInKey_FreeProperty_NeverMentionsPaidKeys() {
        AspectPropertyValue<String> none = new AspectPropertyValueDefault<>();
        none.setNoValueMessage("No location evidence.");
        assertEquals("Unknown: No location evidence.",
            FindOutMore.valueOrNotInKey(() -> none, EXAMPLE));
        String missing = FindOutMore.<String>valueOrNotInKey(() -> {
            throw new PropertyMissingException(null, "Country",
                "Country is not in the key.");
        }, EXAMPLE);
        assertEquals(FindOutMore.notInKey(EXAMPLE), missing);
        assertTrue(missing, missing.contains("paid") == false);
        assertTrue(missing, missing.contains("contact-us") == false);
        assertEquals("United Kingdom", FindOutMore.valueOrNotInKey(
            () -> new AspectPropertyValueDefault<>("United Kingdom"),
            EXAMPLE));
    }

    @Test
    public void htmlText_MakesTheLinkOneToFollow() {
        String escaped = CONTACT_US.replace("&", "&amp;");
        assertEquals("Town: needs a paid Resource Key. If yours is paid, " +
                "add it on the configuration page. If it is free, contact " +
                "us about a paid one at <a href=\"" + escaped + "\">" +
                escaped + "</a>",
            FindOutMore.htmlText("Town: " + NEEDS_PAID_KEY));
        assertEquals("a &lt;b&gt; &amp; c",
            FindOutMore.htmlText("a <b> & c"));
    }

    @Test
    public void html_HasTheHeadingAndTheLinks() {
        String page = FindOutMore.link("location", EXAMPLE, "find-out-more");
        String html = FindOutMore.html(page, page);
        assertTrue(html, html.contains("<h2>" + FindOutMore.HEADING + "</h2>"));
        assertTrue(html, html.contains(page.replace("&", "&amp;")));
        assertTrue(html, html.contains(FindOutMore.REPOSITORY));
    }
}
