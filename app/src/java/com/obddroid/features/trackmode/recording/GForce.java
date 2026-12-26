package com.obddroid.features.trackmode.recording;

/**
 * What the car's movement does to the phone, in G along the axes of the car, however far the phone
 * is tilted in its mount. The screen is taken to face the back of the car, or the roof if the phone
 * lies flat with its top edge to the front.
 */
public final class GForce {

    private static final float G = 9.81f; // m/s^2
    // Part of gravity along the screen, above which it tells which edge of the phone is up
    private static final double TILTED = 0.3;

    /** Positive to the right. */
    public final float lateral;
    /** Positive forward: braking is negative. */
    public final float longitudinal;
    /** Positive up; without gravity. */
    public final float vertical;

    private GForce(double lateral, double longitudinal, double vertical) {
        this.lateral = (float) lateral;
        this.longitudinal = (float) longitudinal;
        this.vertical = (float) vertical;
    }

    /**
     * @param acceleration of the accelerometer, which includes gravity, in m/s^2
     * @param gravity of the gravity sensor, in m/s^2
     * @return null when one of them is missing: which way is down is not known then
     */
    static GForce of(float[] acceleration, float[] gravity) {
        if (acceleration == null || gravity == null) return null;
        double weight = Math.sqrt(dot(gravity, gravity[0], gravity[1], gravity[2]));
        if (weight == 0) return null;

        // Up, on the axes of the phone: x to its right edge, y to its top edge, z out of the screen
        double upX = gravity[0] / weight;
        double upY = gravity[1] / weight;
        double upZ = gravity[2] / weight;

        // The edge that is up, and from it the one on the right as seen by who looks at the screen
        double tilt = Math.hypot(upX, upY);
        double edgeX = tilt > TILTED ? upX / tilt : 0;
        double edgeY = tilt > TILTED ? upY / tilt : 1;
        double slope = edgeY * upX - edgeX * upY;
        double rightX = edgeY - slope * upX;
        double rightY = -edgeX - slope * upY;
        double rightZ = -slope * upZ;
        double length = Math.sqrt(rightX * rightX + rightY * rightY + rightZ * rightZ);
        rightX /= length;
        rightY /= length;
        rightZ /= length;

        double forwardX = upY * rightZ - upZ * rightY;
        double forwardY = upZ * rightX - upX * rightZ;
        double forwardZ = upX * rightY - upY * rightX;

        return new GForce(
                dot(acceleration, rightX, rightY, rightZ) / G,
                dot(acceleration, forwardX, forwardY, forwardZ) / G,
                (dot(acceleration, upX, upY, upZ) - weight) / G);
    }

    private static double dot(float[] a, double x, double y, double z) {
        return a[0] * x + a[1] * y + a[2] * z;
    }
}
