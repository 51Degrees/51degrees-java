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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves that the three Web Bot Auth headers are read the way RFC 8941 and
 * RFC 9421 say they must be. The covered components, their order and the
 * exact text of the signature parameters all decide what gets signed, so
 * each of them is checked against the architecture test vectors rather
 * than against what the parser happens to produce.
 */
public class ParsingTests {

    private static final String SET_V1 = "architecture v1";

    private static final String SET_V2 = "architecture v2";

    /**
     * The eight 'Signature-Input' values of the architecture vectors, with
     * what each one says written out in full.
     * @return the case name, the fixture name, the position in that
     * fixture, the label, the covered component names, the 'key' parameter
     * on each covered component, the 'created' and 'expires' parameters and
     * the 'alg' parameter
     */
    static Stream<Arguments> signatureInputCases() {
        return Stream.of(
            Arguments.of("v1 rsa authority only", SET_V1, 0, "sig1",
                new String[] { "@authority" },
                new String[] { null },
                1735689600L, 1735693200L, "rsa-pss-sha512"),
            Arguments.of("v1 rsa with signature agent", SET_V1, 1, "sig2",
                new String[] { "@authority", "signature-agent" },
                new String[] { null, null },
                1735689600L, 1735693200L, "rsa-pss-sha512"),
            Arguments.of("v1 ed25519 authority only", SET_V1, 2, "sig1",
                new String[] { "@authority" },
                new String[] { null },
                1735689600L, 1735693200L, "ed25519"),
            Arguments.of("v1 ed25519 with signature agent", SET_V1, 3, "sig2",
                new String[] { "@authority", "signature-agent" },
                new String[] { null, null },
                1735689600L, 1735693200L, "ed25519"),
            Arguments.of("v2 rsa authority only", SET_V2, 0, "sig1",
                new String[] { "@authority" },
                new String[] { null },
                1735689600L, 4889289600L, "rsa-pss-sha512"),
            Arguments.of("v2 rsa with labeled signature agent", SET_V2, 1,
                "sig2",
                new String[] { "@authority", "signature-agent" },
                new String[] { null, "agent2" },
                1735689600L, 4889289600L, "rsa-pss-sha512"),
            Arguments.of("v2 ed25519 authority only", SET_V2, 2, "sig1",
                new String[] { "@authority" },
                new String[] { null },
                1735689600L, 4889289600L, "ed25519"),
            Arguments.of("v2 ed25519 with labeled signature agent", SET_V2,
                3, "sig2",
                new String[] { "@authority", "signature-agent" },
                new String[] { null, "agent2" },
                1735689600L, 4889289600L, "ed25519"));
    }

    /**
     * @return the eight architecture vectors named only by where they live
     */
    static Stream<Arguments> architectureCases() {
        List<Arguments> result = new ArrayList<>();
        for (String name : new String[] { SET_V1, SET_V2 }) {
            for (int index = 0; index < 4; index++) {
                result.add(Arguments.of(
                    name + " vector " + index, name, index));
            }
        }
        return result.stream();
    }

    /**
     * @return the 'Signature-Agent' header cases the standard publishes
     */
    static Stream<Arguments> signatureAgentCases() {
        List<Arguments> result = new ArrayList<>();
        for (ParsingFixtures.SignatureAgentVector vector :
            ParsingFixtures.signatureAgents()) {
            result.add(Arguments.of(vector.name, vector));
        }
        return result.stream();
    }

    /**
     * Field values that are not RFC 8941 dictionaries. Each one has to be
     * answered with null rather than with an exception, because the element
     * runs on whatever a caller puts in front of it.
     * @return the case name and the field value
     */
    static Stream<Arguments> junkFieldValues() {
        return Stream.of(
            Arguments.of("a lone comma", ","),
            Arguments.of("a leading comma", ",sig1=1"),
            Arguments.of("a trailing comma", "sig1=1,"),
            Arguments.of("an unterminated string", "sig1=\"unterminated"),
            Arguments.of("an unterminated byte sequence", "sig1=:AQID"),
            Arguments.of("a parameter value of no known type", "sig1=1;x=@"),
            Arguments.of("an inner list that never closes",
                "sig1=(\"@authority\""),
            Arguments.of("a key starting with a digit", "1=2"),
            Arguments.of("a member value that is nothing at all", "sig1="),
            Arguments.of("a very long unterminated string",
                longUnterminatedString()));
    }

