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

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.Evidence;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An answer whose cloud request has already finished when it is offered to
 * the Cloud Request Engine's cache is stored only if its response may be
 * served, so a finished response made for one visitor, or a failed one, is
 * never stored.
 */
public class PageIterationAwareCacheTests {

    private final FlowCache inner = mock(FlowCache.class);

    private final PageIterationAwareCache cache = new PageIterationAwareCache(
        inner,
        CloudRequestEngineDefault::isServableResponse,
        name -> false);

    private final FlowData key = request();

    private static FlowData request() {
        Evidence evidence = mock(Evidence.class);
        when(evidence.asKeyMap()).thenReturn(
            Collections.<String, Object>singletonMap(
                "query.User-Agent", "iPhone"));
        FlowData data = mock(FlowData.class);
        when(data.getEvidence()).thenReturn(evidence);
        return data;
    }

    @SuppressWarnings("unchecked")
    private CloudRequestDataInternal finished(
        CompletableFuture<String> task) {
        CloudRequestDataInternal data = new CloudRequestDataInternal(
            mock(Logger.class), key, mock(AspectEngine.class));
        data.setJsonResponseTask(task);
        return data;
    }

    private static CompletableFuture<String> failed() {
        CompletableFuture<String> task = new CompletableFuture<>();
        task.completeExceptionally(new CompletionException(
            new IOException("The cloud service did not answer.")));
        return task;
    }

    @Test
    public void put_FinishedResponseWithA51Did_NotStored() {
        cache.put(key, finished(CompletableFuture.completedFuture(
            "{'device':{'value':'1'},'fodid':'one'}")));
        verify(inner, never()).put(any(), any());
    }

    @Test
    public void put_FinishedFailedResponse_NotStored() {
        cache.put(key, finished(failed()));
        verify(inner, never()).put(any(), any());
    }

    @Test
    public void put_FinishedResponseThatMayBeServed_Stored() {
        ElementData answer = finished(CompletableFuture.completedFuture(
            "{'device':{'value':'1'}}"));
        cache.put(key, answer);
        verify(inner, times(1)).put(key, answer);
    }
}
