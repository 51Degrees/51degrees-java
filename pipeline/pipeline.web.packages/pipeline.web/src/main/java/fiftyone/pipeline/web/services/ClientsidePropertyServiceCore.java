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

package fiftyone.pipeline.web.services;

import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.FlowError;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.fiftyone.data.ShareUsageEvidence;
import fiftyone.pipeline.javascriptbuilder.flowelements.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static fiftyone.pipeline.core.Constants.EVIDENCE_HTTPHEADER_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SEPERATOR;
import static fiftyone.pipeline.web.Constants.DEFAULT_CLIENTSIDE_CACHE_MAX_AGE_SECONDS;
import fiftyone.pipeline.javascriptbuilder.data.JavaScriptBuilderData;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElement;

import static fiftyone.pipeline.util.StringManipulation.stringJoin;

/**
 * Class that provides functionality for the 'Client side overrides' feature.
 * Client side overrides allow JavaScript running on the client device to
 * provide additional evidence in the form of cookies or query string parameters
 * to the pipeline on subsequent requests. This enables more detailed
 * information to be supplied to the application. (e.g. iPhone model for device
 * detection).
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/web-integration.md#client-side-features">Specification</a>
 */
public interface ClientsidePropertyServiceCore {

    /**
     * Add the JavaScript from the {@link FlowData} object to the
     * {@link HttpServletResponse}
     * @param request the {@link HttpServletRequest} containing the
     * {@link FlowData}
     * @param response the {@link HttpServletResponse} to add the JavaScript to
     * @throws IOException if there was a failure reading or writing to the
     * request or response
     */
    void serveJavascript(
        HttpServletRequest request,
        HttpServletResponse response) throws IOException;

    /**
     * Add the JSON from the {@link FlowData} object to the
     * {@link HttpServletResponse}
     * @param request the {@link HttpServletRequest} containing the
     * {@link FlowData}
     * @param response the {@link HttpServletResponse} to add the JSON to
     * @throws IOException if there was a failure reading or writing to the
     * request or response
     */
    void serveJson(
        HttpServletRequest request,
        HttpServletResponse response) throws IOException;

    /**
     * Answer a request for the JavaScript whose If-None-Match matches the
     * ETag of the Evidence in the {@link FlowData}, which has not been
     * processed. A GET or HEAD gets a 304 carrying the headers of a good
     * response, and any other method a 412.
     * @param flowData the request's {@link FlowData}, holding its Evidence
     * @param request the {@link HttpServletRequest} to answer
     * @param response the {@link HttpServletResponse} to write the answer to
     * @return true if the request was answered, false if it is to be
     * processed
     */
    default boolean serveJavascriptNotModified(
        FlowData flowData,
        HttpServletRequest request,
        HttpServletResponse response) {
        return false;
    }

    /**
     * As {@link #serveJavascriptNotModified}, for the JSON.
     * @param flowData the request's {@link FlowData}, holding its Evidence
     * @param request the {@link HttpServletRequest} to answer
     * @param response the {@link HttpServletResponse} to write the answer to
     * @return true if the request was answered, false if it is to be
     * processed
     */
    default boolean serveJsonNotModified(
        FlowData flowData,
        HttpServletRequest request,
        HttpServletResponse response) {
        return false;
    }

    /**
     * Default implementation of the {@link ClientsidePropertyServiceCore}
     * interface.
     */
    class Default implements ClientsidePropertyServiceCore {

        private enum ContentTypes {
            JavaScript,
            Json
        }

        /**
         * Character used by profile override logic to separate profile IDs.
         */
        protected static final char PROFILE_OVERRIDES_SPLITTER = '|';

        /**
         * Provider to get the {@link FlowData} from.
         */
        private final FlowDataProviderCore flowDataProviderCore;

        /**
         * The Pipeline in the server instance.
         */
        protected Pipeline pipeline;

        /**
         * True once the Vary headers were worked out while every element
         * had loaded its properties, so they can be kept.
         */
        private volatile boolean headersComplete = false;

        /**
         * Held while the Vary headers are worked out again.
         */
        private final Object headersLock = new Object();

