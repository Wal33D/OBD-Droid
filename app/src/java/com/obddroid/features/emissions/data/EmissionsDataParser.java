package com.obddroid.features.emissions.data;

import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Turns the link's decoded emissions data into the screen's monitor entries.
 *
 * <ul>
 *   <li>Readiness: {@link MonitorStatus} from Service 01 PID 01, one per ECU.</li>
 *   <li>In-use performance (IUMPR): the counters of Service 09 INFOTYPE 08 (spark) or 0B
 *       (compression), as {@link VehicleInfo#numbers()} lists them.</li>
 * </ul>
 *
 * No Android dependencies, so it can be unit tested on its own.
 */
public class EmissionsDataParser {

    private static final Logger log = Logger.getLogger(EmissionsDataParser.class.getName());

    /**
     * Counter positions in INFOTYPE 08 (SAE J1979): OBDCOND, IGNCNTR, then completion/conditions
     * pairs for catalyst bank 1 and 2, O2 sensor bank 1 and 2, EGR, secondary air, EVAP.
     */
    private static final int SPARK_CAT1 = 2;
    private static final int SPARK_CAT2 = 4;
    private static final int SPARK_O2S1 = 6;
    private static final int SPARK_O2S2 = 8;
    private static final int SPARK_EGR = 10;
    private static final int SPARK_AIR = 12;
    private static final int SPARK_EVAP = 14;

    /**
     * Counter positions in INFOTYPE 0B: OBDCOND, IGNCNTR, then pairs for NMHC catalyst, NOx
     * catalyst, NOx adsorber, PM filter, exhaust gas sensor, EGR/VVT.
     */
    private static final int COMPRESSION_NMHC = 2;
    private static final int COMPRESSION_EGS = 10;
    private static final int COMPRESSION_EGR = 12;

    /**
     * The screen's monitor key for a monitor name from {@link MonitorStatus}, or null when the
     * screen has no entry for it.
     */
    public static String monitorKeyFor(String linkMonitorName) {
        if (linkMonitorName == null) {
            return null;
        }
        switch (linkMonitorName) {
            case "misfire":
                return "MISFIRE";
            case "fuel system":
                return "FUEL";
            case "components":
                return "CCM";
            case "catalyst":
            case "NMHC catalyst":
                return "CATALYST";
            case "EVAP system":
                return "EVAP";
            case "O2 sensor":
            case "exhaust gas sensor":
                return "O2SENSOR";
            case "O2 sensor heater":
                return "O2HEATER";
            case "EGR/VVT system":
                return "EGR";
            case "secondary air system":
                return "AIR";
            default:
                return null;
        }
    }

    /**
     * Check if a monitor is continuous (always running when engine is on)
     *
     * Continuous monitors: MISFIRE, FUEL, CCM
     * Non-continuous monitors: All others
     *
     * @param monitorKey Standardized monitor key
     * @return true if continuous
     */
    public static boolean isContinuousMonitor(String monitorKey) {
        return "MISFIRE".equals(monitorKey)
            || "FUEL".equals(monitorKey)
            || "CCM".equals(monitorKey);
    }

    /**
     * Sets each monitor's supported and ready flags from the PID 01 status of every ECU that
     * answered. A monitor is available if any ECU supports it, and ready only if every ECU that
     * supports it reports it complete.
     *
     * @return the number of monitor entries found in the statuses
     */
    public static int applyReadiness(List<MonitorStatus> statuses, Map<String, MonitorData> monitorDataMap) {
        for (MonitorData monitor : monitorDataMap.values()) {
            monitor.isAvailable = false;
            monitor.isReady = false;
        }
        Set<String> incomplete = new HashSet<>();
        int found = 0;
        for (MonitorStatus status : statuses) {
            if (status == null) {
                continue;
            }
            for (MonitorStatus.Monitor m : status.monitors()) {
                String key = monitorKeyFor(m.name);
                MonitorData monitor = key != null ? monitorDataMap.get(key) : null;
                if (monitor == null || !m.supported) {
                    continue;
                }
                found++;
                monitor.isAvailable = true;
                if (!m.complete) {
                    incomplete.add(key);
                }
            }
        }
        for (Map.Entry<String, MonitorData> entry : monitorDataMap.entrySet()) {
            MonitorData monitor = entry.getValue();
            monitor.isReady = monitor.isAvailable && !incomplete.contains(entry.getKey());
            if (monitor.isAvailable) {
                log.info(String.format(Locale.US, "  Monitor [%s] available, %s",
                    entry.getKey(), monitor.isReady ? "complete" : "incomplete"));
            }
        }
        return found;
    }

    /**
     * Picks the IUMPR answer to use when several ECUs answer: the one with the most OBD
     * monitoring conditions (normally the engine ECU). Null if none carries counters.
     */
    public static VehicleInfo pickIumprAnswer(List<VehicleInfo> answers) {
        VehicleInfo best = null;
        int bestConditions = -1;
        if (answers == null) {
            return null;
        }
        for (VehicleInfo info : answers) {
            int[] counters = info.numbers();
            if (counters.length < 2) {
                continue;
            }
            if (counters[0] > bestConditions) {
                best = info;
                bestConditions = counters[0];
            }
        }
        return best;
    }

    /**
     * Updates completions and conditions of each monitor from the IUMPR counters.
     *
     * @param infoType {@link VehicleInfo#IPT_SPARK} or {@link VehicleInfo#IPT_COMPRESSION}
     * @param counters the counters in INFOTYPE order
     * @param readinessKnown true when PID 01 readiness was read; otherwise a monitor counts as
     *        ready once it has completed at least once
     * @return true if any counter was used
     */
    public static boolean applyIumpr(int infoType, int[] counters, Map<String, MonitorData> monitorDataMap,
                                     boolean readinessKnown) {
        if (counters == null || counters.length < 2) {
            return false;
        }
        int obdConditions = counters[0];
        log.info(String.format(Locale.US, "applyIumpr: INFOTYPE %02X, %d counters, OBDCOND=%d, IGNCNTR=%d",
            infoType, counters.length, obdConditions, counters[1]));

        // Continuous monitors run whenever the engine runs: completions = conditions.
        if (obdConditions > 0) {
            updateContinuousMonitor(monitorDataMap, "MISFIRE", obdConditions);
            updateContinuousMonitor(monitorDataMap, "FUEL", obdConditions);
            updateContinuousMonitor(monitorDataMap, "CCM", obdConditions);
        }

        if (infoType == VehicleInfo.IPT_COMPRESSION) {
            applyPair(monitorDataMap, "CATALYST", counters, COMPRESSION_NMHC, -1, readinessKnown);
            applyPair(monitorDataMap, "O2SENSOR", counters, COMPRESSION_EGS, -1, readinessKnown);
            applyPair(monitorDataMap, "EGR", counters, COMPRESSION_EGR, -1, readinessKnown);
        } else {
            // Dual-bank engines: bank 1 and bank 2 are added together.
            applyPair(monitorDataMap, "CATALYST", counters, SPARK_CAT1, SPARK_CAT2, readinessKnown);
            applyPair(monitorDataMap, "O2SENSOR", counters, SPARK_O2S1, SPARK_O2S2, readinessKnown);
            applyPair(monitorDataMap, "EGR", counters, SPARK_EGR, -1, readinessKnown);
            applyPair(monitorDataMap, "AIR", counters, SPARK_AIR, -1, readinessKnown);
            applyPair(monitorDataMap, "EVAP", counters, SPARK_EVAP, -1, readinessKnown);
        }
        return true;
    }

    /** Applies one completion/conditions pair (and an optional second bank) if present. */
    private static void applyPair(Map<String, MonitorData> monitorDataMap, String monitorKey, int[] counters,
                                  int first, int second, boolean readinessKnown) {
        int completions = 0;
        int conditions = 0;
        if (first + 1 < counters.length) {
            completions += counters[first];
            conditions += counters[first + 1];
        }
        if (second >= 0 && second + 1 < counters.length) {
            completions += counters[second];
            conditions += counters[second + 1];
        }
        if (conditions > 0) {
            updateMonitorPerformance(monitorDataMap, monitorKey, completions, conditions, readinessKnown);
        }
    }

    /**
     * Update continuous monitor with conditions count
     *
     * Continuous monitors are always running, so completions = conditions (100%)
     */
    private static void updateContinuousMonitor(Map<String, MonitorData> monitorDataMap,
                                                 String monitorKey, int conditions) {
        MonitorData monitor = monitorDataMap.get(monitorKey);
        if (monitor == null) return;

        monitor.conditions = conditions;
        monitor.completions = conditions;

        // Mark as available if we have data
        if (conditions > 0) {
            monitor.isAvailable = true;
        }

        log.info(String.format(Locale.US, "  Updated continuous monitor [%s]: conditions=%d, completions=%d",
            monitorKey, conditions, conditions));
    }

    /** Update monitor performance data from IUMPR. */
    private static void updateMonitorPerformance(Map<String, MonitorData> monitorDataMap, String monitorKey,
                                                  int completions, int conditions, boolean readinessKnown) {
        MonitorData monitor = monitorDataMap.get(monitorKey);
        if (monitor == null) return;

        // Informational: PID 01 decides readiness when it was read.
        monitor.completions = completions;
        monitor.conditions = conditions;

        // Condition counts mean the monitor is fitted and operating.
        if (conditions > 0) {
            monitor.isAvailable = true;

            // Without PID 01, a monitor counts as ready once it has completed at least once.
            // The ratio itself is for regulatory tracking, not test readiness.
            if (!readinessKnown) {
                monitor.isReady = (completions > 0);
            }
        }

        log.info(String.format(Locale.US, "  Updated monitor [%s]: completions=%d, conditions=%d, ratio=%.1f%%",
            monitorKey, completions, conditions, monitor.getRatio() * 100));
    }
}
