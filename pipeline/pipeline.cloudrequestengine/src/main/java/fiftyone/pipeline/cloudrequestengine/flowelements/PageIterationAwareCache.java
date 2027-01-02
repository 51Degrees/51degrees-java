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

import fiftyone.pipeline.core.Constants;
import fiftyone.pipeline.core.data.ElementData;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.engines.caching.FlowCache;
import fiftyone.pipeline.engines.caching.FlowCacheDefault;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/**
 * The Cloud Request Engine's results cache, which neither serves nor stores
 * the answer to a request carrying a session id, a sequence, a JA4 or HTTP/2
 * settings, because the cloud's answer to such a request is made for one
 * visitor, or a value whose name the cloud lists, or starts 51D_, and whose
 * key the engine does not accept.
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
 * the request finishes, on a thread of this cache's own, under a copy of
 * the request's Evidence, so the key is the one the request was looked up
 * with. Readers of the response never wait for that store, and neither
 * does a cloud request thread. A lookup waits, for at most
 * {@link #STORE_WAIT_MILLIS}, only for a store with the same key whose
 * request has finished, so it finds what that store stored, and a slow
 * store delays no lookup for another key.
 */
class PageIterationAwareCache implements FlowCache {

    /**
     * Evidence names, under any prefix, that mark a request as made for one
     * visitor. Names are compared without regard to case.
     */
    private static final List<String> UNCACHED_NAMES =
        Collections.unmodifiableList(
            Arrays.asList("session-id", "sequence", "ja4", "h2"));

    /**
     * The longest a lookup waits for a store with the same key whose
     * request has finished. Such a store is already running and normally
     * takes far less, and a lookup that stops waiting goes to the cloud.
     */
    static final long STORE_WAIT_MILLIS = 5000;

    private final FlowCache inner;

    private final Predicate<String> servable;

    private final Predicate<String> skipsCacheFor;

    /**
     * Runs the stores of answers whose request has finished.
     */
    private final ExecutorService stores = Executors.newCachedThreadPool(
        runnable -> {
            Thread thread = new Thread(runnable, "Cloud results cache store");
            thread.setDaemon(true);
            return thread;
        });

    /**
     * Stores waiting for their cloud request to finish, or running.
     */
    private final Set<PendingStore> pending =
        ConcurrentHashMap.newKeySet();

    /**
     * A store waiting for the answer's cloud request to finish.
     */
    private static final class PendingStore {
        private final Object key;
        private final CloudRequestDataInternal answer;
        private final CompletableFuture<Void> stored =
            new CompletableFuture<>();

        private PendingStore(Object key, CloudRequestDataInternal answer) {
            this.key = key;
            this.answer = answer;
        }
    }

    /**
     * Wraps the cache the engine was given.
     * @param inner the cache
     * @param servable whether a finished request's JSON response, null if
     *                 the request failed, may be served, and so stored
     * @param skipsCacheFor true for an Evidence key the cache leaves a
     *                      request alone for
     */
    PageIterationAwareCache(
        FlowCache inner,
        Predicate<String> servable,
        Predicate<String> skipsCacheFor) {
        if (inner == null) {
            throw new IllegalArgumentException("inner");
        }
        if (servable == null) {
            throw new IllegalArgumentException("servable");
        }
        if (skipsCacheFor == null) {
            throw new IllegalArgumentException("skipsCacheFor");
        }
        this.inner = inner;
        this.servable = servable;
        this.skipsCacheFor = skipsCacheFor;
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
     * A store with the same key whose request has finished is waited for
     * first, for at most {@link #STORE_WAIT_MILLIS}.
     * @param key the request
     * @return the cached answer, or null
     */
    @Override
    public ElementData get(FlowData key) {
        if (skipsCache(key)) {
            return null;
        }
        if (pending.isEmpty() == false) {
            Object storeKey = storeKey(key);
            for (PendingStore store : pending) {
                if (store.answer.isRequestRunning() == false &&
                    store.key.equals(storeKey)) {
                    waitFor(store);
                }
            }
        }
        return inner.get(key);
    }

    private static void waitFor(PendingStore store) {
        try {
            store.stored.get(STORE_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | CancellationException |
            TimeoutException e) {
            // The lookup goes ahead without that store.
        }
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
        if (skipsCache(key)) {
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
                PendingStore store = new PendingStore(storeKey(key), answer);
                pending.add(store);
                store.stored.whenComplete(
                    (done, failure) -> pending.remove(store));
                answer.whenRequestFinished(
                    response -> storeLater(store, copy, response));
            }
        } else if (servable.test(answer.getJsonResponseWithoutWaiting())) {
            inner.put(key, value);
        }
    }

    /**
     * The key that tells a lookup which store to wait for, made with the
     * Flow Element's cache key filter, or from all the Evidence if the cache
     * has no Flow Element. The cache makes the key it stores under itself,
     * and where the Flow Element shares its Element Data key, that one has
     * more in it. A lookup then waits for a store it has no use for, and
     * never misses one it has.
     */
    private Object storeKey(FlowData data) {
        FlowElement<?, ?> element = inner.getFlowElement();
        return element == null ?
            new HashMap<>(data.getEvidence().asKeyMap()) :
            data.generateKey(FlowCacheDefault.keyFilterOf(element));
    }

    /**
     * Hands a finished answer's store to this cache's own threads, so the
     * cloud request thread does not wait for it. Once this cache is closed
     * the answer is not stored.
     */
    private void storeLater(
        PendingStore store,
        FlowData copy,
        String response) {
        try {
            stores.execute(() -> {
                try {
                    putIfServable(copy, store.answer, response);
                } finally {
                    store.stored.complete(null);
                }
            });
        } catch (RejectedExecutionException e) {
            copy.close();
            store.stored.complete(null);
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

    /**
     * Stops taking stores, without waiting for one that is running, and
     * closes the cache it wraps.
     */
    @Override
    public void close() throws IOException {
        stores.shutdown();
        inner.close();
    }

    /**
     * Whether the cache leaves the request alone, because {@link #isUncached}
     * says so or because of one of its Evidence keys.
     * @param data the request
     * @return true if the request always goes to the cloud
     */
    private boolean skipsCache(FlowData data) {
        return isUncached(data) || (data != null && data.getEvidence()
            .asKeyMap().keySet().stream().anyMatch(skipsCacheFor));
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
