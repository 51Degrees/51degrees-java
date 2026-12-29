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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Signs a request the way a Web Bot Auth agent does, with the Ed25519 test
 * key of RFC 9421 Appendix B.1.4, so the tests can make every kind of
 * signature the element has to read. The signing is done by the test's own
 * RFC 8032 signer, so it runs on every Java version the package supports.
 */
final class RequestSigner {

    /** The origin the test key directory is published at. */
    static final String SIGNATURE_AGENT_ORIGIN = "https://signature-agent.test";

    /** The address the test key directory is served from. */
    static final String SIGNATURE_AGENT_DIRECTORY_URL =
        SIGNATURE_AGENT_ORIGIN +
        "/.well-known/http-message-signatures-directory";

    /** The RFC 7638 thumbprint of the RFC 9421 test Ed25519 key. */
    static final String ED25519_THUMBPRINT =
        "poqkLGiymh_W0uP6PZFw-dvez3QJT5SolqXBCW38r0U";

    /** The private part of the RFC 9421 test Ed25519 key. */
    private static final String ED25519_D =
        "n4Ni-HpISpVObnQMW0wOhCKROaIKqKtW_2ZYb2p9KcU";

    /** The public part of the RFC 9421 test Ed25519 key. */
    static final String ED25519_X =
        "JrQLj5P_89iXES9-vFgrIy29clF9CC_oPPsw3c5D0bs";

    /** The public key as a key directory holds it. */
    static final String ED25519_PUBLIC_JWK =
        "{\"kty\":\"OKP\",\"kid\":\"test-key-ed25519\",\"crv\":\"Ed25519\"," +
        "\"x\":\"" + ED25519_X + "\"}";

    /** 1 January 2025, when the signatures are made. */
    static final long CREATED = 1735689600L;

    /** A time far enough ahead that the signatures never expire. */
    static final long EXPIRES = 4889289600L;

    private RequestSigner() {
    }

    /** What to sign and how. */
    static final class Options {
        String label = "sig1";
        String host = "example.com";
        String signatureAgent = SIGNATURE_AGENT_ORIGIN;
        String signatureAgentLabel = "agent1";
        /**
         * Parameters written after the signature-agent component's name,
         * and after its key where it has one, for example ";tr".
         */
        String agentComponentParameters = "";
        /** Write the component's key as a Token rather than a String. */
        boolean agentKeyAsToken = false;
        /**
         * Parameters written after the Signature-Agent member's value, for
         * example ";type=directory".
         */
        String agentMemberParameters = "";
        /** Write keyid as a Token rather than a String. */
        boolean keyIdAsToken = false;
        /** Write nonce as a Token rather than a String. */
        boolean nonceAsToken = false;
        /** Write alg as a Token rather than a String. */
        boolean algorithmAsToken = false;
        long created = CREATED;
        long expires = EXPIRES;
        boolean coverAuthority = true;
        /** Components covered after the authority, each a name and a value. */
        String[][] derived = {};
        String keyId = ED25519_THUMBPRINT;
        String algorithm = "ed25519";
        String tag = "web-bot-auth";
        /** Write the tag as a Token rather than a String. */
        boolean tagAsToken = false;
        String nonce;
        boolean omitKeyId = false;
        /**
         * An RSA private key to sign with, using RSA-PSS with SHA-512, in
         * place of the test Ed25519 key.
         */
        java.security.PrivateKey rsaPssKey;
        /**
         * How many components named "host";x=1, "host";x=2 and so on are
         * covered after the others, each a distinct identifier whose value
         * is the host.
         */
        int hostComponents = 0;
    }

    /** The three headers of a signed request. */
    static final class Signed {
        String signature;
        String signatureInput;
        String signatureAgent;
        String signatureBase;
    }

