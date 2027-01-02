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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.cloudrequestengine.data.CloudRequestData;
import fiftyone.pipeline.core.data.AccessiblePropertyMetaData;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.ElementDataBase;
import fiftyone.pipeline.core.data.ElementPropertyMetaData;
import fiftyone.pipeline.core.data.ElementPropertyMetaDataDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.EvidenceKeyFilterWhitelist;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.factories.ElementDataFactory;
import fiftyone.pipeline.core.exceptions.PipelineConfigurationException;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.FlowElementBase;
import fiftyone.pipeline.core.flowelements.Pipeline;
import fiftyone.pipeline.engines.Constants.MissingPropertyMessages;
import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static fiftyone.pipeline.util.StringManipulation.stringJoin;

/**
 * Gives the HumanConfidence and HumanConfidenceSource Properties of the
 * {@code derived} Element Data from the Cloud Request Engine's JSON call,
 * and redeems a sealed Human Confidence result through that call. Add it to
 * the Pipeline after the Cloud Request Engine it is given, or the one it
 * finds there.
 * <p>
 * The Derived Property Element writes the same {@code derived} Element
 * Data. Where the Pipeline has one, add this element after it. This
 * element then writes its two Properties into that Element Data, so a
 * consumer reads every derived Property in one place. On a request
 * without a sealed result, a Property the Derived Property Element has
 * written stands. A Pipeline where an element that writes the
 * {@code derived} Element Data comes after this one is refused. A member
 * of a parallel group is not checked.
 * <p>
 * A request carries a sealed result where its Evidence holds
 * {@code query.humanconfidence} with a value that is neither empty nor only
 * white space, as
 * {@link fiftyone.pipeline.core.data.SealedHumanConfidence} tests. The Cloud
 * Request Engine sends it in the JSON call, and the answer's {@code derived}
 * member holds the redeemed Value and its source. Where the sealed result
 * redeemed, HumanConfidence is the Value, being {@code High}, {@code Medium}
 * or {@code Low}, and HumanConfidenceSource is {@code Passive} or
 * {@code Active}, as the answer gives them. This element never chooses
 * either source itself. Wherever the sealed result was not redeemed,
 * HumanConfidence is {@code Medium} and HumanConfidenceSource has no value,
 * with a message that says why. That message is the cloud's null reason
 * where the answer holds HumanConfidenceSource as null, and otherwise one
 * of this element's own. Reading either Property never throws, and there
 * is no status Property. On any other request the two Properties are the
 * ones in the answer's {@code derived} member, with HumanConfidence
 * {@code High}, {@code Medium} or {@code Low} in any letter case. There, a
 * HumanConfidence that is any other text that is not blank is a sealed
 * result this request did not send and so cannot redeem, as the cloud
 * gives a call with a Resource Key alone. It gives HumanConfidence
 * {@code Medium} and HumanConfidenceSource no value, with a message that
 * says why. A Property the answer leaves out has no value, with the
 * Missing Properties reason any cloud engine gives. HumanConfidence is
 * never {@code Unknown}.
 * <p>
 * A consumer reads only the two Properties. It never reads a Value from a
 * sealed result and never redeems one itself. See the Human Confidence
 * specification, "What a consumer reads" and "When HumanConfidence arrives
 * sealed".
 * <p>
 * Naming HumanConfidence delays the client script's complete handlers.
 * The cloud gives a request that names it the browser tests, which the
 * client script runs, and it sends their answers with one more request.
 * The script reports complete only after the answer to that request, so
 * its complete handlers run later by the time the tests take and one more
 * request. A page reads the Properties of the first answer sooner through
 * the client script's change handlers, {@code onChange}.
 * <p>
 * Where a page sets a Content Security Policy, it must allow these for the
 * browser tests to run. Otherwise the page gets every Property, with
 * HumanConfidenceSource {@code Passive}.
 * <ul>
 * <li>{@code script-src}: the cloud's host, and {@code 'unsafe-eval'}</li>
 * <li>{@code connect-src}: the cloud's host</li>
 * <li>{@code worker-src}: {@code blob:}</li>
 * </ul>
 */
