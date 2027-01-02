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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the signature base builder on its own, apart from any Evidence:
 * the shape of the text RFC 9421 section 2.5 defines, the refusal of a
 * component that cannot be rebuilt or is not a string, the 64 KB limit on
 * the base, and the '@authority' rules of RFC 9421 section 2.2.3.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L489-L519">Specification</a>
 */
public class SignatureBaseTests {

    /**
     * The host is lower cased and only an empty port and the default port for
     * the scheme are removed, and a port inside the brackets of an IPv6 host
     * is never taken for the port.
     */
    @ParameterizedTest(name = "{0} over {1} is {2}")
    @CsvSource({
        "Example.COM, https, example.com",
        "example.com:443, https, example.com",
        "example.com:80, http, example.com",
        "example.com:443, http, example.com:443",
        "example.com:80, https, example.com:80",
        "example.com:8443, https, example.com:8443",
        "'  example.com  ', https, example.com",
        "[::1]:443, https, [::1]",
        "[::1], https, [::1]",
        "example.com:, https, example.com",
        "example.com:, http, example.com",
        "[::1]:, https, [::1]",
        "[::1]:, http, [::1]",
        "[2001:db8::1]:8080, https, [2001:db8::1]:8080",
    })
    public void authorityFollowsTheRules(
        String host,
        String scheme,
        String expected) {
        assertEquals(expected, SignatureBase.buildAuthority(host, scheme));
    }

    /**
     * Where the scheme is not known, neither port is the default one, so a host
     * with port 80 or 443 gives no authority.
     */
    @Test
    public void unknownSchemeAssumesNoDefaultPort() {
        for (String host : new String[]{"example.com", "[::1]"}) {
            assertEquals(host, SignatureBase.buildAuthority(host, null));
            assertEquals(host, SignatureBase.buildAuthority(host + ":", null));
            assertEquals(host + ":8080",
                SignatureBase.buildAuthority(host + ":8080", null));
            assertNull(SignatureBase.buildAuthority(host + ":80", null));
            assertNull(SignatureBase.buildAuthority(host + ":443", null));
        }
    }

    /**
     * Only a space and a tab are taken from the ends of the host, so any
     * other character stays part of it.
     */
    @Test
    public void onlySpacesAndTabsAreTrimmed() {
        assertEquals("example.com",
            SignatureBase.buildAuthority("\t example.com \t", "https"));
        for (String kept : new String[]{
            "\u000b", "\f", "\r", "\n", "\0"}) {
            assertEquals("example.com" + kept,
                SignatureBase.buildAuthority("example.com" + kept, "https"));
        }
    }

    /**
     * A host holding a character outside ASCII gives no authority, one that
     * lowering the case turns into an ASCII letter included.
     */
    @Test
    public void hostOutsideAsciiGivesNoAuthority() {
        for (String host : new String[]{
            "\u00e9.com", "example.com\u00a0", "\u2003example.com",
            "\u212a.com"}) {
            assertNull(SignatureBase.buildAuthority(host, "https"));
        }
    }

    /**
     * With no host, one of only spaces, or one that starts with a colon,
     * there is no authority to build.
     */
    @Test
    public void noHostGivesNoAuthority() {
        assertNull(SignatureBase.buildAuthority(null, "https"));
        assertNull(SignatureBase.buildAuthority("", "https"));
        assertNull(SignatureBase.buildAuthority(" ", "https"));
        assertNull(SignatureBase.buildAuthority(" \t ", null));
        assertNull(SignatureBase.buildAuthority(":443", "https"));
        assertNull(SignatureBase.buildAuthority(":", "https"));
        assertNull(SignatureBase.buildAuthority("::1", "https"));
    }

