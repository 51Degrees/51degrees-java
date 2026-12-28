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

import fiftyone.devicedetection.shared.DeviceData;
import fiftyone.geolocation.core.data.GeoData;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Checks which properties the Combining Services example treats as free
 * and which as paid, against the free cloud product, which has Country and
 * IsMobile. With a Resource Key that includes neither, the example says
 * where to create a Resource Key that includes each, and never says it
 * needs a paid key.
 */
public class CombiningServicesPropertiesTests {

    @Test
    public void writeValues_KeyWithoutTheFreeProperties_SaysToCreateAKey() {
        String output = KeyWithoutProperties.written(out ->
            CombiningServices.writeValues(out,
                KeyWithoutProperties.results(GeoData.class),
                KeyWithoutProperties.results(DeviceData.class)));
        String notInKey =
            FindOutMore.notInKey(CombiningServices.EXAMPLE_TAG);
        assertEquals("Country: " + notInKey + "\n" +
            "IsMobile: " + notInKey + "\n", output);
        assertFalse(output, output.contains("paid"));
        assertFalse(output, output.contains("contact-us"));
        assertFalse(output, output.contains("configuration page"));
        assertTrue(output, output.startsWith("Country: not in the Resource " +
            "Key in use. Create a Resource Key that includes it at " +
            "https://51degrees.com/configure?"));
    }
}
