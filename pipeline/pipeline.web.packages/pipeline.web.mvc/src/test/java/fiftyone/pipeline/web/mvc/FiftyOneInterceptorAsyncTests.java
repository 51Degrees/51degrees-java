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

package fiftyone.pipeline.web.mvc;

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.web.mvc.components.FiftyOneInterceptor;
import fiftyone.pipeline.web.mvc.components.FlowDataProvider;
import fiftyone.pipeline.web.mvc.configuration.FiftyOneInterceptorConfig;
import fiftyone.pipeline.web.mvc.services.ClientsidePropertyService;
import fiftyone.pipeline.web.mvc.services.FiftyOneJSService;
import fiftyone.pipeline.web.mvc.services.PipelineResultService;
import fiftyone.pipeline.web.mvc.services.UACHService;
import org.apache.catalina.Context;
import org.apache.catalina.Wrapper;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncTask;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static fiftyone.pipeline.web.Constants.HTTPCONTEXT_FLOWDATA;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A request is processed once, and its FlowData closed once, whether or not
 * Spring handles it asynchronously. The requests go to a real server.
 */
public class FiftyOneInterceptorAsyncTests {

    /** Only reached when something is wrong, so that the test ends. */
    private static final int HANG_TIMEOUT_MS = 60000;

    /** How long Spring waits for the result that isn't given. */
    private static final long RESULT_TIMEOUT_MS = 100;

    /** The attribute that marks a request to complete. */
    private static final String COMPLETE = "complete";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    /** Each FlowData the Pipeline made, and the latch its close releases. */
    private final Map<FlowData, CountDownLatch> closed =
        new ConcurrentHashMap<>();

    private final List<FlowData> created = new CopyOnWriteArrayList<>();

    /** The FlowData each pass of a controller method found. */
    private final List<Object> found = new CopyOnWriteArrayList<>();

    /** The FlowData each answered request had, and whether it was open. */
    private final List<Object> answered = new CopyOnWriteArrayList<>();

    private final List<Boolean> open = new CopyOnWriteArrayList<>();

    /** The FlowData of each handler that passed its request on. */
    private final List<Object> returned = new CopyOnWriteArrayList<>();

    /** What the request has once Spring has handled it. */
    private volatile Object left;

    private FiftyOneInterceptor interceptor;

    private Tomcat tomcat;

    /** The methods that answer the requests of the tests. */
    @RestController
    public class Controller {

        private void find(HttpServletRequest request) {
            found.add(request.getAttribute(HTTPCONTEXT_FLOWDATA));
        }

        @GetMapping({"/plain", "/twice"})
        public String plain(HttpServletRequest request) {
            find(request);
            return "answer";
        }

        @GetMapping("/callable")
        public Callable<String> callable(HttpServletRequest request) {
            find(request);
            return () -> "answer";
        }

        @GetMapping("/deferred")
        public DeferredResult<String> deferred(HttpServletRequest request) {
            find(request);
            DeferredResult<String> result = new DeferredResult<>();
            new Thread(() -> result.setResult("answer")).start();
            return result;
        }

        @GetMapping("/timeout")
        public DeferredResult<String> timeout(HttpServletRequest request) {
            find(request);
            return new DeferredResult<>(RESULT_TIMEOUT_MS, "answer");
        }

        /** Passes the request on, and then finds its own FlowData again. */
        @GetMapping("/outer")
        public void outer(
            HttpServletRequest request,
            HttpServletResponse response) throws Exception {
            Object own = request.getAttribute(HTTPCONTEXT_FLOWDATA);
            RequestDispatcher inner =
                request.getRequestDispatcher(request.getParameter("to"));
            if (request.getParameter("include") == null) {
                inner.forward(request, response);
            } else {
                inner.include(request, response);
            }
            if (request.isAsyncStarted() == false) {
                assertSame(own, request.getAttribute(HTTPCONTEXT_FLOWDATA));
                assertEquals(1, closed.get(own).getCount());
                returned.add(own);
            }
        }

        /** Gives a task to an executor that takes none. */
        @GetMapping("/refused")
        public WebAsyncTask<String> refused(HttpServletRequest request) {
            find(request);
            return new WebAsyncTask<>(
                null,
                new AsyncTaskExecutor() {
                    @Override
                    public void execute(Runnable task) {
                        throw new TaskRejectedException("full");
                    }

                    @Override
                    public void execute(Runnable task, long startTimeout) {
                        execute(task);
                    }

                    @Override
                    public Future<?> submit(Runnable task) {
                        throw new TaskRejectedException("full");
                    }

                    @Override
                    public <T> Future<T> submit(Callable<T> task) {
                        throw new TaskRejectedException("full");
                    }
                },
                () -> "answer");
        }

