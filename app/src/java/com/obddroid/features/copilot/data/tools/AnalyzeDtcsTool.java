package com.obddroid.features.copilot.data.tools;

import android.content.Context;

import com.obddroid.features.copilot.data.VehicleScans;
import com.obddroid.scan.DiagnosticAnalyzer;
import com.obddroid.scan.ScanReport;

import org.json.JSONObject;

/**
 * Tool handler for analyze_dtcs.
 * Builds a comprehensive diagnostic prompt from the latest scan results.
 * The Agent API will analyze this data within the conversation context.
 */
public class AnalyzeDtcsTool implements AgentTool {

    private final VehicleScans scans;

    public AnalyzeDtcsTool(VehicleScans scans) {
        this.scans = scans;
    }

    @Override
    public String getName() {
        return "analyze_dtcs";
    }

    @Override
    public String execute(Context context, JSONObject parameters) throws Exception {
        if (!scans.isSendingAllowed()) {
            return scans.whyNotSent();
        }
        ScanReport report = scans.latest();

        if (report == null) {
            return scans.whyNone();
        }

        // Build comprehensive diagnostic prompt for the agent to analyze
        String diagnosticPrompt = DiagnosticAnalyzer.buildDiagnosticPrompt(report);

        // Return the prompt - the Agent API will analyze it within the conversation
        return scans.heading(report) + "\n\n" + diagnosticPrompt;
    }

    @Override
    public boolean requiresConfirmation() {
        return false;
    }
}
