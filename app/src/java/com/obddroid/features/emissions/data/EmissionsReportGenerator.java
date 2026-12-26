package com.obddroid.features.emissions.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Generator for emissions report exports
 *
 * Provides data formatting for CSV, JSON exports.
 * Does not handle file I/O - returns formatted strings/objects
 * that can be written by the Activity.
 *
 * This class has no Android file I/O dependencies and can be unit tested.
 */
public class EmissionsReportGenerator {

    /** Written for what only PID 01 can tell when it was not read. JSON has null instead. */
    private static final String UNKNOWN = "Unknown";

    /**
     * Generate CSV report content
     *
     * @param data Everything read from the vehicle
     * @return CSV content as string
     */
    public static String generateCSV(EmissionsDataManager data) {
        StringBuilder csv = new StringBuilder();
        String displayTimestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());

        // Compute summary stats
        EmissionsCalculator.ReadinessStatus status =
            EmissionsCalculator.calculateReadiness(data);

        // Header
        csv.append(String.format(Locale.US,
                "OBD-Droid Emissions Report,%s\n", displayTimestamp));
        csv.append(String.format(Locale.US, "Data Read,%s\n", formatReadAt(data)));
        csv.append(String.format(Locale.US, "Status,%s\n", status.getStatusText()));
        csv.append(String.format(Locale.US,
                "Available Monitors,%s\nReady Monitors,%s\nMonitors Needing Drive Cycle,%s\n\n",
                formatCount(status, status.availableCount), formatCount(status, status.readyCount),
                formatCount(status, status.notReadyCount)));
        csv.append("Monitor,Available,Ready,Completions,Conditions,Completion %,IUMPR Quality\n");

        // Monitor data rows
        for (MonitorData monitor : getOrderedMonitorList(data.getMonitorDataMap())) {
            if (monitor == null) {
                continue;
            }
            String quality = monitor.getIUMPRQuality();
            // Avoid commas disrupting CSV by replacing with semicolons
            if (quality != null) {
                quality = quality.replace(",", ";");
            } else {
                quality = "";
            }

            csv.append(String.format(Locale.US,
                    "\"%s\",%s,%s,%s,%s,%s,%s\n",
                    monitor.name,
                    formatYesNo(monitor.getAvailability()),
                    formatYesNo(readyOrNull(monitor)),
                    orEmpty(countOrNull(monitor, monitor.completions)),
                    orEmpty(countOrNull(monitor, monitor.conditions)),
                    orEmpty(monitor.getPercentageDisplay()),
                    quality));
        }

        return csv.toString();
    }

    /**
     * Generate JSON report content
     *
     * @param data Everything read from the vehicle
     * @return JSONObject containing report data
     * @throws JSONException if JSON creation fails
     */
    public static JSONObject generateJSON(EmissionsDataManager data) throws JSONException {
        String displayTimestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());

        // Compute summary stats
        EmissionsCalculator.ReadinessStatus status =
            EmissionsCalculator.calculateReadiness(data);

        // Build JSON structure
        JSONObject root = new JSONObject();
        root.put("report_type", "OBD-Droid Emissions Report");
        root.put("generated_at", displayTimestamp);
        root.put("timestamp", new Date().getTime());
        root.put("data_read_at", formatReadAt(data));

        // Summary section
        JSONObject summary = new JSONObject();
        summary.put("available_monitors", orNull(status.countsKnown ? status.availableCount : null));
        summary.put("ready_monitors", orNull(status.countsKnown ? status.readyCount : null));
        summary.put("not_ready_monitors", orNull(status.countsKnown ? status.notReadyCount : null));
        summary.put("is_ready_for_test", status.isReady);
        summary.put("status", status.getStatusText());
        if (data.hasReadiness()) {
            summary.put("mil_on", data.isMilOn());
            summary.put("emission_dtc_count", data.getDtcCount());
        }
        root.put("summary", summary);

        // Monitors array
        JSONArray monitorsArray = new JSONArray();
        for (MonitorData monitor : getOrderedMonitorList(data.getMonitorDataMap())) {
            if (monitor == null) continue;

            JSONObject monitorObj = new JSONObject();
            monitorObj.put("name", monitor.name);
            monitorObj.put("available", orNull(monitor.getAvailability()));
            monitorObj.put("ready", orNull(readyOrNull(monitor)));
            monitorObj.put("completions", orNull(countOrNull(monitor, monitor.completions)));
            monitorObj.put("conditions", orNull(countOrNull(monitor, monitor.conditions)));
            monitorObj.put("completion_percentage", orNull(monitor.getPercentageDisplay()));

            String quality = monitor.getIUMPRQuality();
            monitorObj.put("iumpr_quality", quality != null ? quality : "");

            monitorsArray.put(monitorObj);
        }
        root.put("monitors", monitorsArray);

        return root;
    }

    /** A monitor count for a report; "Unknown" until PID 01 was read. */
    public static String formatCount(EmissionsCalculator.ReadinessStatus status, int count) {
        return status.countsKnown ? String.valueOf(count) : UNKNOWN;
    }

    private static String formatYesNo(Boolean value) {
        return value == null ? UNKNOWN : value ? "Yes" : "No";
    }

    /** Null when the readiness is unknown. */
    private static Boolean readyOrNull(MonitorData monitor) {
        return monitor.readinessKnown ? monitor.isReady : null;
    }

    /** Null when the vehicle gave no in-use counts for the monitor; a count read as 0 stays 0. */
    private static Integer countOrNull(MonitorData monitor, int count) {
        return monitor.countsRead ? count : null;
    }

    private static String orEmpty(Object value) {
        return value == null ? "" : value.toString();
    }

    /** An unknown value stays in the JSON as an explicit null; put() would drop the key. */
    private static Object orNull(Object value) {
        return value == null ? JSONObject.NULL : value;
    }

    /** When the vehicle gave the data, which can be long before the export; "" when it never did. */
    public static String formatReadAt(EmissionsDataManager data) {
        long readAt = data.getReadAt();
        return readAt == 0 ? "" : new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(readAt));
    }

    /**
     * Get ordered list of monitors for export
     *
     * Order:
     * 1. Continuous monitors (MISFIRE, FUEL, CCM)
     * 2. Non-continuous monitors (CATALYST, EVAP, O2SENSOR, etc.)
     *
     * @param monitorDataMap Map of monitors
     * @return Ordered list of MonitorData objects
     */
    private static List<MonitorData> getOrderedMonitorList(Map<String, MonitorData> monitorDataMap) {
        List<MonitorData> orderedList = new ArrayList<>();

        // Add continuous monitors first
        orderedList.add(monitorDataMap.get("MISFIRE"));
        orderedList.add(monitorDataMap.get("FUEL"));
        orderedList.add(monitorDataMap.get("CCM"));

        // Add non-continuous monitors
        orderedList.add(monitorDataMap.get("CATALYST"));
        orderedList.add(monitorDataMap.get("EVAP"));
        orderedList.add(monitorDataMap.get("O2SENSOR"));
        orderedList.add(monitorDataMap.get("O2HEATER"));
        orderedList.add(monitorDataMap.get("EGR"));
        orderedList.add(monitorDataMap.get("AIR"));

        return orderedList;
    }

    /**
     * Generate filename for export
     *
     * @param extension File extension (e.g., "csv", "json", "pdf")
     * @return Formatted filename with timestamp
     */
    public static String generateFilename(String extension) {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        return "emissions_report_" + timestamp + "." + extension;
    }

    /**
     * Get display timestamp for reports
     *
     * @return Formatted timestamp string
     */
    public static String getDisplayTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }
}
