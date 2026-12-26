package com.obddroid.features.trackmode.recording;

/**
 * The gearing of a car, which tells the gear from road speed and engine speed. It differs from car to
 * car, so without the figures of this car ({@link #UNKNOWN}) there is no gear to show or record.
 */
public final class Gearing {

    /** The app has no ratios for the car. */
    public static final Gearing UNKNOWN = new Gearing(0, 0);

    // Neighboring gears are about 15 % or more apart. Further off than this from every gear, the
    // clutch is open or slips.
    private static final double TOLERANCE = 0.07;

    private final double finalDrive;
    private final double wheelCircumference; // meters
    private final double[] gearRatios;

    /** @param gearRatios engine turns per turn of the gearbox output, first gear first */
    public Gearing(double finalDrive, double tireRadiusMeters, double... gearRatios) {
        this.finalDrive = finalDrive;
        this.wheelCircumference = 2 * Math.PI * tireRadiusMeters;
        this.gearRatios = gearRatios.clone();
    }

    /** The gear, from 1, or null: no ratios, no reading, the car stands, or no gear fits. */
    public Integer gearAt(Float speedKmh, Float rpm) {
        if (speedKmh == null || rpm == null || speedKmh <= 0 || rpm <= 0) return null;

        double wheelRpm = speedKmh * 1000 / 60 / wheelCircumference;
        Integer nearest = null;
        double smallestError = TOLERANCE;
        for (int i = 0; i < gearRatios.length; i++) {
            double error = Math.abs(rpm / (wheelRpm * finalDrive * gearRatios[i]) - 1);
            if (error <= smallestError) {
                smallestError = error;
                nearest = i + 1;
            }
        }
        return nearest;
    }
}
