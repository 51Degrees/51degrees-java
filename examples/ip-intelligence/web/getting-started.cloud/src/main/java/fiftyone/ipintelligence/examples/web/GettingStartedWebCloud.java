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

/*!
 * @example GettingStartedWebCloud.java
 *
 * This example shows how to use 51Degrees Cloud IP Intelligence in a web application to determine location and network details from IP addresses.
 *
 * You will learn:
 *
 * 1. How to configure a Pipeline in a web application that uses 51Degrees Cloud IP Intelligence
 * 2. How evidence from the web request is automatically passed to the Pipeline
 * 3. How to retrieve the results in your web application
 *
 * This example is available in full on [GitHub](https://github.com/51Degrees/51degrees-java/blob/main/examples/ip-intelligence/web/getting-started.cloud/src/main/java/fiftyone/ipintelligence/examples/web/GettingStartedWebCloud.java).
 *
 * To run this example, you will eventually need to create a Resource Key. A Resource Key is used as
 * shorthand to store the particular set of properties you are interested in as well as any
 * associated License Keys that entitle you to increased request limits and/or paid-for properties,
 * but it is not yet available for IP Intelligence.
 *
 * Required Maven Dependencies:
 * - [com.51degrees:ip-intelligence](https://central.sonatype.com/artifact/com.51degrees/ip-intelligence)
 * - [com.51degrees:pipeline-web](https://central.sonatype.com/artifact/com.51degrees/pipeline-web)
 *
 * ## Overview
 *
 * The `PipelineFilter` is used to intercept requests and perform IP Intelligence. The results
 * will be stored in the HttpServletRequest object.
 *
 * The results of the lookup can be accessed by using a FlowDataProvider. The
 * PipelineFilter closes the FlowData at the end of the request, so it is not
 * closed by the example.
 * ```{java}
 * FlowData flowData = flowDataProvider.getFlowData(request);
 * IPIntelligenceData ipData = flowData.get(IPIntelligenceData.class);
 * ...
 * ```
 */

package fiftyone.ipintelligence.examples.web;

import fiftyone.ipintelligence.examples.shared.FindOutMore;
import fiftyone.ipintelligence.examples.shared.KeyHelper;
import fiftyone.ipintelligence.shared.IPIntelligenceData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static fiftyone.common.testhelpers.LogbackHelper.configureLogback;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asFloatProperty;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asIPAddressProperty;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asIntegerProperty;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asStringProperty;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.asWktStringProperty;
import static fiftyone.ipintelligence.examples.shared.PropertyHelper.tryGet;
import static fiftyone.ipintelligence.examples.web.HtmlContentHelper.escape;
import static fiftyone.pipeline.util.FileFinder.getFilePath;

/**
 * This example shows how to use 51Degrees Cloud IP Intelligence to determine location and
 * network details from IP addresses in a web application.
 * <p>
 * This is the getting started Web/Cloud example showing use of the 51Degrees
 * supplied filter which automatically creates and configures an IP Intelligence pipeline.
 * <p>
 * The configuration file for the pipeline is at
 * src/main/webapp/WEB-INF/51Degrees-Cloud.xml. The resource key is taken from the
 * environment variable or system property "_51DEGREES_RESOURCE_KEY" unless supplied as a command
 * line argument.
 */
public class GettingStartedWebCloud extends HttpServlet {
    /**
     * This example's tag in the links of its "Find out more" section.
     */
    private static final String EXAMPLE_TAG =
            "web-getting-started.cloud-src-main-java-fiftyone-ipintelligence-examples-web-gettingstartedwebcloud.java";

    private static final long serialVersionUID = 1734154705981153542L;
    /**
     * The port the example listens on.
     */
    public static final int DEFAULT_PORT = 5151;
    public static Logger logger = LoggerFactory.getLogger(GettingStartedWebCloud.class);

