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

package fiftyone.pipeline.jsonbuilder;

import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.data.*;
import fiftyone.pipeline.core.data.types.JavaScript;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.configuration.LazyLoadingConfiguration;
import fiftyone.pipeline.engines.data.AspectPropertyMetaData;
import fiftyone.pipeline.engines.data.AspectPropertyMetaDataDefault;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElement;
import fiftyone.pipeline.engines.fiftyone.flowelements.SequenceElementBuilder;
import fiftyone.pipeline.engines.services.MissingPropertyService;
import fiftyone.pipeline.engines.testhelpers.flowelements.*;
import fiftyone.pipeline.jsonbuilder.data.JsonBuilderData;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElement;
import fiftyone.pipeline.jsonbuilder.flowelements.JsonBuilderElementBuilder;

import java.util.*;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.json.JSONArray;
import org.json.JSONObject;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

public class JsonBuilderTests {
    private TestLoggerFactory loggerFactory;
    private EmptyEngine testEngine;
    private JsonBuilderElement jsonBuilderElement;
    private ElementData elementDataMock;
    private FlowData flowData;
    private JsonBuilderData result;
    private Pipeline pipeline;
    private List<FlowError> flowErrors;

    public JsonBuilderTests() {
        ILoggerFactory internalLogger = mock(ILoggerFactory.class);
        when(internalLogger.getLogger(anyString())).thenReturn(mock(Logger.class));
        loggerFactory = new TestLoggerFactory(internalLogger);
    }
    
    @BeforeEach
    public void Init() {
        flowData = mock(FlowData.class);
        
        testEngine = mock(EmptyEngine.class, new Answer<Object>() {
            @Override
            public Object answer(InvocationOnMock invocationOnMock) throws Throwable {
                throw new Exception("The method '" +
                invocationOnMock.getMethod().getName() + "' should not have been called.");
            }});
            
        List<AspectPropertyMetaData> properties = new ArrayList<>();
        properties.add(new AspectPropertyMetaDataDefault("property", testEngine, "", String.class, new ArrayList<String>(), true));
        properties.add(new AspectPropertyMetaDataDefault("jsproperty", testEngine, "", String.class, new ArrayList<String>(), true));

        doReturn(properties).when(testEngine).getProperties();
        doReturn("test").when(testEngine).getElementDataKey();
        
        jsonBuilderElement = new JsonBuilderElementBuilder(loggerFactory)
            .build();

        elementDataMock = mock(ElementData.class);
        
        Map<String,Object> data = new HashMap<>();
        data.put("property", "thisIsAValue" );
        data.put("jsproperty", "var = 'some js code';");
        
        doReturn(data).when(elementDataMock).asKeyMap();

        pipeline = mock(Pipeline.class);
        //when(pipeline.hashCode()).thenReturn(1);
        Map<String, Map<String, ElementPropertyMetaData>> propertyMetaData =
            new HashMap<>();
        when(pipeline.getElementAvailableProperties()).thenReturn(propertyMetaData);

        flowErrors = new ArrayList<>();
    }

    /**
     * The errors are a list of their messages under the top-level key
     * errors, in the order the Flow Data holds them, whichever element
     * recorded each. See the Process section of the JSON Builder
     * specification.
     */
    @Test
    public void JsonBuilder_Errors_ListOfMessages() throws Exception {
        FlowElement<?, ?> first = mock(FlowElement.class);
        when(first.getElementDataKey()).thenReturn("first");
        FlowElement<?, ?> second = mock(FlowElement.class);
        when(second.getElementDataKey()).thenReturn("second");
        flowErrors.add(new FlowError.Default(
            new Exception("first element, one"), first));
        flowErrors.add(new FlowError.Default(
            new Exception("second element"), second));
        flowErrors.add(new FlowError.Default(
            new Exception("first element, two"), first));

        String json = testIteration(1);

        JSONArray errors = new JSONObject(json).getJSONArray("errors");
        assertEquals(
            Arrays.asList(
                "first element, one",
                "second element",
                "first element, two"),
            errors.toList(),
            json);
    }

