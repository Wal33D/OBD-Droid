package com.obddroid.features.trackmode;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.preference.PreferenceManager;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import com.github.anastr.speedviewlib.AwesomeSpeedometer;
import com.obddroid.ui.helpers.SafetyNotices;
import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.decode.Units;
import com.obddroid.link.value.ValueStore;
import com.obddroid.features.trackmode.data.LapTime;
import com.obddroid.features.trackmode.data.SessionSaver;
import com.obddroid.features.trackmode.data.Track;
import com.obddroid.features.trackmode.data.TrackDatabase;
import com.obddroid.features.trackmode.data.TrackSession;
import com.obddroid.features.trackmode.detection.LapTimingManager;
import com.obddroid.features.trackmode.recording.GForce;
import com.obddroid.features.trackmode.recording.ScreenRecording;
import com.obddroid.features.trackmode.recording.TelemetryRecorder;
import com.obddroid.features.trackmode.ui.GForceMeterView;
import com.obddroid.features.trackmode.ui.LapTexts;
import com.obddroid.features.trackmode.ui.LapTimerView;
import com.obddroid.features.trackmode.ui.ReadingText;
import com.obddroid.features.trackmode.ui.TrackText;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.utils.PermissionManager;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.utils.MapTileConfig;
import com.obddroid.utils.MapTileHelper;
import com.obddroid.utils.SystemBarColors;
import java.util.List;
import java.util.Locale;

/**
 * Activity for track mode - lap timing and telemetry recording
 */
