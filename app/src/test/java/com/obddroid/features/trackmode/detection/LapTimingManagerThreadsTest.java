package com.obddroid.features.trackmode.detection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.location.Location;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackSession;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;

/** The recorder's thread adds points while the main thread completes laps. Invented track and drive. */
public class LapTimingManagerThreadsTest {

    private static final int LAPS = 300;

    /** android.jar's Location is a stub in unit tests: this one has a position. */
    private static final class Fix extends Location {
        private final double longitude;

        Fix(double longitude) {
            super("test");
            this.longitude = longitude;
        }

        @Override
        public double getLatitude() {
            return 0;
        }

        @Override
        public double getLongitude() {
            return longitude;
        }
    }

    private final LapTimingManager manager = new LapTimingManager();
    private double side = -0.5;

    private static Track track() {
        Track track = new Track("Invented Ring", "Nowhere");
        track.setFinishLine(new Track.TrackPoint(-1, 0));
        track.setFinishLineEnd(new Track.TrackPoint(1, 0));
        return track;
    }

    private static TrackSession session() {
        TrackSession session = new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);
        session.startSession();
        return session;
    }

    /** One fix on the other side of the finish line. */
    private void crossTheLine() {
        side = -side;
        manager.onLocationUpdate(new Fix(side));
    }

    @After
    public void stop() {
        manager.stopSession();
    }

    @Test
    public void pointsAddedWhileLapsAreCompletedNeitherThrowNorGetLost() throws Exception {
        TrackSession session = session();
        manager.startSession(track(), session);
        manager.onLocationUpdate(new Fix(side));
        crossTheLine();
        assertTrue(manager.isLapInProgress());

        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> writerError = new AtomicReference<>();
        long[] written = new long[1];
        Thread writer = new Thread(() -> {
            try {
                while (!stop.get()) {
                    manager.addTelemetryPoint(new LapTime.TelemetryPoint(written[0], 0, 0));
                    written[0]++;
                    if (written[0] % 20 == 0) Thread.yield();
                }
            } catch (Throwable e) {
                writerError.set(e);
            }
        });

        List<Integer> sizesAtTheLine = new ArrayList<>();
        writer.start();
        try {
            for (int i = 0; i < LAPS; i++) {
                LapTime lap = manager.getCurrentLap();
                long giveUp = System.nanoTime() + 5_000_000_000L;
                while (lap.getTelemetryPoints().size() < 50 && System.nanoTime() < giveUp) {
                    Thread.yield();
                }
                crossTheLine();
                sizesAtTheLine.add(lap.getTelemetryPoints().size());
            }
        } finally {
            stop.set(true);
            writer.join();
        }

        assertNull("the recorder's thread failed", writerError.get());
        assertEquals(LAPS, session.getLaps().size());

        List<LapTime> laps = new ArrayList<>(session.getLaps());
        for (int i = 0; i < LAPS; i++) {
            assertEquals("a point reached lap " + (i + 1) + " after its summary",
                    (int) sizesAtTheLine.get(i), laps.get(i).getTelemetryPoints().size());
        }

        laps.add(manager.getCurrentLap());
        Set<Long> kept = new HashSet<>();
        for (LapTime lap : laps) {
            for (LapTime.TelemetryPoint point : lap.getTelemetryPoints()) {
                assertTrue("point " + point.timestamp + " is in two laps", kept.add(point.timestamp));
            }
        }
        assertEquals("points lost", written[0], kept.size());
    }

    @Test
    public void theUnfinishedLapOfOneSessionIsNotCarriedIntoTheNext() {
        manager.startSession(track(), session());
        manager.onLocationUpdate(new Fix(side));
        crossTheLine();
        manager.stopSession();

        TrackSession second = session();
        manager.startSession(track(), second);

        assertFalse(manager.isLapInProgress());
        assertNull(manager.getCurrentLap());
        crossTheLine();
        assertEquals(0, second.getLaps().size());
    }
}