    /**
     * An error whose throwable has no message is written as the throwable's
     * type, so the list holds only text.
     */
    @Test
    public void JsonBuilder_Errors_NoMessage_WritesType() throws Exception {
        FlowElement<?, ?> element = mock(FlowElement.class);
        when(element.getElementDataKey()).thenReturn("element");
        flowErrors.add(new FlowError.Default(
            new IllegalStateException(), element));

        String json = testIteration(1);

        JSONArray errors = new JSONObject(json).getJSONArray("errors");
        assertEquals(
            Collections.singletonList(IllegalStateException.class.getName()),
            errors.toList(),
            json);
    }

    /**
     * Each element of the Pipeline can change the message written for an
     * error, whichever element recorded it, and the error stays as it is. An
     * element that fails leaves the message as it came.
     */
    @Test
    public void JsonBuilder_Errors_ElementChangesTheMessage()
        throws Exception {
        Exception error = new IllegalStateException("one two");
        FlowElement<?, ?> element = mock(FlowElement.class);
        flowErrors.add(new FlowError.Default(error, element));
        flowErrors.add(new FlowError.Default(
            new Exception() {
                @Override
                public String getMessage() {
                    throw new IllegalStateException();
                }
            },
            element));
        List<FlowElement<?, ?>> elements = Arrays.asList(
            changing(text -> text.replace("one", "1")),
            changing(text -> {
                throw new IllegalStateException();
            }),
            changing(text -> null),
            changing(text -> text.replace("two", "2")));
        when(pipeline.getFlowElements()).thenReturn(elements);

        String json = testIteration(1);

        assertEquals(
            Arrays.asList("1 2", "The error could not be printed."),
            new JSONObject(json).getJSONArray("errors").toList(),
            json);
        assertEquals("one two", error.getMessage());
    }

    /** An element that changes the text of an error. */
    private static FlowElement<?, ?> changing(UnaryOperator<String> change) {
        return new SequenceElement(mock(Logger.class)) {
            @Override
            protected String errorLogText(
                String text,
                FlowData data,
                Throwable error,
                FlowElement<?, ?> element) {
                return change.apply(text);
            }
        };
    }

    /**
     * An error with no throwable has no message to write, so it is left out,
     * and with no messages at all the key errors is left out too.
     */
    @Test
    public void JsonBuilder_Errors_NoThrowable_LeftOut() throws Exception {
        FlowElement<?, ?> element = mock(FlowElement.class);
        flowErrors.add(new FlowError.Default(null, element));

        String json = testIteration(1);
        assertFalse(new JSONObject(json).has("errors"), json);

        flowErrors.add(new FlowError.Default(
            new Exception("the message"), element));

        json = testIteration(1);
        assertEquals(
            Collections.singletonList("the message"),
            new JSONObject(json).getJSONArray("errors").toList(),
            json);
    }

    /**
     * Check that the JSON produced by the JsonBuilder is valid.
     * @throws Exception
     */
    @Test
    public void JsonBuilder_ValidJson() throws Exception {
        String json = testIteration(1);

        assertTrue(isExpectedJson(json));
    }

    /**
     * Element and property names are lower cased in the root locale, so a
     * capital I keeps its dot under a Turkish default locale, which would
     * otherwise lower it to a dotless i that the client script never reads.
     */
    @Test
    public void JsonBuilder_TurkishLocale_NamesLowerCasedInRootLocale()
        throws Exception {
        Map<String, Object> values = new HashMap<>();
        values.put("IsMobile", "True");
        ElementData element = mock(ElementData.class);
        doReturn(values).when(element).asKeyMap();
        Map<String, Object> data = new HashMap<>();
        data.put("IpData", element);

        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        String json;
        try {
            json = testIteration(1, data);
        } finally {
            Locale.setDefault(original);
        }

        JSONObject obj = new JSONObject(json);
        assertTrue(obj.has("ipdata"), json);
        assertEquals("True", obj.getJSONObject("ipdata").opt("ismobile"), json);
    }

