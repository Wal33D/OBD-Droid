package com.obddroid.features.trackmode.detection;

import com.obddroid.features.trackmode.data.Track;

/**
 * Tells when the driven path passes one timing line (the finish line or a sector line).
 *
 * <p>A pass is a crossing of the line itself. If the path only comes within the detection radius of
 * the line, because GPS put the car beside it, the nearest point counts instead, once the car has
 * left. Either way a visit to the line counts once.
 *
 * <p>All distances are in metres on a flat plane round the line.
 */
final class LineDetector {
    static final long NO_PASS = Long.MIN_VALUE;

    private static final double EARTH_RADIUS = 6371000.0;
    // Sine of the angle below which path and line are taken for parallel. It has no unit, so it
    // holds for a short step and a short line too.
    private static final double PARALLEL_LIMIT = 1e-9;
    // The car has left at this many radii: wider than the way in, so that GPS noise at the edge
    // of the radius is not a second visit.
    private static final double LEAVE_FACTOR = 2.0;

    private final double originLatitude;
    private final double originLongitude;
    private final double metresPerDegreeLatitude;
    private final double metresPerDegreeLongitude;
    private final double lineX;
    private final double lineY;
    private final double radius;

    private boolean counted;
    private double nearestDistance = Double.POSITIVE_INFINITY;
    private long nearestTime;

    /** A line without an end is a point: only the radius counts. */
    LineDetector(Track.TrackPoint start, Track.TrackPoint end, double radius) {
        originLatitude = start.latitude;
        originLongitude = start.longitude;
        metresPerDegreeLatitude = Math.toRadians(EARTH_RADIUS);
        metresPerDegreeLongitude = metresPerDegreeLatitude * Math.cos(Math.toRadians(originLatitude));
        lineX = end == null ? 0 : x(end.longitude);
        lineY = end == null ? 0 : y(end.latitude);
        this.radius = radius;
    }

    /** Takes the next piece of path. Returns the time of the pass that it settles, or NO_PASS. */
    long advance(PathStep step) {
        double fromX = x(step.fromLongitude);
        double fromY = y(step.fromLatitude);
        double stepX = x(step.toLongitude) - fromX;
        double stepY = y(step.toLatitude) - fromY;

        long pass = NO_PASS;
        if (!counted) {
            double crossing = crossing(fromX, fromY, stepX, stepY);
            if (!Double.isNaN(crossing)) {
                counted = true;
                pass = step.timeAt(crossing);
            } else {
                noteNearest(step, fromX, fromY, stepX, stepY);
            }
        }

        if (distanceToLine(fromX + stepX, fromY + stepY) > radius * LEAVE_FACTOR) {
            if (!counted && nearestDistance <= radius) {
                pass = nearestTime;
            }
            counted = false;
            nearestDistance = Double.POSITIVE_INFINITY;
        }
        return pass;
    }

    /** How far along the step (above 0, up to 1) it crosses the line, or NaN. */
    private double crossing(double fromX, double fromY, double stepX, double stepY) {
        double denominator = stepX * lineY - stepY * lineX;
        double limit = PARALLEL_LIMIT * Math.hypot(stepX, stepY) * Math.hypot(lineX, lineY);
        if (Math.abs(denominator) <= limit) return Double.NaN;

        double alongStep = (fromY * lineX - fromX * lineY) / denominator;
        double alongLine = (fromY * stepX - fromX * stepY) / denominator;
        boolean crosses = alongStep > 0 && alongStep <= 1 && alongLine >= 0 && alongLine <= 1;
        return crosses ? alongStep : Double.NaN;
    }

    /** Two pieces that do not cross are nearest at an end of one of them. */
    private void noteNearest(PathStep step, double fromX, double fromY, double stepX, double stepY) {
        double[] fractions = {
            0,
            1,
            nearestFraction(0, 0, fromX, fromY, stepX, stepY),
            nearestFraction(lineX, lineY, fromX, fromY, stepX, stepY)
        };
        for (double fraction : fractions) {
            double distance = distanceToLine(fromX + fraction * stepX, fromY + fraction * stepY);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestTime = step.timeAt(fraction);
            }
        }
    }

    private double distanceToLine(double px, double py) {
        double fraction = nearestFraction(px, py, 0, 0, lineX, lineY);
        return Math.hypot(px - fraction * lineX, py - fraction * lineY);
    }

    /** Where on the piece from (ax, ay) along (dx, dy) the point is nearest, 0 to 1. */
    private static double nearestFraction(double px, double py,
                                          double ax, double ay, double dx, double dy) {
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared == 0) return 0;
        double fraction = ((px - ax) * dx + (py - ay) * dy) / lengthSquared;
        return Math.min(1, Math.max(0, fraction));
    }

    private double x(double longitude) {
        return (longitude - originLongitude) * metresPerDegreeLongitude;
    }

    private double y(double latitude) {
        return (latitude - originLatitude) * metresPerDegreeLatitude;
    }
}
