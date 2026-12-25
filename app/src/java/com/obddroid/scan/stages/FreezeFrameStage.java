package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stage: Capture freeze frame snapshots (Mode 02) for associated DTCs.
 */
public final class FreezeFrameStage implements ScanStage {

    private static final int MAX_FRAMES_TO_REQUEST = 4;

    @Override
    public String getId() {
        return "FREEZE_FRAME";
    }

    @Override
    public String getDisplayName() {
        return "Capturing Freeze Frame Data";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 6;
    }

    @Override
    public StageResult execute(ScanContext context) throws InterruptedException {
        if (!context.getConfiguration().isIncludeFreezeFrames()) {
            return StageResult.skipped("Freeze frame capture disabled in configuration");
        }

        Boolean hasDtcs = context.getSharedData("hasDtcs", Boolean.class);
        if (hasDtcs != null && !hasDtcs) {
            return StageResult.skipped("No DTCs detected – skipping Mode 02 freeze frame capture");
        }

        ObdLink link = context.getLink();

        // Request a bounded number of frames (frame 0 always queried)
        int dtcCount = context.getSharedData("dtcCount", Integer.class) != null
            ? context.getSharedData("dtcCount", Integer.class)
            : 0;
        int framesToQuery = Math.max(1, Math.min(MAX_FRAMES_TO_REQUEST, Math.max(dtcCount, 1)));

        List<FreezeFrame> frames = new ArrayList<>();
        // Wall-clock capture times: FreezeFrame.timestampMillis() is a monotonic clock
        List<Long> capturedAt = new ArrayList<>();
        List<String> notRead = new ArrayList<>();
        ObdError gone = null;
        for (int frameId = 0; frameId < framesToQuery; frameId++) {
            context.checkCancelled();
            int frame = frameId;
            ObdResult<FreezeFrame> result = gone != null
                ? ObdResult.failure(gone)
                : LinkRequests.awaitResultAcrossReset(cb -> link.freezeFrame(frame, cb));
            if (result.isOk() && result.value() != null && result.value().exists()) {
                frames.add(result.value());
                capturedAt.add(System.currentTimeMillis());
            } else if (!result.isOk() && !StageValues.vehicleDeclined(result)) {
                notRead.add("frame " + frame + " not read (" + StageValues.errorText(result) + ")");
                if (LinkRequests.connectionGone(result.error())) {
                    gone = result.error();
                }
            }
        }
        String notReadText = String.join(", ", notRead);
        if (frames.isEmpty() && !notRead.isEmpty()) {
            return StageResult.failed("Failed to read freeze frames: " + notReadText,
                new IllegalStateException(notReadText));
        }

        try {
            JSONObject data = new JSONObject();
            JSONArray framesArray = buildFramesArray(frames, capturedAt);

            data.put("frameCount", framesArray.length());
            data.put("frames", framesArray);
            if (!notRead.isEmpty()) {
                data.put("notRead", notReadText);
            }

            String message;
            if (framesArray.length() == 0) {
                message = "No freeze frame snapshots returned";
            } else {
                message = String.format(Locale.US, "Captured %d freeze frame snapshot(s)", framesArray.length());
                if (!notRead.isEmpty()) {
                    message += "; " + notReadText;
                }
            }

            context.putSharedData("freezeFrameCount", framesArray.length());
            return StageResult.success(message, data);
        } catch (JSONException e) {
            return StageResult.failed("Failed to serialize freeze frame data: " + e.getMessage(), e);
        }
    }

    private JSONArray buildFramesArray(List<FreezeFrame> frames, List<Long> capturedAt) throws JSONException {
        JSONArray framesArray = new JSONArray();
        for (int i = 0; i < frames.size(); i++) {
            FreezeFrame frame = frames.get(i);
            JSONObject frameObj = new JSONObject();
            frameObj.put("frameId", frame.frame());
            Dtc dtc = frame.dtc();
            if (dtc != null) {
                frameObj.put("dtcCode", dtc.code());
                if (dtc.ecu() >= 0) {
                    frameObj.put("ecu", StageValues.ecuText(dtc.ecu()));
                }
            }
            frameObj.put("timestamp", (long) capturedAt.get(i));

            JSONArray pidArray = new JSONArray();
            for (DecodedValue value : frame.values()) {
                pidArray.put(StageValues.toJson(value));
            }
            frameObj.put("pids", pidArray);
            frameObj.put("pidCount", pidArray.length());

            framesArray.put(frameObj);
        }
        return framesArray;
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return false;
    }
}
