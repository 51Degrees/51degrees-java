/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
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
import fiftyone.ipintelligence.shared.IPIntelligenceData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.engines.fiftyone.data.FiftyOneAspectPropertyMetaData;
import fiftyone.pipeline.engines.services.MissingPropertyReason;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import org.junit.Test;
import org.mockito.stubbing.Answer;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.Date;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Builds the example's page from values that hold characters HTML gives a
 * meaning, and checks that the page shows each value as it is.
 */
public class PageValuesTest {

    private static final String VALUE = "Smith & \"Sons\" <b>Ltd</b>";

    private static final String SHOWN =
        "Smith &amp; &quot;Sons&quot; &lt;b&gt;Ltd&lt;/b&gt;";

    private static int count(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    private static String page() throws Exception {
        // Every property but one is missing.
        Answer<Object> missing = call -> {
            String name = call.getMethod().getName().substring(3);
            if (name.equals("RegisteredName")) {
                return new AspectPropertyValueDefault<>(VALUE);
            }
            throw new PropertyMissingException(
                MissingPropertyReason.Unknown, name, name + " is missing.");
        };
        FlowData flowData = mock(FlowData.class, RETURNS_DEEP_STUBS);
        doReturn(mock(DeviceData.class, missing))
            .when(flowData).get(DeviceData.class);
        doReturn(mock(IPIntelligenceData.class, missing))
            .when(flowData).get(IPIntelligenceData.class);
        when(flowData.getEvidence().asKeyMap()).thenReturn(
            Collections.singletonMap("header.user-agent", VALUE));
        Pipeline pipeline = mock(Pipeline.class);
        when(flowData.getPipeline()).thenReturn(pipeline);
        EvidenceKeyFilter filter = mock(EvidenceKeyFilter.class);
        when(filter.include(any())).thenReturn(true);
        DeviceDetectionHashEngine ddEngine =
            mock(DeviceDetectionHashEngine.class);
        when(ddEngine.getEvidenceKeyFilter()).thenReturn(filter);
        when(ddEngine.getDataSourceTier()).thenReturn("Lite");
        when(pipeline.getElement(DeviceDetectionHashEngine.class))
            .thenReturn(ddEngine);
        IPIntelligenceOnPremiseEngine ipiEngine =
            mock(IPIntelligenceOnPremiseEngine.class);
        FiftyOneAspectPropertyMetaData property =
            mock(FiftyOneAspectPropertyMetaData.class);
        when(property.getName()).thenReturn("RegisteredName");
        doReturn(Collections.singletonList(property))
            .when(ipiEngine).getProperties();
        when(ipiEngine.getEvidenceKeyFilter()).thenReturn(filter);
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
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getParameter("client-ip")).thenReturn(VALUE);
        example.processRequest(request, response);
        return page.toString();
    }

    @Test
    public void Page_ShowsEachValueAsItIs() throws Exception {
        String page = page();
        assertFalse(page, page.contains(VALUE));
        // It is the address, the property, and the evidence.
        assertEquals(page, 3, count(page, SHOWN));
    }
}
