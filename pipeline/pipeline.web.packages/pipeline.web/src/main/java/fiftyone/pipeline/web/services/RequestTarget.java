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

package fiftyone.pipeline.web.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.ServletRequest;
import javax.servlet.ServletRequestWrapper;
import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the authority of a request target in absolute form, such as
 * example.com:8080 in {@code GET http://example.com:8080/page HTTP/1.1}.
 * <p>
 * The servlet API gives no target as sent. Its getServerName is no
 * substitute, because a server or a filter can also set it from its own
 * configuration or from a header that a proxy adds. Tomcat puts the authority
 * in the Host header itself. Jetty 9 and 10 keep the target as sent, which is
 * read here by reflection because the package does not depend on Jetty. Jetty
 * 12 has a request class of another name, which builds the target from the
 * Host header, so it is not read.
 */
final class RequestTarget {

    private static final Logger logger =
        LoggerFactory.getLogger(RequestTarget.class);

    private static final String JETTY_REQUEST =
        "org.eclipse.jetty.server.Request";

    /**
     * The most wrappers a request is taken out of, so one that wraps itself
     * ends the search.
     */
    private static final int MAX_WRAPPERS = 100;

    /** The method that gives the target, or null, found once for a class. */
    private static final ClassValue<Method> ORIGINAL_URI =
        new ClassValue<Method>() {
            @Override
            protected Method computeValue(Class<?> type) {
                try {
                    return type.getMethod("getOriginalURI");
                } catch (NoSuchMethodException | RuntimeException e) {
                    logger.debug(
                        "This version of Jetty gives no request target, so " +
                            "the host is the one in the Host header.", e);
                    return null;
                }
            }
        };

    /** The scheme, and all up to the path, the query, or the fragment. */
    private static final Pattern ABSOLUTE = Pattern.compile(
        "^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)");

    private RequestTarget() {
    }

    /**
     * The host and any port of the target, as sent and without any user
     * information, which ends at the last @. It is empty where an http or
     * https target names no host, which RFC 9110 section 4.2.1 does not
     * allow. It is null where a target of another scheme names none, where
     * the target is not in absolute form, and where the server does not give
     * it.
     */
    static String authority(HttpServletRequest request) {
        String target = jettyTarget(request);
        if (target == null) {
            // The path alone, except on a server that gives the whole target.
            target = request.getRequestURI();
        }
        if (target == null) {
            return null;
        }
        Matcher matcher = ABSOLUTE.matcher(target);
        if (matcher.find() == false) {
            return null;
        }
        String sent = matcher.group(2);
        String authority = sent.substring(sent.lastIndexOf('@') + 1);
        // A port alone names no host.
        if (authority.isEmpty() == false && authority.startsWith(":") == false) {
            return authority;
        }
        String scheme = matcher.group(1);
        return "http".equalsIgnoreCase(scheme) ||
            "https".equalsIgnoreCase(scheme) ? "" : null;
    }

    private static String jettyTarget(ServletRequest request) {
        ServletRequest inner = request;
        for (int i = 0;
             i < MAX_WRAPPERS && inner instanceof ServletRequestWrapper;
             i++) {
            inner = ((ServletRequestWrapper) inner).getRequest();
        }
        if (inner == null ||
            JETTY_REQUEST.equals(inner.getClass().getName()) == false) {
            return null;
        }
        Method method = ORIGINAL_URI.get(inner.getClass());
        if (method == null) {
            return null;
        }
        try {
            Object target = method.invoke(inner);
            return target == null ? null : target.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The Host header stands.
            return null;
        }
    }
}
