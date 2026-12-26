package com.obddroid.features.trackmode.recording;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
import android.util.Log;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.value.ValueStore;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.utils.DebugLog;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import androidx.core.location.LocationListenerCompat;

/**
 * Records telemetry data from GPS, sensors, and OBD for track sessions
 * Integrates with the app's existing live data system
 */
public class TelemetryRecorder implements LocationListenerCompat, SensorEventListener {

    private static final String TAG = "TelemetryRecorder";
    private static final int RECORDING_RATE_HZ = 10; // 10 Hz recording rate
    static final String THREAD_NAME = "track-telemetry";

    /**
     * The Service 01 PIDs Track Mode reads: those of {@link #updateObdData()}, which include the
     * two the screen itself shows (engine speed 0C, vehicle speed 0D). The screen asks the link
     * for them when it starts live data, so it has them whatever the setting "Values to read"
     * says (docs/ui-spec.md 3.2).
     */
    public static final Set<Integer> OBD_PIDS = Collections.unmodifiableSet(new LinkedHashSet<>(
            Arrays.asList(0x0C, 0x0D, 0x11, 0x04, 0x05, 0x0F)));

    /** A phone sensor that reports to the recorder while it is on. */
    interface Feed {
        /** Throws when the feed cannot be started, for example without its permission. */
        void start(TelemetryRecorder recorder);
        void stop(TelemetryRecorder recorder);
    }

    /** A GPS fix and when it came, on the {@link #elapsedNanos} clock. */
    private static final class Fix {
        final Location location;
        final long cameNanos;

        Fix(Location location, long cameNanos) {
            this.location = location;
            this.cameNanos = cameNanos;
        }
    }

    private final Feed gps;
    private final Feed motion;
    private final LapTimingManager lapTimingManager;
    private final Supplier<ValueStore> values;
    private final Gearing gearing;
    private final LongSupplier elapsedNanos; // also runs while the phone sleeps

    // Recording state
    private volatile boolean isRecording = false;
    private boolean isGpsStarted = false;
    private ScheduledExecutorService recordingExecutor;

    // Latest telemetry values
    private volatile Fix lastFix; // read through currentLocation(), which knows when it is too old
    private volatile Float currentSpeed; // km/h; null: neither GPS nor the vehicle gives one

    // Null: the phone has no gravity sensor, or it has not reported yet
    private volatile GForce gForce;
    private volatile Float yawRate; // degrees/s, positive to the left; null also without a gyroscope
    private float[] gravity;

    // OBD data; null: the vehicle gives no reading now
    private volatile Float currentRpm;
    private Float currentThrottle;
    private Float currentEngineLoad;
    private Float currentCoolantTemp;
    private Float currentIntakeTemp;
    private volatile Integer currentGear;

    public TelemetryRecorder(Context context, LapTimingManager lapTimingManager) {
        // The app knows no car's gear ratios yet
        this(lapTimingManager, () -> LinkService.get().values(), Gearing.UNKNOWN,
                new GpsFeed(context), new MotionFeed(context), SystemClock::elapsedRealtimeNanos);
    }

    TelemetryRecorder(LapTimingManager lapTimingManager, Supplier<ValueStore> values,
                      Gearing gearing, Feed gps, Feed motion) {
        this(lapTimingManager, values, gearing, gps, motion, SystemClock::elapsedRealtimeNanos);
    }

    TelemetryRecorder(LapTimingManager lapTimingManager, Supplier<ValueStore> values,
                      Gearing gearing, Feed gps, Feed motion, LongSupplier elapsedNanos) {
        this.lapTimingManager = lapTimingManager;
        this.values = values;
        this.gearing = gearing;
        this.gps = gps;
        this.motion = motion;
        this.elapsedNanos = elapsedNanos;
    }

    /**
     * Start recording telemetry. When it is already running, this tries GPS again if that could not
     * be started before, for example because the location permission was given only now.
     *
     * @return true when GPS is on: without it no lap can be timed
     */
    public boolean startRecording() {
        startGps();
        if (isRecording) return isGpsStarted;

        isRecording = true;

        // Start sensor updates
        motion.start(this);

        // Start recording thread
        startRecordingThread();

        DebugLog.d(TAG, "Started telemetry recording");
        return isGpsStarted;
    }

