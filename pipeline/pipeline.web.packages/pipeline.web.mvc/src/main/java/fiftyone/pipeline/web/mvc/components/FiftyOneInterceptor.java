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

package fiftyone.pipeline.web.mvc.components;

import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.services.DataUpdateService;
import fiftyone.pipeline.engines.services.DataUpdateServiceDefault;
import fiftyone.pipeline.engines.services.HttpClientDefault;
import fiftyone.pipeline.web.Constants;
import fiftyone.pipeline.web.StartupHelpers;
import fiftyone.pipeline.web.mvc.configuration.FiftyOneInterceptorConfig;
import fiftyone.pipeline.web.mvc.services.ClientsidePropertyService;
import fiftyone.pipeline.web.mvc.services.FiftyOneJSService;
import fiftyone.pipeline.web.mvc.services.PipelineResultService;
import fiftyone.pipeline.web.mvc.services.UACHService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.Unmarshaller;
import org.springframework.web.servlet.handler.HandlerInterceptorAdapter;

import java.io.File;

import static fiftyone.pipeline.web.Constants.CORE_JS_NAME;
import static fiftyone.pipeline.web.Constants.CORE_JSON_NAME;
import static fiftyone.pipeline.web.Constants.DEFAULT_JSON_PATH;
import static fiftyone.pipeline.web.Constants.HTTPCONTEXT_FLOWDATA;

/**
 * The 51Degrees middleware component.
 * This carries out the processing on the device making the request using the
 * Pipeline which has been constructed, and intercepts requests for the
 * 51Degrees JavaScript.
 * <p>
 * A Flow Data cannot be used by two threads at once. Application code reads
 * the values it needs from the Flow Data on the request's thread, and hands
 * those values, not the Flow Data, to any other thread or task. The Flow
 * Data is closed when the request ends.
 */
@Component
public class FiftyOneInterceptor extends HandlerInterceptorAdapter {
    private static final Logger logger =
        LoggerFactory.getLogger(FiftyOneInterceptor.class);

    /** The Pipeline built from the options file. */
    public Pipeline pipeline;

    private final PipelineResultService resultService;

    private final FlowDataProvider flowDataProvider;

    private final ClientsidePropertyService clientsidePropertyService;

    private final FiftyOneJSService fiftyOneJsService;
    
    private final UACHService uachService;

