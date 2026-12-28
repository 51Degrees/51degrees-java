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

import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests for {@link HumanConfidenceClient}, the Human Confidence class
 * library, with the network stood in for by a recording transport. These
 * are the class library's tests the Human Confidence specification lists
 * under "Required tests".
 */
public class HumanConfidenceClientTests {

    private static final String ENDPOINT = "https://example.test/api/v4/";
    private static final String LICENSE = "TESTKEYNOTREALABCDEFGHIJ1234";
    private static final String SEALED = "SEALED+RESULT/VALUE=";
    private static final String TRANSACTION = "TRANSACTION-VALUE-0001";

    private DidClientTests.FakeTransport transport;
    private HumanConfidenceClient client;

    @Before
    public void setUp() {
        transport = new DidClientTests.FakeTransport();
        client = HumanConfidenceClient.builder(LICENSE)
            .endpoint(ENDPOINT)
            .transport(transport)
            .build();
    }

    /**
     * One POST to hc/redeem, with the sealed result, the transaction and
     * the License Key in the form body exactly as given, and nothing in
     * the URL.
     */
    @Test
    public void redeem_OnePostWithEveryInputInTheBody() throws Exception {
        transport.queue(200, "{\"status\":\"success\","
            + "\"humanConfidence\":\"High\","
            + "\"humanConfidenceSource\":\"Active\"}");

        client.redeem(SEALED, TRANSACTION).join();

        assertEquals(1, transport.requests.size());
        HttpTransport.Request request = transport.last();
        assertEquals("POST", request.getMethod());
        assertEquals(ENDPOINT + "hc/redeem", request.getUrl());
        Map<String, String> form = form(request);
        assertEquals(3, form.size());
        assertEquals(SEALED, form.get("sealedResult"));
        assertEquals(TRANSACTION, form.get("transaction"));
        assertEquals(LICENSE, form.get("license"));
    }

    /** A page given no transaction sends an empty one. */
    @Test
    public void redeem_NoTransactionIsSentEmpty() throws Exception {
        transport.queue(200, "{\"status\":\"expired\","
            + "\"humanConfidence\":\"Medium\"}");

        client.redeem(SEALED, null).join();

        assertEquals("", form(transport.last()).get("transaction"));
    }

    /**
     * A sealed result that redeems gives the Value and the source the
     * answer holds, Passive and Active each.
     */
    @Test
    public void redeem_SuccessGivesTheValueAndPassive() {
        transport.queue(200, "{\"status\":\"success\","
            + "\"humanConfidence\":\"Low\","
            + "\"humanConfidenceSource\":\"Passive\","
            + "\"verifiedAt\":\"2026-11-29T20:00:00Z\","
            + "\"secondsSinceVerified\":3}");

        HumanConfidenceRedeemResult result =
            client.redeem(SEALED, TRANSACTION).join();

        assertEquals(Outcome.SUCCESS, result.getOutcome());
        assertEquals(HumanConfidence.LOW, result.getHumanConfidence());
        assertEquals("Passive", result.getHumanConfidenceSource());
        assertEquals(Integer.valueOf(3), result.getSecondsSinceVerified());
        assertNotNull(result.getVerifiedAt());
    }

    @Test
    public void redeem_SuccessGivesTheValueAndActive() {
        transport.queue(200, "{\"status\":\"success\","
            + "\"humanConfidence\":\"High\","
            + "\"humanConfidenceSource\":\"Active\"}");

        HumanConfidenceRedeemResult result =
            client.redeem(SEALED, TRANSACTION).join();

        assertEquals(Outcome.SUCCESS, result.getOutcome());
        assertEquals(HumanConfidence.HIGH, result.getHumanConfidence());
        assertEquals("Active", result.getHumanConfidenceSource());
    }

