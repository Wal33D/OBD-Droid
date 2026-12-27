package com.obddroid.utils;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import android.database.SQLException;

import com.obddroid.link.decode.Vin;

/**
 * NHTSA Offline VIN Decoder - Offline VIN decoding using NHTSA vPIC SQLite database
 *
 * Uses the complete NHTSA vPIC (Vehicle Product Information Catalog) database (66MB)
 * for full offline VIN decoding. Provides dealer-grade data without internet connection.
 *
 * Database Source: NHTSA vPIC Data (https://vpic.nhtsa.dot.gov/)
 * Database Format: SQLite compiled from NHTSA's public vehicle product information catalog
 *
 * Attribution: Database compiled using open-source tooling from the automotive community.
 *              All vehicle data is public domain from the U.S. Department of Transportation.
 *
 * Implementation: 100% custom OBD-Droid code; {@link VinKey} matches a VIN with the patterns.
 */
public class NhtsaOfflineVINDecoder {

    private static final String TAG = "NhtsaOfflineVINDecoder";
    private static final String DB_NAME = "vpic.lite.db";
    private static final int DB_VERSION = 1;

    /** The codes of position 10, from 1980 on; I, O, Q, U, Z and 0 are not used. */
    private static final String YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789";
    private static final int FIRST_YEAR = 1980;
    /** No car before this model year has the OBD-II connector the app talks to. */
    private static final int FIRST_OBD2_YEAR = 1996;
    /** A phone clock that is behind this is wrong. */
    private static final int LEAST_CURRENT_YEAR = 2026;

    // Wmi.VehicleTypeId and Wmi.TruckTypeId
    private static final int TYPE_CAR = 2;
    private static final int TYPE_TRUCK = 3;
    private static final int TYPE_MPV = 7;
    private static final int TRUCK_HEAVY = 2;

    // Element.Id of vPIC
    private static final int ELEMENT_BODY_CLASS = 5;
    private static final int ELEMENT_CYLINDERS = 9;
    private static final int ELEMENT_DISPLACEMENT_CC = 11;
    private static final int ELEMENT_DISPLACEMENT_L = 13;
    private static final int ELEMENT_DOORS = 14;
    private static final int ELEMENT_DRIVE_TYPE = 15;
    private static final int ELEMENT_ENGINE_MODEL = 18;
    private static final int ELEMENT_FUEL_TYPE = 24;
    private static final int ELEMENT_GVWR = 25;
    private static final int ELEMENT_MODEL = 28;
    private static final int ELEMENT_SERIES = 34;
    private static final int ELEMENT_TRANSMISSION_STYLE = 37;
    private static final int ELEMENT_TRIM = 38;
    private static final int ELEMENT_VALVETRAIN = 62;
    private static final int ELEMENT_TRANSMISSION_SPEEDS = 63;
    private static final int ELEMENT_ENGINE_CONFIGURATION = 64;
    private static final int ELEMENT_WHEELBASE_INCHES = 111;
    private static final int ELEMENT_TURBO = 135;
    private static final int ELEMENT_ENGINE_MANUFACTURER = 146;

    /** Runs a query and returns its rows as text. */
    interface Rows {
        List<String[]> query(String sql, String... args);
    }

    private final Context context;
    private final Rows rows;
    private final int currentYear;
    private SQLiteDatabase database;
    private final Object databaseLock = new Object();

    /**
     * VIN decode result with all available fields
     */
    public static class VehicleInfo {
        public String vin;
        public String make;
        public String model;
        public String modelYear;
        public String series;
        public String trim;
        public String bodyClass;
        public String bodyStyle;
        public String driveType;
        public String fuelType;
        public String fuelTypePrimary;
        public String engineConfiguration;
        public String transmission;
        public String transmissionStyle;
        public String transmissionSpeeds;
        public String vehicleType;
        public String manufacturer;
        public String plantCountry;
        public String displacementL;
        public String displacementCC;
        public String engineCylinders;
        public String engineModel;
        public String doors;
        public String wheelBase;
        public String gvwr;
        public String curbWeight;
        public String engineManufacturer;
        public String turbo;
        public boolean valid;
        public String errorMessage;

