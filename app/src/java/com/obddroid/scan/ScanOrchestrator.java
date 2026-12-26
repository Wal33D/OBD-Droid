package com.obddroid.scan;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import androidx.preference.PreferenceManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;
import com.obddroid.scan.stages.ComponentTestStage;
import com.obddroid.scan.stages.FreshEcuDiscoveryStage;
import com.obddroid.scan.stages.FaultCodeStage;
import com.obddroid.scan.stages.FreezeFrameStage;
import com.obddroid.scan.stages.LiveDataStage;
import com.obddroid.scan.stages.MonitorTestStage;
import com.obddroid.scan.stages.PendingDtcStage;
import com.obddroid.scan.stages.PermanentDtcStage;
import com.obddroid.scan.stages.VehicleInfoStage;
import com.obddroid.ui.activities.MainActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.json.JSONException;

/**
 * Foreground service that orchestrates a full vehicle scan.
 * Runs multiple diagnostic stages sequentially and generates a comprehensive report.
 *
 * <p>A screen only binds. The service is started and in the foreground exactly while a scan runs:
 * {@link #startScan} puts it there and the end of that scan takes it out again (obd-qjwv).
 */
public class ScanOrchestrator extends Service {

    private static final String TAG = "ScanOrchestrator";
    private static final String CHANNEL_ID = "scan_orchestrator_channel";
    private static final int NOTIFICATION_ID = 1001;

    private final IBinder binder = new LocalBinder();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private ScanContext scanContext;
    /**
     * The screen that shows this scan, or none. Set and cleared on the main thread and read on
     * the scan thread, so every notification reads it exactly once (obd-d5x).
     */
    private final AtomicReference<ScanProgressListener> progressListener = new AtomicReference<>();
    private volatile boolean isScanning = false;
    /**
     * Held while the progress moves on and the listener that is told of it is read, and while a
     * listener registers. So a new listener finds each step either in the progress it is given or
     * in a notification, never in both and never in neither (obd-ijwv).
     */
    private final Object progressLock = new Object();
    /** How far the running scan is, or null when none runs. */
    private ScanProgress progress;

    public interface ScanProgressListener {
        void onScanStarted(int totalStages);
        void onStageStarted(int stageIndex, String stageName);
        void onStageCompleted(int stageIndex, StageResult result);
        void onScanCompleted(ScanReport report);
        void onScanCancelled();
        void onScanFailed(Exception error);
    }