    /**
     * Check that the JSON element removes JavaScript properties from the
     * response after max number of iterations has been reached.
     * @throws Exception
     */
    @Test
    public void JsonBuilder_MaxIterations() throws Exception {
        for (int i = 0; true; i++)
        {
            Map<String, Object> jsProperties = new HashMap<>();
            jsProperties.put(
                "test.jsproperty",
                new AspectPropertyValueDefault<JavaScript>(
                    new JavaScript("var = 'some js code';")));
            String json = testIteration(i, null, jsProperties);
            boolean result = containsJavaScriptProperties(json);

            if (i >= Constants.MAX_JAVASCRIPT_ITERATIONS) {
                assertFalse(result);
                break;
            }
            else {
                assertTrue(result);
            }
        }
    }

    /**
     * Check that entries will not appear in the output for blacklisted elements.
     * @throws Exception
     */
    @Test
    public void JsonBuilder_ElementBlacklist() throws Exception {
        Map<String, Object> map = new HashMap<>();
        map.put("test", elementDataMock);
        map.put("cloud-response", elementDataMock);
        map.put("json-builder", elementDataMock);
        String json = testIteration(1, map);

        assertTrue(isExpectedJson(json));
        JSONObject obj = new JSONObject(json);
        assertEquals(
            1,
            obj.length(),
            "There should only be the 'test' key at the top level as " +
                "the other elements should have been ignored. Complete JSON: " +
                System.lineSeparator() + json);
    }

    /**
     * Data class used in the nested properties test.
     */
    private class NestedData extends ElementDataBase {
        public NestedData(Logger logger, FlowData data, String value1, int value2) {
            this(logger, data);
            setValue1(value1);
            setValue2(value2);
        }

        public NestedData(Logger logger, FlowData data) {
            super(logger, data);
        }

        public String getValue1() {
            return (String)get("Value1");
        }
        public void setValue1(String value) {
            put("Value1", value);
        }
        public int getValue2() {
            return (int)get("Value2");
        }
        public void setValue2(int value) {
            put("Value2", value);
        }
    }

    /**
     * Check that nested properties are serialised as expected
     * @throws Exception
     */
    @Test
    public void JsonBuilder_NestedProperties() throws Exception {

        Map<String, Object> map = new HashMap<>();
        List<NestedData> nested = new ArrayList<>();
        map.put("property", nested);
        nested.add(new NestedData(
            loggerFactory.getLogger(NestedData.class.getSimpleName()),
            flowData,
            "abc",
            123));
        nested.add(new NestedData(
            loggerFactory.getLogger(NestedData.class.getSimpleName()),
            flowData,
            "xyz",
            789));
        when(elementDataMock.asKeyMap()).thenReturn(map);

        // Configure the property meta-data as needed for
        // this test.
        Map<String, Map<String, ElementPropertyMetaData>> propertyMetaData =
            new HashMap<>();
        Map<String, ElementPropertyMetaData> testElementMetaData = new HashMap<>();
        List<ElementPropertyMetaData> nestedMetaData = Arrays.asList(
            (ElementPropertyMetaData)new ElementPropertyMetaDataDefault("value1", testEngine, "value1", String.class, true),
            new ElementPropertyMetaDataDefault("value2", testEngine, "value2", int.class, true));
        ElementPropertyMetaData p1 = new ElementPropertyMetaDataDefault(
            "properrty",
            testEngine,
            "property",
            List.class,
            true,
            nestedMetaData,
            false,
            null);
        testElementMetaData.put("property", p1);
        propertyMetaData.put("test", testElementMetaData);
        when(pipeline.getElementAvailableProperties()).thenReturn(propertyMetaData);

        String json = testIteration(1);

        JSONObject obj = new JSONObject(json);
        assertTrue(
            obj.length() == 1 &&
            obj.has("test"),
            "There should only be the 'test' key at the top level. " +
                "Complete JSON: " + System.lineSeparator() + json);
        JSONObject element = obj.getJSONObject("test");

        assertTrue(
            element.length() == 1 &&
            element.names().get(0).equals("property"),"There should only be one property, named 'property'," +
                " under the 'test' element. " +
                "Complete JSON: " + System.lineSeparator() + json);

        assertEquals(
            2,
            element.getJSONArray("property").length(),
            "There should be two properties, 'value1' and 'value2', " +
                "under the 'test.property[0]' entry. " +
                "Complete JSON: " + System.lineSeparator() + json);

        assertTrue(element.getJSONArray("property").getJSONObject(0).has("value1") &&
        element.getJSONArray("property").getJSONObject(1).has("value2"));

        assertTrue(
            element.getJSONArray("property").getJSONObject(1).length() == 2 &&
            element.getJSONArray("property").getJSONObject(1).has("value1") &&
            element.getJSONArray("property").getJSONObject(1).has("value2"),
            "There should be two properties, 'value1' and 'value2', " +
                "under the 'test.property[0]' entry. " +
                "Complete JSON: " + System.lineSeparator() + json);
    }

