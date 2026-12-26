package com.obddroid.ui.activities;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.obddroid.ui.components.VehicleInfoFooter;
import com.obddroid.utils.SnackbarHelper;
import com.obddroid.utils.HelpDialogUtils;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.FileProvider;

import com.obddroid.R;
import com.obddroid.scan.DiagnosticAnalyzer;
import com.obddroid.scan.ReportArtifacts;
import com.obddroid.scan.ReportBuilder;
import com.obddroid.scan.ScanConfiguration;
import com.obddroid.scan.ScanOrchestrator;
import com.obddroid.scan.ScanOutcome;
import com.obddroid.scan.ScanProgress;
import com.obddroid.scan.ScanReport;
import com.obddroid.scan.ScanResultsManager;
import com.obddroid.scan.StageResult;
import com.obddroid.services.VehicleManager;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.features.copilot.ui.CoPilotActivity;
import com.obddroid.utils.SystemBarColors;

public class ScanActivity extends AppCompatActivity implements ScanOrchestrator.ScanProgressListener {

    private static final String TAG = "ScanActivity";

    private TextView vehicleName;
    private TextView vehicleDetails;
    private TextView progressText;
    private TextView progressPercentage;
    private TextView currentStageText;
    private ProgressBar progressBar;
    private LinearLayout stagesContainer;
    private CardView resultsCard;
    private TextView resultsSummary;
    private CardView aiAnalysisCard;
    private TextView aiAnalysisText;
    private ProgressBar aiAnalysisProgress;
    private VehicleInfoFooter vehicleFooter;
    private View footerOverlay;
    // Buttons removed - now using menu items

    private ScanOrchestrator scanService;
    private boolean serviceBound = false;
    private ScanProgress progress = ScanProgress.of(0);
    private Map<Integer, View> stageViews = new HashMap<>();
    private ScanReport lastReport;
    private Menu optionsMenu;
    private final ScanScreenTeardown teardown = new ScanScreenTeardown();

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            ScanOrchestrator.LocalBinder binder = (ScanOrchestrator.LocalBinder) service;
            scanService = binder.getService();
            ScanProgress running = scanService.setProgressListener(ScanActivity.this);
            serviceBound = true;

            // Asked after registering: a scan that finishes right now is either found here or
            // reported to this screen (obd-e04).
            ScanReport unseen = ScanResultsManager.getInstance(ScanActivity.this).takeUnshownScan();
            if (unseen != null) {
                showResult(unseen);
            } else if (scanService.isScanning()) {
                // If scan is already running, update UI
                onScanStartInProgress();
                if (running != null) {
                    showProgressSoFar(running);
                }
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
            scanService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_scan);

