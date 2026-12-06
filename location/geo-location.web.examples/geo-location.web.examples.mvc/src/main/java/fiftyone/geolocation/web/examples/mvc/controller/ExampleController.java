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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ModelMap;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import fiftyone.pipeline.web.mvc.components.FlowDataProvider;

import javax.servlet.http.HttpServletRequest;
import java.util.function.Supplier;

/** Shows the location of the request on the example page. */
@Controller
@RequestMapping("/")
public class ExampleController {

    private FlowDataProvider flowDataProvider;

    /**
     * Create a new instance.
     *
     * @param flowDataProvider gives the Flow Data for each request
     */
    @Autowired
    public ExampleController(FlowDataProvider flowDataProvider) {
        this.flowDataProvider = flowDataProvider;
    }

    /**
     * Show the location of the request.
     *
     * @param model holds the values the page shows
     * @param request the request to find the location of
     * @return the name of the view
     */
    @RequestMapping(method = RequestMethod.GET)
    public String get(ModelMap model, HttpServletRequest request) {
        // A Flow Data cannot be used by two threads at once. Work handed to
        // another thread or task gets the values it needs, read here on the
        // request's thread, not the Flow Data.
        FlowData data = flowDataProvider.getFlowData(request);
        GeoData geo = data.get(GeoData.class);

        // The first request has no location evidence, so a property with
        // no value is expected. Town, County and State need a paid Resource
        // Key, so when the key does not include one the page says so, with
        // a link to the contact page tagged with this example. A free key
        // has Country, so when the key does not include it the page says
        // to add it on the configuration page.
        model.addAttribute("town", paidValue(geo::getTown));
        model.addAttribute("county", paidValue(geo::getCounty));
        model.addAttribute("state", paidValue(geo::getState));
        model.addAttribute("country", FindOutMore.htmlText(
            FindOutMore.valueOrNotInKey(
                geo::getCountry, ExampleLauncher.EXAMPLE_TAG)));
        model.addAttribute("findOutMore", ExampleLauncher.findOutMoreHtml());
        return "example";
    }

    /**
     * A value that needs a paid Resource Key, for the page, as HTML.
     */
    private static String paidValue(
        Supplier<AspectPropertyValue<String>> value) {
        return FindOutMore.htmlText(FindOutMore.valueOrPaid(
            value, ExampleLauncher.EXAMPLE_TAG));
    }
}