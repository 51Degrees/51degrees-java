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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the published Web Bot Auth test vectors the parsing tests use,
 * which are held under the test resources folder 'fixtures'.
 */
final class ParsingFixtures {

    private static final String FOLDER =
        "/fiftyone/pipeline/agentsignature/fixtures/";

    /** The origin the vectors name as their agent. */
    static final String SIGNATURE_AGENT_ORIGIN =
        "https://signature-agent.test";

    /** Where the keys of that origin are fetched from. */
    static final String SIGNATURE_AGENT_DIRECTORY_URL =
        SIGNATURE_AGENT_ORIGIN +
        "/.well-known/http-message-signatures-directory";

    /** The thumbprint of the Ed25519 test key. */
    static final String ED25519_THUMBPRINT =
        "poqkLGiymh_W0uP6PZFw-dvez3QJT5SolqXBCW38r0U";

    /** The thumbprint of the RSA test key. */
    static final String RSA_THUMBPRINT =
        "oD0HwocPBSfpNy5W3bpJeyFGY_IQ_YpqxSjQ3Yd-CLA";

    private ParsingFixtures() {
    }

    /** One signed request from the architecture vectors. */
    static final class SignedRequestVector {
        String targetUrl;
        String nonce;
        String label;
        String signature;
        String signatureInput;
        String signatureAgent;
        String keyId;
        String algorithm;
    }

    /** One 'Signature-Agent' header case. */
    static final class SignatureAgentVector {
        String name;
        String header;
        final List<SignatureAgentVectorEntry> entries = new ArrayList<>();

        @Override
        public String toString() {
            return name;
        }
    }

    /** One member a 'Signature-Agent' header case states. */
    static final class SignatureAgentVectorEntry {
        String label;
        String uri;
        String type;
    }

    /** @return the four requests whose signatures have already expired */
    static List<SignedRequestVector> architectureV1() {
        return readSignedRequests("web_bot_auth_architecture_v1.json");
    }

    /** @return the four requests whose signatures are valid until 2124 */
    static List<SignedRequestVector> architectureV2() {
        return readSignedRequests("web_bot_auth_architecture_v2.json");
    }

    /** @return the 'Signature-Agent' header cases */
    static List<SignatureAgentVector> signatureAgents() {
        JSONArray document = new JSONArray(read(
            "web_bot_auth_signature_agent_v1.json"));
        List<SignatureAgentVector> result = new ArrayList<>();
        for (int i = 0; i < document.length(); i++) {
            JSONObject item = document.getJSONObject(i);
            SignatureAgentVector vector = new SignatureAgentVector();
            vector.name = item.getString("name");
            vector.header = item.getString("header");
            JSONArray entries = item.getJSONArray("entries");
            for (int j = 0; j < entries.length(); j++) {
                JSONObject entry = entries.getJSONObject(j);
                SignatureAgentVectorEntry value =
                    new SignatureAgentVectorEntry();
                value.label = entry.getString("label");
                value.uri = entry.getString("uri");
                value.type = entry.getString("type");
                vector.entries.add(value);
            }
            result.add(vector);
        }
        return result;
    }

    private static String read(String name) {
        return StructuredFieldConformanceTests.readResource(FOLDER + name);
    }

    private static List<SignedRequestVector> readSignedRequests(String name) {
        JSONArray document = new JSONArray(read(name));
        List<SignedRequestVector> result = new ArrayList<>();
        for (int i = 0; i < document.length(); i++) {
            JSONObject item = document.getJSONObject(i);
            SignedRequestVector vector = new SignedRequestVector();
            vector.targetUrl = item.getString("target_url");
            vector.nonce = item.getString("nonce");
            vector.label = item.getString("label");
            vector.signature = item.getString("signature");
            vector.signatureInput = item.getString("signature_input");
            vector.signatureAgent = item.optString("signature_agent", null);
            vector.keyId = "RSA".equals(
                item.getJSONObject("key").getString("kty"))
                ? RSA_THUMBPRINT
                : ED25519_THUMBPRINT;
            vector.algorithm = readParameter(vector.signatureInput, "alg");
            result.add(vector);
        }
        return result;
    }

    private static String readParameter(String input, String name) {
        String marker = ";" + name + "=\"";
        int start = input.indexOf(marker);
        if (start < 0) {
            return null;
        }
        start += marker.length();
        int end = input.indexOf('"', start);
        return end < 0 ? null : input.substring(start, end);
    }
}
