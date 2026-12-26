package com.obddroid.utils;

import com.obddroid.link.decode.Units;

import java.util.regex.Pattern;

/**
 * The text of a decoded vehicle's top speed, wheelbase and curb weight in the units the user chose. The
 * decoder gives US units: they are shown as decoded under IMPERIAL, converted and rounded to a whole number
 * under METRIC. Text that is not a number ("Requires internet") is shown as it is, without a unit.
 */
public final class VehicleMeasures {

    private static final double MM_PER_INCH = 25.4;
    private static final double KG_PER_POUND = 0.45359237;

    private static final Pattern NUMBER = Pattern.compile("[0-9]+(\\.[0-9]+)?");

    private VehicleMeasures() {
    }

    /** "100 mph" or "161 km/h"; null or empty when it was not decoded. */
    public static String topSpeed(VehicleData data, Units.UnitSystem system) {
        return text(data.topSpeed, " mph", Units.KM_PER_MILE, " km/h", system);
    }

    /** "110.2 inches" or "2799 mm"; null or empty when it was not decoded. */
    public static String wheelbase(VehicleData data, Units.UnitSystem system) {
        return text(data.wheelBase, " inches", MM_PER_INCH, " mm", system);
    }

    /** "3500 lbs" or "1588 kg"; null or empty when it was not decoded. */
    public static String curbWeight(VehicleData data, Units.UnitSystem system) {
        return text(data.curbWeight, " lbs", KG_PER_POUND, " kg", system);
    }

    private static String text(String value, String usUnit, double metricPerUs, String metricUnit,
            Units.UnitSystem system) {
        if (value == null || !NUMBER.matcher(value.trim()).matches()) {
            return value;
        }
        if (system == Units.UnitSystem.IMPERIAL) {
            return value + usUnit;
        }
        return Math.round(Double.parseDouble(value.trim()) * metricPerUs) + metricUnit;
    }
}
