package com.obddroid.ecu;

import com.obddroid.utils.ReportTime;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * The ECUs on the ECU list together with the VIN of the car they were read from and where they
 * came from. The car connected now can be another one, or none, so every export takes the VIN
 * from here. No Android views, so it is unit tested.
 */
public final class EcuReport {
    private static final Logger log = Logger.getLogger(EcuReport.class.getName());

    /** An empty ECU list. */
    public static final EcuReport NONE = new EcuReport(null, Collections.emptyList(), Origin.SCAN, null);

    private static final String CSV_HEADER = "ECU Address,Name,Type,Calibration ID,CVN\n";
    private static final String FILE_TIME = "yyyyMMdd_HHmmss";

    /** Where the ECUs came from. */
    public enum Origin { SCAN, FILE }

    private final String vin;
    private final List<EcuInfo> ecus;
    private final Origin origin;
    private final String fileName;

    private EcuReport(String vin, List<EcuInfo> ecus, Origin origin, String fileName) {
        this.vin = vin == null || vin.trim().isEmpty() ? null : vin.trim();
        this.ecus = Collections.unmodifiableList(new ArrayList<>(ecus));
        this.origin = origin;
        this.fileName = fileName;
    }

    /**
     * The result of a scan.
     *
     * @param vinAtStart the VIN when the scan started
     * @param vinAtEnd   the VIN when it ended; used only if none was known at the start
     */
    public static EcuReport scanned(String vinAtStart, String vinAtEnd, List<EcuInfo> ecus) {
        boolean knownAtStart = vinAtStart != null && !vinAtStart.trim().isEmpty();
        return new EcuReport(knownAtStart ? vinAtStart : vinAtEnd, ecus, Origin.SCAN, null);
    }

    /** Reads an exported CSV. It holds no VIN, so the VIN is unknown. A line without an address is skipped. */
    public static EcuReport fromCsv(String text, String fileName) {
        List<EcuInfo> ecus = new ArrayList<>();
        String[] lines = text.split("\r?\n");
        for (int i = 1; i < lines.length; i++) { // Skip header
            String[] parts = csvParse(lines[i]);
            if (parts.length < 5) {
                continue;
            }
            try {
                // parts[2], the type, is derived from the name and the address
                ecus.add(ecu(Integer.decode(parts[0].trim()), parts[1].trim(), parts[3].trim(), parts[4].trim()));
            } catch (NumberFormatException e) {
                log.warning("Skipping invalid line " + (i + 1));
            }
        }
        return new EcuReport(null, ecus, Origin.FILE, fileName);
    }

