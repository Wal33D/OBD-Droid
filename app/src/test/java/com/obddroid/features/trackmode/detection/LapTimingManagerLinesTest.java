package com.obddroid.features.trackmode.detection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.location.Location;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackSession;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.After;
import org.junit.Test;

/**
 * Finish line and sector lines at one GPS fix a second. The drives and the ring are invented; the
 * finish line of the passes is the built-in one of Laguna Seca.
 */
public class LapTimingManagerLinesTest {

    private static final double METRES_PER_DEGREE = Math.toRadians(6371000.0);
    private static final int PASSES = 1000;
    // Rounding to a millisecond at each end of a time, and the flat plane
    private static final long TIME_ERROR = 5;

    /** android.jar's Location is a stub in unit tests: this one has a position, a speed and a time. */
    private static final class Fix extends Location {
        private final double latitude;
        private final double longitude;
        private final double kmh;
        private final long nanos;

        Fix(double latitude, double longitude, double kmh, long nanos) {
            super("test");
            this.latitude = latitude;
            this.longitude = longitude;
            this.kmh = kmh;
            this.nanos = nanos;
        }

        @Override
        public double getLatitude() {
            return latitude;
        }

        @Override
        public double getLongitude() {
            return longitude;
        }

        @Override
        public boolean hasSpeed() {
            return true;
        }

        @Override
        public float getSpeed() {
            return (float) (kmh / 3.6);
        }

        @Override
        public long getElapsedRealtimeNanos() {
            return nanos;
        }
    }

    private static final class FakeClock implements LapTimingManager.Clock {
        private static final long BOOT = 1_700_000_000_000L;
        volatile double millis;

        @Override
        public long wallMillis() {
            return BOOT + Math.round(millis);
        }

        @Override
        public long elapsedNanos() {
            return Math.round(millis * 1e6);
        }
    }

