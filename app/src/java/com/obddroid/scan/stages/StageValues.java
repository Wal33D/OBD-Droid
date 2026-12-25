package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.StageResult;
import com.obddroid.services.FaultCodeScan;
import com.obddroid.services.FaultCodeService;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** Small helpers the scan stages share for writing link results into their JSON. */
final class StageValues {

    private StageValues() {
    }

    /** The value as text: the number with its decimals, else the text form, else "". */
    static String valueText(DecodedValue v) {
        if (v.hasNumber()) {
            return String.format(Locale.US, "%." + Math.max(0, v.decimals()) + "f", v.value());
        }
        return v.text() != null ? v.text() : "";
    }

    /** An ECU address as hex ("7E8"), or "" when unknown. */
    static String ecuText(int ecu) {
        return ecu < 0 ? "" : Integer.toHexString(ecu).toUpperCase(Locale.US);
    }

    /** {pid, description, value, units} for one decoded value, plus its ECU when known. */
    static JSONObject toJson(DecodedValue v) throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("pid", String.format(Locale.US, "%02X", v.pid()));
        obj.put("description", v.name() != null ? v.name() : "");
        obj.put("value", valueText(v));
        obj.put("units", v.unit() != null ? v.unit() : "");
        if (v.ecu() >= 0) {
            obj.put("ecu", ecuText(v.ecu()));
        }
        return obj;
    }

    /** A failed result as a short message, such as "NO_DATA". */
    static String errorText(ObdResult<?> result) {
        return result.error() != null ? result.error().name() : "unknown error";
    }

    /**
     * The result of a stage that shows one list of the fault code scan, if that list was not read;
     * null if it was, or if the vehicle has no such list and that is normal.
     */
    static StageResult listNotRead(ScanContext context, FaultCodeService.CodeType type, String name) {
        FaultCodeScan scan = context.getSharedData(FaultCodeStage.SHARED_SCAN, FaultCodeScan.class);
        if (scan == null) {
            String message = "No " + name + " codes read: the fault code scan failed";
            return StageResult.failed(message, new IllegalStateException(message));
        }
        if (!scan.notRead().contains(type)) {
            return null;
        }
        ObdError error = scan.error(type);
        if (LinkRequests.vehicleDeclined(error)) {
            return StageResult.skipped("The vehicle did not report its " + name + " codes: " + error);
        }
        return StageResult.failed("Failed to read " + name + " codes: " + error,
            new IllegalStateException(error.name()));
    }

    /** What is missing from a fault code list that was read only in part, or null if nothing is. */
    static String unreadPart(ScanContext context, FaultCodeService.CodeType type) {
        FaultCodeScan scan = context.getSharedData(FaultCodeStage.SHARED_SCAN, FaultCodeScan.class);
        return scan != null ? scan.unreadPart(type) : null;
    }

    /**
     * What a stage could not read of one thing it asked for: "frame 0 not read (BUS_ERROR)",
     * "frame 0 partly read (control unit 7E9: MALFORMED_RESPONSE)", or null if nothing is missing.
     */
    static String missing(String what, ObdResult<?> result) {
        String unread = LinkRequests.unreadParts(result);
        if (!result.isOk() && !vehicleDeclined(result)) {
            return what + " not read (" + errorText(result) + ")";
        }
        return unread.isEmpty() ? null : what + " partly read (" + unread + ")";
    }

    /** True when a failed request means the vehicle has nothing to report, not a link fault. */
    static boolean vehicleDeclined(ObdResult<?> result) {
        return LinkRequests.vehicleDeclined(result.error());
    }
}