public class HumanConfidenceElement
    extends FlowElementBase<ElementData, ElementPropertyMetaData> {

    /** The key of the Element Data this element adds. */
    public static final String ELEMENT_DATA_KEY = "derived";

    /** The Property that holds High, Medium or Low. */
    public static final String HUMAN_CONFIDENCE = "HumanConfidence";

    /** The Property that holds Active or Passive. */
    public static final String HUMAN_CONFIDENCE_SOURCE =
        "HumanConfidenceSource";

    /**
     * Why a Property has no value where the answer gives it as null with
     * no reason.
     */
    static final String NULL_NO_REASON =
        "No value: the remote server returned no value and no reason.";

    /** The Value on a request whose sealed result was not redeemed. */
    public static final String NOT_REDEEMED_VALUE = "Medium";

    /*
     * The messages that say why a sealed result was not redeemed. Each
     * says what happened and then what to do, worded exactly as the Human
     * Confidence specification's table gives it, the same in every
     * language. Where more than one case applies, the message is for the
     * first of them in the order below. See the Human Confidence
     * specification, "Where the sealed result is not redeemed".
     */

    /**
     * Why a sealed result was not redeemed where nothing in the Pipeline
     * redeems it: where it has no Cloud Request Engine, where this element
     * was not given the one it has or that one sends no sealed result, and
     * where that engine did not process the request before this element.
     */
    static final String SEALED_NOTHING_REDEEMS =
        "No value: nothing in the Pipeline redeems the sealed result. Add a Cloud Request Engine with a License Key valid for Human Confidence, as the package documentation shows.";

    /** Why a sealed result was not redeemed with no License Key. */
    static final String SEALED_NO_LICENSE_KEY =
        "No value: the Cloud Request Engine has no License Key. Give it a License Key valid for Human Confidence.";

    /** Why a sealed result was not redeemed with no kept transaction. */
    static final String SEALED_NO_TRANSACTION =
        "No value: no transaction is kept for this page. Send the sealed result once, with its page id, to the server that served the page.";

    /**
     * Why a sealed result was not redeemed where the Cloud Request Engine
     * made no request because it is in a recovery period.
     */
    static final String SEALED_NO_REQUEST =
        "No value: the Cloud Request Engine made no request, because it is in a recovery period. Try again later.";

    /**
     * Why a sealed result was not redeemed where the request failed or did
     * not complete within the timeout, or where the engine made no request
     * because a call for the accepted Evidence keys or the Properties
     * failed.
     */
    static final String SEALED_REQUEST_FAILED =
        "No value: the request to the remote server failed or timed out. Check the connection to the remote server and try again.";

    /**
     * Why a sealed result was not redeemed where the cloud's errors say the
     * credential does not cover HumanConfidence.
     */
    static final String SEALED_NOT_COVERED =
        "No value: the License Key does not cover HumanConfidence. Use a License Key valid for Human Confidence.";

    /**
     * Why a sealed result was not redeemed where the answer has no
     * {@code derived} member, or one with no {@code humanconfidence}.
     */
    static final String SEALED_NO_HUMAN_CONFIDENCE =
        "No value: the remote server returned no HumanConfidence. Check that the cloud endpoint supports Human Confidence.";

    /**
     * Why a sealed result was not redeemed where the answer's
     * {@code humanconfidence} is not {@code High}, {@code Medium} or
     * {@code Low}.
     */
    static final String SEALED_UNKNOWN_HUMAN_CONFIDENCE =
        "No value: the remote server returned a HumanConfidence this package does not know. Update the package.";

    /**
     * Why a sealed result was not redeemed where the answer's
     * {@code humanconfidencesource} is not {@code Passive} or
     * {@code Active}, and there is no null reason for it.
     */
    static final String SEALED_UNKNOWN_SOURCE =
        "No value: the remote server returned a HumanConfidenceSource this package does not know. Update the package.";

    /**
     * Why neither Property has a value on a request without a sealed
     * result, where the Pipeline has no Cloud Request Engine.
     */
    static final String NO_REQUEST_ENGINE =
        "The Pipeline has no CloudRequestEngine, so HumanConfidence and " +
        "HumanConfidenceSource have a value only on a request that carries " +
        "a sealed result. Add a CloudRequestEngine before the " +
        "HumanConfidenceElement for other requests.";

    /** The reason given where the cloud request gave no response. */
    static final String NO_RESPONSE =
        "The cloud request gave no response, so '%s' has no value.";

    private static final List<String> REDEEMED_VALUES =
        Arrays.asList("High", "Medium", "Low");

    /** The values of HumanConfidenceSource for a redeemed sealed result. */
    private static final List<String> REDEEMED_SOURCES =
        Arrays.asList("Passive", "Active");

    /** The values of HumanConfidence on a request without a sealed result. */
    private static final List<String> HUMAN_CONFIDENCE_VALUES =
        Arrays.asList("High", "Medium", "Low");

    private final CloudRequestEngine givenRequestEngine;

    /** Whether to read the Cloud Request Engine in the Pipeline. */
    private final boolean findRequestEngine;

    /**
     * The two Properties, made on the first call to {@link #getProperties()}
     * because each names this element, which the constructor must not pass
     * on before it returns.
     */
    private volatile List<ElementPropertyMetaData> properties;

    private final EvidenceKeyFilter evidenceKeyFilter =
        new EvidenceKeyFilterWhitelist(
            Arrays.asList(
                CloudRequestEngineDefault.SEALED_HUMAN_CONFIDENCE_EVIDENCE,
                CloudRequestEngineDefault.HUMAN_CONFIDENCE_PAGE_EVIDENCE),
            String.CASE_INSENSITIVE_ORDER);

    /**
     * An element that reads the JSON call of the Cloud Request Engine in the
     * Pipeline of each Flow Data. That engine comes before this element, and
     * is the only one in the Pipeline.
     * @param logger the logger
     */
    public HumanConfidenceElement(Logger logger) {
        this(logger, null, true);
    }

    /**
     * @param logger        the logger
     * @param requestEngine the Cloud Request Engine whose JSON call this
     *                      element reads, which comes before this element
     *                      in the Pipeline, or null where there is none
     */
    public HumanConfidenceElement(
        Logger logger,
        CloudRequestEngine requestEngine) {
        this(logger, requestEngine, false);
    }

    private HumanConfidenceElement(
        final Logger logger,
        CloudRequestEngine requestEngine,
        boolean findRequestEngine) {
        super(logger, new ElementDataFactory<ElementData>() {
            @Override
            public ElementData create(
                FlowData flowData,
                FlowElement<ElementData, ?> flowElement) {
                return new Data(logger, flowData);
            }
        });
        this.givenRequestEngine = requestEngine;
        this.findRequestEngine = findRequestEngine;
    }

    /**
     * The Cloud Request Engine this element was given, or the one in the
     * Flow Data's Pipeline where it is to find it, or null where there is
     * none.
     */
    private CloudRequestEngine requestEngine(FlowData data) {
        return findRequestEngine ?
            data.getPipeline().getElement(CloudRequestEngine.class) :
            givenRequestEngine;
    }

    @Override
    protected void processInternal(FlowData data) {
        ElementData result = data.getOrAdd(
            getElementDataKey(), getDataFactory());
        if (CloudRequestEngineDefault.carriesSealedResult(data)) {
            putRedemption(data, result);
            return;
        }
        if (writtenAsSealed(result)) {
            // An element before this one, such as a pass-through engine for
            // derived, wrote the cloud's sealed result. HumanConfidence is
            // only ever High, Medium or Low, so both Properties are given as
            // for any sealed result that is not redeemed.
            result.put(HUMAN_CONFIDENCE,
                new AspectPropertyValueDefault<>(NOT_REDEEMED_VALUE));
            AspectPropertyValue<String> source =
                new AspectPropertyValueDefault<>();
            source.setNoValueMessage(sealedAnswerReason(data));
            result.put(HUMAN_CONFIDENCE_SOURCE, source);
            return;
        }
        JSONObject derived = derived(data);
        if (hasRequestEngine(data) == false) {
            putUnlessWritten(result, HUMAN_CONFIDENCE, noRequestEngine());
            putUnlessWritten(result, HUMAN_CONFIDENCE_SOURCE,
                noRequestEngine());
        } else if (isSealed(derived)) {
            putUnlessWritten(result, HUMAN_CONFIDENCE,
                new AspectPropertyValueDefault<>(NOT_REDEEMED_VALUE));
            AspectPropertyValue<String> source =
                new AspectPropertyValueDefault<>();
            source.setNoValueMessage(sealedAnswerReason(data));
            putUnlessWritten(result, HUMAN_CONFIDENCE_SOURCE, source);
        } else {
            putUnlessWritten(result, HUMAN_CONFIDENCE,
                humanConfidenceFromResponse(data, derived));
            putUnlessWritten(result, HUMAN_CONFIDENCE_SOURCE,
                fromResponse(data, derived, HUMAN_CONFIDENCE_SOURCE));
        }
    }

    /**
     * The text of a log entry about an error in the Flow Data, with every
     * sealed result, transaction, and challenge in the Evidence left out,
     * whichever element recorded the error. In a Pipeline with a Cloud
     * Request Engine, that engine does this.
     * @param text the text of the error
     * @param data the Flow Data the error is recorded in
     * @param error the error
     * @param element the element that recorded the error
     * @return the text, a fixed one where the values can't be left out, or
     * null where the Cloud Request Engine gives it
     */
    @Override
    protected String errorLogText(
        String text,
        FlowData data,
        Throwable error,
        FlowElement<?, ?> element) {
        try {
            if (CloudRequestEngineDefault.requestEngines(data).isEmpty()) {
                return new HiddenText(null)
                    .and(CloudRequestEngineDefault.valuesToHide(data))
                    .hide(text);
            }
            return null;
        } catch (Throwable e) {
            return NOT_PRINTED;
        }
    }

    /**
     * Whether an element before this one wrote HumanConfidence as a sealed
     * result: text that is not blank and is none of High, Medium or Low in
     * any letter case.
     */
    private static boolean writtenAsSealed(ElementData result) {
        Object written = result.asKeyMap().get(HUMAN_CONFIDENCE);
        if (written instanceof AspectPropertyValue) {
            AspectPropertyValue<?> value = (AspectPropertyValue<?>) written;
            written = value.hasValue() ? value.getValue() : null;
        }
        return written instanceof String &&
            ((String) written).trim().isEmpty() == false &&
            canonicalLevel((String) written) == null;
    }

    /**
     * Whether the answer's HumanConfidence is a sealed result: text that is
     * not blank and is none of High, Medium or Low in any letter case,
     * Unknown included. HumanConfidenceSource never decides it.
     */
    private static boolean isSealed(JSONObject derived) {
        if (derived == null) {
            return false;
        }
        String key = keyIgnoringCase(derived, HUMAN_CONFIDENCE);
        if (key == null || derived.isNull(key)) {
            return false;
        }
        Object raw = derived.get(key);
        return raw instanceof String &&
            ((String) raw).trim().isEmpty() == false &&
            canonicalLevel((String) raw) == null;
    }

    /**
     * High, Medium or Low as this element writes it, for the same word in
     * any letter case, or null for any other text.
     */
    private static String canonicalLevel(String word) {
        for (String level : HUMAN_CONFIDENCE_VALUES) {
            if (level.equalsIgnoreCase(word)) {
                return level;
            }
        }
        return null;
    }

    /**
     * Why a sealed result in the answer to a request that sent none was not
     * redeemed. Such a request can't redeem it, and the cloud seals the
     * answer where the call has no License Key valid for Human Confidence.
     */
    private String sealedAnswerReason(FlowData data) {
        CloudRequestEngine requestEngine = requestEngine(data);
        if (requestEngine instanceof CloudRequestEngineDefault == false) {
            return SEALED_NOTHING_REDEEMS;
        }
        return ((CloudRequestEngineDefault) requestEngine).hasLicenseKey() ?
            SEALED_NOT_COVERED : SEALED_NO_LICENSE_KEY;
    }

    /**
     * Writes the Property where no element before this one, such as the
     * Derived Property Element, has written it. On a request without a
     * sealed result, this element changes nothing the Pipeline gives. See
     * https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/human-confidence.md#when-humanconfidence-arrives-sealed
     */
    private static void putUnlessWritten(
        ElementData result,
        String name,
        AspectPropertyValue<String> value) {
        if (result.asKeyMap().containsKey(name) == false) {
            result.put(name, value);
        }
    }

    /**
     * Whether this element was given a Cloud Request Engine and the
     * Pipeline holds it, or found one there.
     */
    private boolean hasRequestEngine(FlowData data) {
        return hasRequestEngine(data, requestEngine(data));
    }

    private static boolean hasRequestEngine(
        FlowData data,
        CloudRequestEngine requestEngine) {
        return requestEngine != null &&
            data.getPipeline().getElement(requestEngine.getClass()) != null;
    }

    /**
     * A Property with no value, and the reason, on a request without a
     * sealed result where the Pipeline has no Cloud Request Engine. See
     * https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/human-confidence.md#where-the-sealed-result-is-not-redeemed
     */
    private static AspectPropertyValue<String> noRequestEngine() {
        AspectPropertyValue<String> value = new AspectPropertyValueDefault<>();
        value.setNoValueMessage(NO_REQUEST_ENGINE);
        return value;
    }

    /**
     * What the JSON call gave for one request. A failed request is
     * recorded once as the Cloud Request Engine's error when it is read,
     * and this element adds no error of its own.
     */
    private static final class Answer {
        /** Whether the engine processed the Flow Data before this element. */
        boolean processStarted = false;
        /** Whether the engine made a request for the Flow Data. */
        boolean requestMade = false;
        /** Whether the engine sent the sealed result to be redeemed. */
        boolean redeeming = false;
        /**
         * Whether the engine made no request because it is in a recovery
         * period.
         */
        boolean heldBack = false;
        /** Why the request failed, or null. */
        Throwable failure = null;
        /** The whole answer, or null where there is none to read. */
        JSONObject response = null;
    }

    private static Answer answer(
        FlowData data,
        CloudRequestEngine requestEngine) {
        Answer answer = new Answer();
        if (requestEngine == null) {
            return answer;
        }
        CloudRequestData request;
        try {
            request = data.getFromElement(requestEngine);
        } catch (RuntimeException notInPipeline) {
            return answer;
        }
        if (request == null || request.getProcessStarted() == false) {
            return answer;
        }
        answer.processStarted = true;
        CloudRequestDataInternal internal = request;
        // The engine starts processing and then can still make no request,
        // as where it can't fetch the accepted Evidence keys.
        answer.requestMade = internal.isRequestMade();
        answer.redeeming = internal.isRedeeming();
        answer.heldBack = internal.isHeldBack();
        String json;
        try {
            json = request.getJsonResponse();
        } catch (RuntimeException failed) {
            Throwable failure = internal.getRequestFailure();
            if (failure != null && internal.firstToMeetFailure()) {
                data.addError(failure, requestEngine);
            }
            answer.failure = failure == null ? failed : failure;
            return answer;
        }
        if (json != null && json.isEmpty() == false) {
            try {
                answer.response = new JSONObject(json);
            } catch (JSONException unreadable) {
                answer.response = null;
            }
        }
        return answer;
    }

    /**
     * The {@code derived} member of the JSON call's answer, empty where the
     * answer leaves it out, or null where there is no answer to read, as
     * where the Pipeline has no Cloud Request Engine, where the engine made
     * no request, and where the request failed.
     */
    private JSONObject derived(FlowData data) {
        JSONObject response = answer(data, requestEngine(data)).response;
        if (response == null) {
            return null;
        }
        JSONObject member = derivedMember(response);
        // An answer with no derived member leaves each Property out, and
        // its reason is the missing one.
        return member == null ? new JSONObject() : member;
    }

    /** The answer's {@code derived} member, or null where it has none. */
    private static JSONObject derivedMember(JSONObject response) {
        String key = keyIgnoringCase(response, ELEMENT_DATA_KEY);
        return key == null ? null : response.optJSONObject(key);
    }

    /**
     * Writes the two Properties on a request that carries a sealed
     * result. See
     * https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/human-confidence.md#where-the-sealed-result-is-not-redeemed
     */
    private void putRedemption(FlowData data, ElementData result) {
        // The answer is always read, so a failed request is recorded once
        // whatever the reason the sealed result was not redeemed.
        CloudRequestEngine requestEngine = requestEngine(data);
        Answer answer = answer(data, requestEngine);
        String reason = notRedeemedReason(data, requestEngine, answer);
        if (reason == null) {
            JSONObject derived = derivedMember(answer.response);
            result.put(HUMAN_CONFIDENCE, new AspectPropertyValueDefault<>(
                member(derived, HUMAN_CONFIDENCE)));
            result.put(HUMAN_CONFIDENCE_SOURCE,
                new AspectPropertyValueDefault<>(
                    member(derived, HUMAN_CONFIDENCE_SOURCE)));
        } else {
            putNotRedeemed(result, reason);
        }
    }

    /** Writes the two Properties with the reason given. */
    static void putNotRedeemed(ElementData result, String reason) {
        result.put(HUMAN_CONFIDENCE,
            new AspectPropertyValueDefault<>(NOT_REDEEMED_VALUE));
        AspectPropertyValue<String> source =
            new AspectPropertyValueDefault<>();
        source.setNoValueMessage(reason);
        result.put(HUMAN_CONFIDENCE_SOURCE, source);
    }

    /** Reads the answer and gives its reason, or null where it has none. */
    static String notRedeemedReason(
        FlowData data,
        CloudRequestEngine requestEngine) {
        return notRedeemedReason(
            data, requestEngine, answer(data, requestEngine));
    }

    /**
     * Why the sealed result the request carries was not redeemed, or null
     * where it redeemed. Where more than one case applies, the reason is
     * the first in the specification's order. Where the answer holds
     * HumanConfidenceSource as null, the reason is the cloud's null reason,
     * as it gave it.
     */
    private static String notRedeemedReason(
        FlowData data,
        CloudRequestEngine requestEngine,
        Answer answer) {
        // A Cloud Request Engine this element was not given, one that sends
        // no sealed result, and one that has not processed the request
        // before this element each leave nothing that redeems it.
        if (hasRequestEngine(data, requestEngine) == false ||
            requestEngine instanceof CloudRequestEngineDefault == false ||
            answer.processStarted == false) {
            return SEALED_NOTHING_REDEEMS;
        }
        CloudRequestEngineDefault redeemer =
            (CloudRequestEngineDefault) requestEngine;
        if (redeemer.hasLicenseKey() == false) {
            return SEALED_NO_LICENSE_KEY;
        }
        if (answer.redeeming == false) {
            // Where no request was made, the transaction was not used, so
            // whether one is kept for the page decides which case is first.
            // Then a recovery period held the request back, or a call for
            // what the engine needs to make one failed.
            if (answer.requestMade == false &&
                redeemer.keepsTransactionFor(data)) {
                return answer.heldBack ?
                    SEALED_NO_REQUEST : SEALED_REQUEST_FAILED;
            }
            return SEALED_NO_TRANSACTION;
        }
        if (answer.requestMade == false) {
            return SEALED_REQUEST_FAILED;
        }
        if (answer.failure != null) {
            return namesHumanConfidence(answer.failure) ?
                SEALED_NOT_COVERED : SEALED_REQUEST_FAILED;
        }
        if (answer.response == null) {
            return SEALED_REQUEST_FAILED;
        }
        JSONObject derived = derivedMember(answer.response);
        String sourceKey = derived == null ? null :
            keyIgnoringCase(derived, HUMAN_CONFIDENCE_SOURCE);
        if (sourceKey != null && derived.isNull(sourceKey)) {
            String nullReason = member(
                derived, HUMAN_CONFIDENCE_SOURCE + "nullreason");
            if (nullReason != null) {
                return nullReason;
            }
        }
        String valueKey = derived == null ? null :
            keyIgnoringCase(derived, HUMAN_CONFIDENCE);
        if (valueKey == null) {
            return SEALED_NO_HUMAN_CONFIDENCE;
        }
        Object value = derived.get(valueKey);
        if ((value instanceof String &&
            REDEEMED_VALUES.contains(value)) == false) {
            return SEALED_UNKNOWN_HUMAN_CONFIDENCE;
        }
        Object source = sourceKey == null ? null : derived.get(sourceKey);
        if ((source instanceof String &&
            REDEEMED_SOURCES.contains(source)) == false) {
            return SEALED_UNKNOWN_SOURCE;
        }
        return null;
    }

    /**
     * Whether a failure's message, or the message of any error it holds,
     * names HumanConfidence, as the cloud's errors do where the credential
     * does not cover it.
     */
    private static boolean namesHumanConfidence(Throwable failure) {
        List<Throwable> pending = new ArrayList<>();
        pending.add(failure);
        for (int i = 0; i < pending.size() && i < 32; i++) {
            Throwable current = pending.get(i);
            String message;
            try {
                message = current.getMessage();
            } catch (RuntimeException e) {
                message = null;
            }
            if (message != null && message.toLowerCase(Locale.ROOT)
                .contains(HUMAN_CONFIDENCE.toLowerCase(Locale.ROOT))) {
                return true;
            }
            if (current.getCause() != null && current.getCause() != current) {
                pending.add(current.getCause());
            }
            pending.addAll(Arrays.asList(current.getSuppressed()));
        }
        return false;
    }

    /**
     * HumanConfidence as the answer's {@code derived} member gives it,
     * where that is High, Medium or Low in any letter case, written in the
     * Property's own case. Any other value that is not a sealed result has
     * no value and the reason for a Property the response leaves out.
     */
    private AspectPropertyValue<String> humanConfidenceFromResponse(
        FlowData data,
        JSONObject derived) {
        AspectPropertyValue<String> value =
            fromResponse(data, derived, HUMAN_CONFIDENCE);
        if (value.hasValue()) {
            Object raw =
                derived.get(keyIgnoringCase(derived, HUMAN_CONFIDENCE));
            String level = raw instanceof String ?
                canonicalLevel((String) raw) : null;
            if (level == null) {
                value = new AspectPropertyValueDefault<>();
                value.setNoValueMessage(
                    missingReason(data, HUMAN_CONFIDENCE));
            } else {
                value = new AspectPropertyValueDefault<>(level);
            }
        }
        return value;
    }

    /**
     * The Property as the answer's {@code derived} member gives it, with
     * the cloud's null reason where the value is null, the Missing
     * Properties reason where the member leaves the Property out, and a
     * reason of this element's where there is no response.
     */
    private AspectPropertyValue<String> fromResponse(
        FlowData data,
        JSONObject derived,
        String name) {
        AspectPropertyValue<String> value = new AspectPropertyValueDefault<>();
        if (derived == null) {
            value.setNoValueMessage(String.format(NO_RESPONSE, name));
            return value;
        }
        String key = keyIgnoringCase(derived, name);
        if (key == null) {
            value.setNoValueMessage(missingReason(data, name));
        } else if (derived.isNull(key)) {
            String reason = member(derived, name + "nullreason");
            value.setNoValueMessage(reason == null ? NULL_NO_REASON : reason);
        } else {
            value.setValue(derived.get(key).toString());
        }
        return value;
    }

    /**
     * The reason for a Property the response leaves out, worked out from
     * the products the resource key gives, as for a Property any cloud
     * engine's response leaves out. See
     * https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/properties.md#missing-properties
     */
    private String missingReason(FlowData data, String name) {
        Map<String, AccessiblePropertyMetaData.ProductMetaData> products =
            requestEngine(data).getPublicProperties();
        String message = String.format(
            MissingPropertyMessages.PREFIX, name, ELEMENT_DATA_KEY);
        if (products == null) {
            return message + MissingPropertyMessages.CLOUD_REQUEST_FAILED;
        }
        AccessiblePropertyMetaData.ProductMetaData product =
            products.get(ELEMENT_DATA_KEY);
        if (product == null || product.properties == null ||
            product.properties.isEmpty()) {
            return message + String.format(
                MissingPropertyMessages.PRODUCT_NOT_IN_CLOUD_RESOURCE,
                ELEMENT_DATA_KEY);
        }
        List<String> names = new ArrayList<>();
        for (AccessiblePropertyMetaData.PropertyMetaData property :
            product.properties) {
            names.add(property.name);
        }
        return message + String.format(
            MissingPropertyMessages.PROPERTY_NOT_IN_CLOUD_RESOURCE,
            ELEMENT_DATA_KEY,
            stringJoin(names, MissingPropertyMessages.LIST_SEPARATOR));
    }

    /** A string member of the object, ignoring case, or null. */
    private static String member(JSONObject object, String name) {
        if (object == null) {
            return null;
        }
        String key = keyIgnoringCase(object, name);
        if (key == null || object.isNull(key)) {
            return null;
        }
        return object.get(key).toString();
    }

    private static String keyIgnoringCase(JSONObject object, String name) {
        for (String key : object.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return key;
            }
        }
        return null;
    }

    /**
     * Refuses a Pipeline where another element that writes the
     * {@code derived} Element Data comes after this one. That element,
     * such as the Derived Property Element, can't write into the Element
     * Data this element made.
     * @param pipeline the Pipeline this element is added to
     * @throws PipelineConfigurationException where such an element comes
     * after this one
     */
    @Override
    public void addPipeline(Pipeline pipeline) {
        if (pipeline != null) {
            boolean after = false;
            for (Object item : pipeline.getFlowElements()) {
                FlowElement<?, ?> element = (FlowElement<?, ?>) item;
                if (element == this) {
                    after = true;
                } else if (after && writesDerived(element)) {
                    throw new PipelineConfigurationException(
                        "The element '" + element.getClass().getSimpleName() +
                        "' writes the '" + ELEMENT_DATA_KEY + "' Element " +
                        "Data and comes after the Human Confidence " +
                        "element. Add the Human Confidence element after " +
                        "it.");
                }
            }
        }
        super.addPipeline(pipeline);
    }

    private static boolean writesDerived(FlowElement<?, ?> element) {
        try {
            return ELEMENT_DATA_KEY.equalsIgnoreCase(
                element.getElementDataKey());
        } catch (RuntimeException noKey) {
            return false;
        }
    }

    @Override
    protected Class<ElementData> getDataType() {
        return ElementData.class;
    }

    @Override
    public String getElementDataKey() {
        return ELEMENT_DATA_KEY;
    }

    @Override
    public EvidenceKeyFilter getEvidenceKeyFilter() {
        return evidenceKeyFilter;
    }

    @Override
    public List<ElementPropertyMetaData> getProperties() {
        List<ElementPropertyMetaData> made = properties;
        if (made == null) {
            synchronized (this) {
                made = properties;
                if (made == null) {
                    made = Collections.unmodifiableList(Arrays.asList(
                        (ElementPropertyMetaData)
                            new ElementPropertyMetaDataDefault(
                                HUMAN_CONFIDENCE, this, "", String.class,
                                true),
                        new ElementPropertyMetaDataDefault(
                            HUMAN_CONFIDENCE_SOURCE, this, "", String.class,
                            true)));
                    properties = made;
                }
            }
        }
        return made;
    }

    @Override
    protected void managedResourcesCleanup() {
    }

    @Override
    protected void unmanagedResourcesCleanup() {
    }

    /** The {@code derived} Element Data this element adds. */
    static final class Data extends ElementDataBase {
        Data(Logger logger, FlowData flowData) {
            super(logger, flowData);
        }
    }
}
