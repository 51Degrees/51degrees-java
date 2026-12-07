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
import static org.junit.Assert.assertFalse;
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

    private static final String CONFIGURE =
        "https://51degrees.com/configure?utm_source=code" +
        "&utm_medium=example&utm_campaign=51degrees-java" +
        "&utm_content=" + EXAMPLE + "&utm_term=create-key";

    /** For a property a paid Resource Key has from Essentials up. */
    private static final String NEEDS_PAID_KEY =
        "not in the Resource Key in use. It needs a paid Resource Key: " +
        "create one that includes it at " + CONFIGURE + ", or contact us " +
        "about which key you need at " + CONTACT_US;

    /** For a property only a Pro or Bespoke Resource Key has. */
    private static final String NEEDS_PRO_KEY =
        "not in the Resource Key in use. It needs a Pro or Bespoke " +
        "Resource Key: create one that includes it at " + CONFIGURE +
        ", or contact us about which key you need at " + CONTACT_US;

    /**
     * The properties of a Resource Key cannot be changed once it is
     * created, so no message may say to add a property to one.
     * @param message the message
     */
    private static void assertNeverSaysToAddToAKey(String message) {
        assertFalse(message, message.toLowerCase().contains("add it"));
        assertFalse(message, message.toLowerCase().contains("add them"));
        assertFalse(message,
            message.toLowerCase().contains("on the configuration page"));
    }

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
    public void needsPaidKey_SaysToCreateAKeyOrContactUs() {
        assertEquals(NEEDS_PAID_KEY, FindOutMore.needsPaidKey("Town", EXAMPLE));
        assertTrue(NEEDS_PAID_KEY.endsWith(CONTACT_US));
        assertNeverSaysToAddToAKey(FindOutMore.needsPaidKey("Town", EXAMPLE));
    }

    /**
     * Region, County, State, CountryCode, and Road are only in the Pro and
     * Bespoke Resource Keys, so the message names those, not any paid key.
     */
    @Test
    public void needsPaidKey_ProOrBespokeProperty_NamesThoseKeys() {
        for (String property : new String[]{
            "Region", "County", "State", "CountryCode", "Road"}) {
            assertEquals(property, NEEDS_PRO_KEY,
                FindOutMore.needsPaidKey(property, EXAMPLE));
            assertNeverSaysToAddToAKey(
                FindOutMore.needsPaidKey(property, EXAMPLE));
        }
    }

    @Test
    public void valueOrPaid_PropertyTheKeyLacks_NeedsAPaidKey() {
        assertEquals(NEEDS_PAID_KEY, FindOutMore.<String>valueOrPaid(() -> {
            throw new PropertyMissingException(null, "Town", "Not in the key");
        }, "Town", EXAMPLE));
        assertEquals(NEEDS_PRO_KEY, FindOutMore.<String>valueOrPaid(() -> {
            throw new PropertyMissingException(null, "Region",
                "Not in the key");
        }, "Region", EXAMPLE));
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
            FindOutMore.valueOrPaid(() -> none, "Town", EXAMPLE));
    }

    @Test
    public void valueOrPaid_Value_IsTheValue() {
        assertEquals("United Kingdom", FindOutMore.valueOrPaid(
            () -> new AspectPropertyValueDefault<>("United Kingdom"),
            "Town", EXAMPLE));
    }

    @Test
    public void notInKey_SaysToCreateAKeyThatIncludesIt() {
        assertEquals("not in the Resource Key in use. Create a Resource Key " +
            "that includes it at " + CONFIGURE,
            FindOutMore.notInKey(EXAMPLE));
        assertTrue(TAGGED.matcher(FindOutMore.configure(EXAMPLE)).matches());
        assertNeverSaysToAddToAKey(FindOutMore.notInKey(EXAMPLE));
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
    public void htmlText_MakesEachLinkOneToFollow() {
        String configure = CONFIGURE.replace("&", "&amp;");
        String contact = CONTACT_US.replace("&", "&amp;");
        assertEquals("Town: not in the Resource Key in use. It needs a paid " +
                "Resource Key: create one that includes it at <a href=\"" +
                configure + "\">" + configure + "</a>, or contact us about " +
                "which key you need at <a href=\"" + contact + "\">" +
                contact + "</a>",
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
