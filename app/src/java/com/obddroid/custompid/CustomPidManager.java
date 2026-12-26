package com.obddroid.custompid;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.obddroid.ui.model.DisplayPreferencesStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.obddroid.utils.DebugLog;

/**
 * Manager class for custom PID operations
 * Handles CRUD, validation, and pre-loaded manufacturer PIDs
 *
 * @author Wal33D
 */
public class CustomPidManager {
    private static final String TAG = "CustomPidManager";

    /** The first line of an exported CSV. */
    private static final String CSV_HEADER = "Name,PID Hex,Formula,Units,Make,Model,Years,Description";

    private final CustomPidDatabase database;
    private final SharedPreferences settings;
    private final DisplayPreferencesStore display;
    private static CustomPidManager instance;

    public static synchronized CustomPidManager getInstance(Context context) {
        if (instance == null) {
            instance = new CustomPidManager(context.getApplicationContext());
        }
        return instance;
    }

    private CustomPidManager(Context context) {
        this.database = CustomPidDatabase.getInstance(context);
        this.settings = PreferenceManager.getDefaultSharedPreferences(context);
        this.display = DisplayPreferencesStore.shared(context);

        // Load sample PIDs if database is empty
        if (database.getPidCount() == 0) {
            Log.i(TAG, "Loading sample manufacturer-specific PIDs");
            loadSamplePids();
        }
    }

    /**
     * For unit tests: a manager with no database behind it. The test overrides the methods that
     * use the database or the settings.
     */
    CustomPidManager() {
        this.database = null;
        this.settings = null;
        this.display = null;
    }

    /**
     * Add a new custom PID
     *
     * @throws PidFormulaParser.FormulaException with the reason, if the formula is not valid or
     *     the link would refuse the request ({@link CustomPidRequest}), or if there are as many
     *     custom PIDs as there is room for
     */
    public long addPid(CustomPid pid) throws PidFormulaParser.FormulaException {
        validate(pid);
        long id = insert(pid);
        if (isRead(pid)) {
            offerValue(pid.getReservedPid());
        }
        return id;
    }

    /**
     * Update an existing PID. It keeps its reserved number. If this switches it on, its value
     * joins a saved "Values to read" selection, once ({@link CustomPidSavedKeys#offer}); an edit
     * of a PID that is on already leaves the selection alone.
     *
     * @throws PidFormulaParser.FormulaException as {@link #addPid}
     */
    public boolean updatePid(CustomPid pid) throws PidFormulaParser.FormulaException {
        validate(pid);
        boolean wasRead = isRead(getPid(pid.getId()));
        if (pid.isEnabled() && pid.getReservedPid() == CustomPid.NO_RESERVED_PID) {
            giveReservedPid(pid);
        }
        if (update(pid) == 0) {
            return false;
        }
        if (!wasRead && isRead(pid)) {
            offerValue(pid.getReservedPid());
        }
        return true;
    }

    /** True if the app reads this PID: it is on, has a reserved number and is valid. */
    private static boolean isRead(CustomPid pid) {
        return pid != null && pid.isEnabled() && pid.getReservedPid() != CustomPid.NO_RESERVED_PID
                && CustomPidIntegration.toCustomValue(pid, pid.getReservedPid()) != null;
    }

    /**
     * Switch a saved PID off. Nothing is checked: a PID saved earlier with a request the link
     * refuses can still be switched off.
     */
    public boolean disablePid(CustomPid pid) {
        pid.setEnabled(false);
        return update(pid) > 0;
    }

    /**
     * Checks the formula and the request before a PID is saved, and puts the request in the form
     * the link sends: upper case, no spaces.
     */
    private static void validate(CustomPid pid) throws PidFormulaParser.FormulaException {
        // Validate formula
        if (!PidFormulaParser.isValidFormula(pid.getFormula())) {
            throw new PidFormulaParser.FormulaException("Invalid formula: " + pid.getFormula());
        }

        // The request: the same rule the link applies before it sends one
        String refusal = CustomPidRequest.refusal(pid.getPidHex());
        if (refusal != null) {
            throw new PidFormulaParser.FormulaException(refusal);
        }
        pid.setPidHex(CustomPidRequest.wireRequest(pid.getPidHex()));
    }

