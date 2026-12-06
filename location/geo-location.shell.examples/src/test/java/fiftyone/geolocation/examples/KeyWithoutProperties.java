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

package fiftyone.geolocation.examples;

import fiftyone.pipeline.engines.data.AspectPropertyValue;
import fiftyone.pipeline.engines.exceptions.PropertyMissingException;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Stand-ins for the results of a Resource Key that includes none of the
 * properties an example asks for, so every property getter throws, as the
 * cloud engines do for a property the key does not include.
 */
public final class KeyWithoutProperties {

    private KeyWithoutProperties() {
    }

    /**
     * Results of the type given whose every property getter throws
     * {@link PropertyMissingException}.
     * @param type the results interface, such as GeoData
     * @param <T> the results interface
     * @return the results
     */
    public static <T> T results(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[]{type},
            (proxy, method, args) -> {
                if (AspectPropertyValue.class.isAssignableFrom(
                    method.getReturnType())) {
                    String name = method.getName().replaceFirst("^get", "");
                    throw new PropertyMissingException(null, name,
                        name + " is not in the key.");
                }
                throw new UnsupportedOperationException(method.getName());
            }));
    }

    /**
     * What a writer writes.
     * @param writer writes to the stream it is given
     * @return the text written
     */
    public static String written(Consumer<PrintStream> writer) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream output =
                 new PrintStream(bytes, true, StandardCharsets.UTF_8.name())) {
            writer.accept(output);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }
}
