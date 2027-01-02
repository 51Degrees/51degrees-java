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
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static fiftyone.pipeline.web.Constants.HTTPCONTEXT_FLOWDATA;
import static org.junit.Assert.assertEquals;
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

    private FiftyOneInterceptor interceptor;

    private Tomcat tomcat;

    /** The methods that answer the requests of the tests. */
    @RestController
    public class Controller {

        private void find(HttpServletRequest request) {
            found.add(request.getAttribute(HTTPCONTEXT_FLOWDATA));
        }

        @GetMapping("/plain")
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

        /** Completes the request with no dispatch back to Spring. */
        @GetMapping("/complete")
        public DeferredResult<String> complete(HttpServletRequest request) {
            find(request);
            DeferredResult<String> result = new DeferredResult<>();
            request.setAttribute(COMPLETE, true);
            return result;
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
            FlowData flowData = mock(FlowData.class);
            CountDownLatch latch = new CountDownLatch(1);
            doAnswer(close -> {
                latch.countDown();
                return null;
            }).when(flowData).close();
            closed.put(flowData, latch);
            created.add(flowData);
            invocation.<HttpServletRequest>getArgument(0)
                .setAttribute(HTTPCONTEXT_FLOWDATA, flowData);
            return null;
        }).when(resultService).process(any(HttpServletRequest.class));
        interceptor = new FiftyOneInterceptor(
            config,
            resultService,
            new FlowDataProvider.Default(),
            mock(ClientsidePropertyService.class),
            mock(FiftyOneJSService.class),
            mock(UACHService.class));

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
        tomcat.start();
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
        HttpURLConnection connection = (HttpURLConnection) new URL(
            "http", InetAddress.getLoopbackAddress().getHostAddress(),
            tomcat.getConnector().getLocalPort(), path).openConnection();
        connection.setReadTimeout(HANG_TIMEOUT_MS);
        assertEquals(200, connection.getResponseCode());

        for (FlowData flowData : created) {
            assertTrue("The FlowData must be closed.",
                closed.get(flowData).await(
                    HANG_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        }
        // The server waits for the request to end, so nothing closes later.
        tomcat.stop();
        assertEquals(1, created.size());
        verify(created.get(0), times(1)).close();
        assertEquals(1, found.size());
        assertSame(created.get(0), found.get(0));
        assertEquals(answers, answered.size());
        for (int i = 0; i < answers; i++) {
            assertSame(created.get(0), answered.get(i));
            assertTrue("The FlowData must be open.", open.get(i));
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
}
