package com.obddroid.scan.stages;

import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;
import com.obddroid.services.FaultCodeService;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stage: Surface permanent (Mode 0A) diagnostic trouble codes.
 */
public final class PermanentDtcStage implements ScanStage {

    private static final String SHARED_KEY = "faultCodesPermanent";

    @Override
    public String getId() {
        return "PERMANENT_DTC";
    }

    @Override
    public String getDisplayName() {
        return "Reading Permanent DTCs";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 4;
    }

    @Override
    @SuppressWarnings("unchecked")
    public StageResult execute(ScanContext context) throws InterruptedException {
        context.checkCancelled();

        StageResult notRead = StageValues.listNotRead(context, FaultCodeService.CodeType.PERMANENT, "permanent (Mode 0A)");
        if (notRead != null) {
            return notRead;
        }

        List<FaultCodeService.FaultCodeInfo> permanentCodes =
            context.getSharedData(SHARED_KEY, List.class);

        if (permanentCodes == null) {
            permanentCodes = new ArrayList<>();
        }

        try {
            JSONArray codesArray = new JSONArray();
            for (FaultCodeService.FaultCodeInfo code : permanentCodes) {
                JSONObject codeObj = new JSONObject();
                codeObj.put("code", code.code);
                codeObj.put("description", code.description);
                codeObj.put("ecu", code.ecu);
                codesArray.put(codeObj);
            }

            JSONObject data = new JSONObject();
            data.put("permanentCount", permanentCodes.size());
            data.put("codes", codesArray);

            String unread = StageValues.unreadPart(context, FaultCodeService.CodeType.PERMANENT);
            if (unread != null) {
                data.put("partlyRead", unread);
            }

            String message;
            if (permanentCodes.isEmpty()) {
                message = unread == null
                    ? "No permanent (Mode 0A) codes detected"
                    : "Permanent (Mode 0A) codes only partly read: " + unread;
            } else {
                message = String.format(Locale.US, "Captured %d permanent DTC(s)", permanentCodes.size());
                if (unread != null) {
                    message += "; partly read (" + unread + ")";
                }
            }

            return StageResult.success(message, data);
        } catch (JSONException e) {
            return StageResult.failed("Failed to serialize permanent DTCs: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        Boolean hasDtcs = context.getSharedData("hasDtcs", Boolean.class);
        return hasDtcs != null && !hasDtcs;
    }
}
