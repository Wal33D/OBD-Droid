package com.obddroid.features.trackmode.recording;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.util.Log;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.value.ValueStore;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.utils.DebugLog;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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

    private final Feed gps;
    private final Feed motion;
    private final LapTimingManager lapTimingManager;

    // Recording state
    private volatile boolean isRecording = false;
    private boolean isGpsStarted = false;
    private ScheduledExecutorService recordingExecutor;

    // Latest telemetry values
    private Location currentLocation;
    private float currentSpeed = 0; // km/h
    private float currentAccelX = 0; // m/s^2
    private float currentAccelY = 0; // m/s^2
    private float currentAccelZ = 0; // m/s^2
    private float currentGyroX = 0; // rad/s
    private float currentGyroY = 0; // rad/s
    private float currentGyroZ = 0; // rad/s
    private float currentAzimuth = 0; // degrees
    private float currentPitch = 0; // degrees
    private float currentRoll = 0; // degrees

    // OBD data
    private float currentRpm = 0;
    private float currentThrottle = 0;
    private float currentEngineLoad = 0;
    private float currentCoolantTemp = 0;
    private float currentIntakeTemp = 0;
    private int currentGear = 0;

    // Calculated values
    private float gForceLateral = 0;
    private float gForceLongitudinal = 0;
    private float gForceVertical = 0;

    public TelemetryRecorder(Context context, LapTimingManager lapTimingManager) {
        this(lapTimingManager, new GpsFeed(context), new MotionFeed(context));
    }

    TelemetryRecorder(LapTimingManager lapTimingManager, Feed gps, Feed motion) {
        this.lapTimingManager = lapTimingManager;
        this.gps = gps;
        this.motion = motion;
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

        DebugLog.d(TAG, "Stopped telemetry recording");
    }

    /**
     * Start the recording thread that samples data at fixed rate
     */
    private void startRecordingThread() {
        recordingExecutor = Executors.newSingleThreadScheduledExecutor(
                task -> new Thread(task, THREAD_NAME));

        recordingExecutor.scheduleAtFixedRate(() -> {
            if (!isRecording) return;

            // Create telemetry point with current data
            LapTime.TelemetryPoint point = createTelemetryPoint();

            // Add to current lap
            lapTimingManager.addTelemetryPoint(point);

            // Update OBD data if available
            updateObdData();

        }, 0, 1000 / RECORDING_RATE_HZ, TimeUnit.MILLISECONDS);
    }

    /**
     * Create telemetry point from current data
     */
    private LapTime.TelemetryPoint createTelemetryPoint() {
        long timestamp = System.currentTimeMillis();

        LapTime.TelemetryPoint point = new LapTime.TelemetryPoint(
            timestamp,
            currentLocation != null ? currentLocation.getLatitude() : 0,
            currentLocation != null ? currentLocation.getLongitude() : 0
        );

        // GPS data
        if (currentLocation != null) {
            point.altitude = currentLocation.getAltitude();
            point.speed = currentSpeed;
            point.bearing = currentLocation.getBearing();
            point.accuracy = currentLocation.getAccuracy();
        }

        // OBD data
        point.rpm = currentRpm;
        point.throttlePosition = currentThrottle;
        point.engineLoad = currentEngineLoad;
        point.coolantTemp = currentCoolantTemp;
        point.intakeTemp = currentIntakeTemp;
        point.gear = currentGear;

        // Motion sensor data
        point.gForceLateral = gForceLateral;
        point.gForceLongitudinal = gForceLongitudinal;
        point.gForceVertical = gForceVertical;
        point.yaw = currentGyroZ * 57.2958f; // Convert rad/s to deg/s
        point.pitch = currentPitch;
        point.roll = currentRoll;

        return point;
    }

    /**
     * Update OBD data from the vehicle's live values in the app's value store
     */
    private void updateObdData() {
        try {
            ValueStore store = LinkService.get().values();

            // RPM (PID 0x0C)
            Double rpm = LiveValues.number(store, 0x0C);
            if (rpm != null) {
                currentRpm = rpm.floatValue();
            }

            // Throttle position (PID 0x11)
            Double throttle = LiveValues.number(store, 0x11);
            if (throttle != null) {
                currentThrottle = throttle.floatValue();
            }

            // Engine load (PID 0x04)
            Double load = LiveValues.number(store, 0x04);
            if (load != null) {
                currentEngineLoad = load.floatValue();
            }

            // Coolant temperature (PID 0x05)
            Double coolant = LiveValues.number(store, 0x05);
            if (coolant != null) {
                currentCoolantTemp = coolant.floatValue();
            }

            // Intake air temperature (PID 0x0F)
            Double intake = LiveValues.number(store, 0x0F);
            if (intake != null) {
                currentIntakeTemp = intake.floatValue();
            }

            // Vehicle speed (PID 0x0D), used when GPS is not available
            Double obdSpeed = LiveValues.number(store, 0x0D);
            if (obdSpeed != null && currentLocation == null) {
                currentSpeed = obdSpeed.floatValue();
            }

            // Calculate gear from speed and RPM
            if (currentRpm > 0 && currentSpeed > 0) {
                currentGear = calculateGear(currentSpeed, currentRpm);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error updating OBD data", e);
        }
    }

    /**
     * Calculate gear based on speed and RPM
     */
    private int calculateGear(float speedKmh, float rpm) {
        if (rpm < 500) return 0; // Neutral/clutch

        // Gear ratios vary by vehicle, this is approximate
        float ratio = (speedKmh * 1000 / 60) / (float)(rpm * 2 * Math.PI * 0.3); // Assuming 0.3m tire radius

        if (ratio < 0.3) return 1;
        else if (ratio < 0.5) return 2;
        else if (ratio < 0.7) return 3;
        else if (ratio < 0.9) return 4;
        else if (ratio < 1.2) return 5;
        else return 6;
    }

    /**
     * Calculate G-forces from accelerometer
     */
    private void calculateGForces() {
        // Convert m/s^2 to G (9.81 m/s^2 = 1G)
        gForceLateral = currentAccelX / 9.81f;
        gForceLongitudinal = currentAccelY / 9.81f;
        gForceVertical = (currentAccelZ - 9.81f) / 9.81f; // Subtract gravity
    }

    // LocationListener implementation
    @Override
    public void onLocationChanged(Location location) {
        currentLocation = location;
        currentSpeed = location.getSpeed() * 3.6f; // m/s to km/h

        // Update lap timing manager
        lapTimingManager.onLocationUpdate(location);
    }

    @Override
    public void onProviderEnabled(String provider) {
        DebugLog.d(TAG, "GPS provider enabled");
    }

    @Override
    public void onProviderDisabled(String provider) {
        DebugLog.d(TAG, "GPS provider disabled");
    }

    // SensorEventListener implementation
    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            currentAccelX = event.values[0];
            currentAccelY = event.values[1];
            currentAccelZ = event.values[2];
            calculateGForces();
        } else if (event.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            currentGyroX = event.values[0];
            currentGyroY = event.values[1];
            currentGyroZ = event.values[2];
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // Not used
    }

    // Getters for current values
    public float getCurrentSpeed() { return currentSpeed; }
    public float getCurrentRpm() { return currentRpm; }
    public float getCurrentThrottle() { return currentThrottle; }
    public float getGForceLateral() { return gForceLateral; }
    public float getGForceLongitudinal() { return gForceLongitudinal; }
    public float getGForceVertical() { return gForceVertical; }
    public Location getCurrentLocation() { return currentLocation; }
    public boolean isRecording() { return isRecording; }

    /**
     * Get maximum G-force magnitude
     */
    public float getMaxGForce() {
        return (float) Math.sqrt(
            gForceLateral * gForceLateral +
            gForceLongitudinal * gForceLongitudinal +
            gForceVertical * gForceVertical
        );
    }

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

    /** Accelerometer and gyroscope, where the phone has them. */
    private static final class MotionFeed implements Feed {
        private final SensorManager sensorManager;

        MotionFeed(Context context) {
            sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        }

        @Override
        public void start(TelemetryRecorder recorder) {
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