    /**
     * Every 'Signature-Input' value in the eight architecture vectors
     * parses, and the covered components, their order and the six signature
     * parameters are what the vector says they are.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("signatureInputCases")
    public void signatureInputParsesToTheStatedComponents(
        String caseName,
        String setName,
        int index,
        String expectedLabel,
        String[] expectedComponents,
        String[] expectedComponentKeys,
        long expectedCreated,
        long expectedExpires,
        String expectedAlgorithm) {
        ParsingFixtures.SignedRequestVector vector = vector(setName, index);
        SignatureCandidate candidate = parse(vector, caseName);
        assertEquals(
            expectedLabel,
            candidate.getLabel(),
            "The label of " + caseName + " should be '" + expectedLabel +
            "'.");
        assertEquals(
            expectedComponents.length,
            candidate.getCoveredComponents().size(),
            "The signature of " + caseName + " should cover " +
            expectedComponents.length + " components, from '" +
            vector.signatureInput + "'.");
        for (int i = 0; i < expectedComponents.length; i++) {
            assertEquals(
                expectedComponents[i],
                candidate.getCoveredComponents().get(i).getValue(),
                "Covered component " + i + " of " + caseName + " should be '" +
                expectedComponents[i] + "', because the order of the " +
                "components decides the order of the lines of the " +
                "signature base.");
            assertEquals(
                expectedComponentKeys[i],
                candidate.getCoveredComponents().get(i)
                    .getStringParameter("key"),
                "The 'key' parameter on covered component " + i + " of " +
                caseName + " should be " + show(expectedComponentKeys[i]) +
                ".");
        }
        assertNotNull(
            candidate.getCreated(),
            "The 'created' parameter of " + caseName + " should be read as " +
            "a whole number.");
        assertEquals(
            expectedCreated,
            candidate.getCreated().longValue(),
            "The 'created' parameter of " + caseName + " should be " +
            expectedCreated + ".");
        assertNotNull(
            candidate.getExpires(),
            "The 'expires' parameter of " + caseName + " should be read as " +
            "a whole number.");
        assertEquals(
            expectedExpires,
            candidate.getExpires().longValue(),
            "The 'expires' parameter of " + caseName + " should be " +
            expectedExpires + ".");
        assertEquals(
            vector.keyId,
            candidate.getKeyId(),
            "The 'keyid' parameter of " + caseName + " should be the " +
            "thumbprint of the key the vector signed with, being '" +
            vector.keyId + "'.");
        assertEquals(
            expectedAlgorithm,
            candidate.getAlgorithm(),
            "The 'alg' parameter of " + caseName + " should be '" +
            expectedAlgorithm + "'.");
        assertEquals(
            vector.nonce,
            candidate.getNonce(),
            "The 'nonce' parameter of " + caseName + " should be the nonce " +
            "the vector states.");
        assertEquals(
            Constants.TAG_WEB_BOT_AUTH,
            candidate.getTag(),
            "The 'tag' parameter of " + caseName + " should be '" +
            Constants.TAG_WEB_BOT_AUTH + "', because every architecture " +
            "vector is a Web Bot Auth request.");
    }

    /**
     * The signature parameters are the strict serialization of the member
     * value of the 'Signature-Input' header. The architecture vectors were
     * written by a compliant signer in the strict form already, so the
     * serialization must equal the text after the label character for
     * character.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("architectureCases")
    public void signatureParamsIsTheTextAfterTheLabel(
        String caseName,
        String setName,
        int index) {
        ParsingFixtures.SignedRequestVector vector = vector(setName, index);
        SignatureCandidate candidate = parse(vector, caseName);
        String prefix = candidate.getLabel() + "=";
        assertTrue(
            vector.signatureInput.startsWith(prefix),
            "The 'Signature-Input' header of " + caseName + " should start " +
            "with the label and an equals sign.");
        assertEquals(
            vector.signatureInput.substring(prefix.length()),
            candidate.getSignatureParams(),
            "The signature parameters of " + caseName + " should be the " +
            "text after '" + prefix + "' character for character, because " +
            "RFC 9421 section 2.5 puts that text on the '@signature-params' " +
            "line of the signature base.");
    }

    /**
     * Every 'Signature-Agent' case the standard publishes parses to the
     * label, URI and type it states.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("signatureAgentCases")
    public void signatureAgentHeaderParsesToTheStatedEntries(
        String caseName,
        ParsingFixtures.SignatureAgentVector vector) {
        List<SignatureAgentEntry> entries =
            SignatureAgentEntry.tryParse(vector.header, true);
        assertNotNull(
            entries,
            "The '" + caseName + "' header '" + vector.header + "' should " +
            "parse.");
        assertEquals(
            vector.entries.size(),
            entries.size(),
            "The '" + caseName + "' header should hold " +
            vector.entries.size() + " members.");
        for (int i = 0; i < vector.entries.size(); i++) {
            assertEquals(
                vector.entries.get(i).label,
                entries.get(i).getLabel(),
                "Member " + i + " of the '" + caseName + "' header should " +
                "be labeled '" + vector.entries.get(i).label + "'.");
            assertEquals(
                vector.entries.get(i).uri,
                entries.get(i).getValue(),
                "Member " + i + " of the '" + caseName + "' header should " +
                "carry the URI '" + vector.entries.get(i).uri + "' exactly " +
                "as it was sent.");
            assertEquals(
                vector.entries.get(i).type,
                entries.get(i).getType(),
                "Member " + i + " of the '" + caseName + "' header should " +
                "be of type '" + vector.entries.get(i).type + "'.");
        }
    }

    /**
     * The URL the keys are fetched from follows the member type. A
     * 'directory' member names an origin and the well known path is added
     * to it, while a 'jwks_uri' or 'cimd' member names the document itself
     * and is used as it stands.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("signatureAgentCases")
    public void signatureAgentKeyUrlFollowsTheType(
        String caseName,
        ParsingFixtures.SignatureAgentVector vector) {
        List<SignatureAgentEntry> entries =
            SignatureAgentEntry.tryParse(vector.header, true);
        assertNotNull(
            entries,
            "The '" + caseName + "' header '" + vector.header + "' should " +
            "parse.");
        for (int i = 0; i < vector.entries.size(); i++) {
            String expected = Constants.AGENT_TYPE_DIRECTORY.equals(
                vector.entries.get(i).type)
                ? vector.entries.get(i).uri + Constants.DIRECTORY_PATH
                : vector.entries.get(i).uri;
            assertEquals(
                expected,
                entries.get(i).getKeyUrl(),
                "Member " + i + " of the '" + caseName + "' header is of " +
                "type '" + vector.entries.get(i).type + "', so its keys " +
                "should be fetched from '" + expected + "'.");
        }
    }

    /**
     * The bare quoted string form that the v1 vectors send carries no
     * label, so it parses with an empty label when the element is
     * configured to accept it.
     */
    @Test
    public void bareQuotedSignatureAgentParsesWhenAllowed() {
        String header = ParsingFixtures.architectureV1().get(1).signatureAgent;
        assertEquals(
            "\"" + ParsingFixtures.SIGNATURE_AGENT_ORIGIN + "\"",
            header,
            "The v1 vectors should send the 'Signature-Agent' header as a " +
            "bare quoted string.");
        List<SignatureAgentEntry> entries =
            SignatureAgentEntry.tryParse(header, true);
        assertNotNull(
            entries,
            "The bare quoted string header '" + header + "' should parse " +
            "when the legacy form is allowed.");
        assertEquals(
            1,
            entries.size(),
            "The bare quoted string header should hold one member.");
        assertEquals(
            "",
            entries.get(0).getLabel(),
            "The bare quoted string form carries no label, so the label " +
            "should be empty rather than null.");
        assertEquals(
            ParsingFixtures.SIGNATURE_AGENT_ORIGIN,
            entries.get(0).getValue(),
            "The member should carry the URI '" +
            ParsingFixtures.SIGNATURE_AGENT_ORIGIN + "'.");
        assertEquals(
            Constants.AGENT_TYPE_DIRECTORY,
            entries.get(0).getType(),
            "A member with no 'type' parameter should be of type '" +
            Constants.AGENT_TYPE_DIRECTORY + "'.");
        assertEquals(
            ParsingFixtures.SIGNATURE_AGENT_DIRECTORY_URL,
            entries.get(0).getKeyUrl(),
            "The keys of a 'directory' member should be fetched from '" +
            ParsingFixtures.SIGNATURE_AGENT_DIRECTORY_URL + "'.");
    }