    public static void main(String[] args) throws Exception {
        configureLogback(getFilePath("logback.xml"));
        logger.info("Running Example {}", GettingStartedWebCloud.class);

        // Get the resource key from the command line, environment variable or
        // system property. This sets the "_51DEGREES_RESOURCE_KEY" system property
        // which is interpolated in the pipeline configuration file.
        String resourceKey = KeyHelper.findResourceKey(
                args.length > 0 ? args[0] : null);
        if (resourceKey == null) {
            KeyHelper.writeNoResourceKey(System.out, EXAMPLE_TAG);
            FindOutMore.write(System.out, EXAMPLE_TAG,
                    FindOutMore.CLOUD_REPOSITORIES);
            return;
        }
        KeyHelper.getOrSetTestResourceKey(resourceKey, true);

        // start Jetty with this WebApp
        EmbedJetty.runWebApp(getResourceBase(), DEFAULT_PORT);
    }

    public static String getResourceBase() {
        // Use the unique pipeline config file to locate this example's webapp directory.
        // Cannot use "WEB-INF/web.xml" because FileFinder may find another example's web.xml.
        java.io.File configXml = getFilePath("examples/ip-intelligence/web/getting-started.cloud/src/main/webapp/WEB-INF/51Degrees-Cloud.xml");
        // 51Degrees-Cloud.xml is in WEB-INF/, so parent is webapp directory
        return configXml.getParentFile().getParent();
    }

    // HttpServlet is Serializable, but this servlet is never serialized.
    transient FlowDataProviderCore flowDataProvider = new FlowDataProviderCore.Default();

    /**
     * Process the HTTP request and generate the IP Intelligence results page
     * @param request  servlet request
     * @param response servlet response
     * @throws Exception when things go wrong
     */
    protected void processRequest(HttpServletRequest request, HttpServletResponse response)
            throws Exception {

        // Get the IP address parameter from the request for custom lookup
        String inputIpAddress = request.getParameter("client-ip");

        // The lookup has already been carried out by the PipelineFilter
        // which closes the FlowData at the end of the request, so it is not
        // closed here.
        // A Flow Data cannot be used by two threads at once. Work handed to
        // another thread or task gets the values it needs, read here on the
        // request's thread, not the Flow Data.
        FlowData flowData = flowDataProvider.getFlowData(request);

        // Determine target IP for display.
        // When behind a reverse proxy (e.g. ngrok), the real client IP
        // is in the X-Forwarded-For header, not request.getRemoteAddr().
        String targetIp;
        if (inputIpAddress != null && !inputIpAddress.trim().isEmpty()) {
            targetIp = inputIpAddress.trim();
        } else {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isEmpty()) {
                targetIp = forwarded.split(",")[0].trim();
            } else {
                targetIp = request.getRemoteAddr();
            }
        }

        // Get IP Intelligence data
        IPIntelligenceData ipiData = flowData.get(IPIntelligenceData.class);

