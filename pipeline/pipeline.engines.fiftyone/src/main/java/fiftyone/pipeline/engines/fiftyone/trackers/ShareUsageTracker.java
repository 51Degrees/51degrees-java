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

package fiftyone.pipeline.engines.fiftyone.trackers;

import fiftyone.pipeline.core.data.DataKey;
import fiftyone.pipeline.core.data.DataKeyBuilder;
import fiftyone.pipeline.core.data.DataKeyBuilderDefault;
import fiftyone.pipeline.core.data.EvidenceKeyFilter;
import fiftyone.pipeline.core.data.FlowData;
import fiftyone.pipeline.core.data.PassedOnEvidence;
import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import fiftyone.pipeline.engines.fiftyone.data.EvidenceKeyFilterShareUsage;
import fiftyone.pipeline.engines.fiftyone.data.ShareUsageEvidence;
import fiftyone.pipeline.engines.trackers.TrackerBase;

import java.util.Date;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * A tracker used by share usage to attempt to avoid repeatedly sending data
 * relating to the same user session. Evidence that matches an entry is shared
 * again once the interval has passed since it was last shared, so a repeat is
 * shared at most once in each interval.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/pipeline-elements/usage-sharing-element.md#session-tracking">Specification</a>
 */
public class ShareUsageTracker extends TrackerBase<Date> {

    /**
     * The filter that defines which evidence keys to use in the tracker.
     */
    private final EvidenceKeyFilter filter;

    /**
     * The interval in milliseconds.
     */
    private final long interval;

    /**
     * The time in milliseconds since a moment of its own, which decides when
     * the interval has passed. It goes on at the same rate when the time of
     * the system is set. Tests replace it, so that the interval passes without
     * waiting for it.
     */
    LongSupplier clock = () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime());

    /**
     * Construct a new instance.
     * @param configuration the cache configuration to use when building the
     *                      internal cache used by this tracker
     * @param intervalMillis how long after evidence is shared a repeat of it is
     *                       not shared, in milliseconds
     * @param filter the {@link EvidenceKeyFilter} that defines the evidence
     *               values to use when creating a key from an {@link FlowData}
     */
    public ShareUsageTracker(
        CacheConfiguration configuration,
        long intervalMillis,
        EvidenceKeyFilter filter) {
        super(configuration);
        this.interval = intervalMillis;
        this.filter = filter;
    }

    @Override
    protected Date newValue(FlowData data) {
        // The time the new evidence is shared.
        return new TimeShared(clock.getAsLong());
    }

    @Override
    protected boolean match(FlowData data, Date value) {
        // Sharing a repeat stores the time in the cached value, so the next
        // interval starts from this share.
        long now = System.currentTimeMillis();
        long elapsed = clock.getAsLong();
        synchronized (value) {
            // A subclass can give a Date of its own, which has only the time
            // of the system.
            TimeShared shared = value instanceof TimeShared ?
                (TimeShared) value : null;
            long since = shared == null ?
                now - value.getTime() : elapsed - shared.elapsed;
            if (since >= interval) {
                value.setTime(now);
                if (shared != null) {
                    shared.elapsed = elapsed;
                }
                return true;
            }
            return false;
        }
    }

    /** When evidence was shared, with the time on the tracker's own clock. */
    private static final class TimeShared extends Date {

        private static final long serialVersionUID = 1L;

        private long elapsed;

        TimeShared(long elapsed) {
            super();
            this.elapsed = elapsed;
        }
    }

    @Override
    protected EvidenceKeyFilter getFilter() {
        return filter;
    }

    /**
     * The key is made from the values {@link ShareUsageEvidence#find} finds
     * that the filter includes, which take in the web request's values,
     * as the session tracking hash is of the values that would be shared.
     * The Evidence alone does not hold them. A usage sharing filter is given
     * the Pipeline's Evidence key filter, as the record is, so a query or
     * form parameter the Pipeline uses is in the key.
     */
    @Override
    protected DataKey generateKey(FlowData data) {
        EvidenceKeyFilter pipelineUses = data.getPipeline() == null ?
            null :
            data.getPipeline().getEvidenceKeyFilter();
        DataKeyBuilder builder = new DataKeyBuilderDefault();
        for (Map.Entry<String, Object> entry :
            ShareUsageEvidence.find(data.getEvidence()).entrySet()) {
            boolean include = filter instanceof EvidenceKeyFilterShareUsage ?
                ((EvidenceKeyFilterShareUsage) filter).include(
                    entry.getKey(),
                    pipelineUses) :
                filter.include(entry.getKey());
            if (include) {
                builder.add(
                    filter.order(entry.getKey()),
                    entry.getKey(),
                    PassedOnEvidence.valueOf(
                        entry.getKey(),
                        entry.getValue()));
            }
        }
        return builder.build();
    }
}