        @Override
        public String toString() {
            if (!valid) {
                return "Invalid VIN: " + errorMessage;
            }
            return String.format("%s %s %s (%s)",
                    modelYear != null ? modelYear : "Unknown",
                    make != null ? make : "Unknown",
                    model != null ? model : "Unknown",
                    bodyClass != null ? bodyClass : "Unknown Type");
        }
    }

    public NhtsaOfflineVINDecoder(Context context) {
        this.context = context.getApplicationContext();
        this.rows = this::readRows;
        this.currentYear = Math.max(LEAST_CURRENT_YEAR, Calendar.getInstance().get(Calendar.YEAR));
    }

    /** For tests: decodes with the given tables, in the given year. */
    NhtsaOfflineVINDecoder(Rows rows, int currentYear) {
        this.context = null;
        this.rows = rows;
        this.currentYear = currentYear;
    }

    private List<String[]> readRows(String sql, String... args) {
        List<String[]> result = new ArrayList<>();
        try (Cursor cursor = database.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                String[] row = new String[cursor.getColumnCount()];
                for (int i = 0; i < row.length; i++) {
                    row[i] = cursor.getString(i);
                }
                result.add(row);
            }
        }
        return result;
    }

    /** Opens the database if it is not open; the first time this copies 68 MB, so not on the main thread. */
    void open() {
        synchronized (databaseLock) {
            if (context != null && (database == null || !database.isOpen())) {
                initDatabase();
            }
        }
    }

    /**
     * Open the database - copied from assets first if it is missing or cannot be read
     */
    private void initDatabase() {
        File dbFile = context.getDatabasePath(DB_NAME);
        DatabaseFile.Source bundled = () -> context.getAssets().open("databases/" + DB_NAME);
        try {
            if (DatabaseFile.ensure(dbFile, bundled)) {
                DatabaseUpdateManager.forgetInstalledUpdate(context);
                DebugLog.d(TAG, "✓ Database copied successfully");
            }
            database = openChecked(dbFile);
            if (database == null) {
                DatabaseFile.write(dbFile, bundled);
                DatabaseUpdateManager.forgetInstalledUpdate(context);
                database = openChecked(dbFile);
            }
            if (database == null) {
                Log.e(TAG, "The vPIC database cannot be read, also after a new copy");
                return;
            }
            // Left by an update that an earlier version of the app did not finish
            new File(dbFile.getPath() + ".backup").delete();
            DebugLog.d(TAG, "✓ vPIC database opened: " + dbFile.length() + " bytes");
        } catch (IOException e) {
            Log.e(TAG, "Failed to initialize database", e);
        }
    }

    /** Opens the database read-only, or returns null if a small query fails on it. */
    private static SQLiteDatabase openChecked(File dbFile) {
        SQLiteDatabase opened = null;
        try {
            opened = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            try (Cursor cursor = opened.rawQuery(
                    "SELECT 1 FROM Wmi JOIN Wmi_VinSchema ON WmiId = Wmi.Id LIMIT 1", null)) {
                if (cursor.moveToFirst()) {
                    return opened;
                }
            }
        } catch (SQLException e) {
            Log.w(TAG, "The vPIC database cannot be read: " + e.getMessage());
        }
        if (opened != null) {
            opened.close();
        }
        return null;
    }

    /**
     * Decode VIN - main entry point
     */
    public VehicleInfo decode(String vin) {
        VehicleInfo info = new VehicleInfo();
        info.vin = vin;

        DebugLog.d(TAG, "=== Decoding VIN: " + vin + " ===");

        // Validate VIN format
        if (!validateVIN(vin)) {
            info.valid = false;
            info.errorMessage = "Invalid VIN format";
            Log.w(TAG, "✗ Invalid VIN format: " + VinMask.mask(vin));
            return info;
        }

        synchronized (databaseLock) {
            open();

            try {
            // Extract components
            String wmi = vin.substring(0, 3);
            Integer year = modelYear(vin);
            DebugLog.d(TAG, "Extracted - WMI: " + wmi + ", Year: " + year);

            queryManufacturer(wmi, info);

            // Set model year
            if (year != null) {
                info.modelYear = String.valueOf(year);
            }

            // Try to get detailed info using VIN schema patterns
            String modelId = year != null ? queryVinSchemaDetails(vin, wmi, year, info) : null;

            info.make = findMake(wmi, modelId, info.manufacturer);

            // Valid if we have either make or manufacturer
            info.valid = (info.make != null || info.manufacturer != null);
            if (!info.valid) {
                info.errorMessage = "WMI not found in database";
            }

            } catch (Exception e) {
                Log.e(TAG, "Error decoding VIN: " + VinMask.mask(vin), e);
                info.valid = false;
                info.errorMessage = "Decode error: " + e.getMessage();
            }

            return info;
        }
    }

    /**
     * Query manufacturer, country and vehicle type from WMI
     */
    private void queryManufacturer(String wmi, VehicleInfo info) {
        List<String[]> found = rows.query("SELECT mfr.Name, c.Name, t.Name "
                + "FROM Wmi w "
                + "LEFT JOIN Manufacturer mfr ON w.ManufacturerId = mfr.Id "
                + "LEFT JOIN Country c ON w.CountryId = c.Id "
                + "LEFT JOIN VehicleType t ON w.VehicleTypeId = t.Id "
                + "WHERE w.Wmi = ? LIMIT 1", wmi);
        if (found.isEmpty()) {
            Log.w(TAG, "✗ WMI '" + wmi + "' not found in database");
            return;
        }
        info.manufacturer = found.get(0)[0];
        info.plantCountry = found.get(0)[1];
        info.vehicleType = found.get(0)[2];
    }

    /**
     * The make of a manufacturer code. One code can stand for several makes (Jeep, Ram and Dodge share
     * theirs); then the model decides, and without one the make stays open. Only a code vPIC lists no
     * make for gets it from the manufacturer's name.
     */
    private String findMake(String wmi, String modelId, String manufacturer) {
        List<String[]> makes = rows.query("SELECT DISTINCT m.Name FROM Wmi w "
                + "JOIN Wmi_Make wm ON wm.WmiId = w.Id JOIN Make m ON m.Id = wm.MakeId WHERE w.Wmi = ?", wmi);
        if (makes.size() > 1 && modelId != null) {
            makes = rows.query("SELECT DISTINCT m.Name FROM Wmi w "
                    + "JOIN Wmi_Make wm ON wm.WmiId = w.Id JOIN Make m ON m.Id = wm.MakeId "
                    + "JOIN Make_Model mm ON mm.MakeId = m.Id WHERE w.Wmi = ? AND mm.ModelId = ?", wmi, modelId);
        } else if (makes.isEmpty()) {
            makes = rows.query("SELECT m.Name FROM Wmi w JOIN Make m ON m.Id = w.MakeId WHERE w.Wmi = ?", wmi);
            if (makes.isEmpty()) {
                return extractMakeFromManufacturer(manufacturer);
            }
        }
        return makes.size() == 1 ? makes.get(0)[0] : null;
    }

    /**
     * Query detailed vehicle info using VIN schema patterns. A manufacturer code and year usually has
     * several schemas: some for one model line each, others for the plant or the weight class of all.
     *
     * @return the id of the model, or null if none was found
     */
    private String queryVinSchemaDetails(String vin, String wmi, int year, VehicleInfo info) {
        List<String[]> matching = new ArrayList<>();
        Set<String> schemasOfModels = new HashSet<>();
        for (String[] row : rows.query("SELECT ElementId, Keys, AttributeId, VinSchemaId FROM Pattern "
                + "WHERE VinSchemaId IN (SELECT wvs.VinSchemaId FROM Wmi w "
                + "JOIN Wmi_VinSchema wvs ON w.Id = wvs.WmiId WHERE w.Wmi = ? "
                + "AND wvs.YearFrom <= ? AND (wvs.YearTo IS NULL OR wvs.YearTo >= ?))",
                wmi, String.valueOf(year), String.valueOf(year))) {
            if (Integer.parseInt(row[0]) == ELEMENT_MODEL) {
                schemasOfModels.add(row[3]);
            }
            if (VinKey.match(row[1], vin) != VinKey.NO_MATCH) {
                matching.add(row);
            }
        }

        Matches models = new Matches();
        for (String[] row : matching) {
            if (Integer.parseInt(row[0]) == ELEMENT_MODEL) {
                models.add(ELEMENT_MODEL, VinKey.match(row[1], vin), row[2]);
            }
        }
        String model = models.value(ELEMENT_MODEL);
        // A schema of other models may well have a key that fits, but it tells about another car
        for (String[] row : matching) {
            if (model != null && Integer.parseInt(row[0]) == ELEMENT_MODEL && row[2].equals(model)) {
                schemasOfModels.remove(row[3]);
            }
        }

        Matches matches = new Matches();
        for (String[] row : matching) {
            if (!schemasOfModels.contains(row[3])) {
                matches.add(Integer.parseInt(row[0]), VinKey.match(row[1], vin), row[2]);
            }
        }
        info.model = nameOf("Model", model);
        readAttributes(matches, info);
        return model;
    }

    /** The values the best matching patterns give, by element id. */
    private static final class Matches {
        private final Map<Integer, Integer> settled = new HashMap<>();
        private final Map<Integer, Set<String>> values = new HashMap<>();

        /** Keeps the value if its key settles as many positions as the best one so far, or more. */
        void add(int elementId, int positions, String value) {
            int best = settled.getOrDefault(elementId, VinKey.NO_MATCH);
            if (positions > best) {
                settled.put(elementId, positions);
                values.put(elementId, new HashSet<>());
            }
            if (positions >= best) {
                values.get(elementId).add(value);
            }
        }

        /** The value of an element, or null if there is none or the best keys disagree. */
        String value(int elementId) {
            Set<String> found = values.get(elementId);
            return found != null && found.size() == 1 ? found.iterator().next() : null;
        }
    }

    /** Takes body class, drivetrain, engine and so on from the matching patterns. */
    private void readAttributes(Matches matches, VehicleInfo info) {
        info.series = matches.value(ELEMENT_SERIES);
        info.trim = matches.value(ELEMENT_TRIM);

        info.bodyClass = nameOf("BodyStyle", matches.value(ELEMENT_BODY_CLASS));
        info.bodyStyle = info.bodyClass;
        info.doors = matches.value(ELEMENT_DOORS);
        info.wheelBase = matches.value(ELEMENT_WHEELBASE_INCHES);
        info.gvwr = nameOf("GrossVehicleWeightRating", matches.value(ELEMENT_GVWR));

        info.driveType = nameOf("DriveType", matches.value(ELEMENT_DRIVE_TYPE));
        info.transmissionStyle = nameOf("Transmission", matches.value(ELEMENT_TRANSMISSION_STYLE));
        info.transmissionSpeeds = matches.value(ELEMENT_TRANSMISSION_SPEEDS);

        info.engineModel = matches.value(ELEMENT_ENGINE_MODEL);
        info.engineManufacturer = matches.value(ELEMENT_ENGINE_MANUFACTURER);
        info.fuelTypePrimary = nameOf("FuelType", matches.value(ELEMENT_FUEL_TYPE));
        info.fuelType = info.fuelTypePrimary;
        info.engineConfiguration = nameOf("EngineConfiguration", matches.value(ELEMENT_ENGINE_CONFIGURATION));
        if (info.engineConfiguration == null) {
            info.engineConfiguration = nameOf("ValvetrainDesign", matches.value(ELEMENT_VALVETRAIN));
        }
        info.turbo = nameOf("Turbo", matches.value(ELEMENT_TURBO));
        info.displacementL = matches.value(ELEMENT_DISPLACEMENT_L);
        info.displacementCC = matches.value(ELEMENT_DISPLACEMENT_CC);
        info.engineCylinders = matches.value(ELEMENT_CYLINDERS);
        if (info.engineCylinders == null && info.engineModel != null) {
            info.engineCylinders = cylindersOfEngine(info.engineModel);
        }
    }

    /** The name a lookup table gives an id, or null. */
    private String nameOf(String table, String id) {
        if (id == null) {
            return null;
        }
        List<String[]> names = rows.query("SELECT Name FROM " + table + " WHERE Id = ?", id);
        return names.isEmpty() ? null : names.get(0)[0];
    }

    /** The number of cylinders vPIC gives for an engine model, or null if it gives none or several. */
    private String cylindersOfEngine(String engineModel) {
        List<String[]> found = rows.query("SELECT DISTINCT p.AttributeId FROM EngineModel m "
                + "JOIN EngineModelPattern p ON p.EngineModelId = m.Id WHERE m.Name = ? AND p.ElementId = ?",
                engineModel, String.valueOf(ELEMENT_CYLINDERS));
        return found.size() == 1 ? found.get(0)[0] : null;
    }

    /**
     * Validate VIN format
     */
    private boolean validateVIN(String vin) {
        if (vin == null || vin.length() != 17) {
            return false;
        }

        // VIN cannot contain I, O, Q
        if (vin.matches(".*[IOQ].*")) {
            return false;
        }

        return vin.matches("[A-HJ-NPR-Z0-9]{17}");
    }

    /** The model year of a VIN, or null when the VIN leaves more than one year possible. */
    private Integer modelYear(String vin) {
        if (followsPosition7Rule(vin)) {
            return decodeYear(vin.charAt(9), vin.charAt(6), currentYear);
        }
        Integer early = decodeYear(vin.charAt(9), '0', currentYear);
        if (early == null || early + YEAR_CODES.length() > currentYear + 1) {
            return early;
        }
        return early < FIRST_OBD2_YEAR ? Integer.valueOf(early + YEAR_CODES.length()) : null;
    }

    /**
     * 49 CFR 565.15: position 7 tells the 30-year cycles apart for cars, multipurpose vehicles and
     * trucks up to 10,000 lb. A VIN without the North American check digit was not made to that rule.
     */
    private boolean followsPosition7Rule(String vin) {
        if (!Vin.check(vin).checkDigitValid) {
            return false;
        }
        List<String[]> types = rows.query("SELECT VehicleTypeId, TruckTypeId FROM Wmi WHERE Wmi = ?",
                vin.substring(0, 3));
        if (types.isEmpty() || types.get(0)[0] == null) {
            return true;
        }
        int type = Integer.parseInt(types.get(0)[0]);
        String truck = types.get(0)[1];
        return type == TYPE_CAR || type == TYPE_MPV
                || (type == TYPE_TRUCK && (truck == null || Integer.parseInt(truck) != TRUCK_HEAVY));
    }

    /**
     * The model year of the code in position 10: a digit in position 7 means 1980-2009, a letter
     * 2010-2039. A year more than one ahead of today cannot be, so it is taken 30 years earlier.
     *
     * @return null when the character is not a year code
     */
    static Integer decodeYear(char yearCode, char position7, int currentYear) {
        int index = YEAR_CODES.indexOf(yearCode);
        if (index < 0) {
            return null;
        }
        int early = FIRST_YEAR + index;
        int late = early + YEAR_CODES.length();
        boolean digit = position7 >= '0' && position7 <= '9';
        return digit || late > currentYear + 1 ? early : late;
    }

    /**
     * Extract make name from manufacturer string
     * Examples:
     *   "MERCEDES-BENZ OF NORTH AMERICA, INC." -> "Mercedes-Benz"
     *   "AMERICAN HONDA MOTOR CO., INC." -> "Honda"
     */
    private String extractMakeFromManufacturer(String manufacturer) {
        if (manufacturer == null) return null;

        String lower = manufacturer.toLowerCase(Locale.ROOT);

        // Common patterns
        if (lower.contains("mercedes") || lower.contains("benz")) {
            return "Mercedes-Benz";
        }
        if (lower.contains("honda")) {
            return "Honda";
        }
        if (lower.contains("toyota")) {
            return "Toyota";
        }
        if (lower.contains("ford")) {
            return "Ford";
        }
        if (lower.contains("chevrolet") || lower.contains("chevy")) {
            return "Chevrolet";
        }
        if (lower.contains("nissan")) {
            return "Nissan";
        }
        if (lower.contains("bmw")) {
            return "BMW";
        }
        if (lower.contains("volkswagen") || lower.contains("vw")) {
            return "Volkswagen";
        }
        if (lower.contains("audi")) {
            return "Audi";
        }
        if (lower.contains("porsche")) {
            return "Porsche";
        }
        if (lower.contains("hyundai")) {
            return "Hyundai";
        }
        if (lower.contains("kia")) {
            return "Kia";
        }
        if (lower.contains("mazda")) {
            return "Mazda";
        }
        if (lower.contains("subaru")) {
            return "Subaru";
        }
        if (lower.contains("lexus")) {
            return "Lexus";
        }
        if (lower.contains("acura")) {
            return "Acura";
        }
        if (lower.contains("infiniti")) {
            return "Infiniti";
        }
        if (lower.contains("jeep")) {
            return "Jeep";
        }
        if (lower.contains("dodge")) {
            return "Dodge";
        }
        if (lower.contains("ram")) {
            return "Ram";
        }
        if (lower.contains("chrysler")) {
            return "Chrysler";
        }
        if (lower.contains("tesla")) {
            return "Tesla";
        }
        if (lower.contains("volvo")) {
            return "Volvo";
        }
        if (lower.contains("jaguar")) {
            return "Jaguar";
        }
        if (lower.contains("land rover")) {
            return "Land Rover";
        }
        if (lower.contains("mini")) {
            return "Mini";
        }
        if (lower.contains("fiat")) {
            return "Fiat";
        }
        if (lower.contains("alfa romeo")) {
            return "Alfa Romeo";
        }
        if (lower.contains("maserati")) {
            return "Maserati";
        }
        if (lower.contains("ferrari")) {
            return "Ferrari";
        }
        if (lower.contains("lamborghini")) {
            return "Lamborghini";
        }
        if (lower.contains("buick")) {
            return "Buick";
        }
        if (lower.contains("cadillac")) {
            return "Cadillac";
        }
        if (lower.contains("gmc")) {
            return "GMC";
        }
        if (lower.contains("lincoln")) {
            return "Lincoln";
        }
        if (lower.contains("genesis")) {
            return "Genesis";
        }

        // If no match, try to extract first word before "MOTOR", "AUTOMOBILE", "OF", "CORP", etc.
        String[] stopWords = {" motor", " automobile", " of ", " corp", " inc", " llc", " ltd", " co."};
        String result = manufacturer;
        for (String stop : stopWords) {
            int idx = lower.indexOf(stop);
            if (idx > 0) {
                result = manufacturer.substring(0, idx).trim();
                break;
            }
        }

        // Capitalize properly
        if (result.equals(manufacturer.toUpperCase(Locale.ROOT)) || result.equals(manufacturer.toLowerCase(Locale.ROOT))) {
            // Convert "MERCEDES-BENZ" or "mercedes-benz" to "Mercedes-Benz"
            String[] words = result.split("[\\s-]");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < words.length; i++) {
                if (words[i].length() > 0) {
                    if (i > 0) sb.append(result.contains("-") ? "-" : " ");
                    sb.append(Character.toUpperCase(words[i].charAt(0)));
                    sb.append(words[i].substring(1).toLowerCase(Locale.ROOT));
                }
            }
            result = sb.toString();
        }

        return result;
    }

    /**
     * Get manufacturer name from VIN
     */
    public String getManufacturer(String vin) {
        if (vin == null || vin.length() < 3) return null;
        VehicleInfo info = decode(vin);
        return info.manufacturer;
    }

    /**
     * Get make name from VIN
     */
    public String getMake(String vin) {
        if (vin == null || vin.length() < 3) return null;
        VehicleInfo info = decode(vin);
        return info.make;
    }

    /**
     * Validate VIN (public method)
     */
    public boolean validate(String vin) {
        return validateVIN(vin);
    }

    /**
     * Close database connection
     */
    public void close() {
        synchronized (databaseLock) {
            if (database != null && database.isOpen()) {
                database.close();
                database = null;
                DebugLog.d(TAG, "Database closed");
            }
        }
    }

    /**
     * Reload database (called after update)
     */
    public void reloadDatabase() {
        synchronized (databaseLock) {
            close();
            initDatabase();
            DebugLog.d(TAG, "Database reloaded");
        }
    }
}
