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

/*!
 * @example console/OfflineProcessing.java
 *
 * Provides an example of processing a YAML file containing evidence for IP Intelligence.
 * There are 20,000 examples in the supplied file of evidence representing IP addresses.
 *
 * We create an IP Intelligence pipeline to read the data and find out about the associated network information,
 * we write this data to a YAML formatted output stream.
 *
 * This example demonstrates the integration in a simplified form. It intentionally outputs only a
 * small subset of the available properties (the registered network details) to keep the illustration
 * clear. Many more IP Intelligence properties can be enabled - refer to the
 * [Property Dictionary](https://51degrees.com/developers/property-dictionary?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java&utm_term=header)
 * for the complete list. The commented-out `getPopulatedProperties` call further down shows how to
 * output every populated property instead of the fixed subset.
 *
 * As well as explaining the basic operation of offline processing using the defaults, this
 * example compares the time two Performance Profiles take to process the same records, and can be
 * used to experiment with tuning IP Intelligence for performance.
 *
 * Evidence files can be obtained from the [data repository](https://github.com/51Degrees/data).
 *
 * This example is available in full on [GitHub](https://github.com/51Degrees/51degrees-java/blob/main/examples/ip-intelligence/console/src/main/java/fiftyone/ipintelligence/examples/console/OfflineProcessing.java).
 *
 * By default the example uses the free Lite IP Intelligence data file, which it downloads when
 * it is missing, and records Country, which only the Enterprise data file has, as needing it. To
 * obtain an Enterprise data file, please [contact us](https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java&utm_term=header).
 *
 * Required Maven Dependencies:
 * - [com.51degrees:ip-intelligence](https://central.sonatype.com/artifact/com.51degrees/ip-intelligence)
 */

package fiftyone.ipintelligence.examples.console;

import fiftyone.ipintelligence.examples.shared.FindOutMore;
import fiftyone.ipintelligence.IPIntelligencePipelineBuilder;
import fiftyone.ipintelligence.examples.shared.DataFileHelper;
import fiftyone.ipintelligence.engine.onpremise.flowelements.IPIntelligenceOnPremiseEngine;
import fiftyone.ipintelligence.shared.IPIntelligenceData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static fiftyone.common.testhelpers.LogbackHelper.configureLogback;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asString;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asStringProperty;
import static fiftyone.ipintelligence.examples.shared.DataFileHelper.LITE_DATA_FILE_REL_PATH;
import static fiftyone.pipeline.util.FileFinder.getFilePath;

/**
 * Provides an example of processing a YAML file containing evidence for IP Intelligence. There are
 * 20,000 examples in the supplied file of evidence representing IP addresses. For example:
 *
 * <code><pre>
 *   server.client-ip: '96.235.219.216'
 * </pre></code>
 * <p>
 * We create a IP Intelligence pipeline to read the data and find out about the associated IP addresses,
 * we write this data to a YAML formatted output stream.
 * <p>
 * As well as explaining the basic operation of offline processing using the defaults, this example
 * compares the time two Performance Profiles take to process the same records, and can be used to
 * experiment with tuning IP Intelligence for performance.
 */
public class OfflineProcessing {
    /**
     * This example's tag in the links of its "Find out more" section.
     */
    private static final String EXAMPLE_TAG =
            "console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java";

    static final Logger logger = LoggerFactory.getLogger(OfflineProcessing.class);
    // By default the free 51degrees Lite IP Intelligence data file is used from
    // the data repository in cxx/data, and is downloaded if it is missing.
    //
    // Contact us for a copy of the Enterprise data file: https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java&utm_term=datadir
    private static final String dataDir = "ip-intelligence";
    // This 51degrees file of 20,000 examples (distributed with the source)
    // needs to be somewhere in the project space. Additional evidence files
    // can be obtained from the [data repository](https://github.com/51Degrees/data)
    public static final String HEADER_EVIDENCE_YML =
            dataDir + "/evidence.yml";

