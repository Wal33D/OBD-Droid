package com.obddroid.scan;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** Test help: a scan store of its own on a test's files, and invented scans to put in it. */
public final class StoredScans {

    private StoredScans() {
    }

    public static ScanResultsManager open(Context context) {
        return new ScanResultsManager(context);
    }

    /** As the other add, without a record of the connection, as scans were stored before obd-dw35. */
    public static void add(ScanResultsManager store, File folder, String scanId, String vin, String code,
                           long timestamp) throws Exception {
        add(store, folder, scanId, vin, null, code, timestamp);
    }

    /**
     * Stores an invented scan with its scan_report.json. {@code vin} is null for a car whose VIN was
     * not read, {@code connectionId} names the connection it was made on; {@code code} is a fault code
     * its only stage reports.
     */
    public static void add(ScanResultsManager store, File folder, String scanId, String vin,
                           String connectionId, String code, long timestamp) throws Exception {
        File outputDir = new File(folder, scanId);
        Files.createDirectories(outputDir.toPath());
        Files.write(new File(outputDir, "scan_report.json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));

        JSONObject metadata = new JSONObject()
            .put("scanTimestamp", timestamp)
            .put("year", 2016)
            .put("make", "Invented")
            .put("model", "Model " + scanId);
        if (vin != null) {
            metadata.put("vin", vin);
        }
        ScanOrchestrator.StageExecutionRecord stage = new ScanOrchestrator.StageExecutionRecord(
            new FaultCodes(), StageResult.failed("Found " + code, null), timestamp, 1000);
        store.storeScanReport(ScanReport.fromStoredData(scanId, metadata, outputDir,
            Collections.singletonList(stage)), connectionId);
    }

    private static final class FaultCodes implements ScanStage {
        @Override
        public String getId() {
            return "fault_codes";
        }

        @Override
        public String getDisplayName() {
            return "Fault codes";
        }

        @Override
        public int getEstimatedDurationSeconds() {
            return 1;
        }

        @Override
        public StageResult execute(ScanContext context) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean shouldSkip(ScanContext context) {
            return false;
        }
    }
}
