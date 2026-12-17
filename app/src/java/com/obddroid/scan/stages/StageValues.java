package com.obddroid.scan.stages;

import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;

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

    /** True when a failed request means the vehicle has nothing to report, not a link fault. */
    static boolean vehicleDeclined(ObdResult<?> result) {
        ObdError error = result.error();
        return error == ObdError.NO_DATA || error == ObdError.NEGATIVE_RESPONSE || error == ObdError.NOT_SUPPORTED;
    }
}
