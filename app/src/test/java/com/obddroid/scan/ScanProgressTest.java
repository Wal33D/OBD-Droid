package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** obd-ijwv: a screen that opens in the middle of a scan counts on from where the scan is. */
public class ScanProgressTest {

    private static final StageResult READ = StageResult.success("read", new JSONObject());

    private static ScanProgress afterStages(int finished, int total) {
        ScanProgress progress = ScanProgress.of(total);
        for (int i = 0; i < finished; i++) {
            progress = progress.stageStarted("stage " + i).stageCompleted(READ);
        }
        return progress;
    }

    @Test
    public void theStageAfterThreeOfNineGivesFourOfNine() {
        ScanProgress progress = afterStages(3, 9).stageStarted("stage 3").stageCompleted(READ);

        assertEquals(4, progress.getCompletedStages());
        assertEquals(9, progress.getTotalStages());
        assertEquals(44, progress.getPercent());
        assertFalse(progress.isAllCompleted());
    }

    @Test
    public void anUnknownNumberOfStagesIsZeroPercent() {
        assertEquals(0, ScanProgress.of(0).getPercent());
        assertEquals(0, afterStages(1, 0).getPercent());
        assertFalse(afterStages(1, 0).isAllCompleted());
    }

    @Test
    public void allStagesFinishedIsAHundredPercent() {
        assertEquals(100, afterStages(9, 9).getPercent());
        assertTrue(afterStages(9, 9).isAllCompleted());
    }

    @Test
    public void itNamesTheFinishedStagesAndTheOneThatRuns() {
        ScanProgress progress = afterStages(2, 9).stageStarted("stage 2");

        assertEquals("stage 0", progress.getFinishedStages().get(0).getName());
        assertEquals("stage 1", progress.getFinishedStages().get(1).getName());
        assertEquals(READ, progress.getFinishedStages().get(1).getResult());
        assertEquals("stage 2", progress.getCurrentStage());
        assertNull(progress.stageCompleted(READ).getCurrentStage());
    }

    @Test
    public void aStepLeavesTheProgressAlreadyHandedOutAlone() {
        ScanProgress handedOut = afterStages(3, 9);

        handedOut.stageStarted("stage 3").stageCompleted(READ);

        assertEquals(3, handedOut.getCompletedStages());
    }
}
