package com.obddroid.ui.activities;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.obddroid.R;
import com.obddroid.services.FaultCodeScan;
import com.obddroid.services.FaultCodeService;
import com.obddroid.services.ScannedCar;
import com.obddroid.services.VehicleManager;
import com.obddroid.ui.adapters.FaultCodeListAdapter;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.features.faultcodes.data.FaultCodeReportExporter;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.utils.HelpDialogUtils;
import com.obddroid.utils.SystemBarColors;
import com.obddroid.utils.VehicleData;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Activity for displaying fault codes (DTCs) from the vehicle.
 * Shows current and pending fault codes with ability to scan and clear codes.
 */
public class FaultCodesActivity extends AppCompatActivity {

    private static final Logger log = Logger.getLogger(FaultCodesActivity.class.getSimpleName());

    // UI components
    private CardView milStatusCard;
    private ImageView milStatusIcon;
    private TextView milStatusText;
    private TextView milStatusSubtitle;
    private RecyclerView faultCodesList;
    ProgressBar progressBar;
    Button scanButton;
    LinearLayout emptyView;
    private VehicleInfoFooter vehicleInfoFooter;

    // Service and adapter
    FaultCodeService faultCodeService;
    private FaultCodeListAdapter adapter;
    private FaultCodeReportExporter reportExporter;

    // State
    List<FaultCodeService.FaultCodeInfo> currentCodes = Collections.emptyList();
    private boolean isScanning;
    /** The scan on screen, or null when there is none to report. */
    FaultCodeScan currentScan;

