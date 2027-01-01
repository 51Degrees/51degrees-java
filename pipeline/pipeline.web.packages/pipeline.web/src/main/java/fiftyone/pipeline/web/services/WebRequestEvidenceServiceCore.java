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

import fiftyone.pipeline.core.data.Evidence;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;

import javax.servlet.RequestDispatcher;
import javax.servlet.ServletRequest;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.Collections;
import java.util.Enumeration;

import static fiftyone.pipeline.core.Constants.*;

/**
 * Service used to populate the {@link Evidence} from a
 * {@link HttpServletRequest} ready for it to be processed by the Pipeline.
 * The Pipeline's {@link EvidenceKeyFilter} is used to determine what should be
 * collected from the request. Every value offered, accepted or not, is also
 * added in one {@link WebRequestEvidence} for the usage sharing element,
 * which accepts no Evidence, and for the Cloud Request Engine, whose accepted
 * keys can arrive after the Evidence is collected.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/web-integration.md#populating-evidence">Specification</a>
 */
public interface WebRequestEvidenceServiceCore {

    /**
     * Collect all the evidence needed from the request and add to the
     * {@link FlowData} instance.
     * <p>
     * The three signature headers, and Forwarded, X-Origin-Proto, and
     * X-Forwarded-Proto, are read with getHeaders, so a wrapper that changes
     * one of them has to override that method. Where the request
     * target is in absolute form, the host is the one it names, as RFC 9112
     * section 3.2.2 describes. On Jetty the target is read from Jetty's own
     * request, which is found inside any
     * {@link javax.servlet.ServletRequestWrapper} and not inside a request
     * object of another kind.
     * <p>
     * On Jetty the host of an HTTP/2 request is its :authority field, and the
     * Host header where there is none. On any other server it is the server
     * name and port that the server gives, where localhost on the default port
     * of the scheme counts as no host, because Tomcat gives it for a request
     * that names none.
     * <p>
     * Where an element accepts server.request-scheme, it is the scheme of the
     * connection, which no wrapper changes. It is https where the server gives
     * the cipher suite and the key size that the servlet specification has it
     * give for a secure connection, and http where it gives neither, as behind
     * a gateway that calls the server over HTTP. That a Tomcat RemoteIpValve or
     * a Jetty ForwardedRequestCustomizer reads https from a header changes
     * nothing. With only one of the two it is empty, because the server does
     * not tell.
     * @param flowData to get the {@link FlowData#getEvidenceKeyFilter()} from
     *                 and add the evidence to
     * @param request the {@link HttpServletRequest} to get the evidence from
     */
    void addEvidenceFromRequest(FlowData flowData, HttpServletRequest request);

    /**
     * Default implementation of the {@link WebRequestEvidenceServiceCore}
     * service.
     */
    class Default implements WebRequestEvidenceServiceCore {
        /** Create a new instance. */
        public Default() {
        }

        private static final String EVIDENCE_REQUEST_METHOD =
            EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR + "request-method";

        private static final String EVIDENCE_REQUEST_PATH =
            EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR + "request-path";

        private static final String EVIDENCE_REQUEST_QUERY =
            EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR + "request-query";

        private static final String HOST_HEADER = "host";

        private static final String CIPHER_SUITE_ATTRIBUTE =
            "javax.servlet.request.cipher_suite";

        private static final String KEY_SIZE_ATTRIBUTE =
            "javax.servlet.request.key_size";

        /**
         * The headers that can be sent in more than one line and are read
         * whole, being the signature headers and those in which a gateway
         * gives the scheme it was called with.
         */
        private static final String[] JOINED_HEADERS = {
            "signature", "signature-input", "signature-agent",
            "forwarded", "x-origin-proto", "x-forwarded-proto"
        };

