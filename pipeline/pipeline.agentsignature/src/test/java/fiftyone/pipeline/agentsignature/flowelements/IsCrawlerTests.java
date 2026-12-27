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
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.core.flowelements.PipelineBuilder;
import fiftyone.pipeline.derivedproperty.BuiltInScript;
import fiftyone.pipeline.derivedproperty.flowelements.DerivedPropertyElementBuilder;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The element sets IsCrawler in Device Detection's Element Data where a
 * request carries a Web Bot Auth signature, being a Signature and a
 * Signature-Input header with at least one signature tagged web-bot-auth,
 * whether or not the signature checks out, and Human Confidence then gives
 * Low through its rule for IsCrawler.
 * <p>
 * Device Detection and IP Intelligence are stood in for by Flow Elements
 * that add the values the shared Human Confidence case "every check passes"
 * gives, which is what a desktop Chrome browser that has run the JavaScript
 * gets, so the built-in Human Confidence script gives High for the request
 * without a signature.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L220-L331">Setting IsCrawler</a>
 */
public class IsCrawlerTests {

    /**
     * A desktop Chrome user agent, sent with every request so that nothing
     * but the signature headers tells the requests apart.
     */
    private static final String DESKTOP_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/143.0.0.0 Safari/537.36";

    private static final ILoggerFactory LOGGERS =
        LoggerFactory.getILoggerFactory();

    /** Each outcome a request with a Web Bot Auth signature can reach. */
    enum Outcome {
        /** The signature expired before the request. */
        Invalid,
        /** The key directory answers with an error. */
        Unverified,
        /** The key directory has not answered yet. */
        Timeout,
        /** The signature checks out. */
        Verified
    }

    @ParameterizedTest
    @EnumSource(Outcome.class)
    public void signedDesktopChromeIsCrawlerAndLow(Outcome outcome)
        throws Exception {
        try (Fixture fixture = new Fixture(outcome, true, true, false)) {
            RequestSigner.Options options = new RequestSigner.Options();
            if (outcome == Outcome.Invalid) {
                options.expires = options.created + 10;
            }
            FlowData data = fixture.process(signed(options));
            assertEquals(outcome.name(), status(data),
                "The request was expected to reach the outcome the test is for.");
            assertCrawler(data, true);
            assertEquals("Low", humanConfidence(data));
        }
    }

