package com.obddroid.features.fueleconomy.data;

import android.content.Context;
import android.text.TextUtils;

import com.obddroid.connection.LiveValues;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.ReportFileWriter;
import com.obddroid.utils.VehicleData;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Handles exporting fuel economy snapshots to CSV/JSON reports, in the units of the Units setting.
 */
public class FuelEconomyReportExporter {

    private static final String MIME_TYPE_CSV = "text/csv";
    private static final String MIME_TYPE_JSON = "application/json";
    private static final String NEW_LINE = System.lineSeparator();
    private final Context context;

    public FuelEconomyReportExporter(Context context) {
        this.context = context.getApplicationContext();
    }

    /** The values as the feature keeps them, in US units whatever the Units setting says. */
    public static class Snapshot {
        public String vin;
        public String vehicleName;
        public float instantMpg;
        public float averageMpg;
        public float fuelLevelPercent;
        public float estimatedRangeMiles;
        public float fuelFlowGalPerHour;
        public float throttlePercent;
        public float vehicleSpeedMph;
        public String timeToEmpty;
        public float recentAvgMpg;
        public float mediumAvgMpg;
        public float longTermAvgMpg;
        public boolean veCalibrated;
        public Float tankCapacityGallons;
        public String statusText;
        public String statusDetail;

        /** The averages for the report; one with no readings yet (0) is left out as NaN. */
        public void setHistory(FuelEconomyDataManager.HistoricalData history) {
            recentAvgMpg = averageOrNaN(history.recentAverage);
            mediumAvgMpg = averageOrNaN(history.mediumAverage);
            longTermAvgMpg = averageOrNaN(history.longTermAverage);
        }

        private static float averageOrNaN(float average) {
            return average > 0 ? average : Float.NaN;
        }
    }

    public String exportToCsv(Snapshot snapshot) throws IOException {
        Snapshot populated = populateDefaults(snapshot);
        String filename = buildFilename(populated.vin, "csv");

        FuelUnits units = FuelUnits.of(LiveValues.unitSystem(context));
        return ReportFileWriter.writeText(context, filename, MIME_TYPE_CSV,
            csvText(populated, units, currentTimestamp()));
    }

    /** The CSV report, in these units; each row with a unit names it. */
    static String csvText(Snapshot snapshot, FuelUnits units, String generatedAt) {
        String economy = units.economyUnit();
        StringBuilder csv = new StringBuilder();
        row(csv, "Generated At", generatedAt);
        row(csv, "VIN", snapshot.vin);
        row(csv, "Vehicle", snapshot.vehicleName);
        row(csv, "Fuel Economy Status", firstNonEmpty(snapshot.statusText, "N/A"));
        row(csv, "Status Detail", firstNonEmpty(snapshot.statusDetail, "N/A"));
        if (snapshot.tankCapacityGallons != null) {
            row(csv, "Tank Capacity (" + units.volumeUnit() + ")",
                String.format(Locale.US, "%.1f", units.volume(snapshot.tankCapacityGallons)));
        }
        row(csv, "VE Calibrated", snapshot.veCalibrated ? "Yes" : "No");
        csv.append(NEW_LINE);

        row(csv, "Metric", "Value");
        row(csv, "Instant " + economy, formatFloat(units.economy(snapshot.instantMpg)));
        row(csv, "Average " + economy, formatFloat(units.economy(snapshot.averageMpg)));
        row(csv, "Fuel Level (%)", formatFloat(snapshot.fuelLevelPercent));
        row(csv, "Estimated Range (" + units.distanceUnit() + ")",
            formatFloat(units.distance(snapshot.estimatedRangeMiles)));
        row(csv, "Fuel Flow (" + units.flowUnit() + ")", formatFloat(units.volume(snapshot.fuelFlowGalPerHour)));
        row(csv, "Throttle Position (%)", formatFloat(snapshot.throttlePercent));
        row(csv, "Vehicle Speed (" + units.speedUnit() + ")", formatFloat(units.speed(snapshot.vehicleSpeedMph)));
        row(csv, "Time to Empty", firstNonEmpty(snapshot.timeToEmpty, "N/A"));
        csv.append(NEW_LINE);

        csv.append("Historical Averages,,").append(NEW_LINE);
        row(csv, "Recent " + economy + " (0-5 min)", formatFloat(units.economy(snapshot.recentAvgMpg)));
        row(csv, "Medium " + economy + " (0-30 min)", formatFloat(units.economy(snapshot.mediumAvgMpg)));
        row(csv, "Long Term " + economy + " (0-3 hr)", formatFloat(units.economy(snapshot.longTermAvgMpg)));
        return csv.toString();
    }

