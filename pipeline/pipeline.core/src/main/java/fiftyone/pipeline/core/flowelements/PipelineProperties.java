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

package fiftyone.pipeline.core.flowelements;

import fiftyone.pipeline.core.data.ElementPropertyMetaData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * The properties of every element of a Pipeline at one moment. An instance
 * never changes, apart from keeping the properties found by name, so a Flow
 * Data holds the one it was processed with.
 */
class PipelineProperties {

    /**
     * How many times an element's list is read to see whether the element
     * gives the same list each time.
     */
    private static final int READS = 3;

    /**
     * The elements, with the members of each parallel group in place of the
     * group.
     */
    private final List<FlowElement<?, ?>> elements;

    /**
     * The list of each element, or null for an element that makes a new list
     * at each call, whose list is read when it is needed.
     */
    private final List<List<? extends ElementPropertyMetaData>> lists;

    /**
     * The available properties, keyed on the element's data key and then the
     * property name.
     */
    private final Map<String, Map<String, ElementPropertyMetaData>> available;

    /**
     * The properties already found by name.
     */
    private final ConcurrentMap<String, ElementPropertyMetaData> byName =
        new ConcurrentHashMap<>();

    private PipelineProperties(
        List<FlowElement<?, ?>> elements,
        List<List<? extends ElementPropertyMetaData>> lists,
        Map<String, Map<String, ElementPropertyMetaData>> available) {
        this.elements = elements;
        this.lists = lists;
        this.available = available;
    }

    /**
     * Read the properties of elements that have all loaded them.
     * @param pipelineElements the elements of the Pipeline
     * @return the properties
     */
    static PipelineProperties read(
        List<FlowElement<?, ?>> pipelineElements) {
        List<FlowElement<?, ?>> elements = new ArrayList<>();
        addElements(pipelineElements, elements);
        List<List<? extends ElementPropertyMetaData>> lists =
            new ArrayList<>(elements.size());
        for (FlowElement<?, ?> element : elements) {
            lists.add(listKept(element));
        }
        return new PipelineProperties(
            elements,
            lists,
            availableIn(elements, lists));
    }

    /**
     * The available properties of the elements, whether or not each has
     * loaded its properties.
     * @param pipelineElements the elements of the Pipeline
     * @return the available properties, keyed on the element's data key and
     * then the property name
     */
    static Map<String, Map<String, ElementPropertyMetaData>> readAvailable(
        List<FlowElement<?, ?>> pipelineElements) {
        List<FlowElement<?, ?>> elements = new ArrayList<>();
        addElements(pipelineElements, elements);
        return availableIn(elements, null);
    }

    private static void addElements(
        List<FlowElement<?, ?>> from,
        List<FlowElement<?, ?>> to) {
        for (FlowElement<?, ?> element : from) {
            if (element instanceof ParallelElements) {
                addElements(((ParallelElements) element).getFlowElements(), to);
            } else {
                to.add(element);
            }
        }
    }

    /**
     * The element's list, or null where it makes a new one at each call, as
     * seen by reading it up to {@link #READS} times.
     */
    private static List<? extends ElementPropertyMetaData> listKept(
        FlowElement<?, ?> element) {
        List<? extends ElementPropertyMetaData> list =
            element.getProperties();
        for (int i = 1; i < READS; i++) {
            List<? extends ElementPropertyMetaData> next =
                element.getProperties();
            if (next == list) {
                return list;
            }
            list = next;
        }
        return null;
    }

    private static Map<String, Map<String, ElementPropertyMetaData>>
    availableIn(
        List<FlowElement<?, ?>> elements,
        List<List<? extends ElementPropertyMetaData>> lists) {
        Map<String, Map<String, ElementPropertyMetaData>> map =
            new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < elements.size(); i++) {
            FlowElement<?, ?> element = elements.get(i);
            Map<String, ElementPropertyMetaData> properties =
                map.get(element.getElementDataKey());
            if (properties == null) {
                properties = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                map.put(element.getElementDataKey(), properties);
            }
            List<? extends ElementPropertyMetaData> list =
                lists == null ? null : lists.get(i);
            for (ElementPropertyMetaData property :
                list == null ? element.getProperties() : list) {
                if (property.isAvailable()) {
                    properties.putIfAbsent(property.getName(), property);
                }
            }
        }
        for (Map.Entry<String, Map<String, ElementPropertyMetaData>> entry :
            map.entrySet()) {
            entry.setValue(Collections.unmodifiableMap(entry.getValue()));
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * The list the element gives, where it is another list than the one held
     * here and has properties in it.
     * @return the list, or null to use the one held here
     */
    private List<? extends ElementPropertyMetaData> replacement(int index) {
        List<? extends ElementPropertyMetaData> held = lists.get(index);
        if (held == null) {
            return null;
        }
        List<? extends ElementPropertyMetaData> now =
            elements.get(index).getProperties();
        return now == held || now == null || now.isEmpty() ? null : now;
    }

    /**
     * @return true if each element gives the list held here
     */
    boolean isCurrent() {
        for (int i = 0; i < lists.size(); i++) {
            if (replacement(i) != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return the properties with the list each element gives
     */
    PipelineProperties refreshed() {
        List<List<? extends ElementPropertyMetaData>> now =
            new ArrayList<>(lists.size());
        for (int i = 0; i < lists.size(); i++) {
            List<? extends ElementPropertyMetaData> list = replacement(i);
            now.add(list == null ? lists.get(i) : list);
        }
        return new PipelineProperties(
            elements,
            now,
            availableIn(elements, now));
    }

    /**
     * @return the available properties, keyed on the element's data key and
     * then the property name
     */
    Map<String, Map<String, ElementPropertyMetaData>> getAvailable() {
        return available;
    }

    /**
     * @return the elements, with the members of each parallel group in place
     * of the group
     */
    List<FlowElement<?, ?>> getElements() {
        return elements;
    }

    /**
     * @param index the position of an element in {@link #getElements()}
     * @return the properties of the element
     */
    List<? extends ElementPropertyMetaData> getList(int index) {
        List<? extends ElementPropertyMetaData> list = lists.get(index);
        return list == null ? elements.get(index).getProperties() : list;
    }

    /**
     * @return the properties already found by name, to add others to
     */
    ConcurrentMap<String, ElementPropertyMetaData> getByName() {
        return byName;
    }
}
