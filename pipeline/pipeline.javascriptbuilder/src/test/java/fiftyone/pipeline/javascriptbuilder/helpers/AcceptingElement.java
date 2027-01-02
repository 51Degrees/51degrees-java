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

package fiftyone.pipeline.javascriptbuilder.helpers;

import fiftyone.common.testhelpers.TestLoggerFactory;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.flowelements.FlowElementBase;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Accepts the Evidence keys it is given, or those its filter includes, and
 * does nothing.
 */
public class AcceptingElement
    extends FlowElementBase<ElementDataBase, ElementPropertyMetaData> {

    private final EvidenceKeyFilter filter;

    public AcceptingElement(String... keys) {
        this(new EvidenceKeyFilterWhitelist(
            Arrays.asList(keys), String.CASE_INSENSITIVE_ORDER));
    }

    public AcceptingElement(EvidenceKeyFilter filter) {
        super(new TestLoggerFactory(null).getLogger("accepting"), null);
        this.filter = filter;
    }

    @Override
    protected Class<ElementDataBase> getDataType() {
        return ElementDataBase.class;
    }

    @Override
    protected void processInternal(FlowData data) {
    }

    @Override
    public String getElementDataKey() {
        return "accepting";
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return filter;
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        return Collections.emptyList();
    }

    @Override
    protected void managedResourcesCleanup() {
    }

    @Override
    protected void unmanagedResourcesCleanup() {
    }
}
