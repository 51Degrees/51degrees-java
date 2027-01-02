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

package fiftyone.pipeline.agentsignature;

import static fiftyone.pipeline.core.Constants.EVIDENCE_HTTPHEADER_PREFIX;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SEPERATOR;
import static fiftyone.pipeline.core.Constants.EVIDENCE_SERVER_PREFIX;

/**
 * The names and values the Agent Signature Element uses. Every status and
 * reason code is a constant a caller can compare against.
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L746-L780">Specification</a>
 */
public final class Constants {

    private Constants() {
    }

    // Evidence names and keys.

    /** The name of the Signature header, with no prefix. */
    public static final String EVIDENCE_SIGNATURE_NAME = "signature";
    /** The name of the Signature-Input header, with no prefix. */
    public static final String EVIDENCE_SIGNATURE_INPUT_NAME =
        "signature-input";
    /** The name of the Signature-Agent header, with no prefix. */
    public static final String EVIDENCE_SIGNATURE_AGENT_NAME =
        "signature-agent";
    /** The name of the host, with no prefix. */
    public static final String EVIDENCE_HOST_NAME = "host";
    /** The name of the protocol, with no prefix. */
    public static final String EVIDENCE_PROTOCOL_NAME = "protocol";
    /** The name of the request method, with no prefix. */
    public static final String EVIDENCE_REQUEST_METHOD_NAME =
        "request-method";
    /** The name of the request path, with no prefix. */
    public static final String EVIDENCE_REQUEST_PATH_NAME = "request-path";
    /** The name of the request query string, with no prefix. */
    public static final String EVIDENCE_REQUEST_QUERY_NAME = "request-query";

    /** The Evidence key of the Signature header. */
    public static final String EVIDENCE_SIGNATURE_KEY =
        EVIDENCE_HTTPHEADER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_SIGNATURE_NAME;
    /** The Evidence key of the Signature-Input header. */
    public static final String EVIDENCE_SIGNATURE_INPUT_KEY =
        EVIDENCE_HTTPHEADER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_SIGNATURE_INPUT_NAME;
    /** The Evidence key of the Signature-Agent header. */
    public static final String EVIDENCE_SIGNATURE_AGENT_KEY =
        EVIDENCE_HTTPHEADER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_SIGNATURE_AGENT_NAME;
    /**
     * The Evidence key of the host. It is the one in a request target in
     * absolute form, or in the Host header. For an HTTP/2 request it is the
     * one the web server gives.
     */
    public static final String EVIDENCE_HOST_KEY =
        EVIDENCE_HTTPHEADER_PREFIX + EVIDENCE_SEPERATOR + EVIDENCE_HOST_NAME;
    /** The Evidence key of the request method. */
    public static final String EVIDENCE_REQUEST_METHOD_KEY =
        EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_REQUEST_METHOD_NAME;
    /** The Evidence key of the request path. */
    public static final String EVIDENCE_REQUEST_PATH_KEY =
        EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_REQUEST_PATH_NAME;
    /** The Evidence key of the request query string. */
    public static final String EVIDENCE_REQUEST_QUERY_KEY =
        EVIDENCE_SERVER_PREFIX + EVIDENCE_SEPERATOR +
        EVIDENCE_REQUEST_QUERY_NAME;

    // Element Data.

    /** The Element Data key. */
    public static final String DEFAULT_ELEMENT_DATA_KEY = "agent-signature";

    // Property names. They are written as the .NET package writes them, as
    // the other Java elements' names are, and are matched without regard to
    // case.