    private final Random random = new Random(4);
    private final FakeClock clock = new FakeClock();
    private final LapTimingManager manager = new LapTimingManager(clock);
    private final TrackSession session =
            new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);

    // The plane on which a test drives: metres east and north of this point
    private double originLatitude = 36.584506;
    private double originLongitude = -121.753340;
    private double now = 10_000; // when the car is where the test says, in milliseconds

    @After
    public void stop() {
        manager.stopSession();
    }

    private Track.TrackPoint point(double east, double north) {
        return new Track.TrackPoint(originLatitude + north / METRES_PER_DEGREE,
                originLongitude + east / metresPerDegreeEast());
    }

    private double metresPerDegreeEast() {
        return METRES_PER_DEGREE * Math.cos(Math.toRadians(originLatitude));
    }

    /** The car is here now; the fix reaches the app a little later. */
    private void fix(double east, double north, double kmh) {
        Track.TrackPoint point = point(east, north);
        clock.millis = now + random.nextInt(300);
        manager.onLocationUpdate(
                new Fix(point.latitude, point.longitude, kmh, Math.round(now * 1e6)));
    }

    private static Track lagunaSecaLine() {
        Track track = new Track("Line of Laguna Seca", "USA");
        track.setFinishLine(new Track.TrackPoint(36.584506, -121.753340));
        track.setFinishLineEnd(new Track.TrackPoint(36.584450, -121.753250));
        return track;
    }

    /**
     * Drives straight past the finish line and back round it, far away.
     *
     * @param offset where the path meets the line: 0 at its start, 1 at its end
     * @return when the car was at the line
     */
    private double pass(double kmh, double offset, double angle) {
        double lineEast = 0.000090 * metresPerDegreeEast();
        double lineNorth = -0.000056 * METRES_PER_DEGREE;
        double heading = Math.atan2(lineNorth, lineEast) + Math.PI / 2 + angle;
        double east = Math.cos(heading);
        double north = Math.sin(heading);
        double metresPerFix = kmh / 3.6;

        double start = now;
        double along = -300 - random.nextDouble() * metresPerFix;
        double atLine = start - along / metresPerFix * 1000;
        for (; along < 300; along += metresPerFix) {
            fix(offset * lineEast + along * east, offset * lineNorth + along * north, kmh);
            now += 1000;
        }
        now += 20_000;
        fix(300 * east + 800 * north, 300 * north - 800 * east, kmh);
        now += 20_000;
        fix(-300 * east + 800 * north, -300 * north - 800 * east, kmh);
        now += 20_000;
        return atLine;
    }

    private void assertLaps(List<Double> linePasses, long tolerance) {
        List<LapTime> laps = session.getLaps();
        assertEquals("laps completed", linePasses.size() - 1, laps.size());
        for (int i = 0; i < laps.size(); i++) {
            LapTime lap = laps.get(i);
            assertTrue(lap.isValid());
            assertEquals("start of lap " + (i + 1),
                    FakeClock.BOOT + linePasses.get(i), lap.getStartTime(), tolerance);
            assertEquals("time of lap " + (i + 1),
                    linePasses.get(i + 1) - linePasses.get(i), lap.getLapTime(), 2 * tolerance);
        }
    }

    @Test
    public void everyPassOverTheLineCountsOnceAtTheTimeOfTheCrossing() {
        manager.startSession(lagunaSecaLine(), session);
        List<Double> passes = new ArrayList<>();
        for (int i = 0; i < PASSES; i++) {
            double kmh = 60 + 240 * random.nextDouble();
            double offset = 0.02 + 0.96 * random.nextDouble();
            passes.add(pass(kmh, offset, Math.toRadians(-40 + 80 * random.nextDouble())));
        }
        assertLaps(passes, TIME_ERROR);
    }

    @Test
    public void aPassJustBesideTheLineCountsOnceToo() {
        manager.startSession(lagunaSecaLine(), session);
        List<Double> passes = new ArrayList<>();
        for (int i = 0; i < PASSES; i++) {
            double kmh = 10 + 290 * random.nextDouble();
            double beside = 0.05 + random.nextDouble(); // up to 11 m, as GPS may put it
            passes.add(pass(kmh, random.nextBoolean() ? -beside : 1 + beside, 0));
        }
        assertLaps(passes, TIME_ERROR);
    }

    @Test
    public void noisyFixesRoundTheLineAreOnePass() {
        manager.startSession(lagunaSecaLine(), session);
        for (int i = 0; i < 100; i++) {
            // Walking pace, along the normal of the line, each fix up to 3 m out
            for (double along = -60; along < 60; along += 2) {
                double noise = 6 * random.nextDouble() - 3;
                fix(4 + 0.61 * (along + noise), -3 + 0.79 * (along + noise), 7);
                now += 1000;
            }
            assertEquals("passes", i, session.getLaps().size());
            now += 20_000;
            fix(800, -600, 60);
            now += 20_000;
            fix(700, -900, 60);
            now += 20_000;
        }
    }

    /** 1000 m by 600 m, driven counterclockwise, with a 10 m line across the middle of three sides. */
    private Track ring() {
        Track track = new Track("Invented Ring", "Nowhere");
        track.setFinishLine(point(500, -5));
        track.setFinishLineEnd(point(500, 5));
        track.setSectors(Arrays.asList(
                new Track.SectorLine("Sector 1", point(995, 300), point(1005, 300)),
                new Track.SectorLine("Sector 2", point(500, 595), point(500, 605))));
        return track;
    }

    private void fixOnRing(double driven, double kmh) {
        double at = driven % 3200;
        if (at < 1000) {
            fix(at, 0, kmh);
        } else if (at < 1600) {
            fix(1000, at - 1000, kmh);
        } else if (at < 2600) {
            fix(1000 - (at - 1600), 600, kmh);
        } else {
            fix(0, 600 - (at - 2600), kmh);
        }
    }

    @Test
    public void aSectorCompletesAtItsLineAndNotBefore() {
        Track track = ring();
        double[] linesAt = {500, 1300, 2100}; // finish, sector 1, sector 2: metres from the corner

        for (int kmh = 60; kmh <= 300; kmh += 10) {
            TrackSession drive = new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST);
            manager.startSession(track, drive);
            double metresPerFix = kmh / 3.6;
            double first = random.nextDouble() * 400;
            double start = now;

            for (double driven = first; driven < 5 * 3200; driven += metresPerFix) {
                fixOnRing(driven, kmh);
                now += 1000;

                int lap = (int) Math.floor((driven - linesAt[0]) / 3200);
                assertEquals(kmh + " km/h, lap in progress at " + driven + " m",
                        lap >= 0, manager.isLapInProgress());
                if (lap < 0) continue;

                double inLap = driven - lap * 3200;
                int passed = inLap > linesAt[2] ? 2 : inLap > linesAt[1] ? 1 : 0;
                LapTime current = manager.getCurrentLap();
                assertEquals(lap + 1, current.getLapNumber());
                assertEquals(kmh + " km/h, sectors completed at " + driven + " m",
                        passed, current.getSectorTimes().size());
                double lapStart = start + (linesAt[0] + lap * 3200 - first) / metresPerFix * 1000;
                assertEquals(FakeClock.BOOT + lapStart, current.getStartTime(), TIME_ERROR);
                for (int sector = 0; sector < passed; sector++) {
                    assertEquals(kmh + " km/h, time of sector " + (sector + 1),
                            800 / metresPerFix * 1000, current.getSectorTime(sector), 2 * TIME_ERROR);
                }
            }
            manager.stopSession();
        }
    }

    @Test
    public void oneStepMayPassSeveralLines() {
        Track track = ring();
        track.setSectors(Arrays.asList(
                new Track.SectorLine("Sector 1", point(530, -5), point(530, 5)),
                new Track.SectorLine("Sector 2", point(560, -5), point(560, 5))));
        manager.startSession(track, session);

        fix(490, 0, 360);
        now += 1000;
        fix(590, 0, 360);

        LapTime lap = manager.getCurrentLap();
        assertEquals(FakeClock.BOOT + now - 900, lap.getStartTime(), TIME_ERROR);
        assertEquals(2, lap.getSectorTimes().size());
        assertEquals(300, lap.getSectorTime(0), TIME_ERROR);
        assertEquals(300, lap.getSectorTime(1), TIME_ERROR);
    }

    @Test
    public void aWaitInFrontOfTheLineIsNotPartOfTheLap() {
        manager.startSession(ring(), session);
        fix(490, 0, 20);
        for (int i = 0; i < 60; i++) {
            now += 1000;
            fix(492, 0, 0);
        }
        double leaves = now;
        now += 1000;
        fix(510, 0, 60);

        long start = manager.getCurrentLap().getStartTime() - FakeClock.BOOT;
        assertTrue("lap starts " + (leaves - start) + " ms before the car", start >= leaves);
        assertTrue(start <= now);
    }

    @Test
    public void theLastFixOfOneSessionIsNotJoinedToTheFirstOfTheNext() {
        manager.startSession(ring(), session);
        fix(400, 0, 60);
        manager.stopSession();

        manager.startSession(ring(), new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST));
        now += 3_600_000;
        fix(600, 0, 60);

        assertFalse(manager.isLapInProgress());
    }

    @Test
    public void aFinishLineWithoutAnEndCountsByItsRadius() {
        Track track = ring();
        track.setFinishLineEnd(null);
        manager.startSession(track, session);

        fix(450, 0, 300);
        now += 1000;
        fix(550, 0, 300);

        assertEquals(FakeClock.BOOT + now - 500, manager.getCurrentLap().getStartTime(), TIME_ERROR);
    }

    /** Drives on round the ring from one place to another, ten fixes a second. Returns where it ends. */
    private double driveOnRing(double from, double to, double kmh) {
        double driven = from;
        for (; driven < to; driven += kmh / 36) {
            fixOnRing(driven, kmh);
            now += 100;
        }
        return driven;
    }

    // Corners are cut by up to 2 m between two fixes
    private static final long DELTA_ERROR = 300;

    @Test
    public void theDeltaIsTheTimeLostToTheBestLapAtTheSameDistance() {
        Track track = ring();
        track.setLength(3200);
        manager.startSession(track, session);
        double line = 500;

        // The best lap: a slow half and a fast half
        double at = driveOnRing(line - 100, line + 1600, 100);
        at = driveOnRing(at, line + 3200 + 1, 200);
        assertEquals(1, session.getLaps().size());

        // Now the slow half is driven at 90 km/h
        for (double to = 200; to <= 1600; to += 200) {
            at = driveOnRing(at, line + 3200 + to, 90);
            double driven = at - 90 / 36.0 - line - 3200;
            double lost = driven / (90 / 3.6) - driven / (100 / 3.6);
            assertEquals("delta after " + to + " m", lost * 1000, manager.getDeltaTime(), DELTA_ERROR);
        }
        long lostInSlowHalf = manager.getDeltaTime();

        // As fast as the best lap from here: nothing more is lost
        for (double to = 1800; to <= 3000; to += 200) {
            at = driveOnRing(at, line + 3200 + to, 200);
            assertEquals("delta after " + to + " m",
                    lostInSlowHalf, manager.getDeltaTime(), DELTA_ERROR);
        }
        assertEquals(session.getBestLap().getLapTime() + manager.getDeltaTime(),
                manager.getPredictedLapTime());

        // Standing still loses time too
        long before = manager.getDeltaTime();
        now += 10_000;
        fixOnRing(at, 0);
        assertEquals(before + 10_000, manager.getDeltaTime(), DELTA_ERROR);
    }

    /** Keeps what the screen is told about the time of the lap. */
    private static final class Screen implements LapTimingManager.LapTimingListener {
        final List<long[]> updates = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void onLapTimeUpdate(long currentLapTime, long predictedTotal, long delta) {
            updates.add(new long[] {currentLapTime, predictedTotal, delta});
        }

        @Override public void onLapStarted(int lapNumber) { }
        @Override public void onLapCompleted(LapTime lap) { }
        @Override public void onSectorCompleted(int sector, long sectorTime) { }
        @Override public void onFinishLineApproaching(double distanceMeters) { }
        @Override public void onLapInvalidated(String reason) { }
    }

    @Test
    public void theTimeOfTheFirstLapRunsThoughThereIsNoBestLap() throws Exception {
        LapTimingManager timing = new LapTimingManager(clock, Runnable::run);
        Screen screen = new Screen();
        timing.addListener(screen);
        timing.startSession(ring(), session);
        try {
            clock.millis = now;
            timing.onLocationUpdate(fixAt(400, now));
            assertEquals("before the first lap", 0, screen.updates.size());

            clock.millis = now + 1000;
            timing.onLocationUpdate(fixAt(600, now + 1000));
            assertTrue(timing.isLapInProgress());
            assertFalse("no update with the fix", screen.updates.isEmpty());
            assertUpdate(500, screen.updates.get(screen.updates.size() - 1));

            // Between two fixes the timing thread goes on
            clock.millis = now + 21_000;
            screen.updates.clear();
            long giveUp = System.nanoTime() + 5_000_000_000L;
            while (screen.updates.size() < 2 && System.nanoTime() < giveUp) Thread.sleep(10);
            assertTrue("no update between the fixes", screen.updates.size() >= 2);
            assertUpdate(20_500, screen.updates.get(screen.updates.size() - 1));
        } finally {
            timing.stopSession();
        }
    }

    private Fix fixAt(double east, double millis) {
        Track.TrackPoint point = point(east, 0);
        return new Fix(point.latitude, point.longitude, 200, Math.round(millis * 1e6));
    }

    private static void assertUpdate(long lapTime, long[] update) {
        assertEquals("time of the lap", lapTime, update[0], TIME_ERROR);
        assertEquals("nothing to predict from", 0, update[1]);
        assertEquals("nothing to compare with", 0, update[2]);
    }

    @Test
    public void aNewSessionStartsWithoutTheDeltaOfTheLastOne() {
        manager.startSession(ring(), session);
        double at = driveOnRing(400, 500 + 3200 + 100, 200);
        driveOnRing(at, 500 + 3200 + 1000, 100);
        assertTrue(manager.getDeltaTime() > 1000);
        manager.stopSession();

        manager.startSession(ring(), new TrackSession(7, "Invented Ring", TrackSession.SessionType.TEST));
        assertEquals(0, manager.getDeltaTime());
        assertEquals(0, manager.getPredictedLapTime());
    }
}