    // The codes belong to one car. Each of these comes once it is known which car is connected, or
    // that its VIN stays unknown
    private final VehicleManager.VehicleChangeListener vehicleChangeListener =
            new VehicleManager.SimpleVehicleChangeListener() {
                @Override
                public void onVINChanged(String vin) {
                    checkCar();
                }

                @Override
                public void onVehicleDecoded(VehicleData vehicleData) {
                    checkCar();
                }

                @Override
                public void onVINRetrievalFailed() {
                    checkCar();
                }

                @Override
                public void onDecodingError(String error) {
                    checkCar();
                }

                private void checkCar() {
                    runOnUiThread(() -> dropCodesOfAnotherCar());
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_fault_codes);

        SystemBarColors.setNavigationBar(getWindow(), ContextCompat.getColor(this, R.color.background_secondary));

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.fault_codes_title);
        }

        faultCodeService = new FaultCodeService();
        reportExporter = new FaultCodeReportExporter(this);

        initializeViews();
        setupClickListeners();

        vehicleInfoFooter = findViewById(R.id.vehicle_footer);
        if (vehicleInfoFooter != null) {
            vehicleInfoFooter.attachBackHandler(this);
            vehicleInfoFooter.setOverlayView(findViewById(R.id.footer_overlay));
        }

        showEmptyState();
        VehicleManager.getInstance(this).addListener(vehicleChangeListener);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        VehicleManager.getInstance(this).removeListener(vehicleChangeListener);
    }

    private void initializeViews() {
        milStatusCard = findViewById(R.id.mil_status_card);
        milStatusIcon = findViewById(R.id.mil_status_icon);
        milStatusText = findViewById(R.id.mil_status_text);
        milStatusSubtitle = findViewById(R.id.mil_status_subtitle);
        milStatusSubtitle.setSingleLine(false);  // it may name the lists that were not read
        faultCodesList = findViewById(R.id.fault_codes_list);
        progressBar = findViewById(R.id.progress_bar);
        scanButton = findViewById(R.id.scan_button);
        emptyView = findViewById(R.id.empty_view);

        faultCodesList.setLayoutManager(new LinearLayoutManager(this));
        faultCodesList.setNestedScrollingEnabled(false);

        adapter = new FaultCodeListAdapter();
        faultCodesList.setAdapter(adapter);
        adapter.setOnCodeClickListener(code -> openFaultCodeDetails(code));
    }

    private void setupClickListeners() {
        scanButton.setOnClickListener(v -> startScan());
    }

    private void openFaultCodeDetails(FaultCodeService.FaultCodeInfo code) {
        Intent intent = new Intent(this, FaultCodeDetailsActivity.class);
        intent.putExtra(FaultCodeDetailsActivity.EXTRA_FAULT_CODE, code.code);
        intent.putExtra(FaultCodeDetailsActivity.EXTRA_FAULT_DESCRIPTION, code.description);
        intent.putExtra(FaultCodeDetailsActivity.EXTRA_CODE_TYPE, code.type.name());
        intent.putExtra(FaultCodeDetailsActivity.EXTRA_HAS_FREEZE, code.mayHaveFreeze);
        intent.putExtra(FaultCodeDetailsActivity.EXTRA_ECU, code.ecu);
        if (currentScan != null) {
            intent.putExtra(FaultCodeDetailsActivity.EXTRA_CAR, currentScan.car());
        }
        startActivity(intent);
    }

    void startScan() {
        startScan(false);
    }

    private void startScan(boolean isVerificationScan) {
        if (isScanning) {
            log.fine("Scan request ignored – already scanning");
            return;
        }

        isScanning = true;
        showProgress();

        // Show appropriate message during verification
        if (isVerificationScan) {
            scanButton.setText(R.string.fault_codes_verifying);
            SnackbarHelper.showInfo(this, "Checking if codes are cleared...",
                SnackbarHelper.Duration.SHORT);
        }

        faultCodeService.scanAllCodes()
            .thenAccept(scan -> runOnUiThread(() -> {
                if (isVerificationScan) {
                    handleVerificationComplete(scan);
                } else {
                    handleScanComplete(scan);
                }
            }))
            .exceptionally(error -> {
                runOnUiThread(() -> handleScanError(error));
                return null;
            });
    }

    private void handleScanComplete(FaultCodeScan scan) {
        isScanning = false;
        hideProgress();
        showScan(scan);
        dropCodesOfAnotherCar();  // the car can have changed during the scan
    }

    /** What is connected now, as seen from the car the codes were read from. */
    ScannedCar.Connected connectedTo(ScannedCar car) {
        return car.connected();
    }

    /**
     * Takes the scan off the page, and says so, when another car is connected than the one it read.
     * Without a vehicle it stays readable.
     *
     * @return true if it was taken off
     */
    boolean dropCodesOfAnotherCar() {
        if (currentScan == null || isDestroyed()
                || connectedTo(currentScan.car()) != ScannedCar.Connected.OTHER_CAR) {
            return false;
        }
        log.info("Another car is connected: its codes have not been read, the last scan is dropped");
        currentCodes = Collections.emptyList();
        showEmptyState();
        SnackbarHelper.showWarning(this, getString(R.string.fault_codes_other_car), SnackbarHelper.Duration.LONG);
        return true;
    }

    /** Shows what the scan found, and which lists it could not read, or not in full. */
    private void showScan(FaultCodeScan scan) {
        currentCodes = new ArrayList<>(scan.codes());
        if (!currentCodes.isEmpty()) {
            showFaultCodes(scan);
        } else if (scan.confirmsNoCodes()) {
            showNoCodesState(scan);
        } else {
            showNotFullyReadState(scan);
        }
    }

    private void handleVerificationComplete(FaultCodeScan scan) {
        isScanning = false;
        hideProgress();

        String message = verificationMessage(scan);
        if (scan.confirmsNoCodes() && scan.isComplete()) {
            SnackbarHelper.showSuccess(this, message, SnackbarHelper.Duration.LONG);
        } else {
            SnackbarHelper.showWarning(this, message, SnackbarHelper.Duration.LONG);
        }
        showScan(scan);
        dropCodesOfAnotherCar();

        log.info("Verification complete. " + currentCodes.size() + " codes remain");
    }

    /** What the scan after a clear proves. "All cleared" needs an answer for every list it covers. */
    static String verificationMessage(FaultCodeScan scan) {
        int count = scan.codes().size();
        int permanentCount = scan.count(FaultCodeService.CodeType.PERMANENT);
        String message;
        if (scan.confirmsNoCodes()) {
            message = scan.isComplete()
                ? "✓ All fault codes cleared successfully!"
                : "Confirmed and pending codes cleared";
        } else if (count == 0) {
            message = "Could not check that all codes are cleared";
        } else if (permanentCount == count) {
            message = permanentCount + " permanent code" + (permanentCount > 1 ? "s" : "")
                + " remain (can't be cleared with scan tool)";
        } else {
            message = count + " code" + (count > 1 ? "s" : "") + " still present after clearing";
        }
        return scan.isComplete() ? message : message + "; " + scan.missingText();
    }

    private void handleScanError(Throwable error) {
        log.severe("Fault code scan failed: " + error);
        isScanning = false;
        currentCodes = Collections.emptyList();

        hideProgress();
        showEmptyState();

        String message = extractErrorMessage(error);
        SnackbarHelper.showError(this,
            getString(R.string.fault_codes_scan_failed, message),
            SnackbarHelper.Duration.LONG);
    }

    void clearCodes() {
        if (isScanning) {
            log.fine("Clear request ignored – operation already in progress");
            SnackbarHelper.showInfo(this, "Scan operation in progress. Please wait...");
            return;
        }

        if (currentCodes.isEmpty()) {
            log.fine("Clear request ignored – no codes to clear");
            SnackbarHelper.showInfo(this, "No fault codes to clear. Scan for codes first.");
            return;
        }

        if (!mayClear()) {
            return;
        }

        // Show confirmation dialog
        new AlertDialog.Builder(this)
            .setTitle("Clear Fault Codes")
            .setMessage("Are you sure you want to clear all fault codes? This action cannot be undone.")
            .setPositiveButton("Clear", (dialog, which) -> clearConfirmed())
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** The user confirmed the clear. The car can have changed while the dialog was open. */
    void clearConfirmed() {
        if (mayClear()) {
            performClearCodes();
        }
    }

    /** True only when the car whose codes are on screen is the one a clear would reach; says why if not. */
    private boolean mayClear() {
        if (currentScan == null || dropCodesOfAnotherCar()) {
            return false;
        }
        if (connectedTo(currentScan.car()) == ScannedCar.Connected.NONE) {
            SnackbarHelper.showWarning(this, getString(R.string.fault_codes_clear_connect_first));
            return false;
        }
        return true;
    }

    void performClearCodes() {
        isScanning = true;
        showProgress();

        faultCodeService.clearFaultCodes()
            .thenAccept(success -> runOnUiThread(() -> {
                if (success) {
                    log.info("Fault codes cleared successfully - rescanning in 3 seconds");

                    // Show success message
                    SnackbarHelper.showSuccess(this,
                        getString(R.string.fault_codes_clear_success),
                        SnackbarHelper.Duration.SHORT);

                    // Take the old codes away. Whether none is left is known after the rescan
                    currentCodes = Collections.emptyList();
                    showEmptyState();
                    showProgress();

                    // Show "waiting to rescan" message
                    scanButton.postDelayed(() -> {
                        SnackbarHelper.showInfo(this,
                            "Verifying codes are cleared...",
                            SnackbarHelper.Duration.SHORT);
                    }, 1000);

                    // Wait 3 seconds before rescanning to give ECU time to reset
                    scanButton.postDelayed(() -> {
                        log.info("Starting automatic verification scan after clearing codes");
                        isScanning = false;  // Reset flag before rescan
                        startScan(true);  // Pass true for verification scan
                    }, 3000);
                } else {
                    handleClearRefused();
                }
            }))
            .exceptionally(error -> {
                runOnUiThread(() -> {
                    isScanning = false;
                    hideProgress();
                    String message = extractErrorMessage(error);
                    SnackbarHelper.showError(this,
                        getString(R.string.fault_codes_clear_failed, message),
                        SnackbarHelper.Duration.LONG);
                });
                return null;
            });
    }

    /** The vehicle refused the clear: the codes stay on screen, and the page can scan and clear again. */
    void handleClearRefused() {
        isScanning = false;
        hideProgress();
        SnackbarHelper.showError(this,
            getString(R.string.fault_codes_clear_refused),
            SnackbarHelper.Duration.LONG);
    }

    private void showFaultCodes(FaultCodeScan scan) {
        List<FaultCodeService.FaultCodeInfo> codes = scan.codes();
        currentScan = scan;
        emptyView.setVisibility(View.GONE);
        faultCodesList.setVisibility(View.VISIBLE);
        milStatusCard.setVisibility(View.VISIBLE);

        int cardColor = ContextCompat.getColor(this, R.color.fault_error);
        int iconColor = ContextCompat.getColor(this, R.color.text_primary_dark);
        milStatusCard.setCardBackgroundColor(cardColor);
        milStatusIcon.setColorFilter(iconColor);

        int count = codes.size();
        String header = getResources().getQuantityString(R.plurals.fault_codes_count, count, count);
        milStatusText.setText(header);

        milStatusSubtitle.setText(summary(scan));

        adapter.setFaultCodes(codes);
        scanButton.setText(R.string.fault_codes_button_rescan);
    }

    /** The line under the heading: how many codes of each type, so a permanent code is not a confirmed one. */
    static String summary(FaultCodeScan scan) {
        return scan.countsText();
    }

    private void showNoCodesState(FaultCodeScan scan) {
        showStatusOnly(scan, R.color.fault_success, getString(R.string.fault_codes_no_codes),
                scan.isComplete() ? getString(R.string.fault_codes_engine_ok) : scan.missingText());
    }

    /** No code was found, but a list or part of one is missing, so this is not "no fault codes". */
    private void showNotFullyReadState(FaultCodeScan scan) {
        showStatusOnly(scan, R.color.fault_warning, FaultCodeScan.NOT_FULLY_READ, scan.missingText());
    }

    private void showStatusOnly(FaultCodeScan scan, int cardColorId, String text, String subtitle) {
        currentScan = scan;
        emptyView.setVisibility(View.GONE);
        faultCodesList.setVisibility(View.GONE);
        milStatusCard.setVisibility(View.VISIBLE);

        int cardColor = ContextCompat.getColor(this, cardColorId);
        int iconColor = ContextCompat.getColor(this, R.color.text_primary_dark);
        milStatusCard.setCardBackgroundColor(cardColor);
        milStatusIcon.setColorFilter(iconColor);

        milStatusText.setText(text);
        milStatusSubtitle.setText(subtitle);

        adapter.setFaultCodes(Collections.emptyList());
        scanButton.setText(R.string.fault_codes_button_rescan);
    }

    void showEmptyState() {
        emptyView.setVisibility(View.VISIBLE);
        faultCodesList.setVisibility(View.GONE);
        milStatusCard.setVisibility(View.GONE);
        currentScan = null;

        adapter.setFaultCodes(Collections.emptyList());
        scanButton.setText(R.string.fault_codes_button_scan);
    }

    private void showProgress() {
        progressBar.setVisibility(View.VISIBLE);
        emptyView.setVisibility(View.GONE);
        scanButton.setEnabled(false);
    }

    private void hideProgress() {
        progressBar.setVisibility(View.GONE);
        scanButton.setEnabled(true);
    }

    private String extractErrorMessage(Throwable throwable) {
        if (throwable instanceof CompletionException || throwable instanceof ExecutionException) {
            Throwable cause = throwable.getCause();
            if (cause != null) {
                return extractErrorMessage(cause);
            }
        }
        if (throwable == null || throwable.getMessage() == null || throwable.getMessage().trim().isEmpty()) {
            return getString(R.string.fault_codes_generic_error);
        }
        return throwable.getMessage();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.fault_codes_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        } else if (id == R.id.action_rescan) {
            startScan();
            return true;
        } else if (id == R.id.action_clear_codes) {
            clearCodes();
            return true;
        } else if (id == R.id.action_save_report) {
            showSaveReportDialog();
            return true;
        } else if (id == R.id.action_info) {
            showInfoDialog();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showSaveReportDialog() {
        if (currentScan == null) {
            SnackbarHelper.showInfo(this, "Scan fault codes before saving a report.");
            return;
        }

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_export_ecu);
        dialog.setCancelable(true);

        TextView dialogTitle = dialog.findViewById(R.id.dialog_title);
        if (dialogTitle != null) {
            dialogTitle.setText(getString(R.string.fault_codes_report_title));
        }

        View csvOption = dialog.findViewById(R.id.option_export_csv);
        if (csvOption != null) {
            csvOption.setOnClickListener(v -> {
                dialog.dismiss();
                exportFaultCodesCsv();
            });
        }

        View jsonOption = dialog.findViewById(R.id.option_export_json);
        if (jsonOption != null) {
            jsonOption.setOnClickListener(v -> {
                dialog.dismiss();
                exportFaultCodesJson();
            });
        }

        View cancelButton = dialog.findViewById(R.id.btn_cancel);
        if (cancelButton != null) {
            cancelButton.setOnClickListener(v -> dialog.dismiss());
        }

        dialog.show();
    }

    private void exportFaultCodesCsv() {
        try {
            String header = milStatusText != null ? milStatusText.getText().toString() : null;
            String subtitle = milStatusSubtitle != null ? milStatusSubtitle.getText().toString() : null;
            String location = reportExporter.exportToCsv(currentScan, header, subtitle);
            SnackbarHelper.showSuccess(this, "Fault code report saved: " + location, SnackbarHelper.Duration.LONG);
        } catch (IOException e) {
            SnackbarHelper.showError(this, "Failed to export fault code report: " + e.getMessage(), SnackbarHelper.Duration.LONG);
            log.log(Level.SEVERE, "Fault code CSV export failed", e);
        }
    }

    private void exportFaultCodesJson() {
        try {
            String header = milStatusText != null ? milStatusText.getText().toString() : null;
            String subtitle = milStatusSubtitle != null ? milStatusSubtitle.getText().toString() : null;
            String location = reportExporter.exportToJson(currentScan, header, subtitle);
            SnackbarHelper.showSuccess(this, "Fault code report saved: " + location, SnackbarHelper.Duration.LONG);
        } catch (IOException | JSONException e) {
            SnackbarHelper.showError(this, "Failed to export fault code report: " + e.getMessage(), SnackbarHelper.Duration.LONG);
            log.log(Level.SEVERE, "Fault code JSON export failed", e);
        }
    }

    private void showInfoDialog() {
        HelpDialogUtils.showHelpDialog(
            this,
            R.string.fault_codes_info_title,
            R.string.fault_codes_info_message,
            R.string.fault_codes_info_ack,
            android.R.drawable.ic_menu_info_details
        );
    }
}
