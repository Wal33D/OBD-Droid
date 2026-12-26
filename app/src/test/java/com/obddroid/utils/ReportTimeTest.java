package com.obddroid.utils;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.TimeZone;

/** obd-z8di: the time in a report is the same moment wherever it is read. */
public class ReportTimeTest {

    private static final Instant MOMENT = Instant.parse("2026-01-02T22:13:20Z");
    private final TimeZone zone = TimeZone.getDefault();

    @After
    public void tearDown() {
        TimeZone.setDefault(zone);
    }

    @Test
    public void localTimeHasItsOffset() {
        assertIn("GMT-5", "2026-01-02T17:13:20-05:00");
        assertIn("GMT+5:30", "2026-01-03T03:43:20+05:30");
        assertIn("UTC", "2026-01-02T22:13:20Z");
    }

    private static void assertIn(String zone, String text) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        assertEquals(text, ReportTime.withOffset(Date.from(MOMENT)));
        assertEquals(zone, MOMENT, OffsetDateTime.parse(text).toInstant());
    }
}
