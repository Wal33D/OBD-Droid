package com.obddroid.features.fueleconomy.ui;

import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.snackbar.Snackbar;
import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveValues;
import com.obddroid.link.Clock;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.features.fueleconomy.data.FuelEconomyDataManager;
import com.obddroid.features.fueleconomy.data.FuelEconomyPreferences;
import com.obddroid.features.fueleconomy.data.FuelEconomyReportExporter;
import com.obddroid.features.fueleconomy.data.FuelUnits;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.utils.SystemBarColors;
import com.obddroid.utils.VehicleData;
import com.obddroid.utils.VehiclePreferences;

import java.util.logging.Logger;

/**
 * Fuel Economy Activity
 * Displays detailed fuel economy metrics including:
 * - Instantaneous and average MPG with historical bar chart
 * - Fuel level percentage
 * - Estimated range
 * - Current fuel flow rate
 * <p>
 * Live values come from {@link FuelObdReader}, the fuel rate from {@link FuelRateModel}, the tank size from
 * {@link TankCapacity}, and the views are in {@link FuelEconomyViews}. Calibration and the saved report
 * are {@link FuelCalibrationDialog} and {@link FuelEconomyReportDialog}. This class runs the once-a-second
 * update and the OBD listener.
 */
public class FuelEconomyActivity extends AppCompatActivity {

    private static final Logger log = Logger.getLogger(FuelEconomyActivity.class.getName());

    private static final long UPDATE_INTERVAL = 1000; // Update every second

    private FuelEconomyViews views;
    private VehicleInfoFooter vehicleInfoFooter;
    private View snackbarAnchor;

    private FuelEconomyDataManager dataManager;
    private FuelEconomyPreferences fuelEconomyPreferences;
    private VehicleManager vehicleManager;
    private final FuelObdReader obd = new FuelObdReader();