    /**
     * A type is read as a String or a Token. A type of any other kind, here
     * an Integer, leaves the member unusable, so the header can't be read.
     */
    @Test
    public void signatureAgentTypeOfAnotherKindIsUnreadable() {
        String header = "agent1=\"" + ParsingFixtures.SIGNATURE_AGENT_ORIGIN +
            "\";type=1";
        assertNull(
            SignatureAgentEntry.tryParse(header, true),
            "The header '" + header + "' should not be read.");
    }

    /**
     * RFC 3986 allows no space in a URI, so a member with one before or
     * after its address is not read, whatever its type.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {
        " https://agent.test",
        "https://agent.test ",
        "https://agent.test/ ",
        " data:application/http-message-signatures-directory+json,a",
    })
    public void signatureAgentWithASpaceAroundTheAddressIsUnreadable(
        String address) {
        String quoted = "\"" + address + "\"";
        assertNull(SignatureAgentEntry.tryParse(quoted, true));
        assertNull(SignatureAgentEntry.tryParse("agent1=" + quoted, true));
        assertNull(SignatureAgentEntry.tryParse(
            "agent1=" + quoted + ";type=jwks_uri", true));
        assertNull(SignatureAgentEntry.tryParse(
            "agent1=" + quoted + ";type=cimd", true));
    }

    /**
     * A member of type directory is a bare origin with at most the path
     * '/', so any other path is not read, even one that RFC 3986 section
     * 5.2.4 would shorten to '/'.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {
        "//", "///", "/.", "/./", "/..", "/a/..", "/a/../", "/a",
    })
    public void directoryAddressWithAPathIsUnreadable(String path) {
        String quoted = "\"https://agent.test" + path + "\"";
        assertNull(SignatureAgentEntry.tryParse(quoted, true));
        assertNull(SignatureAgentEntry.tryParse("agent1=" + quoted, true));
        assertNull(SignatureAgentEntry.tryParse(
            "agent1=" + quoted + ";type=directory", true));
    }

    /**
     * A member of type directory is read with no path and with the path
     * '/', and both give the same key address.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {"", "/"})
    public void directoryAddressWithNoPathIsRead(String path) {
        List<SignatureAgentEntry> entries = SignatureAgentEntry.tryParse(
            "agent1=\"https://agent.test" + path + "\"", true);
        assertNotNull(entries);
        assertEquals(
            "https://agent.test" + Constants.DIRECTORY_PATH,
            entries.get(0).getKeyUrl());
    }

    /**
     * A host is labels of letters, digits, hyphens and underscores between
     * single dots, each starting with a letter or a digit, or an IPv6
     * address with no zone id, and a port is a number up to 65535.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {
        ".", "a..b", ".a", "a..", "*", "a*b", "a%67ent", "%61", "a+b", "a~b",
        "-a", "-a.b", "a.-b", "_a", "a._b", "a!b", "a'b", "a(b)", "a,b",
        "a;b", "a=b", "a$b", "a&b", "a%00b",
        "[fe80::1%25eth0]", "[fe80::1%eth0]", "[::1", "[::1]a", "[]",
        "a:65536", "a:4294967739", "a:b", ":443", "[::1]:65536",
    })
    public void signatureAgentWithAnotherHostIsUnreadable(String host) {
        for (String type : new String[]{
            "", ";type=directory", ";type=jwks_uri", ";type=cimd"}) {
            assertNull(SignatureAgentEntry.tryParse(
                "agent1=\"https://" + host + "\"" + type, true),
                host + type);
        }
    }

    /**
     * A name or an IPv6 address gives the key address, in lower case and
     * with its default port taken off.
     */
    @ParameterizedTest(name = "''{0}''")
    @CsvSource({
        "a, a", "a., a.", "a-, a-", "a-.b, a-.b", "a_, a_", "a_b, a_b",
        "xn--a, xn--a", "1.2.3.256, 1.2.3.256", "127.1, 127.1",
        "A.Test, a.test", "[::1], [::1]", "[::FFFF:8.8.8.8], [::ffff:8.8.8.8]",
        "a:, a", "a:443, a", "a:0443, a", "a:000000443, a", "a:0, a:0",
        "a_b:65535, a_b:65535", "[::1]:8443, [::1]:8443",
    })
    public void signatureAgentHostIsRead(String host, String expected) {
        List<SignatureAgentEntry> entries = SignatureAgentEntry.tryParse(
            "agent1=\"https://" + host + "\"", true);
        assertNotNull(entries);
        assertEquals("https://" + expected + Constants.DIRECTORY_PATH,
            entries.get(0).getKeyUrl());
    }

