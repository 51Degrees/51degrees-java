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

package fiftyone.pipeline.engines.flowelements;

import fiftyone.caching.LruPutCache;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.ElementDataSharer;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.core.typed.TypedKey;
import fiftyone.pipeline.core.typed.TypedKeyDefault;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.data.AspectData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.services.MissingPropertyServiceDefault;
import fiftyone.pipeline.engines.testhelpers.data.EmptyEngineData;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngine;
import fiftyone.pipeline.engines.testhelpers.flowelements.EmptyEngineBuilder;
import fiftyone.pipeline.exceptions.AggregateException;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A Pipeline refuses a results cache on an engine whose Element Data another
 * Flow Element writes, whether the cache is set before the Pipeline is built
 * or after, and whether the engine is alone or in a parallel group. An
 * engine also refuses to use a cache that went round those checks, being a
 * subclass that sets the cache field itself, overrides setCache, or
 * overrides addPipeline, and a cache where the writer names the engine's
 * key only after the Pipeline is built. A Pipeline where no other Flow
 * Element writes the engine's Element Data still builds with the cache and
 * uses it.
 * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/features/caching.md?plain=1#L132-L146">Caching</a>
 */
public class AspectEngineSharedCacheTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static final String DEVICE = "device";

    private static final int CACHE_SIZE = 10;

    /** Each kind of results cache an engine can be given. */
    private enum CacheKind {
        /** The default cache, which keeps entries in an LruPutCache. */
        DEFAULT,
        /** The default cache with the LruPutCache builder named. */
        LRU_PUT,
        /** A cache written for the test, as a user might write one. */
        USER
    }

    /** The places an engine can be put in a Pipeline. */
    private enum Placement {
        ALONE,
        PARALLEL
    }

    private static FlowCache cache(CacheKind kind) {
        switch (kind) {
            case DEFAULT:
                return new FlowCacheDefault(new CacheConfiguration(CACHE_SIZE));
            case LRU_PUT:
                return new FlowCacheDefault(new CacheConfiguration(
                    new LruPutCache.Builder(), CACHE_SIZE));
            default:
                return new UserCache();
        }
    }

    /** An engine a user writes under the device key. */
    private static class DeviceEngine extends EmptyEngine {
        private final TypedKey<EmptyEngineData> key =
            new TypedKeyDefault<>(DEVICE, EmptyEngineData.class);

        DeviceEngine() {
            super(LoggerFactory.getLogger(DeviceEngine.class), DeviceEngine::data);
        }

        private static EmptyEngineData data(
            FlowData flowData,
            FlowElement<EmptyEngineData, ?> element) {
            return new EmptyEngineData(
                LoggerFactory.getLogger(EmptyEngineData.class),
                flowData,
                (AspectEngine<? extends AspectData,
                    ? extends AspectPropertyMetaData>) element,
                MissingPropertyServiceDefault.getInstance());
        }

        @Override
        public String getElementDataKey() {
            return DEVICE;
        }

        @Override
        public TypedKey<EmptyEngineData> getTypedDataKey() {
            return key;
        }
    }

    /** A subclass that sets the cache field itself. */
    private static final class SetsTheField extends DeviceEngine {
        void useCache(FlowCache flowCache) {
            cache = flowCache;
            flowCache.setFlowElement(this);
        }
    }

    /** A subclass whose setCache does not call the base. */
    private static final class OwnSetCache extends DeviceEngine {
        @Override
        public void setCache(FlowCache flowCache) {
            cache = flowCache;
            flowCache.setFlowElement(this);
        }
    }

    /** A subclass whose addPipeline does not call the base. */
    private static final class OwnAddPipeline extends DeviceEngine {
        @Override
        public void addPipeline(Pipeline pipeline) {
        }
    }

    /** Builds a {@link DeviceEngine}, with a cache where one is set. */
    private static final class DeviceEngineBuilder extends EmptyEngineBuilder {
        DeviceEngineBuilder() {
            super(LOGGERS);
        }

        @Override
        protected EmptyEngine newEngine(List<String> properties) {
            return new DeviceEngine();
        }
    }

    /** A cache that keeps each result in a map. */
    private static final class UserCache implements FlowCache {
        private final Map<Object, ElementData> results = new HashMap<>();
        private FlowElement<?, ?> element;

        @Override
        public FlowElement<?, ?> getFlowElement() {
            return element;
        }

        @Override
        public void setFlowElement(FlowElement<?, ?> flowElement) {
            element = flowElement;
        }

        @Override
        public synchronized ElementData get(FlowData key) {
            return results.get(
                key.generateKey(element.getEvidenceKeyFilter()));
        }

        @Override
        public synchronized void put(FlowData key, ElementData value) {
            results.put(key.generateKey(element.getEvidenceKeyFilter()), value);
        }

        @Override
        public void close() throws IOException {
        }
    }

    /** The Element Data of a {@link Writer}. */
    private static final class WriterData extends ElementDataBase {
        WriterData(FlowData flowData) {
            super(LoggerFactory.getLogger(WriterData.class), flowData);
        }
    }

    /**
     * A Flow Element that writes into the Element Data under the given
     * keys, as an element that sets a Property in Device Detection's
     * results does.
     */
    private static final class Writer
        extends FlowElementBase<WriterData, ElementPropertyMetaData>
        implements ElementDataSharer {

        private volatile List<String> shared;

        Writer(String... shared) {
            super(LoggerFactory.getLogger(Writer.class),
                new ElementDataFactory<WriterData>() {
                    @Override
                    public WriterData create(
                        FlowData flowData,
                        FlowElement<WriterData, ?> element) {
                        return new WriterData(flowData);
                    }
                });
            this.shared = Arrays.asList(shared);
        }

        @Override
        public List<String> getSharedElementDataKeys() {
            return shared;
        }

        void share(String... keys) {
            shared = Arrays.asList(keys);
        }

        @Override
        public String getElementDataKey() {
            return "writer";
        }

        @Override
        protected Class<WriterData> getDataType() {
            return WriterData.class;
        }

        @Override
        public EvidenceKeyFilter getEvidenceKeyFilter() {
            return new EvidenceKeyFilterWhitelist(
                Collections.<String>emptyList());
        }

        @Override
        public List<ElementPropertyMetaData> getProperties() {
            return Collections.emptyList();
        }

        @Override
        protected void processInternal(FlowData data) {
        }

        @Override
        protected void managedResourcesCleanup() {
        }

        @Override
        protected void unmanagedResourcesCleanup() {
        }
    }

    /**
     * Build a Pipeline of the engine, alone or in a parallel group, then the
     * other Flow Element.
     * @return the Pipeline, or the exception that stopped the build
     */
    private static Object build(
        Placement placement,
        FlowElement<?, ?> engine,
        FlowElement<?, ?> other) throws Exception {
        PipelineBuilder builder = new PipelineBuilder(LOGGERS);
        if (placement == Placement.PARALLEL) {
            builder.addFlowElementsParallel(new FlowElement<?, ?>[] {
                engine, new EmptyEngineBuilder(LOGGERS).build()});
        } else {
            builder.addFlowElement(engine);
        }
        builder.addFlowElement(other);
        try {
            return builder.build();
        } catch (PipelineConfigurationException e) {
            return e;
        }
    }

    private static Pipeline built(Object result) {
        if (result instanceof Pipeline) {
            return (Pipeline) result;
        }
        throw new AssertionError("The Pipeline did not build",
            (Throwable) result);
    }

    private static void assertRefused(Object result, DeviceEngine engine)
        throws Exception {
        if (result instanceof Pipeline) {
            ((Pipeline) result).close();
            fail("The Pipeline built with a cache on the engine whose " +
                "Element Data another Flow Element writes");
        }
        String message = ((PipelineConfigurationException) result).getMessage();
        assertTrue(message, message.contains("'device'"));
    }

    private static void assertBuildRefused(
        Placement placement,
        DeviceEngine engine,
        Writer writer) throws Exception {
        assertRefused(build(placement, engine, writer), engine);
        assertEquals("The engine kept the Pipeline that did not build",
            0, engine.getPipelines().size());
        assertEquals("The writer kept the Pipeline that did not build",
            0, writer.getPipelines().size());
    }

    @Test
    public void cacheSetBeforeBuild_IsRefusedByBuild() throws Exception {
        for (CacheKind kind : CacheKind.values()) {
            for (Placement placement : Placement.values()) {
                DeviceEngine engine = new DeviceEngine();
                engine.setCache(cache(kind));
                assertBuildRefused(placement, engine, new Writer(DEVICE));
            }
        }
    }

    @Test
    public void cacheSetByEngineBuilder_IsRefusedByBuild() throws Exception {
        for (Placement placement : Placement.values()) {
            DeviceEngine engine = (DeviceEngine) new DeviceEngineBuilder()
                .setCache(new CacheConfiguration(CACHE_SIZE))
                .build();
            assertNotNull(engine.cache);
            assertBuildRefused(placement, engine, new Writer(DEVICE));
        }
    }

    @Test
    public void cacheSetAfterBuild_IsRefused() throws Exception {
        for (CacheKind kind : CacheKind.values()) {
            for (Placement placement : Placement.values()) {
                DeviceEngine engine = new DeviceEngine();
                Pipeline pipeline =
                    built(build(placement, engine, new Writer(DEVICE)));
                try {
                    engine.setCache(cache(kind));
                    fail("setCache took a cache on the engine whose " +
                        "Element Data the writer shares");
                } catch (PipelineConfigurationException e) {
                    assertTrue(e.getMessage(),
                        e.getMessage().contains("'device'"));
                } finally {
                    pipeline.close();
                }
                assertNull(engine.cache);
            }
        }
    }

    @Test
    public void keyInAnotherCase_IsRefusedByBuild() throws Exception {
        DeviceEngine engine = new DeviceEngine();
        engine.setCache(cache(CacheKind.DEFAULT));
        assertBuildRefused(Placement.ALONE, engine, new Writer("Device"));
    }

    @Test
    public void anotherElementWithTheKey_IsRefusedByBuild() throws Exception {
        DeviceEngine engine = new DeviceEngine();
        engine.setCache(cache(CacheKind.DEFAULT));
        assertRefused(build(Placement.ALONE, engine, new DeviceEngine()),
            engine);
    }

    @Test
    public void noWriter_BuildsWithTheCacheAndUsesIt() throws Exception {
        for (CacheKind kind : CacheKind.values()) {
            for (boolean afterBuild : new boolean[] {false, true}) {
                DeviceEngine engine = new DeviceEngine();
                if (afterBuild == false) {
                    engine.setCache(cache(kind));
                }
                try (Pipeline pipeline = built(build(
                    Placement.ALONE, engine, new Writer("location")))) {
                    if (afterBuild) {
                        engine.setCache(cache(kind));
                    }
                    assertSame("The second request was not given the " +
                            "cached result",
                        process(pipeline), process(pipeline));
                    assertEquals(1, engine.getProcessCount());
                }
            }
        }
    }

    /**
     * Two requests through the Pipeline each fail with the engine's
     * refusal, so the cache is neither read nor written.
     */
    private static void assertUseRefused(Pipeline pipeline) throws Exception {
        for (int i = 0; i < 2; i++) {
            try (FlowData data = pipeline.createFlowData()) {
                data.addEvidence("test.value", "1");
                try {
                    data.process();
                    fail("A request used the cache of the engine whose " +
                        "Element Data the writer shares");
                } catch (AggregateException e) {
                    assertEquals(1, e.getSuppressed().length);
                    Throwable refusal = e.getSuppressed()[0];
                    assertTrue(String.valueOf(refusal),
                        refusal instanceof PipelineConfigurationException);
                    assertTrue(refusal.getMessage(),
                        refusal.getMessage().contains("'device'"));
                }
            }
        }
    }

    @Test
    public void cacheFieldSetBySubclassAfterBuild_IsRefusedWhenUsed()
        throws Exception {
        for (Placement placement : Placement.values()) {
            SetsTheField engine = new SetsTheField();
            try (Pipeline pipeline =
                built(build(placement, engine, new Writer(DEVICE)))) {
                engine.useCache(cache(CacheKind.DEFAULT));
                assertUseRefused(pipeline);
            }
        }
    }

    @Test
    public void setCacheOverriddenAfterBuild_IsRefusedWhenUsed()
        throws Exception {
        for (CacheKind kind : CacheKind.values()) {
            OwnSetCache engine = new OwnSetCache();
            try (Pipeline pipeline = built(
                build(Placement.ALONE, engine, new Writer(DEVICE)))) {
                engine.setCache(cache(kind));
                assertUseRefused(pipeline);
            }
        }
    }

    @Test
    public void addPipelineOverridden_IsRefusedWhenUsed() throws Exception {
        for (Placement placement : Placement.values()) {
            OwnAddPipeline engine = new OwnAddPipeline();
            engine.setCache(cache(CacheKind.DEFAULT));
            try (Pipeline pipeline =
                built(build(placement, engine, new Writer(DEVICE)))) {
                assertUseRefused(pipeline);
            }
        }
    }

    @Test
    public void keyNamedAfterBuild_IsRefusedWhenUsed() throws Exception {
        for (boolean cacheAfterBuild : new boolean[] {false, true}) {
            for (Placement placement : Placement.values()) {
                DeviceEngine engine = new DeviceEngine();
                Writer writer = new Writer("location");
                if (cacheAfterBuild == false) {
                    engine.setCache(cache(CacheKind.DEFAULT));
                }
                try (Pipeline pipeline =
                    built(build(placement, engine, writer))) {
                    if (cacheAfterBuild) {
                        engine.setCache(cache(CacheKind.DEFAULT));
                    }
                    writer.share(DEVICE);
                    assertUseRefused(pipeline);
                }
            }
        }
    }

    @Test
    public void keyListChangedInPlaceAfterBuild_IsRefusedWhenUsed()
        throws Exception {
        DeviceEngine engine = new DeviceEngine();
        Writer writer = new Writer("location");
        engine.setCache(cache(CacheKind.DEFAULT));
        try (Pipeline pipeline =
            built(build(Placement.ALONE, engine, writer))) {
            writer.getSharedElementDataKeys().set(0, DEVICE);
            assertUseRefused(pipeline);
        }
    }

    private static ElementData process(Pipeline pipeline) throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            data.addEvidence("test.value", "1");
            data.process();
            return data.get(DEVICE);
        }
    }
}