    private void startGps() {
        if (isGpsStarted) return;

        try {
            gps.start(this);
            isGpsStarted = true;
        } catch (RuntimeException e) {
            Log.e(TAG, "Failed to start GPS", e);
        }
    }

    /**
     * Stop recording telemetry
     */
    public void stopRecording() {
        if (!isRecording) return;

        isRecording = false;

        // Stop GPS location updates
        if (isGpsStarted) {
            gps.stop(this);
            isGpsStarted = false;
        }

        // Stop sensor updates
        motion.stop(this);

        // Stop recording thread
        if (recordingExecutor != null) {
            recordingExecutor.shutdown();
            try {
                if (!recordingExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                    recordingExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                recordingExecutor.shutdownNow();
            }
        }

        // The car may be somewhere else when the recorder starts again
        lastFix = null;
        currentSpeed = null;

        DebugLog.d(TAG, "Stopped telemetry recording");
    }

    /**
     * Start the recording thread that samples data at fixed rate
     */
    private void startRecordingThread() {
        recordingExecutor = Executors.newSingleThreadScheduledExecutor(
                task -> new Thread(task, THREAD_NAME));

        recordingExecutor.scheduleAtFixedRate(() -> {
            if (isRecording) sample();
        }, 0, 1000 / RECORDING_RATE_HZ, TimeUnit.MILLISECONDS);
    }

    /** Records one point in the current lap. */
    void sample() {
        // One look at the fix, so that the position and the speed of a point belong together
        Location location = currentLocation();
        // First the OBD data, so that the point holds what the vehicle gives now
        updateObdData(location);
        lapTimingManager.addTelemetryPoint(createTelemetryPoint(location));
    }

    /**
     * Create telemetry point from current data
     *
     * @param location where the car is now, or null when that is not known
     */
    private LapTime.TelemetryPoint createTelemetryPoint(Location location) {
        long timestamp = System.currentTimeMillis();

        LapTime.TelemetryPoint point;
        if (location == null) {
            point = new LapTime.TelemetryPoint(timestamp);
        } else {
            // GPS data
            point = new LapTime.TelemetryPoint(
                timestamp, location.getLatitude(), location.getLongitude());
            point.altitude = location.getAltitude();
            point.bearing = location.getBearing();
            point.accuracy = location.getAccuracy();
        }

        // Of the GPS, or else of the vehicle
        point.speed = currentSpeed;

        // OBD data
        point.rpm = currentRpm;
        point.throttlePosition = currentThrottle;
        point.engineLoad = currentEngineLoad;
        point.coolantTemp = currentCoolantTemp;
        point.intakeTemp = currentIntakeTemp;
        point.gear = currentGear;

        // Motion sensor data
        GForce g = gForce;
        if (g != null) {
            point.gForceLateral = g.lateral;
            point.gForceLongitudinal = g.longitudinal;
            point.gForceVertical = g.vertical;
        }
        point.yaw = yawRate;

        return point;
    }

    /**
     * Update OBD data from the vehicle's live values in the app's value store. A value that is no
     * longer there, as after the adapter drops, is no reading: the old one is not kept.
     *
     * @param location the GPS fix, whose speed goes before the vehicle's, or null without one
     */
    private void updateObdData(Location location) {
        ValueStore store = null;
        try {
            store = values.get();
        } catch (RuntimeException e) {
            Log.e(TAG, "No live values", e);
        }

        currentRpm = reading(store, 0x0C);
        currentThrottle = reading(store, 0x11);
        currentEngineLoad = reading(store, 0x04);
        currentCoolantTemp = reading(store, 0x05);
        currentIntakeTemp = reading(store, 0x0F);

        // Vehicle speed (PID 0x0D), used when GPS is not available
        currentSpeed = location != null ? kmh(location) : reading(store, 0x0D);

        currentGear = gearing.gearAt(currentSpeed, currentRpm);
    }

    /** The newest value of a Service 01 PID, or null when there is none. */
    private static Float reading(ValueStore store, int pid) {
        Double number = store == null ? null : LiveValues.number(store, pid);
        return number == null ? null : number.floatValue();
    }

    private static Float kmh(Location location) {
        return location.getSpeed() * 3.6f; // from m/s
    }

    /**
     * The last GPS fix while it still says where the car is. Fixes can stop without a word, as in a
     * tunnel; after {@link GpsTelemetryManager#READINGS_CURRENT_NANOS} without one there is none.
     */
    private Location currentLocation() {
        Fix fix = lastFix;
        if (fix == null) return null;

        long age = elapsedNanos.getAsLong() - fix.cameNanos;
        return age < GpsTelemetryManager.READINGS_CURRENT_NANOS ? fix.location : null;
    }

    // LocationListener implementation
    @Override
    public void onLocationChanged(Location location) {
        lastFix = new Fix(location, elapsedNanos.getAsLong());
        currentSpeed = kmh(location);

        // Update lap timing manager
        lapTimingManager.onLocationUpdate(location);
    }

    @Override
    public void onProviderEnabled(String provider) {
        DebugLog.d(TAG, "GPS provider enabled");
    }

    @Override
    public void onProviderDisabled(String provider) {
        // No other fix comes until it is on again
        lastFix = null;
        DebugLog.d(TAG, "GPS provider disabled");
    }

    // SensorEventListener implementation
    @Override
    public void onSensorChanged(SensorEvent event) {
        onMotion(event.sensor.getType(), event.values);
    }

    void onMotion(int sensorType, float[] values) {
        if (sensorType == Sensor.TYPE_GRAVITY) {
            gravity = values.clone();
        } else if (sensorType == Sensor.TYPE_ACCELEROMETER) {
            gForce = GForce.of(values, gravity);
        } else if (sensorType == Sensor.TYPE_GYROSCOPE) {
            yawRate = yawRate(values, gravity);
        }
    }

    /**
     * How fast the car turns, in degrees/s, positive to the left: the part of the phone's rotation
     * that is round the vertical, however the phone is mounted.
     *
     * @param rotation of the gyroscope, in rad/s
     * @param gravity of the gravity sensor, which points up
     * @return null when the gravity is missing: which way is up is not known then
     */
    private static Float yawRate(float[] rotation, float[] gravity) {
        if (gravity == null) return null;
        double weight = Math.sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1]
                + gravity[2] * gravity[2]);
        if (weight == 0) return null;

