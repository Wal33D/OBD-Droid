package com.obddroid.ui.activities;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseBooleanArray;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.LiveSelection;
import com.obddroid.connection.LiveValues;
import com.obddroid.legacybridge.LegacyValueScreens;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.link.value.ValueStore;
import com.obddroid.services.CsvLoggingService.CsvLoggingController;
import com.obddroid.services.CsvLoggingService.CsvLoggingState;
import com.obddroid.telemetry.GpsTelemetryManager;
import com.obddroid.telemetry.SensorTelemetryManager;
import com.obddroid.ui.adapters.ObdRecyclerAdapter;
import com.obddroid.ui.adapters.RowUpdates;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.ui.coordinators.CsvLoggingUiCoordinator;
import com.obddroid.utils.ReportFileWriter;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.utils.PermissionManager;
import com.obddroid.utils.HelpDialogUtils;
import com.obddroid.custompid.CustomPidIntegration;
import com.obddroid.custompid.CustomPidLoader;
import com.obddroid.utils.SystemBarColors;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * Live Data Activity
 *
 * Displays real-time OBD sensor data from the vehicle, including:
 * - Standard OBD PIDs (engine RPM, speed, temperature, etc.)
 * - GPS telemetry data (location, altitude, speed)
 * - Motion sensor data (acceleration, gyroscope)
 */
public class LiveDataActivity extends AppCompatActivity {

    private static final Logger log = Logger.getLogger(LiveDataActivity.class.getName());

    // UI Components
    private RecyclerView recyclerView;
    private ObdRecyclerAdapter recyclerAdapter;
    private VehicleInfoFooter vehicleInfoFooter;
    private View snackbarAnchor;
    private ActionMode actionMode;

    // The app's telemetry managers; this screen is one of their users from start to release
    private GpsTelemetryManager gpsTelemetryManager;
    private SensorTelemetryManager sensorTelemetryManager;

    // The app's value store and the keys the list shows
    private final ValueStore store = LinkService.get().values();
    private final Set<ValueKey> listedKeys = new HashSet<>();
    /** The setting "Values to read", as it was when the screen last came to the front. */
    private volatile LiveSelection selection = LiveSelection.all();
    private ValueStore.Subscription valueSubscription;
    /** A list rebuild is posted and has not run yet. */
    private final AtomicBoolean refreshPending = new AtomicBoolean();

    /**
     * Rebuilds the list when a value arrives under a key it does not show yet (vehicle discovery,
     * a sensor switched on), a value stops answering, values are cleared, or the connection to
     * the vehicle ends. Called on the link's thread.
     */
    private final ValueStore.Observer valueObserver = new ValueStore.Observer() {
        @Override
        public void onValue(ValueKey key, DecodedValue value, long atMillis) {
            boolean listed;
            synchronized (listedKeys) {
                listed = listedKeys.contains(key);
            }
            // A value the user did not choose never gets listed: no rebuild each time it arrives
            if (!listed && value.supportedPids() == null && selection.includes(store, key)) {
                postRefresh();
            }
        }

        @Override
        public void onUnavailable(int service, int pid) {
            postRefresh();
        }

        @Override
        public void onCleared(int service) {
            postRefresh();
        }

        @Override
        public void onVehicleValuesCleared() {
            postRefresh();
        }
    };

    /** Says when a recording starts and ends, and where its file is, while this screen shows. */
    private final CsvLoggingUiCoordinator recordingMessages = new CsvLoggingUiCoordinator(this,
        (enabled, message) -> tell(message),
        this::invalidateOptionsMenu);
    /** The notification permission was just refused; said once the screen is back in front. */
    private boolean notificationsRefused;