    /**
     * Each outcome other than success gives Medium and no source, whatever
     * the answer holds besides.
     */
    @Test
    public void redeem_EachOtherOutcomeGivesMediumAndNoSource() {
        for (Outcome outcome : new Outcome[] {
                Outcome.EXPIRED, Outcome.REPLAYED, Outcome.UNREADABLE }) {
            transport.queue(200, "{\"status\":\"" + outcome.getValue()
                + "\",\"humanConfidence\":\"High\","
                + "\"humanConfidenceSource\":\"Active\"}");

            HumanConfidenceRedeemResult result =
                client.redeem(SEALED, TRANSACTION).join();

            assertEquals(outcome, result.getOutcome());
            assertEquals(outcome.getValue(), result.getStatusValue());
            assertEquals(HumanConfidence.MEDIUM, result.getHumanConfidence());
            assertNull(result.getHumanConfidenceSource());
        }
    }

    /** A 503 is Unconfirmed, whatever its body says. */
    @Test
    public void redeem_503IsUnconfirmedWhateverTheBodySays() {
        for (String body : new String[] {
                "", "{\"status\":\"success\",\"humanConfidence\":\"High\","
                    + "\"humanConfidenceSource\":\"Active\"}" }) {
            transport.queue(503, body);

            HumanConfidenceRedeemResult result =
                client.redeem(SEALED, TRANSACTION).join();

            assertEquals(Outcome.UNCONFIRMED, result.getOutcome());
            assertEquals(503, result.getStatusCode());
            assertEquals(HumanConfidence.MEDIUM, result.getHumanConfidence());
            assertNull(result.getHumanConfidenceSource());
        }
    }

    /**
     * A 200 whose body is not a JSON object, holds no status, or holds a
     * status or a success this client does not know, is Unreadable.
     */
    @Test
    public void redeem_UnknownAnswersAreUnreadable() {
        for (String body : new String[] {
                "not json",
                "[]",
                "{\"humanConfidence\":\"High\"}",
                "{\"status\":\"granted\",\"humanConfidence\":\"High\"}",
                "{\"status\":\"success\",\"humanConfidence\":\"High\"}",
                "{\"status\":\"success\",\"humanConfidence\":\"Unknown\","
                    + "\"humanConfidenceSource\":\"Active\"}",
                "{\"status\":\"success\",\"humanConfidence\":\"high\","
                    + "\"humanConfidenceSource\":\"Active\"}",
                "{\"status\":\"success\",\"humanConfidence\":\"High\","
                    + "\"humanConfidenceSource\":\"active\"}" }) {
            transport.queue(200, body);

            HumanConfidenceRedeemResult result =
                client.redeem(SEALED, TRANSACTION).join();

            assertEquals(body, Outcome.UNREADABLE, result.getOutcome());
            assertEquals(body, HumanConfidence.MEDIUM,
                result.getHumanConfidence());
            assertNull(body, result.getHumanConfidenceSource());
        }
        assertEquals(8, transport.requests.size());
    }

    /** Any other status code raises an error and reports no outcome. */
    @Test
    public void redeem_OtherStatusFailsWithStatusAndBody() {
        for (int status : new int[] { 404, 500 }) {
            transport.queue(status, "boom");

            DidHttpException error = failure(DidHttpException.class,
                client.redeem(SEALED, TRANSACTION));

            assertEquals(status, error.getStatusCode());
            assertEquals("boom", error.getBody());
        }
    }

    /** A request that does not complete raises an error. */
    @Test
    public void redeem_TransportFailureFailsWithIoException() {
        failure(IOException.class, client.redeem(SEALED, TRANSACTION));
        assertEquals(1, transport.requests.size());
    }

