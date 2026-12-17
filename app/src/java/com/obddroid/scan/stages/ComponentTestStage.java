package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Stage: List the Mode 08 component tests (control test IDs) each ECU supports. Listing only:
 * no test is started.
 */
public final class ComponentTestStage implements ScanStage {

    private static final String SERVICE_NAME = "Control Test (Mode 8)";

    @Override
    public String getId() {
        return "COMPONENT_TESTS";
    }

    @Override
    public String getDisplayName() {
        return "Capturing Component Test Data";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 6;
    }

    @Override
    public StageResult execute(ScanContext context) throws InterruptedException {
        if (!context.getConfiguration().isIncludeComponentTests()) {
            return StageResult.skipped("Component tests disabled in configuration");
        }

        context.checkCancelled();
        ObdLink link = context.getLink();
        ObdResult<List<ControlTestId>> result = LinkRequests.awaitResult(link::supportedControlTests);
        if (!result.isOk() && !StageValues.vehicleDeclined(result)) {
            return StageResult.failed("Failed to capture component tests: " + StageValues.errorText(result),
                new IllegalStateException(StageValues.errorText(result)));
        }

        try {
            List<ControlTestId> tests = result.isOk() && result.value() != null
                ? result.value()
                : Collections.<ControlTestId>emptyList();
            JSONObject data = buildComponentTestPayload(tests);

            int supportedCount = tests.size();
            String message;
            if (supportedCount == 0) {
                message = "No Mode 08 component tests reported by vehicle";
            } else {
                message = String.format(Locale.US,
                    "%d component test(s) reported via Mode 08",
                    supportedCount);
            }

            return StageResult.success(message, data);
        } catch (JSONException e) {
            return StageResult.failed("Failed to capture component tests: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return false;
    }

    private static JSONObject buildComponentTestPayload(List<ControlTestId> tests) throws JSONException {
        JSONObject root = new JSONObject();
        JSONArray testsArray = new JSONArray();
        for (ControlTestId test : tests) {
            JSONObject testObj = new JSONObject();
            testObj.put("tid", String.format(Locale.US, "0x%02X", test.tid()));
            if (test.name() != null) {
                testObj.put("description", test.name());
            }
            if (test.ecu() >= 0) {
                testObj.put("ecu", StageValues.ecuText(test.ecu()));
            }
            testsArray.put(testObj);
        }
        root.put("supportedCount", tests.size());
        root.put("tests", testsArray);
        root.put("service", SERVICE_NAME);
        return root;
    }
}
