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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import fiftyone.pipeline.core.Constants;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.engines.caching.FlowCache;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The Cloud Request Engine's results cache, which neither serves nor stores
 * the answer to a request carrying a session id, a sequence, a JA4 or HTTP/2
 * settings, because the cloud's answer to such a request is made for one
 * visitor.
 * <p>
 * A page iteration carries the session id and the sequence, and the
 * iteration carrying the browser test answers has to reach the cloud, which
 * waits for them before it makes a 51Did. A server supplies the visitor's
 * JA4 and HTTP/2 settings. Such a request always goes to the cloud, whether
 * or not the cloud lists the key, and every other request may be cached.
 * <p>
 * An answer is stored only if the engine says its finished response may
 * be served, so an answer made for one visitor, or a failed one, is never
 * stored. An answer whose cloud request is still running is stored once
 * the request finishes, on the thread that finishes it, under a copy of
 * the request's Evidence, so the key is the one the request was looked up
 * with. Readers of the response never wait for that, and a later lookup
 * waits only for the stores of requests that have already finished, so
 * it finds what they stored.
 */
class PageIterationAwareCache implements FlowCache {

    /**
     * Evidence names, under any prefix, that mark a request as made for one
     * visitor. Names are compared without regard to case.
     */
    private static final List<String> UNCACHED_NAMES =
        Collections.unmodifiableList(
            Arrays.asList("session-id", "sequence", "ja4", "h2"));

    private final FlowCache inner;

    private final Predicate<String> servable;

    /**
     * Stores waiting for their cloud request to finish.
     */
    private final Set<PendingStore> pending =
        ConcurrentHashMap.newKeySet();

    /**
     * A store waiting for the answer's cloud request to finish.
     */
    private static final class PendingStore {
        private final CloudRequestDataInternal answer;
        private final CompletableFuture<Void> stored;

        private PendingStore(
            CloudRequestDataInternal answer,
            CompletableFuture<Void> stored) {
            this.answer = answer;
            this.stored = stored;
        }
    }

    /**
     * Wraps the cache the engine was given.
     * @param inner the cache
     * @param servable whether a finished request's JSON response, null if
     *                 the request failed, may be served, and so stored
     */
    PageIterationAwareCache(
        FlowCache inner,
        Predicate<String> servable) {
        if (inner == null) {
            throw new IllegalArgumentException("inner");
        }
        if (servable == null) {
            throw new IllegalArgumentException("servable");
        }
        this.inner = inner;
        this.servable = servable;
    }

    @Override
    public FlowElement<?, ?> getFlowElement() {
        return inner.getFlowElement();
    }

    @Override
    public void setFlowElement(FlowElement<?, ?> flowElement) {
        inner.setFlowElement(flowElement);
    }

    /**
     * The cached answer, or null where the request must go to the cloud.
     * Stores whose cloud request has finished are waited for first, as
     * they are already running.
     * @param key the request
     * @return the cached answer, or null
     */
    @Override
    public ElementData get(FlowData key) {
        if (isUncached(key)) {
            return null;
        }
        for (PendingStore store : pending) {
            if (store.answer.isRequestRunning() == false) {
                try {
                    store.stored.join();
                } catch (CompletionException | CancellationException e) {
                    // That answer was not stored.
                }
            }
        }
        return inner.get(key);
    }

    /**
     * Stores the answer if its finished response may be served, unless
     * the request must go to the cloud. An answer whose cloud request is
     * still running is stored once the request finishes, if the finished
     * response may be served.
     * @param key the request
     * @param value the answer
     */
    @Override
    public void put(FlowData key, ElementData value) {
        if (isUncached(key)) {
            return;
        }
        if (value instanceof CloudRequestDataInternal == false) {
            inner.put(key, value);
            return;
        }
        CloudRequestDataInternal answer = (CloudRequestDataInternal) value;
        if (answer.isRequestRunning()) {
            FlowData copy = copyEvidence(key);
            if (copy != null) {
                PendingStore store = new PendingStore(answer,
                    answer.whenRequestFinished(
                        response -> putIfServable(copy, answer, response)));
                pending.add(store);
                store.stored.whenComplete(
                    (done, failure) -> pending.remove(store));
            }
        } else if (servable.test(answer.getJsonResponseWithoutWaiting())) {
            inner.put(key, value);
        }
    }

    /**
     * A new Flow Data holding the request's Evidence, which makes the same
     * key, or null if one cannot be made, in which case the answer is not
     * stored.
     */
    private static FlowData copyEvidence(FlowData key) {
        FlowData copy = null;
        try {
            copy = key.getPipeline().createFlowData();
            copy.addEvidence(key.getEvidence().asKeyMap());
            return copy;
        } catch (RuntimeException e) {
            if (copy != null) {
                copy.close();
            }
            return null;
        }
    }

    /**
     * Stores a finished answer under the copied Evidence if it may be
     * served, then closes the copy.
     */
    private void putIfServable(
        FlowData copy,
        ElementData value,
        String response) {
        try {
            if (servable.test(response)) {
                inner.put(copy, value);
            }
        } catch (RuntimeException e) {
            // A cache that fails to store the answer leaves it out, and
            // the request still has it.
        } finally {
            copy.close();
        }
    }

    @Override
    public void close() throws IOException {
        inner.close();
    }

    /**
     * Whether the request carries a session id, a sequence, a JA4 or HTTP/2
     * settings, under any prefix.
     * @param data the request
     * @return true if the cache must leave the request alone
     */
    static boolean isUncached(FlowData data) {
        if (data == null) {
            return false;
        }
        for (String key : data.getEvidence().asKeyMap().keySet()) {
            int separator = key.indexOf(Constants.EVIDENCE_SEPERATOR);
            String name = separator >= 0 ? key.substring(separator + 1) : key;
            for (String uncached : UNCACHED_NAMES) {
                if (uncached.equalsIgnoreCase(name)) {
                    return true;
                }
            }
        }
        return false;
    }
}