        /**
         * A list of all the HTTP headers that are requested evidence for
         * elements that populate JavaScript properties.
         */
        private List<String> headersAffectingJavaScript;

        /**
         * The cache control value for a good response, which only the
         * browser may keep, for the configured max-age.
         */
        private volatile String cacheControl =
            cacheControl(DEFAULT_CLIENTSIDE_CACHE_MAX_AGE_SECONDS);

        /**
         * The cache control value for a response built while processing
         * recorded errors, or without a value the Pipeline accepts. A
         * browser may keep it but must ask before using it again, and with
         * no ETag the next request gets a full response.
         */
        private static final String NOT_CACHED_CACHE_CONTROL =
            "private, no-cache";

        /**
         * The digest the ETag holds. Every Java platform provides it.
         */
        private static final String ETAG_DIGEST = "SHA-256";

        private static final char[] HEX = "0123456789abcdef".toCharArray();

        /**
         * Create a new instance.
         * @param flowDataProviderCore the provider to the {@link FlowData} for
         *                             a request from
         * @param pipeline the Pipeline in the server instance
         */
        public Default(
            FlowDataProviderCore flowDataProviderCore,
            Pipeline pipeline) {
            this.flowDataProviderCore = flowDataProviderCore;
            this.pipeline = pipeline;
            if (pipeline != null) {
                init();
            }
        }

        /**
         * Initialise the service.
         */
        protected final void init() {
            List<String> headers = new ArrayList<>();
            // A header is named once, whatever the case of its name.
            Set<String> seen = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            boolean complete = true;
            // Get evidence filters for all elements.
            List<EvidenceKeyFilter> filters = new ArrayList<>();
            for (FlowElement<?, ?> element : pipeline.getFlowElements()) {
                complete = complete && element.hasLoadedProperties();
                filters.add(element.getEvidenceKeyFilter());
            }

            for (EvidenceKeyFilter filter : filters) {
                if (filter == null) {
                    continue;
                }
                // If the filter is a white list or derived type, such as
                // the filter of a parallel group, then get all HTTP header
                // evidence keys from white list and add them to the
                // headers that could affect the generated JavaScript. The
                // headers a filter gives beside its white list come after.
                List<String> keys = new ArrayList<>();
                if (filter instanceof EvidenceKeyFilterWhitelist) {
                    EvidenceKeyFilterWhitelist whitelist = (EvidenceKeyFilterWhitelist) filter;
                    keys.addAll(whitelist.getWhitelist().keySet());
                }
                keys.addAll(filter.getUnlistedVaryKeys());
                for (String key : keys) {
                    if (key.startsWith(EVIDENCE_HTTPHEADER_PREFIX + EVIDENCE_SEPERATOR) &&
                        hasControlChar(key) == false) {
                        String header = key.substring(key.indexOf(EVIDENCE_SEPERATOR) + 1);
                        if (seen.add(header)) {
                            headers.add(header);
                        }
                    }
                }
            }
            headersAffectingJavaScript = headers;
            headersComplete = complete;
        }

        /**
         * The headers for the Vary header. Until every element has loaded its
         * properties, as after a cloud element could not reach its service
         * when it was built, they are worked out again on each call, so they
         * gain the cloud's headers once those are known.
         */
        private List<String> getHeadersAffectingJavaScript() {
            if (headersComplete == false && pipeline != null) {
                synchronized (headersLock) {
                    if (headersComplete == false) {
                        init();
                    }
                }
            }
            return headersAffectingJavaScript;
        }

        /**
         * Whether every element knows the Evidence it accepts. Until then
         * there is no telling which values the ETag is to be made from.
         */
        private boolean isAcceptedEvidenceKnown() {
            getHeadersAffectingJavaScript();
            return headersComplete;
        }

