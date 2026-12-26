package com.obddroid.features.fueleconomy.data;

import com.obddroid.link.decode.Units;

/**
 * The fuel economy feature's units for the Units setting. The feature calculates and stores in mph,
 * miles, US gallons and MPG whatever the setting says; this class converts where text is made and
 * takes typed amounts back to the stored units. NaN (nothing to show) stays NaN.
 */
public enum FuelUnits {

    METRIC, IMPERIAL;

    private static final double KM_PER_MILE = Units.KM_PER_MILE;
    private static final double LITERS_PER_GALLON = Units.LITRES_PER_US_GALLON;
    /** L/100 km = this / MPG. */
    private static final double L_PER_100_KM_AT_1_MPG = 100 * LITERS_PER_GALLON / KM_PER_MILE;

    public static FuelUnits of(Units.UnitSystem system) {
        return system == Units.UnitSystem.IMPERIAL ? IMPERIAL : METRIC;
    }

    /** MPG, or L/100 km; no L/100 km (NaN) for 0 MPG, which stands for no readings. */
    public float economy(float mpg) {
        if (this == IMPERIAL) {
            return mpg;
        }
        return mpg > 0 ? (float) (L_PER_100_KM_AT_1_MPG / mpg) : Float.NaN;
    }

    public String economyUnit() {
        return this == IMPERIAL ? "MPG" : "L/100 km";
    }

    public float distance(float miles) {
        return this == IMPERIAL ? miles : (float) (miles * KM_PER_MILE);
    }

    public String distanceUnit() {
        return this == IMPERIAL ? "mi" : "km";
    }

    /** A typed distance in miles. */
    public float toMiles(float distance) {
        return this == IMPERIAL ? distance : (float) (distance / KM_PER_MILE);
    }

    public float speed(float mph) {
        return this == IMPERIAL ? mph : (float) (mph * KM_PER_MILE);
    }

    public String speedUnit() {
        return this == IMPERIAL ? "mph" : "km/h";
    }

    /** An amount of fuel, or an amount of fuel per hour. */
    public float volume(float gallons) {
        return this == IMPERIAL ? gallons : (float) (gallons * LITERS_PER_GALLON);
    }

    public String volumeUnit() {
        return this == IMPERIAL ? "gal" : "L";
    }

    /** The volume unit in a sentence. */
    public String volumeName() {
        return this == IMPERIAL ? "gallons" : "liters";
    }

    /** A typed amount of fuel in US gallons. */
    public float toGallons(float volume) {
        return this == IMPERIAL ? volume : (float) (volume / LITERS_PER_GALLON);
    }

    public String flowUnit() {
        return volumeUnit() + "/h";
    }
}
