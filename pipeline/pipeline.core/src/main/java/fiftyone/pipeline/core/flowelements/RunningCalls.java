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

package fiftyone.pipeline.core.flowelements;

import java.util.concurrent.atomic.LongAdder;

/**
 * Counts the calls to process on a Pipeline. Its elements are closed when the
 * count is zero.
 * <p>
 * A thread knows the calls it runs inside, and a member of a parallel group
 * is given those of the thread that started the group. A close made inside a
 * call counts that call, and each one around it, as finished while it waits.
 * @see <a href="https://github.com/51Degrees/specifications/blob/main/pipeline-specification/features/resource-cleanup.md">Specification</a>
 */
class RunningCalls {

    /**
     * A call to process, and the one it was made inside.
     */
    static final class Call {
        private final RunningCalls calls;
        private final Call outer;

        /**
         * How many closes made inside this call are waiting. Read and written
         * with the lock on this call held.
         */
        private int closesWaiting = 0;

        private Call(RunningCalls calls, Call outer) {
            this.calls = calls;
            this.outer = outer;
        }
    }

    /**
     * The innermost call the thread runs inside.
     */
    private static final ThreadLocal<Call> CURRENT = new ThreadLocal<>();

    /**
     * Calls started and calls finished. Many threads add to the two counts
     * without waiting for each other. The finished ones are summed first, so
     * each call in that sum is in the sum of the started ones.
     */
    private final LongAdder started = new LongAdder();
    private final LongAdder finished = new LongAdder();

    /**
     * Set when a close waits. Each call that finishes then wakes it.
     */
    private volatile boolean closing = false;

    /**
     * @return the innermost call this thread runs inside, or null for none
     */
    static Call current() {
        return CURRENT.get();
    }

    /**
     * Make this thread run inside the call given.
     * @param call the call, or null for none
     */
    static void setCurrent(Call call) {
        CURRENT.set(call);
    }

    /**
     * Start a call. The caller then checks that the Pipeline is open.
     * @return the call, to give to {@link #finish(Call)}
     */
    Call start() {
        Call call = new Call(this, CURRENT.get());
        CURRENT.set(call);
        started.increment();
        return call;
    }

    /**
     * Finish a call on the thread that started it.
     * @param call the call
     */
    void finish(Call call) {
        CURRENT.set(call.outer);
        countFinished();
    }

    private void countFinished() {
        finished.increment();
        if (closing) {
            synchronized (this) {
                notifyAll();
            }
        }
    }

    /**
     * Wait for every call to finish, apart from those this thread runs
     * inside and those that are themselves waiting in a close. The interrupt
     * status of this thread is kept.
     */
    void awaitOthers() {
        Call inside = CURRENT.get();
        for (Call call = inside; call != null; call = call.outer) {
            synchronized (call) {
                if (call.closesWaiting++ == 0) {
                    call.calls.countFinished();
                }
            }
        }
        boolean interrupted = false;
        try {
            closing = true;
            synchronized (this) {
                while (isAnyRunning()) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
            }
        } finally {
            for (Call call = inside; call != null; call = call.outer) {
                synchronized (call) {
                    if (--call.closesWaiting == 0) {
                        call.calls.started.increment();
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean isAnyRunning() {
        long done = finished.sum();
        return started.sum() > done;
    }
}