        // Set navigation bar color to match footer
        SystemBarColors.setNavigationBar(getWindow(), androidx.core.content.ContextCompat.getColor(this, R.color.background_secondary));

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("Full Vehicle Scan");
        }

        initializeViews();
        setupListeners();
        loadVehicleInfo();

        // Bind to scan service
        Intent intent = new Intent(this, ScanOrchestrator.class);
        startService(intent); // Ensure service is created
        teardown.onBindRequested(bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE));
    }

    private void initializeViews() {
        vehicleName = findViewById(R.id.vehicle_name);
        vehicleDetails = findViewById(R.id.vehicle_details);
        progressText = findViewById(R.id.progress_text);
        progressPercentage = findViewById(R.id.progress_percentage);
        currentStageText = findViewById(R.id.current_stage_text);
        progressBar = findViewById(R.id.progress_bar);
        stagesContainer = findViewById(R.id.stages_container);
        resultsCard = findViewById(R.id.results_card);
        resultsSummary = findViewById(R.id.results_summary);
        aiAnalysisCard = findViewById(R.id.ai_analysis_card);
        aiAnalysisText = findViewById(R.id.ai_analysis_text);
        aiAnalysisProgress = findViewById(R.id.ai_analysis_progress);
        // Buttons removed - now using menu items

        vehicleFooter = findViewById(R.id.vehicle_footer);
        footerOverlay = findViewById(R.id.footer_overlay);
        if (vehicleFooter != null && footerOverlay != null) {
            vehicleFooter.setOverlayView(footerOverlay);
        }
    }

    private void setupListeners() {
        // Listeners moved to menu - onOptionsItemSelected handles all actions
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.menu_scan, menu);
        // Analyze with AI and Ask CoPilot both open CoPilot: gone in builds without it (obd-jln.7).
        if (!CoPilotFeature.isBuilt()) {
            menu.removeItem(R.id.action_analyze_ai);
            menu.removeItem(R.id.action_ask_copilot);
        }
        this.optionsMenu = menu;
        updateMenuState();
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_start_scan) {
            startScan();
            return true;
        } else if (id == R.id.action_analyze_ai) {
            runAIAnalysis();
            return true;
        } else if (id == R.id.action_share_report) {
            shareScanReport();
            return true;
        } else if (id == R.id.action_ask_copilot) {
            openCoPilot();
            return true;
        } else if (id == R.id.action_info) {
            showInfoDialog();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    private void updateMenuState() {
        if (optionsMenu == null) return;

        // Default: enable Start Scan, disable others (all visible but greyed out)
        setMenuItemEnabled(R.id.action_start_scan, true);
        setMenuItemEnabled(R.id.action_analyze_ai, false);
        setMenuItemEnabled(R.id.action_share_report, false);
        setMenuItemEnabled(R.id.action_ask_copilot, false);

        // The menu can be created after the service connected and showed a result
        if (lastReport != null) {
            enableResultActions(lastReport);
        }
    }

    private void enableResultActions(ScanReport report) {
        setMenuItemEnabled(R.id.action_start_scan, true);
        setMenuItemEnabled(R.id.action_analyze_ai, true);
        setMenuItemEnabled(R.id.action_ask_copilot, true);
        // Nothing is uploaded here: CoPilot sends the latest scan with the user's next message,
        // and only when CoPilot is on and its privacy dialog was accepted (obd-jln.6)
        setMenuItemEnabled(R.id.action_share_report, ensureReportArtifacts(report) != null);
    }

    private void setMenuItemEnabled(int menuItemId, boolean enabled) {
        if (optionsMenu != null) {
            MenuItem item = optionsMenu.findItem(menuItemId);
            if (item != null) {
                item.setEnabled(enabled);
            }
        }
    }

    private void loadVehicleInfo() {
        VehicleManager vehicleManager = VehicleManager.getInstance(this);

        String displayName = vehicleManager.getVehicleDisplayName();
        if (displayName != null && !displayName.isEmpty()) {
            vehicleName.setText(displayName);
        }

        String vin = vehicleManager.getCurrentVIN();
        if (vin != null && !vin.isEmpty()) {
            vehicleDetails.setText(getString(R.string.scan_vin_ready_for_comprehensive_format, vin));
        } else {
            vehicleDetails.setText(R.string.scan_ready_for_comprehensive_diagnostic);
        }
    }

    private void startScan() {
        if (!serviceBound || scanService == null) {
            showSnackbar("Scan service not ready", SnackbarHelper.MessageType.ERROR);
            return;
        }

        if (scanService.isScanning()) {
            showSnackbar("Scan already in progress", SnackbarHelper.MessageType.INFO);
            return;
        }

        // Reset UI
        stagesContainer.removeAllViews();
        stageViews.clear();
        progress = ScanProgress.of(0);
        resultsCard.setVisibility(View.GONE);
        setHeadlineWarning(false);

        // Update menu items - hide all during scan
        setMenuItemEnabled(R.id.action_start_scan, false);
        setMenuItemEnabled(R.id.action_analyze_ai, false);
        setMenuItemEnabled(R.id.action_share_report, false);
        setMenuItemEnabled(R.id.action_ask_copilot, false);

        // Start scan with default configuration
        ScanConfiguration config = ScanConfiguration.getDefault();
        scanService.startScan(config);
    }

    private void cancelScan() {
        if (serviceBound && scanService != null) {
            scanService.cancelScan();
        }
    }

    private void openCoPilot() {
        Intent intent = new Intent(this, CoPilotActivity.class);
        startActivity(intent);
    }

    private void onScanStartInProgress() {
        progressText.setText(R.string.scan_in_progress);

        // Update menu items - hide all during scan
        setMenuItemEnabled(R.id.action_start_scan, false);
        setMenuItemEnabled(R.id.action_analyze_ai, false);
        setMenuItemEnabled(R.id.action_share_report, false);
        setMenuItemEnabled(R.id.action_ask_copilot, false);
    }

    @Override
    public void onScanStarted(int totalStages) {
        runOnUiThread(teardown.whileOpen(() -> {
            progress = ScanProgress.of(totalStages);
            showProgressCount();
            progressText.setText(R.string.scan_starting_scan);
            currentStageText.setText(getResources().getQuantityString(
                    R.plurals.scan_stages_to_complete, totalStages, totalStages));

            vehicleDetails.setText(R.string.scan_scanning_in_progress_please_wait);
            setMenuItemEnabled(R.id.action_analyze_ai, false);
            setMenuItemEnabled(R.id.action_share_report, false);
            setMenuItemEnabled(R.id.action_ask_copilot, false);
        }));
    }

    @Override
    public void onStageStarted(int stageIndex, String stageName) {
        runOnUiThread(teardown.whileOpen(() -> {
            progress = progress.stageStarted(stageName);
            showStageRunning(stageIndex, stageName);
        }));
    }

    private void showStageRunning(int stageIndex, String stageName) {
        // Add stage to UI if not already present
        if (!stageViews.containsKey(stageIndex)) {
            View stageView = createStageView(stageName, "in_progress");
            stagesContainer.addView(stageView);
            stageViews.put(stageIndex, stageView);
        }

        updateStageView(stageIndex, stageName, "in_progress", null);

        currentStageText.setText(getString(R.string.scan_stage_format,
                stageIndex + 1, progress.getTotalStages(), stageName));
        progressText.setText(getString(R.string.scan_stage_running_format, stageName));
    }

    @Override
    public void onStageCompleted(int stageIndex, StageResult result) {
        runOnUiThread(teardown.whileOpen(() -> {
            progress = progress.stageCompleted(result);
            showProgressCount();
            showStageEnded(stageIndex, result);

            if (progress.isAllCompleted()) {
                currentStageText.setText(R.string.scan_all_stages_completed);
            }
        }));
    }

    private void showStageEnded(int stageIndex, StageResult result) {
        String status = result.isSuccess() ? "success" :
                       result.getStatus() == StageResult.Status.SKIPPED ? "skipped" : "failed";

        updateStageView(stageIndex, null, status, ScanOutcome.reasonFor(result));
    }

    private void showProgressCount() {
        progressBar.setMax(progress.getTotalStages());
        progressBar.setProgress(progress.getCompletedStages());
        progressPercentage.setText(getString(R.string.scan_percent_format, progress.getPercent()));
    }

    /** This screen opened in the middle of a scan: show what it was not told (obd-ijwv). */
    private void showProgressSoFar(ScanProgress running) {
        progress = running;
        showProgressCount();
        vehicleDetails.setText(R.string.scan_scanning_in_progress_please_wait);

        stagesContainer.removeAllViews();
        stageViews.clear();
        int stageIndex = 0;
        for (ScanProgress.FinishedStage stage : running.getFinishedStages()) {
            showStageRunning(stageIndex, stage.getName());
            showStageEnded(stageIndex, stage.getResult());
            stageIndex++;
        }
        if (running.getCurrentStage() != null) {
            showStageRunning(stageIndex, running.getCurrentStage());
        }
    }

    @Override
    public void onScanCompleted(ScanReport report) {
        runOnUiThread(teardown.whileOpen(() -> {
            // The service stored the report. Marked here and not there: a screen that closes
            // before this runs has shown nothing (obd-e04).
            ScanResultsManager.getInstance(this).markScanShown(report.getScanId());
            showResult(report);
        }));
    }

    private void showResult(ScanReport report) {
        this.lastReport = report;

        ScanOutcome outcome = ScanOutcome.of(report);
        progressBar.setMax(outcome.getTotalStages());
        progressBar.setProgress(outcome.getTotalStages());
        progressPercentage.setText(R.string.scan_percent_done);
        String headline = outcome.hasFailures()
                ? getResources().getQuantityString(R.plurals.scan_finished_stages_not_read,
                        outcome.getTotalStages(), outcome.getFailedStages(), outcome.getTotalStages())
                : getString(R.string.scan_scan_complete);
        progressText.setText(headline);
        setHeadlineWarning(outcome.hasFailures());
        currentStageText.setText(getString(R.string.scan_duration_seconds_format, String.valueOf(report.getTotalDurationMs() / 1000.0)));

        vehicleDetails.setText(outcome.getDetail());

        // Show results
        resultsCard.setVisibility(View.VISIBLE);
        resultsSummary.setText(report.getSummary());

        enableResultActions(report);

        showSnackbar(outcome.hasFailures()
                ? headline
                : "Scan complete! " + outcome.getTotalStages() + " stages finished",
            outcome.getMessageType());
    }

    /** The headline keeps its colour until the next scan starts. */
    private void setHeadlineWarning(boolean warning) {
        progressText.setTextColor(getColor(warning ? R.color.fault_warning : R.color.text_primary_dark));
    }

    private ReportArtifacts ensureReportArtifacts(ScanReport report) {
        if (report == null) {
            return null;
        }

        ReportArtifacts artifacts = report.getArtifacts();
        if (artifacts != null && artifactExists(artifacts)) {
            return artifacts;
        }

        try {
            ReportBuilder builder = new ReportBuilder(this);
            artifacts = builder.build(report);
            report.attachArtifacts(artifacts);
            return artifacts;
        } catch (IOException e) {
            showSnackbar("Unable to prepare report artifacts: " + e.getMessage(), SnackbarHelper.MessageType.ERROR);
            return null;
        }
    }

    private boolean artifactExists(ReportArtifacts artifacts) {
        if (artifacts == null) return false;
        return (artifacts.getArchiveFile() != null && artifacts.getArchiveFile().exists()) ||
               (artifacts.getMarkdownFile() != null && artifacts.getMarkdownFile().exists()) ||
               (artifacts.getJsonFile() != null && artifacts.getJsonFile().exists());
    }

    private void shareScanReport() {
        if (lastReport == null) {
            showSnackbar("Run a scan before sharing", SnackbarHelper.MessageType.INFO);
            return;
        }

        ReportArtifacts artifacts = ensureReportArtifacts(lastReport);
        if (artifacts == null) {
            return;
        }

        File shareFile = null;
        String mimeType = "application/zip";

        if (artifacts.getArchiveFile() != null && artifacts.getArchiveFile().exists()) {
            shareFile = artifacts.getArchiveFile();
            mimeType = "application/zip";
        } else if (artifacts.getMarkdownFile() != null && artifacts.getMarkdownFile().exists()) {
            shareFile = artifacts.getMarkdownFile();
            mimeType = "text/markdown";
        } else if (artifacts.getJsonFile() != null && artifacts.getJsonFile().exists()) {
            shareFile = artifacts.getJsonFile();
            mimeType = "application/json";
        } else {
            shareFile = writeSummaryToCache(lastReport);
            mimeType = "text/plain";
        }

        if (shareFile == null || !shareFile.exists()) {
            showSnackbar("No report file available to share", SnackbarHelper.MessageType.WARNING);
            return;
        }

        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".provider", shareFile);

        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType(mimeType);
        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
        shareIntent.putExtra(Intent.EXTRA_SUBJECT, "OBD-Droid Scan Report " + lastReport.getScanId());
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivity(Intent.createChooser(shareIntent, "Share Scan Report"));
        } catch (ActivityNotFoundException | SecurityException e) {
            showSnackbar("Unable to share report: " + e.getMessage(), SnackbarHelper.MessageType.ERROR);
        }
    }

    private File writeSummaryToCache(ScanReport report) {
        try {
            File cacheDir = new File(getCacheDir(), "scan_reports");
            if (!cacheDir.exists() && !cacheDir.mkdirs()) {
                return null;
            }

            File summaryFile = new File(cacheDir, report.getScanId() + "_summary.txt");
            try (FileWriter writer = new FileWriter(summaryFile, false)) {
                writer.write(report.getSummary());
            }
            return summaryFile;
        } catch (IOException e) {
            showSnackbar("Unable to create summary file: " + e.getMessage(), SnackbarHelper.MessageType.ERROR);
            return null;
        }
    }

    private void runAIAnalysis() {
        if (lastReport == null) {
            showSnackbar("No scan data available for analysis", SnackbarHelper.MessageType.INFO);
            return;
        }

        // AI diagnostic analysis is now integrated with CoPilot
        // Show message directing users to use CoPilot for analysis
        aiAnalysisCard.setVisibility(View.VISIBLE);
        aiAnalysisProgress.setVisibility(View.GONE);
        aiAnalysisText.setText(R.string.scan_ai_moved_to_copilot);
        
        

        // Ensure future taps jump straight into CoPilot
        

        // Launch CoPilot immediately so the user flows straight into analysis
        launchCoPilotAnalysis();
    }

    @Override
    public void onScanCancelled() {
        runOnUiThread(teardown.whileOpen(() -> {
            progressText.setText(R.string.scan_scan_cancelled);
            currentStageText.setText(R.string.scan_was_cancelled_by_user);
            vehicleDetails.setText(R.string.scan_cancelled_partial_data_may_be);

            
            
            setMenuItemEnabled(R.id.action_start_scan, true);
            setMenuItemEnabled(R.id.action_analyze_ai, false);
            setMenuItemEnabled(R.id.action_share_report, false);
            setMenuItemEnabled(R.id.action_ask_copilot, false);

            showSnackbar("Scan cancelled", SnackbarHelper.MessageType.WARNING);
        }));
    }

    @Override
    public void onScanFailed(Exception error) {
        runOnUiThread(teardown.whileOpen(() -> {
            progressText.setText(R.string.scan_scan_failed);
            currentStageText.setText(getString(R.string.scan_error_format, error.getMessage()));
            vehicleDetails.setText(R.string.scan_failed_please_try_again);

            
            
            setMenuItemEnabled(R.id.action_start_scan, true);
            setMenuItemEnabled(R.id.action_analyze_ai, false);
            setMenuItemEnabled(R.id.action_share_report, false);
            setMenuItemEnabled(R.id.action_ask_copilot, false);

            showSnackbar("Scan failed: " + error.getMessage(), SnackbarHelper.MessageType.ERROR);
        }));
    }

    private View createStageView(String stageName, String status) {
        LinearLayout stageLayout = new LinearLayout(this);
        stageLayout.setOrientation(LinearLayout.HORIZONTAL);
        stageLayout.setPadding(0, dpToPx(8), 0, dpToPx(8));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        );
        stageLayout.setLayoutParams(params);

        // Status icon
        TextView icon = new TextView(this);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
            dpToPx(24), dpToPx(24)
        );
        iconParams.gravity = Gravity.CENTER_VERTICAL;
        iconParams.setMarginEnd(dpToPx(12));
        icon.setLayoutParams(iconParams);
        icon.setGravity(Gravity.CENTER);
        icon.setTextSize(16);
        icon.setTag("icon");

        // Stage name, with the message under it
        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        textColumn.setLayoutParams(new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f
        ));

        TextView nameText = new TextView(this);
        nameText.setText(stageName);
        nameText.setTextColor(getColor(R.color.text_primary_dark));
        nameText.setTextSize(14);
        nameText.setTag("name");

        // Message text (initially hidden)
        TextView messageText = new TextView(this);
        messageText.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ));
        messageText.setTextColor(getColor(R.color.text_secondary_dark));
        messageText.setTextSize(12);
        messageText.setVisibility(View.GONE);
        messageText.setTag("message");

        stageLayout.addView(icon);
        textColumn.addView(nameText);
        textColumn.addView(messageText);
        stageLayout.addView(textColumn);

        updateStageStatus(stageLayout, status, null);

        return stageLayout;
    }

    private void updateStageView(int stageIndex, String stageName, String status, String message) {
        View stageView = stageViews.get(stageIndex);
        if (stageView != null && stageView instanceof LinearLayout) {
            if (stageName != null) {
                TextView nameText = stageView.findViewWithTag("name");
                if (nameText != null) {
                    nameText.setText(stageName);
                }
            }
            updateStageStatus((LinearLayout) stageView, status, message);
        }
    }

    private void updateStageStatus(LinearLayout stageLayout, String status, String message) {
        TextView icon = stageLayout.findViewWithTag("icon");
        TextView messageText = stageLayout.findViewWithTag("message");

        if (messageText != null) {
            messageText.setText(message);
            messageText.setVisibility(message != null ? View.VISIBLE : View.GONE);
        }

        if (icon != null) {
            switch (status) {
                case "pending":
                    icon.setText("○");
                    icon.setTextColor(getColor(R.color.text_secondary_dark));
                    break;
                case "in_progress":
                    icon.setText("⟳");
                    icon.setTextColor(getColor(R.color.colorPrimary));
                    break;
                case "success":
                    icon.setText("✓");
                    icon.setTextColor(getColor(R.color.fault_success));
                    break;
                case "skipped":
                    icon.setText("⊘");
                    icon.setTextColor(getColor(R.color.text_secondary_dark));
                    break;
                case "failed":
                    icon.setText("✗");
                    icon.setTextColor(getColor(R.color.fault_error));
                    break;
            }
        }
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    private void showSnackbar(String message, SnackbarHelper.MessageType type) {
        SnackbarHelper.showSnackbar(this, message, type);
    }

    private void launchCoPilotAnalysis() {
        Intent intent = new Intent(this, CoPilotActivity.class);
        intent.putExtra(CoPilotActivity.EXTRA_INITIAL_MESSAGE,
            "Analyze my latest scan results and tell me what's wrong. What should I fix first?");
        startActivity(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (scanService != null) {
            // The scan runs on in the service: it must not keep calling this closed screen (obd-d5x).
            scanService.clearProgressListener(this);
        }
        // The binding exists from the bind call on, connected or not; a callback already posted
        // finds the screen closed and does nothing (obd-vyz).
        if (teardown.close()) {
            unbindService(serviceConnection);
        }
        serviceBound = false;
    }

    private void showInfoDialog() {
        HelpDialogUtils.showHelpDialog(
            this,
            R.string.scan_info_title,
            R.string.scan_info_message,
            R.string.scan_info_ack,
            android.R.drawable.ic_menu_info_details
        );
    }
}
