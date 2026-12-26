package com.obddroid.features.trackmode.data;

import android.location.Location;
import androidx.annotation.NonNull;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Represents a single lap with timing and telemetry data
 */
public class LapTime implements Serializable, Comparable<LapTime> {
    private long id;
    private long sessionId;
    private long trackId;
    private int lapNumber;
    private long lapTime; // Total lap time in milliseconds
    private long startTime; // Timestamp when lap started
    private long endTime; // Timestamp when lap ended
    private List<Long> sectorTimes; // Sector split times in milliseconds
    private boolean isValid; // False if lap had off-track or penalties
    private boolean isPurpleLap; // True if this is the best lap of session
    private LapStatus status;

    // Telemetry summary
    private float maxSpeed; // km/h
    private float avgSpeed; // km/h
    private Float maxRpm; // null: no reading in this lap
    private Float maxGForce; // null: no reading in this lap
    private Float maxBraking; // Max deceleration; null: no reading in this lap
    private Float maxThrottle; // Max throttle percentage; null: no reading in this lap
    private double totalDistance; // Lap distance in meters

    // Detailed telemetry data points. The recorder's thread adds to the list while the main and
    // timing threads read it, so every access holds this lap's lock and only copies leave the class.
    private List<TelemetryPoint> telemetryPoints;

    // Delta to best lap (for predictive timer)
    private long deltaTime; // Difference to best lap in milliseconds

    public enum LapStatus {
        IN_PROGRESS,
        COMPLETED,
        INVALID,
        DNF // Did not finish
    }

    public LapTime() {
        this.sectorTimes = new ArrayList<>();
        this.telemetryPoints = new ArrayList<>();
        this.status = LapStatus.IN_PROGRESS;
        this.isValid = true;
    }

    public LapTime(long sessionId, long trackId, int lapNumber) {
        this();
        this.sessionId = sessionId;
        this.trackId = trackId;
        this.lapNumber = lapNumber;
        this.startTime = System.currentTimeMillis();
    }

    /**
     * Complete the lap and calculate final time. The lap ends now, unless its end time is already set.
     */
    public void completeLap() {
        if (endTime == 0) endTime = System.currentTimeMillis();
        this.lapTime = endTime - startTime;
        this.status = isValid ? LapStatus.COMPLETED : LapStatus.INVALID;
        calculateTelemetrySummary();
    }

    /** A lap that was driven to its end but does not count. One the session cut short is not. */
    public boolean isInvalidated() {
        return !isValid && status != LapStatus.DNF;
    }

    /**
     * Add a telemetry data point
     */
    public synchronized void addTelemetryPoint(TelemetryPoint point) {
        telemetryPoints.add(point);

        // Update max values in real-time
        if (point.speed != null && point.speed > maxSpeed) maxSpeed = point.speed;
        maxRpm = larger(maxRpm, point.rpm);
        maxThrottle = larger(maxThrottle, point.throttlePosition);
        if (point.gForceLateral != null) {
            maxGForce = larger(maxGForce, Math.abs(point.gForceLateral));
        }
        if (point.gForceLongitudinal != null) {
            maxGForce = larger(maxGForce, Math.abs(point.gForceLongitudinal));
            maxBraking = larger(maxBraking, Math.max(0, -point.gForceLongitudinal));
        }
    }

    /** The larger of two readings; null is no reading and never counts. */
    static Float larger(Float a, Float b) {
        if (a == null) return b;
        if (b == null) return a;
        return Math.max(a, b);
    }

    /**
     * Add sector split time
     */
    public void addSectorTime(long sectorTime) {
        sectorTimes.add(sectorTime);
    }

    /**
     * Get sector time for a specific sector (0-based)
     */
    public long getSectorTime(int sector) {
        if (sector < 0 || sector >= sectorTimes.size()) return 0;

        if (sector == 0) {
            return sectorTimes.get(0);
        } else {
            return sectorTimes.get(sector) - sectorTimes.get(sector - 1);
        }
    }

    /**
     * Calculate telemetry summary statistics
     */
    private synchronized void calculateTelemetrySummary() {
        if (telemetryPoints.isEmpty()) return;

        double totalSpeed = 0;
        int speeds = 0;
        double totalDist = 0;
        Location prevLocation = null;

        for (TelemetryPoint point : telemetryPoints) {
            if (point.speed != null) {
                totalSpeed += point.speed;
                speeds++;
            }

            // Where the position was not known, the way goes straight on to the next known one
            if (point.latitude == null || point.longitude == null) continue;

            if (prevLocation != null) {
                float[] results = new float[1];
                Location.distanceBetween(
                    prevLocation.getLatitude(), prevLocation.getLongitude(),
                    point.latitude, point.longitude,
                    results
                );
                totalDist += results[0];
            }

            prevLocation = new Location("");
            prevLocation.setLatitude(point.latitude);
            prevLocation.setLongitude(point.longitude);
        }

        avgSpeed = speeds == 0 ? 0 : (float)(totalSpeed / speeds);
        totalDistance = totalDist;
    }

    /**
     * Get telemetry at a specific time offset from lap start
     */
    public synchronized TelemetryPoint getTelemetryAtTime(long timeOffset) {
        for (TelemetryPoint point : telemetryPoints) {
            if (point.timestamp - startTime >= timeOffset) {
                return point;
            }
        }
        return telemetryPoints.isEmpty() ? null : telemetryPoints.get(telemetryPoints.size() - 1);
    }

