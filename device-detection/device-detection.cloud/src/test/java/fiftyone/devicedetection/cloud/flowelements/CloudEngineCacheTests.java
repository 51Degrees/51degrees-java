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

package fiftyone.devicedetection.cloud.flowelements;

import fiftyone.pipeline.engines.configuration.CacheConfiguration;
import org.junit.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The device detection cloud engines take their results from the Cloud
 * Request Engine, so their builders refuse a cache, and the error says to
 * put it on the Cloud Request Engine.
 */
public class CloudEngineCacheTests {

    private static final int CACHE_SIZE = 1000;

    /** The text every refusal holds, naming where the cache goes. */
    private static final String CACHE_GOES_ON = "CloudRequestEngineBuilder";

    private final ILoggerFactory loggerFactory =
        LoggerFactory.getILoggerFactory();

    @Test
    public void setCache_DeviceDetectionCloudEngineBuilder_IsRefused() {
        DeviceDetectionCloudEngineBuilder builder =
            new DeviceDetectionCloudEngineBuilder(loggerFactory);

        UnsupportedOperationException exception = assertThrows(
            UnsupportedOperationException.class,
            () -> builder.setCache(new CacheConfiguration(CACHE_SIZE)));

        assertTrue(
            "The error says where the cache goes.",
            exception.getMessage().contains(CACHE_GOES_ON));
    }

    @Test
    public void setCache_HardwareProfileCloudEngineBuilder_IsRefused() {
        HardwareProfileCloudEngineBuilder builder =
            new HardwareProfileCloudEngineBuilder(loggerFactory);

        UnsupportedOperationException exception = assertThrows(
            UnsupportedOperationException.class,
            () -> builder.setCache(new CacheConfiguration(CACHE_SIZE)));

        assertTrue(
            "The error says where the cache goes.",
            exception.getMessage().contains(CACHE_GOES_ON));
    }
}
