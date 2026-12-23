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

package fiftyone.pipeline.agentsignature.data;

import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;

import java.time.OffsetDateTime;

/**
 * What the Agent Signature Element found in a request's Web Bot Auth
 * headers. Every Property can say it has no value together with the reason
 * why, and only {@link #getAgentSignature()} and
 * {@link #getAgentSignatureReason()} always have a value.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L176-L218">Specification</a>
 */
public interface IAgentSignatureData extends ElementData {

    /**
     * The outcome, one of Absent, Invalid, Unverified, Timeout and Verified. Always has a value.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignature();

    /**
     * Why the outcome is what it is, one of the reason codes in Constants. Always has a value.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureReason();

    /**
     * The Signature-Agent member value exactly as the agent sent it.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureAgent();

    /**
     * The keyid signature parameter, being the thumbprint of the key the agent signed with.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureKeyId();

    /**
     * The RFC 9421 name of the algorithm settled on, or the name the agent asked for when the element does not verify that algorithm.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureAlgorithm();

    /**
     * The time the created parameter names, in UTC.
     * @return the value
     */
    AspectPropertyValue<OffsetDateTime> getAgentSignatureCreated();

    /**
     * The time the expires parameter names, in UTC.
     * @return the value
     */
    AspectPropertyValue<OffsetDateTime> getAgentSignatureExpires();

    /**
     * The nonce parameter, when the agent sent one. Checking that a nonce is never reused is the caller's job.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureNonce();

    /**
     * What the agent says it uses fetched pages for, from the key directory or else the agent card.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignaturePurpose();

    /**
     * The client_name field of the agent card.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureName();

    /**
     * The rfc9309-product-token field of the agent card, the name the agent answers to in a robots.txt file.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureProductToken();

    /**
     * The client_id field of the agent card, the address the card was fetched from.
     * @return the value
     */
    AspectPropertyValue<String> getAgentSignatureCardUrl();
}
