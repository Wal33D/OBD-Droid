package com.obddroid.ecu;

import android.content.Context;

import com.dtcdatabase.DTCDatabase;

/**
 * DTC descriptions from the dtc-database submodule's SQLite database: 28,000+ generic and
 * manufacturer-specific codes (P, B, C and U), with locales.
 */
public class DTCDatabaseCodeList implements DtcDescriptions {

    private final DTCDatabase database;
    private final String manufacturer;

    /** Generic codes. */
    public DTCDatabaseCodeList(Context context) {
        this(context, null);
    }

    /**
     * @param manufacturer for manufacturer-specific codes (for example "FORD"); null for generic
     */
    public DTCDatabaseCodeList(Context context, String manufacturer) {
        this.database = DTCDatabase.getInstance(context);
        this.manufacturer = manufacturer;
    }

    @Override
    public String describe(String code) {
        if (code == null || code.isEmpty() || database == null) {
            return null;
        }
        String description = database.getDescription(code, manufacturer);
        return description == null || description.isEmpty() ? null : description;
    }

    /** Sets the locale for lookups, for example "en", "es" or "de". */
    public void setLocale(String locale) {
        if (database != null) {
            database.setLocale(locale);
        }
    }

    public String getLocale() {
        return database != null ? database.getLocale() : "en";
    }

    /** The database, for queries beyond a single description. */
    public DTCDatabase getDatabase() {
        return database;
    }
}