    /** Reads an exported JSON file, with the VIN in it. */
    public static EcuReport fromJson(String text, String fileName) throws JSONException {
        JSONObject root = new JSONObject(text);
        JSONArray array = root.getJSONArray("ecus");
        List<EcuInfo> ecus = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.getJSONObject(i);
            int address;
            try {
                address = json.has("address")
                        ? Integer.decode(json.getString("address")) : json.getInt("address_decimal");
            } catch (NumberFormatException e) {
                throw new JSONException("ECU " + (i + 1) + " has no valid address");
            }
            ecus.add(ecu(address, json.optString("name", ""), json.optString("calibration_id", ""),
                    json.optString("cvn", "")));
        }
        String vin = root.isNull("vin") ? null : root.optString("vin", "");
        return new EcuReport(vin, ecus, Origin.FILE, fileName);
    }

    private static EcuInfo ecu(int address, String name, String calibrationId, String cvn) {
        EcuInfo ecu = new EcuInfo(address);
        if (!name.isEmpty()) ecu.setName(name);
        if (!calibrationId.isEmpty()) ecu.setCalibrationId(calibrationId);
        if (!cvn.isEmpty()) ecu.setCalibrationVerification(cvn);
        return ecu;
    }

    /** The VIN of the car the ECUs were read from, or null if it is not known. */
    public String vin() {
        return vin;
    }

    /**
     * The VIN whose saved scans can be compared with these ECUs: the car they were read from, else
     * the car connected now, else null.
     */
    public String baselineVin(String connectedVin) {
        if (vin != null) {
            return vin;
        }
        return connectedVin == null || connectedVin.trim().isEmpty() ? null : connectedVin.trim();
    }

    public List<EcuInfo> ecus() {
        return ecus;
    }

    public boolean isFromFile() {
        return origin == Origin.FILE;
    }

    /** For a report from a file, when it was exported as its name tells, else the name; null for a scan. */
    public String fileLabel() {
        return isFromFile() ? asScan().dateText() : null;
    }

    /** These ECUs as one side of a comparison: a file has the time in its name, or no date. */
    public EcuScan asScan() {
        if (!isFromFile()) {
            return new EcuScan(vin, ecus);
        }
        return new EcuScan(timeInName(fileName), vin, ecus, fileName);
    }

    /** The export as JSON. */
    public String toJson(Date now) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("export_date", ReportTime.withOffset(now));
        root.put("vin", orEmpty(vin));
        root.put("ecu_count", ecus.size());

        JSONArray array = new JSONArray();
        for (EcuInfo ecu : ecus) {
            JSONObject json = new JSONObject();
            json.put("address", String.format("0x%X", ecu.getAddress()));
            json.put("address_decimal", ecu.getAddress());
            json.put("name", orEmpty(ecu.getName()));
            json.put("type", orEmpty(ecu.getEcuType()));
            json.put("calibration_id", orEmpty(ecu.getCalibrationId()));
            json.put("cvn", orEmpty(ecu.getCalibrationVerification()));
            array.put(json);
        }
        root.put("ecus", array);
        return root.toString(2);
    }

    /** Writes the export as CSV. */
    public void writeCsv(Appendable writer) throws IOException {
        writer.append(CSV_HEADER);
        for (EcuInfo ecu : ecus) {
            writer.append(String.format("0x%X", ecu.getAddress())).append(",");
            writer.append(csvEscape(ecu.getName())).append(",");
            writer.append(csvEscape(ecu.getEcuType())).append(",");
            writer.append(csvEscape(ecu.getCalibrationId())).append(",");
            writer.append(csvEscape(ecu.getCalibrationVerification())).append("\n");
        }
    }

    /** The file name of an ECU list export. */
    public String exportName(Date now, String extension) {
        return exportName(vin, "ecu_modules", now, extension);
    }

    /** {last 6 of the VIN, or UNKNOWN}-{kind}-{yyyyMMdd_HHmmss}.{extension} */
    public static String exportName(String vin, String kind, Date now, String extension) {
        // A VIN from an imported file can be any text, and a file name takes no slash
        boolean usable = vin != null && vin.matches("[A-Za-z0-9]{6,}");
        String suffix = usable ? vin.substring(vin.length() - 6) : "UNKNOWN";
        return suffix + "-" + kind + "-" + new SimpleDateFormat(FILE_TIME, Locale.US).format(now)
                + "." + extension;
    }

    /**
     * Writes the first lines of a comparison export: both sides, each with its own VIN.
     *
     * @param currentVin   the VIN of the ECUs compared with the baseline, or null
     * @param currentLabel what {@link #fileLabel} gives for them
     */
    public static void writeComparisonHeader(Appendable writer, EcuScan baseline, String currentVin,
                                             String currentLabel) throws IOException {
        writer.append("# ECU Comparison Report\n");
        writer.append("# Baseline Scan: ").append(baseline.dateText()).append("\n");
        writer.append("# Baseline VIN: ").append(vinText(baseline.getVin())).append("\n");
        writer.append("# Current Scan: ").append(currentLabel != null ? currentLabel : "Live Data").append("\n");
        writer.append("# Current VIN: ").append(vinText(currentVin)).append("\n");
        writer.append("\n");
    }

    private static String vinText(String vin) {
        return vin == null || vin.isEmpty() ? "Unknown" : csvEscape(vin);
    }

    /** The time in the name of an exported file, {VIN}-ecu_modules-{yyyyMMdd_HHmmss}.csv, or {@link EcuScan#NO_DATE}. */
    private static long timeInName(String name) {
        String[] parts = name == null ? new String[0] : name.split("-");
        if (parts.length >= 3) {
            try {
                Date date = new SimpleDateFormat(FILE_TIME, Locale.US).parse(parts[parts.length - 1]);
                if (date != null) {
                    return date.getTime();
                }
            } catch (ParseException e) {
                log.fine("No time in the name of the imported file");
            }
        }
        return EcuScan.NO_DATE;
    }

    /** Parses a CSV line with quoted values. */
    private static String[] csvParse(String line) {
        List<String> result = new ArrayList<>();
        boolean inQuotes = false;
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                result.add(current.toString());
                current = new StringBuilder();
            } else {
                current.append(c);
            }
        }
        result.add(current.toString());
        return result.toArray(new String[0]);
    }

    /** Escapes a CSV value (commas and quotes). */
    private static String csvEscape(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static String orEmpty(String value) {
        return value != null ? value : "";
    }
}