    public class LocalBinder extends Binder {
        public ScanOrchestrator getService() {
            return ScanOrchestrator.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // startScan() has already put its own start in the foreground. A start that finds no scan
        // running must not keep the service alive.
        if (!isScanning) {
            endStart(startId);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        // A scan still running is finished and stored; its thread ends after it.
        executor.shutdown();
        super.onDestroy();
    }

    /**
     * Keeps the scan alive when the screen closes: the service is started, not only bound, and in
     * the foreground. Not startForegroundService: the scan is started from an open screen, and
     * when Android refuses the foreground state that call would crash the app.
     */
    void enterForeground() {
        startService(new Intent(this, ScanOrchestrator.class));
        // connectedDevice: the scan talks to the OBD adapter (manifest foregroundServiceType).
        ServiceCompat.startForeground(this, NOTIFICATION_ID, createNotification("Scan in progress..."),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0);
    }

    /** Takes the notification away and ends the start; a bound screen keeps the service. */
    void leaveForeground() {
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Ends one start, unless the service was started again after it. */
    void endStart(int startId) {
        stopSelf(startId);
    }

    /**
     * Registers the screen that shows the scan.
     *
     * @return how far the running scan is, or null when no scan runs or its stages are not known
     *     yet; the listener is told of every step after that
     */
    public ScanProgress setProgressListener(ScanProgressListener listener) {
        synchronized (progressLock) {
            progressListener.set(listener);
            return progress;
        }
    }

    /**
     * A closing screen gives the listener slot back (obd-d5x). Nothing changes when another
     * screen has registered since: a screen that closes late must not unregister the open one.
     */
    public void clearProgressListener(ScanProgressListener owner) {
        progressListener.compareAndSet(owner, null);
    }

    /**
     * Starts a scan, unless one runs. Call on the main thread. When it cannot start, the registered
     * screen is told too ({@link ScanProgressListener#onScanFailed}), except when another scan runs.
     */
    public ScanStart startScan(ScanConfiguration configuration) {
        if (isScanning) {
            return ScanStart.ALREADY_RUNNING;
        }

        ObdLink link = vehicleLink();
        if (link == null) {
            notifyFailed(new IllegalStateException("No vehicle connection available"));
            return ScanStart.NO_VEHICLE;
        }

        isScanning = true;
        try {
            enterForeground();
            executor.execute(() -> runScan(link, configuration));
            return ScanStart.STARTED;
        } catch (RuntimeException e) {
            Log.e(TAG, "Android refused to start the scan", e);
            endScan();
            notifyFailed(new IllegalStateException("Android did not allow the scan to start", e));
            return ScanStart.NOT_ALLOWED;
        }
    }

    private void runScan(ObdLink link, ScanConfiguration configuration) {
        try {
            executeScan(link, configuration);
        } catch (Exception e) {
            Log.e(TAG, "Scan failed", e);
            notifyFailed(e);
        } finally {
            endScan();
        }
    }

    /**
     * The foreground state goes first: once isScanning is false the next scan can start on the
     * main thread, and this one must not take that scan's foreground state away.
     */
    private void endScan() {
        try {
            leaveForeground();
        } finally {
            isScanning = false;
        }
    }

    /** The link to scan through, or null when no vehicle is reachable; a test gives its own. */
    ObdLink vehicleLink() {
        LinkService links = LinkService.get();
        return links.isVehicleReachable() ? links.link() : null;
    }

    /** The adapter connection open now, or null; a test gives its own. */
    String connectionId() {
        return LinkService.get().connectionId();
    }

    /** Runs the whole scan on the calling thread. */
    void executeScan(ObdLink link, ScanConfiguration configuration) {
        String connectionId = connectionId();
        String scanId = generateScanId();
        scanContext = new ScanContext(this, scanId, link, configuration);

        // Define scan stages
        List<ScanStage> stages = buildStageList();

        // Filter out skipped stages
        List<ScanStage> activeStages = new ArrayList<>();
        for (ScanStage stage : stages) {
            if (!stage.shouldSkip(scanContext)) {
                activeStages.add(stage);
            }
        }

        int totalStages = activeStages.size();
        moveOn(before -> ScanProgress.of(totalStages), listener -> listener.onScanStarted(totalStages));

        List<StageExecutionRecord> results = new ArrayList<>();

        for (int i = 0; i < activeStages.size(); i++) {
            if (scanContext.isCancelled()) {
                moveOn(before -> null, listener -> listener.onScanCancelled());
                return;
            }

            ScanStage stage = activeStages.get(i);
            int stageIndex = i;

            updateNotification("Stage " + (i + 1) + "/" + totalStages + ": " + stage.getDisplayName());
            moveOn(before -> before.stageStarted(stage.getDisplayName()),
                listener -> listener.onStageStarted(stageIndex, stage.getDisplayName()));

            try {
                long startTime = System.currentTimeMillis();
                StageResult result = stage.execute(scanContext);
                long duration = System.currentTimeMillis() - startTime;

                results.add(new StageExecutionRecord(stage, result, startTime, duration));
                moveOn(before -> before.stageCompleted(result),
                    listener -> listener.onStageCompleted(stageIndex, result));

                if (result.isFatal()) {
                    Log.e(TAG, "Fatal error in stage " + stage.getId() + ", aborting scan");
                    break;
                }

            } catch (InterruptedException e) {
                Log.i(TAG, "Scan cancelled during stage: " + stage.getId());
                moveOn(before -> null, listener -> listener.onScanCancelled());
                return;
            } catch (Exception e) {
                Log.e(TAG, "Unexpected error in stage " + stage.getId(), e);
                StageResult errorResult = StageResult.failed("Unexpected error: " + e.getMessage(), e);
                results.add(new StageExecutionRecord(stage, errorResult,
                    System.currentTimeMillis(), 0));
                moveOn(before -> before.stageCompleted(errorResult),
                    listener -> listener.onStageCompleted(stageIndex, errorResult));
            }
        }

        // A cancel during the last stage has no next stage to stop at
        if (scanContext.isCancelled()) {
            moveOn(before -> null, listener -> listener.onScanCancelled());
            return;
        }

        // Build final report
        ScanReport report = new ScanReport(scanId, scanContext, results);

        try {
            ReportBuilder builder = new ReportBuilder(this);
            ReportArtifacts artifacts = builder.build(report);
            report.attachArtifacts(artifacts);
        } catch (Exception e) {
            Log.e(TAG, "Failed to generate report artifacts for scan " + scanId, e);
        }

        // The stages send one-shot link requests and leave no polling behind, so nothing to reset.

        // Stored here, not by the screen, which may be closed by now (obd-e04). Stored before the
        // screen is told: a screen that registers too late to be told finds the result stored.
        // The connection is recorded only when the whole scan was made on it (obd-dw35).
        boolean sameConnection = connectionId != null && connectionId.equals(connectionId());
        scanResults().storeScanReport(report, sameConnection ? connectionId : null);

        moveOn(before -> null, listener -> listener.onScanCompleted(report));
    }

    /** Where finished scans are stored; a test puts its own store here. */
    ScanResultsManager scanResults() {
        return ScanResultsManager.getInstance(this);
    }

    /** The stages of a full scan, in order; a test puts its own stages here. */
    List<ScanStage> buildStageList() {
        List<ScanStage> stages = new ArrayList<>();
        // Use FRESH ECU discovery (queries vehicle directly, not cached data)
        stages.add(new FreshEcuDiscoveryStage());
        stages.add(new VehicleInfoStage());
        stages.add(new LiveDataStage());
        stages.add(new FaultCodeStage());
        stages.add(new PendingDtcStage());
        stages.add(new PermanentDtcStage());
        stages.add(new FreezeFrameStage());
        stages.add(new MonitorTestStage());
        stages.add(new ComponentTestStage());
        return stages;
    }

    public void cancelScan() {
        if (scanContext != null) {
            scanContext.cancel();
        }
    }

    public boolean isScanning() {
        return isScanning;
    }

    /** With no screen registered the scan goes on and the notification is dropped. */
    void notifyProgress(ProgressNotifier notifier) {
        ScanProgressListener listener = progressListener.get();
        if (listener != null) {
            notifier.notify(listener);
        }
    }

    /** One step of the scan: the progress moves on and the screen, if there is one, is told. */
    private void moveOn(UnaryOperator<ScanProgress> step, ProgressNotifier notifier) {
        ScanProgressListener listener;
        synchronized (progressLock) {
            progress = step.apply(progress);
            listener = progressListener.get();
        }
        if (listener != null) {
            notifier.notify(listener);
        }
    }

    private void notifyFailed(Exception error) {
        moveOn(before -> null, listener -> listener.onScanFailed(error));
    }

    interface ProgressNotifier {
        void notify(ScanProgressListener listener);
    }

    private String generateScanId() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        return "scan_" + sdf.format(new Date());
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Vehicle Scan",
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Full vehicle diagnostic scan progress");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    /**
     * The notification's content intent (ui-spec 3.1): SINGLE_TOP | CLEAR_TOP brings back the
     * main screen that is already in the task. Without the flags a tap put a second main screen
     * on top of the open one (obd-85l).
     */
    static Intent forExistingMainScreen(Intent intent) {
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return intent;
    }

    private Notification createNotification(String content) {
        Intent intent = forExistingMainScreen(new Intent(this, MainActivity.class));
        PendingIntent pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Full Vehicle Scan")
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_device_connected)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build();
    }

    private void updateNotification(String content) {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, createNotification(content));
        }
    }

    static class StageExecutionRecord {
        final ScanStage stage;
        final StageResult result;
        final long startTime;
        final long durationMs;

        StageExecutionRecord(ScanStage stage, StageResult result, long startTime, long durationMs) {
            this.stage = stage;
            this.result = result;
            this.startTime = startTime;
            this.durationMs = durationMs;
        }

        JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("stageId", stage.getId());
            obj.put("stageName", stage.getDisplayName());
            obj.put("status", result.getStatus().name());
            obj.put("message", result.getMessage());
            obj.put("startTime", startTime);
            obj.put("durationMs", durationMs);
            if (result.getData() != null) {
                obj.put("data", result.getData());
            }
            return obj;
        }
    }
}
