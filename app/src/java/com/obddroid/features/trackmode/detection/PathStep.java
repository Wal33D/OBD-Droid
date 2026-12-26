package com.obddroid.features.trackmode.detection;

/** The straight piece of path between two GPS fixes, with the time at each end in milliseconds. */
final class PathStep {
    final double fromLatitude;
    final double fromLongitude;
    final long fromTime;
    final double toLatitude;
    final double toLongitude;
    final long toTime;

    PathStep(double fromLatitude, double fromLongitude, long fromTime,
             double toLatitude, double toLongitude, long toTime) {
        this.fromLatitude = fromLatitude;
        this.fromLongitude = fromLongitude;
        this.fromTime = fromTime;
        this.toLatitude = toLatitude;
        this.toLongitude = toLongitude;
        this.toTime = toTime;
    }

    /** In meters. A step is short, so the ground is taken for flat. */
    double length() {
        double north = Math.toRadians(toLatitude - fromLatitude);
        double east = Math.toRadians(toLongitude - fromLongitude)
                * Math.cos(Math.toRadians((fromLatitude + toLatitude) / 2));
        return LineDetector.EARTH_RADIUS * Math.hypot(north, east);
    }

    /** The time at a fraction (0 to 1) of the way, at constant speed. */
    long timeAt(double fraction) {
        return fromTime + Math.round(fraction * (toTime - fromTime));
    }

    /** The part driven before the given time, or null if there is none. */
    PathStep until(long time) {
        if (time >= toTime) return this;
        if (time <= fromTime) return null;
        double f = fractionAt(time);
        return new PathStep(fromLatitude, fromLongitude, fromTime, latitudeAt(f), longitudeAt(f), time);
    }

    /** The part driven after the given time: all of it if the time is before the step. */
    PathStep after(long time) {
        if (time <= fromTime) return this;
        double f = time >= toTime ? 1 : fractionAt(time);
        return new PathStep(latitudeAt(f), longitudeAt(f), Math.min(time, toTime),
                toLatitude, toLongitude, toTime);
    }

    private double fractionAt(long time) {
        return (time - fromTime) / (double) (toTime - fromTime);
    }

    private double latitudeAt(double fraction) {
        return fromLatitude + fraction * (toLatitude - fromLatitude);
    }

    private double longitudeAt(double fraction) {
        return fromLongitude + fraction * (toLongitude - fromLongitude);
    }
}
