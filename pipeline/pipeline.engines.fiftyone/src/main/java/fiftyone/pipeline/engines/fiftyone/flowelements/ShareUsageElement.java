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

package fiftyone.pipeline.engines.fiftyone.flowelements;

import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.engines.Constants;
import fiftyone.pipeline.engines.fiftyone.exceptions.HttpException;
import fiftyone.pipeline.engines.services.DataUploader;
import fiftyone.pipeline.engines.services.DataUploaderHttp;
import fiftyone.pipeline.engines.services.HttpClient;
import fiftyone.pipeline.engines.trackers.Tracker;
import org.slf4j.Logger;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_DEFAULT_HTTP_POST_TIMEOUT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_DEFAULT_SHARE_ALL_QUERY_STRING_PARAMETERS;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_EXPONENTIAL_BACKOFF_INITIAL_DELAY_SECONDS_DEFAULT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_EXPONENTIAL_BACKOFF_MAX_DELAY_SECONDS_DEFAULT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_EXPONENTIAL_BACKOFF_MULTIPLIER_DEFAULT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_FAILURES_TO_ENTER_RECOVERY_DEFAULT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_FAILURES_WINDOW_SECONDS_DEFAULT;
import static fiftyone.pipeline.engines.fiftyone.flowelements.Constants.SHARE_USAGE_MAX_EVIDENCE_LENGTH;

/**
 * Flow element that sends usage data to 51Degrees for analysis. 
 * @see <a href="https://github.com/51Degrees/specifications/blob/07e1fcedc2cbd83a60cd245c137747686e58da41/pipeline-specification/pipeline-elements/usage-sharing-element.md">Specification</a>
 */
public class ShareUsageElement extends ShareUsageBase {
    /** The longest wait to send data, in milliseconds. */
    protected int httpSendTimeout = SHARE_USAGE_DEFAULT_HTTP_POST_TIMEOUT;
    /** HTTP headers sent with the data. */
    protected Map<String, String> headers = new HashMap<>();
    /** Sends the data where it is set, in place of the uploader. */
    protected HttpClient httpClient;
    /** Sends the data when no HTTP client is set. */
    protected DataUploader dataUploader = new DataUploaderHttp(shareUsageUrl, headers, httpSendTimeout);

    /** Creates the writers of the XML that is sent. */
    protected XMLOutputFactory xmlOutputFactory;

    /**
     * Constructor
     *
     * @param logger                        the logger to use
     * @param sharePercentage               the approximate proportion of requests to share.
     *                                      1 = 100%, 0.5 = 50%, etc.
     * @param minimumEntriesPerMessage      the minimum number of request entries per
     *                                      message sent to 51Degrees
     * @param maximumQueueSize              the maximum number of items to hold in the queue
     *                                      at one time. This must be larger than minimum
     *                                      entries
     * @param addTimeout                    the timeout in milliseconds to allow when attempting to
     *                                      add an item to the queue. If this timeout is exceeded
     *                                      then usage sharing will be disabled
     * @param takeTimeout                   the timeout in milliseconds to allow when attempting
     *                                      to take an item to the queue
     * @param repeatEvidenceIntervalMinutes the interval (in minutes) which is
     *                                      used to decide if repeat evidence is
     *                                      old enough to consider a new session
     * @param trackSession                  set if the tracker should consider sessions in share
     *                                      usage
     * @param shareUsageUrl                 the URL to send data to
     * @param blockedHttpHeaders            a list of the names of the HTTP headers that
     *                                      share usage should not send to 51Degrees
     * @param includedQueryStringParameters a list of the names of query string
     *                                      parameters that share usage should
     *                                      send to 51Degrees
     * @param ignoreDataEvidenceFilter      the filter used to determine if an item
     *                                      of evidence should be ignored or not
     * @deprecated HttpClient no longer used, use other constructor
     */
    @Deprecated
    ShareUsageElement(
            Logger logger,
            HttpClient httpClient,
            double sharePercentage,
            int minimumEntriesPerMessage,
            int maximumQueueSize,
            int addTimeout,
            int takeTimeout,
            int repeatEvidenceIntervalMinutes,
            boolean trackSession,
            String shareUsageUrl,
            List<String> blockedHttpHeaders,
            List<String> includedQueryStringParameters,
            List<Map.Entry<String, String>> ignoreDataEvidenceFilter) {
        this(
                logger,
                httpClient,
                sharePercentage,
                minimumEntriesPerMessage,
                maximumQueueSize,
                addTimeout,
                takeTimeout,
                repeatEvidenceIntervalMinutes,
                trackSession,
                shareUsageUrl,
                blockedHttpHeaders,
                includedQueryStringParameters,
                ignoreDataEvidenceFilter,
                Constants.DEFAULT_SESSION_COOKIE_NAME);
    }

