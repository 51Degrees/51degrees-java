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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.caching.FlowCache;
import org.json.JSONArray;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * A response that holds a value created for the one request that asked for
 * it, such as a 51Did, is neither stored in nor served from the cache.
 * See the Values created for one request section of
 * <a href="https://github.com/51Degrees/specifications/blob/706de1f0cb3edd560eb7fd7ef3bb19b93a4883dc/pipeline-specification/features/caching.md#L144">caching.md</a>:
 * "A cache MUST NOT store a result that holds such a value, and MUST NOT
 * serve one that it finds."
 */
public class CloudRequestEngineFodIdCacheTests
    extends CloudRequestEngineTestsBase {

    public CloudRequestEngineFodIdCacheTests() throws MalformedURLException {
        super();
    }

    /**
     * Process the same Evidence twice with an engine that has a cache, the
     * service answering each request with the next response in the list.
     * @param responses the responses, one a request
     * @return the JSON each request's Flow Data holds, in order
     */
    private List<String> processTwice(String... responses) throws Exception {
        return processTwiceWith(null, null, responses);
    }

    /**
     * Process the same Evidence twice with an engine that has a cache, as
     * {@link #processTwice(String...)} does, adding one more Evidence value
     * to each request.
     * @param key the key of the Evidence to add, or null for none
     * @param value the value of the Evidence to add
     * @param responses the responses, one a request
     * @return the JSON each request's Flow Data holds, in order
     */
    private List<String> processTwiceWith(
        String key,
        String value,
        String... responses) throws Exception {
        return processEachWith(key, Arrays.asList(value, value), responses);
    }

    /**
     * Process two requests with an engine that has a cache, as
     * {@link #processTwice(String...)} does, adding the Evidence value at
     * the same position in the list to each request.
     * @param key the key of the Evidence to add, or null for none
     * @param values the value of the Evidence for each request
     * @param responses the responses, one a request
     * @return the JSON each request's Flow Data holds, in order
     */
    private List<String> processEachWith(
        String key,
        List<String> values,
        String... responses) throws Exception {
        evidenceKeysResponse = new JSONArray(Arrays.asList(
            "query.User-Agent", "query.ja4", "header.ja4", "server.ja4",
            "query.h2", "header.h2", "server.h2")).toString();
        configureMockedClient();
        final List<String> remaining = new ArrayList<>(Arrays.asList(responses));
        doAnswer(invocation -> {
            java.net.HttpURLConnection connection = invocation.getArgument(0);
            String path = connection.getURL().getPath();
            if (path.endsWith("properties")) {
                return accessiblePropertiesResponse;
            }
            if (path.endsWith("evidencekeys")) {
                return evidenceKeysResponse;
            }
            return remaining.remove(0);
        }).when(httpClient).postData(any(), anyMap(), (byte[]) any());

        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .setCacheSize(10)
                .build();
        List<String> answers = new ArrayList<>();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build()) {
            for (int i = 0; i < 2; i++) {
                try (FlowData data = pipeline.createFlowData()) {
                    data.addEvidence("query.User-Agent", "iPhone");
                    if (key != null) {
                        data.addEvidence(key, values.get(i));
                    }
                    data.process();
                    answers.add(data.get(CloudRequestData.class)
                        .getJsonResponse());
                }
            }
        }
        return answers;
    }

    /**
     * A response whose JSON has a top-level member named fodid, in any case,
     * is not stored, so the second identical request goes to the cloud
     * service and gets its own 51Did.
     */
    @ParameterizedTest
    @ValueSource(strings = { "fodid", "FodId", "FODID" })
    public void process_FodIdResponseIsNotStored(String name) throws Exception {
        String first = "{'device':{'value':'1'},'" + name + "':'first'}";
        String second = "{'device':{'value':'1'},'" + name + "':'second'}";

        List<String> answers = processTwice(first, second);

        assertEquals(Arrays.asList(first, second), answers,
            "A response with a 51Did was served from the cache.");
        verify(httpClient, times(2)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false),
            any(),
            any());
    }

    /**
     * A response holding a value under a Property of the browserderived
     * element, or a sealed Human Confidence result, is made for one visitor,
     * as a 51Did is, so it is not stored either. The specification names no
     * Property of browserderived: a made-up name stands for any browser
     * test. Here neither the response's javascriptProperties list nor the
     * accessible Properties name the browserderived Property, so any
     * non-empty one counts, in either letter case of the element. A sealed
     * result is HumanConfidence text other than High, Medium or Low,
     * whatever HumanConfidenceSource says, because a sealed result can be
     * Passive or Active. Unknown is not a HumanConfidence value, so it
     * counts as sealed.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "'browserderived':{'SomeCheckJavaScript':'run %s'}",
        "'BrowserDerived':{'AnotherCheckJavaScript':'run %s'}",
        "'derived':{'humanconfidence':'sealed %s','humanconfidencesource':'Passive'}",
        "'derived':{'humanconfidence':'sealed %s','humanconfidencesource':'Active'}",
        "'Derived':{'HumanConfidence':'sealed %s'}",
        "'derived':{'humanconfidence':'Unknown','humanconfidencesource':'Passive'},'marker':'%s'",
        "'derived':{'humanconfidence':'UNKNOWN'},'marker':'%s'",
        "'derived':{'humanconfidence':' High '},'marker':'%s'",
        "'location':{'humanconfidence':'sealed %s'}",
    })
    public void process_ResponseMadeForOneVisitorIsNotStored(String part)
        throws Exception {
        String first = "{'device':{'value':'1'}," +
            String.format(part, "first") + "}";
        String second = "{'device':{'value':'1'}," +
            String.format(part, "second") + "}";

        List<String> answers = processTwice(first, second);

        assertEquals(Arrays.asList(first, second), answers,
            "A response made for one visitor was served from the cache.");
    }

    /**
     * A response that carries nothing made for one visitor is cached. That
     * covers an unsealed HumanConfidence value, being High, Medium or Low,
     * whether HumanConfidenceSource is Active or Passive, a null or blank
     * HumanConfidence, and a browserderived Property with no value.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "'browserderived':{'SomeCheckJavaScript':null}",
        "'browserderived':{'SomeCheckJavaScript':''}",
        "'derived':{'humanconfidence':'High','humanconfidencesource':'Active'}",
        "'derived':{'humanconfidence':'low','humanconfidencesource':'Passive'}",
        "'derived':{'humanconfidence':'Medium'}",
        "'derived':{'humanconfidence':null,'humanconfidencesource':null}",
        "'derived':{'humanconfidence':'','humanconfidencesource':'Active'}",
        "'derived':{'humanconfidence':'   '}",
    })
    public void process_ResponseForAnyVisitorIsCached(String part)
        throws Exception {
        String first = "{'device':{'value':'1'}," + part + "}";

        List<String> answers = processTwice(first);

        assertEquals(Arrays.asList(first, first), answers);
    }

    /**
     * A browserderived Property the response's javascriptProperties list
     * names, as browserderived.&lt;name&gt; in any letter case, holds a
     * JavaScript value, so the response is made for one visitor and is not
     * stored. The made-up name is not written into the package. This covers
     * the list route and its letter-case route.
     * @param entry the javascriptProperties entry, in two letter cases
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "browserderived.SomeCheckJavaScript",
        "BROWSERDERIVED.somecheckjavascript",
    })
    public void process_ListedJavaScriptPropertyIsNotStored(String entry)
        throws Exception {
        String first = "{'device':{'value':'1'},"
            + "'browserderived':{'SomeCheckJavaScript':'run first'},"
            + "'javascriptProperties':['" + entry + "']}";
        String second = "{'device':{'value':'1'},"
            + "'browserderived':{'SomeCheckJavaScript':'run second'},"
            + "'javascriptProperties':['" + entry + "']}";

        List<String> answers = processTwice(first, second);

        assertEquals(Arrays.asList(first, second), answers,
            "A listed JavaScript Property was served from the cache.");
    }

    /**
     * A browserderived Property the accessible Properties give the
     * JavaScript type, its name matched in any letter case and the list not
     * naming it, holds a JavaScript value, so the response is made for one
     * visitor and is not stored.
     */
    @Test
    public void process_AccessibleJavaScriptPropertyIsNotStored()
        throws Exception {
        accessiblePropertiesResponse = "{'Products': {"
            + "'browserderived': {'DataTier': 'tier','Properties': ["
            + "{'Name': 'SomeCheckJavaScript','Type': 'JavaScript',"
            + "'Category': 'Browser'}]},"
            + "'device': {'DataTier': 'tier','Properties': ["
            + "{'Name': 'value','Type': 'String','Category': 'Device'}]}}}";
        String first = "{'device':{'value':'1'},"
            + "'browserderived':{'somecheckjavascript':'run first'}}";
        String second = "{'device':{'value':'1'},"
            + "'browserderived':{'somecheckjavascript':'run second'}}";

        List<String> answers = processTwice(first, second);

        assertEquals(Arrays.asList(first, second), answers,
            "An accessible JavaScript Property was served from the cache.");
    }

    /**
     * A browserderived Property the accessible Properties give another type,
     * and which the list does not name, is not JavaScript, so a response
     * that holds only it is cached.
     */
    @Test
    public void process_NonJavaScriptBrowserDerivedPropertyIsCached()
        throws Exception {
        accessiblePropertiesResponse = "{'Products': {"
            + "'browserderived': {'DataTier': 'tier','Properties': ["
            + "{'Name': 'SomeLabel','Type': 'String',"
            + "'Category': 'Browser'}]},"
            + "'device': {'DataTier': 'tier','Properties': ["
            + "{'Name': 'value','Type': 'String','Category': 'Device'}]}}}";
        String first = "{'device':{'value':'1'},"
            + "'browserderived':{'SomeLabel':'a label'}}";

        List<String> answers = processTwice(first);

        assertEquals(Arrays.asList(first, first), answers,
            "A non-JavaScript browserderived Property stopped caching.");
    }

    /**
     * Only Properties of the browserderived element count. The same name
     * under another element, even listed in javascriptProperties under that
     * element, does not stop caching.
     */
    @Test
    public void process_JavaScriptNameUnderAnotherElementIsCached()
        throws Exception {
        String first = "{'device':{'value':'1',"
            + "'SomeCheckJavaScript':'run first'},"
            + "'javascriptProperties':['device.SomeCheckJavaScript']}";

        List<String> answers = processTwice(first);

        assertEquals(Arrays.asList(first, first), answers,
            "A JavaScript Property under another element stopped caching.");
    }

    /**
     * A request carrying a session id, a sequence, a JA4 or HTTP/2 settings
     * is made for one visitor, under any prefix and whether or not the
     * cloud lists the key, so it is neither served from the cache nor
     * stored, and two such requests each go to the cloud service.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "query.session-id", "query.sequence", "query.ja4", "header.ja4",
        "server.ja4", "query.h2", "SERVER.H2",
    })
    public void process_RequestMadeForOneVisitorIsNotCached(String key)
        throws Exception {
        String response = "{'device':{'value':'1'}}";

        List<String> answers = processTwiceWith(key, "1", response, response);

        assertEquals(Arrays.asList(response, response), answers);
        verify(httpClient, times(2)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false &&
                c.getURL().getPath().endsWith("evidencekeys") == false),
            any(),
            any());
    }

    /**
     * Every query and cookie value whose name starts 51D_, in any case and
     * the name 51D_ alone included, is part of the cache key, so two
     * requests that differ only in such a value each get their own
     * response.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "cookie.51D_k7Qz2", "query.51D_k7Qz2",
        "query.51D_", "cookie.51d_", "COOKIE.51d_Anything",
    })
    public void process_RequestsDifferingIn51DValueAreNotShared(String key)
        throws Exception {
        String first = "{'device':{'value':'1'}}";
        String second = "{'device':{'value':'2'}}";

        List<String> answers = processEachWith(
            key, Arrays.asList("a", "b"), first, second);

        assertEquals(Arrays.asList(first, second), answers,
            "A request was given the response made for another 51D_ value.");
    }

    /**
     * A request with the same 51D_ value as one before it is served from
     * the cache.
     */
    @Test
    public void process_RequestWithSame51DValueIsCached() throws Exception {
        String first = "{'device':{'value':'1'}}";

        List<String> answers = processEachWith(
            "cookie.51D_k7Qz2", Arrays.asList("a", "a"), first);

        assertEquals(Arrays.asList(first, first), answers);
    }

    /**
     * Every other response is cached, including one whose fodid
     * member is not at the top level.
     */
    @Test
    public void process_ResponseWithoutTopLevelFodIdIsCached()
        throws Exception {
        String first = "{'device':{'value':'1','fodid':'nested'}}";

        List<String> answers = processTwice(first);

        assertEquals(Arrays.asList(first, first), answers);
        verify(httpClient, times(1)).postData(
            argThat(c -> c.getURL().getPath().endsWith("properties") == false),
            any(),
            any());
    }

    /**
     * A result with a 51Did that the cache already holds, such as one an
     * earlier version stored, is not served. The request goes to the cloud
     * service instead.
     */
    @Test
    public void process_FodIdResultFoundInTheCacheIsNotServed()
        throws Exception {
        evidenceKeysResponse =
            new JSONArray(Arrays.asList("query.User-Agent")).toString();
        configureMockedClient();
        CloudRequestEngine engine =
            new CloudRequestEngineBuilder(loggerFactory, httpClient)
                .setResourceKey("resourcekey")
                .build();
        FlowCache cache = mock(FlowCache.class);
        engine.setCache(cache);

        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
                .addFlowElement(engine).build();
             FlowData earlier = pipeline.createFlowData();
             FlowData data = pipeline.createFlowData()) {
            CloudRequestData cached = new CloudRequestData(
                loggerFactory.getLogger("test"), earlier, engine);
            cached.setJsonResponse(
                "{'device':{'value':'1'},'fodid':'stale'}");
            when(cache.get(any())).thenReturn(cached);
            data.addEvidence("query.User-Agent", "iPhone");
            data.process();
            assertEquals(jsonResponse,
                data.get(CloudRequestData.class).getJsonResponse(),
                "A result with a 51Did found in the cache was served.");
            verify(cache, never()).put(any(), same(cached));
        }
    }
}