    private class DelayExecutionArgs {
        public boolean delayExecution;
        public boolean propertyValueNull;
    }

    private static Stream<Arguments> getDelayArgs() {
        return Stream.of(
            Arguments.of(true, true),
            Arguments.of(false, false),
            Arguments.of(true, false),
            Arguments.of(false, true));
    }

    /**
     * Check that delayed execution and evidence properties values are populated
     * correctly
     * @throws Exception
     */
    @ParameterizedTest
    @MethodSource("getDelayArgs")
    public void JsonBuilder_DelayedExecution(
        boolean delayExecution,
        boolean propertyValueNull) throws Exception {
        // todo...
        // Configure the property meta-data as needed for
        // this test.
        Map<String, Map<String, ElementPropertyMetaData>> propertyMetaData = new HashMap<>();
        Map<String, ElementPropertyMetaData> testElementMetaData = new HashMap<>();
        ElementPropertyMetaData p1 = new ElementPropertyMetaDataDefault(
            "property",
            testEngine,
            "property",
            String.class,
            true,
            null,
            false,
            Arrays.asList("jsproperty"));
        testElementMetaData.put("property", p1);
        ElementPropertyMetaData p2 = new ElementPropertyMetaDataDefault(
            "jsproperty",
            testEngine,
            "jsproperty",
            JavaScript.class,
            true,
            null,
            delayExecution,
            null);
        testElementMetaData.put("jsproperty", p2);
        propertyMetaData.put("test", testElementMetaData);
        when(pipeline.getElementAvailableProperties()).thenReturn(propertyMetaData);

        // Run the test
        String json = testIteration(1);

        // Verify that the *delayexecution and *evidenceproperties
        // values are populated as expected.
        JSONObject obj = new JSONObject(json);
        JSONObject results = obj.getJSONObject("test");

        boolean hasEvidenceProperties = results.toString().contains("propertyevidenceproperties");
        boolean hasDelayedExecution = results.toString().contains("jspropertydelayexecution");

        assertEquals(
            delayExecution,
            hasEvidenceProperties,
            "The JSON data does " + (delayExecution ? "not" : "") +
                "contain a 'propertyevidenceproperties' property. " +
                "Complete JSON: " + json);
        assertEquals(
            delayExecution,
            hasDelayedExecution,
            "The JSON data does " + (delayExecution ? "not" : "") +
                "contain a 'jspropertydelayexecution' property. " +
                "Complete JSON: " + json);
    }