    /**
     * Constructor
     *
     * @param logger                        the logger to use
     * @param sharePercentage               the approximate proportion of requests to share.
     *                                      1 = 100%, 0.5 = 50%, etc.
     * @param minimumEntriesPerMessage      the minimum number of request entries per
     *                                      message sent to 51Degrees
     * @param maximumQueueSize              the maximum number of items to hold in the queue
     *                                      at one time. This must be larger than minimum
     *                                      entries
     * @param addTimeout                    the timeout in milliseconds to allow when attempting to
     *                                      add an item to the queue. If this timeout is exceeded
     *                                      then usage sharing will be disabled
     * @param takeTimeout                   the timeout in milliseconds to allow when attempting
     *                                      to take an item to the queue
     * @param repeatEvidenceIntervalMinutes the interval (in minutes) which is
     *                                      used to decide if repeat evidence is
     *                                      old enough to consider a new session
     * @param trackSession                  set if the tracker should consider sessions in share
     *                                      usage
     * @param shareUsageUrl                 the URL to send data to
     * @param blockedHttpHeaders            a list of the names of the HTTP headers that
     *                                      share usage should not send to 51Degrees
     * @param includedQueryStringParameters a list of the names of query string
     *                                      parameters that share usage should
     *                                      send to 51Degrees
     * @param ignoreDataEvidenceFilter      the filter used to determine if an item
     *                                      of evidence should be ignored or not
     * @param sessionCookieName             the name of the cookie that contains the session id
     * @deprecated HttpClient no longer used, use other constructor
     */
    @Deprecated
    ShareUsageElement(
            Logger logger,
            HttpClient httpClient,
            double sharePercentage,
            int minimumEntriesPerMessage,
            int maximumQueueSize,
            int addTimeout,
            int takeTimeout,
            int repeatEvidenceIntervalMinutes,
            boolean trackSession,
            String shareUsageUrl,
            List<String> blockedHttpHeaders,
            List<String> includedQueryStringParameters,
            List<Map.Entry<String, String>> ignoreDataEvidenceFilter,
            String sessionCookieName) {
        this(
                logger,
                httpClient,
                sharePercentage,
                minimumEntriesPerMessage,
                maximumQueueSize,
                addTimeout,
                takeTimeout,
                repeatEvidenceIntervalMinutes,
                trackSession,
                shareUsageUrl,
                blockedHttpHeaders,
                includedQueryStringParameters,
                ignoreDataEvidenceFilter,
                sessionCookieName,
                null);
    }