    /**
     * No error message holds any part of the License Key, the sealed
     * result or the transaction, here where the cloud quotes all three.
     */
    @Test
    public void redeem_ErrorsHoldNoPartOfTheKeySealedResultOrTransaction() {
        String quoted = "Refused " + LICENSE + " " + SEALED + " "
            + TRANSACTION;
        transport.queue(400, "{\"errors\":[\"" + quoted + "\"]}");
        transport.queue(500, quoted);

        String[] messages = {
            failure(IllegalArgumentException.class,
                client.redeem(SEALED, TRANSACTION)).getMessage(),
            failure(DidHttpException.class,
                client.redeem(SEALED, TRANSACTION)).getMessage() };

        for (String message : messages) {
            for (String secret : new String[] {
                    LICENSE, SEALED, TRANSACTION }) {
                for (int i = 0; i + 4 <= secret.length(); i++) {
                    assertFalse(message,
                        message.contains(secret.substring(i, i + 4)));
                }
            }
            assertTrue(message, message.contains("[hidden]"));
        }
    }

    /**
     * Each error leaves out each key of a setting that holds several, in
     * any letter case, as written or escaped.
     */
    @Test
    public void redeem_ErrorsHideEachKeyInAnyLetterCase() {
        HumanConfidenceClient twoKeys = HumanConfidenceClient
            .builder("SECRET+KEY123,OTHER KEY456")
            .endpoint(ENDPOINT)
            .transport(transport)
            .build();
        for (String sent : new String[] {
                "SECRET+KEY123",
                "secret+key123",
                "SECRET\\u002BKEY123",
                "secret%2bkey123",
                "other key456",
                "OTHER%20KEY456" }) {
            for (int status : new int[] { 302, 400, 500 }) {
                transport.queue(status,
                    "{\"errors\":[\"Refused " + sent + ".\"]}");

                Throwable error = failure(Throwable.class,
                    twoKeys.redeem(SEALED, TRANSACTION));

                String text = error.toString();
                if (error instanceof DidHttpException) {
                    text += " " + ((DidHttpException) error).getBody();
                }
                assertTrue(text, text.contains("Refused [hidden]."));
                text = text.toLowerCase(Locale.ROOT);
                assertFalse(text, text.contains("key123"));
                assertFalse(text, text.contains("key456"));
            }
        }
    }

    private static HumanConfidenceClient clientWith(HttpTransport sender) {
        return HumanConfidenceClient.builder(DidClientTests.ESCAPED_KEY)
            .endpoint(ENDPOINT)
            .transport(sender)
            .build();
    }

    /**
     * The key is hidden in errors and results, whichever characters are
     * escaped.
     */
    @Test
    public void redeem_HidesTheKeyHoweverItIsEscaped() {
        HumanConfidenceClient escaped = clientWith(transport);
        for (String sent : DidClientTests.ESCAPED) {
            for (String body : new String[] {
                    "{\"errors\":[\"Refused " + sent + ".\"]}",
                    "{\"" + sent + "\":1}" }) {
                for (int status : new int[] { 302, 400, 404, 500 }) {
                    transport.queue(status, body);
                    DidClientTests.assertHidden(failure(Throwable.class,
                        escaped.redeem(SEALED, TRANSACTION)), "12");
                }
            }
            transport.queue(200, "{\"status\":\"" + sent + "\"}");
            HumanConfidenceRedeemResult result =
                escaped.redeem(SEALED, TRANSACTION).join();
            assertEquals("[hidden]", result.getStatusValue());
            assertFalse(result.toString().contains("12"));
        }
        assertFalse(escaped.toString().contains("12"));
    }

    /**
     * The key alone is replaced where the sealed result overlaps it, so the
     * text is the same for every such value.
     */
    @Test
    public void redeem_ValuesOverlapTheKey_TextIsTheSame() {
        String before = "Sorry, but this call was refused. The key is ";
        String after = " for this account of yours, sorry";
        for (String value
                : DidClientTests.overlappingValues(before, LICENSE, after)) {
            transport.queue(400,
                "{\"errors\":[\"" + before + LICENSE + after + "\"]}");

            String text = failure(IllegalArgumentException.class,
                client.redeem(value, TRANSACTION)).getMessage();

            DidClientTests.assertNoPartOf(LICENSE, text);
            assertEquals(value, before + "[hidden]" + after, text);
        }
    }

