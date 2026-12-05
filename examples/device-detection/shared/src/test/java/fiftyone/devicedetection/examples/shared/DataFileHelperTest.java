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

package fiftyone.devicedetection.examples.shared;

import fiftyone.pipeline.core.configuration.ElementOptions;
import fiftyone.pipeline.core.configuration.PipelineOptions;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import org.junit.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Tests of {@link DataFileHelper#useDataFile} and of the notes about the
 * Enterprise data file and a paid resource key.
 */
public class DataFileHelperTest {

    private static final String ENGINE = "DeviceDetectionHashEngine";

    /**
     * The engine with the builder name is given the data file.
     */
    @Test
    public void useDataFile_GivesTheEngineTheFile() {
        PipelineOptions options = optionsWith(ENGINE);
        DataFileHelper.useDataFile(options, ENGINE, "given.dat");
        assertEquals("given.dat", options.find(ENGINE, "DataFile"));
    }

    /**
     * With no engine of that builder name the data file would be dropped
     * silently, so the helper throws, naming the builder.
     */
    @Test
    public void useDataFile_ThrowsWhenNoEngineMatches() {
        PipelineOptions options = optionsWith("OtherEngine");
        try {
            DataFileHelper.useDataFile(options, ENGINE, "given.dat");
            fail("Expected an IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains(ENGINE));
        }
        assertEquals("options.dat", options.find("OtherEngine", "DataFile"));
    }

    private static PipelineOptions optionsWith(String builderName) {
        ElementOptions element = new ElementOptions();
        element.builderName = builderName;
        element.buildParameters.put("DataFile", "options.dat");
        PipelineOptions options = new PipelineOptions();
        options.elements.add(element);
        return options;
    }

    /**
     * Only the properties the engine does not have are missing, in the
     * order asked for, whatever the case of their names.
     */
    @Test
    public void missingProperties_GivesThoseTheEngineLacks() {
        List<ElementPropertyMetaData> properties = Arrays.asList(
                property("IsMobile"), property("platformname"),
                property("PlatformVersion"), property("BrowserName"),
                property("browserversion"), property("HardwareVendor"));
        assertEquals(Arrays.asList("HardwareName"),
                DataFileHelper.missingProperties(true, properties,
                        DataFileHelper.PAID_PROPERTIES));
        assertEquals(Collections.emptyList(),
                DataFileHelper.missingProperties(true, properties, "IsMobile"));
    }

    /**
     * When the key's list of properties has not loaded, which properties
     * the key has is not known, so none is given as missing, even with an
     * empty list.
     */
    @Test
    public void missingProperties_ListNotLoaded_GivesNone() {
        assertEquals(Collections.emptyList(),
                DataFileHelper.missingProperties(false,
                        Collections.<ElementPropertyMetaData>emptyList(),
                        DataFileHelper.PAID_PROPERTIES));
    }

    /**
     * The note names the missing properties, says they need a paid
     * Resource Key, how to add them to a paid key, and ends with the link
     * it is given.
     */
    @Test
    public void writePaidKeyNote_NamesThePropertiesAndLinks() {
        assertEquals(System.lineSeparator() + "The Resource Key in use does " +
                "not include PlatformName, PlatformVersion, BrowserName, " +
                "BrowserVersion, HardwareVendor and HardwareName, which " +
                "need a paid Resource Key. If yours is paid, add them " +
                "on the configuration page. If it is free, contact us about " +
                "a paid one at " + CONTACT_US + System.lineSeparator(),
                write(output -> DataFileHelper.writePaidKeyNote(output,
                        Arrays.asList(DataFileHelper.PAID_PROPERTIES),
                        CONTACT_US)));
        assertTrue(write(output -> DataFileHelper.writePaidKeyNote(output,
                        Collections.singletonList("HardwareName"), CONTACT_US))
                .contains("include HardwareName, which needs a paid Resource " +
                        "Key. If yours is paid, add it on the configuration " +
                        "page."));
        assertEquals("", write(output -> DataFileHelper.writePaidKeyNote(
                output, Collections.<String>emptyList(), CONTACT_US)));
    }

    private static final String CONTACT_US =
            FindOutMore.link("contact-us", "test-example", "paid-properties");

    private static ElementPropertyMetaData property(String name) {
        return new ElementPropertyMetaDataDefault(
                name, null, "Test", String.class, true);
    }

    private static String write(Consumer<PrintWriter> writer) {
        StringWriter text = new StringWriter();
        writer.accept(new PrintWriter(text));
        return text.toString();
    }
}