    /**
     * Each covered component gives one line, in the order the signer listed
     * them, written as the strict serialization of its identifier, and the
     * last line carries the signature parameters with no newline after it.
     */
    @Test
    public void baseHasOneLinePerComponentThenTheParameters() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" \"signature-agent\";key=\"agent1\");" +
            "created=1;expires=2;keyid=\"k\";tag=\"web-bot-auth\"");
        assertNotNull(input);
        SfMember member = input.get("sig1");
        final Map<String, String> values = new HashMap<>();
        values.put("@authority", "example.com");
        values.put("signature-agent", "\"https://agent.test\"");
        String base = SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            new ComponentResolver() {
                @Override
                public String tryResolve(String name, SfItem component) {
                    return values.get(name);
                }
            });
        assertEquals(
            "\"@authority\": example.com\n" +
            "\"signature-agent\";key=\"agent1\": \"https://agent.test\"\n" +
            "\"@signature-params\": (\"@authority\" " +
            "\"signature-agent\";key=\"agent1\");created=1;expires=2;" +
            "keyid=\"k\";tag=\"web-bot-auth\"",
            base);
    }

    /**
     * A component the resolver cannot rebuild makes the whole base
     * unbuildable.
     */
    @Test
    public void unresolvableComponentGivesNoBase() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" \"content-type\");created=1");
        assertNotNull(input);
        SfMember member = input.get("sig1");
        assertNull(SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            new ComponentResolver() {
                @Override
                public String tryResolve(String name, SfItem component) {
                    return "@authority".equals(name) ? "example.com" : null;
                }
            }));
    }

    /**
     * RFC 9421 section 2.1 requires every component identifier to be a
     * string, so a token in the list of covered components makes the base
     * unbuildable.
     */
    @Test
    public void componentThatIsNotAStringGivesNoBase() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" host);created=1");
        assertNotNull(input);
        SfMember member = input.get("sig1");
        List<SfItem> components = member.getInnerList();
        assertNull(SignatureBase.tryBuild(
            components,
            StructuredFieldSerializer.serialize(member),
            new StructuredFieldSerializationTests.FixedResolver()));
    }

    /** The parameters every base in the length tests ends with. */
    private static final String LIMIT_PARAMETERS =
        "(\"@authority\");created=1;expires=2;keyid=\"k\"";

    /**
     * The length of a base whose one '@authority' line carries no value.
     */
    private static final int LIMIT_OVERHEAD =
        ("\"@authority\": \n\"@signature-params\": " +
            LIMIT_PARAMETERS).length();

    /**
     * Build a base over '@authority' alone, whose value is padded so the
     * base is the given length.
     */
    private static String buildOfLength(int length, boolean[] tooLong) {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=" + LIMIT_PARAMETERS);
        assertNotNull(input);
        SfMember member = input.get("sig1");
        char[] padding = new char[length - LIMIT_OVERHEAD];
        Arrays.fill(padding, 'a');
        final String value = new String(padding);
        return SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            new ComponentResolver() {
                @Override
                public String tryResolve(String name, SfItem component) {
                    return value;
                }
            },
            tooLong);
    }

    /**
     * A base of exactly 64 KB, 65,536 bytes with the '@signature-params'
     * line, is built.
     */
    @Test
    public void baseOfExactlyTheLimitIsBuilt() {
        boolean[] tooLong = new boolean[1];
        String base = buildOfLength(SignatureBase.MAXIMUM_BASE_BYTES, tooLong);
        assertNotNull(base);
        assertEquals(65536, base.length());
        assertFalse(tooLong[0]);
    }

    /**
     * A base one byte longer than 64 KB, 65,537 bytes, is not built, and
     * is reported as too long.
     */
    @Test
    public void baseOneByteOverTheLimitIsNotBuilt() {
        boolean[] tooLong = new boolean[1];
        assertNull(buildOfLength(
            SignatureBase.MAXIMUM_BASE_BYTES + 1, tooLong));
        assertTrue(tooLong[0]);
    }

    /**
     * The length is added up as each value is read, and no value after the
     * one that passes the limit is read.
     */
    @Test
    public void noValueIsReadOnceTheLimitIsPassed() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" \"host\" \"signature-agent\");created=1");
        assertNotNull(input);
        SfMember member = input.get("sig1");
        final List<String> read = new ArrayList<>();
        final String large = new String(
            new char[SignatureBase.MAXIMUM_BASE_BYTES]).replace('\0', 'a');
        boolean[] tooLong = new boolean[1];
        assertNull(SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            new ComponentResolver() {
                @Override
                public String tryResolve(String name, SfItem component) {
                    read.add(name);
                    return "host".equals(name) ? large : "example.com";
                }
            },
            tooLong));
        assertTrue(tooLong[0]);
        assertEquals(Arrays.asList("@authority", "host"), read);
    }

    /**
     * Where the parameters alone pass the limit, a first component that
     * can't be rebuilt is reported as that and not as a base too long, and
     * a first component that can be rebuilt gives a base too long.
     */
    @Test
    public void firstComponentIsReadBeforeTheLimitIsCompared() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\");created=1");
        assertNotNull(input);
        List<SfItem> components = input.get("sig1").getInnerList();
        String parameters = new String(
            new char[SignatureBase.MAXIMUM_BASE_BYTES]).replace('\0', 'a');
        boolean[] tooLong = new boolean[1];
        assertNull(SignatureBase.tryBuild(
            components, parameters, (name, component) -> null, tooLong));
        assertFalse(tooLong[0]);
        assertNull(SignatureBase.tryBuild(
            components, parameters, (name, component) -> "a", tooLong));
        assertTrue(tooLong[0]);
        assertNull(SignatureBase.tryBuild(
            new ArrayList<SfItem>(), parameters,
            (name, component) -> null, tooLong));
        assertTrue(tooLong[0]);
    }

    /**
     * The components are checked in the order they are listed, so where the
     * component 'host' passes the limit and another is listed twice or is
     * not a string, the one that comes first decides.
     */
    @ParameterizedTest(name = "{0} is too long: {1}")
    @CsvSource(quoteCharacter = '\'', value = {
        "(\"@method\" \"host\" \"@method\"), true",
        "(\"host\" \"host\"), true",
        "(\"@method\" \"@method\" \"host\"), false",
        "(\"host\" 1), true",
        "(\"host\" method), true",
        "(1 \"host\"), false",
        "(method \"host\"), false"
    })
    public void firstComponentThatFailsDecidesTheOutcome(
        String list, boolean expected) {
        SfDictionary input =
            StructuredFieldParser.tryParseDictionary("sig1=" + list);
        assertNotNull(input);
        SfMember member = input.get("sig1");
        final String large = new String(
            new char[SignatureBase.MAXIMUM_BASE_BYTES]).replace('\0', 'a');
        boolean[] tooLong = new boolean[1];
        assertNull(SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            (name, component) -> "host".equals(name) ? large : "example.com",
            tooLong));
        assertEquals(expected, tooLong[0]);
    }

    /**
     * A list that repeats an identifier gives no base, and only the values
     * before the repeat are read.
     */
    @Test
    public void noValueIsReadOnceAnIdentifierIsRepeated() {
        SfDictionary input = StructuredFieldParser.tryParseDictionary(
            "sig1=(\"@authority\" \"host\" \"@authority\" \"@method\")");
        assertNotNull(input);
        SfMember member = input.get("sig1");
        final List<String> read = new ArrayList<>();
        boolean[] tooLong = new boolean[1];
        assertNull(SignatureBase.tryBuild(
            member.getInnerList(),
            StructuredFieldSerializer.serialize(member),
            (name, component) -> {
                read.add(name);
                return "example.com";
            },
            tooLong));
        assertFalse(tooLong[0]);
        assertEquals(Arrays.asList("@authority", "host"), read);
    }
}
