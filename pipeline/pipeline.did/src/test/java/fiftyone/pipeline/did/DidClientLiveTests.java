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

package fiftyone.pipeline.did;

import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Tests against the live cloud service. They run once for each resource
 * key {@link LiveCloudKeys#PASSES} names, each with the license key of its
 * own account where the pass has one, and a pass is skipped, naming the
 * variable to set, when its resource key is not set.
 * {@code _51DEGREES_CLOUD_ENDPOINT} points them at another host. Each test
 * creates a 51Did through the cloud {@code json} endpoint, which is one use
 * against the resource key, plus one for each cloud call it then makes.
 * <p>
 * The resource key has to carry the FODid product, and the CloudV5FODiD
 * product for the marketing usages. A key without them gets an answer from
 * the service with no identifier in it, which these tests report as an
 * entitlement failure carrying the service's reason and naming the
 * product.
 */
@RunWith(Parameterized.class)
public class DidClientLiveTests {

    /**
     * The name the resource key of each pass is read from, which names the
     * pass, and the name its license key is read from, or null.
     */
    @Parameterized.Parameters(name = "{0}")
    public static List<Object[]> passes() {
        List<Object[]> passes = new ArrayList<>();
        for (String[] pass : LiveCloudKeys.PASSES) {
            passes.add(pass);
        }
        return passes;
    }

    private final String resourceKeyName;
    private final String licenseKeyName;
    private String resourceKey;
    private String licenseKey;
    private DidClient client;

    public DidClientLiveTests(String resourceKeyName, String licenseKeyName) {
        this.resourceKeyName = resourceKeyName;
        this.licenseKeyName = licenseKeyName;
    }

    @Before
    public void init() {
        resourceKey = LiveCloudKeys.read(resourceKeyName);
        // One lookup serves both, so the key the form body sends and the
        // one hasLicenseKey() answers for can never disagree.
        licenseKey = LiveCloudKeys.read(licenseKeyName);
        if (resourceKey == null && licenseKey != null) {
            fail(LiveCloudKeys.missingResourceKey(
                resourceKeyName, licenseKeyName));
        }
        Assume.assumeTrue(LiveCloudKeys.noResourceKey(resourceKeyName),
            resourceKey != null);
        client = new DidClient(resourceKey, licenseKey);
    }

    @Test
    public void create_Parse_VerifyOffline_VerifyThroughTheCloud()
            throws Exception {
        FodId fodId = create();
        if (fodId == null) {
            return;
        }

        assertEquals(DidClient.SignatureCheck.VERIFIED,
            client.verifySignatureDetailed(fodId).join());
        assertTrue(client.verifySignature(fodId).join());
        assertTrue(client.verify(fodId).join());
    }

    @Test
    public void redeem_GarbageResult_IsUnreadable() throws Exception {
        FodId fodId = create();
        if (fodId == null) {
            return;
        }

        RedeemResult result;
        try {
            result = client.redeem(fodId, "not-base64url!!", "live-test")
                .join();
        } catch (CompletionException reported) {
            if (reported.getCause() instanceof DidNotSupportedException) {
                // Reported rather than skipped. The redeem endpoint is
                // part of the cloud service these tests exist to check,
                // so a host that does not offer it is a real result and
                // has to be seen.
                throw new AssertionError(
                    "The cloud service at " + client.getEndpoint()
                    + " answered that it does not offer the creator "
                    + "context, so the redeem endpoint could not be "
                    + "called. Point _51DEGREES_CLOUD_ENDPOINT at a "
                    + "service that offers it, or leave it unset for the "
                    + "51Degrees cloud.", reported.getCause());
            }
            throw reported;
        }

        assertEquals(200, result.getStatusCode());
        assertEquals(Outcome.UNREADABLE, result.getOutcome());
        // The cloud still writes the reason to context, as it did before
        // status was added.
        assertEquals("unreadable", result.getContextValue());
    }

    /**
     * The whole creator context round trip, with no browser in it. A
     * marketing 51Did is created, the sealed verdict is fetched the way a
     * page fetches it, and the acting party redeems that verdict with its
     * License Key, which is the call a server makes.
     * <p>
     * Written out as plain requests rather than through the client, because
     * the client deliberately offers no verify-full method. That call
     * belongs to the browser, and a server calling it learns nothing about
     * the browser it is asking about. Here both calls come from one
     * process, so the connection that created the identifier is the
     * connection presenting it and the verdict has to be verified.
     */
    @Test
    public void verifyFullThenRedeemWithTheLicence_ReadsTheVerdict()
            throws Exception {
        Assume.assumeTrue(
            LiveCloudKeys.noLicenseKey(licenseKeyName),
            client.hasLicenseKey());

        Answer answer = identifiersFor("id.usage", "standard");
        if (answer.held) {
            return;
        }
        List<FodId> identifiers = answer.identifiers;
        Assume.assumeTrue(
            LiveCloudKeys.notEntitled("id.usage=standard", answer.reason,
                LiveCloudKeys.MARKETING),
            identifiers.isEmpty() == false);
        FodId fodId = identifiers.get(0);
        assertEquals(Usage.STANDARD, fodId.getUsage());

        String sealed = verifyFull(fodId.asBase64());

        RedeemResult redeemed;
        try {
            redeemed = client.redeem(fodId, sealed, null).join();
        } catch (CompletionException reported) {
            if (reported.getCause() instanceof DidNotSupportedException) {
                Assume.assumeNoException(
                    "The host does not offer the creator context.",
                    reported.getCause());
                return;
            }
            throw reported;
        }

        assertEquals("Redeeming: " + redeemed.getRaw(),
            200, redeemed.getStatusCode());
        assertEquals("Redeeming: " + redeemed.getRaw(),
            Outcome.SUCCESS, redeemed.getOutcome());
        assertEquals("The identifier was just created by this client, so "
            + "its signature has to read as genuine: " + redeemed.getRaw(),
            RedeemResult.Signature.VERIFIED, redeemed.getSignature());
        assertEquals("The identifier was created and presented on one "
            + "connection, so every factor has to match. The service "
            + "answered: " + redeemed.getRaw(),
            RedeemResult.Context.VERIFIED, redeemed.getContext());
        assertNotNull("A redeemed verdict says when it was made.",
            redeemed.getVerifiedAt());
        assertNoValueOrAbsent("redeem: " + redeemed.getRaw(),
            redeemed.getHumanConfidence(),
            redeemed.getHumanConfidenceNullReason());
        // A verified verdict matched everywhere, so the service sends no
        // factor breakdown with it and there is nothing to read. Where it
        // does send one, every name in it is read.
        for (Map.Entry<String, RedeemResult.Factor> factor
                : redeemed.getFactors().entrySet()) {
            assertNotNull("Factor " + factor.getKey() + " was not read.",
                factor.getValue());
        }
    }

    /**
     * The address the identifier is created for. It is a documentation
     * address, reserved so that it belongs to nobody, and so it is never
     * the address this test's own connection comes from.
     */
    private static final String CREATED_FOR = "192.0.2.10";

    /**
     * Every factor the service compares, read by name. The identifier is
     * created by a licensed caller that states another address, so when
     * this connection then presents it as a page the address it carries is
     * not the one being checked and the verdict is a mismatch. That is the
     * one mismatch a test can arrange without a browser.
     * <p>
     * The address has to come from a licensed caller. The service takes
     * the address of a caller that sends a resource key alone from the
     * connection, whatever address that caller states.
     * <p>
     * The names are written out rather than taken from the package,
     * because a list the package supplied would agree with itself whatever
     * the package said. These are the names the service sends.
     */
    @Test
    public void anIdentifierForAnotherAddress_ReportsEveryFactor()
            throws Exception {
        Assume.assumeTrue(
            LiveCloudKeys.noLicenseKey(licenseKeyName),
            client.hasLicenseKey());

        Answer answer = identifiersCreatedFor(
            "id.usage", "standard", CREATED_FOR);
        if (answer.held) {
            return;
        }
        List<FodId> identifiers = answer.identifiers;
        Assume.assumeTrue(
            LiveCloudKeys.notEntitled("id.usage=standard", answer.reason,
                LiveCloudKeys.MARKETING),
            identifiers.isEmpty() == false);
        FodId fodId = identifiers.get(0);

        String sealed = verifyFull(fodId.asBase64());

        RedeemResult redeemed;
        try {
            redeemed = client.redeem(fodId, sealed, null).join();
        } catch (CompletionException reported) {
            if (reported.getCause() instanceof DidNotSupportedException) {
                Assume.assumeNoException(
                    "The host does not offer the creator context.",
                    reported.getCause());
                return;
            }
            throw reported;
        }

        assertEquals("Redeeming: " + redeemed.getRaw(),
            200, redeemed.getStatusCode());
        assertEquals("The identifier is genuine whatever address it "
            + "carries: " + redeemed.getRaw(),
            RedeemResult.Signature.VERIFIED, redeemed.getSignature());
        assertEquals("It carries another address than the one presenting "
            + "it, so the context cannot be verified: " + redeemed.getRaw(),
            RedeemResult.Context.MISMATCH, redeemed.getContext());
        assertTrue("A mismatch has to say which factor differed: "
            + redeemed.getRaw(), redeemed.hasFactors());

        String[] names = {
            "transport", "device", "browserip", "connectionip", "asn",
            "platformname", "platformversion", "browsername",
            "browserversion",
        };
        Map<String, RedeemResult.Factor> factors = redeemed.getFactors();
        for (String name : names) {
            assertNotNull("No " + name + " factor was reported: "
                + redeemed.getRaw(), factors.get(name));
        }
        assertEquals("The address is the one thing that differs, so that "
            + "is the factor that has to say so: " + redeemed.getRaw(),
            RedeemResult.Factor.MISMATCH, factors.get("browserip"));
    }

    /**
     * A 51Did made without HumanConfidence carries no Value. A cloud that
     * knows the Value answers Absent to a License Key valid for Human
     * Confidence, or no Value and its reason to any other call. A cloud
     * from before the Value answers as it always has, and the client gives
     * no Value and says the cloud did not return one. Either way the
     * answer is valid and nothing throws.
     */
    @Test
    public void verifyDetailed_A51DidMadeWithoutHumanConfidenceHasNoValue()
            throws Exception {
        FodId fodId = create();
        if (fodId == null) {
            return;
        }

        Verification verification = client.verifyDetailed(fodId).join();

        assertTrue(verification.toString(), verification.isValid());
        assertEquals(200, verification.getStatusCode());
        assertNoValueOrAbsent("verify: " + verification.getRaw(),
            verification.getHumanConfidence(),
            verification.getHumanConfidenceNullReason());
        assertTrue(client.verify(fodId).join());
    }

    /**
     * The sealed result from {@code verify-context} redeems as the one
     * from {@code verify-full} does, carrying both outcomes and, for a
     * 51Did made without HumanConfidence, no Value or Absent.
     */
    @Test
    public void verifyContextThenRedeem_ReadsTheOutcomeAndNoValue()
            throws Exception {
        Assume.assumeTrue(
            LiveCloudKeys.noLicenseKey(licenseKeyName),
            client.hasLicenseKey());
        FodId fodId = create();
        if (fodId == null) {
            return;
        }
        String sealed = sealedFrom("verify-context", fodId.asBase64());

        RedeemResult redeemed = client.redeem(fodId, sealed, null).join();

        assertEquals("Redeeming: " + redeemed.getRaw(),
            200, redeemed.getStatusCode());
        assertEquals("Redeeming: " + redeemed.getRaw(),
            Outcome.SUCCESS, redeemed.getOutcome());
        assertNoValueOrAbsent("redeem: " + redeemed.getRaw(),
            redeemed.getHumanConfidence(),
            redeemed.getHumanConfidenceNullReason());
    }

    /**
     * Absent from a cloud that knows the Value, or no Value with a reason
     * from one that does not return it.
     */
    private static void assertNoValueOrAbsent(
            String label, HumanConfidence value, String reason) {
        if (value == null) {
            assertNotNull(label + ": no Value has to come with a reason",
                reason);
        } else {
            assertEquals(label, HumanConfidence.ABSENT, value);
        }
    }

    /**
     * The sealed verdict for one identifier, fetched as a page fetches it.
     *
     * @param fodId the identifier as base64
     * @return the sealed result to redeem
     */
    private String verifyFull(String fodId) throws Exception {
        return sealedFrom("verify-full", fodId);
    }

    /**
     * The sealed result the named verify endpoint, {@code verify-context}
     * or {@code verify-full}, gives for one identifier.
     *
     * @param name  the endpoint
     * @param fodId the identifier as base64
     * @return the sealed result to redeem
     */
    private String sealedFrom(String name, String fodId) throws Exception {
        String url = client.getEndpoint() + "id/" + name + "/"
            + DidClient.encode(resourceKey)
            + "?51did=" + DidClient.encode(fodId);
        HttpURLConnection connection = (HttpURLConnection)
            URI.create(url).toURL().openConnection();
        connection.setRequestProperty("User-Agent", "pipeline.did live test");
        int status = connection.getResponseCode();
        String body = readAll(status >= 400
            ? connection.getErrorStream()
            : connection.getInputStream());
        assertEquals("Calling " + name + ": " + body, 200, status);
        // sealedResult, or result from a host before that name.
        JSONObject verified = new JSONObject(body);
        String sealed = verified.optString("sealedResult",
            verified.optString("result", null));
        Assume.assumeTrue(
            "This host answered " + name + " in the open, so it holds no "
            + "context secret and there is nothing to redeem: " + body,
            sealed != null && sealed.isEmpty() == false);
        return sealed;
    }

    /**
     * Creates a 51Did for this connection through the cloud {@code json}
     * endpoint, the same call a page or the cloud request engine makes.
     * Where the call requested HumanConfidence, it asserts that this first
     * call returned no 51Did and returns null, and the test ends there.
     */
    private FodId create() throws Exception {
        // id.usage is required. Without it the service takes the caller
        // as not having asked for a 51Did at all and creates none.
        String url = client.getEndpoint() + "json?resource="
            + DidClient.encode(resourceKey)
            + "&id.usage=non-marketing&values=FODiD.IdProbGlobal";
        HttpURLConnection connection = (HttpURLConnection)
            URI.create(url).toURL().openConnection();
        connection.setRequestProperty("User-Agent", "pipeline.did live test");
        int status = connection.getResponseCode();
        String body = readAll(status >= 400
            ? connection.getErrorStream()
            : connection.getInputStream());
        assertEquals("Creating a 51Did: " + body, 200, status);
        JSONObject answer = new JSONObject(body);
        JSONObject fodid = answer.optJSONObject("fodid");
        String value = fodid == null
            ? null
            : fodid.optString("idprobglobal", null);
        if (heldForTheBrowserTests(
                answer, value == null || value.isEmpty())) {
            return null;
        }
        if (value == null) {
            fail(LiveCloudKeys.notEntitled(
                "a request for FODiD.IdProbGlobal with "
                + "id.usage=non-marketing",
                LiveCloudKeys.nullReason(fodid), LiveCloudKeys.FODID));
        }
        return FodId.fromBase64(value);
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            stream.close();
        }
    }

    /**
     * The versioned Model Terms for Marketing document a marketing 51Did is
     * created under.
     * <p>
     * Written out here rather than read from the package, because a test
     * that asked the package what it expects would agree with itself
     * whatever the package said. The literal is what a receiver has to be
     * able to fetch.
     */
    private static final String MODEL_TERMS_FOR_MARKETING_2 =
        "https://m4ow.uk/mtm/2.txt";

    /**
     * Every identifier an answer from the {@code json} endpoint carried,
     * and the reason the service gave when it carried none.
     */
    private static final class Answer {
        final List<FodId> identifiers;
        final String reason;
        /**
         * Whether the call requested HumanConfidence, so the answer held
         * the 51Did back, which was asserted. The test then ends, as it
         * checks that first call only.
         */
        final boolean held;

        Answer(List<FodId> identifiers, String reason) {
            this(identifiers, reason, false);
        }

        Answer(List<FodId> identifiers, String reason, boolean held) {
            this.identifiers = Collections.unmodifiableList(identifiers);
            this.reason = reason;
            this.held = held;
        }
    }

    /**
     * Asks the {@code json} endpoint for a 51Did with the given query
     * parameter and returns every identifier it answered with. No
     * identifier means the resource key is not entitled to that usage,
     * which the caller fails on with the service's reason, naming the
     * product the key is missing.
     */
    private Answer identifiersFor(String name, String value)
            throws Exception {
        String url = client.getEndpoint() + "json?resource="
            + DidClient.encode(resourceKey)
            + "&" + name + "=" + DidClient.encode(value)
            + "&values=FODiD.IdProbGlobal&values=FODiD.IdProbLic";
        HttpURLConnection connection = (HttpURLConnection)
            URI.create(url).toURL().openConnection();
        connection.setRequestProperty("User-Agent", "pipeline.did live test");
        return readIdentifiers(connection);
    }

    /**
     * As above, asked by a licensed caller that states the address the
     * identifier is created for, so a test can create for one address and
     * present the identifier from another. Both keys travel in the form
     * body, because a query string is written to access logs.
     */
    private Answer identifiersCreatedFor(
            String name, String value, String clientIp) throws Exception {
        String form = "resource=" + DidClient.encode(resourceKey)
            + "&license=" + DidClient.encode(licenseKey)
            + "&" + name + "=" + DidClient.encode(value)
            + "&client-ip=" + DidClient.encode(clientIp)
            + "&values=FODiD.IdProbGlobal&values=FODiD.IdProbLic";
        HttpURLConnection connection = (HttpURLConnection)
            URI.create(client.getEndpoint() + "json").toURL()
                .openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("User-Agent", "pipeline.did live test");
        connection.setRequestProperty("Content-Type",
            "application/x-www-form-urlencoded; charset=utf-8");
        connection.setDoOutput(true);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(form.getBytes(StandardCharsets.UTF_8));
        }
        return readIdentifiers(connection);
    }

    /**
     * Every identifier in the answer to a request sent to the {@code json}
     * endpoint, with the service's reason when there is none.
     */
    private static Answer readIdentifiers(HttpURLConnection connection)
            throws Exception {
        int status = connection.getResponseCode();
        String body = readAll(status >= 400
            ? connection.getErrorStream()
            : connection.getInputStream());
        assertEquals("Creating a 51Did: " + body, 200, status);

        List<FodId> identifiers = new ArrayList<>();
        JSONObject answer = new JSONObject(body);
        JSONObject fodid = answer.optJSONObject("fodid");
        if (fodid != null) {
            for (String field : new String[] { "idprobglobal", "idproblic" }) {
                String found = fodid.optString(field, null);
                if (found != null && !found.isEmpty()) {
                    identifiers.add(FodId.fromBase64(found));
                }
            }
        }
        if (heldForTheBrowserTests(answer, identifiers.isEmpty())) {
            return new Answer(identifiers, null, true);
        }
        if (fodid == null) {
            return new Answer(identifiers, null);
        }
        return new Answer(identifiers, LiveCloudKeys.nullReason(fodid));
    }

    /**
     * Where a server's first call requested HumanConfidence, being where
     * the answer holds the browser tests the cloud hands out with it, that
     * call returns no 51Did, and this asserts so. The test checks that
     * first call only. Where the call did not request HumanConfidence, the
     * 51Did comes on the first call, as before, and this does nothing.
     *
     * @param answer the answer to the first call
     * @param none   whether the answer holds no 51Did
     * @return true where the call requested HumanConfidence, so the test
     *         ends with this first call
     */
    private static boolean heldForTheBrowserTests(
            JSONObject answer, boolean none) {
        JSONObject browser = answer.optJSONObject("browserderived");
        String tests = browser == null
            ? null
            : browser.optString("browsertestsjavascript", null);
        if (tests == null || tests.isEmpty()) {
            return false;
        }
        assertTrue("A server's first call that requested HumanConfidence "
            + "returned a 51Did.", none);
        return true;
    }

    /**
     * Asserts the terms and every field the flags byte carries, read
     * through the accessors rather than by masking. The usage values are
     * cumulative, being 001, 011 and 111, so a caller masking the byte for
     * the non-marketing bit reads every marketing identifier as
     * non-marketing.
     */
    private void assertAligned(
            String label,
            FodId fodId,
            Usage usage,
            String terms,
            boolean indirect) {
        assertEquals(label + ": usage", usage, fodId.getUsage());
        assertEquals(
            label + ": whether the usage is indirect",
            indirect, fodId.isUsageIndirect());
        assertEquals(label + ": terms", terms, fodId.getTerms());
        assertEquals(
            label + ": an idprob* value must be a probabilistic identifier",
            IdType.PROBABILISTIC, fodId.getType());
    }

    /**
     * Every {@code id.usage} the service offers, read back through the
     * package.
     * <p>
     * A non-marketing identifier may not reach a demand source at all, so
     * there is nothing for a receiver to agree to and it states no terms.
     * The two marketing usages both carry the Model Terms for Marketing,
     * and those are the rows that show the service wrote the byte, because
     * an identifier from a service predating the Terms release ends at the
     * match key and reads as no terms.
     */
    @Test
    public void everyUsageReadsBackTheTermsAndFlagsTheServiceWrote()
            throws Exception {
        String[][] cases = {
            { "non-marketing", "NON_MARKETING", null,
                LiveCloudKeys.FODID },
            { "standard", "STANDARD", MODEL_TERMS_FOR_MARKETING_2,
                LiveCloudKeys.MARKETING },
            { "personalized", "PERSONALIZED", MODEL_TERMS_FOR_MARKETING_2,
                LiveCloudKeys.MARKETING },
        };

        int checked = 0;
        for (String[] one : cases) {
            String name = one[0];
            Usage usage = Usage.valueOf(one[1]);
            String terms = one[2];

            Answer answer = identifiersFor("id.usage", name);
            if (answer.held) {
                return;
            }
            List<FodId> identifiers = answer.identifiers;
            if (identifiers.isEmpty()) {
                fail(LiveCloudKeys.notEntitled(
                    "id.usage=" + name, answer.reason, one[3]));
            }
            for (int i = 0; i < identifiers.size(); i++) {
                assertAligned(name + "[" + i + "]", identifiers.get(i),
                    usage, terms, false);
            }
            if (terms != null) {
                checked += identifiers.size();
            }
        }

        // A run that read no marketing identifier read no terms address
        // either, so it proved nothing and must not report success.
        assertTrue(
            "The live cloud service returned no marketing 51Did, so no "
            + "terms address was read. The resource key has to carry the "
            + LiveCloudKeys.MARKETING + " product.",
            checked > 0);
    }

    /**
     * A consent management platform sends an IAB TCF consent string and no
     * usage of its own. The service decodes the string, decides the usage
     * from the purposes it grants, and records in the identifier that the
     * usage is indirect, which is bit 3 of the flags byte. A consent string
     * is the only indirect signal today.
     * <p>
     * This is the half a caller cannot state for itself. An identifier
     * whose usage was stated in the request and one whose usage was decoded
     * from a consent string are both legitimate, and they are different
     * assertions about how the permission was obtained, so a receiver has
     * to be able to tell them apart.
     * <p>
     * The strings are the ones the cloud service's own consent element tests use,
     * repeated here rather than shared, for the same reason as the address
     * above. The first grants all twelve purposes and the second the
     * Appendix 1 standard set of 1, 2, 7, 8 and 11.
     */
    @Test
    public void consentStringSetsTheUsageIsIndirectBit() throws Exception {
        String[][] cases = {
            { "AAAAAAAAAAAAAAAAAAAAAAAAAP_w", "PERSONALIZED" },
            { "AAAAAAAAAAAAAAAAAAAAAAAAAMMg", "STANDARD" },
        };

        int proven = 0;
        for (String[] one : cases) {
            Usage usage = Usage.valueOf(one[1]);

            // No id.usage is sent. A stated usage wins over a consent
            // string, so sending one would leave the bit clear and this
            // would prove the opposite of what it says.
            Answer answer = identifiersFor("tcstring", one[0]);
            if (answer.held) {
                return;
            }
            List<FodId> identifiers = answer.identifiers;
            if (identifiers.isEmpty()) {
                fail(LiveCloudKeys.notEntitled(
                    "a consent string granting " + usage, answer.reason,
                    LiveCloudKeys.MARKETING));
            }
            for (int i = 0; i < identifiers.size(); i++) {
                // A consent string granting a marketing usage produces a
                // marketing identifier, so the terms travel with it too.
                assertAligned("consent/" + usage + "[" + i + "]",
                    identifiers.get(i), usage,
                    MODEL_TERMS_FOR_MARKETING_2, true);
            }
            proven += identifiers.size();
        }

        // Same reasoning as the usage test above.
        assertTrue(
            "The live cloud service returned no identifier for either "
            + "consent string, so the usage-from-consent bit was never "
            + "read and this run proved nothing.",
            proven > 0);
    }
}
