package com.obddroid.features.copilot.data;

import androidx.annotation.Nullable;

import com.obddroid.scan.ScanReport;
import com.obddroid.scan.ScanResultsManager;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The stored scans CoPilot may use for one message: only those that are certainly of the car the
 * message is about. A scan of another car, a scan without a VIN and every scan while the car's own VIN
 * is not known are left out, and the tools say so instead (obd-vgb2).
 */
public final class VehicleScans {

    private static final int MAX_LISTED = 5;

    private final ScanResultsManager store;
    /** The connected car's VIN; null when it is not known or the conversation is about another car. */
    @Nullable
    private final String vin;
    private final boolean sendingAllowed;

    /**
     * @param sendingAllowed whether scan data may go to OpenAI ({@link CoPilotConsent#allowsScanUpload})
     */
    public VehicleScans(ScanResultsManager store, @Nullable String vin, boolean sendingAllowed) {
        this.store = store;
        this.vin = isKnown(vin) ? vin.trim().toUpperCase(Locale.ROOT) : null;
        this.sendingAllowed = sendingAllowed;
    }

    /** True only when both VINs are known and equal. */
    static boolean isSameVehicle(@Nullable String scanVin, @Nullable String vehicleVin) {
        return isKnown(scanVin) && isKnown(vehicleVin)
            && scanVin.trim().equalsIgnoreCase(vehicleVin.trim());
    }

    /** False for no VIN, and for the one repeated character a blank control unit reports. */
    private static boolean isKnown(@Nullable String vin) {
        return vin != null && vin.trim().chars().distinct().count() > 1;
    }

    /** Whether the user lets scan data go to OpenAI. Sharing a report from the phone does not need it. */
    public boolean isSendingAllowed() {
        return sendingAllowed;
    }

    /** The newest scan, if it is of this car and has not been sent to a conversation yet; else null. */
    @Nullable
    ScanResultsManager.ScanSummary pendingAttachment() {
        ScanResultsManager.ScanSummary pending = sendingAllowed ? store.getLatestScanPendingAttachment() : null;
        return pending != null && isSameVehicle(pending.vin, vin) ? pending : null;
    }

    /** This car's newest scan, or null; {@link #whyNone} then says why. */
    @Nullable
    public ScanReport latest() {
        List<ScanResultsManager.ScanSummary> scans = summaries(1);
        return scans.isEmpty() ? null : store.getScanById(scans.get(0).scanId);
    }

    /** The scan with this id if it is of this car, else null. */
    @Nullable
    public ScanReport byId(String scanId) {
        ScanReport report = store.getScanById(scanId);
        return report != null && isSameVehicle(report.getMetadata().optString("vin", null), vin)
            ? report : null;
    }

    /** What to tell the model when there is no scan to use. Names no other car. */
    public String whyNone() {
        if (vin == null) {
            return "No scan was read: the app cannot confirm that a stored scan belongs to the connected car, "
                + "because the car's VIN is not known or this conversation is about another car. Tell the user "
                + "this. They can read the scan in the app and type the fault codes here.";
        }
        return "There is no stored scan of the connected car; scans of other cars are not used. "
            + "Offer to run a full vehicle scan with the run_full_scan tool.";
    }

    /** What to tell the model when the user does not let scan data go to OpenAI. */
    public String whyNotSent() {
        return "No scan was read: the user has turned off \"Attach scan reports to CoPilot\" in Settings, so scan "
            + "data is not sent. Tell the user; they can turn it on, or type the fault codes here.";
    }

    /** Which car a scan is of and when it was taken. */
    public String heading(ScanReport report) {
        for (ScanResultsManager.ScanSummary scan : summaries(Integer.MAX_VALUE)) {
            if (scan.scanId.equals(report.getScanId())) {
                String label = scan.vehicleLabel;
                return "Scan of " + (label == null || label.isEmpty() ? "the connected car" : label)
                    + ", VIN " + scan.vin + ", taken " + date(scan) + ".";
            }
        }
        return "Scan of the connected car, VIN " + vin + ".";
    }

    /** This car's newest scans, one per line. */
    public String list() {
        StringBuilder lines = new StringBuilder();
        for (ScanResultsManager.ScanSummary scan : summaries(MAX_LISTED)) {
            lines.append("\n").append(scan.scanId).append(" @ ").append(date(scan));
        }
        return lines.length() == 0 ? " none" : lines.toString();
    }

    private List<ScanResultsManager.ScanSummary> summaries(int limit) {
        // The store takes a null VIN as "every car"
        return vin == null ? Collections.emptyList() : store.getRecentScanSummariesForVin(vin, limit);
    }

    private static String date(ScanResultsManager.ScanSummary scan) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(scan.timestamp));
    }
}