public class TrackModeActivity extends AppCompatActivity implements
        LapTimingManager.LapTimingListener {

    private static final String TAG = "TrackModeActivity";

    // UI Components
    private TextView tvTrackName;
    private TextView tvSessionInfo;
    private TextView tvCurrentLapTime;
    private TextView tvLastLapTime;
    private TextView tvBestLapTime;
    private TextView tvDeltaTime;
    private TextView tvLapCount;
    private TextView tvSpeed;
    private TextView tvRpm;
    private TextView tvGear;
    private LinearLayout sectorTimesLayout;
    private Button btnStartSession;
    private Button btnEndSession;
    private CardView lapTimerCard;
    private GForceMeterView gForceMeter;
    private LapTimerView lapTimerView;
    private VehicleInfoFooter vehicleInfoFooter;

    // New widgets for map and gauges
    private ImageView mapPreview;
    private TextView tvTrackPosition;
    private TextView tvTrackDistance;
    private AwesomeSpeedometer gaugeRpm;
    private AwesomeSpeedometer gaugeSpeed;

    // What the gauges show; null: the vehicle gives no reading now
    private Float liveRpm;
    private Float shownSpeed; // in unitSystem
    private Units.UnitSystem unitSystem = Units.UnitSystem.METRIC;

    // Track components
    private TrackDatabase trackDatabase;
    private Track selectedTrack;
    private TrackSession currentSession;
    private SessionSaver sessionSaver;
    /** Package-private for tests, as {@link #screenRecording} is. */
    LapTimingManager lapTimingManager;
    private TelemetryRecorder telemetryRecorder;
    ScreenRecording screenRecording;

    // Update handler
    private Handler updateHandler = new Handler(Looper.getMainLooper());
    private Runnable updateRunnable;

    // Session state
    private boolean isSessionActive = false;
    private final LapTexts lapTexts = new LapTexts();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_track_mode);

        // Set navigation bar color to match footer
        SystemBarColors.setNavigationBar(getWindow(), androidx.core.content.ContextCompat.getColor(this, R.color.background_secondary));

        // Keep screen on during track sessions
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Initialize database
        trackDatabase = new TrackDatabase(this);

        // Initialize managers
        lapTimingManager = new LapTimingManager();
        lapTimingManager.addListener(this);
        telemetryRecorder = new TelemetryRecorder(this, lapTimingManager);
        screenRecording = new ScreenRecording(telemetryRecorder);

        // Setup UI
        setupViews();
        setupUpdateHandler();

        // Check permissions
        if (!PermissionManager.hasLocationPermission(this)) {
            PermissionManager.requestLocationPermission(this);
        }

        // Setup action bar
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Track Mode");
        }

        // Closed-course notice first (review P-13), then the track selector
        SafetyNotices.showTrackModeNoticeIfNeeded(this, this::showTrackSelector);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyUnits();

        // Start telemetry recorder to get GPS updates (even before session)
        // This allows us to show the map and current location
        screenRecording.onShown();
        startUpdates();

        // Start polling the vehicle's live data. The PIDs Track Mode reads are polled even if
        // "Values to read" leaves them out.
        try {
            LinkService.get().liveDataUsers().begin(this);
            LinkService.get().link().startLiveData(TelemetryRecorder.OBD_PIDS);
            Log.i(TAG, "Live data polling requested");
        } catch (Exception e) {
            Log.w(TAG, "Failed to request live data: " + e.getMessage());
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopUpdates();
        screenRecording.onHidden();

        // Only stop OBD polling if we're finishing (user leaving Track Mode)
        // Keep polling active if just pausing temporarily
        if (isFinishing()) {
            endLiveData();
            Log.i(TAG, "Live data polling no longer needed here (activity finishing)");
        } else {
            Log.i(TAG, "Activity pausing but not finishing - keeping OBD service active");
        }
    }

    private void endLiveData() {
        try {
            LinkService.get().liveDataUsers().end(this);
        } catch (Exception e) {
            Log.w(TAG, "Failed to stop live data: " + e.getMessage());
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // A screen closed while it was in the background was not finishing in onPause()
        endLiveData();

        // Save a running session; there is no screen left to show its summary on
        if (isSessionActive) {
            finishSession();
        }
        screenRecording.onClosed();
        lapTimingManager.removeListener(this);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // An empty answer means the question was interrupted, not refused
        if (requestCode != PermissionManager.PERMISSION_REQUEST_LOCATION || grantResults.length == 0) {
            return;
        }

        if (PermissionManager.hasLocationPermission(this)) {
            // The recorder could not start GPS before the permission was given
            telemetryRecorder.startRecording();
        }
        if (!hasPreciseLocation()) {
            SnackbarHelper.showError(this, "Track Mode needs the precise location permission to time "
                    + "laps. You can allow it in the system settings.");
        }
    }

    /** An approximate location is off by up to a few kilometers: enough for the map, not for laps. */
    private boolean hasPreciseLocation() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Setup UI views
     */
    private void setupViews() {
        tvTrackName = findViewById(R.id.tv_track_name);
        tvSessionInfo = findViewById(R.id.tv_session_info);
        tvCurrentLapTime = findViewById(R.id.tv_current_lap_time);
        tvLastLapTime = findViewById(R.id.tv_last_lap_time);
        tvBestLapTime = findViewById(R.id.tv_best_lap_time);
        tvDeltaTime = findViewById(R.id.tv_delta_time);
        tvLapCount = findViewById(R.id.tv_lap_count);
        tvSpeed = findViewById(R.id.tv_speed);
        tvRpm = findViewById(R.id.tv_rpm);
        tvGear = findViewById(R.id.tv_gear);
        sectorTimesLayout = findViewById(R.id.sector_times_layout);
        btnStartSession = findViewById(R.id.btn_start_session);
        btnEndSession = findViewById(R.id.btn_end_session);
        lapTimerCard = findViewById(R.id.lap_timer_card);
        gForceMeter = findViewById(R.id.g_force_meter);
        lapTimerView = findViewById(R.id.lap_timer_view);
        vehicleInfoFooter = findViewById(R.id.vehicle_info_footer);
        if (vehicleInfoFooter != null) {
            vehicleInfoFooter.attachBackHandler(this);
        }

        // Initialize new widgets
        mapPreview = findViewById(R.id.map_preview);
        // Map credit, or no map at all when this build has no tile source (review P-9)
        MapTileHelper.bindAttribution(mapPreview, findViewById(R.id.map_attribution));
        if (!MapTileConfig.isAvailable()) {
            View mapCard = findViewById(R.id.card_gps_map);
            if (mapCard != null) {
                mapCard.getLayoutParams().height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            }
        }
        tvTrackPosition = findViewById(R.id.tv_track_position);
        tvTrackDistance = findViewById(R.id.tv_track_distance);
        gaugeRpm = findViewById(R.id.gauge_rpm);
        gaugeSpeed = findViewById(R.id.gauge_speed);
        if (gaugeRpm != null) {
            gaugeRpm.setSpeedTextListener(needle -> ReadingText.of(liveRpm == null ? null : needle, 1));
        }
        if (gaugeSpeed != null) {
            gaugeSpeed.setSpeedTextListener(needle -> ReadingText.of(shownSpeed == null ? null : needle, 1));
        }

        // Set initial states
        btnEndSession.setEnabled(false);
        updateSessionUI();

        // Button listeners
        btnStartSession.setOnClickListener(v -> startSession());
        btnEndSession.setOnClickListener(v -> endSession());
    }

    /** Takes the Units setting, which can change while this screen is in the background. Package-private for tests. */
    void applyUnits() {
        unitSystem = LiveValues.unitSystem(this);
        String unit = TrackText.speedUnit(unitSystem);
        TextView speedUnit = findViewById(R.id.tv_speed_unit);
        speedUnit.setText(unit);
        if (gaugeSpeed != null) {
            gaugeSpeed.setUnit(unit);
            gaugeSpeed.setMaxSpeed(TrackText.gaugeMax(unitSystem));
        }
        showDistance();
    }

    private void showDistance() {
        if (tvTrackDistance == null) return;
        double meters = currentSession != null ? currentSession.getTotalDistance() : 0;
        tvTrackDistance.setText(getString(R.string.track_mode_distance, TrackText.distance(meters, unitSystem)));
    }

    /**
     * Setup update handler for UI refresh
     */
    private void setupUpdateHandler() {
        updateRunnable = new Runnable() {
            @Override
            public void run() {
                updateUI();
                updateHandler.postDelayed(this, 100); // Update 10 times per second
            }
        };
    }

    /**
     * Start UI updates
     */
    private void startUpdates() {
        updateHandler.post(updateRunnable);
    }

    /**
     * Stop UI updates
     */
    private void stopUpdates() {
        updateHandler.removeCallbacks(updateRunnable);
    }

    /**
     * Update UI with current telemetry AND live OBD data
     */
    @SuppressWarnings("deprecation")
    private void updateUI() {
        // Always update gauges from live data (even when not in session)
        updateLiveData();

        // Update map with GPS location
        if (telemetryRecorder != null) {
            Location currentLoc = telemetryRecorder.getCurrentLocation();
            if (tvTrackPosition != null) {
                tvTrackPosition.setText(TrackText.position(currentLoc));
            }
            if (currentLoc == null) {
                // The map would go on showing the last position as the current one
                MapTileHelper.clearMap(mapPreview);
            } else if (mapPreview != null) {
                // Load the map tile for the current location (none when the build has no tile source)
                MapTileHelper.loadMapTile(
                    currentLoc.getLatitude(),
                    currentLoc.getLongitude(),
                    16, // Zoom level 16 for detailed street view
                    mapPreview
                );

                // Update distance if in session
                if (isSessionActive && tvTrackDistance != null) {
                    showDistance();
                }
            }
        }

        if (telemetryRecorder != null) {
            Integer gear = telemetryRecorder.getCurrentGear();
            tvGear.setText(gear == null ? ReadingText.NONE : String.valueOf(gear));
        }

        if (!isSessionActive || telemetryRecorder == null) return;

        // Update speed
        Float speed = telemetryRecorder.getCurrentSpeed();
        tvSpeed.setText(ReadingText.of(TrackText.speed(speed, unitSystem), 0));

        // Update RPM
        Float rpm = telemetryRecorder.getCurrentRpm();
        tvRpm.setText(ReadingText.of(rpm, 0));

        // Update G-force meter
        if (gForceMeter != null) {
            GForce g = telemetryRecorder.getGForce();
            // Without a reading an empty meter would say 0 G
            gForceMeter.setVisibility(g == null ? View.INVISIBLE : View.VISIBLE);
            if (g != null) gForceMeter.updateGForce(g.lateral, g.longitudinal);
        }

        // Update lap timer view
        if (lapTimerView != null && lapTimingManager.getCurrentLap() != null) {
            long currentTime = System.currentTimeMillis() -
                               lapTimingManager.getCurrentLap().getStartTime();
            lapTimerView.updateLapTime(currentTime, lapTimingManager.getDeltaTime());
        }

        // Update delta time color
        long delta = lapTimingManager.getDeltaTime();
        if (delta > 0) {
            tvDeltaTime.setTextColor(Color.RED);
            tvDeltaTime.setText(getString(R.string.track_mode_delta_slower, LapTime.formatTime(Math.abs(delta))));
        } else if (delta < 0) {
            tvDeltaTime.setTextColor(Color.GREEN);
            tvDeltaTime.setText(getString(R.string.track_mode_delta_faster, LapTime.formatTime(Math.abs(delta))));
        } else {
            tvDeltaTime.setTextColor(Color.WHITE);
            tvDeltaTime.setText("--:--.---");
        }
    }

    /**
     * Show track selector dialog
     */
    private void showTrackSelector() {
        List<Track> tracks = trackDatabase.getAllTracks();
        String[] trackNames = new String[tracks.size()];

        for (int i = 0; i < tracks.size(); i++) {
            Track track = tracks.get(i);
            trackNames[i] = track.getName() + " (" + track.getCountry() + ")";
        }

        new AlertDialog.Builder(this)
                .setTitle("Select Track")
                .setItems(trackNames, (dialog, which) -> {
                    selectedTrack = tracks.get(which);
                    tvTrackName.setText(selectedTrack.getName());
                    trackDatabase.updateTrackLastUsed(selectedTrack.getId());
                })
                .setNeutralButton("Create New", (dialog, which) -> {
                    // TODO: Implement track creation mode
                    Toast.makeText(this, "Track creation coming soon!", Toast.LENGTH_SHORT).show();
                })
                .setCancelable(false)
                .show();
    }

    /**
     * Show session type selector
     */
    private void showSessionTypeSelector() {
        TrackSession.SessionType[] types = TrackSession.SessionType.values();
        String[] typeNames = new String[types.length];

        for (int i = 0; i < types.length; i++) {
            typeNames[i] = types[i].getDisplayName();
        }

        new AlertDialog.Builder(this)
                .setTitle("Select Session Type")
                .setItems(typeNames, (dialog, which) -> {
                    TrackSession.SessionType selectedType = types[which];
                    createSession(selectedType);
                })
                .setCancelable(false)
                .show();
    }

    /**
     * Start track session
     */
    private void startSession() {
        if (selectedTrack == null) {
            SnackbarHelper.showError(this,
                    "Please select a track first");
            return;
        }

        if (!hasPreciseLocation()) {
            // Without it no lap can be timed. A refusal is explained when the answer comes back.
            PermissionManager.requestLocationPermission(this);
            return;
        }

        showSessionTypeSelector();
    }

    /**
     * Create and start a new session
     */
    private void createSession(TrackSession.SessionType type) {
        if (!screenRecording.startSession()) {
            SnackbarHelper.showError(this,
                    "Session not started: GPS is not available, so no lap could be timed");
            return;
        }

        // Create session
        currentSession = new TrackSession(selectedTrack.getId(),
                selectedTrack.getName(), type);

        // Get vehicle info if available
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        String vehicleName = prefs.getString("vehicle_name", "");
        String driverName = prefs.getString("driver_name", "");

        currentSession.setVehicleName(vehicleName);
        currentSession.setDriverName(driverName);

        // Start session
        currentSession.startSession();
        sessionSaver = new SessionSaver(trackDatabase, currentSession);
        sessionSaver.save();
        lapTimingManager.startSession(selectedTrack, currentSession);

        isSessionActive = true;
        btnStartSession.setEnabled(false);
        btnEndSession.setEnabled(true);

        updateSessionUI();
        // Nothing of the session before stays on the screen
        lapTexts.startSession();
        showLapTexts();
        updateSectorTimes();
        if (lapTimerView != null) lapTimerView.reset();

        SnackbarHelper.showInfo(this,
                "Session started - Cross finish line to begin lap timing");
    }

    /**
     * End current session
     */
    private void endSession() {
        if (!isSessionActive) return;

        boolean saved = finishSession();
        btnStartSession.setEnabled(true);
        btnEndSession.setEnabled(false);

        updateSessionUI();

        if (!saved) {
            SnackbarHelper.showError(this, "This session could not be saved completely");
        }

        // Show session summary
        showSessionSummary();
    }

    /**
     * Stop the running session and save it
     *
     * @return true when the session and all its laps are saved
     */
    private boolean finishSession() {
        lapTimingManager.stopSession();
        screenRecording.endSession();
        currentSession.endSession();
        isSessionActive = false;

        // Final figures of the session, and any lap that could not be saved when it was completed
        return sessionSaver.save();
    }

    /**
     * Update session UI
     */
    private void updateSessionUI() {
        if (currentSession != null) {
            tvSessionInfo.setText(String.format("%s - %s",
                    currentSession.getSessionType().getDisplayName(),
                    currentSession.getFormattedDuration()));

            tvLapCount.setText(String.format(Locale.getDefault(), "Lap %d/%d",
                    currentSession.getTotalLaps() + 1,
                    currentSession.getValidLaps()));
        } else {
            tvSessionInfo.setText(R.string.track_mode_no_active_session);
            tvLapCount.setText(R.string.track_mode_lap_0_0);
        }
    }

    /**
     * Show session summary dialog
     */
    private void showSessionSummary() {
        if (currentSession == null) return;

        String summary = TrackText.sessionSummary(currentSession, unitSystem);

        new AlertDialog.Builder(this)
                .setTitle("Session Summary")
                .setMessage(summary)
                .setPositiveButton("OK", null)
                .setNeutralButton("View Details", (dialog, which) -> {
                    // TODO: Open detailed session view
                })
                .show();
    }

    // Lap timing listener callbacks
    @Override
    public void onLapStarted(int lapNumber) {
        runOnUiThread(() -> {
            tvLapCount.setText(String.format(Locale.getDefault(), "Lap %d", lapNumber));
            lapTexts.startLap();
            SnackbarHelper.showInfo(this,
                    "Lap " + lapNumber + " started");
        });
    }

    @Override
    public void onLapCompleted(LapTime lap) {
        runOnUiThread(() -> {
            // Save now, not at the end of the session: a crash later must not cost this lap
            if (isSessionActive) {
                sessionSaver.save();
            }

            lapTexts.completeLap(lap);
            showLapTexts();

            if (lap.isPurpleLap()) {
                tvBestLapTime.setTextColor(Color.parseColor("#9B59B6")); // Purple
                SnackbarHelper.showSuccess(this,
                        "New best lap! " + lap.getFormattedLapTime());
            }

            if (lap.isInvalidated()) {
                SnackbarHelper.showWarning(this,
                        "Lap invalidated");
            }

            updateSessionUI();
        });
    }

    @Override
    public void onSectorCompleted(int sector, long sectorTime) {
        runOnUiThread(() -> {
            lapTexts.completeSector(sectorTime);
            updateSectorTimes();
            SnackbarHelper.showInfo(this,
                    "Sector " + (sector + 1) + ": " + LapTime.formatTime(sectorTime));
        });
    }

    @Override
    public void onFinishLineApproaching(double distanceMeters) {
        runOnUiThread(() -> {
            // Flash lap timer card when approaching finish
            if (distanceMeters < 50) {
                lapTimerCard.setCardBackgroundColor(Color.YELLOW);
                updateHandler.postDelayed(() -> {
                    lapTimerCard.setCardBackgroundColor(Color.parseColor("#1E1E1E"));
                }, 200);
            }
        });
    }

    @Override
    public void onLapTimeUpdate(long currentLapTime, long predictedTotal, long delta) {
        runOnUiThread(() -> {
            lapTexts.runLap(currentLapTime);
            tvCurrentLapTime.setText(lapTexts.current());
            // Delta is updated in updateUI()
        });
    }

    @Override
    public void onLapInvalidated(String reason) {
        runOnUiThread(() -> {
            SnackbarHelper.showWarning(this,
                    "Lap invalid: " + reason);
        });
    }

    private void showLapTexts() {
        tvCurrentLapTime.setText(lapTexts.current());
        tvLastLapTime.setText(lapTexts.last());
        tvBestLapTime.setText(lapTexts.best());
    }

    /**
     * Update sector times display
     */
    private void updateSectorTimes() {
        sectorTimesLayout.removeAllViews();

        for (String sector : lapTexts.sectors()) {
            TextView sectorView = new TextView(this);
            sectorView.setText(sector);
            sectorView.setTextColor(Color.WHITE);
            sectorView.setPadding(16, 8, 16, 8);
            sectorTimesLayout.addView(sectorView);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.track_mode_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        } else if (item.getItemId() == R.id.action_track_history) {
            // TODO: Open track history
            Toast.makeText(this, "Track history coming soon!", Toast.LENGTH_SHORT).show();
            return true;
        } else if (item.getItemId() == R.id.action_track_settings) {
            // TODO: Open track settings
            Toast.makeText(this, "Track settings coming soon!", Toast.LENGTH_SHORT).show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * Update gauges and displays with live OBD data from the app's value store. A value that is not
     * there, as after the adapter drops, shows as no reading.
     */
    private void updateLiveData() {
        Double rpm = null;
        Double speed = null;
        try {
            ValueStore store = LinkService.get().values();
            rpm = LiveValues.number(store, 0x0C); // Engine speed
            speed = LiveValues.number(store, 0x0D); // Vehicle speed
        } catch (Exception e) {
            Log.e(TAG, "Error updating live data", e);
        }

        Float oldRpm = liveRpm;
        Float oldSpeed = shownSpeed;
        liveRpm = rpm == null ? null : rpm.floatValue();
        shownSpeed = TrackText.speed(speed == null ? null : speed.floatValue(), unitSystem);

        moveGauge(gaugeRpm, oldRpm, liveRpm);
        moveGauge(gaugeSpeed, oldSpeed, shownSpeed);
        tvRpm.setText(ReadingText.of(liveRpm, 0));
        tvSpeed.setText(ReadingText.of(shownSpeed, 0));

        // GPS data and G-forces come from TelemetryRecorder's own location and motion sensors
    }

    private static void moveGauge(AwesomeSpeedometer gauge, Float old, Float reading) {
        if (gauge == null) return;

        gauge.speedTo(reading == null ? 0 : reading, 500); // Animate to new value
        // The text changes between a number and none even if the needle stays where it is
        if ((old == null) != (reading == null)) gauge.invalidate();
    }
}
