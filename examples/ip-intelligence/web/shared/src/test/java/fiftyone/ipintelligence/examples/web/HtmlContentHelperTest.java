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

package fiftyone.ipintelligence.examples.web;

import fiftyone.ipintelligence.examples.shared.FindOutMore;
import fiftyone.ipintelligence.examples.web.HtmlContentHelper.ContactMessageVariant;
import org.junit.Test;

import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Checks the link in the contact-us message banner.
 */
public class HtmlContentHelperTest {

    private static final String HELPER_TAG =
        "web-shared-src-main-java-fiftyone-ipintelligence-examples-web-htmlcontenthelper.java";

    private static void assertLinkOnce(String banner, String tag) {
        assertEquals(banner, 2,
            banner.split(Pattern.quote("51degrees.com/contact-us"), -1).length);
        assertTrue(banner, banner.contains("href=\"" +
            FindOutMore.link("contact-us", tag, "contact-us") + "\""));
    }

    @Test
    public void Banner_GivesTheExamplesLinkOnce() {
        for (ContactMessageVariant variant : ContactMessageVariant.values()) {
            assertLinkOnce(HtmlContentHelper.getContactMessage(
                variant, true, "test-example"), "test-example");
        }
    }

    @Test
    public void Banner_NotShown_IsEmpty() {
        for (ContactMessageVariant variant : ContactMessageVariant.values()) {
            assertEquals("", HtmlContentHelper.getContactMessage(
                variant, false, "test-example"));
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void Banner_WithNoTag_IsTaggedWithTheHelper() {
        for (ContactMessageVariant variant : ContactMessageVariant.values()) {
            assertLinkOnce(HtmlContentHelper.getContactMessage(variant, true),
                HELPER_TAG);
        }
    }
}
