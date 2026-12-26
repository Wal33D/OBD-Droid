package com.obddroid.link.decode;

/**
 * Metric to US customary conversion for display, CSV and MQTT (spec 6.3). Values are stored
 * in metric; conversion happens only on the way out. Factors from NIST SP 811.
 */
public final class Units {

    public enum UnitSystem {
        METRIC, IMPERIAL
    }

    /** A value with its unit. */
    public static final class Measurement {
        public final double value;
        public final String unit;

        Measurement(double value, String unit) {
            this.value = value;
            this.unit = unit;
        }

        @Override
        public String toString() {
            return value + " " + unit;
        }
    }

    public static final double KM_PER_MILE = 1.609344;
    public static final double M_PER_FOOT = 0.3048;
    public static final double KPA_PER_PSI = 6.894757;
    public static final double LB_PER_MIN_PER_G_PER_S = 0.132277;
    public static final double LITRES_PER_US_GALLON = 3.785411784;

    private Units() {
    }

    /**
     * Converts a metric value to the chosen system. Units without an imperial form (%, V, rpm,
     * Pa, ...) are returned unchanged.
     */
    public static Measurement convert(double value, String metricUnit, UnitSystem system) {
        if (system == UnitSystem.METRIC || metricUnit == null) {
            return new Measurement(value, metricUnit);
        }
        switch (metricUnit) {
            case "km":
                return new Measurement(value / KM_PER_MILE, "mi");
            case "km/h":
                return new Measurement(value / KM_PER_MILE, "mph");
            case "m":
                return new Measurement(value / M_PER_FOOT, "ft");
            case "°C":
                return new Measurement(value * 9.0 / 5.0 + 32.0, "°F");
            case "kPa":
                return new Measurement(value / KPA_PER_PSI, "psi");
            case "g/s":
                return new Measurement(value * LB_PER_MIN_PER_G_PER_S, "lb/min");
            case "L/h":
                return new Measurement(value / LITRES_PER_US_GALLON, "gal/h");
            default:
                return new Measurement(value, metricUnit);
        }
    }
}