        /**
         * Whether the request carried a value whose key the Pipeline
         * accepts and which is not in the Evidence. The Cloud Request Engine
         * can learn the keys it accepts while a request is processed, which
         * is after the Evidence was collected.
         */
        private boolean lacksAcceptedEvidence(FlowData flowData) {
            Map<String, Object> evidence = flowData.getEvidence().asKeyMap();
            Object supplied = evidence.get(ShareUsageEvidence.HTTP_REQUEST_KEY);
            if (supplied instanceof WebRequestEvidence == false) {
                return false;
            }
            EvidenceKeyFilter filter = pipeline.getEvidenceKeyFilter();
            for (String key : ((WebRequestEvidence) supplied).keySet()) {
                if (evidence.containsKey(key) == false &&
                    filter.include(key)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Set how many seconds a browser may keep a good response before it
         * asks again, the max-age of the Cache-Control header. The default
         * is {@link fiftyone.pipeline.web.Constants#DEFAULT_CLIENTSIDE_CACHE_MAX_AGE_SECONDS}.
         * A shorter time suits JavaScript that gathers values which change,
         * such as a location.
         * @param seconds the max-age, 0 or more
         * @throws IllegalArgumentException if seconds is negative
         */
        public void setCacheMaxAge(int seconds) {
            if (seconds < 0) {
                throw new IllegalArgumentException(
                    "The max-age of the client-side responses cannot be " +
                        "negative, and was " + seconds + ".");
            }
            cacheControl = cacheControl(seconds);
        }

        private static String cacheControl(int maxAgeSeconds) {
            return "private,max-age=" + maxAgeSeconds;
        }

        private boolean hasControlChar(String str) {
            for (char chr : str.toCharArray()) {
                if(chr <= 31) return true;
            }
            return false;
        }

        @Override
        public void serveJavascript(
            HttpServletRequest request,
            HttpServletResponse response) throws IOException {
            serveContent(request, response, ContentTypes.JavaScript);
        }

        @Override
        public void serveJson(
            HttpServletRequest request,
            HttpServletResponse response) throws IOException {
            serveContent(request, response, ContentTypes.Json);
        }

        /**
         * Serve the JavaScript or JSON for the request.
         *
         * @param request the request
         * @param response the response to write to
         * @param contentType whether to serve JavaScript or JSON
         * @throws IOException if the response could not be written
         */
        public void serveContent(
            HttpServletRequest request,
            HttpServletResponse response,
            ContentTypes contentType) throws IOException {
            FlowData flowData = flowDataProviderCore.getFlowData(request);

            // Read before the ETag is made, as the keys can arrive between
            // the two when another request fetches them.
            boolean known = isAcceptedEvidenceKnown();
            String etag = getETag(flowData);

            // A response built while processing recorded errors may lack the
            // data of the element that failed, so it must not be revalidated
            // into a 304 once processing works again.
            Collection<FlowError> errors = flowData.getErrors();
            boolean failed = errors != null && errors.isEmpty() == false;

            // Nor is a response kept that was built without a value the
            // Pipeline accepts, or while that can't be told.
            boolean lacking = lacksAcceptedEvidence(flowData);
            boolean notCached = failed || known == false || lacking;

            // A Pipeline without the builder for this endpoint is a
            // configuration error, so it is reported before a matching
            // If-None-Match could answer 304.
            JavaScriptBuilderElement jsElement = null;
            JsonBuilderElement jsonElement = null;
            switch (contentType) {
                case JavaScript:
                    jsElement = flowData.getPipeline().getElement(JavaScriptBuilderElement.class);
                    if (jsElement == null) {
                        throw new PipelineConfigurationException(
                            "Client-side JavaScript has been requested from " +
                                "the Pipeline. However, the JavaScriptBuilderElement " +
                                "is not present. To resolve this error, " +
                                "either disable client-side evidence or ensure " +
                                "the JavaScriptBuilderElement is added to " +
                                "your Pipeline.");
                    }
                    break;
                case Json:
                    jsonElement = flowData.getPipeline().getElement(JsonBuilderElement.class);
                    if (jsonElement == null) {
                        throw new PipelineConfigurationException(
                            "JSON data has been requested from the Pipeline. " +
                                "However, the JsonBuilderElement is not " +
                                "present. To resolve this error, either " +
                                "disable client-side evidence or ensure " +
                                "the JsonBuilderElement is added to your " +
                                "Pipeline."
                        );
                    }
                    break;
                default:
                    break;
            }

            if (known && ifNoneMatchApplies(request, etag, lacking)) {
                answerMatch(request, response, etag);
            } else {
                // Otherwise, return the requested content to the client.
                String content = null;
                switch (contentType) {
                    case JavaScript:
                        JavaScriptBuilderData jsData = flowData.getFromElement(jsElement);
                        content = jsData == null ? null : jsData.getJavaScript();
                        break;
                    case Json:
                        JsonBuilderData jsonData = flowData.getFromElement(jsonElement);
                        content = jsonData == null ? null : jsonData.getJson();
                        break;
                    default:
                        break;
                }

                setHeaders(
                    response,
                    etag,
                    notCached,
                    content,
                    contentType == ContentTypes.JavaScript ? "x-javascript" : "json");

                if (content != null) {
                    response.getWriter().write(content);
                }
            }

        }

        @Override
        public boolean serveJavascriptNotModified(
            FlowData flowData,
            HttpServletRequest request,
            HttpServletResponse response) {
            return serveNotModified(
                flowData, request, response, JavaScriptBuilderElement.class);
        }

        @Override
        public boolean serveJsonNotModified(
            FlowData flowData,
            HttpServletRequest request,
            HttpServletResponse response) {
            return serveNotModified(
                flowData, request, response, JsonBuilderElement.class);
        }

        /**
         * Answer the request if its If-None-Match matches the ETag of the
         * Evidence in the FlowData. A Pipeline without the builder for the
         * endpoint is left to be processed, so that the configuration error
         * is reported. So is a request that comes before every element
         * knows the Evidence it accepts, as it has no ETag yet, and one with
         * "*" that carries a value the Pipeline accepts which is not in the
         * Evidence.
         */
        private boolean serveNotModified(
            FlowData flowData,
            HttpServletRequest request,
            HttpServletResponse response,
            Class<? extends FlowElement<?, ?>> builder) {
            if (pipeline == null ||
                flowData.getPipeline().getElement(builder) == null ||
                isAcceptedEvidenceKnown() == false) {
                return false;
            }
            String etag = getETag(flowData);
            if (ifNoneMatchApplies(
                request, etag, lacksAcceptedEvidence(flowData)) == false) {
                return false;
            }
            answerMatch(request, response, etag);
            return true;
        }

        /**
         * Answer a request whose If-None-Match matches. RFC 9110 section
         * 13.1.2 has a GET or HEAD answered with 304 and any other method
         * with 412. The ETag depends on the supplied Evidence alone, and is
         * only sent with a response that lacks no value the Pipeline accepts
         * and was built with no errors. The 304 confirms such a response, so
         * it carries the headers of one, even where a 200 to this request
         * would have no ETag.
         */
        private void answerMatch(
            HttpServletRequest request,
            HttpServletResponse response,
            String etag) {
            String method = request.getMethod();
            if ("GET".equals(method) || "HEAD".equals(method)) {
                response.setStatus(304);
                setCachingHeaders(response, etag, false);
            } else {
                response.setStatus(412);
                response.setHeader("Access-Control-Allow-Origin", "*");
            }
        }

        /**
         * The ETag of the Evidence the request supplied, a weak entity tag
         * holding the SHA-256 digest of the supplied values whose keys are
         * in the Pipeline's Evidence key filter.
         * <p>
         * The values are read from the {@link WebRequestEvidence}, which
         * holds them as the request supplied them, because Flow Elements add
         * Evidence while they process, such as the new session id the
         * Sequence Element adds to a request with none. A FlowData whose
         * Evidence was added without the web integration has no such
         * record, so its Evidence is used instead.
         * <p>
         * Keys are lower cased, as Evidence keys are case insensitive, and
         * sorted. Each key and value is written as its length in four bytes,
         * then its UTF-8 bytes, so the same values give the same ETag in
         * every process. The tag is weak because the content can change for
         * the same Evidence, for example when a data file is updated.
         * @param flowData the {@link FlowData} of the request
         * @return the ETag, such as W/"9bee...dbd3"
         */
        private String getETag(FlowData flowData) {
            Map<String, Object> evidence = flowData.getEvidence().asKeyMap();
            Object supplied = evidence.get(ShareUsageEvidence.HTTP_REQUEST_KEY);
            if (supplied instanceof WebRequestEvidence) {
                evidence = (WebRequestEvidence) supplied;
            }

            EvidenceKeyFilter filter = pipeline.getEvidenceKeyFilter();
            Map<String, String> values = new TreeMap<>();
            for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                if (entry.getValue() != null &&
                    filter.include(entry.getKey())) {
                    values.put(
                        entry.getKey().toLowerCase(Locale.ROOT),
                        String.valueOf(entry.getValue()));
                }
            }

            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance(ETAG_DIGEST);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            for (Map.Entry<String, String> entry : values.entrySet()) {
                addToDigest(digest, entry.getKey());
                addToDigest(digest, entry.getValue());
            }

            byte[] hash = digest.digest();
            StringBuilder etag = new StringBuilder(hash.length * 2 + 4);
            etag.append("W/\"");
            for (byte b : hash) {
                etag.append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
            }
            return etag.append('"').toString();
        }

        /**
         * Add the text to the digest as its length in four bytes, big
         * endian, then its UTF-8 bytes, so that no two lists of texts give
         * the same bytes.
         */
        private static void addToDigest(MessageDigest digest, String text) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            digest.update(new byte[] {
                (byte) (bytes.length >>> 24),
                (byte) (bytes.length >>> 16),
                (byte) (bytes.length >>> 8),
                (byte) bytes.length });
            digest.update(bytes);
        }

        /**
         * Whether the request's If-None-Match matches the ETag. RFC 9110
         * section 13.2.1 has a server ignore the conditional headers of a
         * method that does not select or change a representation, such as
         * CONNECT, OPTIONS or TRACE, so for those it never matches.
         * @param request the request
         * @param etag the ETag of the response
         * @param lacking whether the request carried a value the Pipeline
         *                accepts that is not in the Evidence
         * @return true if the method must not be performed
         */
        private static boolean ifNoneMatchApplies(
            HttpServletRequest request,
            String etag,
            boolean lacking) {
            String method = request.getMethod();
            if ("CONNECT".equals(method) || "OPTIONS".equals(method) ||
                "TRACE".equals(method)) {
                return false;
            }
            return ifNoneMatchMatches(
                request.getHeaders("If-None-Match"),
                etag,
                lacking);
        }

        /**
         * Whether the If-None-Match field matches the ETag, evaluated as RFC
         * 9110 section 13.1.2 says. The field lines are one comma separated
         * list (section 5.2). "*" matches, unless the response would lack a
         * value the Pipeline accepts. Errors recorded while processing do not
         * change that, although a 200 with errors has no ETag. A list of
         * entity tags matches when one of them has the same quoted part as
         * the ETag, with or without W/ on either, which is the weak
         * comparison of section 8.8.3.2.
         * Empty list elements and spaces or tabs around commas are allowed
         * (sections 5.6.1.2 and 5.6.3). Any other field, such as a tag then
         * something that is not a tag, or two tags with no comma between
         * them, does not match.
         * @param lines the If-None-Match field lines, or null
         * @param etag the ETag of the response
         * @param lacking whether the response would lack such a value
         * @return true if the method must not be performed
         */
        private static boolean ifNoneMatchMatches(
            Enumeration<String> lines,
            String etag,
            boolean lacking) {
            if (lines == null || lines.hasMoreElements() == false) {
                return false;
            }
            StringBuilder field = new StringBuilder();
            boolean first = true;
            while (lines.hasMoreElements()) {
                String line = lines.nextElement();
                if (first == false) {
                    field.append(", ");
                }
                field.append(line == null ? "" : line);
                first = false;
            }
            String value = field.toString();
            if ("*".equals(trimWhitespace(value))) {
                return lacking == false;
            }

            String opaque = etag.substring(etag.indexOf('"'));
            boolean matched = false;
            boolean afterComma = true;
            int index = 0;
            while (index < value.length()) {
                char c = value.charAt(index);
                if (c == ' ' || c == '\t') {
                    index++;
                } else if (c == ',') {
                    afterComma = true;
                    index++;
                } else if (afterComma) {
                    int start = value.startsWith("W/", index) ?
                        index + 2 :
                        index;
                    int end = endOfOpaqueTag(value, start);
                    if (end < 0) {
                        return false;
                    }
                    if (opaque.equals(value.substring(start, end))) {
                        matched = true;
                    }
                    afterComma = false;
                    index = end;
                } else {
                    return false;
                }
            }
            return matched;
        }

        /**
         * The index after the opaque tag starting at start, a double quote,
         * any characters an entity tag allows, and a double quote, or -1 if
         * there is none (RFC 9110 section 8.8.3).
         */
        private static int endOfOpaqueTag(String value, int start) {
            if (start >= value.length() || value.charAt(start) != '"') {
                return -1;
            }
            for (int index = start + 1; index < value.length(); index++) {
                char c = value.charAt(index);
                if (c == '"') {
                    return index + 1;
                }
                // etagc is %x21 / %x23-7E / obs-text (%x80-FF).
                if ((c == 0x21 ||
                    (c >= 0x23 && c <= 0x7E) ||
                    (c >= 0x80 && c <= 0xFF)) == false) {
                    return -1;
                }
            }
            return -1;
        }

        /**
         * The text without leading and trailing spaces and tabs.
         */
        private static String trimWhitespace(String text) {
            int start = 0;
            int end = text.length();
            while (start < end &&
                (text.charAt(start) == ' ' || text.charAt(start) == '\t')) {
                start++;
            }
            while (end > start &&
                (text.charAt(end - 1) == ' ' || text.charAt(end - 1) == '\t')) {
                end--;
            }
            return text.substring(start, end);
        }

        /**
         * Set various HTTP headers on the JavaScript response.
         * @param response the {@link HttpServletResponse} to add the response
         *                 headers to
         * @param etag the ETag
         * @param notCached true for a response the browser is not to use
         *                  again without asking, which sends no-cache in
         *                  place of max-age, and no ETag
         * @param content the content, or null if there is none. Its length
         *                in bytes, in the character encoding the response is
         *                written with, is the 'Content-Length' header
         * @param contentType the type of content
         */
        private void setHeaders(
            HttpServletResponse response,
            String etag,
            boolean notCached,
            String content,
            String contentType) {
            response.setContentType("application/" + contentType);
            response.setContentLength(content == null ?
                0 :
                content.getBytes(characterEncoding(response)).length);
            response.setStatus(200);
            setCachingHeaders(response, etag, notCached);
        }

        /**
         * The character encoding the response's writer uses, which is
         * ISO-8859-1 when none has been set, as the servlet specification
         * says.
         */
        private static Charset characterEncoding(
            HttpServletResponse response) {
            String name = response.getCharacterEncoding();
            return name == null ?
                StandardCharsets.ISO_8859_1 :
                Charset.forName(name);
        }

        /**
         * Set the headers a 200 and the 304 that stands for it both carry,
         * which are Vary, Cache-Control, the ETag unless the response is not
         * cached, and the CORS header.
         * @param response the {@link HttpServletResponse} to add the response
         *                 headers to
         * @param etag the ETag
         * @param notCached true for a response the browser is not to use
         *                  again without asking, which sends no-cache in
         *                  place of max-age, and no ETag
         */
        private void setCachingHeaders(
            HttpServletResponse response,
            String etag,
            boolean notCached) {
            // Where no header affects the response there is no Vary header,
            // rather than an empty one.
            List<String> vary = getHeadersAffectingJavaScript();
            if (vary.isEmpty() == false) {
                response.setHeader("Vary", stringJoin(vary, ","));
            }
            if (notCached) {
                response.setHeader("Cache-Control", NOT_CACHED_CACHE_CONTROL);
            } else {
                response.setHeader("Cache-Control", cacheControl);
                response.setHeader("ETag", etag);
            }
            response.setHeader("Access-Control-Allow-Origin", "*");
        }
    }
}