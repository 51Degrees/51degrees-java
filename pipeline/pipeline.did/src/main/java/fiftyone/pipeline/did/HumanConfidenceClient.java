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

package fiftyone.pipeline.did;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * The Human Confidence class library. It redeems a sealed Human Confidence
 * result outside a Pipeline, as {@link DidClient} redeems a sealed creator
 * context result, and gives HumanConfidence, HumanConfidenceSource and the
 * {@link Outcome} of the redemption.
 * <p>
 * The page hands the sealed result it was given to its server, with the
 * transaction the server gave the page. The server then calls
 * {@link #redeem(String, String)}, which makes one POST request to
 * {@code hc/redeem} under the API base, with the sealed result, the
 * transaction and the License Key in the form body and nothing in the URL.
 * In a Pipeline, the Cloud Request Engine redeems a sealed result, so a
 * server whose Pipeline has one does not need this class.
 * <p>
 * The request goes through the same {@link HttpTransport} as
 * {@link DidClient}'s, and fails in the same ways. The License Key, the
 * sealed result, and the transaction are each replaced in full by
 * {@code [hidden]} in every error message. One instance is safe to share
 * across threads.
 * <p>
 * See the Human Confidence specification, "The Human Confidence class
 * library".
 */
public final class HumanConfidenceClient {

    private final String licenseKey;
    private final String endpoint;
    private final HttpTransport transport;

    /**
     * A client for the public cloud, or the host named by
     * {@value DidClient#CLOUD_ENDPOINT_VARIABLE}.
     *
     * @param licenseKey a License Key valid for Human Confidence, server
     *                   side only
     */
    public HumanConfidenceClient(String licenseKey) {
        this(builder(licenseKey));
    }

    /**
     * A client for the given host.
     *
     * @param licenseKey a License Key valid for Human Confidence
     * @param endpoint   the API base including {@code /api/v4/}, or null to
     *                   read {@value DidClient#CLOUD_ENDPOINT_VARIABLE} and
     *                   fall back to {@link DidClient#DEFAULT_ENDPOINT}. A
     *                   trailing slash is added where missing.
     */
    public HumanConfidenceClient(String licenseKey, String endpoint) {
        this(builder(licenseKey).endpoint(endpoint));
    }

    private HumanConfidenceClient(Builder builder) {
        this.licenseKey = builder.licenseKey;
        this.endpoint = DidClient.resolveEndpoint(builder.endpoint);
        this.transport = DidClient.transportOrDefault(
            builder.transport, builder.executor);
    }

    /**
     * Starts a builder for the cases the constructors do not cover, being
     * an HTTP transport of the caller's own or the executor the default
     * transport runs on.
     *
     * @param licenseKey a License Key valid for Human Confidence
     * @return the builder
     */
    public static Builder builder(String licenseKey) {
        return new Builder(licenseKey);
    }

    /** Builds a {@link HumanConfidenceClient}. */
    public static final class Builder {

        private final String licenseKey;
        private String endpoint;
        private HttpTransport transport;
        private Executor executor;

        private Builder(String licenseKey) {
            String key = DidClient.blankToNull(licenseKey);
            if (key == null) {
                throw new IllegalArgumentException(
                    "A License Key is required.");
            }
            this.licenseKey = key;
        }

        /**
         * Set the API base including {@code /api/v4/}, or null to read
         * {@value DidClient#CLOUD_ENDPOINT_VARIABLE} and fall back to
         * {@link DidClient#DEFAULT_ENDPOINT}.
         * @param endpoint the API base, or null
         * @return this builder
         */
        public Builder endpoint(String endpoint) {
            this.endpoint = endpoint;
            return this;
        }

        /**
         * Set the HTTP transport to send through, or null for the default
         * {@link java.net.HttpURLConnection} one.
         * @param transport the HTTP transport to send through, or null
         * @return this builder
         */
        public Builder transport(HttpTransport transport) {
            this.transport = transport;
            return this;
        }

        /**
         * The executor the default transport runs its blocking exchanges
         * on. It does nothing when a transport of your own is given.
         * @param executor the executor, or null for a small shared pool of
         *                 daemon threads
         * @return this builder
         */
        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        /**
         * Returns the client.
         * @return the client
         */
        public HumanConfidenceClient build() {
            return new HumanConfidenceClient(this);
        }
    }

    /**
     * Returns the API base the request is made under, ending in a slash.
     * @return the API base the request is made under, ending in a slash
     */
    public String getEndpoint() {
        return endpoint;
    }

    /**
     * Redeems a sealed Human Confidence result with one POST request to
     * {@code hc/redeem}, which is never repeated, because a sealed result
     * redeems once.
     * <p>
     * A 200 or 503 answer completes the future with the typed result. A 503
     * is always {@link Outcome#UNCONFIRMED}, whatever its body says, and
     * the caller may retry with a new sealed result. A 200 whose body is
     * not a JSON object, or holds no {@code status}, is
     * {@link Outcome#UNREADABLE}. Wherever the outcome is not
     * {@link Outcome#SUCCESS}, HumanConfidence is
     * {@link HumanConfidence#MEDIUM} and HumanConfidenceSource has no value.
     * <p>
     * The future fails with {@link IllegalArgumentException} where the cloud
     * refuses an input with its {@code errors}, with
     * {@link DidHttpException} where it answers with any other status, and
     * with {@link java.io.IOException} where it cannot be reached.
     *
     * @param sealedResult the sealed result exactly as the page received it
     * @param transaction  the transaction the page was given, or null where
     *                     it was given none
     * @return the typed result, for a 200 or a 503 answer
     */
    public CompletableFuture<HumanConfidenceRedeemResult> redeem(
            String sealedResult, String transaction) {
        try {
            String form = "sealedResult="
                + DidClient.encode(DidClient.nullToEmpty(sealedResult))
                + "&transaction="
                + DidClient.encode(DidClient.nullToEmpty(transaction))
                + "&license=" + DidClient.encode(licenseKey);
            final HiddenText hidden =
                new HiddenText(licenseKey, sealedResult, transaction);
            return DidClient.send(transport, "POST", endpoint + "hc/redeem",
                    form.getBytes(StandardCharsets.UTF_8), hidden)
                .thenApply(response -> DidClient.readRedeemAnswer(
                    response,
                    hidden,
                    null,
                    new DidClient.RedeemReader<HumanConfidenceRedeemResult>() {
                        @Override
                        public HumanConfidenceRedeemResult read(
                                int statusCode, JSONObject json, String raw) {
                            return HumanConfidenceRedeemResult.fromResponse(
                                statusCode, json);
                        }
                    }));
        } catch (RuntimeException refused) {
            return DidClient.failed(refused);
        }
    }

    @Override
    public String toString() {
        // The License Key is never shown.
        return "HumanConfidenceClient " + endpoint;
    }
}
