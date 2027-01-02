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

package fiftyone.devicedetection.hash.engine.onpremise.flowelements;

import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.Date;
import fiftyone.devicedetection.hash.engine.onpremise.interop.swig.EngineHashSwig;
import org.junit.Before;
import org.junit.Test;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.TimeZone;
import java.util.function.BiConsumer;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The published date is the start of its day in the local time zone, and
 * the time an update is due is noon, read in the morning or the afternoon.
 * The data update service compares the published date of a new file with
 * that of the data loaded, and polls again from the time an update is due.
 */
public class PublishedDateTests {

    private static final int YEAR = 2026;

    /**
     * The month as the native engine gives it, where January is 1.
     */
    private static final int MONTH = 4;

    private static final int DAY = 1;

    private static final int NOON = 12;

    private static final int MORNING_HOUR = 2;

    private static final int AFTERNOON_HOUR = 14;

    /**
     * The smallest offset from UTC, in hours, that a time zone has.
     */
    private static final int MIN_OFFSET_HOURS = -12;

    private static final int HOURS_PER_DAY = 24;

    private DeviceDetectionHashEngine engine;

    private EngineHashSwig nativeEngine;

    @Before
    public void setUp() throws Exception {
        EngineOverMockNativeCode mock = new EngineOverMockNativeCode();
        engine = mock.engine;
        nativeEngine = mock.nativeEngine;
    }

    @Test
    public void PublishedDate_StartOfDay_MorningAndAfternoon() {
        Date value = nativeDate();
        when(nativeEngine.getPublishedTime()).thenReturn(value);
        forMorningAndAfternoon((when, calendar) -> {
            calendar.setTime(engine.getDataFilePublishedDate(null));
            assertDay(when, calendar);
            assertEquals(when, 0, calendar.get(Calendar.HOUR_OF_DAY));
            assertEquals(when, 0, calendar.get(Calendar.MINUTE));
            assertEquals(when, 0, calendar.get(Calendar.SECOND));
            assertEquals(when, 0, calendar.get(Calendar.MILLISECOND));
        });
    }

    @Test
    public void UpdateAvailableTime_Noon_MorningAndAfternoon() {
        Date value = nativeDate();
        when(nativeEngine.getUpdateAvailableTime()).thenReturn(value);
        forMorningAndAfternoon((when, calendar) -> {
            calendar.setTime(engine.getDataFileUpdateAvailableTime(null));
            assertDay(when, calendar);
            assertEquals(when, NOON, calendar.get(Calendar.HOUR_OF_DAY));
        });
    }

    private static void assertDay(String when, Calendar calendar) {
        assertEquals(when, YEAR, calendar.get(Calendar.YEAR));
        assertEquals(when, MONTH - 1, calendar.get(Calendar.MONTH));
        assertEquals(when, DAY, calendar.get(Calendar.DAY_OF_MONTH));
    }

    private static Date nativeDate() {
        Date date = mock(Date.class);
        when(date.getYear()).thenReturn(YEAR);
        when(date.getMonth()).thenReturn(MONTH);
        when(date.getDay()).thenReturn(DAY);
        return date;
    }

    /**
     * Runs the check in a time zone where it is morning, then in one where
     * it is afternoon.
     */
    private static void forMorningAndAfternoon(
        BiConsumer<String, Calendar> check) {
        TimeZone original = TimeZone.getDefault();
        try {
            for (int hour : new int[]{MORNING_HOUR, AFTERNOON_HOUR}) {
                TimeZone.setDefault(zoneWhereItIs(hour));
                check.accept("Read at " + hour + ":00 local time",
                    Calendar.getInstance());
            }
        }
        finally {
            TimeZone.setDefault(original);
        }
    }

    /**
     * A time zone where the local time now is within the hour given.
     */
    private static TimeZone zoneWhereItIs(int localHour) {
        int offset = localHour - ZonedDateTime.now(ZoneOffset.UTC).getHour();
        if (offset < MIN_OFFSET_HOURS) {
            offset += HOURS_PER_DAY;
        }
        return TimeZone.getTimeZone(ZoneOffset.ofHours(offset));
    }
}
