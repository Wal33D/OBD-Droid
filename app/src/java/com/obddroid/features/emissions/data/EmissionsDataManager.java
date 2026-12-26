package com.obddroid.features.emissions.data;

import com.obddroid.connection.LinkRequests;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.MonitorStatus;
import com.obddroid.link.decode.VehicleInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Manager for emissions monitor data
 *
 * Manages the collection of OBD-II emissions monitors and provides
 * high-level operations for updating and querying monitor status.
 *
 * Maintains a LinkedHashMap to preserve monitor display order:
 * - Continuous monitors (MISFIRE, FUEL, CCM)
 * - Non-continuous monitors (CATALYST, EVAP, O2SENSOR, etc.)
 */
public class EmissionsDataManager {

    private static final Logger log = Logger.getLogger(EmissionsDataManager.class.getName());

    private final Map<String, MonitorData> monitorDataMap;
    private List<MonitorStatus> readiness = new ArrayList<>();
    private int iumprInfoType;
    private int[] iumprCounters;
    /** When the readiness and the counters were read, in epoch milliseconds; 0 without them. */
    private long readinessReadAt;
    private long iumprReadAt;
    /** The car the data is from; null until its VIN is known. */
    private String vin;

    public EmissionsDataManager() {
        this.monitorDataMap = new LinkedHashMap<>();
        initializeMonitors();
    }

    /**
     * Initialize all standard OBD-II emissions monitors
     *
     * Creates monitor data objects in proper display order:
     * 1. Continuous monitors (always running)
     * 2. Non-continuous monitors (require specific conditions)
     */
    private void initializeMonitors() {
        // Continuous monitors (always running when engine is on)
        monitorDataMap.put("MISFIRE", new MonitorData("Misfire Detection"));
        monitorDataMap.put("FUEL", new MonitorData("Fuel System Monitor"));
        monitorDataMap.put("CCM", new MonitorData("Comprehensive Component (CCM)"));

        // Non-continuous monitors (require specific drive cycle conditions)
        monitorDataMap.put("CATALYST", new MonitorData("Catalyst Efficiency"));
        monitorDataMap.put("EVAP", new MonitorData("EVAP System"));
        monitorDataMap.put("O2SENSOR", new MonitorData("O2 Sensor Monitor"));
        monitorDataMap.put("O2HEATER", new MonitorData("O2 Sensor Heater"));
        monitorDataMap.put("EGR", new MonitorData("EGR System"));
        monitorDataMap.put("AIR", new MonitorData("Secondary Air System"));

        log.info("Initialized " + monitorDataMap.size() + " emissions monitors");
    }

    /**
     * Get the monitor data map
     *
     * @return Map of monitor keys to MonitorData objects
     */
    public Map<String, MonitorData> getMonitorDataMap() {
        return monitorDataMap;
    }

    /**
     * Get a specific monitor by key
     *
     * @param monitorKey Monitor key (e.g., "MISFIRE", "CATALYST")
     * @return MonitorData or null if not found
     */
    public MonitorData getMonitor(String monitorKey) {
        return monitorDataMap.get(monitorKey);
    }

    /**
     * Stores the PID 01 readiness of every ECU that answered and recomputes the monitors.
     * An empty list means readiness is unknown.
     */
    public void setReadiness(List<MonitorStatus> statuses) {
        List<MonitorStatus> copy = new ArrayList<>();
        if (statuses != null) {
            for (MonitorStatus status : statuses) {
                if (status != null) {
                    copy.add(status);
                }
            }
        }
        readiness = copy;
        readinessReadAt = copy.isEmpty() ? 0 : now();
        recompute();
    }

    /**
     * Stores the IUMPR answer (Service 09 INFOTYPE 08 or 0B) and recomputes the monitors.
     * Null means none.
     */
    public void setIumpr(VehicleInfo answer) {
        if (answer == null) {
            setIumprCounters(0, null);
        } else {
            setIumprCounters(answer.infoType(), answer.numbers());
        }
    }

    /**
     * Takes the outcome of an IUMPR read. A vehicle that has no counters clears them; a read that
     * failed says nothing about the vehicle and keeps them.
     *
     * @return true if the vehicle answered the question, with or without counters
     */
    public boolean applyIumprResult(ObdResult<List<VehicleInfo>> result) {
        if (result.isOk()) {
            setIumpr(EmissionsDataParser.pickIumprAnswer(result.value()));
            return true;
        }
        log.info("IUMPR not read: " + result.error());
        if (LinkRequests.vehicleDeclined(result.error())) {
            setIumpr(null);
            return true;
        }
        return false;
    }

    /** Stores IUMPR counters in INFOTYPE order; null means none. */
    public void setIumprCounters(int infoType, int[] counters) {
        iumprInfoType = infoType;
        iumprCounters = counters == null ? null : counters.clone();
        iumprReadAt = counters == null ? 0 : now();
        recompute();
    }

