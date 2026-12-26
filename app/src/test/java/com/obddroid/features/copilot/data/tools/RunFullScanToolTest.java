package com.obddroid.features.copilot.data.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.obddroid.scan.ScanConfiguration;
import com.obddroid.scan.ScanStart;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** obd-llp0: run_full_scan starts the scan it was asked for, and says "started" only when it did. */
public class RunFullScanToolTest {

    private static final String STARTED = "Full vehicle scan started";

    private final List<ScanConfiguration> asked = new ArrayList<>();

    private String run(ScanStart outcome, JSONObject parameters) throws Exception {
        return new RunFullScanTool((context, configuration) -> {
            asked.add(configuration);
            return outcome;
        }).execute(null, parameters);
    }

    @Test
    public void theScanStartedIsTheOneAskedFor() throws Exception {
        String answer = run(ScanStart.STARTED,
            new JSONObject().put("include_live_data", false).put("include_freeze_frames", true));

        assertEquals(1, asked.size());
        assertFalse(asked.get(0).isIncludeLiveData());
        assertTrue(asked.get(0).isIncludeFreezeFrames());
        assertTrue(answer, answer.startsWith(STARTED));
        assertTrue(answer, answer.contains("live data (disabled)"));
        assertTrue(answer, answer.contains("freeze frames (enabled)"));
        assertTrue(answer, answer.contains("not ready yet"));
    }

    @Test
    public void withoutArgumentsEverythingIsIncluded() throws Exception {
        run(ScanStart.STARTED, new JSONObject());

        assertTrue(asked.get(0).isIncludeLiveData());
        assertTrue(asked.get(0).isIncludeFreezeFrames());
    }

    @Test
    public void aScanThatDidNotStartIsNotCalledStarted() throws Exception {
        for (ScanStart outcome : ScanStart.values()) {
            if (outcome == ScanStart.STARTED) {
                continue;
            }
            String answer = run(outcome, new JSONObject());
            assertFalse(outcome + ": " + answer, answer.contains(STARTED));
            assertTrue(outcome + ": " + answer, answer.startsWith("No scan was started")
                || answer.startsWith("No new scan was started"));
        }
    }
}
