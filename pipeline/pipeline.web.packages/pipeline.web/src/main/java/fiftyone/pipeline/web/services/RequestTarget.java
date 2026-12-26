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

import javax.servlet.ServletRequest;
import javax.servlet.ServletRequestWrapper;
import javax.servlet.http.HttpServletRequest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the authority of a request target in absolute form, such as
 * example.com:8080 in {@code GET http://example.com:8080/page HTTP/1.1}.
 * <p>
 * The servlet API gives no target as sent. Its getServerName is no
 * substitute, because a server or a filter can also set it from its own
 * configuration or from a header that a proxy adds. Tomcat puts the authority
 * in the Host header itself. Jetty keeps the target, which is read here by
 * reflection because the package does not depend on Jetty.
 */
final class RequestTarget {

    private static final String JETTY_PACKAGE = "org.eclipse.jetty.";

    /** The scheme, and all up to the path, the query, or the fragment. */
    private static final Pattern ABSOLUTE = Pattern.compile(
        "^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]*)");

    private RequestTarget() {
    }

    /**
     * The host and any port of the target, as sent and without any user
     * information, which ends at the last @. It is empty where the target
     * names no host, and null where the target is not in absolute form or
     * the server does not give it.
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
        String sent = matcher.group(1);
        String authority = sent.substring(sent.lastIndexOf('@') + 1);
        // A port alone names no host.
        return authority.startsWith(":") ? "" : authority;
    }

    private static String jettyTarget(ServletRequest request) {
        ServletRequest inner = request;
        while (inner instanceof ServletRequestWrapper) {
            inner = ((ServletRequestWrapper) inner).getRequest();
        }
        if (inner == null ||
            inner.getClass().getName().startsWith(JETTY_PACKAGE) == false) {
            return null;
        }
        try {
            Object target =
                inner.getClass().getMethod("getOriginalURI").invoke(inner);
            return target == null ? null : target.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            // A version of Jetty without the method. The Host header stands.
            return null;
        }
    }
}