    /**
     * Constructor
     *
     * @param logger                        the logger to use
     * @param sharePercentage               the approximate proportion of requests to share.
     *                                      1 = 100%, 0.5 = 50%, etc.
     * @param minimumEntriesPerMessage      the minimum number of request entries per
     *                                      message sent to 51Degrees
     * @param maximumQueueSize              the maximum number of items to hold in the queue
     *                                      at one time. This must be larger than minimum
     *                                      entries
     * @param addTimeout                    the timeout in milliseconds to allow when attempting to
     *                                      add an item to the queue. If this timeout is exceeded
     *                                      then usage sharing will be disabled
     * @param takeTimeout                   the timeout in milliseconds to allow when attempting
     *                                      to take an item to the queue
     * @param repeatEvidenceIntervalMinutes the interval (in minutes) which is
     *                                      used to decide if repeat evidence is
     *                                      old enough to consider a new session
     * @param trackSession                  set if the tracker should consider sessions in share
     *                                      usage
     * @param shareUsageUrl                 the URL to send data to
     * @param blockedHttpHeaders            a list of the names of the HTTP headers that
     *                                      share usage should not send to 51Degrees
     * @param includedQueryStringParameters a list of the names of query string
     *                                      parameters that share usage should
     *                                      send to 51Degrees
     * @param ignoreDataEvidenceFilter      the filter used to determine if an item
     *                                      of evidence should be ignored or not
     * @param sessionCookieName             the name of the cookie that contains the session
     *                                      id
     * @param tracker                       the {@link Tracker} to use to determine if a given
     *                                      {@link FlowData} instance should be shared or not
     * @deprecated HttpClient no longer used, use other constructor
     */
    @Deprecated
    ShareUsageElement(
            Logger logger,
            HttpClient httpClient,
            double sharePercentage,
            int minimumEntriesPerMessage,
            int maximumQueueSize,
            int addTimeout,
            int takeTimeout,
            int repeatEvidenceIntervalMinutes,
            boolean trackSession,
            String shareUsageUrl,
            List<String> blockedHttpHeaders,
            List<String> includedQueryStringParameters,
            List<Map.Entry<String, String>> ignoreDataEvidenceFilter,
            String sessionCookieName,
            Tracker tracker) {
        this(
                logger,
                sharePercentage,
                minimumEntriesPerMessage,
                maximumQueueSize,
                addTimeout,
                takeTimeout,
                repeatEvidenceIntervalMinutes,
                trackSession,
                shareUsageUrl,
                blockedHttpHeaders,
                includedQueryStringParameters,
                ignoreDataEvidenceFilter,
                sessionCookieName,
                tracker);
        this.httpClient = httpClient;
    }

    /**
     * Constructor
     *
     * @param logger                        the logger to use
     * @param sharePercentage               the approximate proportion of requests to share.
     *                                      1 = 100%, 0.5 = 50%, etc.
     * @param minimumEntriesPerMessage      the minimum number of request entries per
     *                                      message sent to 51Degrees
     * @param maximumQueueSize              the maximum number of items to hold in the queue
     *                                      at one time. This must be larger than minimum
     *                                      entries
     * @param addTimeout                    the timeout in milliseconds to allow when attempting to
     *                                      add an item to the queue. If this timeout is exceeded
     *                                      then usage sharing will be disabled
     * @param takeTimeout                   the timeout in milliseconds to allow when attempting
     *                                      to take an item to the queue
     * @param repeatEvidenceIntervalMinutes the interval (in minutes) which is
     *                                      used to decide if repeat evidence is
     *                                      old enough to consider a new session
     * @param trackSession                  set if the tracker should consider sessions in share
     *                                      usage
     * @param shareUsageUrl                 the URL to send data to
     * @param blockedHttpHeaders            a list of the names of the HTTP headers that
     *                                      share usage should not send to 51Degrees
     * @param includedQueryStringParameters a list of the names of query string
     *                                      parameters that share usage should
     *                                      send to 51Degrees
     * @param ignoreDataEvidenceFilter      the filter used to determine if an item
     *                                      of evidence should be ignored or not
     * @param sessionCookieName             the name of the cookie that contains the session
     *                                      id
     * @param tracker                       the {@link Tracker} to use to determine if a given
     *                                      {@link FlowData} instance should be shared or not
     */
    ShareUsageElement(
            Logger logger,
            double sharePercentage,
            int minimumEntriesPerMessage,
            int maximumQueueSize,
            int addTimeout,
            int takeTimeout,
            int repeatEvidenceIntervalMinutes,
            boolean trackSession,
            String shareUsageUrl,
            List<String> blockedHttpHeaders,
            List<String> includedQueryStringParameters,
            List<Map.Entry<String, String>> ignoreDataEvidenceFilter,
            String sessionCookieName,
            Tracker tracker) {
        this(
                logger,
                sharePercentage,
                minimumEntriesPerMessage,
                maximumQueueSize,
                addTimeout,
                takeTimeout,
                repeatEvidenceIntervalMinutes,
                trackSession,
                shareUsageUrl,
                blockedHttpHeaders,
                includedQueryStringParameters,
                ignoreDataEvidenceFilter,
                sessionCookieName,
                tracker,
                SHARE_USAGE_FAILURES_TO_ENTER_RECOVERY_DEFAULT,
                SHARE_USAGE_FAILURES_WINDOW_SECONDS_DEFAULT,
                SHARE_USAGE_EXPONENTIAL_BACKOFF_INITIAL_DELAY_SECONDS_DEFAULT,
                SHARE_USAGE_EXPONENTIAL_BACKOFF_MAX_DELAY_SECONDS_DEFAULT,
                SHARE_USAGE_EXPONENTIAL_BACKOFF_MULTIPLIER_DEFAULT,
                false,
                SHARE_USAGE_DEFAULT_SHARE_ALL_QUERY_STRING_PARAMETERS);
    }