    // the number of records to write to the output
    private static final int RECORDS_TO_WRITE = 20;
    // the most records to time each performance profile with
    private static final int RECORDS_TO_TIME = 1000;

    // The profiles to compare. LowMemory reads the data file from disk as it
    // is needed, and Balanced keeps part of it in memory. HighPerformance and
    // MaxPerformance can be added where there is memory to hold the data file.
    private static final Constants.PerformanceProfiles[] PROFILES_TO_COMPARE = {
            Constants.PerformanceProfiles.LowMemory,
            Constants.PerformanceProfiles.Balanced
    };

    /**
     * Where to ask for a copy of the Enterprise data file, tagged with this
     * example.
     */
    private static final String CONTACT_US = "https://51degrees.com/contact-us?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java&utm_term=enterprise-data-file";

    public static void main(String[] args) throws Exception {
        configureLogback(getFilePath("logback.xml"));

        // Use provided data file argument, or fall back to default data file path
        String dataFile = (args.length > 0) ? args[0] : LITE_DATA_FILE_REL_PATH;

        File evidenceFile = DataFileHelper.findDataFile(HEADER_EVIDENCE_YML);
        run(dataFile, Files.newInputStream(evidenceFile.toPath()), System.out);
    }

    /**
     * Process a YAML representation of evidence - and create a YAML output
     * containing the processed evidence
     *
     * @param dataFile the 51Degrees on premise data file containing
     *                 information about IP addresses
     * @param is       an InputStream containing YAML documents - one per IP address
     * @param os       an OutputStream for the processed data
     */
    public static void run(String dataFile, InputStream is, OutputStream os) throws Exception {

        String dataFileLocation;
        try {
            dataFileLocation = DataFileHelper.getDataFileLocation(dataFile);
        } catch (Exception e) {
            logger.error("Failed to find IP Intelligence data file at '{}'. " +
                    "Please provide a valid path to an IP Intelligence data file (.ipi). " +
                    "An explicit path can be supplied via the {} environment variable.",
                    dataFile, DataFileHelper.IPI_PATH_VARIABLE);
            throw e;
        }

        /*
          ---- configure YAML for getting evidence and saving the results ----
         */

        DumperOptions dumperOptions = new DumperOptions();
        dumperOptions.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        dumperOptions.setDefaultScalarStyle(DumperOptions.ScalarStyle.PLAIN);
        dumperOptions.setSplitLines(false);

        // get a YAML loader to iterate over the IP evidence
        Yaml yaml = new Yaml(dumperOptions);
        Iterator<Object> evidenceIterator = yaml.loadAll(is).iterator();

        /*
          ---- Build a pipeline ----
         */

        logger.info("Constructing pipeline with on-premise IP Intelligence " +
                "engine from file " + dataFile);
        // Build a new on-premise IP Intelligence engine and close it in a finally
        // block so that the pipeline is disposed when done
        Pipeline pipeline = new IPIntelligencePipelineBuilder()
                .useOnPremise(dataFileLocation, false)
                // Usage sharing is off because this example's evidence is already
                // known to 51Degrees. In production, leave usage sharing on, which adds
                // a Usage Sharing Element to the Pipeline and helps improve the service.
                .setShareUsage(false)
                // inhibit auto-update of the data file for this test
                .setAutoUpdate(false)
                // -- Setting the Profile
                // For information on profiles see
                // Performance options for IP Intelligence
                //.setPerformanceProfile(Constants.PerformanceProfiles.MaxPerformance)
                //.setPerformanceProfile(Constants.PerformanceProfiles.HighPerformance)
                //.setPerformanceProfile(Constants.PerformanceProfiles.Balanced)
                // We use the low memory profile, which reads the data file
                // from disk as it is needed, because this example may be
                // given the Enterprise data file, which is over 6 GB, through
                // its first argument or _51DEGREES_IPI_PATH. MaxPerformance
                // loads the whole data file into memory, which makes each
                // lookup faster where there is memory to hold it.
                .setPerformanceProfile(Constants.PerformanceProfiles.LowMemory)
                .build();
        try {

            // get the details of the IP Intelligence engine from the pipeline,
            // to find out what data file we are using
            IPIntelligenceOnPremiseEngine engine = pipeline.getElement(IPIntelligenceOnPremiseEngine.class);
            logger.info("IP Intelligence data file was created {}", engine.getDataFilePublishedDate());

            /*
              ---- Iterate over the evidence ----
             */

            // open a writer to collect the results
            try (Writer writer = new OutputStreamWriter(os)) {
                // read a batch of IP evidence from the stream
                int count = 0;
                List<Map<String, String>> records = new ArrayList<>();
                boolean needsEnterprise = false;
                while (evidenceIterator.hasNext() && count < RECORDS_TO_WRITE) {
                    // Flow data is the container for inputs and outputs that
                    // flow through the pipeline a flowdata instance is
                    // created by the pipeline factory method it's important
                    // to dispose flowdata - so close it in a finally block
                    FlowData flowData = pipeline.createFlowData();
                    try {
                        // the evidence values in the test YAML data are read
                        // as a Map<String, String> - add the evidence to the
                        // flowData
                        Map<String, String> evidence =
                                filterEvidence((Map<?, ?>) evidenceIterator.next(),
                                        "server.");
                        records.add(evidence);
                        flowData.addEvidence(evidence);

                        /*
                          ---- Do the processing ----
                         */

                        // carry out ip-intelligence (and other
                        // pipeline actions) on the evidence
                        flowData.process();
                        // extract IP Intelligence data from the flowData
                        IPIntelligenceData ipData = flowData.get(IPIntelligenceData.class);

                        /*
                          ---- use the IP Intelligence data - output to YAML in this case
                         */

                        // This sample is intentionally minimal: for illustration it
                        // outputs just a small subset of the available properties (the
                        // registered network details below). Many more IP Intelligence
                        // properties can be enabled - for the complete list, see the
                        // property dictionary at
                        // https://51degrees.com/developers/property-dictionary?utm_source=code&utm_medium=example&utm_campaign=51degrees-java&utm_content=console-src-main-java-fiftyone-ipintelligence-examples-console-offlineprocessing.java&utm_term=run
                        Map<String, ? super Object> resultMap = new HashMap<>();
                        resultMap.put("ip.RegisteredName", asStringProperty(ipData.getRegisteredName()));
                        resultMap.put("ip.RegisteredOwner", asStringProperty(ipData.getRegisteredOwner()));
                        resultMap.put("ip.RegisteredCountry", asStringProperty(ipData.getRegisteredCountry()));
                        // Only the Enterprise data file has Country.
                        if (DataFileHelper.hasProperty(engine, "Country")) {
                            resultMap.put("ip.Country", asString(ipData.getCountry()));
                        } else {
                            resultMap.put("ip.Country", DataFileHelper.NEEDS_ENTERPRISE);
                            needsEnterprise = true;
                        }

                        // To output all populated IP Intelligence properties instead of
                        // the fixed subset above, replace the puts with the helper:
                        // resultMap.putAll(getPopulatedProperties(ipData, "ip."));

                        // write document to output stream as a YAML document
                        writer.write("---\n");
                        yaml.dump(flowData.getEvidence().asKeyMap(), writer);
                        yaml.dump(resultMap, writer);
                        writer.flush();
                    } finally {
                        flowData.close();
                    }
                    count++;
                }
                if (needsEnterprise) {
                    // A comment keeps the output a valid YAML stream.
                    writer.write("# Some of these properties need the " +
                            "Enterprise data file. Contact us for a copy at " +
                            CONTACT_US + "\n");
                }
                // finish the last YAML document
                writer.write("...\n");

                // read more records, to time the performance profiles with
                while (evidenceIterator.hasNext() && records.size() < RECORDS_TO_TIME) {
                    records.add(filterEvidence(
                            (Map<?, ?>) evidenceIterator.next(), "server."));
                }
                compareProfiles(dataFileLocation, records, writer);

                // The section is written as comments, so the output stays a
                // valid YAML stream.
                FindOutMore.writeCommented(new PrintWriter(writer), "# ",
                        EXAMPLE_TAG, FindOutMore.ON_PREMISE_REPOSITORIES);
                writer.flush();
                logger.info("Finished processing {} records", count);
            }
        } finally {
            pipeline.close();
        }
    }