    private static void row(StringBuilder csv, String label, String value) {
        csv.append(label).append(',').append(csvEscape(value)).append(NEW_LINE);
    }

    public String exportToJson(Snapshot snapshot) throws IOException, JSONException {
        Snapshot populated = populateDefaults(snapshot);
        String filename = buildFilename(populated.vin, "json");

        FuelUnits units = FuelUnits.of(LiveValues.unitSystem(context));
        return ReportFileWriter.writeText(context, filename, MIME_TYPE_JSON,
            json(populated, units, currentTimestampIso()).toString(2));
    }

    /** The JSON report, in these units; each key with a unit names it. */
    static JSONObject json(Snapshot snapshot, FuelUnits units, String generatedAt) throws JSONException {
        boolean imperial = units == FuelUnits.IMPERIAL;
        String economy = imperial ? "Mpg" : "LitersPer100Km";

        JSONObject root = new JSONObject();
        root.put("generatedAt", generatedAt);
        root.put("vin", snapshot.vin);
        root.put("vehicle", snapshot.vehicleName);
        root.put("status", firstNonEmpty(snapshot.statusText, "N/A"));
        root.put("statusDetail", firstNonEmpty(snapshot.statusDetail, "N/A"));
        root.put("veCalibrated", snapshot.veCalibrated);
        if (snapshot.tankCapacityGallons != null) {
            putNumber(root, imperial ? "tankCapacityGallons" : "tankCapacityLiters",
                units.volume(snapshot.tankCapacityGallons));
        }

        JSONObject metrics = new JSONObject();
        putNumber(metrics, "instant" + economy, units.economy(snapshot.instantMpg));
        putNumber(metrics, "average" + economy, units.economy(snapshot.averageMpg));
        putNumber(metrics, "fuelLevelPercent", snapshot.fuelLevelPercent);
        putNumber(metrics, imperial ? "estimatedRangeMiles" : "estimatedRangeKm",
            units.distance(snapshot.estimatedRangeMiles));
        putNumber(metrics, imperial ? "fuelFlowGallonsPerHour" : "fuelFlowLitersPerHour",
            units.volume(snapshot.fuelFlowGalPerHour));
        putNumber(metrics, "throttlePositionPercent", snapshot.throttlePercent);
        putNumber(metrics, imperial ? "vehicleSpeedMph" : "vehicleSpeedKmh", units.speed(snapshot.vehicleSpeedMph));
        metrics.put("timeToEmpty", firstNonEmpty(snapshot.timeToEmpty, "N/A"));
        root.put("metrics", metrics);

        JSONObject history = new JSONObject();
        putNumber(history, "recent" + economy, units.economy(snapshot.recentAvgMpg));
        putNumber(history, "medium" + economy, units.economy(snapshot.mediumAvgMpg));
        putNumber(history, "longTerm" + economy, units.economy(snapshot.longTermAvgMpg));
        root.put("historicalAverages", history);
        return root;
    }

    private static Snapshot populateDefaults(Snapshot snapshot) {
        Snapshot copy = snapshot != null ? snapshot : new Snapshot();
        if (TextUtils.isEmpty(copy.vin)) {
            VehicleManager vm = VehicleManager.getInstance();
            copy.vin = firstNonEmpty(vm.getCurrentVIN(), "UNKNOWN");
        }
        if (TextUtils.isEmpty(copy.vehicleName)) {
            VehicleData data = VehicleManager.getInstance().getCurrentVehicleData();
            copy.vehicleName = data != null && !TextUtils.isEmpty(data.getDisplayName())
                ? data.getDisplayName() : "Unknown Vehicle";
        }
        return copy;
    }

    private static void putNumber(JSONObject object, String key, float value) throws JSONException {
        if (!Float.isNaN(value) && !Float.isInfinite(value)) {
            object.put(key, round(value));
        }
    }

    private static float round(float value) {
        return Math.round(value * 100f) / 100f;
    }

    private static String buildFilename(String vin, String extension) {
        String normalizedVin = TextUtils.isEmpty(vin) ? "unknown" : vin;
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        return "fuel_economy_" + normalizedVin + "_" + timestamp + "." + extension;
    }

    private static String csvEscape(String value) {
        if (value == null) {
            return "";
        }
        String escaped = value.replace("\"", "\"\"");
        if (escaped.contains(",") || escaped.contains("\"") || escaped.contains("\n")) {
            return "\"" + escaped + "\"";
        }
        return escaped;
    }

    private static String firstNonEmpty(String value, String fallback) {
        return TextUtils.isEmpty(value) ? fallback : value;
    }

    private static String formatFloat(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return "N/A";
        }
        return String.format(Locale.US, "%.2f", value);
    }

    private static String currentTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    private static String currentTimestampIso() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(new Date());
    }
}
