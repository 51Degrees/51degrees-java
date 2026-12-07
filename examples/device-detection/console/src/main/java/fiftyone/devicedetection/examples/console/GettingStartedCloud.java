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

package fiftyone.devicedetection.examples.console;

import fiftyone.devicedetection.examples.shared.FindOutMore;
import fiftyone.devicedetection.DeviceDetectionPipelineBuilder;
import fiftyone.devicedetection.cloud.flowelements.DeviceDetectionCloudEngine;
import fiftyone.devicedetection.examples.shared.DataFileHelper;
import fiftyone.devicedetection.examples.shared.KeyHelper;
import fiftyone.devicedetection.examples.shared.EvidenceHelper;
import fiftyone.devicedetection.shared.DeviceData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.OutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static fiftyone.common.testhelpers.LogbackHelper.configureLogback;
import static fiftyone.devicedetection.examples.shared.PropertyHelper.asString;
import static fiftyone.devicedetection.examples.shared.PropertyHelper.asStringOrUnknown;
import static fiftyone.devicedetection.examples.shared.PropertyHelper.tryGet;
import static fiftyone.pipeline.util.FileFinder.getFilePath;

/**
 * Provides an illustration of the fundamental elements of carrying out device detection using
 * our "cloud" service. Meaning that you don't host the datafile on your server, but request
 * detection to be carried out on our servers.
 * <p>
 * In order to use the cloud service you will need to obtain a "Resource Key".
 * A resource key configured with the properties this example uses can be
 * created at
 * <a href="https://51degrees.com/configure/jqz435Nc?utm_source=code&amp;utm_medium=example&amp;utm_campaign=51degrees-java&amp;utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-gettingstartedcloud.java&amp;utm_term=gettingstartedcloud">https://51degrees.com/configure/jqz435Nc?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-gettingstartedcloud.java&utm_term=gettingstartedcloud-2</a>
 * <p>
 * The concepts of "pipeline", "flow data", "evidence" and "results" are illustrated.
 */
public class GettingStartedCloud {
    /**
     * This example's tag in the links of its "Find out more" section.
     */
    private static final String EXAMPLE_TAG =
            "console-src-main-java-fiftyone-devicedetection-examples-console-gettingstartedcloud.java";

    private static final Logger logger = LoggerFactory.getLogger(GettingStartedCloud.class);

    /**
     * Where to ask about a resource key with the paid properties, tagged
     * with this example.
     */
    static final String CONTACT_US =
            FindOutMore.link("contact-us", EXAMPLE_TAG, "paid-properties");

    /**
     * The configuration page, tagged with this example, which creates a
     * Resource Key with the properties this example uses.
     */
    static final String CONFIGURE =
            FindOutMore.link(KeyHelper.FREE_PROPERTIES_CONFIGURATION,
                    EXAMPLE_TAG, "create-key");

    /**
     * The resource key can be supplied as an argument to this program, or
     * as an environment variable or Java system property called
     * "_51DEGREES_RESOURCE_KEY". With none,
     * the example says how to get one and ends.
     */
    public static void main(String[] args) throws Exception {
        configureLogback(getFilePath("logback.xml"));
        String resourceKey = KeyHelper.findResourceKey(
                args.length > 0 ? args[0] : null,
                KeyHelper.RESOURCE_KEY_VARIABLE);
        if (resourceKey == null) {
            KeyHelper.writeNoResourceKey(System.out, EXAMPLE_TAG,
                    KeyHelper.RESOURCE_KEY_VARIABLE,
                    KeyHelper.FREE_PROPERTIES_CONFIGURATION);
            FindOutMore.write(System.out, EXAMPLE_TAG,
                    FindOutMore.CLOUD_REPOSITORIES);
            return;
        }

        // prepare 'evidence' for use in pipeline (see below)
        List<Map<String, String>> evidence = EvidenceHelper.setUpEvidence();
        run(resourceKey, evidence, System.out);
        FindOutMore.write(System.out, EXAMPLE_TAG,
                FindOutMore.CLOUD_REPOSITORIES);
    }

    /**
     * Run the example
     * @param resourceKey a 51Degrees "resource key"
     * @param evidenceList a List&lt;Map&lt;String, String>> representing evidence
     * @param outputStream somewhere for the results
     */
    public static void run(String resourceKey,
                           List<Map<String, String>> evidenceList,
                           OutputStream outputStream) throws Exception {
        logger.info("Running GettingStarted Cloud example");

        resourceKey = KeyHelper.getOrSetTestResourceKey(resourceKey);

        /* In this example, we use the DeviceDetectionPipelineBuilder and configure it in code.

        For more information about pipelines in general see the documentation at
        https://51degrees.com/documentation/_pipeline_api__concepts__configuration__builders__index.html?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-gettingstartedcloud.java&utm_term=run

        Note that we close the pipeline in a finally block to control its lifecycle */
        Pipeline pipeline = new DeviceDetectionPipelineBuilder()
                .useCloud(resourceKey)
                .build();
        try {
            // carry out some sample detections
            List<String> missing = new ArrayList<>();
            for (Map<String, String> evidence : evidenceList) {
                missing = analyzeEvidence(evidence, pipeline, outputStream);
            }
            // Say which paid properties the key lacks, when that is known
            DataFileHelper.writePaidKeyNote(
                    new PrintWriter(outputStream), missing, CONFIGURE,
                    CONTACT_US);

            logger.info("All done");
        } finally {
            pipeline.close();
        }
    }