    /**
     * A label has 63 characters at most, and the whole name has no limit.
     */
    @Test
    public void signatureAgentLabelHas63CharactersAtMost() {
        String label = new String(new char[63]).replace('\0', 'a');
        StringBuilder name = new StringBuilder(label);
        for (int i = 0; i < 9; i++) {
            name.append('.').append(label);
        }
        for (String host : new String[]{label, label + ".test", name + "."}) {
            assertNotNull(SignatureAgentEntry.tryParse(
                "agent1=\"https://" + host + "\"", true), host);
        }
        for (String host : new String[]{
            label + "a", label + "a.test", "test." + label + "a"}) {
            assertNull(SignatureAgentEntry.tryParse(
                "agent1=\"https://" + host + "\"", true), host);
        }
    }

    /**
     * An address of type jwks_uri or cimd that holds a character RFC 3986
     * does not allow is not a URI, and one that holds only allowed
     * characters is used as it was sent.
     */
    @Test
    public void addressOfKeysIsAUri() {
        for (String type : new String[]{";type=jwks_uri", ";type=cimd"}) {
            for (String path : new String[]{
                "/a|b", "/%", "/a?b=%zz", "/a^b", "/a?b[0]=c", "/a#[b]",
                "/a[b]", "/a?b={c}"}) {
                assertNull(SignatureAgentEntry.tryParse(
                    "agent1=\"https://agent.test" + path + "\"" + type,
                    true), path + type);
            }
            String address =
                "https://agent.test/a%7Cb/~c;d=(e)?f=g/h?i&j=!$'*+,@:";
            List<SignatureAgentEntry> entries = SignatureAgentEntry.tryParse(
                "agent1=\"" + address + "\"" + type, true);
            assertNotNull(entries);
            assertEquals(address, entries.get(0).getKeyUrl());
        }
    }

