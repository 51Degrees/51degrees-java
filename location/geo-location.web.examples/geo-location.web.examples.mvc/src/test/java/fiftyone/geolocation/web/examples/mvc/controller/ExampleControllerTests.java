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

package fiftyone.geolocation.web.examples.mvc.controller;

import fiftyone.geolocation.core.data.GeoData;
import fiftyone.geolocation.examples.FindOutMore;
import fiftyone.geolocation.web.examples.mvc.ExampleLauncher;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.web.mvc.components.FlowDataProvider;
import org.junit.Test;
import org.springframework.ui.ModelMap;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Checks what the MVC example's controller gives its page for a resource
 * key that does not include Town, or none of the properties, and that the
 * page shows each value under its own label and ends with the Find out
 * more section.
 */
public class ExampleControllerTests {

    private static AspectPropertyValue<String> value(String text) {
        return new AspectPropertyValueDefault<>(text);
    }

    @Test
    public void get_GivesThePaidMessageAndFindOutMore() {
        GeoData geo = mock(GeoData.class);
        when(geo.getCountry()).thenReturn(value("the-country"));
        AspectPropertyValue<String> none = new AspectPropertyValueDefault<>();
        none.setNoValueMessage("No location evidence.");
        when(geo.getState()).thenReturn(none);
        when(geo.getCounty()).thenReturn(value("the-county"));
        when(geo.getTown()).thenThrow(new PropertyMissingException(
            null, "Town", "Not in the key"));
        FlowData data = mock(FlowData.class);
        when(data.get(GeoData.class)).thenReturn(geo);
        FlowDataProvider provider = mock(FlowDataProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(provider.getFlowData(request)).thenReturn(data);

        ModelMap model = new ModelMap();
        assertEquals("example",
            new ExampleController(provider).get(model, request));
        assertEquals("the-country", model.get("country"));
        assertEquals("the-county", model.get("county"));
        assertEquals("Unknown: No location evidence.", model.get("state"));
        String configure = FindOutMore.link("configure",
            ExampleLauncher.EXAMPLE_TAG, "create-key")
            .replace("&", "&amp;");
        assertTrue(String.valueOf(model.get("town")),
            String.valueOf(model.get("town")).startsWith(
                "not in the Resource Key in use. It needs a paid Resource " +
                "Key: create one that includes it at <a href=\"" +
                configure + "\">"));
        assertEquals(ExampleLauncher.findOutMoreHtml(),
            model.get("findOutMore"));
    }

    /**
     * A free Resource Key has Country, and not Town, County or State. With
     * a key that includes none of them, the page says where to create a
     * Resource Key that includes Country, that Town needs a paid one, and
     * that County and State need a Pro or Bespoke one.
     */
    @Test
    public void get_KeyWithoutProperties_CountryIsFreeTheRestArePaid() {
        GeoData geo = mock(GeoData.class);
        when(geo.getCountry()).thenThrow(new PropertyMissingException(
            null, "Country", "Not in the key"));
        when(geo.getState()).thenThrow(new PropertyMissingException(
            null, "State", "Not in the key"));
        when(geo.getCounty()).thenThrow(new PropertyMissingException(
            null, "County", "Not in the key"));
        when(geo.getTown()).thenThrow(new PropertyMissingException(
            null, "Town", "Not in the key"));
        FlowData data = mock(FlowData.class);
        when(data.get(GeoData.class)).thenReturn(geo);
        FlowDataProvider provider = mock(FlowDataProvider.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(provider.getFlowData(request)).thenReturn(data);

        ModelMap model = new ModelMap();
        new ExampleController(provider).get(model, request);
        assertEquals(FindOutMore.htmlText(
            FindOutMore.notInKey(ExampleLauncher.EXAMPLE_TAG)),
            model.get("country"));
        assertEquals(FindOutMore.htmlText(
            FindOutMore.needsPaidKey("Town", ExampleLauncher.EXAMPLE_TAG)),
            model.get("town"));
        String pro = FindOutMore.htmlText(
            FindOutMore.needsPaidKey("County", ExampleLauncher.EXAMPLE_TAG));
        assertEquals(pro, model.get("county"));
        assertEquals(pro, model.get("state"));
        assertTrue(pro, pro.startsWith("not in the Resource Key in use. It " +
            "needs a Pro or Bespoke Resource Key: create one that includes " +
            "it at <a href=\"https://51degrees.com/configure?"));
        assertFalse(String.valueOf(model.get("country")),
            String.valueOf(model.get("country"))
                .contains("configuration page"));
    }

    @Test
    public void page_LabelsEachValueAndEndsWithFindOutMore()
        throws IOException {
        // A checkout on Windows can end each line with \r\n, so the lines
        // are compared with \n alone.
        String page = new String(Files.readAllBytes(Paths.get(
            System.getProperty("basedir", "."),
            "src/main/webapp/WEB-INF/views/example.jsp")),
            StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(page, page.contains("<dt><strong>Country</strong></dt>\n" +
            "        <dd>${country}</dd>"));
        assertTrue(page, page.contains("<dt><strong>County</strong></dt>\n" +
            "        <dd>${county}</dd>"));
        assertTrue(page, page.contains(
            "fieldValues.push([\"County\", data.location.county]);"));
        assertFalse(page, page.contains("fieldValue.push("));
        assertFalse(page, page.contains("dv>") || page.contains("'dv'"));
        assertFalse(page, page.contains("sever-side"));
        assertTrue(page, page.indexOf("${findOutMore}") >
            page.lastIndexOf("</script>"));
    }
}
