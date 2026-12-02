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
 * The engine leaves out a response made for one visitor itself.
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

    /**
     * Wraps the cache the engine was given.
     * @param inner the cache
     */
    PageIterationAwareCache(FlowCache inner) {
        if (inner == null) {
            throw new IllegalArgumentException("inner");
        }
        this.inner = inner;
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
     * @param key the request
     * @return the cached answer, or null
     */
    @Override
    public ElementData get(FlowData key) {
        return isUncached(key) ? null : inner.get(key);
    }

    /**
     * Stores the answer, unless the request must go to the cloud.
     * @param key the request
     * @param value the answer
     */
    @Override
    public void put(FlowData key, ElementData value) {
        if (isUncached(key) == false) {
            inner.put(key, value);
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
