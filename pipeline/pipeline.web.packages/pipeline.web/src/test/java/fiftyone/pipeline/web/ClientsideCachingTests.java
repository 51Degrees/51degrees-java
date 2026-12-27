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

package fiftyone.pipeline.web;

import fiftyone.pipeline.cloudrequestengine.flowelements.CloudRequestEngineBuilder;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.javascriptbuilder.flowelements.JavaScriptBuilderElementBuilder;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;
import fiftyone.pipeline.web.services.ClientsidePropertyServiceCore;
import fiftyone.pipeline.web.services.FiftyOneJSServiceCore;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import fiftyone.pipeline.web.services.PipelineResultServiceCore;
import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import org.junit.After;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The caching headers of the client-side JavaScript and JSON when the Cloud
 * Request Engine fetches its accepted Evidence keys while a request is being
 * processed. The cloud service is a stand-in in this process, so no request
 * leaves it, and each request goes through the web services in the order
 * {@link PipelineFilter} uses them.
 */
public class ClientsideCachingTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String JAVASCRIPT = "/51Degrees.core.js";
    private static final String JSON = "/51dpipeline/json";

    private static final String CACHED = "private,max-age=1800";
    private static final String NOT_CACHED = "private, no-cache";

    /** A query value whose key only the cloud service's list accepts. */
    private static final String LISTED = "tenant";

    /** A cookie whose key only the cloud service's list accepts. */
    private static final String LISTED_COOKIE = "region";

    /** A query value whose key no Flow Element accepts. */
    private static final String UNLISTED = "campaign";

    private final CloudStandIn cloud = new CloudStandIn();
    private Pipeline pipeline;

    /** The cookie each request carries, or null for none. */
    private Cookie cookie;

    /** The method of each request. */
    private String method = "GET";

    @After
    public void cleanUp() throws Exception {
        if (pipeline != null) {
            pipeline.close();
        }
    }

    /**
     * The request that fetches the keys has its Evidence collected before
     * they are known, so its script lacks the listed value and is not kept.
     * The next one has the value, is kept, and is confirmed by a 304.
     */
    @Test
    public void JavaScript_ListedValueNotInEvidence_NotCached()
        throws Exception {
        buildWithoutKeys();

        Response fetching = get(JAVASCRIPT, null, LISTED, "acme");
        Response next = get(JAVASCRIPT, null, LISTED, "acme");

        assertEquals(200, fetching.status);
        assertFalse(fetching.body.contains("acme"));
        assertNotCached(fetching);
        assertEquals(200, next.status);
        assertTrue(next.body.contains("acme"));
        assertCached(next);
        assertNotModified(
            get(JAVASCRIPT, next.etag(), LISTED, "acme"), next.etag());
    }

    @Test
    public void Json_ListedValueNotInEvidence_NotCached() throws Exception {
        buildWithoutKeys();

        Response fetching = get(JSON, null, LISTED, "acme");
        Response next = get(JSON, null, LISTED, "acme");

        assertEquals(200, fetching.status);
        assertNotCached(fetching);
        assertCached(next);
        assertNotModified(
            get(JSON, next.etag(), LISTED, "acme"), next.etag());
    }

    /**
     * "*" stands for any response, so it gets a 304 only once the Evidence
     * has the listed value.
     */
    @Test
    public void JavaScript_AnyTag_ListedValueNotInEvidence_Not304()
        throws Exception {
        assertAnyTagNeedsListedValue(JAVASCRIPT);
    }

    @Test
    public void Json_AnyTag_ListedValueNotInEvidence_Not304()
        throws Exception {
        assertAnyTagNeedsListedValue(JSON);
    }

    private void assertAnyTagNeedsListedValue(String path) throws Exception {
        buildWithoutKeys();

        Response fetching = get(path, "*", LISTED, "acme");
        Response next = get(path, "*", LISTED, "acme");

        assertEquals(200, fetching.status);
        assertFalse(fetching.body.isEmpty());
        assertNotCached(fetching);
        assertNotModified(
            next, get(path, null, LISTED, "acme").etag());
    }

    /**
     * Another request can fetch the keys once this one's Evidence has been
     * collected. "*" is then left for the request to be processed. The same
     * service answers a request whose Evidence has the value.
     */
    @Test
    public void NotModified_AnyTag_ListedValueNotInEvidence_NotAnswered()
        throws Exception {
        buildWithoutKeys();
        FlowDataProviderCore provider = new FlowDataProviderCore.Default();
        ClientsidePropertyServiceCore service =
            new ClientsidePropertyServiceCore.Default(provider, pipeline);
        HttpServletRequest request =
            request(JAVASCRIPT, "*", LISTED, "acme");
        Response response = new Response();
        HttpServletResponse servlet = response.servlet();

        try (FlowData data = pipeline.createFlowData()) {
            new WebRequestEvidenceServiceCore.Default()
                .addEvidenceFromRequest(data, request);
            get(JAVASCRIPT, null);

            assertTrue("The keys are not known", acceptsListed());
            assertFalse(service.serveJavascriptNotModified(
                data, request, servlet));
            assertFalse(service.serveJsonNotModified(
                data, request, servlet));
        }
        assertEquals(0, response.status);

        try (FlowData data = pipeline.createFlowData()) {
            new WebRequestEvidenceServiceCore.Default()
                .addEvidenceFromRequest(data, request);
            assertTrue(service.serveJavascriptNotModified(
                data, request, servlet));
        }
        assertEquals(304, response.status);
    }

    /**
     * A POST with "*" is processed where the Evidence lacks the listed value,
     * and gets a 412 once it has the value.
     */
    @Test
    public void Post_AnyTag_ListedValueNotInEvidence_Not412()
        throws Exception {
        buildWithoutKeys();
        method = "POST";

        for (String path : new String[] { JAVASCRIPT, JSON }) {
            Response fetching = get(path, "*", LISTED, "acme");
            Response next = get(path, "*", LISTED, "acme");

            assertEquals(path, 200, fetching.status);
            assertFalse(path, fetching.body.isEmpty());
            assertNotCached(fetching);
            assertEquals(path, 412, next.status);
            assertEquals(path, "", next.body);

            pipeline.close();
            cloud.available = false;
            buildWithoutKeys();
        }
    }

    /**
     * The request that fetches the keys carries no listed value, so its
     * Evidence lacks nothing the Pipeline accepts and its script is kept.
     */
    @Test
    public void JavaScript_NothingMissing_Cached() throws Exception {
        buildWithoutKeys();

        Response fetching = get(JAVASCRIPT, null);

        assertTrue("The request did not fetch the keys", acceptsListed());
        assertCached(fetching);
        assertNotModified(
            get(JAVASCRIPT, fetching.etag()), fetching.etag());
    }

    /**
     * A value no Flow Element accepts is never in the Evidence, and changes
     * neither the caching headers nor the ETag, whether the request fetches
     * the keys or comes after.
     */
    @Test
    public void JavaScript_UnacceptedValue_ChangesNothing() throws Exception {
        buildWithoutKeys();

        Response fetching = get(JAVASCRIPT, null, UNLISTED, "spring");
        Response next = get(JAVASCRIPT, null, UNLISTED, "spring");
        Response without = get(JAVASCRIPT, null);

        assertCached(fetching);
        assertCached(next);
        assertEquals(without.etag(), fetching.etag());
        assertEquals(without.etag(), next.etag());
    }

    /**
     * The keys known when the Pipeline is built, as they are when the cloud
     * service answers then, give a script with the value that is kept from
     * the first request.
     */
    @Test
    public void JavaScript_KeysKnownFromTheStart_Cached() throws Exception {
        cloud.available = true;
        build();

        Response first = get(JAVASCRIPT, null, LISTED, "acme");

        assertTrue(first.body.contains("acme"));
        assertCached(first);
        assertNotModified(
            get(JAVASCRIPT, first.etag(), LISTED, "acme"), first.etag());
    }

    /**
     * A browser that holds a script made with the listed value keeps it when
     * its revalidation is the request that fetches the keys, as after a
     * restart, because the ETag is the one its Evidence gives.
     */
    @Test
    public void JavaScript_HeldScript_RevalidatedWhileKeysAreFetched_304()
        throws Exception {
        cloud.available = true;
        build();
        String held = get(JAVASCRIPT, null, LISTED, "acme").etag();
        pipeline.close();
        cloud.available = false;
        buildWithoutKeys();

        assertNotModified(get(JAVASCRIPT, held, LISTED, "acme"), held);
    }

    /**
     * A script made without a listed value is not confirmed for a request
     * that carries one, when that request comes before the keys are known.
     */
    @Test
    public void JavaScript_HeldScript_ListedValueAddedSince_Not304()
        throws Exception {
        cloud.available = true;
        build();
        String held = get(JAVASCRIPT, null).etag();
        pipeline.close();
        cloud.available = false;
        buildWithoutKeys();

        cookie = new Cookie(LISTED_COOKIE, "north");
        Response fetching = get(JAVASCRIPT, held);
        Response next = get(JAVASCRIPT, held);

        assertEquals(200, fetching.status);
        assertNotCached(fetching);
        assertEquals(200, next.status);
        assertCached(next);
        assertNotEquals(held, next.etag());
    }

    /**
     * Build the Pipeline while the cloud service can't be reached, and then
     * let it answer, so that the first request fetches the keys.
     */
    private void buildWithoutKeys() throws Exception {
        build();
        assertFalse(acceptsListed());
        cloud.available = true;
    }

    private void build() throws Exception {
        pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(new SequenceElementBuilder(LOGGERS).build())
            .addFlowElement(new CloudRequestEngineBuilder(LOGGERS, cloud)
                .setEndpoint("https://cloud.example/api/v4/")
                .setResourceKey("resource_key")
                .build())
            .addFlowElement(new JsonBuilderElementBuilder(LOGGERS).build())
            .addFlowElement(new JavaScriptBuilderElementBuilder(LOGGERS)
                .setEndpoint(JSON)
                .build())
            .setAutoCloseElements(true)
            .setSuppressProcessException(true)
            .build();
    }

    private boolean acceptsListed() {
        return pipeline.getEvidenceKeyFilter().include("query." + LISTED);
    }

    private static void assertCached(Response response) {
        assertEquals(CACHED, response.headers.get("Cache-Control"));
        assertNotNull(response.etag());
    }

    private static void assertNotCached(Response response) {
        assertEquals(NOT_CACHED, response.headers.get("Cache-Control"));
        assertNull(response.etag());
    }

    private static void assertNotModified(Response response, String etag) {
        assertEquals(304, response.status);
        assertEquals("", response.body);
        assertEquals(CACHED, response.headers.get("Cache-Control"));
        assertEquals(etag, response.etag());
    }

    /**
     * Answer a request as {@link PipelineFilter} does.
     * @param path the path requested
     * @param ifNoneMatch the If-None-Match header, or null for none
     * @param query the name and then the value of a query parameter, if any
     */
    private Response get(String path, String ifNoneMatch, String... query)
        throws Exception {
        HttpServletRequest request = request(path, ifNoneMatch, query);
        Response response = new Response();
        HttpServletResponse servlet = response.servlet();
        FlowDataProviderCore provider = new FlowDataProviderCore.Default();
        PipelineResultServiceCore results =
            new PipelineResultServiceCore.Default(
                new WebRequestEvidenceServiceCore.Default(), pipeline);
        FiftyOneJSServiceCore service = new FiftyOneJSServiceCore.Default(
            new ClientsidePropertyServiceCore.Default(provider, pipeline),
            true);

        if (service.serveNotModified(request, servlet, results) == false) {
            results.process(request);
            try (FlowData data = provider.getFlowData(request)) {
                assertTrue("Processing recorded errors: " + data.getErrors(),
                    data.getErrors().isEmpty());
                assertTrue(service.serveJS(request, servlet) ||
                    service.serveJson(request, servlet));
            }
        }
        return response;
    }

    private HttpServletRequest request(
        String path,
        String ifNoneMatch,
        String... query) {
        Map<String, String> headers = new TreeMap<>();
        headers.put("Host", "example.com");
        if (ifNoneMatch != null) {
            headers.put("If-None-Match", ifNoneMatch);
        }
        Map<String, String> parameters = query.length == 0 ?
            Collections.<String, String>emptyMap() :
            Collections.singletonMap(query[0], query[1]);
        Map<String, Object> attributes = new HashMap<>();

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn(path);
        when(request.getScheme()).thenReturn("https");
        when(request.getRemoteAddr()).thenReturn("192.0.2.1");
        when(request.getHeaderNames()).thenAnswer(
            call -> Collections.enumeration(headers.keySet()));
        when(request.getHeader(anyString())).thenAnswer(
            call -> headers.get(call.<String>getArgument(0)));
        when(request.getHeaders(anyString())).thenAnswer(call -> {
            String value = headers.get(call.<String>getArgument(0));
            return Collections.enumeration(value == null ?
                Collections.<String>emptyList() :
                Arrays.asList(value));
        });
        when(request.getCookies()).thenReturn(
            cookie == null ? null : new Cookie[] { cookie });
        when(request.getParameterNames()).thenAnswer(
            call -> Collections.enumeration(parameters.keySet()));
        when(request.getParameter(anyString())).thenAnswer(
            call -> parameters.get(call.<String>getArgument(0)));
        when(request.getAttribute(anyString())).thenAnswer(
            call -> attributes.get(call.<String>getArgument(0)));
        doAnswer(call -> attributes.put(
            call.getArgument(0), call.getArgument(1)))
            .when(request).setAttribute(anyString(), any());
        return request;
    }

    /** What a request was answered with. */
    private static class Response {
        private final Map<String, String> headers = new HashMap<>();
        private final StringWriter written = new StringWriter();
        private int status;
        private String body = "";

        HttpServletResponse servlet() throws IOException {
            HttpServletResponse servlet = mock(HttpServletResponse.class);
            when(servlet.getWriter()).thenReturn(new PrintWriter(written) {
                @Override
                public void write(String text) {
                    super.write(text);
                    body = written.toString();
                }
            });
            doAnswer(call -> status = call.<Integer>getArgument(0))
                .when(servlet).setStatus(anyInt());
            doAnswer(call -> headers.put(
                call.getArgument(0), call.getArgument(1)))
                .when(servlet).setHeader(anyString(), anyString());
            return servlet;
        }

        String etag() {
            return headers.get("ETag");
        }
    }

    /**
     * The cloud service, which can't be reached until it is available. It
     * lists one query key, one cookie, and the User-Agent header.
     */
    private static class CloudStandIn implements HttpClient {
        private volatile boolean available;

        @Override
        public HttpURLConnection connect(URL url) throws IOException {
            if (available == false) {
                throw new IOException("The stand-in is not available");
            }
            return new HttpURLConnection(url) {
                @Override
                public void connect() {
                }

                @Override
                public void disconnect() {
                }

                @Override
                public boolean usingProxy() {
                    return false;
                }

                @Override
                public int getResponseCode() {
                    return HTTP_OK;
                }
            };
        }

        @Override
        public String postData(
            HttpURLConnection connection,
            Map<String, String> headers,
            byte[] data) {
            return "{\"device\":{\"value\":\"1\"}}";
        }

        @Override
        public String getResponseString(HttpURLConnection connection) {
            return getResponseString(
                connection, Collections.<String, String>emptyMap());
        }

        @Override
        public String getResponseString(
            HttpURLConnection connection,
            Map<String, String> headers) {
            return connection.getURL().getPath().endsWith("evidencekeys") ?
                "[\"header.User-Agent\",\"query." + LISTED +
                "\",\"cookie." + LISTED_COOKIE + "\"]" :
                "{\"Products\":{\"device\":{\"DataTier\":\"tier\"," +
                "\"Properties\":[{\"Name\":\"value\",\"Type\":\"String\"," +
                "\"Category\":\"Device\"}]}}}";
        }
    }
}
