package com.obddroid.scan;

import com.obddroid.R;
import com.obddroid.utils.SnackbarHelper.MessageType;

/**
 * How a finished scan is announced on the scan screen (obd-6o6j). A failed stage does not stop a
 * scan, so a scan that ran to its end may still have read only a part of the vehicle.
 *
 * <p>Holds resource ids and counts, no text, so it is tested without a device.
 */
public final class ScanOutcome {

    private final int failedStages;
    private final int totalStages;

    private ScanOutcome(int failedStages, int totalStages) {
        this.failedStages = failedStages;
        this.totalStages = totalStages;
    }

    public static ScanOutcome of(ScanReport report) {
        int failed = 0;
        for (ScanOrchestrator.StageExecutionRecord record : report.getStageResults()) {
            if (isFailure(record.result)) {
                failed++;
            }
        }
        return new ScanOutcome(failed, report.getStageResults().size());
    }

    /**
     * The reason to show under a stage's name: what a failed or skipped stage said, or null when
     * there is nothing to explain.
     */
    public static String reasonFor(StageResult result) {
        boolean needsReason = isFailure(result) || result.getStatus() == StageResult.Status.SKIPPED;
        String message = result.getMessage();
        return needsReason && message != null && !message.isEmpty() ? message : null;
    }

    private static boolean isFailure(StageResult result) {
        return result.getStatus() == StageResult.Status.FAILED || result.isFatal();
    }

    public boolean hasFailures() {
        return failedStages > 0;
    }

    public int getFailedStages() {
        return failedStages;
    }

    public int getTotalStages() {
        return totalStages;
    }

    /** The line under the vehicle's name, a string. */
    public int getDetail() {
        return hasFailures() ? R.string.scan_results_incomplete : R.string.scan_completed_successfully;
    }

    public MessageType getMessageType() {
        return hasFailures() ? MessageType.WARNING : MessageType.SUCCESS;
    }
}