    /**
     * Create the interceptor and build the Pipeline from the options file the
     * configuration names.
     *
     * @param config the interceptor configuration
     * @param resultService processes each request
     * @param flowDataProvider gives the Flow Data for each request
     * @param clientsidePropertyService serves the client-side JavaScript and
     *    JSON
     * @param fiftyOneJsService decides which requests get the JavaScript and
     *    JSON
     * @param uachService sets the User-Agent Client Hints response headers
     * @throws RuntimeException if the Pipeline could not be built
     */
    @Autowired
    public FiftyOneInterceptor(
        FiftyOneInterceptorConfig config,
        PipelineResultService resultService,
        FlowDataProvider flowDataProvider,
        ClientsidePropertyService clientsidePropertyService,
        FiftyOneJSService fiftyOneJsService,
        UACHService uachService) throws RuntimeException {
        super();
        this.resultService = resultService;
        this.clientsidePropertyService = clientsidePropertyService;
        this.flowDataProvider = flowDataProvider;
        this.fiftyOneJsService = fiftyOneJsService;
        this.uachService = uachService;

        String configFileName = config.getDataFilePath();

        if (configFileName == null || configFileName.isEmpty()) {
            configFileName = Constants.DEFAULT_CONFIG_FILE;
        }

        String jsonPath = config.getJsonPath() == null ||
            config.getJsonPath().isEmpty() ?
            DEFAULT_JSON_PATH : config.getJsonPath();

        File configFile = new File(configFileName);
        PipelineBuilder builder = new PipelineBuilder()
            .addService(new DataUpdateServiceDefault(
                LoggerFactory.getLogger(DataUpdateService.class.getSimpleName()),
                new HttpClientDefault()));
        try {
            JAXBContext jaxbContext = JAXBContext.newInstance(PipelineOptions.class);
            Unmarshaller unmarshaller = jaxbContext.createUnmarshaller();
            // Bind the configuration to a pipeline options instance
            PipelineOptions options = (PipelineOptions) unmarshaller.unmarshal(configFile);
            pipeline = StartupHelpers.buildFromConfiguration(
                    builder,
                    options,
                    config.getClientsidePropertiesEnabled(),
                    null,
                    jsonPath,
                    config.getSequenceElementEnabled(),
                    config.getSetHeadersElementEnabled());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        resultService.setPipeline(pipeline);
        clientsidePropertyService.setPipeline(pipeline);
        clientsidePropertyService.setCacheMaxAge(
            config.getClientsideCacheMaxAge());
        fiftyOneJsService.enable(config.getClientsidePropertiesEnabled());
        fiftyOneJsService.setPaths(config.getJavaScriptPath(), jsonPath);
    }

    /**
     * Register the paths the client-side JavaScript and JSON are served from.
     *
     * @param viewControllerRegistry the registry to add the paths to
     */
    public static void enableClientsideProperties(ViewControllerRegistry viewControllerRegistry) {
        viewControllerRegistry.addViewController("/" + CORE_JS_NAME);
        viewControllerRegistry.addViewController(DEFAULT_JSON_PATH);
        viewControllerRegistry.addViewController("/" + CORE_JSON_NAME);
    }

    /**
     * Map the JavaScript and JSON paths that are not the defaults, which
     * the application sets in its {@link FiftyOneInterceptorConfig}.
     * @param viewControllerRegistry the registry to add the paths to
     * @param javaScriptPath the JavaScript path, or null or empty for the
     *                       default
     * @param jsonPath the JSON path, or null or empty for the default
     */
    public static void enableClientsideProperties(
        ViewControllerRegistry viewControllerRegistry,
        String javaScriptPath,
        String jsonPath) {
        viewControllerRegistry.addViewController("/" + withoutSlash(
            javaScriptPath == null || javaScriptPath.isEmpty() ?
                CORE_JS_NAME : javaScriptPath));
        viewControllerRegistry.addViewController("/" + withoutSlash(
            jsonPath == null || jsonPath.isEmpty() ?
                DEFAULT_JSON_PATH : jsonPath));
        viewControllerRegistry.addViewController("/" + CORE_JSON_NAME);
    }

    private static String withoutSlash(String path) {
        return path.startsWith("/") ? path.substring(1) : path;
    }

    @Override
    public boolean preHandle(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler) throws Exception {
        try {
            return processRequest(request, response, handler);
        } catch (RuntimeException e) {
            if (isSuppressProcessExceptions() == false) {
                throw e;
            }
            logger.error("The 51Degrees Pipeline reported an error.", e);
            request.removeAttribute(HTTPCONTEXT_FLOWDATA);
            return true;
        }
    }

    private boolean processRequest(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler) throws Exception {
        // A request for the 51Degrees JavaScript or JSON whose If-None-Match
        // matches the ETag of its Evidence is answered without processing,
        // because that Evidence alone decides the content. Nothing is left
        // to close.
        if (fiftyOneJsService.serveNotModified(
            request, response, resultService)) {
            return false;
        }
        resultService.process(request);

        boolean proceed = false;
        try {
            // Set the Client Hints request headers
            uachService.setResponseHeaders(request, response);

            proceed = fiftyOneJsService.serveJS(request,  response) == false &&
                fiftyOneJsService.serveJson(request, response) == false &&
                super.preHandle(request, response, handler);
            return proceed;
        } finally {
            // Spring calls afterCompletion, which closes the FlowData, only
            // when preHandle returns true. In every other case, serving the
            // JavaScript or JSON included, the FlowData is closed here.
            if (proceed == false) {
                closeFlowData(request);
            }
        }
    }

    @Override
    public void afterCompletion(
        HttpServletRequest request,
        HttpServletResponse response,
        Object handler,
        Exception ex) throws Exception {
        try {
            closeFlowData(request);
        } catch (Exception e) {
            throw new Exception("FlowData could not be disposed of.", e);
        }
    }

    /**
     * Close the request's FlowData.
     * @param request the request
     */
    private void closeFlowData(HttpServletRequest request) {
        try {
            FlowData flowData = flowDataProvider.getFlowData(request);
            if (flowData != null) {
                flowData.close();
            }
        } catch (RuntimeException e) {
            if (isSuppressProcessExceptions() == false) {
                throw e;
            }
            logger.error("FlowData could not be disposed of.", e);
        }
    }

    /**
     * The Pipeline's setting for process exceptions.
     * @return the setting
     */
    private boolean isSuppressProcessExceptions() {
        return pipeline != null && pipeline.isSuppressProcessExceptions();
    }

    /**
     * The service that serves the client-side JavaScript and JSON.
     *
     * @return the service
     */
    public ClientsidePropertyService getClientsidePropertyService() {
        return clientsidePropertyService;
    }
}
