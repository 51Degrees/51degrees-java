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

import com.github.mustachejava.DefaultMustacheFactory;
import com.github.mustachejava.Mustache;
import com.github.mustachejava.MustacheFactory;
import fiftyone.pipeline.core.data.*;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.exceptions.PipelineDataException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.ParallelElements;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;
import fiftyone.pipeline.engines.fiftyone.data.SequenceData;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElement;
import fiftyone.pipeline.javascriptbuilder.Constants;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.javascriptbuilder.templates.JavaScriptResource;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import net.logicsquad.minifier.js.JSMinifier;
import org.json.JSONObject;
import org.slf4j.Logger;

import java.io.*;
import java.net.URLEncoder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static fiftyone.pipeline.core.Constants.*;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.EVIDENCE_SESSIONID;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.EVIDENCE_SEQUENCE;
import static fiftyone.pipeline.javascriptbuilder.Constants.EVIDENCE_ENABLE_COOKIES;
import static fiftyone.pipeline.javascriptbuilder.Constants.EVIDENCE_OBJECT_NAME;

//! [class]

/**
 * JavaScript Builder Element generates a JavaScript include to be run on the
 * client device.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/javascript-builder.md">Specification</a>
 */
public class JavaScriptBuilderElement
    extends FlowElementBase<JavaScriptBuilderData, ElementPropertyMetaData> {

    @Override
    protected Class<JavaScriptBuilderData> getDataType() {
        return JavaScriptBuilderData.class;
    }

    /** Host of the callback URL, or empty to use the host of the request. */
    protected String host;
    /** Path of the callback endpoint. */
    protected String endpoint;
    /** Protocol of the callback URL, or empty to use the request's. */
    protected String protocol;
    /** Context root of the callback URL, or empty to use the evidence. */
    protected String contextRoot;
    /** Name of the JavaScript object. */
    protected final String objName;
    /** Whether the JavaScript keeps the cookies it sets. */
    protected final boolean enableCookies;
    /** Whether the JavaScript is minified. */
    protected final boolean minify;
    private final Mustache mustache;

    /**
     * The minified forms of the template, one for each combination of its
     * sections, with a placeholder where each value goes. Minifying is done
     * once for each form and not for each request, so minification costs
     * almost nothing per request, and the values the script carries are
     * never passed through the minifier, so it cannot change them.
     */
    private final ConcurrentHashMap<Integer, String> minifiedForms =
        new ConcurrentHashMap<>();

    /**
     * Set once minification has failed and been logged, after which the
     * script is not minified.
     */
    private final AtomicBoolean minifyFailed = new AtomicBoolean(false);

    /**
     * The text each value is given when the template is minified. Each is
     * an identifier, so the minifier leaves it as it is, whether it is in
     * code or in a string.
     */
    private static final String PLACEHOLDER_PREFIX =
        "fiftyoneDegreesMinifyPlaceholder";

    /**
     * The values of the template that differ for each request, in the
     * order of {@link #PLACEHOLDER_NAMES}.
     */
    private static final String[] VALUE_KEYS = {
        "_objName", "_jsonObject", "_sessionId", "_sequence", "_url",
        "_parameters"};

    /**
     * The placeholder for each of {@link #VALUE_KEYS}.
     */
    private static final String[] PLACEHOLDER_NAMES = {
        "ObjName", "Json", "SessionId", "Sequence", "Url", "Parameters"};

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
        PLACEHOLDER_PREFIX + "(" + String.join("|", PLACEHOLDER_NAMES) + ")");

    /**
     * Set once a callback URL that is not valid has been logged, because a
     * misconfigured element would otherwise log on every request.
     */
    private final AtomicBoolean invalidUrlLogged = new AtomicBoolean(false);

    /**
     * Set once Evidence keys that could not be read have been logged, because
     * they would otherwise be logged on every request.
     */
    private final AtomicBoolean keysNotReadLogged = new AtomicBoolean(false);

    /**
     * The object name is written into the script as the name of a global
     * variable, as a session storage key and inside string literals, with no
     * escaping of JavaScript. A name that is not a plain JavaScript identifier
     * would therefore break the script or change what it does, so only names
     * matching this pattern are used.
     */
    private static final Pattern OBJECT_NAME_PATTERN =
        Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");

    /**
     * Words the pattern accepts that cannot be the name of the object. These
     * are the reserved words of the language, including those reserved only
     * in strict mode, plus the three global values a top level var cannot
     * replace, eval, and the properties of the browser's Window object that a
     * top level var cannot replace or that navigate the page away, where the
     * object would never be created. The last entry is the constructor the
     * script itself defines and calls to create the object, so that name
     * would clash with it.
     */
    private static final Set<String> RESERVED_OBJECT_NAMES =
        Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "await", "break", "case", "catch", "class", "const", "continue",
            "debugger", "default", "delete", "do", "else", "enum", "export",
            "extends", "false", "finally", "for", "function", "if",
            "implements", "import", "in", "instanceof", "interface", "let",
            "new", "null", "package", "private", "protected", "public",
            "return", "static", "super", "switch", "this", "throw", "true",
            "try", "typeof", "var", "void", "while", "with", "yield",
            "Infinity", "NaN", "undefined",
            "eval", "arguments",
            "window", "document", "top", "name", "status", "history",
            "navigator", "closed", "location", "frameElement",
            "isSecureContext", "crossOriginIsolated", "trustedTypes",
            "crypto", "indexedDB", "localStorage", "sessionStorage",
            "caches", "cookieStore", "speechSynthesis", "styleMedia",
            "crashReport", "credentialless", "customElements",
            "documentPictureInPicture", "fence", "launchQueue",
            "originAgentCluster",
            "fiftyoneDegreesManager")));

    /**
     * The reserved names that are not reserved words of the language or the
     * script's own constructor. A configured name from this set starts the
     * element with the default name and a warning, rather than refusing it,
     * so that a configuration which set one of them still starts.
     */
    private static final Set<String> REPLACED_OBJECT_NAMES =
        Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "eval", "arguments",
            "window", "document", "top", "name", "status", "history",
            "navigator", "closed", "location", "frameElement",
            "isSecureContext", "crossOriginIsolated", "trustedTypes",
            "crypto", "indexedDB", "localStorage", "sessionStorage",
            "caches", "cookieStore", "speechSynthesis", "styleMedia",
            "crashReport", "credentialless", "customElements",
            "documentPictureInPicture", "fence", "launchQueue",
            "originAgentCluster")));

    /**
     * The message of the exception thrown when a configured object name is
     * not valid.
     */
    public static final String INVALID_OBJECT_NAME_MESSAGE =
        "JavaScriptBuilder ObjectName is invalid. This must be a valid " +
        "JavaScript identifier that is not a reserved word.";

    /**
     * Whether a name can be used as the name of the object instantiated by
     * the client JavaScript.
     * @param name the requested name
     * @return true if the name is a valid JavaScript identifier and not a
     * reserved word
     */
    public static boolean isValidObjectName(String name) {
        return name != null &&
            OBJECT_NAME_PATTERN.matcher(name).matches() &&
            RESERVED_OBJECT_NAMES.contains(name) == false;
    }

    /**
     * Whether a configured name is one the element replaces with the default
     * name and a warning, rather than refusing it.
     * @param name the configured name
     * @return true if the name is a property of the browser's window that
     * the client object cannot replace
     */
    static boolean isReplacedObjectName(String name) {
        return REPLACED_OBJECT_NAMES.contains(name);
    }

    //! [constructor]
    /**
     * Default constructor.
     * @param logger The logger.
     * @param elementDataFactory The element data factory.
     * @param endpoint Set the endpoint which will be queried on the host.
     *                 e.g /api/v4/json
     * @param objName The default name of the object instantiated by the client
     *                JavaScript.
     * @param enableCookies Set whether the client JavaScript stored results of
     * client side processing in cookies.
     * @param host The host that the client JavaScript should query for updates.
     * If null or blank then the host from the request will be used
     * @param protocol The protocol (HTTP or HTTPS) that the client JavaScript
     *                 will use when querying for updates. If null or empty
     *                 then the protocol from the request will be used
     * @throws PipelineConfigurationException if protocol is not null or empty
     * and is neither http nor https in any case of its ASCII letters, or if
     * objName is not a valid JavaScript identifier
     */
    public JavaScriptBuilderElement(
            Logger logger,
            ElementDataFactory<JavaScriptBuilderData> elementDataFactory,
            String endpoint,
            String objName,
            boolean enableCookies,
            String host,
            String protocol) {
        this(logger, elementDataFactory, endpoint, objName, enableCookies, host, protocol, null);        
    }
    //! [constructor]
    
    //! [constructor]
    /**
     * Default constructor.
     * @param logger The logger.
     * @param elementDataFactory The element data factory.
     * @param endpoint Set the endpoint which will be queried on the host.
     *                 e.g /api/v4/json
     * @param objName The default name of the object instantiated by the client
     *                JavaScript.
     * @param enableCookies Set whether the client JavaScript stored results of
     * client side processing in cookies.
     * @param host The host that the client JavaScript should query for updates.
     * If null or blank then the host from the request will be used
     * @param protocol The protocol (HTTP or HTTPS) that the client JavaScript
     *                 will use when querying for updates. If null or empty
     *                 then the protocol from the request will be used
     * @param contextRoot The &lt;context-root&gt; setting from the web.xml.
     *                 This is needed when creating the callback URL.
     * @throws PipelineConfigurationException if protocol is not null or empty
     * and is neither http nor https in any case of its ASCII letters, white
     * space included, or if objName is not null and is
     * not a valid JavaScript identifier, see {@link #isValidObjectName}. A
     * property of the browser's window that the client object cannot
     * replace, such as location, is not refused: the default name is used
     * instead, with a warning.
     * A null name means the default name is used, as no name was
     * configured, and an empty name is refused
     */
    public JavaScriptBuilderElement(
            Logger logger,
            ElementDataFactory<JavaScriptBuilderData> elementDataFactory,
            String endpoint,
            String objName,
            boolean enableCookies,
            String host,
            String protocol,
            String contextRoot) {
        this(logger, elementDataFactory, endpoint, objName, enableCookies,
            host, protocol, contextRoot, true);
    }
    //! [constructor]

    //! [constructor]
    /**
     * Constructor.
     * @param logger The logger.
     * @param elementDataFactory The element data factory.
     * @param endpoint Set the endpoint which will be queried on the host.
     *                 e.g /api/v4/json
     * @param objName The default name of the object instantiated by the client
     *                JavaScript.
     * @param enableCookies Set whether the client JavaScript stored results of
     * client side processing in cookies.
     * @param host The host that the client JavaScript should query for updates.
     * If null or blank then the host from the request will be used
     * @param protocol The protocol (HTTP or HTTPS) that the client JavaScript
     *                 will use when querying for updates. If null or empty
     *                 then the protocol from the request will be used
     * @param contextRoot The &lt;context-root&gt; setting from the web.xml.
     *                 This is needed when creating the callback URL.
     * @param minify True to minify the JavaScript that is produced. The other
     *               constructors minify it.
     * @throws PipelineConfigurationException if protocol is not null or empty
     * and is neither http nor https in any case of its ASCII letters, white
     * space included, or if objName is not null and is
     * not a valid JavaScript identifier, see {@link #isValidObjectName}. A
     * property of the browser's window that the client object cannot
     * replace, such as location, is not refused: the default name is used
     * instead, with a warning.
     * A null name means the default name is used, as no name was
     * configured, and an empty name is refused
     */
    public JavaScriptBuilderElement(
            Logger logger,
            ElementDataFactory<JavaScriptBuilderData> elementDataFactory,
            String endpoint,
            String objName,
            boolean enableCookies,
            String host,
            String protocol,
            String contextRoot,
            boolean minify) {
        super(logger, elementDataFactory);
        
        MustacheFactory mf = new DefaultMustacheFactory();
        InputStream in = getClass().getResourceAsStream(Constants.TEMPLATE);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in));
        mustache = mf.compile(reader, "template");
        
        this.host = host;
        this.endpoint = endpoint;
        if (protocol != null &&
            protocol.isEmpty() == false &&
            CallbackUrl.isScheme(protocol) == false) {
            throw new PipelineConfigurationException(
                "Invalid protocol in configuration (" + protocol +
                "), must be 'http' or 'https'");
        }
        this.protocol = protocol;
        if (objName == null) {
            this.objName = Constants.DEFAULT_OBJECT_NAME;
        } else if (isValidObjectName(objName)) {
            this.objName = objName;
        } else if (REPLACED_OBJECT_NAMES.contains(objName)) {
            logger.warn("JavaScriptBuilder ObjectName '" + objName +
                "' is a property of the browser's window that the client " +
                "object cannot replace, so '" +
                Constants.DEFAULT_OBJECT_NAME + "' is used instead.");
            this.objName = Constants.DEFAULT_OBJECT_NAME;
        } else {
            throw new PipelineConfigurationException(
                INVALID_OBJECT_NAME_MESSAGE);
        }
        this.enableCookies = enableCookies;
        this.contextRoot = contextRoot;
        this.minify = minify;
    }
    //! [constructor]

    @Override
    protected void processInternal(FlowData data) throws Exception {
        String reqHost = getHost(data);
        String reqProtocol = getProtocol(data);
        boolean supportsPromises = getSupportsPromises(data);

        // Try and get the web server context root evidence so it can be 
        // used to construct the correct path for the Json refresh.
        if (contextRoot == null || contextRoot.isEmpty()) {
            contextRoot = getContextRoot(data);
        }

        // Get the JSON include to embed into the JavaScript include.
        String jsonObject = getJsonObject(data);
        // Generate any required parameters for the JSON request.
        // The parameters reach the script only through the serialized
        // parameters object, so the URL carries no query string. The .NET
        // builder renders the URL the same way.
        Map<String, String> parameters = getParameters(data);

        String url = getUrl(reqProtocol, reqHost);

        ElementData sequenceData = getSequenceData(data);
        String sessionId = getSessionId(sequenceData);
        int sequence = getSequence(sequenceData);
        String serializedParameters = serializeParameters(parameters);

        // With the gathered resources, build a new JavaScriptResource.
        buildJavaScript(data, jsonObject, supportsPromises, url, serializedParameters, sessionId, sequence);
    }

    @Override
    public String getElementDataKey() {
        return "javascript-builder";
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return new EvidenceKeyFilterWhitelist(Arrays.asList(
                Constants.EVIDENCE_HOST_KEY,
                fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL,
                EVIDENCE_OBJECT_NAME,
                EVIDENCE_ENABLE_COOKIES,
                EVIDENCE_WEB_CONTEXT_ROOT),
                String.CASE_INSENSITIVE_ORDER);
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        return Collections.singletonList(
                new ElementPropertyMetaDataDefault(
                        "javascript",
                        this,
                        "javascript",
                        String.class,
                        true));
    }

    @Override
    protected void managedResourcesCleanup() {
        // Nothing to clean up here.
    }

    @Override
    protected void unmanagedResourcesCleanup() {
        // Nothing to clean up here.
    }

    private String getHost(FlowData data) {
        String reqHost = this.host;

        // Try and get the request host name so it can be used to request
        // the Json refresh in the JavaScript code.
        if (reqHost == null || reqHost.isEmpty()) {
            TryGetResult<String> hostEvidence = data.tryGetEvidence(
                    Constants.EVIDENCE_HOST_KEY,
                    String.class);
            if (hostEvidence.hasValue()) {
                reqHost = hostEvidence.getValue();
            }
        }

        return reqHost;
    }

    private String getProtocol(FlowData data) {
        String reqProtocol = this.protocol;

        // Try and get the request protocol so it can be used to request
        // the JSON refresh in the JavaScript code.
        if (reqProtocol == null || reqProtocol.isEmpty()) {
            TryGetResult<String> protocolEvidence = data.tryGetEvidence(
                    fiftyone.pipeline.core.Constants.EVIDENCE_PROTOCOL,
                    String.class);
            if (protocolEvidence.hasValue()) {
                reqProtocol = protocolEvidence.getValue();
            } else {
                // Couldn't get protocol from anywhere
                reqProtocol = Constants.DEFAULT_PROTOCOL;
            }
        }

        return reqProtocol;
    }

    private boolean getSupportsPromises(FlowData data) {
        boolean supportsPromises;

        // If device detection is enabled then try and get whether the
        // requesting browser supports promises. If not then default to false.
        try {
            AspectPropertyValue<?> supportsPromisesValue =
                    data.getAs("Promise", AspectPropertyValue.class);
            supportsPromises = supportsPromisesValue.hasValue() &&
                    "Full".equals(supportsPromisesValue.getValue());
        } catch (PipelineDataException | PropertyMissingException e) {
            supportsPromises = false;
        }

        return supportsPromises;
    }

    private String getContextRoot(FlowData data) {
        String root = null;

        // Try and get the web server context root evidence so it can be
        // used to construct the correct path for the Json refresh.
        TryGetResult<String> contextRoot = data.tryGetEvidence(
                EVIDENCE_WEB_CONTEXT_ROOT,
                String.class);
        if (contextRoot.hasValue()) {
            root = contextRoot.getValue();
        }
        return root;
    }

    private String getJsonObject(FlowData data) {
        String jsonObject;

        try {
            jsonObject = data.get(JsonBuilderData.class).getJson();
        } catch (PipelineDataException e){
            throw new PipelineConfigurationException("Json data is missing,"
                    + " make sure there is a JsonBuilder element before this"
                    + " JavaScriptBuilderElement in the pipeline", e);
        }

        return jsonObject;
    }

    /**
     * Evidence the rendered script is not configured with. The script appends
     * both to its own request itself, so naming them here as well would send
     * each twice and, worse, put the session id into the record the script
     * keeps of a request's inputs. That record decides whether a later page
     * view in the same tab can be served from the cached response, and a
     * session id is different on every page view, so a record holding one
     * could never match. The .NET builder excludes the same two and is the
     * reference for this behaviour.
     * <p>
     * A sealed Human Confidence result is left out too, as the
     * specification says a package never puts it in the JavaScript
     * Builder's output. So is the page id sent beside it, which only names
     * the page the result came from. The query keys in
     * {@link PassedOnEvidence#NEVER_PASSED_ON} are left out as well. See
     * <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/human-confidence.md#what-a-package-never-exposes">human-confidence.md</a>.
     */
    private static final Set<String> EXCLUDED_PARAMETERS =
            excludedParameters();

    private static Set<String> excludedParameters() {
        Set<String> excluded = new HashSet<>(Arrays.asList(
            EVIDENCE_SESSIONID,
            EVIDENCE_SEQUENCE,
            "query.humanconfidence",
            "query.humanconfidencepage"));
        excluded.addAll(PassedOnEvidence.NEVER_PASSED_ON);
        return Collections.unmodifiableSet(excluded);
    }

    /**
     * The query Evidence the script is configured with, being each value
     * whose key an element in the Pipeline accepts, other than those in
     * {@link #EXCLUDED_PARAMETERS}. An element whose keys cannot be read
     * accepts none, which is logged as a warning the first time only. See
     * <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/javascript-builder.md#process">javascript-builder.md</a>.
     */
    private Map<String, String> getParameters(FlowData data) throws UnsupportedEncodingException {
        HashMap<String, String> parameters = new HashMap<>();

        Map<String, Object> queryEvidence = data
                .getEvidence()
                .asKeyMap();

        Set<String> notRead = new LinkedHashSet<>();
        // The prefix with its separator, so that a key such as "querystring"
        // is not taken for a query parameter.
        String queryPrefix = EVIDENCE_QUERY_PREFIX + EVIDENCE_SEPERATOR;
        for(Map.Entry<String, Object> entry : queryEvidence.entrySet()){
            // Evidence keys ignore case, so the prefix and the excluded
            // keys are matched whatever the case the key was added in. A value
            // that is null is left out, as it is from the ETag.
            if(entry.getValue() != null &&
                    entry.getKey().regionMatches(true, 0,
                    queryPrefix, 0, queryPrefix.length()) &&
                    EXCLUDED_PARAMETERS.contains(
                        entry.getKey().toLowerCase(Locale.ROOT)) == false &&
                    isAccepted(entry.getKey(), data, notRead)){
                String key = entry.getKey().substring(entry.getKey().indexOf(EVIDENCE_SEPERATOR) + 1);
                key = URLEncoder.encode(key, "UTF-8");
                String value = URLEncoder.encode(entry.getValue().toString(), "UTF-8");
                parameters.put(key, value);
            }
        }

        if (notRead.isEmpty() == false &&
            keysNotReadLogged.compareAndSet(false, true)) {
            logger.warn("The evidence accepted by " +
                String.join(", ", notRead) + " could not be read, so the " +
                "JavaScript has no parameters that only it accepts. This is " +
                "reported once.");
        }

        return parameters;
    }

    /**
     * Whether an element in the Pipeline accepts the key. The Pipeline's
     * filter gives the answer. Where it cannot, each element is asked.
     * @param key the Evidence key
     * @param data the Flow Data of the request
     * @param notRead gets the data key of each element that gives no answer
     */
    private boolean isAccepted(
        String key,
        FlowData data,
        Set<String> notRead) {
        try {
            EvidenceKeyFilter filter = data.getEvidenceKeyFilter();
            if (filter != null) {
                return filter.include(key);
            }
        } catch (RuntimeException e) {
            logger.debug("The Pipeline's filter gave no answer.", e);
        }
        boolean accepted = isAcceptedBy(this, key, notRead);
        Pipeline pipeline = data.getPipeline();
        if (pipeline != null) {
            accepted |= isAcceptedByAny(
                pipeline.getFlowElements(), key, notRead);
        }
        return accepted;
    }

    /**
     * Whether one of the elements accepts the key. The members of a parallel
     * group are asked in place of the group.
     */
    private boolean isAcceptedByAny(
        List<FlowElement<?, ?>> elements,
        String key,
        Set<String> notRead) {
        boolean accepted = false;
        for (FlowElement<?, ?> element : elements) {
            if (element instanceof ParallelElements) {
                accepted |= isAcceptedByAny(
                    ((ParallelElements) element).getFlowElements(),
                    key,
                    notRead);
                continue;
            }
            accepted |= isAcceptedBy(element, key, notRead);
        }
        return accepted;
    }

    /**
     * Whether the element accepts the key. One whose filter is missing or
     * gives no answer accepts nothing.
     */
    private boolean isAcceptedBy(
        FlowElement<?, ?> element,
        String key,
        Set<String> notRead) {
        try {
            EvidenceKeyFilter filter = element.getEvidenceKeyFilter();
            if (filter != null) {
                return filter.include(key);
            }
        } catch (RuntimeException e) {
            logger.debug("An element's filter gave no answer.", e);
        }
        notRead.add(element.getElementDataKey());
        return false;
    }

    private String serializeParameters(Map<String, String> parameters) {
        JSONObject jsonObject = new JSONObject(parameters);
        return jsonObject.toString(0);
    }

    /**
     * Gets the callback URL, or null when the protocol, host or endpoint is
     * not set or the URL is not valid, as {@link CallbackUrl} decides. A URL
     * that is not valid is logged as an error the first time only, quoted
     * and escaped so that it cannot start a new log line.
     */
    private String getUrl(String protocol, String host) {
        CallbackUrl url = CallbackUrl.of(protocol, host, getPath());
        if (url == null) {
            return null;
        }
        if (url.valid) {
            return url.url;
        }
        if (invalidUrlLogged.compareAndSet(false, true)) {
            logger.error("The generated URL " + JSONObject.quote(url.url) +
                " is not valid, so the JavaScript has no callback URL. " +
                "Check the JavaScript builder's protocol, host, context " +
                "root and endpoint, and the protocol and host evidence. " +
                "This is reported once.");
        }
        return null;
    }

    /**
     * Gets the endpoint with the context root in front of it, where there is
     * a context root. The context root starts with a '/' and does not end
     * with one, and a '/' joins it to the endpoint.
     */
    private String getPath() {
        boolean contextRootPopulated = contextRoot != null &&
            contextRoot.isEmpty() == false && contextRoot.equals("/") == false;
        if (contextRootPopulated == false || CallbackUrl.isBlank(endpoint)) {
            return endpoint;
        }
        String root = contextRoot.charAt(0) == '/'
            ? contextRoot
            : "/" + contextRoot;
        if (root.charAt(root.length() - 1) == '/') {
            root = root.substring(0, root.length() - 1);
        }
        return root + (endpoint.charAt(0) == '/' ? endpoint : "/" + endpoint);
    }

    /**
     * The session id is written into the script inside double quotes with no
     * escaping, so only a value of 1 to 64 ASCII letters, digits and hyphens
     * is written. Any other value could break the script or change what it
     * does, and is written as an empty string instead. The id the Sequence Element
     * creates always matches.
     */
    private static final Pattern SESSION_ID_PATTERN =
        Pattern.compile("[A-Za-z0-9-]{1,64}");

    /**
     * A sequence given as text is only read when it is made of digits, and
     * one of more than ten digits cannot be a 32 bit integer.
     */
    private static final Pattern SEQUENCE_PATTERN =
        Pattern.compile("[0-9]{1,10}");

    /**
     * Gets the session id to write into the script. This is the session id
     * the Sequence Element wrote, when it matches SESSION_ID_PATTERN, and an
     * empty string otherwise, including when the pipeline has no Sequence
     * Element.
     * @param sequenceData the Sequence Element's data, or null
     * @return the session id, or an empty string
     */
    private String getSessionId(ElementData sequenceData) {
        Object value = getSequenceValue(
            sequenceData, SequenceData.SESSION_ID_PROPERTY_NAME);
        if (value instanceof String &&
            SESSION_ID_PATTERN.matcher((String) value).matches()) {
            return (String) value;
        }
        return "";
    }

    /**
     * Gets the sequence to write into the script. This is the sequence the
     * Sequence Element wrote, as a number or as text, when it is a positive
     * 32 bit integer, and 1 otherwise, including when the pipeline has no
     * Sequence Element. The value is written into the script as code, so
     * text that is not a number could break the script, and a number below 1
     * is not a sequence the Sequence Element would ever give.
     * @param sequenceData the Sequence Element's data, or null
     * @return the sequence, which is always at least 1
     */
    private int getSequence(ElementData sequenceData) {
        Object value = getSequenceValue(
            sequenceData, SequenceData.SEQUENCE_PROPERTY_NAME);
        long sequence = 0;
        if (value instanceof Integer) {
            sequence = (Integer) value;
        } else if (value instanceof String &&
            SEQUENCE_PATTERN.matcher((String) value).matches()) {
            sequence = Long.parseLong((String) value);
        }
        return sequence >= 1 && sequence <= Integer.MAX_VALUE
            ? (int) sequence
            : 1;
    }

    /**
     * The Sequence Element's data, or null when the pipeline has no Sequence
     * Element. Step 5 of the specification takes the session id and the
     * sequence from that data and not from Evidence, so a pipeline with no
     * Sequence Element renders the defaults even when the request carried a
     * session id or a sequence of its own.
     * @param data the flow data
     * @return the Sequence Element's data, or null
     * @see <a href="https://github.com/51Degrees/specifications/blob/67ead6986f3118c68f0714325800b92d48ddc71f/pipeline-specification/pipeline-elements/javascript-builder.md#process">Specification</a>
     */
    private static ElementData getSequenceData(FlowData data) {
        // get(String) throws when the Flow Data holds nothing under the key,
        // so the keys it does hold are checked first.
        return data.getDataKeys().contains(SequenceElement.DEFAULT_ELEMENT_DATA_KEY)
            ? data.get(SequenceElement.DEFAULT_ELEMENT_DATA_KEY)
            : null;
    }

    /**
     * One value from the Sequence Element's data.
     * @param sequenceData the Sequence Element's data, or null
     * @param name the name of the value within that data
     * @return the value, or null
     */
    private static Object getSequenceValue(
        ElementData sequenceData,
        String name) {
        return sequenceData == null ? null : sequenceData.get(name);
    }

    private void buildJavaScript(
        FlowData data,
        String jsonObject,
        boolean supportsPromises,
        String url,
        String parameters,
        String sessionId,
        int sequence) {
        JavaScriptBuilderDataInternal elementData =
            (JavaScriptBuilderDataInternal)data.getOrAdd(
                getElementDataKey(),
                getDataFactory());

        String objectName = objName;
        // Try and get the requested object name from evidence. A name that
        // is not a valid identifier is ignored and the configured name is
        // used.
        TryGetResult<String> res = data.tryGetEvidence(
            EVIDENCE_OBJECT_NAME,
            String.class );
        if (res.hasValue()) {
            if (isValidObjectName(res.getValue())) {
                objectName = res.getValue();
            } else {
                logger.warn("The requested JavaScript object name is not a " +
                    "valid JavaScript identifier, so the configured name '" +
                    objName + "' was used instead.");
            }
        }

        boolean cookies;
        // Try and get the requested enable cookies from evidence.
        TryGetResult<String> cookieVal = data.tryGetEvidence(
            EVIDENCE_ENABLE_COOKIES,
            String.class);
        if (cookieVal.hasValue() == false ||
            cookieVal.getValue().isEmpty()) {
            cookies = enableCookies;
        } else {
            cookies = Boolean.parseBoolean(cookieVal.getValue());
        }

        boolean updateEnabled = url != null && url.isEmpty() == false;

        // This check won't be 100% fool-proof but it only needs to be
        // reasonably accurate and not take too long.
        boolean hasDelayedProperties = jsonObject != null &&
            jsonObject.contains("delayexecution");

        JavaScriptResource javaScriptObj = new JavaScriptResource(
            objectName,
            jsonObject,
            sessionId,
            sequence,
            supportsPromises,
            url,
            parameters,
            cookies,
            updateEnabled,
            hasDelayedProperties);

        Map<String, Object> values = javaScriptObj.asMap();
        String content = null;
        if (minify) {
            content = renderMinified(values);
        }
        if (content == null) {
            content = render(values);
        }

        elementData.setJavaScript(content);
    }

    /**
     * Renders the template as written.
     */
    private String render(Map<String, Object> values) {
        StringWriter stringWriter = new StringWriter();
        mustache.execute(stringWriter, values);
        return stringWriter.toString();
    }

    /**
     * Renders the minified template. The minified form of the template for
     * the request's sections is made once and kept, and the request's values
     * are put in place of its placeholders.
     * @return the minified script, or null if minification failed
     */
    private String renderMinified(Map<String, Object> values) {
        if (minifyFailed.get()) {
            return null;
        }
        // The form depends only on the template's sections, being every
        // value that is not one of the placeholders. The URL is a value, and
        // whether it is present is the section _updateEnabled.
        int key = 0;
        for (String section : new String[] {
            "_supportsPromises", "_enableCookies", "_updateEnabled",
            "_hasDelayedProperties"}) {
            key = (key << 1) | (Boolean.TRUE.equals(values.get(section)) ? 1 : 0);
        }
        String form = minifiedForms.computeIfAbsent(key, k -> minifyForm(values));
        if (form.isEmpty()) {
            return null;
        }

        Matcher matcher = PLACEHOLDER_PATTERN.matcher(form);
        StringBuffer script = new StringBuffer(form.length() +
            String.valueOf(values.get("_jsonObject")).length());
        while (matcher.find()) {
            String valueKey = VALUE_KEYS[
                Arrays.asList(PLACEHOLDER_NAMES).indexOf(matcher.group(1))];
            matcher.appendReplacement(script,
                Matcher.quoteReplacement(String.valueOf(values.get(valueKey))));
        }
        matcher.appendTail(script);
        return script.toString();
    }

    /**
     * Renders the template with the given sections and a placeholder for
     * each value, and minifies it.
     * @return the minified form, or an empty string if minification failed
     */
    private String minifyForm(Map<String, Object> values) {
        Map<String, Object> placeholders = new HashMap<>(values);
        for (int i = 0; i < VALUE_KEYS.length; i++) {
            placeholders.put(VALUE_KEYS[i],
                PLACEHOLDER_PREFIX + PLACEHOLDER_NAMES[i]);
        }
        try {
            StringWriter minified = new StringWriter();
            new JSMinifier(new StringReader(render(placeholders)))
                .minify(minified);
            return minified.toString();
        } catch (Exception | LinkageError e) {
            if (minifyFailed.compareAndSet(false, true)) {
                logger.error("The JavaScript could not be minified, so it " +
                    "is sent as it is written.", e);
            }
            return "";
        }
    }
}
//! [class]