    /**
     * When the data on screen was read, in epoch milliseconds: the readiness, which decides the
     * verdict, or the counters when there is nothing else. 0 when nothing was read.
     */
    public long getReadAt() {
        return hasReadiness() ? readinessReadAt : iumprReadAt;
    }

    long now() {
        return System.currentTimeMillis();
    }

    /**
     * The connected car's VIN is known. Data read before the first VIN is that car's own, since a
     * new connection resets; data of another VIN is dropped.
     *
     * @return true if the data was dropped
     */
    public boolean setVehicle(String newVin) {
        if (newVin == null || newVin.equals(vin)) {
            return false;
        }
        boolean otherCar = vin != null;
        if (otherCar) {
            reset();
        }
        vin = newVin;
        return otherCar;
    }

    /** True once PID 01 readiness was read. */
    public boolean hasReadiness() {
        return !readiness.isEmpty();
    }

    /** True once IUMPR counters were read. */
    public boolean hasIumpr() {
        return iumprCounters != null;
    }

    /** True if any ECU reports the malfunction indicator lamp on. */
    public boolean isMilOn() {
        for (MonitorStatus status : readiness) {
            if (status.milOn()) {
                return true;
            }
        }
        return false;
    }

    /** True if an ECU reports a compression-ignition (diesel) engine. */
    public boolean isCompressionIgnition() {
        for (MonitorStatus status : readiness) {
            if (status.compressionIgnition()) {
                return true;
            }
        }
        return false;
    }

    /** Emission-related DTC count, summed over the ECUs that answered PID 01. */
    public int getDtcCount() {
        int count = 0;
        for (MonitorStatus status : readiness) {
            count += status.dtcCount();
        }
        return count;
    }

    /**
     * Rebuilds every monitor from the stored data. IUMPR goes first so that PID 01, which is
     * authoritative, decides availability and readiness when it was read.
     */
    private void recompute() {
        for (MonitorData monitor : monitorDataMap.values()) {
            monitor.readinessKnown = false;
            monitor.isAvailable = false;
            monitor.isReady = false;
            monitor.countsRead = false;
            monitor.conditions = 0;
            monitor.completions = 0;
        }
        if (iumprCounters != null) {
            EmissionsDataParser.applyIumpr(iumprInfoType, iumprCounters, monitorDataMap, hasReadiness());
        }
        if (hasReadiness()) {
            int found = EmissionsDataParser.applyReadiness(readiness, monitorDataMap);
            log.info("recompute: " + found + " supported monitor entries from " + readiness.size() + " ECU(s)");
        }
    }

    /**
     * Reset all monitor data to default state: the car it came from is gone
     */
    public void reset() {
        monitorDataMap.clear();
        readiness = new ArrayList<>();
        iumprInfoType = 0;
        iumprCounters = null;
        readinessReadAt = 0;
        iumprReadAt = 0;
        vin = null;
        initializeMonitors();
        log.info("Reset all monitor data");
    }

    /**
     * Check if any monitor data is available
     *
     * @return true if at least one monitor has data
     */
    public boolean hasData() {
        for (MonitorData monitor : monitorDataMap.values()) {
            if (monitor.isAvailable) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get list of continuous monitors
     *
     * @return List of MonitorData for continuous monitors
     */
    public List<MonitorData> getContinuousMonitors() {
        List<MonitorData> monitors = new ArrayList<>();
        monitors.add(monitorDataMap.get("MISFIRE"));
        monitors.add(monitorDataMap.get("FUEL"));
        monitors.add(monitorDataMap.get("CCM"));
        return monitors;
    }

    /**
     * Get list of non-continuous monitors
     *
     * @return List of MonitorData for non-continuous monitors
     */
    public List<MonitorData> getNonContinuousMonitors() {
        List<MonitorData> monitors = new ArrayList<>();
        for (Map.Entry<String, MonitorData> entry : monitorDataMap.entrySet()) {
            String key = entry.getKey();
            if (!EmissionsDataParser.isContinuousMonitor(key)) {
                monitors.add(entry.getValue());
            }
        }
        return monitors;
    }

    /**
     * Get summary statistics. Monitors of unknown readiness count as neither ready nor not ready.
     *
     * @return Summary object with counts and status
     */
    public Summary getSummary() {
        int available = 0;
        int ready = 0;
        int notReady = 0;

        for (MonitorData monitor : monitorDataMap.values()) {
            if (monitor.isAvailable) {
                available++;
            }
            if (monitor.getState() == MonitorData.State.READY) {
                ready++;
            } else if (monitor.getState() == MonitorData.State.NOT_READY) {
                notReady++;
            }
        }

        return new Summary(available, ready, notReady);
    }

    /**
     * Summary statistics for emissions monitors
     */
    public static class Summary {
        public final int availableCount;
        public final int readyCount;
        public final int notReadyCount;

        public Summary(int availableCount, int readyCount, int notReadyCount) {
            this.availableCount = availableCount;
            this.readyCount = readyCount;
            this.notReadyCount = notReadyCount;
        }
    }
}
