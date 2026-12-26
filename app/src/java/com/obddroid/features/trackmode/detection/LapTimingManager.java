package com.obddroid.features.trackmode.detection;

import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.utils.DebugLog;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages lap timing, finish line detection, and sector splits
 */
public class LapTimingManager {
    private static final String TAG = "LapTimingManager";

    // Detection parameters
    private static final long MIN_LAP_TIME = 30000; // Minimum 30 seconds for valid lap
    private static final double MIN_CROSSING_SPEED = 5.0; // km/h minimum to count crossing

    /** The phone's clocks. */
    interface Clock {
        long wallMillis();

        /** On the same base as Location.getElapsedRealtimeNanos(). */
        long elapsedNanos();
    }

    private final Clock clock;

    private Track currentTrack;
    private TrackSession currentSession;
    private volatile LapTime currentLap;
    private volatile LapTime bestLap;

    // Held while one lap is closed and the next one opened, and while a point is added. A point
    // therefore goes into the old lap before its summary is made, or into the new lap.
    private final Object lapLock = new Object();

    // State tracking
    private Location lastLocation;
    private long lastFixTime = 0;
    private LineDetector finishLine; // null if the track has none
    private LineDetector nextSectorLine; // null after the last one
    private volatile boolean isLapInProgress = false;
    private int currentSector = 0;
    private long lastSectorTime = 0;

    // Predictive timer
    private double lapProgress = 0; // 0-100%
    private long predictedLapTime = 0;
    private long deltaTime = 0; // +/- milliseconds vs best lap

    // Listeners
    private List<LapTimingListener> listeners = new ArrayList<>();
    private Handler uiHandler = new Handler(Looper.getMainLooper());

    // Timing thread
    private Thread timingThread;
    private volatile boolean isRunning = false;

    public interface LapTimingListener {
        void onLapStarted(int lapNumber);
        void onLapCompleted(LapTime lap);
        void onSectorCompleted(int sector, long sectorTime);
        void onFinishLineApproaching(double distanceMeters);
        void onLapTimeUpdate(long currentLapTime, long predictedTotal, long delta);
        void onLapInvalidated(String reason);
    }

    public LapTimingManager() {
        this(new Clock() {
            @Override
            public long wallMillis() {
                return System.currentTimeMillis();
            }

            @Override
            public long elapsedNanos() {
                return SystemClock.elapsedRealtimeNanos();
            }
        });
    }

    LapTimingManager(Clock clock) {
        this.clock = clock;
    }

    /**
     * Start timing session
     */
    public void startSession(Track track, TrackSession session) {
        this.currentTrack = track;
        this.currentSession = session;
        this.bestLap = null;
        // The path of an earlier session does not lead into this one
        this.lastLocation = null;
        this.finishLine = track.getFinishLine() == null ? null : new LineDetector(
            track.getFinishLine(), track.getFinishLineEnd(), track.getFinishLineRadius());
        this.nextSectorLine = null;
        synchronized (lapLock) {
            // The unfinished lap of an earlier session does not belong to this one
            this.currentLap = null;
            this.isLapInProgress = false;
        }
        this.isRunning = true;

        // Load best lap if exists
        if (session.getBestLap() != null) {
            this.bestLap = session.getBestLap();
        }

        startTimingThread();
        DebugLog.d(TAG, "Started timing session at " + track.getName());
    }

    /**
     * Stop timing session
     */
    public void stopSession() {
        isRunning = false;
        if (timingThread != null) {
            try {
                timingThread.join(1000);
            } catch (InterruptedException e) {
                Log.e(TAG, "Error stopping timing thread", e);
            }
        }

        // Complete any in-progress lap
        if (currentLap != null && currentLap.getStatus() == LapTime.LapStatus.IN_PROGRESS) {
            currentLap.setStatus(LapTime.LapStatus.DNF);
            currentLap.setValid(false);
            notifyLapCompleted(currentLap);
        }

        DebugLog.d(TAG, "Stopped timing session");
    }

    /**
     * Process new GPS location
     */
    public void onLocationUpdate(Location location) {
        if (currentTrack == null || !isRunning) return;

        long fixTime = wallTimeOf(location);

        // Check minimum speed
        if (location.hasSpeed() && location.getSpeed() * 3.6 < MIN_CROSSING_SPEED) {
            // Hardly moved, but the time spent here is not part of the next step
            lastFixTime = fixTime;
            return;
        }

        if (lastLocation != null) {
            checkLines(new PathStep(
                lastLocation.getLatitude(), lastLocation.getLongitude(), lastFixTime,
                location.getLatitude(), location.getLongitude(), fixTime));
        }

        if (isLapInProgress && currentLap != null) {
            updateLapProgress(location);
            updatePredictiveLapTime();
        }

        // Check if approaching finish line
        double distanceToFinish = getDistanceToFinishLine(location);
        if (distanceToFinish < 100 && distanceToFinish > 0) {
            notifyFinishLineApproaching(distanceToFinish);
        }

        lastLocation = location;
        lastFixTime = fixTime;
    }