    /** Saves a new PID; returns its row id. */
    long insert(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
        return database.insertPid(pid);
    }

    /** Gives a saved PID that has no reserved number one. */
    void giveReservedPid(CustomPid pid) throws CustomPidNumbers.NoneLeftException {
        database.giveReservedPid(pid);
    }

    /** Saves a changed PID; returns the number of rows changed. */
    int update(CustomPid pid) {
        return database.updatePid(pid);
    }

    /**
     * Delete a PID, and the choices saved for its value
     */
    public boolean deletePid(long id) {
        CustomPid pid = getPid(id);
        if (delete(id) == 0) {
            return false;
        }
        if (pid != null && pid.getReservedPid() != CustomPid.NO_RESERVED_PID) {
            removeSavedKeys(pid.getReservedPid());
        }
        return true;
    }

    /** Deletes a saved PID; returns the number of rows deleted. */
    int delete(long id) {
        return database.deletePid(id);
    }

    /** Adds the value under a reserved number to a saved "Values to read" selection, once. */
    void offerValue(int reservedPid) {
        CustomPidSavedKeys.offer(settings, reservedPid);
    }

    /** Removes the choices saved under a reserved number. */
    void removeSavedKeys(int reservedPid) {
        CustomPidSavedKeys.remove(settings, display, reservedPid);
    }

    /**
     * Get a PID by ID
     */
    public CustomPid getPid(long id) {
        return database.getPid(id);
    }

    /**
     * Get all PIDs
     */
    public List<CustomPid> getAllPids() {
        return database.getAllPids();
    }

    /**
     * Get enabled PIDs only
     */
    public List<CustomPid> getEnabledPids() {
        return database.getEnabledPids();
    }

    /**
     * Get PIDs for specific vehicle
     */
    public List<CustomPid> getPidsForVehicle(String make, String model, int year) {
        return database.getPidsForVehicle(make, model, year);
    }

    /**
     * Search PIDs
     */
    public List<CustomPid> searchPids(String query) {
        return database.searchPids(query);
    }

    /**
     * Evaluate a PID with given response bytes
     */
    public double evaluatePid(CustomPid pid, int[] bytes) throws PidFormulaParser.FormulaException {
        return PidFormulaParser.evaluate(pid.getFormula(), bytes);
    }

    /**
     * Test a PID formula with sample data
     */
    public String testFormula(String formula, int[] testBytes) {
        try {
            double result = PidFormulaParser.evaluate(formula, testBytes);
            return String.format(Locale.getDefault(), "Result: %.2f", result);
        } catch (PidFormulaParser.FormulaException e) {
            return "Error: " + e.getMessage();
        }
    }