    /**
     * A 'data:' URI states the directory media type and nothing longer, and
     * its base64 holds no space.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {
        "data:application/http-message-signatures-directory+jsonx,a",
        "data:application/http-message-signatures-directory+json ,a",
        "data:application/http-message-signatures-directory+json ;a=b,a",
        "data:application/http-message-signatures-directory+json;base64,Y Q==",
        "data:application/http-message-signatures-directory+json;base64,YQ== ",
        "data:application/http-message-signatures-directory+json;base64,YQ  ",
    })
    public void inlineDirectoryOfAnotherFormIsUnreadable(String address) {
        String quoted = "\"" + address + "\"";
        assertNull(SignatureAgentEntry.tryParse(quoted, true));
        assertNull(SignatureAgentEntry.tryParse("agent1=" + quoted, true));
    }

    /**
     * The media type of a 'data:' URI is read in any case and with
     * parameters after it.
     */
    @ParameterizedTest(name = "''{0}''")
    @ValueSource(strings = {
        "data:application/http-message-signatures-directory+json,a",
        "data:Application/HTTP-message-signatures-directory+JSON,a",
        "data:application/http-message-signatures-directory+json;a=b,a",
        "data:application/http-message-signatures-directory+json;base64,YQ==",
        "data:application/http-message-signatures-directory+json;a=b;base64,YQ==",
    })
    public void inlineDirectoryIsRead(String address) {
        List<SignatureAgentEntry> entries = SignatureAgentEntry.tryParse(
            "agent1=\"" + address + "\"", true);
        assertNotNull(entries);
        assertArrayEquals(
            new byte[]{'a'}, entries.get(0).getInlineDirectory());
    }

    /**
     * The bare quoted string form is refused when the element is configured
     * to take only the dictionary form, because a member with no label
     * cannot be named by a covered component.
     */
    @Test
    public void bareQuotedSignatureAgentIsRefusedWhenNotAllowed() {
        String header = ParsingFixtures.architectureV1().get(1).signatureAgent;
        assertNull(
            SignatureAgentEntry.tryParse(header, false),
            "The bare quoted string header '" + header + "' should be " +
            "refused when the legacy form is not allowed.");
    }

    /**
     * The dictionary parser answers null for field values it cannot read
     * rather than throwing, whatever is put in front of it.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("junkFieldValues")
    public void junkIsRefusedRatherThanThrown(String caseName, String input) {
        assertNull(
            StructuredFieldParser.tryParseDictionary(input),
            "A field value with " + caseName + ", being '" + trim(input) +
            "', should be refused.");
    }

    /**
     * A field value of no characters is an empty dictionary, which RFC 8941
     * section 4.2.2 requires, so the parser accepts it.
     */
    @Test
    public void emptyFieldValueIsAnEmptyDictionary() {
        SfDictionary result = StructuredFieldParser.tryParseDictionary("");
        assertNotNull(
            result,
            "RFC 8941 section 4.2.2 says a field value of no characters is " +
            "an empty dictionary, so the empty string should be accepted.");
        assertEquals(
            0,
            result.size(),
            "The empty string should give a dictionary of no members.");
        assertNull(
            SignatureCandidate.tryBuild(result, result),
            "Signature headers offering no signature at all cannot be " +
            "checked, so no candidates should be built from them.");
    }

