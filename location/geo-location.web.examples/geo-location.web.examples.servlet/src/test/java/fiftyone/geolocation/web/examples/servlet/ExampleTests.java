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

package fiftyone.geolocation.web.examples.servlet;

import fiftyone.geolocation.core.data.GeoData;
import fiftyone.geolocation.examples.FindOutMore;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Renders the servlet example's page for a resource key that does not
 * include Town, or none of the properties, and checks the labels, the
 * messages for a property the key does not include and the Find out more
 * section.
 */
public class ExampleTests {

    private static AspectPropertyValue<String> value(String text) {
        return new AspectPropertyValueDefault<>(text);
    }

    @Test
    public void page_ShowsEachValueUnderItsLabelAndEndsWithFindOutMore()
        throws Exception {
        GeoData geo = mock(GeoData.class);
        when(geo.getCountry()).thenReturn(value("the-country"));
        when(geo.getState()).thenReturn(value("the-state"));
        when(geo.getCounty()).thenReturn(value("the-county"));
        when(geo.getTown()).thenThrow(new PropertyMissingException(
            null, "Town", "Not in the key"));
        FlowData data = mock(FlowData.class);
        when(data.get(GeoData.class)).thenReturn(geo);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter text = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(text));

        Example example = new Example();
        example.flowDataProvider = r -> data;
        example.processRequest(request, response);
        String page = text.toString();

        assertTrue(page, page.contains("<dt><strong>Country</strong></dt>\n" +
            "        <dd>the-country</dd>"));
        assertTrue(page, page.contains("<dt><strong>County</strong></dt>\n" +
            "        <dd>the-county</dd>"));
        String configure = FindOutMore.link("configure",
            Example.EXAMPLE_TAG, "create-key").replace("&", "&amp;");
        assertTrue(page, page.contains("<dt><strong>Town/City</strong></dt>\n" +
            "        <dd>not in the Resource Key in use. It needs a paid " +
            "Resource Key: create one that includes it at <a href=\"" +
            configure + "\">"));
        assertFalse(page, page.contains("configuration page"));
        assertTrue(page, page.contains("server-side"));
        assertFalse(page, page.contains("sever-side"));
        assertTrue(page, page.contains(
            "fieldValues.push([\"County\", data.location.county]);"));
        assertFalse(page, page.contains("fieldValue.push("));
        assertFalse(page, page.contains("dv>") || page.contains("'dv'"));
        assertTrue(page, page.indexOf(Example.findOutMoreHtml()) >
            page.indexOf("</script>"));
        assertTrue(page, page.trim().endsWith("</html>"));
    }

    /**
     * A free Resource Key has Country, and not Town, County or State. With
     * a key that includes none of them, the page says where to create a
     * Resource Key that includes Country, that Town needs a paid one, and
     * that County and State need a Pro or Bespoke one.
     */
    @Test
    public void page_KeyWithoutProperties_CountryIsFreeTheRestArePaid()
        throws Exception {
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
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter text = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(text));

        Example example = new Example();
        example.flowDataProvider = r -> data;
        example.processRequest(request, response);
        String page = text.toString();

        String notInKey = FindOutMore.htmlText(
            FindOutMore.notInKey(Example.EXAMPLE_TAG));
        String paid = FindOutMore.htmlText(
            FindOutMore.needsPaidKey("Town", Example.EXAMPLE_TAG));
        String pro = FindOutMore.htmlText(
            FindOutMore.needsPaidKey("State", Example.EXAMPLE_TAG));
        assertTrue(page, page.contains("<dt><strong>Country</strong></dt>\n" +
            "        <dd>" + notInKey + "</dd>"));
        assertTrue(page, page.contains("<dt><strong>State</strong></dt>\n" +
            "        <dd>" + pro + "</dd>"));
        assertTrue(page, page.contains("<dt><strong>County</strong></dt>\n" +
            "        <dd>" + pro + "</dd>"));
        assertTrue(page, page.contains("<dt><strong>Town/City</strong></dt>\n" +
            "        <dd>" + paid + "</dd>"));
        assertTrue(pro, pro.startsWith("not in the Resource Key in use. It " +
            "needs a Pro or Bespoke Resource Key: create one that includes " +
            "it at <a href=\"https://51degrees.com/configure?"));
        assertFalse(page, page.contains("configuration page"));
    }
}
