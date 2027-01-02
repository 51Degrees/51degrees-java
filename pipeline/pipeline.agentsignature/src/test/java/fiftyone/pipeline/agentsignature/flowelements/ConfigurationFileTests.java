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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.configuration.PipelineOptionsFactory;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The element can be built from a configuration file, by its builder's
 * name, with the builder's setters as build parameters.
 */
public class ConfigurationFileTests {

    @TempDir
    Path folder;

    @Test
    public void elementBuiltFromAConfigurationFileTakesItsParameters()
        throws Exception {
        String xml = "<PipelineOptions><Elements><Element>" +
            "<BuilderName>AgentSignatureElementBuilder</BuilderName>" +
            "<BuildParameters>" +
            "<FetchTimeout>1234</FetchTimeout>" +
            "<AllowInlineDirectory>true</AllowInlineDirectory>" +
            "<FixedScheme>https</FixedScheme>" +
            "</BuildParameters>" +
            "</Element></Elements></PipelineOptions>";
        Path file = folder.resolve("pipeline.xml");
        Files.write(file, xml.getBytes(StandardCharsets.UTF_8));
        PipelineOptions options =
            PipelineOptionsFactory.getOptionsFromFile(file.toFile());
        try (Pipeline pipeline = new PipelineBuilder()
                .setAutoCloseElements(true)
                .buildFromConfiguration(options)) {
            AgentSignatureElement element =
                pipeline.getElement(AgentSignatureElement.class);
            assertNotNull(element);
            assertEquals(1234L, read(element, "fetchTimeoutMillis"));
            assertEquals(true, read(element, "allowInlineDirectory"));
            assertEquals("https", read(element, "fixedScheme"));
            try (FlowData data = pipeline.createFlowData()) {
                data.process();
                assertEquals(Constants.STATUS_ABSENT,
                    data.get(IAgentSignatureData.class)
                        .getAgentSignature().getValue());
            }
        }
    }

    /**
     * Each Registry entry adds one, in the order of the file. Of two entries
     * for an option that holds one value, the last counts.
     */
    @Test
    public void everyRegistryInAConfigurationFileIsAdded() throws Exception {
        String xml = "<PipelineOptions><Elements><Element>" +
            "<BuilderName>AgentSignatureElementBuilder</BuilderName>" +
            "<BuildParameters>" +
            "<Registry>https://one.example/cards</Registry>" +
            "<FetchTimeout>1234</FetchTimeout>" +
            "<Registry>https://two.example/cards</Registry>" +
            "<FetchTimeout>2345</FetchTimeout>" +
            "</BuildParameters>" +
            "</Element></Elements></PipelineOptions>";
        Path file = folder.resolve("registries.xml");
        Files.write(file, xml.getBytes(StandardCharsets.UTF_8));
        PipelineOptions options =
            PipelineOptionsFactory.getOptionsFromFile(file.toFile());
        try (Pipeline pipeline = new PipelineBuilder()
                .setAutoCloseElements(true)
                .buildFromConfiguration(options)) {
            AgentSignatureElement element =
                pipeline.getElement(AgentSignatureElement.class);
            List<String> urls = new ArrayList<>();
            for (RegistrySet.Registry registry :
                element.getRegistries().getAll()) {
                urls.add(registry.url);
            }
            assertEquals(
                Arrays.asList(
                    "https://one.example/cards",
                    "https://two.example/cards"),
                urls);
            assertEquals(2345L, read(element, "fetchTimeoutMillis"));
        }
    }

    /** A fixed scheme that is neither http nor https fails the build. */
    @Test
    public void fixedSchemeOfAnotherValueFailsTheBuild() throws Exception {
        for (String scheme : new String[]{"HTTPS", "ftp", "https:"}) {
            String xml = "<PipelineOptions><Elements><Element>" +
                "<BuilderName>AgentSignatureElementBuilder</BuilderName>" +
                "<BuildParameters><FixedScheme>" + scheme +
                "</FixedScheme></BuildParameters>" +
                "</Element></Elements></PipelineOptions>";
            Path file = folder.resolve("fixed.xml");
            Files.write(file, xml.getBytes(StandardCharsets.UTF_8));
            PipelineOptions options =
                PipelineOptionsFactory.getOptionsFromFile(file.toFile());
            Exception thrown = assertThrows(Exception.class,
                () -> new PipelineBuilder().buildFromConfiguration(options)
                    .close());
            Throwable cause = thrown;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            assertEquals(Messages.EXCEPTION_FIXED_SCHEME, cause.getMessage());
        }
    }

    private static Object read(AgentSignatureElement element, String name)
        throws Exception {
        Field field = AgentSignatureElement.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(element);
    }
}
