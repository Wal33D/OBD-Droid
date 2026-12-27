package com.obddroid.scan.stages;

import com.obddroid.connection.LinkRequests;
import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.scan.ScanContext;
import com.obddroid.scan.ScanStage;
import com.obddroid.scan.StageResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Stage: Analyze emissions monitor readiness (Mode 01 PID 01) and the Mode 06 on-board
 * monitor test results. The AI analyzer and the reports write its snapshot out as JSON text, so a
 * value this stage does not read is null there, never 0: the in-use performance counters (Mode 09).
 */
public final class MonitorTestStage implements ScanStage {

    private static final Logger log = Logger.getLogger(MonitorTestStage.class.getName());

    private static final int PID_MONITOR_STATUS = 0x01;

    /** The monitors that run all the time, by their {@link MonitorStatus} names. */
    private static final Set<String> CONTINUOUS =
        new HashSet<>(Arrays.asList("misfire", "fuel system", "components"));

    @Override
    public String getId() {
        return "MONITOR_TESTS";
    }

    @Override
    public String getDisplayName() {
        return "Analyzing Emissions Monitors";
    }

    @Override
    public int getEstimatedDurationSeconds() {
        return 6;
    }

    @Override
    public StageResult execute(ScanContext context) throws InterruptedException {
        if (!context.getConfiguration().isIncludeMonitorTests()) {
            return StageResult.skipped("Monitor analysis disabled in configuration");
        }

        context.checkCancelled();
        ObdLink link = context.getLink();

        MonitorSnapshot snapshot = new MonitorSnapshot();
        List<String> notRead = new ArrayList<>();
        ObdResult<List<DecodedValue>> status =
            LinkRequests.awaitResultAcrossReset(cb -> link.readCurrent(new int[] {PID_MONITOR_STATUS}, cb));
        if (status.isOk() && status.value() != null) {
            snapshot.populateReadiness(status.value());
        } else {
            log.info("SCAN: PID 01 monitor status unavailable: " + StageValues.errorText(status));
        }
        addMissing(notRead, "monitor readiness", status);

        context.checkCancelled();
        ObdResult<List<MonitorTest>> tests = LinkRequests.awaitResultAcrossReset(link::allMonitorTests);
        if (tests.isOk() && tests.value() != null) {
            snapshot.tests = tests.value();
        } else {
            log.info("SCAN: Mode 06 monitor tests unavailable: " + StageValues.errorText(tests));
        }
        addMissing(notRead, "Mode 06 tests", tests);
        String notReadText = String.join(", ", notRead);

        snapshot.computeOverall();
        if (!notRead.isEmpty() && snapshot.availableCount == 0 && snapshot.tests.isEmpty()) {
            return StageResult.failed("Failed to read emissions monitors: " + notReadText,
                new IllegalStateException(notReadText));
        }
        try {
            JSONObject data = snapshot.toJson();
            if (!notRead.isEmpty()) {
                data.put("notRead", notReadText);
            }

            String message;
            if (snapshot.availableCount == 0) {
                message = "No emissions monitor data available yet";
            } else {
                message = String.format(Locale.US,
                    "%d of %d monitor(s) ready • %d not ready",
                    snapshot.readyCount,
                    snapshot.availableCount,
                    snapshot.availableCount - snapshot.readyCount
                );
            }
            if (!snapshot.tests.isEmpty()) {
                message += String.format(Locale.US, " • %d Mode 06 test(s), %d failed",
                    snapshot.tests.size(), snapshot.failedTestCount);
            }
            if (!notRead.isEmpty()) {
                message += " • " + notReadText;
            }

            // Share summary for downstream stages if needed
            context.putSharedData("monitorSummary", data);
            context.putSharedData("monitorReadyCount", snapshot.readyCount);
            context.putSharedData("monitorAvailableCount", snapshot.availableCount);

            return StageResult.success(message, data);
        } catch (JSONException e) {
            return StageResult.failed("Failed to serialize monitor snapshot: " + e.getMessage(), e);
        }
    }

    private static void addMissing(List<String> notRead, String what, ObdResult<?> result) {
        String missing = StageValues.missing(what, result);
        if (missing != null) {
            notRead.add(missing);
        }
    }

    @Override
    public boolean shouldSkip(ScanContext context) {
        return false;
    }

