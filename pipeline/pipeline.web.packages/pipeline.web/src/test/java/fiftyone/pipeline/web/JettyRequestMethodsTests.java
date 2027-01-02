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

package fiftyone.pipeline.web;

import fiftyone.pipeline.web.services.WebRequestEvidenceServiceCore;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.implementation.InvocationHandlerAdapter;
import net.bytebuddy.matcher.ElementMatchers;
import org.junit.Test;

import javax.servlet.http.HttpServletRequest;
import java.lang.reflect.InvocationTargetException;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * The host Evidence where a request class has the name of Jetty's, and lacks a
 * method that the host is read with or gets no answer from it. The Host header
 * stands in each case.
 */
public class JettyRequestMethodsTests {

    private static final String JETTY_REQUEST =
        "org.eclipse.jetty.server.Request";

    private static final String HOST = "a.example:80";

    /** A request class with none of the methods. */
    public interface NoMethods {
    }

    /** A request class that gives its target. */
    public interface GivesTarget {
        Object getOriginalURI();
    }

    /** A request class that gives its address, through two more objects. */
    public interface GivesMetaData {
        MetaData getMetaData();
    }

    /** What gives the address. */
    public interface MetaData {
        Address getURI();
    }

    /** The address, which gives the :authority field. */
    public interface Address {
        String getAuthority();
    }

    /** A request with the protocol and the Host header above. */
    private static <T> T request(String protocol, Class<T> methods) {
        HttpServletRequest request = (HttpServletRequest) mock(
            methods, withSettings().extraInterfaces(HttpServletRequest.class));
        when(request.getProtocol()).thenReturn(protocol);
        when(request.getScheme()).thenReturn("http");
        when(request.getServerName()).thenReturn("server.example");
        when(request.getServerPort()).thenReturn(80);
        when(request.getRequestURI()).thenReturn("/a");
        when(request.getHeader("Host")).thenReturn(HOST);
        when(request.getHeaderNames()).thenAnswer(
            call -> Collections.enumeration(Collections.singletonList("Host")));
        return methods.cast(request);
    }

    /**
     * The host Evidence of a request object whose class has the name of
     * Jetty's and the methods given, and that answers as the request does.
     */
    private static Object host(Object request, Class<?> methods)
        throws Exception {
        HttpServletRequest named = (HttpServletRequest) new ByteBuddy()
            .subclass(Object.class)
            .implement(HttpServletRequest.class, methods)
            .name(JETTY_REQUEST)
            .method(ElementMatchers.isAbstract())
            .intercept(InvocationHandlerAdapter.of(
                (proxy, method, arguments) -> {
                    try {
                        return method.invoke(request, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }))
            .make()
            .load(
                JettyRequestMethodsTests.class.getClassLoader(),
                ClassLoadingStrategy.Default.CHILD_FIRST)
            .getLoaded()
            .getDeclaredConstructor()
            .newInstance();
        assertEquals(JETTY_REQUEST, named.getClass().getName());
        return SignatureHeaderEvidenceTests.collect(
            new WebRequestEvidenceServiceCore.Default(), named)
            .get("header.host");
    }

    @Test
    public void Target_NoMethod_TheHostHeaderStands() throws Exception {
        assertEquals(HOST, host(
            request("HTTP/1.1", NoMethods.class), NoMethods.class));
    }

    @Test
    public void Target_NoAnswer_TheHostHeaderStands() throws Exception {
        GivesTarget request = request("HTTP/1.1", GivesTarget.class);
        when(request.getOriginalURI()).thenReturn(null);
        assertEquals(HOST, host(request, GivesTarget.class));

        request = request("HTTP/1.1", GivesTarget.class);
        when(request.getOriginalURI()).thenThrow(
            new IllegalStateException("no target"));
        assertEquals(HOST, host(request, GivesTarget.class));
    }

    /** The target is read where the method gives it. */
    @Test
    public void Target_Given_ItsAuthorityIsTheHost() throws Exception {
        GivesTarget request = request("HTTP/1.1", GivesTarget.class);
        when(request.getOriginalURI()).thenReturn("http://a.example/a");
        assertEquals("a.example", host(request, GivesTarget.class));
    }

    @Test
    public void Authority_NoMethod_TheHostHeaderStands() throws Exception {
        assertEquals(HOST, host(
            request("HTTP/2.0", NoMethods.class), NoMethods.class));
    }

    @Test
    public void Authority_NoAnswer_TheHostHeaderStands() throws Exception {
        GivesMetaData request = request("HTTP/2.0", GivesMetaData.class);
        when(request.getMetaData()).thenReturn(null);
        assertEquals(HOST, host(request, GivesMetaData.class));

        MetaData metaData = mock(MetaData.class);
        request = request("HTTP/2.0", GivesMetaData.class);
        when(request.getMetaData()).thenReturn(metaData);
        assertEquals(HOST, host(request, GivesMetaData.class));

        Address address = mock(Address.class);
        when(metaData.getURI()).thenReturn(address);
        assertEquals(HOST, host(request, GivesMetaData.class));

        when(address.getAuthority()).thenThrow(
            new IllegalStateException("no authority"));
        assertEquals(HOST, host(request, GivesMetaData.class));
    }

    /** The field is read where the methods give it. */
    @Test
    public void Authority_Given_ItIsTheHost() throws Exception {
        Address address = mock(Address.class);
        when(address.getAuthority()).thenReturn("a.example:81");
        MetaData metaData = mock(MetaData.class);
        when(metaData.getURI()).thenReturn(address);
        GivesMetaData request = request("HTTP/2.0", GivesMetaData.class);
        when(request.getMetaData()).thenReturn(metaData);
        when(((HttpServletRequest) request).getHeader("Host"))
            .thenReturn("a.example:81");
        assertEquals("a.example:81", host(request, GivesMetaData.class));

        when(((HttpServletRequest) request).getHeader("Host"))
            .thenReturn(null);
        when(((HttpServletRequest) request).getHeaderNames())
            .thenReturn(null);
        assertEquals("a.example:81", host(request, GivesMetaData.class));
    }
}