    /**
     * Constructor
     *
     * @param logger                        the logger to use
     * @param sharePercentage               the approximate proportion of requests to share.
     *                                      1 = 100%, 0.5 = 50%, etc.
     * @param minimumEntriesPerMessage      the minimum number of request entries per
     *                                      message sent to 51Degrees
     * @param maximumQueueSize              the maximum number of items to hold in the queue
     *                                      at one time. This must be larger than minimum
     *                                      entries
     * @param addTimeout                    the timeout in milliseconds to allow when attempting to
     *                                      add an item to the queue. If this timeout is exceeded
     *                                      then the item is not shared
     * @param takeTimeout                   the timeout in milliseconds to allow when attempting
     *                                      to take an item to the queue
     * @param repeatEvidenceIntervalMinutes the interval (in minutes) which is
     *                                      used to decide if repeat evidence is
     *                                      old enough to consider a new session
     * @param trackSession                  set if the tracker should consider sessions in share
     *                                      usage
     * @param shareUsageUrl                 the URL to send data to
     * @param blockedHttpHeaders            a list of the names of the HTTP headers that
     *                                      share usage should not send to 51Degrees
     * @param includedQueryStringParameters a list of the names of query string
     *                                      parameters that share usage should
     *                                      send to 51Degrees
     * @param ignoreDataEvidenceFilter      the filter used to determine if an item
     *                                      of evidence should be ignored or not
     * @param sessionCookieName             the name of the cookie that contains the session
     *                                      id
     * @param tracker                       the {@link Tracker} to use to determine if a given
     *                                      {@link FlowData} instance should be shared or not
     * @param failuresToEnterRecovery       the number of failed sends within the failures
     *                                      window that pauses sending
     * @param failuresWindowSeconds         the time in seconds over which failed sends are
     *                                      counted
     * @param initialRecoveryDelaySeconds   the length in seconds of the first pause
     * @param maxRecoveryDelaySeconds       the longest a pause can be, in seconds
     * @param recoveryMultiplier            what the pause is multiplied by each time the send
     *                                      tried when a pause ends fails
     * @param shareAllEvidence              if true then all Evidence is shared, apart from
     *                                      the keys that are never shared and
     *                                      the cookies other than the
     *                                      51Degrees ones
     * @param shareAllQueryStringParameters if true then all query string
     *                                      parameters are shared
     */
    ShareUsageElement(
            Logger logger,
            double sharePercentage,
            int minimumEntriesPerMessage,
            int maximumQueueSize,
            int addTimeout,
            int takeTimeout,
            int repeatEvidenceIntervalMinutes,
            boolean trackSession,
            String shareUsageUrl,
            List<String> blockedHttpHeaders,
            List<String> includedQueryStringParameters,
            List<Map.Entry<String, String>> ignoreDataEvidenceFilter,
            String sessionCookieName,
            Tracker tracker,
            int failuresToEnterRecovery,
            int failuresWindowSeconds,
            double initialRecoveryDelaySeconds,
            double maxRecoveryDelaySeconds,
            double recoveryMultiplier,
            boolean shareAllEvidence,
            boolean shareAllQueryStringParameters) {
        super(
                logger,
                sharePercentage,
                minimumEntriesPerMessage,
                maximumQueueSize,
                addTimeout,
                takeTimeout,
                repeatEvidenceIntervalMinutes,
                trackSession,
                shareUsageUrl,
                blockedHttpHeaders,
                includedQueryStringParameters,
                ignoreDataEvidenceFilter,
                sessionCookieName,
                tracker,
                failuresToEnterRecovery,
                failuresWindowSeconds,
                initialRecoveryDelaySeconds,
                maxRecoveryDelaySeconds,
                recoveryMultiplier,
                shareAllEvidence,
                shareAllQueryStringParameters);

        headers.put("Content-Type", "text/xml");
        // assume default GZIP connection
        headers.put("Content-Encoding", "gzip");

        xmlOutputFactory = XMLOutputFactory.newInstance();
        if (xmlOutputFactory.isPropertySupported("escapeCharacters")) {
            xmlOutputFactory.setProperty("escapeCharacters", true);
        }
    }