    /**
     * Format lap time as string (MM:SS.mmm)
     */
    public String getFormattedLapTime() {
        return formatTime(lapTime);
    }

    public static String formatTime(long milliseconds) {
        if (milliseconds == 0) return "--:--.---";

        long minutes = milliseconds / 60000;
        long seconds = (milliseconds % 60000) / 1000;
        long millis = milliseconds % 1000;

        return String.format(Locale.getDefault(), "%02d:%02d.%03d", minutes, seconds, millis);
    }

    /**
     * Telemetry data point
     */
    public static class TelemetryPoint implements Serializable {
        public long timestamp;

        // GPS data. Null is no reading: there is no GPS fix now, so the position is not known.
        public Double latitude;
        public Double longitude;
        public Double altitude;
        public Float bearing; // degrees
        public Float accuracy; // meters

        /** km/h, of the GPS or, without a fix, of the vehicle. Null when neither gives one. */
        public Float speed;

        // OBD data. Null is no reading: none has arrived yet, or the adapter is gone. The stored
        // JSON leaves such a field out.
        public Float rpm;
        public Float throttlePosition; // percentage
        public Float engineLoad; // percentage
        public Float coolantTemp; // celsius
        public Float oilTemp; // celsius
        public Float intakeTemp; // celsius
        public Integer gear; // calculated or from OBD

        // Motion sensors. Null is no reading.
        public Float gForceLateral; // G, positive to the right
        public Float gForceLongitudinal; // G, positive forward
        public Float gForceVertical; // G, positive up
        public Float yaw; // degrees/sec, positive to the left

        /** A point whose position is not known. */
        public TelemetryPoint(long timestamp) {
            this.timestamp = timestamp;
        }

        public TelemetryPoint(long timestamp, double lat, double lon) {
            this(timestamp);
            this.latitude = lat;
            this.longitude = lon;
        }
    }

    @Override
    public int compareTo(@NonNull LapTime other) {
        // Sort by lap time (fastest first)
        if (!this.isValid && !other.isValid) return 0;
        if (!this.isValid) return 1;
        if (!other.isValid) return -1;

        return Long.compare(this.lapTime, other.lapTime);
    }

    // Getters and Setters
    public long getId() { return id; }
    public void setId(long id) { this.id = id; }

    public long getSessionId() { return sessionId; }
    public void setSessionId(long sessionId) { this.sessionId = sessionId; }

    public long getTrackId() { return trackId; }
    public void setTrackId(long trackId) { this.trackId = trackId; }

    public int getLapNumber() { return lapNumber; }
    public void setLapNumber(int lapNumber) { this.lapNumber = lapNumber; }

    public long getLapTime() { return lapTime; }
    public void setLapTime(long lapTime) { this.lapTime = lapTime; }

    public long getStartTime() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }

    public long getEndTime() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }

    public List<Long> getSectorTimes() { return sectorTimes; }
    public void setSectorTimes(List<Long> sectorTimes) { this.sectorTimes = sectorTimes; }

    public boolean isValid() { return isValid; }
    public void setValid(boolean valid) { isValid = valid; }

    public boolean isPurpleLap() { return isPurpleLap; }
    public void setPurpleLap(boolean purpleLap) { isPurpleLap = purpleLap; }

    public LapStatus getStatus() { return status; }
    public void setStatus(LapStatus status) { this.status = status; }

    public float getMaxSpeed() { return maxSpeed; }
    public void setMaxSpeed(float maxSpeed) { this.maxSpeed = maxSpeed; }

    public float getAvgSpeed() { return avgSpeed; }
    public void setAvgSpeed(float avgSpeed) { this.avgSpeed = avgSpeed; }

    /** Null when the lap has no engine speed reading. */
    public Float getMaxRpm() { return maxRpm; }
    public void setMaxRpm(Float maxRpm) { this.maxRpm = maxRpm; }

    /** Null when the lap has no G-force reading. */
    public Float getMaxGForce() { return maxGForce; }
    public void setMaxGForce(Float maxGForce) { this.maxGForce = maxGForce; }

    /** Null when the lap has no G-force reading. */
    public Float getMaxBraking() { return maxBraking; }
    public void setMaxBraking(Float maxBraking) { this.maxBraking = maxBraking; }

    /** Null when the lap has no throttle reading. */
    public Float getMaxThrottle() { return maxThrottle; }
    public void setMaxThrottle(Float maxThrottle) { this.maxThrottle = maxThrottle; }

    public double getTotalDistance() { return totalDistance; }
    public void setTotalDistance(double totalDistance) { this.totalDistance = totalDistance; }

    /** A copy of the points recorded so far. */
    public synchronized List<TelemetryPoint> getTelemetryPoints() { return new ArrayList<>(telemetryPoints); }
    public synchronized void setTelemetryPoints(List<TelemetryPoint> telemetryPoints) {
        this.telemetryPoints = new ArrayList<>(telemetryPoints);
    }

    public long getDeltaTime() { return deltaTime; }
    public void setDeltaTime(long deltaTime) { this.deltaTime = deltaTime; }
}