    /** Live Service 01 values from the app's value store; called on the link's thread. */
    private final ValueStore.Observer valueObserver = new ValueStore.Observer() {
        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            runOnUiThread(() -> {
                try {
                    updateFromOBDData(value);
                } catch (Exception e) {
                    log.warning("Error processing value change: " + e.getMessage());
                }
            });
        }
    };

    private ValueStore.Subscription valueSubscription;
    private FuelRateModel fuelRate;
    private FuelEconomyTracker tracker;
    private TankCapacity tankCapacity;
    private FuelCalibrationDialog calibrationDialog;
    private FuelEconomyReportDialog reportDialog;

    /** Package-private for tests. */
    Handler updateHandler;

    // Periodic update runnable (field-based for precise cleanup)
    private final Runnable updateRunnable = new Runnable() {
        @Override
        public void run() {
            updateDisplayedValues();
            updateHandler.postDelayed(this, UPDATE_INTERVAL);
        }
    };

    // A new or lost vehicle invalidates the tank size; a new one may need the tank prompt
    private final VehicleManager.VehicleChangeListener vehicleChangeListener =
            new VehicleManager.SimpleVehicleChangeListener() {
                @Override
                public void onVINChanged(String vin) {
                    runOnUiThread(() -> {
                        tracker.onVin(vin);
                        tankCapacity.clearCache();
                        tankCapacity.promptIfNeeded();
                    });
                }

                @Override
                public void onVehicleDecoded(VehicleData vehicleData) {
                    runOnUiThread(() -> {
                        tankCapacity.clearCache();
                        tankCapacity.promptIfNeeded();
                    });
                }

                @Override
                public void onVehicleDisconnected() {
                    runOnUiThread(() -> {
                        tracker.onVehicleForgotten();
                        tankCapacity.clearCache();
                    });
                }

                @Override
                public void onDecodingError(String error) {
                    // Also sent when reading the VIN timed out
                    runOnUiThread(() -> {
                        tracker.onVinNotRead();
                        tankCapacity.clearCache();
                    });
                }

                @Override
                public void onVINRetrievalFailed() {
                    runOnUiThread(() -> {
                        tracker.onVinNotRead();
                        tankCapacity.clearCache();
                    });
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fuel_economy);

        log.info("=== FuelEconomyActivity onCreate() ===");

        // Set status bar and navigation bar colors to match footer (dark grey #212121)
        SystemBarColors.setStatusBar(getWindow(), Color.parseColor("#212121"));
        SystemBarColors.setNavigationBar(getWindow(), androidx.core.content.ContextCompat.getColor(this, R.color.background_secondary));

        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Fuel Economy");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        views = new FuelEconomyViews(this, units());
        log.info("Views initialized");

        dataManager = new FuelEconomyDataManager(Clock.SYSTEM); // the value store's clock
        fuelEconomyPreferences = new FuelEconomyPreferences(this);
        vehicleManager = VehicleManager.getInstance(this);
        fuelRate = new FuelRateModel(obd, fuelEconomyPreferences, vehicleManager);
        tracker = new FuelEconomyTracker(obd, fuelRate::fuelRateGalH, dataManager, vehicleManager.getCurrentVIN());
        tankCapacity = new TankCapacity(this, vehicleManager, new VehiclePreferences(this), new TankCapacity.Host() {
            @Override
            public FuelUnits units() {
                return FuelEconomyActivity.this.units();
            }

            @Override
            public void showSnackbar(String message, int duration) {
                FuelEconomyActivity.this.showSnackbar(message, duration);
            }

            @Override
            public void refresh() {
                updateDisplayedValues();
            }
        });
        calibrationDialog = new FuelCalibrationDialog(this, fuelEconomyPreferences, vehicleManager,
            new FuelCalibrationDialog.Host() {
                @Override
                public FuelUnits units() {
                    return FuelEconomyActivity.this.units();
                }

                @Override
                public float appMpg() {
                    return dataManager.getLongTermAverage();
                }

                @Override
                public void onCalibrationSaved() {
                    tracker.onCalibrationSaved();
                }

                @Override
                public void showSnackbar(String message, int duration) {
                    FuelEconomyActivity.this.showSnackbar(message, duration);
                }
            });
        reportDialog = new FuelEconomyReportDialog(this, new FuelEconomyReportExporter(this),
            new FuelEconomyReportDialog.Source() {
                @Override
                public boolean hasData() {
                    return dataManager.hasData() || views.showsMpg();
                }

                @Override
                public FuelEconomyReportExporter.Snapshot snapshot() {
                    return buildReportSnapshot();
                }
            });

        updateHandler = new Handler(Looper.getMainLooper());

        valueSubscription = LinkService.get().values()
                .observe(LiveValues.SERVICE_01, ValueStore.ANY, valueObserver);

        setupFooterOverlay();

        vehicleManager.addListener(vehicleChangeListener);

        // Ask for the tank size once per vehicle
        tankCapacity.promptIfNeeded();
    }

    /** Takes the Units setting, which can change while this screen is in the background. Package-private for tests. */
    void applyUnits() {
        views.setUnits(units());
    }

    private FuelUnits units() {
        return FuelUnits.of(LiveValues.unitSystem(this));
    }

    /**
     * Wire up footer overlay to close footer when clicking outside
     */
    private void setupFooterOverlay() {
        vehicleInfoFooter = findViewById(R.id.vehicle_footer);
        snackbarAnchor = findViewById(R.id.content_frame);  // Use content frame for snackbar creation
        View overlay = findViewById(R.id.footer_overlay);

        if (vehicleInfoFooter != null && overlay != null) {
            vehicleInfoFooter.setOverlayView(overlay);
            log.info("Footer overlay wired up successfully");
        }
    }

    /**
     * Show a snackbar anchored above the vehicle footer
     */
    private void showSnackbar(String message, int duration) {
        Snackbar snackbar = Snackbar.make(snackbarAnchor, message, duration);
        snackbar.setAnchorView(vehicleInfoFooter);  // Position above the footer
        snackbar.getView().setElevation(6f);  // Lower than footer's 8f so it slides from behind
        snackbar.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        log.info("=== FuelEconomyActivity onResume() ===");

        applyUnits();

        // Always request live data polling to ensure OBD data is being collected,
        // even when values are stored already (e.g. when navigating from LiveDataActivity).
        // The PIDs this screen reads are polled even if "Values to read" leaves them out.
        try {
            LinkService.get().liveDataUsers().begin(this);
            LinkService.get().link().startLiveData(FuelObdReader.PIDS);
        } catch (Exception e) {
            log.warning("Failed to request Live Data service: " + e.getMessage());
        }

        startPeriodicUpdates();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPeriodicUpdates();

        // Only stop OBD polling if we're finishing (user leaving Fuel Economy)
        // Keep polling active if just pausing temporarily
        if (isFinishing()) {
            LinkService.get().liveDataUsers().end(this);
            log.info("Live data polling no longer needed here (activity finishing)");
        } else {
            log.info("Activity pausing but not finishing - keeping OBD service active");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // A screen closed while it was in the background was not finishing in onPause()
        LinkService.get().liveDataUsers().end(this);

        if (valueSubscription != null) {
            valueSubscription.cancel();
            valueSubscription = null;
        }

        if (vehicleManager != null) {
            vehicleManager.removeListener(vehicleChangeListener);
        }

        log.info("=== FuelEconomyActivity destroyed ===");
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        getMenuInflater().inflate(R.menu.fuel_economy_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        int itemId = item.getItemId();

        if (itemId == R.id.action_info) {
            showInfoDialog();
            return true;
        } else if (itemId == R.id.action_calibrate) {
            calibrationDialog.show(fuelRate.calibratedVE());
            return true;
        } else if (itemId == R.id.action_save_report) {
            reportDialog.show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showInfoDialog() {
        boolean mapAvailable = fuelRate.usesMap();
        boolean calibrated = mapAvailable && fuelRate.calibratedVE() != null;

        new android.app.AlertDialog.Builder(this)
            .setTitle("Fuel Economy")
            .setMessage(FuelEconomyFormat.infoMessage(mapAvailable, calibrated, units()))
            .setPositiveButton("Got it", null)
            .show();
    }

    private FuelEconomyReportExporter.Snapshot buildReportSnapshot() {
        FuelEconomyReportExporter.Snapshot snapshot = new FuelEconomyReportExporter.Snapshot();

        String vin = vehicleManager.getCurrentVIN();
        snapshot.vin = vin;

        VehicleData vehicleData = vehicleManager.getCurrentVehicleData();
        if (vehicleData != null) {
            snapshot.vehicleName = vehicleData.getDisplayName();
        }

        views.fill(snapshot);

        snapshot.setHistory(dataManager.getHistoricalData());

        if (!TextUtils.isEmpty(vin)) {
            snapshot.veCalibrated = fuelEconomyPreferences.isCalibrated(vin);
            snapshot.tankCapacityGallons = fuelEconomyPreferences.getTankCapacity(vin);
        }

        snapshot.statusDetail = null;
        return snapshot;
    }

    private void startPeriodicUpdates() {
        updateHandler.postDelayed(updateRunnable, UPDATE_INTERVAL);
    }

    private void stopPeriodicUpdates() {
        // Precise callback removal - matches LiveDataActivity pattern
        updateHandler.removeCallbacks(updateRunnable);
    }

    private void updateFromOBDData(DecodedValue value) {
        if (!value.hasNumber()) return;

        switch (value.pid()) {
            case 0x0D: // Vehicle speed (km/h)
            case 0x0C: // Engine RPM
            case 0x04: // Engine load
            case 0x2F: // Fuel tank level (%)
                updateMPGCalculation();
                break;
        }
    }

    /**
     * Fuel flow, instant and average MPG, chart, fuel level and range from the current readings. MPG is
     * paused below 1 mph; what has no reading now, as after a disconnect, is shown as "--".
     */
    private FuelEconomyTracker.Reading updateMPGCalculation() {
        FuelEconomyTracker.Reading reading = tracker.update();
        views.showFuelFlow(reading.fuelFlowGalH);
        views.showInstantMpg(reading.instantMpg);
        views.showAverageMpg(reading.averageMpg());
        views.showHistory(reading.history);
        views.showFuelLevel(reading.fuelLevelPercent);
        views.showRange(reading.rangeMiles(tankCapacity.gallons()));
        return reading;
    }

    /** Once a second: status, MPG, fuel level, throttle and time to empty, pulled as a backup to the listener. */
    private void updateDisplayedValues() {
        try {
            views.showVehicleStatus(obd.speedMph());
            FuelEconomyTracker.Reading reading = updateMPGCalculation();
            views.showThrottle(obd.throttle());
            views.showTimeToEmpty(reading.timeToEmpty(tankCapacity.gallons()));
        } catch (Exception e) {
            log.warning("updateDisplayedValues error: " + e.getMessage());
        }
    }
}