    /**
     * Take data from the queue until there are fewer entries than the minimum
     * batch size, waiting out any pause after failed sends before each message
     */
    @Override
    protected void sendUsageData() {
        logger.debug(threadMarker, "Send Usage Data");

        List<ShareUsageData> allData = new ArrayList<>();
        // drain queue while minimum entries in it
        do {
            // Closing while paused ends the wait, and nothing more is sent.
            if (waitWhilePaused() == false) {
                break;
            }
            logger.debug(threadMarker, "Queue size is {}", evidenceCollection.size());
            try {
                allData.clear();
                // A message holds at most twice the minimum entries.
                while (allData.size() < minEntriesPerMessage * 2) {
                    ShareUsageData currentData = evidenceCollection.poll(takeTimeout, TimeUnit.MILLISECONDS);
                    // no data available
                    if (currentData == null) {
                        break;
                    }
                    allData.add(currentData);
                }
                // The queue can be empty here - for example when close queues a
                // final consumer but the consumer that was already running has
                // drained everything - and there is no point posting a document
                // with no entries in it.
                if (allData.isEmpty() == false && isDiscarding() == false) {
                    boolean accepted = false;
                    try {
                        sendAsXML(allData);
                        accepted = true;
                    } finally {
                        recordSendResult(accepted);
                    }
                }
            } catch (InterruptedException interruptedException) {
                // Deliberately not re-interrupting: the interrupt comes from
                // shutdownNow() and the flag would make every following poll()
                // throw immediately, spinning this loop instead of draining it.
                logger.error("Interrupted exception caught while waiting on share usage queue");
            } catch (Exception exception) {
                logger.error("Exception sending usage data", exception);
            }
          // send in minEntries batches unless closing in which case drain the queue
        } while (isDiscarding() == false &&
                (evidenceCollection.size() >= minEntriesPerMessage ||
                isStopping() && evidenceCollection.size() > 0));
        logger.debug(threadMarker, "Stopping sending. Queue size is {}", evidenceCollection.size());
    }

    /**
     * Write the data as XML and send it.
     *
     * @param allData the data to send
     * @throws Exception if the data could not be written or sent
     */
    protected void sendAsXML(List<ShareUsageData> allData) throws Exception {
        logger.debug(threadMarker, "send {} usage elements", allData.size());

        if (Objects.nonNull(httpClient)) {
            legacySendAsXML(allData);
            return;
        }
        // get an output stream to send the usage
        try (OutputStream os = dataUploader.getOutputStream()) {
            // encode to the stream
            streamXml(allData, os);
        }

        // check for completion
        int code = dataUploader.getResponseCode();
        if (code != 200) {
            throw new Exception(String.format(
                "Share Usage response code was %d with content '%s'",
                code,
                dataUploader.getResponseContent()));
        }
        logger.debug(threadMarker, "Send elements done");
    }

