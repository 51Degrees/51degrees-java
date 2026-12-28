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

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.web.services.FiftyOneJSServiceCore;
import fiftyone.pipeline.web.services.FlowDataProviderCore;
import fiftyone.pipeline.web.services.PipelineResultServiceCore;
import fiftyone.pipeline.web.services.UACHServiceCore;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;

import javax.servlet.AsyncContext;
import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A request that goes on asynchronously after the filter chain returns keeps
 * its FlowData open until the asynchronous processing completes, and any
 * other request has its FlowData closed when the chain returns.
 */
public class PipelineFilterAsyncTests {

    private PipelineFilter filter;
    private HttpServletRequest request;
    private HttpServletResponse response;
    private FilterChain chain;
    private FlowData flowData;
    private AsyncContext asyncContext;
    private PipelineResultServiceCore resultService;

    @Before
    public void init() throws Exception {
        FilterConfig config = mock(FilterConfig.class);
        when(config.getInitParameter(anyString())).thenAnswer(
            (Answer<String>) invocation ->
                "config-file".equals(invocation.getArgument(0)) ?
                    "filename" : null);
        ServletContext context = mock(ServletContext.class);
        File file = new File(getClass().getClassLoader()
            .getResource("config.xml").getFile());
        when(context.getRealPath(anyString()))
            .thenReturn(file.getAbsolutePath());
        when(config.getServletContext()).thenReturn(context);

        request = mock(HttpServletRequest.class);
        response = mock(HttpServletResponse.class);
        chain = mock(FilterChain.class);
        flowData = mock(FlowData.class);
        asyncContext = mock(AsyncContext.class);
        when(request.getAsyncContext()).thenReturn(asyncContext);

        filter = new PipelineFilter();
        filter.init(config);
        resultService = mock(PipelineResultServiceCore.class);
        set("resultService", resultService);
        set("uachServiceCore", mock(UACHServiceCore.class));
        set("jsService", mock(FiftyOneJSServiceCore.class));
        FlowDataProviderCore provider = mock(FlowDataProviderCore.class);
        when(provider.getFlowData(any(HttpServletRequest.class)))
            .thenReturn(flowData);
        set("flowDataProviderCore", provider);
    }

    @After
    public void cleanUp() {
        if (filter != null) {
            filter.destroy();
        }
    }

    private void set(String name, Object value) throws Exception {
        Field field = PipelineFilter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(filter, value);
    }

    /** The listener the filter added to the request's AsyncContext. */
    private AsyncListener addedListener() {
        ArgumentCaptor<AsyncListener> listener =
            ArgumentCaptor.forClass(AsyncListener.class);
        verify(asyncContext, times(1)).addListener(listener.capture());
        return listener.getValue();
    }

    private AsyncEvent event() {
        return new AsyncEvent(asyncContext, request, response);
    }

    @Test
    public void notAsync_FlowDataClosedWhenTheChainReturns()
        throws Exception {
        filter.doFilter(request, response, chain);

        verify(flowData, times(1)).close();
        verify(asyncContext, never()).addListener(any(AsyncListener.class));
    }

    @Test
    public void async_FlowDataClosedOnlyWhenTheRequestCompletes()
        throws Exception {
        when(request.isAsyncStarted()).thenReturn(true);

        filter.doFilter(request, response, chain);

        verify(flowData, never()).close();
        AsyncListener listener = addedListener();
        listener.onTimeout(event());
        listener.onError(event());
        verify(flowData, never()).close();
        listener.onComplete(event());
        verify(flowData, times(1)).close();
    }

    @Test
    public void async_NewCycle_ListenerAddedAgain() throws Exception {
        when(request.isAsyncStarted()).thenReturn(true);

        filter.doFilter(request, response, chain);

        AsyncListener listener = addedListener();
        listener.onStartAsync(event());
        verify(asyncContext, times(2)).addListener(listener);
        verify(flowData, never()).close();
    }

    /**
     * AsyncContext.dispatch() runs the filter again for the same request.
     * That pass keeps the FlowData of the first, which is processed once
     * and closed once, when the request completes.
     */
    @Test
    public void async_DispatchedAgain_FirstFlowDataKeptAndClosedOnComplete()
        throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        doAnswer(invocation -> attributes.put(
            invocation.getArgument(0), invocation.getArgument(1)))
            .when(request).setAttribute(anyString(), any());
        doAnswer(invocation -> attributes.remove(invocation.getArgument(0)))
            .when(request).removeAttribute(anyString());
        when(request.getAttribute(anyString())).thenAnswer(
            invocation -> attributes.get(invocation.getArgument(0)));
        when(request.isAsyncStarted()).thenReturn(true);

        filter.doFilter(request, response, chain);
        AsyncListener listener = addedListener();

        // The dispatched pass does not go on asynchronously.
        when(request.isAsyncStarted()).thenReturn(false);
        filter.doFilter(request, response, chain);

        verify(resultService, times(1)).process(request);
        verify(chain, times(2)).doFilter(request, response);
        verify(flowData, never()).close();
        listener.onComplete(event());
        verify(flowData, times(1)).close();
    }

    /**
     * When the listener cannot be added, for example because the request
     * already completed on another thread, the FlowData is closed now and
     * the request is not left marked, so a later dispatch processes it
     * afresh rather than reading the closed FlowData.
     */
    @Test
    public void async_ListenerRefused_FlowDataClosedAndMarkRemoved()
        throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        doAnswer(invocation -> attributes.put(
            invocation.getArgument(0), invocation.getArgument(1)))
            .when(request).setAttribute(anyString(), any());
        doAnswer(invocation -> attributes.remove(invocation.getArgument(0)))
            .when(request).removeAttribute(anyString());
        when(request.getAttribute(anyString())).thenAnswer(
            invocation -> attributes.get(invocation.getArgument(0)));
        when(request.isAsyncStarted()).thenReturn(true);
        IllegalStateException refused =
            new IllegalStateException("already complete");
        doThrow(refused).when(asyncContext)
            .addListener(any(AsyncListener.class));

        try {
            filter.doFilter(request, response, chain);
            fail("The failure was not thrown.");
        } catch (IllegalStateException e) {
            assertSame(refused, e);
        }

        verify(flowData, times(1)).close();
        assertNull(attributes.get(
            PipelineFilter.ATTRIBUTE_CLOSE_WHEN_COMPLETE));
    }

    @Test
    public void async_ChainFails_FlowDataClosedNow() throws Exception {
        when(request.isAsyncStarted()).thenReturn(true);
        ServletException failure = new ServletException("chain failed");
        doThrow(failure).when(chain).doFilter(
            any(ServletRequest.class), any(ServletResponse.class));

        try {
            filter.doFilter(request, response, chain);
            fail("The failure was not thrown.");
        } catch (ServletException e) {
            assertSame(failure, e);
        }

        verify(flowData, times(1)).close();
        verify(asyncContext, never()).addListener(any(AsyncListener.class));
    }
}
