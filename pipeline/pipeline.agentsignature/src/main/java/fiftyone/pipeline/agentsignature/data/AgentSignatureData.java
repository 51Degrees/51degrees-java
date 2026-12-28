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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.slf4j.Logger;

import java.time.OffsetDateTime;

/**
 * The Element Data the Agent Signature Element adds to each request. The
 * values are held in a map whose keys are matched without regard to case.
 */
public class AgentSignatureData
    extends ElementDataBase
    implements IAgentSignatureData {

    /**
     * Construct the Element Data for one request.
     * @param logger used for logging
     * @param flowData the request the data belongs to
     */
    public AgentSignatureData(Logger logger, FlowData flowData) {
        super(logger, flowData);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignature() {
        return value(Constants.PROPERTY_STATUS);
    }

    /**
     * Set the value of AgentSignature.
     * @param value the value
     */
    public void setAgentSignature(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_STATUS, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureReason() {
        return value(Constants.PROPERTY_REASON);
    }

    /**
     * Set the value of AgentSignatureReason.
     * @param value the value
     */
    public void setAgentSignatureReason(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_REASON, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureAgent() {
        return value(Constants.PROPERTY_AGENT);
    }

    /**
     * Set the value of AgentSignatureAgent.
     * @param value the value
     */
    public void setAgentSignatureAgent(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_AGENT, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureKeyId() {
        return value(Constants.PROPERTY_KEY_ID);
    }

    /**
     * Set the value of AgentSignatureKeyId.
     * @param value the value
     */
    public void setAgentSignatureKeyId(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_KEY_ID, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureAlgorithm() {
        return value(Constants.PROPERTY_ALGORITHM);
    }

    /**
     * Set the value of AgentSignatureAlgorithm.
     * @param value the value
     */
    public void setAgentSignatureAlgorithm(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_ALGORITHM, value);
    }

    @Override
    public AspectPropertyValue<OffsetDateTime> getAgentSignatureCreated() {
        return value(Constants.PROPERTY_CREATED);
    }

    /**
     * Set the value of AgentSignatureCreated.
     * @param value the value
     */
    public void setAgentSignatureCreated(AspectPropertyValue<OffsetDateTime> value) {
        put(Constants.PROPERTY_CREATED, value);
    }

    @Override
    public AspectPropertyValue<OffsetDateTime> getAgentSignatureExpires() {
        return value(Constants.PROPERTY_EXPIRES);
    }

    /**
     * Set the value of AgentSignatureExpires.
     * @param value the value
     */
    public void setAgentSignatureExpires(AspectPropertyValue<OffsetDateTime> value) {
        put(Constants.PROPERTY_EXPIRES, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureNonce() {
        return value(Constants.PROPERTY_NONCE);
    }

    /**
     * Set the value of AgentSignatureNonce.
     * @param value the value
     */
    public void setAgentSignatureNonce(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_NONCE, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignaturePurpose() {
        return value(Constants.PROPERTY_PURPOSE);
    }

    /**
     * Set the value of AgentSignaturePurpose.
     * @param value the value
     */
    public void setAgentSignaturePurpose(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_PURPOSE, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureName() {
        return value(Constants.PROPERTY_NAME);
    }

    /**
     * Set the value of AgentSignatureName.
     * @param value the value
     */
    public void setAgentSignatureName(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_NAME, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureProductToken() {
        return value(Constants.PROPERTY_PRODUCT_TOKEN);
    }

    /**
     * Set the value of AgentSignatureProductToken.
     * @param value the value
     */
    public void setAgentSignatureProductToken(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_PRODUCT_TOKEN, value);
    }

    @Override
    public AspectPropertyValue<String> getAgentSignatureCardUrl() {
        return value(Constants.PROPERTY_CARD_URL);
    }

    /**
     * Set the value of AgentSignatureCardUrl.
     * @param value the value
     */
    public void setAgentSignatureCardUrl(AspectPropertyValue<String> value) {
        put(Constants.PROPERTY_CARD_URL, value);
    }

    @SuppressWarnings("unchecked")
    private <T> AspectPropertyValue<T> value(String name) {
        return (AspectPropertyValue<T>) get(name);
    }
}