    /** The outcome, one of the five statuses. */
    public static final String PROPERTY_STATUS = "agentsignature";
    /** Why the outcome is what it is, one of the reason codes. */
    public static final String PROPERTY_REASON = "agentsignaturereason";
    /** The Signature-Agent member value as the agent sent it. */
    public static final String PROPERTY_AGENT = "agentsignatureagent";
    /** The keyid signature parameter. */
    public static final String PROPERTY_KEY_ID = "agentsignaturekeyid";
    /** The RFC 9421 name of the algorithm. */
    public static final String PROPERTY_ALGORITHM = "agentsignaturealgorithm";
    /** The time the created parameter names. */
    public static final String PROPERTY_CREATED = "agentsignaturecreated";
    /** The time the expires parameter names. */
    public static final String PROPERTY_EXPIRES = "agentsignatureexpires";
    /** The nonce parameter. */
    public static final String PROPERTY_NONCE = "agentsignaturenonce";
    /** What the agent says it uses fetched pages for. */
    public static final String PROPERTY_PURPOSE = "agentsignaturepurpose";
    /** The client_name field of the agent card. */
    public static final String PROPERTY_NAME = "agentsignaturename";
    /** The rfc9309-product-token field of the agent card. */
    public static final String PROPERTY_PRODUCT_TOKEN =
        "agentsignatureproducttoken";
    /** The client_id field of the agent card. */
    public static final String PROPERTY_CARD_URL = "agentsignaturecardurl";

    // Statuses.

    /** The request carried no signature headers. */
    public static final String STATUS_ABSENT = "Absent";
    /** The request carried a signature and something about it is wrong. */
    public static final String STATUS_INVALID = "Invalid";
    /** The request carried a signature that could not be checked. */
    public static final String STATUS_UNVERIFIED = "Unverified";
    /** The key directory was still being fetched when the wait ran out. */
    public static final String STATUS_TIMEOUT = "Timeout";
    /** The signature checked out against a key the agent publishes. */
    public static final String STATUS_VERIFIED = "Verified";

    // Reason codes.

    /** Neither Signature nor Signature-Input was present. */
    public static final String REASON_NO_SIGNATURE = "NoSignature";
    /**
     * A header was missing its partner or could not be read, or a
     * signature named one component identifier more than once.
     */
    public static final String REASON_MALFORMED = "Malformed";
    /** No signature carried the web-bot-auth tag. */
    public static final String REASON_TAG_MISMATCH = "TagMismatch";
    /** One of created, expires and keyid was missing. */
    public static final String REASON_MISSING_PARAMETER = "MissingParameter";
    /** The signature had expired, or was valid for too long. */
    public static final String REASON_EXPIRED = "Expired";
    /** The signature was created too far into the future. */
    public static final String REASON_NOT_YET_VALID = "NotYetValid";
    /** The signature named no agent. */
    public static final String REASON_NO_AGENT = "NoAgent";
    /** A covered component could not be rebuilt. */
    public static final String REASON_COMPONENT_UNAVAILABLE =
        "ComponentUnavailable";
    /**
     * The request had no signature headers, and its query string or form holds
     * a signature that another server passed on. It was not checked, because
     * forwarded Evidence is not trusted.
     */
    public static final String REASON_FORWARDED_NOT_TRUSTED =
        "ForwardedNotTrusted";
    /** The key directory was still being fetched. */
    public static final String REASON_DIRECTORY_PENDING = "DirectoryPending";
    /** The key directory could not be fetched or read. */
    public static final String REASON_DIRECTORY_UNAVAILABLE =
        "DirectoryUnavailable";
    /** The key directory holds no key with the key id. */
    public static final String REASON_UNKNOWN_KEY = "UnknownKey";
    /** The key was not valid when the signature was created. */
    public static final String REASON_KEY_EXPIRED = "KeyExpired";
    /** The algorithm is not one the element verifies. */
    public static final String REASON_UNSUPPORTED_ALGORITHM =
        "UnsupportedAlgorithm";
    /**
     * The signature base would have been longer than 64 KB, so the
     * signature was not checked.
     */
    public static final String REASON_BASE_TOO_LARGE = "BaseTooLarge";
    /** The signature did not check out against the key. */
    public static final String REASON_SIGNATURE_MISMATCH = "SignatureMismatch";
    /** The signature covered neither @authority nor @target-uri. */
    public static final String REASON_UNBOUND_SIGNATURE = "UnboundSignature";
    /** The key set was carried inline and that is not accepted. */
    public static final String REASON_INLINE_DIRECTORY = "InlineDirectory";
    /** The signature checked out. */
    public static final String REASON_VERIFIED = "Verified";