    /**
     * Check that delayed execution and evidence properties values are populated
     * correctly when a property has multiple evidence properties
     * @throws Exception
     */ 
    @Test
    public void JsonBuilder_MultipleEvidenceProperties() throws Exception {
        // Configure the property meta-data as needed for
        // this test.
        // property is populated by 2 JavaScript properties:
        // jsproperty and jsproperty2.
        // jsproperty has delayed execution true and
        // jsproperty2 does not.
        Map<String, Map<String, ElementPropertyMetaData>> propertyMetaData = new HashMap<>();
        Map<String, ElementPropertyMetaData> testElementMetaData = new HashMap<>();
        ElementPropertyMetaData p1 = new ElementPropertyMetaDataDefault(
            "property",
            testEngine,
            "property",
            String.class,
            true,
            null,
            false,
            Arrays.asList("jsproperty", "jsproperty2"));
        testElementMetaData.put("property", p1);
        ElementPropertyMetaData p2 = new ElementPropertyMetaDataDefault(
            "jsproperty",
            testEngine,
            "jsproperty",
            JavaScript.class,
            true,
            null,
            true,
            null);
        testElementMetaData.put("jsproperty", p2);
        ElementPropertyMetaData p3 = new ElementPropertyMetaDataDefault(
            "jsproperty2",
            testEngine,
            "jsproperty2",
            JavaScript.class,
            true,
            null,
            false,
            null);
        testElementMetaData.put("jsproperty2", p2);
        propertyMetaData.put("test", testElementMetaData);
        when(pipeline.getElementAvailableProperties()).thenReturn(propertyMetaData);

        Map<String, Object> map = new HashMap<>();
        map.put("property", "thisIsAValue");
        map.put("jsproperty", "var = 'some js code';");
        map.put("jsproperty2", "var = 'some js code';");
        when(elementDataMock.asKeyMap()).thenReturn(map);

        // Run the test
        String json = testIteration(1);

        // Verify that the *delayexecution and *evidenceproperties
        // values are populated as expected.
        JSONObject obj = new JSONObject(json);
        JSONObject results = obj.getJSONObject("test");

        assertTrue(
            results.toString().contains("propertyevidenceproperties"),
            "Expected the JSON to contain a 'propertyevidenceproperties' " +
                "item. Complete JSON: " + json);
        final JSONArray[] pep = new JSONArray[1];
        results.names().forEach(name -> {
            if (name.toString().contains("propertyevidenceproperties")) {
                pep[0] = results.getJSONArray(name.toString());
            }
        });
        assertTrue(
            pep[0].toList().contains("test.jsproperty"),
            "Expected the JSON to contain a 'propertyevidenceproperties' " +
                "item where the value is an array with one item, 'test.jsproperty'." +
                "Complete JSON: " + json);
        assertTrue(
            results.toString().contains("jspropertydelayexecution"),
            "Expected the JSON to contain a 'jspropertydelayexecution' " +
                "item. Complete JSON: " + json);
        assertFalse(
            results.toString().contains("jsproperty2delayexecution"),
            "Expected the JSON not to contain a 'jsproperty2delayexecution' " +
                "item. Complete JSON: " + json);
    }

