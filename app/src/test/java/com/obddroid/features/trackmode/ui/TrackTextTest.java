package com.obddroid.features.trackmode.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.link.decode.Units;

import org.junit.Test;

import java.util.Locale;

/** obd-gneu: Track Mode writes speeds and distances in the units of the Units setting. */
public class TrackTextTest {

    private static final Units.UnitSystem METRIC = Units.UnitSystem.METRIC;
    private static final Units.UnitSystem IMPERIAL = Units.UnitSystem.IMPERIAL;

    @Test
    public void speedIsInTheChosenUnit() {
        assertEquals("100", ReadingText.of(TrackText.speed(100f, METRIC), 0));
        assertEquals("km/h", TrackText.speedUnit(METRIC));
        assertEquals("62", ReadingText.of(TrackText.speed(100f, IMPERIAL), 0));
        assertEquals("mph", TrackText.speedUnit(IMPERIAL));
        assertNull("no reading stays none", TrackText.speed(null, IMPERIAL));
    }

    @Test
    public void gaugeReachesTheSameSpeedInBothUnits() {
        assertEquals(200f, TrackText.gaugeMax(METRIC), 0f);
        assertTrue(TrackText.gaugeMax(IMPERIAL) >= TrackText.speed(200f, IMPERIAL));
    }

    @Test
    public void sessionSummaryIsInTheChosenUnits() {
        TrackSession session = new TrackSession();
        session.setSessionType(TrackSession.SessionType.PRACTICE);
        session.setMaxSpeed(200f);
        session.setTotalDistance(16093.44);

        String metric = TrackText.sessionSummary(session, METRIC);
        assertTrue(metric, metric.contains(String.format(Locale.getDefault(), "Max Speed: %.1f km/h\n", 200f)));
        assertTrue(metric, metric.endsWith(String.format(Locale.getDefault(), "Total Distance: %.2f km", 16.09f)));

        String imperial = TrackText.sessionSummary(session, IMPERIAL);
        assertTrue(imperial, imperial.contains(String.format(Locale.getDefault(), "Max Speed: %.1f mph\n", 124.3f)));
        assertTrue(imperial, imperial.endsWith(String.format(Locale.getDefault(), "Total Distance: %.2f mi", 10f)));
    }
}