    /**
     * A null field value is refused, because Evidence can hold a null as
     * easily as it can hold text.
     */
    @Test
    public void nullFieldValueIsRefused() {
        assertNull(
            StructuredFieldParser.tryParseDictionary(null),
            "A null field value should be refused.");
    }

    /**
     * The pairings that make the headers unreadable, checked at the parsing
     * layer: a label in one header without the other, and a signature that
     * is not a byte sequence.
     */
    @Test
    public void unpairedOrMisshapenHeadersBuildNoCandidates() {
        ParsingFixtures.SignedRequestVector vector =
            ParsingFixtures.architectureV2().get(2);
        SfDictionary input =
            StructuredFieldParser.tryParseDictionary(vector.signatureInput);
        SfDictionary signature =
            StructuredFieldParser.tryParseDictionary(vector.signature);
        assertNotNull(input);
        assertNotNull(signature);
        assertNotNull(SignatureCandidate.tryBuild(input, signature));
        assertNull(
            SignatureCandidate.tryBuild(
                input,
                StructuredFieldParser.tryParseDictionary(
                    vector.signature + ", sig9=:AQID:")),
            "A label in the signature that the signature input lacks " +
            "should build no candidates.");
        assertNull(
            SignatureCandidate.tryBuild(
                StructuredFieldParser.tryParseDictionary(
                    vector.signatureInput + ", sig9=(\"@authority\")"),
                signature),
            "A label in the signature input that the signature lacks " +
            "should build no candidates.");
        assertNull(
            SignatureCandidate.tryBuild(
                input,
                StructuredFieldParser.tryParseDictionary(
                    vector.signature.replace(":", ""))),
            "A signature written without its colons is a token, not a byte " +
            "sequence, so no candidates should be built.");
        assertNull(
            StructuredFieldParser.tryParseDictionary(
                "sig1=(\"@authority\");created=1735689600;keyid=\"unclosed"),
            "Unbalanced quotes in the signature input should be refused.");
    }

    private static ParsingFixtures.SignedRequestVector vector(
        String setName,
        int index) {
        List<ParsingFixtures.SignedRequestVector> vectors =
            SET_V1.equals(setName)
                ? ParsingFixtures.architectureV1()
                : ParsingFixtures.architectureV2();
        assertEquals(
            4,
            vectors.size(),
            "The " + setName + " fixture should hold four vectors.");
        return vectors.get(index);
    }

    private static SignatureCandidate parse(
        ParsingFixtures.SignedRequestVector vector,
        String caseName) {
        SfDictionary input =
            StructuredFieldParser.tryParseDictionary(vector.signatureInput);
        assertNotNull(
            input,
            "The 'Signature-Input' header of " + caseName + ", being '" +
            vector.signatureInput + "', should parse.");
        SfDictionary signature =
            StructuredFieldParser.tryParseDictionary(vector.signature);
        assertNotNull(
            signature,
            "The 'Signature' header of " + caseName + " should parse.");
        List<SignatureCandidate> candidates =
            SignatureCandidate.tryBuild(input, signature);
        assertNotNull(
            candidates,
            "The two signature headers of " + caseName + " should pair up " +
            "into a signature to check.");
        assertEquals(
            1,
            candidates.size(),
            caseName + " offers one signature, so one should be found.");
        return candidates.get(0);
    }

    /**
     * Build a long field value that opens a quoted string and never closes
     * it. None of the characters after the opening quote is a quote, so the
     * string cannot end and the value cannot be read however long it runs.
     */
    private static String longUnterminatedString() {
        String alphabet = "abc019 ;=,():@\\|";
        StringBuilder builder = new StringBuilder("sig1=(\"");
        for (int i = 0; i < 4096; i++) {
            builder.append(alphabet.charAt((i * 7 + 3) % alphabet.length()));
        }
        return builder.toString();
    }

    private static String show(String value) {
        return value == null ? "absent" : "'" + value + "'";
    }

    private static String trim(String value) {
        return value.length() <= 60
            ? value
            : value.substring(0, 60) + "... (" + value.length() +
                " characters)";
    }
}