        /** Completes the request with no dispatch back to Spring. */
        @GetMapping("/complete")
        public DeferredResult<String> complete(HttpServletRequest request) {
            find(request);
            DeferredResult<String> result = new DeferredResult<>();
            request.setAttribute(COMPLETE, true);
            return result;
        }
    }

    /**
     * Gives a request with the filter parameter a FlowData of its own, and
     * closes the one the request has afterwards.
     */
    private class OutsideFilter implements Filter {

        @Override
        public void init(FilterConfig filterConfig) {
        }

        @Override
        public void destroy() {
        }

        @Override
        public void doFilter(
            ServletRequest request,
            ServletResponse response,
            FilterChain chain) throws IOException, ServletException {
            if (request.getParameter("filter") == null) {
                chain.doFilter(request, response);
                left = request.getAttribute(HTTPCONTEXT_FLOWDATA);
                return;
            }
            request.setAttribute(HTTPCONTEXT_FLOWDATA, newFlowData());
            chain.doFilter(request, response);
            ((FlowData) request.getAttribute(HTTPCONTEXT_FLOWDATA)).close();
        }
    }

    /** Spring's configuration. */
    @Configuration
    @EnableWebMvc
    public static class Config implements WebMvcConfigurer {

        @Autowired
        private FiftyOneInterceptor interceptor;

