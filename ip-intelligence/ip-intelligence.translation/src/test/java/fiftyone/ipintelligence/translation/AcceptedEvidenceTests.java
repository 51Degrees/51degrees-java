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

package fiftyone.ipintelligence.translation;

import fiftyone.ipintelligence.translation.flowelements.CountriesTranslationEngineBuilder;
import fiftyone.ipintelligence.translation.flowelements.CountryCodeTranslationEngineBuilder;
import fiftyone.pipeline.core.flowelements.FlowElement;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertEquals;

/**
 * An Element accepts only the Evidence that can change its results. The
 * country code engine always gives English names, so it accepts none, and
 * the countries engine takes the language from the Evidence.
 *
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/advertize-accepted-evidence.md">Specification</a>
 */
public class AcceptedEvidenceTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    private static void assertAccepts(
        boolean expected,
        FlowElement<?, ?> engine) {
        for (String key : new String[] {"query.translation",
            "query.accept-language", "header.accept-language"}) {
            assertEquals(
                key,
                expected,
                engine.getEvidenceKeyFilter().include(key));
        }
    }

    @Test
    public void countryCodeEngine_AcceptsNoEvidence() throws Exception {
        try (FlowElement<?, ?> engine =
            new CountryCodeTranslationEngineBuilder(LOGGERS).build()) {
            assertAccepts(false, engine);
        }
    }

    @Test
    public void countriesEngine_AcceptsTheLanguageKeys() throws Exception {
        try (FlowElement<?, ?> engine =
            new CountriesTranslationEngineBuilder(LOGGERS).build()) {
            assertAccepts(true, engine);
        }
    }
}