    /**
     * Serialise the SharedUsageData to an outputStream
     * @throws XMLStreamException on error
     */
    private void streamXml(List<ShareUsageData> allData, OutputStream os) throws XMLStreamException {
        XMLStreamWriter writer = xmlOutputFactory.createXMLStreamWriter(os, "UTF-8");
        writer.writeStartElement("Devices");
        for (ShareUsageData data : allData) {
            writeXmlData(writer, data);
        }
        writer.writeEndElement();
        writer.close();
    }

    /**
     * Output the data as XML
     *
     * @param writer an XMLWriter
     * @param data   the data to write
     * @throws XMLStreamException if the XML could not be written
     */
    protected void writeXmlData(XMLStreamWriter writer, ShareUsageData data) throws XMLStreamException {
        writer.writeStartElement("Device");
        // The elements follow the order of the specification's example, and
        // each one the example does not mark optional is always written,
        // empty when there is no value.
        // The values that do not change while the element lives are written
        // to its first record, and again to the first record once an hour
        // has passed since they were last written. The ProcessId ties the
        // records that leave them out to them.
        boolean invariant = writeInvariantValuesNow();
        // The identifier of this element, the same in every record
        writeXmlElement(writer, "ProcessId", getProcessId());
        // The SessionID used to track a series of requests
        writeRequiredXmlElement(writer, "SessionId", data.sessionId);
        // The sequence number of the request in a series of requests.
        writeXmlElement(writer, "Sequence", String.valueOf(data.sequence));
        // The UTC date/time this entry was written
        writeXmlElement(writer, "DateSent", dateSentNow());
        if (invariant) {
            // The version number of the Pipeline API
            writeRequiredXmlElement(writer, "Version", coreVersion);
            // Write Pipeline information
            // The product name
            writeXmlElement(writer, "Product", "Pipeline");
            // The flow elements in the current pipeline
            for (String element : getFlowElements()) {
                writeXmlElement(writer, "FlowElement", element);
            }
            // The version of every 51Degrees package in use
            for (Map.Entry<String, String> entry : getPackages().entrySet()) {
                writer.writeStartElement("Package");
                writer.writeAttribute("Name", entry.getKey());
                writer.writeCharacters(entry.getValue());
                writer.writeEndElement();
            }
            writeXmlElement(writer, "Language", "java");
            // The software language version
            writeRequiredXmlElement(writer, "LanguageVersion", languageVersion);
        }
        // The client IP of the request
        writeRequiredXmlElement(writer, "ClientIP", data.clientIP);
        if (invariant) {
            // The IP of this server
            writeRequiredXmlElement(writer, "ServerIP", getHostAddress());
            // The OS name and version
            writeRequiredXmlElement(writer, "Platform", osVersion);
        }

        // Write all other evidence data that has been included.
        for (Map.Entry<String, Map<String, String>> category : data.evidenceData.entrySet()) {
            for (Map.Entry<String, String> entry : category.getValue().entrySet()) {
                ReplacedString replacedString = new ReplacedString(entry.getValue());
                if (category.getKey().length() > 0) {
                    writer.writeStartElement(category.getKey());
                    writer.writeAttribute("Name", entry.getKey());
                } else {
                    writer.writeStartElement(entry.getKey());
                }
                if (replacedString.isReplaced()) {
                    writer.writeAttribute("escaped", "true");
                }
                if (replacedString.isTruncated()) {
                    writer.writeAttribute("truncated", "true");
                }
                writer.writeCharacters(replacedString.toString());
                writer.writeEndElement();
            }
        }
        writer.writeEndElement();
    }

    /**
     * Write an element with text, or nothing when the text is null.
     *
     * @param writer where the XML is written
     * @param elementName the name of the element
     * @param elementContent the text
     * @throws XMLStreamException if the XML could not be written
     */
    protected void writeXmlElement(XMLStreamWriter writer,
                                   String elementName,
                                   String elementContent) throws XMLStreamException {
        if(elementContent != null)
        {
            writer.writeStartElement(elementName);
            writer.writeCharacters(elementContent);
            writer.writeEndElement();
        }
    }

