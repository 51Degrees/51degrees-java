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

package fiftyone.devicedetection.hash.engine.onpremise.flowelements;

import fiftyone.devicedetection.hash.engine.onpremise.TestsBase;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.MetaDataSwig;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.fiftyone.data.CloseableIterable;
import fiftyone.pipeline.engines.fiftyone.data.ComponentMetaData;
import fiftyone.pipeline.engines.fiftyone.data.FiftyOneAspectPropertyMetaData;
import fiftyone.pipeline.engines.fiftyone.data.ValueMetaData;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * A call that needs the native engine, made once the engine has been
 * closed, throws instead of reaching the native code, whose engine has been
 * freed.
 */
public class ClosedEngineTests extends TestsBase {

    private static final String PROPERTY_NAME = "IsMobile";

    private static final String MOBILE =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 7_1 like Mac OS X) " +
        "AppleWebKit/537.51.2 (KHTML, like Gecko) Version/7.0 " +
        "Mobile/11D167 Safari/9537.53";

    @Before
    public void init() throws Exception {
        testInitialize(Constants.PerformanceProfiles.HighPerformance);
    }

    @After
    public void cleanup() {
        testCleanup();
    }

    private static void assertRefused(String what, ThrowingRunnable call) {
        assertThrows(what, IllegalStateException.class, call);
    }

    /**
     * Every metadata method that reads the native engine throws once the
     * engine is closed.
     */
    @Test
    public void MetaData_AfterClose_Throws() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        engine.close();
        assertRefused("getMetaData", engine::getMetaData);
        assertRefused("getProperty", () -> engine.getProperty("IsMobile"));
        assertRefused("getProfiles", engine::getProfiles);
        assertRefused("getProfile", () -> engine.getProfile(1));
        assertRefused("getProfileIdsForPropertyValue",
            () -> engine.getProfileIdsForPropertyValue("IsMobile", "True"));
        assertRefused("getComponents", engine::getComponents);
        assertRefused("getValues", engine::getValues);
        assertRefused("getValue", () -> engine.getValue("IsMobile", "True"));
        assertRefused("getDataFilePublishedDate",
            () -> engine.getDataFilePublishedDate(null));
        assertRefused("getDataFileUpdateAvailableTime",
            () -> engine.getDataFileUpdateAvailableTime(null));
        assertRefused("getDataSourceTier", engine::getDataSourceTier);
    }

    /**
     * Processing throws once the engine is closed.
     */
    @Test
    public void Process_AfterClose_Throws() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        try (FlowData flowData = getWrapper().getPipeline().createFlowData()) {
            flowData.addEvidence("header.user-agent", MOBILE);
            engine.close();
            assertRefused("process", () -> engine.process(flowData));
        }
    }

    /**
     * Metadata a thread took before the engine closed, and kept, throws
     * when the thread uses it after the engine has closed, instead of
     * reaching the native metadata that closing freed. That covers the
     * native metadata object itself, every one of its methods, and the
     * property, component and value wrappers made from it.
     */
    @Test
    public void KeptMetaData_AfterClose_Throws() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        CountDownLatch taken = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        ExecutorService keeper = Executors.newSingleThreadExecutor();
        try {
            Future<?> use = keeper.submit(() -> {
                MetaDataSwig metaData = engine.getMetaData();
                FiftyOneAspectPropertyMetaData property =
                    engine.getProperty(PROPERTY_NAME);
                ComponentMetaData component = property.getComponent();
                ValueMetaData value;
                try (CloseableIterable<ValueMetaData> values =
                         property.getValues()) {
                    value = values.iterator().next();
                }
                taken.countDown();
                closed.await();
                assertEveryMethodRefused(metaData);
                assertRefused("property getComponent", property::getComponent);
                assertRefused("property getValues", property::getValues);
                assertRefused("property getValue",
                    () -> property.getValue("Unknown"));
                assertRefused("property getDefaultValue",
                    property::getDefaultValue);
                assertRefused("component getDefaultProfile",
                    component::getDefaultProfile);
                assertRefused("component getProperties",
                    component::getProperties);
                assertRefused("component getProperty",
                    () -> component.getProperty(PROPERTY_NAME));
                assertRefused("value getProperty", value::getProperty);
                return null;
            });
            assertTrue(taken.await(60, TimeUnit.SECONDS));
            engine.close();
            closed.countDown();
            getResult(use);
        } finally {
            keeper.shutdownNow();
        }
    }

    /**
     * Checks the engine's metadata overrides every public method the native
     * metadata proxy has, then calls each with null arguments and checks it
     * throws IllegalStateException. A method that reached the native code
     * would end the process instead.
     */
    private static void assertEveryMethodRefused(MetaDataSwig metaData)
        throws Exception {
        int checked = 0;
        for (Method method : MetaDataSwig.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers()) == false ||
                Modifier.isStatic(method.getModifiers()) ||
                method.getName().equals("delete")) {
                continue;
            }
            assertNotEquals(
                method.getName() + " is not overridden",
                MetaDataSwig.class,
                metaData.getClass().getMethod(
                    method.getName(),
                    method.getParameterTypes()).getDeclaringClass());
            Object[] arguments = new Object[method.getParameterCount()];
            InvocationTargetException thrown = assertThrows(
                method.getName(),
                InvocationTargetException.class,
                () -> method.invoke(metaData, arguments));
            assertTrue(
                method.getName() + " threw " + thrown.getCause(),
                thrown.getCause() instanceof IllegalStateException);
            checked++;
        }
        assertEquals("metadata methods checked", 12, checked);
    }

    /**
     * Closing the engine while other threads are processing and reading
     * metadata waits for the calls that are running, and every later call
     * throws IllegalStateException. Each thread runs until it is refused,
     * so the test ends only once the close has reached every thread.
     */
    @Test
    public void Close_WhileCalling_Throws() throws Exception {
        DeviceDetectionHashEngine engine = getWrapper().getEngine();
        FiftyOneAspectPropertyMetaData property = engine.getProperty(PROPERTY_NAME);
        int threads = 8;
        CountDownLatch running = new CountDownLatch(threads);
        ExecutorService callers = Executors.newFixedThreadPool(threads);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                results.add(callers.submit(() -> {
                    int calls = 0;
                    try {
                        while (true) {
                            try (FlowData flowData =
                                     getWrapper().getPipeline().createFlowData()) {
                                flowData.addEvidence("header.user-agent", MOBILE);
                                engine.process(flowData);
                            }
                            engine.getMetaData().getProperties().delete();
                            property.getComponent();
                            if (++calls == 20) {
                                running.countDown();
                            }
                        }
                    } catch (IllegalStateException e) {
                        return calls;
                    }
                }));
            }
            assertTrue(running.await(60, TimeUnit.SECONDS));
            engine.close();
            for (Future<Integer> result : results) {
                assertTrue(getResult(result) >= 20);
            }
        } finally {
            callers.shutdownNow();
        }
    }

    private static <T> T getResult(Future<T> future) throws Exception {
        try {
            return future.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error) {
                throw (Error) e.getCause();
            }
            throw (Exception) e.getCause();
        }
    }
}