    // Protocol values.

    /** The tag a Web Bot Auth signature carries. */
    public static final String TAG_WEB_BOT_AUTH = "web-bot-auth";
    /** The tag a signed key directory response carries. */
    public static final String TAG_DIRECTORY =
        "http-message-signatures-directory";
    /** The well known path of a key directory. */
    public static final String DIRECTORY_PATH =
        "/.well-known/http-message-signatures-directory";
    /** The media type of a key directory. */
    public static final String DIRECTORY_MEDIA_TYPE =
        "application/http-message-signatures-directory+json";
    /** The media type accepted for keys named by jwks_uri. */
    public static final String JSON_MEDIA_TYPE = "application/json";
    /** A Signature-Agent member naming an origin. */
    public static final String AGENT_TYPE_DIRECTORY = "directory";
    /** A Signature-Agent member naming the keys directly. */
    public static final String AGENT_TYPE_JWKS_URI = "jwks_uri";
    /** A Signature-Agent member naming an agent card. */
    public static final String AGENT_TYPE_CIMD = "cimd";

    // Algorithm names.

    /** EdDSA over Curve25519. */
    public static final String ALGORITHM_ED25519 = "ed25519";
    /** RSA-PSS with SHA-512. */
    public static final String ALGORITHM_RSA_PSS_SHA512 = "rsa-pss-sha512";
    /** ECDSA on P-256 with SHA-256. */
    public static final String ALGORITHM_ECDSA_P256_SHA256 =
        "ecdsa-p256-sha256";
    /** HMAC with SHA-256, which is never verified. */
    public static final String ALGORITHM_HMAC_SHA256 = "hmac-sha256";

    // Builder defaults.

    /** The number of key directories held. */
    public static final int DEFAULT_CACHE_SIZE = 1000;
    /** The most memory the key directories held may take, in bytes. */
    public static final int DEFAULT_MAX_CACHE_BYTES = 32 * 1024 * 1024;
    /** How long a fetched key directory is used for, in milliseconds. */
    public static final long DEFAULT_CACHE_LIFETIME_MILLIS = 24L * 60 * 60 * 1000;
    /** How long a failed fetch is remembered, in milliseconds. */
    public static final long DEFAULT_NEGATIVE_CACHE_LIFETIME_MILLIS =
        5L * 60 * 1000;
    /** How long a request waits for a fetch, in milliseconds. */
    public static final long DEFAULT_WAIT_BUDGET_MILLIS = 350;
    /** The time limit on one fetch, in milliseconds. */
    public static final long DEFAULT_FETCH_TIMEOUT_MILLIS = 5000;
    /** The tolerance on created and expires, in milliseconds. */
    public static final long DEFAULT_CLOCK_SKEW_MILLIS = 60000;
    /** The longest a signature may be valid for, where zero is no limit. */
    public static final long DEFAULT_MAX_LIFETIME_MILLIS = 0;
    /** Whether the bare string form of Signature-Agent is accepted. */
    public static final boolean DEFAULT_ALLOW_LEGACY_SIGNATURE_AGENT = true;
    /** Whether a key set carried inline is accepted. */
    public static final boolean DEFAULT_ALLOW_INLINE_DIRECTORY = false;
    /** Whether a signature under the query. prefix is checked. */
    public static final boolean DEFAULT_TRUST_FORWARDED_EVIDENCE = false;
    /** The most read from one response, in bytes. */
    public static final int DEFAULT_MAX_RESPONSE_BYTES = 256 * 1024;
    /** The most key directory and agent card fetches that run at once. */
    public static final int DEFAULT_MAXIMUM_FETCHES = 256;
    /**
     * The most of those fetches that start in a second, once as many as may
     * run at once have started.
     */
    public static final int DEFAULT_MAXIMUM_FETCHES_PER_SECOND = 128;
    /** The most that either setting for the number of fetches may hold. */
    public static final int MOST_FETCHES = 10000;
    /** The longest period any setting may hold, in milliseconds. */
    public static final long MAXIMUM_PERIOD_MILLIS = 365L * 24 * 60 * 60 * 1000;
}
