package com.obddroid.features.emissions.ui;

import com.obddroid.R;
import com.obddroid.features.emissions.data.MonitorData;

import java.util.Locale;

/**
 * What a monitor's card says. PID 01 alone decides the state and its color; the in-use counters
 * fill only the performance line and the bar, and many monitors have none (the oxygen sensor
 * heater never does).
 */
final class MonitorCard {

    // Each is readable as text on the card's dark background.
    static final int COLOR_READY = 0xFF4CAF50;      // Green
    static final int COLOR_NOT_READY = 0xFFFFC107;  // Amber
    static final int COLOR_UNKNOWN = 0xFF9E9E9E;    // Gray

    /** Bar limit of a monitor that is not ready: its lifetime ratio can be 100% or more. */
    private static final float NOT_READY_BAR_LIMIT = 0.8f;

    private MonitorCard() {
    }

    /** String resource of the status. */
    static int statusText(MonitorData monitor) {
        switch (monitor.getState()) {
            case READY:
                return R.string.emissions_monitor_card_ready;
            case NOT_READY:
                return R.string.emissions_not_ready;
            case NOT_EQUIPPED:
                return R.string.emissions_not_equipped;
            default:
                return R.string.emissions_readiness_unknown;
        }
    }

    /** Color of the status text, the indicator and the bar. */
    static int statusColor(MonitorData monitor) {
        switch (monitor.getState()) {
            case READY:
                return COLOR_READY;
            case NOT_READY:
                return COLOR_NOT_READY;
            default:
                return COLOR_UNKNOWN;
        }
    }

    /**
     * The line below the name, or null for none.
     *
     * @param driveCycleNeeded the text for a monitor that is not ready and has no counts
     */
    static String performanceLine(MonitorData monitor, String driveCycleNeeded) {
        MonitorData.State state = monitor.getState();
        if (state == MonitorData.State.NOT_EQUIPPED) {
            return null;
        }
        if (monitor.conditions == 0) {
            return state == MonitorData.State.NOT_READY ? driveCycleNeeded : null;
        }
        if (state == MonitorData.State.NOT_READY) {
            return notReadyCounts(monitor);
        }
        String counts = String.format(Locale.getDefault(), "%s (%,d / %,d)",
            monitor.getPercentageDisplay(), monitor.completions, monitor.conditions);
        return state == MonitorData.State.READY ? counts + qualityLines(monitor) : counts;
    }

    private static String notReadyCounts(MonitorData monitor) {
        if (monitor.completions == 0) {
            return String.format(Locale.getDefault(),
                "0%% • %,d conditions encountered, 0 completions", monitor.conditions);
        }
        return String.format(Locale.getDefault(),
            "%s • %,d completions / %,d conditions (needs more driving)",
            monitor.getPercentageDisplay(), monitor.completions, monitor.conditions);
    }

    private static String qualityLines(MonitorData monitor) {
        String quality = monitor.getIUMPRQuality();
        if (quality == null) {
            return "";
        }
        if (quality.contains("Low Frequency")) {
            return "\n" + quality + "\n⚠️ " + monitor.getIUMPRQualityExplanation();
        }
        return "\n" + quality;
    }

    /** The bar needs counts to draw and a readiness to draw them for. */
    static boolean hasBar(MonitorData monitor) {
        MonitorData.State state = monitor.getState();
        return monitor.conditions > 0
            && (state == MonitorData.State.READY || state == MonitorData.State.NOT_READY);
    }

    /** Layout weight of the bar's filled part, 0 to 1: a ratio can be above 1. */
    static float barWeight(MonitorData monitor) {
        float limit = monitor.getState() == MonitorData.State.READY ? 1f : NOT_READY_BAR_LIMIT;
        return Math.max(0f, Math.min(monitor.getRatio(), limit));
    }

    /** Layout weight of the bar's empty part: the two parts add up to 1. */
    static float emptyBarWeight(MonitorData monitor) {
        return 1f - barWeight(monitor);
    }
}
