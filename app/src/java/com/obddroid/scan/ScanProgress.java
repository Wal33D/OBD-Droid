package com.obddroid.scan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * How far a running scan is: the stages finished so far, the stage that runs and the number of
 * stages in all. The scan service keeps one and hands it to a screen that opens in the middle of
 * a scan; the screen counts on from there (obd-ijwv).
 *
 * <p>Immutable, so the scan thread can hand it to the main thread.
 */
public final class ScanProgress {

    /** A stage that has ended. */
    public static final class FinishedStage {
        private final String name;
        private final StageResult result;

        private FinishedStage(String name, StageResult result) {
            this.name = name;
            this.result = result;
        }

        public String getName() {
            return name;
        }

        public StageResult getResult() {
            return result;
        }
    }

    private final int totalStages;
    private final List<FinishedStage> finishedStages;
    private final String currentStage;

    private ScanProgress(int totalStages, List<FinishedStage> finishedStages, String currentStage) {
        this.totalStages = totalStages;
        this.finishedStages = finishedStages;
        this.currentStage = currentStage;
    }

    /** A scan of this many stages, none of them begun. */
    public static ScanProgress of(int totalStages) {
        return new ScanProgress(totalStages, Collections.emptyList(), null);
    }

    public ScanProgress stageStarted(String name) {
        return new ScanProgress(totalStages, finishedStages, name);
    }

    /** The stage that runs has ended. */
    public ScanProgress stageCompleted(StageResult result) {
        List<FinishedStage> finished = new ArrayList<>(finishedStages);
        finished.add(new FinishedStage(currentStage, result));
        return new ScanProgress(totalStages, Collections.unmodifiableList(finished), null);
    }

    public int getTotalStages() {
        return totalStages;
    }

    /** The finished stages in the order they ran: the place in the list is the stage's index. */
    public List<FinishedStage> getFinishedStages() {
        return finishedStages;
    }

    public int getCompletedStages() {
        return finishedStages.size();
    }

    /** The name of the stage that runs, or null between two stages. */
    public String getCurrentStage() {
        return currentStage;
    }

    /** The share of the stages that is finished, 0 when the number of stages is not known. */
    public int getPercent() {
        return totalStages <= 0 ? 0 : getCompletedStages() * 100 / totalStages;
    }

    public boolean isAllCompleted() {
        return totalStages > 0 && getCompletedStages() >= totalStages;
    }
}