        response.setContentType("text/html;charset=UTF-8");
        try (PrintWriter out = response.getWriter()) {
            // Load and process the HTML template
            String resourceBase = getResourceBase();
            String htmlTemplate = loadTemplate(resourceBase + "/WEB-INF/html/index.html");
            String processedHtml = substituteTemplateValues(htmlTemplate, ipiData, targetIp, flowData);
            out.println(processedHtml);
        }
    }

    /**
     * Load HTML template from file system
     */
    private String loadTemplate(String templatePath) throws IOException {
        // FileFinder always finds the file when running from examples root
        Path path = getFilePath(templatePath).toPath();
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /**
     * Replace template variables with IP Intelligence data
     */
    private String substituteTemplateValues(String template, IPIntelligenceData ipiData, String inputIp, FlowData flowData) {
        return template
            .replace("${DATA_FILE_WARNING}", "")
            .replace("${INPUT_IP_ADDRESS}", inputIp != null ? escape(inputIp) : "")
            .replace("${REGISTERED_NAME}", escape(asStringProperty(tryGet(ipiData::getRegisteredName))))
            .replace("${REGISTERED_OWNER}", escape(asStringProperty(tryGet(ipiData::getRegisteredOwner))))
            .replace("${REGISTERED_COUNTRY}", escape(asStringProperty(tryGet(ipiData::getRegisteredCountry))))
            .replace("${IP_RANGE_START}", escape(asIPAddressProperty(tryGet(ipiData::getIpRangeStart))))
            .replace("${IP_RANGE_END}", escape(asIPAddressProperty(tryGet(ipiData::getIpRangeEnd))))
            .replace("${COUNTRY}", escape(asStringProperty(tryGet(ipiData::getCountry))))
            .replace("${COUNTRY_CODE}", escape(asStringProperty(tryGet(ipiData::getCountryCode))))
            .replace("${COUNTRY_CODE3}", escape(asStringProperty(tryGet(ipiData::getCountryCode3))))
            .replace("${REGION}", escape(asStringProperty(tryGet(ipiData::getRegion))))
            .replace("${STATE}", escape(asStringProperty(tryGet(ipiData::getState))))
            .replace("${TOWN}", escape(asStringProperty(tryGet(ipiData::getTown))))
            .replace("${LATITUDE}", escape(asFloatProperty(tryGet(ipiData::getLatitude))))
            .replace("${LONGITUDE}", escape(asFloatProperty(tryGet(ipiData::getLongitude))))
            .replace("${AREAS}", escape(asWktStringProperty(tryGet(ipiData::getAreas))))
            .replace("${AREAS_JS}", escapeForJs(asWktStringProperty(tryGet(ipiData::getAreas))))
            .replace("${LATITUDE_JS}", escapeForJs(asFloatProperty(tryGet(ipiData::getLatitude))))
            .replace("${LONGITUDE_JS}", escapeForJs(asFloatProperty(tryGet(ipiData::getLongitude))))
            .replace("${ACCURACY_RADIUS}", escape(asIntegerProperty(tryGet(ipiData::getAccuracyRadiusMin))))
            .replace("${TIME_ZONE_OFFSET}", escape(asIntegerProperty(tryGet(ipiData::getTimeZoneOffset))))
            // The example cannot tell whether its Resource Key is free, so the
            // page always says where to contact us.
            .replace("${CONTACT_MESSAGE}", HtmlContentHelper.getContactMessage(
                HtmlContentHelper.ContactMessageVariant.CLOUD, true,
                EXAMPLE_TAG))
            .replace("${FIND_OUT_MORE}", FindOutMore.html(EXAMPLE_TAG,
                    FindOutMore.CLOUD_REPOSITORIES))
            .replace("${EVIDENCE_ROWS}", buildEvidenceRows(flowData));
    }

    /**
     * Build evidence table rows showing all evidence, with distinction between used vs present
     */
    private String buildEvidenceRows(FlowData flowData) {
        StringBuilder evidenceRows = new StringBuilder();

        // Get the cloud request engine to check which evidence was actually used
        FlowElement<?, ?> engine = getCloudRequestEngine(flowData);

        // Get all evidence from FlowData
        for (Map.Entry<String, Object> evidenceEntry : flowData.getEvidence().asKeyMap().entrySet()) {
            String key = evidenceEntry.getKey();
            Object value = evidenceEntry.getValue();
            String valueStr = value != null ? value.toString() : "null";

            // Check if this evidence was actually used by the engine
            boolean wasUsed = engine != null && engine.getEvidenceKeyFilter().include(key);
            String cssClass = wasUsed ? "lightgreen" : "lightyellow";
            String keyDisplay = wasUsed ? "<b>" + escape(key) + "</b>" : escape(key);

            evidenceRows.append(String.format(
                "<tr class=\"%s\"><td>%s</td><td>%s</td></tr>",
                cssClass, keyDisplay, escape(valueStr)));
        }

        return evidenceRows.toString();
    }

    /**
     * Get the cloud request engine from the pipeline. The cloud request
     * engine is the element that uses the evidence, as it passes it to the
     * Cloud service.
     */
    private FlowElement<?, ?> getCloudRequestEngine(FlowData flowData) {
        return flowData.getPipeline().getElement(
            fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngine.class);
    }

    /**
     * Escape string for JavaScript
     */
    private String escapeForJs(String value) {
        return value != null ? value.replace("'", "\\'").replace("\"", "\\\"") : "";
    }


    /**
     * Handles the HTTP <code>GET</code> method.
     *
     * @param request  servlet request
     * @param response servlet response
     */
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) {
        // any failure causes 500 error
        try {
            processRequest(request, response);
            response.setStatus(200);
        } catch (Exception e) {
            e.printStackTrace();
            response.setStatus(500);
        }
    }
}