        double turn = (rotation[0] * gravity[0] + rotation[1] * gravity[1]
                + rotation[2] * gravity[2]) / weight;
        return (float) Math.toDegrees(turn);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Not used
    }

    // Getters for current values; null is no reading
    public Float getCurrentSpeed() { return currentSpeed; }
    public Float getCurrentRpm() { return currentRpm; }
    public Integer getCurrentGear() { return currentGear; }
    public GForce getGForce() { return gForce; }
    public Location getCurrentLocation() { return currentLocation(); }
    public boolean isRecording() { return isRecording; }

    /** Location updates from the GPS provider. */
    private static final class GpsFeed implements Feed {
        private final LocationManager locationManager;

        GpsFeed(Context context) {
            locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        }

        @Override
        @android.annotation.SuppressLint("MissingPermission")
        public void start(TelemetryRecorder recorder) {
            if (locationManager == null) throw new IllegalStateException("No location service");

            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                100, // 100ms minimum time
                0,   // 0 meters minimum distance
                recorder
            );
        }

        @Override
        public void stop(TelemetryRecorder recorder) {
            locationManager.removeUpdates(recorder);
        }
    }

    /** Accelerometer, gravity sensor and gyroscope, where the phone has them. */
    private static final class MotionFeed implements Feed {
        private final SensorManager sensorManager;

        MotionFeed(Context context) {
            sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        }

        @Override
        public void start(TelemetryRecorder recorder) {
            listen(recorder, Sensor.TYPE_GRAVITY);
            listen(recorder, Sensor.TYPE_ACCELEROMETER);
            listen(recorder, Sensor.TYPE_GYROSCOPE);
        }

        private void listen(TelemetryRecorder recorder, int sensorType) {
            Sensor sensor = sensorManager != null ? sensorManager.getDefaultSensor(sensorType) : null;
            if (sensor != null) {
                sensorManager.registerListener(recorder, sensor, SensorManager.SENSOR_DELAY_UI);
            }
        }

        @Override
        public void stop(TelemetryRecorder recorder) {
            if (sensorManager != null) sensorManager.unregisterListener(recorder);
        }
    }
}