    /**
     * Processes the same records with each of the profiles in
     * {@link #PROFILES_TO_COMPARE}, and writes the time each one took as YAML
     * comments.
     *
     * @param dataFileLocation the data file to use
     * @param records          the evidence to process
     * @param writer           where to write the times
     */
    private static void compareProfiles(String dataFileLocation,
                                        List<Map<String, String>> records,
                                        Writer writer) throws Exception {
        writer.write(String.format(Locale.ROOT,
                "# Time to process %,d records with each performance profile:%n",
                records.size()));
        for (Constants.PerformanceProfiles profile : PROFILES_TO_COMPARE) {
            try (Pipeline pipeline = new IPIntelligencePipelineBuilder()
                    .useOnPremise(dataFileLocation, false)
                    // Usage sharing is off because this example's evidence is already
                    // known to 51Degrees. In production, leave usage sharing on.
                    .setShareUsage(false)
                    .setAutoUpdate(false)
                    .setPerformanceProfile(profile)
                    .build()) {
                // the first run warms up the JVM and isn't reported
                timeRecords(pipeline, records);
                writer.write(String.format(Locale.ROOT, "#   %s: %,.3f ms%n",
                        profile, timeRecords(pipeline, records) / 1_000_000.0));
            }
        }
    }

    /**
     * Processes each record and reads a property from its result.
     *
     * @param pipeline the pipeline to use
     * @param records  the evidence to process
     * @return the time taken in nanoseconds
     */
    private static long timeRecords(Pipeline pipeline,
                                    List<Map<String, String>> records) throws Exception {
        long start = System.nanoTime();
        for (Map<String, String> evidence : records) {
            try (FlowData flowData = pipeline.createFlowData()) {
                flowData.addEvidence(evidence).process();
                flowData.get(IPIntelligenceData.class).getRegisteredName();
            }
        }
        return System.nanoTime() - start;
    }

    /**
     * Filter entries that are not keyed on the required prefix, or that
     * have no name or no value
     *
     * @param prefix a prefix for the evidence to filter - e.g. "header."
     * @param evidence a Map<String, String> of evidence entries
     * @return a filtered Map
     */
    private static Map<String, String> filterEvidence(Map<?, ?> evidence, String prefix) {

        return evidence.entrySet()
                .stream()
                .filter(e -> e.getKey() != null && e.getValue() != null)
                .filter(e -> e.getKey().toString().startsWith(prefix))
                .collect(Collectors.toMap(
                        e -> e.getKey().toString(),
                        e -> e.getValue().toString()));
    }

    /**
     * Get a map of IP Intelligence properties that are populated
     * @param data IPIntelligenceData
     * @param prefix the prefix we want for the property name e.g "ip."
     * @return a filtered map
     */
    private static Map<String, Object> getPopulatedProperties(IPIntelligenceData data, String prefix) {

        return data.asKeyMap().entrySet()
                .stream()
                .filter(e -> ((AspectPropertyValue<?>) e.getValue()).hasValue())
                .collect(Collectors.toMap(e -> prefix + e.getKey(),
                        e -> ((AspectPropertyValue<?>)e.getValue()).getValue()));
    }
}
