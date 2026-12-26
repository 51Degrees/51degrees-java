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

import org.slf4j.Logger;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Passes each call on to the application's logger, and drops one that the
 * logger throws from, so the logger ends neither a request nor the building
 * of a Pipeline. Every message the element writes goes through it.
 */
final class GuardedLogger implements InvocationHandler {

    private final Logger logger;

    private GuardedLogger(Logger logger) {
        this.logger = logger;
    }

    /**
     * @param logger the application's logger, or null
     * @return a logger that writes to the same place and never throws, or
     * null where there is none
     */
    static Logger of(Logger logger) {
        if (logger == null) {
            return null;
        }
        return (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[]{Logger.class},
            new GuardedLogger(logger));
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] arguments)
        throws IllegalAccessException {
        try {
            return method.invoke(logger, arguments);
        } catch (InvocationTargetException e) {
            // The logger failed, so there is nowhere to log it. A level that
            // can't be asked about is off.
            return method.getReturnType() == boolean.class ? false : null;
        }
    }
}
