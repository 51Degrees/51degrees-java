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

/**
 * The algorithm a signature is to be checked with, together with whether
 * this element can check it.
 */
final class AlgorithmResolution {

    private final String name;
    private final boolean supported;

    /**
     * Construct a resolution.
     * @param name the algorithm name to report
     * @param supported true when this element verifies the algorithm
     */
    AlgorithmResolution(String name, boolean supported) {
        this.name = name;
        this.supported = supported;
    }

    /**
     * @return the name to report through the AgentSignatureAlgorithm
     * property, being the RFC 9421 registry name when one was settled on,
     * and otherwise whatever the signature or the key said
     */
    String getName() {
        return name;
    }

    /**
     * @return true when this element verifies signatures made with the
     * algorithm
     */
    boolean isSupported() {
        return supported;
    }
}
