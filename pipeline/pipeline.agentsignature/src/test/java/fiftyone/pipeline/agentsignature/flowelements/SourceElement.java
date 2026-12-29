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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Adds fixed values under an Element Data key on every request, as Device
 * Detection and IP Intelligence would for one request, so a test can put
 * the Agent Signature Element in front of the Flow Elements that read them
 * without a data file.
 */
final class SourceElement
    extends FlowElementBase<SourceElement.SourceData, ElementPropertyMetaData> {

    /** The Element Data a {@link SourceElement} adds. */
    static final class SourceData extends ElementDataBase {
        SourceData(FlowData flowData) {
            super(LoggerFactory.getLogger(SourceData.class), flowData);
        }
    }

    private final String elementDataKey;
    private final Map<String, AspectPropertyValue<?>> values;
    private final List<ElementPropertyMetaData> properties;

    /**
     * @param elementDataKey the key the values are added under
     * @param values the value of each property, keyed by its name
     */
    SourceElement(String elementDataKey, Map<String, AspectPropertyValue<?>> values) {
        super(
            LoggerFactory.getLogger(SourceElement.class),
            (flowData, element) -> new SourceData(flowData));
        this.elementDataKey = elementDataKey;
        this.values = values;
        List<ElementPropertyMetaData> list = new ArrayList<>();
        for (Map.Entry<String, AspectPropertyValue<?>> value : values.entrySet()) {
            Object inner = value.getValue().hasValue() ?
                value.getValue().getValue() : "";
            list.add(new ElementPropertyMetaDataDefault(
                value.getKey(), this, "Test", inner.getClass(), true));
        }
        properties = Collections.unmodifiableList(list);
    }

    @Override
    public String getElementDataKey() {
        return elementDataKey;
    }

    @Override
    protected Class<SourceData> getDataType() {
        return SourceData.class;
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return new EvidenceKeyFilterWhitelist(Collections.<String>emptyList());
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        return properties;
    }

    @Override
    protected void processInternal(FlowData data) {
        SourceData elementData = data.getOrAdd(
            getTypedDataKey(), getDataFactory());
        for (Map.Entry<String, AspectPropertyValue<?>> value : values.entrySet()) {
            elementData.put(value.getKey(), value.getValue());
        }
    }

    @Override
    protected void managedResourcesCleanup() {
    }

    @Override
    protected void unmanagedResourcesCleanup() {
    }
}
