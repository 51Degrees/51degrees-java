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
 * Reads the host that a request's target names, which is the authority of an
 * HTTP/1.1 target in absolute form, such as example.com:8080 in
 * {@code GET http://example.com:8080/page HTTP/1.1}, or the :authority field
 * of an HTTP/2 request.
 * <p>
 * On Jetty, which is known by the name of its request class, the host of an
 * HTTP/2 request is the :authority field, and the Host header where there is
 * none, as RFC 9113 section 8.3.1 describes.
 * Where Jetty's ForwardedRequestCustomizer is added, it is the host and port
 * that Jetty takes from the headers a proxy adds, such as X-Forwarded-Host. On
 * any other server it is the server name and port that the server gives, where
 * localhost on the default port of the scheme counts as no host, because Tomcat
 * gives it for a request that names none. The rest is about HTTP/1.1.
 * <p>
 * The servlet API gives no target as sent. Its getServerName is no
 * substitute, because a server or a filter can also set it from its own
 * configuration or from a header that a proxy adds. Jetty 9.4 keeps the
 * target as sent, which is read here by reflection because the package does
 * not depend on Jetty. Only a request class with the name of that version's is
 * read, and only where it has the methods.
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
                } catch (NoSuchMethodException | RuntimeException |
                    LinkageError e) {
                    logger.debug(
                        "This version of Jetty gives no request target, so " +
                            "the host is the one in the Host header.", e);
                    return null;
                }
            }
        };

    /**
     * The methods that give the :authority field of an HTTP/2 request, each
     * called on what the one before gives, or null, found once for a class.
     */
    private static final ClassValue<Method[]> AUTHORITY =
        new ClassValue<Method[]>() {
            @Override
            protected Method[] computeValue(Class<?> type) {
                try {
                    Method metaData = type.getMethod("getMetaData");
                    Method uri = metaData.getReturnType().getMethod("getURI");
                    Method authority =
                        uri.getReturnType().getMethod("getAuthority");
                    return new Method[] {metaData, uri, authority};
                } catch (NoSuchMethodException | RuntimeException |
                    LinkageError e) {
                    logger.debug(
                        "This version of Jetty gives no :authority field, so " +
                            "the host is the one in the Host header.", e);
                    return null;
                }
            }
        };

    /**
     * The scheme, and all up to the path, the query, or the fragment where
     * two slashes follow it.
     */
    private static final Pattern ABSOLUTE = Pattern.compile(
        "^([A-Za-z][A-Za-z0-9+.-]*):(?://([^/?#]*))?");

    /** The name of Tomcat's default host, unless it is configured. */
    private static final String UNNAMED_HOST = "localhost";

    private static final int HTTP_PORT = 80;

    private static final int HTTPS_PORT = 443;

    private RequestTarget() {
    }

    /**
     * The host and any port of the target, as sent and without any user
     * information, which ends at the last @. It is empty where an http or
     * https target names no host, with or without the two slashes, which RFC
     * 9110 section 4.2.1 does not allow. It is null where a target of another
     * scheme names none, where the target is not in absolute form, and where
     * the server does not give it. For HTTP/2 see {@link #http2Authority}.
     */
    static String authority(HttpServletRequest request) {
        String protocol = request.getProtocol();
        if (protocol != null && protocol.startsWith("HTTP/2")) {
            return http2Authority(request);
        }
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
        if (sent == null) {
            if ("CONNECT".equals(request.getMethod())) {
                // The target is a host and a port, with no scheme.
                return null;
            }
            sent = "";
        }
        String authority = sent.substring(sent.lastIndexOf('@') + 1);
        // A port alone names no host.
        if (authority.isEmpty() == false && authority.startsWith(":") == false) {
            return authority;
        }
        String scheme = matcher.group(1);
        return "http".equalsIgnoreCase(scheme) ||
            "https".equalsIgnoreCase(scheme) ? "" : null;
    }

    /**
     * The host and any port of an HTTP/2 request, or null where the Host
     * header stands. It stands where it names the same host and port, so its
     * value stays as sent.
     */
    private static String http2Authority(HttpServletRequest request) {
        ServletRequest inner = unwrap(request);
        if (inner == null) {
            return null;
        }
        int defaultPort = "https".equalsIgnoreCase(inner.getScheme()) ?
            HTTPS_PORT : HTTP_PORT;
        String authority = isJetty(inner) ?
            jettyAuthority(inner) : serverAuthority(inner, defaultPort);
        if (authority == null || authority.isEmpty()) {
            return null;
        }
        String host = request.getHeader("Host");
        return host != null && withoutPort(host, defaultPort)
            .equalsIgnoreCase(withoutPort(authority, defaultPort)) ?
            null : authority;
    }

    /**
     * The server name and port that the server gives. It gives the default
     * port whether or not it was sent, so that port is left out. The name
     * localhost on that port is what Tomcat gives where a request names no host,
     * so it counts as none.
     */
    private static String serverAuthority(
        ServletRequest inner,
        int defaultPort) {
        String name = inner.getServerName();
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (name.indexOf(':') >= 0 && name.startsWith("[") == false) {
            // An IPv6 address, which has brackets in a host.
            name = "[" + name + "]";
        }
        int port = inner.getServerPort();
        if (port > 0 && port != defaultPort) {
            return name + ":" + port;
        }
        return UNNAMED_HOST.equals(name) ? null : name;
    }

    /** A host without a port that is empty or the default one. */
    private static String withoutPort(String host, int defaultPort) {
        for (String suffix : new String[] {":" + defaultPort, ":"}) {
            if (host.endsWith(suffix)) {
                return host.substring(0, host.length() - suffix.length());
            }
        }
        return host;
    }

    /**
     * The server's own request, inside any wrappers, or null where a wrapper
     * gives none.
     */
    private static ServletRequest unwrap(ServletRequest request) {
        ServletRequest inner = request;
        for (int i = 0;
             i < MAX_WRAPPERS && inner instanceof ServletRequestWrapper;
             i++) {
            inner = ((ServletRequestWrapper) inner).getRequest();
        }
        return inner;
    }

    private static boolean isJetty(ServletRequest inner) {
        return JETTY_REQUEST.equals(inner.getClass().getName());
    }

    /**
     * The authority of the request's address, or null where there is none. It
     * is the :authority field, or the host that Jetty is set to take from a
     * proxy's header.
     */
    private static String jettyAuthority(ServletRequest inner) {
        Method[] methods = AUTHORITY.get(inner.getClass());
        if (methods == null) {
            return null;
        }
        try {
            Object value = inner;
            for (Method method : methods) {
                if (value == null) {
                    return null;
                }
                value = method.invoke(value);
            }
            return (String) value;
        } catch (ReflectiveOperationException | RuntimeException |
            LinkageError e) {
            // The Host header stands.
            return null;
        }
    }

    private static String jettyTarget(ServletRequest request) {
        ServletRequest inner = unwrap(request);
        if (inner == null || isJetty(inner) == false) {
            return null;
        }
        Method method = ORIGINAL_URI.get(inner.getClass());
        if (method == null) {
            return null;
        }
        try {
            Object target = method.invoke(inner);
            return target == null ? null : target.toString();
        } catch (ReflectiveOperationException | RuntimeException |
            LinkageError e) {
            // The Host header stands.
            return null;
        }
    }
}