    /**
     * Taking a map of evidence as a parameter, process it in the pipeline
     * supplied and output the device detection results to the output stream.
     * @param evidence a map representing HTTP headers
     * @param pipeline a pipleine set up to process the evidence
     * @param out somewhere to send the detection results
     * @return the paid properties the resource key does not include, or
     *         none when the key's list of properties is not known
     */
    private static List<String> analyzeEvidence(Map<String, String> evidence,
                                                Pipeline pipeline,
                                                OutputStream out) throws Exception {
        List<String> missing;
        PrintWriter writer = new PrintWriter(out);
        /* FlowData is a data structure that is used to convey information required for detection
        and the results of the detection through the pipeline. Information required for
        detection is called "evidence" and usually consists of a number of HTTP Header field
        values, in this case represented by a Map<String, String> of header name/value entries.

        FlowData is closed in a finally block in order to ensure that the unmanaged
        resources allocated by the native device detection library are freed */
        FlowData data = pipeline.createFlowData();
        try {

            // list the evidence
            writer.println("Input values:");
            for (Map.Entry<String, String> entry : evidence.entrySet()) {
                writer.format("\t%s: %s\n", entry.getKey(), entry.getValue());
            }

            // Add the evidence values to the flow data
            data.addEvidence(evidence);

            // Process the flow data.
            data.process();

            writer.println("Results:");
            /* Now that it has been processed, the flow data will have been populated with the result.

            In this case, we want information about the device, which we can get by asking for a
            result matching the "DeviceData" interface. */
            DeviceData device = data.get(DeviceData.class);

            /* The cloud engine has the properties the resource key includes.
            The properties in PAID_PROPERTIES need a paid resource key, so a
            free key does not include them. A free key has IsMobile and
            DeviceType. If the key's list of properties could not be loaded,
            which ones it has is not known, and nothing is said about paid
            properties. */
            DeviceDetectionCloudEngine engine =
                    pipeline.getElement(DeviceDetectionCloudEngine.class);
            boolean loaded = engine.hasLoadedProperties();
            missing = DataFileHelper.missingProperties(
                    loaded, engine.getProperties(),
                    DataFileHelper.PAID_PROPERTIES);

            /* Display the results of the detection, which are called device properties. See the
            property dictionary at https://51degrees.com/developers/property-dictionary?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-devicedetection-examples-console-gettingstartedcloud.java&utm_term=analyzeevidence for
            details of all available properties. */
            writer.println("\tMobile Device: " + asString(device.getIsMobile()));
            // Only a paid resource key has these properties.
            writePaidValue(writer, "Platform Name", loaded, missing,
                    "PlatformName", device::getPlatformName);
            writePaidValue(writer, "Platform Version", loaded, missing,
                    "PlatformVersion", device::getPlatformVersion);
            writePaidValue(writer, "Browser Name", loaded, missing,
                    "BrowserName", device::getBrowserName);
            writePaidValue(writer, "Browser Version", loaded, missing,
                    "BrowserVersion", device::getBrowserVersion);
            writePaidValue(writer, "Hardware Vendor", loaded, missing,
                    "HardwareVendor", device::getHardwareVendor);
            writePaidValue(writer, "Hardware Name", loaded, missing,
                    "HardwareName", device::getHardwareName);
            writer.println("\tDevice Type: " + asString(device.getDeviceType()));
        } finally {
            data.close();
        }
        writer.println();
        writer.flush();
        return missing;
    }

    /**
     * Writes a property that only a paid resource key has, or that it
     * needs a paid resource key when the key in use does not include it.
     * The value is only read when the key includes the property. When the
     * key's list of properties is not known, nothing is said about paid
     * properties.
     */
    private static <T> void writePaidValue(PrintWriter writer,
                                           String name,
                                           boolean loaded,
                                           List<String> missing,
                                           String property,
                                           Supplier<AspectPropertyValue<T>> value) {
        if (missing.contains(property)) {
            writer.println("\t" + name + ": " + DataFileHelper.NEEDS_PAID_KEY);
        } else {
            writer.println("\t" + name + ": " + (loaded ?
                    asString(tryGet(value)) : asStringOrUnknown(value)));
        }
    }
}
/*!
 * @example console/GettingStartedCloud.java
 *
 * @include{doc} example-getting-started-cloud.txt
 *
 * This example is available in full on [GitHub](https://github.com/51Degrees/51degrees-java/blob/main/examples/device-detection/console/src/main/java/fiftyone/devicedetection/examples/console/GettingStartedCloud.java).
 *
 * @include{doc} example-require-resourcekey.txt
 */

