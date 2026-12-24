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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One signature offered by the request, being the pairing of a member of
 * the 'Signature-Input' header with the member of the 'Signature' header
 * that carries the same label.
 */
final class SignatureCandidate {

    private final String label;

    private final List<SfItem> coveredComponents;

    private final String signatureParams;

    private final byte[] signature;

    private final Long created;

    private final Long expires;

    private final String keyId;

    private final String tag;

    private final boolean tagIsString;

    private final String nonce;

    private final String algorithm;

    /**
     * Construct a candidate from the two parsed header members.
     * @param label the label the two members share
     * @param input the 'Signature-Input' member, which must hold an inner
     *              list
     * @param signature the signature bytes
     */
    SignatureCandidate(String label, SfMember input, byte[] signature) {
        this.label = label;
        this.coveredComponents = input.getInnerList();
        this.signatureParams = StructuredFieldSerializer.serialize(input);
        this.signature = signature;
        this.created = input.tryGetLongParameter("created");
        this.expires = input.tryGetLongParameter("expires");
        this.keyId = input.getStringParameter("keyid");
        this.tag = input.getStringParameter("tag");
        this.tagIsString = input.tryGetParameter("tag") instanceof String;
        this.nonce = input.getStringParameter("nonce");
        this.algorithm = input.getStringParameter("alg");
    }

    /**
     * @return the label the two headers share, for example 'sig1'
     */
    String getLabel() {
        return label;
    }

    /**
     * @return the components the signature covers, in the order the signer
     * listed them
     */
    List<SfItem> getCoveredComponents() {
        return coveredComponents;
    }

    /**
     * The strict serialization of the 'Signature-Input' member value, being
     * the inner list of covered components with its parameters written the
     * one way RFC 8941 section 4.1 allows. RFC 9421 section 2.3 has the
     * signer build the last line of the signature base from this form, so
     * the verifier rebuilds from the same form rather than from the text as
     * the agent happened to write it.
     * @return the signature parameters
     */
    String getSignatureParams() {
        return signatureParams;
    }

    /**
     * @return the signature bytes from the 'Signature' header
     */
    byte[] getSignature() {
        return signature;
    }

    /**
     * @return the 'created' parameter as Unix seconds, or null when absent
     */
    Long getCreated() {
        return created;
    }

    /**
     * @return the 'expires' parameter as Unix seconds, or null when absent
     */
    Long getExpires() {
        return expires;
    }

    /**
     * @return the 'keyid' parameter, being the thumbprint of the public
     * key, or null when absent
     */
    String getKeyId() {
        return keyId;
    }

    /**
     * @return the 'tag' parameter, which Web Bot Auth requires to be
     * 'web-bot-auth', or null when absent
     */
    String getTag() {
        return tag;
    }

    /**
     * @return true where the 'tag' parameter was written as a String, which
     * the directory tag must be
     */
    boolean isTagString() {
        return tagIsString;
    }

    /**
     * @return the 'nonce' parameter, or null when absent
     */
    String getNonce() {
        return nonce;
    }

    /**
     * @return the 'alg' parameter, or null when absent. The parameter is
     * optional, because the key normally says which algorithm it is for.
     */
    String getAlgorithm() {
        return algorithm;
    }

    /**
     * Build the list of signatures the request offers, being every label
     * that appears in both headers with an inner list of covered components
     * and a byte sequence signature.
     * @param input the parsed 'Signature-Input' header
     * @param signature the parsed 'Signature' header
     * @return the signatures found, or null when a label appears in one
     * header without the other, or when a member is not of the shape the
     * standard requires, which the element reports as Malformed
     */
    static List<SignatureCandidate> tryBuild(
        SfDictionary input,
        SfDictionary signature) {
        if (input == null ||
            signature == null ||
            input.size() == 0 ||
            input.size() != signature.size()) {
            return null;
        }

        List<SignatureCandidate> result = new ArrayList<>(input.size());
        for (Map.Entry<String, SfMember> entry : input.members()) {
            if (entry.getValue().isInnerList() == false) {
                return null;
            }
            SfMember signatureMember = signature.get(entry.getKey());
            if (signatureMember == null) {
                return null;
            }
            if (signatureMember.isInnerList() ||
                (signatureMember.getItem().getValue() instanceof byte[]) ==
                    false) {
                return null;
            }
            result.add(new SignatureCandidate(
                entry.getKey(),
                entry.getValue(),
                (byte[]) signatureMember.getItem().getValue()));
        }
        return result;
    }
}
