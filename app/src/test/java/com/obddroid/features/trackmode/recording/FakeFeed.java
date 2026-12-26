package com.obddroid.features.trackmode.recording;

/** A phone sensor that is only counted. While refused it throws, as GPS does without its permission. */
final class FakeFeed implements TelemetryRecorder.Feed {
    boolean refused;
    int starts;
    int stops;

    @Override
    public void start(TelemetryRecorder recorder) {
        if (refused) throw new SecurityException("invented: no permission");
        starts++;
    }

    @Override
    public void stop(TelemetryRecorder recorder) {
        stops++;
    }

    boolean isOn() {
        return starts > stops;
    }
}