    /**
     *  Check that the JSON produced by the JsonBuilder is correct when lazy
     *  loading is enabled.
     * @throws Exception
     */
    @Test
    public void JsonBuilder_LazyLoading() throws Exception {
        EmptyEngine engine = new EmptyEngineBuilder(loggerFactory)
            .setLazyLoading(new LazyLoadingConfiguration(1000))
            .setProcessCost(500)
            .build();
        JsonBuilderElement jsonBuilder = new JsonBuilderElementBuilder(loggerFactory)
            .build();
        SequenceElement sequenceElement = new SequenceElementBuilder(loggerFactory)
            .build();
        // The pipeline closes the elements, the lazy loading engine's
        // threads included.
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(sequenceElement)
            .addFlowElement(engine)
            .addFlowElement(jsonBuilder)
            .setAutoCloseElements(true)
            .build();
             FlowData flowData = pipeline.createFlowData()) {

            flowData.process();
    
            JsonBuilderData jsonResult = flowData.get(JsonBuilderData.class);
            assertNotNull(jsonResult);
            assertNotNull(jsonResult.getJson());
    
            JSONObject jsonData = new JSONObject(jsonResult.getJson());
            assertEquals(1, jsonData.getJSONObject("empty-aspect").getLong("valueone"));
            assertEquals(2, jsonData.getJSONObject("empty-aspect").getLong("valuetwo"));
        }
    }

    /**
     * The Sequence Element's Element Data is in the JSON like any other
     * element's, because the JSON Builder Element does not exclude it.
     * @throws Exception
     */
    @Test
    public void JsonBuilder_SequenceElementData_InJson() throws Exception {
        EmptyEngine engine = new EmptyEngineBuilder(loggerFactory)
            .setLazyLoading(new LazyLoadingConfiguration(1000))
            .setProcessCost(500)
            .build();
        JsonBuilderElement jsonBuilder = new JsonBuilderElementBuilder(loggerFactory)
            .build();
        SequenceElement sequenceElement = new SequenceElementBuilder(loggerFactory)
            .build();
        try (Pipeline pipeline = new PipelineBuilder(loggerFactory)
            .addFlowElement(sequenceElement)
            .addFlowElement(engine)
            .addFlowElement(jsonBuilder)
            .setAutoCloseElements(true)
            .build();
             FlowData flowData = pipeline.createFlowData()) {

            flowData.process();

            JsonBuilderData jsonResult = flowData.get(JsonBuilderData.class);
            JSONObject jsonData = new JSONObject(jsonResult.getJson());
            JSONObject sequence = jsonData.getJSONObject("sequence");
            assertEquals(1, sequence.getLong("sequence"));
            assertFalse(sequence.getString("session-id").isEmpty());
        }
    }

    /**
     * A weighted value is written as an object with the lower-case keys
     * rawweighting, value and weighting, and no others.
     * See the Serializing section of the weighted values page of the
     * specification.
     */
    @Test
    public void JsonBuilder_WeightedValues() throws Exception {
        List<IWeightedValue<String>> weighted = new ArrayList<>();
        weighted.add(new WeightedValue<>(32768, "value 1"));
        weighted.add(new WeightedValue<>(32767, "value 2"));
        Map<String, Object> map = new HashMap<>();
        map.put("weighted",
            new AspectPropertyValueDefault<List<IWeightedValue<String>>>(
                weighted));
        when(elementDataMock.asKeyMap()).thenReturn(map);

        String json = testIteration(1);

        JSONArray values = new JSONObject(json)
            .getJSONObject("test")
            .getJSONArray("weighted");
        assertEquals(2, values.length(), json);
        for (int i = 0; i < values.length(); i++) {
            JSONObject value = values.getJSONObject(i);
            assertEquals(
                new HashSet<>(Arrays.asList(
                    "rawweighting", "value", "weighting")),
                value.keySet(),
                json);
            assertEquals(weighted.get(i).getRawWeighting(),
                value.getInt("rawweighting"), json);
            assertEquals(weighted.get(i).getWeighting(),
                value.getFloat("weighting"), 0.0001f, json);
            assertEquals(weighted.get(i).getValue(),
                value.getString("value"), json);
        }
    }

    /**
     * A Property assigned no value is written as null with its nullreason,
     * and a Property whose value is null without being assigned no value has
     * no entry and no nullreason. See the Process section of the JSON
     * Builder specification.
     */
    @Test
    public void JsonBuilder_NoValue_WrittenAsNullWithReason()
            throws Exception {
        AspectPropertyValueDefault<String> noValue =
            new AspectPropertyValueDefault<>();
        noValue.setNoValueMessage("There is no value.");
        Map<String, Object> map = new HashMap<>();
        map.put("novalue", noValue);
        map.put("plainnull", null);
        map.put("property", "thisIsAValue");
        when(elementDataMock.asKeyMap()).thenReturn(map);

        String json = testIteration(1);

        JSONObject element = new JSONObject(json).getJSONObject("test");
        assertTrue(element.has("novalue"), json);
        assertTrue(element.isNull("novalue"), json);
        assertEquals("There is no value.",
            element.getString("novaluenullreason"), json);
        assertFalse(element.has("plainnull"), json);
        assertFalse(element.has("plainnullnullreason"), json);
        assertEquals("thisIsAValue", element.getString("property"), json);
    }

    /**
     * Each item of a list of Element Data follows the same rules, so an
     * item's Property assigned no value is written as null with its
     * nullreason.
     */
    @Test
    public void JsonBuilder_ListOfElementData_NoValueWrittenAsNull()
            throws Exception {
        AspectPropertyValueDefault<String> noValue =
            new AspectPropertyValueDefault<>();
        noValue.setNoValueMessage("No value for this item.");
        Map<String, Object> itemValues = new HashMap<>();
        itemValues.put("value1", noValue);
        itemValues.put("value2", "xyz");
        ElementData item = mock(ElementData.class);
        when(item.asKeyMap()).thenReturn(itemValues);
        Map<String, Object> map = new HashMap<>();
        map.put("items", Collections.singletonList(item));
        when(elementDataMock.asKeyMap()).thenReturn(map);

        String json = testIteration(1);

        JSONObject first = new JSONObject(json).getJSONObject("test")
            .getJSONArray("items").getJSONObject(0);
        assertTrue(first.has("value1"), json);
        assertTrue(first.isNull("value1"), json);
        assertEquals("No value for this item.",
            first.getString("value1nullreason"), json);
        assertEquals("xyz", first.getString("value2"), json);
    }

    /**
     * A Property of the items in a list of Element Data has its delay
     * execution flag and its evidence properties written beside it, whatever
     * the letter case of the list's name in the metadata. See the Process
     * section of the JSON Builder specification.
     */
    @Test
    public void JsonBuilder_ItemProperties_DelayedExecution()
        throws Exception {
        ElementPropertyMetaData script = new ElementPropertyMetaDataDefault(
            "Script", testEngine, "", JavaScript.class, true, null, true,
            null);
        ElementPropertyMetaData name = new ElementPropertyMetaDataDefault(
            "Name", testEngine, "", String.class, true, null, false,
            Arrays.asList("Profiles.Script"));
        Map<String, Map<String, ElementPropertyMetaData>> metaData =
            new HashMap<>();
        metaData.put("test", Collections.singletonMap("profiles",
            new ElementPropertyMetaDataDefault(
                "Profiles", testEngine, "", List.class, true,
                Arrays.asList(script, name))));
        when(pipeline.getElementAvailableProperties()).thenReturn(metaData);
        Map<String, Object> itemValues = new HashMap<>();
        itemValues.put("Script", new JavaScript("var x = 1;"));
        itemValues.put("Name", "abc");
        ElementData item = mock(ElementData.class);
        when(item.asKeyMap()).thenReturn(itemValues);
        when(elementDataMock.asKeyMap()).thenReturn(
            Collections.singletonMap(
                "Profiles", Collections.singletonList(item)));

        String json = testIteration(1);

        JSONObject first = new JSONObject(json).getJSONObject("test")
            .getJSONArray("profiles").getJSONObject(0);
        assertEquals("var x = 1;", first.opt("script"), json);
        assertTrue(first.optBoolean("scriptdelayexecution"), json);
        assertEquals(
            Collections.singletonList("test.profiles.script"),
            first.getJSONArray("nameevidenceproperties").toList(),
            json);
        assertFalse(first.has("namedelayexecution"), json);
    }

    /**
     * An item of a list that is null is written as null in its place, and the
     * other items are written as they are in any list.
     */
    @Test
    public void JsonBuilder_ListWithNullItems_WrittenAsNull()
        throws Exception {
        ElementData item = mock(ElementData.class);
        when(item.asKeyMap()).thenReturn(
            Collections.singletonMap("Name", "abc"));
        Map<String, Object> map = new HashMap<>();
        map.put("onlynull", Collections.singletonList(null));
        map.put("text", Arrays.asList(null, "one", null));
        map.put("items", Arrays.asList(null, item, null));
        map.put("weighted", Arrays.asList(
            null, new WeightedValue<>(65535, "value"), null));
        when(elementDataMock.asKeyMap()).thenReturn(map);

        String json = testIteration(1);

        JSONObject element = new JSONObject(json).getJSONObject("test");
        assertEquals(Collections.singletonList(null),
            element.getJSONArray("onlynull").toList(), json);
        assertEquals(Arrays.asList(null, "one", null),
            element.getJSONArray("text").toList(), json);
        JSONArray items = element.getJSONArray("items");
        assertEquals(3, items.length(), json);
        assertTrue(items.isNull(0), json);
        assertEquals("abc", items.getJSONObject(1).getString("name"), json);
        assertTrue(items.isNull(2), json);
        JSONArray weighted = element.getJSONArray("weighted");
        assertEquals(3, weighted.length(), json);
        assertTrue(weighted.isNull(0), json);
        assertEquals("value",
            weighted.getJSONObject(1).getString("value"), json);
        assertTrue(weighted.isNull(2), json);
    }

    private String testIteration(int iteration) throws Exception {
        return testIteration(iteration, null);
    }

    private String testIteration(
        int iteration,
        Map<String, Object> data) throws Exception {
        return testIteration(iteration, data, null);
    }

    private String testIteration(
        int iteration,
        Map<String, Object> data,
        Map<String, Object> jsProperties) throws Exception {
        if(data == null) {
            data = new HashMap<>();
            data.put("test", elementDataMock);
        }
        if(jsProperties == null) {
            jsProperties = new HashMap<>();
        }
        Map<String, String> jsPropertyNames = new HashMap<>();
        for (Map.Entry<String, Object> entry : jsProperties.entrySet()) {
            jsPropertyNames.put(entry.getKey(), entry.getValue().toString());
        }

        FlowData flowData = mock(FlowData.class);
        MissingPropertyService missingPropertyService = mock(MissingPropertyService.class);

        when(flowData.elementDataAsMap()).thenReturn(data);
        TryGetResult<Object> session = new TryGetResult<>();
        session.setValue("somesessionid");
        TryGetResult<Integer> sequence = new TryGetResult<>();
        sequence.setValue(iteration);
        doReturn(session).when(flowData).tryGetEvidence(eq("query.session-id"), any());
        doReturn(sequence).when(flowData).tryGetEvidence(eq("query.sequence"), any());
        when(flowData.getWhere(any(PropertyMatcher.class))).thenReturn(jsPropertyNames);

        final JsonBuilderData[] result = {null};
        when(flowData.getOrAdd(anyString(), any()))
            .thenAnswer((Answer<ElementData>) invocationOnMock -> {
                FlowElement.DataFactory<?> f = invocationOnMock.getArgument(1);
                result[0] = (JsonBuilderData)f.create(flowData);
                return result[0];
            });
        when(flowData.getPipeline()).thenReturn(pipeline);
        when(flowData.getErrors()).thenReturn(flowErrors);

        jsonBuilderElement.process(flowData);

        String json = result[0].getJson().toString();

        return json;
    }

    private boolean isExpectedJson(String json) {
        JSONObject obj = new JSONObject(json);
        JSONObject results = obj.getJSONObject("test");

        for (Object result : results.names()) {
            String name = result.toString();
            if (name.contains("property") && results.get(name).toString().contains("thisIsAValue")) {
                return true;
            }
        }
        return false;
    }

    private boolean containsJavaScriptProperties(String json) {
        JSONObject obj = new JSONObject(json);

        for (Object name : obj.names()) {
            if (name.toString().contains("javascriptProperties") ||
                obj.get(name.toString()).toString().contains("javascriptProperties")) {
                return true;
            }
        }
        return false;
    }

    public JsonBuilderData getResult() {
        return result;
    }

    public void setResult(JsonBuilderData result) {
        this.result = result;
    }
}
