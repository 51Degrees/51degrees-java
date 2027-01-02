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

package controller;

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.developerexamples.clientsideelement.flowelements.SimpleClientSideElementBuilder;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ui.ModelMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks the message the controller gives the example's page.
 */
public class ExampleControllerTest {

    /** The message for a request with this date of birth. */
    private static String message(String dateOfBirth) throws Exception {
        try (Pipeline pipeline = new PipelineBuilder(
                LoggerFactory.getILoggerFactory())
                .addFlowElement(new SimpleClientSideElementBuilder(
                    LoggerFactory.getILoggerFactory()).build())
                .build();
             FlowData data = pipeline.createFlowData()) {
            data.addEvidence("cookie.date-of-birth", dateOfBirth);
            data.process();
            ModelMap model = new ModelMap();
            assertEquals("example",
                new ExampleController(request -> data).get(model, null));
            return (String) model.get("message");
        }
    }

    @Test
    public void message_GivesTheStarSign() throws Exception {
        assertEquals("With a date of birth of 01/04/1990, your star sign " +
            "is Aries", message("01/04/1990"));
    }

    @Test
    public void message_ShowsTheDateAsItIs() throws Exception {
        assertEquals("With a date of birth of 1 &lt; 2 &amp; 3, your star " +
            "sign is Unknown", message("1 < 2 & 3"));
    }
}
