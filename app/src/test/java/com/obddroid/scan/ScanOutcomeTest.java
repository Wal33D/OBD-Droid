package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.R;
import com.obddroid.utils.SnackbarHelper.MessageType;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.Test;

/**
 * obd-6o6j: a scan with failed stages is not announced as a success, and a stage that failed or
 * was skipped says why.
 */
public class ScanOutcomeTest {

    private static final StageResult READ = StageResult.success("4 values", new JSONObject());
    private static final StageResult SKIPPED = StageResult.skipped("No stored codes");
    private static final StageResult FAILED = StageResult.failed("The adapter did not answer", null);
    private static final StageResult FATAL = StageResult.fatalError("The link closed", null);

    private static ScanOutcome outcomeOf(StageResult... results) {
        List<ScanOrchestrator.StageExecutionRecord> records = new ArrayList<>();
        for (StageResult result : results) {
            records.add(new ScanOrchestrator.StageExecutionRecord(null, result, 0, 10));
        }
        return ScanOutcome.of(ScanReport.fromStoredData("scan_test", new JSONObject(), null, records));
    }

    @Test
    public void oneFailedStageIsAWarningWithTheCount() {
        ScanOutcome outcome = outcomeOf(READ, FAILED, SKIPPED);

        assertTrue(outcome.hasFailures());
        assertEquals(1, outcome.getFailedStages());
        assertEquals(3, outcome.getTotalStages());
        assertEquals(R.string.scan_results_incomplete, outcome.getDetail());
        assertEquals(MessageType.WARNING, outcome.getMessageType());
    }

    @Test
    public void aFatalStageCountsAsFailed() {
        ScanOutcome outcome = outcomeOf(FAILED, FATAL);

        assertEquals(2, outcome.getFailedStages());
        assertEquals(MessageType.WARNING, outcome.getMessageType());
    }

    @Test
    public void stagesThatWereReadOrSkippedAreASuccess() {
        ScanOutcome outcome = outcomeOf(READ, SKIPPED, READ);

        assertFalse(outcome.hasFailures());
        assertEquals(R.string.scan_completed_successfully, outcome.getDetail());
        assertEquals(MessageType.SUCCESS, outcome.getMessageType());
    }

    @Test
    public void aFailedOrSkippedStageGivesItsReason() {
        assertEquals("The adapter did not answer", ScanOutcome.reasonFor(FAILED));
        assertEquals("The link closed", ScanOutcome.reasonFor(FATAL));
        assertEquals("No stored codes", ScanOutcome.reasonFor(SKIPPED));
    }

    @Test
    public void aStageWithNothingToExplainGivesNoReason() {
        assertNull(ScanOutcome.reasonFor(READ));
        assertNull(ScanOutcome.reasonFor(StageResult.failed(null, null)));
        assertNull(ScanOutcome.reasonFor(StageResult.skipped("")));
    }
}
