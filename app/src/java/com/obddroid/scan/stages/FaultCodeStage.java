package com.obddroid.scan.stages;

import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;
import com.obddroid.services.FaultCodeScan;
import com.obddroid.services.FaultCodeService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Stage to scan for all fault codes (Modes 03, 07, 0A)
 */
public final class FaultCodeStage implements ScanStage {

    /** Shared data: the whole {@link FaultCodeScan}, absent when the fault code scan failed. */
    static final String SHARED_SCAN = "faultCodeScan";

    private final FaultCodeService faultCodeService;

    public FaultCodeStage() {
        this(new FaultCodeService());
    }

    FaultCodeStage(FaultCodeService faultCodeService) {
        this.faultCodeService = faultCodeService;
    }

    @Override
    public String getId() {
        return "FAULT_CODES";
    }

    @Override
    public String getDisplayName() {
        return "Reading Fault Codes";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 10;
    }

    @Override
    public StageResult execute(ScanContext context) throws InterruptedException {
        context.checkCancelled();

        try {
            // Scan all code types (confirmed, pending, permanent)
            FaultCodeScan scan = faultCodeService.scanAllCodes()
                .get(context.getConfiguration().getTimeoutPerStageSeconds(), TimeUnit.SECONDS);
            List<FaultCodeService.FaultCodeInfo> codes = scan.codes();

            context.checkCancelled();

            JSONObject data = new JSONObject();
            JSONArray codesArray = new JSONArray();

            List<FaultCodeService.FaultCodeInfo> confirmedCodes = new ArrayList<>();
            List<FaultCodeService.FaultCodeInfo> pendingCodes = new ArrayList<>();
            List<FaultCodeService.FaultCodeInfo> permanentCodes = new ArrayList<>();

            for (FaultCodeService.FaultCodeInfo code : codes) {
                JSONObject codeObj = new JSONObject();
                codeObj.put("code", code.code);
                codeObj.put("description", code.description);
                codeObj.put("type", code.type.name());
                codeObj.put("isPending", code.isPending);
                codeObj.put("hasFreeze", code.hasFreeze);
                codeObj.put("ecu", code.ecu);
                codesArray.put(codeObj);

                switch (code.type) {
                    case CONFIRMED:
                        confirmedCodes.add(code);
                        break;
                    case PENDING:
                        pendingCodes.add(code);
                        break;
                    case PERMANENT:
                        permanentCodes.add(code);
                        break;
                }
            }

            data.put("codes", codesArray);
            data.put("totalCount", codes.size());
            data.put("confirmedCount", countOrNull(scan, FaultCodeService.CodeType.CONFIRMED));
            data.put("pendingCount", countOrNull(scan, FaultCodeService.CodeType.PENDING));
            data.put("permanentCount", countOrNull(scan, FaultCodeService.CodeType.PERMANENT));
            if (!scan.notRead().isEmpty()) {
                data.put("notRead", scan.notReadText());
            }
            if (!scan.partlyReadText().isEmpty()) {
                data.put("partlyRead", scan.partlyReadText());
            }

            // Store for other stages to use
            context.putSharedData(SHARED_SCAN, scan);
            context.putSharedData("dtcCount", codes.size());
            // With a list missing, or part of one, and no code in the rest, nobody knows: leave the key out
            if (!codes.isEmpty() || scan.isComplete()) {
                context.putSharedData("hasDtcs", !codes.isEmpty());
            }
            context.putSharedData("faultCodesAll", new ArrayList<>(codes));
            context.putSharedData("faultCodesConfirmed", confirmedCodes);
            context.putSharedData("faultCodesPending", pendingCodes);
            context.putSharedData("faultCodesPermanent", permanentCodes);
            context.putSharedData("hasFreezeFrameCandidates",
                confirmedCodes.stream().anyMatch(info -> info.hasFreeze));

            String message;
            if (!codes.isEmpty()) {
                message = String.format(Locale.getDefault(), "Found %d fault code(s): %s",
                    codes.size(), scan.countsText());
            } else {
                message = scan.confirmsNoCodes() ? "No fault codes found" : FaultCodeScan.NOT_FULLY_READ;
                if (!scan.isComplete()) {
                    message += "; " + scan.missingText();
                }
            }

            return StageResult.success(message, data);

        } catch (TimeoutException e) {
            return StageResult.failed("Fault code scan timed out", e);
        } catch (ExecutionException e) {
            return StageResult.failed("Failed to read fault codes: " + e.getMessage(), e);
        } catch (Exception e) {
            return StageResult.failed("Unexpected error reading fault codes: " + e.getMessage(), e);
        }
    }

    /** A list that was not read has no count. */
    private static Object countOrNull(FaultCodeScan scan, FaultCodeService.CodeType type) {
        return scan.notRead().contains(type) ? JSONObject.NULL : (Object) scan.count(type);
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return false; // Always try to read fault codes
    }
}
