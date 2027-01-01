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

package fiftyone.pipeline.javascriptbuilder.flowelements;

import fiftyone.pipeline.annotations.DefaultValue;
import fiftyone.pipeline.annotations.ElementBuilder;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.exceptions.*;
import fiftyone.pipeline.javascriptbuilder.Constants;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

//! [class]
/**
 * Builder for the {@link JavaScriptBuilderElement}
 */
@ElementBuilder
public class JavaScriptBuilderElementBuilder {
    /**
     * Whether the JavaScript keeps its cookies when nothing else is configured.
     */
    public static final boolean ENABLE_COOKIES = true;
    /**
     * Whether the script is minified when nothing else is configured.
     */
    public static final boolean MINIFY = true;
    private final ILoggerFactory loggerFactory;
    private final Logger logger;
    
    /** Host of the callback URL, or empty to use the host of the request. */
    protected String host = "";
    /** Path of the callback endpoint. */
    protected String endpoint = "";
    /** Protocol of the callback URL, or empty to use the request's. */
    protected String protocol = "";
    /** Context root of the callback URL, or empty to use the evidence. */
    protected String contextRoot = "";
    /** Name of the JavaScript object. */
    protected String objName = Constants.DEFAULT_OBJECT_NAME;
    private boolean enableCookies = ENABLE_COOKIES;
    private boolean minify = MINIFY;

    /**
     * Construct a new instance.
     * @param loggerFactory the {@link ILoggerFactory} to use when creating
     *                      loggers for the element
     */
    public JavaScriptBuilderElementBuilder(ILoggerFactory loggerFactory) {
        this.loggerFactory = loggerFactory;
        this.logger = loggerFactory.getLogger(
            JavaScriptBuilderElementBuilder.class.getName());
    }
    
    /**
     * Set the host that the client JavaScript should query for updates.
     * <p>
     * By default, the host from the request will be used.
     * @param host the hostname
     * @return this builder
     */
    @DefaultValue("The host from the request")
    public JavaScriptBuilderElementBuilder setHost(String host) {
        this.host = host;
        return this;
    }

    /**
     * Set the endpoint which will be queried on the host. e.g /api/v4/json
     * <p>
     * By default, this value is an empty string
     * @param endpoint the endpoint
     * @return this builder
     */
    @DefaultValue("Empty string")
    public JavaScriptBuilderElementBuilder setEndpoint(String endpoint) {
        this.endpoint = endpoint;
        return this;
    }
    /**
     * Set the evidence value for the context root
     * <p>
     * Default is value from evidence "server.contextroot"
     * @param contextRoot the context root of the callback URL
     * @return this builder
     */
    @DefaultValue("Value from evidence " + fiftyone.pipeline.core.Constants.EVIDENCE_WEB_CONTEXT_ROOT)
    public JavaScriptBuilderElementBuilder setContextRoot(String contextRoot) {
        this.contextRoot = contextRoot;
        return this;
    }

    /**
     * The protocol that the client JavaScript will use when querying
     * for updates.
     * <p>
     * By default, the protocol from the request will be
     * used.
     * @param protocol The protocol to use, http or https in any case of its
     *                 ASCII letters
     * @return this builder
     * @throws PipelineConfigurationException if the protocol is neither http
     *                                        nor https
     */
    @DefaultValue("The protocol from the request")
    public JavaScriptBuilderElementBuilder setProtocol(String protocol) {
        if (CallbackUrl.isScheme(protocol)) {
            this.protocol = protocol;
        }
        else {
            throw new PipelineConfigurationException(
                "Invalid protocol in configuration (" + protocol +
                "), must be 'http' or 'https'");
        }
        return this;
    }

    /**
     * The default name of the object instantiated by the client
     * JavaScript.
     * <p>
     * Default is "fod". This can be overridden per request with the
     * "query.fod-js-object-name" evidence, which is ignored with a warning
     * when it is not a valid name.
     * @param objName the object name to use, which must be a valid JavaScript
     *                identifier that is not a reserved word. A null name
     *                leaves the default in place, as no name was configured.
     *                A property of the browser's window that the client
     *                object cannot replace, such as location, is not
     *                refused: the element uses the default name instead,
     *                with a warning
     * @return this builder
     * @throws PipelineConfigurationException if the name is not valid
     */
    @DefaultValue(Constants.DEFAULT_OBJECT_NAME)
    public JavaScriptBuilderElementBuilder setObjectName(String objName) {
        if (objName == null) {
            this.objName = Constants.DEFAULT_OBJECT_NAME;
            return this;
        }
        if (JavaScriptBuilderElement.isValidObjectName(objName) == false &&
            JavaScriptBuilderElement.isReplacedObjectName(objName) == false) {
            throw new PipelineConfigurationException(
                JavaScriptBuilderElement.INVALID_OBJECT_NAME_MESSAGE);
        }
        this.objName = objName;
        return this;
    }
    
    /**
     * Set whether the client JavaScript stores results of client side
     * processing in cookies. If set to false, the JavaScript will not populate
     * any cookies, and will instead use session storage.
     * <p>
     * This can also be set per request, using the "query.fod-js-enable-cookies"
     * evidence key. For more details on personal data policy, see
     * <a href="https://51degrees.com/terms/client-services-privacy-policy/?utm_source=code&amp;utm_medium=comment&amp;utm_campaign=51degrees-java&amp;utm_content=pipeline.javascriptbuilder-src-main-java-fiftyone-pipeline-javascriptbuilder-flowelements-javascriptbuilderelementbuilder.java&amp;utm_term=setenablecookies">51degrees.com/terms/client-services-privacy-policy/</a>
     * <p>
     * Default is true
     * @param enableCookies should enable cookies?
     * @return this builder
     */
    @DefaultValue(booleanValue = ENABLE_COOKIES)
    public JavaScriptBuilderElementBuilder setEnableCookies(
        boolean enableCookies) {
        this.enableCookies = enableCookies;
        return this;
    }

    /**
     * Set whether the JavaScript that is produced is minified. Minifying
     * takes out the template's comments and white space, so the script is
     * smaller to send. The values the script carries, such as the JSON, are
     * not changed.
     * <p>
     * Default is true
     * @param minify true to minify the JavaScript
     * @return this builder
     */
    @DefaultValue(booleanValue = MINIFY)
    public JavaScriptBuilderElementBuilder setMinify(boolean minify) {
        this.minify = minify;
        return this;
    }

    /**
     * Build the {@link JavaScriptBuilderElement}
     * @return new {@link JavaScriptBuilderElement} instance
     */
    public JavaScriptBuilderElement build() {
        return new JavaScriptBuilderElement(
            loggerFactory.getLogger(JavaScriptBuilderElement.class.getName()),
            new ElementDataFactory<JavaScriptBuilderData>() {
                @Override
                public JavaScriptBuilderData create(
                    FlowData flowData,
                    FlowElement<JavaScriptBuilderData, ?> flowElement) {
                    return new JavaScriptBuilderDataInternal(
                        loggerFactory.getLogger(
                            JavaScriptBuilderDataInternal.class.getName()),
                        flowData);
                }
            },
            endpoint,
            objName,
            enableCookies,
            host,
            protocol,
            contextRoot,
            minify);
    }
}
//! [class]
