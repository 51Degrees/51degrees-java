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

package fiftyone.pipeline.agentsignature.flowelements;

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The element's own verification, run through a Pipeline with the key
 * directory served from the test: a request signed with the RFC 9421
 * Ed25519 test key, and each way such a request can fail to verify.
 */
public class ElementVerificationTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** A minute and forty seconds after the signatures were made. */
    private static final Instant NOW = Instant.ofEpochSecond(1735689700L);

    private final FakeHttpClient http = new FakeHttpClient();
    // Requests run on several threads at once in the burst test.
    private final List<AutoCloseable> closeables =
        new CopyOnWriteArrayList<>();
    private AgentSignatureElement element;

    @AfterEach
    public void close() throws Exception {
        http.release();
        for (AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private Pipeline pipeline(AgentSignatureElementBuilder builder)
        throws Exception {
        element = builder.build();
        Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(element)
            .setAutoCloseElements(true)
            .build();
        closeables.add(pipeline);
        return pipeline;
    }

    private AgentSignatureElementBuilder builder() {
        return new AgentSignatureElementBuilder(LOGGERS)
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(() -> NOW)
            .setWaitBudget(5000);
    }

    private FlowData process(Pipeline pipeline, Map<String, Object> evidence)
        throws Exception {
        // The test reads the result after this returns, so the Flow Data
        // is closed after the test, or here where processing fails.
        FlowData data = pipeline.createFlowData();
        boolean kept = false;
        try {
            for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                data.addEvidence(entry.getKey(), entry.getValue());
            }
            data.process();
            closeables.add(0, data);
            kept = true;
            return data;
        } finally {
            if (kept == false) {
                data.close();
            }
        }
    }

    private static Map<String, Object> signed(RequestSigner.Options options) {
        RequestSigner.Signed signed = RequestSigner.sign(options);
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("header.host", "example.com");
        evidence.put("header.protocol", "https");
        evidence.put("header.signature", signed.signature);
        evidence.put("header.signature-input", signed.signatureInput);
        if (signed.signatureAgent != null) {
            evidence.put("header.signature-agent", signed.signatureAgent);
        }
        return evidence;
    }

    private static IAgentSignatureData result(FlowData data) {
        return data.get(IAgentSignatureData.class);
    }

    private static void assertOutcome(
        FlowData data,
        String status,
        String reason) {
        assertEquals(status, result(data).getAgentSignature().getValue());
        assertEquals(reason, result(data).getAgentSignatureReason().getValue());
    }

    private void serveKey() {
        http.addDirectory(
            RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            RequestSigner.ED25519_PUBLIC_JWK);
    }

    @Test
    public void ed25519SignatureVerifies() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.nonce = "abc";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        IAgentSignatureData result = result(data);
        assertEquals(RequestSigner.SIGNATURE_AGENT_ORIGIN,
            result.getAgentSignatureAgent().getValue());
        assertEquals(RequestSigner.ED25519_THUMBPRINT,
            result.getAgentSignatureKeyId().getValue());
        assertEquals("ed25519", result.getAgentSignatureAlgorithm().getValue());
        assertEquals(OffsetDateTime.ofInstant(
                Instant.ofEpochSecond(RequestSigner.CREATED), ZoneOffset.UTC),
            result.getAgentSignatureCreated().getValue());
        assertEquals(OffsetDateTime.ofInstant(
                Instant.ofEpochSecond(RequestSigner.EXPIRES), ZoneOffset.UTC),
            result.getAgentSignatureExpires().getValue());
        assertEquals("abc", result.getAgentSignatureNonce().getValue());
        assertFalse(result.getAgentSignaturePurpose().hasValue());
        assertEquals(Messages.NO_VALUE_PURPOSE_NOT_STATED,
            result.getAgentSignaturePurpose().getNoValueMessage());
        assertEquals(Messages.NO_VALUE_NO_CARD,
            result.getAgentSignatureName().getNoValueMessage());
    }

    @Test
    public void noSignatureIsAbsent() throws Exception {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("header.user-agent", "Mozilla/5.0");
        FlowData data = process(pipeline(builder()), evidence);
        assertOutcome(data, Constants.STATUS_ABSENT, Constants.REASON_NO_SIGNATURE);
        AspectPropertyValue<String> agent = result(data).getAgentSignatureAgent();
        assertFalse(agent.hasValue());
        assertEquals(Messages.NO_VALUE_DETAIL_ABSENT, agent.getNoValueMessage());
        assertEquals(0, http.getRequestCount());
        // The values shared by every request with no signature refuse a
        // change, so one caller cannot alter another request's answer.
        assertThrows(UnsupportedOperationException.class,
            () -> result(data).getAgentSignature().setValue("Verified"));
    }

    @Test
    public void expiredSignatureIsInvalid() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.expires = options.created + 10;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_EXPIRED);
    }

    @Test
    public void futureSignatureIsNotYetValid() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.created = NOW.getEpochSecond() + 3600;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_NOT_YET_VALID);
    }

    @Test
    public void signatureLongerThanTheMaximumLifetimeIsExpired()
        throws Exception {
        serveKey();
        FlowData data = process(
            pipeline(builder().setMaxLifetime(24L * 60 * 60 * 1000)),
            signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_EXPIRED);
    }

    @Test
    public void createdBeyondWhatJavaHoldsIsMalformed() throws Exception {
        serveKey();
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.put("header.signature-input",
            ((String) evidence.get("header.signature-input")).replace(
                "created=" + RequestSigner.CREATED,
                "created=999999999999999"));
        FlowData data = process(pipeline(builder()), evidence);
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_MALFORMED);
    }

    @Test
    public void missingKeyIdIsMissingParameter() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.omitKeyId = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_MISSING_PARAMETER);
    }

    @Test
    public void anotherTagIsTagMismatch() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.tag = "other";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_TAG_MISMATCH);
    }

    @Test
    public void tagWrittenAsATokenIsTagMismatch() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.tagAsToken = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_TAG_MISMATCH);
    }

    /**
     * RFC 9421 sections 2.1.2 and 2.3 make keyid, nonce and a component's
     * key Strings. Each written as a Token is not read.
     */
    @Test
    public void keyIdWrittenAsATokenIsMissingParameter() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.keyId = "test-key";
        options.keyIdAsToken = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_MISSING_PARAMETER);
    }

    @Test
    public void nonceWrittenAsATokenIsNotReported() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.nonce = "abc";
        options.nonceAsToken = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertFalse(result(data).getAgentSignatureNonce().hasValue());
    }

    /**
     * An alg written as a Token isn't read, so an alg the key isn't for
     * written that way is as if absent, and the key's own algorithm
     * verifies the signature.
     */
    @Test
    public void algWrittenAsATokenIsNotRead() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.algorithm = "rsa-pss-sha512";
        options.algorithmAsToken = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    /**
     * An RSA key whose modulus is shorter than 2048 bits counts as a key
     * that can't be read, so a request signed with it reports Invalid with
     * reason SignatureMismatch, and one signed with a 2048 bit key
     * verifies.
     */
    @Test
    public void rsaKeyOf1536BitsGivesSignatureMismatch() throws Exception {
        assertRsaKeyOutcome(1536, Constants.STATUS_INVALID,
            Constants.REASON_SIGNATURE_MISMATCH);
    }

    /**
     * A 2047 bit RSA key is one bit under the floor, so a request signed
     * with it reports Invalid with reason SignatureMismatch.
     */
    @Test
    public void rsaKeyOf2047BitsGivesSignatureMismatch() throws Exception {
        assertRsaKeyOutcome(2047, Constants.STATUS_INVALID,
            Constants.REASON_SIGNATURE_MISMATCH);
    }

    /**
     * A 2048 bit RSA key is at the floor, so a request signed with it
     * verifies.
     */
    @Test
    public void rsaKeyOf2048BitsVerifies() throws Exception {
        assertRsaKeyOutcome(2048, Constants.STATUS_VERIFIED,
            Constants.REASON_VERIFIED);
    }

    private void assertRsaKeyOutcome(int bits, String status, String reason)
        throws Exception {
        try {
            java.security.Signature.getInstance("RSASSA-PSS");
        } catch (java.security.NoSuchAlgorithmException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                "This Java version has no RSA-PSS.");
        }
        java.security.KeyPairGenerator generator =
            java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        java.security.KeyPair pair = generator.generateKeyPair();
        java.security.interfaces.RSAPublicKey publicKey =
            (java.security.interfaces.RSAPublicKey) pair.getPublic();
        http.addDirectory(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            "{\"kty\":\"RSA\",\"kid\":\"rsa-test\",\"n\":\"" +
                unsignedBase64Url(publicKey.getModulus()) + "\",\"e\":\"" +
                unsignedBase64Url(publicKey.getPublicExponent()) + "\"}");
        RequestSigner.Options options = new RequestSigner.Options();
        options.keyId = "rsa-test";
        options.algorithm = "rsa-pss-sha512";
        options.rsaPssKey = pair.getPrivate();
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, status, reason);
    }

    private static String unsignedBase64Url(java.math.BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = java.util.Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(bytes);
    }

    @Test
    public void componentKeyWrittenAsATokenNamesNoAgent() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.agentKeyAsToken = true;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_UNVERIFIED, Constants.REASON_NO_AGENT);
    }

    @Test
    public void keyWrittenAsATokenOnAnotherHeaderIsComponentUnavailable()
        throws Exception {
        serveKey();
        for (String header : new String[]{"signature", "signature-input"}) {
            Map<String, Object> evidence = signed(new RequestSigner.Options());
            String input = (String) evidence.get("header.signature-input");
            // A Token key names no member, so the component can't be
            // rebuilt. The same key as a String is rebuilt, and the base
            // then differs from the one signed.
            evidence.put("header.signature-input", input.replaceFirst(
                "\\(", "(\"" + header + "\";key=sig1 "));
            assertOutcome(process(pipeline(builder()), evidence),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_COMPONENT_UNAVAILABLE);
            evidence.put("header.signature-input", input.replaceFirst(
                "\\(", "(\"" + header + "\";key=\"sig1\" "));
            assertOutcome(process(pipeline(builder()), evidence),
                Constants.STATUS_INVALID,
                Constants.REASON_SIGNATURE_MISMATCH);
        }
    }

    @Test
    public void noSignatureAgentIsNoAgent() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = null;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_UNVERIFIED, Constants.REASON_NO_AGENT);
    }

    @Test
    public void signatureCoveringNoAuthorityIsUnbound() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.coverAuthority = false;
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_UNBOUND_SIGNATURE);
    }

    @Test
    public void missingHostIsComponentUnavailable() throws Exception {
        serveKey();
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.remove("header.host");
        FlowData data = process(pipeline(builder()), evidence);
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_COMPONENT_UNAVAILABLE);
    }

    /**
     * A header value and the scheme are trimmed of spaces and tabs and of
     * nothing else. The base with any other character left on a header differs
     * from the one signed, and a scheme with one is not known.
     */
    @Test
    public void headerAndSchemeAreTrimmedOfSpacesAndTabsOnly()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        String params = "(\"@authority\" \"@scheme\" \"protocol\" " +
            "\"signature-agent\");created=" + RequestSigner.CREATED +
            ";expires=" + RequestSigner.EXPIRES + ";keyid=\"" +
            RequestSigner.ED25519_THUMBPRINT + "\";tag=\"web-bot-auth\"";
        String agent = "agent1=\"" + RequestSigner.SIGNATURE_AGENT_ORIGIN +
            "\"";
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("header.host", "example.com");
        evidence.put("header.signature-agent", agent);
        evidence.put("header.signature-input", "sig1=" + params);
        evidence.put("header.signature", "sig1=:" + RequestSigner.signBase(
            "\"@authority\": example.com\n\"@scheme\": https\n" +
            "\"protocol\": https\n\"signature-agent\": " + agent +
            "\n\"@signature-params\": " + params) + ":");
        evidence.put("header.protocol", "\t https \t");
        assertOutcome(process(pipeline, evidence),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        for (String kept : new String[]{"\u000b", "\f", "\u001f"}) {
            evidence.put("header.protocol", "https" + kept);
            evidence.put("server.request-scheme", "https");
            assertOutcome(process(pipeline, evidence),
                Constants.STATUS_INVALID,
                Constants.REASON_SIGNATURE_MISMATCH);
            evidence.remove("server.request-scheme");
            assertOutcome(process(pipeline, evidence),
                Constants.STATUS_UNVERIFIED,
                Constants.REASON_COMPONENT_UNAVAILABLE);
        }
    }

    /**
     * A covered value holding a character outside ASCII can't be rebuilt,
     * wherever it comes from. A value the signature does not cover changes
     * nothing.
     */
    @Test
    public void valueOutsideAsciiIsComponentUnavailable() throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        String[][] cases = {
            {"@path", "server.request-path", "/caf\u00e9"},
            {"@query", "server.request-query", "a=\u00e9"},
            {"@method", "server.request-method", "G\u00c9T"},
            {"@scheme", "header.protocol", "https\u00a0"},
            {"protocol", "header.protocol", "https\u00a0"},
            {"@target-uri", "header.protocol", "\u00a0https"},
            {"@target-uri", "server.request-path", "/caf\u00e9"},
            {"host", "header.host", "example.com\u2003"},
        };
        for (String[] item : cases) {
            Map<String, Object> evidence = signed(new RequestSigner.Options());
            evidence.put("server.request-method", "GET");
            evidence.put("server.request-path", "/");
            evidence.put("server.request-query", "");
            evidence.put(item[1], item[2]);
            String input = (String) evidence.get("header.signature-input");
            evidence.put("header.signature-input", input.replaceFirst(
                "\\(", "(\"" + item[0] + "\" "));
            FlowData data = process(pipeline, evidence);
            assertEquals(Constants.REASON_COMPONENT_UNAVAILABLE,
                result(data).getAgentSignatureReason().getValue(), item[0]);
            assertEquals(Constants.STATUS_UNVERIFIED,
                result(data).getAgentSignature().getValue(), item[0]);
        }
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.put("server.request-path", "/caf\u00e9");
        assertOutcome(process(pipeline, evidence),
            Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
    }

    @Test
    public void hostOfOnlySpacesIsComponentUnavailable() throws Exception {
        serveKey();
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.put("header.host", " ");
        FlowData data = process(pipeline(builder()), evidence);
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_COMPONENT_UNAVAILABLE);
    }

    /**
     * An empty port after the host is left out of '@authority' and
     * '@target-uri', as the default one is. The host Evidence keeps it.
     */
    @Test
    public void emptyPortIsLeftOutOfTheAuthorityAndTheTargetUri()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        String agent = "agent1=\"" + RequestSigner.SIGNATURE_AGENT_ORIGIN +
            "\"";
        for (String scheme : new String[]{"http", "https"}) {
            for (String authority : new String[]{"example.com", "[::1]"}) {
                String params = "(\"@authority\" \"@target-uri\" " +
                    "\"signature-agent\");created=" + RequestSigner.CREATED +
                    ";expires=" + RequestSigner.EXPIRES + ";keyid=\"" +
                    RequestSigner.ED25519_THUMBPRINT +
                    "\";tag=\"web-bot-auth\"";
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("header.host", authority + ":");
                evidence.put("header.protocol", scheme);
                evidence.put("server.request-path", "/p");
                evidence.put("server.request-query", "");
                evidence.put("header.signature-agent", agent);
                evidence.put("header.signature-input", "sig1=" + params);
                evidence.put("header.signature", "sig1=:" +
                    RequestSigner.signBase(
                        "\"@authority\": " + authority +
                        "\n\"@target-uri\": " + scheme + "://" + authority +
                        "/p\n\"signature-agent\": " + agent +
                        "\n\"@signature-params\": " + params) + ":");
                FlowData data = process(pipeline, evidence);
                assertOutcome(data,
                    Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
                assertEquals(authority + ":",
                    data.getEvidence().get("header.host"));
            }
        }
    }

    /**
     * A Host that starts with a colon names no host, so neither '@authority'
     * nor '@target-uri' can be rebuilt.
     */
    @Test
    public void hostThatStartsWithAColonIsComponentUnavailable()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        for (String host : new String[]{
            ":443", ":", ":8443", " :443", "::1"}) {
            for (String component : new String[]{
                "@authority", "@target-uri"}) {
                Map<String, Object> evidence =
                    signed(new RequestSigner.Options());
                evidence.put("header.host", host);
                evidence.put("server.request-path", "/p");
                evidence.put("server.request-query", "");
                evidence.put("header.signature-input",
                    evidence.get("header.signature-input").toString()
                        .replace("\"@authority\"", "\"" + component + "\""));
                assertOutcome(process(pipeline, evidence),
                    Constants.STATUS_UNVERIFIED,
                    Constants.REASON_COMPONENT_UNAVAILABLE);
            }
        }
    }

    /**
     * A component with sf, bs or tr can't be rebuilt, with a key or
     * without one, so the signature is Unverified with ComponentUnavailable.
     */
    @Test
    public void componentWithAFormParameterIsComponentUnavailable()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        for (String label : new String[]{"agent1", null}) {
            for (String form : new String[]{";sf", ";bs", ";tr"}) {
                RequestSigner.Options options = new RequestSigner.Options();
                options.signatureAgentLabel = label;
                options.agentComponentParameters = form;
                FlowData data = process(pipeline, signed(options));
                assertEquals(Constants.STATUS_UNVERIFIED,
                    result(data).getAgentSignature().getValue(),
                    "key " + label + " with " + form);
                assertEquals(Constants.REASON_COMPONENT_UNAVAILABLE,
                    result(data).getAgentSignatureReason().getValue(),
                    "key " + label + " with " + form);
            }
        }
    }

    /**
     * A component listed twice is Malformed whatever its type, and that is
     * found before the missing created is.
     */
    @Test
    public void repeatedComponentThatIsNotAStringIsMalformed()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        for (String repeated : new String[]{"1 1", "1 01", "a a"}) {
            Map<String, Object> evidence = signed(new RequestSigner.Options());
            String input = ((String) evidence.get("header.signature-input"))
                .replaceFirst("\\(", "(" + repeated + " ");
            for (String value : new String[]{
                input,
                input.replace(";created=" + RequestSigner.CREATED, "")}) {
                evidence.put("header.signature-input", value);
                assertOutcome(process(pipeline, evidence),
                    Constants.STATUS_INVALID, Constants.REASON_MALFORMED);
            }
        }
    }

    /**
     * A single component that is not a string can't be rebuilt.
     */
    @Test
    public void componentThatIsNotAStringIsComponentUnavailable()
        throws Exception {
        serveKey();
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.put("header.signature-input",
            ((String) evidence.get("header.signature-input"))
                .replaceFirst("\\(", "(1 "));
        assertOutcome(process(pipeline(builder()), evidence),
            Constants.STATUS_UNVERIFIED,
            Constants.REASON_COMPONENT_UNAVAILABLE);
    }

    @Test
    public void tamperedSignatureIsSignatureMismatch() throws Exception {
        serveKey();
        Map<String, Object> evidence = signed(new RequestSigner.Options());
        evidence.put("header.host", "example.org");
        FlowData data = process(pipeline(builder()), evidence);
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_SIGNATURE_MISMATCH);
    }

    @Test
    public void keyTheDirectoryDoesNotHoldIsUnknownKey() throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.keyId = "not-a-key";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID, Constants.REASON_UNKNOWN_KEY);
    }

    @Test
    public void keyPastItsExpiryIsKeyExpired() throws Exception {
        String expired = RequestSigner.ED25519_PUBLIC_JWK.replace(
            "}", ",\"exp\":" + (RequestSigner.CREATED - 60) + "}");
        http.addDirectory(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL, expired);
        FlowData data = process(pipeline(builder()),
            signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_KEY_EXPIRED);
    }

    /**
     * A key that names no curve is not an Ed25519 key, so the signature does
     * not check out, and the algorithm the signature named is reported.
     */
    @Test
    public void keyWithNoCurveIsSignatureMismatch() throws Exception {
        http.addDirectory(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            RequestSigner.ED25519_PUBLIC_JWK.replace(
                "\"crv\":\"Ed25519\",", ""));
        RequestSigner.Options options = new RequestSigner.Options();
        options.keyId = "test-key-ed25519";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_INVALID,
            Constants.REASON_SIGNATURE_MISMATCH);
        assertEquals("ed25519",
            result(data).getAgentSignatureAlgorithm().getValue());
    }

    /**
     * An EC key whose curve is P-256 in another case can't be read. One on
     * another curve is for another algorithm than the signature names.
     */
    @Test
    public void ecKeyWithItsCurveInAnotherCaseIsSignatureMismatch()
        throws Exception {
        String[][] cases = {
            {"p-256", Constants.STATUS_INVALID,
                Constants.REASON_SIGNATURE_MISMATCH},
            {"P-384", Constants.STATUS_UNVERIFIED,
                Constants.REASON_UNSUPPORTED_ALGORITHM},
        };
        for (String[] c : cases) {
            http.addDirectory(
                RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
                "{\"kty\":\"EC\",\"crv\":\"" + c[0] + "\",\"kid\":\"k\"," +
                    "\"x\":\"DIbIFztEMPD1C7DV2C-ACWnA_qELyoQZi8wj7r1dUUk\"," +
                    "\"y\":\"6OvRC6QScFkweId2jgM8dI5S4mo6l6VTxY0VyC3l6gA\"}");
            RequestSigner.Options options = new RequestSigner.Options();
            options.keyId = "k";
            options.algorithm = "ecdsa-p256-sha256";
            assertOutcome(process(pipeline(builder()), signed(options)),
                c[1], c[2]);
        }
    }

    @Test
    public void algorithmTheKeyIsNotForIsUnsupportedAlgorithm()
        throws Exception {
        serveKey();
        RequestSigner.Options options = new RequestSigner.Options();
        options.algorithm = "rsa-pss-sha512";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_UNSUPPORTED_ALGORITHM);
    }

    @Test
    public void cimdMemberLeadsToTheCardAndItsKeys() throws Exception {
        org.json.JSONObject card = new org.json.JSONArray(KeyFixtures.readText(
            "web_bot_auth_signature_agent_card_v1.json")).getJSONObject(0);
        http.add(card.getString("url"), new FakeHttpClient.Answer(
            200, Constants.JSON_MEDIA_TYPE,
            card.getJSONObject("card").toString()));
        http.addDirectory(
            card.getJSONObject("card").getString("jwks_uri"),
            RequestSigner.ED25519_PUBLIC_JWK);
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = card.getString("url");
        options.agentMemberParameters = ";type=\"cimd\"";
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals("Example Bot",
            result(data).getAgentSignatureName().getValue());
    }

    @Test
    public void inlineDirectoryIsUsedWhenAllowed() throws Exception {
        String directory = "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}";
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent =
            "data:application/http-message-signatures-directory+json;base64," +
            java.util.Base64.getEncoder().encodeToString(
                directory.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        FlowData data = process(
            pipeline(builder().setAllowInlineDirectory(true)), signed(options));
        assertOutcome(data, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals(0, http.getRequestCount());
    }

    @Test
    public void requestAlreadyStoppedStartsNoFetchAndIsTimeout()
        throws Exception {
        serveKey();
        Pipeline pipeline = pipeline(builder());
        try (FlowData data = pipeline.createFlowData()) {
            for (Map.Entry<String, Object> entry :
                signed(new RequestSigner.Options()).entrySet()) {
                data.addEvidence(entry.getKey(), entry.getValue());
            }
            data.stop();
            element.process(data);
            assertOutcome(data, Constants.STATUS_TIMEOUT,
                Constants.REASON_DIRECTORY_PENDING);
        }
        assertEquals(0, http.getRequestCount());
    }

    @Test
    public void clientThatOpensAnotherConnectionTypeIsUnverified()
        throws Exception {
        java.util.concurrent.atomic.AtomicInteger closed =
            new java.util.concurrent.atomic.AtomicInteger();
        fiftyone.pipeline.engines.services.HttpClient plain =
            new fiftyone.pipeline.engines.services.HttpClient() {
            @Override
            public String postData(
                java.net.HttpURLConnection connection,
                Map<String, String> headers,
                byte[] data) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getResponseString(
                java.net.HttpURLConnection connection) {
                throw new UnsupportedOperationException();
            }

            @Override
            public String getResponseString(
                java.net.HttpURLConnection connection,
                Map<String, String> headers) {
                throw new UnsupportedOperationException();
            }

            @Override
            public java.net.HttpURLConnection connect(java.net.URL url) {
                return new java.net.HttpURLConnection(url) {
                    @Override
                    public void connect() {
                        connected = true;
                    }

                    @Override
                    public void disconnect() {
                        closed.incrementAndGet();
                    }

                    @Override
                    public boolean usingProxy() {
                        return false;
                    }
                };
            }
        };
        FlowData data = process(
            pipeline(builder().setHttpClient(plain)),
            signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
        assertEquals(1, closed.get());
    }

    @Test
    public void directoryThatFailsIsUnverified() throws Exception {
        http.addStatus(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL, 500);
        FlowData data = process(
            pipeline(builder()), signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void directoryWithTheWrongMediaTypeIsUnverified() throws Exception {
        http.add(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            new FakeHttpClient.Answer(200, "text/html",
                "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}"));
        FlowData data = process(
            pipeline(builder()), signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void directoryLongerThanTheLimitIsUnverified() throws Exception {
        serveKey();
        FlowData data = process(
            pipeline(builder().setMaxResponseBytes(16)),
            signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void slowDirectoryIsTimeoutAndALaterRequestFindsTheKeys()
        throws Exception {
        serveKey();
        http.hold();
        Pipeline pipeline = pipeline(builder().setWaitBudget(200));
        FlowData first = process(pipeline, signed(new RequestSigner.Options()));
        assertOutcome(first, Constants.STATUS_TIMEOUT,
            Constants.REASON_DIRECTORY_PENDING);
        http.release();
        // The fetch was left running, so it finishes without being asked
        // again, and the next request finds its result.
        FlowData second = null;
        for (int i = 0; i < 50; i++) {
            second = process(pipeline, signed(new RequestSigner.Options()));
            if (Constants.STATUS_VERIFIED.equals(
                result(second).getAgentSignature().getValue())) {
                break;
            }
        }
        assertOutcome(second, Constants.STATUS_VERIFIED, Constants.REASON_VERIFIED);
        assertEquals(1, element.getFetchCount());
    }

    @Test
    public void slowDirectoryPastTheFetchTimeoutIsUnverified() throws Exception {
        serveKey();
        http.hold();
        Pipeline pipeline = pipeline(builder()
            .setWaitBudget(5000)
            .setFetchTimeout(200));
        FlowData data = process(pipeline, signed(new RequestSigner.Options()));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_DIRECTORY_UNAVAILABLE);
    }

    @Test
    public void burstOfFirstRequestsCausesOneFetch() throws Exception {
        serveKey();
        http.hold();
        final Pipeline pipeline = pipeline(builder().setWaitBudget(10000));
        ExecutorService threads = Executors.newFixedThreadPool(20);
        try {
            List<Future<FlowData>> results = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                results.add(threads.submit((Callable<FlowData>) () ->
                    process(pipeline, signed(new RequestSigner.Options()))));
            }
            Thread.sleep(300);
            http.release();
            for (Future<FlowData> future : results) {
                assertOutcome(future.get(), Constants.STATUS_VERIFIED,
                    Constants.REASON_VERIFIED);
            }
        } finally {
            threads.shutdownNow();
        }
        assertEquals(1, element.getFetchCount());
        assertEquals(1, http.getRequestCount());
    }

    @Test
    public void inlineDirectoryIsRefusedByDefault() throws Exception {
        String directory = "{\"keys\":[" + RequestSigner.ED25519_PUBLIC_JWK + "]}";
        RequestSigner.Options options = new RequestSigner.Options();
        options.signatureAgent = "data:application/http-message-signatures-directory+json;base64," +
            java.util.Base64.getEncoder().encodeToString(
                directory.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        FlowData data = process(pipeline(builder()), signed(options));
        assertOutcome(data, Constants.STATUS_UNVERIFIED,
            Constants.REASON_INLINE_DIRECTORY);
        assertEquals(0, http.getRequestCount());
    }

    @Test
    public void privateAddressesAreNotFetched() {
        assertFalse(DirectoryFetcher.isSafeUrl("https://127.0.0.1/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://127.1/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://2130706433/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://10.1.2.3/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://169.254.169.254/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://100.64.0.1/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://[::1]/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://[fd00::1]/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://[fe80::1]/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://[::ffff:10.0.0.1]/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://0.0.0.0/"));
        assertFalse(DirectoryFetcher.isSafeUrl("http://example.com/"));
        assertFalse(DirectoryFetcher.isSafeUrl("https://user@example.com/"));
        assertTrue(DirectoryFetcher.isSafeUrl("https://example.com/"));
        assertTrue(DirectoryFetcher.isSafeUrl("https://8.8.8.8/"));
    }

    @Test
    public void periodsOutOfRangeAreRefusedWhenSet() {
        assertThrows(IllegalArgumentException.class,
            () -> builder().setWaitBudget(-1));
        assertThrows(IllegalArgumentException.class,
            () -> builder().setCacheLifetime(366L * 24 * 60 * 60 * 1000));
        assertThrows(IllegalArgumentException.class,
            () -> builder().setCacheSize(0));
        assertThrows(IllegalArgumentException.class,
            () -> builder().setMaxCacheBytes(0));
        for (int number : new int[]{0, Constants.MOST_FETCHES + 1}) {
            assertThrows(IllegalArgumentException.class,
                () -> builder().setMaximumFetches(number));
            assertThrows(IllegalArgumentException.class,
                () -> builder().setMaximumFetchesPerSecond(number));
        }
        assertThrows(IllegalArgumentException.class,
            () -> builder().setMaxResponseBytes(0));
    }

    @Test
    public void forwardedKeysAreAcceptedOnlyWhenTrusted() throws Exception {
        AgentSignatureElement untrusted = builder().build();
        AgentSignatureElement trusted =
            builder().setTrustForwardedEvidence(true).build();
        closeables.add(untrusted);
        closeables.add(trusted);
        assertTrue(untrusted.getEvidenceKeyFilter().include("header.signature"));
        assertTrue(untrusted.getEvidenceKeyFilter().include("server.request-path"));
        assertFalse(untrusted.getEvidenceKeyFilter().include("query.signature-agent"));
        assertFalse(untrusted.getEvidenceKeyFilter().include("query.request-path"));
        assertTrue(trusted.getEvidenceKeyFilter().include("query.signature"));
        assertTrue(trusted.getEvidenceKeyFilter().include("query.request-path"));
        assertFalse(trusted.getEvidenceKeyFilter().include("query.other"));
        assertFalse(trusted.getEvidenceKeyFilter().include("header.user-agent"));
    }
}
