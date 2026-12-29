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

import fiftyone.devicedetection.hash.engine.onpremise.flowelements.DeviceDetectionHashEngine;
import fiftyone.devicedetection.shared.DeviceData;
import fiftyone.ipintelligence.engine.onpremise.flowelements.IPIntelligenceOnPremiseEngine;
import fiftyone.ipintelligence.examples.shared.FindOutMore;
import fiftyone.ipintelligence.shared.IPIntelligenceData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.engines.services.MissingPropertyReason;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import org.junit.Test;
import org.mockito.stubbing.Answer;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Date;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Builds the example's page with old free data files that have none of its
 * properties, and checks that the page gives the link to the contact page
 * once, and that its links are tagged with the example's file.
 */
public class ContactLinkTest {

    private static final String TAG =
        "web-getting-started.mixed-src-main-java-fiftyone-ipintelligence-examples-web-gettingstartedwebmixed.java";

    private static final String CONTACT_US =
        FindOutMore.link("contact-us", TAG, "contact-us");

    private static int count(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    private static String page() throws Exception {
        // Every property is one that is missing.
        Answer<Object> missing = call -> {
            String name = call.getMethod().getName().substring(3);
            throw new PropertyMissingException(
                MissingPropertyReason.Unknown, name, name + " is missing.");
        };
        FlowData flowData = mock(FlowData.class, RETURNS_DEEP_STUBS);
        doReturn(mock(DeviceData.class, missing))
            .when(flowData).get(DeviceData.class);
        doReturn(mock(IPIntelligenceData.class, missing))
            .when(flowData).get(IPIntelligenceData.class);
        Pipeline pipeline = mock(Pipeline.class);
        when(flowData.getPipeline()).thenReturn(pipeline);
        DeviceDetectionHashEngine ddEngine =
            mock(DeviceDetectionHashEngine.class);
        when(ddEngine.getDataSourceTier()).thenReturn("Lite");
        when(pipeline.getElement(DeviceDetectionHashEngine.class))
            .thenReturn(ddEngine);
        IPIntelligenceOnPremiseEngine ipiEngine =
            mock(IPIntelligenceOnPremiseEngine.class);
        when(ipiEngine.getDataFilePublishedDate()).thenReturn(new Date(0));
        when(pipeline.getElement(IPIntelligenceOnPremiseEngine.class))
            .thenReturn(ipiEngine);
        FlowDataProviderCore provider = mock(FlowDataProviderCore.class);
        when(provider.getFlowData(any())).thenReturn(flowData);
        StringWriter page = new StringWriter();
        HttpServletResponse response = mock(HttpServletResponse.class);
        when(response.getWriter()).thenReturn(new PrintWriter(page));

        GettingStartedWebMixed example = new GettingStartedWebMixed();
        example.flowDataProvider = provider;
        example.processRequest(mock(HttpServletRequest.class), response);
        return page.toString();
    }

    @Test
    public void Page_GivesTheContactLinkOnce() throws Exception {
        String page = page();
        assertEquals(page, 1, count(page, "51degrees.com/contact-us"));
        assertTrue(page, page.contains(CONTACT_US));
    }

    @Test
    public void Page_LinksAreTaggedWithTheExample() throws Exception {
        String page = page();
        assertTrue(page, count(page, "utm_content=") > 1);
        assertEquals(page, count(page, "utm_content="),
            count(page, "utm_content=" + TAG + "&"));
    }
}