        private static boolean isJoinedHeader(String name) {
            for (String header : JOINED_HEADERS) {
                if (header.equalsIgnoreCase(name)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Every line of a header in the order sent, without the spaces and
         * tabs at its ends and joined with a comma and a space. An empty line
         * keeps its comma, so the value is the one RFC 9110 section 5.2 and
         * RFC 9421 section 2.1 give.
         */
        private static String allLines(
            HttpServletRequest request,
            String name) {
            Enumeration<String> lines = request.getHeaders(name);
            if (lines == null || lines.hasMoreElements() == false) {
                return request.getHeader(name);
            }
            StringBuilder value = new StringBuilder();
            String separator = "";
            for (String line : Collections.list(lines)) {
                value.append(separator).append(trim(line));
                separator = ", ";
            }
            return value.toString();
        }

        /** A line without the spaces and tabs at its ends. */
        private static String trim(String line) {
            int start = 0;
            int end = line.length();
            while (start < end && isSpace(line.charAt(start))) {
                start++;
            }
            while (end > start && isSpace(line.charAt(end - 1))) {
                end--;
            }
            return line.substring(start, end);
        }

        private static boolean isSpace(char c) {
            return c == ' ' || c == '\t';
        }

        /**
         * The scheme of the connection as the server gives it, or empty where
         * it does not tell. What isSecure and getScheme give can come from a
         * header or from the request target, so neither is asked. The servlet
         * specification, under SSL Attributes, has a server give two values for
         * a secure connection. The server's own request is asked for them, so
         * a filter's wrapper changes nothing.
         */
        private static String connectionScheme(HttpServletRequest request) {
            ServletRequest inner = RequestTarget.unwrap(request);
            if (inner == null) {
                return "";
            }
            boolean cipher = inner.getAttribute(CIPHER_SUITE_ATTRIBUTE) != null;
            boolean size = inner.getAttribute(KEY_SIZE_ATTRIBUTE) != null;
            if (cipher && size) {
                return "https";
            }
            return cipher || size ? "" : "http";
        }

        /**
         * Add the method, the path and the query string of the request line, as
         * sent. The query string is empty when the request has none, so an
         * absent key means only that the request line is not supplied.
         * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/web-integration.md#populating-evidence">Specification</a>
         */
        private void addRequestLine(
            FlowData flowData,
            HttpServletRequest request) {
            ServletRequest inner = RequestTarget.unwrap(request);
            HttpServletRequest sent = inner instanceof HttpServletRequest ?
                (HttpServletRequest) inner : request;
            Object path = sent.getAttribute(
                RequestDispatcher.FORWARD_REQUEST_URI);
            Object query;
            if (path == null) {
                path = sent.getRequestURI();
                query = sent.getQueryString();
            } else {
                query = sent.getAttribute(
                    RequestDispatcher.FORWARD_QUERY_STRING);
            }
            checkAndAdd(flowData, EVIDENCE_REQUEST_METHOD, sent.getMethod());
            checkAndAdd(flowData, EVIDENCE_REQUEST_PATH, path);
            checkAndAdd(
                flowData,
                EVIDENCE_REQUEST_QUERY,
                query == null ? "" : query);
        }

        @Override
        public void addEvidenceFromRequest(
            FlowData flowData,
            HttpServletRequest request) {
            // Added on every request, whether or not any element accepts it.
            WebRequestEvidence.of(flowData);

            // The host that the request target names, as RFC 9112 section
            // 3.2.2 describes, or the host of an HTTP/2 request. Where a
            // target names no host, the request has none.
            String authority = RequestTarget.authority(request);
            Enumeration<String> headerNames = request.getHeaderNames();
            if (headerNames != null) {
                while (headerNames.hasMoreElements()) {
                    String headerName = headerNames.nextElement();
                    if (authority != null &&
                        HOST_HEADER.equalsIgnoreCase(headerName)) {
                        continue;
                    }
                    String headerValue;
                    if (isJoinedHeader(headerName)) {
                        headerValue = allLines(request, headerName);
                    } else {
                        headerValue = request.getHeader(headerName);
                    }
                    String evidenceKey = EVIDENCE_HTTPHEADER_PREFIX +
                        EVIDENCE_SEPERATOR +
                        headerName;
                    checkAndAdd(flowData, evidenceKey, headerValue);
                }

            }
            if (authority != null && authority.isEmpty() == false) {
                checkAndAdd(
                    flowData,
                    EVIDENCE_HTTPHEADER_PREFIX +
                        EVIDENCE_SEPERATOR +
                        HOST_HEADER,
                    authority);
            }
            Cookie[] cookies = request.getCookies();
            if (cookies != null) {
                for (Cookie cookie : cookies) {
                    String evidenceKey = EVIDENCE_COOKIE_PREFIX +
                        EVIDENCE_SEPERATOR +
                        cookie.getName();
                    checkAndAdd(flowData, evidenceKey, cookie.getValue());
                }
            }
            Enumeration<String> parameterNames = request.getParameterNames();
            if (parameterNames != null) {
                while (parameterNames.hasMoreElements()) {
                    String parameterName = parameterNames.nextElement();
                    String evidenceKey = EVIDENCE_QUERY_PREFIX +
                        EVIDENCE_SEPERATOR +
                        parameterName;
                    checkAndAdd(
                        flowData,
                        evidenceKey,
                        request.getParameter(parameterName));
                }
            }

            HttpSession session = request.getSession();
            if (session != null) {
                checkAndAdd(flowData, EVIDENCE_SESSION_KEY, session);
                Enumeration<String> sessionNames = session.getAttributeNames();
                while (sessionNames.hasMoreElements()) {
                    String sessionName = sessionNames.nextElement();
                    String sessionKey = EVIDENCE_SESSION_PREFIX +
                        EVIDENCE_SEPERATOR +
                        sessionName;
                    checkAndAdd(
                        flowData,
                        sessionKey,
                        session.getAttribute(sessionName));
                }
            }

            checkAndAdd(flowData, EVIDENCE_CLIENTIP_KEY, request.getRemoteAddr());
            
            checkAndAdd(flowData, EVIDENCE_PROTOCOL, request.getScheme());

            addRequestLine(flowData, request);

            // Only where an element accepts it, so that nothing else, such as
            // usage sharing, has a value it did not have before.
            if (flowData.getEvidenceKeyFilter()
                .include(EVIDENCE_REQUEST_SCHEME)) {
                checkAndAdd(
                    flowData,
                    EVIDENCE_REQUEST_SCHEME,
                    connectionScheme(request));
            }
        }

        /**
         * Check if the {@link FlowData} requires this item of evidence, and add
         * it if it does. It is recorded in the {@link WebRequestEvidence}
         * either way.
         * @param flowData to check and add to
         * @param key the key to check and add
         * @param value the value to add if the check passes
         */
        protected void checkAndAdd(FlowData flowData, String key, Object value) {
            if (flowData.getEvidenceKeyFilter().include(key)) {
                flowData.addEvidence(key, value);
            }
            WebRequestEvidence.of(flowData).record(key, value);
        }
    }
}
