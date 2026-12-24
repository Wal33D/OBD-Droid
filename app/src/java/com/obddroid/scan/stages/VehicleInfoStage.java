package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;
import com.obddroid.utils.VinMask;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.json.JSONException;

/**
 * Stage: Capture vehicle information from Mode 09 (VIN, calibration IDs, CVNs, ECU names).
 */
public final class VehicleInfoStage implements ScanStage {

    private static final Logger log = Logger.getLogger(VehicleInfoStage.class.getName());

    private static final int[] INFO_TYPES = {
        VehicleInfo.VIN, VehicleInfo.CALIBRATION_ID, VehicleInfo.CVN, VehicleInfo.ECU_NAME
    };

    @Override
    public String getId() {
        return "VEHICLE_INFO";
    }

    @Override
    public String getDisplayName() {
        return "Reading Vehicle Information";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 5;
    }

    @Override
    public StageResult execute(ScanContext context) throws InterruptedException {
        context.checkCancelled();

        try {
            ObdLink link = context.getLink();
            JSONObject data = new JSONObject();
            JSONArray vidsArray = new JSONArray();

            int capturedCount = 0;
            String readVin = null;

            for (int infoType : INFO_TYPES) {
                context.checkCancelled();
                ObdResult<List<VehicleInfo>> result =
                    LinkRequests.awaitResult(cb -> link.vehicleInfo(infoType, cb));
                if (!result.isOk()) {
                    log.info(String.format(Locale.US, "SCAN: Service 09 INFOTYPE %02X: %s",
                        infoType, StageValues.errorText(result)));
                    continue;
                }

                for (VehicleInfo info : result.value()) {
                    List<String> items = info.items();
                    for (int i = 0; i < items.size(); i++) {
                        try {
                            JSONObject vidObj = new JSONObject();
                            vidObj.put("vid", String.format(Locale.US, "%02X.%s.%d",
                                infoType, StageValues.ecuText(info.ecu()), i));
                            vidObj.put("description", describe(infoType));
                            vidObj.put("value", items.get(i));
                            vidObj.put("units", "");
                            if (info.ecu() >= 0) {
                                vidObj.put("ecu", StageValues.ecuText(info.ecu()));
                            }
                            vidsArray.put(vidObj);
                            capturedCount++;
                            log.info("SCAN: Captured VID " + vidObj.getString("vid") + ": "
                                + describe(infoType) + " = " + loggable(infoType, items.get(i)));
                        } catch (JSONException e) {
                            log.log(Level.WARNING, "SCAN: Error serializing INFOTYPE " + infoType, e);
                        }
                    }
                    if (infoType == VehicleInfo.VIN && readVin == null && info.text() != null) {
                        readVin = info.text();
                    }
                }
            }

            // The VIN the app already knows, else the one just read
            String vin = context.getVehicleManager().getCurrentVIN();
            if (vin == null || vin.isEmpty()) {
                vin = readVin;
            }
            if (vin != null && !vin.isEmpty()) {
                data.put("vin", vin);
            }

            data.put("vids", vidsArray);
            data.put("count", capturedCount);
            data.put("timestamp", System.currentTimeMillis());

            String message = capturedCount > 0 ?
                String.format(Locale.getDefault(), "Captured %d vehicle info item(s)", capturedCount) :
                "No vehicle info available";

            String logMessage = message;
            if (vin != null && !vin.isEmpty()) {
                // The report names the vehicle in full, like its header; logcat does not
                message += " (VIN: " + vin + ")";
                logMessage += " (VIN: " + VinMask.mask(vin) + ")";
            }

            log.info("SCAN: Vehicle info stage complete - " + logMessage);

            return StageResult.success(message, data);

        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.severe("SCAN: Vehicle info stage failed: " + e.getMessage());
            return StageResult.failed("Failed to capture vehicle info: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return false; // Always try to capture vehicle info
    }

    private static String loggable(int infoType, String item) {
        return infoType == VehicleInfo.VIN ? VinMask.mask(item) : item;
    }

    private static String describe(int infoType) {
        switch (infoType) {
            case VehicleInfo.VIN:
                return "Vehicle Identification Number";
            case VehicleInfo.CALIBRATION_ID:
                return "Calibration ID";
            case VehicleInfo.CVN:
                return "Calibration Verification Number";
            case VehicleInfo.ECU_NAME:
                return "ECU Name";
            default:
                return String.format(Locale.US, "INFOTYPE %02X", infoType);
        }
    }
}