    /**
     * Load sample manufacturer-specific PIDs
     * These are common custom PIDs for popular vehicles
     */
    private void loadSamplePids() {
        List<CustomPid> samplePids = new ArrayList<>();

        // Subaru PIDs
        samplePids.add(createPid("Boost Pressure", "221634", "(A*256+B)/10", "kPa",
                "Subaru", "WRX, STI", "2008-2021",
                "Turbo boost pressure for Subaru WRX/STI"));

        samplePids.add(createPid("Feedback Knock", "221418", "A-128", "degrees",
                "Subaru", null, "2008-2021",
                "Feedback knock correction"));

        samplePids.add(createPid("Fine Learning Knock", "221419", "A-128", "degrees",
                "Subaru", null, "2008-2021",
                "Fine learning knock correction"));

        // BMW PIDs
        samplePids.add(createPid("Oil Temperature", "2101", "A-48", "°C",
                "BMW", null, "2000-2020",
                "Engine oil temperature"));

        samplePids.add(createPid("Boost Pressure", "2105", "A*0.04", "PSI",
                "BMW", null, "2000-2020",
                "Turbo boost pressure"));

        // Ford PIDs
        samplePids.add(createPid("Transmission Temp", "221210", "A*0.555-40", "°C",
                "Ford", "F-150, Mustang", "2015-2023",
                "Automatic transmission fluid temperature"));

        samplePids.add(createPid("Boost Desired", "2212", "A", "kPa",
                "Ford", "EcoBoost", "2015-2023",
                "Desired boost pressure"));

        // GM/Chevrolet PIDs
        samplePids.add(createPid("Transmission Temp", "221142", "(A*256+B)*0.1-40", "°C",
                "Chevrolet", "Corvette, Camaro", "2010-2023",
                "Transmission fluid temperature"));

        samplePids.add(createPid("Oil Life", "221E1F", "A", "%",
                "Chevrolet", null, "2010-2023",
                "Remaining oil life percentage"));

        // Honda/Acura PIDs
        samplePids.add(createPid("Battery Current", "221630", "((A*256+B)-32768)/10", "A",
                "Honda", "Accord, Civic", "2016-2023",
                "12V battery current"));

        samplePids.add(createPid("CVT Temp", "221901", "A-40", "°C",
                "Honda", "Accord, CR-V", "2014-2023",
                "CVT transmission temperature"));

        // Toyota/Lexus PIDs
        samplePids.add(createPid("Hybrid Battery SOC", "223C", "(A*100)/255", "%",
                "Toyota", "Prius, RAV4 Hybrid", "2010-2023",
                "Hybrid battery state of charge"));

        samplePids.add(createPid("Hybrid Battery Temp", "2205", "A-40", "°C",
                "Toyota", "Prius, Camry Hybrid", "2010-2023",
                "Hybrid battery temperature"));

        // Volkswagen/Audi PIDs
        samplePids.add(createPid("Boost Actual", "221104", "((A*256+B)/100)-100", "kPa",
                "Volkswagen", "GTI, Golf R", "2015-2023",
                "Actual turbo boost pressure"));

        samplePids.add(createPid("Oil Pressure", "221105", "A*10", "kPa",
                "Audi", null, "2010-2023",
                "Engine oil pressure"));

        // Mazda PIDs
        samplePids.add(createPid("Boost Pressure", "221628", "(A*256+B-101.3)*0.145", "PSI",
                "Mazda", "CX-5, CX-9", "2016-2023",
                "Turbo boost pressure for SkyActiv-G turbo"));

        // Nissan/Infiniti PIDs
        samplePids.add(createPid("Boost Pressure", "221630", "A*0.01", "bar",
                "Nissan", "370Z, GTR", "2009-2023",
                "Turbo boost pressure"));

        // Insert all sample PIDs
        for (CustomPid pid : samplePids) {
            try {
                database.insertPid(pid);
                DebugLog.d(TAG, "Loaded sample PID: " + pid.getName());
            } catch (Exception e) {
                Log.e(TAG, "Failed to load sample PID: " + pid.getName(), e);
            }
        }

        Log.i(TAG, "Loaded " + samplePids.size() + " sample manufacturer PIDs");
    }

    /**
     * Export all PIDs to CSV format
     */
    public String exportToCSV() {
        StringBuilder csv = new StringBuilder();
        csv.append(CSV_HEADER).append("\n");

        for (CustomPid pid : getAllPids()) {
            csv.append(String.format("\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\"\n",
                    escapeCSV(pid.getName()),
                    pid.getPidHex(),
                    pid.getFormula(),
                    pid.getUnits(),
                    escapeCSV(pid.getVehicleMake()),
                    escapeCSV(pid.getVehicleModel()),
                    escapeCSV(pid.getVehicleYears()),
                    escapeCSV(pid.getDescription())
            ));
        }

        return csv.toString();
    }

