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

package fiftyone.geolocation.examples.cloud;

import fiftyone.geolocation.core.data.GeoData;
import fiftyone.geolocation.examples.FindOutMore;
import fiftyone.geolocation.examples.KeyWithoutProperties;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Checks which properties the cloud Getting Started example treats as free
 * and which as paid, against the free cloud product, which has Country and
 * not Region. With a Resource Key that includes neither, the example says
 * where to create a Resource Key that includes Country, and that Region
 * needs a Pro or Bespoke Resource Key.
 */
public class GettingStartedPropertiesTests {

    @Test
    public void writeValues_KeyWithoutProperties_CountryIsFreeRegionIsPaid() {
        String output = KeyWithoutProperties.written(out ->
            GettingStarted.writeValues(out,
                KeyWithoutProperties.results(GeoData.class)));
        assertEquals(
            "Country: " + FindOutMore.notInKey(GettingStarted.EXAMPLE_TAG) +
            "\n" +
            "Region: " +
            FindOutMore.needsPaidKey("Region", GettingStarted.EXAMPLE_TAG) +
            "\n", output);
        assertTrue(output, output.contains("Country: not in the Resource " +
            "Key in use. Create a Resource Key that includes it at " +
            "https://51degrees.com/configure?"));
        assertTrue(output, output.contains("Region: not in the Resource " +
            "Key in use. It needs a Pro or Bespoke Resource Key: create one " +
            "that includes it at https://51degrees.com/configure?"));
        assertFalse(output, output.contains("configuration page"));
    }
}