    /**
     * Write an element the record always holds, empty when there is no
     * value.
     */
    private void writeRequiredXmlElement(
        XMLStreamWriter writer,
        String elementName,
        String elementContent) throws XMLStreamException {
        writeXmlElement(
            writer,
            elementName,
            elementContent == null ? "" : elementContent);
    }

    /**
     * replace characters that cause problems in XML with the "Replacement character"
     */
    public static class ReplacedString {
        // maximum string length, in characters
        static final int MAX_LENGTH = SHARE_USAGE_MAX_EVIDENCE_LENGTH;

        private boolean replaced;
        private boolean truncated;
        private final StringBuilder builder;

        /**
         * Whether the character is allowed in an XML 1.0 document, as the
         * Char production in section 2.2 of the XML 1.0 specification says.
         * @param codePoint the character to check
         * @return true if the character is allowed in XML 1.0
         */
        static boolean isXmlChar(int codePoint) {
            return codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD ||
                (codePoint >= 0x20 && codePoint <= 0xD7FF) ||
                (codePoint >= 0xE000 && codePoint <= 0xFFFD) ||
                (codePoint >= 0x10000 && codePoint <= 0x10FFFF);
        }

        /**
         * Keep the first {@link #MAX_LENGTH} characters of the text, and write
         * each character XML 1.0 does not allow as a backslash, an x and the
         * four lower-case hexadecimal digits of its code. The limit counts
         * characters, so a pair of surrogates is never split.
         * @param text the text to prepare
         */
        public ReplacedString(String text) {
            if (Objects.isNull(text) || text.length() == 0) {
                builder = new StringBuilder(0);
            } else {
                int end = text.length();
                if (text.codePointCount(0, end) > MAX_LENGTH) {
                    end = text.offsetByCodePoints(0, MAX_LENGTH);
                    truncated = true;
                }
                builder = new StringBuilder(end);
                int index = 0;
                while (index < end) {
                    int codePoint = text.codePointAt(index);
                    if (isXmlChar(codePoint)) {
                        builder.appendCodePoint(codePoint);
                    } else {
                        builder.append("\\x").append(
                            String.format("%04x", codePoint));
                        replaced = true;
                    }
                    index += Character.charCount(codePoint);
                }
            }
        }

        /**
         * Whether a character was replaced.
         *
         * @return true if one was
         */
        public boolean isReplaced() {
            return replaced;
        }

        /**
         * Whether the text was cut short.
         *
         * @return true if it was
         */
        public boolean isTruncated() {
            return truncated;
        }

        public String toString() {
            return builder.toString();
        }
    }

    /**
     * If there is an HttpClient we will use this as a legacy
     * @param allData data to send
     * @throws Exception if the data could not be written or sent
     */
    protected void legacySendAsXML(List<ShareUsageData> allData) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (OutputStream os = new GZIPOutputStream(baos)) {
            // encode to the stream
            streamXml(allData, os);
        }

        URL address = new URI(shareUsageUrl.trim()).toURL();
        HttpURLConnection connection = httpClient.connect(address);
        // A send that is never answered must end, or it stops all sending.
        connection.setConnectTimeout(httpSendTimeout);
        connection.setReadTimeout(httpSendTimeout);
        String response = httpClient.postData(connection, headers, baos.toByteArray());
        int responseCode = connection.getResponseCode();
        String responseMessage = connection.getResponseMessage() + "data: '" + response + "'";
        if (responseCode != 200) {
            throw new HttpException(responseCode, responseMessage);
        }
        // Usage is sent with POST, to an address with the scheme that was set.
        URL answered = connection.getURL();
        if ((connection.getDoOutput() &&
                "GET".equals(connection.getRequestMethod())) ||
            ("https".equalsIgnoreCase(address.getProtocol()) &&
                answered != null &&
                "https".equalsIgnoreCase(answered.getProtocol()) == false)) {
            connection.disconnect();
            throw new IOException(String.format(
                "The answer %d from '%s' is not for the data",
                responseCode,
                answered));
        }
    }
}