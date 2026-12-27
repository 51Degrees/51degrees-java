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

/**
 * The text the element gives as a reason for a missing value and writes to
 * the log. Each log message is a {@link String#format(String, Object...)}
 * pattern.
 */
final class Messages {

    private Messages() {
    }

    static final String NO_VALUE_DETAIL_ABSENT =
        "No signature headers were present in the request";
    static final String NO_VALUE_DETAIL_NOT_SENT =
        "The signature did not carry this information";
    static final String NO_VALUE_DETAIL_MALFORMED =
        "The signature headers could not be read";
    static final String NO_VALUE_DETAIL_WRONG_TAG =
        "No signature in the request was made for automated agent traffic";
    static final String NO_VALUE_DETAIL_NO_AGENT =
        "The signature named no agent, so there was nowhere to fetch a key " +
        "from";
    static final String NO_VALUE_PURPOSE_NOT_READ =
        "The signature was not verified so the directory was not read";
    static final String NO_VALUE_PURPOSE_NOT_STATED =
        "The agent does not say what its keys are for";
    static final String NO_VALUE_NO_CARD = "No agent card available";
    static final String NO_VALUE_DETAIL_UNBOUND =
        "The signature covered nothing that ties it to this request, so it " +
        "was not checked.";
    static final String NO_VALUE_DETAIL_INLINE_DIRECTORY =
        "The agent sent its key with the request rather than publishing it, " +
        "which this element does not accept.";

    static final String LOG_DIRECTORY_FETCH_FAILED =
        "The key directory at '%s' could not be read because %s. The " +
        "request reports the Unverified status, which is not evidence " +
        "against the agent.";
    static final String LOG_REACHABILITY_GOOD =
        "Agent signature verification reached the key directory at '%s' at " +
        "start up, so this deployment can fetch the keys agents publish.";
    static final String LOG_REACHABILITY_BAD =
        "Agent signature verification could NOT reach the key directory at " +
        "'%s' at start up because %s. Unless outbound HTTPS is opened for " +
        "this deployment, every signed request will report the Unverified " +
        "status with the DirectoryUnavailable reason, because no agent's " +
        "keys can be fetched. Signature checking is effectively switched " +
        "off until this is fixed.";
    /** The reason of a fetch that the closed element did not start. */
    static final String ELEMENT_CLOSED = "the element has been closed";
    static final String LOG_CARD_FETCH_FAILED =
        "The agent card at '%s' could not be read because %s. The signature " +
        "status is unaffected.";
    static final String LOG_CARD_IGNORED =
        "The agent card at '%s' is ignored, because the agent card at '%s' " +
        "names the same keys and was read first.";
    static final String LOG_REGISTRY_FETCH_FAILED =
        "The agent card registry at '%s' could not be read because %s. The " +
        "signature status is unaffected.";
    static final String LOG_REGISTRY_READ_ENDED =
        "The read of the registry at '%s' ended early because %s.";
    static final String LOG_REGISTRY_CARDS_NOT_READ =
        "%d of the %d agent cards in the registry at '%s' could not be read.";
    static final String LOG_MILLISECOND_KEY_TIMES =
        "The key directory at '%s' carried key times in milliseconds where " +
        "the standard uses seconds, so the times were divided by 1,000.";
    static final String LOG_DIRECTORY_PENDING =
        "The key directory at '%s' had not been fetched within this request's " +
        "wait budget of %dms, so this " +
        "request reports the Timeout status. The fetch keeps running, so a " +
        "later request from this agent finds the result.";
    static final String LOG_SHARED_SECRET_ALGORITHM =
        "A request was signed with the shared secret algorithm '%s' using " +
        "key id '%s'. The Web Bot Auth protocol forbids shared secrets, so " +
        "the signature was not verified. This points at a misconfigured " +
        "agent and is worth an operator's attention.";
    static final String LOG_REGISTRY_IGNORED =
        "The agent card registry at '%s' is ignored. The element reads a " +
        "registry only at an HTTPS address that carries no user " +
        "information and is not written as an IP address the element " +
        "may not fetch. The signature status is unaffected.";
    static final String EXCEPTION_DEVICE_CACHE =
        "The engine '%s' has a results cache, and the agent signature " +
        "element writes IsCrawler into its Element Data, so each request " +
        "needs an instance of its own. Remove the results cache from that " +
        "engine.";
    static final String EXCEPTION_ENGINES_RELEASE =
        "The agent signature element could not check whether the engine " +
        "'%s' has a results cache, because the pipeline.engines in use is " +
        "older than the one the element was built with. Use the " +
        "pipeline.engines version that pipeline.agentsignature depends on.";
    static final String LOG_IS_CRAWLER_POSITION =
        "The agent signature element sets IsCrawler in Device Detection's " +
        "data, so it has to come after Device Detection and outside any " +
        "parallel group. In this Pipeline Device Detection comes after it, " +
        "so a signed request keeps the IsCrawler value Device Detection " +
        "gives it.";
    static final String LOG_IS_CRAWLER_BESIDE =
        "The agent signature element sets IsCrawler in Device Detection's " +
        "data, so it has to come after Device Detection and outside any " +
        "parallel group. In this Pipeline it is in a parallel group with " +
        "Device Detection, so the two write the same data at the same time.";
    static final String EXCEPTION_PERIOD_OUT_OF_RANGE =
        "The period must not be negative and must not be longer than %s.";
    static final String EXCEPTION_CACHE_SIZE_TOO_SMALL =
        "The cache must be allowed to hold at least one key directory.";
    static final String EXCEPTION_MAX_RESPONSE_BYTES_TOO_SMALL =
        "The response limit must allow at least one byte to be read.";
}