    /**
     * When the fix was made, on the wall clock. It reaches the app some time later.
     */
    private long wallTimeOf(Location location) {
        long ageNanos = clock.elapsedNanos() - location.getElapsedRealtimeNanos();
        return clock.wallMillis() - Math.max(0, ageNanos) / 1_000_000;
    }

    /**
     * Check the path since the last fix against the finish line and the sector lines, in the order
     * in which they were passed
     */
    private void checkLines(PathStep step) {
        long crossingTime = finishLine == null ? LineDetector.NO_PASS : finishLine.advance(step);
        if (crossingTime == LineDetector.NO_PASS) {
            checkSectorCrossings(step);
            return;
        }

        DebugLog.d(TAG, "Passed finish line");
        PathStep oldLap = step.until(crossingTime);
        if (oldLap != null) {
            checkSectorCrossings(oldLap);
        }
        handleFinishLineCrossing(crossingTime);
        checkSectorCrossings(step.after(crossingTime));
    }

    /**
     * Handle finish line crossing
     */
    private void handleFinishLineCrossing(long crossingTime) {
        synchronized (lapLock) {
            completeCurrentLap(crossingTime);

            // Start new lap
            startNewLap(crossingTime);
        }
    }

    /**
     * Complete the lap in progress, if there is one
     */
    private void completeCurrentLap(long crossingTime) {
        if (isLapInProgress && currentLap != null) {
            // Complete current lap
            long lapTime = crossingTime - currentLap.getStartTime();

            // Validate lap time
            if (lapTime < MIN_LAP_TIME) {
                Log.w(TAG, "Lap too short: " + lapTime + "ms");
                currentLap.setValid(false);
                notifyLapInvalidated("Lap too short (< 30 seconds)");
            }

            // Complete the lap
            currentLap.setEndTime(crossingTime);
            currentLap.completeLap();
            currentSession.completeLap();

            // Check if this is a new best lap
            if (currentLap.isValid() &&
                (bestLap == null || currentLap.getLapTime() < bestLap.getLapTime())) {
                bestLap = currentLap;
                DebugLog.d(TAG, "New best lap: " + LapTime.formatTime(bestLap.getLapTime()));
            }

            notifyLapCompleted(currentLap);
        }
    }

    /**
     * Start a new lap
     */
    private void startNewLap(long crossingTime) {
        LapTime lap = currentSession.startNewLap();
        lap.setStartTime(crossingTime);
        currentLap = lap;
        currentSector = 0;
        nextSectorLine = sectorLine(0);
        lastSectorTime = crossingTime;
        isLapInProgress = true;
        lapProgress = 0;
        deltaTime = 0;

        notifyLapStarted(currentLap.getLapNumber());
        DebugLog.d(TAG, "Started lap " + currentLap.getLapNumber());
    }

    /**
     * Check for sector line crossings. Only the next line in the track's order counts, so no sector
     * completes before the ones in front of it.
     */
    private void checkSectorCrossings(PathStep step) {
        if (!isLapInProgress || currentLap == null) return;

        while (nextSectorLine != null) {
            long crossingTime = nextSectorLine.advance(step);
            if (crossingTime == LineDetector.NO_PASS) return;

            long sectorTime = crossingTime - lastSectorTime;
            currentLap.addSectorTime(crossingTime - currentLap.getStartTime());
            notifySectorCompleted(currentSector, sectorTime);
            DebugLog.d(TAG, "Completed sector " + currentSector + " in " +
                      LapTime.formatTime(sectorTime));

            currentSector++;
            nextSectorLine = sectorLine(currentSector);
            lastSectorTime = crossingTime;
            step = step.after(crossingTime);
        }
    }

    private LineDetector sectorLine(int sector) {
        List<Track.SectorLine> lines = currentTrack.getSectors();
        if (sector >= lines.size()) return null;

        Track.SectorLine line = lines.get(sector);
        return new LineDetector(line.startPoint, line.endPoint, line.radius);
    }

