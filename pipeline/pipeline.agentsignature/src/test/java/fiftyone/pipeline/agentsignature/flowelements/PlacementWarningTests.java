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

import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The element sets IsCrawler in Device Detection's Element Data, so where
 * Device Detection comes after it, building the Pipeline writes one
 * warning, and the Pipeline is still built. Where Device Detection comes
 * before it, or there is none, nothing is written.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L308-L331">Specification</a>
 */
public class PlacementWarningTests {

    /** The warnings the element wrote. */
    private final List<String> warnings =
        Collections.synchronizedList(new ArrayList<String>());

    /**
     * Loggers that keep the element's warnings and drop everything else.
     */
    private final ILoggerFactory loggers = name -> {
        if (AgentSignatureElement.class.getName().equals(name) == false) {
            return LoggerFactory.getLogger(name);
        }
        return (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[]{Logger.class},
            (proxy, method, args) -> {
                if ("warn".equals(method.getName()) &&
                    args != null && args.length > 0) {
                    warnings.add(String.valueOf(args[0]));
                }
                if (method.getReturnType() == boolean.class) {
                    return "isWarnEnabled".equals(method.getName());
                }
                if ("getName".equals(method.getName())) {
                    return name;
                }
                return null;
            });
    };

    private SourceElement device() {
        Map<String, AspectPropertyValue<?>> values = new LinkedHashMap<>();
        values.put("IsCrawler", new AspectPropertyValueDefault<>(false));
        return new SourceElement("device", values);
    }

    private SourceElement other(String key) {
        Map<String, AspectPropertyValue<?>> values = new LinkedHashMap<>();
        values.put("Value", new AspectPropertyValueDefault<>(1));
        return new SourceElement(key, values);
    }

    private AgentSignatureElement element() {
        return new AgentSignatureElementBuilder(loggers).build();
    }

    private int warningsOnBuilding(Object... elements) throws Exception {
        PipelineBuilder builder = new PipelineBuilder(loggers);
        for (Object element : elements) {
            if (element instanceof Object[]) {
                // An array is a parallel group.
                Object[] group = (Object[]) element;
                FlowElement<?, ?>[] members = new FlowElement<?, ?>[group.length];
                for (int i = 0; i < group.length; i++) {
                    members[i] = (FlowElement<?, ?>) group[i];
                }
                builder.addFlowElementsParallel(members);
            } else {
                builder.addFlowElement((FlowElement<?, ?>) element);
            }
        }
        Pipeline pipeline = builder.setAutoCloseElements(true).build();
        try {
            return warnings.size();
        } finally {
            pipeline.close();
        }
    }

    @Test
    public void deviceDetectionAfterTheElementWritesOneWarning()
        throws Exception {
        assertEquals(1, warningsOnBuilding(element(), device()));
        assertEquals(Messages.LOG_IS_CRAWLER_POSITION, warnings.get(0));
    }

    @Test
    public void deviceDetectionBeforeTheElementWritesNoWarning()
        throws Exception {
        assertEquals(0, warningsOnBuilding(device(), element()));
    }

    @Test
    public void groupAfterTheElementBuildsWithNoWarning() throws Exception {
        assertEquals(0, warningsOnBuilding(device(), element(),
            new Object[]{other("one"), other("two")}));
    }

    @Test
    public void deviceDetectionInALaterGroupWritesOneWarning()
        throws Exception {
        assertEquals(1, warningsOnBuilding(element(),
            new Object[]{device(), other("ip")}));
    }

    @Test
    public void elementBesideDeviceDetectionInAGroupWritesOneWarning()
        throws Exception {
        assertEquals(1, warningsOnBuilding(
            new Object[]{device(), element()}, other("after")));
        assertEquals(Messages.LOG_IS_CRAWLER_BESIDE, warnings.get(0));
    }

    @Test
    public void elementInAGroupWithoutDeviceDetectionWritesNoWarning()
        throws Exception {
        assertEquals(0, warningsOnBuilding(
            device(), new Object[]{element(), other("ip")}));
    }

    @Test
    public void elementInAGroupBeforeDeviceDetectionWritesOneWarning()
        throws Exception {
        assertEquals(1, warningsOnBuilding(
            new Object[]{element(), other("ip")}, device()));
        assertEquals(Messages.LOG_IS_CRAWLER_POSITION, warnings.get(0));
    }

    @Test
    public void deviceDetectionInAnEarlierGroupWritesNoWarning()
        throws Exception {
        assertEquals(0, warningsOnBuilding(
            new Object[]{device(), other("ip")}, element()));
    }

    @Test
    public void anUnrelatedGroupKeepsTheWarning() throws Exception {
        assertEquals(1, warningsOnBuilding(element(), device(),
            new Object[]{other("one"), other("two")}));
        warnings.clear();
        assertEquals(1, warningsOnBuilding(
            new Object[]{other("one"), other("two")}, element(), device()));
    }

    @Test
    public void noDeviceDetectionWritesNoWarning() throws Exception {
        assertEquals(0, warningsOnBuilding(element()));
    }
}
