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

import java.time.Instant;

/**
 * What the element found for one signature, filled in as the checks run
 * and then written into the Element Data.
 */
final class AgentSignatureOutcome {
    String status;
    String reason;
    String agent;
    String keyId;
    String algorithm;
    Instant created;
    Instant expires;
    String nonce;
    String purpose;
    String name;
    String productToken;
    String cardUrl;
    /** True once the key directory has been read. */
    boolean directoryWasRead;
    /**
     * The key address whose card the registries may give, looked for once
     * the request's outcome is decided.
     */
    String cardKeyUrl;
    /**
     * Why a Property the signature did not carry has no value, which
     * depends on how far the checks went.
     */
    String missingDetailMessage = Messages.NO_VALUE_DETAIL_ABSENT;
}
