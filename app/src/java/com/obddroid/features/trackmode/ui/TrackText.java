package com.obddroid.features.trackmode.ui;

import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.link.decode.Units;

import java.util.Locale;

/**
 * Speeds and distances as Track Mode writes them, in the units of the Units setting. Sessions, laps and
 * telemetry stay in km/h and meters.
 */
public final class TrackText {

    private TrackText() {
    }

    /** The speed in the chosen unit; null (no reading) stays null. */
    public static Float speed(Float kmh, Units.UnitSystem system) {
        return kmh == null ? null : (float) Units.convert(kmh, "km/h", system).value;
    }

    public static String speedUnit(Units.UnitSystem system) {
        return Units.convert(0, "km/h", system).unit;
    }

    /** The end of the speed gauge's scale: 200 km/h or 125 mph. */
    public static float gaugeMax(Units.UnitSystem system) {
        return system == Units.UnitSystem.IMPERIAL ? 125f : 200f;
    }

    /** "2.24 mi" or "3.60 km". */
    public static String distance(double meters, Units.UnitSystem system) {
        Units.Measurement m = Units.convert(meters / 1000.0, "km", system);
        return String.format(Locale.getDefault(), "%.2f %s", m.value, m.unit);
    }

    /** The dialog at the end of a session. */
    public static String sessionSummary(TrackSession session, Units.UnitSystem system) {
        Units.Measurement maxSpeed = Units.convert(session.getMaxSpeed(), "km/h", system);
        return String.format(Locale.getDefault(),
                "Session Complete!\n\n" +
                "Type: %s\n" +
                "Duration: %s\n" +
                "Total Laps: %d\n" +
                "Valid Laps: %d\n" +
                "Best Lap: %s\n" +
                "Max Speed: %.1f %s\n" +
                "Total Distance: %s",
                session.getSessionType().getDisplayName(),
                session.getFormattedDuration(),
                session.getTotalLaps(),
                session.getValidLaps(),
                LapTime.formatTime(session.getBestLapTime()),
                maxSpeed.value, maxSpeed.unit,
                distance(session.getTotalDistance(), system));
    }
}