        @Autowired
        private AnsweringInterceptor answering;

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(interceptor);
            registry.addInterceptor(interceptor).addPathPatterns("/twice");
            registry.addInterceptor(new CompletingInterceptor());
            registry.addInterceptor(answering);
        }
    }

    /** Keeps the FlowData a request has once its answer is written. */
    private class AnsweringInterceptor implements AsyncHandlerInterceptor {
        @Override
        public void postHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            ModelAndView modelAndView) {
            Object flowData = request.getAttribute(HTTPCONTEXT_FLOWDATA);
            if (request.getParameter("again") != null) {
                request.startAsync().complete();
            }
            if (flowData == null) {
                return;
            }
            answered.add(flowData);
            open.add(closed.get(flowData).getCount() == 1);
        }
    }

    /** Completes a request marked for it, once it is asynchronous. */
    private static class CompletingInterceptor
        implements AsyncHandlerInterceptor {
        @Override
        public void afterConcurrentHandlingStarted(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) {
            if (request.getAttribute(COMPLETE) != null) {
                request.getAsyncContext().complete();
            }
        }
    }

    @Before
    public void init() throws Exception {
        FiftyOneInterceptorConfig config =
            mock(FiftyOneInterceptorConfig.class);
        when(config.getDataFilePath())
            .thenReturn("src/test/resources/Test.xml");
        PipelineResultService resultService =
            mock(PipelineResultService.class);
        doAnswer(invocation -> {
            invocation.<HttpServletRequest>getArgument(0)
                .setAttribute(HTTPCONTEXT_FLOWDATA, newFlowData());
            return null;
        }).when(resultService).process(any(HttpServletRequest.class));
        UACHService uachService = mock(UACHService.class);
        doAnswer(invocation -> {
            if (invocation.<HttpServletRequest>getArgument(0)
                .getParameter("fail") != null) {
                throw new IllegalStateException("a test");
            }
            return null;
        }).when(uachService).setResponseHeaders(
            any(HttpServletRequest.class), any(HttpServletResponse.class));
        interceptor = new FiftyOneInterceptor(
            config,
            resultService,
            new FlowDataProvider.Default(),
            mock(ClientsidePropertyService.class),
            mock(FiftyOneJSService.class),
            uachService);

        AnnotationConfigWebApplicationContext spring =
            new AnnotationConfigWebApplicationContext();
        spring.register(Config.class);
        spring.addBeanFactoryPostProcessor(factory -> {
            factory.registerSingleton("interceptor", interceptor);
            factory.registerSingleton("answering", new AnsweringInterceptor());
            factory.registerSingleton("controller", new Controller());
        });

        String base = folder.newFolder().getPath();
        tomcat = new Tomcat();
        tomcat.setBaseDir(base);
        tomcat.setPort(0);
        tomcat.getConnector().setProperty(
            "address", InetAddress.getLoopbackAddress().getHostAddress());
        Context context = tomcat.addContext("", base);
        Wrapper servlet = Tomcat.addServlet(
            context, "spring", new DispatcherServlet(spring));
        servlet.setAsyncSupported(true);
        context.addServletMappingDecoded("/", "spring");
        FilterDef filter = new FilterDef();
        filter.setFilterName("outside");
        filter.setFilter(new OutsideFilter());
        filter.setAsyncSupported("true");
        context.addFilterDef(filter);
        FilterMap map = new FilterMap();
        map.setFilterName("outside");
        map.addURLPattern("/*");
        context.addFilterMap(map);
        tomcat.start();
    }

    private FlowData newFlowData() {
        FlowData flowData = mock(FlowData.class);
        CountDownLatch latch = new CountDownLatch(1);
        doAnswer(close -> {
            latch.countDown();
            return null;
        }).when(flowData).close();
        closed.put(flowData, latch);
        created.add(flowData);
        return flowData;
    }

    @After
    public void cleanUp() throws Exception {
        tomcat.stop();
        tomcat.destroy();
        interceptor.pipeline.close();
    }

    /**
     * Ask for the path, and check that one FlowData was made, that it was
     * there for the controller and, open, for the answer, and that it was
     * closed once.
     */
    private void assertProcessedAndClosedOnce(String path) throws Exception {
        assertProcessedAndClosedOnce(path, 1);
    }

    private void assertProcessedAndClosedOnce(String path, int answers)
        throws Exception {
        assertEachClosedOnce(path, 1);
        assertEquals(1, found.size());
        assertSame(created.get(0), found.get(0));
        assertAnswered(answers, created.get(0));
    }

    /** Each answer was written with this FlowData, and it was open. */
    private void assertAnswered(int answers, FlowData flowData) {
        assertEquals(answers, answered.size());
        for (int i = 0; i < answers; i++) {
            assertSame(flowData, answered.get(i));
            assertTrue("The FlowData must be open.", open.get(i));
        }
    }

    /** Ask for the path, and check how many FlowData there were. */
    private void assertEachClosedOnce(String path, int count)
        throws Exception {
        assertEachClosedOnce(path, count, 200);
    }

    private void assertEachClosedOnce(String path, int count, int status)
        throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(
            "http", InetAddress.getLoopbackAddress().getHostAddress(),
            tomcat.getConnector().getLocalPort(), path).openConnection();
        connection.setReadTimeout(HANG_TIMEOUT_MS);
        assertEquals(status, connection.getResponseCode());

        for (FlowData flowData : created) {
            assertTrue("The FlowData must be closed.",
                closed.get(flowData).await(
                    HANG_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        }
        // The server waits for the request to end, so nothing closes later.
        tomcat.stop();
        assertEquals(count, created.size());
        for (FlowData flowData : created) {
            verify(flowData, times(1)).close();
        }
    }

    @Test
    public void Plain_ProcessedAndClosedOnce() throws Exception {
        assertProcessedAndClosedOnce("/plain");
    }

    @Test
    public void Callable_ProcessedAndClosedOnce() throws Exception {
        assertProcessedAndClosedOnce("/callable");
    }

    @Test
    public void DeferredResult_ProcessedAndClosedOnce() throws Exception {
        assertProcessedAndClosedOnce("/deferred");
    }

    @Test
    public void DeferredResultTimesOut_ProcessedAndClosedOnce()
        throws Exception {
        assertProcessedAndClosedOnce("/timeout");
    }

    @Test
    public void CompletedWithoutDispatch_ProcessedAndClosedOnce()
        throws Exception {
        assertProcessedAndClosedOnce("/complete", 0);
    }

    @Test
    public void AsynchronousTwice_ProcessedAndClosedOnce() throws Exception {
        assertProcessedAndClosedOnce("/callable?again=1");
    }

    @Test
    public void CallableRefused_ClosedOnce() throws Exception {
        assertEachClosedOnce("/refused", 1, 500);
    }

    @Test
    public void TwoInterceptors_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/twice", 2);
        assertAnswered(1, created.get(1));
    }

    @Test
    public void ExceptionSuppressed_NoFlowDataInTheRequest()
        throws Exception {
        interceptor.pipeline.close();
        interceptor.pipeline = mock(Pipeline.class);
        when(interceptor.pipeline.isSuppressProcessExceptions())
            .thenReturn(true);
        left = created;
        assertEachClosedOnce("/plain?fail=1", 1);
        assertNull(found.get(0));
        assertNull(left);
    }

    @Test
    public void Forward_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/outer?to=/plain", 2);
        assertSame(created.get(0), returned.get(0));
        assertSame(created.get(1), found.get(0));
        assertEquals(Arrays.asList(true, true), open);
    }

    @Test
    public void Include_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/outer?include=1&to=/plain", 2);
        assertSame(created.get(0), returned.get(0));
        assertSame(created.get(1), found.get(0));
        assertEquals(Arrays.asList(true, true), open);
    }

    @Test
    public void ForwardToCallable_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/outer?to=/callable", 2);
        assertSame(created.get(1), found.get(0));
        assertAnswered(1, created.get(1));
    }

    @Test
    public void ForwardToCompleted_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/outer?to=/complete", 2);
    }

    @Test
    public void FilterOutside_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/plain?filter=1", 2);
        assertAnswered(1, created.get(1));
    }

    @Test
    public void FilterOutsideCallable_EachClosedOnce() throws Exception {
        assertEachClosedOnce("/callable?filter=1", 2);
        assertAnswered(1, created.get(1));
    }
}