    /** What replaced the key isn't searched for the sealed result. */
    @Test
    public void redeem_WhatReplacedTheKeyIsNotSearchedAgain() {
        for (String sealed : new String[] { "hidden", "idde" }) {
            transport.queue(400,
                "{\"errors\":[\"Refused " + LICENSE + ".\"]}");
            assertEquals("Refused [hidden].",
                failure(IllegalArgumentException.class,
                    client.redeem(sealed, TRANSACTION)).getMessage());
            transport.queue(500, "Refused " + LICENSE + ".");
            assertEquals("Refused [hidden].",
                failure(DidHttpException.class,
                    client.redeem(sealed, TRANSACTION)).getBody());
        }
    }

    /** A key of digits is hidden where it comes as a number. */
    @Test
    public void redeem_HidesAKeyOfDigits() {
        for (String key : new String[] { "1234567890", "12345678e9" }) {
            HumanConfidenceClient digits = HumanConfidenceClient.builder(key)
                .endpoint(ENDPOINT)
                .transport(transport)
                .build();
            transport.queue(200, "{\"status\":" + key + "}");
            assertEquals("[hidden]",
                digits.redeem(SEALED, TRANSACTION).join().getStatusValue());
            transport.queue(400, "{\"errors\":[" + key + "]}");
            assertEquals("[hidden]", failure(IllegalArgumentException.class,
                digits.redeem(SEALED, TRANSACTION)).getMessage());
        }
    }

    /** An error of the caller's own transport is the same object. */
    @Test
    public void redeem_TransportErrorIsTheSameObject() {
        for (Throwable error : DidClientTests.transportErrors(
                DidClientTests.ESCAPED_KEY + " " + SEALED + " " +
                    TRANSACTION)) {
            String before = DidClientTests.printed(error);
            DidClientTests.HeldTransport held =
                new DidClientTests.HeldTransport();
            CompletableFuture<?> answer =
                clientWith(held).redeem(SEALED, TRANSACTION);
            held.fail(error);
            assertSame(error, failure(Throwable.class, answer));
            DidClientTests.assertHolderHides(
                answer, error,
                DidClientTests.ESCAPED_KEY, SEALED, TRANSACTION);
            if (error instanceof RuntimeException) {
                CompletableFuture<?> thrown =
                    clientWith(DidClientTests.throwing(
                        (RuntimeException) error))
                        .redeem(SEALED, TRANSACTION);
                assertSame(error, failure(Throwable.class, thrown));
                DidClientTests.assertHolderHides(
                    thrown, error,
                    DidClientTests.ESCAPED_KEY, SEALED, TRANSACTION);
            }
            assertEquals(before, DidClientTests.printed(error));
        }
    }

    /** A client needs a License Key. */
    @Test
    public void builder_RefusesNoLicenseKey() {
        assertThrows(IllegalArgumentException.class,
            () -> HumanConfidenceClient.builder(" "));
        assertThrows(IllegalArgumentException.class,
            () -> new HumanConfidenceClient(null));
    }

    private static Map<String, String> form(HttpTransport.Request request)
            throws Exception {
        Map<String, String> fields = new TreeMap<String, String>();
        String body = new String(request.getBody(), StandardCharsets.UTF_8);
        for (String pair : body.split("&")) {
            int at = pair.indexOf('=');
            fields.put(URLDecoder.decode(pair.substring(0, at), "UTF-8"),
                URLDecoder.decode(pair.substring(at + 1), "UTF-8"));
        }
        return fields;
    }

    private static <T extends Throwable> T failure(
            Class<T> type, CompletableFuture<?> answer) {
        CompletionException reported =
            assertThrows(CompletionException.class, answer::join);
        Throwable cause = reported.getCause();
        assertNotNull("No cause on " + reported, cause);
        assertTrue(cause.toString(), type.isInstance(cause));
        return type.cast(cause);
    }
}
