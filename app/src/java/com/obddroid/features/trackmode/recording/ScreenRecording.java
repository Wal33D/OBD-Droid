package com.obddroid.features.trackmode.recording;

/**
 * Decides when the recorder runs for the Track Mode screen: while the screen is shown, for the map
 * and the gauges, and during a session also while it is hidden. Once the screen is closed nothing
 * is left running. Main thread only.
 */
public class ScreenRecording {
    private final TelemetryRecorder recorder;
    private boolean isSessionActive = false;

    public ScreenRecording(TelemetryRecorder recorder) {
        this.recorder = recorder;
    }

    /** The screen is shown. */
    public void onShown() {
        recorder.startRecording();
    }

    /** The screen is hidden, but may come back. */
    public void onHidden() {
        if (!isSessionActive) recorder.stopRecording();
    }

    /** The screen is closed for good. */
    public void onClosed() {
        endSession();
    }

    /**
     * Keep the recorder running until the session ends.
     *
     * @return false when GPS is not available: no lap could be timed, so there is no session
     */
    public boolean startSession() {
        isSessionActive = recorder.startRecording();
        return isSessionActive;
    }

    /** The session is over; the recorder stops. */
    public void endSession() {
        isSessionActive = false;
        recorder.stopRecording();
    }
}