    // Broadcast receiver for custom PID changes
    private final BroadcastReceiver customPidChangeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            log.info("Received custom PID change broadcast - refreshing custom PIDs");
            CustomPidLoader.getInstance(LiveDataActivity.this).ensureLoaded();
            refreshList();
        }
    };

    // Update handler
    private Handler updateHandler = new Handler(Looper.getMainLooper());
    private static final long UPDATE_INTERVAL = 500; // Update every 500ms

    private final Runnable updateRunnable = new Runnable() {
        @Override
        public void run() {
            if (recyclerAdapter != null && recyclerAdapter.getItemCount() > 0) {
                // Just refresh the displayed values, don't rebuild the entire list
                RowUpdates.refreshed(recyclerAdapter);
            }
            updateHandler.postDelayed(this, UPDATE_INTERVAL);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_live_data);

        SystemBarColors.setNavigationBar(getWindow(), ContextCompat.getColor(this, R.color.background_secondary));

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Live Data");
        }

        initializeViews();
        initializeTelemetryManagers();
    }

    private void initializeViews() {
        recyclerView = findViewById(R.id.recycler_view);
        snackbarAnchor = findViewById(R.id.snackbar_anchor);

        // Setup RecyclerView with StaggeredGridLayoutManager (2 columns, vertical)
        StaggeredGridLayoutManager layoutManager =
            new StaggeredGridLayoutManager(2, StaggeredGridLayoutManager.VERTICAL);
        recyclerView.setLayoutManager(layoutManager);

        // Create adapter with grid tile layout
        recyclerAdapter = new ObdRecyclerAdapter(this, shownValues(), this::onSelectionChanged);
        recyclerView.setAdapter(recyclerAdapter);

        // Setup footer
        vehicleInfoFooter = findViewById(R.id.vehicle_footer);
        if (vehicleInfoFooter != null) {
            vehicleInfoFooter.attachBackHandler(this);
            vehicleInfoFooter.setOverlayView(findViewById(R.id.footer_overlay));
        }
    }

    /** Package-private for tests. */
    void initializeTelemetryManagers() {
        gpsTelemetryManager = GpsTelemetryManager.get(this);
        sensorTelemetryManager = SensorTelemetryManager.get(this);
    }

    @Override
    protected void onResume() {
        super.onResume();

        // The values to read may have changed in Settings; polling starts again with them below
        loadSelection();

        // Observe the live values
        if (valueSubscription == null) {
            valueSubscription = store.observe(LiveValues.SERVICE_01, ValueStore.ANY, valueObserver);
        }

        // Register broadcast receiver for custom PID changes
        LocalBroadcastManager.getInstance(this).registerReceiver(
            customPidChangeReceiver,
            new IntentFilter(CustomPidIntegration.ACTION_CUSTOM_PIDS_CHANGED)
        );

        // The custom PIDs are loaded at app start and after each edit; this waits for a load that
        // has not finished, and tries one that failed again
        CustomPidLoader.getInstance(this).ensureLoaded();

        // Start polling the vehicle's live data
        LinkService.get().liveDataUsers().begin(this);
        LinkService.get().link().startLiveData();
        log.info("Live data polling requested");

        // A recording may have started or ended while the screen was away
        recordingMessages.onResume();
        invalidateOptionsMenu();

        if (notificationsRefused) {
            notificationsRefused = false;
            tell(R.string.live_data_recording_without_notification);
        } else {
            // Show streaming notification
            SnackbarHelper.showInfo(this, "Streaming live data, hang tight!");
        }

        // Refresh adapter with current values (in case new ones were added while paused)
        refreshList();

        // Start updating the adapter
        updateHandler.post(updateRunnable);

        // Auto-start telemetry if enabled in preferences
        restoreTelemetryState();
    }

    @Override
    protected void onPause() {
        super.onPause();

        // Stop observing the live values
        cancelValueSubscription();
        recordingMessages.onPause();

        // Unregister broadcast receiver
        LocalBroadcastManager.getInstance(this).unregisterReceiver(customPidChangeReceiver);

        // Stop updates
        updateHandler.removeCallbacks(updateRunnable);

        // Only stop OBD polling if we're finishing (user leaving Live Data context)
        // Don't stop if just pausing for child activities (Charts, Dashboard, HUD)
        if (isFinishing()) {
            // A recording that still runs keeps the polling, and stops it when it ends
            LinkService.get().liveDataUsers().end(this);
            log.info("Live data polling no longer needed here (activity finishing)");
            releaseTelemetry();
        } else {
            log.info("Activity pausing but not finishing (child activity launched) - keeping OBD service active");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // Backup cleanup in case onPause() didn't run
        cancelValueSubscription();
        // A screen closed while it was in the background was not finishing in onPause()
        LinkService.get().liveDataUsers().end(this);
        // Also when the system closes or recreates the screen; a new one starts them again
        releaseTelemetry();

        log.info("=== LiveDataActivity destroyed ===");
    }

    /** Package-private for tests. */
    void tell(@StringRes int message) {
        SnackbarHelper.showInfo(this, getString(message));
    }

    /** Gives up GPS and the motion sensor, which go off unless another screen still uses them. */
    private void releaseTelemetry() {
        gpsTelemetryManager.release(this);
        sensorTelemetryManager.release(this);
    }

    private void cancelValueSubscription() {
        if (valueSubscription != null) {
            valueSubscription.cancel();
            valueSubscription = null;
        }
    }

    /** The values the list shows now: those in the store that the user chose to read. */
    private List<DecodedValue> shownValues() {
        List<DecodedValue> values = LiveValues.shown(store, selection);
        synchronized (listedKeys) {
            listedKeys.clear();
            for (DecodedValue v : values) {
                listedKeys.add(ValueKey.of(v));
            }
        }
        return values;
    }

    /** Posts one list rebuild to the main thread, however many new values arrive before it runs. */
    private void postRefresh() {
        if (refreshPending.compareAndSet(false, true)) {
            runOnUiThread(this::refreshList);
        }
    }

    /**
     * Reads the values to read from the settings. Called when the screen comes to the front and
     * after a sensor is switched on, which may add the sensor's values to a saved selection.
     */
    private void loadSelection() {
        selection = LiveSelection.load(PreferenceManager.getDefaultSharedPreferences(this), store);
    }

    /** Rebuilds the list from the value store. */
    private void refreshList() {
        refreshPending.set(false);
        if (recyclerAdapter != null) {
            recyclerAdapter.updateData(shownValues());
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_live_data, menu);

        // Update menu items based on current telemetry state
        updateMenuItems(menu);

        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        updateMenuItems(menu);
        return super.onPrepareOptionsMenu(menu);
    }

    private void updateMenuItems(Menu menu) {
        if (menu == null) return;

        // Update GPS telemetry menu item
        MenuItem gpsItem = menu.findItem(R.id.action_toggle_gps_telemetry);
        if (gpsItem != null) {
            boolean isActive = gpsTelemetryManager.isActive();
            gpsItem.setTitle(isActive ? "Disable GPS Telemetry" : "Enable GPS Telemetry");
            gpsItem.setIcon(R.drawable.ic_gps_24);
        }

        // Update motion sensor telemetry menu item
        MenuItem sensorItem = menu.findItem(R.id.action_toggle_motion_telemetry);
        if (sensorItem != null) {
            boolean isActive = sensorTelemetryManager.isActive();
            sensorItem.setTitle(isActive ? "Disable Motion Telemetry" : "Enable Motion Telemetry");
            sensorItem.setIcon(R.drawable.ic_sensors_24);
        }

        updateRecordingItem(menu);
    }

    /** Names what a tap does now, by whether a recording really runs. Package-private for tests. */
    static void updateRecordingItem(Menu menu) {
        MenuItem item = menu.findItem(R.id.action_toggle_recording);
        if (item != null) {
            item.setTitle(CsvLoggingState.isRecording()
                ? R.string.live_data_stop_recording : R.string.live_data_start_recording);
        }
    }

    /** An empty answer means the question was interrupted, not refused. Package-private for tests. */
    static boolean isNotificationRefusal(int requestCode, int[] grantResults) {
        return requestCode == PermissionManager.PERMISSION_REQUEST_NOTIFICATION
            && grantResults.length > 0
            && grantResults[0] != android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();

        if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id == R.id.action_toggle_gps_telemetry) {
            toggleGpsTelemetry();
            return true;
        } else if (id == R.id.action_toggle_motion_telemetry) {
            toggleMotionTelemetry();
            return true;
        } else if (id == R.id.action_toggle_recording) {
            CsvLoggingController.toggleLogging(this);
            return true;
        } else if (id == R.id.action_save_report) {
            showSaveReportDialog();
            return true;
        } else if (id == R.id.action_manage_custom_pids) {
            Intent intent = new Intent(this, CustomPidManagerActivity.class);
            startActivity(intent);
            return true;
        } else if (id == R.id.action_info) {
            showInfoDialog();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        onPermissionAnswer(requestCode, grantResults);
    }

    /** Package-private for tests. */
    void onPermissionAnswer(int requestCode, int[] grantResults) {
        if (isNotificationRefusal(requestCode, grantResults)) {
            // The screen comes to the front after this, and its own message would replace the line
            notificationsRefused = true;
        }

        if (requestCode == PermissionManager.PERMISSION_REQUEST_LOCATION) {
            if (grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                // Permission granted, start GPS telemetry
                log.info("Location permission granted, starting GPS telemetry");
                gpsTelemetryManager.start(this);
                SnackbarHelper.showSuccess(this, "GPS Telemetry enabled");
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
                prefs.edit().putBoolean("gps_telemetry_enabled", true).apply();

                // Refresh adapter and menu
                loadSelection();
                refreshList();
                invalidateOptionsMenu();
            } else {
                // Permission denied
                log.warning("Location permission denied by user");
                SnackbarHelper.showError(this, "GPS Telemetry requires location permission");
            }
        }
    }

    private void toggleGpsTelemetry() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);

        if (gpsTelemetryManager.isActive()) {
            gpsTelemetryManager.stop();
            SnackbarHelper.showInfo(this, "GPS Telemetry disabled");
            log.info("GPS Telemetry disabled by user");
            prefs.edit().putBoolean("gps_telemetry_enabled", false).apply();
        } else {
            // Check if we have location permissions before starting GPS
            if (!PermissionManager.hasLocationPermission(this)) {
                log.info("Location permission not granted, requesting...");
                PermissionManager.requestLocationPermission(this);
                SnackbarHelper.showInfo(this, "Location permission required for GPS Telemetry");
                return;
            }

            gpsTelemetryManager.start(this);
            SnackbarHelper.showSuccess(this, "GPS Telemetry enabled");
            log.info("GPS Telemetry enabled by user");
            prefs.edit().putBoolean("gps_telemetry_enabled", true).apply();
        }

        // Refresh adapter to show/hide fields
        loadSelection();
        refreshList();

        // Update menu
        invalidateOptionsMenu();
    }

    private void toggleMotionTelemetry() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);

        if (sensorTelemetryManager.isActive()) {
            sensorTelemetryManager.stop();
            SnackbarHelper.showInfo(this, "Motion Telemetry disabled");
            log.info("Motion Telemetry disabled by user");
            prefs.edit().putBoolean("sensor_telemetry_enabled", false).apply();
        } else {
            sensorTelemetryManager.start(this);
            SnackbarHelper.showSuccess(this, "Motion Telemetry enabled");
            log.info("Motion Telemetry enabled by user");
            prefs.edit().putBoolean("sensor_telemetry_enabled", true).apply();
        }

        // Refresh adapter to show/hide fields
        loadSelection();
        refreshList();

        // Update menu
        invalidateOptionsMenu();
    }

    private void restoreTelemetryState() {
        // Auto-start telemetry if it was enabled before
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);

        boolean gpsEnabled = prefs.getBoolean("gps_telemetry_enabled", false);
        boolean sensorEnabled = prefs.getBoolean("sensor_telemetry_enabled", false);

        if (gpsEnabled) {
            gpsTelemetryManager.start(this);
        }

        if (sensorEnabled) {
            sensorTelemetryManager.start(this);
        }

        // Refresh adapter after auto-start
        loadSelection();
        refreshList();
    }

    // ========== Selection Handler (for RecyclerView) ==========

    private void onSelectionChanged(int selectedCount) {
        if (selectedCount > 0) {
            if (actionMode == null) {
                actionMode = startActionMode(new ActionMode.Callback() {
                    @Override
                    public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                        MenuInflater inflater = mode.getMenuInflater();
                        inflater.inflate(R.menu.context_graph, menu);
                        return true;
                    }

                    @Override
                    public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                        return false;
                    }

                    @Override
                    public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                        int id = item.getItemId();

                        if (id == R.id.chart_selected) {
                            launchChartView();
                            mode.finish();
                            return true;
                        } else if (id == R.id.dashboard_selected) {
                            launchDashboardView();
                            mode.finish();
                            return true;
                        } else if (id == R.id.hud_selected) {
                            launchHudView();
                            mode.finish();
                            return true;
                        } else if (id == R.id.filter_selected) {
                            applyFilter();
                            mode.finish();
                            return true;
                        }

                        return false;
                    }

                    @Override
                    public void onDestroyActionMode(ActionMode mode) {
                        actionMode = null;
                        recyclerAdapter.clearSelection();
                    }
                });
            }
            actionMode.setTitle(selectedCount + " selected");
        } else {
            if (actionMode != null) {
                actionMode.finish();
            }
        }
    }

    // ========== Visualization Launchers ==========

    private void launchChartView() {
        List<ValueKey> selectedItems = recyclerAdapter.getSelectedItems();
        if (selectedItems.isEmpty()) {
            SnackbarHelper.showWarning(this, "Please select items to chart");
            return;
        }

        // The chart still takes the old engine's values
        int shown = LegacyValueScreens.openChart(this, selectedItems);
        if (shown == 0) {
            SnackbarHelper.showWarning(this, "The chart cannot show the selected values yet");
        }
    }

    private void launchDashboardView() {
        List<ValueKey> selectedItems = recyclerAdapter.getSelectedItems();
        if (selectedItems.isEmpty()) {
            SnackbarHelper.showWarning(this, "Please select items for dashboard");
            return;
        }

        // The dashboard still takes the old engine's values
        int shown = LegacyValueScreens.openDashboard(this, selectedItems);
        if (shown == 0) {
            SnackbarHelper.showWarning(this, "The dashboard cannot show the selected values yet");
        } else {
            log.info("Launching dashboard with " + shown + " items");
        }
    }

    private void launchHudView() {
        List<ValueKey> selectedItems = recyclerAdapter.getSelectedItems();
        if (selectedItems.isEmpty()) {
            SnackbarHelper.showWarning(this, "Please select items for HUD");
            return;
        }

        SnackbarHelper.showInfo(this, "HUD view needs adapter compatibility update");
        log.info("HUD view requested with " + selectedItems.size() + " items");
    }

    private void applyFilter() {
        List<ValueKey> selectedItems = recyclerAdapter.getSelectedItems();
        if (selectedItems.isEmpty()) {
            SnackbarHelper.showWarning(this, "Please select items to filter");
            return;
        }

        // Set list to filtered mode showing only selected items
        // TODO: Actually implement filtering by hiding non-selected items
        SnackbarHelper.showInfo(this, "Filter functionality coming soon");
        log.info("Filter requested for " + selectedItems.size() + " items");
    }

    // ========== Save Report ==========

    /**
     * Show dialog to choose export format (CSV or JSON)
     */
    private void showSaveReportDialog() {
        if (LiveValues.shown(store, selection).isEmpty()) {
            SnackbarHelper.showWarning(this, "No live data available to save");
            return;
        }

        Dialog dialog = new Dialog(this);
        dialog.setContentView(R.layout.dialog_export_ecu);
        dialog.setCancelable(true);

        TextView dialogTitle = dialog.findViewById(R.id.dialog_title);
        if (dialogTitle != null) dialogTitle.setText(R.string.live_data_save_live_data_report);

        View csvOption = dialog.findViewById(R.id.option_export_csv);
        if (csvOption != null) {
            csvOption.setOnClickListener(v -> {
                dialog.dismiss();
                exportCsv();
            });
        }

        View jsonOption = dialog.findViewById(R.id.option_export_json);
        if (jsonOption != null) {
            jsonOption.setOnClickListener(v -> {
                dialog.dismiss();
                exportJson();
            });
        }

        View cancelButton = dialog.findViewById(R.id.btn_cancel);
        if (cancelButton != null) {
            cancelButton.setOnClickListener(v -> dialog.dismiss());
        }

        dialog.show();
    }

    /**
     * Export live data to CSV
     */
    private void exportCsv() {
        try {
            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String filename = "live_data_" + timestamp + ".csv";
            // Built in memory, then saved through MediaStore (Documents/OBD-Droid) on Android 10+.
            String csv = new LiveDataReport(store, selection).csv();
            ReportFileWriter.writeText(this, filename, ReportFileWriter.MIME_CSV, csv);

            SnackbarHelper.showSuccess(this, "Saved to Documents/OBD-Droid/" + filename);
            log.info("Live data exported to CSV: " + filename);
        } catch (IOException e) {
            log.severe("Error exporting CSV: " + e.getMessage());
            SnackbarHelper.showError(this, "Failed to export CSV: " + e.getMessage());
        }
    }

    /**
     * Export live data to JSON
     */
    private void exportJson() {
        try {
            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String filename = "live_data_" + timestamp + ".json";

            // Build JSON structure
            java.util.Map<String, java.util.Map<String, Object>> data = new LiveDataReport(store, selection).pids();

            // Create wrapper object with metadata
            java.util.Map<String, Object> report = new java.util.HashMap<>();
            report.put("timestamp", timestamp);
            report.put("exportDate", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
            report.put("dataSource", "LiveData");
            report.put("pidCount", data.size());
            report.put("pids", data);

            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String json = gson.toJson(report);

            ReportFileWriter.writeText(this, filename, ReportFileWriter.MIME_JSON, json);

            SnackbarHelper.showSuccess(this, "Saved to Documents/OBD-Droid/" + filename);
            log.info("Live data exported to JSON: " + filename);
        } catch (IOException e) {
            log.severe("Error exporting JSON: " + e.getMessage());
            SnackbarHelper.showError(this, "Failed to export JSON: " + e.getMessage());
        }
    }

    private void showInfoDialog() {
        HelpDialogUtils.showHelpDialog(
            this,
            R.string.live_data_info_title,
            R.string.live_data_info_message,
            R.string.live_data_info_ack,
            android.R.drawable.ic_menu_info_details
        );
    }
}
