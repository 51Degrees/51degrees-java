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

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * What {@link HumanConfidenceClient#redeem(String, String)} gives: the
 * {@link Outcome} of the redemption, HumanConfidence and
 * HumanConfidenceSource.
 * <p>
 * Where the outcome is {@link Outcome#SUCCESS}, HumanConfidence is
 * {@code High}, {@code Medium} or {@code Low}, and HumanConfidenceSource is
 * {@code Passive} or {@code Active}, each as the cloud gave it. Wherever the
 * outcome is anything else, HumanConfidence is {@link HumanConfidence#MEDIUM}
 * and HumanConfidenceSource has no value. A successful answer that does not
 * hold both, as the cloud writes them, is {@link Outcome#UNREADABLE}, so an
 * answer this client does not know is never read as a redemption.
 */
public final class HumanConfidenceRedeemResult {

    private static final List<HumanConfidence> VALUES = Arrays.asList(
        HumanConfidence.HIGH, HumanConfidence.MEDIUM, HumanConfidence.LOW);

    private static final List<String> SOURCES =
        Arrays.asList("Passive", "Active");

    private final Outcome outcome;
    private final String statusValue;
    private final HumanConfidence humanConfidence;
    private final String humanConfidenceSource;
    private final Instant verifiedAt;
    private final Integer secondsSinceVerified;
    private final int statusCode;

    private HumanConfidenceRedeemResult(
            Outcome outcome,
            String statusValue,
            HumanConfidence humanConfidence,
            String humanConfidenceSource,
            Instant verifiedAt,
            Integer secondsSinceVerified,
            int statusCode) {
        this.outcome = outcome;
        this.statusValue = statusValue;
        this.humanConfidence = humanConfidence;
        this.humanConfidenceSource = humanConfidenceSource;
        this.verifiedAt = verifiedAt;
        this.secondsSinceVerified = secondsSinceVerified;
        this.statusCode = statusCode;
    }

    /**
     * The typed result of a 200 or 503 answer from {@code hc/redeem}. A 503
     * is {@link Outcome#UNCONFIRMED}, whatever its body says. A 200 whose
     * body is not a JSON object, or holds no {@code status}, is
     * {@link Outcome#UNREADABLE}.
     *
     * @param statusCode the HTTP status, 200 or 503
     * @param json       the body as a JSON object, or null where it is not
     *                   one
     * @return the typed result
     */
    static HumanConfidenceRedeemResult fromResponse(
            int statusCode, JSONObject json) {
        if (statusCode == 503) {
            return notRedeemed(Outcome.UNCONFIRMED,
                Outcome.UNCONFIRMED.getValue(), null, null, statusCode);
        }
        if (json == null || json.has("status") == false) {
            return notRedeemed(Outcome.UNREADABLE, null, null, null,
                statusCode);
        }
        String statusValue = json.optString("status", null);
        Outcome outcome = Outcome.fromValue(statusValue);
        Instant verifiedAt = null;
        String verifiedAtValue = json.optString("verifiedAt", null);
        if (verifiedAtValue != null) {
            try {
                verifiedAt = Instant.parse(verifiedAtValue);
            } catch (DateTimeParseException unreadable) {
                verifiedAt = null;
            }
        }
        Integer secondsSinceVerified = null;
        if (json.has("secondsSinceVerified")
                && json.isNull("secondsSinceVerified") == false) {
            secondsSinceVerified = json.optInt("secondsSinceVerified");
        }
        if (outcome != Outcome.SUCCESS) {
            return notRedeemed(outcome, statusValue, verifiedAt,
                secondsSinceVerified, statusCode);
        }
        Object value = json.opt("humanConfidence");
        Object source = json.opt("humanConfidenceSource");
        HumanConfidence confidence = value instanceof String
            ? HumanConfidence.fromValue((String) value)
            : null;
        if (VALUES.contains(confidence) == false
                || confidence.getValue().equals(value) == false
                || SOURCES.contains(source) == false) {
            return notRedeemed(Outcome.UNREADABLE, statusValue, verifiedAt,
                secondsSinceVerified, statusCode);
        }
        return new HumanConfidenceRedeemResult(
            outcome,
            statusValue,
            confidence,
            (String) source,
            verifiedAt,
            secondsSinceVerified,
            statusCode);
    }

    private static HumanConfidenceRedeemResult notRedeemed(
            Outcome outcome,
            String statusValue,
            Instant verifiedAt,
            Integer secondsSinceVerified,
            int statusCode) {
        return new HumanConfidenceRedeemResult(
            outcome,
            statusValue,
            HumanConfidence.MEDIUM,
            null,
            verifiedAt,
            secondsSinceVerified,
            statusCode);
    }

    /**
     * What happened at redemption, read from {@code status}, with the same
     * values as a 51Did redemption gives.
     * @return the outcome, never null
     */
    public Outcome getOutcome() {
        return outcome;
    }

    /**
     * @return the {@code status} word exactly as the cloud sent it, or null
     *         where it sent none
     */
    public String getStatusValue() {
        return statusValue;
    }

    /**
     * HumanConfidence, being {@link HumanConfidence#HIGH},
     * {@link HumanConfidence#MEDIUM} or {@link HumanConfidence#LOW}. It is
     * {@link HumanConfidence#MEDIUM} wherever the outcome is not
     * {@link Outcome#SUCCESS}.
     * @return the Value, never null
     */
    public HumanConfidence getHumanConfidence() {
        return humanConfidence;
    }

    /**
     * HumanConfidenceSource, being {@code Passive} or {@code Active} as the
     * sealed result carries it, where the outcome is
     * {@link Outcome#SUCCESS}.
     * @return the source, or null where the outcome is not success
     */
    public String getHumanConfidenceSource() {
        return humanConfidenceSource;
    }

    /**
     * When the Value was worked out, UTC to the second, where the cloud
     * sent it.
     * @return the time, or null
     */
    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    /**
     * How long before this redemption the Value was worked out, in whole
     * seconds by the cloud's clock, where the cloud sent it.
     * @return the age in seconds, or null
     */
    public Integer getSecondsSinceVerified() {
        return secondsSinceVerified;
    }

    /**
     * Returns the HTTP status the cloud answered with, 200 or 503.
     * @return the HTTP status the cloud answered with, 200 or 503
     */
    public int getStatusCode() {
        return statusCode;
    }

    @Override
    public String toString() {
        return "HumanConfidenceRedeemResult " + statusCode
            + " outcome=" + outcome
            + " humanConfidence=" + humanConfidence.getValue()
            + (humanConfidenceSource == null
                ? ""
                : " humanConfidenceSource=" + humanConfidenceSource);
    }
}