    @Test
    public void unsignedDesktopChromeIsUnchanged() throws Exception {
        try (Fixture with = new Fixture(Outcome.Verified, true, true, false);
             Fixture without = new Fixture(Outcome.Verified, false, true, false)) {
            Map<String, Object> evidence = plain();
            FlowData data = with.process(evidence);
            FlowData reference = without.process(evidence);
            assertEquals(Constants.STATUS_ABSENT, status(data));
            assertUnchanged(data, with);
            assertEquals("High", humanConfidence(reference));
            assertEquals(humanConfidence(reference), humanConfidence(data));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Signature alone",
        "Signature-Input alone",
        "Signature-Agent alone",
        "another tag",
        "the tag as a Token",
        "no tag",
        "unreadable Signature-Input",
        "tagged label not in Signature"})
    public void noWebBotAuthSignatureIsUnchanged(String name) throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            FlowData data = fixture.process(notWebBotAuth(name));
            assertUnchanged(data, fixture);
            assertEquals("High", humanConfidence(data));
        }
    }

    /**
     * Only a Signature-Input member whose value is an Inner List is a
     * signature's input, because RFC 9421 section 4.1 has each member be
     * the covered components serialized as an Inner List with the
     * signature parameters, tag among them, as its parameters. A bare item
     * carrying the tag is not a signature and does not count.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "bare item tagged web-bot-auth",
        "inner list tagged web-bot-auth",
        "inner list with no tag"})
    public void onlyAnInnerListTaggedWebBotAuthCounts(String name)
        throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            Map<String, Object> evidence;
            boolean counts;
            switch (name) {
                case "bare item tagged web-bot-auth":
                    evidence = signed(new RequestSigner.Options());
                    evidence.put("header.signature-input",
                        "sig1=?1;tag=\"web-bot-auth\"");
                    counts = false;
                    break;
                case "inner list tagged web-bot-auth":
                    evidence = signed(new RequestSigner.Options());
                    counts = true;
                    break;
                default:
                    RequestSigner.Options options = new RequestSigner.Options();
                    options.tag = null;
                    evidence = signed(options);
                    counts = false;
                    break;
            }
            FlowData data = fixture.process(evidence);
            if (counts) {
                assertCrawler(data, true);
                assertEquals("Low", humanConfidence(data));
            } else {
                assertUnchanged(data, fixture);
                assertEquals("High", humanConfidence(data));
            }
        }
    }

    /**
     * Only a Signature member that is a Byte Sequence is a signature,
     * because RFC 9421 section 4.2 has each member's value be a Byte
     * Sequence holding the signature value for its label. A tagged Inner
     * List in Signature-Input whose Signature member is another kind of
     * value is not a signature and does not count.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "byte sequence",
        "boolean",
        "token"})
    public void onlyAByteSequenceSignatureCounts(String name)
        throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            Map<String, Object> evidence = signed(new RequestSigner.Options());
            boolean counts = false;
            switch (name) {
                case "byte sequence":
                    counts = true;
                    break;
                case "boolean":
                    evidence.put("header.signature", "sig1=?1");
                    break;
                default:
                    evidence.put("header.signature", "sig1=abc");
                    break;
            }
            FlowData data = fixture.process(evidence);
            if (counts) {
                assertCrawler(data, true);
                assertEquals("Low", humanConfidence(data));
            } else {
                assertUnchanged(data, fixture);
                assertEquals("High", humanConfidence(data));
            }
        }
    }

    /**
     * Evidence whose Signature-Input lists the given covered components,
     * tagged web-bot-auth, with a Byte Sequence in Signature. The
     * signature is never checked, so its bytes are any.
     */
    private static Map<String, Object> listing(String components) {
        Map<String, Object> evidence = plain();
        evidence.put("header.signature-input", "sig1=(" + components + ")" +
            ";created=" + RequestSigner.CREATED +
            ";expires=" + RequestSigner.EXPIRES +
            ";keyid=\"" + RequestSigner.ED25519_THUMBPRINT + "\"" +
            ";alg=\"ed25519\";tag=\"web-bot-auth\"");
        evidence.put("header.signature", "sig1=:AAAA:");
        evidence.put("header.signature-agent",
            "agent1=\"" + RequestSigner.SIGNATURE_AGENT_ORIGIN + "\"");
        return evidence;
    }

    /**
     * Evidence as {@link #listing(String)} gives, with the given signature
     * parameters in place of the usual ones.
     */
    private static Map<String, Object> listing(
        String components,
        String parameters) {
        Map<String, Object> evidence = listing(components);
        evidence.put("header.signature-input",
            "sig1=(" + components + ")" + parameters);
        return evidence;
    }

    /**
     * RFC 9421 section 2.1 has each component identifier occur only once in
     * the list, so a repeated one reports Invalid with reason Malformed,
     * before any base is built or key fetched. The key id and the agent are
     * still reported. The request still carries a Web Bot Auth signature.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L366-L374">Specification</a>
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/automated-testing.md?plain=1#L388-L390">Automated testing</a>
     */
    @Test
    public void repeatedComponentIsMalformedAndStillCounts()
        throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            FlowData data = fixture.process(listing(
                "\"@authority\" \"signature-agent\";key=\"agent1\" " +
                    "\"@authority\""));
            IAgentSignatureData signature =
                data.get(IAgentSignatureData.class);
            assertEquals(Constants.STATUS_INVALID, status(data));
            assertEquals(Constants.REASON_MALFORMED,
                signature.getAgentSignatureReason().getValue());
            assertEquals(RequestSigner.ED25519_THUMBPRINT,
                signature.getAgentSignatureKeyId().getValue());
            assertEquals(RequestSigner.SIGNATURE_AGENT_ORIGIN,
                signature.getAgentSignatureAgent().getValue());
            assertEquals(0, fixture.http.getRequestCount());
            assertCrawler(data, true);
            assertEquals("Low", humanConfidence(data));
        }
    }

    /**
     * A repeated component identifier is checked before anything else
     * about the signature, so a signature that also lacks a parameter, or
     * covers nothing tying it to the request, reports Malformed. One
     * identifier spelled two legal ways is one identifier repeated.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L366-L374">Specification</a>
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "no created",
        "no keyid",
        "neither @authority nor @target-uri",
        "one identifier spelled two ways"})
    public void repeatedComponentIsCheckedFirst(String name)
        throws Exception {
        String agent = "\"signature-agent\";key=\"agent1\"";
        String keyId = ";keyid=\"" + RequestSigner.ED25519_THUMBPRINT + "\"";
        String created = ";created=" + RequestSigner.CREATED;
        String rest = ";expires=" + RequestSigner.EXPIRES +
            ";alg=\"ed25519\";tag=\"web-bot-auth\"";
        Map<String, Object> evidence;
        switch (name) {
            case "no created":
                evidence = listing("\"@authority\" " + agent +
                    " \"@authority\"", keyId + rest);
                break;
            case "no keyid":
                evidence = listing("\"@authority\" " + agent +
                    " \"@authority\"", created + rest);
                break;
            case "neither @authority nor @target-uri":
                evidence = listing("\"@method\" " + agent + " \"@method\"",
                    created + keyId + rest);
                break;
            default:
                evidence = listing("\"@authority\" " + agent +
                    " \"signature-agent\"; key=\"agent1\"",
                    created + keyId + rest);
                break;
        }
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            FlowData data = fixture.process(evidence);
            assertEquals(Constants.STATUS_INVALID, status(data));
            assertEquals(Constants.REASON_MALFORMED,
                data.get(IAgentSignatureData.class)
                    .getAgentSignatureReason().getValue());
            assertEquals(0, fixture.http.getRequestCount());
            assertCrawler(data, true);
        }
    }

    /**
     * A genuine signature over distinct components whose base would be
     * longer than 64 KB is not built or checked, and reports Unverified with
     * reason BaseTooLarge, with no key directory fetched. The details of the
     * signature are still reported. The request still carries a Web Bot Auth
     * signature.
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L404-L408">Specification</a>
     * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/automated-testing.md?plain=1#L391-L396">Automated testing</a>
     */
    @Test
    public void baseLongerThanTheLimitIsBaseTooLargeAndStillCounts()
        throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.hostComponents = 3000;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        assertTrue(
            signed.signatureBase.length() > SignatureBase.MAXIMUM_BASE_BYTES,
            "The base the test signs should be longer than the limit.");
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            FlowData data = fixture.process(signed(options));
            IAgentSignatureData signature =
                data.get(IAgentSignatureData.class);
            assertEquals(Constants.STATUS_UNVERIFIED, status(data));
            assertEquals(Constants.REASON_BASE_TOO_LARGE,
                signature.getAgentSignatureReason().getValue());
            assertEquals(RequestSigner.ED25519_THUMBPRINT,
                signature.getAgentSignatureKeyId().getValue());
            assertEquals(RequestSigner.SIGNATURE_AGENT_ORIGIN,
                signature.getAgentSignatureAgent().getValue());
            assertTrue(signature.getAgentSignatureCreated().hasValue());
            assertTrue(signature.getAgentSignatureExpires().hasValue());
            assertEquals(0, fixture.http.getRequestCount());
            assertCrawler(data, true);
            assertEquals("Low", humanConfidence(data));
        }
    }

    /**
     * A genuine signature over the same kind of components whose base stays
     * under 64 KB is built and checked, and verifies.
     */
    @Test
    public void baseUnderTheLimitIsChecked() throws Exception {
        RequestSigner.Options options = new RequestSigner.Options();
        options.hostComponents = 1000;
        RequestSigner.Signed signed = RequestSigner.sign(options);
        assertTrue(
            signed.signatureBase.length() < SignatureBase.MAXIMUM_BASE_BYTES,
            "The base the test signs should be shorter than the limit.");
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            FlowData data = fixture.process(signed(options));
            assertEquals(Constants.STATUS_VERIFIED, status(data));
            assertCrawler(data, true);
            assertEquals("Low", humanConfidence(data));
        }
    }

    @Test
    public void unreadableSignatureAgentIsCrawler() throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, false)) {
            Map<String, Object> evidence = signed(new RequestSigner.Options());
            evidence.put("header.signature-agent", "(");
            FlowData data = fixture.process(evidence);
            assertEquals(Constants.STATUS_INVALID, status(data));
            assertCrawler(data, true);
            assertEquals("Low", humanConfidence(data));
        }
    }

    /**
     * A Signature or a Signature-Input whose whole value is empty, once the
     * spaces and tabs at its ends are taken off, is read as if it was not
     * sent, under the header keys and under trusted query keys. Two empty
     * lines are a comma, which is not empty.
     * @see <a href="https://www.rfc-editor.org/rfc/rfc9651#section-3.2">RFC 9651 section 3.2</a>
     */
    @ParameterizedTest
    @ValueSource(strings = {"header.", "query."})
    public void emptySignatureHeaderIsReadAsNotSent(String prefix)
        throws Exception {
        RequestSigner.Signed good =
            RequestSigner.sign(new RequestSigner.Options());
        try (Fixture fixture = new Fixture(
            Outcome.Verified, true, true, "query.".equals(prefix))) {
            List<String> unsigned = properties(fixture.process(plain()));
            for (String empty : new String[] {"", " \t"}) {
                String comma = "," + empty;
                String[][] cases = {
                    // Signature, Signature-Input, and the status, with null
                    // for a header that is not sent.
                    {empty, empty, Constants.STATUS_ABSENT},
                    {empty, null, Constants.STATUS_ABSENT},
                    {null, empty, Constants.STATUS_ABSENT},
                    {empty, good.signatureInput, Constants.STATUS_INVALID},
                    {good.signature, empty, Constants.STATUS_INVALID},
                    {comma, good.signatureInput, Constants.STATUS_INVALID},
                    {comma, empty, Constants.STATUS_INVALID},
                    {comma, null, Constants.STATUS_INVALID},
                    {comma, comma, Constants.STATUS_INVALID},
                };
                for (String[] c : cases) {
                    String name = prefix + " Signature '" + c[0] +
                        "' and Signature-Input '" + c[1] + "'";
                    Map<String, Object> evidence = plain();
                    evidence.put(prefix + "signature-agent", good.signatureAgent);
                    if (c[0] != null) {
                        evidence.put(prefix + "signature", c[0]);
                    }
                    if (c[1] != null) {
                        evidence.put(prefix + "signature-input", c[1]);
                    }
                    FlowData data = fixture.process(evidence);
                    assertEquals(c[2], status(data), name);
                    if (Constants.STATUS_ABSENT.equals(c[2])) {
                        assertEquals(unsigned, properties(data), name);
                    } else {
                        assertEquals(Constants.REASON_MALFORMED,
                            data.get(IAgentSignatureData.class)
                                .getAgentSignatureReason().getValue(), name);
                    }
                    assertUnchanged(data, fixture);
                    assertEquals("High", humanConfidence(data), name);
                }
            }
        }
    }

    /** An empty Signature-Agent gives what a request without one gives. */
    @ParameterizedTest
    @ValueSource(strings = {"header.", "query."})
    public void emptySignatureAgentIsReadAsNotSent(String prefix)
        throws Exception {
        try (Fixture fixture = new Fixture(
            Outcome.Verified, true, true, "query.".equals(prefix))) {
            Map<String, Object> evidence = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry :
                signed(new RequestSigner.Options()).entrySet()) {
                evidence.put(
                    entry.getKey().replace("header.", prefix),
                    entry.getValue());
            }
            evidence.remove(prefix + "signature-agent");
            List<String> without = properties(fixture.process(evidence));
            for (String empty : new String[] {"", " \t"}) {
                evidence.put(prefix + "signature-agent", empty);
                FlowData data = fixture.process(evidence);
                assertEquals(Constants.REASON_NO_AGENT,
                    data.get(IAgentSignatureData.class)
                        .getAgentSignatureReason().getValue());
                assertEquals(without, properties(data));
                assertCrawler(data, true);
            }
        }
    }

    /**
     * Where forwarded Evidence is trusted, empty query keys leave the
     * request to the header keys, and one that is not empty does not.
     */
    @Test
    public void emptyQueryKeysLeaveTheHeaderKeys() throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, true)) {
            for (String empty : new String[] {"", " \t"}) {
                Map<String, Object> evidence =
                    signed(new RequestSigner.Options());
                evidence.put("query.signature", empty);
                evidence.put("query.signature-input", empty);
                assertEquals(Constants.STATUS_VERIFIED,
                    status(fixture.process(evidence)));
                evidence.put("query.signature-input",
                    evidence.get("header.signature-input"));
                assertEquals(Constants.STATUS_INVALID,
                    status(fixture.process(evidence)));
            }
        }
    }

    /** Each Property's value, or its message where it has none. */
    private static List<String> properties(FlowData data) {
        IAgentSignatureData result = data.get(IAgentSignatureData.class);
        List<String> values = new ArrayList<>();
        for (AspectPropertyValue<?> value : new AspectPropertyValue<?>[] {
            result.getAgentSignature(),
            result.getAgentSignatureReason(),
            result.getAgentSignatureAgent(),
            result.getAgentSignatureKeyId(),
            result.getAgentSignatureAlgorithm(),
            result.getAgentSignatureCreated(),
            result.getAgentSignatureExpires(),
            result.getAgentSignatureNonce(),
            result.getAgentSignaturePurpose(),
            result.getAgentSignatureName(),
            result.getAgentSignatureProductToken(),
            result.getAgentSignatureCardUrl()}) {
            values.add(value.hasValue() ?
                "value " + value.getValue() : value.getNoValueMessage());
        }
        return values;
    }

    @Test
    public void forwardedSignatureIsCrawler() throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, true, true)) {
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("header.user-agent", DESKTOP_CHROME);
            for (Map.Entry<String, Object> entry :
                signed(new RequestSigner.Options()).entrySet()) {
                evidence.put(
                    entry.getKey().replace("header.", "query."),
                    entry.getValue());
            }
            FlowData data = fixture.process(evidence);
            assertEquals(Constants.STATUS_VERIFIED, status(data));
            assertCrawler(data, true);
        }
    }

    @Test
    public void noDeviceDetectionIsNoError() throws Exception {
        try (Fixture fixture = new Fixture(Outcome.Verified, true, false, false)) {
            FlowData data = fixture.process(signed(new RequestSigner.Options()));
            assertTrue(data.getErrors() == null || data.getErrors().isEmpty());
            assertFalse(data.getDataKeys().contains("device"));
            assertEquals(Constants.STATUS_VERIFIED, status(data));
        }
    }

    private static Map<String, Object> plain() {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("header.user-agent", DESKTOP_CHROME);
        evidence.put("header.host", "example.com");
        evidence.put("header.protocol", "https");
        return evidence;
    }

    private static Map<String, Object> signed(RequestSigner.Options options) {
        RequestSigner.Signed signed = RequestSigner.sign(options);
        Map<String, Object> evidence = plain();
        evidence.put("header.signature", signed.signature);
        evidence.put("header.signature-input", signed.signatureInput);
        if (signed.signatureAgent != null) {
            evidence.put("header.signature-agent", signed.signatureAgent);
        }
        return evidence;
    }

    private static Map<String, Object> notWebBotAuth(String name) {
        RequestSigner.Signed signed =
            RequestSigner.sign(new RequestSigner.Options());
        Map<String, Object> evidence;
        RequestSigner.Options options;
        switch (name) {
            case "Signature alone":
                evidence = plain();
                evidence.put("header.signature", signed.signature);
                return evidence;
            case "Signature-Input alone":
                evidence = plain();
                evidence.put("header.signature-input", signed.signatureInput);
                return evidence;
            case "Signature-Agent alone":
                evidence = plain();
                evidence.put("header.signature-agent", signed.signatureAgent);
                return evidence;
            case "another tag":
                options = new RequestSigner.Options();
                options.tag = "other";
                return signed(options);
            case "the tag as a Token":
                options = new RequestSigner.Options();
                options.tagAsToken = true;
                return signed(options);
            case "no tag":
                options = new RequestSigner.Options();
                options.tag = null;
                return signed(options);
            case "unreadable Signature-Input":
                evidence = signed(new RequestSigner.Options());
                evidence.put("header.signature-input",
                    signed.signatureInput + ",(");
                return evidence;
            case "tagged label not in Signature":
                evidence = signed(new RequestSigner.Options());
                evidence.put("header.signature",
                    signed.signature.replace("sig1=", "sig2="));
                return evidence;
            default:
                throw new IllegalArgumentException(name);
        }
    }

    private static String status(FlowData data) {
        return data.get(IAgentSignatureData.class)
            .getAgentSignature().getValue();
    }

    private static void assertCrawler(FlowData data, boolean expected) {
        AspectPropertyValue<?> value =
            (AspectPropertyValue<?>) data.get("device").get("IsCrawler");
        assertTrue(value.hasValue(), value.getNoValueMessage());
        assertEquals(expected, value.getValue());
    }

    /**
     * Every Property of the device Element Data still holds the value
     * Device Detection added, the same instance, so nothing was written
     * there.
     */
    private static void assertUnchanged(FlowData data, Fixture fixture) {
        ElementData device = data.get("device");
        for (Map.Entry<String, AspectPropertyValue<?>> value :
            fixture.deviceValues.entrySet()) {
            assertSame(value.getValue(), device.get(value.getKey()),
                "'" + value.getKey() + "' was expected to be the value " +
                    "Device Detection added.");
        }
    }

    private static Object humanConfidence(FlowData data) {
        AspectPropertyValue<?> value = (AspectPropertyValue<?>)
            data.get("derived").get("HumanConfidence");
        assertTrue(value.hasValue(), value.getNoValueMessage());
        return value.getValue();
    }

    /**
     * A Pipeline of the stand-ins for Device Detection and IP Intelligence,
     * the element, and the built-in Human Confidence script, with a key
     * directory that answers as the outcome needs.
     */
    private static final class Fixture implements AutoCloseable {
        private final FakeHttpClient http = new FakeHttpClient();
        private final Pipeline pipeline;
        private final Outcome outcome;
        private final List<FlowData> data = new ArrayList<>();

        /** The values the stand-in for Device Detection adds. */
        final Map<String, AspectPropertyValue<?>> deviceValues =
            new LinkedHashMap<>();

        Fixture(
            Outcome outcome,
            boolean withElement,
            boolean withSources,
            boolean trustForwarded) throws Exception {
            this.outcome = outcome;
            deviceValues.put("IsCrawler", new AspectPropertyValueDefault<>(false));
            deviceValues.put("HasWebDriver", new AspectPropertyValueDefault<>(false));
            deviceValues.put("IsHeadless", new AspectPropertyValueDefault<>(false));
            deviceValues.put("IsVisible", new AspectPropertyValueDefault<>(true));
            deviceValues.put("BrowserReleaseYear", new AspectPropertyValueDefault<>(2026));
            deviceValues.put("BrowserReleaseAge", new AspectPropertyValueDefault<>(1));
            deviceValues.put("BrowserPreviewYear", new AspectPropertyValueDefault<>(2026));
            deviceValues.put("BrowserPreviewAge", new AspectPropertyValueDefault<>(2));
            if (outcome == Outcome.Unverified) {
                http.addStatus(RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL, 500);
            } else {
                http.addDirectory(
                    RequestSigner.SIGNATURE_AGENT_DIRECTORY_URL,
                    RequestSigner.ED25519_PUBLIC_JWK);
            }
            if (outcome == Outcome.Timeout) {
                http.hold();
            }
            PipelineBuilder builder = new PipelineBuilder(LOGGERS);
            if (withSources) {
                builder.addFlowElement(new SourceElement("device", deviceValues));
                Map<String, AspectPropertyValue<?>> ip = new LinkedHashMap<>();
                ip.put("HumanProbability", new AspectPropertyValueDefault<>(9));
                ip.put("ConnectionType",
                    new AspectPropertyValueDefault<>("Broadband"));
                builder.addFlowElement(new SourceElement("ip", ip));
            }
            if (withElement) {
                builder.addFlowElement(new AgentSignatureElementBuilder(LOGGERS)
                    .setHttpClient(http)
                    .setHostResolver(http::resolve)
                    .setClock(() -> Instant.ofEpochSecond(1735689700L))
                    .setWaitBudget(outcome == Outcome.Timeout ? 200 : 5000)
                    .setTrustForwardedEvidence(trustForwarded)
                    .build());
            }
            if (withSources) {
                builder.addFlowElement(new DerivedPropertyElementBuilder(LOGGERS)
                    .addScript(BuiltInScript.HumanConfidence)
                    .build());
            }
            pipeline = builder.setAutoCloseElements(true).build();
        }

        FlowData process(Map<String, Object> evidence) throws Exception {
            // The test reads the result after this returns, so the Flow
            // Data is closed with the fixture, or here where processing
            // fails.
            FlowData flowData = pipeline.createFlowData();
            boolean kept = false;
            try {
                for (Map.Entry<String, Object> entry : evidence.entrySet()) {
                    flowData.addEvidence(entry.getKey(), entry.getValue());
                }
                flowData.process();
                data.add(flowData);
                kept = true;
                return flowData;
            } finally {
                if (kept == false) {
                    flowData.close();
                }
            }
        }

        @Override
        public void close() {
            if (outcome == Outcome.Timeout) {
                http.release();
            }
            try {
                for (FlowData flowData : data) {
                    flowData.close();
                }
                pipeline.close();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
