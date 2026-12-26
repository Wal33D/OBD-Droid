package com.obddroid.features.trackmode.recording;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.features.trackmode.detection.LapTimingManager;
import org.junit.After;
import org.junit.Test;

/** What Track Mode leaves running when its screen is opened, hidden and closed. */
public class ScreenRecordingTest {

    private final FakeFeed gps = new FakeFeed();
    private final FakeFeed motion = new FakeFeed();
    private final TelemetryRecorder recorder =
            new TelemetryRecorder(new LapTimingManager(), () -> null, Gearing.UNKNOWN, gps, motion);
    private final ScreenRecording screen = new ScreenRecording(recorder);

    @After
    public void stop() {
        recorder.stopRecording();
    }

    private static long recordingThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals(TelemetryRecorder.THREAD_NAME))
                .count();
    }

    private void assertRunning() {
        assertTrue(gps.isOn());
        assertTrue(motion.isOn());
        assertEquals(1, recordingThreads());
    }

    private void assertNothingRuns() throws InterruptedException {
        assertFalse("location updates", gps.isOn());
        assertFalse("motion sensors", motion.isOn());
        // The executor has ended by now; its thread may need a moment more to leave the list
        for (int i = 0; i < 100 && recordingThreads() > 0; i++) Thread.sleep(10);
        assertEquals("recording threads", 0, recordingThreads());
    }

    @Test
    public void openedAndClosedWithoutASessionLeavesNothingRunning() throws Exception {
        screen.onShown();
        assertRunning();

        screen.onHidden();
        screen.onClosed();
        assertNothingRuns();
    }

    @Test
    public void closedWithoutBeingHiddenFirstLeavesNothingRunning() throws Exception {
        screen.onShown();
        screen.onClosed();
        assertNothingRuns();
    }

    @Test
    public void outsideASessionTheRecorderRunsOnlyWhileTheScreenIsShown() throws Exception {
        screen.onShown();
        screen.onHidden();
        assertNothingRuns();

        screen.onShown();
        assertRunning();
    }

    @Test
    public void aSessionGoesOnWhileTheScreenIsHidden() throws Exception {
        screen.onShown();
        assertTrue(screen.startSession());
        screen.onHidden();
        assertRunning();

        screen.onClosed();
        assertNothingRuns();
    }

    @Test
    public void afterASessionTheScreenIsHiddenAsBefore() throws Exception {
        screen.onShown();
        screen.startSession();
        screen.endSession();
        assertNothingRuns();

        screen.onShown();
        screen.onHidden();
        assertNothingRuns();
    }

    @Test
    public void withoutGpsThereIsNoSessionToKeepRunning() throws Exception {
        gps.refused = true;
        screen.onShown();
        assertFalse(screen.startSession());

        screen.onHidden();
        assertNothingRuns();
    }
}
