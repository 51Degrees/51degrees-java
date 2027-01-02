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

package fiftyone.devicedetection.examples.console;

import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine;
import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidenceElement;
import fiftyone.pipeline.cloudrequestengine.flowelements.HumanConfidenceElementBuilder;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.PrintStream;

import static fiftyone.common.testhelpers.LogbackHelper.configureLogback;
import static fiftyone.devicedetection.examples.shared.PropertyHelper.asString;
import static fiftyone.pipeline.util.FileFinder.getFilePath;

/**
 * Reads HumanConfidence, which says how likely it is that a person made a
 * request, through a Pipeline that uses our "cloud" service.
 * <p>
 * HumanConfidence and HumanConfidenceSource need a Pro or Bespoke Resource
 * Key. With a key that doesn't include them, each has no value, and the
 * example prints the message that says why.
 * <p>
 * They need a License Key as well, in _51DEGREES_LICENSE_KEY. It has to be
 * valid for Human Confidence, as the same variable can hold the key for data
 * files. With a Resource Key that includes HumanConfidence and no License Key,
 * the cloud seals its answer, so HumanConfidence is Medium on every request
 * and HumanConfidenceSource has no value.
 */
public class HumanConfidenceCloud {
    /**
     * This example's tag in the links of its messages and of its "Find out
     * more" section.
     */
    private static final String EXAMPLE_TAG =
            "console-src-main-java-fiftyone-devicedetection-examples-console-humanconfidencecloud.java";

    /**
     * The name of the License Key's environment variable or Java system
     * property.
     */
    static final String LICENSE_KEY_VARIABLE = "_51DEGREES_LICENSE_KEY";

    /**
     * The resource key can be supplied as an argument to this program, or
     * as an environment variable or Java system property called
     * "_51DEGREES_RESOURCE_KEY". With none, the example says how to get one
     * and ends.
     */
    public static void main(String[] args) throws Exception {
        configureLogback(getFilePath("logback.xml"));
        String resourceKey = KeyHelper.findResourceKey(
                args.length > 0 ? args[0] : null,
                KeyHelper.RESOURCE_KEY_VARIABLE);
        if (resourceKey == null) {
            KeyHelper.writeNoResourceKey(System.out, EXAMPLE_TAG,
                    KeyHelper.RESOURCE_KEY_VARIABLE, "configure/", false);
            System.out.println("HumanConfidence needs a Pro or Bespoke " +
                    "Resource Key. Contact us about one at " +
                    FindOutMore.link("contact-us", EXAMPLE_TAG,
                            "no-resource-key"));
        } else {
            String licenseKey = KeyHelper.getNamedKey(LICENSE_KEY_VARIABLE);
            if (licenseKey == null || licenseKey.trim().isEmpty()) {
                licenseKey = null;
                System.out.println("No " + LICENSE_KEY_VARIABLE + " set. " +
                        "Without one, a Resource Key that includes " +
                        "HumanConfidence always gives Medium.");
            }
            run(resourceKey, licenseKey, System.out);
        }
        FindOutMore.write(System.out, EXAMPLE_TAG,
                FindOutMore.CLOUD_REPOSITORIES);
    }

    /**
     * Run the example
     * @param resourceKey a 51Degrees "resource key"
     * @param licenseKey a 51Degrees License Key, which goes to the cloud
     *                   service only, or null for none
     * @param output where to write the results
     */
    public static void run(
            String resourceKey,
            String licenseKey,
            PrintStream output) throws Exception {
        ILoggerFactory loggerFactory = LoggerFactory.getILoggerFactory();

        // The cloud request engine calls the cloud service, and the human
        // confidence element, which comes after it, reads the answer.
        CloudRequestEngine requestEngine = new CloudRequestEngineBuilder(loggerFactory)
                .setResourceKey(resourceKey)
                .setLicenseKey(licenseKey)
                .build();
        HumanConfidenceElement humanConfidence =
                new HumanConfidenceElementBuilder(loggerFactory)
                        .setRequestEngine(requestEngine)
                        .build();

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(requestEngine)
                .addFlowElement(humanConfidence)
                // ask the pipeline to close the elements with it
                .setAutoCloseElements(true)
                .build();
             FlowData data = pipeline.createFlowData()) {

            // In a web application, the evidence comes from the request.
            data.addEvidence("header.user-agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                            "AppleWebKit/537.36 (KHTML, like Gecko) " +
                            "Chrome/98.0.4758.102 Safari/537.36");
            data.process();

            // HumanConfidence is High, Medium or Low. A property with no
            // value has a message that says why, which asString gives.
            ElementData derived = data.get(HumanConfidenceElement.ELEMENT_DATA_KEY);
            output.println("Results:");
            for (String name : new String[]{
                    HumanConfidenceElement.HUMAN_CONFIDENCE,
                    HumanConfidenceElement.HUMAN_CONFIDENCE_SOURCE}) {
                output.println("\t" + name + ": " +
                        asString((AspectPropertyValue<?>) derived.get(name)));
            }
        }
    }
}
/*!
 * @example console/HumanConfidenceCloud.java
 *
 * This example shows how to read HumanConfidence and HumanConfidenceSource from the 51Degrees
 * Cloud service with a Pipeline, and the message each one gives when it has no value.
 *
 * Both need a Pro or Bespoke Resource Key, and a License Key in `_51DEGREES_LICENSE_KEY`. Without a
 * License Key, and with a Resource Key that includes them, HumanConfidence is always Medium and
 * HumanConfidenceSource has no value. You can
 * [create a Resource Key](https://51degrees.com/configure?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-humanconfidencecloud.java&utm_term=header), or
 * [contact us](https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-humanconfidencecloud.java&utm_term=header)
 * about which key you need.
 *
 * This example is available in full on [GitHub](https://github.com/51Degrees/51degrees-java/blob/main/examples/device-detection/console/src/main/java/fiftyone/devicedetection/examples/console/HumanConfidenceCloud.java).
 */