    /** Readiness per monitor, merged over the ECUs that answered, and the Mode 06 tests. */
    private static final class MonitorSnapshot {
        private final Map<String, MonitorEntry> monitors = new LinkedHashMap<>();
        private List<MonitorTest> tests = Collections.emptyList();
        private int availableCount;
        private int readyCount;
        private int failedTestCount;

        /** A monitor is available if any ECU supports it, ready if no supporting ECU is incomplete. */
        private void populateReadiness(List<DecodedValue> values) {
            for (DecodedValue value : values) {
                MonitorStatus status = value.monitorStatus();
                if (status == null) {
                    continue;
                }
                for (MonitorStatus.Monitor m : status.monitors()) {
                    MonitorEntry entry = monitors.get(m.name);
                    if (entry == null) {
                        entry = new MonitorEntry(m.name, CONTINUOUS.contains(m.name));
                        monitors.put(m.name, entry);
                    }
                    if (m.supported) {
                        entry.available = true;
                        if (!m.complete) {
                            entry.incomplete = true;
                        }
                    }
                }
            }
        }

        private void computeOverall() {
            availableCount = 0;
            readyCount = 0;
            for (MonitorEntry monitor : monitors.values()) {
                if (monitor.available) {
                    availableCount++;
                    if (monitor.isReady()) {
                        readyCount++;
                    }
                }
            }
            failedTestCount = 0;
            for (MonitorTest test : tests) {
                if (test.outcome() == MonitorTest.Outcome.FAILED) {
                    failedTestCount++;
                }
            }
        }

        private JSONObject toJson() throws JSONException {
            JSONObject root = new JSONObject();
            root.put("availableCount", availableCount);
            root.put("readyCount", readyCount);
            root.put("notReadyCount", Math.max(0, availableCount - readyCount));

            JSONArray monitorsArray = new JSONArray();
            for (MonitorEntry monitor : monitors.values()) {
                monitorsArray.put(monitor.toJson());
            }
            root.put("monitors", monitorsArray);

            if (availableCount > 0) {
                boolean passesEpa = (availableCount - readyCount) <= 1;
                root.put("passesEpaStandard", passesEpa);
            } else {
                root.put("passesEpaStandard", JSONObject.NULL);
            }

            JSONArray testsArray = new JSONArray();
            for (MonitorTest test : tests) {
                testsArray.put(testJson(test));
            }
            root.put("monitorTests", testsArray);
            root.put("monitorTestCount", tests.size());
            root.put("failedTestCount", failedTestCount);

            return root;
        }

        private static JSONObject testJson(MonitorTest test) throws JSONException {
            JSONObject obj = new JSONObject();
            if (test.ecu() >= 0) {
                obj.put("ecu", StageValues.ecuText(test.ecu()));
            }
            if (test.mid() >= 0) {
                obj.put("mid", String.format(Locale.US, "%02X", test.mid()));
            }
            obj.put("tid", String.format(Locale.US, "%02X", test.tid()));
            if (test.monitorName() != null) {
                obj.put("monitor", test.monitorName());
            }
            if (test.testName() != null) {
                obj.put("test", test.testName());
            }
            String fmt = "%." + Math.max(0, test.decimals()) + "f";
            obj.put("value", String.format(Locale.US, fmt, test.value()));
            if (test.min() != null) {
                obj.put("min", String.format(Locale.US, fmt, test.min()));
            }
            if (test.max() != null) {
                obj.put("max", String.format(Locale.US, fmt, test.max()));
            }
            obj.put("units", test.unit() != null ? test.unit() : "");
            obj.put("outcome", test.outcome().name());
            return obj;
        }
    }

    /** One readiness monitor. */
    private static final class MonitorEntry {
        final String name;
        final boolean continuous;
        boolean available;
        boolean incomplete;

        private MonitorEntry(String name, boolean continuous) {
            this.name = name;
            this.continuous = continuous;
        }

        boolean isReady() {
            return available && !incomplete;
        }

        JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("name", name);
            obj.put("continuous", continuous);
            obj.put("available", available);
            obj.put("ready", isReady());
            // In-use performance counters (Mode 09 IUMPR) are not read here: null, a 0 would be a count
            obj.put("completions", JSONObject.NULL);
            obj.put("conditions", JSONObject.NULL);
            obj.put("completionPercentage", JSONObject.NULL);
            obj.put("iumprQuality", JSONObject.NULL);
            return obj;
        }
    }
}
