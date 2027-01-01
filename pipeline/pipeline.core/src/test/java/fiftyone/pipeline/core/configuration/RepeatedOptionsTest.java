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

package fiftyone.pipeline.core.configuration;

import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.core.testclasses.flowelements.ListSplitterElement;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Tests for a configuration file that gives an option more than once.
 */
public class RepeatedOptionsTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private PipelineOptions optionsWithTwoLengths() throws Exception {
        String xml = "<PipelineOptions><Elements><Element>"
            + "<BuilderName>ListSplitterElement</BuilderName>"
            + "<BuildParameters>"
            + "<MaxLength>fifty</MaxLength>"
            + "<MaxLength>60</MaxLength>"
            + "</BuildParameters>"
            + "</Element></Elements></PipelineOptions>";
        File file = folder.newFile();
        Files.write(file.toPath(), xml.getBytes(StandardCharsets.UTF_8));
        return PipelineOptionsFactory.getOptionsFromFile(file);
    }

    /** Only the last value is read where the option holds one. */
    @Test
    public void optionThatHoldsOneValue_TakesTheLast() throws Exception {
        try (Pipeline pipeline = new PipelineBuilder()
                .buildFromConfiguration(optionsWithTwoLengths())) {
            assertEquals(60,
                pipeline.getElement(ListSplitterElement.class)
                    .getMaxLength());
        }
    }

    @Test
    public void getValues_GivesEachInOrder_AndTheMapHoldsTheLast()
            throws Exception {
        PipelineOptions options = optionsWithTwoLengths();
        Map<String, Object> parameters =
            options.elements.get(0).buildParameters;

        assertEquals(Arrays.<Object>asList("fifty", "60"),
            MapAdapter.getValues(parameters, "MaxLength"));
        assertEquals("60", parameters.get("MaxLength"));
        assertEquals("60", options.find("ListSplitterElement", "MaxLength"));
    }

    /** A value set in code takes the place of every one in the file. */
    @Test
    public void getValues_ValueReplacedInCode_GivesThatOne()
            throws Exception {
        PipelineOptions options = optionsWithTwoLengths();
        options.replace("ListSplitterElement", "MaxLength", "70");

        assertEquals(Collections.<Object>singletonList("70"),
            MapAdapter.getValues(
                options.elements.get(0).buildParameters, "MaxLength"));
    }
}
