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

package fiftyone.devicedetection.shared;

import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.data.AspectPropertyValueDefault;
import org.junit.Test;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * {@link DeviceData#getServiceWorkers()} and
 * {@link DeviceData#getCrawlerLogos()} are default methods, so a class that
 * implements the interface directly, rather than through
 * {@link DeviceDataBase}, still compiles and can read the values.
 */
public class DeviceDataDefaultGetterTests {

    @Test
    public void ServiceWorkers_IsDefault() throws NoSuchMethodException {
        assertTrue(
            DeviceData.class.getMethod("getServiceWorkers").isDefault());
    }

    @Test
    public void ServiceWorkers_ReadsTheStoredValue() {
        DeviceData data = direct(new AspectPropertyValueDefault<>(true));

        AspectPropertyValue<Boolean> value = data.getServiceWorkers();

        assertTrue(value.hasValue());
        assertTrue(value.getValue());
    }

    @Test
    public void ServiceWorkers_KeepsTheNoValueMessage() {
        AspectPropertyValueDefault<Boolean> stored =
            new AspectPropertyValueDefault<>();
        stored.setNoValueMessage("No matching profiles");
        DeviceData data = direct(stored);

        AspectPropertyValue<Boolean> value = data.getServiceWorkers();

        assertFalse(value.hasValue());
        assertEquals("No matching profiles", value.getNoValueMessage());
    }

    @Test
    public void ServiceWorkers_NullWhenNotStored() {
        assertNull(direct(null).getServiceWorkers());
    }

    @Test
    public void CrawlerLogos_IsDefault() throws NoSuchMethodException {
        assertTrue(
            DeviceData.class.getMethod("getCrawlerLogos").isDefault());
    }

    @Test
    public void CrawlerLogos_ReadsACopyOfTheStoredList() {
        List<String> logos = new ArrayList<>(
            Arrays.asList("Logo\thttps://example.com/logo.png"));
        DeviceData data = direct(
            "crawlerlogos",
            new AspectPropertyValueDefault<>(logos));

        AspectPropertyValue<List<String>> value = data.getCrawlerLogos();

        assertTrue(value.hasValue());
        assertEquals(logos, value.getValue());
        assertNotSame(logos, value.getValue());
    }

    @Test
    public void CrawlerLogos_KeepsTheNoValueMessage() {
        AspectPropertyValueDefault<List<String>> stored =
            new AspectPropertyValueDefault<>();
        stored.setNoValueMessage("No matching profiles");
        DeviceData data = direct("crawlerlogos", stored);

        AspectPropertyValue<List<String>> value = data.getCrawlerLogos();

        assertFalse(value.hasValue());
        assertEquals("No matching profiles", value.getNoValueMessage());
    }

    @Test
    public void CrawlerLogos_NullWhenNotStored() {
        assertNull(direct("crawlerlogos", null).getCrawlerLogos());
    }

    /**
     * A {@link DeviceData} that implements the interface directly and
     * stores a value for "serviceworkers".
     */
    private static DeviceData direct(Object stored) {
        return direct("serviceworkers", stored);
    }

    /**
     * A {@link DeviceData} that implements the interface directly. Its get
     * method returns the stored value for the key, its default methods run
     * as declared, and anything else is not expected.
     */
    private static DeviceData direct(String key, Object stored) {
        return (DeviceData) Proxy.newProxyInstance(
            DeviceData.class.getClassLoader(),
            new Class<?>[] { DeviceData.class },
            (proxy, method, args) -> {
                if (method.isDefault()) {
                    return callDefault(proxy, method, args);
                }
                if (method.getName().equals("get") &&
                    key.equals(args[0])) {
                    return stored;
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    /**
     * Run the interface's own default method on the proxy. Java 9 and later
     * give a private lookup through privateLookupIn, found by reflection as
     * the tests compile for Java 8, where the lookup is made directly.
     */
    private static Object callDefault(
        Object proxy,
        Method method,
        Object[] args) throws Throwable {
        MethodHandles.Lookup lookup;
        try {
            Method privateLookupIn = MethodHandles.class.getMethod(
                "privateLookupIn",
                Class.class,
                MethodHandles.Lookup.class);
            lookup = (MethodHandles.Lookup) privateLookupIn.invoke(
                null,
                DeviceData.class,
                MethodHandles.lookup());
        } catch (NoSuchMethodException e) {
            Constructor<MethodHandles.Lookup> constructor =
                MethodHandles.Lookup.class.getDeclaredConstructor(
                    Class.class,
                    int.class);
            constructor.setAccessible(true);
            lookup = constructor.newInstance(
                DeviceData.class,
                MethodHandles.Lookup.PRIVATE);
        }
        return lookup
            .unreflectSpecial(method, DeviceData.class)
            .bindTo(proxy)
            .invokeWithArguments(args == null ? new Object[0] : args);
    }
}
