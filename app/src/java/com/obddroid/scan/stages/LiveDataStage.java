package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.value.ValueStore;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import org.json.JSONException;

/**
 * Stage 2: Capture live data snapshot from Mode 01 PIDs
 */
public final class LiveDataStage implements ScanStage {

    private static final Logger log = Logger.getLogger(LiveDataStage.class.getName());

    private static final int SERVICE_01 = 0x01;

    @Override
    public String getId() {
        return "LIVE_DATA";
    }

    @Override
    public String getDisplayName() {
        return "Capturing Live Data Snapshot";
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
            List<String> notRead = new ArrayList<>();
            List<DecodedValue> values = readSupportedPids(link, context, notRead);
            if (values == null) {
                // No fresh read: fall back to what polling already put in the value store
                values = link.values().values(SERVICE_01, ValueStore.ANY);
                log.info("SCAN: Using " + values.size() + " polled value(s) from the value store");
            }

            JSONObject data = new JSONObject();
            JSONArray pidsArray = new JSONArray();

            int capturedCount = 0;

            for (DecodedValue value : values) {
                context.checkCancelled();
                if (value.supportedPids() != null) {
                    continue;
                }
                try {
                    JSONObject pidObj = StageValues.toJson(value);
                    pidObj.put("key", String.format(Locale.US, "%02X.%s", value.pid(), value.field()));
                    pidsArray.put(pidObj);
                    capturedCount++;
                } catch (JSONException e) {
                    log.warning("SCAN: Error serializing PID " + value.pid() + ": " + e.getMessage());
                }
            }

            data.put("pids", pidsArray);
            data.put("count", capturedCount);
            data.put("timestamp", System.currentTimeMillis());

            String message = capturedCount > 0 ?
                String.format(Locale.getDefault(), "Captured %d live data PID(s)", capturedCount) :
                "No live data available";
            if (!notRead.isEmpty()) {
                String notReadText = String.join(", ", notRead);
                data.put("notRead", notReadText);
                message += "; " + notReadText;
            }

            log.info("SCAN: Live data stage complete - " + message);

            return StageResult.success(message, data);

        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.severe("SCAN: Live data stage failed: " + e.getMessage());
            return StageResult.failed("Failed to capture live data: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return !context.getConfiguration().isIncludeLiveData();
    }

    /**
     * Reads every supported Service 01 PID once. Null when the supported list or the read
     * failed, so the caller can fall back to polled values. A part of the supported list that
     * could not be read is added to {@code notRead}: its PIDs are missing from the values.
     */
    private static List<DecodedValue> readSupportedPids(ObdLink link, ScanContext context, List<String> notRead)
            throws InterruptedException {
        ObdResult<SupportedPids> supported =
            LinkRequests.awaitResult(cb -> link.discoverSupported(SERVICE_01, cb));
        if (!supported.isOk() || supported.value() == null || supported.value().isEmpty()) {
            log.info("SCAN: No supported Service 01 PIDs: "
                + (supported.isOk() ? "empty" : StageValues.errorText(supported)));
            return null;
        }
        String missing = StageValues.missing("supported PIDs", supported);
        if (missing != null) {
            notRead.add(missing);
        }
        List<Integer> wanted = new ArrayList<>();
        for (int pid : supported.value().all()) {
            // Skip the "supported PIDs" bitmaps (00, 20, 40, ...): discovery has them already
            if (pid % 0x20 != 0) {
                wanted.add(pid);
            }
        }
        if (wanted.isEmpty()) {
            return null;
        }
        int[] pids = new int[wanted.size()];
        for (int i = 0; i < pids.length; i++) {
            pids[i] = wanted.get(i);
        }
        context.checkCancelled();
        log.info("SCAN: Reading " + pids.length + " supported Service 01 PID(s)");
        ObdResult<List<DecodedValue>> read = LinkRequests.awaitResult(cb -> link.readCurrent(pids, cb));
        if (!read.isOk() || read.value() == null) {
            log.warning("SCAN: Service 01 read failed: " + StageValues.errorText(read));
            return null;
        }
        return read.value();
    }
}
