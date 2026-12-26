package com.obddroid.features.emissions.data;

import java.util.Locale;
import java.util.Map;

/**
 * Calculator for OBD-II emissions readiness status
 *
 * The one place that decides the verdict; the screen and every export show the same one:
 * - A check engine light (MIL) that is on fails an OBD inspection, whatever the monitors say
 * - Without an answer to PID 01 the light is unknown, so there is no verdict on the test
 * - EPA readiness guideline for 2001+ vehicles: no more than 1 monitor may be "not ready"
 *
 * This class has no Android dependencies and can be unit tested independently.
 */
public class EmissionsCalculator {

    /** What the data says about an emissions test. */
    public enum Verdict {
        /** Nothing read yet. */
        NO_DATA,
        /** Only in-use counters were read; PID 01, which has the light and the readiness, was not. */
        LIGHT_NOT_READ,
        /** The check engine light is on, which fails the test by itself. */
        MIL_ON,
        /** Too many monitors are incomplete. */
        NOT_READY,
        READY
    }

    /**
     * Emissions readiness status
     */
    public static class ReadinessStatus {
        public final Verdict verdict;
        public final boolean isReady;
        /** False until PID 01 was read; the monitor counts are then unknown and must not be shown. */
        public final boolean countsKnown;
        public final int availableCount;
        public final int readyCount;
        public final int notReadyCount;
        public final int dtcCount;

        ReadinessStatus(Verdict verdict, boolean countsKnown, int availableCount, int readyCount,
                        int notReadyCount, int dtcCount) {
            this.verdict = verdict;
            this.isReady = verdict == Verdict.READY;
            this.countsKnown = countsKnown;
            this.availableCount = availableCount;
            this.readyCount = readyCount;
            this.notReadyCount = notReadyCount;
            this.dtcCount = dtcCount;
        }

        /** One-character symbol shown beside the status text. */
        public String getSymbol() {
            switch (verdict) {
                case READY:
                    return "✓";
                case MIL_ON:
                    return "✗";
                case NOT_READY:
                    return "⚠";
                default:
                    return "?";
            }
        }

        /**
         * Get status description for the screen and the exports
         */
        public String getStatusText() {
            switch (verdict) {
                case READY:
                    return "READY FOR EMISSIONS TEST";
                case MIL_ON:
                    return "CHECK ENGINE LIGHT ON - WILL NOT PASS";
                case NOT_READY:
                    return "NOT READY FOR EMISSIONS TEST";
                case LIGHT_NOT_READ:
                    return "CHECK ENGINE LIGHT NOT READ";
                default:
                    return "WAITING FOR DATA";
            }
        }

        /**
         * Get status subtext for UI display
         */
        public String getSubtext() {
            String monitors = String.format(Locale.getDefault(), "%d of %d monitors complete",
                readyCount, availableCount);
            switch (verdict) {
                case READY:
                    return monitors + " • Meets the EPA readiness guideline";
                case MIL_ON:
                    return String.format(Locale.getDefault(), "%d fault code(s) stored • ", dtcCount) + monitors;
                case NOT_READY:
                    return monitors + String.format(Locale.getDefault(), " • %d monitor(s) need drive cycle",
                        notReadyCount);
                case LIGHT_NOT_READ:
                    return "The vehicle has not reported its readiness status, so test readiness is unknown";
                default:
                    return "Connect to vehicle to retrieve emissions monitor status";
            }
        }
    }

    /** The verdict for everything the manager holds. */
    public static ReadinessStatus calculateReadiness(EmissionsDataManager data) {
        return calculateReadiness(data.getMonitorDataMap(), data.hasReadiness(), data.isMilOn(),
            data.getDtcCount());
    }

    /**
     * Calculate overall emissions test readiness
     *
     * @param monitorDataMap Map of monitor keys to MonitorData objects
     * @param readinessKnown true when PID 01 was read; without it the light is unknown
     * @param milOn true if any ECU commands the check engine light on
     * @param dtcCount emission-related fault codes stored, over all ECUs
     * @return ReadinessStatus with calculation results
     */
    public static ReadinessStatus calculateReadiness(Map<String, MonitorData> monitorDataMap,
                                                     boolean readinessKnown, boolean milOn, int dtcCount) {
        int availableCount = 0;
        int readyCount = 0;
        int notReadyCount = 0;

        // Count available and ready monitors
        for (MonitorData monitor : monitorDataMap.values()) {
            if (monitor.isAvailable) {
                availableCount++;
            }
            if (monitor.getState() == MonitorData.State.READY) {
                readyCount++;
            } else if (monitor.getState() == MonitorData.State.NOT_READY) {
                notReadyCount++;
            }
        }

        Verdict verdict;
        if (milOn) {
            verdict = Verdict.MIL_ON;
        } else if (availableCount == 0) {
            verdict = Verdict.NO_DATA;
        } else if (!readinessKnown) {
            verdict = Verdict.LIGHT_NOT_READ;
        } else if (notReadyCount > 1) {
            verdict = Verdict.NOT_READY;
        } else {
            verdict = Verdict.READY;
        }
        return new ReadinessStatus(verdict, readinessKnown, availableCount, readyCount, notReadyCount, dtcCount);
    }

    /**
     * Count number of available monitors
     *
     * @param monitorDataMap Map of monitors
     * @return Count of available monitors
     */
    public static int countAvailableMonitors(Map<String, MonitorData> monitorDataMap) {
        int count = 0;
        for (MonitorData monitor : monitorDataMap.values()) {
            if (monitor.isAvailable) {
                count++;
            }
        }
        return count;
    }

    /**
     * Count number of ready monitors
     *
     * @param monitorDataMap Map of monitors
     * @return Count of ready monitors
     */
    public static int countReadyMonitors(Map<String, MonitorData> monitorDataMap) {
        int count = 0;
        for (MonitorData monitor : monitorDataMap.values()) {
            if (monitor.isReady) {
                count++;
            }
        }
        return count;
    }
}