    /**
     * Export all PIDs as a JSON array of objects, with the same fields as the CSV
     */
    public String exportToJSON() throws JSONException {
        JSONArray array = new JSONArray();
        for (CustomPid pid : getAllPids()) {
            JSONObject json = new JSONObject();
            json.put("name", orEmpty(pid.getName()));
            json.put("pid_hex", orEmpty(pid.getPidHex()));
            json.put("formula", orEmpty(pid.getFormula()));
            json.put("units", orEmpty(pid.getUnits()));
            json.put("make", orEmpty(pid.getVehicleMake()));
            json.put("model", orEmpty(pid.getVehicleModel()));
            json.put("years", orEmpty(pid.getVehicleYears()));
            json.put("description", orEmpty(pid.getDescription()));
            array.put(json);
        }
        return array.toString(2);
    }

    /** What an import did. */
    public static final class ImportResult {
        /** How many PIDs were added. */
        public final int imported;
        /** Why the import stopped before the end of the file, or null if it did not. */
        public final String stopReason;

        ImportResult(int imported, String stopReason) {
            this.imported = imported;
            this.stopReason = stopReason;
        }
    }

    /**
     * Import PIDs from CSV format. A line that cannot be added is skipped; the import stops when
     * there is no room for another PID.
     */
    public ImportResult importFromCSV(String csv) {
        List<CustomPid> pids = new ArrayList<>();
        String[] lines = csv.split("\n");

        for (int i = 1; i < lines.length; i++) { // Skip header
            String[] parts = parseCSVLine(lines[i]);
            if (parts.length >= 8) {
                pids.add(createPid(parts[0], parts[1], parts[2], parts[3],
                        parts[4], parts[5], parts[6], parts[7]));
            }
        }
        return addImported(pids);
    }

    /**
     * Import PIDs from a file {@link #exportToJSON} wrote, with the checks of
     * {@link #importFromCSV}. Earlier versions of the app wrote CSV text into their .json files,
     * so that is read too. Nothing is imported from any other text.
     */
    public ImportResult importFromJSON(String text) {
        String content = text.trim();
        if (content.startsWith(CSV_HEADER)) {
            return importFromCSV(content);
        }

        List<CustomPid> pids = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(content);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.getJSONObject(i);
                pids.add(createPid(text(json, "name"), text(json, "pid_hex"), text(json, "formula"),
                        text(json, "units"), text(json, "make"), text(json, "model"),
                        text(json, "years"), text(json, "description")));
            }
        } catch (JSONException e) {
            Log.w(TAG, "Not a JSON list of custom PIDs", e);
            return new ImportResult(0, "The file is not a JSON list of custom PIDs");
        }
        return addImported(pids);
    }

    /** A text field of an imported PID; empty if it is missing or null. */
    private static String text(JSONObject json, String key) {
        return json.isNull(key) ? "" : json.optString(key, "");
    }

    /**
     * Helper to create a PID
     */
    private static CustomPid createPid(String name, String pidHex, String formula, String units,
                                         String make, String model, String years, String description) {
        CustomPid pid = new CustomPid(name, pidHex, formula, units);
        pid.setVehicleMake(make);
        pid.setVehicleModel(model);
        pid.setVehicleYears(years);
        pid.setDescription(description);
        return pid;
    }

    /** Adds PIDs read from a file. One that is refused is skipped; the import stops when there is no room. */
    private ImportResult addImported(List<CustomPid> pids) {
        int imported = 0;
        String stopReason = null;
        for (CustomPid pid : pids) {
            try {
                addPid(pid);
                imported++;
            } catch (CustomPidNumbers.NoneLeftException e) {
                stopReason = e.getMessage();
                break;
            } catch (Exception e) {
                Log.w(TAG, "Failed to import PID: " + pid, e);
            }
        }

        Log.i(TAG, "Imported " + imported + " PIDs");
        return new ImportResult(imported, stopReason);
    }

    /**
     * Simple CSV parser
     */
    private String[] parseCSVLine(String line) {
        List<String> result = new ArrayList<>();
        boolean inQuotes = false;
        StringBuilder field = new StringBuilder();

        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                result.add(field.toString());
                field = new StringBuilder();
            } else {
                field.append(c);
            }
        }
        result.add(field.toString());

        return result.toArray(new String[0]);
    }

    /**
     * Escape CSV values
     */
    private String escapeCSV(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\"", "\"\"");
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
