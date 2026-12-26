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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.obddroid.utils.DebugLog;

/**
 * Manager class for custom PID operations
 * Handles CRUD, validation, and pre-loaded manufacturer PIDs
 *
 * @author Wal33D
 */
public class CustomPidManager {
    private static final String TAG = "CustomPidManager";

    /** The columns of a CSV from an earlier version of the app. */
    private static final String OLD_CSV_HEADER = "Name,PID Hex,Formula,Units,Make,Model,Years,Description";
    private static final int OLD_CSV_COLUMNS = 8;

    /** The first line of an exported CSV. */
    private static final String CSV_HEADER = OLD_CSV_HEADER + ",Minimum,Maximum,Update Period (ms),Enabled";
    private static final int CSV_COLUMNS = 12;

    /** The fields of an exported JSON object, in the order of the CSV columns. */
    private static final String[] JSON_KEYS = {"name", "pid_hex", "formula", "units", "make", "model", "years",
            "description", "min_value", "max_value", "update_period", "enabled"};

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
            CustomPidCsv.append(csv, pid.getName(), pid.getPidHex(), pid.getFormula(), pid.getUnits(),
                    pid.getVehicleMake(), pid.getVehicleModel(), pid.getVehicleYears(), pid.getDescription(),
                    String.valueOf(pid.getMinValue()), String.valueOf(pid.getMaxValue()),
                    String.valueOf(pid.getUpdatePeriod()), String.valueOf(pid.isEnabled()));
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
            json.put("min_value", pid.getMinValue());
            json.put("max_value", pid.getMaxValue());
            json.put("update_period", pid.getUpdatePeriod());
            json.put("enabled", pid.isEnabled());
            array.put(json);
        }
        return array.toString(2);
    }

    /** What an import did. */
    public static final class ImportResult {
        /** How many PIDs were added. */
        public final int imported;
        /** How many PIDs were left out because they were there before the import. */
        public final int alreadyThere;
        /** How many of those have other settings in the file: limits, update period or on/off state. */
        public final int otherSettings;
        /** How many of those got the settings from the file ({@link #useSettingsFromFile}). */
        public final int changed;
        /** For each PID that could not be added: where it is in the file, and why. */
        public final List<String> skipped;
        /** Why the import stopped before the end of the file, or null if it did not. */
        public final String stopReason;
        /** The settings {@link #useSettingsFromFile} saves; empty after it did. */
        private final List<SettingsChange> changes;

        ImportResult(int imported, int alreadyThere, List<SettingsChange> changes, List<String> skipped,
                     String stopReason) {
            this(imported, alreadyThere, changes.size(), 0, changes, skipped, stopReason);
        }

        private ImportResult(int imported, int alreadyThere, int otherSettings, int changed,
                             List<SettingsChange> changes, List<String> skipped, String stopReason) {
            this.imported = imported;
            this.alreadyThere = alreadyThere;
            this.otherSettings = otherSettings;
            this.changed = changed;
            this.changes = changes;
            this.skipped = Collections.unmodifiableList(skipped);
            this.stopReason = stopReason;
        }

        /**
         * What to ask the user before {@link #useSettingsFromFile}, once for all PIDs; null if there
         * is nothing to ask.
         */
        public String question() {
            if (changes.isEmpty()) {
                return null;
            }
            return changes.size() + (changes.size() == 1 ? " PID is" : " PIDs are")
                    + " already here with other settings. Use the settings from the file?";
        }

        /** True if every PID of the file is in the app now. */
        public boolean isComplete() {
            return skipped.isEmpty() && stopReason == null;
        }

        /**
         * The result in words, for the user.
         *
         * @param format the format of the file, "CSV" or "JSON"
         */
        public String message(String format) {
            StringBuilder message = new StringBuilder();
            if (imported == 0 && !isComplete()) {
                message.append("Nothing was imported.");
            } else {
                message.append("Imported ").append(imported).append(" PIDs from ").append(format).append('.');
            }
            if (alreadyThere > 0) {
                message.append(' ').append(alreadyThere).append(alreadyThere == 1 ? " was" : " were")
                        .append(" already there.");
            }
            if (otherSettings > 0) {
                message.append(' ').append(changed).append(changed == 1 ? " was" : " were")
                        .append(" changed to the settings from the file.");
            }
            if (!skipped.isEmpty()) {
                message.append("\n\nSkipped ").append(skipped.size()).append(':');
                for (String reason : skipped) {
                    message.append('\n').append(reason);
                }
            }
            if (stopReason != null) {
                message.append("\n\nThe import stopped: ").append(stopReason);
            }
            return message.toString();
        }
    }

    /**
     * Import PIDs from CSV format, also from a file of an earlier version, which has no columns for
     * the limits, the update period and the on/off state. A row that cannot be added is skipped,
     * and so is a PID that is there already; the same PID for another vehicle is a new one. The
     * import stops when there is no room for another PID.
     * If a PID that is there has other settings in the file, the result has a
     * {@link ImportResult#question}.
     */
    public ImportResult importFromCSV(String csv) {
        Import run = new Import();
        List<CustomPidCsv.Row> rows = CustomPidCsv.read(csv);
        // Text after the 8th column of an older file is not a setting
        boolean withSettings = !rows.isEmpty() && rows.get(0).fields.size() >= CSV_COLUMNS;

        for (int i = 0; i < rows.size() && run.fileStop == null; i++) {
            CustomPidCsv.Row row = rows.get(i);
            int columns = row.fields.size();
            if (!row.closed) {
                run.stopReading("a quote in the row that starts in line " + row.line + " is not closed");
            } else if (i > 0 && columns < OLD_CSV_COLUMNS) { // The first row is the header
                run.skip("Line " + row.line + ": " + columns + " columns instead of "
                        + (withSettings ? CSV_COLUMNS : OLD_CSV_COLUMNS));
            } else if (i > 0) {
                String[] fields = new String[CSV_COLUMNS];
                for (int column = 0; column < CSV_COLUMNS; column++) {
                    boolean given = column < columns && (withSettings || column < OLD_CSV_COLUMNS);
                    fields[column] = given ? row.fields.get(column) : "";
                }
                run.read("Line " + row.line, fields);
            }
        }
        return run.finish();
    }

    /**
     * Import PIDs from a file {@link #exportToJSON} wrote, with the checks of
     * {@link #importFromCSV}. Earlier versions of the app wrote CSV text into their .json files,
     * so that is read too. Nothing is imported from any other text.
     */
    public ImportResult importFromJSON(String text) {
        String content = text.trim();
        if (content.startsWith(OLD_CSV_HEADER)) {
            return importFromCSV(content);
        }

        List<String[]> pids = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(content);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.getJSONObject(i);
                String[] fields = new String[JSON_KEYS.length];
                for (int key = 0; key < JSON_KEYS.length; key++) {
                    fields[key] = text(json, JSON_KEYS[key]);
                }
                pids.add(fields);
            }
        } catch (JSONException e) {
            Log.w(TAG, "Not a JSON list of custom PIDs", e);
            return new ImportResult(0, 0, new ArrayList<>(), new ArrayList<>(),
                    "The file is not a JSON list of custom PIDs");
        }

        Import run = new Import();
        for (int i = 0; i < pids.size(); i++) {
            run.read("Entry " + (i + 1), pids.get(i));
        }
        return run.finish();
    }

    /** A field of an imported PID as text; empty if it is missing or null. */
    private static String text(JSONObject json, String key) {
        return json.isNull(key) ? "" : json.optString(key, "");
    }

    /**
     * Gives the PIDs that were there before an import the settings they have in the file: the
     * answer yes to {@link ImportResult#question}. A PID whose settings cannot be saved is skipped.
     *
     * @return the result of the import with this step added
     */
    public ImportResult useSettingsFromFile(ImportResult result) {
        List<String> skipped = new ArrayList<>(result.skipped);
        int changed = 0;
        for (SettingsChange change : result.changes) {
            try {
                change.settings.putOn(change.pid);
                if (!updatePid(change.pid)) {
                    throw new IllegalStateException("it is not there any more");
                }
                changed++;
            } catch (Exception e) {
                Log.w(TAG, "Failed to change PID: " + change.where, e);
                skipped.add(skippedLine(change.where, change.pid.getName(), e));
            }
        }
        return new ImportResult(result.imported, result.alreadyThere, result.otherSettings, changed,
                new ArrayList<>(), skipped, result.stopReason);
    }

    /** A PID that was there before an import, and its other settings in the file. */
    private static final class SettingsChange {
        final String where;
        final CustomPid pid;
        final FileSettings settings;

        SettingsChange(String where, CustomPid pid, FileSettings settings) {
            this.where = where;
            this.pid = pid;
            this.settings = settings;
        }
    }

    /** The settings a file gives for a PID; null for each one it does not give. */
    private static final class FileSettings {
        private final Integer minValue;
        private final Integer maxValue;
        private final Integer updatePeriod;
        private final Boolean enabled;

        /** @param fields the texts of the CSV columns */
        FileSettings(String[] fields) {
            minValue = number("minimum", fields[8]);
            maxValue = number("maximum", fields[9]);
            updatePeriod = number("update period", fields[10]);
            enabled = onOff(fields[11]);
        }

        /** Sets what the file gives; the PID keeps the rest. */
        void putOn(CustomPid pid) {
            if (minValue != null) {
                pid.setMinValue(minValue);
            }
            if (maxValue != null) {
                pid.setMaxValue(maxValue);
            }
            if (updatePeriod != null) {
                pid.setUpdatePeriod(updatePeriod);
            }
            if (enabled != null) {
                pid.setEnabled(enabled);
            }
        }

        /** True if {@link #putOn} would change nothing. */
        boolean areOn(CustomPid pid) {
            return (minValue == null || minValue == pid.getMinValue())
                    && (maxValue == null || maxValue == pid.getMaxValue())
                    && (updatePeriod == null || updatePeriod == pid.getUpdatePeriod())
                    && (enabled == null || enabled == pid.isEnabled());
        }
    }

    /** A PID of the file, or the reason why there is none at that place. */
    private static final class Entry {
        final String where;
        /** Null if the PID cannot be read; then {@link #skipped} says why. */
        final CustomPid pid;
        final FileSettings settings;
        final String skipped;
        /** The PID that was there before and is the same one, or null. */
        CustomPid partner;

        Entry(String where, CustomPid pid, FileSettings settings) {
            this.where = where;
            this.pid = pid;
            this.settings = settings;
            this.skipped = null;
        }

        Entry(String skipped) {
            this.where = null;
            this.pid = null;
            this.settings = null;
            this.skipped = skipped;
        }
    }

    /**
     * One import. It reads the whole file first, then pairs its PIDs with those that were there
     * before, and only then adds the ones with no partner: whether a PID is a new one can depend on
     * a later line of the file.
     */
    private final class Import {
        private final List<Entry> entries = new ArrayList<>();
        /** Why the file cannot be read to its end, or null. */
        private String fileStop;

        /**
         * @param where  the place in the file, for the message
         * @param fields the texts of the CSV columns
         */
        void read(String where, String[] fields) {
            try {
                CustomPid pid = createPid(fields[0], fields[1], fields[2], fields[3],
                        fields[4], fields[5], fields[6], fields[7]);
                FileSettings settings = new FileSettings(fields);
                settings.putOn(pid);
                entries.add(new Entry(where, pid, settings));
            } catch (Exception e) {
                Log.w(TAG, "Failed to read PID: " + where, e);
                skip(skippedLine(where, fields[0], e));
            }
        }

        /** Notes a place in the file with no PID that can be added. */
        void skip(String reason) {
            entries.add(new Entry(reason));
        }

        /** Notes that the rest of the file cannot be read. */
        void stopReading(String reason) {
            fileStop = reason;
        }

        /**
         * Gives each PID of the file the PID that was there before and is the same one, if there is
         * one: first for the same vehicle, then, if one of the two names no vehicle, one that is
         * left. Each PID that was there has one partner at most, since a backup gives back what was
         * saved. What was added by one import has a partner in the next, so that one adds nothing.
         */
        private void pair() {
            Map<List<String>, List<CustomPid>> before = new HashMap<>();
            for (CustomPid pid : getAllPids()) {
                before.computeIfAbsent(identity(pid), key -> new ArrayList<>()).add(pid);
            }
            for (boolean sameVehicle : new boolean[] {true, false}) {
                for (Entry entry : entries) {
                    if (entry.pid == null || entry.partner != null) {
                        continue;
                    }
                    List<CustomPid> left = before.getOrDefault(identity(entry.pid), Collections.emptyList());
                    for (int i = 0; i < left.size() && entry.partner == null; i++) {
                        CustomPid here = left.get(i);
                        if (sameVehicle ? vehicle(here).equals(vehicle(entry.pid))
                                : namesNoVehicle(here) || namesNoVehicle(entry.pid)) {
                            entry.partner = left.remove(i);
                        }
                    }
                }
            }
        }

        /** Adds the PIDs that were not there and says what happened to each one. */
        ImportResult finish() {
            pair();
            int imported = 0;
            int alreadyThere = 0;
            List<SettingsChange> changes = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            String stopReason = null;
            for (Entry entry : entries) {
                if (entry.pid == null) {
                    skipped.add(entry.skipped);
                } else if (entry.partner != null) {
                    alreadyThere++;
                    if (!entry.settings.areOn(entry.partner)) {
                        changes.add(new SettingsChange(entry.where, entry.partner, entry.settings));
                    }
                } else {
                    try {
                        addPid(entry.pid);
                        imported++;
                    } catch (CustomPidNumbers.NoneLeftException e) {
                        stopReason = e.getMessage();
                        break;
                    } catch (Exception e) {
                        Log.w(TAG, "Failed to import PID: " + entry.where, e);
                        skipped.add(skippedLine(entry.where, entry.pid.getName(), e));
                    }
                }
            }
            Log.i(TAG, "Imported " + imported + " PIDs, " + alreadyThere + " already there, "
                    + changes.size() + " of them with other settings, " + skipped.size() + " skipped");
            return new ImportResult(imported, alreadyThere, changes, skipped,
                    stopReason == null ? fileStop : stopReason);
        }
    }

    /** The line of the message for a PID that could not be saved. */
    private static String skippedLine(String where, String name, Exception e) {
        return where + " (" + name + "): " + (e.getMessage() == null ? "it could not be saved" : e.getMessage());
    }

    /** The vehicle a PID is for: make, model and years. */
    private static List<String> vehicle(CustomPid pid) {
        return Arrays.asList(orEmpty(pid.getVehicleMake()).trim(), orEmpty(pid.getVehicleModel()).trim(),
                orEmpty(pid.getVehicleYears()).trim());
    }

    /** True if a PID does not say which vehicle it is for. */
    private static boolean namesNoVehicle(CustomPid pid) {
        return String.join("", vehicle(pid)).isEmpty();
    }

    /**
     * What two PIDs need in common to be the same one for an import, next to the vehicle: name,
     * request and formula.
     */
    private static List<String> identity(CustomPid pid) {
        String request = orEmpty(pid.getPidHex());
        if (CustomPidRequest.refusal(request) == null) {
            request = CustomPidRequest.wireRequest(request);
        }
        return Arrays.asList(orEmpty(pid.getName()), request, orEmpty(pid.getFormula()));
    }

    /** A whole number of an imported PID; null if the field is empty. */
    private static Integer number(String what, String text) {
        String digits = text.trim();
        if (digits.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(digits);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " \"" + digits + "\" is not a whole number");
        }
    }

    /** The on/off state of an imported PID; null if the field is empty. */
    private static Boolean onOff(String text) {
        switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "":
                return null;
            case "true":
            case "1":
                return true;
            case "false":
            case "0":
                return false;
            default:
                throw new IllegalArgumentException("enabled \"" + text.trim() + "\" is not true or false");
        }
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

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