    /**
     * Update lap progress percentage
     */
    private void updateLapProgress(Location location) {
        if (currentLap == null || currentTrack.getLength() <= 0) return;

        // Simple progress based on distance traveled
        double distanceTraveled = 0;
        List<LapTime.TelemetryPoint> points = currentLap.getTelemetryPoints();

        if (!points.isEmpty()) {
            Location start = new Location("");
            start.setLatitude(points.get(0).latitude);
            start.setLongitude(points.get(0).longitude);

            for (int i = 1; i < points.size(); i++) {
                Location prev = new Location("");
                prev.setLatitude(points.get(i-1).latitude);
                prev.setLongitude(points.get(i-1).longitude);

                Location curr = new Location("");
                curr.setLatitude(points.get(i).latitude);
                curr.setLongitude(points.get(i).longitude);

                distanceTraveled += prev.distanceTo(curr);
            }

            lapProgress = Math.min(100, (distanceTraveled / currentTrack.getLength()) * 100);
        }
    }

    /**
     * Update predictive lap time based on best lap
     */
    private void updatePredictiveLapTime() {
        // Runs on the main and the timing thread: keep to one lap each while the fields may change
        LapTime lap = currentLap;
        LapTime best = bestLap;
        if (lap == null || best == null) return;

        long currentLapTime = clock.wallMillis() - lap.getStartTime();

        // Get best lap telemetry at current progress
        LapTime.TelemetryPoint bestPoint = best.getTelemetryAtProgress(lapProgress);
        if (bestPoint != null) {
            long bestTimeAtProgress = bestPoint.timestamp - best.getStartTime();
            deltaTime = currentLapTime - bestTimeAtProgress;

            // Predict total lap time based on current delta
            double remainingProgress = 100 - lapProgress;
            long remainingTime = (long)(best.getLapTime() * (remainingProgress / 100.0));
            predictedLapTime = currentLapTime + remainingTime;
        } else {
            // Simple prediction based on progress
            if (lapProgress > 0) {
                predictedLapTime = (long)(currentLapTime * (100.0 / lapProgress));
            }
        }

        notifyLapTimeUpdate(currentLapTime, predictedLapTime, deltaTime);
    }

    /**
     * Get distance to finish line
     */
    private double getDistanceToFinishLine(Location location) {
        if (currentTrack.getFinishLine() == null) return -1;

        float[] results = new float[1];
        Location.distanceBetween(
            location.getLatitude(), location.getLongitude(),
            currentTrack.getFinishLine().latitude,
            currentTrack.getFinishLine().longitude,
            results
        );

        return results[0];
    }

    /**
     * Timing update thread
     */
    private void startTimingThread() {
        timingThread = new Thread(() -> {
            while (isRunning) {
                if (isLapInProgress && currentLap != null) {
                    updatePredictiveLapTime();
                }

                try {
                    Thread.sleep(100); // Update 10 times per second
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        timingThread.start();
    }

    /**
     * Add telemetry point to current lap
     */
    public void addTelemetryPoint(LapTime.TelemetryPoint point) {
        synchronized (lapLock) {
            if (currentLap != null && isLapInProgress) {
                currentLap.addTelemetryPoint(point);
            }
        }
    }

    // Listener management
    public void addListener(LapTimingListener listener) {
        listeners.add(listener);
    }

    public void removeListener(LapTimingListener listener) {
        listeners.remove(listener);
    }

    // Notification methods
    private void notifyLapStarted(int lapNumber) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onLapStarted(lapNumber);
            }
        });
    }

    private void notifyLapCompleted(LapTime lap) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onLapCompleted(lap);
            }
        });
    }

    private void notifySectorCompleted(int sector, long sectorTime) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onSectorCompleted(sector, sectorTime);
            }
        });
    }

    private void notifyFinishLineApproaching(double distance) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onFinishLineApproaching(distance);
            }
        });
    }

    private void notifyLapTimeUpdate(long current, long predicted, long delta) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onLapTimeUpdate(current, predicted, delta);
            }
        });
    }

    private void notifyLapInvalidated(String reason) {
        uiHandler.post(() -> {
            for (LapTimingListener listener : listeners) {
                listener.onLapInvalidated(reason);
            }
        });
    }

    // Getters
    public LapTime getCurrentLap() { return currentLap; }
    public LapTime getBestLap() { return bestLap; }
    public boolean isLapInProgress() { return isLapInProgress; }
    public double getLapProgress() { return lapProgress; }
    public long getDeltaTime() { return deltaTime; }
    public long getPredictedLapTime() { return predictedLapTime; }
}