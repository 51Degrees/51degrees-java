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

package fiftyone.pipeline.core.data;

import fiftyone.pipeline.core.flowelements.FlowElement;
import fiftyone.pipeline.core.flowelements.Pipeline;
import org.slf4j.Logger;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Base implementation of {@link ElementData}.
 * Represents property values that have be determined by a specific
 * {@link FlowElement} based on the supplied evidence.
 * <p>
 * An instance is written only by the {@link FlowElement} that creates
 * it, while that element processes. It is not intended to be written
 * from several threads at once, nor read while it is being written.
 * </p>
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/conceptual-overview.md#element-data">Specification</a>
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/thread-safety.md#element-data">Thread safety</a>
  * <p>
 * Element Data is written only by the Flow Element that provides it, or the
 * Flow Elements that share it, and only while they process. Once a Flow
 * Element that writes it has finished, {@link #put(String, Object)},
 * {@link #populateFromMap(Map)} and every setter built on them fail with an
 * {@link IllegalStateException}. Values kept once they have been read, with
 * {@link #keepValues(Map)}, are not writes. Like the Flow Data that holds
 * it, Element Data is not safe to use from several threads at once.
 * <p>
 * Element Data that can be pooled is closed when the Flow Data that holds it
 * is closed. Every read after that, through a getter, {@link #get(String)},
 * {@link #asKeyMap()} or a map it returned, fails with an
 * {@link IllegalStateException}. A closed instance is never given to another
 * request, so a kept reference never shows another request's values.
 * <p>
 * Keeping a reference to Element Data after the Flow Data that holds it is
 * closed is not supported. Read the values needed before closing the Flow
 * Data.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/thread-safety.md#element-data">Specification</a>
 * @see <a href="https://github.com/51Degrees/specifications/blob/d79bbe3b2aef86273570742f6b660f29bfe72816/pipeline-specification/features/resource-cleanup.md#reusing-element-data">Reusing Element Data</a>
 */
public abstract class ElementDataBase extends DataBase implements ElementData {

    private Pipeline pipeline;

    /**
     * Set once a Flow Element that writes this instance has finished, after
     * which a write fails. A write tests it, and nothing waits on it.
     */
    private volatile boolean finished = false;

    /**
     * Set when the Flow Data that holds a pooled instance is closed, after
     * which a read fails. Values are not cleared, so a read that started
     * before the close returns this request's value and nothing else.
     */
    private volatile boolean closed = false;

    /**
     * Set when a cache holds this instance, which keeps it open.
     */
    private volatile boolean keptOpen = false;

    private static final String FINISHED_MESSAGE =
        "This Element Data's Flow Element has finished processing, so it " +
        "is read only. Element Data is written only by the Flow Element " +
        "that provides it, while it processes.";

    /**
     * Constructs a new instance with a non-thread-safe, case-insensitive
     * {@link Map} as the underlying storage.
     * @param logger used for logging
     * @param flowData the {@link FlowData} instance this element data will be
     *                 associated with
     */
    public ElementDataBase(Logger logger, FlowData flowData) {
        this(logger, flowData, new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
    }

    /**
     * Constructs a new instance with a custom {@link Map} as the underlying
     * storage.
     * @param logger used for logging
     * @param flowData the {@link FlowData} instance this element data will be
     *                 associated with
     * @param data the custom {@link Map} implementation to use as the
     *             underlying storage
     */
    public ElementDataBase(
        Logger logger,
        FlowData flowData,
        Map<String, Object> data) {
        super(logger, data);
        pipeline = flowData.getPipeline();
    }

    @Override
    public Pipeline getPipeline() {
        return pipeline;
    }

    @Override
    public void setPipeline(Pipeline pipeline) {
        this.pipeline = pipeline;
    }

    /**
     * Record that a Flow Element that writes this instance has finished, so
     * that a later write fails. Called by the Flow Element when it finishes
     * processing, whether or not it succeeded.
     */
    public void finishWriting() {
        finished = true;
    }

    /**
     * Open this instance for writing again, as a Flow Element that shares it
     * does when it starts to process.
     */
    public void startWriting() {
        finished = false;
    }

    /**
     * Returns true once a Flow Element that writes this instance has finished,
     * until one that shares it starts to process or its pool gives it to
     * another Flow Data.
     * @return true once a Flow Element that writes this instance has
     * finished, until one that shares it starts to process or its pool gives
     * it to another Flow Data
     */
    public boolean isFinishedWriting() {
        return finished;
    }

    /**
     * Where this instance goes when the Flow Data that holds it is closed, or
     * null when it is not pooled. Set by the Flow Element that gave it out.
     */
    private volatile Runnable onRelease = null;

    /**
     * Whether this instance is closed for reading when the Flow Data that
     * holds it is closed. An implementation whose only state is its values
     * returns true. A caller that keeps it after the Flow Data is closed
     * then gets an {@link IllegalStateException} on each read.
     * @return false unless an implementation opts in
     */
    protected boolean isPoolable() {
        return false;
    }

    /**
     * Returns true if this instance can be returned to its Flow Element's pool.
     * @return true if this instance can be returned to its Flow Element's
     * pool
     */
    public boolean canBePooled() {
        return isPoolable();
    }

    /**
     * Set what happens to this instance when the Flow Data that holds it is
     * closed. Used by the Flow Element that gave it out.
     * @param onRelease run once on release, or null for none
     */
    public void setOnRelease(Runnable onRelease) {
        this.onRelease = onRelease;
    }

    /**
     * Keep this instance out of its pool, and open after its Flow Data is
     * closed, as a cache that holds it does.
     */
    public void keepFromPool() {
        onRelease = null;
        keptOpen = true;
    }

    /**
     * Whether the task of a lazy property may still write this instance. An
     * implementation with a lazy property whose value a task works out
     * returns true until the task has finished.
     * @return false unless an implementation has a lazy task running
     * @see <a href="https://github.com/51Degrees/specifications/blob/d79bbe3b2aef86273570742f6b660f29bfe72816/pipeline-specification/features/thread-safety.md#lazy-properties">Lazy properties</a>
     */
    protected boolean hasLazyTaskRunning() {
        return false;
    }

    /**
     * Called when the Flow Data that holds this instance is closed. An
     * instance that can be pooled is closed, so each later read fails, unless
     * a cache holds it. Then the action set with
     * {@link #setOnRelease(Runnable)} runs, once only, unless a lazy
     * property's task is still running, because the task may still write it.
     */
    public void release() {
        if (isPoolable() && keptOpen == false) {
            closed = true;
        }
        Runnable release = onRelease;
        onRelease = null;
        if (release != null && hasLazyTaskRunning() == false) {
            release.run();
        }
    }

    /**
     * Returns true once the Flow Data that holds this pooled instance is
     * closed, after which every read fails.
     * @return true if closed
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Make an instance ready for the next Flow Data, with no values and open
     * for reading and writing. Only for an instance that no caller still
     * holds, because a kept reference would then read the next request's
     * values.
     * @param flowData the Flow Data it is given to
     */
    public void reuse(FlowData flowData) {
        clearValues();
        finished = false;
        closed = false;
        pipeline = flowData.getPipeline();
        onReuse();
    }

    /**
     * Fail a read once the Flow Data that holds this pooled instance is
     * closed.
     * @throws IllegalStateException if it is closed
     */
    protected void checkOpen() {
        if (closed) {
            throw new IllegalStateException("The " +
                getClass().getSimpleName() + " instance has been closed, " +
                "and cannot be used. Any result processing should be " +
                "carried out within a 'try-with-resource' block which " +
                "closes the FlowData.");
        }
    }

    /**
     * Get the value stored for the key, cast to the type. Fails once the
     * Flow Data that holds this pooled instance is closed.
     * @param key to get the value of
     * @param type the class which the value must be cast to
     * @param parameterisedTypes any parameterised types
     * @param <T> type which is returned
     * @return value for the key, or null if the key does not exist
     * @throws ClassCastException if the value could not be cast to the type
     * @throws IllegalStateException if the Flow Data that holds this pooled
     * instance is closed
     */
    @Override
    protected <T> T getAs(
        String key,
        Class<T> type,
        Class<?>... parameterisedTypes) throws ClassCastException {
        checkOpen();
        return super.getAs(key, type, parameterisedTypes);
    }

    /**
     * Get the values as a read only map. For an instance that can be pooled,
     * the map fails each read, and each step of an iteration, once the Flow
     * Data that holds it is closed.
     * @return the values
     * @throws IllegalStateException if the Flow Data that holds this pooled
     * instance is closed
     */
    @Override
    public Map<String, Object> asKeyMap() {
        checkOpen();
        Map<String, Object> values = super.asKeyMap();
        return isPoolable() ? new OpenOnlyMap(values) : values;
    }

    /**
     * A read only view of the values that fails once this instance is
     * closed.
     */
    private final class OpenOnlyMap extends AbstractMap<String, Object> {
        private final Map<String, Object> values;

        OpenOnlyMap(Map<String, Object> values) {
            this.values = values;
        }

        @Override
        public Object get(Object key) {
            checkOpen();
            return values.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            checkOpen();
            return values.containsKey(key);
        }

        @Override
        public int size() {
            checkOpen();
            return values.size();
        }

        @Override
        public Set<Entry<String, Object>> entrySet() {
            checkOpen();
            final Set<Entry<String, Object>> entries = values.entrySet();
            return new AbstractSet<Entry<String, Object>>() {
                @Override
                public Iterator<Entry<String, Object>> iterator() {
                    checkOpen();
                    final Iterator<Entry<String, Object>> each =
                        entries.iterator();
                    return new Iterator<Entry<String, Object>>() {
                        @Override
                        public boolean hasNext() {
                            checkOpen();
                            return each.hasNext();
                        }

                        @Override
                        public Entry<String, Object> next() {
                            checkOpen();
                            return each.next();
                        }
                    };
                }

                @Override
                public int size() {
                    checkOpen();
                    return entries.size();
                }
            };
        }
    }

    /**
     * Put back, as the constructor left it, any state other than the values
     * that this instance kept from the request it served before. Called when
     * a pooled instance is given to the next Flow Data.
     */
    protected void onReuse() {
    }

    /**
     * Store a value, which only the Flow Element that provides this instance,
     * or one that shares it, does while it processes.
     * @throws IllegalStateException if the Flow Element has finished
     */
    @Override
    public void put(String key, Object value) {
        if (finished) {
            throw new IllegalStateException(FINISHED_MESSAGE);
        }
        super.put(key, value);
    }

    /**
     * Store values, which only the Flow Element that provides this instance,
     * or one that shares it, does while it processes.
     * @throws IllegalStateException if the Flow Element has finished
     */
    @Override
    public void populateFromMap(Map<String, Object> values) {
        checkWriting();
        super.populateFromMap(values);
    }

    /**
     * Keep values this instance has read, such as those read from a results
     * instance, so they are not read again. Keeping them is not a write, so
     * it works once the Flow Element has finished.
     * @param values the values read
     */
    protected void keepValues(Map<String, Object> values) {
        super.populateFromMap(values);
    }

    /**
     * Fail a write once a Flow Element that writes this instance has
     * finished. A write method that does not go through
     * {@link #put(String, Object)} calls it first.
     * @throws IllegalStateException if the Flow Element has finished
     */
    protected void checkWriting() {
        if (finished) {
            throw new IllegalStateException(FINISHED_MESSAGE);
        }
    }
}
