package com.obddroid.features.copilot.data.tools;

import android.content.Context;

import com.obddroid.scan.ScanConfiguration;
import com.obddroid.scan.ScanServiceStarter;
import com.obddroid.scan.ScanStart;
import com.obddroid.scan.ScanStarter;

import org.json.JSONObject;

/**
 * Tool handler for run_full_scan.
 * Starts a comprehensive OBD diagnostic scan and says whether it did (obd-llp0). It does not wait for
 * the end: the result is stored, and the scan tools read it with a later message.
 */
public class RunFullScanTool implements AgentTool {

    private static final String NOT_READY = "Its results are not ready yet, and until it ends the other tools " +
        "only find earlier scans: do not read results now. Tell the user to ask about them once the scan " +
        "completes.";

    private final ScanStarter starter;

    public RunFullScanTool() {
        this(new ScanServiceStarter());
    }

    RunFullScanTool(ScanStarter starter) {
        this.starter = starter;
    }

    @Override
    public String getName() {
        return "run_full_scan";
    }

    @Override
    public String execute(Context context, JSONObject parameters) throws Exception {
        boolean includeLiveData = parameters.optBoolean("include_live_data", true);
        boolean includeFreezeFrames = parameters.optBoolean("include_freeze_frames", true);

        ScanConfiguration config = new ScanConfiguration.Builder()
            .includeLiveData(includeLiveData)
            .includeFreezeFrames(includeFreezeFrames)
            .build();

        ScanStart start = starter.start(context, config);
        switch (start) {
            case STARTED:
                return "Full vehicle scan started. This will take 30-60 seconds to complete. " +
                    "Stages include: discovery, vehicle info, live data" +
                    (includeLiveData ? " (enabled)" : " (disabled)") +
                    ", fault codes, pending/permanent DTCs, freeze frames" +
                    (includeFreezeFrames ? " (enabled)" : " (disabled)") +
                    ", monitors, and component tests. " + NOT_READY;
            case ALREADY_RUNNING:
                return "No new scan was started: a full vehicle scan is already running. " + NOT_READY;
            case NO_VEHICLE:
                return "No scan was started: no vehicle is reachable. Tell the user to connect the adapter " +
                    "and switch the ignition on, then ask again.";
            case NOT_ALLOWED:
                return "No scan was started: Android did not allow it, as it does while the app is in the " +
                    "background. Tell the user to keep the app open and ask again, or to start the scan on " +
                    "the Full Vehicle Scan screen.";
            default:
                return "No scan was started: the app's scan service did not answer. Tell the user to start " +
                    "the scan on the Full Vehicle Scan screen.";
        }
    }

    @Override
    public boolean requiresConfirmation() {
        return false; // Scans are safe to run without confirmation
    }
}
