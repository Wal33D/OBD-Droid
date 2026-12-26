package com.obddroid.features.copilot.data.tools;

import android.content.Context;

import com.obddroid.features.copilot.data.VehicleScans;
import com.obddroid.scan.ScanReport;

import org.json.JSONObject;

/**
 * Tool handler for get_scan_results.
 * Retrieves the latest scan results or a specific scan by ID.
 */
public class GetScanResultsTool implements AgentTool {

    private final VehicleScans scans;

    public GetScanResultsTool(VehicleScans scans) {
        this.scans = scans;
    }

    @Override
    public String getName() {
        return "get_scan_results";
    }

    @Override
    public String execute(Context context, JSONObject parameters) throws Exception {
        if (!scans.isSendingAllowed()) {
            return scans.whyNotSent();
        }

        String scanId = parameters.optString("scan_id", null);
        ScanReport report;

        if (scanId != null && !scanId.isEmpty()) {
            report = scans.byId(scanId);
            if (report == null) {
                return "No scan " + scanId + " of the connected car. Its stored scans:" + scans.list();
            }
        } else {
            report = scans.latest();
            if (report == null) {
                return scans.whyNone();
            }
        }

        // Build comprehensive summary
        StringBuilder summary = new StringBuilder();
        summary.append("Scan Results for ").append(report.getScanId()).append(":\n");
        summary.append(scans.heading(report)).append("\n\n");

        summary.append("Duration: ").append(report.getTotalDurationMs() / 1000.0).append(" seconds\n");
        summary.append("Status: ").append(report.isSuccess() ? "SUCCESS" : "PARTIAL/ERRORS").append("\n\n");

        // Add summary note (detailed stage results in full report)
        summary.append("Stages Completed: ").append(report.getStageResults().size()).append("\n");
        summary.append("See full scan report for detailed stage results.\n");
        summary.append("\nTip: Use the analyze_dtcs tool to get AI-powered diagnostic analysis of this scan.\n");

        return summary.toString();
    }

    @Override
    public boolean requiresConfirmation() {
        return false;
    }
}
