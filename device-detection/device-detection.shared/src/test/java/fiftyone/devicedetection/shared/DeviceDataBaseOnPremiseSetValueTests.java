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

package fiftyone.devicedetection.shared;

import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.flowelements.AspectEngine;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A value that a Flow Element sharing on-premise device data sets in it,
 * such as IsCrawler set by the Agent Signature Element for a request with a
 * Web Bot Auth signature, is the value every later reader gets, in place of
 * the value the results hold, whichever way it is read: the typed getter,
 * get, the whole map, the stored string and the values.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L220-L331">Setting IsCrawler</a>
 */
public class DeviceDataBaseOnPremiseSetValueTests {

    @Test
    public void SetValue_IsReadByTheTypedGetter() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        AspectPropertyValue<Boolean> value = data.getIsCrawler();

        assertTrue(value.hasValue());
        assertTrue(value.getValue());
    }

    @Test
    public void SetValue_IsReadByName() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        Object value = data.get("iscrawler");

        assertTrue(((AspectPropertyValue<?>) value).hasValue());
        assertEquals(true, ((AspectPropertyValue<?>) value).getValue());
    }

    @Test
    public void SetValue_IsKeptWhenEveryValueIsRead() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        Map<String, Object> map = data.asKeyMap();

        assertEquals(true,
            ((AspectPropertyValue<?>) map.get("iscrawler")).getValue());
        assertEquals(true, data.getIsCrawler().getValue());
    }

    @Test
    public void SetValue_IsTheStoredString() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        AspectPropertyValue<String> value =
            data.getStoredValueAsString("IsCrawler");

        assertTrue(value.hasValue());
        assertEquals("True", value.getValue());
    }

    @Test
    public void SetValue_IsTheStoredStringAfterEveryValueIsRead() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));
        data.asKeyMap();

        assertEquals("True",
            data.getStoredValueAsString("iscrawler").getValue());
    }

    @Test
    public void SetValue_IsTheValues() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        assertEquals(Collections.singletonList("True"),
            data.getValues("IsCrawler").getValue());
    }

    @Test
    public void SetValue_IsAListWhereAListIsAskedFor() {
        Stub data = new Stub();
        data.put("IsCrawler", new AspectPropertyValueDefault<>(true));

        AspectPropertyValue<?> value = data.read("IsCrawler", List.class);

        assertEquals(Collections.singletonList("True"), value.getValue());
    }

    @Test
    public void PutOfAnotherKind_IsNotReadInPlaceOfTheResults() {
        Stub data = new Stub();
        data.put("IsCrawler", "not a value");

        assertFalse(data.getIsCrawler().getValue());
        assertEquals("False",
            data.getStoredValueAsString("IsCrawler").getValue());
    }

    @Test
    public void NoSetValue_ReadsTheResults() {
        Stub data = new Stub();

        assertFalse(data.getIsCrawler().getValue());
        assertEquals("False",
            data.getStoredValueAsString("IsCrawler").getValue());
        assertEquals(Collections.singletonList("False"),
            data.getValues("IsCrawler").getValue());
        assertFalse(((AspectPropertyValue<?>) data.asKeyMap()
            .get("iscrawler")).getValue().equals(true));
    }

    /**
     * On-premise device data whose results say IsCrawler is false.
     */
    private static final class Stub extends DeviceDataBaseOnPremise {
        Stub() {
            super(
                LoggerFactory.getLogger(Stub.class),
                flowData(),
                engine(),
                null);
        }

        /** A typed read, as a caller asking for another form makes one. */
        AspectPropertyValue<?> read(String name, Class<?> innerType) {
            return getAs(name, AspectPropertyValue.class, innerType);
        }

        @Override
        protected boolean propertyIsAvailable(String propertyName) {
            return "iscrawler".equalsIgnoreCase(propertyName);
        }

        @Override
        public AspectPropertyValue<List<String>> getValues(
            String propertyName) {
            // As the on-premise engine's own data does.
            AspectPropertyValue<List<String>> set = getSetValues(propertyName);
            if (set != null) {
                return set;
            }
            return new AspectPropertyValueDefault<>(
                Collections.singletonList("False"));
        }

        @Override
        protected AspectPropertyValue<String> getValueAsString(
            String propertyName) {
            return new AspectPropertyValueDefault<>("False");
        }

        @Override
        protected AspectPropertyValue<Integer> getValueAsInteger(
            String propertyName) {
            return new AspectPropertyValueDefault<>();
        }

        @Override
        protected AspectPropertyValue<Boolean> getValueAsBool(
            String propertyName) {
            return new AspectPropertyValueDefault<>(false);
        }

        @Override
        protected AspectPropertyValue<Double> getValueAsDouble(
            String propertyName) {
            return new AspectPropertyValueDefault<>();
        }

        @Override
        protected AspectPropertyValue<JavaScript> getValueAsJavaScript(
            String propertyName) {
            return new AspectPropertyValueDefault<>();
        }
    }

    private static AspectEngine<?, ?> engine() {
        return (AspectEngine<?, ?>) Proxy.newProxyInstance(
            AspectEngine.class.getClassLoader(),
            new Class<?>[]{AspectEngine.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getElementDataKey":
                        return "device";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        return null;
                }
            });
    }

    private static FlowData flowData() {
        Map<String, ElementPropertyMetaData> device =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        device.put("IsCrawler", new ElementPropertyMetaDataDefault(
            "IsCrawler", null, "Crawler", Boolean.class, true));
        Map<String, Map<String, ElementPropertyMetaData>> available =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        available.put("device", device);
        Pipeline pipeline = (Pipeline) Proxy.newProxyInstance(
            Pipeline.class.getClassLoader(),
            new Class<?>[]{Pipeline.class},
            (proxy, method, args) ->
                "getElementAvailableProperties".equals(method.getName()) ?
                    available : null);
        return (FlowData) Proxy.newProxyInstance(
            FlowData.class.getClassLoader(),
            new Class<?>[]{FlowData.class},
            (proxy, method, args) ->
                "getPipeline".equals(method.getName()) ? pipeline : null);
    }
}
