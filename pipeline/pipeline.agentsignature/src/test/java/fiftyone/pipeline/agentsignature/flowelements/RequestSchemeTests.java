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

import fiftyone.pipeline.agentsignature.Constants;
import fiftyone.pipeline.agentsignature.data.IAgentSignatureData;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The order in which the scheme of a signed request is settled, the Evidence
 * the element accepts for it, and what the element answers for a signature that
 * another server passed on. Each case is a request with a real signature.
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#scheme-cases">Scheme cases</a>
 */
public class RequestSchemeTests {

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** A minute and forty seconds after the signatures were made. */
    private static final Instant NOW = Instant.ofEpochSecond(1735689700L);

    private static final String CASES = "/fiftyone/pipeline/" +
        "agentsignature/fixtures/scheme_cases.tsv";

    private static final String NONE = "<none>";
    private static final String EMPTY = "<empty>";
    private static final String UNKNOWN = "<unknown>";

    private static final List<String> LISTED = Arrays.asList(
        "header.signature", "header.signature-input",
        "header.signature-agent", "header.host", "header.protocol",
        "server.request-method", "server.request-path",
        "server.request-query");

    private static final List<String> FORWARDED = Arrays.asList(
        "query.signature", "query.signature-input", "query.signature-agent",
        "query.host", "query.protocol", "query.request-method",
        "query.request-path", "query.request-query");

    private static final List<String> GATEWAY = Arrays.asList(
        "header.forwarded", "header.x-origin-proto",
        "header.x-forwarded-proto");

    private final FakeHttpClient http = new FakeHttpClient();
    private final List<Pipeline> pipelines = new ArrayList<>();

    @AfterEach
    public void close() throws Exception {
        for (Pipeline pipeline : pipelines) {
            pipeline.close();
        }
    }

    private AgentSignatureElement element(String fixed, boolean trusted) {
        http.addDirectory(
            RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
            RequestSigner.ED25519_PUBLIC_JWK);
        return new AgentSignatureElementBuilder(LOGGERS)
            .setHttpClient(http)
            .setHostResolver(http::resolve)
            .setClock(() -> NOW)
            .setWaitBudget(60000)
            .setFixedScheme(fixed)
            .setTrustForwardedEvidence(trusted)
            .build();
    }

    private Pipeline pipeline(String fixed, boolean trusted) throws Exception {
        Pipeline pipeline = new PipelineBuilder(LOGGERS)
            .addFlowElement(element(fixed, trusted))
            .setAutoCloseElements(true)
            .build();
        pipelines.add(pipeline);
        return pipeline;
    }

    /** The status and the reason that a request gets. */
    private static String outcome(
        Pipeline pipeline,
        Map<String, String> evidence) throws Exception {
        try (FlowData data = pipeline.createFlowData()) {
            for (Map.Entry<String, String> entry : evidence.entrySet()) {
                data.addEvidence(entry.getKey(), entry.getValue());
            }
            data.process();
            IAgentSignatureData result = data.get(IAgentSignatureData.class);
            return result.getAgentSignature().getValue() + " " +
                result.getAgentSignatureReason().getValue();
        }
    }

