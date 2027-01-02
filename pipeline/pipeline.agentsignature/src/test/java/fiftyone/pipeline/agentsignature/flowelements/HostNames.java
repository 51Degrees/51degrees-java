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

package fiftyone.pipeline.agentsignature.flowelements;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Answers Java's own lookups of the host names of {@link StallingTlsServer} on
 * Java 8, so that no test waits for the computer's DNS servers. Later versions
 * read them from the hosts file in the test resources, which Java 8 can't. The
 * pom names that file, so a run that doesn't use the pom asks DNS for them.
 */
final class HostNames {

    private static final List<String> NAMES =
        Arrays.asList("cards.test", "agent.test", "wrong.test");

    private HostNames() {
    }

    /** Answer the names from now on. Any other name is looked up as before. */
    static synchronized void answer() throws ReflectiveOperationException {
        if ("1.8".equals(System.getProperty("java.specification.version"))
            == false) {
            return;
        }
        Field field = InetAddress.class.getDeclaredField("nameServices");
        field.setAccessible(true);
        Object before = ((List<?>) field.get(null)).get(0);
        if (Proxy.isProxyClass(before.getClass())) {
            return;
        }
        Class<?> service = Class.forName("sun.net.spi.nameservice.NameService");
        Object names = Proxy.newProxyInstance(
            HostNames.class.getClassLoader(), new Class<?>[]{service},
            (proxy, method, arguments) -> {
                if ("lookupAllHostAddr".equals(method.getName()) &&
                    NAMES.contains(arguments[0])) {
                    return new InetAddress[]{InetAddress.getByAddress(
                        (String) arguments[0], new byte[]{127, 0, 0, 1})};
                }
                try {
                    method.setAccessible(true);
                    return method.invoke(before, arguments);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        field.set(null, Collections.singletonList(names));
    }
}
