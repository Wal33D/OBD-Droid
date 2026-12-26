package com.obddroid.ecu;

import android.content.Context;

import com.dtcdatabase.DTCDatabase;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * DTC descriptions from the dtc-database submodule's SQLite database: 28,000+ generic and
 * manufacturer-specific codes (P, B, C and U), with locales.
 */
public class DTCDatabaseCodeList implements DtcDescriptions {

    /** The makers with a list of their own in the database, by the names it uses. */
    static final Set<String> MAKERS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "ACURA", "AUDI", "BMW", "BUICK", "CADILLAC", "CHEVY", "CHRYSLER", "DODGE", "FORD", "GEO",
        "GM", "GMC", "HONDA", "INFINITI", "JAGUAR", "JEEP", "KIA", "LEXUS", "LINCOLN", "MAZDA",
        "MERCEDES", "MERCURY", "MITSUBISHI", "NISSAN", "OLDSMOBILE", "PLYMOUTH", "PONTIAC",
        "SATURN", "SUBARU", "SUZUKI", "TOYOTA", "VOLKSWAGEN")));

    private final DTCDatabase database;

    public DTCDatabaseCodeList(Context context) {
        this.database = DTCDatabase.getInstance(context);
    }

    /**
     * The database's name for a make from the VIN decoder ("Chevrolet" is "CHEVY", "MERCEDES-BENZ"
     * and "Mercedes Benz" are "MERCEDES"), or null when it has no list for that make.
     */
    static String makerOf(String make) {
        if (make == null) {
            return null;
        }
        String name = make.trim().toUpperCase(Locale.ROOT).replace('-', ' ');
        if ("CHEVROLET".equals(name)) {
            name = "CHEVY";
        } else if ("MERCEDES BENZ".equals(name)) {
            name = "MERCEDES";
        }
        return MAKERS.contains(name) ? name : null;
    }

    @Override
    public String describe(String code) {
        if (code == null || code.isEmpty() || database == null) {
            return null;
        }
        String description = database.getDescription(code);
        return description == null || description.isEmpty() ? null : description;
    }

    @Override
    public String describeForMake(String code, String make) {
        String maker = makerOf(make);
        if (maker == null || code == null || code.isEmpty() || database == null) {
            return null;
        }
        // Answers with the generic row when the maker has none, so look at whose row it is
        DTCDatabase.DTC row = database.getDTC(code, maker);
        return row == null || !maker.equals(row.manufacturer) || row.description.isEmpty()
            ? null : row.description;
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