    /** The rows of one kind, each value by the name of its column. */
    private static List<Map<String, String>> rows(String kind, int expected)
        throws IOException {
        List<Map<String, String>> rows = new ArrayList<>();
        try (InputStream stream =
                RequestSchemeTests.class.getResourceAsStream(CASES);
             BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String[] columns = reader.readLine().split("\t", -1);
            String line = reader.readLine();
            while (line != null) {
                String[] values = line.split("\t", -1);
                assertEquals(columns.length, values.length, line);
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 0; i < columns.length; i++) {
                    row.put(columns[i], values[i]);
                }
                if (kind.equals(row.get("kind"))) {
                    rows.add(row);
                }
                line = reader.readLine();
            }
        }
        assertEquals(expected, rows.size(), kind);
        return rows;
    }

    private static void add(
        Map<String, String> evidence,
        String key,
        String value) {
        if (NONE.equals(value) == false) {
            evidence.put(key, EMPTY.equals(value) ? "" : value);
        }
    }

    /** The host and the signature headers of a request, under a prefix. */
    private static Map<String, String> signed(
        String prefix,
        RequestSigner.Options options) {
        RequestSigner.Signed signed = RequestSigner.sign(options);
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put(prefix + ".host", options.host);
        evidence.put(prefix + ".signature", signed.signature);
        evidence.put(prefix + ".signature-input", signed.signatureInput);
        evidence.put(prefix + ".signature-agent", signed.signatureAgent);
        return evidence;
    }

    /**
     * Checks a signature made for each scheme. Only the one made for the scheme
     * expected verifies, and where the scheme is not known neither can be
     * rebuilt.
     */
    private static void assertScheme(
        Pipeline pipeline,
        String prefix,
        Map<String, String> evidence,
        String expected) throws Exception {
        for (String scheme : new String[]{"http", "https"}) {
            RequestSigner.Options options = new RequestSigner.Options();
            options.derived = new String[][]{{"@scheme", scheme}};
            Map<String, String> all = signed(prefix, options);
            all.putAll(evidence);
            assertEquals(
                UNKNOWN.equals(expected) ? "Unverified ComponentUnavailable" :
                    scheme.equals(expected) ? "Verified Verified" :
                        "Invalid SignatureMismatch",
                outcome(pipeline, all),
                "made for " + scheme + " with " + evidence);
        }
    }

    @Test
    public void requestWithItsOwnSignature() throws Exception {
        for (Map<String, String> row : rows("direct", 52)) {
            Map<String, String> evidence = new LinkedHashMap<>();
            for (String key : Arrays.asList(
                "header.forwarded", "header.x-origin-proto",
                "header.x-forwarded-proto", "server.request-scheme",
                "header.protocol")) {
                add(evidence, key, row.get(key));
            }
            String fixed = row.get("fixed-scheme");
            assertScheme(
                pipeline(
                    NONE.equals(fixed) ? null : fixed,
                    "yes".equals(row.get("trusted"))),
                "header", evidence, row.get("scheme"));
        }
    }

    /** A forwarded signature has the scheme of query.protocol alone. */
    @Test
    public void forwardedSignature() throws Exception {
        for (String fixed : new String[]{null, "http", "https"}) {
            Pipeline pipeline = pipeline(fixed, true);
            for (Map<String, String> row : rows("forwarded", 6)) {
                Map<String, String> evidence = new LinkedHashMap<>();
                evidence.put("server.request-scheme", "http");
                evidence.put("header.protocol", "http");
                evidence.put("header.forwarded", "proto=http");
                evidence.put("query.request-scheme", "http");
                add(evidence, "query.protocol", row.get("query.protocol"));
                assertScheme(pipeline, "query", evidence, row.get("scheme"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"header, false", "query, true"})
    public void authorityInEachScheme(String prefix, boolean trusted)
        throws Exception {
        Pipeline pipeline = pipeline(null, trusted);
        for (Map<String, String> row : rows("authority", 15)) {
            RequestSigner.Options options = new RequestSigner.Options();
            boolean available =
                "<unavailable>".equals(row.get("authority")) == false;
            if (available) {
                options.host = row.get("authority");
            }
            Map<String, String> evidence = signed(prefix, options);
            evidence.put(prefix + ".host", row.get("host"));
            if (UNKNOWN.equals(row.get("scheme")) == false) {
                evidence.put(prefix + ".protocol", row.get("scheme"));
            }
            assertEquals(
                available ? "Verified Verified" :
                    "Unverified ComponentUnavailable",
                outcome(pipeline, evidence), row.toString());
        }
    }

    /** The start of '@target-uri' is the scheme that '@scheme' has. */
    @ParameterizedTest
    @CsvSource({
        "https, https, Verified Verified",
        "https, http, Invalid SignatureMismatch",
        "http, http, Verified Verified",
        "'', https, Unverified ComponentUnavailable",
    })
    public void targetUri(String scheme, String signedFor, String expected)
        throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.coverAuthority = false;
        options.derived = new String[][]{
            {"@target-uri", signedFor + "://example.com/a?b=1"}};
        Map<String, String> evidence = signed("header", options);
        evidence.put("header.protocol", "https");
        evidence.put("server.request-scheme", scheme);
        evidence.put("server.request-path", "/a");
        evidence.put("server.request-query", "b=1");
        assertEquals(expected, outcome(pipeline(null, false), evidence));
    }

    /** U+017F is an s in another case in Unicode and not in ASCII. */
    @Test
    public void schemeIsReadInAnyAsciiCase() throws Exception {
        Pipeline pipeline = pipeline(null, true);
        for (String key : new String[]{
            "header.x-forwarded-proto", "server.request-scheme"}) {
            assertScheme(pipeline, "header",
                Collections.singletonMap(key, "HTTP\u017f"), UNKNOWN);
            assertScheme(pipeline, "header",
                Collections.singletonMap(key, " HttpS\t"), "https");
        }
    }

    @Test
    public void onlyTheTwoSchemesCanBeFixed() {
        for (String scheme : new String[]{
            "", "HTTPS", "https ", "ftp", "http:"}) {
            assertThrows(IllegalArgumentException.class,
                () -> new AgentSignatureElementBuilder(LOGGERS)
                    .setFixedScheme(scheme), scheme);
        }
    }

    @Test
    public void forwardedHeaderFollowsTheGrammar() {
        Object[][] cases = {
            {"proto=https", RequestScheme.Given.HTTPS},
            {"proto=http, proto=https", RequestScheme.Given.HTTPS},
            {"Proto=\"HTTP\"", RequestScheme.Given.HTTP},
            {"proto=https, for=a", RequestScheme.Given.NOTHING},
            {"proto=ftp, proto=https", RequestScheme.Given.HTTPS},
            {"proto=https, ,", RequestScheme.Given.HTTPS},
            {"", RequestScheme.Given.UNKNOWN},
            {" , ,", RequestScheme.Given.UNKNOWN},
            {";", RequestScheme.Given.NOTHING},
            {"proto=https;", RequestScheme.Given.HTTPS},
            {";;proto=https;;for=a", RequestScheme.Given.HTTPS},
            {"\t proto=https \t", RequestScheme.Given.HTTPS},
            {"for=a proto=https", RequestScheme.Given.UNKNOWN},
            {"for=a; proto=https", RequestScheme.Given.UNKNOWN},
            {"proto =https", RequestScheme.Given.UNKNOWN},
            {"for=\"a,b;c\";proto=http", RequestScheme.Given.HTTP},
            {"for=\"a\\\"b\";proto=http", RequestScheme.Given.HTTP},
            {"proto=\"ht\\tp\"", RequestScheme.Given.HTTP},
            {"proto=\"https\\\"", RequestScheme.Given.UNKNOWN},
            {"proto=\"https\\", RequestScheme.Given.UNKNOWN},
            {"proto=\"https", RequestScheme.Given.UNKNOWN},
            {"proto=\"https \"", RequestScheme.Given.UNKNOWN},
            {"proto=\"\"", RequestScheme.Given.UNKNOWN},
            {"proto=", RequestScheme.Given.UNKNOWN},
            {"for=;proto=https", RequestScheme.Given.UNKNOWN},
            {"=https", RequestScheme.Given.UNKNOWN},
            {"proto=ftp", RequestScheme.Given.UNKNOWN},
            {"proto=https;PROTO=https", RequestScheme.Given.UNKNOWN},
            {"for=a;for=b;proto=https", RequestScheme.Given.UNKNOWN},
            {"for=a;for=b, proto=https", RequestScheme.Given.UNKNOWN},
            {"bad element, proto=https", RequestScheme.Given.UNKNOWN},
            {"proto=https\n", RequestScheme.Given.UNKNOWN},
            {"for=\"\u00e9\";proto=https", RequestScheme.Given.HTTPS},
            {"for=\"\u007f\";proto=https", RequestScheme.Given.UNKNOWN},
            {"for=\"\0\";proto=https", RequestScheme.Given.UNKNOWN},
            {"for=\"\t\";proto=https", RequestScheme.Given.HTTPS},
            {"proto=http\u017f", RequestScheme.Given.UNKNOWN},
            {"!#$%&'*+-.^_`|~09azAZ=v;proto=http", RequestScheme.Given.HTTP},
            {"a@b=v;proto=http", RequestScheme.Given.UNKNOWN},
        };
        for (Object[] item : cases) {
            assertEquals(item[1],
                RequestScheme.ofForwarded((String) item[0]),
                (String) item[0]);
        }
    }

    /**
     * What the element accepts depends on its two settings. What it lists does
     * not, and the headers for Vary are given apart from the list.
     */
    @ParameterizedTest
    @CsvSource({", false", ", true", "https, false", "https, true"})
    public void acceptedEvidence(String fixed, boolean trusted)
        throws Exception {
        List<String> scheme = new ArrayList<>(GATEWAY);
        scheme.add("server.request-scheme");
        Set<String> accepted = new HashSet<>(LISTED);
        accepted.addAll(trusted ? FORWARDED : FORWARDED.subList(0, 2));
        if (fixed == null) {
            accepted.addAll(scheme);
        }
        List<String> all = new ArrayList<>(LISTED);
        all.addAll(FORWARDED);
        all.addAll(scheme);
        all.addAll(Arrays.asList("query.request-scheme", "query.x",
            "header.accept", "server.http-request"));
        try (AgentSignatureElement element = element(fixed, trusted)) {
            EvidenceKeyFilter filter = element.getEvidenceKeyFilter();
            for (String key : all) {
                assertEquals(accepted.contains(key),
                    filter.include(key.toUpperCase(Locale.ROOT)), key);
            }
            assertEquals(new HashSet<>(LISTED),
                ((EvidenceKeyFilterWhitelist) filter).getWhitelist().keySet());
            assertEquals(
                fixed == null && trusted ?
                    GATEWAY : Collections.<String>emptyList(),
                filter.getUnlistedVaryKeys());
        }
    }

    /**
     * The cases of a signature that was passed on, with forwarded Evidence not
     * trusted. The value of a POST form field and that of a parameter in the
     * address have the same Evidence key.
     * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/pipeline-elements/agent-signature-element.md#a-signature-that-was-passed-on">Specification</a>
     */
    @Test
    public void signatureThatWasPassedOn() throws Exception {
        RequestSigner.Signed signed =
            RequestSigner.sign(new RequestSigner.Options());
        String signature = signed.signature;
        String input = signed.signatureInput;
        String absent = "Absent NoSignature";
        String passedOn = "Unverified ForwardedNotTrusted";
        // The signature headers, the two query values, and the outcome.
        String[][] cases = {
            {NONE, signature, NONE, absent},
            {NONE, NONE, input, absent},
            {NONE, signature, input.replace("web-bot-auth", "x"), absent},
            {NONE, "", input, absent},
            {NONE, " \t", input, absent},
            {NONE, signature, "  ", absent},
            {NONE, signature, input, passedOn},
            {"", signature, input, passedOn},
            {NONE, signature, "((( web-bot-auth", passedOn},
            {NONE, signature,
                input.replace("web-bot-auth", "Web-Bot-Auth"), absent},
            {NONE, signature, "a=1, " + input, passedOn},
        };
        Pipeline pipeline = pipeline(null, false);
        for (String[] item : cases) {
            for (boolean upper : new boolean[]{false, true}) {
                Map<String, String> evidence = new LinkedHashMap<>();
                add(evidence, "header.signature", item[0]);
                add(evidence, "header.signature-input", item[0]);
                add(evidence, upper ? "QUERY.Signature" : "query.signature",
                    item[1]);
                add(evidence, upper ?
                    "QUERY.Signature-Input" : "query.signature-input", item[2]);
                assertEquals(item[3], outcome(pipeline, evidence),
                    Arrays.toString(item));
            }
        }
        assertEquals(0, http.getRequestCount());
    }

    /** Only the two mandatory Properties have a value, made once. */
    @Test
    public void signatureThatWasPassedOnHasNoDetail() throws Exception {
        RequestSigner.Signed signed =
            RequestSigner.sign(new RequestSigner.Options());
        try (FlowData data = pipeline(null, false).createFlowData();
             FlowData other = pipeline(null, false).createFlowData()) {
            for (FlowData item : new FlowData[]{data, other}) {
                item.addEvidence("query.signature", signed.signature);
                item.addEvidence(
                    "query.signature-input", signed.signatureInput);
                item.process();
            }
            IAgentSignatureData result = data.get(IAgentSignatureData.class);
            List<AspectPropertyValue<?>> details =
                Arrays.<AspectPropertyValue<?>>asList(
                    result.getAgentSignatureAgent(),
                    result.getAgentSignatureKeyId(),
                    result.getAgentSignatureAlgorithm(),
                    result.getAgentSignatureCreated(),
                    result.getAgentSignatureExpires(),
                    result.getAgentSignatureNonce());
            for (AspectPropertyValue<?> detail : details) {
                assertFalse(detail.hasValue());
                assertEquals("The signature was not in the request headers, " +
                    "so this element did not check it.",
                    detail.getNoValueMessage());
            }
            assertEquals(Messages.NO_VALUE_PURPOSE_NOT_READ,
                result.getAgentSignaturePurpose().getNoValueMessage());
            for (AspectPropertyValue<String> card : Arrays.asList(
                result.getAgentSignatureName(),
                result.getAgentSignatureProductToken(),
                result.getAgentSignatureCardUrl())) {
                assertEquals(
                    Messages.NO_VALUE_NO_CARD, card.getNoValueMessage());
            }
            assertThrows(UnsupportedOperationException.class,
                () -> result.getAgentSignature().setValue("Verified"));
        }
    }

    /**
     * Beside signature headers of its own, what was passed on changes nothing.
     */
    @Test
    public void ownSignatureHeadersAreReadFirst() throws Exception {
        Pipeline pipeline = pipeline(null, false);
        Map<String, String> own =
            signed("header", new RequestSigner.Options());
        Map<String, String> passedOn = new LinkedHashMap<>();
        passedOn.put("query.signature", own.get("header.signature"));
        passedOn.put(
            "query.signature-input", own.get("header.signature-input"));
        own.putAll(passedOn);
        assertEquals("Verified Verified", outcome(pipeline, own));
        for (String key : new String[]{
            "header.signature", "header.signature-input"}) {
            Map<String, String> one = new LinkedHashMap<>(passedOn);
            one.put(key, own.get(key));
            assertEquals("Invalid Malformed", outcome(pipeline, one), key);
        }
    }
}