    /**
     * Sign a signature base with the test Ed25519 key.
     * @param base the signature base
     * @return the signature as a Base64 Byte Sequence value
     */
    static String signBase(String base) {
        return Base64.getEncoder().encodeToString(Ed25519Signer.sign(
            Base64.getUrlDecoder().decode(ED25519_D),
            base.getBytes(StandardCharsets.US_ASCII)));
    }

    static Signed sign(Options options) {
        List<String[]> components = new ArrayList<>();
        if (options.coverAuthority) {
            components.add(new String[]{
                "\"@authority\"", options.host.toLowerCase(Locale.ROOT)});
        }
        for (String[] component : options.derived) {
            components.add(new String[]{
                "\"" + component[0] + "\"", component[1]});
        }
        String agentHeader = null;
        if (options.signatureAgent != null) {
            String quoted = "\"" + options.signatureAgent + "\"" +
                options.agentMemberParameters;
            if (options.signatureAgentLabel == null) {
                agentHeader = quoted;
                components.add(new String[]{
                    "\"signature-agent\"" + options.agentComponentParameters,
                    quoted});
            } else {
                agentHeader = options.signatureAgentLabel + "=" + quoted;
                String key = options.agentKeyAsToken ?
                    options.signatureAgentLabel :
                    "\"" + options.signatureAgentLabel + "\"";
                components.add(new String[]{
                    "\"signature-agent\";key=" + key +
                        options.agentComponentParameters,
                    quoted});
            }
        }
        for (int i = 1; i <= options.hostComponents; i++) {
            components.add(new String[]{"\"host\";x=" + i, options.host});
        }
        StringBuilder params = new StringBuilder("(");
        for (int i = 0; i < components.size(); i++) {
            if (i > 0) {
                params.append(' ');
            }
            params.append(components.get(i)[0]);
        }
        params.append(')');
        params.append(";created=").append(options.created);
        params.append(";expires=").append(options.expires);
        if (options.omitKeyId == false && options.keyIdAsToken) {
            params.append(";keyid=").append(options.keyId);
        } else if (options.omitKeyId == false) {
            params.append(";keyid=\"").append(options.keyId).append('"');
        }
        if (options.algorithm != null && options.algorithmAsToken) {
            params.append(";alg=").append(options.algorithm);
        } else if (options.algorithm != null) {
            params.append(";alg=\"").append(options.algorithm).append('"');
        }
        if (options.nonce != null && options.nonceAsToken) {
            params.append(";nonce=").append(options.nonce);
        } else if (options.nonce != null) {
            params.append(";nonce=\"").append(options.nonce).append('"');
        }
        if (options.tag != null && options.tagAsToken) {
            params.append(";tag=").append(options.tag);
        } else if (options.tag != null) {
            params.append(";tag=\"").append(options.tag).append('"');
        }
        StringBuilder base = new StringBuilder();
        for (String[] component : components) {
            base.append(component[0]).append(": ")
                .append(component[1]).append('\n');
        }
        base.append("\"@signature-params\": ").append(params);
        byte[] signature = options.rsaPssKey == null ?
            Ed25519Signer.sign(
                Base64.getUrlDecoder().decode(ED25519_D),
                base.toString().getBytes(StandardCharsets.US_ASCII)) :
            signRsaPss(options.rsaPssKey,
                base.toString().getBytes(StandardCharsets.US_ASCII));
        Signed signed = new Signed();
        signed.signature = options.label + "=:" +
            Base64.getEncoder().encodeToString(signature) + ":";
        signed.signatureInput = options.label + "=" + params;
        signed.signatureAgent = agentHeader;
        signed.signatureBase = base.toString();
        return signed;
    }

    private static byte[] signRsaPss(java.security.PrivateKey key, byte[] data) {
        try {
            java.security.Signature signer =
                java.security.Signature.getInstance("RSASSA-PSS");
            signer.setParameter(new java.security.spec.PSSParameterSpec(
                "SHA-512", "MGF1",
                java.security.spec.MGF1ParameterSpec.SHA512, 64, 1));
            signer.initSign(key);
            signer.update(data);
            return signer.sign();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
